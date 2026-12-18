package com.paylink.payment.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Supplies prior payment usage for a customer to the fraud checks during payment admission. */
public interface PaymentUsagePort {

  UsageSnapshot usageFor(
      UUID customerId, LocalDate cairoDay, Instant windowStart, Instant windowEnd);

  record UsageSnapshot(BigDecimal usedBillPrincipal, int recentDistinctAttempts) {}
}
