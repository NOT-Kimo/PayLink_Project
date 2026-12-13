package com.paylink.wallet.api;

import java.time.Instant;
import java.util.UUID;

public record SupportAccountResponse(
    UUID accountId,
    boolean blocked,
    String blockSource,
    String blockReasonCode,
    Instant blockedUntil) {

  public static SupportAccountResponse of(UUID accountId, AccountRestriction restriction) {
    if (restriction == null) {
      return new SupportAccountResponse(accountId, false, null, null, null);
    }
    return new SupportAccountResponse(
        accountId,
        true,
        restriction.source(),
        restriction.reasonCode(),
        restriction.expiresAt().orElse(null));
  }
}
