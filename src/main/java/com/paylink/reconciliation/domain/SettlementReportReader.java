package com.paylink.reconciliation.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Read model backing the Support reconciliation report. */
public interface SettlementReportReader {
  List<SettlementReportView> findReports(
      String billerCode, LocalDate settlementDate, int page, int size);

  long countReports(String billerCode, LocalDate settlementDate);

  record SettlementReportView(
      UUID fileId,
      String billerCode,
      LocalDate settlementDate,
      String fileName,
      String status,
      String errorCode,
      Instant receivedAt,
      Instant processedAt,
      int recordCount,
      int matchedCount,
      int discrepancyCount,
      List<DiscrepancyView> discrepancies) {}

  record DiscrepancyView(
      UUID id,
      String type,
      String status,
      String paymentReference,
      String billerReference,
      String localStatus,
      String billerStatus,
      BigDecimal localAmount,
      BigDecimal billerAmount,
      Instant detectedAt) {}
}
