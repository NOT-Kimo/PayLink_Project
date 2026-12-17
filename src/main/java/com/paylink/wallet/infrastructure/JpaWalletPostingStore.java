package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.JournalSummary;
import com.paylink.wallet.api.ReleaseResult;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.domain.WalletPostingStore;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Postgres-backed reserve and capture: locks the wallet, then writes the hold or resolution journal
 * and entries.
 */
@Repository
class JpaWalletPostingStore implements WalletPostingStore {

  private static final String WALLET_AVAILABLE = "WALLET_AVAILABLE";
  private static final String WALLET_HELD = "WALLET_HELD";
  private static final String BILLER_PAYABLE = "BILLER_PAYABLE";
  private static final String FEE_REVENUE = "FEE_REVENUE";
  private static final String COMMISSION_EXPENSE = "COMMISSION_EXPENSE";
  private static final String HOLD = "HOLD";
  private static final String CAPTURE = "CAPTURE";
  private static final String COMMISSION = "COMMISSION";
  private static final String RELEASE = "RELEASE";

  private final EntityManager entities;

  JpaWalletPostingStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @SuppressWarnings("unchecked")
  @Transactional(propagation = Propagation.MANDATORY)
  public PostingOutcome reserve(UUID paymentId, UUID walletId, BigDecimal total) {
    if (!walletExistsForUpdate(walletId)) {
      throw new IllegalStateException("Wallet disappeared before it could be locked: " + walletId);
    }

    List<Object[]> existing =
        entities
            .createNativeQuery(
                """
                SELECT id, amount, hold_transaction_id
                FROM wallet_holds
                WHERE payment_id = :paymentId
                """,
                Object[].class)
            .setParameter("paymentId", paymentId)
            .getResultList();
    if (!existing.isEmpty()) {
      Object[] hold = existing.get(0);
      if (((BigDecimal) hold[1]).compareTo(total) != 0) {
        return new PostingOutcome(ReserveResult.conflict(), false);
      }
      return new PostingOutcome(ReserveResult.held((UUID) hold[0], (UUID) hold[2]), false);
    }

    if (availableBalance(walletId).compareTo(total) < 0) {
      return new PostingOutcome(ReserveResult.insufficientFunds(), false);
    }

    UUID holdId = UUID.randomUUID();
    UUID journalId = UUID.randomUUID();
    UUID availableAccountId = ledgerAccountId(walletId, WALLET_AVAILABLE);
    UUID heldAccountId = ledgerAccountId(walletId, WALLET_HELD);

    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_transactions (
                id, payment_id, operation_key, operation_type, currency, description)
            VALUES (:id, :paymentId, :operationKey, :operationType, 'EGP', 'Payment hold')
            """)
        .setParameter("id", journalId)
        .setParameter("paymentId", paymentId)
        .setParameter("operationKey", paymentId + ":" + HOLD)
        .setParameter("operationType", HOLD)
        .executeUpdate();

    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_entries (
                id, transaction_id, ledger_account_id, line_number, entry_side, amount)
            VALUES (gen_random_uuid(), :journalId, :availableAccountId, 1, 'DEBIT', :amount),
                   (gen_random_uuid(), :journalId, :heldAccountId, 2, 'CREDIT', :amount)
            """)
        .setParameter("journalId", journalId)
        .setParameter("availableAccountId", availableAccountId)
        .setParameter("heldAccountId", heldAccountId)
        .setParameter("amount", total)
        .executeUpdate();

    entities
        .createNativeQuery(
            """
            INSERT INTO wallet_holds (
                id, wallet_id, payment_id, hold_transaction_id, amount, status)
            VALUES (:id, :walletId, :paymentId, :journalId, :amount, 'HELD')
            """)
        .setParameter("id", holdId)
        .setParameter("walletId", walletId)
        .setParameter("paymentId", paymentId)
        .setParameter("journalId", journalId)
        .setParameter("amount", total)
        .executeUpdate();

    return new PostingOutcome(ReserveResult.held(holdId, journalId), true);
  }

  @Override
  @SuppressWarnings("unchecked")
  @Transactional(propagation = Propagation.MANDATORY)
  public CaptureOutcome capture(
      UUID paymentId,
      UUID billerId,
      BigDecimal billAmount,
      BigDecimal fee,
      Optional<AgentCommission> commission) {
    List<Object[]> located =
        entities
            .createNativeQuery(
                "SELECT wallet_id FROM wallet_holds WHERE payment_id = :paymentId", Object[].class)
            .setParameter("paymentId", paymentId)
            .getResultList();
    if (located.isEmpty()) {
      return new CaptureOutcome(CaptureResult.conflict(), false);
    }
    UUID walletId = (UUID) located.get(0)[0];
    if (!walletExistsForUpdate(walletId)) {
      throw new IllegalStateException("Wallet disappeared before it could be locked: " + walletId);
    }

    List<Object[]> holds =
        entities
            .createNativeQuery(
                """
                SELECT amount, status, resolution_transaction_id
                FROM wallet_holds
                WHERE payment_id = :paymentId
                FOR UPDATE
                """,
                Object[].class)
            .setParameter("paymentId", paymentId)
            .getResultList();
    if (holds.isEmpty()) {
      return new CaptureOutcome(CaptureResult.conflict(), false);
    }
    Object[] hold = holds.get(0);
    BigDecimal heldAmount = (BigDecimal) hold[0];
    String status = (String) hold[1];
    UUID resolutionJournalId = (UUID) hold[2];

    Optional<AgentCommission> positiveCommission =
        commission.filter(value -> value.amount().signum() > 0);
    if ("CAPTURED".equals(status)) {
      if (resolutionJournalId != null
          && captureMatches(resolutionJournalId, billerId, billAmount, fee)) {
        Optional<UUID> existingCommission = commissionJournalId(paymentId);
        if (commissionMatches(existingCommission, positiveCommission)) {
          return new CaptureOutcome(
              CaptureResult.captured(resolutionJournalId, existingCommission), false);
        }
      }
      return new CaptureOutcome(CaptureResult.conflict(), false);
    }
    if (!"HELD".equals(status) || billAmount.add(fee).compareTo(heldAmount) != 0) {
      return new CaptureOutcome(CaptureResult.conflict(), false);
    }

    UUID journalId = UUID.randomUUID();
    UUID heldAccountId = ledgerAccountId(walletId, WALLET_HELD);
    UUID billerAccountId = ensureBillerPayableAccount(billerId);
    UUID feeAccountId = fee.signum() > 0 ? ensureFeeRevenueAccount() : null;
    UUID commissionJournalId = null;
    UUID commissionExpenseAccountId = null;
    UUID agentAvailableAccountId = null;
    if (positiveCommission.isPresent()) {
      AgentCommission requested = positiveCommission.get();
      UUID agentWalletId =
          agentWalletId(requested.agentAccountId())
              .orElseThrow(
                  () ->
                      new IllegalArgumentException(
                          "Unknown agent account " + requested.agentAccountId()));
      agentAvailableAccountId = ledgerAccountId(agentWalletId, WALLET_AVAILABLE);
      commissionExpenseAccountId = ensureCommissionExpenseAccount();
      commissionJournalId = UUID.randomUUID();
    }

    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_transactions (
                id, payment_id, operation_key, operation_type, currency, description)
            VALUES (:id, :paymentId, :operationKey, :operationType, 'EGP', 'Payment capture')
            """)
        .setParameter("id", journalId)
        .setParameter("paymentId", paymentId)
        .setParameter("operationKey", paymentId + ":" + CAPTURE)
        .setParameter("operationType", CAPTURE)
        .executeUpdate();

    insertEntry(journalId, heldAccountId, 1, "DEBIT", heldAmount);
    insertEntry(journalId, billerAccountId, 2, "CREDIT", billAmount);
    if (feeAccountId != null) {
      insertEntry(journalId, feeAccountId, 3, "CREDIT", fee);
    }

    entities
        .createNativeQuery(
            """
            UPDATE wallet_holds
            SET status = 'CAPTURED',
                resolution_transaction_id = :journalId,
                resolved_at = CURRENT_TIMESTAMP
            WHERE payment_id = :paymentId
            """)
        .setParameter("journalId", journalId)
        .setParameter("paymentId", paymentId)
        .executeUpdate();

    if (positiveCommission.isPresent()) {
      BigDecimal commissionAmount = positiveCommission.get().amount();
      entities
          .createNativeQuery(
              """
              INSERT INTO ledger_transactions (
                  id, payment_id, operation_key, operation_type, currency, description)
              VALUES (:id, :paymentId, :operationKey, :operationType, 'EGP', 'Agent commission')
              """)
          .setParameter("id", commissionJournalId)
          .setParameter("paymentId", paymentId)
          .setParameter("operationKey", paymentId + ":" + COMMISSION)
          .setParameter("operationType", COMMISSION)
          .executeUpdate();
      insertEntry(commissionJournalId, commissionExpenseAccountId, 1, "DEBIT", commissionAmount);
      insertEntry(commissionJournalId, agentAvailableAccountId, 2, "CREDIT", commissionAmount);
    }

    return new CaptureOutcome(
        CaptureResult.captured(journalId, Optional.ofNullable(commissionJournalId)), true);
  }

  @Override
  @SuppressWarnings("unchecked")
  @Transactional(propagation = Propagation.MANDATORY)
  public ReleaseOutcome release(UUID paymentId) {
    List<Object[]> located =
        entities
            .createNativeQuery(
                "SELECT wallet_id FROM wallet_holds WHERE payment_id = :paymentId", Object[].class)
            .setParameter("paymentId", paymentId)
            .getResultList();
    if (located.isEmpty()) {
      return new ReleaseOutcome(ReleaseResult.conflict(), false);
    }
    UUID walletId = (UUID) located.get(0)[0];
    if (!walletExistsForUpdate(walletId)) {
      throw new IllegalStateException("Wallet disappeared before it could be locked: " + walletId);
    }

    List<Object[]> holds =
        entities
            .createNativeQuery(
                """
                SELECT amount, status, resolution_transaction_id
                FROM wallet_holds
                WHERE payment_id = :paymentId
                FOR UPDATE
                """,
                Object[].class)
            .setParameter("paymentId", paymentId)
            .getResultList();
    if (holds.isEmpty()) {
      return new ReleaseOutcome(ReleaseResult.conflict(), false);
    }
    Object[] hold = holds.get(0);
    BigDecimal heldAmount = (BigDecimal) hold[0];
    String status = (String) hold[1];
    UUID resolutionJournalId = (UUID) hold[2];

    if ("RELEASED".equals(status)) {
      if (resolutionJournalId != null
          && releaseMatches(resolutionJournalId, walletId, heldAmount)) {
        return new ReleaseOutcome(ReleaseResult.released(resolutionJournalId), false);
      }
      return new ReleaseOutcome(ReleaseResult.conflict(), false);
    }
    if (!"HELD".equals(status)) {
      return new ReleaseOutcome(ReleaseResult.conflict(), false);
    }

    UUID journalId = UUID.randomUUID();
    UUID heldAccountId = ledgerAccountId(walletId, WALLET_HELD);
    UUID availableAccountId = ledgerAccountId(walletId, WALLET_AVAILABLE);

    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_transactions (
                id, payment_id, operation_key, operation_type, currency, description)
            VALUES (:id, :paymentId, :operationKey, :operationType, 'EGP', 'Payment release')
            """)
        .setParameter("id", journalId)
        .setParameter("paymentId", paymentId)
        .setParameter("operationKey", paymentId + ":" + RELEASE)
        .setParameter("operationType", RELEASE)
        .executeUpdate();

    insertEntry(journalId, heldAccountId, 1, "DEBIT", heldAmount);
    insertEntry(journalId, availableAccountId, 2, "CREDIT", heldAmount);

    entities
        .createNativeQuery(
            """
            UPDATE wallet_holds
            SET status = 'RELEASED',
                resolution_transaction_id = :journalId,
                resolved_at = CURRENT_TIMESTAMP
            WHERE payment_id = :paymentId
            """)
        .setParameter("journalId", journalId)
        .setParameter("paymentId", paymentId)
        .executeUpdate();

    return new ReleaseOutcome(ReleaseResult.released(journalId), true);
  }

  @Override
  @SuppressWarnings("unchecked")
  @Transactional(readOnly = true)
  public List<JournalSummary> ledgerByPayment(UUID paymentId) {
    List<Object[]> rows =
        entities
            .createNativeQuery(
                """
                SELECT id, operation_type, posted_at
                FROM ledger_transactions
                WHERE payment_id = :paymentId
                ORDER BY posted_at,
                         CASE operation_type
                             WHEN 'HOLD' THEN 1
                             WHEN 'CAPTURE' THEN 2
                             WHEN 'COMMISSION' THEN 3
                             WHEN 'RELEASE' THEN 4
                             ELSE 5
                         END,
                         id
                """,
                Object[].class)
            .setParameter("paymentId", paymentId)
            .getResultList();
    return rows.stream()
        .map(row -> new JournalSummary((UUID) row[0], (String) row[1], toInstant(row[2])))
        .toList();
  }

  private static Instant toInstant(Object value) {
    if (value instanceof Instant instant) {
      return instant;
    }
    if (value instanceof OffsetDateTime offsetDateTime) {
      return offsetDateTime.toInstant();
    }
    return ((Timestamp) value).toInstant();
  }

  @SuppressWarnings("unchecked")
  private boolean releaseMatches(UUID journalId, UUID walletId, BigDecimal heldAmount) {
    List<Object[]> entries =
        entities
            .createNativeQuery(
                """
                SELECT e.entry_side, e.amount, la.account_kind, la.wallet_id
                FROM ledger_entries e
                JOIN ledger_accounts la ON la.id = e.ledger_account_id
                WHERE e.transaction_id = :journalId
                """,
                Object[].class)
            .setParameter("journalId", journalId)
            .getResultList();
    if (entries.size() != 2) {
      return false;
    }
    boolean heldMatched = false;
    boolean availableMatched = false;
    for (Object[] entry : entries) {
      String side = (String) entry[0];
      BigDecimal amount = (BigDecimal) entry[1];
      String kind = (String) entry[2];
      UUID entryWalletId = (UUID) entry[3];
      if (!walletId.equals(entryWalletId) || amount.compareTo(heldAmount) != 0) {
        return false;
      }
      switch (kind) {
        case WALLET_HELD -> {
          if (!"DEBIT".equals(side) || heldMatched) {
            return false;
          }
          heldMatched = true;
        }
        case WALLET_AVAILABLE -> {
          if (!"CREDIT".equals(side) || availableMatched) {
            return false;
          }
          availableMatched = true;
        }
        default -> {
          return false;
        }
      }
    }
    return heldMatched && availableMatched;
  }

  @SuppressWarnings("unchecked")
  private boolean captureMatches(
      UUID journalId, UUID billerId, BigDecimal billAmount, BigDecimal fee) {
    List<Object[]> entries =
        entities
            .createNativeQuery(
                """
                SELECT e.entry_side, e.amount, la.account_kind, la.biller_id
                FROM ledger_entries e
                JOIN ledger_accounts la ON la.id = e.ledger_account_id
                WHERE e.transaction_id = :journalId
                """,
                Object[].class)
            .setParameter("journalId", journalId)
            .getResultList();
    if (entries.size() != (fee.signum() > 0 ? 3 : 2)) {
      return false;
    }
    boolean heldMatched = false;
    boolean billerMatched = false;
    boolean feeMatched = fee.signum() == 0;
    for (Object[] entry : entries) {
      String side = (String) entry[0];
      BigDecimal amount = (BigDecimal) entry[1];
      String kind = (String) entry[2];
      UUID entryBillerId = (UUID) entry[3];
      switch (kind) {
        case WALLET_HELD -> {
          if (!"DEBIT".equals(side) || amount.compareTo(billAmount.add(fee)) != 0) {
            return false;
          }
          heldMatched = true;
        }
        case BILLER_PAYABLE -> {
          if (!"CREDIT".equals(side)
              || amount.compareTo(billAmount) != 0
              || !billerId.equals(entryBillerId)) {
            return false;
          }
          billerMatched = true;
        }
        case FEE_REVENUE -> {
          if (!"CREDIT".equals(side) || amount.compareTo(fee) != 0) {
            return false;
          }
          feeMatched = true;
        }
        default -> {
          return false;
        }
      }
    }
    return heldMatched && billerMatched && feeMatched;
  }

  @SuppressWarnings("unchecked")
  private Optional<UUID> commissionJournalId(UUID paymentId) {
    List<Object[]> rows =
        entities
            .createNativeQuery(
                "SELECT id FROM ledger_transactions WHERE operation_key = :operationKey",
                Object[].class)
            .setParameter("operationKey", paymentId + ":" + COMMISSION)
            .getResultList();
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of((UUID) rows.get(0)[0]);
  }

  private boolean commissionMatches(
      Optional<UUID> existingJournalId, Optional<AgentCommission> positiveCommission) {
    if (positiveCommission.isEmpty()) {
      return existingJournalId.isEmpty();
    }
    if (existingJournalId.isEmpty()) {
      return false;
    }
    AgentCommission requested = positiveCommission.get();
    Optional<UUID> agentWalletId = agentWalletId(requested.agentAccountId());
    if (agentWalletId.isEmpty()) {
      return false;
    }
    return commissionJournalMatches(
        existingJournalId.get(), agentWalletId.get(), requested.amount());
  }

  @SuppressWarnings("unchecked")
  private boolean commissionJournalMatches(
      UUID journalId, UUID agentWalletId, BigDecimal commissionAmount) {
    List<Object[]> entries =
        entities
            .createNativeQuery(
                """
                SELECT e.entry_side, e.amount, la.account_kind, la.wallet_id
                FROM ledger_entries e
                JOIN ledger_accounts la ON la.id = e.ledger_account_id
                WHERE e.transaction_id = :journalId
                """,
                Object[].class)
            .setParameter("journalId", journalId)
            .getResultList();
    if (entries.size() != 2) {
      return false;
    }
    boolean expenseMatched = false;
    boolean agentMatched = false;
    for (Object[] entry : entries) {
      String side = (String) entry[0];
      BigDecimal amount = (BigDecimal) entry[1];
      String kind = (String) entry[2];
      UUID entryWalletId = (UUID) entry[3];
      if (amount.compareTo(commissionAmount) != 0) {
        return false;
      }
      switch (kind) {
        case COMMISSION_EXPENSE -> {
          if (!"DEBIT".equals(side) || entryWalletId != null || expenseMatched) {
            return false;
          }
          expenseMatched = true;
        }
        case WALLET_AVAILABLE -> {
          if (!"CREDIT".equals(side) || !agentWalletId.equals(entryWalletId) || agentMatched) {
            return false;
          }
          agentMatched = true;
        }
        default -> {
          return false;
        }
      }
    }
    return expenseMatched && agentMatched;
  }

  @SuppressWarnings("unchecked")
  private Optional<UUID> agentWalletId(UUID accountId) {
    List<UUID> rows =
        entities
            .createNativeQuery(
                "SELECT id FROM wallets WHERE owner_account_id = :accountId", UUID.class)
            .setParameter("accountId", accountId)
            .getResultList();
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(rows.get(0));
  }

  private void insertEntry(
      UUID journalId, UUID accountId, int lineNumber, String side, BigDecimal amount) {
    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_entries (
                id, transaction_id, ledger_account_id, line_number, entry_side, amount)
            VALUES (gen_random_uuid(), :journalId, :accountId, :lineNumber, :side, :amount)
            """)
        .setParameter("journalId", journalId)
        .setParameter("accountId", accountId)
        .setParameter("lineNumber", lineNumber)
        .setParameter("side", side)
        .setParameter("amount", amount)
        .executeUpdate();
  }

  private UUID ensureBillerPayableAccount(UUID billerId) {
    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_accounts (
                id, biller_id, code, account_kind, normal_side, currency)
            VALUES (gen_random_uuid(), :billerId, :code, 'BILLER_PAYABLE', 'CREDIT', 'EGP')
            ON CONFLICT (biller_id, account_kind, currency) DO NOTHING
            """)
        .setParameter("billerId", billerId)
        .setParameter("code", BILLER_PAYABLE + ":" + billerId)
        .executeUpdate();
    return (UUID)
        entities
            .createNativeQuery(
                "SELECT id FROM ledger_accounts WHERE biller_id = :billerId "
                    + "AND account_kind = 'BILLER_PAYABLE'")
            .setParameter("billerId", billerId)
            .getSingleResult();
  }

  private UUID ensureFeeRevenueAccount() {
    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_accounts (id, code, account_kind, normal_side, currency)
            VALUES (gen_random_uuid(), 'FEE_REVENUE', 'FEE_REVENUE', 'CREDIT', 'EGP')
            ON CONFLICT (code) DO NOTHING
            """)
        .executeUpdate();
    return (UUID)
        entities
            .createNativeQuery("SELECT id FROM ledger_accounts WHERE code = 'FEE_REVENUE'")
            .getSingleResult();
  }

  private UUID ensureCommissionExpenseAccount() {
    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_accounts (id, code, account_kind, normal_side, currency)
            VALUES (gen_random_uuid(), 'COMMISSION_EXPENSE', 'COMMISSION_EXPENSE', 'DEBIT', 'EGP')
            ON CONFLICT (code) DO NOTHING
            """)
        .executeUpdate();
    return (UUID)
        entities
            .createNativeQuery("SELECT id FROM ledger_accounts WHERE code = 'COMMISSION_EXPENSE'")
            .getSingleResult();
  }

  private boolean walletExistsForUpdate(UUID walletId) {
    return !entities
        .createNativeQuery("SELECT id FROM wallets WHERE id = :id FOR UPDATE")
        .setParameter("id", walletId)
        .getResultList()
        .isEmpty();
  }

  @Override
  @Transactional(readOnly = true)
  public boolean walletExists(UUID walletId) {
    return !entities
        .createNativeQuery("SELECT id FROM wallets WHERE id = :id")
        .setParameter("id", walletId)
        .getResultList()
        .isEmpty();
  }

  private UUID ledgerAccountId(UUID walletId, String accountKind) {
    return (UUID)
        entities
            .createNativeQuery(
                "SELECT id FROM ledger_accounts WHERE wallet_id = :walletId "
                    + "AND account_kind = :accountKind")
            .setParameter("walletId", walletId)
            .setParameter("accountKind", accountKind)
            .getSingleResult();
  }

  private BigDecimal availableBalance(UUID walletId) {
    Object result =
        entities
            .createNativeQuery(
                """
                SELECT COALESCE(SUM(CASE WHEN e.entry_side = 'CREDIT' THEN e.amount ELSE -e.amount END), 0)
                FROM ledger_entries e
                JOIN ledger_accounts la ON la.id = e.ledger_account_id
                WHERE la.wallet_id = :walletId AND la.account_kind = :accountKind
                """)
            .setParameter("walletId", walletId)
            .setParameter("accountKind", WALLET_AVAILABLE)
            .getSingleResult();
    if (result instanceof BigDecimal decimal) {
      return decimal;
    }
    return new BigDecimal(String.valueOf(result));
  }
}
