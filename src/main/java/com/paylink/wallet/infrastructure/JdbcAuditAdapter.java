package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import java.sql.Timestamp;
import java.sql.Types;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
class JdbcAuditAdapter implements AuditPort {

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  JdbcAuditAdapter(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  @Transactional
  public void append(AuditEvent event) {
    jdbc.update(
        """
        INSERT INTO audit_events (
            actor_account_id, ledger_transaction_id, actor_type, action,
            subject_type, subject_id, reason, correlation_id, metadata, occurred_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
        """,
        new Object[] {
          event.actorAccountId().orElse(null),
          event.ledgerTransactionId().orElse(null),
          event.actorType(),
          event.action(),
          event.subjectType(),
          event.subjectId(),
          event.reason().orElse(null),
          event.correlationId().orElse(null),
          json.writeValueAsString(event.redactedChanges()),
          Timestamp.from(event.occurredAt())
        },
        new int[] {
          Types.OTHER,
          Types.OTHER,
          Types.VARCHAR,
          Types.VARCHAR,
          Types.VARCHAR,
          Types.OTHER,
          Types.LONGVARCHAR,
          Types.VARCHAR,
          Types.LONGVARCHAR,
          Types.TIMESTAMP
        });
  }
}
