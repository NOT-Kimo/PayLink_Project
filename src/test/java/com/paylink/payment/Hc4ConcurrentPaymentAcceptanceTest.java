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
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerSubmission;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * HC4 acceptance test: two simultaneous payments from one wallet whose balance covers only one.
 * Both requests go through the real HTTP admission endpoint with separate quotes and idempotency
 * keys. Exactly one wins the hold and dispatches; the other is persisted as Rejected. While the
 * winner is pending, available stays 147.50 and held stays 352.50. Confirming the winner captures
 * the hold exactly once with no negative balance or duplicate journal.
 */
@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-deadline=42s",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class Hc4ConcurrentPaymentAcceptanceTest {

  private static final String PAYMENTS = "/api/v1/payments";
  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String PASSWORD = "Hc4-Acceptance!23";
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
  @Autowired private PaymentResultPort results;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    reset(billers);
  }

  @Test
  void twoSimultaneousPaymentsReserveOneHoldRejectTheOtherAndCaptureTheWinnerOnce()
      throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc4-fund-1");
    UUID quoteA = inquire(customer);
    UUID quoteB = inquire(customer);
    CountDownLatch billerEntered = new CountDownLatch(1);
    CountDownLatch releaseBiller = new CountDownLatch(1);
    when(billers.submit(any()))
        .thenAnswer(
            invocation -> {
              billerEntered.countDown();
              if (!releaseBiller.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release biller fake");
              }
              return BillerResult.accepted("EL-HC4-1");
            });

    CyclicBarrier start = new CyclicBarrier(2);
    Callable<Response> paymentA =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return postPayment(customer.token(), "hc4-race-a", quoteBody(quoteA));
        };
    Callable<Response> paymentB =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return postPayment(customer.token(), "hc4-race-b", quoteBody(quoteB));
        };

    var callers = Executors.newVirtualThreadPerTaskExecutor();
    ExecutorCompletionService<Response> completion = new ExecutorCompletionService<>(callers);
    Response winnerResponse;
    Response loserResponse;
    try {
      completion.submit(paymentA);
      completion.submit(paymentB);
      assertTrue(
          billerEntered.await(20, TimeUnit.SECONDS),
          "Winner should reach the biller fake after committing its hold");

      // The loser completes while the winner's biller call is still held.
      loserResponse = completion.take().get(20, TimeUnit.SECONDS);
      assertEquals(422, loserResponse.status(), loserResponse.body());

      // Both admissions are observed while the biller fake is held: one hold, one persisted
      // Rejected, and 147.50 available / 352.50 held.
      JsonNode rejectedWhileHeld = json.readTree(loserResponse.body());
      String loserReferenceWhileHeld = rejectedWhileHeld.required("paymentReference").asString();
      Map<String, Object> loserWhileHeld = payment(loserReferenceWhileHeld);
      UUID loserIdWhileHeld = (UUID) loserWhileHeld.get("id");
      Map<String, Object> winnerWhileHeld =
          jdbc.queryForMap(
              """
              SELECT id, status FROM payments
              WHERE customer_account_id = ? AND status = 'SentToBiller'
              """,
              customer.accountId());
      UUID winnerIdWhileHeld = (UUID) winnerWhileHeld.get("id");
      List<Map<String, Object>> holdsWhileHeld = holds(customer.walletId());
      List<Map<String, Object>> winnerAttemptsWhileHeld = attempts(winnerIdWhileHeld);

      assertAll(
          () -> assertEquals("INSUFFICIENT_FUNDS", rejectedWhileHeld.required("code").asString()),
          () -> assertFalse(rejectedWhileHeld.required("message").asString().isBlank()),
          () -> assertEquals(2, paymentCount(customer.accountId())),
          () -> assertEquals("Rejected", loserWhileHeld.get("status")),
          () -> assertEquals("INSUFFICIENT_FUNDS", loserWhileHeld.get("failure_code")),
          () -> assertEquals("SentToBiller", winnerWhileHeld.get("status")),
          () -> assertEquals(1, holdsWhileHeld.size()),
          () -> assertEquals(winnerIdWhileHeld, holdsWhileHeld.getFirst().get("payment_id")),
          () -> assertEquals("HELD", holdsWhileHeld.getFirst().get("status")),
          () ->
              assertThat((BigDecimal) holdsWhileHeld.getFirst().get("amount"))
                  .isEqualByComparingTo("352.50"),
          () ->
              assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                  .isEqualByComparingTo("147.50"),
          () ->
              assertThat(balance(customer.walletId(), "WALLET_HELD"))
                  .isEqualByComparingTo("352.50"),
          () -> assertEquals(1, winnerAttemptsWhileHeld.size()),
          () -> assertEquals("STARTED", winnerAttemptsWhileHeld.getFirst().get("status")),
          () -> assertEquals(0, attempts(loserIdWhileHeld).size()),
          () -> assertEquals(0, journalCountByKey(winnerIdWhileHeld + ":CAPTURE")),
          () -> assertEquals(1, journalCountByKey(winnerIdWhileHeld + ":HOLD")));

      releaseBiller.countDown();
      winnerResponse = completion.take().get(20, TimeUnit.SECONDS);
      assertEquals(202, winnerResponse.status(), winnerResponse.body());
    } finally {
      releaseBiller.countDown();
      callers.shutdownNow();
    }

    JsonNode admitted = json.readTree(winnerResponse.body());
    JsonNode rejected = json.readTree(loserResponse.body());
    String winnerReference = admitted.required("reference").asString();
    String loserReference = rejected.required("paymentReference").asString();
    Map<String, Object> winner = payment(winnerReference);
    Map<String, Object> loser = payment(loserReference);
    UUID winnerId = (UUID) winner.get("id");
    UUID loserId = (UUID) loser.get("id");
    List<Map<String, Object>> winnerHistory = history(winnerId);
    List<Map<String, Object>> loserHistory = history(loserId);
    List<Map<String, Object>> holds = holds(customer.walletId());
    List<Map<String, Object>> winnerAttempts = attempts(winnerId);
    ArgumentCaptor<BillerSubmission> submitted = ArgumentCaptor.forClass(BillerSubmission.class);
    verify(billers, times(1)).submit(submitted.capture());
    verify(billers, never()).queryStatus(any());

    assertAll(
        // Admission responses: winner gets a hold, loser gets a recorded rejection.
        () -> assertEquals("FundsHeld", admitted.required("status").asString()),
        () -> assertEquals("352.50", admitted.required("total").asString()),
        () -> assertEquals("INSUFFICIENT_FUNDS", rejected.required("code").asString()),
        () -> assertFalse(rejected.required("message").asString().isBlank()),
        () -> assertEquals(2, paymentCount(customer.accountId())),
        // While pending: winner is sent to the biller, loser is persisted as Rejected.
        () -> assertEquals("SentToBiller", winner.get("status")),
        () -> assertNull(winner.get("failure_code")),
        () -> assertEquals("Rejected", loser.get("status")),
        () -> assertEquals("INSUFFICIENT_FUNDS", loser.get("failure_code")),
        () -> assertNotNull(loser.get("failure_reason")),
        // Exactly one hold exists and it belongs to the winner.
        () -> assertEquals(1, holds.size()),
        () -> assertEquals(winnerId, holds.getFirst().get("payment_id")),
        () -> assertEquals("HELD", holds.getFirst().get("status")),
        () ->
            assertThat((BigDecimal) holds.getFirst().get("amount")).isEqualByComparingTo("352.50"),
        // Balance covers one payment only: 500.00 - 352.50 = 147.50 available, 352.50 held.
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () ->
            assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("352.50"),
        // Winner history: Initiated -> FundsHeld -> SentToBiller; loser: Initiated -> Rejected.
        () -> assertEquals(3, winnerHistory.size()),
        () -> assertEquals("Initiated", winnerHistory.get(0).get("new_state")),
        () -> assertEquals("FundsHeld", winnerHistory.get(1).get("new_state")),
        () -> assertEquals("SentToBiller", winnerHistory.get(2).get("new_state")),
        () -> assertEquals(2, loserHistory.size()),
        () -> assertEquals("Initiated", loserHistory.get(0).get("new_state")),
        () -> assertEquals("Rejected", loserHistory.get(1).get("new_state")),
        // Only the winner was dispatched; the loser never reached the biller.
        () -> assertEquals(1, winnerAttempts.size()),
        () -> assertEquals("SUBMIT", winnerAttempts.getFirst().get("operation")),
        () -> assertEquals("ACCEPTED", winnerAttempts.getFirst().get("normalized_outcome")),
        () -> assertEquals(0, attempts(loserId).size()),
        () -> assertEquals(winnerId, submitted.getValue().paymentId()),
        () -> assertEquals(winnerReference, submitted.getValue().paymentReference()),
        // Both decisions are saved for idempotent replay.
        () -> assertEquals(202, idempotencyResponseStatus(winnerId)),
        () -> assertEquals(422, idempotencyResponseStatus(loserId)),
        () -> assertEquals(2, idempotencyCount(customer.accountId())),
        // No capture or duplicate journal has happened yet.
        () -> assertEquals(0, journalCountByKey(winnerId + ":CAPTURE")),
        () -> assertEquals(1, journalCountByKey(winnerId + ":HOLD")),
        () -> assertEquals(1, paymentJournalCount(winnerId)),
        () -> assertEquals(0, paymentJournalCount(loserId)));

    // Confirm the winner through the production resolver; replaying confirmation must not capture
    // or journal a second time.
    ResolutionResult applied =
        results.resolve(
            "ELECTROCO",
            winnerReference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "hc4-confirm-1",
            Optional.empty());
    ResolutionResult replay =
        results.resolve(
            "ELECTROCO",
            winnerReference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "hc4-confirm-1",
            Optional.empty());
    ResolutionResult sameOutcomeNewKey =
        results.resolve(
            "ELECTROCO",
            winnerReference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.STATUS_QUERY,
            "hc4-confirm-2",
            Optional.empty());
    Map<String, Object> completed = payment(winnerReference);
    Map<String, Object> capturedHold = holds(customer.walletId()).getFirst();
    List<Map<String, Object>> completedHistory = history(winnerId);
    UUID captureJournal = journalId(winnerId + ":CAPTURE");
    UUID holdJournal = journalId(winnerId + ":HOLD");

    assertAll(
        () -> assertEquals(ResolutionResult.APPLIED, applied),
        () -> assertEquals(ResolutionResult.DUPLICATE, replay),
        () -> assertEquals(ResolutionResult.DUPLICATE, sameOutcomeNewKey),
        () -> assertEquals("Completed", completed.get("status")),
        () -> assertNotNull(completed.get("finalized_at")),
        () -> assertNull(completed.get("failure_code")),
        () -> assertEquals(4, completedHistory.size()),
        () -> assertEquals("Completed", completedHistory.get(3).get("new_state")),
        () -> assertEquals("PAYMENT_COMPLETED", completedHistory.get(3).get("event")),
        () -> assertEquals("CAPTURED", capturedHold.get("status")),
        () -> assertNotNull(captureJournal),
        () -> assertEquals(captureJournal, capturedHold.get("resolution_transaction_id")),
        // Capture happened once: one HOLD and one CAPTURE journal, both balanced.
        () -> assertEquals(1, journalCountByKey(winnerId + ":HOLD")),
        () -> assertEquals(1, journalCountByKey(winnerId + ":CAPTURE")),
        () -> assertEquals(0, journalCountByKey(winnerId + ":RELEASE")),
        () -> assertEquals(0, journalCountByKey(winnerId + ":COMMISSION")),
        () -> assertEquals(2, paymentJournalCount(winnerId)),
        () -> assertEquals(0, paymentJournalCount(loserId)),
        () -> assertEquals(0, journalCountByKey(loserId + ":HOLD")),
        () -> assertEquals(1, auditCount("HOLD_RESERVED", winnerId)),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", winnerId)),
        () -> assertEquals("SYSTEM", auditActorType("PAYMENT_CAPTURED", winnerId)),
        () -> assertEquals(captureJournal, auditJournalId("PAYMENT_CAPTURED", winnerId)),
        () -> assertEquals(0, auditCount("HOLD_RELEASED", winnerId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", winnerId)),
        () -> assertEquals(0, unbalancedJournalCount(winnerId)),
        () -> assertNotNull(holdJournal),
        // Balance never goes negative; held money is fully consumed by the single capture.
        () ->
            assertThat(balance(customer.walletId(), "WALLET_AVAILABLE"))
                .isEqualByComparingTo("147.50"),
        () -> assertThat(balance(customer.walletId(), "WALLET_HELD")).isEqualByComparingTo("0.00"),
        () -> assertEquals("Rejected", payment(loserReference).get("status")),
        () -> assertEquals(2, history(loserId).size()));
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "hc4.customer." + sequence + "@example.test";
    String phone = String.format("010%08d", 40000000 + sequence);
    var response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "HC4 Fixture",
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

  private UUID inquire(Customer customer) throws Exception {
    var response =
        mvc.perform(
                post(INQUIRIES)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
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

  private List<Map<String, Object>> history(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT sequence_number, previous_state, new_state, event, reason, actor_account_id
        FROM payment_status_history WHERE payment_id = ? ORDER BY sequence_number
        """,
        paymentId);
  }

  private List<Map<String, Object>> holds(UUID walletId) {
    return jdbc.queryForList(
        """
        SELECT payment_id, wallet_id, amount, status, resolution_transaction_id
        FROM wallet_holds WHERE wallet_id = ?
        """,
        walletId);
  }

  private List<Map<String, Object>> attempts(UUID paymentId) {
    return jdbc.queryForList(
        """
        SELECT attempt_number, operation, status, normalized_outcome, biller_reference
        FROM biller_attempts WHERE payment_id = ? ORDER BY attempt_number
        """,
        paymentId);
  }

  private int paymentCount(UUID customerId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM payments WHERE customer_account_id = ?", Integer.class, customerId);
  }

  private int idempotencyCount(UUID initiatorId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM idempotency_records
        WHERE initiator_account_id = ? AND operation = 'PAYMENT'
        """,
        Integer.class,
        initiatorId);
  }

  private int idempotencyResponseStatus(UUID paymentId) {
    return jdbc.queryForObject(
        """
        SELECT response_status FROM idempotency_records
        WHERE operation = 'PAYMENT' AND payment_id = ?
        """,
        Integer.class,
        paymentId);
  }

  private UUID journalId(String operationKey) {
    List<UUID> ids =
        jdbc.query(
            "SELECT id FROM ledger_transactions WHERE operation_key = ?",
            (rs, rowNum) -> rs.getObject("id", UUID.class),
            operationKey);
    return ids.isEmpty() ? null : ids.getFirst();
  }

  private int journalCountByKey(String operationKey) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE operation_key = ?",
        Integer.class,
        operationKey);
  }

  private int paymentJournalCount(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE payment_id = ?", Integer.class, paymentId);
  }

  private int unbalancedJournalCount(UUID paymentId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM (
            SELECT e.transaction_id
            FROM ledger_entries e
            JOIN ledger_transactions t ON t.id = e.transaction_id
            WHERE t.payment_id = ?
            GROUP BY e.transaction_id
            HAVING SUM(CASE WHEN e.entry_side = 'DEBIT' THEN e.amount ELSE 0 END)
                <> SUM(CASE WHEN e.entry_side = 'CREDIT' THEN e.amount ELSE 0 END)
        ) unbalanced
        """,
        Integer.class,
        paymentId);
  }

  private int auditCount(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE action = ? AND subject_id = ?",
        Integer.class,
        action,
        paymentId);
  }

  private String auditActorType(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT actor_type FROM audit_events WHERE action = ? AND subject_id = ?",
        String.class,
        action,
        paymentId);
  }

  private UUID auditJournalId(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT ledger_transaction_id FROM audit_events WHERE action = ? AND subject_id = ?",
        UUID.class,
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

  private record Customer(UUID accountId, UUID walletId, String token) {}

  private record Response(int status, String body) {}
}
