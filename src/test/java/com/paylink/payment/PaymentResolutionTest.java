package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
      "paylink.payments.dispatch-deadline=42s",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class PaymentResolutionTest {

  private static final AtomicInteger SEQUENCE = new AtomicInteger();
  private static final FailureReason REFUSAL =
      new FailureReason("AMOUNT_EXCEEDS_BILL", "Payment exceeds the bill amount.");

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
  @Autowired private PaymentResultPort results;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-RESOLUTION-1"));
  }

  @Test
  void confirmedViaCallbackCapturesOnceAndReplaysAsDuplicateOrConflict() throws Exception {
    PaymentFixture fixture = sentPayment();

    ResolutionResult first =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-confirm-1",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, first);
    Map<String, Object> payment = payment(fixture.paymentId());
    List<Map<String, Object>> history = history(fixture.paymentId());
    Map<String, Object> hold =
        jdbc.queryForMap(
            "SELECT status, resolution_transaction_id FROM wallet_holds WHERE payment_id = ?",
            fixture.paymentId());
    UUID captureJournal = journalId(fixture.paymentId() + ":CAPTURE");

    ResolutionResult replay =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-confirm-1",
            Optional.empty());
    ResolutionResult sameOutcomeNewKey =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.STATUS_QUERY,
            "sq-confirm-2",
            Optional.empty());
    ResolutionResult sameKeyConflict =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.REFUSED,
            ResolutionSource.CALLBACK,
            "cb-confirm-1",
            Optional.of(REFUSAL));
    ResolutionResult newKeyConflict =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.REFUSED,
            ResolutionSource.SETTLEMENT,
            "st-conflict-3",
            Optional.of(REFUSAL));
    ResolutionResult wrongBiller =
        results.resolve(
            "AQUACO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-wrong-4",
            Optional.empty());
    ResolutionResult unknown =
        results.resolve(
            "ELECTROCO",
            "PL-UNKNOWN-RESOLUTION",
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-unknown-5",
            Optional.empty());

    assertAll(
        () -> assertEquals(ResolutionResult.DUPLICATE, replay),
        () -> assertEquals(ResolutionResult.DUPLICATE, sameOutcomeNewKey),
        () -> assertEquals(ResolutionResult.CONFLICT, sameKeyConflict),
        () -> assertEquals(ResolutionResult.CONFLICT, newKeyConflict),
        () -> assertEquals(ResolutionResult.NOT_FOUND, wrongBiller),
        () -> assertEquals(ResolutionResult.NOT_FOUND, unknown),
        () -> assertEquals("Completed", payment.get("status")),
        () -> assertNull(payment.get("failure_code")),
        () -> assertNull(payment.get("failure_reason")),
        () -> assertNotNull(payment.get("finalized_at")),
        () -> assertEquals(4, history.size()),
        () -> assertEquals(4, history.get(3).get("sequence_number")),
        () -> assertEquals("SentToBiller", history.get(3).get("previous_state")),
        () -> assertEquals("Completed", history.get(3).get("new_state")),
        () -> assertEquals("PAYMENT_COMPLETED", history.get(3).get("event")),
        () -> assertNull(history.get(3).get("actor_account_id")),
        () -> assertEquals("CAPTURED", hold.get("status")),
        () -> assertNotNull(captureJournal),
        () -> assertEquals(captureJournal, hold.get("resolution_transaction_id")),
        () -> assertNotNull(captureJournal),
        () -> assertEquals(2, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(1, journalCountByKey(fixture.paymentId() + ":CAPTURE")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals("SYSTEM", auditActorType("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(captureJournal, auditJournalId("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", fixture.paymentId())),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));
    assertEquals(4, history(fixture.paymentId()).size());
    assertEquals(2, paymentJournalCount(fixture.paymentId()));
  }

  @Test
  void confirmedWithAgentCommissionCreditsAgentOnceAndStoresCommissionTransaction()
      throws Exception {
    PaymentFixture fixture = sentPayment();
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

    ResolutionResult first =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-commission-1",
            Optional.empty());
    UUID commissionJournal = journalId(fixture.paymentId() + ":COMMISSION");
    Map<String, Object> payment = payment(fixture.paymentId());
    ResolutionResult replay =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-commission-1",
            Optional.empty());

    assertAll(
        () -> assertEquals(ResolutionResult.APPLIED, first),
        () -> assertEquals(ResolutionResult.DUPLICATE, replay),
        () -> assertEquals("Completed", payment.get("status")),
        () -> assertNotNull(commissionJournal),
        () -> assertEquals(commissionJournal, payment.get("commission_transaction_id")),
        () -> assertNotNull(payment.get("commission_credited_at")),
        () -> assertEquals(3, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(1, journalCountByKey(fixture.paymentId() + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(1, auditCount("COMMISSION_POSTED", fixture.paymentId())),
        () ->
            assertEquals(
                commissionJournal, auditJournalId("COMMISSION_POSTED", fixture.paymentId())),
        () ->
            assertThat(balance(agent.walletId(), "WALLET_AVAILABLE")).isEqualByComparingTo("1.00"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));
    assertEquals(3, paymentJournalCount(fixture.paymentId()));
  }

  @Test
  void refusedViaCallbackRecordsFailedThenRefundedAndRetainsReason() throws Exception {
    PaymentFixture fixture = sentPayment();

    ResolutionResult first =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.REFUSED,
            ResolutionSource.CALLBACK,
            "cb-refuse-1",
            Optional.of(REFUSAL));
    assertEquals(ResolutionResult.APPLIED, first);
    Map<String, Object> payment = payment(fixture.paymentId());
    List<Map<String, Object>> history = history(fixture.paymentId());
    Map<String, Object> hold =
        jdbc.queryForMap(
            "SELECT status, resolution_transaction_id FROM wallet_holds WHERE payment_id = ?",
            fixture.paymentId());
    UUID releaseJournal = journalId(fixture.paymentId() + ":RELEASE");

    ResolutionResult replay =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.REFUSED,
            ResolutionSource.CALLBACK,
            "cb-refuse-1",
            Optional.of(REFUSAL));
    ResolutionResult sameOutcomeNewKey =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.REFUSED,
            ResolutionSource.STATUS_QUERY,
            "sq-refuse-2",
            Optional.of(REFUSAL));
    ResolutionResult sameKeyConflict =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-refuse-1",
            Optional.empty());
    ResolutionResult newKeyConflict =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.SETTLEMENT,
            "st-conflict-4",
            Optional.empty());

    assertAll(
        () -> assertEquals(ResolutionResult.DUPLICATE, replay),
        () -> assertEquals(ResolutionResult.DUPLICATE, sameOutcomeNewKey),
        () -> assertEquals(ResolutionResult.CONFLICT, sameKeyConflict),
        () -> assertEquals(ResolutionResult.CONFLICT, newKeyConflict),
        () -> assertEquals("Refunded", payment.get("status")),
        () -> assertEquals(REFUSAL.code(), payment.get("failure_code")),
        () -> assertEquals(REFUSAL.message(), payment.get("failure_reason")),
        () -> assertNotNull(payment.get("finalized_at")),
        () -> assertEquals(5, history.size()),
        () -> assertEquals(4, history.get(3).get("sequence_number")),
        () -> assertEquals("SentToBiller", history.get(3).get("previous_state")),
        () -> assertEquals("Failed", history.get(3).get("new_state")),
        () -> assertEquals("PAYMENT_FAILED", history.get(3).get("event")),
        () -> assertEquals(REFUSAL.message(), history.get(3).get("reason")),
        () -> assertEquals(5, history.get(4).get("sequence_number")),
        () -> assertEquals("Failed", history.get(4).get("previous_state")),
        () -> assertEquals("Refunded", history.get(4).get("new_state")),
        () -> assertEquals("PAYMENT_REFUNDED", history.get(4).get("event")),
        () -> assertEquals(REFUSAL.message(), history.get(4).get("reason")),
        () -> assertEquals("RELEASED", hold.get("status")),
        () -> assertNotNull(releaseJournal),
        () -> assertEquals(releaseJournal, hold.get("resolution_transaction_id")),
        () -> assertEquals(2, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(1, journalCountByKey(fixture.paymentId() + ":RELEASE")),
        () -> assertEquals(1, auditCount("HOLD_RELEASED", fixture.paymentId())),
        () -> assertEquals(REFUSAL.message(), auditReason("HOLD_RELEASED", fixture.paymentId())),
        () -> assertEquals(releaseJournal, auditJournalId("HOLD_RELEASED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", fixture.paymentId())),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));
    assertEquals(5, history(fixture.paymentId()).size());
    assertEquals(2, paymentJournalCount(fixture.paymentId()));
  }

  @Test
  void unknownPaymentCanBeResolvedAsConfirmedOrRefused() throws Exception {
    PaymentFixture confirmed = sentPayment();
    markUnknown(confirmed.paymentId());
    ResolutionResult confirmedResult =
        results.resolve(
            "ELECTROCO",
            confirmed.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.STATUS_QUERY,
            "sq-unknown-1",
            Optional.empty());
    Map<String, Object> confirmedPayment = payment(confirmed.paymentId());
    List<Map<String, Object>> confirmedHistory = history(confirmed.paymentId());

    PaymentFixture refused = sentPayment();
    markUnknown(refused.paymentId());
    ResolutionResult refusedResult =
        results.resolve(
            "ELECTROCO",
            refused.reference(),
            FinalOutcome.REFUSED,
            ResolutionSource.SETTLEMENT,
            "st-unknown-1",
            Optional.of(REFUSAL));
    Map<String, Object> refusedPayment = payment(refused.paymentId());
    List<Map<String, Object>> refusedHistory = history(refused.paymentId());

    assertAll(
        () -> assertEquals(ResolutionResult.APPLIED, confirmedResult),
        () -> assertEquals("Completed", confirmedPayment.get("status")),
        () -> assertEquals(5, confirmedHistory.size()),
        () -> assertEquals("Unknown", confirmedHistory.get(3).get("new_state")),
        () -> assertEquals("Unknown", confirmedHistory.get(4).get("previous_state")),
        () -> assertEquals("Completed", confirmedHistory.get(4).get("new_state")),
        () -> assertEquals("PAYMENT_COMPLETED", confirmedHistory.get(4).get("event")),
        () -> assertEquals(ResolutionResult.APPLIED, refusedResult),
        () -> assertEquals("Refunded", refusedPayment.get("status")),
        () -> assertEquals(REFUSAL.code(), refusedPayment.get("failure_code")),
        () -> assertEquals(REFUSAL.message(), refusedPayment.get("failure_reason")),
        () -> assertEquals(6, refusedHistory.size()),
        () -> assertEquals("Unknown", refusedHistory.get(4).get("previous_state")),
        () -> assertEquals("Failed", refusedHistory.get(4).get("new_state")),
        () -> assertEquals("PAYMENT_FAILED", refusedHistory.get(4).get("event")),
        () -> assertEquals("Failed", refusedHistory.get(5).get("previous_state")),
        () -> assertEquals("Refunded", refusedHistory.get(5).get("new_state")),
        () -> assertEquals("PAYMENT_REFUNDED", refusedHistory.get(5).get("event")),
        () ->
            assertThat(balance(confirmed.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"),
        () ->
            assertThat(balance(refused.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"),
        () ->
            assertThat(balance(refused.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));
  }

  @Test
  void rejectedPaymentConflictsAndUnknownOrWrongBillerIsNotFound() throws Exception {
    Customer customer = registerCustomer();
    UUID quoteId = inquire(customer);
    Response rejected = postPayment(customer, "resolution-pay-rejected", quoteBody(quoteId));
    assertEquals(422, rejected.status(), rejected.body());
    String rejectedReference =
        json.readTree(rejected.body()).required("paymentReference").asString();
    UUID rejectedId =
        jdbc.queryForObject(
            "SELECT id FROM payments WHERE reference = ?", UUID.class, rejectedReference);

    ResolutionResult rejectedResolution =
        results.resolve(
            "ELECTROCO",
            rejectedReference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-rejected-1",
            Optional.empty());

    PaymentFixture sent = sentPayment();
    ResolutionResult wrongBiller =
        results.resolve(
            "AQUACO",
            sent.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-wrong-biller-1",
            Optional.empty());
    ResolutionResult missing =
        results.resolve(
            "ELECTROCO",
            "PL-NOT-FOUND-RESOLUTION",
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-missing-1",
            Optional.empty());

    assertAll(
        () -> assertEquals(ResolutionResult.CONFLICT, rejectedResolution),
        () -> assertEquals("Rejected", payment(rejectedId).get("status")),
        () -> assertEquals(2, history(rejectedId).size()),
        () -> assertEquals(0, paymentJournalCount(rejectedId)),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", rejectedId)),
        () -> assertEquals(ResolutionResult.NOT_FOUND, wrongBiller),
        () -> assertEquals("SentToBiller", payment(sent.paymentId()).get("status")),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", sent.paymentId())),
        () -> assertEquals(ResolutionResult.NOT_FOUND, missing));
  }

  @Test
  void concurrentCallbackAndStatusQueryApplyConfirmationOnce() throws Exception {
    PaymentFixture fixture = sentPayment();
    CyclicBarrier start = new CyclicBarrier(2);
    Callable<ResolutionResult> callback =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return results.resolve(
              "ELECTROCO",
              fixture.reference(),
              FinalOutcome.CONFIRMED,
              ResolutionSource.CALLBACK,
              "race-callback",
              Optional.empty());
        };
    Callable<ResolutionResult> statusQuery =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return results.resolve(
              "ELECTROCO",
              fixture.reference(),
              FinalOutcome.CONFIRMED,
              ResolutionSource.STATUS_QUERY,
              "race-status-query",
              Optional.empty());
        };

    var callers = Executors.newVirtualThreadPerTaskExecutor();
    ResolutionResult first;
    ResolutionResult second;
    try {
      var firstFuture = callers.submit(callback);
      var secondFuture = callers.submit(statusQuery);
      first = firstFuture.get(15, TimeUnit.SECONDS);
      second = secondFuture.get(15, TimeUnit.SECONDS);
    } finally {
      callers.shutdownNow();
    }

    ResolutionResult firstResult = first;
    ResolutionResult secondResult = second;
    assertAll(
        () ->
            assertEquals(
                Set.of(ResolutionResult.APPLIED, ResolutionResult.DUPLICATE),
                Set.of(firstResult, secondResult)),
        () -> assertEquals("Completed", payment(fixture.paymentId()).get("status")),
        () -> assertEquals(4, history(fixture.paymentId()).size()),
        () -> assertEquals(2, paymentJournalCount(fixture.paymentId())),
        () -> assertEquals(1, journalCountByKey(fixture.paymentId() + ":CAPTURE")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", fixture.paymentId())),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(fixture.customer().walletId(), "WALLET_HELD"))
                .isEqualByComparingTo("0.00"));
  }

  private PaymentFixture sentPayment() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "resolution-fund-1");
    UUID quoteId = inquire(customer);
    Response response = postPayment(customer, "resolution-pay-1", quoteBody(quoteId));
    assertEquals(202, response.status(), response.body());
    String reference = json.readTree(response.body()).required("reference").asString();
    Map<String, Object> row =
        jdbc.queryForMap("SELECT id, status FROM payments WHERE reference = ?", reference);
    assertEquals("SentToBiller", row.get("status"));
    return new PaymentFixture(customer, (UUID) row.get("id"), reference);
  }

  private void markUnknown(UUID paymentId) {
    int updated =
        jdbc.update(
            """
            UPDATE payments
            SET status = 'Unknown', next_query_at = CURRENT_TIMESTAMP + INTERVAL '1 minute',
                version = version + 1, updated_at = CURRENT_TIMESTAMP
            WHERE id = ? AND status = 'SentToBiller'
            """,
            paymentId);
    assertEquals(1, updated);
    int next =
        jdbc.queryForObject(
            """
            SELECT COALESCE(MAX(sequence_number), 0) + 1
            FROM payment_status_history WHERE payment_id = ?
            """,
            Integer.class,
            paymentId);
    jdbc.update(
        """
        INSERT INTO payment_status_history (
            payment_id, actor_account_id, sequence_number, previous_state, new_state,
            event, reason, occurred_at)
        VALUES (?, NULL, ?, 'SentToBiller', 'Unknown', 'PAYMENT_TIMEOUT',
                'Biller did not answer before the dispatch deadline', CURRENT_TIMESTAMP)
        """,
        paymentId,
        next);
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "resolution.customer." + sequence + "@example.test";
    String phone = String.format("012%08d", 60000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Resolution Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                "Resolution-Test!23"))))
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

  private Map<String, Object> payment(UUID paymentId) {
    return jdbc.queryForMap(
        """
        SELECT status, failure_code, failure_reason, finalized_at,
               commission_transaction_id, commission_credited_at
        FROM payments WHERE id = ?
        """,
        paymentId);
  }

  private List<Map<String, Object>> history(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT sequence_number, previous_state, new_state, event, reason, actor_account_id
        FROM payment_status_history WHERE payment_id = ? ORDER BY sequence_number
        """,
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

  private int journalCountByKey(String operationKey) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE operation_key = ?",
        Integer.class,
        operationKey);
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

  private String auditActorType(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT actor_type FROM audit_events WHERE action = ? AND subject_id = ?",
        String.class,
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

  private record Customer(UUID accountId, UUID walletId, RequestPostProcessor principal) {}

  private record PaymentFixture(Customer customer, UUID paymentId, String reference) {}

  private record Response(int status, String body) {}
}
