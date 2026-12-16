package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.AccountRestriction;
import com.paylink.wallet.domain.AccountRestrictionStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JpaAccountRestrictionStore implements AccountRestrictionStore {

  private final EntityManager entities;

  JpaAccountRestrictionStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @Transactional
  public Optional<RestrictionOutcome> block(UUID accountId, UUID actorAccountId, String reason) {
    AccountEntity account =
        entities.find(AccountEntity.class, accountId, LockModeType.PESSIMISTIC_WRITE);
    if (account == null) {
      return Optional.empty();
    }
    String oldSource = effectiveSourceAt(account, Instant.now());
    int updated =
        entities
            .createNativeQuery(
                """
                UPDATE accounts
                SET is_blocked = TRUE,
                    block_source = 'MANUAL',
                    block_reason_code = 'MANUAL_REVIEW',
                    block_reason = :reason,
                    blocked_by_account_id = :actorAccountId,
                    blocked_at = CURRENT_TIMESTAMP,
                    blocked_until = NULL,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
                """)
            .setParameter("reason", reason)
            .setParameter("actorAccountId", actorAccountId)
            .setParameter("id", accountId)
            .executeUpdate();
    if (updated != 1) {
      return Optional.empty();
    }
    entities.refresh(account);
    Optional<AccountRestriction> newRestriction =
        account
            .effectiveRestrictionAt(Instant.now())
            .or(
                () ->
                    Optional.of(
                        new AccountRestriction("MANUAL", "MANUAL_REVIEW", Optional.empty())));
    return Optional.of(new RestrictionOutcome(oldSource, true, newRestriction));
  }

  @Override
  @Transactional
  public Optional<RestrictionOutcome> unblock(UUID accountId, UUID actorAccountId, String reason) {
    AccountEntity account =
        entities.find(AccountEntity.class, accountId, LockModeType.PESSIMISTIC_WRITE);
    if (account == null) {
      return Optional.empty();
    }
    Optional<AccountRestriction> oldRestriction = account.effectiveRestrictionAt(Instant.now());
    String oldSource = oldRestriction.map(AccountRestriction::source).orElse("NONE");
    if (!"MANUAL".equals(oldSource)) {
      return Optional.of(new RestrictionOutcome(oldSource, false, oldRestriction));
    }
    int updated =
        entities
            .createNativeQuery(
                """
                UPDATE accounts
                SET is_blocked = FALSE,
                    block_source = NULL,
                    block_reason_code = NULL,
                    block_reason = NULL,
                    blocked_by_account_id = NULL,
                    blocked_at = NULL,
                    blocked_until = NULL,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
                """)
            .setParameter("id", accountId)
            .executeUpdate();
    if (updated != 1) {
      return Optional.empty();
    }
    entities.refresh(account);
    return Optional.of(new RestrictionOutcome(oldSource, true, Optional.empty()));
  }

  private static String effectiveSourceAt(AccountEntity account, Instant now) {
    return account.effectiveRestrictionAt(now).map(AccountRestriction::source).orElse("NONE");
  }
}
