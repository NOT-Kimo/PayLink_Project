package com.paylink.notification.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/**
 * Stage B broker consumer against a real RabbitMQ: the contract sample event creates the receipt
 * row, a replay creates no second row, and a malformed message lands in the DLQ.
 */
@SpringBootTest(
    properties = {
      "paylink.notifications.broker-enabled=true",
      "paylink.notifications.poll-interval=1h"
    })
@Testcontainers
class NotificationBrokerIntegrationTest {

  private static final UUID ACCOUNT_ID = new UUID(0, 1);
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final String COMPLETED_JSON =
      """
      {"eventId":"00000000-0000-4000-8000-000000000101","type":"PaymentOutcome",\
      "schemaVersion":1,"occurredAt":"2026-12-08T14:00:00Z",\
      "correlationId":"broker-it",\
      "payload":{"paymentReference":"PL-BROKER-1","recipientAccountId":"%s",\
      "billerCode":"ELECTROCO","billAmount":"350.00","outcome":"COMPLETED"}}
      """
          .formatted(ACCOUNT_ID);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Container
  static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4-management-alpine");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add("spring.rabbitmq.host", rabbitmq::getHost);
    registry.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
    registry.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
    registry.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
    registry.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
  }

  @Autowired private RabbitTemplate rabbitTemplate;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void reset() {
    jdbc.update("DELETE FROM notifications");
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
        VALUES (?, 'CUSTOMER', 'Broker Fixture', '01000000045',
                'broker.fixture@example.test', 'fixture')
        ON CONFLICT (id) DO NOTHING
        """,
        ACCOUNT_ID);
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () -> {
              try {
                rabbitTemplate.execute(
                    channel -> {
                      channel.queueDeclarePassive("paylink.notifications");
                      return null;
                    });
              } catch (RuntimeException notDeclaredYet) {
                throw new AssertionError("notifications queue not declared yet", notDeclaredYet);
              }
            });
  }

  @Test
  void publishedOutcomeCreatesOneReceiptAndReplayIsDeduplicated() {
    rabbitTemplate.convertAndSend("paylink.events", "payment.outcome.v1", COMPLETED_JSON);

    // SMS only: the seeded contact has a phone but no push token.
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class))
                    .isEqualTo(1));

    rabbitTemplate.convertAndSend("paylink.events", "payment.outcome.v1", COMPLETED_JSON);

    await()
        .during(Duration.ofSeconds(3))
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(
            () ->
                assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class))
                    .isEqualTo(1));
  }

  @Test
  void malformedMessageLandsInDeadLetterQueue() {
    rabbitTemplate.convertAndSend("paylink.events", "payment.outcome.v1", "not-json");

    Message dead =
        rabbitTemplate.receive("paylink.notifications.dlq", Duration.ofSeconds(15).toMillis());
    assertThat(dead).isNotNull();
    assertThat(new String(dead.getBody(), StandardCharsets.UTF_8)).isEqualTo("not-json");
  }
}
