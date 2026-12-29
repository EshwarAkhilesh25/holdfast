package com.eshwarakhilesh.holdfast.orders;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Numbers for the back office. */
@RestController
class SummaryController {
  record LowStock(UUID id, String name, int available) {}

  record Totals(long paidLastDayMinor, int toShip, int waitingForPayment) {}

  record Summary(Totals totals, List<LowStock> lowStock) {}

  private final JdbcClient db;

  SummaryController(JdbcClient db) {
    this.db = db;
  }

  @GetMapping("/api/admin/summary")
  Summary summary() {
    Totals totals =
        db.sql(
                """
                select
                  coalesce(sum(total_minor) filter (
                    where status in ('PAID', 'SHIPPED')
                      and created_at > now() - interval '24 hours'), 0)::bigint as paid_last_day_minor,
                  count(*) filter (where status = 'PAID')::int as to_ship,
                  count(*) filter (where status in ('HELD', 'PAYING'))::int as waiting_for_payment
                from orders
                """)
            .query(Totals.class)
            .single();
    List<LowStock> lowStock =
        db.sql(
                """
                select id, name, on_hand - held as available from products
                where on_hand - held <= 5 order by on_hand - held, name limit 10
                """)
            .query(LowStock.class)
            .list();
    return new Summary(totals, lowStock);
  }
}
