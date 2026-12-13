package com.paylink.notification;

import static com.paylink.notification.domain.NotificationStatus.RETRY_PENDING;
import static com.paylink.notification.domain.NotificationStatus.SENT;
import static com.paylink.notification.domain.NotificationStatus.UNDELIVERED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.paylink.notification.domain.DeliveryResult;
import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationDelivery;
import com.paylink.notification.domain.NotificationStatus;
import com.paylink.notification.domain.NotificationTransport;
import com.paylink.notification.domain.RenderedNotification;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationDeliveryTest {

  private static final UUID ACCOUNT_ID = new UUID(0, 1);
  private static final String EVENT_KEY = "payment.outcome.v1:e1";
  private static final String TEMPLATE = "payment.outcome.v1.COMPLETED.SMS";
  private static final String PAYMENT_REFERENCE = "PL-DEMO-1";
  private static final String DESTINATION = "01000000001";
  private static final RenderedNotification CONTENT =
      new RenderedNotification(null, "Payment completed");
  private static final Notification PENDING =
      Notification.pending(
          EVENT_KEY,
          ACCOUNT_ID,
          TEMPLATE,
          PAYMENT_REFERENCE,
          NotificationChannel.SMS,
          DESTINATION,
          CONTENT);
  private static final Duration RETRY_DELAY = Duration.ofMinutes(1);
  private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

  @Test
  void successfulFirstAttemptMarksSent() {
    var transport = new ScriptedTransport(DeliveryResult.sent());

    Notification result = delivery(transport, 3).deliver(PENDING, NOW);

    assertEquals(SENT, result.status());
    assertEquals(0, result.retryCount());
    assertEquals(NOW, result.sentAt());
    assertEquals(NOW, result.lastAttemptAt());
    assertNull(result.nextAttemptAt());
    assertEquals(EVENT_KEY, result.eventKey());
    assertEquals(ACCOUNT_ID, result.recipientAccountId());
    assertEquals(TEMPLATE, result.templateCode());
    assertEquals(PAYMENT_REFERENCE, result.paymentReference());
    assertEquals(1, transport.attempts());
  }

  @Test
  void failedAttemptSchedulesTheFirstRetry() {
    var transport = new ScriptedTransport(DeliveryResult.failed("SMS_PROVIDER_DOWN"));

    Notification result = delivery(transport, 3).deliver(PENDING, NOW);

    assertEquals(RETRY_PENDING, result.status());
    assertEquals(1, result.retryCount());
    assertEquals(NOW, result.lastAttemptAt());
    assertEquals(NOW.plus(RETRY_DELAY), result.nextAttemptAt());
    assertEquals("SMS_PROVIDER_DOWN", result.lastErrorCode());
    assertNull(result.sentAt());
    assertEquals(1, transport.attempts());
  }

  @Test
  void transientFailureRecoversOnTheNextDueAttempt() {
    var transport =
        new ScriptedTransport(DeliveryResult.failed("SMS_PROVIDER_DOWN"), DeliveryResult.sent());
    NotificationDelivery delivery = delivery(transport, 3);

    Notification retry = delivery.deliver(PENDING, NOW);
    Notification sent = delivery.deliver(retry, NOW.plus(RETRY_DELAY));

    assertEquals(SENT, sent.status());
    assertEquals(1, sent.retryCount());
    assertEquals(NOW.plus(RETRY_DELAY), sent.sentAt());
    assertNull(sent.nextAttemptAt());
    assertEquals(2, transport.attempts());
  }

  @Test
  void retryIsNotAttemptedBeforeItsDueTime() {
    var transport =
        new ScriptedTransport(DeliveryResult.failed("SMS_PROVIDER_DOWN"), DeliveryResult.sent());
    NotificationDelivery delivery = delivery(transport, 3);

    Notification retry = delivery.deliver(PENDING, NOW);
    Notification early = delivery.deliver(retry, NOW.plusSeconds(30));

    assertEquals(retry, early);
    assertEquals(1, transport.attempts());

    delivery.deliver(early, NOW.plus(RETRY_DELAY));
    assertEquals(2, transport.attempts());
  }

  @Test
  void threeRetriesThenUndelivered() {
    var transport =
        new ScriptedTransport(
            DeliveryResult.failed("SMS_PROVIDER_DOWN"),
            DeliveryResult.failed("SMS_PROVIDER_DOWN"),
            DeliveryResult.failed("SMS_PROVIDER_DOWN"),
            DeliveryResult.failed("SMS_PROVIDER_DOWN"));
    NotificationDelivery delivery = delivery(transport, 3);

    Notification current = PENDING;
    Instant attemptAt = NOW;
    for (int attempt = 1; attempt <= 4; attempt++) {
      current = delivery.deliver(current, attemptAt);
      attemptAt = attemptAt.plus(RETRY_DELAY);
    }

    assertEquals(UNDELIVERED, current.status());
    assertEquals(3, current.retryCount());
    assertNull(current.nextAttemptAt());
    assertEquals("SMS_PROVIDER_DOWN", current.lastErrorCode());
    assertEquals(4, transport.attempts());
  }

  @Test
  void retriesComeFromConfiguration() {
    var transport =
        new ScriptedTransport(
            DeliveryResult.failed("SMS_PROVIDER_DOWN"), DeliveryResult.failed("SMS_PROVIDER_DOWN"));
    NotificationDelivery delivery = delivery(transport, 1);

    Notification first = delivery.deliver(PENDING, NOW);
    Notification second = delivery.deliver(first, NOW.plus(RETRY_DELAY));

    assertEquals(UNDELIVERED, second.status());
    assertEquals(1, second.retryCount());
    assertEquals(2, transport.attempts());
  }

  @Test
  void sentNotificationsAreNotDeliveredAgain() {
    var transport = new ScriptedTransport(DeliveryResult.sent());
    NotificationDelivery delivery = delivery(transport, 3);
    Notification sent = delivery.deliver(PENDING, NOW);

    assertEquals(sent, delivery.deliver(sent, NOW.plusSeconds(10)));
    assertEquals(1, transport.attempts());
  }

  @Test
  void undeliveredNotificationsAreNotDeliveredAgain() {
    var transport =
        new ScriptedTransport(
            DeliveryResult.failed("SMS_PROVIDER_DOWN"),
            DeliveryResult.failed("SMS_PROVIDER_DOWN"),
            DeliveryResult.failed("SMS_PROVIDER_DOWN"),
            DeliveryResult.failed("SMS_PROVIDER_DOWN"));
    NotificationDelivery delivery = delivery(transport, 3);
    Notification current = PENDING;
    Instant attemptAt = NOW;
    for (int attempt = 1; attempt <= 4; attempt++) {
      current = delivery.deliver(current, attemptAt);
      attemptAt = attemptAt.plus(RETRY_DELAY);
    }

    assertEquals(NotificationStatus.UNDELIVERED, current.status());
    assertEquals(current, delivery.deliver(current, attemptAt));
    assertEquals(4, transport.attempts());
  }

  @Test
  void transportExceptionBecomesARetryableFailure() {
    NotificationDelivery delivery =
        new NotificationDelivery(
            Map.of(
                NotificationChannel.SMS,
                (destination, content) -> {
                  throw new IllegalStateException("Provider is down");
                }),
            3,
            RETRY_DELAY);

    Notification result = delivery.deliver(PENDING, NOW);

    assertEquals(RETRY_PENDING, result.status());
    assertEquals(1, result.retryCount());
    assertEquals("TRANSPORT_ERROR", result.lastErrorCode());
  }

  private static NotificationDelivery delivery(NotificationTransport transport, int retries) {
    return new NotificationDelivery(
        Map.of(NotificationChannel.SMS, transport), retries, RETRY_DELAY);
  }

  private static final class ScriptedTransport implements NotificationTransport {
    private final Deque<DeliveryResult> results = new ArrayDeque<>();
    private int attempts;

    private ScriptedTransport(DeliveryResult... results) {
      this.results.addAll(List.of(results));
    }

    @Override
    public DeliveryResult send(String destination, RenderedNotification content) {
      attempts++;
      return results.isEmpty() ? DeliveryResult.sent() : results.removeFirst();
    }

    private int attempts() {
      return attempts;
    }
  }
}
