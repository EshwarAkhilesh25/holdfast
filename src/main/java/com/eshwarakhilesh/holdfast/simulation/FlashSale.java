package com.eshwarakhilesh.holdfast.simulation;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import com.eshwarakhilesh.holdfast.HoldfastProperties;
import com.eshwarakhilesh.holdfast.accounts.AccountService;
import com.eshwarakhilesh.holdfast.live.LiveFeed;
import com.eshwarakhilesh.holdfast.orders.Order;
import com.eshwarakhilesh.holdfast.orders.OrderService;
import com.eshwarakhilesh.holdfast.payments.PaymentService;
import com.eshwarakhilesh.holdfast.shared.ShopException;
import com.eshwarakhilesh.holdfast.shipping.Places;
import com.eshwarakhilesh.holdfast.stock.Product;
import com.eshwarakhilesh.holdfast.stock.StockService;

/**
 * Sends a crowd of buyers after one product through the same code as real orders, and checks
 * afterwards that nothing was sold twice.
 */
@Service
public class FlashSale {
  private static final Logger log = LoggerFactory.getLogger(FlashSale.class);
  private static final int AT_ONCE = 200;

  /** {@code verdict} is null while the sale is running. */
  public record Progress(
      String product,
      int buyers,
      int arrived,
      int ordered,
      int paid,
      int declined,
      int walkedAway,
      int soldOut,
      int failed,
      long milliseconds,
      double p50,
      double p95,
      double p99,
      int stockBefore,
      Verdict verdict) {}

  /** {@code ledgerErrors} counts shelves whose movements do not add up to their stock. */
  public record Verdict(int unitsOrdered, int stockAfter, int oversold, int ledgerErrors) {}

  private static class Run {
    final Product product;
    final int buyers;
    final int stockBefore;
    final long start = System.nanoTime();
    final AtomicInteger arrived = new AtomicInteger();
    final AtomicInteger ordered = new AtomicInteger();
    final AtomicInteger paid = new AtomicInteger();
    final AtomicInteger declined = new AtomicInteger();
    final AtomicInteger walkedAway = new AtomicInteger();
    final AtomicInteger soldOut = new AtomicInteger();
    final AtomicInteger failed = new AtomicInteger();
    final double[] durations;
    volatile long end;
    volatile Verdict verdict;

    Run(Product product, int buyers) {
      this.product = product;
      this.buyers = buyers;
      this.stockBefore = product.getAvailable();
      this.durations = new double[buyers];
    }

    Progress progress() {
      double[] sorted =
          Arrays.stream(durations.clone()).filter(duration -> duration > 0).sorted().toArray();
      return new Progress(
          product.name(),
          buyers,
          arrived.get(),
          ordered.get(),
          paid.get(),
          declined.get(),
          walkedAway.get(),
          soldOut.get(),
          failed.get(),
          ((end == 0 ? System.nanoTime() : end) - start) / 1_000_000,
          percentile(sorted, 0.50),
          percentile(sorted, 0.95),
          percentile(sorted, 0.99),
          stockBefore,
          verdict);
    }

    private static double percentile(double[] sorted, double share) {
      return sorted.length == 0
          ? 0
          : sorted[(int) Math.min(sorted.length - 1, Math.floor(share * sorted.length))];
    }
  }

  private final OrderService orders;
  private final PaymentService payments;
  private final StockService stock;
  private final AccountService accounts;
  private final Places places;
  private final LiveFeed live;
  private final JdbcClient db;
  private final HoldfastProperties properties;
  private final AtomicReference<Run> current = new AtomicReference<>();

  FlashSale(
      OrderService orders,
      PaymentService payments,
      StockService stock,
      AccountService accounts,
      Places places,
      LiveFeed live,
      JdbcClient db,
      HoldfastProperties properties) {
    this.orders = orders;
    this.payments = payments;
    this.stock = stock;
    this.accounts = accounts;
    this.places = places;
    this.live = live;
    this.db = db;
    this.properties = properties;
  }

  /** Starts in the background. Progress goes to the live feed. */
  public Progress start(UUID productId, int buyers) {
    if (!properties.simulationsEnabled()) {
      throw new ShopException(HttpStatus.FORBIDDEN, "Simulations are switched off here");
    }
    Run run = new Run(stock.get(productId), buyers);
    Run previous = current.get();
    if ((previous != null && previous.verdict == null) || !current.compareAndSet(previous, run)) {
      throw ShopException.conflict("A flash sale is already running");
    }
    Thread.startVirtualThread(() -> run(run));
    return run.progress();
  }

  public Progress latest() {
    Run run = current.get();
    return run == null ? null : run.progress();
  }

  private void run(Run run) {
    Thread reporter =
        Thread.startVirtualThread(
            () -> {
              while (run.verdict == null) {
                live.toAdministrators("simulation", run.progress());
                try {
                  Thread.sleep(200);
                } catch (InterruptedException e) {
                  return;
                }
              }
            });
    try {
      UUID crowd = crowdAccount();
      List<String> cities = places.cities().stream().map(Places.City::name).toList();
      Semaphore door = new Semaphore(AT_ONCE);
      try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
        for (int i = 0; i < run.buyers; i++) {
          int number = i;
          threads.submit(
              () -> {
                door.acquire();
                try {
                  buy(run, number, crowd, cities);
                } finally {
                  door.release();
                }
                return null;
              });
        }
      }
    } catch (RuntimeException e) {
      log.error("The flash sale broke off", e);
    } finally {
      run.end = System.nanoTime();
      run.verdict = check(run);
      reporter.interrupt();
      live.toAdministrators("simulation", run.progress());
    }
  }

  private void buy(Run run, int number, UUID crowd, List<String> cities) {
    var random = ThreadLocalRandom.current();
    run.arrived.incrementAndGet();
    long start = System.nanoTime();
    Order order;
    try {
      order =
          orders.place(
              crowd,
              UUID.randomUUID().toString(),
              cities.get(random.nextInt(cities.size())),
              List.of(new OrderService.Item(run.product.id(), 1)));
      run.ordered.incrementAndGet();
    } catch (ShopException e) {
      run.soldOut.incrementAndGet();
      return;
    } catch (RuntimeException e) {
      log.warn("A simulated buyer failed", e);
      run.failed.incrementAndGet();
      return;
    } finally {
      run.durations[number] = (System.nanoTime() - start) / 1e6;
    }
    // Out of ten buyers, eight pay, one has a bad card and one closes the page.
    int mood = random.nextInt(10);
    if (mood == 0) {
      run.walkedAway.incrementAndGet();
      return;
    }
    try {
      payments.pay(order.id(), mood == 1 ? "declined-card" : "card");
      run.paid.incrementAndGet();
    } catch (ShopException e) {
      run.declined.incrementAndGet();
    } catch (RuntimeException e) {
      log.warn("A simulated payment failed", e);
      run.failed.incrementAndGet();
    }
  }

  private Verdict check(Run run) {
    int ledgerErrors =
        db.sql(
                """
                select count(*)::int from (
                  select 1 from stock s left join stock_movements m
                    on m.product_id = s.product_id and m.warehouse = s.warehouse
                  where s.product_id = :id
                  group by s.product_id, s.warehouse
                  having s.on_hand <> coalesce(sum(m.on_hand_change), 0)
                    or s.held <> coalesce(sum(m.held_change), 0)) wrong
                """)
            .param("id", run.product.id())
            .query(Integer.class)
            .single();
    int ordered = run.ordered.get();
    return new Verdict(
        ordered,
        stock.get(run.product.id()).getAvailable(),
        Math.max(0, ordered - run.stockBefore),
        ledgerErrors);
  }

  /** All simulated orders belong to one account that nobody can sign in to. */
  private UUID crowdAccount() {
    String email = "flash-sale@simulation.invalid";
    return db.sql("select id from accounts where email = :email")
        .param("email", email)
        .query(UUID.class)
        .optional()
        .orElseGet(
            () -> {
              byte[] password = new byte[24];
              new SecureRandom().nextBytes(password);
              return accounts.register(
                  email, "Simulated buyer", java.util.HexFormat.of().formatHex(password));
            });
  }
}
