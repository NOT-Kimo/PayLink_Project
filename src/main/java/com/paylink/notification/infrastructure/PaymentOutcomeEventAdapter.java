package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.PaymentOutcome;
import com.paylink.notification.domain.PaymentOutcomeEvent;
import com.paylink.notification.domain.PaymentOutcomeNotifier;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Stage A after-commit adapter from the payment module's outcome event to notification intake. */
final class PaymentOutcomeEventAdapter {
  private static final Logger log = LoggerFactory.getLogger(PaymentOutcomeEventAdapter.class);

  private final PaymentOutcomeNotifier notifier;

  PaymentOutcomeEventAdapter(PaymentOutcomeNotifier notifier) {
    this.notifier = Objects.requireNonNull(notifier, "A payment outcome notifier is required");
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onPaymentOutcome(com.paylink.payment.api.PaymentOutcomeEvent event) {
    try {
      notifier.notify(
          new PaymentOutcomeEvent(
              event.eventId(),
              event.occurredAt(),
              event.correlationId(),
              event.paymentReference(),
              event.recipientAccountId(),
              event.billerCode(),
              event.billAmount(),
              PaymentOutcome.valueOf(event.outcome().name()),
              event.reasonCode(),
              event.message()));
    } catch (RuntimeException exception) {
      // The payment transaction is already committed; a receipt failure must not surface to it.
      log.error(
          "Notification intake failed for payment outcome event {}", event.eventId(), exception);
    }
  }
}
