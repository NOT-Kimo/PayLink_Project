package com.paylink.notification.api;

import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationStatus;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Support read model for persisted notification delivery history. */
public interface NotificationReadPort {

  List<NotificationSummary> byPayment(String paymentReference);

  record NotificationSummary(
      NotificationChannel channel,
      NotificationStatus status,
      int retryCount,
      Instant createdAt,
      @Nullable Instant lastAttemptAt,
      @Nullable Instant sentAt) {

    public NotificationSummary {
      Objects.requireNonNull(channel, "A notification channel is required");
      Objects.requireNonNull(status, "A notification status is required");
      Objects.requireNonNull(createdAt, "A creation time is required");
      if (retryCount < 0) {
        throw new IllegalArgumentException("Retry count cannot be negative");
      }
    }
  }
}
