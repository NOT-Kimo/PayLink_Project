package com.paylink.wallet.domain;

import com.paylink.wallet.api.RegistrationRequest;
import com.paylink.wallet.api.RegistrationResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class RegistrationService {

  private final CustomerRegistrationStore store;
  private final PasswordEncoder passwordEncoder;
  private final int minimumPasswordLength;

  public RegistrationService(
      CustomerRegistrationStore store,
      PasswordEncoder passwordEncoder,
      @Value("${paylink.registration.minimum-password-length}") int minimumPasswordLength) {
    this.store = store;
    this.passwordEncoder = passwordEncoder;
    this.minimumPasswordLength = minimumPasswordLength;
  }

  public RegistrationResponse register(RegistrationRequest request) {
    String password = request.password();
    if (password.codePointCount(0, password.length()) < minimumPasswordLength) {
      throw new InvalidPasswordException(
          "Password must contain at least " + minimumPasswordLength + " characters.");
    }
    if (AccountCredentialRules.exceedsBcryptLimit(password)) {
      throw new InvalidPasswordException(
          "Password must be at most " + AccountCredentialRules.BCRYPT_MAX_BYTES + " UTF-8 bytes.");
    }
    return store.createCustomer(
        request.displayName(), request.email(), request.phone(), passwordEncoder.encode(password));
  }

  public static class InvalidPasswordException extends RuntimeException {
    private InvalidPasswordException(String message) {
      super(message);
    }
  }
}
