package com.paylink.wallet.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record VerificationRequest(
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotBlank String mockId) {

  public VerificationRequest {
    if (mockId != null) {
      mockId = mockId.strip();
    }
  }

  @Override
  public String toString() {
    return "VerificationRequest[redacted]";
  }
}
