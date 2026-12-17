package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.JournalSummary;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.WalletPort;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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
 * Wallet-side ledger-by-payment contract for Support. Looks up immutable journal summaries (ID,
 * operation type and posting time) for one payment in posting order, isolated from other payments
 * and top-ups, without changing money or audit rows.
 */
@SpringBootTest
@Testcontainers
class WalletLedgerLookupPortIntegrationTest {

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
  void ledgerByPaymentReturnsEveryJournalForThePaymentInPostingOrder() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));
    CaptureResult captured =
        inTransaction(
            () ->
                capture(
                    paymentId,
                    "350.00",
                    "2.50",
                    Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
                    systemAudit()));

    List<JournalSummary> journals = walletPort().ledgerByPayment(paymentId);

    UUID holdJournalId = journalId(paymentId + ":HOLD");
    UUID captureJournalId = journalId(paymentId + ":CAPTURE");
    UUID commissionJournalId = journalId(paymentId + ":COMMISSION");

    assertAll(
        () -> assertEquals(3, journals.size()),
        () -> assertEquals(List.of("HOLD", "CAPTURE", "COMMISSION"), operationTypes(journals)),
        () -> assertEquals(holdJournalId, journals.get(0).journalId()),
        () -> assertEquals("HOLD", journals.get(0).operationType()),
        () -> assertEquals(captureJournalId, journals.get(1).journalId()),
        () -> assertEquals("CAPTURE", journals.get(1).operationType()),
        () -> assertEquals(captured.journalId().orElseThrow(), journals.get(1).journalId()),
        () -> assertEquals(commissionJournalId, journals.get(2).journalId()),
        () -> assertEquals("COMMISSION", journals.get(2).operationType()),
        () ->
            assertEquals(captured.commissionJournalId().orElseThrow(), journals.get(2).journalId()),
        () -> assertEquals(postedAt(holdJournalId), journals.get(0).postedAt()),
        () -> assertEquals(postedAt(captureJournalId), journals.get(1).postedAt()),
        () -> assertEquals(postedAt(commissionJournalId), journals.get(2).postedAt()),
        () -> assertTrue(!journals.get(0).postedAt().isAfter(journals.get(1).postedAt())),
        () -> assertTrue(!journals.get(1).postedAt().isAfter(journals.get(2).postedAt())));
  }

  @Test
  void ledgerByPaymentReturnsOnlyThatPaymentsJournalsIncludingRelease() {
    Fixture customer = fundedCustomer("500.00");
    UUID releasedPaymentId = payment(customer);
    UUID heldPaymentId = payment(customer);
    inTransaction(() -> reserve(releasedPaymentId, customer, "352.50"));
    inTransaction(() -> walletPort().release(releasedPaymentId, systemAudit()));
    ReserveResult held = inTransaction(() -> reserve(heldPaymentId, customer, "352.50"));

    List<JournalSummary> releasedJournals = walletPort().ledgerByPayment(releasedPaymentId);
    List<JournalSummary> heldJournals = walletPort().ledgerByPayment(heldPaymentId);

    assertAll(
        () -> assertEquals(List.of("HOLD", "RELEASE"), operationTypes(releasedJournals)),
        () ->
            assertEquals(
                journalId(releasedPaymentId + ":HOLD"), releasedJournals.get(0).journalId()),
        () ->
            assertEquals(
                journalId(releasedPaymentId + ":RELEASE"), releasedJournals.get(1).journalId()),
        () -> assertEquals(1, heldJournals.size()),
        () -> assertEquals("HOLD", heldJournals.get(0).operationType()),
        () -> assertEquals(held.journalId().orElseThrow(), heldJournals.get(0).journalId()),
        () ->
            assertTrue(
                releasedJournals.stream()
                    .noneMatch(
                        summary -> summary.journalId().equals(held.journalId().orElseThrow()))),
        () ->
            assertTrue(
                heldJournals.stream()
                    .noneMatch(
                        summary ->
                            summary.journalId().equals(journalId(releasedPaymentId + ":HOLD")))));
  }

  @Test
  void ledgerByPaymentReturnsEmptyForAPaymentWithNoJournalsAndRejectsNull() {
    Fixture customer = fundedCustomer("500.00");
    UUID paymentWithoutJournals = payment(customer);
    UUID unknownPaymentId = UUID.randomUUID();

    assertAll(
        () -> assertTrue(walletPort().ledgerByPayment(paymentWithoutJournals).isEmpty()),
        () -> assertTrue(walletPort().ledgerByPayment(unknownPaymentId).isEmpty()),
        () -> assertThrows(NullPointerException.class, () -> walletPort().ledgerByPayment(null)));
  }

  @Test
  void ledgerByPaymentReturnsImmutableSnapshotsWithoutChangingTheLedger() {
    Fixture customer = fundedCustomer("500.00");
    AgentFixture agent = agent();
    UUID paymentId = payment(customer);
    inTransaction(() -> reserve(paymentId, customer, "352.50"));

    List<JournalSummary> afterHold = walletPort().ledgerByPayment(paymentId);
    List<JournalSummary> repeated = walletPort().ledgerByPayment(paymentId);
    int journalsAfterHold = journalCountForPayment(paymentId);
    int auditsAfterHold = auditCountForPayment(paymentId);

    inTransaction(
        () ->
            capture(
                paymentId,
                "350.00",
                "2.50",
                Optional.of(new AgentCommission(agent.accountId(), money("1.00"))),
                systemAudit()));

    List<JournalSummary> afterCapture = walletPort().ledgerByPayment(paymentId);

    assertAll(
        () -> assertEquals(1, afterHold.size()),
        () -> assertEquals(List.of("HOLD"), operationTypes(afterHold)),
        () -> assertEquals(afterHold, repeated),
        () -> assertThrows(UnsupportedOperationException.class, afterHold::clear),
        () -> assertEquals(1, journalsAfterHold),
        () -> assertEquals(1, auditsAfterHold),
        () -> assertEquals(1, afterHold.size()),
        () -> assertEquals("HOLD", afterHold.get(0).operationType()),
        () -> assertEquals(3, afterCapture.size()),
        () -> assertEquals(List.of("HOLD", "CAPTURE", "COMMISSION"), operationTypes(afterCapture)),
        () -> assertEquals(3, journalCountForPayment(paymentId)),
        () -> assertEquals(3, auditCountForPayment(paymentId)),
        () -> assertEquals(afterCapture, walletPort().ledgerByPayment(paymentId)));
  }

  private List<String> operationTypes(List<JournalSummary> journals) {
    return journals.stream().map(JournalSummary::operationType).toList();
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
        VALUES (?, 'CUSTOMER', 'Ledger Fixture', ?, ?, 'synthetic-hash', 'VERIFIED', 'ACTIVE')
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
        VALUES (?, 'AGENT', 'Ledger Agent Fixture', ?, NULL, 'synthetic-hash',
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
        "PL-LEDGER-" + paymentId,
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

  private UUID journalId(String operationKey) {
    return jdbc.queryForObject(
        "SELECT id FROM ledger_transactions WHERE operation_key = ?", UUID.class, operationKey);
  }

  private Instant postedAt(UUID journalId) {
    return jdbc.queryForObject(
            "SELECT posted_at FROM ledger_transactions WHERE id = ?", Timestamp.class, journalId)
        .toInstant();
  }

  private int journalCountForPayment(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE payment_id = ?", Integer.class, paymentId);
  }

  private int auditCountForPayment(UUID paymentId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events " + "WHERE subject_type = 'PAYMENT' AND subject_id = ?",
        Integer.class,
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
