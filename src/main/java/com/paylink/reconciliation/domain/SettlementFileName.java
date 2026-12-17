package com.paylink.reconciliation.domain;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses the agreed {@code <BILLER>-<YYYY-MM-DD>.csv} settlement file name. */
public record SettlementFileName(String billerCode, LocalDate settlementDate) {

  private static final Pattern PATTERN =
      Pattern.compile("^([A-Za-z0-9][A-Za-z0-9_-]*)-(\\d{4}-\\d{2}-\\d{2})\\.csv$");

  public static SettlementFileName parse(String fileName) {
    if (fileName == null) {
      throw new IllegalArgumentException("Settlement file name is required");
    }
    Matcher matcher = PATTERN.matcher(fileName.strip());
    if (!matcher.matches()) {
      throw new IllegalArgumentException("Settlement file name must be <BILLER>-<YYYY-MM-DD>.csv");
    }
    try {
      return new SettlementFileName(
          matcher.group(1).toUpperCase(Locale.ROOT), LocalDate.parse(matcher.group(2)));
    } catch (DateTimeParseException invalidDate) {
      throw new IllegalArgumentException("Settlement file name has an invalid date", invalidDate);
    }
  }
}
