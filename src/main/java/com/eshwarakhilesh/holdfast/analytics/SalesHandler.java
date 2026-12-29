package com.eshwarakhilesh.holdfast.analytics;

import java.time.temporal.ChronoUnit;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import com.eshwarakhilesh.holdfast.events.Event;
import com.eshwarakhilesh.holdfast.events.EventHandler;

/**
 * Keeps the sales figures. The control room can then read them at once, however many orders there
 * are, and counting never slows down the checkout.
 */
@Component
class SalesHandler implements EventHandler {
  private static class Sum {
    int count;
    long revenueMinor;
  }

  private final JdbcClient db;

  SalesHandler(JdbcClient db) {
    this.db = db;
  }

  @Override
  public String name() {
    return "sales";
  }

  @Override
  public void handle(List<Event> events) {
    // Sorted, so that two servers update the rows in the same sequence.
    Map<OffsetDateTime, Sum> minutes = new TreeMap<>();
    Map<UUID, Sum> products = new TreeMap<>();
    for (Event event : events) {
      int sign =
          switch (event.type()) {
            case "order.paid" -> 1;
            case "order.refunded" -> -1;
            default -> 0;
          };
      if (sign == 0) {
        continue;
      }
      Sum minute =
          minutes.computeIfAbsent(
              event.createdAt().truncatedTo(ChronoUnit.MINUTES), key -> new Sum());
      minute.count += sign;
      minute.revenueMinor += sign * number(event.data(), "totalMinor");
      for (Object line : (List<?>) event.data().get("lines")) {
        Map<?, ?> values = (Map<?, ?>) line;
        Sum product =
            products.computeIfAbsent(
                UUID.fromString((String) values.get("productId")), key -> new Sum());
        product.count += sign * (int) number(values, "quantity");
        product.revenueMinor += sign * number(values, "amountMinor");
      }
    }
    minutes.forEach(
        (minute, sum) ->
            db.sql(
                    """
                    insert into sales_by_minute as s (minute, orders, revenue_minor)
                    values (:minute, :count, :revenue)
                    on conflict (minute) do update set orders = s.orders + excluded.orders,
                      revenue_minor = s.revenue_minor + excluded.revenue_minor
                    """)
                .param("minute", minute)
                .param("count", sum.count)
                .param("revenue", sum.revenueMinor)
                .update());
    products.forEach(
        (product, sum) ->
            db.sql(
                    """
                    insert into sales_by_product as s (product_id, units, revenue_minor)
                    values (:product, :count, :revenue)
                    on conflict (product_id) do update set units = s.units + excluded.units,
                      revenue_minor = s.revenue_minor + excluded.revenue_minor
                    """)
                .param("product", product)
                .param("count", sum.count)
                .param("revenue", sum.revenueMinor)
                .update());
  }

  private static long number(Map<?, ?> values, String name) {
    return ((Number) values.get(name)).longValue();
  }
}
