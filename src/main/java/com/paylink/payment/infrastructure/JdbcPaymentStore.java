package com.paylink.payment.infrastructure;

import com.paylink.payment.domain.PaymentStore;
import java.sql.Timestamp;
import java.time.Instant;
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
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id, funding_wallet_id,
            service_id, bill_inquiry_id, input_values, fee_rule_id, promotion_rule_id,
            bill_amount, fee_amount, total_amount, status, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, CAST(? AS UUID), ?, ?, ?, 'Initiated', ?, ?)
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
        at,
        at);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, occurred_at)
        VALUES (?, ?, 1, NULL, 'Initiated', 'PAYMENT_INITIATED', ?)
        """,
        payment.id(),
        payment.customerAccountId(),
        at);
  }

  @Override
  @Transactional
  public void markFundsHeld(UUID paymentId, UUID actorAccountId, Instant occurredAt) {
    Timestamp at = Timestamp.from(occurredAt);
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = 'FundsHeld', version = version + 1, updated_at = ?
            WHERE id = ? AND status = 'Initiated'
            """,
            at,
            paymentId);
    requireOne(updated, paymentId, "FundsHeld");
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, occurred_at)
        VALUES (?, ?, 2, 'Initiated', 'FundsHeld', 'FUNDS_HELD', ?)
        """,
        paymentId,
        actorAccountId,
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
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = 'Rejected', failure_code = ?, failure_reason = ?, finalized_at = ?,
                version = version + 1, updated_at = ?
            WHERE id = ? AND status = 'Initiated'
            """,
            failureCode,
            failureReason,
            at,
            at,
            paymentId);
    requireOne(updated, paymentId, "Rejected");
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, reason, occurred_at)
        VALUES (?, ?, 2, 'Initiated', 'Rejected', 'PAYMENT_REJECTED', ?, ?)
        """,
        paymentId,
        actorAccountId,
        failureReason,
        at);
  }

  private static void requireOne(int updated, UUID paymentId, String targetState) {
    if (updated != 1) {
      throw new IllegalStateException(
          "Payment " + paymentId + " could not transition from Initiated to " + targetState);
    }
  }
}
