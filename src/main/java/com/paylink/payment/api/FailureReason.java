package com.paylink.payment.api;

import java.util.Objects;

/** Safe provider or reconciliation failure code and message. */
public record FailureReason(String code, String message) {
  public FailureReason {
    Objects.requireNonNull(code, "code");
    Objects.requireNonNull(message, "message");
  }
}
