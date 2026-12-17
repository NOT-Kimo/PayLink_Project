package com.paylink.payment.api;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Immutable payment snapshot exposed to settlement reconciliation. */
public record PaymentSnapshot(
    UUID paymentId,
    String paymentReference,
    String billerReference,
    BigDecimal billAmount,
    String currency,
    PaymentState state) {

  public PaymentSnapshot {
    Objects.requireNonNull(paymentId, "paymentId");
    Objects.requireNonNull(paymentReference, "paymentReference");
    Objects.requireNonNull(billAmount, "billAmount");
    Objects.requireNonNull(currency, "currency");
    Objects.requireNonNull(state, "state");
  }
}
