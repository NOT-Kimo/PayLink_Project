package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AccountContact;
import com.paylink.wallet.api.AuditContext;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class AccountAccessPortIntegrationTest {

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private ObjectProvider<AccountAccessPort> accountAccessPorts;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PlatformTransactionManager transactionManager;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Test
  void findByIdReturnsAccountWalletAndEffectiveRestriction() {
    Fixture customer = createAccount("CUSTOMER", "VERIFIED", "ACTIVE");
    UUID walletId = createWallet(customer.accountId());
    Instant blockedUntil = blockExpiry();
    setVelocityBlock(customer.accountId(), blockedUntil);

    AccountAccess access = accountAccess().findById(customer.accountId()).orElseThrow();

    assertAll(
        () -> assertEquals(customer.accountId(), access.accountId()),
        () -> assertEquals(Optional.of(walletId), access.walletId()),
        () -> assertEquals("CUSTOMER", access.role()),
        () -> assertEquals("VERIFIED", access.verificationLevel()),
        () -> assertEquals("ACTIVE", access.status()),
        () -> assertTrue(access.restriction().isPresent()),
        () -> assertEquals("VELOCITY", access.restriction().orElseThrow().source()),
        () -> assertEquals("VELOCITY_LIMIT", access.restriction().orElseThrow().reasonCode()),
        () ->
            assertEquals(
                Optional.of(blockedUntil), access.restriction().orElseThrow().expiresAt()));
  }

  @Test
  void findContactReturnsEmailAndPhoneWithoutCredentials() {
    Fixture customer = createAccount("CUSTOMER", "BASIC", "ACTIVE");

    AccountContact contact = accountAccess().findContact(customer.accountId()).orElseThrow();

    assertAll(
        () -> assertEquals(customer.accountId(), contact.accountId()),
        () -> assertEquals(customer.email(), contact.email()),
        () -> assertEquals(Optional.of(customer.phone()), contact.phone()),
        () -> assertEquals(Optional.empty(), contact.pushToken()));
  }

  @Test
  void lockCustomerHoldsTheDatabaseLockUntilTheCallerTransactionCompletes() throws Exception {
    Fixture customer = createAccount("CUSTOMER", "BASIC", "ACTIVE");
    CountDownLatch lockAcquired = new CountDownLatch(1);
    CountDownLatch releaseLock = new CountDownLatch(1);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<?> lockHolder = null;

    try {
      lockHolder =
          executor.submit(
              () ->
                  new TransactionTemplate(transactionManager)
                      .execute(
                          transaction -> {
                            assertTrue(
                                accountAccess().lockCustomer(customer.accountId()).isPresent());
                            lockAcquired.countDown();
                            await(releaseLock);
                            return null;
                          }));

      assertTrue(lockAcquired.await(5, TimeUnit.SECONDS), "Customer lock was not acquired");
      UncategorizedSQLException lockFailure =
          assertThrows(
              UncategorizedSQLException.class,
              () ->
                  new TransactionTemplate(transactionManager)
                      .executeWithoutResult(
                          transaction ->
                              jdbc.queryForObject(
                                  "SELECT id FROM accounts WHERE id = ? FOR UPDATE NOWAIT",
                                  UUID.class,
                                  customer.accountId())));
      assertEquals("55P03", lockFailure.getSQLException().getSQLState());
    } finally {
      releaseLock.countDown();
      if (lockHolder != null) {
        lockHolder.get(5, TimeUnit.SECONDS);
      }
      executor.shutdownNow();
    }

    assertDoesNotThrow(
        () ->
            new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                    transaction ->
                        jdbc.queryForObject(
                            "SELECT id FROM accounts WHERE id = ? FOR UPDATE NOWAIT",
                            UUID.class,
                            customer.accountId())));
  }

  @Test
  void applyVelocityBlockCreatesAnEffectiveVelocityRestriction() {
    Fixture customer = createAccount("CUSTOMER", "BASIC", "ACTIVE");
    Instant blockedUntil = blockExpiry();

    accountAccess().applyVelocityBlock(customer.accountId(), blockedUntil, systemAuditContext());

    AccountAccess access = accountAccess().findById(customer.accountId()).orElseThrow();
    assertAll(
        () -> assertTrue(access.restriction().isPresent()),
        () -> assertEquals("VELOCITY", access.restriction().orElseThrow().source()),
        () -> assertEquals("VELOCITY_LIMIT", access.restriction().orElseThrow().reasonCode()),
        () ->
            assertEquals(
                Optional.of(blockedUntil), access.restriction().orElseThrow().expiresAt()));
    Map<String, Object> audit =
        jdbc.queryForMap(
            """
            SELECT actor_type, actor_account_id, subject_type, reason, correlation_id,
                   metadata::text AS metadata
            FROM audit_events
            WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?
            """,
            customer.accountId());
    assertAll(
        () -> assertEquals("SYSTEM", audit.get("actor_type")),
        () -> assertEquals(null, audit.get("actor_account_id")),
        () -> assertEquals("ACCOUNT", audit.get("subject_type")),
        () -> assertEquals("Velocity limit", audit.get("reason")),
        () -> assertEquals(null, audit.get("correlation_id")),
        () -> assertTrue(((String) audit.get("metadata")).contains("\"source\": \"VELOCITY\"")));
  }

  @Test
  void applyVelocityBlockAppendsAnAuditRowOnlyWhenTheBlockIsApplied() {
    Fixture customer = createAccount("CUSTOMER", "BASIC", "ACTIVE");
    Instant blockedUntil = blockExpiry();
    AuditContext audit =
        new AuditContext(
            "CUSTOMER",
            Optional.of(customer.accountId()),
            Optional.of("Velocity block applied"),
            Optional.of("velocity-audit-1"));

    accountAccess().applyVelocityBlock(customer.accountId(), blockedUntil, audit);

    List<Map<String, Object>> rows =
        jdbc.queryForList(
            """
            SELECT actor_type, actor_account_id, action, subject_type, subject_id, reason,
                   correlation_id, metadata->>'source' AS source,
                   metadata->>'reasonCode' AS reason_code,
                   metadata->>'blockedUntil' AS blocked_until
            FROM audit_events
            WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?
            """,
            customer.accountId());
    assertEquals(1, rows.size());
    Map<String, Object> row = rows.getFirst();

    Fixture manual = createAccount("CUSTOMER", "BASIC", "ACTIVE");
    Fixture support = createAccount("SUPPORT", "BASIC", "ACTIVE");
    setManualBlock(manual.accountId(), support.accountId());
    accountAccess().applyVelocityBlock(manual.accountId(), blockedUntil, audit);
    Fixture disabled = createAccount("CUSTOMER", "BASIC", "DISABLED");
    accountAccess().applyVelocityBlock(disabled.accountId(), blockedUntil, audit);

    assertAll(
        () -> assertEquals("CUSTOMER", row.get("actor_type")),
        () -> assertEquals(customer.accountId(), row.get("actor_account_id")),
        () -> assertEquals("ACCOUNT_VELOCITY_BLOCKED", row.get("action")),
        () -> assertEquals("ACCOUNT", row.get("subject_type")),
        () -> assertEquals("Velocity block applied", row.get("reason")),
        () -> assertEquals("velocity-audit-1", row.get("correlation_id")),
        () -> assertEquals("VELOCITY", row.get("source")),
        () -> assertEquals("VELOCITY_LIMIT", row.get("reason_code")),
        () -> assertEquals(blockedUntil.toString(), row.get("blocked_until")),
        () -> assertEquals(0, velocityAuditCount(manual.accountId())),
        () -> assertEquals(0, velocityAuditCount(disabled.accountId())));
  }

  @Test
  void applyVelocityBlockPreservesAnExistingManualBlock() {
    Fixture customer = createAccount("CUSTOMER", "BASIC", "ACTIVE");
    Fixture support = createAccount("SUPPORT", "BASIC", "ACTIVE");
    setManualBlock(customer.accountId(), support.accountId());
    Map<String, Object> before = restrictionColumns(customer.accountId());

    accountAccess().applyVelocityBlock(customer.accountId(), blockExpiry(), systemAuditContext());

    assertEquals(before, restrictionColumns(customer.accountId()));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM audit_events WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?",
            Integer.class,
            customer.accountId()));
  }

  @Test
  void applyVelocityBlockDoesNotChangeDisabledAccountStatus() {
    Fixture disabledCustomer = createAccount("CUSTOMER", "BASIC", "DISABLED");

    accountAccess()
        .applyVelocityBlock(disabledCustomer.accountId(), blockExpiry(), systemAuditContext());

    assertEquals(
        "DISABLED",
        jdbc.queryForObject(
            "SELECT status FROM accounts WHERE id = ?",
            String.class,
            disabledCustomer.accountId()));
    assertFalse(
        jdbc.queryForObject(
            "SELECT is_blocked FROM accounts WHERE id = ?",
            Boolean.class,
            disabledCustomer.accountId()));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM audit_events WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?",
            Integer.class,
            disabledCustomer.accountId()));
  }

  @Test
  void applyVelocityBlockRejectsNonCustomerAccount() {
    Fixture agent = createAccount("AGENT", "BASIC", "ACTIVE");

    AccountAccessPort port = accountAccess();
    assertThrows(
        IllegalStateException.class,
        () -> port.applyVelocityBlock(agent.accountId(), blockExpiry(), systemAuditContext()));
    assertFalse(
        jdbc.queryForObject(
            "SELECT is_blocked FROM accounts WHERE id = ?", Boolean.class, agent.accountId()));
    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM audit_events WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?",
            Integer.class,
            agent.accountId()));
  }

  @Test
  void findByIdRechecksVelocityRestrictionExpiryWithoutClearingStoredBlock() {
    Fixture customer = createAccount("CUSTOMER", "BASIC", "ACTIVE");
    setVelocityBlock(customer.accountId(), blockExpiry());
    AccountAccess beforeExpiry = accountAccess().findById(customer.accountId()).orElseThrow();
    assertTrue(beforeExpiry.restriction().isPresent());

    jdbc.update(
        """
        UPDATE accounts
        SET blocked_at = CURRENT_TIMESTAMP - INTERVAL '2 minutes',
            blocked_until = CURRENT_TIMESTAMP - INTERVAL '1 minute'
        WHERE id = ?
        """,
        customer.accountId());

    AccountAccess afterExpiry = accountAccess().findById(customer.accountId()).orElseThrow();
    assertAll(
        () -> assertTrue(afterExpiry.restriction().isEmpty()),
        () ->
            assertTrue(
                jdbc.queryForObject(
                    "SELECT is_blocked FROM accounts WHERE id = ?",
                    Boolean.class,
                    customer.accountId())));
  }

  private AccountAccessPort accountAccess() {
    return accountAccessPorts.getObject();
  }

  private Fixture createAccount(String role, String verificationLevel, String status) {
    UUID accountId = UUID.randomUUID();
    String email = accountId + "@example.test";
    String phone =
        "CUSTOMER".equals(role)
            ? "010" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000)
            : null;
    jdbc.update(
        """
        INSERT INTO accounts (
            id, account_type, display_name, email, phone, password_hash,
            verification_level, status
        ) VALUES (?, ?, 'Account Access Fixture', ?, ?, 'synthetic-hash', ?, ?)
        """,
        accountId,
        role,
        email,
        phone,
        verificationLevel,
        status);
    return new Fixture(accountId, email, phone);
  }

  private UUID createWallet(UUID accountId) {
    UUID walletId = UUID.randomUUID();
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
    return walletId;
  }

  private void setVelocityBlock(UUID accountId, Instant blockedUntil) {
    jdbc.update(
        """
        UPDATE accounts
        SET is_blocked = TRUE,
            block_source = 'VELOCITY',
            block_reason_code = 'VELOCITY_LIMIT',
            block_reason = 'Synthetic velocity fixture',
            blocked_at = CURRENT_TIMESTAMP,
            blocked_until = ?
        WHERE id = ?
        """,
        Timestamp.from(blockedUntil),
        accountId);
  }

  private void setManualBlock(UUID accountId, UUID supportAccountId) {
    jdbc.update(
        """
        UPDATE accounts
        SET is_blocked = TRUE,
            block_source = 'MANUAL',
            block_reason_code = 'MANUAL_REVIEW',
            block_reason = 'Synthetic manual review',
            blocked_by_account_id = ?,
            blocked_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        supportAccountId,
        accountId);
  }

  private Map<String, Object> restrictionColumns(UUID accountId) {
    return jdbc.queryForMap(
        """
        SELECT is_blocked, block_source, block_reason_code, block_reason,
               blocked_by_account_id, blocked_at, blocked_until
        FROM accounts WHERE id = ?
        """,
        accountId);
  }

  private Instant blockExpiry() {
    return Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
  }

  private int velocityAuditCount(UUID accountId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM audit_events
        WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?
        """,
        Integer.class,
        accountId);
  }

  private AuditContext systemAuditContext() {
    return new AuditContext(
        "SYSTEM", Optional.empty(), Optional.of("Velocity limit"), Optional.empty());
  }

  private void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting to release customer lock");
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Interrupted while waiting to release customer lock", exception);
    }
  }

  private record Fixture(UUID accountId, String email, String phone) {}
}
