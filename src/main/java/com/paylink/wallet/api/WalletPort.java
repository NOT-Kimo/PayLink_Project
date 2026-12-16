package com.paylink.wallet.api;

import java.math.BigDecimal;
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
}
