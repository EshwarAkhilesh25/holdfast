package com.eshwarakhilesh.holdfast.payments;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Moves no money. "declined-card" is refused, every other method is accepted. */
@Component
class SimulatedGateway implements PaymentGateway {

  /** The reference is derived from the order and attempt, so a repeated call gets the same one. */
  @Override
  public Result charge(UUID orderId, int attempt, long amountMinor, String method) {
    if (method.equals("declined-card")) {
      return new Result(null);
    }
    String key = orderId + "/" + attempt;
    return new Result(
        "sim_" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
  }

  @Override
  public void refund(String reference) {}
}
