package com.paylink.notification.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configured retry policy for notification delivery. */
@ConfigurationProperties(prefix = "paylink.notifications")
public record NotificationProperties(int retryCount, Duration retryDelay) {}
