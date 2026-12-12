package com.paylink.notification.domain;

import java.util.Objects;
import java.util.UUID;

/** Delivery addresses available for one account. Missing channels are not sent. */
public record NotificationContact(UUID accountId, String phone, String pushToken) {

  public NotificationContact {
    Objects.requireNonNull(accountId, "An account ID is required");
  }
}
