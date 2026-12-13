package com.paylink.wallet.api;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Public account access operations for other PayLink modules. */
public interface AccountAccessPort {

  Optional<AccountAccess> findById(UUID accountId);

  /** Locks a customer account until the caller's transaction completes. */
  Optional<AccountAccess> lockCustomer(UUID customerId);

  Optional<AccountContact> findContact(UUID accountId);

  void applyVelocityBlock(UUID customerId, Instant blockedUntil, AuditContext audit);
}
