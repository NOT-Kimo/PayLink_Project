package com.paylink.wallet.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Public wallet money-movement operations for the Payments and Support modules. */
public interface WalletPort {

  /**
   * Reserves the payment total in the funding wallet: debits {@code WALLET_AVAILABLE} and credits
   * {@code WALLET_HELD} in one balanced journal, with a matching {@code HOLD_RESERVED} audit event.
   *
   * <p>Must run inside the caller's transaction so the payment row, hold, journal and audit commit
   * or roll back together. Identical retries return the original hold; a different total for the
   * same payment returns {@link ReserveResult.Status#CONFLICT}; an insufficient balance returns
   * {@link ReserveResult.Status#INSUFFICIENT_FUNDS}. Neither posts money.
   */
  ReserveResult reserve(UUID paymentId, UUID walletId, BigDecimal total, AuditContext audit);

  /**
   * Captures a held payment: debits {@code WALLET_HELD} and credits system {@code BILLER_PAYABLE}
   * for the bill principal plus {@code FEE_REVENUE} for the fee in one balanced journal, marks the
   * hold {@code CAPTURED}, and writes a {@code PAYMENT_CAPTURED} audit event.
   *
   * <p>Identical retries return the original result; a conflicting total or split, or a hold that
   * is not capturable, returns {@link CaptureResult.Status#CONFLICT} and posts nothing. Money
   * writes join the caller's transaction.
   */
  CaptureResult capture(
      UUID paymentId,
      UUID billerId,
      BigDecimal billAmount,
      BigDecimal fee,
      Optional<AgentCommission> commission,
      AuditContext audit);

  /**
   * Releases a held payment: debits {@code WALLET_HELD} and credits {@code WALLET_AVAILABLE} for
   * the held amount in one balanced {@code RELEASE} journal, marks the hold {@code RELEASED}, and
   * writes one {@code HOLD_RELEASED} audit event carrying the caller's reason.
   *
   * <p>Identical retries return the original result; a hold that is not held, or a journal that no
   * longer matches, returns {@link ReleaseResult.Status#CONFLICT} and posts nothing. Money writes
   * join the caller's transaction.
   */
  ReleaseResult release(UUID paymentId, AuditContext audit);

  /**
   * Lists the payment's posted journals for Support in posting order: journal ID, operation type
   * and posting time.
   *
   * <p>Returns an immutable snapshot; reading the ledger posts nothing and changes no audit rows.
   */
  List<JournalSummary> ledgerByPayment(UUID paymentId);
}
