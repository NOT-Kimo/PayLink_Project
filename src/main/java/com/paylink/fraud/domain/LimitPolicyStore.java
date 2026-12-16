package com.paylink.fraud.domain;

import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for effective limit-policy revisions. */
public interface LimitPolicyStore {

  record State(UUID id, VerificationLevel level, LimitPolicy policy, Instant effectiveFrom) {}

  List<State> effectiveAt(Instant at);

  Optional<State> lockEffective(VerificationLevel level, Instant at);

  void replaceEffective(State before, State after);
}
