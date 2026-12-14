package com.paylink.fee.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Prices an EGP payment using the service rule and any biller promotion effective at pricedAt. */
public interface FeeQuotePort {
  FeeQuote quote(
      UUID serviceId,
      String billerCode,
      BigDecimal principal,
      boolean agentAssisted,
      Instant pricedAt);
}
