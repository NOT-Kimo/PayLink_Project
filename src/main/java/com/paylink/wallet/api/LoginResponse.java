package com.paylink.wallet.api;

import java.util.UUID;

public record LoginResponse(
    UUID accountId, String verificationLevel, String status, String accessToken, long expiresIn) {

  @Override
  public String toString() {
    return "LoginResponse[redacted]";
  }
}
