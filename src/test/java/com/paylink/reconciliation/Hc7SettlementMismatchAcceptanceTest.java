package com.paylink.reconciliation;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentLookupPort;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.PaymentSnapshot;
import com.paylink.payment.api.PaymentState;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import com.paylink.reconciliation.domain.SettlementFileStatus;
import com.paylink.reconciliation.domain.SettlementImportResult;
import com.paylink.reconciliation.domain.SettlementReconciliationService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
 * HC7: real Failed/Refunded payment vs settlement SUCCESS produces a Support discrepancy, no
 * reversal.
 */
@SpringBootTest(
    properties = {
      "paylink.reconciliation.cron=0 0 0 1 1 *",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class Hc7SettlementMismatchAcceptanceTest {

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
  @Autowired private PaymentLookupPort lookup;
  @Autowired private SettlementReconciliationService reconciliation;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-HC7-1"));
  }

  @Test
  void settlementSuccessForLocalRefundedPaymentFlagsDiscrepancyAndKeepsMoneyAsPosted()
      throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "hc7-fund");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "hc7-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);

    ResolutionResult refused =
        results.resolve(
            "ELECTROCO",
            reference,
            FinalOutcome.REFUSED,
            ResolutionSource.CALLBACK,
            "hc7-refuse-1",
            Optional.of(
                new FailureReason("AMOUNT_EXCEEDS_BILL", "Payment exceeds the bill amount.")));
    assertEquals(ResolutionResult.APPLIED, refused);
    assertEquals("Refunded", paymentRow(reference).get("status"));

    Instant settledAt =
        ((Timestamp)
                jdbc.queryForMap(
                        "SELECT COALESCE(finalized_at, created_at) AS settled_at FROM payments WHERE id = ?",
                        paymentId)
                    .get("settled_at"))
            .toInstant();
    LocalDate settlementDate = settledAt.atZone(ZoneOffset.UTC).toLocalDate();
    List<PaymentSnapshot> snapshots = lookup.listForSettlement("ELECTROCO", settlementDate);
    assertTrue(
        snapshots.stream()
            .anyMatch(
                snapshot ->
                    snapshot.paymentId().equals(paymentId)
                        && snapshot.paymentReference().equals(reference)
                        && "EL-HC7-1".equals(snapshot.billerReference())
                        && snapshot.billAmount().compareTo(new BigDecimal("350.00")) == 0
                        && snapshot.currency().equals("EGP")
                        && snapshot.state() == PaymentState.REFUNDED));

    String csv =
        "payment_reference,biller_reference,bill_amount,currency,status,settlement_date\n"
            + reference
            + ",EL-HC7-1,350.00,EGP,SUCCESS,"
            + settlementDate
            + "\n";
    SettlementImportResult imported =
        reconciliation.importFile(
            "ELECTROCO-" + settlementDate + ".csv", csv.getBytes(StandardCharsets.UTF_8));
    assertAll(
        () -> assertEquals(SettlementFileStatus.PROCESSED, imported.status()),
        () -> assertTrue(imported.newlyProcessed()));

    List<Map<String, Object>> discrepancies =
        jdbc.queryForList(
            "SELECT discrepancy_type, local_status_snapshot, biller_status_snapshot, status FROM reconciliation_discrepancies WHERE payment_id = ?",
            paymentId);
    assertEquals(1, discrepancies.size());
    Map<String, Object> discrepancy = discrepancies.getFirst();
    assertAll(
        () -> assertEquals("STATUS_MISMATCH", discrepancy.get("discrepancy_type")),
        () -> assertEquals("REFUNDED", discrepancy.get("local_status_snapshot")),
        () -> assertEquals("CONFIRMED", discrepancy.get("biller_status_snapshot")),
        () -> assertEquals("OPEN", discrepancy.get("status")),
        () -> assertEquals("Refunded", paymentRow(reference).get("status")),
        () -> assertEquals("RELEASED", hold(paymentId).get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(1, auditCount("HOLD_RELEASED", paymentId)),
        () ->
            assertEquals(
                new BigDecimal("500.00"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(new BigDecimal("0.00"), balance(customer.walletId(), "WALLET_HELD")));

    mvc.perform(
            get("/api/v1/support/reconciliation/reports")
                .param("billerCode", "ELECTROCO")
                .param("settlementDate", settlementDate.toString())
                .with(support()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content[0].billerCode").value("ELECTROCO"))
        .andExpect(jsonPath("$.content[0].settlementDate").value(settlementDate.toString()))
        .andExpect(jsonPath("$.content[0].discrepancyCount").value(1))
        .andExpect(jsonPath("$.content[0].discrepancies", hasSize(1)))
        .andExpect(jsonPath("$.content[0].discrepancies[0].type").value("STATUS_MISMATCH"))
        .andExpect(jsonPath("$.content[0].discrepancies[0].paymentReference").value(reference));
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
                                "HC7 Fixture",
                                "email",
                                "hc7.customer." + sequence + "@example.test",
                                "phone",
                                String.format("012%08d", 76000000 + sequence),
                                "password",
                                "Hc7-Test!23"))))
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

  private static RequestPostProcessor support() {
    return request -> {
      request.setUserPrincipal(() -> new UUID(0, 9001).toString());
      request.addUserRole("SUPPORT");
      return request;
    };
  }

  private record Customer(UUID accountId, UUID walletId, RequestPostProcessor principal) {}

  private record Response(int status, String body) {}
}
