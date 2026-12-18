package com.paylink.payment.infrastructure;

import com.paylink.payment.api.PaymentState;
import com.paylink.payment.domain.PaymentStateMachine;
import com.paylink.payment.domain.PaymentStore;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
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

  private static void requireOne(int updated, UUID paymentId, String targetState) {
    if (updated != 1) {
      throw new IllegalStateException(
          "Payment " + paymentId + " could not transition from Initiated to " + targetState);
    }
  }
}
