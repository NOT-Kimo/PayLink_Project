package com.paylink.payment.domain;

import com.paylink.payment.api.PaymentState;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Persists payments and their append-only state history inside the caller's transaction. */
public interface PaymentStore {

  /** Inserts the payment in {@code Initiated} and appends its first history row. */
  void insertInitiated(NewPayment payment);

  /** Moves an {@code Initiated} payment to {@code FundsHeld} and appends its history row. */
  void markFundsHeld(UUID paymentId, UUID actorAccountId, Instant occurredAt);

  /** Moves an {@code Initiated} payment to {@code Rejected} and appends its history row. */
  void markRejected(
      UUID paymentId,
      UUID actorAccountId,
      String failureCode,
      String failureReason,
      Instant occurredAt);

  /**
   * Locks a {@code FundsHeld} payment, moves it to {@code SentToBiller}, stores its next-attention
   * deadline and inserts a started {@code SUBMIT} attempt. Returns empty if it is not dispatchable.
   */
  Optional<DispatchClaim> claimForDispatch(UUID paymentId, Instant now, Instant deadline);

  /** Locks a {@code SentToBiller} payment and inserts a started {@code STATUS_QUERY} attempt. */
  Optional<UUID> startStatusQueryAttempt(UUID paymentId, Instant now);

  /** Completes a started attempt, records its provider result and copies any provider reference. */
  void finishAttempt(UUID paymentId, UUID attemptId, AttemptResult result, Instant finishedAt);

  /** Returns payments still in {@code FundsHeld}, for crash recovery before any dispatch claim. */
  List<UUID> findFundsHeldPaymentIds();

  /** Finds a payment by its public reference for status reads. */
  Optional<StoredPayment> findByReference(String reference);

  record DispatchClaim(
      UUID paymentId,
      String reference,
      UUID attemptId,
      int attemptNumber,
      UUID serviceId,
      Map<String, String> inputValues,
      BigDecimal billAmount) {}

  record AttemptResult(
      String normalizedOutcome,
      String billerReference,
      String responseCode,
      String errorCode,
      Map<String, Object> normalizedResponse) {}

  record NewPayment(
      UUID id,
      String reference,
      UUID customerAccountId,
      UUID initiatedByAccountId,
      UUID fundingWalletId,
      UUID serviceId,
      UUID billInquiryId,
      Map<String, String> inputValues,
      UUID feeRuleId,
      UUID promotionRuleId,
      BigDecimal billAmount,
      BigDecimal feeAmount,
      BigDecimal totalAmount,
      Instant createdAt) {}

  record StoredPayment(
      UUID id,
      String reference,
      UUID customerAccountId,
      UUID initiatedByAccountId,
      PaymentState status,
      BigDecimal billAmount,
      BigDecimal feeAmount,
      BigDecimal totalAmount,
      String failureCode,
      String failureReason) {}
}
