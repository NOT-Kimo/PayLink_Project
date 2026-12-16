package com.paylink.wallet.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record AuditSearch(
    Optional<UUID> actorAccountId,
    Optional<String> action,
    Optional<String> subjectType,
    Optional<UUID> subjectId,
    Optional<String> correlationId,
    Optional<Instant> from,
    Optional<Instant> to,
    int limit) {

  public static final int MAX_LIMIT = 200;

  public AuditSearch {
    Objects.requireNonNull(actorAccountId);
    Objects.requireNonNull(action);
    Objects.requireNonNull(subjectType);
    Objects.requireNonNull(subjectId);
    Objects.requireNonNull(correlationId);
    Objects.requireNonNull(from);
    Objects.requireNonNull(to);
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
    }
    if (from.isPresent() && to.isPresent() && !from.orElseThrow().isBefore(to.orElseThrow())) {
      throw new IllegalArgumentException("to must be after from");
    }
  }
}
