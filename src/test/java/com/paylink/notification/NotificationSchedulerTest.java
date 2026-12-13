package com.paylink.notification;

import static com.paylink.notification.domain.NotificationChannel.SMS;
import static com.paylink.notification.domain.NotificationStatus.PENDING;
import static com.paylink.notification.domain.NotificationStatus.RETRY_PENDING;
import static com.paylink.notification.domain.NotificationStatus.SENT;
import static com.paylink.notification.domain.NotificationStatus.UNDELIVERED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationDelivery;
import com.paylink.notification.domain.NotificationScheduler;
import com.paylink.notification.domain.NotificationStatus;
import com.paylink.notification.domain.RenderedNotification;
import com.paylink.notification.infrastructure.MockNotificationTransport;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationSchedulerTest {

  private static final UUID ACCOUNT_ID = new UUID(0, 1);
  private static final String TEMPLATE = "payment.outcome.v1.COMPLETED.SMS";
  private static final String PAYMENT_REFERENCE = "PL-DEMO-1";
  private static final String DESTINATION = "01000000001";
  private static final RenderedNotification CONTENT =
      new RenderedNotification(null, "Payment completed");
  private static final Duration RETRY_DELAY = Duration.ofMinutes(1);
  private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

  @Test
  void deliversPendingAndDueRetriesOnly() {
    var store = new InMemoryNotificationStore();
    store.create(pending("pending"));
    store.create(state("retry-due", RETRY_PENDING, NOW.minusSeconds(1)));
    store.create(state("retry-future", RETRY_PENDING, NOW.plus(RETRY_DELAY)));
    store.create(state("sent", SENT, null));
    store.create(state("undelivered", UNDELIVERED, null));
    var transport = new MockNotificationTransport(SMS, 0);
    var scheduler = scheduler(store, transport);

    List<Notification> updated = scheduler.deliverDue(NOW);

    assertEquals(2, updated.size());
    assertEquals(SENT, store.get("pending").status());
    assertEquals(SENT, store.get("retry-due").status());
    assertEquals(RETRY_PENDING, store.get("retry-future").status());
    assertEquals(SENT, store.get("sent").status());
    assertEquals(UNDELIVERED, store.get("undelivered").status());
    assertEquals(2, transport.deliveries().size());
  }

  @Test
  void terminalNotificationsAreNotDeliveredAgain() {
    var store = new InMemoryNotificationStore();
    store.create(pending("pending"));
    store.create(state("retry-due", RETRY_PENDING, NOW.minusSeconds(1)));
    var transport = new MockNotificationTransport(SMS, 0);
    var scheduler = scheduler(store, transport);
    assertTrue(scheduler.deliverDue(NOW).size() == 2);

    List<Notification> second = scheduler.deliverDue(NOW);

    assertTrue(second.isEmpty());
    assertEquals(2, transport.deliveries().size());
  }

  private static NotificationScheduler scheduler(
      InMemoryNotificationStore store, MockNotificationTransport transport) {
    return new NotificationScheduler(
        store, new NotificationDelivery(Map.of(SMS, transport), 3, RETRY_DELAY));
  }

  private static Notification pending(String eventKey) {
    return Notification.pending(
        eventKey, ACCOUNT_ID, TEMPLATE, PAYMENT_REFERENCE, SMS, DESTINATION, CONTENT);
  }

  private static Notification state(
      String eventKey, NotificationStatus status, Instant nextAttemptAt) {
    int retryCount =
        switch (status) {
          case PENDING -> 0;
          case RETRY_PENDING -> 1;
          case SENT, UNDELIVERED -> 3;
        };
    return pending(eventKey)
        .withDeliveryState(
            status,
            retryCount,
            nextAttemptAt,
            status == PENDING ? null : NOW,
            status == SENT ? NOW : null,
            status == RETRY_PENDING || status == UNDELIVERED ? "SMS_PROVIDER_DOWN" : null);
  }
}
