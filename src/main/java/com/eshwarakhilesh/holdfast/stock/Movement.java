package com.eshwarakhilesh.holdfast.stock;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Movement(
    String kind,
    String warehouse,
    int onHandChange,
    int heldChange,
    UUID orderId,
    String note,
    OffsetDateTime createdAt) {}
