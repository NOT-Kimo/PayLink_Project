package com.paylink.notification.domain;

import java.time.Instant;
import java.util.List;

/** Delivers every unfinished notification whose retry, if any, is due. */
public final class NotificationScheduler {

  private final NotificationStore store;
  private final NotificationDelivery delivery;

  public NotificationScheduler(NotificationStore store, NotificationDelivery delivery) {
    this.store = store;
    this.delivery = delivery;
  }

  public List<Notification> deliverDue(Instant now) {
    throw new UnsupportedOperationException("Notification scheduling is not implemented");
  }
}
