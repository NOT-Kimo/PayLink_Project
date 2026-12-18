package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import com.paylink.payment.domain.PaymentDispatchService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
class PaymentDispatchApiTest {

  private static final AtomicInteger SEQUENCE = new AtomicInteger();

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
  @Autowired private PaymentDispatchService dispatcher;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
  }

  @Test
  void admissionDispatchesAfterCommitAndPersistsSentToBillerWithConfiguredDeadline()
      throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "dispatch-fund-01");
    UUID quoteId = inquire(customer);
    String body = quoteBody(quoteId);

    List<BillerSubmission> submissions = new ArrayList<>();
    AtomicBoolean transactionActive = new AtomicBoolean(true);
    AtomicReference<String> statusAtSubmit = new AtomicReference<>();
    AtomicInteger attemptsAtSubmit = new AtomicInteger(-1);
    AtomicInteger historyAtSubmit = new AtomicInteger(-1);
    when(billers.submit(any()))
        .thenAnswer(
            invocation -> {
              BillerSubmission submission = invocation.getArgument(0);
              submissions.add(submission);
              transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
              statusAtSubmit.set(
                  jdbc.queryForObject(
                      "SELECT status FROM payments WHERE reference = ?",
                      String.class,
                      submission.paymentReference()));
              attemptsAtSubmit.set(
                  jdbc.queryForObject(
                      """
                      SELECT count(*) FROM biller_attempts
                      WHERE payment_id = ? AND operation = 'SUBMIT' AND status = 'STARTED'
                      """,
                      Integer.class,
                      submission.paymentId()));
              historyAtSubmit.set(
                  jdbc.queryForObject(
                      "SELECT count(*) FROM payment_status_history WHERE payment_id = ?",
                      Integer.class,
                      submission.paymentId()));
              return BillerResult.accepted("EL-REF-1001");
            });

    Instant before = Instant.now();
    Response response = postPayment(customer, "dispatch-pay-01", body);
    Instant after = Instant.now();

    assertEquals(202, response.status(), response.body());
    JsonNode admitted = json.readTree(response.body());
    String reference = admitted.required("reference").asString();
    Map<String, Object> payment =
        jdbc.queryForMap(
            """
            SELECT id, status, next_query_at, biller_reference
            FROM payments WHERE reference = ?
            """,
            reference);
    UUID paymentId = (UUID) payment.get("id");
    List<Map<String, Object>> history =
        jdbc.queryForList(
            """
            SELECT sequence_number, previous_state, new_state, event, actor_account_id
            FROM payment_status_history WHERE payment_id = ? ORDER BY sequence_number
            """,
            paymentId);
    List<Map<String, Object>> attempts =
        jdbc.queryForList(
            """
            SELECT attempt_number, operation, status, normalized_outcome, biller_reference,
                   error_code, finished_at
            FROM biller_attempts WHERE payment_id = ? ORDER BY attempt_number
            """,
            paymentId);
    Instant deadline = ((Timestamp) payment.get("next_query_at")).toInstant();
    Response replay = postPayment(customer, "dispatch-pay-01", body);

    assertEquals(1, submissions.size());
    BillerSubmission submitted = submissions.getFirst();
    assertAll(
        () -> assertEquals("FundsHeld", admitted.required("status").asString()),
        () -> assertEquals(202, replay.status(), replay.body()),
        () -> assertEquals(admitted, json.readTree(replay.body())),
        () -> assertEquals("SentToBiller", payment.get("status")),
        () -> assertEquals("EL-REF-1001", payment.get("biller_reference")),
        () -> assertFalse(deadline.isBefore(before.plusSeconds(41))),
        () -> assertFalse(deadline.isAfter(after.plusSeconds(43))),
        () -> assertEquals(3, history.size()),
        () -> assertEquals(3, history.get(2).get("sequence_number")),
        () -> assertEquals("FundsHeld", history.get(2).get("previous_state")),
        () -> assertEquals("SentToBiller", history.get(2).get("new_state")),
        () -> assertEquals("SENT_TO_BILLER", history.get(2).get("event")),
        () -> assertNull(history.get(2).get("actor_account_id")),
        () -> assertEquals(1, attempts.size()),
        () -> assertEquals(1, attempts.getFirst().get("attempt_number")),
        () -> assertEquals("SUBMIT", attempts.getFirst().get("operation")),
        () -> assertEquals("COMPLETED", attempts.getFirst().get("status")),
        () -> assertEquals("ACCEPTED", attempts.getFirst().get("normalized_outcome")),
        () -> assertEquals("EL-REF-1001", attempts.getFirst().get("biller_reference")),
        () -> assertNull(attempts.getFirst().get("error_code")),
        () -> assertNotNull(attempts.getFirst().get("finished_at")),
        () -> assertFalse(transactionActive.get()),
        () -> assertEquals("SentToBiller", statusAtSubmit.get()),
        () -> assertEquals(1, attemptsAtSubmit.get()),
        () -> assertEquals(3, historyAtSubmit.get()),
        () -> assertEquals("ELECTROCO", submitted.billerCode()),
        () -> assertEquals("ELECTRICITY", submitted.serviceCode()),
        () -> assertEquals(paymentId, submitted.paymentId()),
        () -> assertEquals(reference, submitted.paymentReference()),
        () -> assertEquals(Map.of("meter_number", "1000000001"), submitted.inputs()),
        () -> assertThat(submitted.billAmount()).isEqualByComparingTo("350.00"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("352.50"));
    verify(billers, times(1)).submit(any());
    verify(billers, never()).queryStatus(any());
  }

  @Test
  void rejectedAdmissionNeverDispatches() throws Exception {
    Customer customer = registerCustomer();
    UUID quoteId = inquire(customer);

    Response response = postPayment(customer, "dispatch-reject-01", quoteBody(quoteId));

    verifyNoInteractions(billers);
    assertEquals(422, response.status(), response.body());
    Map<String, Object> payment =
        jdbc.queryForMap(
            "SELECT id, status FROM payments WHERE customer_account_id = ?", customer.accountId());
    assertAll(
        () ->
            assertEquals(
                "INSUFFICIENT_FUNDS", json.readTree(response.body()).required("code").asString()),
        () -> assertEquals("Rejected", payment.get("status")),
        () -> assertEquals(0, attemptCount((UUID) payment.get("id"))),
        () ->
            assertEquals(
                2,
                jdbc.queryForObject(
                    "SELECT count(*) FROM payment_status_history WHERE payment_id = ?",
                    Integer.class,
                    payment.get("id"))));
  }

  @Test
  void ambiguousSubmitQueriesOriginalReferenceAndNeverResubmits() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "dispatch-fund-03");
    UUID quoteId = inquire(customer);
    when(billers.submit(any()))
        .thenReturn(BillerResult.noFinalResult("TIMEOUT", "Biller timed out"));
    when(billers.queryStatus(any())).thenReturn(BillerResult.accepted("EL-QUERY-9"));

    Response response = postPayment(customer, "dispatch-pay-03", quoteBody(quoteId));

    assertEquals(202, response.status(), response.body());
    String reference = json.readTree(response.body()).required("reference").asString();
    Map<String, Object> payment =
        jdbc.queryForMap(
            "SELECT id, status, biller_reference FROM payments WHERE reference = ?", reference);
    UUID paymentId = (UUID) payment.get("id");
    ArgumentCaptor<BillerStatusQuery> query = ArgumentCaptor.forClass(BillerStatusQuery.class);
    verify(billers, times(1)).submit(any());
    verify(billers, times(1)).queryStatus(query.capture());
    List<Map<String, Object>> attempts = attempts(paymentId);
    BillerStatusQuery queryRequest = query.getValue();

    assertAll(
        () -> assertEquals("SentToBiller", payment.get("status")),
        () -> assertEquals("EL-QUERY-9", payment.get("biller_reference")),
        () -> assertEquals("ELECTROCO", queryRequest.billerCode()),
        () -> assertEquals(paymentId, queryRequest.paymentId()),
        () -> assertEquals(reference, queryRequest.paymentReference()),
        () -> assertTrue(queryRequest.billerReference().isEmpty()),
        () -> assertEquals(2, attempts.size()),
        () -> assertEquals(1, attempts.get(0).get("attempt_number")),
        () -> assertEquals("SUBMIT", attempts.get(0).get("operation")),
        () -> assertEquals("NO_FINAL_RESULT", attempts.get(0).get("normalized_outcome")),
        () -> assertEquals("TIMEOUT", attempts.get(0).get("error_code")),
        () -> assertEquals(2, attempts.get(1).get("attempt_number")),
        () -> assertEquals("STATUS_QUERY", attempts.get(1).get("operation")),
        () -> assertEquals("COMPLETED", attempts.get(1).get("status")),
        () -> assertEquals("ACCEPTED", attempts.get(1).get("normalized_outcome")),
        () -> assertEquals("EL-QUERY-9", attempts.get(1).get("biller_reference")));

    assertEquals(0, dispatcher.resumePending());
    verify(billers, times(1)).submit(any());
    verify(billers, times(1)).queryStatus(any());
  }

  @Test
  void throwingSubmitIsRecordedAndQueriedWithoutResubmitting() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "dispatch-fund-04");
    UUID quoteId = inquire(customer);
    when(billers.submit(any())).thenThrow(new IllegalStateException("socket reset"));
    when(billers.queryStatus(any()))
        .thenReturn(BillerResult.noFinalResult("PROVIDER_UNAVAILABLE", "Biller unavailable"));

    Response response = postPayment(customer, "dispatch-pay-04", quoteBody(quoteId));

    assertEquals(202, response.status(), response.body());
    String reference = json.readTree(response.body()).required("reference").asString();
    Map<String, Object> payment =
        jdbc.queryForMap(
            "SELECT id, status, biller_reference FROM payments WHERE reference = ?", reference);
    UUID paymentId = (UUID) payment.get("id");
    ArgumentCaptor<BillerStatusQuery> query = ArgumentCaptor.forClass(BillerStatusQuery.class);
    verify(billers, times(1)).submit(any());
    verify(billers, times(1)).queryStatus(query.capture());
    List<Map<String, Object>> attempts = attempts(paymentId);

    assertAll(
        () -> assertEquals("SentToBiller", payment.get("status")),
        () -> assertNull(payment.get("biller_reference")),
        () -> assertEquals(reference, query.getValue().paymentReference()),
        () -> assertEquals(2, attempts.size()),
        () -> assertEquals("SUBMIT", attempts.get(0).get("operation")),
        () -> assertEquals("NO_FINAL_RESULT", attempts.get(0).get("normalized_outcome")),
        () -> assertEquals("PROVIDER_ERROR", attempts.get(0).get("error_code")),
        () -> assertEquals("STATUS_QUERY", attempts.get(1).get("operation")),
        () -> assertEquals("NO_FINAL_RESULT", attempts.get(1).get("normalized_outcome")),
        () -> assertEquals("PROVIDER_UNAVAILABLE", attempts.get(1).get("error_code")));
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "dispatch.api." + sequence + "@example.test";
    String phone = String.format("011%08d", 30000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Dispatch Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                "Dispatch-Test!23"))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
    JsonNode account = json.readTree(response.getContentAsByteArray());
    UUID accountId = UUID.fromString(account.required("accountId").asString());
    UUID walletId = UUID.fromString(account.required("walletId").asString());
    RequestPostProcessor customer =
        request -> {
          request.setUserPrincipal(accountId::toString);
          request.addUserRole("CUSTOMER");
          return request;
        };
    return new Customer(accountId, walletId, customer);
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
    assertEquals("350.00", body.required("billAmount").asString());
    assertEquals("2.50", body.required("fee").asString());
    assertEquals("352.50", body.required("total").asString());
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

  private int attemptCount(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM biller_attempts WHERE payment_id = ?", Integer.class, paymentId);
  }

  private List<Map<String, Object>> attempts(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT attempt_number, operation, status, normalized_outcome, biller_reference, error_code
        FROM biller_attempts WHERE payment_id = ? ORDER BY attempt_number
        """,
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
