package com.paylink.notification;

import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationStatus;
import com.paylink.notification.domain.NotificationStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Test double that keeps notifications in insertion order. */
final class InMemoryNotificationStore implements NotificationStore {

  private final Map<String, Notification> byKey = new LinkedHashMap<>();

  @Override
  public Optional<Notification> findByEventKey(String eventKey) {
    return Optional.ofNullable(byKey.get(eventKey));
  }

  @Override
  public List<Notification> findUnfinished() {
    return byKey.values().stream()
        .filter(
            notification ->
                notification.status() == NotificationStatus.PENDING
                    || notification.status() == NotificationStatus.RETRY_PENDING)
        .toList();
  }

  @Override
  public void save(Notification notification) {
    byKey.put(notification.eventKey(), notification);
  }

  List<Notification> all() {
    return List.copyOf(byKey.values());
  }

  Notification get(String eventKey) {
    return byKey.get(eventKey);
  }

  int size() {
    return byKey.size();
  }
}
