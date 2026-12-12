package com.paylink.wallet.infrastructure;

import com.paylink.wallet.domain.AccountLoginStore;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JpaAccountLoginStore implements AccountLoginStore {

  private final EntityManager entities;

  JpaAccountLoginStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<LoginAccount> findByEmail(String normalizedEmail) {
    AccountEntity account =
        entities
            .createQuery(
                "select a from AccountEntity a where a.email = :email", AccountEntity.class)
            .setParameter("email", normalizedEmail)
            .getSingleResultOrNull();
    return Optional.ofNullable(account).map(AccountEntity::loginAccount);
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<AccountSecurity> findSecurityById(UUID accountId) {
    return Optional.ofNullable(entities.find(AccountEntity.class, accountId))
        .map(AccountEntity::security);
  }
}
