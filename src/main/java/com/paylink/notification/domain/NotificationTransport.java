package com.paylink.notification.domain;

/** Sends a rendered notification to one destination. */
public interface NotificationTransport {

  DeliveryResult send(String destination, RenderedNotification content);
}
