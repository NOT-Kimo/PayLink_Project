package com.paylink.payment.domain;

import java.util.UUID;

/** Temporary red-step stub: real dispatch behaviour is added in the green step. */
public class PaymentDispatchService {

  public void dispatch(UUID paymentId) {}

  public int resumePending() {
    return 0;
  }
}
