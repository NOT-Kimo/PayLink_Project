package com.paylink.integration.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.UUID;

public record BillerSubmission(
    String billerCode,
    String serviceCode,
    UUID paymentId,
    String paymentReference,
    Map<String, String> inputs,
    BigDecimal billAmount) {

  public BillerSubmission {
    billerCode = requireText(billerCode, "billerCode");
    serviceCode = requireText(serviceCode, "serviceCode");
    paymentId = requireValue(paymentId, "paymentId");
    paymentReference = requireText(paymentReference, "paymentReference");
    inputs = Map.copyOf(requireValue(inputs, "inputs"));
    billAmount = requireValue(billAmount, "billAmount").setScale(2, RoundingMode.HALF_UP);
    if (billAmount.signum() <= 0) {
      throw new IllegalArgumentException("billAmount must be positive");
    }
  }

  private static String requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value.strip();
  }

  private static <T> T requireValue(T value, String name) {
    if (value == null) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value;
  }
}
