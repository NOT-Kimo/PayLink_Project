package com.paylink.payment.infrastructure;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "paylink.payments")
public record PaymentProperties(
    @DefaultValue("5m") Duration quoteValidity, @DefaultValue("10s") Duration dispatchDeadline) {

  public PaymentProperties {
    Objects.requireNonNull(quoteValidity, "paylink.payments.quote-validity is required");
    if (quoteValidity.isZero() || quoteValidity.isNegative()) {
      throw new IllegalArgumentException("paylink.payments.quote-validity must be positive");
    }
    Objects.requireNonNull(dispatchDeadline, "paylink.payments.dispatch-deadline is required");
    if (dispatchDeadline.isZero() || dispatchDeadline.isNegative()) {
      throw new IllegalArgumentException("paylink.payments.dispatch-deadline must be positive");
    }
  }
}
