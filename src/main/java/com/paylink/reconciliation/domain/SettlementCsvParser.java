package com.paylink.reconciliation.domain;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Strict parser for the agreed complete UTF-8 settlement CSV format. */
public final class SettlementCsvParser {

  public static final String HEADER =
      "payment_reference,biller_reference,bill_amount,currency,status,settlement_date";
  private static final Pattern AMOUNT = Pattern.compile("^(0|[1-9][0-9]*)\\.[0-9]{2}$");

  private SettlementCsvParser() {}

  public static List<SettlementCsvRow> parse(byte[] content, LocalDate expectedDate) {
    if (content == null) {
      throw new SettlementValidationException("EMPTY_FILE", "Settlement file is empty");
    }
    String text = decodeUtf8(content);
    String normalizedNewlines = text.replace("\r\n", "\n").replace('\r', '\n');
    if (normalizedNewlines.isBlank()) {
      throw new SettlementValidationException("EMPTY_FILE", "Settlement file is empty");
    }
    String[] lines = normalizedNewlines.split("\n", -1);
    int end = lines.length;
    while (end > 0 && lines[end - 1].isEmpty()) {
      end--;
    }
    if (end == 0) {
      throw new SettlementValidationException("EMPTY_FILE", "Settlement file is empty");
    }
    if (!HEADER.equals(lines[0])) {
      throw new SettlementValidationException(
          "INVALID_HEADER", "Settlement file header does not match the agreed format");
    }
    if (end == 1) {
      throw new SettlementValidationException("EMPTY_FILE", "Settlement file has no data rows");
    }

    List<SettlementCsvRow> rows = new ArrayList<>();
    Set<String> references = new HashSet<>();
    for (int index = 1; index < end; index++) {
      String line = lines[index];
      if (line.isBlank()) {
        throw new SettlementValidationException("INVALID_ROW", "Settlement file has a blank row");
      }
      String[] columns = line.split(",", -1);
      if (columns.length != 6) {
        throw new SettlementValidationException(
            "INVALID_ROW", "Settlement row must contain exactly six columns");
      }
      String paymentReference = columns[0].strip();
      String billerReference = columns[1].strip();
      String amountText = columns[2].strip();
      String currency = columns[3].strip();
      String externalStatus = columns[4].strip();
      String dateText = columns[5].strip();

      if (paymentReference.isEmpty() || paymentReference.length() > 80) {
        throw new SettlementValidationException(
            "INVALID_ROW", "Settlement row has an invalid payment reference");
      }
      if (billerReference.length() > 120) {
        throw new SettlementValidationException(
            "INVALID_ROW", "Settlement row has an invalid biller reference");
      }
      if (!AMOUNT.matcher(amountText).matches()) {
        throw new SettlementValidationException(
            "INVALID_AMOUNT", "Settlement amount must be a positive EGP amount with two decimals");
      }
      BigDecimal amount = new BigDecimal(amountText);
      if (amount.signum() <= 0) {
        throw new SettlementValidationException(
            "INVALID_AMOUNT", "Settlement amount must be positive");
      }
      if (!"EGP".equals(currency)) {
        throw new SettlementValidationException(
            "INVALID_CURRENCY", "Settlement currency must be EGP");
      }
      NormalizedSettlementStatus normalizedStatus;
      if ("SUCCESS".equals(externalStatus)) {
        normalizedStatus = NormalizedSettlementStatus.CONFIRMED;
      } else if ("FAILED".equals(externalStatus)) {
        normalizedStatus = NormalizedSettlementStatus.REFUSED;
      } else {
        throw new SettlementValidationException(
            "INVALID_STATUS", "Settlement status must be SUCCESS or FAILED");
      }
      LocalDate settlementDate;
      try {
        settlementDate = LocalDate.parse(dateText);
      } catch (DateTimeParseException invalidDate) {
        throw new SettlementValidationException(
            "INVALID_SETTLEMENT_DATE", "Settlement date must use YYYY-MM-DD");
      }
      if (!settlementDate.equals(expectedDate)) {
        throw new SettlementValidationException(
            "INVALID_SETTLEMENT_DATE", "Settlement row date does not match the file date");
      }
      if (!references.add(paymentReference)) {
        throw new SettlementValidationException(
            "DUPLICATE_REFERENCE", "Settlement file contains a duplicate payment reference");
      }
      rows.add(
          new SettlementCsvRow(
              rows.size() + 1,
              paymentReference,
              billerReference.isEmpty() ? null : billerReference,
              amount,
              currency,
              externalStatus,
              settlementDate,
              normalizedStatus));
    }
    return List.copyOf(rows);
  }

  private static String decodeUtf8(byte[] content) {
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(content))
          .toString();
    } catch (CharacterCodingException invalidUtf8) {
      throw new SettlementValidationException("INVALID_UTF8", "Settlement file is not valid UTF-8");
    }
  }
}
