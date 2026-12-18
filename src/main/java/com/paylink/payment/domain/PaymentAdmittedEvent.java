package com.paylink.payment.domain;

import java.util.Objects;
import java.util.UUID;

/** Internal event published inside the admission transaction after a payment reaches FundsHeld. */
public record PaymentAdmittedEvent(UUID paymentId) {

  public PaymentAdmittedEvent {
    Objects.requireNonNull(paymentId, "paymentId");
  }
}
