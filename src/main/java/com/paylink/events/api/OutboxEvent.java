package com.paylink.events.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One event appended to the transactional outbox in the caller's database transaction. */
public record OutboxEvent(
    UUID eventId,
    String eventKey,
    String type,
    int schemaVersion,
    String routingKey,
    Instant occurredAt,
    String correlationId,
    String payloadJson) {

  public OutboxEvent {
    Objects.requireNonNull(eventId, "eventId");
    eventKey = required(eventKey, "eventKey");
    type = required(type, "type");
    if (schemaVersion <= 0) {
      throw new IllegalArgumentException("schemaVersion must be positive");
    }
    routingKey = required(routingKey, "routingKey");
    Objects.requireNonNull(occurredAt, "occurredAt");
    correlationId = required(correlationId, "correlationId");
    payloadJson = required(payloadJson, "payloadJson");
  }

  private static String required(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value;
  }
}
