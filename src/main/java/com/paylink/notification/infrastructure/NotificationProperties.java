package com.paylink.notification.infrastructure;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configured retry and polling policy for notification delivery. */
@ConfigurationProperties(prefix = "paylink.notifications")
public record NotificationProperties(
    @DefaultValue("3") int retryCount,
    @DefaultValue("1m") Duration retryDelay,
    @DefaultValue("30s") Duration pollInterval,
    @DefaultValue("0") int simulatedSmsFailures) {

  public NotificationProperties {
    if (retryCount < 0) {
      throw new IllegalArgumentException("paylink.notifications.retry-count cannot be negative");
    }
    if (simulatedSmsFailures < 0) {
      throw new IllegalArgumentException(
          "paylink.notifications.simulated-sms-failures cannot be negative");
    }
    Objects.requireNonNull(retryDelay, "paylink.notifications.retry-delay is required");
    if (retryDelay.isNegative()) {
      throw new IllegalArgumentException("paylink.notifications.retry-delay cannot be negative");
    }
    Objects.requireNonNull(pollInterval, "paylink.notifications.poll-interval is required");
    if (pollInterval.isNegative() || pollInterval.isZero()) {
      throw new IllegalArgumentException("paylink.notifications.poll-interval must be positive");
    }
  }
}
