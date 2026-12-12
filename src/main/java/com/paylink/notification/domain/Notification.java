package com.paylink.notification.domain;

import java.time.Instant;
import java.util.Objects;

/** One notification row: stable event/recipient/channel identity plus delivery state. */
public record Notification(
    String eventKey,
    NotificationChannel channel,
    String destination,
    RenderedNotification content,
    NotificationStatus status,
    int retryCount,
    Instant nextAttemptAt,
    Instant lastAttemptAt,
    Instant sentAt,
    String lastErrorCode) {

  public Notification {
    Objects.requireNonNull(eventKey, "An event key is required");
    Objects.requireNonNull(channel, "A notification channel is required");
    Objects.requireNonNull(destination, "A destination is required");
    Objects.requireNonNull(content, "Rendered content is required");
    Objects.requireNonNull(status, "A notification status is required");
  }

  public static Notification pending(
      String eventKey,
      NotificationChannel channel,
      String destination,
      RenderedNotification content) {
    return new Notification(
        eventKey,
        channel,
        destination,
        content,
        NotificationStatus.PENDING,
        0,
        null,
        null,
        null,
        null);
  }
}
