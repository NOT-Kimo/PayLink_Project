package com.paylink.payment.domain;

import com.paylink.payment.api.PaymentState;
import java.math.BigDecimal;
import java.time.Instant;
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

  /** Finds a payment by its public reference for status reads. */
  Optional<StoredPayment> findByReference(String reference);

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
