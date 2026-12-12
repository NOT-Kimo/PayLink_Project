package com.paylink.wallet.domain;

import com.paylink.wallet.api.AccountRestriction;
import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import com.paylink.wallet.api.SupportAccountResponse;
import com.paylink.wallet.domain.AccountRestrictionStore.RestrictionOutcome;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountRestrictionService {

  private final AccountRestrictionStore store;
  private final AuditPort audit;

  public AccountRestrictionService(AccountRestrictionStore store, AuditPort audit) {
    this.store = store;
    this.audit = audit;
  }

  @Transactional
  public SupportAccountResponse block(
      UUID accountId, UUID actorAccountId, String reason, Optional<String> correlationId) {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(actorAccountId);
    Objects.requireNonNull(reason);
    Objects.requireNonNull(correlationId);
    RestrictionOutcome outcome =
        store.block(accountId, actorAccountId, reason).orElseThrow(AccountNotFoundException::new);
    if (outcome.changed()) {
      audit.append(
          event(
              actorAccountId,
              "ACCOUNT_BLOCKED",
              accountId,
              reason,
              correlationId,
              outcome.oldSource(),
              outcome.newRestriction()));
    }
    return response(accountId, outcome);
  }

  @Transactional
  public SupportAccountResponse unblock(
      UUID accountId, UUID actorAccountId, String reason, Optional<String> correlationId) {
    Objects.requireNonNull(accountId);
    Objects.requireNonNull(actorAccountId);
    Objects.requireNonNull(reason);
    Objects.requireNonNull(correlationId);
    RestrictionOutcome outcome =
        store.unblock(accountId, actorAccountId, reason).orElseThrow(AccountNotFoundException::new);
    if (outcome.changed()) {
      audit.append(
          event(
              actorAccountId,
              "ACCOUNT_UNBLOCKED",
              accountId,
              reason,
              correlationId,
              outcome.oldSource(),
              outcome.newRestriction()));
    }
    return response(accountId, outcome);
  }

  private static SupportAccountResponse response(UUID accountId, RestrictionOutcome outcome) {
    return SupportAccountResponse.of(accountId, outcome.newRestriction().orElse(null));
  }

  private static AuditEvent event(
      UUID actorAccountId,
      String action,
      UUID accountId,
      String reason,
      Optional<String> correlationId,
      String oldSource,
      Optional<AccountRestriction> newRestriction) {
    String newSource = newRestriction.map(AccountRestriction::source).orElse("NONE");
    return new AuditEvent(
        "SUPPORT",
        Optional.of(actorAccountId),
        action,
        "ACCOUNT",
        accountId,
        Optional.empty(),
        Optional.of(reason),
        correlationId,
        Map.of("restriction", Map.of("old", oldSource, "new", newSource)),
        Instant.now());
  }

  public static class AccountNotFoundException extends RuntimeException {
    private AccountNotFoundException() {
      super("Account not found");
    }
  }
}
