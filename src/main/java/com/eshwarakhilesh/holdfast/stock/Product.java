package com.eshwarakhilesh.holdfast.stock;

import java.util.List;
import java.util.UUID;

/** {@code onHand} is what lies on the shelf; {@code held} is the part set aside for orders. */
public record Product(
    UUID id,
    String sku,
    String name,
    String description,
    String category,
    long priceMinor,
    List<Level> stock) {

  public record Level(String warehouse, int onHand, int held) {
    public int getAvailable() {
      return onHand - held;
    }
  }

  public int getAvailable() {
    return stock.stream().mapToInt(Level::getAvailable).sum();
  }

  public int getHeld() {
    return stock.stream().mapToInt(Level::held).sum();
  }
}
