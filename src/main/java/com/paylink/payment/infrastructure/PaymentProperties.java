package com.paylink.payment.infrastructure;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "paylink.payments")
public record PaymentProperties(
    @DefaultValue("5m") Duration quoteValidity,
    @DefaultValue("10s") Duration dispatchDeadline,
    @DefaultValue("1m,5m,15m") List<Duration> unknownRetryOffsets) {

  public PaymentProperties {
    Objects.requireNonNull(quoteValidity, "paylink.payments.quote-validity is required");
    if (quoteValidity.isZero() || quoteValidity.isNegative()) {
      throw new IllegalArgumentException("paylink.payments.quote-validity must be positive");
    }
    Objects.requireNonNull(dispatchDeadline, "paylink.payments.dispatch-deadline is required");
    if (dispatchDeadline.isZero() || dispatchDeadline.isNegative()) {
      throw new IllegalArgumentException("paylink.payments.dispatch-deadline must be positive");
    }
    if (unknownRetryOffsets == null || unknownRetryOffsets.isEmpty()) {
      throw new IllegalArgumentException("paylink.payments.unknown-retry-offsets is required");
    }
    List<Duration> copy = new ArrayList<>(unknownRetryOffsets.size());
    Duration previous = Duration.ZERO;
    for (Duration offset : unknownRetryOffsets) {
      if (offset == null || offset.isZero() || offset.isNegative()) {
        throw new IllegalArgumentException(
            "paylink.payments.unknown-retry-offsets must be positive");
      }
      if (offset.compareTo(previous) <= 0) {
        throw new IllegalArgumentException(
            "paylink.payments.unknown-retry-offsets must be strictly ascending");
      }
      copy.add(offset);
      previous = offset;
    }
    unknownRetryOffsets = List.copyOf(copy);
  }
}
