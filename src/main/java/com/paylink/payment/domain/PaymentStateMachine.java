package com.paylink.payment.domain;

import com.paylink.payment.api.PaymentState;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Legal payment state transitions from section 2.5 of the brief. */
public final class PaymentStateMachine {

  private static final Map<PaymentState, Set<PaymentState>> ALLOWED = allowedTransitions();

  private PaymentStateMachine() {}

  public static PaymentState transition(PaymentState from, PaymentState to) {
    Objects.requireNonNull(from, "from");
    Objects.requireNonNull(to, "to");
    if (!ALLOWED.get(from).contains(to)) {
      throw new IllegalPaymentTransitionException(from, to);
    }
    return to;
  }

  public static String storedName(PaymentState state) {
    Objects.requireNonNull(state, "state");
    return switch (state) {
      case INITIATED -> "Initiated";
      case FUNDS_HELD -> "FundsHeld";
      case SENT_TO_BILLER -> "SentToBiller";
      case COMPLETED -> "Completed";
      case FAILED -> "Failed";
      case UNKNOWN -> "Unknown";
      case REJECTED -> "Rejected";
      case REFUNDED -> "Refunded";
    };
  }

  public static PaymentState fromStored(String stored) {
    Objects.requireNonNull(stored, "stored");
    return switch (stored) {
      case "Initiated" -> PaymentState.INITIATED;
      case "FundsHeld" -> PaymentState.FUNDS_HELD;
      case "SentToBiller" -> PaymentState.SENT_TO_BILLER;
      case "Completed" -> PaymentState.COMPLETED;
      case "Failed" -> PaymentState.FAILED;
      case "Unknown" -> PaymentState.UNKNOWN;
      case "Rejected" -> PaymentState.REJECTED;
      case "Refunded" -> PaymentState.REFUNDED;
      default -> throw new IllegalArgumentException("Unknown stored payment state: " + stored);
    };
  }

  private static Map<PaymentState, Set<PaymentState>> allowedTransitions() {
    Map<PaymentState, Set<PaymentState>> allowed = new EnumMap<>(PaymentState.class);
    for (PaymentState state : PaymentState.values()) {
      allowed.put(state, EnumSet.noneOf(PaymentState.class));
    }
    allowed
        .get(PaymentState.INITIATED)
        .addAll(EnumSet.of(PaymentState.FUNDS_HELD, PaymentState.REJECTED));
    allowed.get(PaymentState.FUNDS_HELD).add(PaymentState.SENT_TO_BILLER);
    allowed
        .get(PaymentState.SENT_TO_BILLER)
        .addAll(EnumSet.of(PaymentState.COMPLETED, PaymentState.FAILED, PaymentState.UNKNOWN));
    allowed
        .get(PaymentState.UNKNOWN)
        .addAll(EnumSet.of(PaymentState.COMPLETED, PaymentState.FAILED));
    allowed.get(PaymentState.FAILED).add(PaymentState.REFUNDED);
    return allowed;
  }

  public static class IllegalPaymentTransitionException extends RuntimeException {
    public IllegalPaymentTransitionException(PaymentState from, PaymentState to) {
      super("Illegal payment transition from " + from + " to " + to);
    }
  }
}
