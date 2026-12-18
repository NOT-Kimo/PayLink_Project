package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.payment.domain.PaymentDispatchService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
      "paylink.payments.dispatch-enabled=false",
      "paylink.payments.dispatch-deadline=42s",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class PaymentDispatchRecoveryTest {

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
  void resumeDispatchesUnclaimedFundsHeldPaymentOnce() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "resume-fund-01");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "resume-pay-01", quoteBody(quoteId));

    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    verifyNoInteractions(billers);
    Map<String, Object> before =
        jdbc.queryForMap(
            "SELECT id, status, next_query_at FROM payments WHERE reference = ?", reference);
    UUID paymentId = (UUID) before.get("id");
    assertEquals("FundsHeld", before.get("status"));
    assertEquals(0, attemptCount(paymentId));

    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-RESUME-1"));
    Instant beforeResume = Instant.now();
    int first = dispatcher.resumePending();
    Instant afterResume = Instant.now();
    int second = dispatcher.resumePending();

    verify(billers, times(1)).submit(any());
    Map<String, Object> after =
        jdbc.queryForMap(
            """
            SELECT status, next_query_at, biller_reference
            FROM payments WHERE id = ?
            """,
            paymentId);
    Instant deadline = ((Timestamp) after.get("next_query_at")).toInstant();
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
            SELECT attempt_number, operation, status, normalized_outcome, biller_reference
            FROM biller_attempts WHERE payment_id = ? ORDER BY attempt_number
            """,
            paymentId);
    assertAll(
        () -> assertEquals(1, first),
        () -> assertEquals(0, second),
        () -> assertEquals("SentToBiller", after.get("status")),
        () -> assertEquals("EL-RESUME-1", after.get("biller_reference")),
        () -> assertFalse(deadline.isBefore(beforeResume.plusSeconds(41))),
        () -> assertFalse(deadline.isAfter(afterResume.plusSeconds(43))),
        () -> assertEquals(3, history.size()),
        () -> assertEquals("SentToBiller", history.get(2).get("new_state")),
        () -> assertEquals("SENT_TO_BILLER", history.get(2).get("event")),
        () -> assertEquals(1, attempts.size()),
        () -> assertEquals("SUBMIT", attempts.getFirst().get("operation")),
        () -> assertEquals("COMPLETED", attempts.getFirst().get("status")),
        () -> assertEquals("ACCEPTED", attempts.getFirst().get("normalized_outcome")));
  }

  @Test
  void concurrentResumeClaimsAndSubmitsOnce() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "resume-fund-02");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "resume-pay-02", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId =
        jdbc.queryForObject("SELECT id FROM payments WHERE reference = ?", UUID.class, reference);
    AtomicInteger submissions = new AtomicInteger();
    when(billers.submit(any()))
        .thenAnswer(
            invocation -> {
              submissions.incrementAndGet();
              return BillerResult.accepted("EL-RESUME-2");
            });

    CyclicBarrier start = new CyclicBarrier(2);
    Callable<Integer> resume =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return dispatcher.resumePending();
        };
    var callers = Executors.newVirtualThreadPerTaskExecutor();
    try {
      var first = callers.submit(resume);
      var second = callers.submit(resume);
      int firstCount = first.get(15, TimeUnit.SECONDS);
      int secondCount = second.get(15, TimeUnit.SECONDS);
      assertEquals(1, firstCount + secondCount);
    } finally {
      callers.shutdownNow();
    }

    verify(billers, times(1)).submit(any());
    assertEquals(1, submissions.get());
    assertEquals("SentToBiller", paymentStatus(paymentId));
    assertEquals(1, attemptCount(paymentId));
    assertEquals(
        3,
        jdbc.queryForObject(
            "SELECT count(*) FROM payment_status_history WHERE payment_id = ?",
            Integer.class,
            paymentId));
    assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("352.50");
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "dispatch.recovery." + sequence + "@example.test";
    String phone = String.format("012%08d", 40000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Recovery Fixture",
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

  private String paymentStatus(UUID paymentId) {
    return jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, paymentId);
  }

  private int attemptCount(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM biller_attempts WHERE payment_id = ?", Integer.class, paymentId);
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
