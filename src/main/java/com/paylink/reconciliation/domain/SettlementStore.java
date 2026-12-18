package com.paylink.reconciliation.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for settlement files, rows and discrepancies. */
public interface SettlementStore {

  Optional<StoredFile> findFile(UUID billerId, String contentHash);

  Optional<StoredFile> findFileById(UUID fileId);

  boolean hasProcessedFileForDifferentHash(
      UUID billerId, LocalDate settlementDate, String contentHash);

  void insertFile(StoredFile file);

  void insertRecord(NewRecord record);

  void insertDiscrepancy(NewDiscrepancy discrepancy);

  record StoredFile(
      UUID id,
      UUID billerId,
      String fileName,
      String contentHash,
      LocalDate settlementDate,
      SettlementFileStatus status,
      String errorCode,
      Instant receivedAt,
      Instant processedAt) {}

  record NewRecord(
      UUID id,
      UUID settlementFileId,
      UUID paymentId,
      int rowNumber,
      String paymentReference,
      String billerReference,
      BigDecimal amount,
      String externalStatus,
      NormalizedSettlementStatus normalizedStatus,
      Map<String, Object> normalizedData) {}

  record NewDiscrepancy(
      UUID id,
      UUID settlementFileId,
      UUID settlementRecordId,
      UUID paymentId,
      String paymentReference,
      String billerReference,
      String discrepancyType,
      String localStatus,
      String billerStatus,
      BigDecimal localAmount,
      BigDecimal billerAmount,
      String status,
      Instant detectedAt) {}
}
