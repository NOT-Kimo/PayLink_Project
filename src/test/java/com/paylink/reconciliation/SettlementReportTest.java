package com.paylink.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentLookupPort;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.PaymentSnapshot;
import com.paylink.payment.api.PaymentState;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import com.paylink.reconciliation.api.SettlementFileReadyEvent;
import com.paylink.reconciliation.domain.SettlementFileStatus;
import com.paylink.reconciliation.domain.SettlementImportResult;
import com.paylink.reconciliation.domain.SettlementReconciliationService;
import com.paylink.reconciliation.infrastructure.SettlementReconciliationJob;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
    properties = {
      "paylink.reconciliation.persistence-enabled=true",
      "paylink.reconciliation.cron=0 0 0 1 1 *"
    })
@Testcontainers
@Import(SettlementReportTest.Fakes.class)
class SettlementReportTest {

  private static final String HEADER =
      "payment_reference,biller_reference,bill_amount,currency,status,settlement_date";
  private static final String REPORTS = "/api/v1/support/reconciliation/reports";
  private static final LocalDate SETTLEMENT_DATE = LocalDate.parse("2026-12-14");
  private static final Instant NOW = Instant.parse("2026-12-15T01:00:00Z");
  private static final Path SETTLEMENT_DIR = createSettlementDir();
  private static final UUID SUPPORT_ID = new UUID(0, 701);
  private static final UUID CUSTOMER_ID = new UUID(0, 702);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private WebApplicationContext context;
  @Autowired private SettlementReconciliationService reconciliation;
  @Autowired private SettlementReconciliationJob job;
  @Autowired private FakePaymentLookup lookup;
  @Autowired private FakePaymentResult results;
  @Autowired private EventCapture events;

  private MockMvc mvc;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add(
        "spring.flyway.locations", () -> "classpath:db/migration,classpath:db/reconciliation");
    registry.add("paylink.reconciliation.settlement-dir", SETTLEMENT_DIR::toString);
  }

  @BeforeEach
  void reset() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    jdbc.update("DELETE FROM reconciliation_discrepancies");
    jdbc.update("DELETE FROM settlement_records");
    jdbc.update("DELETE FROM settlement_files");
    clearSettlementDirectory();
    lookup.clear();
    results.clear();
    events.clear();
  }

  @Test
  void validFileMatchesCompletedPaymentAndPublishesFileReadyAfterCommit() throws Exception {
    UUID paymentId = new UUID(0, 101);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(paymentId, "PL-001", "EL-001", "350.00", PaymentState.COMPLETED));

    SettlementImportResult result =
        importCsv("ELECTROCO-2026-12-14.csv", csv("PL-001,EL-001,350.00,EGP,SUCCESS,2026-12-14"));

    assertThat(result.status()).isEqualTo(SettlementFileStatus.PROCESSED);
    assertThat(result.errorCode()).isNull();
    assertThat(result.newlyProcessed()).isTrue();

    Map<String, Object> file = jdbc.queryForMap("SELECT * FROM settlement_files");
    assertThat(file.get("id")).isEqualTo(result.fileId());
    assertThat(file.get("biller_id"))
        .isEqualTo(UUID.fromString("00000000-0000-0000-0000-000000000011"));
    assertThat(file.get("file_name")).isEqualTo("ELECTROCO-2026-12-14.csv");
    assertThat((String) file.get("content_hash")).hasSize(64).matches("[0-9a-f]{64}");
    assertThat(file.get("settlement_date")).isEqualTo(java.sql.Date.valueOf(SETTLEMENT_DATE));
    assertThat(file.get("status")).isEqualTo("PROCESSED");
    assertThat(file.get("error_code")).isNull();
    assertThat(file.get("processed_at")).isNotNull();
    assertThat(receivedAt().toInstant()).isEqualTo(NOW);

    Map<String, Object> record = jdbc.queryForMap("SELECT * FROM settlement_records");
    assertThat(record.get("settlement_file_id")).isEqualTo(result.fileId());
    assertThat(record.get("payment_id")).isEqualTo(paymentId);
    assertThat(record.get("row_number")).isEqualTo(1);
    assertThat(record.get("payment_reference")).isEqualTo("PL-001");
    assertThat(record.get("biller_reference")).isEqualTo("EL-001");
    assertThat(record.get("amount")).isEqualTo(new BigDecimal("350.00"));
    assertThat(record.get("external_status")).isEqualTo("SUCCESS");
    assertThat(record.get("normalized_status")).isEqualTo("CONFIRMED");
    assertThat(discrepancyCount()).isZero();
    assertThat(results.calls).isEmpty();

    assertThat(events.events).hasSize(1);
    SettlementFileReadyEvent event = events.events.getFirst();
    assertThat(event.eventId()).isNotNull();
    assertThat(event.type()).isEqualTo("SettlementFileReady");
    assertThat(event.schemaVersion()).isEqualTo(1);
    assertThat(event.occurredAt()).isEqualTo(NOW);
    assertThat(event.correlationId()).isNotBlank();
    assertThat(event.payload().fileId()).isEqualTo(result.fileId());
    assertThat(event.payload().billerCode()).isEqualTo("ELECTROCO");
    assertThat(event.payload().settlementDate()).isEqualTo(SETTLEMENT_DATE);

    mvc.perform(reportsRequest().with(SUPPORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content[0].fileId").value(result.fileId().toString()))
        .andExpect(jsonPath("$.content[0].billerCode").value("ELECTROCO"))
        .andExpect(jsonPath("$.content[0].settlementDate").value("2026-12-14"))
        .andExpect(jsonPath("$.content[0].fileName").value("ELECTROCO-2026-12-14.csv"))
        .andExpect(jsonPath("$.content[0].status").value("PROCESSED"))
        .andExpect(jsonPath("$.content[0].recordCount").value(1))
        .andExpect(jsonPath("$.content[0].matchedCount").value(1))
        .andExpect(jsonPath("$.content[0].discrepancyCount").value(0))
        .andExpect(jsonPath("$.content[0].discrepancies").isEmpty())
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalElements").value(1));
  }

  @Test
  void reportRouteRequiresSupportAndValidatesQueryParameters() throws Exception {
    mvc.perform(reportsRequest())
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    mvc.perform(reportsRequest().with(account(CUSTOMER_ID, "CUSTOMER")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    mvc.perform(
            get(REPORTS)
                .param("billerCode", "ELECTROCO")
                .param("settlementDate", "14-12-2026")
                .with(SUPPORT))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    mvc.perform(reportsRequest().param("page", "-1").with(SUPPORT))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    mvc.perform(reportsRequest().param("size", "0").with(SUPPORT))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void hc7SuccessClaimAgainstFailedOrRefundedIsOneDiscrepancyPerPaymentAndReplayChangesNothing()
      throws Exception {
    UUID failedId = new UUID(0, 201);
    UUID refundedId = new UUID(0, 202);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(failedId, "PL-FAILED", "EL-FAILED", "350.00", PaymentState.FAILED),
        snapshot(refundedId, "PL-REFUNDED", "EL-REFUNDED", "350.00", PaymentState.REFUNDED));
    String content =
        csv(
            "PL-FAILED,EL-FAILED,350.00,EGP,SUCCESS,2026-12-14",
            "PL-REFUNDED,EL-REFUNDED,350.00,EGP,SUCCESS,2026-12-14");

    SettlementImportResult first = importCsv("ELECTROCO-2026-12-14.csv", content);
    SettlementImportResult replay = importCsv("ELECTROCO-2026-12-14.csv", content);

    assertThat(first.status()).isEqualTo(SettlementFileStatus.PROCESSED);
    assertThat(replay.fileId()).isEqualTo(first.fileId());
    assertThat(replay.status()).isEqualTo(SettlementFileStatus.PROCESSED);
    assertThat(replay.newlyProcessed()).isFalse();
    assertThat(fileCount()).isEqualTo(1);
    assertThat(recordCount()).isEqualTo(2);
    assertThat(discrepancyCount()).isEqualTo(2);
    assertThat(events.events).hasSize(1);
    assertThat(results.calls).isEmpty();

    List<Map<String, Object>> discrepancies =
        jdbc.queryForList(
            "SELECT * FROM reconciliation_discrepancies ORDER BY payment_reference_snapshot");
    assertThat(discrepancies)
        .extracting(row -> row.get("discrepancy_type"))
        .containsOnly("STATUS_MISMATCH");
    assertThat(discrepancies)
        .extracting(row -> row.get("local_status_snapshot"))
        .containsExactly("FAILED", "REFUNDED");
    assertThat(discrepancies)
        .extracting(row -> row.get("biller_status_snapshot"))
        .containsOnly("CONFIRMED");
    assertThat(discrepancies).extracting(row -> row.get("status")).containsOnly("OPEN");
    assertThat(discrepancies).allSatisfy(row -> assertThat(row.get("payment_id")).isNotNull());
    assertThat(discrepancies)
        .allSatisfy(row -> assertThat(row.get("settlement_record_id")).isNotNull());

    mvc.perform(reportsRequest().with(SUPPORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content[0].recordCount").value(2))
        .andExpect(jsonPath("$.content[0].matchedCount").value(0))
        .andExpect(jsonPath("$.content[0].discrepancyCount").value(2))
        .andExpect(
            jsonPath(
                "$.content[0].discrepancies[*].paymentReference",
                containsInAnyOrder("PL-FAILED", "PL-REFUNDED")))
        .andExpect(
            jsonPath(
                "$.content[0].discrepancies[*].type",
                containsInAnyOrder("STATUS_MISMATCH", "STATUS_MISMATCH")))
        .andExpect(
            jsonPath(
                "$.content[0].discrepancies[*].localAmount",
                containsInAnyOrder("350.00", "350.00")))
        .andExpect(
            jsonPath(
                "$.content[0].discrepancies[*].billerAmount",
                containsInAnyOrder("350.00", "350.00")));
  }

  @Test
  void authoritativeFileConfirmsCoveredUnknownAndRefusesAbsentUnknown() {
    UUID confirmedId = new UUID(0, 301);
    UUID absentId = new UUID(0, 302);
    UUID completedId = new UUID(0, 303);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(confirmedId, "PL-UNKNOWN-SUCCESS", "EL-U1", "350.00", PaymentState.UNKNOWN),
        snapshot(absentId, "PL-UNKNOWN-ABSENT", "EL-U2", "400.00", PaymentState.UNKNOWN),
        snapshot(completedId, "PL-DONE", "EL-DONE", "120.00", PaymentState.COMPLETED));

    SettlementImportResult result =
        importCsv(
            "ELECTROCO-2026-12-14.csv",
            csv(
                "PL-UNKNOWN-SUCCESS,EL-U1,350.00,EGP,SUCCESS,2026-12-14",
                "PL-DONE,EL-DONE,120.00,EGP,SUCCESS,2026-12-14"));

    assertThat(result.status()).isEqualTo(SettlementFileStatus.PROCESSED);
    assertThat(recordCount()).isEqualTo(2);
    assertThat(discrepancyCount()).isZero();
    assertThat(results.calls).hasSize(2);

    ResolveCall covered =
        results.calls.stream()
            .filter(call -> call.paymentReference().equals("PL-UNKNOWN-SUCCESS"))
            .findFirst()
            .orElseThrow();
    assertThat(covered.billerCode()).isEqualTo("ELECTROCO");
    assertThat(covered.outcome()).isEqualTo(FinalOutcome.CONFIRMED);
    assertThat(covered.source()).isEqualTo(ResolutionSource.SETTLEMENT);
    assertThat(covered.sourceKey()).isEqualTo(result.fileId() + ":PL-UNKNOWN-SUCCESS");
    assertThat(covered.failure()).isEmpty();

    ResolveCall absent =
        results.calls.stream()
            .filter(call -> call.paymentReference().equals("PL-UNKNOWN-ABSENT"))
            .findFirst()
            .orElseThrow();
    assertThat(absent.billerCode()).isEqualTo("ELECTROCO");
    assertThat(absent.outcome()).isEqualTo(FinalOutcome.REFUSED);
    assertThat(absent.source()).isEqualTo(ResolutionSource.SETTLEMENT);
    assertThat(absent.sourceKey()).isEqualTo(result.fileId() + ":PL-UNKNOWN-ABSENT");
    assertThat(absent.failure())
        .contains(
            new FailureReason(
                "ABSENT_FROM_SETTLEMENT",
                "The payment is missing from the complete settlement file."));
    assertThat(results.calls).extracting(ResolveCall::paymentReference).doesNotContain("PL-DONE");
  }

  @Test
  void amountMismatchAndMissingReferencesAreReportedWithoutResolvingUnknown() throws Exception {
    UUID amountId = new UUID(0, 401);
    UUID localOnlyId = new UUID(0, 402);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(amountId, "PL-AMOUNT", "EL-AMOUNT", "350.00", PaymentState.UNKNOWN),
        snapshot(localOnlyId, "PL-LOCAL-ONLY", "EL-LOCAL", "75.00", PaymentState.COMPLETED));

    SettlementImportResult result =
        importCsv(
            "ELECTROCO-2026-12-14.csv",
            csv(
                "PL-AMOUNT,EL-AMOUNT,400.00,EGP,SUCCESS,2026-12-14",
                "PL-NOT-LOCAL,EL-OTHER,50.00,EGP,FAILED,2026-12-14"));

    assertThat(result.status()).isEqualTo(SettlementFileStatus.PROCESSED);
    assertThat(results.calls).isEmpty();
    assertThat(discrepancyCount()).isEqualTo(3);

    Map<String, Map<String, Object>> byReference = new ConcurrentHashMap<>();
    for (Map<String, Object> row :
        jdbc.queryForList("SELECT * FROM reconciliation_discrepancies")) {
      byReference.put((String) row.get("payment_reference_snapshot"), row);
    }

    Map<String, Object> amount = byReference.get("PL-AMOUNT");
    assertThat(amount.get("discrepancy_type")).isEqualTo("AMOUNT_MISMATCH");
    assertThat(amount.get("payment_id")).isEqualTo(amountId);
    assertThat(amount.get("settlement_record_id")).isNotNull();
    assertThat(amount.get("local_status_snapshot")).isEqualTo("UNKNOWN");
    assertThat(amount.get("biller_status_snapshot")).isEqualTo("CONFIRMED");
    assertThat(amount.get("local_amount_snapshot")).isEqualTo(new BigDecimal("350.00"));
    assertThat(amount.get("biller_amount_snapshot")).isEqualTo(new BigDecimal("400.00"));

    Map<String, Object> missingLocal = byReference.get("PL-NOT-LOCAL");
    assertThat(missingLocal.get("discrepancy_type")).isEqualTo("MISSING_LOCAL_PAYMENT");
    assertThat(missingLocal.get("payment_id")).isNull();
    assertThat(missingLocal.get("settlement_record_id")).isNotNull();
    assertThat(missingLocal.get("biller_status_snapshot")).isEqualTo("REFUSED");
    assertThat(missingLocal.get("biller_amount_snapshot")).isEqualTo(new BigDecimal("50.00"));
    assertThat(missingLocal.get("local_status_snapshot")).isNull();

    Map<String, Object> missingInSettlement = byReference.get("PL-LOCAL-ONLY");
    assertThat(missingInSettlement.get("discrepancy_type")).isEqualTo("MISSING_IN_SETTLEMENT");
    assertThat(missingInSettlement.get("payment_id")).isEqualTo(localOnlyId);
    assertThat(missingInSettlement.get("settlement_record_id")).isNull();
    assertThat(missingInSettlement.get("local_status_snapshot")).isEqualTo("COMPLETED");
    assertThat(missingInSettlement.get("local_amount_snapshot")).isEqualTo(new BigDecimal("75.00"));
    assertThat(missingInSettlement.get("biller_status_snapshot")).isNull();

    mvc.perform(reportsRequest().with(SUPPORT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content[0].recordCount").value(2))
        .andExpect(jsonPath("$.content[0].matchedCount").value(0))
        .andExpect(jsonPath("$.content[0].discrepancyCount").value(3))
        .andExpect(
            jsonPath(
                "$.content[0].discrepancies[*].type",
                containsInAnyOrder(
                    "AMOUNT_MISMATCH", "MISSING_LOCAL_PAYMENT", "MISSING_IN_SETTLEMENT")))
        .andExpect(
            jsonPath(
                "$.content[0].discrepancies[*].paymentReference",
                containsInAnyOrder("PL-AMOUNT", "PL-NOT-LOCAL", "PL-LOCAL-ONLY")));
  }

  @ParameterizedTest
  @MethodSource("invalidCsvCases")
  void emptyInvalidOrMalformedFileIsStoredAsRejectedAndNeverResolvesUnknown(
      String content, String expectedErrorCode) {
    UUID unknownId = new UUID(0, 501);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(unknownId, "PL-UNKNOWN", "EL-UNKNOWN", "350.00", PaymentState.UNKNOWN));

    SettlementImportResult result = importCsv("ELECTROCO-2026-12-14.csv", content);

    assertThat(result.status()).isEqualTo(SettlementFileStatus.REJECTED);
    assertThat(result.errorCode()).isEqualTo(expectedErrorCode);
    assertThat(result.newlyProcessed()).isTrue();
    assertThat(fileCount()).isEqualTo(1);
    Map<String, Object> file = jdbc.queryForMap("SELECT status, error_code FROM settlement_files");
    assertThat(file.get("status")).isEqualTo("REJECTED");
    assertThat(file.get("error_code")).isEqualTo(expectedErrorCode);
    assertThat(recordCount()).isZero();
    assertThat(discrepancyCount()).isZero();
    assertThat(results.calls).isEmpty();
    assertThat(events.events).isEmpty();
  }

  static Stream<Arguments> invalidCsvCases() {
    return Stream.of(
        Arguments.of("", "EMPTY_FILE"),
        Arguments.of(HEADER + "\n", "EMPTY_FILE"),
        Arguments.of(
            "wrong,header\nPL-001,EL-001,350.00,EGP,SUCCESS,2026-12-14\n", "INVALID_HEADER"),
        Arguments.of(csv("PL-001,EL-001,350.0,EGP,SUCCESS,2026-12-14"), "INVALID_AMOUNT"),
        Arguments.of(csv("PL-001,EL-001,350.00,USD,SUCCESS,2026-12-14"), "INVALID_CURRENCY"),
        Arguments.of(csv("PL-001,EL-001,350.00,EGP,PENDING,2026-12-14"), "INVALID_STATUS"),
        Arguments.of(csv("PL-001,EL-001,350.00,EGP,SUCCESS,2026-12-13"), "INVALID_SETTLEMENT_DATE"),
        Arguments.of(
            csv(
                "PL-001,EL-001,350.00,EGP,SUCCESS,2026-12-14",
                "PL-001,EL-002,350.00,EGP,SUCCESS,2026-12-14"),
            "DUPLICATE_REFERENCE"));
  }

  @Test
  void missingFileAndConflictingSameDayVersionAreNotAuthoritative() {
    UUID unknownId = new UUID(0, 601);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(unknownId, "PL-UNKNOWN", "EL-UNKNOWN", "350.00", PaymentState.UNKNOWN));

    job.runOnce();
    assertThat(fileCount()).isZero();
    assertThat(recordCount()).isZero();
    assertThat(results.calls).isEmpty();
    assertThat(events.events).isEmpty();

    UUID completedId = new UUID(0, 602);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(completedId, "PL-001", "EL-001", "350.00", PaymentState.COMPLETED));
    SettlementImportResult accepted =
        importCsv("ELECTROCO-2026-12-14.csv", csv("PL-001,EL-001,350.00,EGP,SUCCESS,2026-12-14"));
    assertThat(accepted.status()).isEqualTo(SettlementFileStatus.PROCESSED);
    assertThat(results.calls).isEmpty(); // UNKNOWN is not in the accepted file's covered rows

    SettlementImportResult conflicting =
        importCsv("ELECTROCO-2026-12-14.csv", csv("PL-001,EL-001,350.00,EGP,FAILED,2026-12-14"));
    assertThat(conflicting.status()).isEqualTo(SettlementFileStatus.REJECTED);
    assertThat(conflicting.errorCode()).isEqualTo("CONFLICTING_VERSION");
    assertThat(conflicting.newlyProcessed()).isTrue();
    assertThat(fileCount()).isEqualTo(2);
    assertThat(recordCount()).isEqualTo(1);
    assertThat(discrepancyCount()).isZero();
    assertThat(events.events).hasSize(1);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM settlement_files", Integer.class))
        .isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM settlement_files WHERE status = 'REJECTED' "
                    + "AND error_code = 'CONFLICTING_VERSION'",
                Integer.class))
        .isEqualTo(1);
  }

  @Test
  void nightlyJobScansConfiguredDirectoryWithTestClockAndIsIdempotent() throws Exception {
    UUID paymentId = new UUID(0, 701);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(paymentId, "PL-001", "EL-001", "350.00", PaymentState.COMPLETED));
    Files.writeString(
        SETTLEMENT_DIR.resolve("ELECTROCO-2026-12-14.csv"),
        csv("PL-001,EL-001,350.00,EGP,SUCCESS,2026-12-14"),
        StandardCharsets.UTF_8);

    job.runOnce();
    job.runOnce();

    assertThat(fileCount()).isEqualTo(1);
    assertThat(recordCount()).isEqualTo(1);
    assertThat(discrepancyCount()).isZero();
    assertThat(results.calls).isEmpty();
    assertThat(events.events).hasSize(1);
    assertThat(receivedAt().toInstant()).isEqualTo(NOW);
  }

  @Test
  void migrationRejectsDuplicateFileContentAndInvalidSnapshots() {
    UUID paymentId = new UUID(0, 801);
    lookup.put(
        "ELECTROCO",
        SETTLEMENT_DATE,
        snapshot(paymentId, "PL-001", "EL-001", "350.00", PaymentState.COMPLETED));
    SettlementImportResult first =
        importCsv("ELECTROCO-2026-12-14.csv", csv("PL-001,EL-001,350.00,EGP,SUCCESS,2026-12-14"));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO settlement_files (
                        biller_id, file_name, content_hash, settlement_date, status, error_code)
                    VALUES ('00000000-0000-0000-0000-000000000011', 'duplicate.csv', ?, '2026-12-14',
                        'REJECTED', 'DUPLICATE')
                    """,
                    jdbc.queryForObject(
                        "SELECT content_hash FROM settlement_files WHERE id = ?",
                        String.class,
                        first.fileId())))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
  }

  private SettlementImportResult importCsv(String fileName, String content) {
    return reconciliation.importFile(fileName, content.getBytes(StandardCharsets.UTF_8));
  }

  private static String csv(String... rows) {
    return HEADER + "\n" + String.join("\n", rows) + "\n";
  }

  private static PaymentSnapshot snapshot(
      UUID id, String reference, String billerReference, String amount, PaymentState state) {
    return new PaymentSnapshot(
        id, reference, billerReference, new BigDecimal(amount).setScale(2), "EGP", state);
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      reportsRequest() {
    return get(REPORTS).param("billerCode", "ELECTROCO").param("settlementDate", "2026-12-14");
  }

  private static RequestPostProcessor account(UUID accountId, String role) {
    return request -> {
      request.setUserPrincipal(accountId::toString);
      request.addUserRole(role);
      return request;
    };
  }

  private static final RequestPostProcessor SUPPORT = account(SUPPORT_ID, "SUPPORT");

  private OffsetDateTime receivedAt() {
    return jdbc.queryForObject("SELECT received_at FROM settlement_files", OffsetDateTime.class);
  }

  private int fileCount() {
    return jdbc.queryForObject("SELECT count(*) FROM settlement_files", Integer.class);
  }

  private int recordCount() {
    return jdbc.queryForObject("SELECT count(*) FROM settlement_records", Integer.class);
  }

  private int discrepancyCount() {
    return jdbc.queryForObject("SELECT count(*) FROM reconciliation_discrepancies", Integer.class);
  }

  private static Path createSettlementDir() {
    try {
      return Files.createTempDirectory("paylink-settlement-test-");
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  private static void clearSettlementDirectory() {
    try (Stream<Path> files = Files.list(SETTLEMENT_DIR)) {
      files.forEach(
          path -> {
            try {
              Files.deleteIfExists(path);
            } catch (IOException exception) {
              throw new UncheckedIOException(exception);
            }
          });
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  @TestConfiguration
  static class Fakes {
    @Bean
    @Primary
    FakePaymentLookup paymentLookup() {
      return new FakePaymentLookup();
    }

    @Bean
    @Primary
    FakePaymentResult paymentResults() {
      return new FakePaymentResult();
    }

    @Bean
    EventCapture eventCapture() {
      return new EventCapture();
    }

    @Bean
    Clock testClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  static final class FakePaymentLookup implements PaymentLookupPort {
    private final Map<String, List<PaymentSnapshot>> snapshots = new ConcurrentHashMap<>();

    void put(String billerCode, LocalDate date, PaymentSnapshot... entries) {
      snapshots.put(key(billerCode, date), List.of(entries));
    }

    void clear() {
      snapshots.clear();
    }

    @Override
    public List<PaymentSnapshot> listForSettlement(String billerCode, LocalDate settlementDate) {
      return snapshots.getOrDefault(key(billerCode, settlementDate), List.of());
    }

    private static String key(String billerCode, LocalDate date) {
      return billerCode.strip().toUpperCase(java.util.Locale.ROOT) + ":" + date;
    }
  }

  static final class FakePaymentResult implements PaymentResultPort {
    final List<ResolveCall> calls = new CopyOnWriteArrayList<>();
    ResolutionResult next = ResolutionResult.APPLIED;

    void clear() {
      calls.clear();
      next = ResolutionResult.APPLIED;
    }

    @Override
    public ResolutionResult resolve(
        String billerCode,
        String paymentReference,
        FinalOutcome outcome,
        ResolutionSource source,
        String sourceKey,
        Optional<FailureReason> failure) {
      calls.add(new ResolveCall(billerCode, paymentReference, outcome, source, sourceKey, failure));
      return next;
    }
  }

  record ResolveCall(
      String billerCode,
      String paymentReference,
      FinalOutcome outcome,
      ResolutionSource source,
      String sourceKey,
      Optional<FailureReason> failure) {}

  static final class EventCapture {
    final List<SettlementFileReadyEvent> events = new ArrayList<>();

    @EventListener
    void on(SettlementFileReadyEvent event) {
      events.add(event);
    }

    void clear() {
      events.clear();
    }
  }
}
