package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import com.paylink.payment.domain.PaymentDispatchService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
class AgentPaymentApiTest {

  private static final String PAYMENTS = "/api/v1/payments";
  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String PASSWORD = "Agent-Payment!23";
  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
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
  @Autowired private PaymentDispatchService dispatcher;
  @Autowired private PaymentResultPort results;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-AGENT-1"));
  }

  @Test
  void agentPaysCustomerQuoteWithCommissionSnapshotAndAgentHistory() throws Exception {
    Account customer = register("customer");
    fund(customer, "500.00", "agent-fund-1");
    Account agent = registerAgent();
    UUID quoteId = agentInquire(agent, customer.accountId());

    Response first =
        postAgentPayment(agent.token(), customer.accountId(), "agent-pay-01", quoteBody(quoteId));

    assertEquals(202, first.status(), first.body());
    JsonNode admitted = json.readTree(first.body());
    String reference = admitted.required("reference").asString();
    Map<String, Object> payment = payment(reference);
    UUID paymentId = (UUID) payment.get("id");
    List<Map<String, Object>> history = history(paymentId);
    List<Map<String, Object>> holds =
        jdbc.queryForList(
            "SELECT payment_id, wallet_id, amount, status FROM wallet_holds WHERE wallet_id = ?",
            customer.walletId());
    Map<String, Object> idempotency =
        jdbc.queryForMap(
            """
            SELECT status, response_status, payment_id
            FROM idempotency_records
            WHERE initiator_account_id = ? AND operation = 'PAYMENT' AND idempotency_key = ?
            """,
            agent.accountId(),
            "agent-pay-01");
    Map<String, Object> holdAudit =
        jdbc.queryForMap(
            """
            SELECT actor_type, actor_account_id, subject_type
            FROM audit_events
            WHERE action = 'HOLD_RESERVED' AND subject_id = ?
            """,
            paymentId);

    Response replay =
        postAgentPayment(agent.token(), customer.accountId(), "agent-pay-01", quoteBody(quoteId));

    assertAll(
        () -> assertEquals("FundsHeld", admitted.required("status").asString()),
        () -> assertEquals("350.00", admitted.required("billAmount").asString()),
        () -> assertEquals("2.50", admitted.required("fee").asString()),
        () -> assertEquals("352.50", admitted.required("total").asString()),
        () -> assertEquals(reference, payment.get("reference")),
        () -> assertEquals(customer.accountId(), payment.get("customer_account_id")),
        () -> assertEquals(agent.accountId(), payment.get("initiated_by_account_id")),
        () -> assertEquals(customer.walletId(), payment.get("funding_wallet_id")),
        () -> assertEquals(quoteId, payment.get("bill_inquiry_id")),
        () -> assertEquals("FundsHeld", payment.get("status")),
        () -> assertEquals(agent.accountId(), payment.get("commission_agent_account_id")),
        () -> assertThat((BigDecimal) payment.get("commission_rate")).isEqualByComparingTo("0.40"),
        () ->
            assertThat((BigDecimal) payment.get("commission_amount")).isEqualByComparingTo("1.00"),
        () -> assertNull(payment.get("commission_transaction_id")),
        () -> assertNull(payment.get("commission_credited_at")),
        () -> assertEquals(2, history.size()),
        () -> assertEquals("Initiated", history.get(0).get("new_state")),
        () -> assertEquals("PAYMENT_INITIATED", history.get(0).get("event")),
        () -> assertEquals(agent.accountId(), history.get(0).get("actor_account_id")),
        () -> assertEquals("FundsHeld", history.get(1).get("new_state")),
        () -> assertEquals("FUNDS_HELD", history.get(1).get("event")),
        () -> assertEquals(agent.accountId(), history.get(1).get("actor_account_id")),
        () -> assertEquals(1, holds.size()),
        () -> assertEquals(paymentId, holds.getFirst().get("payment_id")),
        () -> assertEquals("HELD", holds.getFirst().get("status")),
        () ->
            assertThat((BigDecimal) holds.getFirst().get("amount")).isEqualByComparingTo("352.50"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("352.50"),
        () ->
            assertThat(balance(agent.walletId(), "WALLET_AVAILABLE")).isEqualByComparingTo("0.00"),
        () -> assertEquals("COMPLETED", idempotency.get("status")),
        () -> assertEquals(202, idempotency.get("response_status")),
        () -> assertEquals(paymentId, idempotency.get("payment_id")),
        () -> assertEquals("AGENT", holdAudit.get("actor_type")),
        () -> assertEquals(agent.accountId(), holdAudit.get("actor_account_id")),
        () -> assertEquals("PAYMENT", holdAudit.get("subject_type")),
        () -> assertEquals(202, replay.status(), replay.body()),
        () -> assertEquals(json.readTree(first.body()), json.readTree(replay.body())),
        () -> assertEquals(1, paymentCount(customer.accountId())),
        () -> assertEquals(0, paymentCount(agent.accountId())),
        () -> assertEquals(1, holdCount(customer.walletId())),
        () -> assertEquals(1, idempotencyCount(agent.accountId())),
        () ->
            assertThat(balance(agent.walletId(), "WALLET_AVAILABLE")).isEqualByComparingTo("0.00"));
  }

  @Test
  void agentPaymentConfirmationCreditsSnapshottedCommissionOnceAndAgentCanReadStatus()
      throws Exception {
    Account customer = register("customer");
    fund(customer, "500.00", "agent-fund-2");
    Account agent = registerAgent();
    Account otherAgent = registerAgent();
    UUID quoteId = agentInquire(agent, customer.accountId());
    Response admitted =
        postAgentPayment(agent.token(), customer.accountId(), "agent-pay-02", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = (UUID) payment(reference).get("id");

    assertTrue(dispatcher.dispatch(paymentId));
    assertEquals("SentToBiller", payment(reference).get("status"));
    ResolutionResult first =
        results.resolve(
            "ELECTROCO",
            reference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.STATUS_QUERY,
            "agent-confirm-1",
            Optional.empty());
    ResolutionResult replay =
        results.resolve(
            "ELECTROCO",
            reference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.STATUS_QUERY,
            "agent-confirm-1",
            Optional.empty());
    Map<String, Object> completed = payment(reference);
    UUID commissionJournal = journalId(paymentId + ":COMMISSION");
    Response agentStatus = getStatus(agent.token(), reference);
    Response customerStatus = getStatus(customer.token(), reference);
    Response otherAgentStatus = getStatus(otherAgent.token(), reference);

    assertAll(
        () -> assertEquals(ResolutionResult.APPLIED, first),
        () -> assertEquals(ResolutionResult.DUPLICATE, replay),
        () -> assertEquals("Completed", completed.get("status")),
        () -> assertNotNull(completed.get("commission_transaction_id")),
        () -> assertNotNull(completed.get("commission_credited_at")),
        () -> assertEquals(commissionJournal, completed.get("commission_transaction_id")),
        () -> assertNotNull(commissionJournal),
        () -> assertEquals(1, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("COMMISSION_POSTED", paymentId)),
        () ->
            assertThat(balance(agent.walletId(), "WALLET_AVAILABLE")).isEqualByComparingTo("1.00"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () -> assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00"),
        () -> assertEquals(200, agentStatus.status(), agentStatus.body()),
        () ->
            assertEquals(
                "Completed", json.readTree(agentStatus.body()).required("status").asString()),
        () -> assertEquals(200, customerStatus.status(), customerStatus.body()),
        () -> assertEquals(403, otherAgentStatus.status(), otherAgentStatus.body()),
        () ->
            assertEquals(
                "FORBIDDEN", json.readTree(otherAgentStatus.body()).required("code").asString()));
  }

  @Test
  void agentPaymentReplayConflictAndAuthorizationRules() throws Exception {
    Account customer = register("customer");
    fund(customer, "500.00", "agent-fund-3");
    Account agent = registerAgent();
    Account otherAgent = registerAgent();
    UUID quoteId = agentInquire(agent, customer.accountId());
    UUID secondQuoteId = agentInquire(agent, customer.accountId());
    UUID customerQuoteId = customerInquire(customer);

    Response customerCall =
        postAgentPayment(
            customer.token(), customer.accountId(), "agent-auth-1", quoteBody(quoteId));
    var unauthenticated =
        mvc.perform(
                post("/api/v1/agent/customers/" + customer.accountId() + "/payments")
                    .header("Idempotency-Key", "agent-auth-2")
                    .contentType(APPLICATION_JSON)
                    .content(quoteBody(quoteId)))
            .andReturn()
            .getResponse();
    Response missingKey =
        postAgentPayment(agent.token(), customer.accountId(), null, quoteBody(quoteId));
    Response missingQuote =
        postAgentPayment(agent.token(), customer.accountId(), "agent-auth-3", "{}");
    Response otherAgentQuote =
        postAgentPayment(
            otherAgent.token(), customer.accountId(), "agent-auth-4", quoteBody(quoteId));
    Response customerCreatedQuote =
        postAgentPayment(
            agent.token(), customer.accountId(), "agent-auth-5", quoteBody(customerQuoteId));
    Response first =
        postAgentPayment(agent.token(), customer.accountId(), "agent-auth-6", quoteBody(quoteId));
    Response replay =
        postAgentPayment(agent.token(), customer.accountId(), "agent-auth-6", quoteBody(quoteId));
    Response conflict =
        postAgentPayment(
            agent.token(), customer.accountId(), "agent-auth-6", quoteBody(secondQuoteId));

    assertAll(
        () -> assertEquals(403, customerCall.status(), customerCall.body()),
        () ->
            assertEquals(
                "FORBIDDEN", json.readTree(customerCall.body()).required("code").asString()),
        () -> assertEquals(401, unauthenticated.getStatus()),
        () ->
            assertEquals(
                "UNAUTHENTICATED",
                json.readTree(unauthenticated.getContentAsByteArray()).required("code").asString()),
        () -> assertEquals(400, missingKey.status(), missingKey.body()),
        () ->
            assertEquals(
                "VALIDATION_ERROR", json.readTree(missingKey.body()).required("code").asString()),
        () -> assertEquals(400, missingQuote.status(), missingQuote.body()),
        () ->
            assertEquals(
                "VALIDATION_ERROR", json.readTree(missingQuote.body()).required("code").asString()),
        () -> assertEquals(404, otherAgentQuote.status(), otherAgentQuote.body()),
        () ->
            assertEquals(
                "NOT_FOUND", json.readTree(otherAgentQuote.body()).required("code").asString()),
        () -> assertEquals(404, customerCreatedQuote.status(), customerCreatedQuote.body()),
        () ->
            assertEquals(
                "NOT_FOUND",
                json.readTree(customerCreatedQuote.body()).required("code").asString()),
        () -> assertEquals(202, first.status(), first.body()),
        () -> assertEquals(202, replay.status(), replay.body()),
        () -> assertEquals(json.readTree(first.body()), json.readTree(replay.body())),
        () -> assertEquals(409, conflict.status(), conflict.body()),
        () ->
            assertEquals(
                "IDEMPOTENCY_CONFLICT", json.readTree(conflict.body()).required("code").asString()),
        () -> assertEquals(1, paymentCount(customer.accountId())),
        () -> assertEquals(1, holdCount(customer.walletId())),
        () -> assertEquals(1, idempotencyCount(agent.accountId())));
  }

  @Test
  void agentPaymentRejectsExpiredRepricedQuoteAndInsufficientFunds() throws Exception {
    Account customer = register("customer");
    fund(customer, "500.00", "agent-fund-4");
    Account agent = registerAgent();
    UUID expiredQuote = agentInquire(agent, customer.accountId());
    jdbc.update(
        "UPDATE bill_inquiries SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 minute' WHERE id = ?",
        expiredQuote);
    Response expired =
        postAgentPayment(
            agent.token(), customer.accountId(), "agent-exp-1", quoteBody(expiredQuote));

    UUID repricedQuote = agentInquire(agent, customer.accountId());
    jdbc.update(
        "UPDATE bill_inquiries SET fee_amount = 3.00, total_amount = 353.00 WHERE id = ?",
        repricedQuote);
    Response repriced =
        postAgentPayment(
            agent.token(), customer.accountId(), "agent-reprice-1", quoteBody(repricedQuote));

    Account unfunded = register("customer");
    UUID insufficientQuote = agentInquire(agent, unfunded.accountId());
    String insufficientBody = quoteBody(insufficientQuote);
    Response insufficient =
        postAgentPayment(agent.token(), unfunded.accountId(), "agent-nsf-1", insufficientBody);
    String insufficientReference =
        json.readTree(insufficient.body()).required("paymentReference").asString();
    Map<String, Object> rejected = payment(insufficientReference);
    UUID rejectedId = (UUID) rejected.get("id");
    List<Map<String, Object>> rejectedHistory = history(rejectedId);
    Response insufficientReplay =
        postAgentPayment(agent.token(), unfunded.accountId(), "agent-nsf-1", insufficientBody);

    assertAll(
        () -> assertEquals(409, expired.status(), expired.body()),
        () ->
            assertEquals(
                "REQUOTE_REQUIRED", json.readTree(expired.body()).required("code").asString()),
        () -> assertEquals(409, repriced.status(), repriced.body()),
        () ->
            assertEquals(
                "REQUOTE_REQUIRED", json.readTree(repriced.body()).required("code").asString()),
        () -> assertEquals(422, insufficient.status(), insufficient.body()),
        () ->
            assertEquals(
                "INSUFFICIENT_FUNDS",
                json.readTree(insufficient.body()).required("code").asString()),
        () -> assertEquals("Rejected", rejected.get("status")),
        () -> assertEquals("INSUFFICIENT_FUNDS", rejected.get("failure_code")),
        () -> assertEquals(unfunded.accountId(), rejected.get("customer_account_id")),
        () -> assertEquals(agent.accountId(), rejected.get("initiated_by_account_id")),
        () -> assertEquals(agent.accountId(), rejected.get("commission_agent_account_id")),
        () -> assertEquals(agent.accountId(), rejectedHistory.get(0).get("actor_account_id")),
        () -> assertEquals(agent.accountId(), rejectedHistory.get(1).get("actor_account_id")),
        () -> assertEquals(0, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"),
        () -> assertEquals(1, paymentCount(unfunded.accountId())),
        () -> assertEquals(0, holdCount(unfunded.walletId())),
        () -> assertEquals(422, insufficientReplay.status(), insufficientReplay.body()),
        () ->
            assertEquals(
                json.readTree(insufficient.body()), json.readTree(insufficientReplay.body())),
        () -> assertEquals(1, paymentCount(unfunded.accountId())));
  }

  @Test
  void agentAssistedAttemptCountsTowardCustomerVelocityLimit() throws Exception {
    Account customer = register("customer");
    fund(customer, "500.00", "agent-fund-5");
    Account agent = registerAgent();
    UUID quoteId = agentInquire(agent, customer.accountId());
    for (int i = 0; i < 5; i++) {
      seedPayment(customer, "10.00", "Rejected", Instant.now());
    }

    Response response =
        postAgentPayment(
            agent.token(), customer.accountId(), "agent-velocity-1", quoteBody(quoteId));

    assertEquals(403, response.status(), response.body());
    JsonNode error = json.readTree(response.body());
    String reference = error.required("paymentReference").asString();
    Map<String, Object> payment = payment(reference);
    UUID paymentId = (UUID) payment.get("id");
    List<Map<String, Object>> history = history(paymentId);
    Map<String, Object> account =
        jdbc.queryForMap(
            """
            SELECT is_blocked, block_source, block_reason_code
            FROM accounts WHERE id = ?
            """,
            customer.accountId());
    Map<String, Object> velocityAudit =
        jdbc.queryForMap(
            """
            SELECT actor_type, actor_account_id, subject_type, metadata::text AS metadata
            FROM audit_events
            WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?
            """,
            customer.accountId());
    Map<String, Object> idempotency =
        jdbc.queryForMap(
            """
            SELECT status, response_status, payment_id
            FROM idempotency_records
            WHERE initiator_account_id = ? AND operation = 'PAYMENT' AND idempotency_key = ?
            """,
            agent.accountId(),
            "agent-velocity-1");

    assertAll(
        () -> assertEquals("ACCOUNT_BLOCKED", error.required("code").asString()),
        () -> assertFalse(reference.isBlank()),
        () -> assertEquals("Rejected", payment.get("status")),
        () -> assertEquals("VELOCITY_LIMIT_EXCEEDED", payment.get("failure_code")),
        () -> assertEquals(customer.accountId(), payment.get("customer_account_id")),
        () -> assertEquals(agent.accountId(), payment.get("initiated_by_account_id")),
        () -> assertEquals(agent.accountId(), payment.get("commission_agent_account_id")),
        () -> assertEquals(2, history.size()),
        () -> assertEquals(agent.accountId(), history.get(0).get("actor_account_id")),
        () -> assertEquals(agent.accountId(), history.get(1).get("actor_account_id")),
        () -> assertEquals(Boolean.TRUE, account.get("is_blocked")),
        () -> assertEquals("VELOCITY", account.get("block_source")),
        () -> assertEquals("VELOCITY_LIMIT", account.get("block_reason_code")),
        () -> assertEquals("AGENT", velocityAudit.get("actor_type")),
        () -> assertEquals(agent.accountId(), velocityAudit.get("actor_account_id")),
        () -> assertEquals("ACCOUNT", velocityAudit.get("subject_type")),
        () -> assertTrue(velocityAudit.get("metadata").toString().contains("VELOCITY")),
        () -> assertEquals(6, paymentCount(customer.accountId())),
        () -> assertEquals(0, holdCount(customer.walletId())),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("500.00"),
        () -> assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00"),
        () -> assertEquals("COMPLETED", idempotency.get("status")),
        () -> assertEquals(403, idempotency.get("response_status")),
        () -> assertEquals(paymentId, idempotency.get("payment_id")));
  }

  private Account register(String kind) throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "agent.payment." + kind + "." + sequence + "@example.test";
    String phone = String.format("010%08d", 60000000 + sequence);
    var response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Agent Payment Fixture",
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
    return new Account(
        UUID.fromString(account.required("accountId").asString()),
        UUID.fromString(account.required("walletId").asString()),
        email,
        login(email));
  }

  private Account registerAgent() throws Exception {
    Account account = register("agent");
    jdbc.update("UPDATE accounts SET account_type = 'AGENT' WHERE id = ?", account.accountId());
    return new Account(
        account.accountId(), account.walletId(), account.email(), login(account.email()));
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

  private void fund(Account customer, String amount, String key) throws Exception {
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

  private UUID agentInquire(Account agent, UUID customerId) throws Exception {
    var response =
        mvc.perform(
                post(INQUIRIES)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + agent.token())
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"customerId":"%s","billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                         "inputs":{"meter_number":"1000000001"}}
                        """
                            .formatted(customerId)))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    return UUID.fromString(
        json.readTree(response.getContentAsByteArray()).required("quoteId").asString());
  }

  private UUID customerInquire(Account customer) throws Exception {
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
    return UUID.fromString(
        json.readTree(response.getContentAsByteArray()).required("quoteId").asString());
  }

  private Response postAgentPayment(
      String token, UUID customerId, String idempotencyKey, String body) throws Exception {
    MockHttpServletRequestBuilder request =
        post("/api/v1/agent/customers/" + customerId + "/payments")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(APPLICATION_JSON)
            .content(body);
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    var response = mvc.perform(request).andReturn().getResponse();
    return new Response(response.getStatus(), response.getContentAsString());
  }

  private Response getStatus(String token, String reference) throws Exception {
    var response =
        mvc.perform(
                get(PAYMENTS + "/" + reference)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn()
            .getResponse();
    return new Response(response.getStatus(), response.getContentAsString());
  }

  private String quoteBody(UUID quoteId) throws Exception {
    return json.writeValueAsString(Map.of("quoteId", quoteId.toString()));
  }

  private Map<String, Object> payment(String reference) {
    return jdbc.queryForMap(
        """
        SELECT id, reference, customer_account_id, initiated_by_account_id, funding_wallet_id,
               bill_inquiry_id, bill_amount, fee_amount, total_amount, status, failure_code,
               failure_reason, commission_agent_account_id, commission_rate, commission_amount,
               commission_transaction_id, commission_credited_at
        FROM payments WHERE reference = ?
        """,
        reference);
  }

  private List<Map<String, Object>> history(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT sequence_number, previous_state, new_state, event, actor_account_id
        FROM payment_status_history WHERE payment_id = ? ORDER BY sequence_number
        """,
        paymentId);
  }

  private void seedPayment(Account customer, String billAmount, String status, Instant createdAt) {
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

  private int auditCount(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE action = ? AND subject_id = ?",
        Integer.class,
        action,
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

  private record Account(UUID accountId, UUID walletId, String email, String token) {}

  private record Response(int status, String body) {}
}
