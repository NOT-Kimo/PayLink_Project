package com.paylink.reconciliation.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Publishes the Stage A in-app SettlementFileReady event after commit. */
public interface SettlementFileReadyPublisher {
  void publishAfterCommit(
      UUID fileId, String billerCode, LocalDate settlementDate, Instant occurredAt);
}
