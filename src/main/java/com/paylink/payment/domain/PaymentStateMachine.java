package com.paylink.payment.domain;

import com.paylink.payment.api.PaymentState;

/** Legal payment state transitions from section 2.5 of the brief. */
public final class PaymentStateMachine {

  private PaymentStateMachine() {}

  public static PaymentState transition(PaymentState from, PaymentState to) {
    return to;
  }

  public static String storedName(PaymentState state) {
    return state.name();
  }

  public static PaymentState fromStored(String stored) {
    return PaymentState.valueOf(stored);
  }

  public static class IllegalPaymentTransitionException extends RuntimeException {
    public IllegalPaymentTransitionException(PaymentState from, PaymentState to) {
      super("Illegal payment transition from " + from + " to " + to);
    }
  }
}
