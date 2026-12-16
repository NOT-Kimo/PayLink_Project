package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Outcome of reserving payment funds.
 *
 * <p>{@code HELD} carries the hold and hold-journal IDs. {@code INSUFFICIENT_FUNDS} and {@code
 * CONFLICT} post nothing and therefore carry no IDs.
 */
public record ReserveResult(Status status, Optional<UUID> holdId, Optional<UUID> journalId) {

  public ReserveResult {
    Objects.requireNonNull(status);
    Objects.requireNonNull(holdId);
    Objects.requireNonNull(journalId);
    if (status == Status.HELD && (holdId.isEmpty() || journalId.isEmpty())) {
      throw new IllegalArgumentException("A held reservation requires a hold and journal ID");
    }
    if (status != Status.HELD && (holdId.isPresent() || journalId.isPresent())) {
      throw new IllegalArgumentException("Only a held reservation carries IDs");
    }
  }

  public static ReserveResult held(UUID holdId, UUID journalId) {
    return new ReserveResult(Status.HELD, Optional.of(holdId), Optional.of(journalId));
  }

  public static ReserveResult insufficientFunds() {
    return new ReserveResult(Status.INSUFFICIENT_FUNDS, Optional.empty(), Optional.empty());
  }

  public static ReserveResult conflict() {
    return new ReserveResult(Status.CONFLICT, Optional.empty(), Optional.empty());
  }

  public enum Status {
    HELD,
    INSUFFICIENT_FUNDS,
    CONFLICT
  }
}
