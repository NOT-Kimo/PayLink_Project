package com.paylink.wallet.api;

import jakarta.validation.constraints.NotBlank;

public record SupportAccountRequest(@NotBlank String reason) {

  public SupportAccountRequest {
    if (reason != null) {
      reason = reason.strip();
    }
  }
}
