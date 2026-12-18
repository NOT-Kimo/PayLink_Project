package com.paylink.payment;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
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

/**
 * HC1: replaying the same payment after completion returns the original result with no new effects.
 */
@SpringBootTest(properties = {"paylink.billers.inquiry.fixture-enabled=true"})
@Testcontainers
class Hc1ReplayAfterCompletionAcceptanceTest {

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
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-HC1-1"));
  }

  @Test
  void sameKeyReplayAfterCompletionReturnsOriginalResponseAndPostsNothingTwice() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc1-fund");
    UUID quoteId = inquire(customer);
    Response first = postPayment(customer, "hc1-pay-key", quoteBody(quoteId));
    assertEquals(202, first.status(), first.body());
    String reference = json.readTree(first.body()).required("reference").asString();
    UUID paymentId =
        jdbc.queryForObject("SELECT id FROM payments WHERE reference = ?", UUID.class, reference);
    assertEquals("SentToBiller", paymentRow(reference).get("status"));
    verify(billers, times(1)).submit(any());

    ResolutionResult resolved =
        results.resolve(
            "ELECTROCO",
            reference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "hc1-complete-1",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, resolved);
    assertEquals("Completed", paymentRow(reference).get("status"));

    Response replay = postPayment(customer, "hc1-pay-key", quoteBody(quoteId));
    UUID secondQuote = inquire(customer);
    Response conflict = postPayment(customer, "hc1-pay-key", quoteBody(secondQuote));

    assertAll(
        () -> assertEquals(202, replay.status(), replay.body()),
        () ->
            assertEquals(first.body(), replay.body(), "Replay returns the original saved response"),
        () -> assertEquals(409, conflict.status(), conflict.body()),
        () ->
            assertEquals(
                "IDEMPOTENCY_CONFLICT", json.readTree(conflict.body()).required("code").asString()),
        () ->
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM payments WHERE customer_account_id = ?",
                    Integer.class,
                    customer.accountId())),
        () ->
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM wallet_holds WHERE payment_id = ?",
                    Integer.class,
                    paymentId)),
        () ->
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM ledger_transactions WHERE payment_id = ? AND operation_key = ?",
                    Integer.class,
                    paymentId,
                    paymentId + ":CAPTURE")),
        () ->
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT count(*) FROM audit_events WHERE action = 'PAYMENT_CAPTURED' AND subject_id = ?",
                    Integer.class,
                    paymentId)));
    verify(billers, times(1)).submit(any());
    verify(billers, times(0)).queryStatus(any());
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "HC1 Fixture",
                                "email",
                                "hc1.customer." + sequence + "@example.test",
                                "phone",
                                String.format("012%08d", 72000000 + sequence),
                                "password",
                                "Hc1-Test!23"))))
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
    return new Customer(accountId, principal);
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

  private Map<String, Object> paymentRow(String reference) {
    return jdbc.queryForMap("SELECT id, status FROM payments WHERE reference = ?", reference);
  }

  private record Customer(UUID accountId, RequestPostProcessor principal) {}

  private record Response(int status, String body) {}
}
