package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.biller.domain.CatalogAdministration;
import com.paylink.biller.domain.CatalogAudit;
import com.paylink.biller.domain.CatalogStore;
import com.paylink.fee.domain.FeeRuleAdministration;
import com.paylink.fee.domain.FeeRuleDefinition;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import com.paylink.fraud.domain.LimitPolicyAdministration;
import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.ReleaseResult;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.WalletPort;
import com.paylink.wallet.domain.TopUpService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Measures audit completeness for committed wallet movements and five named admin changes. */
@SpringBootTest
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AuditCompletenessIntegrationTest {

  private static final UUID BILLER_ID = UUID.fromString("00000000-0000-0000-0000-000000000011");
  private static final UUID SERVICE_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final AtomicInteger PHONE_SEQUENCE = new AtomicInteger(70_000_000);
  private static final String REASON = "K5 measured audit completeness";

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private WalletPort wallet;
  @Autowired private TopUpService topUps;
  @Autowired private CatalogAdministration catalog;
  @Autowired private FeeRuleAdministration fees;
  @Autowired private LimitPolicyAdministration limits;
  @Autowired private PlatformTransactionManager transactions;

  private final String correlation = "k5-completeness-" + UUID.randomUUID();

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Test
  void measuresEveryExercisedMovementAndAdminChangeAndDetectsBrokenAuditEvidence()
      throws Exception {
    Fixture customer = account("CUSTOMER");
    Fixture agent = account("AGENT");
    UUID adminId = account("ADMIN").accountId();

    // No outer test transaction: both funding operations use the real service boundary.
    TopUpService.TopUpOutcome card = cardTopUp(customer);
    TopUpService.TopUpOutcome cash = cashTopUp(customer, agent);
    assertEquals(201, card.status(), card.body());
    assertEquals(201, cash.status(), cash.body());
    assertEquals(money("0.00"), balance(agent.walletId()));

    UUID capturedPayment = payment(customer, agent.accountId());
    UUID releasedPayment = payment(customer, null);
    assertEquals(
        ReserveResult.Status.HELD,
        inTransaction(() -> reserve(capturedPayment, customer)).status());
    CaptureResult captured = inTransaction(() -> capture(capturedPayment, agent));
    assertEquals(CaptureResult.Status.CAPTURED, captured.status());
    assertEquals(
        ReserveResult.Status.HELD,
        inTransaction(() -> reserve(releasedPayment, customer)).status());
    ReleaseResult released = inTransaction(() -> wallet.release(releasedPayment, audit()));
    assertEquals(ReleaseResult.Status.RELEASED, released.status());
    assertEquals(money("747.50"), balance(customer.walletId()));
    assertEquals(money("1.00"), balance(agent.walletId()));

    List<ExpectedAudit> movements = movements();
    Map<String, Long> byOperation = new TreeMap<>();
    jdbc.queryForList("SELECT operation_type FROM ledger_transactions", String.class)
        .forEach(operation -> byOperation.merge(operation, 1L, Long::sum));
    assertEquals(
        Map.of("TOPUP", 2L, "HOLD", 2L, "CAPTURE", 1L, "COMMISSION", 1L, "RELEASE", 1L),
        byOperation);
    assertEquals(0, unbalancedJournals());

    List<ExpectedAudit> adminChanges = adminChanges(adminId);
    assertComplete(movements, 7);
    assertComplete(adminChanges, 5);
    assertEquals(12, auditRows(), "An orphan or unexpected audit must not hide behind the ratio");

    List<Map<String, Object>> beforeReplay =
        jdbc.queryForList("SELECT * FROM audit_events ORDER BY id");
    assertEquals(card, cardTopUp(customer));
    assertEquals(cash, cashTopUp(customer, agent));
    assertEquals(captured, inTransaction(() -> capture(capturedPayment, agent)));
    assertEquals(released, inTransaction(() -> wallet.release(releasedPayment, audit())));
    assertEquals(beforeReplay, jdbc.queryForList("SELECT * FROM audit_events ORDER BY id"));
    assertEquals(7, jdbc.queryForObject("SELECT count(*) FROM ledger_transactions", Integer.class));
    assertComplete(movements(), 7);

    // Negative controls validate the measurement; all mutations roll back in this test database.
    assertDetectsMutation(movements, "DELETE FROM audit_events WHERE id = ?");
    assertDetectsMutation(
        movements, "UPDATE audit_events SET subject_id = gen_random_uuid() WHERE id = ?");
    assertDetectsMutation(movements, "UPDATE audit_events SET reason = NULL WHERE id = ?");
    assertDetectsMutation(adminChanges, "DELETE FROM audit_events WHERE id = ?");
    assertDetectsMutation(
        adminChanges, "UPDATE audit_events SET actor_type = 'SYSTEM' WHERE id = ?");
    String duplicate =
        """
        INSERT INTO audit_events (
            actor_account_id, ledger_transaction_id, actor_type, action, subject_type,
            subject_id, reason, correlation_id, metadata, occurred_at)
        SELECT actor_account_id, ledger_transaction_id, actor_type, action, subject_type,
               subject_id, reason, correlation_id, metadata, occurred_at
        FROM audit_events WHERE id = ?
        """;
    assertDetectsMutation(movements, duplicate);
    assertDetectsMutation(adminChanges, duplicate);
    assertEquals(beforeReplay, jdbc.queryForList("SELECT * FROM audit_events ORDER BY id"));

    String report =
        """
        K5 audit completeness (disposable PostgreSQL scenario)
        Money movements: %s/7 = %s%%
        Operations: %s
        Sampled admin actions: %s/5 = %s%%
        Samples: BILLER_CREATED, BILLER_UPDATED, FEE_RULE_CREATED, FEE_RULE_UPDATED,
                 LIMIT_POLICY_UPDATED
        Missing, duplicate, wrong-subject, wrong-actor and missing-reason controls detected.
        Replay added no audit or journal. All seven journals balanced.
        Scope: exercised wallet movements and named admin samples only.
        Full payment admission/HC4, other admin actions and funded load fixtures are not measured.
        """
            .formatted(
                correctlyAudited(movements),
                percentage(movements),
                byOperation,
                correctlyAudited(adminChanges),
                percentage(adminChanges));
    Files.createDirectories(Path.of("target"));
    Files.writeString(Path.of("target", "k5-audit-completeness.txt"), report);
    System.out.print(report);
  }

  private List<ExpectedAudit> movements() {
    // The denominator comes from committed journals, independently of audit rows.
    return jdbc.query(
        """
        SELECT journal.id, journal.operation_type,
               COALESCE(journal.payment_id, journal.topup_id) AS subject_id,
               topup.method, topup.initiated_by_account_id
        FROM ledger_transactions journal
        LEFT JOIN wallet_topups topup ON topup.id = journal.topup_id
        ORDER BY journal.id
        """,
        (row, number) -> {
          String operation = row.getString("operation_type");
          boolean topUp = operation.equals("TOPUP");
          boolean card = topUp && row.getString("method").equals("CARD");
          String action =
              switch (operation) {
                case "TOPUP" -> "TOPUP_COMPLETED";
                case "HOLD" -> "HOLD_RESERVED";
                case "CAPTURE" -> "PAYMENT_CAPTURED";
                case "COMMISSION" -> "COMMISSION_POSTED";
                case "RELEASE" -> "HOLD_RELEASED";
                default -> throw new AssertionError("Unmeasured movement " + operation);
              };
          return new ExpectedAudit(
              action,
              topUp ? "WALLET_TOPUP" : "PAYMENT",
              row.getObject("subject_id", UUID.class),
              row.getObject("id", UUID.class),
              topUp ? (card ? "CUSTOMER" : "AGENT") : "SYSTEM",
              row.getObject("initiated_by_account_id", UUID.class),
              topUp ? (card ? "Card top-up" : "Agent cash top-up") : REASON);
        });
  }

  private List<ExpectedAudit> adminChanges(UUID adminId) {
    List<ExpectedAudit> expected = new ArrayList<>();
    var actor = new CatalogAudit.Actor(adminId, REASON, correlation);
    var biller = catalog.createBiller("K5_AUDIT", "K5 audit sample", actor);
    expected.add(adminAudit("BILLER_CREATED", "BILLER", biller.id(), adminId));
    catalog.updateBiller(biller.code(), "K5 audit revised", CatalogStore.Status.DISABLED, actor);
    assertEquals(
        "DISABLED",
        jdbc.queryForObject("SELECT status FROM billers WHERE id = ?", String.class, biller.id()));
    expected.add(adminAudit("BILLER_UPDATED", "BILLER", biller.id(), adminId));

    var feeActor = new FeeRuleAdministration.Actor(adminId, REASON, correlation);
    var fee =
        fees.create(
            new FeeRuleDefinition(
                FeeRuleDefinition.Type.FIXED,
                SERVICE_ID,
                null,
                "K5 audit sample",
                "2.75",
                null,
                null,
                null,
                Instant.now().minusSeconds(60),
                null,
                false),
            feeActor);
    expected.add(adminAudit("FEE_RULE_CREATED", "FEE_RULE", fee.rule().id(), adminId));
    fees.edit(
        fee.rule().id(),
        before ->
            new FeeRuleDefinition(
                before.type(),
                before.serviceId(),
                before.billerId(),
                "K5 audit revised",
                before.amount(),
                before.rate(),
                before.minFee(),
                before.tiers(),
                before.effectiveFrom(),
                before.effectiveTo(),
                before.enabled()),
        feeActor);
    assertEquals(
        "K5 audit revised",
        jdbc.queryForObject(
            "SELECT name FROM fee_rules WHERE id = ?", String.class, fee.rule().id()));
    expected.add(adminAudit("FEE_RULE_UPDATED", "FEE_RULE", fee.rule().id(), adminId));

    var policy =
        limits.patch(
            VerificationLevel.BASIC,
            new LimitPolicyAdministration.Amounts(
                money("5.00"), money("9000.00"), money("4900.00")),
            new LimitPolicyAdministration.Actor(adminId, REASON, correlation));
    assertEquals(
        money("4900.00"),
        jdbc.queryForObject(
            "SELECT daily_payment_limit FROM limit_policies WHERE id = ?",
            BigDecimal.class,
            policy.id()));
    expected.add(adminAudit("LIMIT_POLICY_UPDATED", "LIMIT_POLICY", policy.id(), adminId));
    return List.copyOf(expected);
  }

  private ExpectedAudit adminAudit(String action, String type, UUID subject, UUID actor) {
    return new ExpectedAudit(action, type, subject, null, "ADMIN", actor, REASON);
  }

  private void assertComplete(List<ExpectedAudit> expected, int operations) {
    assertEquals(
        operations, expected.size(), "The denominator must include every exercised operation");
    assertEquals(operations, correctlyAudited(expected), () -> "Audit mismatch for " + expected);
    assertEquals(money("100.00"), percentage(expected));
  }

  private long correctlyAudited(List<ExpectedAudit> expected) {
    return expected.stream()
        .filter(
            operation -> {
              List<Map<String, Object>> rows = auditFor(operation);
              return rows.size() == 1 && operation.matches(rows.getFirst(), correlation);
            })
        .count();
  }

  private BigDecimal percentage(List<ExpectedAudit> expected) {
    assertFalse(expected.isEmpty(), "An empty scenario cannot establish completeness");
    return BigDecimal.valueOf(correctlyAudited(expected))
        .multiply(new BigDecimal("100"))
        .divide(BigDecimal.valueOf(expected.size()), 2, RoundingMode.HALF_UP);
  }

  private List<Map<String, Object>> auditFor(ExpectedAudit operation) {
    return operation.journalId() != null
        ? jdbc.queryForList(
            "SELECT * FROM audit_events WHERE ledger_transaction_id = ?", operation.journalId())
        : jdbc.queryForList(
            "SELECT * FROM audit_events WHERE subject_type = ? AND subject_id = ? AND action = ?",
            operation.subjectType(),
            operation.subjectId(),
            operation.action());
  }

  private void assertDetectsMutation(List<ExpectedAudit> expected, String mutation) {
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              UUID auditId = (UUID) auditFor(expected.getFirst()).getFirst().get("id");
              assertEquals(1, jdbc.update(mutation, auditId));
              assertEquals(expected.size() - 1L, correctlyAudited(expected), mutation);
              assertTrue(percentage(expected).compareTo(money("100.00")) < 0);
              status.setRollbackOnly();
            });
    assertComplete(expected, expected.size());
  }

  private int auditRows() {
    return jdbc.queryForObject("SELECT count(*) FROM audit_events", Integer.class);
  }

  private int unbalancedJournals() {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM (
            SELECT journal.id
            FROM ledger_transactions journal
            LEFT JOIN ledger_entries entry ON entry.transaction_id = journal.id
            GROUP BY journal.id
            HAVING count(entry.id) < 2 OR
                   sum(CASE WHEN entry.entry_side = 'DEBIT' THEN entry.amount ELSE -entry.amount END) <> 0
        ) unbalanced
        """,
        Integer.class);
  }

  private TopUpService.TopUpOutcome cardTopUp(Fixture customer) {
    return topUps.cardTopUp(
        customer.accountId(),
        "1000.00",
        "demo-approved",
        "k5-card-" + customer.accountId(),
        Optional.of(correlation));
  }

  private TopUpService.TopUpOutcome cashTopUp(Fixture customer, Fixture agent) {
    return topUps.agentCashTopUp(
        agent.accountId(),
        customer.accountId(),
        "100.00",
        "k5-cash-" + customer.accountId(),
        Optional.of(correlation));
  }

  private ReserveResult reserve(UUID paymentId, Fixture customer) {
    return wallet.reserve(paymentId, customer.walletId(), money("352.50"), audit());
  }

  private CaptureResult capture(UUID paymentId, Fixture agent) {
    return wallet.capture(
        paymentId,
        BILLER_ID,
        money("350.00"),
        money("2.50"),
        Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
        audit());
  }

  private AuditContext audit() {
    return new AuditContext(
        "SYSTEM", Optional.empty(), Optional.of(REASON), Optional.of(correlation));
  }

  private <T> T inTransaction(Supplier<T> operation) {
    return new TransactionTemplate(transactions).execute(status -> operation.get());
  }

  private Fixture account(String role) {
    UUID id = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, email, phone, password_hash, verification_level)
        VALUES (?, ?, 'K5 audit fixture', ?, ?, 'synthetic-hash', 'VERIFIED')
        """,
        id,
        role,
        "k5-audit-" + id + "@example.test",
        "010" + PHONE_SEQUENCE.incrementAndGet());
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, id);
    jdbc.update(
        """
        INSERT INTO ledger_accounts (wallet_id, code, account_kind, normal_side)
        VALUES (?, 'WALLET_AVAILABLE:' || ?, 'WALLET_AVAILABLE', 'CREDIT'),
               (?, 'WALLET_HELD:' || ?, 'WALLET_HELD', 'CREDIT')
        """,
        walletId,
        walletId,
        walletId,
        walletId);
    return new Fixture(id, walletId);
  }

  private UUID payment(Fixture customer, UUID agentId) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id, funding_wallet_id,
            service_id, input_values, bill_amount, fee_amount, total_amount, status,
            commission_agent_account_id, commission_rate, commission_amount)
        VALUES (?, ?, ?, ?, ?, ?, '{"meter_number":"1000000001"}'::jsonb,
                350.00, 2.50, 352.50, 'Initiated', ?, ?, ?)
        """,
        id,
        "PL-K5-COMPLETE-" + id,
        customer.accountId(),
        agentId == null ? customer.accountId() : agentId,
        customer.walletId(),
        SERVICE_ID,
        agentId,
        agentId == null ? null : new BigDecimal("0.400000"),
        agentId == null ? null : money("1.00"));
    return id;
  }

  private BigDecimal balance(UUID walletId) {
    return jdbc.queryForObject(
            """
            SELECT COALESCE(sum(CASE WHEN entry.entry_side = 'CREDIT' THEN entry.amount ELSE -entry.amount END), 0)
            FROM ledger_entries entry JOIN ledger_accounts account ON account.id = entry.ledger_account_id
            WHERE account.wallet_id = ? AND account.account_kind = 'WALLET_AVAILABLE'
            """,
            BigDecimal.class,
            walletId)
        .setScale(2, RoundingMode.HALF_UP);
  }

  private static BigDecimal money(String value) {
    return new BigDecimal(value).setScale(2, RoundingMode.HALF_UP);
  }

  private record Fixture(UUID accountId, UUID walletId) {}

  private record ExpectedAudit(
      String action,
      String subjectType,
      UUID subjectId,
      UUID journalId,
      String actorType,
      UUID actorId,
      String reason) {

    boolean matches(Map<String, Object> row, String correlation) {
      assertNotNull(row.get("id"));
      return action.equals(row.get("action"))
          && subjectType.equals(row.get("subject_type"))
          && subjectId.equals(row.get("subject_id"))
          && Objects.equals(journalId, row.get("ledger_transaction_id"))
          && actorType.equals(row.get("actor_type"))
          && Objects.equals(actorId, row.get("actor_account_id"))
          && reason.equals(row.get("reason"))
          && correlation.equals(row.get("correlation_id"))
          && row.get("occurred_at") != null;
    }
  }
}
