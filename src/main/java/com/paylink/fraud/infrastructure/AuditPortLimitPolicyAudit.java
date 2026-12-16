package com.paylink.fraud.infrastructure;

import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.LimitPolicyAudit;
import com.paylink.fraud.domain.LimitPolicyStore.State;
import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Persists limit-policy changes through the shared wallet audit port in the caller's transaction.
 */
final class AuditPortLimitPolicyAudit implements LimitPolicyAudit {

  private static final String ACTOR_TYPE = "ADMIN";
  private static final String SUBJECT_TYPE = "LIMIT_POLICY";
  private static final String ACTION = "LIMIT_POLICY_UPDATED";

  private final AuditPort auditPort;
  private final Clock clock;

  AuditPortLimitPolicyAudit(AuditPort auditPort, Clock clock) {
    this.auditPort = Objects.requireNonNull(auditPort);
    this.clock = Objects.requireNonNull(clock);
  }

  @Override
  public void append(Change change) {
    auditPort.append(
        new AuditEvent(
            ACTOR_TYPE,
            Optional.ofNullable(change.actorAccountId()),
            ACTION,
            SUBJECT_TYPE,
            change.after().id(),
            Optional.empty(),
            Optional.ofNullable(change.reason()),
            Optional.ofNullable(change.correlationId()),
            Map.of("before", state(change.before()), "after", state(change.after())),
            clock.instant()));
  }

  private static Map<String, Object> state(State state) {
    LimitPolicy policy = state.policy();
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("verificationLevel", state.level().name());
    fields.put("policyId", state.id().toString());
    fields.put("minAmount", policy.singleMinimum().toPlainString());
    fields.put("maxAmount", policy.singleMaximum().toPlainString());
    fields.put("dailyLimit", policy.dailyLimit().toPlainString());
    fields.put("velocityMaxAttempts", policy.velocityMaxAttempts());
    fields.put("velocityWindowSeconds", policy.velocityWindow().toSeconds());
    fields.put("velocityBlockSeconds", policy.velocityBlockDuration().toSeconds());
    fields.put("effectiveFrom", state.effectiveFrom().toString());
    return fields;
  }
}
