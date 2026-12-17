package com.paylink.wallet.api;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Snapshotted agent commission to post when a payment is captured. */
public record AgentCommission(UUID agentAccountId, BigDecimal amount) {

  public AgentCommission {
    Objects.requireNonNull(agentAccountId);
    Objects.requireNonNull(amount);
  }
}
