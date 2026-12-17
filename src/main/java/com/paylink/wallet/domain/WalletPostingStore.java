package com.paylink.wallet.domain;

import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.JournalSummary;
import com.paylink.wallet.api.ReleaseResult;
import com.paylink.wallet.api.ReserveResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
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

  /**
   * Locks the hold's wallet, then captures the held amount into biller payable and fee revenue,
   * plus a separate commission journal when the agent commission is positive.
   *
   * <p>Callers must already hold the payment lock. An existing capture with the same biller, bill,
   * fee and commission replays; any other resolution, a mismatched total/split/commission, or a
   * hold that is not held conflicts without posting.
   */
  CaptureOutcome capture(
      UUID paymentId,
      UUID billerId,
      BigDecimal billAmount,
      BigDecimal fee,
      Optional<AgentCommission> commission);

  /**
   * Locks the hold's wallet, then releases the held amount back to the wallet.
   *
   * <p>Callers must already hold the payment lock. An existing release whose journal still matches
   * the hold's amount replays; any other resolution or a missing hold conflicts without posting.
   */
  ReleaseOutcome release(UUID paymentId);

  /** Whether the wallet exists; lets the service reject unknown wallets with a clear error. */
  boolean walletExists(UUID walletId);

  /** Returns the payment's posted journals in posting order, or an empty list when none exist. */
  List<JournalSummary> ledgerByPayment(UUID paymentId);

  /** The reserve outcome plus whether this call created a new hold and journal. */
  record PostingOutcome(ReserveResult result, boolean posted) {}

  /** The capture outcome plus whether this call created a new capture journal. */
  record CaptureOutcome(CaptureResult result, boolean posted) {}

  /** The release outcome plus whether this call created a new release journal. */
  record ReleaseOutcome(ReleaseResult result, boolean posted) {}
}
