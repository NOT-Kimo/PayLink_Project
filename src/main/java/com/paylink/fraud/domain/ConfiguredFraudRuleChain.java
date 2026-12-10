package com.paylink.fraud.domain;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Checks a single bill against both the customer's policy and the service's catalog bounds. */
@Service
final class ConfiguredFraudRuleChain implements FraudRuleChain {
  private final Optional<PolicyLookup> policies;

  ConfiguredFraudRuleChain(Optional<PolicyLookup> policies) {
    this.policies = policies;
  }

  @Override
  public Decision check(Customer customer, Bill bill, Usage usage) {
    VerificationLevel level = customer.verificationLevel();
    LimitPolicy policy =
        policies
            .flatMap(lookup -> lookup.forLevel(level))
            .orElseThrow(() -> new IllegalStateException("No payment limit policy for " + level));

    BigDecimal minimum = policy.singleMinimum().max(bill.catalogMinimum());
    BigDecimal maximum = policy.singleMaximum().min(bill.catalogMaximum());
    if (bill.principal().compareTo(minimum) < 0) {
      return new Decision(Outcome.BELOW_SINGLE_MINIMUM, Optional.of(minimum));
    }
    if (bill.principal().compareTo(maximum) > 0) {
      return new Decision(Outcome.ABOVE_SINGLE_MAXIMUM, Optional.of(maximum));
    }
    return new Decision(Outcome.ALLOWED, Optional.empty());
  }
}
