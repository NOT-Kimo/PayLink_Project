package com.paylink.payment.api;

/** Payment life-cycle states from section 2.5 of the brief. */
public enum PaymentState {
  INITIATED,
  FUNDS_HELD,
  SENT_TO_BILLER,
  COMPLETED,
  FAILED,
  UNKNOWN,
  REJECTED,
  REFUNDED
}
