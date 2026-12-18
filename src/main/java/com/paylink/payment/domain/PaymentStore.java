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

  /** Locks one payment by reference for serialized result resolution. */
  Optional<ResolutionPayment> lockByReference(String reference);

  /** Returns the recorded outcome for an already-applied source key, if any. */
  Optional<String> findResolutionOutcome(UUID paymentId, String source, String sourceKey);

  /** Records one applied resolution source/outcome for replay and conflict detection. */
  void recordResolution(
      UUID paymentId,
      String source,
      String sourceKey,
      String outcome,
      String failureCode,
      String failureMessage,
      Instant occurredAt);

  /** Moves a {@code SentToBiller} or {@code Unknown} payment to final {@code Completed}. */
  void completePayment(UUID paymentId, Instant occurredAt);

  /** Moves a {@code SentToBiller} or {@code Unknown} payment to {@code Failed} with its reason. */
  void markFailed(UUID paymentId, String failureCode, String failureReason, Instant occurredAt);

  /** Moves a {@code Failed} payment to final {@code Refunded}. */
  void markRefunded(UUID paymentId, String failureReason, Instant occurredAt);

  /** Stores the posted commission journal and credited time on the payment snapshot. */
  void recordCommissionPosted(UUID paymentId, UUID commissionJournalId, Instant occurredAt);

  /** Returns SentToBiller payments whose dispatch deadline is due. */
  List<UUID> findSentToBillerDue(Instant now);

  /** Times out one due SentToBiller payment to Unknown and sets its first retry time. */
  boolean timeoutSentToBiller(UUID paymentId, Instant now, Instant nextQueryAt);

  /** Returns Unknown payments whose next status query is due and retries remain. */
  List<UUID> findUnknownQueryDue(Instant now, int maxAttempts);

  /** Locks an Unknown payment and claims its next status-query attempt. */
  Optional<UnknownQueryClaim> claimUnknownQuery(UUID paymentId, Instant now, int maxAttempts);

  /** Schedules the next retry (or clears it when exhausted) for an Unknown payment. */
  boolean scheduleUnknownQuery(UUID paymentId, int retryNumber, Instant nextQueryAt, Instant now);

  /** Finds a payment by its public reference for status reads. */
  Optional<StoredPayment> findByReference(String reference);

  /**
   * Finds one payment with its biller code and full status history for the Support read view.
   * Nullable fields are the biller reference, failure code/reason and finalized time.
   */
  Optional<SupportPayment> findSupportPayment(String reference);

  record UnknownQueryClaim(
      UUID paymentId,
      String reference,
      UUID serviceId,
      String billerReference,
      UUID attemptId,
      int attemptNumber,
      int retryNumber,
      Instant unknownAt) {}

  record ResolutionPayment(
      UUID id,
      String reference,
      UUID serviceId,
      UUID customerAccountId,
      PaymentState status,
      BigDecimal billAmount,
      BigDecimal feeAmount,
      BigDecimal totalAmount,
      UUID commissionAgentAccountId,
      BigDecimal commissionAmount) {}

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
      UUID commissionAgentAccountId,
      BigDecimal commissionRate,
      BigDecimal commissionAmount,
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

  /** Support read snapshot: the payment row joined to its biller code, plus ordered history. */
  record SupportPayment(
      UUID id,
      String reference,
      String status,
      String billerCode,
      String billerReference,
      BigDecimal billAmount,
      BigDecimal feeAmount,
      BigDecimal totalAmount,
      String failureCode,
      String failureReason,
      Instant createdAt,
      Instant finalizedAt,
      List<HistoryEntry> history) {}

  /** One append-only status-history row; previous state, reason and actor are null on row 1 etc. */
  record HistoryEntry(
      int sequence,
      String previousState,
      String newState,
      String event,
      String reason,
      UUID actorAccountId,
      Instant occurredAt) {}
}
