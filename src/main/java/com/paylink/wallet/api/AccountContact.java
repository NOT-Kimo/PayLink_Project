package com.paylink.wallet.api;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Delivery contact details available to other modules. */
public record AccountContact(
    UUID accountId, String email, Optional<String> phone, Optional<String> pushToken) {

  public AccountContact {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(email);
    Objects.requireNonNull(phone);
    Objects.requireNonNull(pushToken);
    if (pushToken.isPresent()) {
      String token = pushToken.get();
      if (token.isBlank()
          || token.length() > 255
          || token.chars().anyMatch(Character::isWhitespace)
          || token.chars().anyMatch(Character::isISOControl)) {
        throw new IllegalArgumentException(
            "Push token must be a non-blank token up to 255 characters");
      }
    }
  }
}
