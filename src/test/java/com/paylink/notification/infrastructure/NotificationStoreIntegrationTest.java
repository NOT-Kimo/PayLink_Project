package com.paylink.notification.infrastructure;

import static com.paylink.notification.domain.NotificationChannel.PUSH;
import static com.paylink.notification.domain.NotificationChannel.SMS;
import static com.paylink.notification.domain.NotificationStatus.RETRY_PENDING;
import static com.paylink.notification.domain.NotificationStatus.SENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.notification.api.NotificationReadPort;
import com.paylink.notification.api.NotificationReadPort.NotificationSummary;
import com.paylink.notification.domain.Notification;
import com.paylink.notification.domain.NotificationChannel;
import com.paylink.notification.domain.NotificationContact;
import com.paylink.notification.domain.NotificationContactDirectory;
import com.paylink.notification.domain.NotificationScheduler;
import com.paylink.notification.domain.NotificationStore;
import com.paylink.notification.domain.PaymentOutcome;
import com.paylink.notification.domain.PaymentOutcomeEvent;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import com.paylink.notification.domain.PaymentOutcomeTemplates;
import com.paylink.notification.domain.RenderedNotification;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(properties = {"paylink.notifications.poll-interval=1h"})
@Testcontainers
class NotificationStoreIntegrationTest {
  private static final UUID ACCOUNT_ID = new UUID(0, 1);
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final Instant NOW = Instant.parse("2026-12-13T12:00:00Z");
  private static final Duration RETRY_DELAY = Duration.ofMinutes(1);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
    properties.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
  }

  @Autowired private NotificationStore store;
  @Autowired private NotificationReadPort readPort;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private Flyway flyway;
  @Autowired private ApplicationContext context;
  @Autowired private NotificationScheduler scheduler;
  @Autowired private NotificationPoller poller;
  @Autowired private ApplicationEventPublisher publisher;

  @BeforeEach
  void reset() {
    jdbc.update("DELETE FROM notifications");
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
        VALUES (?, 'CUSTOMER', 'Notification Fixture', '01000000044',
                'notification.fixture@example.test', 'fixture')
        ON CONFLICT (id) DO NOTHING
        """,
        ACCOUNT_ID);
    jdbc.update("UPDATE accounts SET push_token = NULL WHERE id = ?", ACCOUNT_ID);
  }

  @Test
  void persistsCompositeIdentityAndDueRows() {
    Notification sms = pending("payment.outcome.v1:event-1", SMS, "01000000001", "PL-DEMO-1");
    Notification push = pending("payment.outcome.v1:event-1", PUSH, "push-token-1", "PL-DEMO-1");

    assertTrue(store.create(sms));
    assertTrue(store.create(push));
    assertFalse(store.create(sms));
    assertEquals(2, count());

    assertEquals(Optional.of(sms), store.find(sms.eventKey(), ACCOUNT_ID, SMS));
    assertEquals(Optional.of(push), store.find(push.eventKey(), ACCOUNT_ID, PUSH));

    Notification due =
        pending("payment.outcome.v1:event-2", SMS, "01000000002", "PL-DEMO-2")
            .withDeliveryState(
                RETRY_PENDING, 1, NOW.minusSeconds(1), NOW, null, "SMS_PROVIDER_DOWN");
    Notification future =
        pending("payment.outcome.v1:event-3", SMS, "01000000003", "PL-DEMO-3")
            .withDeliveryState(
                RETRY_PENDING, 1, NOW.plus(RETRY_DELAY), NOW, null, "SMS_PROVIDER_DOWN");
    Notification sent =
        pending("payment.outcome.v1:event-4", SMS, "01000000004", "PL-DEMO-4")
            .withDeliveryState(SENT, 0, null, NOW, NOW, null);
    assertTrue(store.create(due));
    assertTrue(store.create(future));
    assertTrue(store.create(sent));

    List<Notification> unfinished = store.findUnfinished(NOW);

    assertEquals(3, unfinished.size());
    assertThat(unfinished)
        .extracting(Notification::eventKey)
        .containsExactlyInAnyOrder(
            "payment.outcome.v1:event-1",
            "payment.outcome.v1:event-1",
            "payment.outcome.v1:event-2");
  }

  @Test
  void readsSupportHistoryWithoutDestinationOrContent() {
    Notification sent =
        pending("payment.outcome.v1:history-1", SMS, "01000000001", "PL-HISTORY-1")
            .withDeliveryState(SENT, 0, null, NOW, NOW, null);
    Notification retry =
        pending("payment.outcome.v1:history-2", PUSH, "push-token-1", "PL-HISTORY-1")
            .withDeliveryState(
                RETRY_PENDING, 1, NOW.plus(RETRY_DELAY), NOW, null, "PUSH_PROVIDER_DOWN");
    assertTrue(store.create(sent));
    assertTrue(store.create(retry));

    List<NotificationSummary> history = readPort.byPayment("PL-HISTORY-1");

    assertEquals(2, history.size());
    assertThat(history)
        .extracting(NotificationSummary::channel)
        .containsExactlyInAnyOrder(SMS, PUSH);
    assertThat(history).extracting(NotificationSummary::status).contains(SENT, RETRY_PENDING);
    assertThat(history)
        .filteredOn(summary -> summary.channel() == PUSH)
        .singleElement()
        .satisfies(
            summary -> {
              assertEquals(1, summary.retryCount());
              assertEquals(NOW, summary.lastAttemptAt());
              assertEquals(null, summary.sentAt());
            });
  }

  @Test
  void registersSchedulerAndPollerWhenPersistenceIsEnabled() {
    assertThat(context.getBeansOfType(NotificationScheduler.class)).hasSize(1);
    assertThat(context.getBeansOfType(NotificationPoller.class)).hasSize(1);
  }

  @Test
  void notifierReplayCreatesNoSecondRowsThroughTheStore() {
    NotificationContactDirectory contacts =
        accountId ->
            accountId.equals(ACCOUNT_ID)
                ? Optional.of(new NotificationContact(ACCOUNT_ID, "01000000001", "push-token-1"))
                : Optional.empty();
    var notifier = new PaymentOutcomeNotifier(new PaymentOutcomeTemplates(), contacts, store);
    var event =
        new PaymentOutcomeEvent(
            "event-replay",
            NOW,
            "corr-replay",
            "PL-REPLAY",
            ACCOUNT_ID,
            "AQUACO",
            new BigDecimal("350.00"),
            PaymentOutcome.COMPLETED,
            null,
            null);

    List<Notification> first = notifier.notify(event);
    List<Notification> second = notifier.notify(event);

    assertEquals(2, first.size());
    assertTrue(second.isEmpty());
    assertEquals(2, count());
  }

  @Test
  void publishedOutcomeCreatesOneSmsThroughTheRealContactAdapter() {
    publisher.publishEvent(
        new PaymentOutcomeEvent(
            "event-intake",
            NOW,
            "corr-intake",
            "PL-INTAKE",
            ACCOUNT_ID,
            "AQUACO",
            new BigDecimal("350.00"),
            PaymentOutcome.COMPLETED,
            null,
            null));

    List<NotificationSummary> history = readPort.byPayment("PL-INTAKE");

    assertEquals(1, history.size());
    assertEquals(SMS, history.getFirst().channel());
  }

  @Test
  void publishedOutcomeCreatesSmsAndPushThroughTheRealContactAdapterWhenTokenExists() {
    jdbc.update("UPDATE accounts SET push_token = ? WHERE id = ?", "fcm-real-token-1", ACCOUNT_ID);

    publisher.publishEvent(
        new PaymentOutcomeEvent(
            "event-intake-push",
            NOW,
            "corr-intake-push",
            "PL-INTAKE-PUSH",
            ACCOUNT_ID,
            "AQUACO",
            new BigDecimal("350.00"),
            PaymentOutcome.COMPLETED,
            null,
            null));

    List<NotificationSummary> history = readPort.byPayment("PL-INTAKE-PUSH");
    assertEquals(2, history.size());
    assertThat(history)
        .extracting(NotificationSummary::channel)
        .containsExactlyInAnyOrder(SMS, PUSH);
    Notification push =
        store.find("payment.outcome.v1:event-intake-push", ACCOUNT_ID, PUSH).orElseThrow();
    assertEquals("fcm-real-token-1", push.destination());
  }

  @Test
  void schedulerDeliversDueRowsThroughTheStore() {
    Notification pending =
        pending("payment.outcome.v1:scheduled", SMS, "01000000009", "PL-SCHEDULED");
    assertTrue(store.create(pending));

    List<Notification> updated = scheduler.deliverDue(NOW);

    assertEquals(1, updated.size());
    Notification stored = store.find(pending.eventKey(), ACCOUNT_ID, SMS).orElseThrow();
    assertEquals(SENT, stored.status());
    assertEquals(NOW, stored.sentAt());
  }

  @Test
  void pollerDeliversPendingRowsThroughTheStore() {
    Notification pending = pending("payment.outcome.v1:poller", SMS, "01000000010", "PL-POLLER");
    assertTrue(store.create(pending));

    poller.deliverDue();

    Notification stored = store.find(pending.eventKey(), ACCOUNT_ID, SMS).orElseThrow();
    assertEquals(SENT, stored.status());
  }

  @Test
  void upgradesAnExistingV1ThroughV14() {
    var config = flyway.getConfiguration();
    String schema = "z2_upgrade";
    var baseline =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations("classpath:db/migration")
            .target("1")
            .load();
    assertEquals(1, baseline.migrate().migrationsExecuted);
    var upgraded =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations(config.getLocations())
            .placeholders(config.getPlaceholders())
            .load();
    assertThat(upgraded.migrate().migrations)
        .extracting(migration -> migration.version)
        .containsExactly("2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14");
    upgraded.validate();
    assertEquals(0, upgraded.migrate().migrationsExecuted);
  }

  private static Notification pending(
      String eventKey, NotificationChannel channel, String destination, String paymentReference) {
    return Notification.pending(
        eventKey,
        ACCOUNT_ID,
        "payment.outcome.v1.COMPLETED." + channel.name(),
        paymentReference,
        channel,
        destination,
        new RenderedNotification(channel == SMS ? null : "Payment completed", "Payment completed"));
  }

  private int count() {
    return jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class);
  }
}
