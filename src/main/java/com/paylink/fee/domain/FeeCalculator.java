package com.paylink.fee.domain;

import com.paylink.fee.api.FeeQuote;
import com.paylink.fee.api.FeeQuotePort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public final class FeeCalculator implements FeeQuotePort {
  private final FeeRuleSource rules;
  private final BigDecimal commissionRate;

  public FeeCalculator(FeeRuleSource rules, BigDecimal commissionRate) {
    this.rules = Objects.requireNonNull(rules);
    if (commissionRate.signum() < 0) {
      throw new IllegalArgumentException("Agent commission rate cannot be negative");
    }
    this.commissionRate = commissionRate;
  }

  @Override
  public FeeQuote quote(
      UUID serviceId,
      String billerCode,
      BigDecimal principal,
      boolean agentAssisted,
      Instant pricedAt) {
    Objects.requireNonNull(serviceId);
    Objects.requireNonNull(pricedAt);
    if (billerCode == null || billerCode.isBlank()) {
      throw new IllegalArgumentException("A biller code is required for pricing");
    }
    BigDecimal bill = money(principal);
    if (bill.signum() <= 0) {
      throw new IllegalArgumentException("Bill principal must be positive");
    }

    FeeRule ordinary = null;
    FeeRule promotion = null;
    for (FeeRule rule : rules.findCandidates(serviceId, billerCode, pricedAt)) {
      if (!rule.isEffectiveAt(pricedAt)) {
        continue;
      }
      if (rule.strategy() instanceof FeeStrategy.Promotion) {
        promotion = selectUnique(promotion, rule);
      } else {
        ordinary = selectUnique(ordinary, rule);
      }
    }
    if (ordinary == null) {
      throw new IllegalStateException("No effective fee rule for service " + serviceId);
    }

    FeeRule applied = promotion == null ? ordinary : promotion;
    BigDecimal fee = money(applied.strategy().feeFor(bill));
    Optional<FeeQuote.CommissionEstimate> commission =
        agentAssisted
            ? Optional.of(
                new FeeQuote.CommissionEstimate(
                    commissionRate, money(fee.multiply(commissionRate))))
            : Optional.empty();
    return new FeeQuote(
        fee,
        bill.add(fee),
        ordinary.id(),
        Optional.ofNullable(promotion).map(FeeRule::id),
        commission);
  }

  private static FeeRule selectUnique(@Nullable FeeRule previous, FeeRule candidate) {
    if (previous != null) {
      throw new IllegalStateException(
          "Overlapping effective fee rules: " + previous.id() + " and " + candidate.id());
    }
    return candidate;
  }

  private static BigDecimal money(BigDecimal amount) {
    return amount.setScale(2, RoundingMode.HALF_UP);
  }
}
