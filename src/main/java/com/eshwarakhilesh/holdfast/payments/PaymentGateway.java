package com.eshwarakhilesh.holdfast.payments;

import java.util.UUID;

/** The payment provider. Replace {@link SimulatedGateway} to connect a real one. */
public interface PaymentGateway {

  /** {@code reference} is null when the payment was declined. */
  record Result(String reference) {
    boolean accepted() {
      return reference != null;
    }
  }

  /**
   * Charges the customer. Calling this again with the same order and attempt must return the first
   * result instead of charging again; real providers offer that as an idempotency key.
   *
   * @throws RuntimeException if the outcome is unknown, for example after a timeout
   */
  Result charge(UUID orderId, int attempt, long amountMinor, String method);

  /**
   * Pays a charge back in full. Calling this again with the same reference must not pay twice.
   *
   * @throws RuntimeException if the outcome is unknown
   */
  void refund(String reference);
}
