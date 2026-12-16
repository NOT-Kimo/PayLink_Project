package com.paylink.fee.domain;

import java.time.Clock;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.transaction.annotation.Transactional;

public class FeeRuleAdministration {
  private final FeeRuleStore store;
  private final FeeRuleCatalog catalog;
  private final FeeRuleAudit audit;
  private final Clock clock;

  public FeeRuleAdministration(
      FeeRuleStore store, FeeRuleCatalog catalog, FeeRuleAudit audit, Clock clock) {
    this.store = store;
    this.catalog = catalog;
    this.audit = audit;
    this.clock = clock;
  }

  public record Actor(UUID accountId, String reason, String correlationId) {}

  @Transactional(readOnly = true)
  public List<FeeRuleAudit.State> effectiveRules() {
    return store.effectiveAt(clock.instant());
  }

  @Transactional
  public FeeRuleAudit.State create(FeeRuleDefinition input, Actor actor) {
    var state = input.toState(UUID.randomUUID());
    validateService(state);
    store.insert(state);
    audit.append(
        new FeeRuleAudit.Change(
            actor.accountId(), actor.reason(), actor.correlationId(), null, state));
    return state;
  }

  @Transactional
  public FeeRuleAudit.State edit(UUID id, UnaryOperator<FeeRuleDefinition> patch, Actor actor) {
    var before = store.lock(id).orElseThrow(() -> new NoSuchElementException("Fee rule not found"));
    var after = patch.apply(FeeRuleDefinition.from(before)).toState(id);
    validateService(after);
    if (!before.equals(after)) {
      store.replace(after);
      audit.append(
          new FeeRuleAudit.Change(
              actor.accountId(), actor.reason(), actor.correlationId(), before, after));
    }
    return after;
  }

  private void validateService(FeeRuleAudit.State state) {
    if (state.serviceId() == null) {
      return; // The promotion's biller is checked by its foreign key.
    }
    var service =
        catalog
            .findService(state.serviceId())
            .orElseThrow(() -> new NoSuchElementException("Service not found"));
    if (state.rule().strategy() instanceof FeeStrategy.Tiered tiered) {
      var tiers = tiered.tiers();
      var upper = tiers.getLast().upperBound();
      if (tiers.getFirst().lowerBound().compareTo(service.minimumAmount()) >= 0
          || (upper != null && upper.compareTo(service.maximumAmount()) < 0)) {
        throw new IllegalArgumentException("Fee tiers must cover the permitted service amounts");
      }
    }
  }
}
