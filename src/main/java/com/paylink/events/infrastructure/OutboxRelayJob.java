package com.paylink.events.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Scheduled poll for the V12 transactional outbox relay. */
final class OutboxRelayJob {

  private static final Logger log = LoggerFactory.getLogger(OutboxRelayJob.class);

  private final OutboxRelay relay;

  OutboxRelayJob(OutboxRelay relay) {
    this.relay = relay;
  }

  @Scheduled(
      fixedDelayString = "${paylink.events.relay.poll-interval:2s}",
      initialDelayString = "${paylink.events.relay.poll-interval:2s}")
  public void poll() {
    try {
      int published = relay.runOnce();
      if (published > 0) {
        log.info("Published {} outbox event(s)", published);
      }
    } catch (RuntimeException exception) {
      log.error("Outbox relay poll failed", exception);
    }
  }
}
