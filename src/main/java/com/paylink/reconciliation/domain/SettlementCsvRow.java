package com.paylink.reconciliation.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/** One validated data row from a settlement CSV file. */
public record SettlementCsvRow(
    int rowNumber,
    String paymentReference,
    String billerReference,
    BigDecimal amount,
    String currency,
    String externalStatus,
    LocalDate settlementDate,
    NormalizedSettlementStatus normalizedStatus) {

  public SettlementCsvRow {
    Objects.requireNonNull(paymentReference, "paymentReference");
    Objects.requireNonNull(amount, "amount");
    Objects.requireNonNull(currency, "currency");
    Objects.requireNonNull(externalStatus, "externalStatus");
    Objects.requireNonNull(settlementDate, "settlementDate");
    Objects.requireNonNull(normalizedStatus, "normalizedStatus");
  }
}
