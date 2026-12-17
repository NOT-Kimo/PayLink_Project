package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import com.paylink.payment.api.PaymentUsagePort;
import com.paylink.payment.api.PaymentUsagePort.UsageSnapshot;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class PaymentUsagePortIntegrationTest {

  private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");
  private static final LocalDate CAIRO_DAY = LocalDate.of(2026, 12, 11);
  private static final Instant DAY_START = CAIRO_DAY.atStartOfDay(CAIRO).toInstant();
  private static final Instant NEXT_DAY_START =
      CAIRO_DAY.plusDays(1).atStartOfDay(CAIRO).toInstant();
  private static final Instant WINDOW_START = Instant.parse("2026-12-11T10:00:00Z");
  private static final Instant WINDOW_END = Instant.parse("2026-12-11T10:01:00Z");
  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private ObjectProvider<PaymentUsagePort> usagePorts;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void reportsZeroUsageWhenCustomerHasNoPayments() {
    Fixture customer = createCustomer();

    UsageSnapshot usage =
        port().usageFor(customer.accountId(), CAIRO_DAY, WINDOW_START, WINDOW_END);

    assertAll(
        () -> assertThat(usage.usedBillPrincipal()).isEqualByComparingTo("0.00"),
        () -> assertThat(usage.usedBillPrincipal().scale()).isEqualTo(2),
        () -> assertThat(usage.recentDistinctAttempts()).isZero());
  }

  @Test
  void sumsDailyPrincipalForActiveHoldsAndCompletedPaymentsOnly() {
    Fixture customer = createCustomer();
    Instant createdAt = DAY_START.plusSeconds(3600);
    seedPayment(customer, "100.00", "2.00", "FundsHeld", createdAt);
    seedPayment(customer, "200.00", "2.00", "SentToBiller", createdAt);
    seedPayment(customer, "300.00", "2.00", "Unknown", createdAt);
    seedPayment(customer, "400.00", "2.00", "Completed", createdAt);
    seedPayment(customer, "50.00", "2.00", "Initiated", createdAt);
    seedPayment(customer, "60.00", "2.00", "Failed", createdAt);
    seedPayment(customer, "70.00", "2.00", "Rejected", createdAt);
    seedPayment(customer, "80.00", "2.00", "Refunded", createdAt);

    UsageSnapshot usage =
        port().usageFor(customer.accountId(), CAIRO_DAY, WINDOW_START, WINDOW_END);

    assertAll(
        () -> assertThat(usage.usedBillPrincipal()).isEqualByComparingTo("1000.00"),
        () -> assertThat(usage.usedBillPrincipal().scale()).isEqualTo(2),
        () -> assertThat(usage.recentDistinctAttempts()).isZero());
  }

  @Test
  void assignsDailyPrincipalToTheOriginalCairoCreationDay() {
    Fixture customer = createCustomer();
    seedPayment(customer, "111.00", "0.00", "Completed", Instant.parse("2026-12-10T22:30:00Z"));
    seedPayment(customer, "10.00", "0.00", "Completed", DAY_START);
    seedPayment(customer, "30.00", "0.00", "Completed", DAY_START.minusSeconds(1));
    seedPayment(customer, "20.00", "0.00", "Completed", NEXT_DAY_START);

    PaymentUsagePort port = port();
    UsageSnapshot cairoDay =
        port.usageFor(customer.accountId(), CAIRO_DAY, WINDOW_START, WINDOW_END);
    UsageSnapshot previousDay =
        port.usageFor(customer.accountId(), CAIRO_DAY.minusDays(1), WINDOW_START, WINDOW_END);
    UsageSnapshot nextDay =
        port.usageFor(customer.accountId(), CAIRO_DAY.plusDays(1), WINDOW_START, WINDOW_END);

    assertAll(
        () -> assertThat(cairoDay.usedBillPrincipal()).isEqualByComparingTo("121.00"),
        () -> assertThat(previousDay.usedBillPrincipal()).isEqualByComparingTo("30.00"),
        () -> assertThat(nextDay.usedBillPrincipal()).isEqualByComparingTo("20.00"));
  }

  @Test
  void includesAttemptsAtWindowBoundariesForAnyStatus() {
    Fixture customer = createCustomer();
    seedPayment(customer, "10.00", "0.00", "Rejected", WINDOW_START);
    seedPayment(customer, "10.00", "0.00", "Rejected", WINDOW_START.plusSeconds(30));
    seedPayment(customer, "10.00", "0.00", "Rejected", WINDOW_END);
    seedPayment(customer, "10.00", "0.00", "Rejected", WINDOW_START.minusSeconds(1));
    seedPayment(customer, "10.00", "0.00", "Rejected", WINDOW_END.plusSeconds(1));

    UsageSnapshot usage =
        port().usageFor(customer.accountId(), CAIRO_DAY, WINDOW_START, WINDOW_END);

    assertAll(
        () -> assertThat(usage.recentDistinctAttempts()).isEqualTo(3),
        () -> assertThat(usage.usedBillPrincipal()).isEqualByComparingTo("0.00"));
  }

  @Test
  void countsAttemptsForThatCustomerAcrossStatusesAndIgnoresOtherCustomers() {
    Fixture customer = createCustomer();
    Fixture otherCustomer = createCustomer();
    Instant insideWindow = WINDOW_START.plusSeconds(10);
    seedPayment(customer, "100.00", "0.00", "FundsHeld", insideWindow);
    seedPayment(customer, "50.00", "0.00", "Rejected", insideWindow);
    seedPayment(customer, "25.00", "0.00", "Initiated", insideWindow);
    seedPayment(customer, "75.00", "0.00", "Refunded", insideWindow);
    seedPayment(otherCustomer, "40.00", "0.00", "Completed", insideWindow);
    seedPayment(otherCustomer, "40.00", "0.00", "Rejected", insideWindow);

    PaymentUsagePort port = port();
    UsageSnapshot usage = port.usageFor(customer.accountId(), CAIRO_DAY, WINDOW_START, WINDOW_END);
    UsageSnapshot otherUsage =
        port.usageFor(otherCustomer.accountId(), CAIRO_DAY, WINDOW_START, WINDOW_END);

    assertAll(
        () -> assertThat(usage.recentDistinctAttempts()).isEqualTo(4),
        () -> assertThat(usage.usedBillPrincipal()).isEqualByComparingTo("100.00"),
        () -> assertThat(otherUsage.recentDistinctAttempts()).isEqualTo(2),
        () -> assertThat(otherUsage.usedBillPrincipal()).isEqualByComparingTo("40.00"));
  }

  private PaymentUsagePort port() {
    PaymentUsagePort available = usagePorts.getIfAvailable();
    assertThat(available).as("a PaymentUsagePort bean backed by V7 payments").isNotNull();
    return available;
  }

  private Fixture createCustomer() {
    UUID accountId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO accounts (
            id, account_type, display_name, email, phone, password_hash
        ) VALUES (?, 'CUSTOMER', 'Usage Port Fixture', ?, ?, 'synthetic-hash')
        """,
        accountId,
        accountId + "@example.test",
        "010" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000));
    UUID walletId = UUID.randomUUID();
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
    return new Fixture(accountId, walletId);
  }

  private void seedPayment(
      Fixture fixture, String billAmount, String feeAmount, String status, Instant createdAt) {
    BigDecimal bill = new BigDecimal(billAmount);
    BigDecimal fee = new BigDecimal(feeAmount);
    jdbc.update(
        """
        INSERT INTO payments (
            id, reference, customer_account_id, initiated_by_account_id, funding_wallet_id,
            service_id, input_values, bill_amount, fee_amount, total_amount, status, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, '{}'::jsonb, ?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        "PL-" + UUID.randomUUID(),
        fixture.accountId(),
        fixture.accountId(),
        fixture.walletId(),
        ELECTRICITY_SERVICE_ID,
        bill,
        fee,
        bill.add(fee),
        status,
        Timestamp.from(createdAt));
  }

  private record Fixture(UUID accountId, UUID walletId) {}
}
