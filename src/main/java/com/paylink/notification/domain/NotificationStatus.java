package com.paylink.notification.domain;

/** Delivery states for one notification. */
public enum NotificationStatus {
  PENDING,
  RETRY_PENDING,
  SENT,
  UNDELIVERED
}
