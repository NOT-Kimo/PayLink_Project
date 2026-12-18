package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.paylink.payment.api.PaymentLookupPort;
import com.paylink.payment.api.PaymentSnapshot;
import com.paylink.payment.api.PaymentState;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
class SettlementLookupTest {

  private static final UUID ELECTROCO_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID AQUACO_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000002");
  private static final LocalDate DATE = LocalDate.parse("2026-12-14");
  private static final AtomicInteger SEQUENCE = new AtomicInteger();

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void configureDatasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private PaymentLookupPort lookup;

  @BeforeEach
  void setUp() {
    jdbc.update("DELETE FROM payments");
    jdbc.update("DELETE FROM wallets");
    jdbc.update("DELETE FROM accounts");
  }

  @Test
  void returnsFinalizedPaymentForBillerOnSettlementDateWithSnapshotFields() {
    Fixture fixture = seedCustomerWallet();
    UUID paymentId =
        insertPayment(
            fixture,
            ELECTROCO_SERVICE_ID,
            "PL-LOOK-1",
            "Completed",
            "350.00",
            "EL-LOOK-1",
            Instant.parse("2026-12-14T09:00:00Z"),
            Instant.parse("2026-12-14T09:05:00Z"));
    insertPayment(
        fixture,
        AQUACO_SERVICE_ID,
        "PL-LOOK-2",
        "Completed",
        "200.00",
        "AQ-LOOK-1",
        Instant.parse("2026-12-14T09:00:00Z"),
        Instant.parse("2026-12-14T09:05:00Z"));
    insertPayment(
        fixture,
        ELECTROCO_SERVICE_ID,
        "PL-LOOK-3",
        "Completed",
        "120.00",
        "EL-LOOK-3",
        Instant.parse("2026-12-13T09:00:00Z"),
        Instant.parse("2026-12-13T09:05:00Z"));

    List<PaymentSnapshot> result = lookup.listForSettlement("ELECTROCO", DATE);

    assertThat(result).hasSize(1);
    PaymentSnapshot snapshot = result.getFirst();
    assertThat(snapshot.paymentId()).isEqualTo(paymentId);
    assertThat(snapshot.paymentReference()).isEqualTo("PL-LOOK-1");
    assertThat(snapshot.billerReference()).isEqualTo("EL-LOOK-1");
    assertThat(snapshot.billAmount()).isEqualByComparingTo("350.00");
    assertThat(snapshot.currency()).isEqualTo("EGP");
    assertThat(snapshot.state()).isEqualTo(PaymentState.COMPLETED);
  }

  @Test
  void includesUnknownCreatedOnDateAndUsesFinalizedDateWhenPresent() {
    Fixture fixture = seedCustomerWallet();
    insertPayment(
        fixture,
        ELECTROCO_SERVICE_ID,
        "PL-LOOK-U",
        "Unknown",
        "150.00",
        "EL-LOOK-U",
        Instant.parse("2026-12-14T10:00:00Z"),
        null);
    insertPayment(
        fixture,
        ELECTROCO_SERVICE_ID,
        "PL-LOOK-PREV",
        "Completed",
        "300.00",
        "EL-LOOK-PREV",
        Instant.parse("2026-12-13T23:00:00Z"),
        Instant.parse("2026-12-14T00:30:00Z"));
    insertPayment(
        fixture,
        ELECTROCO_SERVICE_ID,
        "PL-LOOK-NEXT",
        "Completed",
        "175.00",
        "EL-LOOK-NEXT",
        Instant.parse("2026-12-14T23:30:00Z"),
        Instant.parse("2026-12-15T00:10:00Z"));

    List<PaymentSnapshot> onDate = lookup.listForSettlement("ELECTROCO", DATE);
    List<PaymentSnapshot> nextDate =
        lookup.listForSettlement("ELECTROCO", LocalDate.parse("2026-12-15"));

    assertThat(onDate)
        .extracting(PaymentSnapshot::paymentReference)
        .containsExactly("PL-LOOK-PREV", "PL-LOOK-U");
    assertThat(onDate)
        .extracting(PaymentSnapshot::state)
        .containsExactly(PaymentState.COMPLETED, PaymentState.UNKNOWN);
    assertThat(nextDate)
        .extracting(PaymentSnapshot::paymentReference)
        .containsExactly("PL-LOOK-NEXT");
  }

  @Test
  void matchesBillerCodeCaseInsensitivelyAndReturnsEmptyForUnknownBiller() {
    Fixture fixture = seedCustomerWallet();
    insertPayment(
        fixture,
        ELECTROCO_SERVICE_ID,
        "PL-LOOK-CASE",
        "Completed",
        "90.00",
        "EL-LOOK-CASE",
        Instant.parse("2026-12-14T08:00:00Z"),
        Instant.parse("2026-12-14T08:05:00Z"));

    assertThat(lookup.listForSettlement("electroco", DATE))
        .extracting(PaymentSnapshot::paymentReference)
        .containsExactly("PL-LOOK-CASE");
    assertThat(lookup.listForSettlement("NOSUCHBILLER", DATE)).isEmpty();
    assertThat(lookup.listForSettlement("AQUACO", DATE)).isEmpty();
  }

  @Test
  void preservesNullBillerReferenceAndMapsStoredStates() {
    Fixture fixture = seedCustomerWallet();
    insertPayment(
        fixture,
        ELECTROCO_SERVICE_ID,
        "PL-LOOK-SENT",
        "SentToBiller",
        "120.00",
        null,
        Instant.parse("2026-12-14T07:00:00Z"),
        null);
    insertPayment(
        fixture,
        ELECTROCO_SERVICE_ID,
        "PL-LOOK-REF",
        "Refunded",
        "210.00",
        "EL-LOOK-REF",
        Instant.parse("2026-12-14T08:00:00Z"),
        Instant.parse("2026-12-14T08:05:00Z"));

    List<PaymentSnapshot> result = lookup.listForSettlement("ELECTROCO", DATE);

    assertThat(result)
        .extracting(PaymentSnapshot::paymentReference)
        .containsExactly("PL-LOOK-SENT", "PL-LOOK-REF");
    assertThat(result)
        .extracting(PaymentSnapshot::state)
        .containsExactly(PaymentState.SENT_TO_BILLER, PaymentState.REFUNDED);
    assertThat(result.getFirst().billerReference()).isNull();
    assertThat(result.get(1).billerReference()).isEqualTo("EL-LOOK-REF");
  }

  private Fixture seedCustomerWallet() {
    UUID accountId = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    int sequence = SEQUENCE.incrementAndGet();
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
        VALUES (?, 'CUSTOMER', 'Settlement Lookup Fixture', ?, ?, 'not-a-real-hash')
        """,
        accountId,
        String.format("010%08d", sequence),
        "settlement-lookup-" + accountId + "@example.test");
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
    return new Fixture(accountId, walletId);
  }

  private UUID insertPayment(
      Fixture fixture,
      UUID serviceId,
      String reference,
      String status,
      String billAmount,
      String billerReference,
      Instant createdAt,
      Instant finalizedAt) {
    UUID paymentId = UUID.randomUUID();
    BigDecimal bill = new BigDecimal(billAmount);
    BigDecimal fee = new BigDecimal("2.50");
    jdbc.update(
        """
        INSERT INTO payments (id, reference, customer_account_id, initiated_by_account_id,
            funding_wallet_id, service_id, input_values, bill_amount, fee_amount,
            total_amount, status, biller_reference, created_at, finalized_at)
        VALUES (?, ?, ?, ?, ?, ?, '{}'::jsonb, ?, ?, ?, ?, ?, ?, ?)
        """,
        paymentId,
        reference,
        fixture.accountId(),
        fixture.accountId(),
        fixture.walletId(),
        serviceId,
        bill,
        fee,
        bill.add(fee),
        status,
        billerReference,
        Timestamp.from(createdAt),
        finalizedAt == null ? null : Timestamp.from(finalizedAt));
    return paymentId;
  }

  private record Fixture(UUID accountId, UUID walletId) {}
}
