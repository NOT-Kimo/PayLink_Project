package com.paylink.payment.infrastructure;

import com.paylink.payment.domain.PaymentUnknownRetryService;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Scheduled poll for payment deadlines and Unknown status-query retries. */
final class PaymentUnknownRetryJob {

  private static final Logger log = LoggerFactory.getLogger(PaymentUnknownRetryJob.class);

  private final PaymentUnknownRetryService retries;

  PaymentUnknownRetryJob(PaymentUnknownRetryService retries) {
    this.retries = Objects.requireNonNull(retries, "retries");
  }

  @Scheduled(
      fixedDelayString = "${paylink.payments.retry-poll-interval:30s}",
      initialDelayString = "${paylink.payments.retry-poll-interval:30s}")
  public void poll() {
    try {
      int processed = retries.runOnce();
      if (processed > 0) {
        log.info("Processed {} payment timeout/retry step(s)", processed);
      }
    } catch (RuntimeException exception) {
      log.error("Payment timeout/retry poll failed", exception);
    }
  }
}
