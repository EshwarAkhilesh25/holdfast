package com.eshwarakhilesh.holdfast;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import com.eshwarakhilesh.holdfast.events.EventRelay;
import com.eshwarakhilesh.holdfast.live.LiveFeed;
import com.eshwarakhilesh.holdfast.orders.OrderService;
import com.eshwarakhilesh.holdfast.payments.PaymentService;

/** Background work. Every job is safe to run on several servers at once. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "holdfast.jobs-enabled", matchIfMissing = true)
class Jobs {
  private final OrderService orders;
  private final PaymentService payments;
  private final EventRelay relay;
  private final LiveFeed live;

  Jobs(OrderService orders, PaymentService payments, EventRelay relay, LiveFeed live) {
    this.orders = orders;
    this.payments = payments;
    this.relay = relay;
    this.live = live;
  }

  @Scheduled(fixedDelayString = "${holdfast.job-interval}")
  void expireUnpaidOrders() {
    orders.expireOverdue();
  }

  @Scheduled(fixedDelayString = "${holdfast.job-interval}")
  void finishInterruptedPayments() {
    payments.finishInterrupted();
  }

  @Scheduled(fixedDelayString = "${holdfast.relay-interval}")
  void sendEvents() {
    relay.sendPending();
  }

  @Scheduled(fixedRate = 300)
  void updateScreens() {
    live.flush();
  }

  @Scheduled(cron = "0 40 3 * * *")
  void forgetOldEvents() {
    relay.deleteOld();
  }
}
