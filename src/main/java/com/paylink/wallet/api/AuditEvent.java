package com.paylink.wallet.api;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record AuditEvent(
    String actorType,
    Optional<UUID> actorAccountId,
    String action,
    String subjectType,
    UUID subjectId,
    Optional<UUID> ledgerTransactionId,
    Optional<String> reason,
    Optional<String> correlationId,
    Map<String, Object> redactedChanges,
    Instant occurredAt) {

  public AuditEvent {
    Objects.requireNonNull(actorType);
    Objects.requireNonNull(actorAccountId);
    Objects.requireNonNull(action);
    Objects.requireNonNull(subjectType);
    Objects.requireNonNull(subjectId);
    Objects.requireNonNull(ledgerTransactionId);
    Objects.requireNonNull(reason);
    Objects.requireNonNull(correlationId);
    redactedChanges = Map.copyOf(redactedChanges);
    Objects.requireNonNull(occurredAt);
  }
}
