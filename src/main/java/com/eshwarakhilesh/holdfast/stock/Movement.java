package com.eshwarakhilesh.holdfast.stock;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Movement(
    String kind,
    int onHandChange,
    int heldChange,
    UUID orderId,
    String note,
    OffsetDateTime createdAt) {}
