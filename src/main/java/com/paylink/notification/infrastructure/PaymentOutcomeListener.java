package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.PaymentOutcomeEvent;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Stage A in-app intake for a committed payment outcome. A broker consumer can replace this
 * listener later and call the same notifier handler.
 */
final class PaymentOutcomeListener {
  private static final Logger log = LoggerFactory.getLogger(PaymentOutcomeListener.class);

  private final PaymentOutcomeNotifier notifier;

  PaymentOutcomeListener(PaymentOutcomeNotifier notifier) {
    this.notifier = Objects.requireNonNull(notifier, "A payment outcome notifier is required");
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onPaymentOutcome(PaymentOutcomeEvent event) {
    try {
      notifier.notify(event);
    } catch (RuntimeException exception) {
      // The payment transaction is already committed; a receipt failure must not surface to it.
      log.error("Notification intake failed for event {}", event.eventId(), exception);
    }
  }
}
