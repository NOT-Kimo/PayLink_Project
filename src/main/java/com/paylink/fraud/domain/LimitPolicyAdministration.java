package com.paylink.fraud.domain;

import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import com.paylink.fraud.domain.LimitPolicyStore.State;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

/** Effective limit-policy reads and audited amount revisions. */
public class LimitPolicyAdministration {

  private final LimitPolicyStore store;
  private final LimitPolicyAudit audit;
  private final Clock clock;

  public LimitPolicyAdministration(LimitPolicyStore store, LimitPolicyAudit audit, Clock clock) {
    this.store = Objects.requireNonNull(store);
    this.audit = Objects.requireNonNull(audit);
    this.clock = Objects.requireNonNull(clock);
  }

  public record Actor(UUID accountId, String reason, String correlationId) {}

  public record Amounts(BigDecimal minAmount, BigDecimal maxAmount, BigDecimal dailyLimit) {}

  @Transactional(readOnly = true)
  public List<State> effectivePolicies() {
    return store.effectiveAt(now());
  }

  @Transactional
  public State patch(VerificationLevel level, Amounts amounts, Actor actor) {
    Amounts normalized = validate(amounts);
    State before =
        store
            .lockEffective(level, now())
            .orElseThrow(
                () -> new NoSuchElementException("No effective limit policy for " + level));
    LimitPolicy current = before.policy();
    var updated =
        new LimitPolicy(
            normalized.minAmount(),
            normalized.maxAmount(),
            normalized.dailyLimit(),
            current.velocityMaxAttempts(),
            current.velocityWindow(),
            current.velocityBlockDuration());
    if (updated.equals(current)) {
      return before;
    }
    var after = new State(UUID.randomUUID(), level, updated, now());
    store.replaceEffective(before, after);
    audit.append(
        new LimitPolicyAudit.Change(
            actor.accountId(), actor.reason(), actor.correlationId(), before, after));
    return after;
  }

  private Amounts validate(Amounts amounts) {
    Objects.requireNonNull(amounts, "Amounts are required");
    var min = amount(amounts.minAmount(), "minAmount");
    var max = amount(amounts.maxAmount(), "maxAmount");
    var daily = amount(amounts.dailyLimit(), "dailyLimit");
    if (min.compareTo(max) > 0) {
      throw new IllegalArgumentException("minAmount must not exceed maxAmount");
    }
    return new Amounts(min, max, daily);
  }

  private static BigDecimal amount(BigDecimal value, String name) {
    Objects.requireNonNull(value, name + " is required");
    var normalized = value.setScale(2, RoundingMode.HALF_UP);
    if (normalized.signum() <= 0) {
      throw new IllegalArgumentException(name + " must be positive");
    }
    return normalized;
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }
}
