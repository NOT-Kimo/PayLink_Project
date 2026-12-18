package com.paylink.events.infrastructure;

import com.paylink.events.infrastructure.JdbcOutboxAdapter.OutboxMessage;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import tools.jackson.databind.ObjectMapper;

/** Publishes one claimed outbox row to RabbitMQ and waits for a publisher confirm. */
final class RabbitOutboxPublisher {

  static final String EXCHANGE = "paylink.events";

  private final RabbitTemplate rabbit;
  private final ObjectMapper json;
  private final Duration confirmTimeout;

  RabbitOutboxPublisher(RabbitTemplate rabbit, ObjectMapper json, Duration confirmTimeout) {
    this.rabbit = Objects.requireNonNull(rabbit, "rabbit");
    this.json = Objects.requireNonNull(json, "json");
    this.confirmTimeout = Objects.requireNonNull(confirmTimeout, "confirmTimeout");
  }

  void publish(OutboxMessage message) {
    String envelope = envelope(message);
    rabbit.invoke(
        operations -> {
          operations.convertAndSend(
              EXCHANGE,
              message.routingKey(),
              envelope,
              new CorrelationData(message.id().toString()));
          operations.waitForConfirmsOrDie(confirmTimeout.toMillis());
          return null;
        });
  }

  private String envelope(OutboxMessage message) {
    Map<String, Object> envelope = new LinkedHashMap<>();
    envelope.put("eventId", message.id().toString());
    envelope.put("type", message.type());
    envelope.put("schemaVersion", message.schemaVersion());
    envelope.put("occurredAt", message.occurredAt().toString());
    envelope.put("correlationId", message.correlationId());
    envelope.put("payload", json.readTree(message.payloadJson()));
    return json.writeValueAsString(envelope);
  }
}
