package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-enabled=false",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class PaymentAdmissionApiTest {

  private static final String PAYMENTS = "/api/v1/payments";
  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String PASSWORD = "Admission-Test!23";
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final AtomicInteger SEQUENCE = new AtomicInteger();

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
    properties.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
  }

  @Test
  void successfulAdmissionHoldsTotalAndRecordsInitiatedThenFundsHeld() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "fund-success");
    UUID quoteId = inquire(customer);

    Response response = postPayment(customer.token(), "pay-success-01", quoteBody(quoteId));

    assertEquals(202, response.status(), response.body());
    JsonNode admitted = json.readTree(response.body());
    String reference = admitted.required("reference").asString();
    Map<String, Object> payment = singlePayment(customer.accountId());
    UUID paymentId = (UUID) payment.get("id");
    List<Map<String, Object>> history = history(paymentId);
    List<Map<String, Object>> holds =
        jdbc.queryForList(
            "SELECT payment_id, wallet_id, amount, status FROM wallet_holds WHERE wallet_id = ?",
            customer.walletId());
    Map<String, Object> idempotency =
        jdbc.queryForMap(
            """
            SELECT status, response_status, response_body, payment_id
            FROM idempotency_records
            WHERE initiator_account_id = ? AND operation = 'PAYMENT' AND idempotency_key = ?
            """,
            customer.accountId(),
            "pay-success-01");

    assertAll(
        () -> assertFalse(reference.isBlank()),
        () -> assertEquals("FundsHeld", admitted.required("status").asString()),
        () -> assertEquals("350.00", admitted.required("billAmount").asString()),
        () -> assertEquals("2.50", admitted.required("fee").asString()),
        () -> assertEquals("352.50", admitted.required("total").asString()),
        () -> assertEquals(1, paymentCount(customer.accountId())),
        () -> assertEquals(reference, payment.get("reference")),
        () -> assertEquals(customer.accountId(), payment.get("customer_account_id")),
        () -> assertEquals(customer.accountId(), payment.get("initiated_by_account_id")),
        () -> assertEquals(customer.walletId(), payment.get("funding_wallet_id")),
        () -> assertEquals(ELECTRICITY_SERVICE_ID, payment.get("service_id")),
        () -> assertEquals(quoteId, payment.get("bill_inquiry_id")),
        () ->
            assertEquals(
                "1000000001",
                json.readTree((String) payment.get("input_values"))
                    .required("meter_number")
                    .asString()),
        () -> assertNotNull(payment.get("fee_rule_id")),
        () -> assertNull(payment.get("promotion_rule_id")),
        () -> assertThat((BigDecimal) payment.get("bill_amount")).isEqualByComparingTo("350.00"),
        () -> assertThat((BigDecimal) payment.get("fee_amount")).isEqualByComparingTo("2.50"),
        () -> assertThat((BigDecimal) payment.get("total_amount")).isEqualByComparingTo("352.50"),
        () -> assertEquals("FundsHeld", payment.get("status")),
        () -> assertNull(payment.get("commission_agent_account_id")),
        () -> assertNull(payment.get("commission_rate")),
        () -> assertNull(payment.get("commission_amount")),
        () -> assertNull(payment.get("commission_transaction_id")),
        () -> assertNull(payment.get("commission_credited_at")),
        () -> assertEquals(2, history.size()),
        () -> assertEquals(1, history.get(0).get("sequence_number")),
        () -> assertNull(history.get(0).get("previous_state")),
        () -> assertEquals("Initiated", history.get(0).get("new_state")),
        () -> assertFalse(((String) history.get(0).get("event")).isBlank()),
        () -> assertEquals(customer.accountId(), history.get(0).get("actor_account_id")),
        () -> assertEquals(2, history.get(1).get("sequence_number")),
        () -> assertEquals("Initiated", history.get(1).get("previous_state")),
        () -> assertEquals("FundsHeld", history.get(1).get("new_state")),
        () -> assertFalse(((String) history.get(1).get("event")).isBlank()),
        () -> assertEquals(customer.accountId(), history.get(1).get("actor_account_id")),
        () -> assertEquals(1, holds.size()),
        () -> assertEquals(paymentId, holds.getFirst().get("payment_id")),
        () -> assertEquals(customer.walletId(), holds.getFirst().get("wallet_id")),
        () ->
            assertThat((BigDecimal) holds.getFirst().get("amount")).isEqualByComparingTo("352.50"),
        () -> assertEquals("HELD", holds.getFirst().get("status")),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("352.50"),
        () -> assertEquals("COMPLETED", idempotency.get("status")),
        () -> assertEquals(202, idempotency.get("response_status")),
        () -> assertNotNull(idempotency.get("response_body")),
        () -> assertEquals(paymentId, idempotency.get("payment_id")));
  }

  @Test
  void sameKeyReplayReturnsIdenticalResponseAndReservesOnce() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "fund-replay");
    UUID quoteId = inquire(customer);
    String body = quoteBody(quoteId);

    Response first = postPayment(customer.token(), "pay-replay-01", body);
    Response replay = postPayment(customer.token(), "pay-replay-01", body);

    assertAll(
        () -> assertEquals(202, first.status(), first.body()),
        () -> assertEquals(202, replay.status(), replay.body()),
        () -> assertEquals(json.readTree(first.body()), json.readTree(replay.body())),
        () -> assertEquals(1, paymentCount(customer.accountId())),
        () -> assertEquals(1, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("352.50"));
  }

  @Test
  void sameKeyWithDifferentQuoteConflictsAndReservesNothingMore() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "fund-conflict");
    UUID firstQuote = inquire(customer);
    UUID secondQuote = inquire(customer);

    Response first = postPayment(customer.token(), "pay-conflict-01", quoteBody(firstQuote));
    Response conflict = postPayment(customer.token(), "pay-conflict-01", quoteBody(secondQuote));

    assertAll(
        () -> assertEquals(202, first.status(), first.body()),
        () -> assertEquals(409, conflict.status(), conflict.body()),
        () ->
            assertEquals(
                "IDEMPOTENCY_CONFLICT", json.readTree(conflict.body()).required("code").asString()),
        () -> assertEquals(1, paymentCount(customer.accountId())),
        () -> assertEquals(1, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"));
  }

  @Test
  void missingKeyOrInvalidBodyReturns400AndPersistsNothing() throws Exception {
    Customer customer = registerCustomer();
    UUID quoteId = inquire(customer);
    String validBody = quoteBody(quoteId);

    Response missingKey = postPayment(customer.token(), null, validBody);
    Response blankKey = postPayment(customer.token(), "   ", validBody);
    Response missingQuote = postPayment(customer.token(), "pay-invalid-01", "{}");
    Response malformedBody = postPayment(customer.token(), "pay-invalid-02", "{");
    Response malformedQuote =
        postPayment(customer.token(), "pay-invalid-03", "{\"quoteId\":\"not-a-uuid\"}");

    assertAll(
        () -> assertValidationError(missingKey),
        () -> assertValidationError(blankKey),
        () -> assertValidationError(missingQuote),
        () -> assertValidationError(malformedBody),
        () -> assertValidationError(malformedQuote),
        () -> assertEquals(0, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () -> assertEquals(0, idempotencyCount(customer.accountId())));
  }

  @Test
  void unknownOrForeignQuoteReturns404AndPersistsNothing() throws Exception {
    Customer owner = registerCustomer();
    UUID ownerQuote = inquire(owner);
    Customer other = registerCustomer();

    Response unknown = postPayment(other.token(), "pay-unknown-01", quoteBody(UUID.randomUUID()));
    Response foreign = postPayment(other.token(), "pay-foreign-01", quoteBody(ownerQuote));

    assertAll(
        () -> assertNotFound(unknown),
        () -> assertNotFound(foreign),
        () -> assertEquals(0, paymentCount(other.accountId())),
        () -> assertEquals(0, holdCount(other.walletId())),
        () -> assertEquals(0, paymentCount(owner.accountId())),
        () -> assertEquals(0, holdCount(owner.walletId())));
  }

  @Test
  void expiredQuoteRequiresRequoteAndPersistsNothing() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "fund-expired");
    UUID quoteId = inquire(customer);
    jdbc.update(
        "UPDATE bill_inquiries SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 minute' WHERE id = ?",
        quoteId);

    Response response = postPayment(customer.token(), "pay-expired-01", quoteBody(quoteId));

    assertAll(
        () -> assertEquals(409, response.status(), response.body()),
        () ->
            assertEquals(
                "REQUOTE_REQUIRED", json.readTree(response.body()).required("code").asString()),
        () -> assertEquals(0, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"));
  }

  @Test
  void changedPriceRequiresRequoteAndPersistsNothing() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "fund-reprice");
    UUID quoteId = inquire(customer);
    jdbc.update(
        "UPDATE bill_inquiries SET fee_amount = 3.00, total_amount = 353.00 WHERE id = ?", quoteId);

    Response response = postPayment(customer.token(), "pay-reprice-01", quoteBody(quoteId));

    assertAll(
        () -> assertEquals(409, response.status(), response.body()),
        () ->
            assertEquals(
                "REQUOTE_REQUIRED", json.readTree(response.body()).required("code").asString()),
        () -> assertEquals(0, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"));
  }

  @Test
  void insufficientFundsRecordsRejectionAndReplaysIt() throws Exception {
    Customer customer = registerCustomer();
    UUID quoteId = inquire(customer);
    String body = quoteBody(quoteId);

    Response first = postPayment(customer.token(), "pay-nsf-01", body);
    Response replay = postPayment(customer.token(), "pay-nsf-01", body);

    assertEquals(422, first.status(), first.body());
    JsonNode error = json.readTree(first.body());
    String reference = error.required("paymentReference").asString();
    Map<String, Object> payment =
        jdbc.queryForMap(
            """
            SELECT id, reference, status, failure_code, failure_reason
            FROM payments WHERE customer_account_id = ?
            """,
            customer.accountId());
    UUID paymentId = (UUID) payment.get("id");
    List<Map<String, Object>> history = history(paymentId);
    Map<String, Object> idempotency =
        jdbc.queryForMap(
            """
            SELECT status, response_status, payment_id
            FROM idempotency_records
            WHERE initiator_account_id = ? AND operation = 'PAYMENT' AND idempotency_key = ?
            """,
            customer.accountId(),
            "pay-nsf-01");

    assertAll(
        () -> assertEquals("INSUFFICIENT_FUNDS", error.required("code").asString()),
        () -> assertFalse(error.required("message").asString().isBlank()),
        () -> assertFalse(reference.isBlank()),
        () -> assertEquals(422, replay.status(), replay.body()),
        () -> assertEquals(error, json.readTree(replay.body())),
        () -> assertEquals(1, paymentCount(customer.accountId())),
        () -> assertEquals(reference, payment.get("reference")),
        () -> assertEquals("Rejected", payment.get("status")),
        () -> assertEquals("INSUFFICIENT_FUNDS", payment.get("failure_code")),
        () -> assertNotNull(payment.get("failure_reason")),
        () -> assertEquals(2, history.size()),
        () -> assertNull(history.get(0).get("previous_state")),
        () -> assertEquals("Initiated", history.get(0).get("new_state")),
        () -> assertEquals("Initiated", history.get(1).get("previous_state")),
        () -> assertEquals("Rejected", history.get(1).get("new_state")),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("0.00"),
        () -> assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00"),
        () -> assertEquals("COMPLETED", idempotency.get("status")),
        () -> assertEquals(422, idempotency.get("response_status")),
        () -> assertEquals(paymentId, idempotency.get("payment_id")));
  }

  @Test
  void dailyLimitExceededRecordsRejectionAndReplaysIt() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "fund-daily");
    UUID quoteId = inquire(customer);
    seedPayment(customer, "4800.00", "Completed", Instant.now());

    Response response = postPayment(customer.token(), "pay-daily-01", quoteBody(quoteId));
    Response replay = postPayment(customer.token(), "pay-daily-01", quoteBody(quoteId));

    assertEquals(422, response.status(), response.body());
    JsonNode error = json.readTree(response.body());
    String reference = error.required("paymentReference").asString();
    Map<String, Object> payment =
        jdbc.queryForMap(
            """
            SELECT id, reference, status, failure_code, failure_reason
            FROM payments WHERE customer_account_id = ? AND reference = ?
            """,
            customer.accountId(),
            reference);
    UUID paymentId = (UUID) payment.get("id");
    List<Map<String, Object>> history = history(paymentId);

    assertAll(
        () -> assertEquals("DAILY_LIMIT_EXCEEDED", error.required("code").asString()),
        () -> assertFalse(error.required("message").asString().isBlank()),
        () -> assertFalse(reference.isBlank()),
        () -> assertEquals(422, replay.status(), replay.body()),
        () -> assertEquals(error, json.readTree(replay.body())),
        () -> assertEquals("Rejected", payment.get("status")),
        () -> assertEquals("DAILY_LIMIT_EXCEEDED", payment.get("failure_code")),
        () -> assertNotNull(payment.get("failure_reason")),
        () -> assertEquals(2, history.size()),
        () -> assertNull(history.get(0).get("previous_state")),
        () -> assertEquals("Initiated", history.get(0).get("new_state")),
        () -> assertEquals("Initiated", history.get(1).get("previous_state")),
        () -> assertEquals("Rejected", history.get(1).get("new_state")),
        () -> assertEquals(2, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"),
        () -> assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00"));
  }

  @Test
  void velocityLimitExceededRecordsRejectionAndBlocksAccount() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "fund-velocity");
    UUID quoteId = inquire(customer);
    Instant before = Instant.now();
    for (int i = 0; i < 5; i++) {
      seedPayment(customer, "10.00", "Rejected", Instant.now());
    }

    Response response = postPayment(customer.token(), "pay-velocity-01", quoteBody(quoteId));

    assertEquals(403, response.status(), response.body());
    JsonNode error = json.readTree(response.body());
    String reference = error.required("paymentReference").asString();
    Map<String, Object> payment =
        jdbc.queryForMap(
            """
            SELECT id, reference, status, failure_code, failure_reason
            FROM payments WHERE customer_account_id = ? AND reference = ?
            """,
            customer.accountId(),
            reference);
    UUID paymentId = (UUID) payment.get("id");
    List<Map<String, Object>> history = history(paymentId);
    Map<String, Object> account =
        jdbc.queryForMap(
            """
            SELECT is_blocked, block_source, block_reason_code, blocked_until
            FROM accounts WHERE id = ?
            """,
            customer.accountId());
    Instant blockedUntil = ((Timestamp) account.get("blocked_until")).toInstant();
    Map<String, Object> idempotency =
        jdbc.queryForMap(
            """
            SELECT status, response_status, payment_id
            FROM idempotency_records
            WHERE initiator_account_id = ? AND operation = 'PAYMENT' AND idempotency_key = ?
            """,
            customer.accountId(),
            "pay-velocity-01");
    Map<String, Object> velocityAudit =
        jdbc.queryForMap(
            """
            SELECT actor_type, actor_account_id, subject_type, reason, correlation_id,
                   metadata::text AS metadata
            FROM audit_events
            WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?
            """,
            customer.accountId());

    assertAll(
        () -> assertEquals("ACCOUNT_BLOCKED", error.required("code").asString()),
        () -> assertFalse(error.required("message").asString().isBlank()),
        () -> assertFalse(reference.isBlank()),
        () -> assertEquals("Rejected", payment.get("status")),
        () -> assertEquals("VELOCITY_LIMIT_EXCEEDED", payment.get("failure_code")),
        () -> assertNotNull(payment.get("failure_reason")),
        () -> assertEquals(2, history.size()),
        () -> assertNull(history.get(0).get("previous_state")),
        () -> assertEquals("Initiated", history.get(0).get("new_state")),
        () -> assertEquals("Initiated", history.get(1).get("previous_state")),
        () -> assertEquals("Rejected", history.get(1).get("new_state")),
        () -> assertEquals(Boolean.TRUE, account.get("is_blocked")),
        () -> assertEquals("VELOCITY", account.get("block_source")),
        () -> assertEquals("VELOCITY_LIMIT", account.get("block_reason_code")),
        () -> assertTrue(blockedUntil.isAfter(before.plusSeconds(590))),
        () -> assertTrue(blockedUntil.isBefore(Instant.now().plusSeconds(610))),
        () -> assertEquals(6, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"),
        () -> assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00"),
        () -> assertEquals("COMPLETED", idempotency.get("status")),
        () -> assertEquals(403, idempotency.get("response_status")),
        () -> assertEquals(paymentId, idempotency.get("payment_id")),
        () -> assertEquals("CUSTOMER", velocityAudit.get("actor_type")),
        () -> assertEquals(customer.accountId(), velocityAudit.get("actor_account_id")),
        () -> assertEquals("ACCOUNT", velocityAudit.get("subject_type")),
        () -> assertEquals("Payment admission", velocityAudit.get("reason")),
        () -> assertTrue(velocityAudit.get("metadata").toString().contains("VELOCITY")));
  }

  @Test
  void authenticationAndRoleChecksProtectAdmission() throws Exception {
    Customer customer = registerCustomer();
    UUID quoteId = inquire(customer);
    String body = quoteBody(quoteId);

    var unauthenticated =
        mvc.perform(
                post(PAYMENTS)
                    .header("Idempotency-Key", "pay-unauth-01")
                    .contentType(APPLICATION_JSON)
                    .content(body))
            .andReturn()
            .getResponse();
    JsonNode unauthenticatedBody = json.readTree(unauthenticated.getContentAsByteArray());

    Customer agentAccount = registerCustomer();
    jdbc.update(
        "UPDATE accounts SET account_type = 'AGENT' WHERE id = ?", agentAccount.accountId());
    String agentToken = login(agentAccount.email());
    Response agent = postPayment(agentToken, "pay-agent-01", body);

    assertAll(
        () -> assertEquals(401, unauthenticated.getStatus()),
        () -> assertEquals("UNAUTHENTICATED", unauthenticatedBody.required("code").asString()),
        () -> assertEquals(403, agent.status(), agent.body()),
        () -> assertEquals("FORBIDDEN", json.readTree(agent.body()).required("code").asString()),
        () -> assertEquals(0, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () -> assertEquals(0, paymentCount(agentAccount.accountId())),
        () -> assertEquals(0, idempotencyCount(agentAccount.accountId())));
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "admission.customer." + sequence + "@example.test";
    String phone = String.format("010%08d", 20000000 + sequence);
    var response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Admission Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                PASSWORD))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
    JsonNode account = json.readTree(response.getContentAsByteArray());
    return new Customer(
        UUID.fromString(account.required("accountId").asString()),
        UUID.fromString(account.required("walletId").asString()),
        login(email),
        email);
  }

  private String login(String email) throws Exception {
    var response =
        mvc.perform(
                post("/api/v1/auth/login")
                    .contentType(APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    return json.readTree(response.getContentAsByteArray()).required("accessToken").asString();
  }

  private void fund(Customer customer, String amount, String key) throws Exception {
    var response =
        mvc.perform(
                post("/api/v1/wallet/topups/card")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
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
    var response =
        mvc.perform(
                post(INQUIRIES)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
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
    assertEquals("350.00", body.required("billAmount").asString());
    assertEquals("2.50", body.required("fee").asString());
    assertEquals("352.50", body.required("total").asString());
    return UUID.fromString(body.required("quoteId").asString());
  }

  private Response postPayment(String token, String idempotencyKey, String body) throws Exception {
    MockHttpServletRequestBuilder request =
        post(PAYMENTS)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(APPLICATION_JSON)
            .content(body);
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    var response = mvc.perform(request).andReturn().getResponse();
    return new Response(response.getStatus(), response.getContentAsString());
  }

  private String quoteBody(UUID quoteId) throws Exception {
    return json.writeValueAsString(Map.of("quoteId", quoteId.toString()));
  }

  private void seedPayment(Customer customer, String billAmount, String status, Instant createdAt) {
    BigDecimal bill = new BigDecimal(billAmount);
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id, funding_wallet_id,
            service_id, input_values, bill_amount, fee_amount, total_amount, status, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, '{}'::jsonb, ?, 0.00, ?, ?, ?)
        """,
        UUID.randomUUID(),
        "PL-SEED-" + UUID.randomUUID(),
        customer.accountId(),
        customer.accountId(),
        customer.walletId(),
        ELECTRICITY_SERVICE_ID,
        bill,
        bill,
        status,
        Timestamp.from(createdAt));
  }

  private Map<String, Object> singlePayment(UUID customerId) {
    return jdbc.queryForMap(
        """
        SELECT id, reference, customer_account_id, initiated_by_account_id, funding_wallet_id,
               service_id, bill_inquiry_id, input_values::text AS input_values, fee_rule_id,
               promotion_rule_id, bill_amount, fee_amount, total_amount, status,
               commission_agent_account_id, commission_rate, commission_amount,
               commission_transaction_id, commission_credited_at
        FROM payments WHERE customer_account_id = ?
        """,
        customerId);
  }

  private List<Map<String, Object>> history(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT sequence_number, previous_state, new_state, event, actor_account_id
        FROM payment_status_history WHERE payment_id = ? ORDER BY sequence_number
        """,
        paymentId);
  }

  private int paymentCount(UUID customerId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM payments WHERE customer_account_id = ?", Integer.class, customerId);
  }

  private int holdCount(UUID walletId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM wallet_holds WHERE wallet_id = ?", Integer.class, walletId);
  }

  private int idempotencyCount(UUID initiatorId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM idempotency_records
        WHERE initiator_account_id = ? AND operation = 'PAYMENT'
        """,
        Integer.class,
        initiatorId);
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

  private void assertValidationError(Response response) throws Exception {
    assertEquals(400, response.status(), response.body());
    assertEquals("VALIDATION_ERROR", json.readTree(response.body()).required("code").asString());
  }

  private void assertNotFound(Response response) throws Exception {
    assertEquals(404, response.status(), response.body());
    assertEquals("NOT_FOUND", json.readTree(response.body()).required("code").asString());
  }

  private record Customer(UUID accountId, UUID walletId, String token, String email) {}

  private record Response(int status, String body) {}
}
