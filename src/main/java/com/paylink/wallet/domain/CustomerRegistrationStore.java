package com.paylink.wallet.domain;

import com.paylink.wallet.api.RegistrationResponse;

public interface CustomerRegistrationStore {

  RegistrationResponse createCustomer(
      String displayName, String email, String phone, String passwordHash);

  class DuplicateAccountException extends RuntimeException {
    public DuplicateAccountException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
