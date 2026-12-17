package com.paylink.integration.api;

import java.util.Map;

public record BillerInquiry(String billerCode, String serviceCode, Map<String, String> inputs) {

  public BillerInquiry {
    billerCode = requireText(billerCode, "billerCode");
    serviceCode = requireText(serviceCode, "serviceCode");
    inputs = Map.copyOf(requireNonEmpty(inputs, "inputs"));
  }

  private static String requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value.strip();
  }

  private static <T> T requireNonEmpty(T value, String name) {
    if (value == null) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value;
  }
}
