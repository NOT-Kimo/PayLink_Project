package com.paylink.payment.infrastructure;

import com.paylink.payment.api.PaymentState;
import com.paylink.payment.domain.PaymentStateMachine;
import com.paylink.payment.domain.PaymentStore;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Repository
class JdbcPaymentStore implements PaymentStore {

  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  JdbcPaymentStore(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  @Transactional
  public void insertInitiated(NewPayment payment) {
    Timestamp at = Timestamp.from(payment.createdAt());
    String initiated = PaymentStateMachine.storedName(PaymentState.INITIATED);
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id, funding_wallet_id,
            service_id, bill_inquiry_id, input_values, fee_rule_id, promotion_rule_id,
            bill_amount, fee_amount, total_amount, commission_agent_account_id,
            commission_rate, commission_amount, status, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, CAST(? AS UUID), ?, ?, ?, CAST(? AS UUID),
                CAST(? AS NUMERIC), CAST(? AS NUMERIC), ?, ?, ?)
        """,
        payment.id(),
        payment.reference(),
        payment.customerAccountId(),
        payment.initiatedByAccountId(),
        payment.fundingWalletId(),
        payment.serviceId(),
        payment.billInquiryId(),
        json.writeValueAsString(payment.inputValues()),
        payment.feeRuleId(),
        payment.promotionRuleId(),
        payment.billAmount(),
        payment.feeAmount(),
        payment.totalAmount(),
        payment.commissionAgentAccountId(),
        payment.commissionRate(),
        payment.commissionAmount(),
        initiated,
        at,
        at);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, occurred_at)
        VALUES (?, ?, 1, NULL, ?, 'PAYMENT_INITIATED', ?)
        """,
        payment.id(),
        payment.initiatedByAccountId(),
        initiated,
        at);
  }

  @Override
  @Transactional
  public void markFundsHeld(UUID paymentId, UUID actorAccountId, Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    String from = PaymentStateMachine.storedName(PaymentState.INITIATED);
    String to =
        PaymentStateMachine.storedName(
            PaymentStateMachine.transition(PaymentState.INITIATED, PaymentState.FUNDS_HELD));
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = ?, version = version + 1, updated_at = ?
            WHERE id = ? AND status = ?
            """,
            to,
            at,
            paymentId,
            from);
    requireOne(updated, paymentId, to);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, occurred_at)
        VALUES (?, ?, 2, ?, ?, 'FUNDS_HELD', ?)
        """,
        paymentId,
        actorAccountId,
        from,
        to,
        at);
  }

  @Override
  @Transactional
  public void markRejected(
      UUID paymentId,
      UUID actorAccountId,
      String failureCode,
      String failureReason,
      Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    String from = PaymentStateMachine.storedName(PaymentState.INITIATED);
    String to =
        PaymentStateMachine.storedName(
            PaymentStateMachine.transition(PaymentState.INITIATED, PaymentState.REJECTED));
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = ?, failure_code = ?, failure_reason = ?, finalized_at = ?,
                version = version + 1, updated_at = ?
            WHERE id = ? AND status = ?
            """,
            to,
            failureCode,
            failureReason,
            at,
            at,
            paymentId,
            from);
    requireOne(updated, paymentId, to);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, reason, occurred_at)
        VALUES (?, ?, 2, ?, ?, 'PAYMENT_REJECTED', ?, ?)
        """,
        paymentId,
        actorAccountId,
        from,
        to,
        failureReason,
        at);
  }

  @Override
  @Transactional
  public Optional<DispatchClaim> claimForDispatch(UUID paymentId, Instant now, Instant deadline) {
    List<LockedPayment> locked =
        jdbc.query(
            """
            SELECT reference, service_id, input_values::text AS input_values, bill_amount, status
            FROM payments
            WHERE id = ?
            FOR UPDATE
            """,
            (rs, rowNum) ->
                new LockedPayment(
                    rs.getString("reference"),
                    rs.getObject("service_id", UUID.class),
                    rs.getString("input_values"),
                    rs.getBigDecimal("bill_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getString("status")),
            paymentId);
    if (locked.isEmpty()) {
      return Optional.empty();
    }
    LockedPayment payment = locked.getFirst();
    String from = PaymentStateMachine.storedName(PaymentState.FUNDS_HELD);
    if (!payment.status().equals(from)) {
      return Optional.empty();
    }
    String to =
        PaymentStateMachine.storedName(
            PaymentStateMachine.transition(PaymentState.FUNDS_HELD, PaymentState.SENT_TO_BILLER));
    Timestamp at = Timestamp.from(now);
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = ?, next_query_at = ?, version = version + 1, updated_at = ?
            WHERE id = ? AND status = ?
            """,
            to,
            Timestamp.from(deadline),
            at,
            paymentId,
            from);
    requireOne(updated, paymentId, to);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, occurred_at)
        VALUES (?, NULL, ?, ?, ?, 'SENT_TO_BILLER', ?)
        """,
        paymentId,
        nextHistorySequence(paymentId),
        from,
        to,
        at);
    UUID attemptId = UUID.randomUUID();
    int attemptNumber = nextAttemptNumber(paymentId);
    jdbc.update(
        """
        INSERT INTO biller_attempts (
            id, payment_id, attempt_number, operation, status, created_at, started_at)
        VALUES (?, ?, ?, 'SUBMIT', 'STARTED', ?, ?)
        """,
        attemptId,
        paymentId,
        attemptNumber,
        at,
        at);
    return Optional.of(
        new DispatchClaim(
            paymentId,
            payment.reference(),
            attemptId,
            attemptNumber,
            payment.serviceId(),
            parseInputs(payment.inputValues()),
            payment.billAmount()));
  }

  @Override
  @Transactional
  public Optional<UUID> startStatusQueryAttempt(UUID paymentId, Instant now) {
    List<String> statuses =
        jdbc.query(
            "SELECT status FROM payments WHERE id = ? FOR UPDATE",
            (rs, rowNum) -> rs.getString("status"),
            paymentId);
    String expected = PaymentStateMachine.storedName(PaymentState.SENT_TO_BILLER);
    if (statuses.isEmpty() || !statuses.getFirst().equals(expected)) {
      return Optional.empty();
    }
    Timestamp at = Timestamp.from(now);
    UUID attemptId = UUID.randomUUID();
    int attemptNumber = nextAttemptNumber(paymentId);
    jdbc.update(
        """
        INSERT INTO biller_attempts (
            id, payment_id, attempt_number, operation, status, created_at, started_at)
        VALUES (?, ?, ?, 'STATUS_QUERY', 'STARTED', ?, ?)
        """,
        attemptId,
        paymentId,
        attemptNumber,
        at,
        at);
    return Optional.of(attemptId);
  }

  @Override
  @Transactional
  public void finishAttempt(
      UUID paymentId, UUID attemptId, AttemptResult result, Instant finishedAt) {
    Timestamp at = Timestamp.from(finishedAt);
    int updated =
        jdbc.update(
            """
            UPDATE biller_attempts
            SET status = 'COMPLETED', normalized_outcome = ?, biller_reference = ?,
                response_code = ?, error_code = ?, normalized_response = ?::jsonb,
                finished_at = ?
            WHERE id = ? AND payment_id = ? AND status = 'STARTED'
            """,
            result.normalizedOutcome(),
            result.billerReference(),
            result.responseCode(),
            result.errorCode(),
            json.writeValueAsString(result.normalizedResponse()),
            at,
            attemptId,
            paymentId);
    if (updated != 1) {
      throw new IllegalStateException("Attempt " + attemptId + " could not be completed");
    }
    if (result.billerReference() != null) {
      jdbc.update(
          """
          UPDATE payments
          SET biller_reference = ?, version = version + 1, updated_at = ?
          WHERE id = ? AND status IN ('SentToBiller', 'Unknown')
            AND (biller_reference IS NULL OR biller_reference <> ?)
          """,
          result.billerReference(),
          at,
          paymentId,
          result.billerReference());
    }
  }

  @Override
  @Transactional(readOnly = true)
  public List<UUID> findFundsHeldPaymentIds() {
    return jdbc.query(
        "SELECT id FROM payments WHERE status = ? ORDER BY created_at, id",
        (rs, rowNum) -> rs.getObject("id", UUID.class),
        PaymentStateMachine.storedName(PaymentState.FUNDS_HELD));
  }

  @Override
  @Transactional
  public Optional<ResolutionPayment> lockByReference(String reference) {
    List<ResolutionPayment> rows =
        jdbc.query(
            """
            SELECT id, reference, service_id, customer_account_id, status, bill_amount, fee_amount,
                   total_amount, commission_agent_account_id, commission_amount
            FROM payments
            WHERE reference = ?
            FOR UPDATE
            """,
            (rs, rowNum) ->
                new ResolutionPayment(
                    rs.getObject("id", UUID.class),
                    rs.getString("reference"),
                    rs.getObject("service_id", UUID.class),
                    rs.getObject("customer_account_id", UUID.class),
                    PaymentStateMachine.fromStored(rs.getString("status")),
                    rs.getBigDecimal("bill_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getBigDecimal("fee_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getBigDecimal("total_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getObject("commission_agent_account_id", UUID.class),
                    rs.getBigDecimal("commission_amount") == null
                        ? null
                        : rs.getBigDecimal("commission_amount").setScale(2, RoundingMode.HALF_UP)),
            reference);
    return rows.stream().findFirst();
  }

  @Override
  @Transactional
  public Optional<String> findResolutionOutcome(UUID paymentId, String source, String sourceKey) {
    List<String> outcomes =
        jdbc.query(
            """
            SELECT normalized_outcome
            FROM biller_attempts
            WHERE payment_id = ? AND operation = 'RESOLUTION'
              AND normalized_response->>'source' = ?
              AND normalized_response->>'sourceKey' = ?
            ORDER BY attempt_number DESC
            LIMIT 1
            """,
            (rs, rowNum) -> rs.getString("normalized_outcome"),
            paymentId,
            source,
            sourceKey);
    return outcomes.stream().findFirst();
  }

  @Override
  @Transactional
  public void recordResolution(
      UUID paymentId,
      String source,
      String sourceKey,
      String outcome,
      String failureCode,
      String failureMessage,
      Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("source", source);
    response.put("sourceKey", sourceKey);
    response.put("outcome", outcome);
    if (failureCode != null) {
      response.put("failureCode", failureCode);
    }
    if (failureMessage != null) {
      response.put("failureMessage", failureMessage);
    }
    jdbc.update(
        """
        INSERT INTO biller_attempts (
            id, payment_id, attempt_number, operation, status, normalized_outcome,
            normalized_response, created_at, started_at, finished_at)
        VALUES (?, ?, ?, 'RESOLUTION', 'COMPLETED', ?, ?::jsonb, ?, ?, ?)
        """,
        UUID.randomUUID(),
        paymentId,
        nextAttemptNumber(paymentId),
        outcome,
        json.writeValueAsString(response),
        at,
        at,
        at);
  }

  @Override
  @Transactional
  public void completePayment(UUID paymentId, Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    PaymentState from = lockStatus(paymentId);
    PaymentState to = PaymentStateMachine.transition(from, PaymentState.COMPLETED);
    String fromName = PaymentStateMachine.storedName(from);
    String toName = PaymentStateMachine.storedName(to);
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = ?, failure_code = NULL, failure_reason = NULL, finalized_at = ?,
                version = version + 1, updated_at = ?
            WHERE id = ? AND status = ?
            """,
            toName,
            at,
            at,
            paymentId,
            fromName);
    requireOne(updated, paymentId, toName);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, occurred_at)
        VALUES (?, NULL, ?, ?, ?, 'PAYMENT_COMPLETED', ?)
        """,
        paymentId,
        nextHistorySequence(paymentId),
        fromName,
        toName,
        at);
  }

  @Override
  @Transactional
  public void markFailed(
      UUID paymentId, String failureCode, String failureReason, Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    PaymentState from = lockStatus(paymentId);
    PaymentState to = PaymentStateMachine.transition(from, PaymentState.FAILED);
    String fromName = PaymentStateMachine.storedName(from);
    String toName = PaymentStateMachine.storedName(to);
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = ?, failure_code = ?, failure_reason = ?, version = version + 1,
                updated_at = ?
            WHERE id = ? AND status = ?
            """,
            toName,
            failureCode,
            failureReason,
            at,
            paymentId,
            fromName);
    requireOne(updated, paymentId, toName);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, reason, occurred_at)
        VALUES (?, NULL, ?, ?, ?, 'PAYMENT_FAILED', ?, ?)
        """,
        paymentId,
        nextHistorySequence(paymentId),
        fromName,
        toName,
        failureReason,
        at);
  }

  @Override
  @Transactional
  public void markRefunded(UUID paymentId, String failureReason, Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    PaymentState from = lockStatus(paymentId);
    PaymentState to = PaymentStateMachine.transition(from, PaymentState.REFUNDED);
    String fromName = PaymentStateMachine.storedName(from);
    String toName = PaymentStateMachine.storedName(to);
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = ?, finalized_at = ?, version = version + 1, updated_at = ?
            WHERE id = ? AND status = ?
            """,
            toName,
            at,
            at,
            paymentId,
            fromName);
    requireOne(updated, paymentId, toName);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, reason, occurred_at)
        VALUES (?, NULL, ?, ?, ?, 'PAYMENT_REFUNDED', ?, ?)
        """,
        paymentId,
        nextHistorySequence(paymentId),
        fromName,
        toName,
        failureReason,
        at);
  }

  @Override
  @Transactional
  public void recordCommissionPosted(UUID paymentId, UUID commissionJournalId, Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET commission_transaction_id = ?, commission_credited_at = ?,
                version = version + 1, updated_at = ?
            WHERE id = ? AND commission_agent_account_id IS NOT NULL
              AND commission_amount > 0 AND commission_transaction_id IS NULL
            """,
            commissionJournalId,
            at,
            at,
            paymentId);
    requireOne(updated, paymentId, "commission posted");
  }

  @Override
  @Transactional(readOnly = true)
  public List<UUID> findSentToBillerDue(Instant now) {
    return jdbc.query(
        """
        SELECT id FROM payments
        WHERE status = ? AND next_query_at IS NOT NULL AND next_query_at <= ?
        ORDER BY next_query_at, id
        """,
        (rs, rowNum) -> rs.getObject("id", UUID.class),
        PaymentStateMachine.storedName(PaymentState.SENT_TO_BILLER),
        Timestamp.from(now));
  }

  @Override
  @Transactional
  public boolean timeoutSentToBiller(UUID paymentId, Instant now, Instant nextQueryAt) {
    Timestamp at = Timestamp.from(now);
    PaymentState from = lockStatus(paymentId);
    if (from != PaymentState.SENT_TO_BILLER) {
      return false;
    }
    List<Timestamp> deadlines =
        jdbc.query(
            "SELECT next_query_at FROM payments WHERE id = ? FOR UPDATE",
            (rs, rowNum) -> rs.getTimestamp("next_query_at"),
            paymentId);
    if (deadlines.isEmpty()
        || deadlines.getFirst() == null
        || deadlines.getFirst().toInstant().isAfter(now)) {
      return false;
    }
    PaymentState to = PaymentStateMachine.transition(from, PaymentState.UNKNOWN);
    String fromName = PaymentStateMachine.storedName(from);
    String toName = PaymentStateMachine.storedName(to);
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = ?, query_retry_count = 0, next_query_at = ?, version = version + 1,
                updated_at = ?
            WHERE id = ? AND status = ?
            """,
            toName,
            Timestamp.from(nextQueryAt),
            at,
            paymentId,
            fromName);
    if (updated != 1) {
      return false;
    }
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, reason, occurred_at)
        VALUES (?, NULL, ?, ?, ?, 'PAYMENT_TIMEOUT',
                'No final biller result within the dispatch deadline', ?)
        """,
        paymentId,
        nextHistorySequence(paymentId),
        fromName,
        toName,
        at);
    return true;
  }

  @Override
  @Transactional(readOnly = true)
  public List<UUID> findUnknownQueryDue(Instant now, int maxAttempts) {
    return jdbc.query(
        """
        SELECT id FROM payments
        WHERE status = ? AND next_query_at IS NOT NULL AND next_query_at <= ?
          AND query_retry_count < ?
        ORDER BY next_query_at, id
        """,
        (rs, rowNum) -> rs.getObject("id", UUID.class),
        PaymentStateMachine.storedName(PaymentState.UNKNOWN),
        Timestamp.from(now),
        maxAttempts);
  }

  @Override
  @Transactional
  public Optional<UnknownQueryClaim> claimUnknownQuery(
      UUID paymentId, Instant now, int maxAttempts) {
    List<LockedUnknown> locked =
        jdbc.query(
            """
            SELECT reference, service_id, biller_reference, status, query_retry_count,
                   next_query_at
            FROM payments
            WHERE id = ?
            FOR UPDATE
            """,
            (rs, rowNum) ->
                new LockedUnknown(
                    rs.getString("reference"),
                    rs.getObject("service_id", UUID.class),
                    rs.getString("biller_reference"),
                    rs.getString("status"),
                    rs.getInt("query_retry_count"),
                    rs.getTimestamp("next_query_at")),
            paymentId);
    if (locked.isEmpty()) {
      return Optional.empty();
    }
    LockedUnknown payment = locked.getFirst();
    String unknownName = PaymentStateMachine.storedName(PaymentState.UNKNOWN);
    if (!payment.status().equals(unknownName)
        || payment.queryRetryCount() >= maxAttempts
        || payment.nextQueryAt() == null
        || payment.nextQueryAt().toInstant().isAfter(now)) {
      return Optional.empty();
    }
    Timestamp at = Timestamp.from(now);
    int retryNumber = payment.queryRetryCount() + 1;
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET query_retry_count = ?, next_query_at = NULL, version = version + 1,
                updated_at = ?
            WHERE id = ? AND status = ? AND query_retry_count = ?
            """,
            retryNumber,
            at,
            paymentId,
            unknownName,
            payment.queryRetryCount());
    if (updated != 1) {
      return Optional.empty();
    }
    List<Instant> unknownTimes =
        jdbc.query(
            """
            SELECT occurred_at FROM payment_status_history
            WHERE payment_id = ? AND new_state = 'Unknown'
            ORDER BY sequence_number DESC LIMIT 1
            """,
            (rs, rowNum) -> {
              Timestamp value = rs.getTimestamp("occurred_at");
              return value == null ? null : value.toInstant();
            },
            paymentId);
    Instant unknownAt =
        unknownTimes.isEmpty() || unknownTimes.getFirst() == null ? now : unknownTimes.getFirst();
    UUID attemptId = UUID.randomUUID();
    int attemptNumber = nextAttemptNumber(paymentId);
    jdbc.update(
        """
        INSERT INTO biller_attempts (
            id, payment_id, attempt_number, operation, status, created_at, started_at)
        VALUES (?, ?, ?, 'STATUS_QUERY', 'STARTED', ?, ?)
        """,
        attemptId,
        paymentId,
        attemptNumber,
        at,
        at);
    return Optional.of(
        new UnknownQueryClaim(
            paymentId,
            payment.reference(),
            payment.serviceId(),
            payment.billerReference(),
            attemptId,
            attemptNumber,
            retryNumber,
            unknownAt));
  }

  @Override
  @Transactional
  public boolean scheduleUnknownQuery(
      UUID paymentId, int retryNumber, Instant nextQueryAt, Instant now) {
    List<LockedSchedule> locked =
        jdbc.query(
            "SELECT status, query_retry_count FROM payments WHERE id = ? FOR UPDATE",
            (rs, rowNum) ->
                new LockedSchedule(rs.getString("status"), rs.getInt("query_retry_count")),
            paymentId);
    if (locked.isEmpty()) {
      return false;
    }
    LockedSchedule payment = locked.getFirst();
    String unknownName = PaymentStateMachine.storedName(PaymentState.UNKNOWN);
    if (!payment.status().equals(unknownName) || payment.queryRetryCount() != retryNumber) {
      return false;
    }
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET next_query_at = ?, version = version + 1, updated_at = ?
            WHERE id = ? AND status = ? AND query_retry_count = ?
            """,
            nextQueryAt == null ? null : Timestamp.from(nextQueryAt),
            Timestamp.from(now),
            paymentId,
            unknownName,
            retryNumber);
    return updated == 1;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<StoredPayment> findByReference(String reference) {
    List<StoredPayment> rows =
        jdbc.query(
            """
            SELECT id, reference, customer_account_id, initiated_by_account_id, status,
                   bill_amount, fee_amount, total_amount, failure_code, failure_reason
            FROM payments
            WHERE reference = ?
            """,
            (rs, rowNum) ->
                new StoredPayment(
                    rs.getObject("id", UUID.class),
                    rs.getString("reference"),
                    rs.getObject("customer_account_id", UUID.class),
                    rs.getObject("initiated_by_account_id", UUID.class),
                    PaymentStateMachine.fromStored(rs.getString("status")),
                    rs.getBigDecimal("bill_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getBigDecimal("fee_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getBigDecimal("total_amount").setScale(2, RoundingMode.HALF_UP),
                    rs.getString("failure_code"),
                    rs.getString("failure_reason")),
            reference);
    return rows.stream().findFirst();
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<SupportPayment> findSupportPayment(String reference) {
    List<SupportPayment> rows =
        jdbc.query(
            """
            SELECT p.id, p.reference, p.status, b.code AS biller_code, p.biller_reference,
                   p.bill_amount, p.fee_amount, p.total_amount, p.failure_code, p.failure_reason,
                   p.created_at, p.finalized_at
            FROM payments p
            JOIN biller_services s ON s.id = p.service_id
            JOIN billers b ON b.id = s.biller_id
            WHERE p.reference = ?
            """,
            (rs, rowNum) -> {
              UUID paymentId = rs.getObject("id", UUID.class);
              return new SupportPayment(
                  paymentId,
                  rs.getString("reference"),
                  rs.getString("status"),
                  rs.getString("biller_code"),
                  rs.getString("biller_reference"),
                  rs.getBigDecimal("bill_amount").setScale(2, RoundingMode.HALF_UP),
                  rs.getBigDecimal("fee_amount").setScale(2, RoundingMode.HALF_UP),
                  rs.getBigDecimal("total_amount").setScale(2, RoundingMode.HALF_UP),
                  rs.getString("failure_code"),
                  rs.getString("failure_reason"),
                  toInstant(rs.getTimestamp("created_at")),
                  toInstant(rs.getTimestamp("finalized_at")),
                  findHistory(paymentId));
            },
            reference);
    return rows.stream().findFirst();
  }

  private List<HistoryEntry> findHistory(UUID paymentId) {
    return jdbc.query(
        """
        SELECT sequence_number, previous_state, new_state, event, reason, actor_account_id,
               occurred_at
        FROM payment_status_history
        WHERE payment_id = ?
        ORDER BY sequence_number
        """,
        (rs, rowNum) ->
            new HistoryEntry(
                rs.getInt("sequence_number"),
                rs.getString("previous_state"),
                rs.getString("new_state"),
                rs.getString("event"),
                rs.getString("reason"),
                rs.getObject("actor_account_id", UUID.class),
                toInstant(rs.getTimestamp("occurred_at"))),
        paymentId);
  }

  private static Instant toInstant(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  private PaymentState lockStatus(UUID paymentId) {
    List<String> statuses =
        jdbc.query(
            "SELECT status FROM payments WHERE id = ? FOR UPDATE",
            (rs, rowNum) -> rs.getString("status"),
            paymentId);
    if (statuses.isEmpty()) {
      throw new IllegalStateException("Payment " + paymentId + " not found for resolution");
    }
    return PaymentStateMachine.fromStored(statuses.getFirst());
  }

  private int nextHistorySequence(UUID paymentId) {
    return jdbc.queryForObject(
        """
        SELECT COALESCE(MAX(sequence_number), 0) + 1
        FROM payment_status_history WHERE payment_id = ?
        """,
        Integer.class,
        paymentId);
  }

  private int nextAttemptNumber(UUID paymentId) {
    return jdbc.queryForObject(
        """
        SELECT COALESCE(MAX(attempt_number), 0) + 1
        FROM biller_attempts WHERE payment_id = ?
        """,
        Integer.class,
        paymentId);
  }

  private Map<String, String> parseInputs(String inputValues) {
    Map<String, String> inputs = new LinkedHashMap<>();
    JsonNode node = json.readTree(inputValues);
    node.propertyNames().forEach(name -> inputs.put(name, node.get(name).asString()));
    return inputs;
  }

  private static void requireOne(int updated, UUID paymentId, String targetState) {
    if (updated != 1) {
      throw new IllegalStateException(
          "Payment " + paymentId + " could not transition to " + targetState);
    }
  }

  private record LockedPayment(
      String reference, UUID serviceId, String inputValues, BigDecimal billAmount, String status) {}

  private record LockedUnknown(
      String reference,
      UUID serviceId,
      String billerReference,
      String status,
      int queryRetryCount,
      Timestamp nextQueryAt) {}

  private record LockedSchedule(String status, int queryRetryCount) {}
}
