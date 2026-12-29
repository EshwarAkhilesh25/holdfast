package com.eshwarakhilesh.holdfast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.eshwarakhilesh.holdfast.accounts.AccountService;
import com.eshwarakhilesh.holdfast.orders.Order;
import com.eshwarakhilesh.holdfast.orders.OrderReader;
import com.eshwarakhilesh.holdfast.orders.OrderService;
import com.eshwarakhilesh.holdfast.orders.OrderService.Item;
import com.eshwarakhilesh.holdfast.orders.OrderStatus;
import com.eshwarakhilesh.holdfast.payments.PaymentGateway;
import com.eshwarakhilesh.holdfast.payments.PaymentService;
import com.eshwarakhilesh.holdfast.shared.ShopException;
import com.eshwarakhilesh.holdfast.stock.Product;
import com.eshwarakhilesh.holdfast.stock.StockService;

/** The rules that protect stock and money, including what happens when many people act at once. */
@SpringBootTest
class ShopTest {
  @Autowired private StockService stock;
  @Autowired private OrderService orders;
  @Autowired private OrderReader reader;
  @Autowired private PaymentService payments;
  @Autowired private AccountService accounts;
  @Autowired private JdbcClient db;
  @Autowired private AdjustableClock clock;
  @Autowired private RecordingGateway gateway;

  private UUID customer;

  @BeforeEach
  void setUp() {
    db.sql("truncate accounts, products, outbox, handled_events, failed_events cascade").update();
    clock.offset = Duration.ZERO;
    gateway.failNext = false;
    gateway.charges.clear();
    gateway.refunds.clear();
    customer = accounts.register(UUID.randomUUID() + "@example.com", "Asha", "long-enough");
  }

  /** After every test the movement log must explain the stock exactly. */
  @AfterEach
  void stockMatchesItsHistory() {
    long wrong =
        db.sql(
                """
                select count(*) from (
                  select 1 from stock s left join stock_movements m
                    on m.product_id = s.product_id and m.warehouse = s.warehouse
                  group by s.product_id, s.warehouse
                  having s.on_hand <> coalesce(sum(m.on_hand_change), 0)
                    or s.held <> coalesce(sum(m.held_change), 0)) mismatch
                """)
            .query(Long.class)
            .single();
    assertThat(wrong).isZero();
  }

  @Test
  void aHundredBuyersCannotOversellTenItems() throws Exception {
    Product product = product(10);

    List<Boolean> results = together(100, () -> succeeds(() -> order(product, 1)));

    assertThat(results.stream().filter(ok -> ok)).hasSize(10);
    assertThat(stock.get(product.id()).getAvailable()).isZero();
  }

  @Test
  void ordersWithTheSameProductsInOppositeSequenceDoNotDeadlock() throws Exception {
    Product a = product(500);
    Product b = product(500);
    List<Item> ab = List.of(new Item(a.id(), 1), new Item(b.id(), 1));
    List<Item> ba = List.of(new Item(b.id(), 1), new Item(a.id(), 1));

    List<Boolean> results =
        together(
            60,
            () ->
                succeeds(
                    () ->
                        orders.place(
                            customer,
                            UUID.randomUUID().toString(),
                            "Pune",
                            Math.random() < 0.5 ? ab : ba)));

    assertThat(results).doesNotContain(false);
  }

  @Test
  void anOrderIsAllOrNothing() {
    Product plenty = product(5);
    Product soldOut = product(0);

    assertThatThrownBy(
            () ->
                orders.place(
                    customer,
                    "key",
                    "Pune",
                    List.of(new Item(plenty.id(), 1), new Item(soldOut.id(), 1))))
        .isInstanceOf(ShopException.class)
        .hasMessageContaining("sold out");

    assertThat(stock.get(plenty.id()).getHeld()).isZero();
    // The key is free again, because the failed order left nothing behind.
    assertThat(orders.place(customer, "key", "Pune", List.of(new Item(plenty.id(), 1)))).isNotNull();
  }

  @Test
  void theSameRequestSentManyTimesMakesOneOrder() throws Exception {
    Product product = product(50);
    List<Item> items = List.of(new Item(product.id(), 2));

    List<UUID> ids = together(20, () -> orders.place(customer, "one-click", "Pune", items).id());

    assertThat(Set.copyOf(ids)).hasSize(1);
    assertThat(stock.get(product.id()).getHeld()).isEqualTo(2);
    assertThatThrownBy(
            () -> orders.place(
                    customer, "one-click", "Pune", List.of(new Item(product.id(), 3))))
        .hasMessageContaining("different order");
  }

  @Test
  void anOrderIsChargedOnceHoweverOftenPayIsPressed() throws Exception {
    Order order = order(product(5), 1);

    List<Boolean> results = together(10, () -> succeeds(() -> pay(order, "card")));

    assertThat(results.stream().filter(ok -> ok)).hasSize(1);
    assertThat(gateway.charges).hasSize(1);
    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.PAID);
  }

  @Test
  void anInterruptedPaymentIsFinishedWithoutChargingTwice() {
    Order order = order(product(5), 1);
    gateway.failNext = true;
    pay(order, "card");
    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.PAYING);
    assertThat(payments.finishInterrupted()).isZero();

    // Long past the hold time, but an order being paid must not expire.
    clock.offset = Duration.ofHours(1);
    assertThat(orders.expireOverdue()).isZero();
    assertThat(payments.finishInterrupted()).isEqualTo(1);

    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.PAID);
    assertThat(gateway.charges).hasSize(1);
  }

  @Test
  void aDeclinedPaymentCanBeRetried() {
    Order order = order(product(5), 1);

    assertThatThrownBy(() -> pay(order, "declined-card")).hasMessageContaining("declined");
    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.HELD);
    pay(order, "card");

    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.PAID);
  }

  @Test
  void unpaidOrdersExpireOnceAndGiveTheirStockBack() throws Exception {
    Product product = product(120);
    for (int i = 0; i < 120; i++) {
      order(product, 1);
    }
    clock.offset = Duration.ofHours(1);

    List<Integer> counts = together(4, orders::expireOverdue);
    int expired = counts.stream().mapToInt(Integer::intValue).sum() + orders.expireOverdue();

    assertThat(expired).isEqualTo(120);
    assertThat(stock.get(product.id()).getAvailable()).isEqualTo(120);
  }

  @Test
  void payingAndExpiringAtTheSameMomentHasOneWinner() throws Exception {
    for (int round = 0; round < 20; round++) {
      clock.offset = Duration.ZERO;
      Product product = product(1);
      Order order = order(product, 1);
      CountDownLatch start = new CountDownLatch(1);
      try (var executor = Executors.newFixedThreadPool(2)) {
        Future<Boolean> paid =
            executor.submit(
                () -> {
                  start.await();
                  return succeeds(() -> pay(order, "card"));
                });
        Future<?> expired =
            executor.submit(
                () -> {
                  start.await();
                  clock.offset = Duration.ofHours(1);
                  return orders.expireOverdue();
                });
        start.countDown();
        expired.get();
        OrderStatus status = paid.get() ? OrderStatus.PAID : OrderStatus.EXPIRED;
        orders.expireOverdue();
        assertThat(reader.get(order.id()).status()).isEqualTo(status);
        assertThat(stock.get(product.id()).getHeld()).isEqualTo(status == OrderStatus.PAID ? 1 : 0);
      }
    }
  }

  @Test
  void shippingTakesTheItemsOffTheShelf() {
    Product product = product(5);
    Order order = order(product, 2);
    assertThatThrownBy(() -> orders.ship(order.id(), "BLR")).hasMessageContaining("paid");
    pay(order, "card");

    orders.ship(order.id(), "BLR");

    assertThat(stock.get(product.id()).stock().get(0).onHand()).isEqualTo(3);
    assertThat(stock.get(product.id()).getHeld()).isZero();
    assertThatThrownBy(() -> orders.ship(order.id(), "BLR")).isInstanceOf(ShopException.class);
    assertThatThrownBy(() -> orders.cancel(order.id(), customer))
        .hasMessageContaining("unpaid");
  }

  @Test
  void anOrderIsSplitOverWarehousesOnlyWhenItMustBe() {
    Product product = product(3);
    stock.change(product.id(), "BOM", 4, "Delivery");

    Order near = order(product, 4);
    Order split = order(product, 3);

    // Pune is close to Mumbai, so one parcel comes from there and Bengaluru sends the rest.
    assertThat(near.parcels()).extracting(Order.Parcel::warehouse).containsExactly("BOM");
    assertThat(split.parcels()).extracting(Order.Parcel::warehouse).containsExactly("BLR");
    assertThat(stock.get(product.id()).getAvailable()).isZero();
  }

  @Test
  void parcelsShipOneByOne() {
    Product product = product(3);
    stock.change(product.id(), "BOM", 4, "Delivery");
    Order order = order(product, 6);
    pay(order, "card");
    assertThat(order.parcels()).hasSize(2);

    assertThat(orders.ship(order.id(), "BOM").status()).isEqualTo(OrderStatus.PAID);
    assertThatThrownBy(() -> orders.ship(order.id(), "BOM")).isInstanceOf(ShopException.class);
    assertThatThrownBy(() -> payments.refund(order.id())).hasMessageContaining("left");
    assertThat(orders.ship(order.id(), "BLR").status()).isEqualTo(OrderStatus.SHIPPED);
  }

  @Test
  void aRefundReturnsMoneyAndStockOnce() throws Exception {
    Product product = product(5);
    Order order = order(product, 2);
    assertThatThrownBy(() -> payments.refund(order.id())).isInstanceOf(ShopException.class);
    pay(order, "card");

    List<Boolean> results =
        together(
            8,
            () ->
                succeeds(
                    () -> {
                      payments.refund(order.id());
                      return null;
                    }));

    assertThat(results.stream().filter(ok -> ok)).hasSize(1);
    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
    assertThat(stock.get(product.id()).getAvailable()).isEqualTo(5);
  }

  @Test
  void anInterruptedRefundIsFinished() {
    Order order = order(product(5), 1);
    pay(order, "card");
    gateway.failNext = true;
    payments.refund(order.id());
    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.REFUNDING);

    clock.offset = Duration.ofMinutes(5);
    payments.finishInterrupted();

    assertThat(reader.get(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
    assertThat(gateway.refunds).hasSize(1);
  }

  @Test
  void refundingAndShippingAtTheSameMomentHasOneWinner() throws Exception {
    for (int round = 0; round < 15; round++) {
      Product product = product(1);
      Order order = order(product, 1);
      pay(order, "card");
      java.util.concurrent.atomic.AtomicInteger turn =
          new java.util.concurrent.atomic.AtomicInteger();

      List<Boolean> results =
          together(
              2,
              () ->
                  succeeds(
                      () -> {
                        if (turn.getAndIncrement() == 0) {
                          payments.refund(order.id());
                        } else {
                          orders.ship(order.id(), "BLR");
                        }
                        return null;
                      }));

      assertThat(results).containsExactlyInAnyOrder(true, false);
      assertThat(stock.get(product.id()).getHeld()).isZero();
    }
  }

  @Test
  void cancellingReleasesTheStock() {
    Product product = product(5);
    Order order = order(product, 5);

    orders.cancel(order.id(), customer);

    assertThat(stock.get(product.id()).getAvailable()).isEqualTo(5);
    assertThatThrownBy(() -> pay(order, "card")).isInstanceOf(ShopException.class);
  }

  @Test
  void aPriceChangeDoesNotTouchExistingOrders() {
    Product product = product(5);
    Order order = order(product, 2);

    stock.edit(product.id(), "New name", "", "Tools", 1);

    assertThat(reader.get(order.id()).totalMinor()).isEqualTo(2 * 49_900);
    assertThat(reader.get(order.id()).lines().get(0).productName()).isEqualTo(product.name());
  }

  @Test
  void heldStockCannotBeRemovedAndTheDatabaseAgrees() {
    Product product = product(5);
    order(product, 4);

    assertThatThrownBy(() -> stock.change(product.id(), "BLR", -2, "Broken"))
        .hasMessageContaining("Only 1");
    assertThatThrownBy(
            () ->
                db.sql("update stock set held = on_hand + 1 where product_id = ?")
                    .param(product.id())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private Product product(int quantity) {
    String sku = UUID.randomUUID().toString().substring(0, 23);
    Product product = stock.add(sku, "Item " + sku, "", "Tools", 49_900);
    return quantity == 0 ? product : stock.change(product.id(), "BLR", quantity, "Delivery");
  }

  private Order order(Product product, int quantity) {
    return orders.place(
        customer, UUID.randomUUID().toString(), "Pune", List.of(new Item(product.id(), quantity)));
  }

  private Void pay(Order order, String method) {
    payments.pay(order.id(), method);
    return null;
  }

  private static boolean succeeds(Callable<?> action) throws Exception {
    try {
      action.call();
      return true;
    } catch (ShopException e) {
      return false;
    }
  }

  private static <T> List<T> together(int times, Callable<T> action) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(times)) {
      List<Future<T>> futures = new ArrayList<>();
      for (int i = 0; i < times; i++) {
        futures.add(
            executor.submit(
                () -> {
                  start.await();
                  return action.call();
                }));
      }
      start.countDown();
      List<T> results = new ArrayList<>();
      for (Future<T> future : futures) {
        results.add(future.get());
      }
      return results;
    }
  }

  /** Real time plus an offset, so tests can jump ahead instead of waiting. */
  static class AdjustableClock extends Clock {
    volatile Duration offset = Duration.ZERO;

    @Override
    public Instant instant() {
      return Instant.now().plus(offset);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      throw new UnsupportedOperationException();
    }
  }

  /** Behaves like a provider that charges and then loses the connection before answering. */
  static class RecordingGateway implements PaymentGateway {
    final Map<String, String> charges = new ConcurrentHashMap<>();
    final Set<String> refunds = ConcurrentHashMap.newKeySet();
    volatile boolean failNext;

    @Override
    public void refund(String reference) {
      refunds.add(reference);
      if (failNext) {
        failNext = false;
        throw new IllegalStateException("connection lost");
      }
    }

    @Override
    public Result charge(UUID orderId, int attempt, long amountMinor, String method) {
      if (method.equals("declined-card")) {
        return new Result(null);
      }
      String reference =
          charges.computeIfAbsent(orderId + "/" + attempt, key -> UUID.randomUUID().toString());
      if (failNext) {
        failNext = false;
        throw new IllegalStateException("connection lost");
      }
      return new Result(reference);
    }
  }

  @TestConfiguration
  static class Doubles {
    @Bean
    @Primary
    AdjustableClock adjustableClock() {
      return new AdjustableClock();
    }

    @Bean
    @Primary
    RecordingGateway recordingGateway() {
      return new RecordingGateway();
    }
  }
}
