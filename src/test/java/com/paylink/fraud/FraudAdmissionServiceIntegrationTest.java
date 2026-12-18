package com.paylink.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

import com.paylink.fraud.domain.FraudAdmissionService;
import com.paylink.fraud.domain.FraudRuleChain.Bill;
import com.paylink.fraud.domain.FraudRuleChain.Decision;
import com.paylink.fraud.domain.FraudRuleChain.Outcome;
import com.paylink.payment.api.PaymentUsagePort;
import com.paylink.wallet.api.AuditContext;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class FraudAdmissionServiceIntegrationTest {

  private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
  private static final Duration WINDOW = Duration.ofSeconds(60);
  private static final Duration BLOCK = Duration.ofSeconds(600);

  /**
   * Fixed in the future and at 22:30 UTC so the Cairo day is the following calendar day: a DB
   * velocity block (blocked_at = CURRENT_TIMESTAMP) always has blocked_until after blocked_at.
   */
  private static final Instant NOW =
      LocalDate.now(ZoneOffset.UTC).plusDays(1).atTime(22, 30).toInstant(ZoneOffset.UTC);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Dependencies {
    @Bean
    @Primary
    Clock fraudAdmissionTestClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    @Bean
    @Primary
    RecordingPaymentUsage recordingPaymentUsage() {
      return new RecordingPaymentUsage();
    }
  }

  @Autowired private FraudAdmissionService service;
  @Autowired private RecordingPaymentUsage usage;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void setUp() {
    usage.reset();
  }

  @Test
  void allowsWithinLimitsAndSuppliesCairoDayAndWindowToUsagePort() {
    UUID customerId = createCustomer("BASIC", "ACTIVE");

    Optional<Decision> result = service.check(customerId, bill("100.00"), audit(customerId));

    LocalDate expectedCairoDay = LocalDate.ofInstant(NOW, CAIRO);
    assertAll(
        () -> assertThat(result).contains(new Decision(Outcome.ALLOWED, Optional.empty())),
        () -> assertThat(usage.callCount()).isEqualTo(1),
        () -> assertThat(usage.customerId()).isEqualTo(customerId),
        () -> assertThat(usage.cairoDay()).isEqualTo(expectedCairoDay),
        () -> assertThat(expectedCairoDay).isNotEqualTo(LocalDate.ofInstant(NOW, ZoneOffset.UTC)),
        () -> assertThat(usage.windowStart()).isEqualTo(NOW.minus(WINDOW)),
        () -> assertThat(usage.windowEnd()).isEqualTo(NOW),
        () -> assertThat(isBlocked(customerId)).isFalse());
  }

  @Test
  void rejectsDailyLimitExceededUsingUsageFromPaymentPort() {
    UUID customerId = createCustomer("BASIC", "ACTIVE");
    usage.respondWith("4800.00", 0);

    Optional<Decision> result = service.check(customerId, bill("200.01"), audit(customerId));

    assertAll(
        () -> assertThat(result).isPresent(),
        () -> assertThat(result.orElseThrow().outcome()).isEqualTo(Outcome.DAILY_LIMIT_EXCEEDED),
        () -> assertThat(result.orElseThrow().violatedLimit()).contains(new BigDecimal("5000.00")),
        () -> assertThat(result.orElseThrow().blockedUntil()).isEmpty(),
        () -> assertThat(usage.callCount()).isEqualTo(1),
        () -> assertThat(isBlocked(customerId)).isFalse());
  }

  @Test
  void blocksCustomerUntilVelocityExpiryWhenLimitIsExceeded() {
    UUID customerId = createCustomer("BASIC", "ACTIVE");
    usage.respondWith("0.00", 5);
    AuditContext audit = audit(customerId);
    Instant expectedBlockedUntil = NOW.plus(BLOCK);

    Optional<Decision> result = service.check(customerId, bill("100.00"), audit);

    Map<String, Object> row = blockColumns(customerId);
    List<Map<String, Object>> audits =
        jdbc.queryForList(
            """
            SELECT actor_type, actor_account_id, subject_type, subject_id, reason,
                   correlation_id, metadata->>'source' AS source,
                   metadata->>'reasonCode' AS reason_code,
                   metadata->>'blockedUntil' AS blocked_until
            FROM audit_events
            WHERE action = 'ACCOUNT_VELOCITY_BLOCKED' AND subject_id = ?
            """,
            customerId);
    assertAll(
        () -> assertThat(result).isPresent(),
        () -> assertThat(result.orElseThrow().outcome()).isEqualTo(Outcome.VELOCITY_LIMIT_EXCEEDED),
        () -> assertThat(result.orElseThrow().violatedLimit()).isEmpty(),
        () -> assertThat(result.orElseThrow().blockedUntil()).contains(expectedBlockedUntil),
        () -> assertThat(row.get("is_blocked")).isEqualTo(true),
        () -> assertThat(row.get("block_source")).isEqualTo("VELOCITY"),
        () -> assertThat(row.get("block_reason_code")).isEqualTo("VELOCITY_LIMIT"),
        () -> assertThat(row.get("block_reason")).isEqualTo(audit.reason().orElseThrow()),
        () -> assertThat(row.get("blocked_by_account_id")).isNull(),
        () ->
            assertThat(((Timestamp) row.get("blocked_until")).toInstant())
                .isEqualTo(expectedBlockedUntil));
    assertThat(audits).hasSize(1);
    Map<String, Object> blockedAudit = audits.getFirst();
    assertAll(
        () -> assertThat(blockedAudit.get("actor_type")).isEqualTo("CUSTOMER"),
        () -> assertThat(blockedAudit.get("actor_account_id")).isEqualTo(customerId),
        () -> assertThat(blockedAudit.get("subject_type")).isEqualTo("ACCOUNT"),
        () -> assertThat(blockedAudit.get("subject_id")).isEqualTo(customerId),
        () -> assertThat(blockedAudit.get("reason")).isEqualTo(audit.reason().orElseThrow()),
        () -> assertThat(blockedAudit.get("correlation_id")).isEqualTo("fraud-admission-test"),
        () -> assertThat(blockedAudit.get("source")).isEqualTo("VELOCITY"),
        () -> assertThat(blockedAudit.get("reason_code")).isEqualTo("VELOCITY_LIMIT"),
        () ->
            assertThat(blockedAudit.get("blocked_until"))
                .isEqualTo(expectedBlockedUntil.toString()));
  }

  @Test
  void rejectsManuallyBlockedCustomerWithoutConsultingUsageOrChangingTheBlock() {
    UUID customerId = createCustomer("BASIC", "ACTIVE");
    UUID adminId = createAccount("ADMIN", "VERIFIED", "ACTIVE");
    jdbc.update(
        """
        UPDATE accounts
        SET is_blocked = TRUE,
            block_source = 'MANUAL',
            block_reason_code = 'MANUAL_REVIEW',
            block_reason = 'Synthetic manual review',
            blocked_by_account_id = ?,
            blocked_at = CURRENT_TIMESTAMP - INTERVAL '1 minute'
        WHERE id = ?
        """,
        adminId,
        customerId);
    Map<String, Object> before = blockColumns(customerId);

    Optional<Decision> result = service.check(customerId, bill("100.00"), audit(customerId));

    assertAll(
        () ->
            assertThat(result).contains(new Decision(Outcome.ACCOUNT_RESTRICTED, Optional.empty())),
        () -> assertThat(usage.callCount()).isZero(),
        () -> assertThat(blockColumns(customerId)).isEqualTo(before));
  }

  @Test
  void rejectsDisabledCustomerWithoutConsultingUsage() {
    UUID customerId = createCustomer("BASIC", "DISABLED");

    Optional<Decision> result = service.check(customerId, bill("100.00"), audit(customerId));

    assertAll(
        () ->
            assertThat(result).contains(new Decision(Outcome.ACCOUNT_RESTRICTED, Optional.empty())),
        () -> assertThat(usage.callCount()).isZero(),
        () -> assertThat(isBlocked(customerId)).isFalse());
  }

  @Test
  void unknownCustomerReturnsEmptyWithoutConsultingUsage() {
    UUID unknown = UUID.randomUUID();

    Optional<Decision> result = service.check(unknown, bill("100.00"), audit(unknown));

    assertAll(() -> assertThat(result).isEmpty(), () -> assertThat(usage.callCount()).isZero());
  }

  @Test
  @Transactional
  void missingPolicyForVerificationLevelFailsFast() {
    UUID customerId = createCustomer("VERIFIED", "ACTIVE");
    jdbc.update("DELETE FROM limit_policies WHERE verification_level = 'VERIFIED'");

    assertThatThrownBy(() -> service.check(customerId, bill("100.00"), audit(customerId)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("No payment limit policy for VERIFIED");
    assertThat(usage.callCount()).isZero();
  }

  private UUID createCustomer(String verificationLevel, String status) {
    return createAccount("CUSTOMER", verificationLevel, status);
  }

  private UUID createAccount(String role, String verificationLevel, String status) {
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
        ) VALUES (?, ?, 'Fraud Admission Fixture', ?, ?, 'synthetic-hash', ?, ?)
        """,
        accountId,
        role,
        email,
        phone,
        verificationLevel,
        status);
    return accountId;
  }

  private static Bill bill(String principal) {
    return new Bill(new BigDecimal(principal), new BigDecimal("1.00"), new BigDecimal("20000.00"));
  }

  private static AuditContext audit(UUID customerId) {
    return new AuditContext(
        "CUSTOMER",
        Optional.of(customerId),
        Optional.of("Velocity limit exceeded"),
        Optional.of("fraud-admission-test"));
  }

  private boolean isBlocked(UUID accountId) {
    Boolean blocked =
        jdbc.queryForObject(
            "SELECT is_blocked FROM accounts WHERE id = ?", Boolean.class, accountId);
    return Boolean.TRUE.equals(blocked);
  }

  private Map<String, Object> blockColumns(UUID accountId) {
    return jdbc.queryForMap(
        """
        SELECT is_blocked, block_source, block_reason_code, block_reason,
               blocked_by_account_id, blocked_until
        FROM accounts WHERE id = ?
        """,
        accountId);
  }

  static final class RecordingPaymentUsage implements PaymentUsagePort {
    private final AtomicInteger calls = new AtomicInteger();
    private volatile UUID customerId;
    private volatile LocalDate cairoDay;
    private volatile Instant windowStart;
    private volatile Instant windowEnd;
    private volatile UsageSnapshot response = new UsageSnapshot(new BigDecimal("0.00"), 0);

    @Override
    public UsageSnapshot usageFor(
        UUID customerId, LocalDate cairoDay, Instant windowStart, Instant windowEnd) {
      calls.incrementAndGet();
      this.customerId = customerId;
      this.cairoDay = cairoDay;
      this.windowStart = windowStart;
      this.windowEnd = windowEnd;
      return response;
    }

    void reset() {
      calls.set(0);
      customerId = null;
      cairoDay = null;
      windowStart = null;
      windowEnd = null;
      response = new UsageSnapshot(new BigDecimal("0.00"), 0);
    }

    void respondWith(String usedBillPrincipal, int recentDistinctAttempts) {
      response = new UsageSnapshot(new BigDecimal(usedBillPrincipal), recentDistinctAttempts);
    }

    int callCount() {
      return calls.get();
    }

    UUID customerId() {
      return customerId;
    }

    LocalDate cairoDay() {
      return cairoDay;
    }

    Instant windowStart() {
      return windowStart;
    }

    Instant windowEnd() {
      return windowEnd;
    }
  }
}
