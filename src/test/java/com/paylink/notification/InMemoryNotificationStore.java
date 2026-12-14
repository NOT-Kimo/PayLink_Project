package com.paylink.notification;

import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationStatus;
import com.paylink.notification.domain.NotificationStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Test double that keeps notifications in insertion order. */
public final class InMemoryNotificationStore implements NotificationStore {

  private record Key(String eventKey, UUID recipientAccountId, NotificationChannel channel) {}

  private final Map<Key, Notification> byKey = new LinkedHashMap<>();

  @Override
  public Optional<Notification> find(
      String eventKey, UUID recipientAccountId, NotificationChannel channel) {
    return Optional.ofNullable(byKey.get(new Key(eventKey, recipientAccountId, channel)));
  }

  @Override
  public List<Notification> findUnfinished(Instant now) {
    return byKey.values().stream()
        .filter(
            notification ->
                notification.status() == NotificationStatus.PENDING
                    || notification.status() == NotificationStatus.RETRY_PENDING)
        .filter(
            notification ->
                notification.nextAttemptAt() == null || !now.isBefore(notification.nextAttemptAt()))
        .toList();
  }

  @Override
  public boolean create(Notification notification) {
    Key key = key(notification);
    if (byKey.containsKey(key)) {
      return false;
    }
    byKey.put(key, notification);
    return true;
  }

  @Override
  public void update(Notification notification) {
    byKey.put(key(notification), notification);
  }

  private static Key key(Notification notification) {
    return new Key(
        notification.eventKey(), notification.recipientAccountId(), notification.channel());
  }

  List<Notification> all() {
    return List.copyOf(byKey.values());
  }

  Notification get(String eventKey) {
    return byKey.entrySet().stream()
        .filter(entry -> entry.getKey().eventKey().equals(eventKey))
        .map(Map.Entry::getValue)
        .findFirst()
        .orElse(null);
  }

  public int size() {
    return byKey.size();
  }
}
