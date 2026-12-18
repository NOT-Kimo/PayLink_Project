package com.paylink.events.infrastructure;

import com.paylink.events.infrastructure.JdbcOutboxAdapter.OutboxMessage;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Claims ready outbox rows and publishes them with confirms, retrying failures later. */
final class OutboxRelay {

  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

  private final JdbcOutboxAdapter outbox;
  private final RabbitOutboxPublisher publisher;
  private final OutboxProperties properties;
  private final Clock clock;

  OutboxRelay(
      JdbcOutboxAdapter outbox,
      RabbitOutboxPublisher publisher,
      OutboxProperties properties,
      Clock clock) {
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.publisher = Objects.requireNonNull(publisher, "publisher");
    this.properties = Objects.requireNonNull(properties, "properties");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  int runOnce() {
    Instant now = clock.instant();
    List<OutboxMessage> claimed =
        outbox.claimReady(now, now.plus(properties.claimLease()), properties.batchSize());
    int published = 0;
    for (OutboxMessage message : claimed) {
      try {
        publisher.publish(message);
        outbox.markPublished(message.id(), clock.instant());
        published++;
      } catch (RuntimeException failure) {
        Instant retryAt = clock.instant().plus(properties.retryDelay());
        outbox.markFailed(message.id(), retryAt);
        log.warn(
            "Outbox publish failed for event {} (attempt {}); retrying at {}",
            message.id(),
            message.attemptCount(),
            retryAt,
            failure);
      }
    }
    return published;
  }
}
