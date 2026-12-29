package com.eshwarakhilesh.holdfast.events;

import java.time.OffsetDateTime;
import java.util.Map;

/** Something that happened. The id never changes, however often the event is delivered. */
public record Event(
    long id, String type, String key, Map<String, Object> data, OffsetDateTime createdAt) {}
