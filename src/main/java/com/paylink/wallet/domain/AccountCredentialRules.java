package com.paylink.wallet.domain;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class AccountCredentialRules {

  static final int BCRYPT_MAX_BYTES = 72;

  private AccountCredentialRules() {}

  public static String normalizeEmail(String email) {
    return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
  }

  public static boolean exceedsBcryptLimit(String password) {
    return password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES;
  }
}
