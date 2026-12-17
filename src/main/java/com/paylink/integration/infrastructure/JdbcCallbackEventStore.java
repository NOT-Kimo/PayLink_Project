package com.paylink.integration.infrastructure;

import com.paylink.integration.domain.CallbackEventStore;
import com.paylink.payment.api.FinalOutcome;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** PostgreSQL store for callback event deduplication and duplicate auditing. */
final class JdbcCallbackEventStore implements CallbackEventStore {

  private static final String FIND_SQL =
      """
      SELECT id, payment_reference, result, processing_status,
             normalized_payload->>'providerRef' AS provider_ref,
             normalized_payload->>'reasonCode' AS reason_code,
             duplicate_count
      FROM callback_events
      WHERE biller_id = ? AND event_key = ?
      FOR UPDATE
      """;

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  JdbcCallbackEventStore(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  public Optional<StoredEvent> lockAndFind(UUID billerId, String eventKey) {
    jdbc.query(
        "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
        statement -> statement.setString(1, billerId + ":" + eventKey),
        results -> {});
    return jdbc
        .query(
            FIND_SQL,
            (results, rowNumber) ->
                new StoredEvent(
                    results.getObject("id", UUID.class),
                    results.getString("payment_reference"),
                    FinalOutcome.valueOf(results.getString("result")),
                    ProcessingStatus.valueOf(results.getString("processing_status")),
                    Optional.ofNullable(results.getString("provider_ref")),
                    Optional.ofNullable(results.getString("reason_code")),
                    results.getInt("duplicate_count")),
            billerId,
            eventKey)
        .stream()
        .findFirst();
  }

  @Override
  public void insert(NewEvent event) {
    jdbc.update(
        """
        INSERT INTO callback_events (
            id, biller_id, payment_id, event_key, payment_reference, result, processing_status,
            normalized_payload, duplicate_count, first_received_at, last_received_at, processed_at)
        VALUES (?, ?, NULL, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
        """,
        statement -> {
          statement.setObject(1, event.id());
          statement.setObject(2, event.billerId());
          statement.setString(3, event.eventKey());
          statement.setString(4, event.paymentReference());
          statement.setString(5, event.result().name());
          statement.setString(6, event.processingStatus().name());
          statement.setString(7, json.writeValueAsString(event.normalizedPayload()));
          statement.setInt(8, event.duplicateCount());
          statement.setObject(9, event.firstReceivedAt().atOffset(ZoneOffset.UTC));
          statement.setObject(10, event.lastReceivedAt().atOffset(ZoneOffset.UTC));
          statement.setObject(11, event.processedAt().atOffset(ZoneOffset.UTC));
        });
  }

  @Override
  public void recordDuplicate(UUID eventId, Instant receivedAt) {
    jdbc.update(
        """
        UPDATE callback_events
        SET duplicate_count = duplicate_count + 1, last_received_at = ?
        WHERE id = ?
        """,
        receivedAt.atOffset(ZoneOffset.UTC),
        eventId);
  }
}
