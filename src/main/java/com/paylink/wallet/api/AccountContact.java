package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Delivery contact details available to other modules. */
public record AccountContact(UUID accountId, String email, Optional<String> phone) {

  public AccountContact {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(email);
    Objects.requireNonNull(phone);
  }
}
