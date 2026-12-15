package com.paylink.fee.api;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/** Pricing snapshot for Payments. The ordinary feeRuleId is retained even during a promotion. */
public record FeeQuote(
    BigDecimal fee,
    BigDecimal total,
    UUID feeRuleId,
    Optional<UUID> promotionRuleId,
    Optional<CommissionEstimate> agentCommission) {

  /**
   * Present for agent-assisted payments, including a zero amount when a promotion waives the fee.
   */
  public record CommissionEstimate(BigDecimal rate, BigDecimal amount) {}
}
