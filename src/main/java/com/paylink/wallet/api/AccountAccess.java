package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Immutable account snapshot exposed across module boundaries. */
public record AccountAccess(
    UUID accountId,
    Optional<UUID> walletId,
    String role,
    String verificationLevel,
    String status,
    Optional<AccountRestriction> restriction) {

  public AccountAccess {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(walletId);
    Objects.requireNonNull(role);
    Objects.requireNonNull(verificationLevel);
    Objects.requireNonNull(status);
    Objects.requireNonNull(restriction);
  }
}
