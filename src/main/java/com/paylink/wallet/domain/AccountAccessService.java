package com.paylink.wallet.domain;

import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AccountContact;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.domain.AccountAccessStore.VelocityBlockResult;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AccountAccessService implements AccountAccessPort {

  private final AccountAccessStore accounts;

  public AccountAccessService(AccountAccessStore accounts) {
    this.accounts = accounts;
  }

  @Override
  public Optional<AccountAccess> findById(UUID accountId) {
    return accounts.findById(accountId);
  }

  @Override
  public Optional<AccountAccess> lockCustomer(UUID customerId) {
    return accounts.lockCustomer(customerId);
  }

  @Override
  public Optional<AccountContact> findContact(UUID accountId) {
    return accounts.findContact(accountId);
  }

  @Override
  public void applyVelocityBlock(UUID customerId, Instant blockedUntil, AuditContext audit) {
    Objects.requireNonNull(customerId);
    Objects.requireNonNull(blockedUntil);
    Objects.requireNonNull(audit);
    VelocityBlockResult result = accounts.applyVelocityBlock(customerId, blockedUntil, audit);
    if (result == VelocityBlockResult.INVALID_TARGET) {
      throw new IllegalStateException("Velocity blocks can only be applied to customer accounts");
    }
  }
}
