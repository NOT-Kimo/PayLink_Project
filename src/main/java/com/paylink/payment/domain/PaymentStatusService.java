package com.paylink.payment.domain;

import com.paylink.payment.api.PaymentStatusResponse;
import com.paylink.payment.domain.PaymentStore.StoredPayment;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

/** Reads one payment's current status for its customer or the account that initiated it. */
public class PaymentStatusService {

  private static final String CURRENCY = "EGP";

  private final PaymentStore payments;

  public PaymentStatusService(PaymentStore payments) {
    this.payments = Objects.requireNonNull(payments);
  }

  @Transactional(readOnly = true)
  public PaymentStatusResponse read(UUID callerAccountId, String reference) {
    Objects.requireNonNull(callerAccountId, "callerAccountId");
    if (reference == null || reference.isBlank()) {
      throw new PaymentNotFoundException();
    }
    StoredPayment payment =
        payments.findByReference(reference).orElseThrow(PaymentNotFoundException::new);
    if (!payment.customerAccountId().equals(callerAccountId)
        && !payment.initiatedByAccountId().equals(callerAccountId)) {
      throw new PaymentAccessDeniedException();
    }
    return new PaymentStatusResponse(
        payment.reference(),
        PaymentStateMachine.storedName(payment.status()),
        payment.billAmount().toPlainString(),
        payment.feeAmount().toPlainString(),
        payment.totalAmount().toPlainString(),
        CURRENCY,
        payment.failureCode(),
        payment.failureReason());
  }

  public static class PaymentNotFoundException extends RuntimeException {
    public PaymentNotFoundException() {
      super("Payment not found");
    }
  }

  public static class PaymentAccessDeniedException extends RuntimeException {
    public PaymentAccessDeniedException() {
      super("Not authorized to view this payment");
    }
  }
}
