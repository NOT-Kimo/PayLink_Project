package com.paylink.notification.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One notification row: stable event/recipient/channel identity plus delivery state. */
public record Notification(
    String eventKey,
    UUID recipientAccountId,
    String templateCode,
    @Nullable String paymentReference,
    NotificationChannel channel,
    String destination,
    RenderedNotification content,
    NotificationStatus status,
    int retryCount,
    @Nullable Instant nextAttemptAt,
    @Nullable Instant lastAttemptAt,
    @Nullable Instant sentAt,
    @Nullable String lastErrorCode) {

  public Notification {
    Objects.requireNonNull(eventKey, "An event key is required");
    Objects.requireNonNull(recipientAccountId, "A recipient account ID is required");
    Objects.requireNonNull(templateCode, "A template code is required");
    Objects.requireNonNull(channel, "A notification channel is required");
    Objects.requireNonNull(destination, "A destination is required");
    Objects.requireNonNull(content, "Rendered content is required");
    Objects.requireNonNull(status, "A notification status is required");
  }

  public static Notification pending(
      String eventKey,
      UUID recipientAccountId,
      String templateCode,
      @Nullable String paymentReference,
      NotificationChannel channel,
      String destination,
      RenderedNotification content) {
    return new Notification(
        eventKey,
        recipientAccountId,
        templateCode,
        paymentReference,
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

  public Notification withDeliveryState(
      NotificationStatus status,
      int retryCount,
      @Nullable Instant nextAttemptAt,
      @Nullable Instant lastAttemptAt,
      @Nullable Instant sentAt,
      @Nullable String lastErrorCode) {
    return new Notification(
        eventKey,
        recipientAccountId,
        templateCode,
        paymentReference,
        channel,
        destination,
        content,
        status,
        retryCount,
        nextAttemptAt,
        lastAttemptAt,
        sentAt,
        lastErrorCode);
  }
}
