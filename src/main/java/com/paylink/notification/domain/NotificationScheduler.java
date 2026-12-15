package com.paylink.notification.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Delivers every unfinished notification whose retry, if any, is due. */
public final class NotificationScheduler {

  private final NotificationStore store;
  private final NotificationDelivery delivery;

  public NotificationScheduler(NotificationStore store, NotificationDelivery delivery) {
    this.store = store;
    this.delivery = delivery;
  }

  public List<Notification> deliverDue(Instant now) {
    Objects.requireNonNull(now, "The delivery time is required");
    List<Notification> updated = new ArrayList<>();
    for (Notification notification : store.findUnfinished(now)) {
      if (notification.nextAttemptAt() != null && now.isBefore(notification.nextAttemptAt())) {
        continue;
      }
      Notification delivered = delivery.deliver(notification, now);
      store.update(delivered);
      updated.add(delivered);
    }
    return List.copyOf(updated);
  }
}
