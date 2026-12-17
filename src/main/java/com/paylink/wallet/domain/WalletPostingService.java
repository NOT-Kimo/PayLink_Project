package com.paylink.wallet.domain;

import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.JournalSummary;
import com.paylink.wallet.api.ReleaseResult;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.WalletPort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
  private static final String PAYMENT_CAPTURED = "PAYMENT_CAPTURED";
  private static final String COMMISSION_POSTED = "COMMISSION_POSTED";
  private static final String HOLD_RELEASED = "HOLD_RELEASED";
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

  @Override
  public CaptureResult capture(
      UUID paymentId,
      UUID billerId,
      BigDecimal billAmount,
      BigDecimal fee,
      Optional<AgentCommission> commission,
      AuditContext auditContext) {
    Objects.requireNonNull(paymentId, "paymentId");
    Objects.requireNonNull(billerId, "billerId");
    Objects.requireNonNull(commission, "commission");
    Objects.requireNonNull(auditContext, "audit");
    requireCallerTransaction();
    BigDecimal normalizedBill = normalizePositive(billAmount, "bill amount");
    BigDecimal normalizedFee = normalizeNonNegative(fee, "fee");
    Optional<AgentCommission> normalizedCommission =
        commission.map(
            value ->
                new AgentCommission(
                    value.agentAccountId(), normalizeNonNegative(value.amount(), "commission")));

    WalletPostingStore.CaptureOutcome outcome =
        store.capture(paymentId, billerId, normalizedBill, normalizedFee, normalizedCommission);
    if (outcome.posted()) {
      audit.append(
          captureEvent(
              paymentId, billerId, normalizedBill, normalizedFee, auditContext, outcome.result()));
      outcome
          .result()
          .commissionJournalId()
          .ifPresent(
              journalId ->
                  audit.append(
                      commissionEvent(
                          paymentId, auditContext, normalizedCommission.orElseThrow(), journalId)));
    }
    return outcome.result();
  }

  @Override
  public ReleaseResult release(UUID paymentId, AuditContext auditContext) {
    Objects.requireNonNull(paymentId, "paymentId");
    Objects.requireNonNull(auditContext, "audit");
    requireCallerTransaction();

    WalletPostingStore.ReleaseOutcome outcome = store.release(paymentId);
    if (outcome.posted()) {
      audit.append(releaseEvent(paymentId, auditContext, outcome.result()));
    }
    return outcome.result();
  }

  @Override
  public List<JournalSummary> ledgerByPayment(UUID paymentId) {
    Objects.requireNonNull(paymentId, "paymentId");
    return store.ledgerByPayment(paymentId);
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

  private static BigDecimal normalizePositive(BigDecimal amount, String label) {
    if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
      throw new IllegalArgumentException("The " + label + " must be a positive amount of EGP");
    }
    return amount.setScale(2, RoundingMode.HALF_UP);
  }

  private static BigDecimal normalizeNonNegative(BigDecimal amount, String label) {
    if (amount == null || amount.signum() < 0 || amount.stripTrailingZeros().scale() > 2) {
      throw new IllegalArgumentException("The " + label + " must be a non-negative amount of EGP");
    }
    return amount.setScale(2, RoundingMode.HALF_UP);
  }

  private static AuditEvent captureEvent(
      UUID paymentId,
      UUID billerId,
      BigDecimal billAmount,
      BigDecimal fee,
      AuditContext auditContext,
      CaptureResult result) {
    return new AuditEvent(
        auditContext.actorType(),
        auditContext.actorAccountId(),
        PAYMENT_CAPTURED,
        PAYMENT,
        paymentId,
        result.journalId(),
        auditContext.reason(),
        auditContext.correlationId(),
        Map.of(
            "billAmount",
            billAmount.toPlainString(),
            "fee",
            fee.toPlainString(),
            "billerId",
            billerId.toString()),
        Instant.now());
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

  private static AuditEvent releaseEvent(
      UUID paymentId, AuditContext auditContext, ReleaseResult result) {
    return new AuditEvent(
        auditContext.actorType(),
        auditContext.actorAccountId(),
        HOLD_RELEASED,
        PAYMENT,
        paymentId,
        result.journalId(),
        auditContext.reason(),
        auditContext.correlationId(),
        Map.of(),
        Instant.now());
  }

  private static AuditEvent commissionEvent(
      UUID paymentId, AuditContext auditContext, AgentCommission commission, UUID journalId) {
    return new AuditEvent(
        auditContext.actorType(),
        auditContext.actorAccountId(),
        COMMISSION_POSTED,
        PAYMENT,
        paymentId,
        Optional.of(journalId),
        auditContext.reason(),
        auditContext.correlationId(),
        Map.of(
            "agentAccountId",
            commission.agentAccountId().toString(),
            "amount",
            commission.amount().toPlainString()),
        Instant.now());
  }
}
