package com.paylink.notification.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.paylink.notification.InMemoryNotificationStore;
import com.paylink.notification.domain.NotificationContact;
import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.notification.domain.PaymentOutcome;
import com.paylink.notification.domain.PaymentOutcomeEvent;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import com.paylink.notification.domain.PaymentOutcomeTemplates;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentOutcomeListenerTest {
  private static final UUID ACCOUNT_ID = new UUID(0, 1);
  private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");

  @Test
  void intakeCreatesTheSmsAndPushRowsThroughTheNotifier() {
    var store = new InMemoryNotificationStore();
    NotificationContactDirectory contacts =
        accountId ->
            accountId.equals(ACCOUNT_ID)
                ? Optional.of(new NotificationContact(ACCOUNT_ID, "01000000001", "push-token-1"))
                : Optional.empty();
    var notifier = new PaymentOutcomeNotifier(new PaymentOutcomeTemplates(), contacts, store);
    var listener = new PaymentOutcomeListener(notifier);

    listener.onPaymentOutcome(completed());

    assertEquals(2, store.size());
  }

  private static PaymentOutcomeEvent completed() {
    return new PaymentOutcomeEvent(
        "event-intake",
        NOW,
        "corr-intake",
        "PL-INTAKE",
        ACCOUNT_ID,
        "AQUACO",
        new BigDecimal("350.00"),
        PaymentOutcome.COMPLETED,
        null,
        null);
  }
}
