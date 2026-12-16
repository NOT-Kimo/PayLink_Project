package com.paylink.integration.api;

import java.util.Objects;
import java.util.Optional;

public record BillerResult(
    BillerOutcome outcome,
    Optional<String> billerReference,
    Optional<String> reasonCode,
    Optional<String> message) {

  public BillerResult {
    Objects.requireNonNull(outcome, "outcome");
    billerReference = clean(billerReference);
    reasonCode = clean(reasonCode);
    message = clean(message);
  }

  public static BillerResult confirmed(String billerReference) {
    return new BillerResult(
        BillerOutcome.CONFIRMED,
        Optional.ofNullable(billerReference),
        Optional.empty(),
        Optional.empty());
  }

  public static BillerResult accepted(String billerReference) {
    return new BillerResult(
        BillerOutcome.ACCEPTED,
        Optional.ofNullable(billerReference),
        Optional.empty(),
        Optional.empty());
  }

  public static BillerResult refused(String reasonCode, String message) {
    return new BillerResult(
        BillerOutcome.REFUSED,
        Optional.empty(),
        Optional.ofNullable(reasonCode),
        Optional.ofNullable(message));
  }

  public static BillerResult noFinalResult(String reasonCode, String message) {
    return new BillerResult(
        BillerOutcome.NO_FINAL_RESULT,
        Optional.empty(),
        Optional.ofNullable(reasonCode),
        Optional.ofNullable(message));
  }

  private static Optional<String> clean(Optional<String> value) {
    if (value == null) {
      return Optional.empty();
    }
    return value.filter(text -> !text.isBlank());
  }
}
