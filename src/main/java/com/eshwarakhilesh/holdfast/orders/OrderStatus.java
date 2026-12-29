package com.eshwarakhilesh.holdfast.orders;

/**
 * An order starts as HELD: its stock is set aside, but it is not paid. Paying moves it through
 * PAYING to PAID, or back to HELD if the payment is declined. A paid order can be SHIPPED. An
 * unpaid one ends as CANCELLED by the customer or EXPIRED by the clock, and its stock is released.
 */
public enum OrderStatus {
  HELD,
  PAYING,
  PAID,
  SHIPPED,
  CANCELLED,
  EXPIRED
}
