package com.paylink.wallet.domain;

import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AccountContact;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import com.paylink.wallet.domain.AccountAccessStore.VelocityBlockResult;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AccountAccessService implements AccountAccessPort {

  private final AccountAccessStore accounts;
  private final AuditPort audit;

  public AccountAccessService(AccountAccessStore accounts, AuditPort audit) {
    this.accounts = accounts;
    this.audit = audit;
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
  public void applyVelocityBlock(UUID customerId, Instant blockedUntil, AuditContext auditContext) {
    Objects.requireNonNull(customerId);
    Objects.requireNonNull(blockedUntil);
    Objects.requireNonNull(auditContext);
    VelocityBlockResult result =
        accounts.applyVelocityBlock(customerId, blockedUntil, auditContext);
    if (result == VelocityBlockResult.INVALID_TARGET) {
      throw new IllegalStateException("Velocity blocks can only be applied to customer accounts");
    }
    if (result == VelocityBlockResult.APPLIED) {
      audit.append(
          new AuditEvent(
              auditContext.actorType(),
              auditContext.actorAccountId(),
              "ACCOUNT_VELOCITY_BLOCKED",
              "ACCOUNT",
              customerId,
              Optional.empty(),
              auditContext.reason(),
              auditContext.correlationId(),
              Map.of(
                  "source",
                  "VELOCITY",
                  "reasonCode",
                  "VELOCITY_LIMIT",
                  "blockedUntil",
                  blockedUntil.toString()),
              Instant.now()));
    }
  }
}
