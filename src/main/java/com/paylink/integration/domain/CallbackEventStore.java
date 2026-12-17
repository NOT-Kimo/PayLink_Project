package com.paylink.integration.domain;

import com.paylink.payment.api.FinalOutcome;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for deduplicated biller callback events. */
public interface CallbackEventStore {

  /**
   * Serializes work for one biller event and returns the stored row when it already exists. Must be
   * called inside a transaction.
   */
  Optional<StoredEvent> lockAndFind(UUID billerId, String eventKey);

  void insert(NewEvent event);

  void recordDuplicate(UUID eventId, Instant receivedAt);

  enum ProcessingStatus {
    PROCESSED,
    UNKNOWN,
    CONFLICT
  }

  record NewEvent(
      UUID id,
      UUID billerId,
      String eventKey,
      String paymentReference,
      FinalOutcome result,
      ProcessingStatus processingStatus,
      Map<String, String> normalizedPayload,
      int duplicateCount,
      Instant firstReceivedAt,
      Instant lastReceivedAt,
      Instant processedAt) {

    public NewEvent {
      normalizedPayload = Map.copyOf(normalizedPayload);
    }
  }

  record StoredEvent(
      UUID id,
      String paymentReference,
      FinalOutcome result,
      ProcessingStatus processingStatus,
      Optional<String> providerRef,
      Optional<String> reasonCode,
      int duplicateCount) {}
}
