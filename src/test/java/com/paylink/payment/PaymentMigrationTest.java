package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PaymentMigrationTest {

  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final AtomicInteger PHONE_SEQUENCE = new AtomicInteger();

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private Flyway flyway;

  @Test
  @Order(1)
  void freshDatabaseIsAtLatestV14WithEmptyPaymentTables() {
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("14");
    assertThat(count("bill_inquiries")).isZero();
    assertThat(count("payments")).isZero();
    assertThat(count("payment_status_history")).isZero();
  }

  @Test
  void upgradesV6DatabaseThroughV14() throws Exception {
    var config = flyway.getConfiguration();
    String schema = "e3_payment_upgrade";
    var baseline =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations("classpath:db/migration")
            .placeholders(config.getPlaceholders())
            .target("6")
            .load();
    assertThat(baseline.migrate().migrationsExecuted).isEqualTo(6);

    var upgraded =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations(config.getLocations())
            .placeholders(config.getPlaceholders())
            .load();
    assertThat(upgraded.migrate().migrations)
        .extracting(migration -> migration.version)
        .containsExactly("7", "8", "9", "10", "11", "12", "13", "14");
    upgraded.validate();
    assertThat(countPaymentTablesInSchema(config.getDataSource(), schema)).isEqualTo(3);
  }

  @Test
  void acceptsValidInquiryPaymentAndHistoryRows() {
    Fixture fixture = seedCustomerWallet();
    UUID inquiryId = insertQuotedInquiry(fixture);
    UUID paymentId = insertValidPayment(fixture, inquiryId);

    insertHistory(paymentId, 1, null, "Initiated", "CREATED");
    insertHistory(paymentId, 2, "Initiated", "FundsHeld", "FUNDS_HELD");

    assertThat(
            jdbc.queryForObject(
                "SELECT total_amount FROM bill_inquiries WHERE id = ?",
                BigDecimal.class,
                inquiryId))
        .isEqualByComparingTo("352.50");
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM payments WHERE id = ?", String.class, paymentId))
        .isEqualTo("Initiated");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM payment_status_history WHERE payment_id = ?",
                Integer.class,
                paymentId))
        .isEqualTo(2);
  }

  @Test
  void acceptsConsistentCommissionSnapshot() {
    Fixture fixture = seedCustomerWallet();
    UUID paymentId = UUID.randomUUID();

    jdbc.update(
        """
        INSERT INTO payments (id, reference, customer_account_id, initiated_by_account_id,
            funding_wallet_id, service_id, input_values, bill_amount, fee_amount, total_amount,
            status, commission_agent_account_id, commission_rate, commission_amount)
        VALUES (?, ?, ?, ?, ?, ?, '{}'::jsonb, 350.00, 2.50, 352.50, 'FundsHeld', ?, 0.40, 1.00)
        """,
        paymentId,
        "PL-MIG-" + paymentId,
        fixture.accountId(),
        fixture.accountId(),
        fixture.walletId(),
        ELECTRICITY_SERVICE_ID,
        fixture.accountId());

    assertThat(
            jdbc.queryForObject(
                "SELECT commission_amount FROM payments WHERE id = ?", BigDecimal.class, paymentId))
        .isEqualByComparingTo("1.00");
  }

  @Test
  void rejectsInvalidInquiryAndPaymentRows() {
    Fixture fixture = seedCustomerWallet();

    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO bill_inquiries (customer_account_id, initiated_by_account_id,
                        service_id, input_values, status, bill_amount, fee_amount, total_amount)
                    VALUES (?, ?, ?, '{}'::jsonb, 'QUOTED', 350.00, 2.50, 352.50)
                    """,
                    fixture.accountId(),
                    fixture.accountId(),
                    ELECTRICITY_SERVICE_ID))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO bill_inquiries (customer_account_id, initiated_by_account_id,
                        service_id, input_values, status, bill_amount, fee_amount, total_amount,
                        expires_at)
                    VALUES (?, ?, ?, '{}'::jsonb, 'QUOTED', 350.00, 2.50, 353.00,
                        '2030-01-01 00:00:00+00')
                    """,
                    fixture.accountId(),
                    fixture.accountId(),
                    ELECTRICITY_SERVICE_ID))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO bill_inquiries (customer_account_id, initiated_by_account_id,
                        service_id, input_values, status)
                    VALUES (?, ?, ?, '{}'::jsonb, 'FAILED')
                    """,
                    fixture.accountId(),
                    fixture.accountId(),
                    ELECTRICITY_SERVICE_ID))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO bill_inquiries (customer_account_id, initiated_by_account_id,
                        service_id, input_values, status, bill_amount, fee_amount, total_amount,
                        expires_at)
                    VALUES (?, ?, ?, '[1]'::jsonb, 'QUOTED', 350.00, 2.50, 352.50,
                        '2030-01-01 00:00:00+00')
                    """,
                    fixture.accountId(),
                    fixture.accountId(),
                    ELECTRICITY_SERVICE_ID))
        .isInstanceOf(DataAccessException.class);

    UUID validPaymentId = insertValidPayment(fixture, null);
    String reference =
        jdbc.queryForObject(
            "SELECT reference FROM payments WHERE id = ?", String.class, validPaymentId);

    assertThatThrownBy(
            () ->
                insertPayment(
                    fixture,
                    UUID.randomUUID(),
                    reference,
                    null,
                    "Initiated",
                    "350.00",
                    "2.50",
                    "352.50"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                insertPayment(
                    fixture,
                    UUID.randomUUID(),
                    "PL-MIG-" + UUID.randomUUID(),
                    null,
                    "Initiated",
                    "350.00",
                    "2.50",
                    "353.50"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                insertPayment(
                    fixture,
                    UUID.randomUUID(),
                    "PL-MIG-" + UUID.randomUUID(),
                    null,
                    "Processing",
                    "350.00",
                    "2.50",
                    "352.50"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO payments (id, reference, customer_account_id,
                        initiated_by_account_id, funding_wallet_id, service_id, input_values,
                        bill_amount, fee_amount, total_amount, status, commission_agent_account_id,
                        commission_rate, commission_amount)
                    VALUES (?, ?, ?, ?, ?, ?, '{}'::jsonb, 350.00, 2.50, 352.50, 'Initiated', ?,
                        0.40, 9.99)
                    """,
                    UUID.randomUUID(),
                    "PL-MIG-" + UUID.randomUUID(),
                    fixture.accountId(),
                    fixture.accountId(),
                    fixture.walletId(),
                    ELECTRICITY_SERVICE_ID,
                    fixture.accountId()))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void rejectsInvalidOrMutableStatusHistoryRows() {
    Fixture fixture = seedCustomerWallet();
    UUID paymentId = insertValidPayment(fixture, null);
    insertHistory(paymentId, 1, null, "Initiated", "CREATED");

    assertThatThrownBy(() -> insertHistory(paymentId, 1, null, "Initiated", "DUPLICATE"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> insertHistory(paymentId, 2, "Initiated", "Initiated", "UNCHANGED"))
        .isInstanceOf(DataAccessException.class);

    Fixture other = seedCustomerWallet();
    UUID otherPaymentId = insertValidPayment(other, null);
    assertThatThrownBy(() -> insertHistory(otherPaymentId, 1, null, "FundsHeld", "BAD_FIRST_STATE"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () -> insertHistory(otherPaymentId, 1, "Initiated", "FundsHeld", "BAD_FIRST_PREVIOUS"))
        .isInstanceOf(DataAccessException.class);

    UUID historyId = insertHistory(paymentId, 2, "Initiated", "FundsHeld", "FUNDS_HELD");
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE payment_status_history SET reason = 'tampered' WHERE id = ?",
                    historyId))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () -> jdbc.update("DELETE FROM payment_status_history WHERE id = ?", historyId))
        .isInstanceOf(DataAccessException.class);
  }

  private Fixture seedCustomerWallet() {
    UUID accountId = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    int sequence = PHONE_SEQUENCE.incrementAndGet();
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
        VALUES (?, 'CUSTOMER', 'Payment Migration Fixture', ?, ?, 'not-a-real-hash')
        """,
        accountId,
        String.format("010%08d", sequence),
        "payment-migration-" + accountId + "@example.test");
    jdbc.update("INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
    return new Fixture(accountId, walletId);
  }

  private UUID insertQuotedInquiry(Fixture fixture) {
    UUID inquiryId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO bill_inquiries (id, customer_account_id, initiated_by_account_id,
            service_id, input_values, status, biller_reference, bill_amount, fee_amount,
            total_amount, expires_at)
        VALUES (?, ?, ?, ?, '{"meter_number":"1000000001"}'::jsonb, 'QUOTED',
            'EL-INV-1000000001', 350.00, 2.50, 352.50, '2030-01-01 00:00:00+00')
        """,
        inquiryId,
        fixture.accountId(),
        fixture.accountId(),
        ELECTRICITY_SERVICE_ID);
    return inquiryId;
  }

  private UUID insertValidPayment(Fixture fixture, UUID inquiryId) {
    UUID paymentId = UUID.randomUUID();
    insertPayment(
        fixture,
        paymentId,
        "PL-MIG-" + paymentId,
        inquiryId,
        "Initiated",
        "350.00",
        "2.50",
        "352.50");
    return paymentId;
  }

  private void insertPayment(
      Fixture fixture,
      UUID paymentId,
      String reference,
      UUID inquiryId,
      String status,
      String billAmount,
      String feeAmount,
      String totalAmount) {
    jdbc.update(
        """
        INSERT INTO payments (id, reference, customer_account_id, initiated_by_account_id,
            funding_wallet_id, service_id, bill_inquiry_id, input_values, bill_amount, fee_amount,
            total_amount, status)
        VALUES (?, ?, ?, ?, ?, ?, ?, '{}'::jsonb, ?, ?, ?, ?)
        """,
        paymentId,
        reference,
        fixture.accountId(),
        fixture.accountId(),
        fixture.walletId(),
        ELECTRICITY_SERVICE_ID,
        inquiryId,
        new BigDecimal(billAmount),
        new BigDecimal(feeAmount),
        new BigDecimal(totalAmount),
        status);
  }

  private UUID insertHistory(
      UUID paymentId, int sequence, String previousState, String newState, String event) {
    UUID historyId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO payment_status_history (id, payment_id, sequence_number, previous_state,
            new_state, event)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        historyId,
        paymentId,
        sequence,
        previousState,
        newState,
        event);
    return historyId;
  }

  private int count(String table) {
    return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
  }

  private int countPaymentTablesInSchema(DataSource dataSource, String schema) throws Exception {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("SET search_path TO " + schema);
      var results =
          statement.executeQuery(
              """
              SELECT count(*) FROM information_schema.tables
              WHERE table_schema = '%s'
                AND table_name IN ('bill_inquiries', 'payments', 'payment_status_history')
              """
                  .formatted(schema));
      results.next();
      return results.getInt(1);
    }
  }

  private record Fixture(UUID accountId, UUID walletId) {}
}
