package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.PaymentOutcome;
import com.paylink.notification.domain.PaymentOutcomeEvent;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Stage B broker intake for {@code PaymentOutcome.v1} (Z3 prep). Parses the versioned envelope from
 * {@code docs/phase-2/contracts.md} and delegates to the same notifier handler as the Stage A
 * in-app listener; the notification store deduplicates by event key, so broker replays are safe.
 * Malformed or unsupported messages are poison: they reject straight to the dead-letter queue
 * instead of being retried. Registered only when {@code paylink.notifications.broker-enabled=true}
 * (see {@link NotificationBrokerConfiguration}).
 */
final class PaymentOutcomeBrokerListener {

  private final PaymentOutcomeNotifier notifier;
  private final ObjectMapper json;

  PaymentOutcomeBrokerListener(PaymentOutcomeNotifier notifier, ObjectMapper json) {
    this.notifier = Objects.requireNonNull(notifier, "A payment outcome notifier is required");
    this.json = Objects.requireNonNull(json, "An object mapper is required");
  }

  @RabbitListener(queues = NotificationBrokerConfiguration.NOTIFICATIONS_QUEUE)
  public void onMessage(String body) {
    notifier.notify(parse(body));
  }

  private PaymentOutcomeEvent parse(String body) {
    JsonNode root;
    try {
      root = json.readTree(body);
    } catch (RuntimeException malformed) {
      throw reject("PaymentOutcome envelope is not valid JSON", malformed);
    }
    if (root == null || !root.isObject()) {
      throw reject("PaymentOutcome envelope must be a JSON object");
    }
    if (!"PaymentOutcome".equals(text(root, "type")) || root.path("schemaVersion").asInt(-1) != 1) {
      throw reject("Unsupported PaymentOutcome envelope type or schema version");
    }
    JsonNode payload = root.path("payload");
    if (!payload.isObject()) {
      throw reject("PaymentOutcome payload is missing");
    }
    try {
      return new PaymentOutcomeEvent(
          requiredText(root, "eventId"),
          optionalInstant(text(root, "occurredAt")),
          text(root, "correlationId"),
          text(payload, "paymentReference"),
          UUID.fromString(requiredText(payload, "recipientAccountId")),
          requiredText(payload, "billerCode"),
          new BigDecimal(requiredText(payload, "billAmount")),
          PaymentOutcome.valueOf(requiredText(payload, "outcome")),
          text(payload, "reasonCode"),
          text(payload, "message"));
    } catch (AmqpRejectAndDontRequeueException poison) {
      throw poison;
    } catch (RuntimeException invalid) {
      throw reject("PaymentOutcome payload is invalid", invalid);
    }
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || !value.isString() ? null : value.asString();
  }

  private static String requiredText(JsonNode node, String field) {
    String value = text(node, field);
    if (value == null || value.isBlank()) {
      throw reject("PaymentOutcome field '" + field + "' is required");
    }
    return value;
  }

  private static Instant optionalInstant(String value) {
    return value == null || value.isBlank() ? null : Instant.parse(value);
  }

  private static AmqpRejectAndDontRequeueException reject(String message) {
    return new AmqpRejectAndDontRequeueException(message);
  }

  private static AmqpRejectAndDontRequeueException reject(String message, Throwable cause) {
    return new AmqpRejectAndDontRequeueException(message, cause);
  }
}
