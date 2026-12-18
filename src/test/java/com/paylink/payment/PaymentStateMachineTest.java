package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

import com.paylink.payment.api.PaymentState;
import com.paylink.payment.domain.PaymentStateMachine;
import com.paylink.payment.domain.PaymentStateMachine.IllegalPaymentTransitionException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PaymentStateMachineTest {

  private static final Map<PaymentState, Set<PaymentState>> ALLOWED =
      Map.of(
          PaymentState.INITIATED, Set.of(PaymentState.FUNDS_HELD, PaymentState.REJECTED),
          PaymentState.FUNDS_HELD, Set.of(PaymentState.SENT_TO_BILLER),
          PaymentState.SENT_TO_BILLER,
              Set.of(PaymentState.COMPLETED, PaymentState.FAILED, PaymentState.UNKNOWN),
          PaymentState.UNKNOWN, Set.of(PaymentState.COMPLETED, PaymentState.FAILED),
          PaymentState.FAILED, Set.of(PaymentState.REFUNDED),
          PaymentState.COMPLETED, Set.of(),
          PaymentState.REJECTED, Set.of(),
          PaymentState.REFUNDED, Set.of());

  @Test
  void allowsTheNineLegalTransitions() {
    List<String> failures = new ArrayList<>();
    int count = 0;
    for (PaymentState from : PaymentState.values()) {
      for (PaymentState to : ALLOWED.get(from)) {
        count++;
        PaymentState result = PaymentStateMachine.transition(from, to);
        if (result != to) {
          failures.add(from + " -> " + to + " returned " + result);
        }
      }
    }
    int allowedCount = count;
    assertAll(() -> assertThat(allowedCount).isEqualTo(9), () -> assertThat(failures).isEmpty());
  }

  @Test
  void rejectsEveryOtherTransitionPair() {
    List<String> unexpected = new ArrayList<>();
    int rejected = 0;
    for (PaymentState from : PaymentState.values()) {
      for (PaymentState to : PaymentState.values()) {
        if (ALLOWED.get(from).contains(to)) {
          continue;
        }
        try {
          PaymentStateMachine.transition(from, to);
          unexpected.add(from + " -> " + to + " was allowed");
        } catch (IllegalPaymentTransitionException expected) {
          rejected++;
        }
      }
    }
    int rejectedCount = rejected;
    assertAll(
        () -> assertThat(unexpected).isEmpty(), () -> assertThat(rejectedCount).isEqualTo(55));
  }

  @Test
  void finalStatesHaveNoOutgoingTransitions() {
    for (PaymentState terminal :
        List.of(PaymentState.COMPLETED, PaymentState.REJECTED, PaymentState.REFUNDED)) {
      for (PaymentState target : PaymentState.values()) {
        assertThatThrownBy(() -> PaymentStateMachine.transition(terminal, target))
            .as("%s -> %s", terminal, target)
            .isInstanceOf(IllegalPaymentTransitionException.class);
      }
    }
  }

  @Test
  void mapsEveryStateToItsStoredDatabaseName() {
    Map<PaymentState, String> storedNames =
        Map.of(
            PaymentState.INITIATED, "Initiated",
            PaymentState.FUNDS_HELD, "FundsHeld",
            PaymentState.SENT_TO_BILLER, "SentToBiller",
            PaymentState.COMPLETED, "Completed",
            PaymentState.FAILED, "Failed",
            PaymentState.UNKNOWN, "Unknown",
            PaymentState.REJECTED, "Rejected",
            PaymentState.REFUNDED, "Refunded");
    for (Map.Entry<PaymentState, String> entry : storedNames.entrySet()) {
      assertThat(PaymentStateMachine.storedName(entry.getKey())).isEqualTo(entry.getValue());
      assertThat(PaymentStateMachine.fromStored(entry.getValue())).isEqualTo(entry.getKey());
    }
  }
}
