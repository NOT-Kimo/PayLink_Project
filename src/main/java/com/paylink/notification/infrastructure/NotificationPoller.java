package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.NotificationScheduler;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Polls the persisted store for pending and due retry rows. */
public final class NotificationPoller {

  private static final Logger log = LoggerFactory.getLogger(NotificationPoller.class);

  private final NotificationScheduler scheduler;
  private final Clock clock;

  NotificationPoller(NotificationScheduler scheduler, Clock clock) {
    this.scheduler = scheduler;
    this.clock = clock;
  }

  @Scheduled(
      fixedDelayString = "${paylink.notifications.poll-interval:30s}",
      initialDelayString = "${paylink.notifications.poll-interval:30s}")
  public void deliverDue() {
    try {
      scheduler.deliverDue(clock.instant());
    } catch (RuntimeException exception) {
      log.error("Notification poll failed", exception);
    }
  }
}
