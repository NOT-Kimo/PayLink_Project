package com.paylink.payment.api;

/** Result of asking Payments to apply a final outcome. */
public enum ResolutionResult {
  APPLIED,
  DUPLICATE,
  CONFLICT,
  NOT_FOUND
}
