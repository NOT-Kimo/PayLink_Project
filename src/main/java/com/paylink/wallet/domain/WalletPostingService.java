package com.paylink.wallet.domain;

import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.WalletPort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Wallet money movement for Payments.
 *
 * <p>Every operation joins the caller's transaction: the payment row, hold, ledger journal and
 * audit event commit or roll back together. Payments must lock the customer before calling so the
 * admission lock order stays customer then wallet.
 */
@Service
public class WalletPostingService implements WalletPort {

  private static final String HOLD_RESERVED = "HOLD_RESERVED";
  private static final String PAYMENT = "PAYMENT";

  private final WalletPostingStore store;
  private final AuditPort audit;

  public WalletPostingService(WalletPostingStore store, AuditPort audit) {
    this.store = store;
    this.audit = audit;
  }

  @Override
  public ReserveResult reserve(
      UUID paymentId, UUID walletId, BigDecimal total, AuditContext auditContext) {
    Objects.requireNonNull(paymentId, "paymentId");
    Objects.requireNonNull(walletId, "walletId");
    Objects.requireNonNull(auditContext, "audit");
    requireCallerTransaction();
    BigDecimal amount = normalize(total);
    if (!store.walletExists(walletId)) {
      throw new IllegalArgumentException("Unknown wallet " + walletId);
    }

    WalletPostingStore.PostingOutcome outcome = store.reserve(paymentId, walletId, amount);
    if (outcome.posted()) {
      audit.append(holdEvent(paymentId, walletId, amount, auditContext, outcome.result()));
    }
    return outcome.result();
  }

  private static void requireCallerTransaction() {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException(
          "Wallet postings must join the caller's transaction so the payment and money move"
              + " together");
    }
  }

  private static BigDecimal normalize(BigDecimal total) {
    if (total == null || total.signum() <= 0 || total.stripTrailingZeros().scale() > 2) {
      throw new IllegalArgumentException("A reservation total must be a positive amount of EGP");
    }
    return total.setScale(2, RoundingMode.HALF_UP);
  }

  private static AuditEvent holdEvent(
      UUID paymentId,
      UUID walletId,
      BigDecimal amount,
      AuditContext auditContext,
      ReserveResult result) {
    return new AuditEvent(
        auditContext.actorType(),
        auditContext.actorAccountId(),
        HOLD_RESERVED,
        PAYMENT,
        paymentId,
        result.journalId(),
        auditContext.reason(),
        auditContext.correlationId(),
        Map.of("amount", amount.toPlainString(), "walletId", walletId.toString()),
        Instant.now());
  }
}
