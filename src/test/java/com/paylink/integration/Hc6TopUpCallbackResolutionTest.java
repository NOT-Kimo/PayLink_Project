package com.paylink.integration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import java.math.BigDecimal;
import java.util.Map;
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
 * HC6: duplicate TopUpNet success callback completes and captures once through the real resolver.
 */
@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-enabled=true",
      "paylink.integration.callbacks.enabled=true",
      "paylink.integration.callbacks.topupnet-token=test-topupnet-callback-token",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class Hc6TopUpCallbackResolutionTest {

  private static final String CALLBACKS = "/api/v1/callbacks/topupnet";
  private static final String TOKEN_HEADER = "X-Mock-Callback-Token";
  private static final String TOKEN = "test-topupnet-callback-token";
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
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("TU-HC6-1"));
  }

  @Test
  void duplicateSuccessCallbackCompletesOnceAndSecondIsIgnoredAndLogged() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc6-fund");
    UUID quoteId = inquireTopUp(customer);
    Response admitted = postPayment(customer, "hc6-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);
    assertEquals("SentToBiller", paymentRow(reference).get("status"));

    String body = callbackBody("evt-hc6-success", reference, "SUCCESS", "TU-HC6-1", null);
    mvc.perform(callback(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processingStatus").value("PROCESSED"))
        .andExpect(jsonPath("$.result").value("CONFIRMED"));

    assertAll(
        () -> assertEquals("Completed", paymentRow(reference).get("status")),
        () -> assertEquals("CAPTURED", hold(paymentId).get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", paymentId)),
        () -> assertEquals(0, callbackEvent("evt-hc6-success").get("duplicate_count")),
        () -> assertEquals("PROCESSED", callbackEvent("evt-hc6-success").get("processing_status")),
        () ->
            assertEquals(
                new BigDecimal("449.00"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(new BigDecimal("0.00"), balance(customer.walletId(), "WALLET_HELD")));

    mvc.perform(callback(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processingStatus").value("DUPLICATE"))
        .andExpect(jsonPath("$.result").value("CONFIRMED"));

    assertAll(
        () -> assertEquals("Completed", paymentRow(reference).get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(1, callbackEvent("evt-hc6-success").get("duplicate_count")));

    String conflicting =
        callbackBody("evt-hc6-success", reference, "FAILED", "TU-HC6-1", "PROVIDER_DECLINED");
    mvc.perform(callback(conflicting))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CALLBACK_EVENT_CONFLICT"));
    assertEquals("Completed", paymentRow(reference).get("status"));
  }

  @Test
  void failedCallbackRefusesAndRefundsOnceWithSafeReason() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc6-failed-fund");
    UUID quoteId = inquireTopUp(customer);
    Response admitted = postPayment(customer, "hc6-failed-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);

    mvc.perform(
            callback(
                callbackBody(
                    "evt-hc6-failed", reference, "FAILED", "TU-HC6-FAILED", "PROVIDER_DECLINED")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.processingStatus").value("PROCESSED"))
        .andExpect(jsonPath("$.result").value("REFUSED"));

    Map<String, Object> payment = paymentRow(reference);
    assertAll(
        () -> assertEquals("Refunded", payment.get("status")),
        () -> assertEquals("PROVIDER_DECLINED", payment.get("failure_code")),
        () ->
            assertEquals("TopUpNet reported the top-up as failed.", payment.get("failure_reason")),
        () -> assertEquals("RELEASED", hold(paymentId).get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(1, auditCount("HOLD_RELEASED", paymentId)),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", paymentId)),
        () ->
            assertEquals(
                new BigDecimal("500.00"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(new BigDecimal("0.00"), balance(customer.walletId(), "WALLET_HELD")));
  }

  private org.springframework.test.web.servlet.RequestBuilder callback(String body) {
    return post(CALLBACKS).contentType(APPLICATION_JSON).header(TOKEN_HEADER, TOKEN).content(body);
  }

  private String callbackBody(
      String eventId, String reference, String status, String providerRef, String reasonCode) {
    Map<String, Object> payload = new java.util.LinkedHashMap<>();
    payload.put("eventId", eventId);
    payload.put("reference", reference);
    payload.put("status", status);
    payload.put("providerRef", providerRef);
    if (reasonCode != null) {
      payload.put("reasonCode", reasonCode);
    }
    return json.writeValueAsString(payload);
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
                                "HC6 Fixture",
                                "email",
                                "hc6.customer." + sequence + "@example.test",
                                "phone",
                                String.format("012%08d", 75000000 + sequence),
                                "password",
                                "Hc6-Test!23"))))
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

  private UUID inquireTopUp(Customer customer) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/bill-inquiries")
                    .with(customer.principal())
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"TOPUPNET","serviceCode":"TOPUP",
                         "inputs":{"phone_number":"01000000001","topup_amount":"50.00"}}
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

  private Map<String, Object> callbackEvent(String eventId) {
    return jdbc.queryForMap(
        """
        SELECT processing_status, duplicate_count, result, normalized_payload
        FROM callback_events WHERE event_key = ?
        """,
        eventId);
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

  private record Customer(UUID accountId, UUID walletId, RequestPostProcessor principal) {}

  private record Response(int status, String body) {}
}
