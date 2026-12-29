package com.eshwarakhilesh.holdfast.orders;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import com.eshwarakhilesh.holdfast.shared.PageOf;
import com.eshwarakhilesh.holdfast.shared.PageRequest;
import com.eshwarakhilesh.holdfast.shared.ShopException;

/** Reads orders. However many there are, it takes three queries: orders, lines and parcels. */
@Component
public class OrderReader {
  private final JdbcClient db;

  OrderReader(JdbcClient db) {
    this.db = db;
  }

  public Order get(UUID orderId) {
    return load("where o.id = :id", Map.of("id", orderId)).stream()
        .findFirst()
        .orElseThrow(() -> ShopException.notFound("Order"));
  }

  /** Someone else's order is reported as missing, so ids cannot be probed. */
  public Order getOwn(UUID orderId, UUID accountId) {
    Order order = get(orderId);
    if (!order.accountId().equals(accountId)) {
      throw ShopException.notFound("Order");
    }
    return order;
  }

  public PageOf<Order> listOwn(UUID accountId, PageRequest page) {
    return list("where o.account_id = :account", Map.of("account", accountId), page);
  }

  public PageOf<Order> listAll(OrderStatus status, PageRequest page) {
    return status == null
        ? list("", Map.of(), page)
        : list("where o.status = :status", Map.of("status", status.name()), page);
  }

  private PageOf<Order> list(String where, Map<String, ?> parameters, PageRequest page) {
    Map<String, Object> all = new HashMap<>(parameters);
    long total =
        db.sql("select count(*) from orders o " + where).params(all).query(Long.class).single();
    all.put("size", page.size());
    all.put("offset", page.offset());
    return new PageOf<>(
        load(where + " order by o.created_at desc, o.id limit :size offset :offset", all), total);
  }

  private List<Order> load(String rest, Map<String, ?> parameters) {
    record Head(
        UUID id,
        UUID accountId,
        String customer,
        String city,
        String status,
        long totalMinor,
        OffsetDateTime heldUntil,
        OffsetDateTime createdAt) {}
    List<Head> heads =
        db.sql(
                """
                select o.id, o.account_id, a.name as customer, o.city, o.status, o.total_minor,
                  o.held_until, o.created_at
                from orders o join accounts a on a.id = o.account_id
                """
                    + rest)
            .params(parameters)
            .query(Head.class)
            .list();
    if (heads.isEmpty()) {
      return List.of();
    }
    List<UUID> ids = heads.stream().map(Head::id).toList();
    Map<UUID, List<Order.Line>> lines = lines(ids);
    Map<UUID, List<Order.Parcel>> parcels = parcels(ids);
    return heads.stream()
        .map(
            head ->
                new Order(
                    head.id(),
                    head.accountId(),
                    head.customer(),
                    head.city(),
                    OrderStatus.valueOf(head.status()),
                    head.totalMinor(),
                    head.heldUntil(),
                    head.createdAt(),
                    lines.getOrDefault(head.id(), List.of()),
                    parcels.getOrDefault(head.id(), List.of())))
        .toList();
  }

  private Map<UUID, List<Order.Line>> lines(List<UUID> orderIds) {
    record Row(
        UUID orderId, UUID productId, String productName, long unitPriceMinor, int quantity) {}
    return db
        .sql(
            """
            select order_id, product_id, product_name, unit_price_minor, quantity
            from order_lines where order_id in (:orders) order by product_name
            """)
        .param("orders", orderIds)
        .query(Row.class)
        .list()
        .stream()
        .collect(
            Collectors.groupingBy(
                Row::orderId,
                Collectors.mapping(
                    row ->
                        new Order.Line(
                            row.productId(),
                            row.productName(),
                            row.unitPriceMinor(),
                            row.quantity()),
                    Collectors.toList())));
  }

  private Map<UUID, List<Order.Parcel>> parcels(List<UUID> orderIds) {
    record Row(
        UUID orderId,
        String warehouse,
        int deliveryDays,
        OffsetDateTime shippedAt,
        UUID productId,
        int quantity) {}
    Map<UUID, Map<String, List<Row>>> rows =
        db
            .sql(
                """
                select p.order_id, p.warehouse, p.delivery_days, p.shipped_at,
                  i.product_id, i.quantity
                from parcels p join parcel_items i using (order_id, warehouse)
                where p.order_id in (:orders) order by p.warehouse, i.product_id
                """)
            .param("orders", orderIds)
            .query(Row.class)
            .list()
            .stream()
            .collect(
                Collectors.groupingBy(
                    Row::orderId,
                    Collectors.groupingBy(
                        Row::warehouse, java.util.TreeMap::new, Collectors.toList())));
    Map<UUID, List<Order.Parcel>> result = new HashMap<>();
    rows.forEach(
        (orderId, byWarehouse) ->
            result.put(
                orderId,
                byWarehouse.values().stream()
                    .map(
                        items ->
                            new Order.Parcel(
                                items.get(0).warehouse(),
                                items.get(0).deliveryDays(),
                                items.get(0).shippedAt(),
                                items.stream()
                                    .map(row -> new Order.Content(row.productId(), row.quantity()))
                                    .toList()))
                    .toList()));
    return result;
  }
}
