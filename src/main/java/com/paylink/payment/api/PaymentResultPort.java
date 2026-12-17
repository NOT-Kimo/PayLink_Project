package com.paylink.payment.api;

import java.util.Optional;

/** Applies a final biller outcome to a payment through the Payment module. */
public interface PaymentResultPort {
  ResolutionResult resolve(
      String billerCode,
      String paymentReference,
      FinalOutcome outcome,
      ResolutionSource source,
      String sourceKey,
      Optional<FailureReason> failure);
}
