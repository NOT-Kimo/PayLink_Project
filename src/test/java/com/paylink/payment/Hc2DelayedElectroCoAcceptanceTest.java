package com.paylink.payment;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.payment.domain.PaymentUnknownRetryService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HC2 literal scenario: the ElectroCo v2 delayed fixture takes 12 seconds, while the configured
 * dispatch deadline is 10 seconds. The real adapter, real dispatch, real retry worker and real
 * PostgreSQL are exercised.
 */
@SpringBootTest(
    properties = {
      "paylink.payments.retry-worker-enabled=false",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Import(Hc2DelayedElectroCoAcceptanceTest.ClockConfig.class)
@Testcontainers
class Hc2DelayedElectroCoAcceptanceTest {

  private static final Instant START = Instant.parse("2026-12-18T10:00:00Z");
  private static final String SLOW_METER = "1000000012";
  private static final AtomicInteger SEQUENCE = new AtomicInteger();

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  static final DelayedElectroCoMock ELECTROCO = DelayedElectroCoMock.start();

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
    properties.add("paylink.integration.adapters.electroco.base-url", ELECTROCO::baseUrl);
    properties.add(
        "paylink.integration.adapters.electroco.signing-secret", () -> "hc2-electroco-secret");
  }

  @AfterAll
  static void stopMock() {
    ELECTROCO.stop();
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private AdjustableClock clock;
  @Autowired private PaymentUnknownRetryService retries;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    jdbc.update("UPDATE payments SET next_query_at = NULL");
    clock.set(START);
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    ELECTROCO.reset();
  }

  @Test
  void delayedElectroCoTimesOutToUnknownThenStatusQueryCompletesOnceWithOriginalReference()
      throws Exception {
    ELECTROCO.statusAvailable = true;
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc2-final-fund");
    PaymentFixture payment = admitSlowPayment(customer, "hc2-final-pay");

    // Dispatch waits for the real 10-second adapter deadline, then queries the original reference.
    assertEquals("SentToBiller", paymentRow(payment.reference()).get("status"));
    assertEquals("NO_FINAL_RESULT", attempts(payment.paymentId()).get(0).get("normalized_outcome"));
    assertEquals(1, ELECTROCO.statusRequests.size());
    assertEquals(payment.reference(), ELECTROCO.statusRequests.getFirst());
    assertTrue(ELECTROCO.payments.containsKey(payment.reference()));

    clock.set(START.plusSeconds(10));
    assertEquals(1, retries.runOnce());
    Map<String, Object> unknown = paymentRow(payment.reference());
    Map<String, Object> hold = hold(payment.paymentId());
    assertAll(
        () -> assertEquals("Unknown", unknown.get("status")),
        () -> assertEquals(START.plusSeconds(70), instant(unknown.get("next_query_at"))),
        () -> assertEquals("HELD", hold.get("status")),
        () -> assertNull(hold.get("resolution_transaction_id")),
        () ->
            assertEquals(
                "Unknown",
                paymentStatus(customer, payment.reference()).required("status").asString()),
        () -> assertThatBalance(customer.walletId(), "WALLET_AVAILABLE", "147.50"),
        () -> assertThatBalance(customer.walletId(), "WALLET_HELD", "352.50"));

    clock.set(START.plusSeconds(70));
    assertEquals(1, retries.runOnce());
    assertEquals(2, ELECTROCO.statusRequests.size());
    assertEquals(payment.reference(), ELECTROCO.statusRequests.get(1));

    Map<String, Object> completed = paymentRow(payment.reference());
    List<Map<String, Object>> history = history(payment.paymentId());
    Map<String, Object> captured = hold(payment.paymentId());
    assertAll(
        () -> assertEquals("Completed", completed.get("status")),
        () -> assertNull(completed.get("next_query_at")),
        () -> assertEquals("CAPTURED", captured.get("status")),
        () -> assertEquals(5, history.size()),
        () -> assertEquals("Unknown", history.get(3).get("new_state")),
        () -> assertEquals("Completed", history.get(4).get("new_state")),
        () -> assertEquals("PAYMENT_COMPLETED", history.get(4).get("event")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", payment.paymentId())),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", payment.paymentId())),
        () -> assertEquals(2, paymentJournalCount(payment.paymentId())),
        () -> assertThatBalance(customer.walletId(), "WALLET_AVAILABLE", "147.50"),
        () -> assertThatBalance(customer.walletId(), "WALLET_HELD", "0.00"));

    clock.set(START.plusSeconds(3600));
    assertEquals(0, retries.runOnce());
    assertEquals(2, ELECTROCO.statusRequests.size());
    assertEquals("Completed", paymentRow(payment.reference()).get("status"));
    assertEquals(2, paymentJournalCount(payment.paymentId()));
  }

  @Test
  void delayedElectroCoNonFinalAnswersStopAfterThreeQueriesKeepingHold() throws Exception {
    ELECTROCO.statusAvailable = false;
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc2-nonfinal-fund");
    PaymentFixture payment = admitSlowPayment(customer, "hc2-nonfinal-pay");

    assertEquals("SentToBiller", paymentRow(payment.reference()).get("status"));
    assertEquals(1, ELECTROCO.statusRequests.size());

    clock.set(START.plusSeconds(10));
    assertEquals(1, retries.runOnce());
    Instant unknownAt = START.plusSeconds(10);
    assertEquals("Unknown", paymentRow(payment.reference()).get("status"));
    assertEquals("HELD", hold(payment.paymentId()).get("status"));

    clock.set(unknownAt.plusSeconds(60));
    assertEquals(1, retries.runOnce());
    assertEquals(2, ELECTROCO.statusRequests.size());
    assertEquals(1, paymentRow(payment.reference()).get("query_retry_count"));
    assertEquals(
        unknownAt.plusSeconds(300), instant(paymentRow(payment.reference()).get("next_query_at")));

    clock.set(unknownAt.plusSeconds(300));
    assertEquals(1, retries.runOnce());
    assertEquals(3, ELECTROCO.statusRequests.size());
    assertEquals(2, paymentRow(payment.reference()).get("query_retry_count"));
    assertEquals(
        unknownAt.plusSeconds(900), instant(paymentRow(payment.reference()).get("next_query_at")));

    clock.set(unknownAt.plusSeconds(900));
    assertEquals(1, retries.runOnce());
    assertEquals(4, ELECTROCO.statusRequests.size());
    Map<String, Object> exhausted = paymentRow(payment.reference());
    assertAll(
        () -> assertEquals("Unknown", exhausted.get("status")),
        () -> assertEquals(3, exhausted.get("query_retry_count")),
        () -> assertNull(exhausted.get("next_query_at")),
        () -> assertEquals("HELD", hold(payment.paymentId()).get("status")),
        () -> assertEquals(1, paymentJournalCount(payment.paymentId())),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", payment.paymentId())),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", payment.paymentId())),
        () -> assertThatBalance(customer.walletId(), "WALLET_AVAILABLE", "147.50"),
        () -> assertThatBalance(customer.walletId(), "WALLET_HELD", "352.50"));
    assertTrue(
        ELECTROCO.statusRequests.stream().allMatch(payment.reference()::equals),
        "Every status query uses the original PayLink reference");

    clock.set(unknownAt.plusSeconds(3600));
    assertEquals(0, retries.runOnce());
    assertEquals(4, ELECTROCO.statusRequests.size());
    assertEquals("Unknown", paymentRow(payment.reference()).get("status"));
  }

  private PaymentFixture admitSlowPayment(Customer customer, String key) throws Exception {
    UUID quoteId = inquire(customer, SLOW_METER);
    Response response = postPayment(customer, key, quoteBody(quoteId));
    assertEquals(202, response.status(), response.body());
    String reference = json.readTree(response.body()).required("reference").asString();
    Map<String, Object> row = paymentRow(reference);
    assertEquals("SentToBiller", row.get("status"));
    return new PaymentFixture(customer, (UUID) row.get("id"), reference);
  }

  private JsonNode paymentStatus(Customer customer, String reference) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(get("/api/v1/payments/" + reference).with(customer.principal()))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    return json.readTree(response.getContentAsByteArray());
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "hc2.customer." + sequence + "@example.test";
    String phone = String.format("012%08d", 71000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "HC2 Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                "Hc2-Test!23"))))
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

  private UUID inquire(Customer customer, String meterNumber) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/bill-inquiries")
                    .with(customer.principal())
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "billerCode",
                                "ELECTROCO",
                                "serviceCode",
                                "ELECTRICITY",
                                "inputs",
                                Map.of("meter_number", meterNumber)))))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    return UUID.fromString(
        json.readTree(response.getContentAsByteArray()).required("quoteId").asString());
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
        SELECT id, status, next_query_at, query_retry_count, biller_reference
        FROM payments WHERE reference = ?
        """,
        reference);
  }

  private List<Map<String, Object>> history(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT sequence_number, previous_state, new_state, event
        FROM payment_status_history WHERE payment_id = ? ORDER BY sequence_number
        """,
        paymentId);
  }

  private List<Map<String, Object>> attempts(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT attempt_number, operation, status, normalized_outcome, biller_reference
        FROM biller_attempts WHERE payment_id = ? ORDER BY attempt_number
        """,
        paymentId);
  }

  private Map<String, Object> hold(UUID paymentId) {
    return jdbc.queryForMap(
        "SELECT status, resolution_transaction_id FROM wallet_holds WHERE payment_id = ?",
        paymentId);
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

  private void assertThatBalance(UUID walletId, String accountKind, String expected) {
    BigDecimal actual =
        jdbc.queryForObject(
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
    assertEquals(new BigDecimal(expected), actual);
  }

  private static Instant instant(Object value) {
    return value == null ? null : ((Timestamp) value).toInstant();
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class ClockConfig {
    @Bean
    AdjustableClock hc2TestClock() {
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

  /** Minimal ElectroCo v2 delayed fixture matching mock-billers/electroco slow-meter behaviour. */
  static final class DelayedElectroCoMock {
    private final HttpServer server;
    private final ExecutorService executor;
    final Map<String, Boolean> payments = new ConcurrentHashMap<>();
    final List<String> statusRequests = Collections.synchronizedList(new ArrayList<>());
    volatile boolean statusAvailable = true;

    private DelayedElectroCoMock(HttpServer server, ExecutorService executor) {
      this.server = server;
      this.executor = executor;
    }

    static DelayedElectroCoMock start() {
      try {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor =
            Executors.newCachedThreadPool(
                runnable -> {
                  Thread thread = new Thread(runnable, "hc2-electroco-mock");
                  thread.setDaemon(true);
                  return thread;
                });
        server.setExecutor(executor);
        DelayedElectroCoMock mock = new DelayedElectroCoMock(server, executor);
        server.createContext("/v2/inquiries", mock::inquiry);
        server.createContext("/v2/payments", mock::payment);
        server.start();
        return mock;
      } catch (IOException failed) {
        throw new IllegalStateException("Could not start delayed ElectroCo fixture", failed);
      }
    }

    String baseUrl() {
      return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void reset() {
      payments.clear();
      statusRequests.clear();
      statusAvailable = true;
    }

    void stop() {
      server.stop(0);
      executor.shutdownNow();
    }

    private void inquiry(HttpExchange exchange) throws IOException {
      try {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String meterId = extractText(body, "meterId");
        if (!"POST".equals(exchange.getRequestMethod()) || meterId == null) {
          respond(exchange, 400, "{}");
          return;
        }
        respond(
            exchange, 200, "{\"amountPiasters\":35000,\"invoiceRef\":\"EL-INV-" + meterId + "\"}");
      } catch (RuntimeException malformed) {
        respond(exchange, 400, "{}");
      }
    }

    private void payment(HttpExchange exchange) throws IOException {
      String path = exchange.getRequestURI().getPath();
      if ("GET".equals(exchange.getRequestMethod()) && path.startsWith("/v2/payments/")) {
        String reference = path.substring("/v2/payments/".length());
        statusRequests.add(reference);
        if (!payments.containsKey(reference)) {
          respond(exchange, 404, "{}");
        } else if (!statusAvailable) {
          respond(exchange, 503, "{}");
        } else {
          respond(
              exchange, 200, "{\"status\":\"CONFIRMED\",\"receiptRef\":\"EL-" + reference + "\"}");
        }
        return;
      }
      if (!"POST".equals(exchange.getRequestMethod())) {
        respond(exchange, 404, "{}");
        return;
      }
      String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      String reference = extractText(body, "requestRef");
      String meterId = extractText(body, "meterId");
      if (reference == null || meterId == null) {
        respond(exchange, 400, "{}");
        return;
      }
      payments.putIfAbsent(reference, Boolean.TRUE);
      if (SLOW_METER.equals(meterId)) {
        try {
          Thread.sleep(12_000L);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        }
      }
      try {
        respond(
            exchange, 200, "{\"status\":\"CONFIRMED\",\"receiptRef\":\"EL-" + reference + "\"}");
      } catch (IOException clientTimedOut) {
        // The adapter deadline (10s) intentionally closed the connection before the 12s reply.
      }
    }

    private static String extractText(String json, String field) {
      String marker = "\"" + field + "\"";
      int at = json.indexOf(marker);
      if (at < 0) {
        return null;
      }
      int colon = json.indexOf(':', at + marker.length());
      int firstQuote = json.indexOf('"', colon + 1);
      int secondQuote = json.indexOf('"', firstQuote + 1);
      return firstQuote < 0 || secondQuote < 0 ? null : json.substring(firstQuote + 1, secondQuote);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
      byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, bytes.length);
      try (OutputStream output = exchange.getResponseBody()) {
        output.write(bytes);
      }
    }
  }

  private record Customer(UUID accountId, UUID walletId, RequestPostProcessor principal) {}

  private record PaymentFixture(Customer customer, UUID paymentId, String reference) {}

  private record Response(int status, String body) {}
}
