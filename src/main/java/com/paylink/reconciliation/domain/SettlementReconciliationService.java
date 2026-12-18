package com.paylink.reconciliation.domain;

import com.paylink.biller.api.CatalogPort;
import com.paylink.events.api.OutboxEvent;
import com.paylink.events.api.OutboxPort;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentLookupPort;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.PaymentSnapshot;
import com.paylink.payment.api.PaymentState;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Validates, stores, compares and resolves one complete settlement file. */
public class SettlementReconciliationService {

  private static final String MISSING_LOCAL_PAYMENT = "MISSING_LOCAL_PAYMENT";
  private static final String MISSING_IN_SETTLEMENT = "MISSING_IN_SETTLEMENT";
  private static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
  private static final String STATUS_MISMATCH = "STATUS_MISMATCH";
  private static final String RESOLUTION_CONFLICT = "RESOLUTION_CONFLICT";
  private static final String CONFLICTING_VERSION = "CONFLICTING_VERSION";
  private static final String OPEN = "OPEN";

  private final CatalogPort catalog;
  private final PaymentLookupPort payments;
  private final PaymentResultPort results;
  private final SettlementStore store;
  private final SettlementFileReadyPublisher events;
  private final OutboxPort outbox;
  private final ObjectMapper json;
  private final Clock clock;

  public SettlementReconciliationService(
      CatalogPort catalog,
      PaymentLookupPort payments,
      PaymentResultPort results,
      SettlementStore store,
      SettlementFileReadyPublisher events,
      OutboxPort outbox,
      ObjectMapper json,
      Clock clock) {
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.payments = Objects.requireNonNull(payments, "payments");
    this.results = Objects.requireNonNull(results, "results");
    this.store = Objects.requireNonNull(store, "store");
    this.events = Objects.requireNonNull(events, "events");
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.json = Objects.requireNonNull(json, "json");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Transactional
  public SettlementImportResult importFile(String fileName, byte[] content) {
    SettlementFileName parsedName = SettlementFileName.parse(fileName);
    String billerCode = parsedName.billerCode();
    LocalDate settlementDate = parsedName.settlementDate();
    UUID billerId =
        catalog
            .findBillerId(billerCode)
            .orElseThrow(() -> new IllegalArgumentException("Unknown biller " + billerCode));
    String contentHash = sha256(content == null ? new byte[0] : content);

    Optional<SettlementStore.StoredFile> existing = store.findFile(billerId, contentHash);
    if (existing.isPresent()) {
      SettlementStore.StoredFile file = existing.get();
      return new SettlementImportResult(file.id(), file.status(), file.errorCode(), false);
    }

    Instant now = clock.instant();
    List<SettlementCsvRow> rows;
    try {
      rows = SettlementCsvParser.parse(content, settlementDate);
    } catch (SettlementValidationException invalid) {
      UUID fileId = UUID.randomUUID();
      store.insertFile(
          new SettlementStore.StoredFile(
              fileId,
              billerId,
              fileName,
              contentHash,
              settlementDate,
              SettlementFileStatus.REJECTED,
              invalid.code(),
              now,
              now));
      return new SettlementImportResult(
          fileId, SettlementFileStatus.REJECTED, invalid.code(), true);
    }

    if (store.hasProcessedFileForDifferentHash(billerId, settlementDate, contentHash)) {
      UUID fileId = UUID.randomUUID();
      store.insertFile(
          new SettlementStore.StoredFile(
              fileId,
              billerId,
              fileName,
              contentHash,
              settlementDate,
              SettlementFileStatus.REJECTED,
              CONFLICTING_VERSION,
              now,
              now));
      return new SettlementImportResult(
          fileId, SettlementFileStatus.REJECTED, CONFLICTING_VERSION, true);
    }

    UUID fileId = UUID.randomUUID();
    store.insertFile(
        new SettlementStore.StoredFile(
            fileId,
            billerId,
            fileName,
            contentHash,
            settlementDate,
            SettlementFileStatus.PROCESSED,
            null,
            now,
            now));

    List<PaymentSnapshot> localPayments =
        payments.listForSettlement(billerCode, settlementDate).stream().toList();
    Map<String, PaymentSnapshot> byReference = new HashMap<>();
    Map<String, PaymentSnapshot> byBillerReference = new HashMap<>();
    for (PaymentSnapshot local : localPayments) {
      byReference.put(local.paymentReference(), local);
      if (local.billerReference() != null && !local.billerReference().isBlank()) {
        byBillerReference.putIfAbsent(local.billerReference(), local);
      }
    }

    Set<UUID> matchedPaymentIds = new HashSet<>();
    for (SettlementCsvRow row : rows) {
      PaymentSnapshot local = byReference.get(row.paymentReference());
      if (local == null && row.billerReference() != null) {
        local = byBillerReference.get(row.billerReference());
      }
      UUID recordId = UUID.randomUUID();
      store.insertRecord(
          new SettlementStore.NewRecord(
              recordId,
              fileId,
              local == null ? null : local.paymentId(),
              row.rowNumber(),
              row.paymentReference(),
              row.billerReference(),
              row.amount(),
              row.externalStatus(),
              row.normalizedStatus(),
              normalizedData(row)));
      if (local == null) {
        store.insertDiscrepancy(
            discrepancy(
                fileId,
                recordId,
                null,
                row.paymentReference(),
                row.billerReference(),
                MISSING_LOCAL_PAYMENT,
                null,
                row.normalizedStatus().name(),
                null,
                row.amount(),
                now));
        continue;
      }
      matchedPaymentIds.add(local.paymentId());
      compareMatchedRow(fileId, recordId, billerCode, local, row, now);
    }

    for (PaymentSnapshot local : localPayments) {
      if (matchedPaymentIds.contains(local.paymentId())) {
        continue;
      }
      if (local.state() == PaymentState.UNKNOWN) {
        ResolutionResult resolution =
            results.resolve(
                billerCode,
                local.paymentReference(),
                FinalOutcome.REFUSED,
                ResolutionSource.SETTLEMENT,
                sourceKey(fileId, local.paymentReference()),
                Optional.of(
                    new FailureReason(
                        "ABSENT_FROM_SETTLEMENT",
                        "The payment is missing from the complete settlement file.")));
        if (resolution == ResolutionResult.CONFLICT) {
          store.insertDiscrepancy(
              discrepancy(
                  fileId,
                  null,
                  local.paymentId(),
                  local.paymentReference(),
                  local.billerReference(),
                  RESOLUTION_CONFLICT,
                  local.state().name(),
                  null,
                  local.billAmount(),
                  null,
                  now));
        }
      } else {
        store.insertDiscrepancy(
            discrepancy(
                fileId,
                null,
                local.paymentId(),
                local.paymentReference(),
                local.billerReference(),
                MISSING_IN_SETTLEMENT,
                local.state().name(),
                null,
                local.billAmount(),
                null,
                now));
      }
    }

    outbox.append(settlementFileReadyOutboxEvent(fileId, billerCode, settlementDate, now));
    events.publishAfterCommit(fileId, billerCode, settlementDate, now);
    return new SettlementImportResult(fileId, SettlementFileStatus.PROCESSED, null, true);
  }

  private OutboxEvent settlementFileReadyOutboxEvent(
      UUID fileId, String billerCode, LocalDate settlementDate, Instant occurredAt) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("fileId", fileId.toString());
    payload.put("billerCode", billerCode);
    payload.put("settlementDate", settlementDate.toString());
    return new OutboxEvent(
        UUID.randomUUID(),
        "settlement.file-ready.v1:" + fileId,
        "SettlementFileReady",
        1,
        "settlement.file-ready.v1",
        occurredAt,
        "settlement-" + billerCode + "-" + settlementDate,
        json.writeValueAsString(payload));
  }

  private void compareMatchedRow(
      UUID fileId,
      UUID recordId,
      String billerCode,
      PaymentSnapshot local,
      SettlementCsvRow row,
      Instant now) {
    if (local.billAmount().compareTo(row.amount()) != 0) {
      store.insertDiscrepancy(
          discrepancy(
              fileId,
              recordId,
              local.paymentId(),
              local.paymentReference(),
              local.billerReference(),
              AMOUNT_MISMATCH,
              local.state().name(),
              row.normalizedStatus().name(),
              local.billAmount(),
              row.amount(),
              now));
      return;
    }
    if (local.state() == PaymentState.UNKNOWN) {
      FinalOutcome outcome =
          row.normalizedStatus() == NormalizedSettlementStatus.CONFIRMED
              ? FinalOutcome.CONFIRMED
              : FinalOutcome.REFUSED;
      Optional<FailureReason> failure =
          outcome == FinalOutcome.REFUSED
              ? Optional.of(
                  new FailureReason(
                      "SETTLEMENT_REFUSED", "The settlement file recorded this payment as failed."))
              : Optional.empty();
      ResolutionResult resolution =
          results.resolve(
              billerCode,
              local.paymentReference(),
              outcome,
              ResolutionSource.SETTLEMENT,
              sourceKey(fileId, local.paymentReference()),
              failure);
      if (resolution == ResolutionResult.CONFLICT) {
        store.insertDiscrepancy(
            discrepancy(
                fileId,
                recordId,
                local.paymentId(),
                local.paymentReference(),
                local.billerReference(),
                RESOLUTION_CONFLICT,
                local.state().name(),
                row.normalizedStatus().name(),
                local.billAmount(),
                row.amount(),
                now));
      }
      return;
    }
    NormalizedSettlementStatus localNormalized = localNormalized(local.state());
    if (localNormalized != row.normalizedStatus()) {
      store.insertDiscrepancy(
          discrepancy(
              fileId,
              recordId,
              local.paymentId(),
              local.paymentReference(),
              local.billerReference(),
              STATUS_MISMATCH,
              local.state().name(),
              row.normalizedStatus().name(),
              local.billAmount(),
              row.amount(),
              now));
    }
  }

  private static NormalizedSettlementStatus localNormalized(PaymentState state) {
    return switch (state) {
      case COMPLETED -> NormalizedSettlementStatus.CONFIRMED;
      case FAILED, REFUNDED, REJECTED -> NormalizedSettlementStatus.REFUSED;
      case INITIATED, FUNDS_HELD, SENT_TO_BILLER, UNKNOWN -> null;
    };
  }

  private static SettlementStore.NewDiscrepancy discrepancy(
      UUID fileId,
      UUID recordId,
      UUID paymentId,
      String paymentReference,
      String billerReference,
      String type,
      String localStatus,
      String billerStatus,
      BigDecimal localAmount,
      BigDecimal billerAmount,
      Instant detectedAt) {
    return new SettlementStore.NewDiscrepancy(
        UUID.randomUUID(),
        fileId,
        recordId,
        paymentId,
        paymentReference,
        billerReference,
        type,
        localStatus,
        billerStatus,
        localAmount,
        billerAmount,
        OPEN,
        detectedAt);
  }

  private static Map<String, Object> normalizedData(SettlementCsvRow row) {
    return Map.of(
        "currency", row.currency(),
        "externalStatus", row.externalStatus(),
        "settlementDate", row.settlementDate().toString());
  }

  private static String sourceKey(UUID fileId, String paymentReference) {
    return fileId + ":" + paymentReference;
  }

  private static String sha256(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 is not available", impossible);
    }
  }
}
