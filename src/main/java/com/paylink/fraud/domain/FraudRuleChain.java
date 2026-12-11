package com.paylink.fraud.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/** Internal rule check before payment admission, using the bill principal in EGP. */
public interface FraudRuleChain {
  Decision check(Customer customer, Bill bill, Usage usage);

  enum VerificationLevel {
    BASIC,
    VERIFIED
  }

  record Customer(
      UUID id, VerificationLevel verificationLevel, boolean active, boolean restricted) {}

  record Bill(BigDecimal principal, BigDecimal catalogMinimum, BigDecimal catalogMaximum) {}

  /** Prior principal from active holds and completed payments on their original Cairo day. */
  record Usage(LocalDate cairoDay, BigDecimal usedBillPrincipal, int recentDistinctAttempts) {}

  interface PolicyLookup {
    Optional<LimitPolicy> forLevel(VerificationLevel level);
  }

  record LimitPolicy(BigDecimal singleMinimum, BigDecimal singleMaximum, BigDecimal dailyLimit) {}

  enum Outcome {
    ALLOWED,
    BELOW_SINGLE_MINIMUM,
    ABOVE_SINGLE_MAXIMUM,
    DAILY_LIMIT_EXCEEDED
  }

  record Decision(Outcome outcome, Optional<BigDecimal> violatedLimit) {}
}
