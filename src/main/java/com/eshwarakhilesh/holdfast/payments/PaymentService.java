package com.eshwarakhilesh.holdfast.payments;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import com.eshwarakhilesh.holdfast.HoldfastProperties;
import com.eshwarakhilesh.holdfast.shared.ShopException;

/**
 * Pays for orders in three separate steps: claim the order, call the provider, record the result.
 *
 * <p>No database transaction is open during the call, because a slow provider would otherwise hold
 * locks and connections. If the application stops between the steps, the order stays in PAYING and
 * {@link #finishInterrupted} repeats the call with the same attempt number, which cannot charge
 * twice.
 */
@Service
public class PaymentService {
  private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

  private record Attempt(UUID id, int paymentAttempt, long totalMinor, String paymentMethod) {}

  private final JdbcClient db;
  private final PaymentGateway gateway;
  private final HoldfastProperties properties;
  private final Clock clock;

  PaymentService(
      JdbcClient db, PaymentGateway gateway, HoldfastProperties properties, Clock clock) {
    this.db = db;
    this.gateway = gateway;
    this.properties = properties;
    this.clock = clock;
  }

  /** Afterwards the order is PAID, or still PAYING if the provider gave no answer. */
  public void pay(UUID orderId, String method) {
    Attempt attempt =
        db.sql(
                """
                update orders
                set status = 'PAYING', payment_attempt = payment_attempt + 1,
                  payment_method = :method, payment_started_at = :now
                where id = :id and status = 'HELD' and held_until > :now
                returning id, payment_attempt, total_minor, payment_method
                """)
            .param("id", orderId)
            .param("method", method)
            .param("now", OffsetDateTime.now(clock))
            .query(Attempt.class)
            .optional()
            .orElseThrow(
                () -> ShopException.conflict("This order can't be paid any more. Reload the page"));
    PaymentGateway.Result result;
    try {
      result = charge(attempt);
    } catch (RuntimeException e) {
      log.warn("No answer for payment of order {}, it will be repeated", orderId, e);
      return;
    }
    settle(attempt, result);
    if (!result.accepted()) {
      throw new ShopException(
          HttpStatus.PAYMENT_REQUIRED, "The payment was declined. Try another way to pay");
    }
  }

  /** Repeats payments whose outcome was never recorded. Returns how many were settled. */
  public int finishInterrupted() {
    OffsetDateTime now = OffsetDateTime.now(clock);
    // Moving the start time forward claims the payment, so another server does not take it too.
    List<Attempt> interrupted =
        db.sql(
                """
                update orders set payment_started_at = :now
                where id in (
                  select id from orders
                  where status = 'PAYING' and payment_started_at <= :before
                  order by payment_started_at limit 20
                  for update skip locked)
                returning id, payment_attempt, total_minor, payment_method
                """)
            .param("now", now)
            .param("before", now.minus(properties.paymentTimeout()))
            .query(Attempt.class)
            .list();
    int settled = 0;
    for (Attempt attempt : interrupted) {
      try {
        settle(attempt, charge(attempt));
        settled++;
      } catch (RuntimeException e) {
        log.warn("Still no answer for payment of order {}", attempt.id(), e);
      }
    }
    return settled;
  }

  private PaymentGateway.Result charge(Attempt attempt) {
    return gateway.charge(
        attempt.id(), attempt.paymentAttempt(), attempt.totalMinor(), attempt.paymentMethod());
  }

  private void settle(Attempt attempt, PaymentGateway.Result result) {
    db.sql(
            """
            update orders set status = :status, payment_reference = :reference
            where id = :id and status = 'PAYING' and payment_attempt = :attempt
            """)
        .param("status", result.accepted() ? "PAID" : "HELD")
        .param("reference", result.reference(), java.sql.Types.VARCHAR)
        .param("id", attempt.id())
        .param("attempt", attempt.paymentAttempt())
        .update();
  }
}
