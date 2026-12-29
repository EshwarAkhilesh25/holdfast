package com.eshwarakhilesh.holdfast.orders;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record Order(
    UUID id,
    UUID accountId,
    String customer,
    String city,
    OrderStatus status,
    long totalMinor,
    OffsetDateTime heldUntil,
    OffsetDateTime createdAt,
    List<Line> lines,
    List<Parcel> parcels) {

  public record Line(UUID productId, String productName, long unitPriceMinor, int quantity) {}

  public record Parcel(
      String warehouse, int deliveryDays, OffsetDateTime shippedAt, List<Content> contents) {}

  public record Content(UUID productId, int quantity) {}
}
