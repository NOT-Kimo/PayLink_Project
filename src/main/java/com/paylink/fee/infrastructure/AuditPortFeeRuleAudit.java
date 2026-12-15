package com.paylink.fee.infrastructure;

import com.paylink.fee.domain.FeeRule;
import com.paylink.fee.domain.FeeRuleAudit;
import com.paylink.fee.domain.FeeStrategy;
import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Persists fee-rule changes through the shared wallet audit port in the caller's transaction. */
final class AuditPortFeeRuleAudit implements FeeRuleAudit {
  private static final String ACTOR_TYPE = "ADMIN";
  private static final String SUBJECT_TYPE = "FEE_RULE";

  private final AuditPort auditPort;
  private final Clock clock;

  AuditPortFeeRuleAudit(AuditPort auditPort, Clock clock) {
    this.auditPort = Objects.requireNonNull(auditPort);
    this.clock = Objects.requireNonNull(clock);
  }

  @Override
  public void append(Change change) {
    boolean created = change.before() == null;
    auditPort.append(
        new AuditEvent(
            ACTOR_TYPE,
            Optional.ofNullable(change.actorAccountId()),
            created ? "FEE_RULE_CREATED" : "FEE_RULE_UPDATED",
            SUBJECT_TYPE,
            change.after().rule().id(),
            Optional.empty(),
            Optional.ofNullable(change.reason()),
            Optional.ofNullable(change.correlationId()),
            changes(change),
            clock.instant()));
  }

  private static Map<String, Object> changes(Change change) {
    if (change.before() == null) {
      return Map.of("after", state(change.after()));
    }
    return Map.of("before", state(change.before()), "after", state(change.after()));
  }

  private static Map<String, Object> state(FeeRuleAudit.State state) {
    FeeRule rule = state.rule();
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("ruleId", rule.id().toString());
    fields.put("enabled", rule.enabled());
    fields.put("effectiveFrom", rule.effectiveFrom().toString());
    if (rule.effectiveTo() != null) {
      fields.put("effectiveTo", rule.effectiveTo().toString());
    }
    if (state.serviceId() != null) {
      fields.put("serviceId", state.serviceId().toString());
    }
    if (state.billerId() != null) {
      fields.put("billerId", state.billerId().toString());
    }
    if (state.name() != null) {
      fields.put("name", state.name());
    }
    switch (rule.strategy()) {
      case FeeStrategy.Fixed fixed -> {
        fields.put("type", "FIXED");
        fields.put("amount", fixed.amount().toPlainString());
      }
      case FeeStrategy.Percentage percentage -> {
        fields.put("type", "PERCENTAGE");
        fields.put("rate", percentage.rate().toPlainString());
        fields.put("minFee", percentage.minimumFee().toPlainString());
      }
      case FeeStrategy.Tiered tiered -> {
        fields.put("type", "TIERED");
        fields.put("tiers", tiered.tiers().stream().map(AuditPortFeeRuleAudit::tier).toList());
      }
      case FeeStrategy.Promotion ignored -> {
        fields.put("type", "PROMOTION");
        fields.put("amount", "0.00");
      }
    }
    return fields;
  }

  private static Map<String, Object> tier(FeeStrategy.Tier tier) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("lowerBound", tier.lowerBound().toPlainString());
    if (tier.upperBound() != null) {
      fields.put("upperBound", tier.upperBound().toPlainString());
    }
    fields.put("fee", tier.fee().toPlainString());
    return fields;
  }
}
