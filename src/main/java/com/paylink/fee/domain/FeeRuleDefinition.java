package com.paylink.fee.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Editable rule fields. Money is represented as decimal strings at the API boundary. */
public record FeeRuleDefinition(
    Type type,
    UUID serviceId,
    UUID billerId,
    String name,
    String amount,
    String rate,
    String minFee,
    List<Tier> tiers,
    Instant effectiveFrom,
    Instant effectiveTo,
    Boolean enabled) {
  public enum Type {
    FIXED,
    PERCENTAGE,
    TIERED,
    PROMOTION
  }

  public record Tier(String lowerBound, String upperBound, String fee) {
    FeeStrategy.Tier toTier() {
      return new FeeStrategy.Tier(
          money(lowerBound), upperBound == null ? null : money(upperBound), money(fee));
    }
  }

  public FeeRuleAudit.State toState(UUID id) {
    require(
        type != null && effectiveFrom != null && enabled != null,
        "type, effectiveFrom and enabled are required");
    boolean promo = type == Type.PROMOTION;
    boolean serviceScoped = serviceId != null && billerId == null;
    boolean billerScoped = billerId != null && serviceId == null;
    require(
        promo ? billerScoped : serviceScoped,
        "Ordinary rules require only serviceId; promotions require only billerId");
    String label = name == null ? null : name.strip();
    require(label == null || label.length() <= 120, "Rule name exceeds 120 characters");
    require(!promo || (label != null && !label.isEmpty()), "A promotion requires a name");
    require(
        type == Type.PERCENTAGE || (rate == null && minFee == null),
        "rate and minFee apply only to percentage rules");
    require(type == Type.TIERED || tiers == null, "tiers apply only to tiered rules");
    require(
        type == Type.FIXED || promo || amount == null,
        "amount applies only to fixed rules and promotions");
    FeeStrategy strategy =
        switch (type) {
          case FIXED -> new FeeStrategy.Fixed(money(amount));
          case PERCENTAGE ->
              new FeeStrategy.Percentage(
                  decimal(rate, 9, 6, RoundingMode.UNNECESSARY),
                  money(minFee == null ? "0" : minFee));
          case TIERED -> {
            require(
                tiers != null && tiers.stream().noneMatch(Objects::isNull),
                "A tiered rule requires tiers");
            yield new FeeStrategy.Tiered(tiers.stream().map(Tier::toTier).toList());
          }
          case PROMOTION -> {
            require(
                amount == null || new BigDecimal(amount).signum() == 0,
                "A promotion must have a zero fee");
            yield new FeeStrategy.Promotion();
          }
        };
    FeeRule rule =
        new FeeRule(
            id,
            strategy,
            enabled,
            effectiveFrom.truncatedTo(ChronoUnit.MICROS),
            effectiveTo == null ? null : effectiveTo.truncatedTo(ChronoUnit.MICROS));
    return new FeeRuleAudit.State(rule, serviceId, billerId, label);
  }

  public static FeeRuleDefinition from(FeeRuleAudit.State state) {
    FeeRule rule = state.rule();
    String amount = null, rate = null, minFee = null;
    List<Tier> tiers = null;
    Type type;
    switch (rule.strategy()) {
      case FeeStrategy.Fixed fixed -> {
        type = Type.FIXED;
        amount = fixed.amount().toPlainString();
      }
      case FeeStrategy.Percentage percentage -> {
        type = Type.PERCENTAGE;
        rate = percentage.rate().toPlainString();
        minFee = percentage.minimumFee().toPlainString();
      }
      case FeeStrategy.Tiered tiered -> {
        type = Type.TIERED;
        tiers =
            tiered.tiers().stream()
                .map(
                    t ->
                        new Tier(
                            t.lowerBound().toPlainString(),
                            t.upperBound() == null ? null : t.upperBound().toPlainString(),
                            t.fee().toPlainString()))
                .toList();
      }
      case FeeStrategy.Promotion ignored -> {
        type = Type.PROMOTION;
        amount = "0.00";
      }
    }
    return new FeeRuleDefinition(
        type,
        state.serviceId(),
        state.billerId(),
        state.name(),
        amount,
        rate,
        minFee,
        tiers,
        rule.effectiveFrom(),
        rule.effectiveTo(),
        rule.enabled());
  }

  private static BigDecimal money(String value) {
    return decimal(value, 19, 2, RoundingMode.HALF_UP);
  }

  private static BigDecimal decimal(String value, int precision, int scale, RoundingMode rounding) {
    require(value != null, "A required decimal value is missing");
    try {
      BigDecimal number = new BigDecimal(value);
      long integerDigits = (long) number.precision() - number.scale();
      require(
          number.signum() >= 0 && integerDigits <= precision - scale,
          "Decimal value is outside the supported range");
      if (number.signum() == 0 || (rounding == RoundingMode.HALF_UP && integerDigits < -scale)) {
        return BigDecimal.ZERO.setScale(scale);
      }
      require(
          integerDigits >= -scale || rounding != RoundingMode.UNNECESSARY,
          "Invalid decimal precision");
      BigDecimal result = number.setScale(scale, rounding);
      require(result.precision() <= precision, "Decimal value is outside the supported range");
      return result;
    } catch (NumberFormatException | ArithmeticException ex) {
      throw new IllegalArgumentException("Invalid decimal value or precision", ex);
    }
  }

  private static void require(boolean valid, String message) {
    if (!valid) {
      throw new IllegalArgumentException(message);
    }
  }
}
