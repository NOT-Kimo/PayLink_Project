package com.paylink.wallet.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** The restriction currently effective for an account, if any. */
public record AccountRestriction(String source, String reasonCode, Optional<Instant> expiresAt) {

  public AccountRestriction {
    Objects.requireNonNull(source);
    Objects.requireNonNull(reasonCode);
    Objects.requireNonNull(expiresAt);
  }
}
