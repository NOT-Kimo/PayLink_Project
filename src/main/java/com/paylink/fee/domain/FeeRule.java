package com.paylink.fee.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record FeeRule(
    UUID id,
    FeeStrategy strategy,
    boolean enabled,
    Instant effectiveFrom,
    @Nullable Instant effectiveTo) {
  public FeeRule {
    Objects.requireNonNull(id);
    Objects.requireNonNull(strategy);
    Objects.requireNonNull(effectiveFrom);
    if (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
      throw new IllegalArgumentException("A fee rule must end after its start");
    }
    if (strategy instanceof FeeStrategy.Promotion && effectiveTo == null) {
      throw new IllegalArgumentException("A promotion requires an end time");
    }
  }

  boolean isEffectiveAt(Instant instant) {
    return enabled
        && !instant.isBefore(effectiveFrom)
        && (effectiveTo == null || instant.isBefore(effectiveTo));
  }
}
