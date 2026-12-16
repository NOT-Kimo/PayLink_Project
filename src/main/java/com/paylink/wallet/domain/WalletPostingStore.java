package com.paylink.wallet.domain;

import com.paylink.wallet.api.ReserveResult;
import java.math.BigDecimal;
import java.util.UUID;

/** Persistence operations behind the wallet posting port. */
public interface WalletPostingStore {

  /**
   * Locks the funding wallet, then reserves {@code total} for {@code paymentId}.
   *
   * <p>Callers must already hold the customer lock (see {@code AccountAccessPort.lockCustomer}) so
   * admission always locks customer then wallet. An existing hold for the payment is returned as
   * is: the same amount replays, a different amount conflicts.
   */
  PostingOutcome reserve(UUID paymentId, UUID walletId, BigDecimal total);

  /** Whether the wallet exists; lets the service reject unknown wallets with a clear error. */
  boolean walletExists(UUID walletId);

  /** The reserve outcome plus whether this call created a new hold and journal. */
  record PostingOutcome(ReserveResult result, boolean posted) {}
}
