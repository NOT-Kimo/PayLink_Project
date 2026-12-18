package com.paylink.payment.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The PaymentOutcome.v1 event fields published after a final payment resolution commits. */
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
    Objects.requireNonNull(occurredAt, "An occurrence time is required");
    Objects.requireNonNull(correlationId, "A correlation ID is required");
    Objects.requireNonNull(paymentReference, "A payment reference is required");
    Objects.requireNonNull(recipientAccountId, "A recipient account ID is required");
    Objects.requireNonNull(billerCode, "A biller code is required");
    Objects.requireNonNull(billAmount, "A bill amount is required");
    Objects.requireNonNull(outcome, "A payment outcome is required");
  }
}
