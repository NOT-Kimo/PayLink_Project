package com.paylink.wallet.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PushTokenRequest(
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @NotBlank
        @Size(max = 255)
        @Pattern(regexp = "[^\\p{Cc}\\s]+")
        String pushToken) {

  @Override
  public String toString() {
    return "PushTokenRequest[redacted]";
  }
}
