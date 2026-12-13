package com.paylink.notification.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Renders the SMS, email and push content for a final payment outcome. */
public final class PaymentOutcomeTemplates {

  public String templateCode(NotificationChannel channel, PaymentOutcome outcome) {
    Objects.requireNonNull(channel, "A notification channel is required");
    Objects.requireNonNull(outcome, "A payment outcome is required");
    return "payment.outcome.v1." + outcome.name() + "." + channel.name();
  }

  public RenderedNotification render(
      NotificationChannel channel,
      PaymentOutcome outcome,
      String billerCode,
      BigDecimal amount,
      String failureReason) {
    Objects.requireNonNull(channel, "A notification channel is required");
    Objects.requireNonNull(outcome, "A payment outcome is required");
    Objects.requireNonNull(billerCode, "A biller code is required");
    Objects.requireNonNull(amount, "A payment amount is required");
    if (outcome == PaymentOutcome.FAILED && (failureReason == null || failureReason.isBlank())) {
      throw new IllegalArgumentException("A failure reason is required");
    }

    String subject =
        channel == NotificationChannel.SMS
            ? null
            : outcome == PaymentOutcome.COMPLETED ? "Payment completed" : "Payment failed";
    String money = amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    String body =
        "PayLink: payment of EGP "
            + money
            + " to "
            + billerCode
            + (outcome == PaymentOutcome.COMPLETED
                ? " is completed."
                : " failed. Reason: " + failureReason.strip());
    return new RenderedNotification(subject, body);
  }
}
