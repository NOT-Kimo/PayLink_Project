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
            bill_amount, fee_amount, total_amount, status, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, CAST(? AS UUID), ?, ?, ?, ?, ?, ?)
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
        payment.customerAccountId(),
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
          WHERE id = ? AND status = 'SentToBiller'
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
}
