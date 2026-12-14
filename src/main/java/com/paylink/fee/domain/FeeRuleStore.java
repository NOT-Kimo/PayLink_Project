package com.paylink.fee.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FeeRuleStore extends FeeRuleSource {
  List<FeeRuleAudit.State> effectiveAt(Instant instant);

  Optional<FeeRuleAudit.State> lock(UUID ruleId);

  void insert(FeeRuleAudit.State state);

  void replace(FeeRuleAudit.State state);
}
