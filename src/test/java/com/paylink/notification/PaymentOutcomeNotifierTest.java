package com.paylink.notification;

import static com.paylink.notification.domain.NotificationChannel.PUSH;
import static com.paylink.notification.domain.NotificationChannel.SMS;
import static com.paylink.notification.domain.NotificationStatus.PENDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationContact;
import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.notification.domain.NotificationStore;
import com.paylink.notification.domain.PaymentOutcome;
import com.paylink.notification.domain.PaymentOutcomeEvent;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import com.paylink.notification.domain.PaymentOutcomeTemplates;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentOutcomeNotifierTest {

  private static final UUID ACCOUNT_ID = new UUID(0, 1);
  private static final String PHONE = "01000000001";
  private static final String PUSH_TOKEN = "push-token-1";
  private static final String EVENT_ID = "00000000-0000-4000-8000-000000000101";
  private static final Instant OCCURRED_AT = Instant.parse("2026-12-12T12:00:00Z");
  private static final String COMPLETED_BODY =
      "PayLink: payment of EGP 350.00 to AQUACO is completed.";
  private static final String FAILED_BODY =
      "PayLink: payment of EGP 350.00 to AQUACO failed. Reason: "
          + "Payment exceeds the bill amount.";

  @Test
  void completedEventCreatesOneSmsAndOnePushWithStableKeys() {
    var store = new InMemoryStore();
    var contacts = directory(new NotificationContact(ACCOUNT_ID, PHONE, PUSH_TOKEN));

    List<Notification> created = notifier(store, contacts).notify(completed());

    assertEquals(2, created.size());
    Notification sms = created.get(0);
    assertEquals(SMS, sms.channel());
    assertEquals(PHONE, sms.destination());
    assertEquals(PENDING, sms.status());
    assertEquals(0, sms.retryCount());
    assertNull(sms.content().subject());
    assertEquals(COMPLETED_BODY, sms.content().body());
    assertEquals("payment.outcome.v1:" + EVENT_ID + ":" + ACCOUNT_ID + ":SMS", sms.eventKey());

    Notification push = created.get(1);
    assertEquals(PUSH, push.channel());
    assertEquals(PUSH_TOKEN, push.destination());
    assertEquals("Payment completed", push.content().subject());
    assertEquals(COMPLETED_BODY, push.content().body());
    assertEquals("payment.outcome.v1:" + EVENT_ID + ":" + ACCOUNT_ID + ":PUSH", push.eventKey());
    assertEquals(2, store.size());
  }

  @Test
  void failedEventAddsTheSafeReasonToBothMessages() {
    var store = new InMemoryStore();
    var contacts = directory(new NotificationContact(ACCOUNT_ID, PHONE, PUSH_TOKEN));

    List<Notification> created =
        notifier(store, contacts).notify(failed("Payment exceeds the bill amount."));

    assertEquals(2, created.size());
    assertEquals(FAILED_BODY, created.get(0).content().body());
    assertEquals("Payment failed", created.get(1).content().subject());
    assertEquals(FAILED_BODY, created.get(1).content().body());
  }

  @Test
  void duplicateEventCreatesNoSecondDeliveries() {
    var store = new InMemoryStore();
    var notifier =
        notifier(store, directory(new NotificationContact(ACCOUNT_ID, PHONE, PUSH_TOKEN)));

    List<Notification> first = notifier.notify(completed());
    List<Notification> second = notifier.notify(completed());

    assertEquals(2, first.size());
    assertTrue(second.isEmpty());
    assertEquals(2, store.size());
    assertEquals(first, store.all());
  }

  @Test
  void unknownRecipientCreatesNothing() {
    var store = new InMemoryStore();

    List<Notification> created = notifier(store, accountId -> Optional.empty()).notify(completed());

    assertTrue(created.isEmpty());
    assertEquals(0, store.size());
  }

  @Test
  void contactWithoutPushTokenStillCreatesTheSms() {
    var store = new InMemoryStore();
    var contacts = directory(new NotificationContact(ACCOUNT_ID, PHONE, null));

    List<Notification> created = notifier(store, contacts).notify(completed());

    assertEquals(1, created.size());
    assertEquals(SMS, created.getFirst().channel());
    assertEquals(1, store.size());
  }

  private static PaymentOutcomeEvent completed() {
    return event(PaymentOutcome.COMPLETED, null);
  }

  private static PaymentOutcomeEvent failed(String message) {
    return event(PaymentOutcome.FAILED, message);
  }

  private static PaymentOutcomeEvent event(PaymentOutcome outcome, String message) {
    return new PaymentOutcomeEvent(
        EVENT_ID,
        OCCURRED_AT,
        "corr-1",
        "PL-DEMO-1",
        ACCOUNT_ID,
        "AQUACO",
        new BigDecimal("350.00"),
        outcome,
        outcome == PaymentOutcome.FAILED ? "AMOUNT_EXCEEDS_BILL" : null,
        message);
  }

  private static PaymentOutcomeNotifier notifier(
      NotificationStore store, NotificationContactDirectory contacts) {
    return new PaymentOutcomeNotifier(new PaymentOutcomeTemplates(), contacts, store);
  }

  private static NotificationContactDirectory directory(NotificationContact contact) {
    return accountId ->
        accountId.equals(contact.accountId()) ? Optional.of(contact) : Optional.empty();
  }

  private static final class InMemoryStore implements NotificationStore {
    private final Map<String, Notification> byKey = new LinkedHashMap<>();

    @Override
    public Optional<Notification> findByEventKey(String eventKey) {
      return Optional.ofNullable(byKey.get(eventKey));
    }

    @Override
    public void save(Notification notification) {
      byKey.put(notification.eventKey(), notification);
    }

    private List<Notification> all() {
      return List.copyOf(byKey.values());
    }

    private int size() {
      return byKey.size();
    }
  }
}
