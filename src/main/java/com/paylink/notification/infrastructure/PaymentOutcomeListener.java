package com.paylink.notification.infrastructure;

import com.paylink.notification.domain.PaymentOutcomeEvent;
import com.paylink.notification.domain.PaymentOutcomeNotifier;

final class PaymentOutcomeListener {

  PaymentOutcomeListener(PaymentOutcomeNotifier notifier) {}

  public void onPaymentOutcome(PaymentOutcomeEvent event) {
    throw new UnsupportedOperationException("Payment outcome intake not implemented");
  }
}
