package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.DeliveryResult;
import com.paylink.notification.domain.RenderedNotification;

/** One recorded mock delivery attempt for the prototype evidence. */
public record MockDelivery(
    String destination, RenderedNotification content, DeliveryResult result) {}
