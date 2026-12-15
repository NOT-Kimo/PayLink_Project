package com.paylink.wallet.infrastructure;

import com.paylink.wallet.domain.WalletStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JpaWalletStore implements WalletStore {

  private final EntityManager entities;

  JpaWalletStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @SuppressWarnings("unchecked")
  @Transactional(readOnly = true)
  public Optional<WalletView> findWalletByOwner(UUID accountId) {
    List<Object[]> rows =
        entities
            .createNativeQuery(
                "SELECT id, currency FROM wallets WHERE owner_account_id = :owner", Object[].class)
            .setParameter("owner", accountId)
            .getResultList();
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    UUID walletId = (UUID) rows.get(0)[0];
    String currency = (String) rows.get(0)[1];
    return Optional.of(
        new WalletView(
            walletId,
            currency,
            balance(walletId, "WALLET_AVAILABLE"),
            balance(walletId, "WALLET_HELD")));
  }

  @Override
  @SuppressWarnings("unchecked")
  @Transactional(readOnly = true)
  public TransactionPage findTransactions(UUID walletId, int page, int size) {
    Long total =
        entities
                    .createNativeQuery(
                        """
                SELECT count(DISTINCT t.id)
                FROM ledger_entries e
                JOIN ledger_accounts la ON la.id = e.ledger_account_id
                JOIN ledger_transactions t ON t.id = e.transaction_id
                WHERE la.wallet_id = :walletId AND t.topup_id IS NOT NULL
                """)
                    .setParameter("walletId", walletId)
                    .getSingleResult()
                instanceof Number number
            ? number.longValue()
            : 0L;
    List<Object[]> rows =
        entities
            .createNativeQuery(
                """
                SELECT t.topup_id, t.posted_at,
                       SUM(CASE WHEN e.entry_side = 'CREDIT' THEN e.amount ELSE -e.amount END)
                FROM ledger_entries e
                JOIN ledger_accounts la ON la.id = e.ledger_account_id
                JOIN ledger_transactions t ON t.id = e.transaction_id
                WHERE la.wallet_id = :walletId AND t.topup_id IS NOT NULL
                GROUP BY t.id, t.topup_id, t.posted_at
                ORDER BY t.posted_at DESC, t.id DESC
                LIMIT :limit OFFSET :offset
                """,
                Object[].class)
            .setParameter("walletId", walletId)
            .setParameter("limit", size)
            .setParameter("offset", page * size)
            .getResultList();
    List<TransactionEntry> content =
        rows.stream()
            .map(
                row ->
                    new TransactionEntry(
                        row[0].toString(),
                        "TOPUP",
                        ((BigDecimal) row[2]).setScale(2).toPlainString(),
                        toInstant(row[1])))
            .toList();
    return new TransactionPage(content, total);
  }

  @Override
  @Transactional
  public Optional<PostedTopUp> postTopUp(
      UUID topUpId,
      UUID initiatorAccountId,
      UUID targetAccountId,
      String method,
      BigDecimal amount) {
    AccountEntity target =
        entities.find(AccountEntity.class, targetAccountId, LockModeType.PESSIMISTIC_WRITE);
    if (target == null || !"CUSTOMER".equals(target.accountType())) {
      return Optional.empty();
    }
    if (!target.isActive() || target.effectiveRestrictionAt(Instant.now()).isPresent()) {
      return Optional.empty();
    }
    WalletEntity wallet =
        entities
            .createQuery(
                "select w from WalletEntity w where w.owner.id = :owner", WalletEntity.class)
            .setParameter("owner", targetAccountId)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getSingleResultOrNull();
    if (wallet == null) {
      return Optional.empty();
    }
    UUID clearingAccountId = ensureClearingAccount();
    UUID availableAccountId = ledgerAccountId(wallet.id(), "WALLET_AVAILABLE");
    UUID journalId = UUID.randomUUID();

    entities
        .createNativeQuery(
            """
            INSERT INTO wallet_topups (
                id, wallet_id, initiated_by_account_id, method, amount, status)
            VALUES (:id, :walletId, :initiatorId, :method, :amount, 'PENDING')
            """)
        .setParameter("id", topUpId)
        .setParameter("walletId", wallet.id())
        .setParameter("initiatorId", initiatorAccountId)
        .setParameter("method", method)
        .setParameter("amount", amount)
        .executeUpdate();

    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_transactions (
                id, topup_id, operation_key, operation_type, currency, description)
            VALUES (:id, :topUpId, :operationKey, 'TOPUP', 'EGP', 'Wallet top-up')
            """)
        .setParameter("id", journalId)
        .setParameter("topUpId", topUpId)
        .setParameter("operationKey", "TOPUP:" + topUpId)
        .executeUpdate();

    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_entries (id, transaction_id, ledger_account_id, line_number, entry_side, amount)
            VALUES (gen_random_uuid(), :journalId, :clearingAccountId, 1, 'DEBIT', :amount),
                   (gen_random_uuid(), :journalId, :availableAccountId, 2, 'CREDIT', :amount)
            """)
        .setParameter("journalId", journalId)
        .setParameter("clearingAccountId", clearingAccountId)
        .setParameter("availableAccountId", availableAccountId)
        .setParameter("amount", amount)
        .executeUpdate();

    entities
        .createNativeQuery(
            """
            UPDATE wallet_topups
            SET status = 'COMPLETED',
                completed_transaction_id = :journalId,
                completed_at = CURRENT_TIMESTAMP
            WHERE id = :id
            """)
        .setParameter("journalId", journalId)
        .setParameter("id", topUpId)
        .executeUpdate();

    return Optional.of(new PostedTopUp(topUpId, journalId));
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

  private UUID ensureClearingAccount() {
    entities
        .createNativeQuery(
            """
            INSERT INTO ledger_accounts (id, code, account_kind, normal_side, currency)
            VALUES (gen_random_uuid(), 'TOPUP_CLEARING', 'TOPUP_CLEARING', 'DEBIT', 'EGP')
            ON CONFLICT (code) DO NOTHING
            """)
        .executeUpdate();
    return (UUID)
        entities
            .createNativeQuery("SELECT id FROM ledger_accounts WHERE code = 'TOPUP_CLEARING'")
            .getSingleResult();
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

  private BigDecimal balance(UUID walletId, String accountKind) {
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
            .setParameter("accountKind", accountKind)
            .getSingleResult();
    if (result instanceof BigDecimal decimal) {
      return decimal.setScale(2);
    }
    return new BigDecimal(String.valueOf(result)).setScale(2);
  }
}
