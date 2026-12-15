package com.paylink.wallet.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record CardTopUpRequest(
    @NotBlank String amount,
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotBlank String paymentToken) {

  @Override
  public String toString() {
    return "CardTopUpRequest[redacted]";
  }
}
