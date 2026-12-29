package com.eshwarakhilesh.holdfast.orders;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import com.eshwarakhilesh.holdfast.HoldfastProperties;
import com.eshwarakhilesh.holdfast.shared.PageOf;
import com.eshwarakhilesh.holdfast.shared.PageRequest;
import com.eshwarakhilesh.holdfast.shared.ShopException;
import com.eshwarakhilesh.holdfast.stock.Product;
import com.eshwarakhilesh.holdfast.stock.StockService;

@Service
public class OrderService {
  private static final Logger log = LoggerFactory.getLogger(OrderService.class);
  private static final int EXPIRY_BATCH = 50;

  public record Item(UUID productId, int quantity) {}

  private record Request(String fingerprint, UUID orderId) {}

  private final JdbcClient db;
  private final StockService stock;
  private final HoldfastProperties properties;
  private final Clock clock;
  private final TransactionTemplate transaction;

  OrderService(
      JdbcClient db,
      StockService stock,
      HoldfastProperties properties,
      Clock clock,
      PlatformTransactionManager transactions) {
    this.db = db;
    this.stock = stock;
    this.properties = properties;
    this.clock = clock;
    this.transaction = new TransactionTemplate(transactions);
  }

  /**
   * Places an order and holds its stock, all or nothing.
   *
   * <p>The key identifies one click on "Place order". The same key returns the same order, however
   * often a browser or a flaky network repeats the request.
   */
  @Transactional
  public Order place(UUID accountId, String key, Collection<Item> items) {
    // Sorted by product, so that two orders always lock products in the same sequence and can
    // never wait for each other in a circle.
    SortedMap<UUID, Integer> wanted = new TreeMap<>();
    items.forEach(item -> wanted.merge(item.productId(), item.quantity(), Math::addExact));
    UUID orderId = UUID.randomUUID();
    String fingerprint = wanted.toString();

    int claimed =
        db.sql(
                """
                insert into order_requests (account_id, request_key, fingerprint, order_id)
                values (:account, :key, :fingerprint, :order)
                on conflict do nothing
                """)
            .param("account", accountId)
            .param("key", key)
            .param("fingerprint", fingerprint)
            .param("order", orderId)
            .update();
    if (claimed == 0) {
      return repeated(accountId, key, fingerprint);
    }

    Map<UUID, Product> products =
        wanted.keySet().stream().collect(Collectors.toMap(id -> id, stock::get));
    long total =
        wanted.entrySet().stream()
            .mapToLong(
                entry ->
                    Math.multiplyExact(
                        products.get(entry.getKey()).priceMinor(), (long) entry.getValue()))
            .reduce(0, Math::addExact);
    OffsetDateTime now = OffsetDateTime.now(clock);
    db.sql(
            """
            insert into orders (id, account_id, status, total_minor, held_until, created_at)
            values (:id, :account, 'HELD', :total, :until, :now)
            """)
        .param("id", orderId)
        .param("account", accountId)
        .param("total", total)
        .param("until", now.plus(properties.holdTime()))
        .param("now", now)
        .update();
    wanted.forEach(
        (productId, quantity) -> {
          stock.hold(productId, quantity, orderId);
          Product product = products.get(productId);
          db.sql(
                  """
                  insert into order_lines
                    (order_id, product_id, product_name, unit_price_minor, quantity)
                  values (:order, :product, :name, :price, :quantity)
                  """)
              .param("order", orderId)
              .param("product", productId)
              .param("name", product.name())
              .param("price", product.priceMinor())
              .param("quantity", quantity)
              .update();
        });
    return get(orderId);
  }

  private Order repeated(UUID accountId, String key, String fingerprint) {
    Request earlier =
        db.sql(
                """
                select fingerprint, order_id from order_requests
                where account_id = :account and request_key = :key
                """)
            .param("account", accountId)
            .param("key", key)
            .query(Request.class)
            .single();
    if (!earlier.fingerprint().equals(fingerprint)) {
      throw new ShopException(
          HttpStatus.UNPROCESSABLE_CONTENT, "This key was already used for a different order");
    }
    return get(earlier.orderId());
  }

  /** Someone else's order is reported as missing, so ids cannot be probed. */
  public Order getOwn(UUID orderId, UUID accountId) {
    Order order = get(orderId);
    if (!order.accountId().equals(accountId)) {
      throw ShopException.notFound("Order");
    }
    return order;
  }

  public Order get(UUID orderId) {
    return load("where o.id = :id", Map.of("id", orderId)).stream()
        .findFirst()
        .orElseThrow(() -> ShopException.notFound("Order"));
  }

  public PageOf<Order> listOwn(UUID accountId, PageRequest page) {
    return list("where o.account_id = :account", Map.of("account", accountId), page);
  }

  public PageOf<Order> listAll(OrderStatus status, PageRequest page) {
    return status == null
        ? list("", Map.of(), page)
        : list("where o.status = :status", Map.of("status", status.name()), page);
  }

  @Transactional
  public Order cancel(UUID orderId, UUID accountId) {
    getOwn(orderId, accountId);
    if (!move(orderId, OrderStatus.HELD, OrderStatus.CANCELLED)) {
      throw ShopException.conflict("Only an unpaid order can be cancelled");
    }
    releaseStock(orderId, "Order cancelled");
    return get(orderId);
  }

  @Transactional
  public Order ship(UUID orderId) {
    Order order = get(orderId);
    if (!move(orderId, OrderStatus.PAID, OrderStatus.SHIPPED)) {
      throw ShopException.conflict("Only a paid order can be shipped");
    }
    order.lines().stream()
        .sorted(java.util.Comparator.comparing(Order.Line::productId))
        .forEach(line -> stock.ship(line.productId(), line.quantity(), orderId));
    return get(orderId);
  }

  /** Gives back the stock of orders that were not paid in time. Returns how many. */
  public int expireOverdue() {
    int total = 0;
    int expired;
    do {
      expired = transaction.execute(status -> expireBatch());
      total += expired;
    } while (expired == EXPIRY_BATCH);
    if (total > 0) {
      log.info("Expired {} unpaid orders", total);
    }
    return total;
  }

  /** "skip locked" lets several servers share the work without waiting for or repeating it. */
  private int expireBatch() {
    List<UUID> overdue =
        db.sql(
                """
                select id from orders
                where status = 'HELD' and held_until <= :now
                order by held_until limit :limit
                for update skip locked
                """)
            .param("now", OffsetDateTime.now(clock))
            .param("limit", EXPIRY_BATCH)
            .query(UUID.class)
            .list();
    if (overdue.isEmpty()) {
      return 0;
    }
    overdue.forEach(id -> move(id, OrderStatus.HELD, OrderStatus.EXPIRED));
    // Products are again locked in sorted sequence, here across the whole batch.
    db.sql(
            """
            select order_id, product_id, quantity from order_lines
            where order_id in (:orders) order by product_id
            """)
        .param("orders", overdue)
        .query(HeldLine.class)
        .list()
        .forEach(
            line ->
                stock.release(
                    line.productId(), line.quantity(), line.orderId(), "Not paid in time"));
    return overdue.size();
  }

  private record HeldLine(UUID orderId, UUID productId, int quantity) {}

  private void releaseStock(UUID orderId, String why) {
    get(orderId).lines().stream()
        .sorted(java.util.Comparator.comparing(Order.Line::productId))
        .forEach(line -> stock.release(line.productId(), line.quantity(), orderId, why));
  }

  /** Changes the status only if it is still the expected one. Of several callers, one wins. */
  private boolean move(UUID orderId, OrderStatus from, OrderStatus to) {
    return db.sql("update orders set status = :to where id = :id and status = :from")
            .param("id", orderId)
            .param("from", from.name())
            .param("to", to.name())
            .update()
        == 1;
  }

  private PageOf<Order> list(String where, Map<String, ?> parameters, PageRequest page) {
    Map<String, Object> all = new java.util.HashMap<>(parameters);
    long total =
        db.sql("select count(*) from orders o " + where).params(all).query(Long.class).single();
    all.put("size", page.size());
    all.put("offset", page.offset());
    return new PageOf<>(
        load(where + " order by o.created_at desc, o.id limit :size offset :offset", all), total);
  }

  /** Two queries however many orders there are: one for the orders, one for all their lines. */
  private List<Order> load(String rest, Map<String, ?> parameters) {
    List<Order> orders =
        db.sql(
                """
                select o.id, o.account_id, a.name as customer, o.status, o.total_minor,
                  o.held_until, o.created_at
                from orders o join accounts a on a.id = o.account_id
                """
                    + rest)
            .params(parameters)
            .query(
                (row, n) ->
                    new Order(
                        row.getObject("id", UUID.class),
                        row.getObject("account_id", UUID.class),
                        row.getString("customer"),
                        OrderStatus.valueOf(row.getString("status")),
                        row.getLong("total_minor"),
                        row.getObject("held_until", OffsetDateTime.class),
                        row.getObject("created_at", OffsetDateTime.class),
                        List.of()))
            .list();
    if (orders.isEmpty()) {
      return orders;
    }
    Map<UUID, List<Order.Line>> lines =
        db.sql(
                """
                select order_id, product_id, product_name, unit_price_minor, quantity
                from order_lines where order_id in (:orders) order by product_name
                """)
            .param("orders", orders.stream().map(Order::id).toList())
            .query(
                (row, n) ->
                    Map.entry(
                        row.getObject("order_id", UUID.class),
                        new Order.Line(
                            row.getObject("product_id", UUID.class),
                            row.getString("product_name"),
                            row.getLong("unit_price_minor"),
                            row.getInt("quantity"))))
            .list()
            .stream()
            .collect(
                Collectors.groupingBy(
                    Map.Entry::getKey,
                    Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
    return orders.stream()
        .map(
            o ->
                new Order(
                    o.id(),
                    o.accountId(),
                    o.customer(),
                    o.status(),
                    o.totalMinor(),
                    o.heldUntil(),
                    o.createdAt(),
                    lines.getOrDefault(o.id(), List.of())))
        .toList();
  }
}
