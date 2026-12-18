package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import com.paylink.payment.domain.PaymentUnknownRetryService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    properties = {
      "paylink.payments.retry-worker-enabled=false",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Import(UnknownRetryTest.ClockConfig.class)
@Testcontainers
class UnknownRetryTest {

  private static final Instant START = Instant.parse("2026-12-18T10:00:00Z");
  private static final AtomicInteger SEQUENCE = new AtomicInteger();

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void configureDatasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private AdjustableClock clock;
  @Autowired private PaymentUnknownRetryService retries;
  @Autowired private PaymentResultPort results;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    // Tests share one database and the worker scans all due payments, so clear
    // leftover retry times from earlier tests; this test's payment sets its own.
    jdbc.update("UPDATE payments SET next_query_at = NULL");
    clock.set(START);
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-ACC-1"));
  }

  @Test
  void beforeDeadlineStaysSentToBillerAndAtDeadlineBecomesUnknownKeepingHold() throws Exception {
    PaymentFixture fixture = admitSentPayment();

    assertEquals(0, retries.runOnce());
    assertEquals("SentToBiller", paymentRow(fixture.reference()).get("status"));
    clock.set(START.plusSeconds(9));
    assertEquals(0, retries.runOnce());
    assertEquals("SentToBiller", paymentRow(fixture.reference()).get("status"));

    clock.set(START.plusSeconds(10));
    assertEquals(1, retries.runOnce());

    Map<String, Object> payment = paymentRow(fixture.reference());
    List<Map<String, Object>> history = history(fixture.paymentId());
    Map<String, Object> hold = hold(fixture.paymentId());
    List<Map<String, Object>> attempts = attempts(fixture.paymentId());
    Instant nextQuery = instant(payment.get("next_query_at"));
    assertAll(
        () -> assertEquals("Unknown", payment.get("status")),
        () -> assertEquals("EL-ACC-1", payment.get("biller_reference")),
        () -> assertEquals(0, payment.get("query_retry_count")),
        () -> assertEquals(START.plusSeconds(70), nextQuery),
        () -> assertNull(payment.get("failure_code")),
        () -> assertNull(payment.get("failure_reason")),
        () -> assertNull(payment.get("finalized_at")),
        () -> assertEquals(4, history.size()),
        () -> assertEquals(4, history.get(3).get("sequence_number")),
        () -> assertEquals("SentToBiller", history.get(3).get("previous_state")),
        () -> assertEquals("Unknown", history.get(3).get("new_state")),
        () -> assertEquals("PAYMENT_TIMEOUT", history.get(3).get("event")),
        () -> assertNull(history.get(3).get("actor_account_id")),
        () -> assertFalse(((String) history.get(3).get("reason")).isBlank()),
        () -> assertEquals("HELD", hold.get("status")),
        () -> assertNull(hold.get("resolution_transaction_id")),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("352.50"),
        () -> assertEquals(1, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(1, auditCount("HOLD_RESERVED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", fixture.paymentId())),
        () -> assertEquals(1, attempts.size()),
        () -> assertEquals("SUBMIT", attempts.getFirst().get("operation")));
    verify(billers, never()).queryStatus(any());
  }

  @Test
  void nonFinalStatusQueriesRunAtOneFiveFifteenMinutesThenStopKeepingHold() throws Exception {
    PaymentFixture fixture = admitSentPayment();
    when(billers.queryStatus(any()))
        .thenReturn(BillerResult.noFinalResult("STILL_PENDING", "Biller has no final result"));
    clock.set(START.plusSeconds(10));
    assertEquals(1, retries.runOnce());
    Instant unknownAt = START.plusSeconds(10);

    clock.set(unknownAt.plusSeconds(60));
    assertEquals(1, retries.runOnce());
    ArgumentCaptor<BillerStatusQuery> query = ArgumentCaptor.forClass(BillerStatusQuery.class);
    verify(billers, times(1)).queryStatus(query.capture());
    BillerStatusQuery firstQuery = query.getValue();
    Map<String, Object> firstRetry = paymentRow(fixture.reference());
    List<Map<String, Object>> firstAttempts = attempts(fixture.paymentId());
    assertAll(
        () -> assertEquals("ELECTROCO", firstQuery.billerCode()),
        () -> assertEquals(fixture.paymentId(), firstQuery.paymentId()),
        () -> assertEquals(fixture.reference(), firstQuery.paymentReference()),
        () -> assertEquals(Optional.of("EL-ACC-1"), firstQuery.billerReference()),
        () -> assertEquals("Unknown", firstRetry.get("status")),
        () -> assertEquals(1, firstRetry.get("query_retry_count")),
        () -> assertEquals(unknownAt.plusSeconds(300), instant(firstRetry.get("next_query_at"))),
        () -> assertEquals("HELD", hold(fixture.paymentId()).get("status")),
        () -> assertEquals(2, firstAttempts.size()),
        () -> assertEquals("STATUS_QUERY", firstAttempts.get(1).get("operation")),
        () -> assertEquals("COMPLETED", firstAttempts.get(1).get("status")),
        () -> assertEquals("NO_FINAL_RESULT", firstAttempts.get(1).get("normalized_outcome")),
        () -> assertEquals("STILL_PENDING", firstAttempts.get(1).get("error_code")));

    clock.set(unknownAt.plusSeconds(300));
    assertEquals(1, retries.runOnce());
    verify(billers, times(2)).queryStatus(any());
    Map<String, Object> secondRetry = paymentRow(fixture.reference());
    assertEquals(2, secondRetry.get("query_retry_count"));
    assertEquals(unknownAt.plusSeconds(900), instant(secondRetry.get("next_query_at")));
    assertEquals(3, attempts(fixture.paymentId()).size());
    assertEquals("HELD", hold(fixture.paymentId()).get("status"));

    clock.set(unknownAt.plusSeconds(900));
    assertEquals(1, retries.runOnce());
    verify(billers, times(3)).queryStatus(any());
    Map<String, Object> exhausted = paymentRow(fixture.reference());
    List<Map<String, Object>> exhaustedAttempts = attempts(fixture.paymentId());
    assertAll(
        () -> assertEquals("Unknown", exhausted.get("status")),
        () -> assertEquals(3, exhausted.get("query_retry_count")),
        () -> assertNull(exhausted.get("next_query_at")),
        () -> assertEquals(4, exhaustedAttempts.size()),
        () -> assertEquals("STATUS_QUERY", exhaustedAttempts.get(3).get("operation")),
        () -> assertEquals("NO_FINAL_RESULT", exhaustedAttempts.get(3).get("normalized_outcome")),
        () -> assertEquals("HELD", hold(fixture.paymentId()).get("status")),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("352.50"),
        () -> assertEquals(1, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", fixture.paymentId())));

    clock.set(unknownAt.plusSeconds(3600));
    assertEquals(0, retries.runOnce());
    verify(billers, times(3)).queryStatus(any());
    assertEquals("Unknown", paymentRow(fixture.reference()).get("status"));
    assertEquals(4, attempts(fixture.paymentId()).size());

    ResolutionResult callback =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-after-retries",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, callback);
    assertAll(
        () -> assertEquals("Completed", paymentRow(fixture.reference()).get("status")),
        () -> assertEquals("CAPTURED", hold(fixture.paymentId()).get("status")),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"),
        () -> assertEquals(2, paymentJournalCount(fixture.paymentId())));
  }

  @Test
  void finalStatusQueryConfirmsAndPaysCommissionOnce() throws Exception {
    PaymentFixture fixture = admitSentPayment();
    Customer agent = registerCustomer();
    jdbc.update("UPDATE accounts SET account_type = 'AGENT' WHERE id = ?", agent.accountId());
    jdbc.update(
        """
        UPDATE payments
        SET commission_agent_account_id = ?, commission_rate = 0.40, commission_amount = 1.00
        WHERE id = ?
        """,
        agent.accountId(),
        fixture.paymentId());
    when(billers.queryStatus(any())).thenReturn(BillerResult.confirmed("EL-FINAL-1"));
    clock.set(START.plusSeconds(10));
    assertEquals(1, retries.runOnce());
    Instant unknownAt = START.plusSeconds(10);

    clock.set(unknownAt.plusSeconds(60));
    assertEquals(1, retries.runOnce());
    verify(billers, times(1)).queryStatus(any());
    Map<String, Object> payment = paymentRow(fixture.reference());
    List<Map<String, Object>> history = history(fixture.paymentId());
    List<Map<String, Object>> attempts = attempts(fixture.paymentId());
    UUID commissionJournal = journalId(fixture.paymentId() + ":COMMISSION");
    assertAll(
        () -> assertEquals("Completed", payment.get("status")),
        () -> assertNull(payment.get("failure_code")),
        () -> assertNotNull(payment.get("finalized_at")),
        () -> assertNull(payment.get("next_query_at")),
        () -> assertEquals(1, payment.get("query_retry_count")),
        () -> assertNotNull(commissionJournal),
        () -> assertEquals(commissionJournal, payment.get("commission_transaction_id")),
        () -> assertNotNull(payment.get("commission_credited_at")),
        () -> assertEquals("CAPTURED", hold(fixture.paymentId()).get("status")),
        () -> assertEquals(5, history.size()),
        () -> assertEquals("Unknown", history.get(3).get("new_state")),
        () -> assertEquals("Unknown", history.get(4).get("previous_state")),
        () -> assertEquals("Completed", history.get(4).get("new_state")),
        () -> assertEquals("PAYMENT_COMPLETED", history.get(4).get("event")),
        () -> assertEquals(3, attempts.size()),
        () -> assertEquals("STATUS_QUERY", attempts.get(1).get("operation")),
        () -> assertEquals("CONFIRMED", attempts.get(1).get("normalized_outcome")),
        () -> assertEquals("EL-FINAL-1", attempts.get(1).get("biller_reference")),
        () -> assertEquals("RESOLUTION", attempts.get(2).get("operation")),
        () -> assertEquals("CONFIRMED", attempts.get(2).get("normalized_outcome")),
        () -> assertEquals(3, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(1, auditCount("COMMISSION_POSTED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", fixture.paymentId())),
        () ->
            assertThat(balance(agent.walletId(), "WALLET_AVAILABLE")).isEqualByComparingTo("1.00"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));

    clock.set(unknownAt.plusSeconds(3600));
    assertEquals(0, retries.runOnce());
    verify(billers, times(1)).queryStatus(any());
    assertEquals("Completed", paymentRow(fixture.reference()).get("status"));
    assertEquals(3, paymentJournalCount(fixture.paymentId()));
    assertThat(balance(agent.walletId(), "WALLET_AVAILABLE")).isEqualByComparingTo("1.00");
  }

  @Test
  void finalStatusQueryRefusesAndRefundsOnceWithReason() throws Exception {
    PaymentFixture fixture = admitSentPayment();
    when(billers.queryStatus(any()))
        .thenReturn(BillerResult.refused("PROVIDER_DECLINED", "Biller refused the payment."));
    clock.set(START.plusSeconds(10));
    assertEquals(1, retries.runOnce());
    Instant unknownAt = START.plusSeconds(10);

    clock.set(unknownAt.plusSeconds(60));
    assertEquals(1, retries.runOnce());
    verify(billers, times(1)).queryStatus(any());
    Map<String, Object> payment = paymentRow(fixture.reference());
    List<Map<String, Object>> history = history(fixture.paymentId());
    List<Map<String, Object>> attempts = attempts(fixture.paymentId());
    UUID releaseJournal = journalId(fixture.paymentId() + ":RELEASE");
    assertAll(
        () -> assertEquals("Refunded", payment.get("status")),
        () -> assertEquals("PROVIDER_DECLINED", payment.get("failure_code")),
        () -> assertEquals("Biller refused the payment.", payment.get("failure_reason")),
        () -> assertNotNull(payment.get("finalized_at")),
        () -> assertNull(payment.get("next_query_at")),
        () -> assertEquals("RELEASED", hold(fixture.paymentId()).get("status")),
        () -> assertNotNull(releaseJournal),
        () ->
            assertEquals(
                releaseJournal, hold(fixture.paymentId()).get("resolution_transaction_id")),
        () -> assertEquals(6, history.size()),
        () -> assertEquals("Unknown", history.get(3).get("new_state")),
        () -> assertEquals("Unknown", history.get(4).get("previous_state")),
        () -> assertEquals("Failed", history.get(4).get("new_state")),
        () -> assertEquals("PAYMENT_FAILED", history.get(4).get("event")),
        () -> assertEquals("Biller refused the payment.", history.get(4).get("reason")),
        () -> assertEquals("Failed", history.get(5).get("previous_state")),
        () -> assertEquals("Refunded", history.get(5).get("new_state")),
        () -> assertEquals("PAYMENT_REFUNDED", history.get(5).get("event")),
        () -> assertEquals("Biller refused the payment.", history.get(5).get("reason")),
        () -> assertEquals(3, attempts.size()),
        () -> assertEquals("STATUS_QUERY", attempts.get(1).get("operation")),
        () -> assertEquals("REFUSED", attempts.get(1).get("normalized_outcome")),
        () -> assertEquals("RESOLUTION", attempts.get(2).get("operation")),
        () -> assertEquals("REFUSED", attempts.get(2).get("normalized_outcome")),
        () -> assertEquals(2, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(1, auditCount("HOLD_RELEASED", fixture.paymentId())),
        () ->
            assertEquals(
                "Biller refused the payment.", auditReason("HOLD_RELEASED", fixture.paymentId())),
        () -> assertEquals(releaseJournal, auditJournalId("HOLD_RELEASED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", fixture.paymentId())),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));

    clock.set(unknownAt.plusSeconds(3600));
    assertEquals(0, retries.runOnce());
    verify(billers, times(1)).queryStatus(any());
    assertEquals(2, paymentJournalCount(fixture.paymentId()));
    assertEquals("Refunded", paymentRow(fixture.reference()).get("status"));
  }

  @Test
  void callbackAfterTimeoutPreventsStatusQuery() throws Exception {
    PaymentFixture fixture = admitSentPayment();
    clock.set(START.plusSeconds(10));
    assertEquals(1, retries.runOnce());
    assertEquals("Unknown", paymentRow(fixture.reference()).get("status"));

    ResolutionResult callback =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-after-timeout",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, callback);
    assertEquals("Completed", paymentRow(fixture.reference()).get("status"));

    clock.set(START.plusSeconds(70));
    assertEquals(0, retries.runOnce());
    verify(billers, never()).queryStatus(any());
    assertEquals("Completed", paymentRow(fixture.reference()).get("status"));
    assertAll(
        () -> assertEquals(2, attempts(fixture.paymentId()).size()),
        () -> assertEquals("SUBMIT", attempts(fixture.paymentId()).get(0).get("operation")),
        () -> assertEquals("RESOLUTION", attempts(fixture.paymentId()).get(1).get("operation")),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));
  }

  private PaymentFixture admitSentPayment() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "retry-fund-1");
    UUID quoteId = inquire(customer);
    Response response = postPayment(customer, "retry-pay-1", quoteBody(quoteId));
    assertEquals(202, response.status(), response.body());
    String reference = json.readTree(response.body()).required("reference").asString();
    Map<String, Object> row = paymentRow(reference);
    assertEquals("SentToBiller", row.get("status"));
    assertEquals("EL-ACC-1", row.get("biller_reference"));
    assertEquals(START.plusSeconds(10), instant(row.get("next_query_at")));
    return new PaymentFixture(customer, (UUID) row.get("id"), reference);
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "retry.customer." + sequence + "@example.test";
    String phone = String.format("012%08d", 70000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Retry Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                "Retry-Test!23"))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
    JsonNode account = json.readTree(response.getContentAsByteArray());
    UUID accountId = UUID.fromString(account.required("accountId").asString());
    UUID walletId = UUID.fromString(account.required("walletId").asString());
    RequestPostProcessor principal =
        request -> {
          request.setUserPrincipal(accountId::toString);
          request.addUserRole("CUSTOMER");
          return request;
        };
    return new Customer(accountId, walletId, principal);
  }

  private void fund(Customer customer, String amount, String key) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/wallet/topups/card")
                    .with(customer.principal())
                    .header("Idempotency-Key", key)
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of("amount", amount, "paymentToken", "demo-approved"))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
  }

  private UUID inquire(Customer customer) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/bill-inquiries")
                    .with(customer.principal())
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                         "inputs":{"meter_number":"1000000001"}}
                        """))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    JsonNode body = json.readTree(response.getContentAsByteArray());
    return UUID.fromString(body.required("quoteId").asString());
  }

  private Response postPayment(Customer customer, String key, String body) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/payments")
                    .with(customer.principal())
                    .header("Idempotency-Key", key)
                    .contentType(APPLICATION_JSON)
                    .content(body))
            .andReturn()
            .getResponse();
    return new Response(response.getStatus(), response.getContentAsString());
  }

  private String quoteBody(UUID quoteId) {
    return json.writeValueAsString(Map.of("quoteId", quoteId.toString()));
  }

  private Map<String, Object> paymentRow(String reference) {
    return jdbc.queryForMap(
        """
        SELECT id, status, next_query_at, query_retry_count, biller_reference, finalized_at,
               failure_code, failure_reason, commission_transaction_id, commission_credited_at
        FROM payments WHERE reference = ?
        """,
        reference);
  }

  private List<Map<String, Object>> history(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT sequence_number, previous_state, new_state, event, reason, actor_account_id
        FROM payment_status_history WHERE payment_id = ? ORDER BY sequence_number
        """,
        paymentId);
  }

  private List<Map<String, Object>> attempts(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT attempt_number, operation, status, normalized_outcome, biller_reference, error_code
        FROM biller_attempts WHERE payment_id = ? ORDER BY attempt_number
        """,
        paymentId);
  }

  private Map<String, Object> hold(UUID paymentId) {
    return jdbc.queryForMap(
        "SELECT status, resolution_transaction_id FROM wallet_holds WHERE payment_id = ?",
        paymentId);
  }

  private UUID journalId(String operationKey) {
    List<UUID> ids =
        jdbc.query(
            "SELECT id FROM ledger_transactions WHERE operation_key = ?",
            (rs, rowNum) -> rs.getObject("id", UUID.class),
            operationKey);
    return ids.isEmpty() ? null : ids.getFirst();
  }

  private int paymentJournalCount(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE payment_id = ?", Integer.class, paymentId);
  }

  private int auditCount(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE action = ? AND subject_id = ?",
        Integer.class,
        action,
        paymentId);
  }

  private String auditReason(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT reason FROM audit_events WHERE action = ? AND subject_id = ?",
        String.class,
        action,
        paymentId);
  }

  private UUID auditJournalId(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT ledger_transaction_id FROM audit_events WHERE action = ? AND subject_id = ?",
        UUID.class,
        action,
        paymentId);
  }

  private BigDecimal balance(UUID walletId, String accountKind) {
    return jdbc.queryForObject(
            """
            SELECT COALESCE(SUM(CASE WHEN e.entry_side = 'CREDIT' THEN e.amount ELSE -e.amount END), 0)
            FROM ledger_entries e
            JOIN ledger_accounts la ON la.id = e.ledger_account_id
            WHERE la.wallet_id = ? AND la.account_kind = ?
            """,
            BigDecimal.class,
            walletId,
            accountKind)
        .setScale(2);
  }

  private static Instant instant(Object value) {
    return value == null ? null : ((Timestamp) value).toInstant();
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class ClockConfig {
    @Bean
    AdjustableClock retryTestClock() {
      return new AdjustableClock(START);
    }
  }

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

  private record Customer(UUID accountId, UUID walletId, RequestPostProcessor principal) {}

  private record PaymentFixture(Customer customer, UUID paymentId, String reference) {}

  private record Response(int status, String body) {}
}
