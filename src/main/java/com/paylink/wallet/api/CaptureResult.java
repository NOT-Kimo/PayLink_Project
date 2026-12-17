package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Outcome of capturing a payment hold.
 *
 * <p>{@code CAPTURED} carries the capture journal ID and, when a positive agent commission was
 * posted, the commission journal ID. {@code CONFLICT} posts nothing and carries no IDs.
 */
public record CaptureResult(
    Status status, Optional<UUID> journalId, Optional<UUID> commissionJournalId) {

  public CaptureResult {
    Objects.requireNonNull(status);
    Objects.requireNonNull(journalId);
    Objects.requireNonNull(commissionJournalId);
    if (status == Status.CAPTURED && journalId.isEmpty()) {
      throw new IllegalArgumentException("A captured payment requires a capture journal ID");
    }
    if (status != Status.CAPTURED && (journalId.isPresent() || commissionJournalId.isPresent())) {
      throw new IllegalArgumentException("Only a captured payment carries journal IDs");
    }
  }

  public static CaptureResult captured(UUID captureJournalId, Optional<UUID> commissionJournalId) {
    return new CaptureResult(Status.CAPTURED, Optional.of(captureJournalId), commissionJournalId);
  }

  public static CaptureResult conflict() {
    return new CaptureResult(Status.CONFLICT, Optional.empty(), Optional.empty());
  }

  public enum Status {
    CAPTURED,
    CONFLICT
  }
}
