package com.paylink.wallet.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable Support-facing summary of one posted journal belonging to a payment. */
public record JournalSummary(UUID journalId, String operationType, Instant postedAt) {

  public JournalSummary {
    Objects.requireNonNull(journalId);
    Objects.requireNonNull(operationType);
    Objects.requireNonNull(postedAt);
  }
}
