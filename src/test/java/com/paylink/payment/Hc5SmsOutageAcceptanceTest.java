package com.paylink.payment;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.notification.domain.NotificationScheduler;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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

/**
 * HC5: payment completes even when the SMS provider is down; SMS retries 3 times then is
 * undelivered.
 */
@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-enabled=true",
      "paylink.notifications.poll-interval=1h",
      "paylink.notifications.retry-delay=1m",
      "paylink.notifications.simulated-sms-failures=4",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class Hc5SmsOutageAcceptanceTest {

  private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
  private static final AtomicInteger SEQUENCE = new AtomicInteger();

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PaymentResultPort results;
  @Autowired private NotificationScheduler scheduler;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-HC5-1"));
  }

  @Test
  void paymentCompletesWhileSmsFailsFourAttemptsThenBecomesUndelivered() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc5-fund");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "hc5-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);

    ResolutionResult resolved =
        results.resolve(
            "ELECTROCO",
            reference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "hc5-confirm-1",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, resolved);
    assertEquals("Completed", paymentRow(reference).get("status"));
    assertEquals(2, paymentJournalCount(paymentId));
    assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId));

    List<Map<String, Object>> rows = notifications(reference);
    assertEquals(1, rows.size(), "One SMS row for the customer phone");
    Map<String, Object> pending = rows.getFirst();
    assertAll(
        () -> assertEquals("payment.outcome.v1.COMPLETED.SMS", pending.get("template_code")),
        () -> assertEquals("SMS", pending.get("channel")),
        () -> assertEquals("PENDING", pending.get("status")),
        () -> assertEquals(0, pending.get("retry_count")),
        () -> assertEquals(customer.phone(), pending.get("destination")),
        () ->
            assertEquals(
                "PayLink: payment of EGP 350.00 to ELECTROCO is completed.",
                pending.get("rendered_body")));

    scheduler.deliverDue(NOW);
    Map<String, Object> firstRetry = notification(reference);
    assertAll(
        () -> assertEquals("RETRY_PENDING", firstRetry.get("status")),
        () -> assertEquals(1, firstRetry.get("retry_count")),
        () -> assertEquals("SIMULATED_SMS_OUTAGE", firstRetry.get("last_error_code")),
        () -> assertEquals(NOW.plusSeconds(60), instant(firstRetry.get("next_attempt_at"))),
        () -> assertNull(firstRetry.get("sent_at")));
    assertEquals("Completed", paymentRow(reference).get("status"));
    assertEquals(2, paymentJournalCount(paymentId));

    scheduler.deliverDue(NOW.plusSeconds(60));
    assertEquals(2, notification(reference).get("retry_count"));
    scheduler.deliverDue(NOW.plusSeconds(120));
    assertEquals(3, notification(reference).get("retry_count"));
    scheduler.deliverDue(NOW.plusSeconds(180));

    Map<String, Object> undelivered = notification(reference);
    assertAll(
        () -> assertEquals("UNDELIVERED", undelivered.get("status")),
        () -> assertEquals(3, undelivered.get("retry_count")),
        () -> assertNull(undelivered.get("next_attempt_at")),
        () -> assertNull(undelivered.get("sent_at")),
        () -> assertEquals("SIMULATED_SMS_OUTAGE", undelivered.get("last_error_code")),
        () -> assertEquals("Completed", paymentRow(reference).get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () ->
            assertEquals(
                new BigDecimal("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(new BigDecimal("0.00"), balance(customer.walletId(), "WALLET_HELD")));
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String phone = String.format("012%08d", 73000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "HC5 Fixture",
                                "email",
                                "hc5.customer." + sequence + "@example.test",
                                "phone",
                                phone,
                                "password",
                                "Hc5-Test!23"))))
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
    return new Customer(accountId, walletId, phone, principal);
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

  private UUID paymentId(String reference) {
    return jdbc.queryForObject(
        "SELECT id FROM payments WHERE reference = ?", UUID.class, reference);
  }

  private Map<String, Object> paymentRow(String reference) {
    return jdbc.queryForMap(
        "SELECT id, status, failure_code, failure_reason FROM payments WHERE reference = ?",
        reference);
  }

  private List<Map<String, Object>> notifications(String reference) {
    return jdbc.queryForList(
        """
        SELECT template_code, channel, status, retry_count, next_attempt_at, sent_at,
               last_error_code, destination, rendered_body
        FROM notifications WHERE payment_reference = ? ORDER BY channel
        """,
        reference);
  }

  private Map<String, Object> notification(String reference) {
    return notifications(reference).getFirst();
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

  private record Customer(
      UUID accountId, UUID walletId, String phone, RequestPostProcessor principal) {}

  private record Response(int status, String body) {}
}
