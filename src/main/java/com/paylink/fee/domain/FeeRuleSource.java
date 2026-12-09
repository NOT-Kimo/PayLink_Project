package com.paylink.fee.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read the service's ordinary rules and the biller's promotions in one configuration snapshot. */
@FunctionalInterface
public interface FeeRuleSource {
  List<FeeRule> findCandidates(UUID serviceId, String billerCode, Instant pricedAt);
}
