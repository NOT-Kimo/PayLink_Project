package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record ClaimResult(Status status, Optional<UUID> claimId, Optional<SavedResponse> response) {

  public ClaimResult {
    Objects.requireNonNull(status);
    Objects.requireNonNull(claimId);
    Objects.requireNonNull(response);
  }

  public enum Status {
    NEW,
    IN_PROGRESS,
    REPLAY,
    CONFLICT
  }
}
