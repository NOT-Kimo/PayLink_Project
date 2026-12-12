package com.paylink.notification.domain;

import java.util.Optional;

/** Stores notifications by their stable event/recipient/channel key. */
public interface NotificationStore {

  Optional<Notification> findByEventKey(String eventKey);

  void save(Notification notification);
}
