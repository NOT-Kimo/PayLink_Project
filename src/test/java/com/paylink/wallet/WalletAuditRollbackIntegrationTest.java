package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.WalletPort;
import com.paylink.wallet.domain.TopUpService;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real audit-insert failures must roll back wallet writes, including an earlier capture audit. */
@SpringBootTest
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WalletAuditRollbackIntegrationTest {

  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID ELECTROCO_BILLER_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000011");
  private static final AtomicInteger FIXTURE_PHONE_SEQUENCE = new AtomicInteger(81_000_000);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private WalletPort wallet;

  @Autowired private TopUpService topUps;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PlatformTransactionManager transactionManager;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @BeforeAll
  static void installAuditFailureTrigger(@Autowired JdbcTemplate jdbc) {
    // This disposable database keeps the real adapter; only the selected transaction is faulted.
    jdbc.execute(
        """
        CREATE FUNCTION k5_fail_selected_audit() RETURNS trigger LANGUAGE plpgsql AS $$
        DECLARE
            entry_count integer;
        BEGIN
            IF NEW.action IS DISTINCT FROM current_setting('paylink_test.fail_action', true)
                OR NEW.subject_id::text IS DISTINCT FROM
                   current_setting('paylink_test.fail_payment', true) THEN
                RETURN NEW;
            END IF;

            SELECT count(*) INTO entry_count FROM ledger_entries
            WHERE transaction_id = NEW.ledger_transaction_id;
            IF entry_count <> 2 OR NOT EXISTS (
                SELECT 1 FROM ledger_transactions
                WHERE id = NEW.ledger_transaction_id AND payment_id = NEW.subject_id
            ) THEN
                RAISE EXCEPTION 'Audit fault reached before its journal and entries'
                    USING ERRCODE = 'P9992';
            END IF;

            IF NEW.action = 'HOLD_RESERVED' THEN
                IF NOT EXISTS (
                    SELECT 1 FROM wallet_holds
                    WHERE payment_id = NEW.subject_id AND status = 'HELD'
                        AND hold_transaction_id = NEW.ledger_transaction_id
                ) THEN
                    RAISE EXCEPTION 'Audit fault reached before the hold'
                        USING ERRCODE = 'P9992';
                END IF;
            ELSIF NEW.action = 'COMMISSION_POSTED' THEN
                IF NOT EXISTS (
                    SELECT 1 FROM wallet_holds hold
                    JOIN ledger_transactions capture
                        ON capture.id = hold.resolution_transaction_id
                    JOIN audit_events capture_audit
                        ON capture_audit.ledger_transaction_id = capture.id
                    JOIN ledger_transactions commission
                        ON commission.id = NEW.ledger_transaction_id
                    WHERE hold.payment_id = NEW.subject_id AND hold.status = 'CAPTURED'
                        AND capture.payment_id = NEW.subject_id
                        AND capture.operation_type = 'CAPTURE'
                        AND capture_audit.action = 'PAYMENT_CAPTURED'
                        AND capture_audit.subject_type = 'PAYMENT'
                        AND capture_audit.subject_id = NEW.subject_id
                        AND commission.operation_type = 'COMMISSION'
                        AND (SELECT count(*) FROM ledger_entries
                             WHERE transaction_id = capture.id) = 3
                ) THEN
                    RAISE EXCEPTION 'Commission audit fault reached before capture and its audit'
                        USING ERRCODE = 'P9992';
                END IF;
            ELSE
                RAISE EXCEPTION 'Unexpected audit fault action' USING ERRCODE = 'P9992';
            END IF;

            RAISE EXCEPTION USING ERRCODE = 'P9991',
                MESSAGE = 'K5 audit failure after ' || NEW.action || ' money writes';
        END;
        $$
        """);
    jdbc.execute(
        """
        CREATE TRIGGER k5_fail_selected_audit
        BEFORE INSERT ON audit_events
        FOR EACH ROW WHEN (NEW.subject_type = 'PAYMENT')
        EXECUTE FUNCTION k5_fail_selected_audit()
        """);
  }

  @Test
  void failedReserveAuditRollsBackHoldJournalAndEntriesAndAllowsRetry() {
    Fixture customer = fundedCustomer();
    UUID paymentId = payment(customer, null);
    DatabaseSnapshot before = snapshot();

    DataAccessException failure =
        assertThrows(
            DataAccessException.class,
            () ->
                inTransaction(
                    () -> {
                      failAudit(paymentId, "HOLD_RESERVED");
                      return reserve(paymentId, customer);
                    }));

    assertInjectedFailure(failure, "HOLD_RESERVED");
    assertAll(
        () ->
            assertEquals(
                before, snapshot(), "Failed reserve must preserve ledger, holds and audit"),
        () -> assertEquals(new PostingCounts(0, 0, 0, 0), postingCounts(paymentId)),
        () -> assertEquals(money("500.00"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("0.00"), balance(customer.walletId(), "WALLET_HELD")));

    ReserveResult retried = inTransaction(() -> reserve(paymentId, customer));
    DatabaseSnapshot afterRetry = snapshot();
    ReserveResult replay = inTransaction(() -> reserve(paymentId, customer));

    assertAll(
        () -> assertEquals(ReserveResult.Status.HELD, retried.status()),
        () -> assertTrue(retried.holdId().isPresent()),
        () -> assertTrue(retried.journalId().isPresent()),
        () -> assertEquals(retried, replay),
        () -> assertEquals(afterRetry, snapshot(), "Replay must not add or change a row"),
        () -> assertEquals(new PostingCounts(1, 1, 2, 1), postingCounts(paymentId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void failedCommissionAuditRollsBackCaptureCommissionAndEarlierAuditAndAllowsRetry() {
    Fixture customer = fundedCustomer();
    Fixture agent = account("AGENT");
    UUID paymentId = payment(customer, agent.accountId());
    ReserveResult held = inTransaction(() -> reserve(paymentId, customer));
    assertEquals(ReserveResult.Status.HELD, held.status());
    assertEquals(new PostingCounts(1, 1, 2, 1), postingCounts(paymentId));
    DatabaseSnapshot before = snapshot();

    DataAccessException failure =
        assertThrows(
            DataAccessException.class,
            () ->
                inTransaction(
                    () -> {
                      failAudit(paymentId, "COMMISSION_POSTED");
                      return capture(paymentId, agent);
                    }));

    Map<String, Object> hold = holdRow(paymentId);
    assertInjectedFailure(failure, "COMMISSION_POSTED");
    assertAll(
        () ->
            assertEquals(
                before, snapshot(), "Failed capture must preserve ledger, holds and audit"),
        () -> assertEquals(new PostingCounts(1, 1, 2, 1), postingCounts(paymentId)),
        () -> assertEquals("HELD", hold.get("status")),
        () -> assertEquals(held.holdId().orElseThrow(), hold.get("id")),
        () -> assertEquals(held.journalId().orElseThrow(), hold.get("hold_transaction_id")),
        () -> assertNull(hold.get("resolution_transaction_id")),
        () -> assertNull(hold.get("resolved_at")),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")),
        () -> assertEquals(money("0.00"), balance(agent.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("0.00"), balance(agent.walletId(), "WALLET_HELD")));

    CaptureResult retried = inTransaction(() -> capture(paymentId, agent));
    DatabaseSnapshot afterRetry = snapshot();
    CaptureResult replay = inTransaction(() -> capture(paymentId, agent));

    assertAll(
        () -> assertEquals(CaptureResult.Status.CAPTURED, retried.status()),
        () -> assertTrue(retried.journalId().isPresent()),
        () -> assertTrue(retried.commissionJournalId().isPresent()),
        () -> assertEquals(retried, replay),
        () -> assertEquals(afterRetry, snapshot(), "Replay must not add or change a row"),
        () -> assertEquals(new PostingCounts(1, 3, 7, 3), postingCounts(paymentId)),
        () -> assertEquals("CAPTURED", holdRow(paymentId).get("status")),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("0.00"), balance(customer.walletId(), "WALLET_HELD")),
        () -> assertEquals(money("1.00"), balance(agent.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("0.00"), balance(agent.walletId(), "WALLET_HELD")));
  }

  private void failAudit(UUID paymentId, String action) {
    jdbc.queryForObject(
        "SELECT set_config('paylink_test.fail_payment', ?, true)",
        String.class,
        paymentId.toString());
    jdbc.queryForObject(
        "SELECT set_config('paylink_test.fail_action', ?, true)", String.class, action);
  }

  private void assertInjectedFailure(DataAccessException failure, String action) {
    SQLException sql = assertInstanceOf(SQLException.class, failure.getMostSpecificCause());
    assertEquals("P9991", sql.getSQLState(), "The fault must occur after the trigger's row checks");
    assertTrue(sql.getMessage().contains("K5 audit failure after " + action + " money writes"));
  }

  private ReserveResult reserve(UUID paymentId, Fixture customer) {
    return wallet.reserve(
        paymentId,
        customer.walletId(),
        money("352.50"),
        new AuditContext(
            "CUSTOMER",
            Optional.of(customer.accountId()),
            Optional.of("K5 reserve audit rollback"),
            Optional.of(paymentId.toString())));
  }

  private CaptureResult capture(UUID paymentId, Fixture agent) {
    return wallet.capture(
        paymentId,
        ELECTROCO_BILLER_ID,
        money("350.00"),
        money("2.50"),
        Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
        new AuditContext(
            "SYSTEM",
            Optional.empty(),
            Optional.of("K5 commission audit rollback"),
            Optional.of(paymentId.toString())));
  }

  private <T> T inTransaction(Supplier<T> work) {
    return new TransactionTemplate(transactionManager).execute(status -> work.get());
  }

  private Fixture fundedCustomer() {
    Fixture customer = account("CUSTOMER");
    assertEquals(
        201,
        topUps
            .cardTopUp(
                customer.accountId(),
                "500.00",
                "demo-approved",
                "k5-fund-" + customer.accountId(),
                Optional.empty())
            .status());
    return customer;
  }

  private Fixture account(String role) {
    UUID accountId = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO accounts (
            id, account_type, display_name, email, phone, password_hash, verification_level, status)
        VALUES (?, ?, 'Audit Rollback Fixture', ?, ?, 'synthetic-hash', 'VERIFIED', 'ACTIVE')
        """,
        accountId,
        role,
        "audit-" + accountId + "@example.test",
        "010" + FIXTURE_PHONE_SEQUENCE.incrementAndGet());
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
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
    return new Fixture(accountId, walletId);
  }

  private UUID payment(Fixture customer, UUID agentId) {
    UUID paymentId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id,
            funding_wallet_id, service_id, input_values,
            bill_amount, fee_amount, total_amount, status,
            commission_agent_account_id, commission_rate, commission_amount)
        VALUES (?, ?, ?, ?, ?, ?, '{"meter_number":"1000000001"}'::jsonb,
                350.00, 2.50, 352.50, 'Initiated', ?, ?, ?)
        """,
        paymentId,
        "PL-AUDIT-" + paymentId,
        customer.accountId(),
        agentId == null ? customer.accountId() : agentId,
        customer.walletId(),
        ELECTRICITY_SERVICE_ID,
        agentId,
        agentId == null ? null : new BigDecimal("0.400000"),
        agentId == null ? null : money("1.00"));
    return paymentId;
  }

  private DatabaseSnapshot snapshot() {
    return new DatabaseSnapshot(
        jdbc.queryForList("SELECT * FROM ledger_accounts ORDER BY id"),
        jdbc.queryForList("SELECT * FROM wallet_holds ORDER BY id"),
        jdbc.queryForList("SELECT * FROM ledger_transactions ORDER BY id"),
        jdbc.queryForList("SELECT * FROM ledger_entries ORDER BY id"),
        jdbc.queryForList("SELECT * FROM audit_events ORDER BY id"));
  }

  private PostingCounts postingCounts(UUID paymentId) {
    return new PostingCounts(
        jdbc.queryForObject(
            "SELECT count(*) FROM wallet_holds WHERE payment_id = ?", Integer.class, paymentId),
        jdbc.queryForObject(
            "SELECT count(*) FROM ledger_transactions WHERE payment_id = ?",
            Integer.class,
            paymentId),
        jdbc.queryForObject(
            """
            SELECT count(*) FROM ledger_entries entry
            JOIN ledger_transactions journal ON journal.id = entry.transaction_id
            WHERE journal.payment_id = ?
            """,
            Integer.class,
            paymentId),
        jdbc.queryForObject(
            "SELECT count(*) FROM audit_events WHERE subject_type = 'PAYMENT' AND subject_id = ?",
            Integer.class,
            paymentId));
  }

  private Map<String, Object> holdRow(UUID paymentId) {
    return jdbc.queryForMap("SELECT * FROM wallet_holds WHERE payment_id = ?", paymentId);
  }

  private BigDecimal balance(UUID walletId, String accountKind) {
    return jdbc.queryForObject(
            """
            SELECT COALESCE(SUM(CASE WHEN entry.entry_side = 'CREDIT'
                                    THEN entry.amount ELSE -entry.amount END), 0)
            FROM ledger_entries entry
            JOIN ledger_accounts account ON account.id = entry.ledger_account_id
            WHERE account.wallet_id = ? AND account.account_kind = ?
            """,
            BigDecimal.class,
            walletId,
            accountKind)
        .setScale(2);
  }

  private static BigDecimal money(String amount) {
    return new BigDecimal(amount).setScale(2);
  }

  private record Fixture(UUID accountId, UUID walletId) {}

  private record PostingCounts(int holds, int journals, int entries, int audits) {}

  private record DatabaseSnapshot(
      List<Map<String, Object>> ledgerAccounts,
      List<Map<String, Object>> holds,
      List<Map<String, Object>> journals,
      List<Map<String, Object>> entries,
      List<Map<String, Object>> audits) {}
}
