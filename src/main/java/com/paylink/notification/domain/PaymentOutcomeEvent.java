package com.paylink.notification.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The `PaymentOutcome.v1` event fields used to build customer notifications. */
public record PaymentOutcomeEvent(
    String eventId,
    Instant occurredAt,
    String correlationId,
    String paymentReference,
    UUID recipientAccountId,
    String billerCode,
    BigDecimal billAmount,
    PaymentOutcome outcome,
    String reasonCode,
    String message) {

  public PaymentOutcomeEvent {
    Objects.requireNonNull(eventId, "An event ID is required");
    Objects.requireNonNull(recipientAccountId, "A recipient account ID is required");
    Objects.requireNonNull(billerCode, "A biller code is required");
    Objects.requireNonNull(billAmount, "A bill amount is required");
    Objects.requireNonNull(outcome, "A payment outcome is required");
  }
}
