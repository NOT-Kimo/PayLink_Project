package com.paylink.wallet.infrastructure;

import com.paylink.wallet.api.RegistrationResponse;
import com.paylink.wallet.domain.CustomerRegistrationStore;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JpaCustomerRegistrationStore implements CustomerRegistrationStore {

  private final EntityManager entities;

  JpaCustomerRegistrationStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @Transactional
  public RegistrationResponse createCustomer(
      String displayName, String email, String phone, String passwordHash) {
    AccountEntity account = AccountEntity.customer(displayName, email, phone, passwordHash);
    WalletEntity wallet = new WalletEntity(account);
    try {
      entities.persist(account);
      entities.persist(wallet);
      entities.persist(new LedgerAccountEntity(wallet, "WALLET_AVAILABLE"));
      entities.persist(new LedgerAccountEntity(wallet, "WALLET_HELD"));
      entities.flush();
    } catch (ConstraintViolationException exception) {
      if ("accounts_email_key".equals(exception.getConstraintName())) {
        throw new DuplicateAccountException(
            "Account already exists with this email address", exception);
      }
      if ("accounts_phone_key".equals(exception.getConstraintName())) {
        throw new DuplicateAccountException(
            "Account already exists with this phone number", exception);
      }
      throw exception;
    }
    return new RegistrationResponse(account.id(), wallet.id(), account.verificationLevel());
  }
}
