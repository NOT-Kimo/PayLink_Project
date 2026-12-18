package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.ClaimResult;
import com.paylink.wallet.api.FinancialSubject;
import com.paylink.wallet.api.IdempotencyPort;
import com.paylink.wallet.api.SavedResponse;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JdbcIdempotencyAdapter implements IdempotencyPort {

  private final JdbcTemplate jdbc;

  JdbcIdempotencyAdapter(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional
  public ClaimResult claim(
      UUID initiatorAccountId, String operation, String key, String requestHash) {
    List<UUID> inserted =
        jdbc.query(
            """
            INSERT INTO idempotency_records (
                initiator_account_id, operation, idempotency_key, request_hash, status)
            VALUES (?, ?, ?, ?, 'CLAIMED')
            ON CONFLICT (initiator_account_id, operation, idempotency_key) DO NOTHING
            RETURNING id
            """,
            (rs, rowNum) -> rs.getObject("id", UUID.class),
            initiatorAccountId,
            operation,
            key,
            requestHash);
    if (!inserted.isEmpty()) {
      return new ClaimResult(
          ClaimResult.Status.NEW, Optional.of(inserted.get(0)), Optional.empty());
    }

    IdempotencyRecord record =
        jdbc.queryForObject(
            """
            SELECT id, request_hash, status, response_status, response_body
            FROM idempotency_records
            WHERE initiator_account_id = ? AND operation = ? AND idempotency_key = ?
            """,
            (rs, rowNum) ->
                new IdempotencyRecord(
                    rs.getObject("id", UUID.class),
                    rs.getString("request_hash"),
                    rs.getString("status"),
                    rs.getObject("response_status", Integer.class),
                    rs.getString("response_body")),
            initiatorAccountId,
            operation,
            key);

    if (!record.requestHash().equals(requestHash)) {
      return new ClaimResult(ClaimResult.Status.CONFLICT, Optional.empty(), Optional.empty());
    }
    if ("COMPLETED".equals(record.status())) {
      return new ClaimResult(
          ClaimResult.Status.REPLAY,
          Optional.empty(),
          Optional.of(new SavedResponse(record.responseStatus(), record.responseBody())));
    }
    // A previously committed but unfinished claim must not be treated as a fresh request.
    return new ClaimResult(ClaimResult.Status.IN_PROGRESS, Optional.empty(), Optional.empty());
  }

  @Override
  @Transactional
  public void finish(UUID claimId, SavedResponse response, Optional<FinancialSubject> subject) {
    UUID paymentId = null;
    UUID topupId = null;
    if (subject.isPresent()) {
      FinancialSubject financialSubject = subject.get();
      if ("PAYMENT".equals(financialSubject.subjectType())) {
        paymentId = financialSubject.subjectId();
      } else if ("TOPUP".equals(financialSubject.subjectType())) {
        topupId = financialSubject.subjectId();
      } else {
        throw new IllegalArgumentException(
            "Unknown financial subject type: " + financialSubject.subjectType());
      }
    }
    int updated =
        jdbc.update(
            """
            UPDATE idempotency_records
            SET status = 'COMPLETED',
                response_status = ?,
                response_body = ?,
                payment_id = ?,
                topup_id = ?,
                finished_at = CURRENT_TIMESTAMP
            WHERE id = ? AND status = 'CLAIMED'
            """,
            new Object[] {response.status(), response.body(), paymentId, topupId, claimId},
            new int[] {Types.INTEGER, Types.LONGVARCHAR, Types.OTHER, Types.OTHER, Types.OTHER});
    if (updated != 1) {
      throw new IllegalStateException("Unknown or already finished idempotency claim: " + claimId);
    }
  }

  private record IdempotencyRecord(
      UUID id, String requestHash, String status, Integer responseStatus, String responseBody) {}
}
