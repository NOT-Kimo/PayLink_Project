package com.paylink.wallet.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AccountLoginStore {

  Optional<LoginAccount> findByEmail(String normalizedEmail);

  Optional<AccountSecurity> findSecurityById(UUID accountId);

  record LoginAccount(
      UUID accountId, String passwordHash, String verificationLevel, AccountSecurity security) {

    @Override
    public String toString() {
      return "LoginAccount[accountId=" + accountId + "]";
    }
  }

  record AccountSecurity(
      String role, String status, boolean blocked, Instant blockedAt, Instant blockedUntil) {

    public boolean isActive() {
      return "ACTIVE".equals(status);
    }

    public boolean isBlockedAt(Instant now) {
      return blocked
          && !blockedAt.isAfter(now)
          && (blockedUntil == null || blockedUntil.isAfter(now));
    }
  }
}
