package com.eshwarakhilesh.holdfast.orders;

/**
 * An order starts as HELD: its stock is set aside, but it is not paid. Paying moves it through
 * PAYING to PAID, or back to HELD if the payment is declined. It is SHIPPED once every parcel has
 * left. An unpaid order ends as CANCELLED by the customer or EXPIRED by the clock. A paid order of
 * which nothing was shipped can be given back, through REFUNDING to REFUNDED.
 */
public enum OrderStatus {
  HELD,
  PAYING,
  PAID,
  SHIPPED,
  CANCELLED,
  EXPIRED,
  REFUNDING,
  REFUNDED
}
