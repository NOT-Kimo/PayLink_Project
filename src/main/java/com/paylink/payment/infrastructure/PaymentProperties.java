package com.paylink.payment.infrastructure;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "paylink.payments")
public record PaymentProperties(@DefaultValue("5m") Duration quoteValidity) {

  public PaymentProperties {
    Objects.requireNonNull(quoteValidity, "paylink.payments.quote-validity is required");
    if (quoteValidity.isZero() || quoteValidity.isNegative()) {
      throw new IllegalArgumentException("paylink.payments.quote-validity must be positive");
    }
  }
}
