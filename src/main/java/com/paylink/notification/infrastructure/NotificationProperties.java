package com.paylink.notification.infrastructure;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configured retry policy for notification delivery. */
@ConfigurationProperties(prefix = "paylink.notifications")
public record NotificationProperties(int retryCount, Duration retryDelay) {

  public NotificationProperties {
    if (retryCount < 0) {
      throw new IllegalArgumentException("paylink.notifications.retry-count cannot be negative");
    }
    Objects.requireNonNull(retryDelay, "paylink.notifications.retry-delay is required");
    if (retryDelay.isNegative()) {
      throw new IllegalArgumentException("paylink.notifications.retry-delay cannot be negative");
    }
  }
}
