package com.paylink.fee.domain;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Forwards a saved fee rule change to the shared audit port in the caller's transaction. */
@FunctionalInterface
public interface FeeRuleAudit {
  void append(Change change);

  record Change(
      UUID actorAccountId,
      String reason,
      String correlationId,
      @Nullable State before,
      State after) {}

  record State(
      FeeRule rule, @Nullable UUID serviceId, @Nullable UUID billerId, @Nullable String name) {}
}
