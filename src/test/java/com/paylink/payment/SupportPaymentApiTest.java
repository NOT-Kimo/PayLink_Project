package com.paylink.payment;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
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

@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-deadline=42s",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class SupportPaymentApiTest {

  private static final String SUPPORT_PAYMENTS = "/api/v1/support/payments";
  private static final AtomicInteger SEQUENCE = new AtomicInteger();
  private static final FailureReason REFUSAL =
      new FailureReason("AMOUNT_EXCEEDS_BILL", "Payment exceeds the bill amount.");
  private static final RequestPostProcessor SUPPORT =
      request -> {
        request.setUserPrincipal(new UUID(0, 901)::toString);
        request.addUserRole("SUPPORT");
        return request;
      };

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
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-SUPPORT-1001"));
  }

  @Test
  void supportViewsCompletedPaymentWithHistoryJournalsAndNotification() throws Exception {
    PaymentFixture fixture = sentPayment();
    ResolutionResult resolved =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-support-confirm-1",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, resolved);
    insertNotification(fixture, "SENT", 0, "support-completed-sms-1");

    Response response = getSupportPayment(fixture.reference());

    assertEquals(200, response.status(), response.body());
    JsonNode body = json.readTree(response.body());
    JsonNode history = body.required("history");
    JsonNode journals = body.required("journals");
    JsonNode notifications = body.required("notifications");
    assertAll(
        () -> assertEquals(fixture.reference(), body.required("reference").asString()),
        () -> assertEquals("Completed", body.required("status").asString()),
        () -> assertEquals("ELECTROCO", body.required("billerCode").asString()),
        () -> assertEquals("EL-SUPPORT-1001", body.required("billerReference").asString()),
        () -> assertEquals("350.00", body.required("billAmount").asString()),
        () -> assertEquals("2.50", body.required("fee").asString()),
        () -> assertEquals("352.50", body.required("total").asString()),
        () -> assertEquals("EGP", body.required("currency").asString()),
        () ->
            assertTrue(
                body.path("failureCode").isMissingNode() || body.path("failureCode").isNull()),
        () -> assertTrue(body.path("reason").isMissingNode() || body.path("reason").isNull()),
        () -> assertTrue(body.required("createdAt").isTextual()),
        () -> assertTrue(body.required("finalizedAt").isTextual()),
        () -> assertEquals(4, history.size()),
        () -> assertEquals(1, history.get(0).required("sequence").asInt()),
        () ->
            assertTrue(
                history.get(0).path("previousState").isMissingNode()
                    || history.get(0).path("previousState").isNull()),
        () -> assertEquals("Initiated", history.get(0).required("newState").asString()),
        () -> assertEquals("PAYMENT_INITIATED", history.get(0).required("event").asString()),
        () -> assertTrue(history.get(0).required("occurredAt").isTextual()),
        () -> assertEquals(2, history.get(1).required("sequence").asInt()),
        () -> assertEquals("Initiated", history.get(1).required("previousState").asString()),
        () -> assertEquals("FundsHeld", history.get(1).required("newState").asString()),
        () -> assertEquals("FUNDS_HELD", history.get(1).required("event").asString()),
        () -> assertEquals(3, history.get(2).required("sequence").asInt()),
        () -> assertEquals("FundsHeld", history.get(2).required("previousState").asString()),
        () -> assertEquals("SentToBiller", history.get(2).required("newState").asString()),
        () -> assertEquals("SENT_TO_BILLER", history.get(2).required("event").asString()),
        () ->
            assertTrue(
                history.get(2).path("actorAccountId").isMissingNode()
                    || history.get(2).path("actorAccountId").isNull()),
        () -> assertEquals(4, history.get(3).required("sequence").asInt()),
        () -> assertEquals("SentToBiller", history.get(3).required("previousState").asString()),
        () -> assertEquals("Completed", history.get(3).required("newState").asString()),
        () -> assertEquals("PAYMENT_COMPLETED", history.get(3).required("event").asString()),
        () ->
            assertTrue(
                history.get(3).path("reason").isMissingNode()
                    || history.get(3).path("reason").isNull()),
        () -> assertEquals(2, journals.size()),
        () -> assertEquals("HOLD", journals.get(0).required("operationType").asString()),
        () -> assertTrue(!journals.get(0).required("journalId").asString().isBlank()),
        () -> assertTrue(journals.get(0).required("postedAt").isTextual()),
        () -> assertEquals("CAPTURE", journals.get(1).required("operationType").asString()),
        () -> assertEquals(1, notifications.size()),
        () -> assertEquals("SMS", notifications.get(0).required("channel").asString()),
        () -> assertEquals("SENT", notifications.get(0).required("status").asString()),
        () -> assertEquals(0, notifications.get(0).required("retryCount").asInt()),
        () -> assertTrue(notifications.get(0).required("createdAt").isTextual()),
        () -> assertTrue(notifications.get(0).required("lastAttemptAt").isTextual()),
        () -> assertTrue(notifications.get(0).required("sentAt").isTextual()));
  }

  @Test
  void supportViewsRefundedPaymentWithFailureHistoryReleaseAndUndeliveredNotification()
      throws Exception {
    PaymentFixture fixture = sentPayment();
    ResolutionResult resolved =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.REFUSED,
            ResolutionSource.CALLBACK,
            "cb-support-refuse-1",
            Optional.of(REFUSAL));
    assertEquals(ResolutionResult.APPLIED, resolved);
    insertNotification(fixture, "UNDELIVERED", 3, "support-refused-sms-1");

    Response response = getSupportPayment(fixture.reference());

    assertEquals(200, response.status(), response.body());
    JsonNode body = json.readTree(response.body());
    JsonNode history = body.required("history");
    JsonNode journals = body.required("journals");
    JsonNode notifications = body.required("notifications");
    assertAll(
        () -> assertEquals(fixture.reference(), body.required("reference").asString()),
        () -> assertEquals("Refunded", body.required("status").asString()),
        () -> assertEquals("ELECTROCO", body.required("billerCode").asString()),
        () -> assertEquals("EL-SUPPORT-1001", body.required("billerReference").asString()),
        () -> assertEquals("350.00", body.required("billAmount").asString()),
        () -> assertEquals("2.50", body.required("fee").asString()),
        () -> assertEquals("352.50", body.required("total").asString()),
        () -> assertEquals("EGP", body.required("currency").asString()),
        () -> assertEquals("AMOUNT_EXCEEDS_BILL", body.required("failureCode").asString()),
        () -> assertEquals("Payment exceeds the bill amount.", body.required("reason").asString()),
        () -> assertTrue(body.required("createdAt").isTextual()),
        () -> assertTrue(body.required("finalizedAt").isTextual()),
        () -> assertEquals(5, history.size()),
        () -> assertEquals(4, history.get(3).required("sequence").asInt()),
        () -> assertEquals("SentToBiller", history.get(3).required("previousState").asString()),
        () -> assertEquals("Failed", history.get(3).required("newState").asString()),
        () -> assertEquals("PAYMENT_FAILED", history.get(3).required("event").asString()),
        () ->
            assertEquals(
                "Payment exceeds the bill amount.", history.get(3).required("reason").asString()),
        () -> assertEquals(5, history.get(4).required("sequence").asInt()),
        () -> assertEquals("Failed", history.get(4).required("previousState").asString()),
        () -> assertEquals("Refunded", history.get(4).required("newState").asString()),
        () -> assertEquals("PAYMENT_REFUNDED", history.get(4).required("event").asString()),
        () ->
            assertEquals(
                "Payment exceeds the bill amount.", history.get(4).required("reason").asString()),
        () -> assertEquals(2, journals.size()),
        () -> assertEquals("HOLD", journals.get(0).required("operationType").asString()),
        () -> assertEquals("RELEASE", journals.get(1).required("operationType").asString()),
        () -> assertTrue(!journals.get(1).required("journalId").asString().isBlank()),
        () -> assertEquals(1, notifications.size()),
        () -> assertEquals("SMS", notifications.get(0).required("channel").asString()),
        () -> assertEquals("UNDELIVERED", notifications.get(0).required("status").asString()),
        () -> assertEquals(3, notifications.get(0).required("retryCount").asInt()),
        () -> assertTrue(notifications.get(0).required("createdAt").isTextual()),
        () -> assertTrue(notifications.get(0).required("lastAttemptAt").isTextual()),
        () ->
            assertTrue(
                notifications.get(0).path("sentAt").isMissingNode()
                    || notifications.get(0).path("sentAt").isNull()));
  }

  @Test
  void owningCustomerGets403OnSupportView() throws Exception {
    PaymentFixture fixture = sentPayment();
    ResolutionResult resolved =
        results.resolve(
            "ELECTROCO",
            fixture.reference(),
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "cb-support-confirm-403",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, resolved);

    MockHttpServletResponse raw =
        mvc.perform(
                get(SUPPORT_PAYMENTS + "/" + fixture.reference())
                    .with(fixture.customer().principal()))
            .andReturn()
            .getResponse();

    assertAll(
        () -> assertEquals(403, raw.getStatus(), raw.getContentAsString()),
        () ->
            assertEquals(
                "FORBIDDEN",
                json.readTree(raw.getContentAsByteArray()).required("code").asString()));
  }

  @Test
  void unknownReferenceReturns404ForSupport() throws Exception {
    Response response = getSupportPayment("PL-UNKNOWN-SUPPORT-0001");

    assertAll(
        () -> assertEquals(404, response.status(), response.body()),
        () ->
            assertEquals("NOT_FOUND", json.readTree(response.body()).required("code").asString()));
  }

  @Test
  void unauthenticatedRequestReturns401() throws Exception {
    MockHttpServletResponse raw =
        mvc.perform(get(SUPPORT_PAYMENTS + "/PL-UNKNOWN-SUPPORT-0001")).andReturn().getResponse();

    assertAll(
        () -> assertEquals(401, raw.getStatus(), raw.getContentAsString()),
        () ->
            assertEquals(
                "UNAUTHENTICATED",
                json.readTree(raw.getContentAsByteArray()).required("code").asString()));
  }

  private PaymentFixture sentPayment() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "support-fund-" + SEQUENCE.get());
    UUID quoteId = inquire(customer);
    Response response = postPayment(customer, "support-pay-" + SEQUENCE.get(), quoteBody(quoteId));
    assertEquals(202, response.status(), response.body());
    String reference = json.readTree(response.body()).required("reference").asString();
    Map<String, Object> row =
        jdbc.queryForMap("SELECT id, status FROM payments WHERE reference = ?", reference);
    assertEquals("SentToBiller", row.get("status"));
    return new PaymentFixture(customer, (UUID) row.get("id"), reference);
  }

  private void insertNotification(
      PaymentFixture fixture, String status, int retryCount, String eventKey) {
    if ("SENT".equals(status)) {
      jdbc.update(
          """
          INSERT INTO notifications (
              template_code, recipient_account_id, payment_reference, event_key, channel,
              destination, rendered_body, status, retry_count, last_attempt_at, sent_at)
          VALUES ('PAYMENT_COMPLETED_SMS', ?, ?, ?, 'SMS', '+201000000000',
                  'Your payment completed', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
          """,
          fixture.customer().accountId(),
          fixture.reference(),
          eventKey,
          status,
          retryCount);
    } else {
      jdbc.update(
          """
          INSERT INTO notifications (
              template_code, recipient_account_id, payment_reference, event_key, channel,
              destination, rendered_body, status, retry_count, last_attempt_at, sent_at)
          VALUES ('PAYMENT_FAILED_SMS', ?, ?, ?, 'SMS', '+201000000000',
                  'Your payment failed', ?, ?, CURRENT_TIMESTAMP, NULL)
          """,
          fixture.customer().accountId(),
          fixture.reference(),
          eventKey,
          status,
          retryCount);
    }
  }

  private Response getSupportPayment(String reference) throws Exception {
    MockHttpServletResponse raw =
        mvc.perform(get(SUPPORT_PAYMENTS + "/" + reference).with(SUPPORT))
            .andReturn()
            .getResponse();
    return new Response(raw.getStatus(), raw.getContentAsString());
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "support.customer." + sequence + "@example.test";
    String phone = String.format("012%08d", 80000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Support Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                "Support-Test!23"))))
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

  private record Customer(UUID accountId, UUID walletId, RequestPostProcessor principal) {}

  private record PaymentFixture(Customer customer, UUID paymentId, String reference) {}

  private record Response(int status, String body) {}
}
