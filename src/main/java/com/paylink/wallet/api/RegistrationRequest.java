package com.paylink.wallet.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.paylink.wallet.domain.AccountCredentialRules;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegistrationRequest(
    @NotBlank @Size(max = 120) @Pattern(regexp = "[^\\p{Cc}]+") String displayName,
    @NotBlank @Size(max = 254) @Email @Pattern(regexp = "[^\\p{Z}\\p{Cc}]+") String email,
    @NotBlank @Pattern(regexp = "01[0125][0-9]{8}") String phone,
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) @NotBlank String password) {

  public RegistrationRequest {
    if (displayName != null) {
      displayName = displayName.strip();
    }
    email = AccountCredentialRules.normalizeEmail(email);
  }

  @Override
  public String toString() {
    return "RegistrationRequest[redacted]";
  }
}
