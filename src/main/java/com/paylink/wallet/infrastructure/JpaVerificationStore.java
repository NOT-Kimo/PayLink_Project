package com.paylink.wallet.infrastructure;

import com.paylink.wallet.domain.VerificationStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JpaVerificationStore implements VerificationStore {

  private final EntityManager entities;

  JpaVerificationStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @Transactional
  public VerificationResult verifyBasicAccount(UUID accountId) {
    AccountEntity account =
        entities.find(AccountEntity.class, accountId, LockModeType.PESSIMISTIC_WRITE);
    if (account == null) {
      return VerificationResult.NOT_FOUND;
    }
    if (!"BASIC".equals(account.verificationLevel())) {
      return VerificationResult.ALREADY_VERIFIED;
    }
    int updated =
        entities
            .createNativeQuery(
                """
                UPDATE accounts
                SET verification_level = 'VERIFIED',
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id AND verification_level = 'BASIC'
                """)
            .setParameter("id", accountId)
            .executeUpdate();
    if (updated != 1) {
      return VerificationResult.ALREADY_VERIFIED;
    }
    entities.refresh(account);
    return VerificationResult.VERIFIED;
  }
}
