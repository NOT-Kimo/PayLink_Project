package com.paylink.notification;

import static com.paylink.notification.domain.NotificationChannel.EMAIL;
import static com.paylink.notification.domain.NotificationChannel.SMS;
import static com.paylink.notification.domain.NotificationStatus.RETRY_PENDING;
import static com.paylink.notification.domain.NotificationStatus.SENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationDelivery;
import com.paylink.notification.domain.RenderedNotification;
import com.paylink.notification.infrastructure.MockNotificationTransport;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MockNotificationTransportTest {

  private static final UUID ACCOUNT_ID = new UUID(0, 1);
  private static final String PHONE = "01000000001";
  private static final RenderedNotification CONTENT =
      new RenderedNotification(null, "Payment completed");
  private static final Duration RETRY_DELAY = Duration.ofMinutes(1);
  private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

  @Test
  void successfulDeliveryIsRecordedAsSimulated() {
    var transport = new MockNotificationTransport(SMS, 0);

    var result = transport.send(PHONE, CONTENT);

    assertTrue(result.delivered());
    assertEquals(1, transport.deliveries().size());
    var delivery = transport.deliveries().getFirst();
    assertEquals(PHONE, delivery.destination());
    assertEquals(CONTENT, delivery.content());
    assertTrue(delivery.result().delivered());
  }

  @Test
  void configuredOutageFailsThenRecovers() {
    var transport = new MockNotificationTransport(SMS, 2);

    assertFalse(transport.send(PHONE, CONTENT).delivered());
    assertFalse(transport.send(PHONE, CONTENT).delivered());
    assertTrue(transport.send(PHONE, CONTENT).delivered());

    assertEquals(3, transport.deliveries().size());
    assertEquals("SIMULATED_SMS_OUTAGE", transport.deliveries().get(0).result().errorCode());
    assertEquals("SIMULATED_SMS_OUTAGE", transport.deliveries().get(1).result().errorCode());
    assertTrue(transport.deliveries().get(2).result().delivered());
  }

  @Test
  void emailUsesTheSameDeliveryModel() {
    var transport = new MockNotificationTransport(EMAIL, 0);
    var content = new RenderedNotification("Payment completed", "Payment completed.");

    assertTrue(transport.send("customer@example.test", content).delivered());
    assertEquals("customer@example.test", transport.deliveries().getFirst().destination());
  }

  @Test
  void negativeSimulatedFailuresAreRejected() {
    assertThrows(IllegalArgumentException.class, () -> new MockNotificationTransport(SMS, -1));
  }

  @Test
  void deliveryEngineRecoversFromAMockOutage() {
    var transport = new MockNotificationTransport(SMS, 1);
    var delivery = new NotificationDelivery(Map.of(SMS, transport), 3, RETRY_DELAY);
    Notification pending =
        Notification.pending(
            "payment.outcome.v1:e1",
            ACCOUNT_ID,
            "payment.outcome.v1.COMPLETED.SMS",
            "PL-DEMO-1",
            SMS,
            PHONE,
            CONTENT);

    Notification retry = delivery.deliver(pending, NOW);
    Notification sent = delivery.deliver(retry, NOW.plus(RETRY_DELAY));

    assertEquals(RETRY_PENDING, retry.status());
    assertEquals(SENT, sent.status());
    assertEquals(2, transport.deliveries().size());
    assertEquals("SIMULATED_SMS_OUTAGE", transport.deliveries().get(0).result().errorCode());
    assertTrue(transport.deliveries().get(1).result().delivered());
  }
}
