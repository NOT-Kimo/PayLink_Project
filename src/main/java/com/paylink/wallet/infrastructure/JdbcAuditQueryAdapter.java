package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.AuditQueryPort;
import com.paylink.wallet.api.AuditRecord;
import com.paylink.wallet.api.AuditSearch;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class JdbcAuditQueryAdapter implements AuditQueryPort {

  private static final RowMapper<AuditRecord> ROW_MAPPER = JdbcAuditQueryAdapter::mapRow;

  private final NamedParameterJdbcTemplate jdbc;

  JdbcAuditQueryAdapter(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<AuditRecord> search(AuditSearch search) {
    StringBuilder sql =
        new StringBuilder(
            """
            SELECT id, actor_type, actor_account_id, action, subject_type, subject_id,
                   ledger_transaction_id, reason, correlation_id, occurred_at
            FROM audit_events
            WHERE TRUE
            """);
    MapSqlParameterSource parameters = new MapSqlParameterSource();

    search
        .actorAccountId()
        .ifPresent(
            value -> {
              sql.append(" AND actor_account_id = :actorAccountId");
              parameters.addValue("actorAccountId", value);
            });
    search
        .action()
        .ifPresent(
            value -> {
              sql.append(" AND action = :action");
              parameters.addValue("action", value);
            });
    search
        .subjectType()
        .ifPresent(
            value -> {
              sql.append(" AND subject_type = :subjectType");
              parameters.addValue("subjectType", value);
            });
    search
        .subjectId()
        .ifPresent(
            value -> {
              sql.append(" AND subject_id = :subjectId");
              parameters.addValue("subjectId", value);
            });
    search
        .correlationId()
        .ifPresent(
            value -> {
              sql.append(" AND correlation_id = :correlationId");
              parameters.addValue("correlationId", value);
            });
    search
        .from()
        .ifPresent(
            value -> {
              sql.append(" AND occurred_at >= :from");
              parameters.addValue("from", Timestamp.from(value));
            });
    search
        .to()
        .ifPresent(
            value -> {
              sql.append(" AND occurred_at < :to");
              parameters.addValue("to", Timestamp.from(value));
            });

    sql.append(" ORDER BY occurred_at DESC, id DESC LIMIT :limit");
    parameters.addValue("limit", search.limit());
    return jdbc.query(sql.toString(), parameters, ROW_MAPPER);
  }

  private static AuditRecord mapRow(ResultSet result, int rowNumber) throws SQLException {
    return new AuditRecord(
        result.getObject("id", UUID.class),
        result.getString("actor_type"),
        Optional.ofNullable(result.getObject("actor_account_id", UUID.class)),
        result.getString("action"),
        result.getString("subject_type"),
        Optional.ofNullable(result.getObject("subject_id", UUID.class)),
        Optional.ofNullable(result.getObject("ledger_transaction_id", UUID.class)),
        Optional.ofNullable(result.getString("reason")),
        Optional.ofNullable(result.getString("correlation_id")),
        occurredAt(result));
  }

  private static Instant occurredAt(ResultSet result) throws SQLException {
    return result.getTimestamp("occurred_at").toInstant();
  }
}
