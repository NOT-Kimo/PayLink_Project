package com.paylink.reconciliation.domain;

/** A settlement file failed validation and is not authoritative. */
public final class SettlementValidationException extends RuntimeException {

  private final String code;

  public SettlementValidationException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
