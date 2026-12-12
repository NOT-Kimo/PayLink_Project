package com.paylink.wallet.domain;

import com.paylink.wallet.api.LoginRequest;
import com.paylink.wallet.api.LoginResponse;
import com.paylink.wallet.domain.AccountLoginStore.LoginAccount;
import com.paylink.wallet.domain.LoginTokenIssuer.IssuedToken;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class LoginService {

  private final AccountLoginStore accounts;
  private final PasswordEncoder passwordEncoder;
  private final LoginTokenIssuer tokens;
  private final String absentAccountHash;

  public LoginService(
      AccountLoginStore accounts, PasswordEncoder passwordEncoder, LoginTokenIssuer tokens) {
    this.accounts = accounts;
    this.passwordEncoder = passwordEncoder;
    this.tokens = tokens;
    this.absentAccountHash = passwordEncoder.encode(UUID.randomUUID().toString());
  }

  public LoginResponse login(LoginRequest request) {
    String password = request.password();
    if (AccountCredentialRules.exceedsBcryptLimit(password)) {
      throw new LoginRejectedException(Rejection.INVALID_CREDENTIALS);
    }

    LoginAccount account = accounts.findByEmail(request.email()).orElse(null);
    // Pay the BCrypt verification cost even when there is no account for this email.
    String passwordHash = account == null ? absentAccountHash : account.passwordHash();
    if (!passwordEncoder.matches(password, passwordHash) || account == null) {
      throw new LoginRejectedException(Rejection.INVALID_CREDENTIALS);
    }

    Instant now = Instant.now();
    if (account.security().isBlockedAt(now)) {
      throw new LoginRejectedException(Rejection.BLOCKED);
    }
    if (!account.security().isActive()) {
      throw new LoginRejectedException(Rejection.DISABLED);
    }

    IssuedToken token =
        tokens
            .issue(account.accountId(), now)
            .orElseThrow(() -> new LoginRejectedException(Rejection.SIGNING_UNAVAILABLE));
    return new LoginResponse(
        account.accountId(),
        account.verificationLevel(),
        account.security().status(),
        token.value(),
        token.expiresIn());
  }

  public enum Rejection {
    INVALID_CREDENTIALS,
    BLOCKED,
    DISABLED,
    SIGNING_UNAVAILABLE
  }

  public static final class LoginRejectedException extends RuntimeException {

    private final Rejection reason;

    private LoginRejectedException(Rejection reason) {
      super(reason.name());
      this.reason = reason;
    }

    public Rejection reason() {
      return reason;
    }
  }
}
