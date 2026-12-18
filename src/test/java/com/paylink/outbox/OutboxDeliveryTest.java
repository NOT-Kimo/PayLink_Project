package com.paylink.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import com.paylink.reconciliation.domain.SettlementFileStatus;
import com.paylink.reconciliation.domain.SettlementImportResult;
import com.paylink.reconciliation.domain.SettlementReconciliationService;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * E5 acceptance test: V12 transactional outbox, relay confirms/retries and broker cutover for
 * payment outcomes and settlement file-ready events.
 */
@SpringBootTest(
    properties = {
      "paylink.notifications.broker-enabled=true",
      "paylink.reconciliation.broker-enabled=true",
      "paylink.events.relay.enabled=true",
      "paylink.events.relay.poll-interval=200ms",
      "paylink.events.relay.retry-delay=200ms",
      "paylink.notifications.poll-interval=1h",
      "paylink.billers.inquiry.fixture-enabled=true",
      "paylink.reconciliation.cron=0 0 0 1 1 *",
      "spring.rabbitmq.publisher-confirm-type=correlated"
    })
@Testcontainers
class OutboxDeliveryTest {

  private static final AtomicInteger SEQUENCE = new AtomicInteger();
  private static final String EXCHANGE = "paylink.events";

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Container
  static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:4-management-alpine");

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
    properties.add("spring.rabbitmq.host", rabbitmq::getHost);
    properties.add("spring.rabbitmq.port", rabbitmq::getAmqpPort);
    properties.add("spring.rabbitmq.username", rabbitmq::getAdminUsername);
    properties.add("spring.rabbitmq.password", rabbitmq::getAdminPassword);
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PaymentResultPort results;
  @Autowired private SettlementReconciliationService reconciliation;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private RabbitTemplate rabbitTemplate;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    reset(billers);
    when(billers.submit(any())).thenReturn(BillerResult.accepted("EL-OUTBOX-1"));
    jdbc.update("DELETE FROM notifications");
    jdbc.update("DELETE FROM reconciliation_discrepancies");
    jdbc.update("DELETE FROM settlement_records");
    jdbc.update("DELETE FROM settlement_files");
    if (outboxTableExists()) {
      jdbc.update("DELETE FROM outbox_events");
    }
    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () -> {
              try {
                rabbitTemplate.execute(
                    channel -> {
                      channel.queueDeclarePassive("paylink.notifications");
                      return null;
                    });
              } catch (RuntimeException notDeclaredYet) {
                throw new AssertionError("notifications queue not declared yet", notDeclaredYet);
              }
            });
  }

  @Test
  void v12OutboxTableHasRequiredColumnsAndUniqueLogicalEventKey() {
    assertTrue(outboxTableExists(), "V12 outbox_events table must exist");

    List<String> columns =
        jdbc.queryForList(
            """
            SELECT column_name FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = 'outbox_events'
            ORDER BY ordinal_position
            """,
            String.class);
    assertThat(columns)
        .contains(
            "id",
            "event_key",
            "type",
            "schema_version",
            "routing_key",
            "occurred_at",
            "correlation_id",
            "payload",
            "attempt_count",
            "next_attempt_at",
            "published_at");

    Integer uniqueEventKey =
        jdbc.queryForObject(
            """
            SELECT count(*)
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON tc.constraint_name = kcu.constraint_name
             AND tc.table_schema = kcu.table_schema
            WHERE tc.table_schema = 'public'
              AND tc.table_name = 'outbox_events'
              AND tc.constraint_type = 'UNIQUE'
              AND kcu.column_name = 'event_key'
            """,
            Integer.class);
    assertEquals(1, uniqueEventKey);
  }

  @Test
  void rolledBackResolutionLeavesNoOutboxRowOrNotification() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "outbox-rollback-fund");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "outbox-rollback-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);

    TransactionTemplate transaction = new TransactionTemplate(transactionManager);
    transaction.executeWithoutResult(
        status -> {
          ResolutionResult resolved =
              results.resolve(
                  "ELECTROCO",
                  reference,
                  FinalOutcome.CONFIRMED,
                  ResolutionSource.CALLBACK,
                  "outbox-rollback-1",
                  Optional.empty());
          assertEquals(ResolutionResult.APPLIED, resolved);
          status.setRollbackOnly();
        });

    assertAll(
        () -> assertEquals("SentToBiller", paymentRow(reference).get("status")),
        () -> assertEquals("HELD", hold(paymentId).get("status")),
        () -> assertEquals(1, paymentJournalCount(paymentId)),
        () -> assertEquals(0, outboxCount()),
        () -> assertEquals(0, notificationCount(reference)));
  }

  @Test
  void brokerOutageKeepsPaymentCompletedWithPendingOutboxRowAndDeliversAfterRestart()
      throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "outbox-outage-fund");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "outbox-outage-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);

    stopRabbitApp();
    try {
      ResolutionResult resolved =
          results.resolve(
              "ELECTROCO",
              reference,
              FinalOutcome.CONFIRMED,
              ResolutionSource.CALLBACK,
              "outbox-outage-1",
              Optional.empty());
      assertEquals(ResolutionResult.APPLIED, resolved);
      assertTrue(outboxTableExists(), "V12 outbox_events table must exist");
      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(
              () -> {
                Map<String, Object> row = outboxRowForPayment(reference);
                assertNull(row.get("published_at"));
                assertThat(((Number) row.get("attempt_count")).intValue())
                    .isGreaterThanOrEqualTo(1);
              });
      assertAll(
          () -> assertEquals("Completed", paymentRow(reference).get("status")),
          () -> assertEquals("CAPTURED", hold(paymentId).get("status")),
          () -> assertEquals(2, paymentJournalCount(paymentId)),
          () -> assertEquals(0, notificationCount(reference)));
    } finally {
      startRabbitApp();
    }

    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () -> {
              Map<String, Object> row = outboxRowForPayment(reference);
              assertNotNull(row.get("published_at"));
              assertEquals(1, notificationCount(reference));
            });
  }

  @Test
  void replayedPaymentOutcomeDoesNotDuplicateNotificationOrPosting() throws Exception {
    Customer customer = registerCustomer();
    fund(customer, "500.00", "outbox-replay-fund");
    UUID quoteId = inquire(customer);
    Response admitted = postPayment(customer, "outbox-replay-pay", quoteBody(quoteId));
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    UUID paymentId = paymentId(reference);

    ResolutionResult resolved =
        results.resolve(
            "ELECTROCO",
            reference,
            FinalOutcome.CONFIRMED,
            ResolutionSource.CALLBACK,
            "outbox-replay-1",
            Optional.empty());
    assertEquals(ResolutionResult.APPLIED, resolved);
    assertTrue(outboxTableExists(), "V12 outbox_events table must exist");

    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () -> {
              Map<String, Object> row = outboxRowForPayment(reference);
              assertNotNull(row.get("published_at"));
              assertEquals(1, notificationCount(reference));
            });
    assertEquals(2, paymentJournalCount(paymentId));

    String envelope = envelopeFromOutbox(outboxRowForPayment(reference));
    rabbitTemplate.convertAndSend(EXCHANGE, "payment.outcome.v1", envelope);
    rabbitTemplate.convertAndSend(EXCHANGE, "payment.outcome.v1", envelope);

    await()
        .during(Duration.ofSeconds(2))
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(
            () -> {
              assertEquals(1, notificationCount(reference));
              assertEquals(2, paymentJournalCount(paymentId));
            });
  }

  @Test
  void settlementFileReadyIsStoredInOutboxAndReplayDoesNotDuplicateReportRows() throws Exception {
    LocalDate settlementDate = LocalDate.parse("2026-12-14");
    String csv =
        "payment_reference,biller_reference,bill_amount,currency,status,settlement_date\n"
            + "PL-OUTBOX-SETTLE-1,EL-OUTBOX-1,350.00,EGP,SUCCESS,"
            + settlementDate
            + "\n";

    SettlementImportResult imported =
        reconciliation.importFile(
            "ELECTROCO-" + settlementDate + ".csv", csv.getBytes(StandardCharsets.UTF_8));

    assertAll(
        () -> assertEquals(SettlementFileStatus.PROCESSED, imported.status()),
        () -> assertTrue(imported.newlyProcessed()));
    assertTrue(outboxTableExists(), "V12 outbox_events table must exist");

    await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(
            () ->
                assertNotNull(
                    outboxRowForSettlementFile(imported.fileId().toString()).get("published_at")));
    assertEquals(1, settlementCount("settlement_files"));
    assertEquals(1, settlementCount("settlement_records"));
    assertEquals(1, settlementCount("reconciliation_discrepancies"));

    String envelope = envelopeFromOutbox(outboxRowForSettlementFile(imported.fileId().toString()));
    rabbitTemplate.convertAndSend(EXCHANGE, "settlement.file-ready.v1", envelope);
    rabbitTemplate.convertAndSend(EXCHANGE, "settlement.file-ready.v1", envelope);

    await()
        .during(Duration.ofSeconds(2))
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(
            () -> {
              assertEquals(1, settlementCount("settlement_files"));
              assertEquals(1, settlementCount("settlement_records"));
              assertEquals(1, settlementCount("reconciliation_discrepancies"));
            });
  }

  private boolean outboxTableExists() {
    String table =
        jdbc.queryForObject("SELECT to_regclass('public.outbox_events')::text", String.class);
    return table != null;
  }

  private int outboxCount() {
    Integer count = jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class);
    return count == null ? 0 : count;
  }

  private Map<String, Object> outboxRowForPayment(String reference) {
    return jdbc.queryForMap(
        """
        SELECT id, event_key, type, schema_version, routing_key, occurred_at, correlation_id,
               payload::text AS payload, attempt_count, next_attempt_at, published_at
        FROM outbox_events
        WHERE type = 'PaymentOutcome' AND payload->>'paymentReference' = ?
        ORDER BY occurred_at DESC, id DESC
        LIMIT 1
        """,
        reference);
  }

  private Map<String, Object> outboxRowForSettlementFile(String fileId) {
    return jdbc.queryForMap(
        """
        SELECT id, event_key, type, schema_version, routing_key, occurred_at, correlation_id,
               payload::text AS payload, attempt_count, next_attempt_at, published_at
        FROM outbox_events
        WHERE type = 'SettlementFileReady' AND payload->>'fileId' = ?
        ORDER BY occurred_at DESC, id DESC
        LIMIT 1
        """,
        fileId);
  }

  private String envelopeFromOutbox(Map<String, Object> row) {
    Map<String, Object> envelope = new LinkedHashMap<>();
    envelope.put("eventId", row.get("id").toString());
    envelope.put("type", row.get("type"));
    envelope.put("schemaVersion", ((Number) row.get("schema_version")).intValue());
    envelope.put("occurredAt", ((Timestamp) row.get("occurred_at")).toInstant().toString());
    envelope.put("correlationId", row.get("correlation_id"));
    envelope.put("payload", json.readTree((String) row.get("payload")));
    return json.writeValueAsString(envelope);
  }

  private void stopRabbitApp() throws Exception {
    var result = rabbitmq.execInContainer("rabbitmqctl", "stop_app");
    assertEquals(0, result.getExitCode(), result.getStdout() + result.getStderr());
  }

  private void startRabbitApp() throws Exception {
    var result = rabbitmq.execInContainer("rabbitmqctl", "start_app");
    assertEquals(0, result.getExitCode(), result.getStdout() + result.getStderr());
  }

  private int settlementCount(String table) {
    Integer count = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    return count == null ? 0 : count;
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String phone = String.format("012%08d", 78000000 + sequence);
    MockHttpServletResponse response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Outbox Fixture",
                                "email",
                                "outbox.customer." + sequence + "@example.test",
                                "phone",
                                phone,
                                "password",
                                "Outbox-Test!23"))))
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

  private Map<String, Object> hold(UUID paymentId) {
    return jdbc.queryForMap(
        "SELECT status, resolution_transaction_id FROM wallet_holds WHERE payment_id = ?",
        paymentId);
  }

  private int paymentJournalCount(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE payment_id = ?", Integer.class, paymentId);
  }

  private int notificationCount(String reference) {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM notifications WHERE payment_reference = ?",
            Integer.class,
            reference);
    return count == null ? 0 : count;
  }

  private record Customer(
      UUID accountId, UUID walletId, String phone, RequestPostProcessor principal) {}

  private record Response(int status, String body) {}
}
