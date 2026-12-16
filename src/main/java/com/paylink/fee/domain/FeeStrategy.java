package com.paylink.fee.domain;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The configured price for a bill principal, before rounding to EGP cents. */
public sealed interface FeeStrategy {
  BigDecimal feeFor(BigDecimal principal);

  record Fixed(BigDecimal amount) implements FeeStrategy {
    public Fixed {
      requireNonNegative(amount, "Fixed fee");
    }

    @Override
    public BigDecimal feeFor(BigDecimal principal) {
      return amount;
    }
  }

  record Percentage(BigDecimal rate, BigDecimal minimumFee) implements FeeStrategy {
    public Percentage {
      requireNonNegative(rate, "Percentage rate");
      requireNonNegative(minimumFee, "Minimum fee");
    }

    @Override
    public BigDecimal feeFor(BigDecimal principal) {
      return principal.multiply(rate).max(minimumFee);
    }
  }

  /** Each tier covers (lowerBound, upperBound]; a null upperBound means no upper limit. */
  record Tier(BigDecimal lowerBound, @Nullable BigDecimal upperBound, BigDecimal fee) {
    public Tier {
      requireNonNegative(lowerBound, "Tier lower bound");
      requireNonNegative(fee, "Tier fee");
      if (upperBound != null && upperBound.compareTo(lowerBound) <= 0) {
        throw new IllegalArgumentException("Tier upper bound must exceed its lower bound");
      }
    }

    boolean covers(BigDecimal principal) {
      return principal.compareTo(lowerBound) > 0
          && (upperBound == null || principal.compareTo(upperBound) <= 0);
    }
  }

  record Tiered(List<Tier> tiers) implements FeeStrategy {
    public Tiered {
      if (tiers.isEmpty()) {
        throw new IllegalArgumentException("A tiered fee requires at least one tier");
      }
      tiers = tiers.stream().sorted(Comparator.comparing(Tier::lowerBound)).toList();
      for (int i = 1; i < tiers.size(); i++) {
        BigDecimal previousEnd = tiers.get(i - 1).upperBound();
        if (previousEnd == null || previousEnd.compareTo(tiers.get(i).lowerBound()) != 0) {
          throw new IllegalArgumentException("Fee tiers must be contiguous and must not overlap");
        }
      }
    }

    @Override
    public BigDecimal feeFor(BigDecimal principal) {
      return tiers.stream()
          .filter(tier -> tier.covers(principal))
          .findFirst()
          .orElseThrow(() -> new IllegalArgumentException("No fee tier covers this principal"))
          .fee();
    }
  }

  record Promotion() implements FeeStrategy {
    @Override
    public BigDecimal feeFor(BigDecimal principal) {
      return BigDecimal.ZERO;
    }
  }

  private static void requireNonNegative(BigDecimal value, String field) {
    if (value.signum() < 0) {
      throw new IllegalArgumentException(field + " cannot be negative");
    }
  }
}
