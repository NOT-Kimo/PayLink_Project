package com.paylink.integration.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.Optional;

public record BillerInquiryResult(
    BillerOutcome outcome,
    Optional<BigDecimal> billAmount,
    Optional<String> billerReference,
    Optional<String> reasonCode,
    Optional<String> message) {

  public BillerInquiryResult {
    Objects.requireNonNull(outcome, "outcome");
    billAmount =
        billAmount == null
            ? Optional.empty()
            : billAmount.map(amount -> amount.setScale(2, RoundingMode.HALF_UP));
    billerReference = clean(billerReference);
    reasonCode = clean(reasonCode);
    message = clean(message);
  }

  public static BillerInquiryResult quoted(
      BigDecimal billAmount, Optional<String> billerReference) {
    return new BillerInquiryResult(
        BillerOutcome.CONFIRMED,
        Optional.of(Objects.requireNonNull(billAmount, "billAmount")),
        billerReference,
        Optional.empty(),
        Optional.empty());
  }

  public static BillerInquiryResult failed(
      BillerOutcome outcome, String reasonCode, String message) {
    return new BillerInquiryResult(
        outcome, Optional.empty(), Optional.empty(), Optional.of(reasonCode), Optional.of(message));
  }

  private static Optional<String> clean(Optional<String> value) {
    if (value == null) {
      return Optional.empty();
    }
    return value.filter(text -> !text.isBlank());
  }
}
