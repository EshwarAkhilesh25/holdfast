package com.eshwarakhilesh.holdfast.analytics;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import com.eshwarakhilesh.holdfast.HoldfastProperties;

/** Everything the control room shows, in one answer. */
@RestController
class ControlRoomController {
  record Totals(
      long revenueMinor, int orders, int parcelsToShip, int waitingForPayment, long unsentEvents) {}

  record Minute(OffsetDateTime minute, int orders, long revenueMinor) {}

  record Bestseller(UUID id, String name, long units, long revenueMinor) {}

  record WarehouseLoad(String warehouse, long onHand, long held, int parcelsToShip) {}

  record LowStock(UUID id, String name, int available) {}

  record ControlRoom(
      Totals totals,
      List<Minute> minutes,
      List<Bestseller> bestsellers,
      List<WarehouseLoad> warehouses,
      List<LowStock> lowStock,
      boolean simulationsEnabled) {}

  private final JdbcClient db;
  private final HoldfastProperties properties;

  ControlRoomController(JdbcClient db, HoldfastProperties properties) {
    this.db = db;
    this.properties = properties;
  }

  @GetMapping("/api/admin/control-room")
  ControlRoom show() {
    return new ControlRoom(
        db.sql(
                """
                select
                  (select coalesce(sum(revenue_minor), 0)::bigint from sales_by_minute
                    where minute > now() - interval '24 hours') as revenue_minor,
                  (select coalesce(sum(orders), 0)::int from sales_by_minute
                    where minute > now() - interval '24 hours') as orders,
                  (select count(*)::int from parcels p join orders o on o.id = p.order_id
                    where o.status = 'PAID' and p.shipped_at is null) as parcels_to_ship,
                  (select count(*)::int from orders
                    where status in ('HELD', 'PAYING')) as waiting_for_payment,
                  (select count(*) from outbox where sent_at is null) as unsent_events
                """)
            .query(Totals.class)
            .single(),
        db.sql(
                """
                select g.minute, coalesce(s.orders, 0) as orders,
                  coalesce(s.revenue_minor, 0) as revenue_minor
                from generate_series(date_trunc('minute', now()) - interval '29 minutes',
                  date_trunc('minute', now()), interval '1 minute') as g(minute)
                left join sales_by_minute s on s.minute = g.minute order by g.minute
                """)
            .query(Minute.class)
            .list(),
        db.sql(
                """
                select p.id, p.name, s.units, s.revenue_minor
                from sales_by_product s join products p on p.id = s.product_id
                where s.units > 0 order by s.units desc, p.name limit 6
                """)
            .query(Bestseller.class)
            .list(),
        db.sql(
                """
                select w.code as warehouse, coalesce(sum(s.on_hand), 0)::bigint as on_hand,
                  coalesce(sum(s.held), 0)::bigint as held,
                  (select count(*)::int from parcels p join orders o on o.id = p.order_id
                    where p.warehouse = w.code and o.status = 'PAID' and p.shipped_at is null)
                    as parcels_to_ship
                from warehouses w left join stock s on s.warehouse = w.code
                group by w.code order by w.code
                """)
            .query(WarehouseLoad.class)
            .list(),
        db.sql(
                """
                select p.id, p.name, sum(s.on_hand - s.held)::int as available
                from products p join stock s on s.product_id = p.id
                group by p.id having sum(s.on_hand - s.held) <= 10
                order by available, p.name limit 6
                """)
            .query(LowStock.class)
            .list(),
        properties.simulationsEnabled());
  }
}
