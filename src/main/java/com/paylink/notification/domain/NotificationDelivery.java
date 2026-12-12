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
    throw new UnsupportedOperationException("Notification delivery is not implemented");
  }
}
