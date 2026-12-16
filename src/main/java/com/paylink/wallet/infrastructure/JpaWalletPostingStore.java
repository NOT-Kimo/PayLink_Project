package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.domain.WalletPostingStore;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Postgres-backed reserve: locks the wallet, then writes the hold, journal and entries. */
@Repository
class JpaWalletPostingStore implements WalletPostingStore {

  private static final String WALLET_AVAILABLE = "WALLET_AVAILABLE";
  private static final String WALLET_HELD = "WALLET_HELD";
  private static final String HOLD = "HOLD";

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
