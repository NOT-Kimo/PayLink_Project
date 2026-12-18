package com.paylink.integration;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import com.paylink.integration.infrastructure.BillerAdapter;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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

/** HC8: a new biller needs only a new integration adapter and catalog/fee configuration. */
@SpringBootTest(properties = {"paylink.billers.inquiry.fixture-enabled=false"})
@Import(Hc8NewBillerOnboardingAcceptanceTest.NewBillerConfig.class)
@Testcontainers
class Hc8NewBillerOnboardingAcceptanceTest {

  private static final String BILLER = "NEWCO";
  private static final String SERVICE = "ACCOUNT";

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
  @Autowired private NewCoAdapter adapter;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    adapter.reset();
  }

  @Test
  void newBillerOnboardedWithOnlyAdapterAndConfigurationHandlesInquiryPaymentAndResolution()
      throws Exception {
    Account admin = register("Admin");
    jdbc.update("UPDATE accounts SET account_type = 'ADMIN' WHERE id = ?", admin.accountId());
    RequestPostProcessor adminPrincipal = principal(admin.accountId(), "ADMIN");

    mvc.perform(
            post("/api/v1/admin/billers")
                .with(adminPrincipal)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"code":"NEWCO","name":"New Biller","reason":"HC8 onboarding"}
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.code").value(BILLER))
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    mvc.perform(
            post("/api/v1/admin/billers/{biller}/services", BILLER)
                .with(adminPrincipal)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"code":"ACCOUNT","name":"New account service","minAmount":"5.00",
                     "maxAmount":"500.00","reason":"HC8 onboarding",
                     "fields":[{"fieldCode":"account_number","label":"Account number",
                                "dataType":"STRING","required":true,
                                "validationPattern":"^[0-9]{10}$"}]}
                    """))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.code").value(SERVICE))
        .andExpect(jsonPath("$.status").value("ACTIVE"));
    UUID serviceId =
        jdbc.queryForObject(
            """
            SELECT s.id FROM biller_services s
            JOIN billers b ON b.id = s.biller_id
            WHERE b.code = ? AND s.code = ?
            """,
            UUID.class,
            BILLER,
            SERVICE);

    mvc.perform(
            post("/api/v1/admin/fee-rules")
                .with(adminPrincipal)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"type":"FIXED","serviceId":"%s","amount":"2.50","effectiveFrom":"%s",
                     "enabled":true,"reason":"HC8 onboarding"}
                    """
                        .formatted(serviceId, Instant.now().minusSeconds(3600))))
        .andExpect(status().isCreated());

    Account customer = register("Customer");
    fund(customer, "500.00", "hc8-fund");
    mvc.perform(get("/api/v1/billers").with(customer.principal()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].code", hasItem(BILLER)));
    mvc.perform(get("/api/v1/billers/{biller}/services", BILLER).with(customer.principal()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].code").value(SERVICE))
        .andExpect(jsonPath("$[0].fields[0].fieldCode").value("account_number"));

    MockHttpServletResponse inquiryResponse =
        mvc.perform(
                post("/api/v1/bill-inquiries")
                    .with(customer.principal())
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"NEWCO","serviceCode":"ACCOUNT",
                         "inputs":{"account_number":"1234567890"}}
                        """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.billerCode").value(BILLER))
            .andExpect(jsonPath("$.billAmount").value("120.00"))
            .andExpect(jsonPath("$.fee").value("2.50"))
            .andExpect(jsonPath("$.total").value("122.50"))
            .andReturn()
            .getResponse();
    UUID quoteId =
        UUID.fromString(
            json.readTree(inquiryResponse.getContentAsByteArray()).required("quoteId").asString());
    assertEquals(1, adapter.inquiries.get());

    MockHttpServletResponse paymentResponse =
        mvc.perform(
                post("/api/v1/payments")
                    .with(customer.principal())
                    .header("Idempotency-Key", "hc8-pay")
                    .contentType(APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quoteId", quoteId.toString()))))
            .andReturn()
            .getResponse();
    assertEquals(202, paymentResponse.getStatus(), paymentResponse.getContentAsString());
    String reference =
        json.readTree(paymentResponse.getContentAsByteArray()).required("reference").asString();
    UUID paymentId =
        jdbc.queryForObject("SELECT id FROM payments WHERE reference = ?", UUID.class, reference);
    assertEquals("SentToBiller", paymentRow(reference).get("status"));
    assertEquals("NEW-" + reference, paymentRow(reference).get("biller_reference"));
    assertEquals(1, adapter.submits.get());

    ResolutionResult resolved =
        results.resolve(
            BILLER,
            reference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "hc8-confirm-1",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, resolved);
    assertAll(
        () -> assertEquals("Completed", paymentRow(reference).get("status")),
        () -> assertEquals("CAPTURED", hold(paymentId).get("status")),
        () -> assertEquals(2, paymentJournalCount(paymentId)),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(1, adapter.inquiries.get()),
        () -> assertEquals(1, adapter.submits.get()),
        () ->
            assertEquals(
                new BigDecimal("377.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(new BigDecimal("0.00"), balance(customer.walletId(), "WALLET_HELD")));
  }

  private Account register(String label) throws Exception {
    int sequence = java.util.concurrent.ThreadLocalRandom.current().nextInt(100000, 999999);
    String email = "hc8." + label.toLowerCase() + "." + sequence + "@example.test";
    String phone = String.format("012%08d", 77000000 + sequence % 10000000);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "HC8 " + label,
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                "Hc8-Test!23"))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
    JsonNode account = json.readTree(response.getContentAsByteArray());
    UUID accountId = UUID.fromString(account.required("accountId").asString());
    UUID walletId = UUID.fromString(account.required("walletId").asString());
    return new Account(accountId, walletId, principal(accountId, "CUSTOMER"));
  }

  private void fund(Account customer, String amount, String key) throws Exception {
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

  private static RequestPostProcessor principal(UUID accountId, String role) {
    return request -> {
      request.setUserPrincipal(accountId::toString);
      request.addUserRole(role);
      return request;
    };
  }

  private Map<String, Object> paymentRow(String reference) {
    return jdbc.queryForMap(
        "SELECT id, status, biller_reference FROM payments WHERE reference = ?", reference);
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

  @TestConfiguration(proxyBeanMethods = false)
  static class NewBillerConfig {
    @Bean
    NewCoAdapter newCoAdapter() {
      return new NewCoAdapter();
    }
  }

  static final class NewCoAdapter implements BillerAdapter {
    final AtomicInteger inquiries = new AtomicInteger();
    final AtomicInteger submits = new AtomicInteger();

    void reset() {
      inquiries.set(0);
      submits.set(0);
    }

    @Override
    public String billerCode() {
      return BILLER;
    }

    @Override
    public BillerInquiryResult inquire(BillerInquiry request) {
      inquiries.incrementAndGet();
      return new BillerInquiryResult(
          BillerOutcome.CONFIRMED,
          Optional.of(new BigDecimal("120.00")),
          Optional.of("NEW-INV-" + request.inputs().get("account_number")),
          Optional.empty(),
          Optional.empty());
    }

    @Override
    public BillerResult submit(BillerSubmission request) {
      submits.incrementAndGet();
      return BillerResult.confirmed("NEW-" + request.paymentReference());
    }

    @Override
    public BillerResult queryStatus(BillerStatusQuery request) {
      return BillerResult.confirmed("NEW-" + request.paymentReference());
    }
  }

  private record Account(UUID accountId, UUID walletId, RequestPostProcessor principal) {}
}
