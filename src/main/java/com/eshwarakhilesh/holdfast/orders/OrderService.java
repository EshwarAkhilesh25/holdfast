package com.eshwarakhilesh.holdfast.orders;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import com.eshwarakhilesh.holdfast.HoldfastProperties;
import com.eshwarakhilesh.holdfast.events.EventLog;
import com.eshwarakhilesh.holdfast.shared.ShopException;
import com.eshwarakhilesh.holdfast.shipping.Places;
import com.eshwarakhilesh.holdfast.shipping.ShippingPlanner;
import com.eshwarakhilesh.holdfast.shipping.ShippingPlanner.Pick;
import com.eshwarakhilesh.holdfast.stock.Product;
import com.eshwarakhilesh.holdfast.stock.StockService;

@Service
public class OrderService {
  private static final Logger log = LoggerFactory.getLogger(OrderService.class);
  private static final int EXPIRY_BATCH = 50;

  public record Item(UUID productId, int quantity) {}

  private final JdbcClient db;
  private final StockService stock;
  private final OrderReader reader;
  private final Places places;
  private final EventLog events;
  private final HoldfastProperties properties;
  private final Clock clock;
  private final TransactionTemplate transaction;
  private final Counter placed;
  private final Counter expiredOrders;

  OrderService(
      JdbcClient db,
      StockService stock,
      OrderReader reader,
      Places places,
      EventLog events,
      HoldfastProperties properties,
      Clock clock,
      PlatformTransactionManager transactions,
      MeterRegistry metrics) {
    this.db = db;
    this.stock = stock;
    this.reader = reader;
    this.places = places;
    this.events = events;
    this.properties = properties;
    this.clock = clock;
    this.transaction = new TransactionTemplate(transactions);
    this.placed = metrics.counter("holdfast.orders.placed");
    this.expiredOrders = metrics.counter("holdfast.orders.expired");
  }

  /**
   * Places an order, decides which warehouses send it and holds the stock there. All or nothing.
   *
   * <p>The key identifies one click on "Place order". The same key returns the same order, however
   * often a browser or a flaky network repeats the request.
   */
  @Transactional
  public Order place(UUID accountId, String key, String city, Collection<Item> items) {
    SortedMap<UUID, Integer> wanted = new TreeMap<>();
    items.forEach(item -> wanted.merge(item.productId(), item.quantity(), Math::addExact));
    Map<String, Double> distances = places.nearest(city);
    UUID orderId = UUID.randomUUID();
    String fingerprint = city + " " + wanted;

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
        stock.load(wanted.keySet()).stream()
            .collect(Collectors.toMap(Product::id, product -> product));
    if (products.size() < wanted.size()) {
      throw ShopException.notFound("Product");
    }
    // Turns buyers of sold-out products away before they queue for a lock.
    wanted.forEach((id, quantity) -> stock.requireEnough(products.get(id), quantity));
    List<Pick> picks =
        ShippingPlanner.plan(wanted, stock.lockShelves(wanted.keySet()), distances)
            .orElseThrow(() -> soldOut(wanted, products));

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
            insert into orders (id, account_id, city, status, total_minor, held_until, created_at)
            values (:id, :account, :city, 'HELD', :total, :until, :now)
            """)
        .param("id", orderId)
        .param("account", accountId)
        .param("city", city)
        .param("total", total)
        .param("until", now.plus(properties.holdTime()))
        .param("now", now)
        .update();
    wanted.forEach(
        (productId, quantity) ->
            db.sql(
                    """
                    insert into order_lines
                      (order_id, product_id, product_name, unit_price_minor, quantity)
                    values (:order, :product, :name, :price, :quantity)
                    """)
                .param("order", orderId)
                .param("product", productId)
                .param("name", products.get(productId).name())
                .param("price", products.get(productId).priceMinor())
                .param("quantity", quantity)
                .update());
    addParcels(orderId, city, picks);
    stock.hold(picks, orderId);
    announce("order.placed", orderId);
    placed.increment();
    return reader.get(orderId);
  }

  private void addParcels(UUID orderId, String city, List<Pick> picks) {
    picks.stream()
        .map(Pick::warehouse)
        .distinct()
        .forEach(
            warehouse ->
                db.sql(
                        """
                        insert into parcels (order_id, warehouse, delivery_days)
                        values (:order, :warehouse, :days)
                        """)
                    .param("order", orderId)
                    .param("warehouse", warehouse)
                    .param("days", places.deliveryDays(warehouse, city))
                    .update());
    picks.forEach(
        pick ->
            db.sql(
                    """
                    insert into parcel_items (order_id, warehouse, product_id, quantity)
                    values (:order, :warehouse, :product, :quantity)
                    """)
                .param("order", orderId)
                .param("warehouse", pick.warehouse())
                .param("product", pick.productId())
                .param("quantity", pick.quantity())
                .update());
  }

  /** Someone else was faster between the first look and the lock. Says which product it was. */
  private ShopException soldOut(Map<UUID, Integer> wanted, Map<UUID, Product> products) {
    wanted.forEach((id, quantity) -> stock.requireEnough(products.get(id), quantity));
    return ShopException.conflict("This is no longer available in the quantity you want");
  }

  private Order repeated(UUID accountId, String key, String fingerprint) {
    record Request(String fingerprint, UUID orderId) {}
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
    return reader.get(earlier.orderId());
  }

  @Transactional
  public Order cancel(UUID orderId, UUID accountId) {
    reader.getOwn(orderId, accountId);
    if (!move(orderId, OrderStatus.HELD, OrderStatus.CANCELLED)) {
      throw ShopException.conflict("Only an unpaid order can be cancelled");
    }
    stock.release(picks(List.of(orderId)).get(orderId), orderId, "Order cancelled");
    announce("order.cancelled", orderId);
    return reader.get(orderId);
  }

  /** Hands one warehouse's parcel to the carrier. */
  @Transactional
  public Order ship(UUID orderId, String warehouse) {
    // The lock on the order keeps a refund from starting while a parcel leaves.
    if (lock(orderId) != OrderStatus.PAID) {
      throw ShopException.conflict("Only a paid order can be shipped");
    }
    int shipped =
        db.sql(
                """
                update parcels set shipped_at = :now
                where order_id = :order and warehouse = :warehouse and shipped_at is null
                """)
            .param("now", OffsetDateTime.now(clock))
            .param("order", orderId)
            .param("warehouse", warehouse)
            .update();
    if (shipped == 0) {
      throw ShopException.conflict("There is no parcel to ship from this warehouse");
    }
    stock.ship(
        picks(List.of(orderId)).get(orderId).stream()
            .filter(pick -> pick.warehouse().equals(warehouse))
            .toList(),
        orderId);
    if (parcels(orderId, false) == 0) {
      move(orderId, OrderStatus.PAID, OrderStatus.SHIPPED);
    }
    events.append(
        "parcel.shipped",
        orderId,
        Map.of("orderId", orderId, "warehouse", warehouse, "city", reader.get(orderId).city()));
    return reader.get(orderId);
  }

  /** First step of a refund: takes the order back and returns its stock to sale. */
  @Transactional
  public void startRefund(UUID orderId) {
    if (lock(orderId) != OrderStatus.PAID || parcels(orderId, true) > 0) {
      throw ShopException.conflict("Only a paid order that hasn't left yet can be refunded");
    }
    db.sql("update orders set status = 'REFUNDING', provider_called_at = :now where id = :id")
        .param("now", OffsetDateTime.now(clock))
        .param("id", orderId)
        .update();
    stock.release(picks(List.of(orderId)).get(orderId), orderId, "Order refunded");
  }

  private OrderStatus lock(UUID orderId) {
    return db.sql("select status from orders where id = :id for update")
        .param("id", orderId)
        .query(OrderStatus.class)
        .optional()
        .orElseThrow(() -> ShopException.notFound("Order"));
  }

  private int parcels(UUID orderId, boolean shipped) {
    return db.sql(
            """
            select count(*) from parcels
            where order_id = :order and (shipped_at is not null) = :shipped
            """)
        .param("order", orderId)
        .param("shipped", shipped)
        .query(Integer.class)
        .single();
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
      expiredOrders.increment(total);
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
    Map<UUID, List<Pick>> picks = picks(overdue);
    // All shelves of the whole batch at once, because locking order by order could deadlock.
    stock.lockShelves(
        picks.values().stream().flatMap(List::stream).map(Pick::productId).distinct().toList());
    for (UUID orderId : overdue) {
      move(orderId, OrderStatus.HELD, OrderStatus.EXPIRED);
      stock.release(picks.get(orderId), orderId, "Not paid in time");
      announce("order.expired", orderId);
    }
    return overdue.size();
  }

  private Map<UUID, List<Pick>> picks(List<UUID> orderIds) {
    record Row(UUID orderId, UUID productId, String warehouse, int quantity) {}
    return db
        .sql(
            """
            select order_id, product_id, warehouse, quantity from parcel_items
            where order_id in (:orders)
            """)
        .param("orders", orderIds)
        .query(Row.class)
        .list()
        .stream()
        .collect(
            Collectors.groupingBy(
                Row::orderId,
                Collectors.mapping(
                    row -> new Pick(row.productId(), row.warehouse(), row.quantity()),
                    Collectors.toList())));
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

  /** Writes an event that says enough about the order for others not to have to ask back. */
  @Transactional(propagation = Propagation.MANDATORY)
  public void announce(String type, UUID orderId) {
    Order order = reader.get(orderId);
    Map<String, Object> data = new HashMap<>();
    data.put("orderId", orderId);
    data.put("city", order.city());
    data.put("totalMinor", order.totalMinor());
    data.put("warehouses", order.parcels().stream().map(Order.Parcel::warehouse).toList());
    data.put(
        "lines",
        order.lines().stream()
            .map(
                line ->
                    Map.of(
                        "productId", line.productId(),
                        "name", line.productName(),
                        "quantity", line.quantity(),
                        "amountMinor", line.unitPriceMinor() * line.quantity()))
            .toList());
    events.append(type, orderId, data);
  }
}
