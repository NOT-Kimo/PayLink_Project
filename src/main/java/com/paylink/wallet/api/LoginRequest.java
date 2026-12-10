package com.paylink.wallet.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.paylink.wallet.domain.AccountCredentialRules;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record LoginRequest(
    @NotBlank String email,
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotNull String password) {

  public LoginRequest {
    email = AccountCredentialRules.normalizeEmail(email);
  }

  @Override
  public String toString() {
    return "LoginRequest[redacted]";
  }
}
