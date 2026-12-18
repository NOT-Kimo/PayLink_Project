package com.paylink.events.infrastructure;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Relay polling, retry and publisher-confirm settings for the V12 outbox. */
@ConfigurationProperties(prefix = "paylink.events.relay")
public record OutboxProperties(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("2s") Duration pollInterval,
    @DefaultValue("1s") Duration retryDelay,
    @DefaultValue("30s") Duration claimLease,
    @DefaultValue("20") int batchSize,
    @DefaultValue("5s") Duration confirmTimeout) {

  public OutboxProperties {
    Objects.requireNonNull(pollInterval, "paylink.events.relay.poll-interval is required");
    if (pollInterval.isZero() || pollInterval.isNegative()) {
      throw new IllegalArgumentException("paylink.events.relay.poll-interval must be positive");
    }
    Objects.requireNonNull(retryDelay, "paylink.events.relay.retry-delay is required");
    if (retryDelay.isNegative()) {
      throw new IllegalArgumentException("paylink.events.relay.retry-delay cannot be negative");
    }
    Objects.requireNonNull(claimLease, "paylink.events.relay.claim-lease is required");
    if (claimLease.isZero() || claimLease.isNegative()) {
      throw new IllegalArgumentException("paylink.events.relay.claim-lease must be positive");
    }
    if (batchSize <= 0) {
      throw new IllegalArgumentException("paylink.events.relay.batch-size must be positive");
    }
    Objects.requireNonNull(confirmTimeout, "paylink.events.relay.confirm-timeout is required");
    if (confirmTimeout.isZero() || confirmTimeout.isNegative()) {
      throw new IllegalArgumentException("paylink.events.relay.confirm-timeout must be positive");
    }
  }
}
