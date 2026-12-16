package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Actor and request context passed to auditable wallet operations. */
public record AuditContext(
    String actorType,
    Optional<UUID> actorAccountId,
    Optional<String> reason,
    Optional<String> correlationId) {

  public AuditContext {
    Objects.requireNonNull(actorType);
    Objects.requireNonNull(actorAccountId);
    Objects.requireNonNull(reason);
    Objects.requireNonNull(correlationId);
  }
}
