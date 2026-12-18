package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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

@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-enabled=false",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class DailyLimitConcurrencyAcceptanceTest {

  private static final String PAYMENTS = "/api/v1/payments";
  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String PASSWORD = "Daily-Limit!23";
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

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
  }

  @Test
  void twoSimultaneousPaymentsCannotBothExceedTheDailyLimit() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "6000.00", "daily-limit-fund-1");
    UUID quoteA = inquire(customer, "3000.00");
    UUID quoteB = inquire(customer, "2500.00");
    CyclicBarrier start = new CyclicBarrier(2);
    Callable<Response> paymentA =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return postPayment(customer.token(), "daily-limit-race-a", quoteBody(quoteA));
        };
    Callable<Response> paymentB =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return postPayment(customer.token(), "daily-limit-race-b", quoteBody(quoteB));
        };

    var callers = Executors.newVirtualThreadPerTaskExecutor();
    ExecutorCompletionService<Response> completion = new ExecutorCompletionService<>(callers);
    List<Response> responses = new ArrayList<>();
    try {
      completion.submit(paymentA);
      completion.submit(paymentB);
      responses.add(completion.take().get(20, TimeUnit.SECONDS));
      responses.add(completion.take().get(20, TimeUnit.SECONDS));
    } finally {
      callers.shutdownNow();
    }

    Response accepted =
        responses.stream().filter(response -> response.status() == 202).findFirst().orElseThrow();
    Response rejected =
        responses.stream().filter(response -> response.status() == 422).findFirst().orElseThrow();
    JsonNode admitted = json.readTree(accepted.body());
    JsonNode dailyLimit = json.readTree(rejected.body());
    String winnerReference = admitted.required("reference").asString();
    String loserReference = dailyLimit.required("paymentReference").asString();
    Map<String, Object> winner = payment(winnerReference);
    Map<String, Object> loser = payment(loserReference);
    List<Map<String, Object>> holds = holds(customer.walletId());
    BigDecimal winnerBill = (BigDecimal) winner.get("bill_amount");
    BigDecimal winnerTotal = (BigDecimal) winner.get("total_amount");

    assertAll(
        () -> assertEquals("FundsHeld", admitted.required("status").asString()),
        () -> assertEquals("DAILY_LIMIT_EXCEEDED", dailyLimit.required("code").asString()),
        () -> assertEquals(2, paymentCount(customer.accountId())),
        () -> assertEquals("FundsHeld", winner.get("status")),
        () -> assertEquals("DAILY_LIMIT_EXCEEDED", loser.get("failure_code")),
        () -> assertEquals("Rejected", loser.get("status")),
        () ->
            assertThat(winnerBill).isBetween(new BigDecimal("2500.00"), new BigDecimal("3000.00")),
        () ->
            assertThat(
                    jdbc.queryForObject(
                        """
                        SELECT COALESCE(SUM(bill_amount), 0) FROM payments
                        WHERE customer_account_id = ?
                          AND status IN ('FundsHeld', 'SentToBiller', 'Unknown', 'Completed')
                        """,
                        BigDecimal.class,
                        customer.accountId()))
                .isEqualByComparingTo(winnerBill),
        () -> assertEquals(1, holds.size()),
        () -> assertEquals(winner.get("id"), holds.getFirst().get("payment_id")),
        () -> assertEquals("HELD", holds.getFirst().get("status")),
        () ->
            assertThat((BigDecimal) holds.getFirst().get("amount"))
                .isEqualByComparingTo(winnerTotal),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo(new BigDecimal("6000.00").subtract(winnerTotal)),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_HELD"))
                .isEqualByComparingTo(winnerTotal),
        () -> assertTrue(balance(customer.walletId(), "WALLET_AVAILABLE").signum() >= 0),
        () ->
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM ledger_transactions WHERE operation_type = 'HOLD'",
                    Integer.class)),
        () ->
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM wallet_holds WHERE wallet_id = ? AND status = 'HELD'",
                    Integer.class,
                    customer.walletId())));
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "daily.limit." + sequence + "@example.test";
    String phone = String.format("010%08d", 50000000 + sequence);
    var response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Daily Limit Fixture",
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

  private UUID inquire(Customer customer, String amount) throws Exception {
    var response =
        mvc.perform(
                post(INQUIRIES)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"TOPUPNET","serviceCode":"TOPUP",
                         "inputs":{"phone_number":"01000000001","topup_amount":"%s"}}
                        """
                            .formatted(amount)))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    JsonNode body = json.readTree(response.getContentAsByteArray());
    assertEquals(amount, body.required("billAmount").asString());
    assertThat(new BigDecimal(body.required("total").asString())).isPositive();
    return UUID.fromString(body.required("quoteId").asString());
  }

  private Response postPayment(String token, String idempotencyKey, String body) throws Exception {
    var response =
        mvc.perform(
                post(PAYMENTS)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(APPLICATION_JSON)
                    .content(body))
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
        SELECT id, reference, customer_account_id, funding_wallet_id, bill_amount, fee_amount,
               total_amount, status, failure_code, failure_reason, finalized_at
        FROM payments WHERE reference = ?
        """,
        reference);
  }

  private List<Map<String, Object>> holds(UUID walletId) {
    return jdbc.queryForList(
        """
        SELECT payment_id, wallet_id, amount, status, resolution_transaction_id
        FROM wallet_holds WHERE wallet_id = ?
        """,
        walletId);
  }

  private int paymentCount(UUID customerId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM payments WHERE customer_account_id = ?", Integer.class, customerId);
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

  private record Customer(UUID accountId, UUID walletId, String token) {}

  private record Response(int status, String body) {}
}
