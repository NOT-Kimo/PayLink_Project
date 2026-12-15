package com.paylink.notification.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Stores notifications by their stable event/recipient/channel identity. */
public interface NotificationStore {

  Optional<Notification> find(
      String eventKey, UUID recipientAccountId, NotificationChannel channel);

  List<Notification> findUnfinished(Instant now);

  boolean create(Notification notification);

  void update(Notification notification);
}
