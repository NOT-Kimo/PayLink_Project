package com.paylink.events.infrastructure;

import com.paylink.events.api.OutboxEvent;
import com.paylink.events.api.OutboxPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** JDBC V12 outbox writer and relay store. */
final class JdbcOutboxAdapter implements OutboxPort {

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  JdbcOutboxAdapter(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    this.json = Objects.requireNonNull(json, "json");
  }

  @Override
  public void append(OutboxEvent event) {
    Objects.requireNonNull(event, "event");
    JsonNode payload;
    try {
      payload = json.readTree(event.payloadJson());
    } catch (RuntimeException invalid) {
      throw new IllegalArgumentException("Outbox payload must be valid JSON", invalid);
    }
    if (payload == null || !payload.isObject()) {
      throw new IllegalArgumentException("Outbox payload must be a JSON object");
    }
    jdbc.update(
        """
        INSERT INTO outbox_events (
            id, event_key, type, schema_version, routing_key, occurred_at,
            correlation_id, payload)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)
        """,
        ps -> {
          ps.setObject(1, event.eventId());
          ps.setString(2, event.eventKey());
          ps.setString(3, event.type());
          ps.setInt(4, event.schemaVersion());
          ps.setString(5, event.routingKey());
          ps.setObject(6, event.occurredAt().atOffset(ZoneOffset.UTC));
          ps.setString(7, event.correlationId());
          ps.setString(8, json.writeValueAsString(payload));
        });
  }

  List<OutboxMessage> claimReady(Instant now, Instant leaseUntil, int limit) {
    return jdbc.query(
        """
        UPDATE outbox_events
        SET attempt_count = attempt_count + 1,
            next_attempt_at = ?
        WHERE id IN (
            SELECT id FROM outbox_events
            WHERE published_at IS NULL AND next_attempt_at <= ?
            ORDER BY next_attempt_at, occurred_at, id
            LIMIT ?
            FOR UPDATE SKIP LOCKED
        )
        RETURNING id, event_key, type, schema_version, routing_key, occurred_at,
                  correlation_id, payload::text AS payload, attempt_count
        """,
        (rs, row) ->
            new OutboxMessage(
                rs.getObject("id", UUID.class),
                rs.getString("event_key"),
                rs.getString("type"),
                rs.getInt("schema_version"),
                rs.getString("routing_key"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getString("correlation_id"),
                rs.getString("payload"),
                rs.getInt("attempt_count")),
        OffsetDateTime.ofInstant(leaseUntil, ZoneOffset.UTC),
        OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
        limit);
  }

  void markPublished(UUID id, Instant publishedAt) {
    jdbc.update(
        "UPDATE outbox_events SET published_at = ? WHERE id = ? AND published_at IS NULL",
        Timestamp.from(publishedAt),
        id);
  }

  void markFailed(UUID id, Instant nextAttemptAt) {
    jdbc.update(
        "UPDATE outbox_events SET next_attempt_at = ? WHERE id = ? AND published_at IS NULL",
        Timestamp.from(nextAttemptAt),
        id);
  }

  record OutboxMessage(
      UUID id,
      String eventKey,
      String type,
      int schemaVersion,
      String routingKey,
      Instant occurredAt,
      String correlationId,
      String payloadJson,
      int attemptCount) {}
}
