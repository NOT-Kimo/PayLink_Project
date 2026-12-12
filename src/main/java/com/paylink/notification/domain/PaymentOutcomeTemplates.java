package com.paylink.notification.domain;

import java.math.BigDecimal;

/** Renders the SMS, email and push content for a final payment outcome. */
public final class PaymentOutcomeTemplates {

  public RenderedNotification render(
      NotificationChannel channel,
      PaymentOutcome outcome,
      String billerCode,
      BigDecimal amount,
      String failureReason) {
    throw new UnsupportedOperationException("Payment outcome templates are not implemented");
  }
}
