package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountContact;
import com.paylink.wallet.api.AccountRestriction;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.domain.AccountAccessStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JpaAccountAccessStore implements AccountAccessStore {

  private final EntityManager entities;

  JpaAccountAccessStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<AccountAccess> findById(UUID accountId) {
    return findAccount(accountId).map(this::snapshot);
  }

  @Override
  @Transactional
  public Optional<AccountAccess> lockCustomer(UUID customerId) {
    AccountEntity account =
        entities
            .createQuery(
                "select a from AccountEntity a where a.id = :id and a.accountType = 'CUSTOMER'",
                AccountEntity.class)
            .setParameter("id", customerId)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .getSingleResultOrNull();
    return Optional.ofNullable(account).map(this::snapshot);
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<AccountContact> findContact(UUID accountId) {
    return findAccount(accountId)
        .map(
            account ->
                new AccountContact(
                    account.id(),
                    account.email(),
                    Optional.ofNullable(account.phone()),
                    Optional.ofNullable(account.pushToken())));
  }

  @Override
  @Transactional
  public VelocityBlockResult applyVelocityBlock(
      UUID customerId, Instant blockedUntil, AuditContext audit) {
    AccountEntity account =
        entities.find(AccountEntity.class, customerId, LockModeType.PESSIMISTIC_WRITE);
    if (account == null || !"CUSTOMER".equals(account.accountType())) {
      return VelocityBlockResult.INVALID_TARGET;
    }
    if (!account.isActive()) {
      return VelocityBlockResult.ACCOUNT_DISABLED;
    }
    if (account.hasManualBlock()) {
      return VelocityBlockResult.MANUAL_BLOCK_PRESERVED;
    }

    entities
        .createNativeQuery(
            """
            UPDATE accounts
            SET is_blocked = TRUE,
                block_source = 'VELOCITY',
                block_reason_code = 'VELOCITY_LIMIT',
                block_reason = CAST(:reason AS TEXT),
                blocked_by_account_id = NULL,
                blocked_at = CURRENT_TIMESTAMP,
                blocked_until = :blockedUntil,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :id
            """)
        .setParameter("reason", audit.reason().orElse(null))
        .setParameter("blockedUntil", Timestamp.from(blockedUntil))
        .setParameter("id", customerId)
        .executeUpdate();
    entities.refresh(account);
    return VelocityBlockResult.APPLIED;
  }

  private Optional<AccountEntity> findAccount(UUID accountId) {
    return Optional.ofNullable(entities.find(AccountEntity.class, accountId));
  }

  private AccountAccess snapshot(AccountEntity account) {
    Instant now = Instant.now();
    Optional<AccountRestriction> restriction = account.effectiveRestrictionAt(now);
    return new AccountAccess(
        account.id(),
        account.walletId(),
        account.accountType(),
        account.verificationLevel(),
        account.status(),
        restriction);
  }
}
