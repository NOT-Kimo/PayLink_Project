package com.paylink.payment.infrastructure;

import com.paylink.payment.domain.PaymentAdmittedEvent;
import com.paylink.payment.domain.PaymentDispatchService;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Starts biller dispatch only after the admission transaction commits. */
final class PaymentAdmittedListener {

  private static final Logger log = LoggerFactory.getLogger(PaymentAdmittedListener.class);

  private final PaymentDispatchService dispatch;

  PaymentAdmittedListener(PaymentDispatchService dispatch) {
    this.dispatch = Objects.requireNonNull(dispatch, "dispatch");
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void onPaymentAdmitted(PaymentAdmittedEvent event) {
    try {
      dispatch.dispatch(event.paymentId());
    } catch (RuntimeException exception) {
      log.error(
          "Dispatch failed after commit for payment {}; resume will retry",
          event.paymentId(),
          exception);
    }
  }
}
