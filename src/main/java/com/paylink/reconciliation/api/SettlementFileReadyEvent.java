package com.paylink.reconciliation.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/** Stage A in-app SettlementFileReady.v1 event published after the import commits. */
public record SettlementFileReadyEvent(
    UUID eventId,
    String type,
    int schemaVersion,
    Instant occurredAt,
    String correlationId,
    Payload payload) {

  public SettlementFileReadyEvent {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(occurredAt, "occurredAt");
    Objects.requireNonNull(correlationId, "correlationId");
    Objects.requireNonNull(payload, "payload");
  }

  public static SettlementFileReadyEvent create(
      UUID fileId, String billerCode, LocalDate settlementDate, Instant occurredAt) {
    return new SettlementFileReadyEvent(
        UUID.randomUUID(),
        "SettlementFileReady",
        1,
        occurredAt,
        "settlement-" + billerCode + "-" + settlementDate,
        new Payload(fileId, billerCode, settlementDate));
  }

  public record Payload(UUID fileId, String billerCode, LocalDate settlementDate) {}
}
