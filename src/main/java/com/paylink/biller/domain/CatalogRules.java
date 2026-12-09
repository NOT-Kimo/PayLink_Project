package com.paylink.biller.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Pattern;

final class CatalogRules {
  private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_-]{0,39}");
  private static final Pattern FIELD_CODE = Pattern.compile("[a-z][a-z0-9_]{0,39}");
  private static final Pattern DECIMAL = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

  private CatalogRules() {}

  static String code(String value) {
    String code = text(value, 40, "Code").toUpperCase(Locale.ROOT);
    if (!CODE.matcher(code).matches()) {
      throw new IllegalArgumentException("Code must contain only letters, digits, _ or -");
    }
    return code;
  }

  static String fieldCode(String value) {
    String code = text(value, 40, "Field code").toLowerCase(Locale.ROOT);
    if (!FIELD_CODE.matcher(code).matches()) {
      throw new IllegalArgumentException("Field code must use letters, digits or underscores");
    }
    return code;
  }

  static String text(String value, int maxLength, String label) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(label + " is required");
    }
    String stripped = value.strip();
    if (stripped.length() > maxLength) {
      throw new IllegalArgumentException(label + " exceeds " + maxLength + " characters");
    }
    if (stripped.indexOf('\0') >= 0) {
      throw new IllegalArgumentException(label + " contains an invalid character");
    }
    return stripped;
  }

  static BigDecimal amount(String value, String label) {
    if (value == null || !DECIMAL.matcher(value.strip()).matches()) {
      throw new IllegalArgumentException(label + " must be a positive EGP decimal string");
    }
    BigDecimal amount = new BigDecimal(value.strip()).setScale(2, RoundingMode.HALF_UP);
    if (amount.signum() <= 0 || amount.precision() > 19) {
      throw new IllegalArgumentException(label + " is outside the supported EGP range");
    }
    return amount;
  }
}
