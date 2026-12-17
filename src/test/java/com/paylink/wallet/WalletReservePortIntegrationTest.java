package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.WalletPort;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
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
 * Wallet-side reserve contract for Payments (K4 slice 1). Covers the real hold row, the balanced
 * hold journal, the {@code HOLD_RESERVED} audit event, identical replay, conflicting amounts,
 * insufficient funds, joining and rolling back with the caller's transaction, and two concurrent
 * payments competing for one wallet.
 */
@SpringBootTest
@Testcontainers
class WalletReservePortIntegrationTest {

  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");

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
  void reserveMovesAvailableToHeldWithOneBalancedJournalAndAudit() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentId = payment(customer);

    ReserveResult result = inTransaction(() -> reserve(paymentId, customer, "352.50"));

    UUID journalId = journalId(paymentId + ":HOLD");
    Map<String, Object> hold = holdRow(paymentId);
    assertAll(
        () -> assertEquals(ReserveResult.Status.HELD, result.status()),
        () -> assertEquals(Optional.of(hold.get("id")), result.holdId()),
        () -> assertEquals(Optional.of(journalId), result.journalId()),
        () -> assertEquals(customer.walletId(), hold.get("wallet_id")),
        () -> assertEquals(money("352.50"), hold.get("amount")),
        () -> assertEquals("HELD", hold.get("status")),
        () -> assertEquals(journalId, hold.get("hold_transaction_id")),
        () -> assertEquals("HOLD", journalOperationType(journalId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")),
        () -> assertEquals(List.of("DEBIT:352.50", "CREDIT:352.50"), journalLines(journalId)),
        () -> assertEquals(money("352.50"), debitLineAmount(journalId, "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), creditLineAmount(journalId, "WALLET_HELD")),
        () -> assertEquals(1, auditCount("HOLD_RESERVED", paymentId)),
        () -> assertEquals("CUSTOMER", auditActorType("HOLD_RESERVED", paymentId)),
        () ->
            assertEquals(
                Optional.of(customer.accountId()), auditActorId("HOLD_RESERVED", paymentId)),
        () -> assertEquals(Optional.of(journalId), auditJournalId("HOLD_RESERVED", paymentId)),
        () -> assertTrue(auditMetadata("HOLD_RESERVED", paymentId).contains("352.50")));
  }

  @Test
  void reserveReplaysAnIdenticalRequestWithoutMovingMoneyTwice() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentId = payment(customer);

    ReserveResult first = inTransaction(() -> reserve(paymentId, customer, "352.50"));
    ReserveResult replay = inTransaction(() -> reserve(paymentId, customer, "352.50"));

    assertAll(
        () -> assertEquals(ReserveResult.Status.HELD, first.status()),
        () -> assertEquals(first, replay),
        () -> assertEquals(1, holdCount(paymentId)),
        () -> assertEquals(1, journalCountForPayment(paymentId)),
        () -> assertEquals(1, auditCount("HOLD_RESERVED", paymentId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void reserveConflictsOnADifferentAmountForTheSamePaymentAndPostsNothing() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    ReserveResult conflict = inTransaction(() -> reserve(paymentId, customer, "100.00"));

    assertAll(
        () -> assertEquals(ReserveResult.Status.CONFLICT, conflict.status()),
        () -> assertTrue(conflict.holdId().isEmpty()),
        () -> assertTrue(conflict.journalId().isEmpty()),
        () -> assertEquals(1, holdCount(paymentId)),
        () -> assertEquals(1, journalCountForPayment(paymentId)),
        () -> assertEquals(1, auditCount("HOLD_RESERVED", paymentId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void reserveWithoutEnoughMoneyPostsNothing() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentId = payment(customer);

    ReserveResult result = inTransaction(() -> reserve(paymentId, customer, "500.01"));

    assertAll(
        () -> assertEquals(ReserveResult.Status.INSUFFICIENT_FUNDS, result.status()),
        () -> assertEquals(0, holdCount(paymentId)),
        () -> assertEquals(0, journalCountForPayment(paymentId)),
        () -> assertEquals(0, auditCount("HOLD_RESERVED", paymentId)),
        () -> assertEquals(money("500.00"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () ->
            assertEquals(BigDecimal.ZERO.setScale(2), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void reserveRequiresTheCallersTransaction() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentId = payment(customer);

    assertThrows(IllegalStateException.class, () -> reserve(paymentId, customer, "352.50"));

    assertAll(
        () -> assertEquals(0, holdCount(paymentId)),
        () -> assertEquals(0, journalCountForPayment(paymentId)),
        () -> assertEquals(money("500.00"), balance(customer.walletId(), "WALLET_AVAILABLE")));
  }

  @Test
  void failedCallerTransactionRollsBackTheHoldJournalAndAudit() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentId = payment(customer);

    assertThrows(
        IllegalStateException.class,
        () ->
            new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                    status -> {
                      assertEquals(
                          ReserveResult.Status.HELD,
                          reserve(paymentId, customer, "352.50").status());
                      throw new IllegalStateException("Payment admission failed after the hold");
                    }));

    assertAll(
        () -> assertEquals(0, holdCount(paymentId)),
        () -> assertEquals(0, journalCountForPayment(paymentId)),
        () -> assertEquals(0, auditCount("HOLD_RESERVED", paymentId)),
        () -> assertEquals(money("500.00"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () ->
            assertEquals(BigDecimal.ZERO.setScale(2), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void concurrentReservesAdmitExactlyOnePayment() throws Exception {
    Fixture customer = fundedCustomer("500.00");
    UUID firstPaymentId = payment(customer);
    UUID secondPaymentId = payment(customer);
    CyclicBarrier start = new CyclicBarrier(2);
    ExecutorService executor = Executors.newFixedThreadPool(2);

    Set<ReserveResult.Status> statuses;
    try {
      Future<ReserveResult> first =
          executor.submit(concurrentReserve(start, firstPaymentId, customer, "352.50"));
      Future<ReserveResult> second =
          executor.submit(concurrentReserve(start, secondPaymentId, customer, "352.50"));
      statuses =
          Set.of(
              first.get(30, TimeUnit.SECONDS).status(), second.get(30, TimeUnit.SECONDS).status());
    } finally {
      executor.shutdownNow();
    }

    assertAll(
        () ->
            assertEquals(
                Set.of(ReserveResult.Status.HELD, ReserveResult.Status.INSUFFICIENT_FUNDS),
                statuses),
        () -> assertEquals(1, holdCount(firstPaymentId) + holdCount(secondPaymentId)),
        () ->
            assertEquals(
                1,
                journalCountForPayment(firstPaymentId) + journalCountForPayment(secondPaymentId)),
        () -> assertEquals(money("147.50"), balance(customer.walletId(), "WALLET_AVAILABLE")),
        () -> assertEquals(money("352.50"), balance(customer.walletId(), "WALLET_HELD")));
  }

  @Test
  void reserveRejectsInvalidAmountsAndUnknownWalletsWithoutPosting() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentId = payment(customer);
    UUID unknownWalletId = UUID.randomUUID();

    assertAll(
        () ->
            assertThrows(
                IllegalArgumentException.class,
                () -> inTransaction(() -> reserve(paymentId, customer, "0.00"))),
        () ->
            assertThrows(
                IllegalArgumentException.class,
                () -> inTransaction(() -> reserve(paymentId, customer, "-1.00"))),
        () ->
            assertThrows(
                IllegalArgumentException.class,
                () ->
                    inTransaction(
                        () ->
                            walletPort()
                                .reserve(
                                    paymentId,
                                    customer.walletId(),
                                    new BigDecimal("352.501"),
                                    customerAudit(customer.accountId())))),
        () ->
            assertThrows(
                IllegalArgumentException.class,
                () ->
                    inTransaction(
                        () ->
                            walletPort()
                                .reserve(
                                    paymentId,
                                    unknownWalletId,
                                    money("10.00"),
                                    customerAudit(customer.accountId())))),
        () -> assertEquals(0, holdCount(paymentId)),
        () -> assertEquals(money("500.00"), balance(customer.walletId(), "WALLET_AVAILABLE")));
  }

  private Callable<ReserveResult> concurrentReserve(
      CyclicBarrier start, UUID paymentId, Fixture customer, String total) {
    return () -> {
      start.await(10, TimeUnit.SECONDS);
      return inTransaction(() -> reserve(paymentId, customer, total));
    };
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

  private UUID payment(Fixture customer) {
    UUID paymentId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id,
            funding_wallet_id, service_id, input_values,
            bill_amount, fee_amount, total_amount, status)
        VALUES (?, ?, ?, ?, ?, ?, '{"meter_number":"1000000001"}'::jsonb,
                350.00, 2.50, 352.50, 'Initiated')
        """,
        paymentId,
        "PL-RESERVE-" + paymentId,
        customer.accountId(),
        customer.accountId(),
        customer.walletId(),
        ELECTRICITY_SERVICE_ID);
    return paymentId;
  }

  private Fixture fundedCustomer(String funding) {
    UUID accountId = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO accounts (
            id, account_type, display_name, email, phone, password_hash,
            verification_level, status)
        VALUES (?, 'CUSTOMER', 'Reserve Fixture', ?, ?, 'synthetic-hash', 'VERIFIED', 'ACTIVE')
        """,
        accountId,
        accountId + "@example.test",
        "010" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000));
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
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
    fund(walletId, funding);
    return new Fixture(accountId, walletId);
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
        "SELECT id, wallet_id, amount, status, hold_transaction_id, resolution_transaction_id "
            + "FROM wallet_holds WHERE payment_id = ?",
        paymentId);
  }

  private int holdCount(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM wallet_holds WHERE payment_id = ?", Integer.class, paymentId);
  }

  private UUID journalId(String operationKey) {
    return jdbc.queryForObject(
        "SELECT id FROM ledger_transactions WHERE operation_key = ?", UUID.class, operationKey);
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

  private BigDecimal debitLineAmount(UUID journalId, String accountKind) {
    return jdbc.queryForObject(
        """
        SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e
        JOIN ledger_accounts la ON la.id = e.ledger_account_id
        WHERE e.transaction_id = ? AND e.entry_side = 'DEBIT' AND la.account_kind = ?
        """,
        BigDecimal.class,
        journalId,
        accountKind);
  }

  private BigDecimal creditLineAmount(UUID journalId, String accountKind) {
    return jdbc.queryForObject(
        """
        SELECT COALESCE(SUM(e.amount), 0) FROM ledger_entries e
        JOIN ledger_accounts la ON la.id = e.ledger_account_id
        WHERE e.transaction_id = ? AND e.entry_side = 'CREDIT' AND la.account_kind = ?
        """,
        BigDecimal.class,
        journalId,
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

  private Optional<UUID> auditActorId(String action, UUID paymentId) {
    return Optional.ofNullable(
        jdbc.queryForObject(
            "SELECT actor_account_id FROM audit_events "
                + "WHERE action = ? AND subject_type = 'PAYMENT' AND subject_id = ?",
            UUID.class,
            action,
            paymentId));
  }

  private Optional<UUID> auditJournalId(String action, UUID paymentId) {
    return Optional.ofNullable(
        jdbc.queryForObject(
            "SELECT ledger_transaction_id FROM audit_events "
                + "WHERE action = ? AND subject_type = 'PAYMENT' AND subject_id = ?",
            UUID.class,
            action,
            paymentId));
  }

  private String auditMetadata(String action, UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT metadata::text FROM audit_events "
            + "WHERE action = ? AND subject_type = 'PAYMENT' AND subject_id = ?",
        String.class,
        action,
        paymentId);
  }

  private AuditContext customerAudit(UUID accountId) {
    return new AuditContext(
        "CUSTOMER", Optional.of(accountId), Optional.of("Payment admission"), Optional.empty());
  }

  private BigDecimal money(String amount) {
    return new BigDecimal(amount).setScale(2);
  }

  private record Fixture(UUID accountId, UUID walletId) {}
}
