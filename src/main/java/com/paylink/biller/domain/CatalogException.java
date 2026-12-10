package com.paylink.biller.domain;

public final class CatalogException extends RuntimeException {
  public enum Code {
    NOT_FOUND,
    UNAUTHENTICATED,
    FORBIDDEN,
    CATALOG_CONFLICT,
    CATALOG_AUDIT_UNAVAILABLE
  }

  private final Code code;

  public CatalogException(Code code, String message) {
    this(code, message, null);
  }

  public CatalogException(Code code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
  }

  public Code code() {
    return code;
  }
}
