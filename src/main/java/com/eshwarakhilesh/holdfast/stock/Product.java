package com.eshwarakhilesh.holdfast.stock;

import java.util.UUID;

/** {@code onHand} is what lies on the shelf; {@code held} is the part set aside for orders. */
public record Product(
    UUID id,
    String sku,
    String name,
    String description,
    long priceMinor,
    int onHand,
    int held) {

  public int getAvailable() {
    return onHand - held;
  }
}
