package com.paylink.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.PaymentOutcome;
import com.paylink.notification.domain.PaymentOutcomeTemplates;
import com.paylink.notification.domain.RenderedNotification;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PaymentOutcomeTemplatesTest {

  private static final String BILLER = "AQUACO";
  private static final String FAILURE = "Payment exceeds the bill amount.";
  private static final PaymentOutcomeTemplates TEMPLATES = new PaymentOutcomeTemplates();

  @Test
  void templateCodeIdentifiesTheOutcomeAndChannel() {
    assertEquals(
        "payment.outcome.v1.COMPLETED.SMS",
        TEMPLATES.templateCode(NotificationChannel.SMS, PaymentOutcome.COMPLETED));
    assertEquals(
        "payment.outcome.v1.FAILED.PUSH",
        TEMPLATES.templateCode(NotificationChannel.PUSH, PaymentOutcome.FAILED));
  }

  @Test
  void completedSmsNamesTheStateAmountAndBiller() {
    RenderedNotification rendered =
        render(NotificationChannel.SMS, PaymentOutcome.COMPLETED, "350.00");

    assertNull(rendered.subject());
    assertEquals("PayLink: payment of EGP 350.00 to AQUACO is completed.", rendered.body());
  }

  @Test
  void completedPushUsesACompletionSubject() {
    RenderedNotification rendered =
        render(NotificationChannel.PUSH, PaymentOutcome.COMPLETED, "350.00");

    assertEquals("Payment completed", rendered.subject());
    assertEquals("PayLink: payment of EGP 350.00 to AQUACO is completed.", rendered.body());
  }

  @Test
  void completedEmailUsesTheSameSubjectAndBody() {
    RenderedNotification rendered =
        render(NotificationChannel.EMAIL, PaymentOutcome.COMPLETED, "350.00");

    assertEquals("Payment completed", rendered.subject());
    assertEquals("PayLink: payment of EGP 350.00 to AQUACO is completed.", rendered.body());
  }

  @Test
  void failedSmsIncludesTheSafeFailureReason() {
    RenderedNotification rendered =
        render(NotificationChannel.SMS, PaymentOutcome.FAILED, "350.00");

    assertNull(rendered.subject());
    assertEquals(
        "PayLink: payment of EGP 350.00 to AQUACO failed. Reason: "
            + "Payment exceeds the bill amount.",
        rendered.body());
  }

  @Test
  void failedPushUsesAFailureSubject() {
    RenderedNotification rendered =
        render(NotificationChannel.PUSH, PaymentOutcome.FAILED, "350.00");

    assertEquals("Payment failed", rendered.subject());
    assertEquals(
        "PayLink: payment of EGP 350.00 to AQUACO failed. Reason: "
            + "Payment exceeds the bill amount.",
        rendered.body());
  }

  @Test
  void amountsRenderWithTwoDecimals() {
    RenderedNotification rendered =
        render(NotificationChannel.SMS, PaymentOutcome.COMPLETED, "350.5");

    assertEquals("PayLink: payment of EGP 350.50 to AQUACO is completed.", rendered.body());
  }

  @Test
  void failureRequiresAReason() {
    assertEquals(
        "A failure reason is required",
        assertThrows(
                IllegalArgumentException.class,
                () ->
                    TEMPLATES.render(
                        NotificationChannel.SMS,
                        PaymentOutcome.FAILED,
                        BILLER,
                        new BigDecimal("350.00"),
                        " "))
            .getMessage());
    assertEquals(
        "A failure reason is required",
        assertThrows(
                IllegalArgumentException.class,
                () ->
                    TEMPLATES.render(
                        NotificationChannel.SMS,
                        PaymentOutcome.FAILED,
                        BILLER,
                        new BigDecimal("350.00"),
                        null))
            .getMessage());
  }

  private static RenderedNotification render(
      NotificationChannel channel, PaymentOutcome outcome, String amount) {
    return TEMPLATES.render(channel, outcome, BILLER, new BigDecimal(amount), FAILURE);
  }
}
