package com.paylink.integration.api;

import java.util.Optional;
import java.util.UUID;

public record BillerStatusQuery(
    String billerCode, UUID paymentId, String paymentReference, Optional<String> billerReference) {

  public BillerStatusQuery {
    if (billerCode == null || billerCode.isBlank()) {
      throw new IllegalArgumentException("billerCode is required");
    }
    if (paymentId == null) {
      throw new IllegalArgumentException("paymentId is required");
    }
    if (paymentReference == null || paymentReference.isBlank()) {
      throw new IllegalArgumentException("paymentReference is required");
    }
    billerCode = billerCode.strip();
    paymentReference = paymentReference.strip();
    billerReference =
        billerReference == null
            ? Optional.empty()
            : billerReference.filter(text -> !text.isBlank());
  }
}
