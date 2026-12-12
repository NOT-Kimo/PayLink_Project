package com.paylink.notification.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Delivers one notification and applies the configured retry schedule. A transport failure never
 * escapes to the caller; it only changes the notification's delivery state.
 */
public final class NotificationDelivery {

  private final Map<NotificationChannel, NotificationTransport> transports;
  private final int retries;
  private final Duration retryDelay;

  public NotificationDelivery(
      Map<NotificationChannel, NotificationTransport> transports,
      int retries,
      Duration retryDelay) {
    this.transports = Map.copyOf(transports);
    this.retries = retries;
    this.retryDelay = Objects.requireNonNull(retryDelay, "A retry delay is required");
  }

  public Notification deliver(Notification notification, Instant now) {
    Objects.requireNonNull(notification, "A notification is required");
    Objects.requireNonNull(now, "The attempt time is required");
    if (isTerminal(notification.status())) {
      return notification;
    }
    if (notification.status() == NotificationStatus.RETRY_PENDING
        && notification.nextAttemptAt() != null
        && now.isBefore(notification.nextAttemptAt())) {
      return notification;
    }

    DeliveryResult result = attempt(notification);
    NotificationStatus status;
    int retryCount = notification.retryCount();
    Instant nextAttemptAt = null;
    Instant sentAt = notification.sentAt();
    if (result.delivered()) {
      status = NotificationStatus.SENT;
      sentAt = now;
    } else if (retryCount < retries) {
      status = NotificationStatus.RETRY_PENDING;
      retryCount++;
      nextAttemptAt = now.plus(retryDelay);
    } else {
      status = NotificationStatus.UNDELIVERED;
    }
    return new Notification(
        notification.eventKey(),
        notification.channel(),
        notification.destination(),
        notification.content(),
        status,
        retryCount,
        nextAttemptAt,
        now,
        sentAt,
        result.delivered() ? null : result.errorCode());
  }

  private DeliveryResult attempt(Notification notification) {
    NotificationTransport transport = transports.get(notification.channel());
    if (transport == null) {
      return DeliveryResult.failed("TRANSPORT_UNAVAILABLE");
    }
    try {
      DeliveryResult result = transport.send(notification.destination(), notification.content());
      return result == null ? DeliveryResult.failed("TRANSPORT_ERROR") : result;
    } catch (RuntimeException exception) {
      return DeliveryResult.failed("TRANSPORT_ERROR");
    }
  }

  private static boolean isTerminal(NotificationStatus status) {
    return status == NotificationStatus.SENT || status == NotificationStatus.UNDELIVERED;
  }
}
