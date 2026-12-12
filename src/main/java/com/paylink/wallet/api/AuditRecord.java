package com.paylink.wallet.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record AuditRecord(
    UUID id,
    String actorType,
    Optional<UUID> actorAccountId,
    String action,
    String subjectType,
    Optional<UUID> subjectId,
    Optional<UUID> ledgerTransactionId,
    Optional<String> reason,
    Optional<String> correlationId,
    Instant occurredAt) {

  public AuditRecord {
    Objects.requireNonNull(id);
    Objects.requireNonNull(actorType);
    Objects.requireNonNull(actorAccountId);
    Objects.requireNonNull(action);
    Objects.requireNonNull(subjectType);
    Objects.requireNonNull(subjectId);
    Objects.requireNonNull(ledgerTransactionId);
    Objects.requireNonNull(reason);
    Objects.requireNonNull(correlationId);
    Objects.requireNonNull(occurredAt);
  }
}
