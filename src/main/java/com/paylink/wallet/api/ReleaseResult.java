package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Outcome of releasing a payment hold.
 *
 * <p>{@code RELEASED} carries the release journal ID. {@code CONFLICT} posts nothing and therefore
 * carries no ID.
 */
public record ReleaseResult(Status status, Optional<UUID> journalId) {

  public ReleaseResult {
    Objects.requireNonNull(status);
    Objects.requireNonNull(journalId);
    if (status == Status.RELEASED && journalId.isEmpty()) {
      throw new IllegalArgumentException("A released payment requires a release journal ID");
    }
    if (status != Status.RELEASED && journalId.isPresent()) {
      throw new IllegalArgumentException("Only a released payment carries a journal ID");
    }
  }

  public static ReleaseResult released(UUID releaseJournalId) {
    return new ReleaseResult(Status.RELEASED, Optional.of(releaseJournalId));
  }

  public static ReleaseResult conflict() {
    return new ReleaseResult(Status.CONFLICT, Optional.empty());
  }

  public enum Status {
    RELEASED,
    CONFLICT
  }
}
