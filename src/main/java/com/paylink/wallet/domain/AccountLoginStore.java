package com.paylink.wallet.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AccountLoginStore {

  Optional<LoginAccount> findByEmail(String normalizedEmail);

  record LoginAccount(
      UUID accountId,
      String passwordHash,
      String verificationLevel,
      String status,
      boolean blocked,
      Instant blockedAt,
      Instant blockedUntil) {

    boolean isBlockedAt(Instant now) {
      return blocked
          && !blockedAt.isAfter(now)
          && (blockedUntil == null || blockedUntil.isAfter(now));
    }

    @Override
    public String toString() {
      return "LoginAccount[accountId=" + accountId + "]";
    }
  }
}
