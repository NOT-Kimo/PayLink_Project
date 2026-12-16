package com.paylink.wallet.domain;

import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountContact;
import com.paylink.wallet.api.AuditContext;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AccountAccessStore {

  Optional<AccountAccess> findById(UUID accountId);

  Optional<AccountAccess> lockCustomer(UUID customerId);

  Optional<AccountContact> findContact(UUID accountId);

  VelocityBlockResult applyVelocityBlock(UUID customerId, Instant blockedUntil, AuditContext audit);

  enum VelocityBlockResult {
    APPLIED,
    MANUAL_BLOCK_PRESERVED,
    ACCOUNT_DISABLED,
    INVALID_TARGET
  }
}
