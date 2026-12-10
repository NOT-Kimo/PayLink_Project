package com.paylink.wallet.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface LoginTokenIssuer {

  /** Returns empty when login token signing has no local key configured. */
  Optional<IssuedToken> issue(UUID accountId, Instant issuedAt);

  record IssuedToken(String value, long expiresIn) {

    @Override
    public String toString() {
      return "IssuedToken[redacted]";
    }
  }
}
