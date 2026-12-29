package com.eshwarakhilesh.holdfast.payments;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.eshwarakhilesh.holdfast.HoldfastProperties;
import com.eshwarakhilesh.holdfast.orders.OrderService;
import com.eshwarakhilesh.holdfast.shared.ShopException;

/**
 * Takes and returns money in three separate steps: claim the order, call the provider, record the
 * result.
 *
 * <p>No database transaction is open during the call, because a slow provider would otherwise hold
 * locks and connections. If the application stops between the steps, the order stays in PAYING or
 * REFUNDING and {@link #finishInterrupted} repeats the call, which cannot move money twice.
 */
@Service
public class PaymentService {
  private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

  private record Call(
      UUID id,
      String status,
      int paymentAttempt,
      long totalMinor,
      String paymentMethod,
      String paymentReference) {}

  private static final String CALL =
      "returning id, status, payment_attempt, total_minor, payment_method, payment_reference";

  private final JdbcClient db;
  private final PaymentGateway gateway;
  private final OrderService orders;
  private final HoldfastProperties properties;
  private final Clock clock;
  private final TransactionTemplate transaction;
  private final MeterRegistry metrics;

  PaymentService(
      JdbcClient db,
      PaymentGateway gateway,
      OrderService orders,
      HoldfastProperties properties,
      Clock clock,
      PlatformTransactionManager transactions,
      MeterRegistry metrics) {
    this.db = db;
    this.gateway = gateway;
    this.orders = orders;
    this.properties = properties;
    this.clock = clock;
    this.transaction = new TransactionTemplate(transactions);
    this.metrics = metrics;
  }

  /** Afterwards the order is PAID, or still PAYING if the provider gave no answer. */
  public void pay(UUID orderId, String method) {
    Call call =
        db.sql(
                """
                update orders
                set status = 'PAYING', payment_attempt = payment_attempt + 1,
                  payment_method = :method, provider_called_at = :now
                where id = :id and status = 'HELD' and held_until > :now
                """
                    + CALL)
            .param("id", orderId)
            .param("method", method)
            .param("now", OffsetDateTime.now(clock))
            .query(Call.class)
            .optional()
            .orElseThrow(
                () -> ShopException.conflict("This order can't be paid any more. Reload the page"));
    boolean accepted;
    try {
      accepted = charge(call);
    } catch (RuntimeException e) {
      log.warn("No answer for payment of order {}, it will be repeated", orderId, e);
      return;
    }
    if (!accepted) {
      throw new ShopException(
          HttpStatus.PAYMENT_REQUIRED, "The payment was declined. Try another way to pay");
    }
  }

  /** Afterwards the order is REFUNDED, or still REFUNDING if the provider gave no answer. */
  public void refund(UUID orderId) {
    orders.startRefund(orderId);
    String reference =
        db.sql("select payment_reference from orders where id = :id")
            .param("id", orderId)
            .query(String.class)
            .single();
    try {
      payBack(orderId, reference);
    } catch (RuntimeException e) {
      log.warn("No answer for refund of order {}, it will be repeated", orderId, e);
    }
  }

  /** Repeats calls whose outcome was never recorded. Returns how many were settled. */
  public int finishInterrupted() {
    OffsetDateTime now = OffsetDateTime.now(clock);
    // Moving the time forward claims the call, so another server does not repeat it too.
    List<Call> interrupted =
        db.sql(
                """
                update orders set provider_called_at = :now
                where id in (
                  select id from orders
                  where status in ('PAYING', 'REFUNDING') and provider_called_at <= :before
                  order by provider_called_at limit 20
                  for update skip locked)
                """
                    + CALL)
            .param("now", now)
            .param("before", now.minus(properties.paymentTimeout()))
            .query(Call.class)
            .list();
    int settled = 0;
    for (Call call : interrupted) {
      try {
        if (call.status().equals("PAYING")) {
          charge(call);
        } else {
          payBack(call.id(), call.paymentReference());
        }
        settled++;
      } catch (RuntimeException e) {
        log.warn("Still no answer from the provider for order {}", call.id(), e);
      }
    }
    return settled;
  }

  private boolean charge(Call call) {
    PaymentGateway.Result result =
        gateway.charge(
            call.id(), call.paymentAttempt(), call.totalMinor(), call.paymentMethod());
    transaction.executeWithoutResult(
        status -> {
          int changed =
              db.sql(
                      """
                      update orders set status = :status, payment_reference = :reference
                      where id = :id and status = 'PAYING' and payment_attempt = :attempt
                      """)
                  .param("status", result.accepted() ? "PAID" : "HELD")
                  .param("reference", result.reference(), java.sql.Types.VARCHAR)
                  .param("id", call.id())
                  .param("attempt", call.paymentAttempt())
                  .update();
          if (changed == 1 && result.accepted()) {
            orders.announce("order.paid", call.id());
          }
        });
    metrics
        .counter("holdfast.payments", "result", result.accepted() ? "accepted" : "declined")
        .increment();
    return result.accepted();
  }

  private void payBack(UUID orderId, String reference) {
    gateway.refund(reference);
    transaction.executeWithoutResult(
        status -> {
          int changed =
              db.sql(
                      """
                      update orders set status = 'REFUNDED'
                      where id = :id and status = 'REFUNDING'
                      """)
                  .param("id", orderId)
                  .update();
          if (changed == 1) {
            orders.announce("order.refunded", orderId);
          }
        });
  }
}
