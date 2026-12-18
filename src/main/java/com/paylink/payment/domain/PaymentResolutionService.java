package com.paylink.payment.domain;

import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.util.Optional;

/** Temporary red-step stub: real result resolution is added in the green step. */
public class PaymentResolutionService implements PaymentResultPort {

  @Override
  public ResolutionResult resolve(
      String billerCode,
      String paymentReference,
      FinalOutcome outcome,
      ResolutionSource source,
      String sourceKey,
      Optional<FailureReason> failure) {
    return ResolutionResult.NOT_FOUND;
  }
}
