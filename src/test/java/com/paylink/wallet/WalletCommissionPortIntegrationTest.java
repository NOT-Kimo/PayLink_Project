package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.WalletPort;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Wallet-side positive agent commission contract. A positive commission posts a separate balanced
 * {@code COMMISSION} journal that debits system {@code COMMISSION_EXPENSE} and credits the agent's
 * {@code WALLET_AVAILABLE}, with one {@code COMMISSION_POSTED} audit event. Zero or absent
 * commission posts no commission journal; mismatched replays conflict and post nothing; the credit
 * joins and rolls back with the caller's transaction.
 */
@SpringBootTest
@Testcontainers
class WalletCommissionPortIntegrationTest {

  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID ELECTROCO_BILLER_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000011");

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private ObjectProvider<WalletPort> walletPorts;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PlatformTransactionManager transactionManager;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Test
  void captureCreditsPositiveCommissionToTheAgentWalletWithAnExpenseJournalAndAudit() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    CaptureResult result =
        inTransaction(
            () ->
                capture(
                    paymentId,
                    "350.00",
                    "2.50",
                    Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
                    systemAudit()));

    UUID captureJournalId = journalId(paymentId + ":CAPTURE");
    UUID commissionJournalId = journalId(paymentId + ":COMMISSION");
    Map<String, Object> hold = holdRow(paymentId);

    assertAll(
        () -> assertEquals(CaptureResult.Status.CAPTURED, result.status()),
        () -> assertEquals(Optional.of(captureJournalId), result.journalId()),
        () -> assertEquals(Optional.of(commissionJournalId), result.commissionJournalId()),
        () -> assertNotEquals(captureJournalId, commissionJournalId),
        () -> assertEquals("COMMISSION", journalOperationType(commissionJournalId)),
        () -> assertEquals(List.of("DEBIT:1.00", "CREDIT:1.00"), journalLines(commissionJournalId)),
        () ->
            assertEquals(
                money("1.00"),
                systemEntryAmount(commissionJournalId, "DEBIT", "COMMISSION_EXPENSE")),
        () ->
            assertEquals(
                money("1.00"), entryAmount(commissionJournalId, "CREDIT", "WALLET_AVAILABLE")),
        () ->
            assertEquals(
                agent.walletId(),
                walletIdForEntry(commissionJournalId, "CREDIT", "WALLET_AVAILABLE")),
        () -> assertEquals(money("1.00"), balance(agent.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), balance(agent.walletId(), "WALLET_HELD")),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () ->
            assertEquals(BigDecimal.ZERO.setScale(2), balance(customer.walletId(), "WALLET_HELD")),
        () -> assertEquals("CAPTURED", hold.get("status")),
        () -> assertEquals(captureJournalId, hold.get("resolution_transaction_id")),
        () -> assertEquals(3, journalCountForPayment(paymentId)),
        () -> assertEquals(1, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(1, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals("SYSTEM", auditActorType("COMMISSION_POSTED", paymentId)),
        () -> assertEquals("Payment resolution", auditReason("COMMISSION_POSTED", paymentId)),
        () -> assertEquals(commissionJournalId, auditJournalId("COMMISSION_POSTED", paymentId)));
  }

  @Test
  void captureReplayWithTheSameCommissionReturnsTheSameJournalsWithoutPostingAgain() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));
    AgentCommission commission = new AgentCommission(agent.accountId(), money("1.00"));

    CaptureResult first =
        inTransaction(
            () -> capture(paymentId, "350.00", "2.50", Optional.of(commission), systemAudit()));
    CaptureResult replay =
        inTransaction(
            () -> capture(paymentId, "350.00", "2.50", Optional.of(commission), systemAudit()));

    UUID commissionJournalId = journalId(paymentId + ":COMMISSION");
    assertAll(
        () -> assertEquals(CaptureResult.Status.CAPTURED, first.status()),
        () -> assertEquals(Optional.of(commissionJournalId), first.commissionJournalId()),
        () -> assertEquals(first, replay),
        () -> assertEquals(3, journalCountForPayment(paymentId)),
        () -> assertEquals(1, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(1, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals(money("1.00"), balance(agent.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () ->
            assertEquals(BigDecimal.ZERO.setScale(2), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void captureWithoutCommissionPostsNoCommissionJournal() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    CaptureResult result =
        inTransaction(() -> capture(paymentId, "350.00", "2.50", Optional.empty(), systemAudit()));

    assertAll(
        () -> assertEquals(CaptureResult.Status.CAPTURED, result.status()),
        () -> assertTrue(result.commissionJournalId().isEmpty()),
        () -> assertEquals(2, journalCountForPayment(paymentId)),
        () -> assertEquals(0, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", paymentId)),
        () ->
            assertEquals(
                BigDecimal.ZERO.setScale(2), balance(agent.walletId(), "WALLET_AVAILABLE")));
  }

  @Test
  void captureWithZeroCommissionPostsNoCommissionJournal() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    CaptureResult result =
        inTransaction(
            () ->
                capture(
                    paymentId,
                    "350.00",
                    "2.50",
                    Optional.of(new AgentCommission(agent.accountId(), money("0.00"))),
                    systemAudit()));

    assertAll(
        () -> assertEquals(CaptureResult.Status.CAPTURED, result.status()),
        () -> assertTrue(result.commissionJournalId().isEmpty()),
        () -> assertEquals(2, journalCountForPayment(paymentId)),
        () -> assertEquals(0, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", paymentId)),
        () ->
            assertEquals(
                BigDecimal.ZERO.setScale(2), balance(agent.walletId(), "WALLET_AVAILABLE")));
  }

  @Test
  void captureReplayWithADifferentCommissionConflictsAndLeavesTheOriginalCredit() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));
    inTransaction(
        () ->
            capture(
                paymentId,
                "350.00",
                "2.50",
                Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
                systemAudit()));

    CaptureResult conflict =
        inTransaction(
            () ->
                capture(
                    paymentId,
                    "350.00",
                    "2.50",
                    Optional.of(new AgentCommission(agent.accountId(), money("2.00"))),
                    systemAudit()));

    assertAll(
        () -> assertEquals(CaptureResult.Status.CONFLICT, conflict.status()),
        () -> assertTrue(conflict.journalId().isEmpty()),
        () -> assertTrue(conflict.commissionJournalId().isEmpty()),
        () -> assertEquals(3, journalCountForPayment(paymentId)),
        () -> assertEquals(1, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(1, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals(money("1.00"), balance(agent.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () ->
            assertEquals(BigDecimal.ZERO.setScale(2), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void captureWithCommissionAfterCommissionlessCaptureConflictsAndPostsNothing() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));
    inTransaction(() -> capture(paymentId, "350.00", "2.50", Optional.empty(), systemAudit()));

    CaptureResult conflict =
        inTransaction(
            () ->
                capture(
                    paymentId,
                    "350.00",
                    "2.50",
                    Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
                    systemAudit()));

    assertAll(
        () -> assertEquals(CaptureResult.Status.CONFLICT, conflict.status()),
        () -> assertTrue(conflict.journalId().isEmpty()),
        () -> assertTrue(conflict.commissionJournalId().isEmpty()),
        () -> assertEquals(2, journalCountForPayment(paymentId)),
        () -> assertEquals(0, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", paymentId)),
        () ->
            assertEquals(
                BigDecimal.ZERO.setScale(2), balance(agent.walletId(), "WALLET_AVAILABLE")));
  }

  @Test
  void commissionlessCaptureAfterCommissionCaptureConflictsAndLeavesTheCommissionIntact() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));
    inTransaction(
        () ->
            capture(
                paymentId,
                "350.00",
                "2.50",
                Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
                systemAudit()));

    CaptureResult conflict =
        inTransaction(() -> capture(paymentId, "350.00", "2.50", Optional.empty(), systemAudit()));

    assertAll(
        () -> assertEquals(CaptureResult.Status.CONFLICT, conflict.status()),
        () -> assertTrue(conflict.journalId().isEmpty()),
        () -> assertTrue(conflict.commissionJournalId().isEmpty()),
        () -> assertEquals(3, journalCountForPayment(paymentId)),
        () -> assertEquals(1, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(1, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(1, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals("CAPTURED", holdRow(paymentId).get("status")),
        () -> assertEquals(money("1.00"), balance(agent.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () ->
            assertEquals(BigDecimal.ZERO.setScale(2), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void failedCallerTransactionRollsBackTheCommissionJournalAuditAndAgentCredit() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    assertThrows(
        IllegalStateException.class,
        () ->
            new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                    status -> {
                      assertEquals(
                          CaptureResult.Status.CAPTURED,
                          capture(
                                  paymentId,
                                  "350.00",
                                  "2.50",
                                  Optional.of(
                                      new AgentCommission(agent.accountId(), money("1.00"))),
                                  systemAudit())
                              .status());
                      throw new IllegalStateException("Biller confirmation failed after capture");
                    }));

    assertAll(
        () -> assertEquals("HELD", holdRow(paymentId).get("status")),
        () -> assertEquals(null, holdRow(paymentId).get("resolution_transaction_id")),
        () -> assertEquals(1, journalCountForPayment(paymentId)),
        () -> assertEquals(0, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")),
        () ->
            assertEquals(
                BigDecimal.ZERO.setScale(2), balance(agent.walletId(), "WALLET_AVAILABLE")));
  }

  @Test
  void captureWithAnInvalidCommissionRejectsWithoutPosting() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    assertAll(
        () ->
            assertThrows(
                IllegalArgumentException.class,
                () ->
                    inTransaction(
                        () ->
                            capture(
                                paymentId,
                                "350.00",
                                "2.50",
                                Optional.of(new AgentCommission(agent.accountId(), money("-1.00"))),
                                systemAudit()))),
        () ->
            assertThrows(
                IllegalArgumentException.class,
                () ->
                    inTransaction(
                        () ->
                            walletPort()
                                .capture(
                                    paymentId,
                                    ELECTROCO_BILLER_ID,
                                    money("350.00"),
                                    money("2.50"),
                                    Optional.of(
                                        new AgentCommission(
                                            agent.accountId(), new BigDecimal("1.001"))),
                                    systemAudit()))),
        () -> assertEquals("HELD", holdRow(paymentId).get("status")),
        () -> assertEquals(1, journalCountForPayment(paymentId)),
        () -> assertEquals(0, journalCountByKey(paymentId + ":CAPTURE")),
        () -> assertEquals(0, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")),
        () ->
            assertEquals(
                BigDecimal.ZERO.setScale(2), balance(agent.walletId(), "WALLET_AVAILABLE")));
  }

  @Test
  void captureConflictWithCommissionPostsNothing() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    CaptureResult conflict =
        inTransaction(
            () ->
                capture(
                    paymentId,
                    "349.00",
                    "2.50",
                    Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
                    systemAudit()));

    assertAll(
        () -> assertEquals(CaptureResult.Status.CONFLICT, conflict.status()),
        () -> assertTrue(conflict.journalId().isEmpty()),
        () -> assertTrue(conflict.commissionJournalId().isEmpty()),
        () -> assertEquals("HELD", holdRow(paymentId).get("status")),
        () -> assertEquals(1, journalCountForPayment(paymentId)),
        () -> assertEquals(0, journalCountByKey(paymentId + ":CAPTURE")),
        () -> assertEquals(0, journalCountByKey(paymentId + ":COMMISSION")),
        () -> assertEquals(0, auditCount("PAYMENT_CAPTURED", paymentId)),
        () -> assertEquals(0, auditCount("COMMISSION_POSTED", paymentId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")),
        () ->
            assertEquals(
                BigDecimal.ZERO.setScale(2), balance(agent.walletId(), "WALLET_AVAILABLE")));
  }

  private CaptureResult capture(
      UUID paymentId,
      String bill,
      String fee,
      Optional<AgentCommission> commission,
      AuditContext auditContext) {
    return walletPort()
        .capture(paymentId, ELECTROCO_BILLER_ID, money(bill), money(fee), commission, auditContext);
  }

  private ReserveResult reserve(UUID paymentId, Fixture customer, String total) {
    return walletPort()
        .reserve(paymentId, customer.walletId(), money(total), customerAudit(customer.accountId()));
  }

  private WalletPort walletPort() {
    return walletPorts.getObject();
  }

  private <T> T inTransaction(Callable<T> work) {
    return new TransactionTemplate(transactionManager).execute(status -> call(work));
  }

  private static <T> T call(Callable<T> work) {
    try {
      return work.call();
    } catch (RuntimeException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

  private Fixture fundedCustomer(String funding) {
    UUID accountId = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO accounts (
            id, account_type, display_name, email, phone, password_hash,
            verification_level, status)
        VALUES (?, 'CUSTOMER', 'Commission Fixture', ?, ?, 'synthetic-hash', 'VERIFIED', 'ACTIVE')
        """,
        accountId,
        accountId + "@example.test",
        "010" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000));
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
    insertWalletLedgerAccounts(walletId);
    fund(walletId, funding);
    return new Fixture(accountId, walletId);
  }

  private AgentFixture agent() {
    UUID accountId = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO accounts (
            id, account_type, display_name, email, phone, password_hash,
            verification_level, status)
        VALUES (?, 'AGENT', 'Commission Agent Fixture', ?, NULL, 'synthetic-hash',
                'VERIFIED', 'ACTIVE')
        """,
        accountId,
        "agent-" + accountId + "@example.test");
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
    insertWalletLedgerAccounts(walletId);
    return new AgentFixture(accountId, walletId);
  }

  private void insertWalletLedgerAccounts(UUID walletId) {
    jdbc.update(
        """
        INSERT INTO ledger_accounts (id, wallet_id, code, account_kind, normal_side)
        VALUES (gen_random_uuid(), ?, 'WALLET_AVAILABLE:' || ?, 'WALLET_AVAILABLE', 'CREDIT'),
               (gen_random_uuid(), ?, 'WALLET_HELD:' || ?, 'WALLET_HELD', 'CREDIT')
        """,
        walletId,
        walletId,
        walletId,
        walletId);
  }

  private UUID payment(Fixture customer) {
    UUID paymentId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id,
            funding_wallet_id, service_id, input_values,
            bill_amount, fee_amount, total_amount, status)
        VALUES (?, ?, ?, ?, ?, ?, '{"meter_number":"1000000001"}'::jsonb,
                350.00, 2.50, 352.50, 'FundsHeld')
        """,
        paymentId,
        "PL-COMMISSION-" + paymentId,
        customer.accountId(),
        customer.accountId(),
        customer.walletId(),
        ELECTRICITY_SERVICE_ID);
    return paymentId;
  }

  private void fund(UUID walletId, String amount) {
    UUID clearingId = clearingAccount();
    UUID availableId = ledgerAccountId(walletId, "WALLET_AVAILABLE");
    UUID journalId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO ledger_transactions (id, operation_key, operation_type, description)
        VALUES (?, ?, 'TOPUP', 'Synthetic funding')
        """,
        journalId,
        "TOPUP:fixture:" + journalId);
    jdbc.update(
        """
        INSERT INTO ledger_entries (transaction_id, ledger_account_id, line_number, entry_side, amount)
        VALUES (?, ?, 1, 'DEBIT', ?), (?, ?, 2, 'CREDIT', ?)
        """,
        journalId,
        clearingId,
        money(amount),
        journalId,
        availableId,
        money(amount));
  }

  private UUID clearingAccount() {
    jdbc.update(
        """
        INSERT INTO ledger_accounts (id, code, account_kind, normal_side)
        VALUES (gen_random_uuid(), 'TOPUP_CLEARING', 'TOPUP_CLEARING', 'DEBIT')
        ON CONFLICT (code) DO NOTHING
        """);
    return jdbc.queryForObject(
        "SELECT id FROM ledger_accounts WHERE code = 'TOPUP_CLEARING'", UUID.class);
  }

  private UUID ledgerAccountId(UUID walletId, String accountKind) {
    return jdbc.queryForObject(
        "SELECT id FROM ledger_accounts WHERE wallet_id = ? AND account_kind = ?",
        UUID.class,
        walletId,
        accountKind);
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

  private Map<String, Object> holdRow(UUID paymentId) {
    return jdbc.queryForMap(
        "SELECT status, amount, hold_transaction_id, resolution_transaction_id "
            + "FROM wallet_holds WHERE payment_id = ?",
        paymentId);
  }

  private UUID journalId(String operationKey) {
    return jdbc.queryForObject(
        "SELECT id FROM ledger_transactions WHERE operation_key = ?", UUID.class, operationKey);
  }

  private int journalCountByKey(String operationKey) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE operation_key = ?",
        Integer.class,
        operationKey);
  }

  private String journalOperationType(UUID journalId) {
    return jdbc.queryForObject(
        "SELECT operation_type FROM ledger_transactions WHERE id = ?", String.class, journalId);
  }

  private int journalCountForPayment(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE payment_id = ?", Integer.class, paymentId);
  }

  private List<String> journalLines(UUID journalId) {
    return jdbc.queryForList(
        """
        SELECT e.entry_side || ':' || to_char(e.amount, 'FM999999999990.00') AS line
        FROM ledger_entries e
        WHERE e.transaction_id = ?
        ORDER BY e.line_number
        """,
        String.class,
        journalId);
  }

  private BigDecimal entryAmount(UUID journalId, String side, String accountKind) {
    return jdbc.queryForObject(
        """
        SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e
        JOIN ledger_accounts la ON la.id = e.ledger_account_id
        WHERE e.transaction_id = ? AND e.entry_side = ? AND la.account_kind = ?
        """,
        BigDecimal.class,
        journalId,
        side,
        accountKind);
  }

  private BigDecimal systemEntryAmount(UUID journalId, String side, String accountKind) {
    return jdbc.queryForObject(
        """
        SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e
        JOIN ledger_accounts la ON la.id = e.ledger_account_id
        WHERE e.transaction_id = ? AND e.entry_side = ? AND la.account_kind = ?
          AND la.wallet_id IS NULL
        """,
        BigDecimal.class,
        journalId,
        side,
        accountKind);
  }

  private UUID walletIdForEntry(UUID journalId, String side, String accountKind) {
    return jdbc.queryForObject(
        """
        SELECT la.wallet_id FROM ledger_entries e
        JOIN ledger_accounts la ON la.id = e.ledger_account_id
        WHERE e.transaction_id = ? AND e.entry_side = ? AND la.account_kind = ?
        """,
        UUID.class,
        journalId,
        side,
        accountKind);
  }

  private int auditCount(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events "
            + "WHERE action = ? AND subject_type = 'PAYMENT' AND subject_id = ?",
        Integer.class,
        action,
        paymentId);
  }

  private String auditActorType(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT actor_type FROM audit_events "
            + "WHERE action = ? AND subject_type = 'PAYMENT' AND subject_id = ?",
        String.class,
        action,
        paymentId);
  }

  private String auditReason(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT reason FROM audit_events "
            + "WHERE action = ? AND subject_type = 'PAYMENT' AND subject_id = ?",
        String.class,
        action,
        paymentId);
  }

  private UUID auditJournalId(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT ledger_transaction_id FROM audit_events "
            + "WHERE action = ? AND subject_type = 'PAYMENT' AND subject_id = ?",
        UUID.class,
        action,
        paymentId);
  }

  private AuditContext customerAudit(UUID accountId) {
    return new AuditContext(
        "CUSTOMER", Optional.of(accountId), Optional.of("Payment admission"), Optional.empty());
  }

  private AuditContext systemAudit() {
    return new AuditContext(
        "SYSTEM", Optional.empty(), Optional.of("Payment resolution"), Optional.empty());
  }

  private BigDecimal money(String amount) {
    return new BigDecimal(amount).setScale(2);
  }

  private record Fixture(UUID accountId, UUID walletId) {}

  private record AgentFixture(UUID accountId, UUID walletId) {}
}
