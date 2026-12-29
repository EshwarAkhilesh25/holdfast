package com.eshwarakhilesh.holdfast;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import com.eshwarakhilesh.holdfast.orders.OrderService;
import com.eshwarakhilesh.holdfast.payments.PaymentService;

/** Background work. Every job is safe to run on several servers at once. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "holdfast.jobs-enabled", matchIfMissing = true)
class Jobs {
  private final OrderService orders;
  private final PaymentService payments;

  Jobs(OrderService orders, PaymentService payments) {
    this.orders = orders;
    this.payments = payments;
  }

  @Scheduled(fixedDelayString = "${holdfast.job-interval}")
  void expireUnpaidOrders() {
    orders.expireOverdue();
  }

  @Scheduled(fixedDelayString = "${holdfast.job-interval}")
  void finishInterruptedPayments() {
    payments.finishInterrupted();
  }
}
