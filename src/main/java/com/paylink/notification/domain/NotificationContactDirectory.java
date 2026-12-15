package com.paylink.notification.domain;

import java.util.Optional;
import java.util.UUID;

/** Supplies notification destinations for recipients. */
public interface NotificationContactDirectory {

  Optional<NotificationContact> findContact(UUID accountId);
}
