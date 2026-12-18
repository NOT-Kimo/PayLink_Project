package com.paylink.integration;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.domain.PaymentResolutionService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HC6 end-to-end proof with production wiring: callbacks are enabled by default now that Payments
 * exposes a live PaymentResultPort. A TopUpNet payment is admitted, dispatched to the real adapter,
 * then the success callback is delivered twice with the default local mock token. The payment
 * completes once with a single capture; the duplicate is acknowledged and audited without a second
 * resolution.
 */
@SpringBootTest
@Testcontainers
class TopUpCallbackEndToEndTest {

  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String PAYMENTS = "/api/v1/payments";
  private static final String CALLBACKS = "/api/v1/callbacks/topupnet";
  private static final String TOKEN_HEADER = "X-Mock-Callback-Token";
  private static final String DEFAULT_TOKEN = "local-topupnet-callback-token";
  private static final String PASSWORD = "Callback-E2E!23";
  private static final UUID TOPUPNET_ID = UUID.fromString("00000000-0000-0000-0000-000000000013");
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(US_ASCII);
  private static final AtomicInteger SEQUENCE = new AtomicInteger();
  private static final List<JsonNode> SUBMISSIONS = new CopyOnWriteArrayList<>();
  private static final HttpServer TOPUPNET_STUB = startStub();

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
    properties.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
    properties.add(
        "paylink.integration.adapters.topupnet.base-url",
        () -> "http://127.0.0.1:" + TOPUPNET_STUB.getAddress().getPort());
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PaymentResultPort results;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    SUBMISSIONS.clear();
  }

  @Test
  void defaultWiringCompletesTopUpNetPaymentOnceForDuplicateSuccessCallback() throws Exception {
    assertThat(results).isInstanceOf(PaymentResolutionService.class);
    Customer customer = registerCustomer();
    fund(customer, "500.00", "a3-e2e-fund");
    Quote quote = inquireTopUp(customer);
    Response admitted = postPayment(customer, "a3-e2e-pay", quote.quoteId());
    assertEquals(202, admitted.status(), admitted.body());

    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId =
        jdbc.queryForObject("SELECT id FROM payments WHERE reference = ?", UUID.class, reference);
    Map<String, Object> dispatched =
        jdbc.queryForMap(
            """
            SELECT status, biller_reference, next_query_at, bill_amount, fee_amount, total_amount
            FROM payments WHERE id = ?
            """,
            paymentId);

    assertThat(SUBMISSIONS).hasSize(1);
    JsonNode submitted = SUBMISSIONS.getFirst();
    assertThat(submitted.required("reference").asString()).isEqualTo(reference);
    assertThat(submitted.required("phoneNumber").asString()).isEqualTo("01000000001");
    assertThat(submitted.required("amountEgp").asString())
        .isEqualTo(quote.billAmount().toPlainString());
    assertThat(submitted.required("callbackUrl").asString()).endsWith(CALLBACKS);
    assertThat(dispatched.get("status")).isEqualTo("SentToBiller");
    assertThat(dispatched.get("biller_reference")).isEqualTo("TU-" + reference);
    assertThat(dispatched.get("next_query_at")).isInstanceOf(Timestamp.class);
    assertThat((BigDecimal) dispatched.get("total_amount")).isEqualByComparingTo(quote.total());
    assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
        .isEqualByComparingTo(new BigDecimal("500.00").subtract(quote.total()));
    assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo(quote.total());

    String eventId = "evt-" + reference;
    String providerRef = "TU-" + reference;
    String callbackBody = callbackBody(eventId, reference, "SUCCESS", providerRef);

    mvc.perform(
            post(CALLBACKS)
                .contentType(APPLICATION_JSON)
                .header(TOKEN_HEADER, "wrong-token")
                .content(callbackBody))
        .andExpect(status().isUnauthorized());
    assertThat(callbackEventCount()).isZero();

    mvc.perform(
            post(CALLBACKS)
                .contentType(APPLICATION_JSON)
                .header(TOKEN_HEADER, DEFAULT_TOKEN)
                .content(callbackBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.eventId").value(eventId))
        .andExpect(jsonPath("$.processingStatus").value("PROCESSED"))
        .andExpect(jsonPath("$.result").value("CONFIRMED"));

    Map<String, Object> completed =
        jdbc.queryForMap(
            """
            SELECT status, biller_reference, failure_code, finalized_at
            FROM payments WHERE id = ?
            """,
            paymentId);
    assertThat(completed.get("status")).isEqualTo("Completed");
    assertThat(completed.get("biller_reference")).isEqualTo(providerRef);
    assertThat(completed.get("failure_code")).isNull();
    assertThat(completed.get("finalized_at")).isNotNull();
    assertThat(holdStatus(paymentId)).isEqualTo("CAPTURED");
    assertThat(journalCountByKey(paymentId + ":CAPTURE")).isEqualTo(1);
    assertThat(resolutionAttemptCount(paymentId)).isEqualTo(1);
    assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
        .isEqualByComparingTo(new BigDecimal("500.00").subtract(quote.total()));
    assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00");

    Map<String, Object> event = callbackEvent(eventId);
    assertThat(event.get("biller_id")).isEqualTo(TOPUPNET_ID);
    assertThat(event.get("payment_reference")).isEqualTo(reference);
    assertThat(event.get("result")).isEqualTo("CONFIRMED");
    assertThat(event.get("processing_status")).isEqualTo("PROCESSED");
    assertThat(event.get("duplicate_count")).isEqualTo(0);
    Timestamp firstReceived = (Timestamp) event.get("first_received_at");
    assertNotNull(firstReceived);

    mvc.perform(
            post(CALLBACKS)
                .contentType(APPLICATION_JSON)
                .header(TOKEN_HEADER, DEFAULT_TOKEN)
                .content(callbackBody))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.eventId").value(eventId))
        .andExpect(jsonPath("$.processingStatus").value("DUPLICATE"))
        .andExpect(jsonPath("$.result").value("CONFIRMED"));

    assertThat(callbackEventCount()).isEqualTo(1);
    assertThat(journalCountByKey(paymentId + ":CAPTURE")).isEqualTo(1);
    assertThat(resolutionAttemptCount(paymentId)).isEqualTo(1);
    assertThat(holdStatus(paymentId)).isEqualTo("CAPTURED");
    Map<String, Object> duplicate = callbackEvent(eventId);
    assertThat(duplicate.get("duplicate_count")).isEqualTo(1);
    assertThat(duplicate.get("first_received_at")).isEqualTo(firstReceived);
    assertThat(completed.get("finalized_at"))
        .isEqualTo(
            jdbc.queryForObject(
                "SELECT finalized_at FROM payments WHERE id = ?", Timestamp.class, paymentId));
    assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
        .isEqualByComparingTo(new BigDecimal("500.00").subtract(quote.total()));
    assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00");
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "callback.e2e." + sequence + "@example.test";
    String phone = String.format("010%08d", 60000000 + sequence);
    var response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Callback E2E Fixture",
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
        login(email));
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

  private Quote inquireTopUp(Customer customer) throws Exception {
    var response =
        mvc.perform(
                post(INQUIRIES)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"TOPUPNET","serviceCode":"TOPUP",
                         "inputs":{"phone_number":"01000000001","topup_amount":"50.00"}}
                        """))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    JsonNode body = json.readTree(response.getContentAsByteArray());
    BigDecimal billAmount = new BigDecimal(body.required("billAmount").asString());
    BigDecimal fee = new BigDecimal(body.required("fee").asString());
    BigDecimal total = new BigDecimal(body.required("total").asString());
    assertEquals(0, billAmount.compareTo(new BigDecimal("50.00")));
    assertEquals(0, billAmount.add(fee).compareTo(total));
    return new Quote(UUID.fromString(body.required("quoteId").asString()), billAmount, total);
  }

  private Response postPayment(Customer customer, String key, UUID quoteId) throws Exception {
    var response =
        mvc.perform(
                post(PAYMENTS)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                    .header("Idempotency-Key", key)
                    .contentType(APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quoteId", quoteId.toString()))))
            .andReturn()
            .getResponse();
    return new Response(response.getStatus(), response.getContentAsString());
  }

  private static String callbackBody(
      String eventId, String reference, String status, String providerRef) {
    return "{"
        + "\"eventId\":\""
        + eventId
        + "\",\"reference\":\""
        + reference
        + "\",\"status\":\""
        + status
        + "\",\"providerRef\":\""
        + providerRef
        + "\"}";
  }

  private int callbackEventCount() {
    return jdbc.queryForObject("SELECT count(*) FROM callback_events", Integer.class);
  }

  private Map<String, Object> callbackEvent(String eventKey) {
    return jdbc.queryForMap("SELECT * FROM callback_events WHERE event_key = ?", eventKey);
  }

  private String holdStatus(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT status FROM wallet_holds WHERE payment_id = ?", String.class, paymentId);
  }

  private int resolutionAttemptCount(UUID paymentId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM biller_attempts
        WHERE payment_id = ? AND operation = 'RESOLUTION' AND normalized_outcome = 'CONFIRMED'
        """,
        Integer.class,
        paymentId);
  }

  private int journalCountByKey(String operationKey) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE operation_key = ?",
        Integer.class,
        operationKey);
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
        .setScale(2, RoundingMode.UNNECESSARY);
  }

  private static HttpServer startStub() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/",
          exchange -> {
            try {
              byte[] requestBody = exchange.getRequestBody().readAllBytes();
              String path = exchange.getRequestURI().getPath();
              if ("POST".equals(exchange.getRequestMethod()) && "/v1/topups".equals(path)) {
                JsonNode body = new ObjectMapper().readTree(requestBody);
                SUBMISSIONS.add(body);
                String reference = body.required("reference").asString();
                respond(
                    exchange,
                    202,
                    "{\"status\":\"ACCEPTED\",\"providerRef\":\"TU-" + reference + "\"}");
              } else {
                respond(exchange, 404, "{}");
              }
            } finally {
              exchange.close();
            }
          });
      server.start();
      return server;
    } catch (IOException failed) {
      throw new ExceptionInInitializerError(failed);
    }
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }

  private record Customer(UUID accountId, UUID walletId, String token) {}

  private record Quote(UUID quoteId, BigDecimal billAmount, BigDecimal total) {}

  private record Response(int status, String body) {}
}
