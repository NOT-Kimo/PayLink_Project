package com.paylink.payment;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.notification.domain.NotificationScheduler;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.sql.Timestamp;
import java.time.Instant;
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
 * HC3: a refused payment becomes Failed then Refunded, releases once and sends the reason by SMS.
 */
@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-enabled=true",
      "paylink.notifications.poll-interval=1h",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class Hc3RefusalSmsAcceptanceTest {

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
    when(billers.submit(any())).thenReturn(BillerResult.accepted("AQ-HC3-1"));
  }

  @Test
  void refusedPaymentRefundsOnceAndSmsContainsClearReason() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc3-fund");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "hc3-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);

    ResolutionResult resolved =
        results.resolve(
            "ELECTROCO",
            reference,
            FinalOutcome.REFUSED,
            ResolutionSource.CALLBACK,
            "hc3-refuse-1",
            Optional.of(
                new FailureReason("AMOUNT_EXCEEDS_BILL", "Payment exceeds the bill amount.")));
    assertEquals(ResolutionResult.APPLIED, resolved);

    Map<String, Object> payment = paymentRow(reference);
    Map<String, Object> hold = hold(paymentId);
    Map<String, Object> sms =
        jdbc.queryForMap(
            """
            SELECT template_code, channel, status, destination, rendered_body
            FROM notifications WHERE payment_reference = ?
            """,
            reference);
    assertAll(
        () -> assertEquals("Refunded", payment.get("status")),
        () -> assertEquals("AMOUNT_EXCEEDS_BILL", payment.get("failure_code")),
        () -> assertEquals("Payment exceeds the bill amount.", payment.get("failure_reason")),
        () -> assertEquals("RELEASED", hold.get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(1, auditCount("HOLD_RELEASED", paymentId)),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals("payment.outcome.v1.FAILED.SMS", sms.get("template_code")),
        () -> assertEquals("SMS", sms.get("channel")),
        () -> assertEquals("PENDING", sms.get("status")),
        () -> assertEquals(customer.phone(), sms.get("destination")),
        () ->
            assertEquals(
                "PayLink: payment of EGP 350.00 to ELECTROCO failed. Reason: Payment exceeds the bill amount.",
                sms.get("rendered_body")));

    scheduler.deliverDue(NOW);
    Map<String, Object> sent =
        jdbc.queryForMap(
            "SELECT status, sent_at FROM notifications WHERE payment_reference = ?", reference);
    assertAll(
        () -> assertEquals("SENT", sent.get("status")),
        () -> assertEquals(NOW, instant(sent.get("sent_at"))),
        () -> assertEquals("Refunded", paymentRow(reference).get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(1, auditCount("HOLD_RELEASED", paymentId)));
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String phone = String.format("012%08d", 74000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "HC3 Fixture",
                                "email",
                                "hc3.customer." + sequence + "@example.test",
                                "phone",
                                phone,
                                "password",
                                "Hc3-Test!23"))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
    JsonNode account = json.readTree(response.getContentAsByteArray());
    UUID accountId = UUID.fromString(account.required("accountId").asString());
    RequestPostProcessor principal =
        request -> {
          request.setUserPrincipal(accountId::toString);
          request.addUserRole("CUSTOMER");
          return request;
        };
    return new Customer(accountId, phone, principal);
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

  private static Instant instant(Object value) {
    return value == null ? null : ((Timestamp) value).toInstant();
  }

  private record Customer(UUID accountId, String phone, RequestPostProcessor principal) {}

  private record Response(int status, String body) {}
}
