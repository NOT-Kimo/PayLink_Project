package com.paylink.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(
    properties = {
      "paylink.integration.callbacks.enabled=true",
      "paylink.integration.callbacks.topupnet-token=test-topupnet-callback-token"
    })
@Testcontainers
@Import(TopUpCallbackTest.Fakes.class)
class TopUpCallbackTest {

  private static final String CALLBACKS = "/api/v1/callbacks/topupnet";
  private static final String TOKEN_HEADER = "X-Mock-Callback-Token";
  private static final String TOKEN = "test-topupnet-callback-token";
  private static final UUID TOPUPNET_ID = UUID.fromString("00000000-0000-0000-0000-000000000013");
  private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private WebApplicationContext context;
  @Autowired private FakePaymentResult results;
  @Autowired private AdjustableClock clock;

  private MockMvc mvc;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @BeforeEach
  void reset() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    jdbc.update("DELETE FROM callback_events");
    results.clear();
    clock.set(NOW);
  }

  @Test
  void successCallbackResolvesOnceAndDuplicateIsAuditedWithoutSecondResolution() throws Exception {
    mvc.perform(callback("evt-001", "PL-TOPUP-001", "SUCCESS", "TU-PL-TOPUP-001", null))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.eventId").value("evt-001"))
        .andExpect(jsonPath("$.processingStatus").value("PROCESSED"))
        .andExpect(jsonPath("$.result").value("CONFIRMED"));

    assertThat(results.calls).hasSize(1);
    ResolveCall call = results.calls.getFirst();
    assertThat(call.billerCode()).isEqualTo("TOPUPNET");
    assertThat(call.paymentReference()).isEqualTo("PL-TOPUP-001");
    assertThat(call.outcome()).isEqualTo(FinalOutcome.CONFIRMED);
    assertThat(call.source()).isEqualTo(ResolutionSource.CALLBACK);
    assertThat(call.sourceKey()).isEqualTo("evt-001");
    assertThat(call.failure()).isEmpty();

    Map<String, Object> row = callbackEvent("evt-001");
    assertThat(row.get("biller_id")).isEqualTo(TOPUPNET_ID);
    assertThat(row.get("payment_id")).isNull();
    assertThat(row.get("payment_reference")).isEqualTo("PL-TOPUP-001");
    assertThat(row.get("result")).isEqualTo("CONFIRMED");
    assertThat(row.get("processing_status")).isEqualTo("PROCESSED");
    assertThat(row.get("duplicate_count")).isEqualTo(0);
    assertThat(row.get("first_received_at")).isNotNull();
    assertThat(row.get("last_received_at")).isNotNull();
    assertThat(row.get("processed_at")).isNotNull();
    assertThat(
            jdbc.queryForObject(
                "SELECT normalized_payload->>'providerRef' FROM callback_events WHERE event_key = ?",
                String.class,
                "evt-001"))
        .isEqualTo("TU-PL-TOPUP-001");

    clock.set(NOW.plusSeconds(30));
    mvc.perform(callback("evt-001", "PL-TOPUP-001", "SUCCESS", "TU-PL-TOPUP-001", null))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.eventId").value("evt-001"))
        .andExpect(jsonPath("$.processingStatus").value("DUPLICATE"))
        .andExpect(jsonPath("$.result").value("CONFIRMED"));

    assertThat(results.calls).hasSize(1);
    assertThat(callbackEventCount()).isEqualTo(1);
    Map<String, Object> duplicate = callbackEvent("evt-001");
    assertThat(duplicate.get("processing_status")).isEqualTo("PROCESSED");
    assertThat(duplicate.get("duplicate_count")).isEqualTo(1);
    assertThat(duplicate.get("first_received_at")).isEqualTo(row.get("first_received_at"));
    assertThat(duplicate.get("last_received_at")).isNotEqualTo(row.get("last_received_at"));
  }

  @Test
  void failedCallbackMapsToRefusedWithSafeReason() throws Exception {
    mvc.perform(
            callback("evt-002", "PL-TOPUP-002", "FAILED", "TU-PL-TOPUP-002", "PROVIDER_DECLINED"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.eventId").value("evt-002"))
        .andExpect(jsonPath("$.processingStatus").value("PROCESSED"))
        .andExpect(jsonPath("$.result").value("REFUSED"));

    assertThat(results.calls).hasSize(1);
    ResolveCall call = results.calls.getFirst();
    assertThat(call.billerCode()).isEqualTo("TOPUPNET");
    assertThat(call.paymentReference()).isEqualTo("PL-TOPUP-002");
    assertThat(call.outcome()).isEqualTo(FinalOutcome.REFUSED);
    assertThat(call.source()).isEqualTo(ResolutionSource.CALLBACK);
    assertThat(call.sourceKey()).isEqualTo("evt-002");
    assertThat(call.failure())
        .contains(
            new FailureReason("PROVIDER_DECLINED", "TopUpNet reported the top-up as failed."));

    Map<String, Object> row = callbackEvent("evt-002");
    assertThat(row.get("result")).isEqualTo("REFUSED");
    assertThat(row.get("processing_status")).isEqualTo("PROCESSED");
    assertThat(
            jdbc.queryForObject(
                "SELECT normalized_payload->>'reasonCode' FROM callback_events WHERE event_key = ?",
                String.class,
                "evt-002"))
        .isEqualTo("PROVIDER_DECLINED");
  }

  @Test
  void missingOrWrongTokenIsRejectedBeforeResolution() throws Exception {
    String body =
        "{\"eventId\":\"evt-unauth\",\"reference\":\"PL-TOPUP-UNAUTH\",\"status\":\"SUCCESS\"}";

    mvc.perform(post(CALLBACKS).contentType(APPLICATION_JSON).content(body))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    mvc.perform(
            post(CALLBACKS)
                .contentType(APPLICATION_JSON)
                .header(TOKEN_HEADER, "wrong-token")
                .content(body))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

    assertThat(results.calls).isEmpty();
    assertThat(callbackEventCount()).isZero();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{}",
        "{\"reference\":\"PL-TOPUP-INVALID\",\"status\":\"SUCCESS\"}",
        "{\"eventId\":\"evt-invalid\",\"status\":\"SUCCESS\"}",
        "{\"eventId\":\"evt-invalid\",\"reference\":\"PL-TOPUP-INVALID\",\"status\":\"PENDING\"}",
        "{\"eventId\":\"evt-invalid\",\"reference\":\"PL-TOPUP-INVALID\",\"status\":\"SUCCESS\""
      })
  void invalidPayloadIsRejectedWithoutRecordingEventOrResolving(String body) throws Exception {
    mvc.perform(
            post(CALLBACKS).contentType(APPLICATION_JSON).header(TOKEN_HEADER, TOKEN).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

    assertThat(results.calls).isEmpty();
    assertThat(callbackEventCount()).isZero();
  }

  @Test
  void unknownReferenceReturns404AndIsRetainedForInvestigation() throws Exception {
    results.next = ResolutionResult.NOT_FOUND;

    mvc.perform(callback("evt-missing", "PL-TOPUP-MISSING", "SUCCESS", "TU-PL-TOPUP-MISSING", null))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"));

    assertThat(results.calls).hasSize(1);
    Map<String, Object> row = callbackEvent("evt-missing");
    assertThat(row.get("payment_reference")).isEqualTo("PL-TOPUP-MISSING");
    assertThat(row.get("processing_status")).isEqualTo("UNKNOWN");
    assertThat(row.get("processed_at")).isNotNull();
  }

  @Test
  void paymentConflictReturns409AndIsRecordedWithoutSecondResolution() throws Exception {
    results.next = ResolutionResult.CONFLICT;

    mvc.perform(
            callback("evt-conflict", "PL-TOPUP-CONFLICT", "SUCCESS", "TU-PL-TOPUP-CONFLICT", null))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CALLBACK_CONFLICT"));

    assertThat(results.calls).hasSize(1);
    Map<String, Object> row = callbackEvent("evt-conflict");
    assertThat(row.get("processing_status")).isEqualTo("CONFLICT");
    assertThat(row.get("result")).isEqualTo("CONFIRMED");
    assertThat(row.get("processed_at")).isNotNull();

    mvc.perform(
            callback("evt-conflict", "PL-TOPUP-CONFLICT", "SUCCESS", "TU-PL-TOPUP-CONFLICT", null))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CALLBACK_CONFLICT"));

    assertThat(results.calls).hasSize(1);
    assertThat(callbackEventCount()).isEqualTo(1);
    assertThat(callbackEvent("evt-conflict").get("processing_status")).isEqualTo("CONFLICT");
  }

  @Test
  void sameEventIdWithDifferentPayloadConflictsWithoutSecondResolution() throws Exception {
    mvc.perform(callback("evt-reused", "PL-TOPUP-REUSED", "SUCCESS", "TU-PL-TOPUP-REUSED", null))
        .andExpect(status().isOk());

    mvc.perform(
            callback(
                "evt-reused",
                "PL-TOPUP-REUSED",
                "FAILED",
                "TU-PL-TOPUP-REUSED",
                "PROVIDER_DECLINED"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CALLBACK_EVENT_CONFLICT"));

    assertThat(results.calls).hasSize(1);
    Map<String, Object> row = callbackEvent("evt-reused");
    assertThat(row.get("result")).isEqualTo("CONFIRMED");
    assertThat(row.get("processing_status")).isEqualTo("PROCESSED");
    assertThat(row.get("duplicate_count")).isEqualTo(0);
  }

  @Test
  void v9MigrationCreatesBillerAttemptsAndCallbackEventsWithExpectedConstraints() {
    List<String> tables =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = 'public' AND table_name IN ('biller_attempts', 'callback_events') "
                + "ORDER BY table_name",
            String.class);
    assertThat(tables).containsExactly("biller_attempts", "callback_events");

    List<String> attemptColumns =
        jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns "
                + "WHERE table_name = 'biller_attempts' ORDER BY ordinal_position",
            String.class);
    assertThat(attemptColumns)
        .containsExactly(
            "id",
            "payment_id",
            "attempt_number",
            "operation",
            "status",
            "normalized_outcome",
            "biller_reference",
            "response_code",
            "error_code",
            "normalized_response",
            "created_at",
            "started_at",
            "finished_at");

    List<String> callbackColumns =
        jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns "
                + "WHERE table_name = 'callback_events' ORDER BY ordinal_position",
            String.class);
    assertThat(callbackColumns)
        .containsExactly(
            "id",
            "biller_id",
            "payment_id",
            "event_key",
            "payment_reference",
            "result",
            "processing_status",
            "normalized_payload",
            "duplicate_count",
            "first_received_at",
            "last_received_at",
            "processed_at");

    List<String> indexes =
        jdbc.queryForList(
            "SELECT indexdef FROM pg_indexes WHERE tablename IN ('biller_attempts', 'callback_events')",
            String.class);
    assertThat(indexes)
        .anySatisfy(
            definition ->
                assertThat(definition)
                    .contains("UNIQUE")
                    .contains("payment_id")
                    .contains("attempt_number"))
        .anySatisfy(
            definition ->
                assertThat(definition)
                    .contains("UNIQUE")
                    .contains("biller_id")
                    .contains("event_key"));

    UUID eventId = UUID.randomUUID();
    insertCallbackEvent(eventId, "evt-schema");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> insertCallbackEvent(UUID.randomUUID(), "evt-schema"))
        .isInstanceOf(DataAccessException.class);
  }

  private void insertCallbackEvent(UUID id, String eventKey) {
    jdbc.update(
        """
        INSERT INTO callback_events (
            id, biller_id, event_key, payment_reference, result, processing_status,
            duplicate_count, first_received_at, last_received_at)
        VALUES (?, ?, ?, 'PL-SCHEMA', 'CONFIRMED', 'PROCESSED', 0, now(), now())
        """,
        id,
        TOPUPNET_ID,
        eventKey);
  }

  private MockHttpServletRequestBuilder callback(
      String eventId, String reference, String status, String providerRef, String reasonCode) {
    return post(CALLBACKS)
        .contentType(APPLICATION_JSON)
        .header(TOKEN_HEADER, TOKEN)
        .content(body(eventId, reference, status, providerRef, reasonCode));
  }

  private static String body(
      String eventId, String reference, String status, String providerRef, String reasonCode) {
    List<String> fields = new ArrayList<>();
    fields.add("\"eventId\":\"" + eventId + "\"");
    fields.add("\"reference\":\"" + reference + "\"");
    fields.add("\"status\":\"" + status + "\"");
    if (providerRef != null) {
      fields.add("\"providerRef\":\"" + providerRef + "\"");
    }
    if (reasonCode != null) {
      fields.add("\"reasonCode\":\"" + reasonCode + "\"");
    }
    return "{" + String.join(",", fields) + "}";
  }

  private Map<String, Object> callbackEvent(String eventKey) {
    return jdbc.queryForMap("SELECT * FROM callback_events WHERE event_key = ?", eventKey);
  }

  private int callbackEventCount() {
    return jdbc.queryForObject("SELECT count(*) FROM callback_events", Integer.class);
  }

  @TestConfiguration
  static class Fakes {

    @Bean
    @Primary
    FakePaymentResult paymentResult() {
      return new FakePaymentResult();
    }

    @Bean
    AdjustableClock testClock() {
      return new AdjustableClock(NOW);
    }
  }

  static final class FakePaymentResult implements PaymentResultPort {
    final List<ResolveCall> calls = new CopyOnWriteArrayList<>();
    volatile ResolutionResult next = ResolutionResult.APPLIED;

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

  static final class AdjustableClock extends Clock {
    private volatile Instant instant;

    AdjustableClock(Instant initial) {
      this.instant = initial;
    }

    void set(Instant value) {
      this.instant = value;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
