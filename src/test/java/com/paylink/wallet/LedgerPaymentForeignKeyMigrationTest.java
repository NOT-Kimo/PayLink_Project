package com.paylink.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class LedgerPaymentForeignKeyMigrationTest {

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
  void freshDatabaseIsAtLatestV13() {
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("13");
    flyway.validate();
    assertThat(
            jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                String.class))
        .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "13");
  }

  @Test
  void deferredLinksAreValidatedRestrictiveForeignKeysWithoutDuplicatingV7CommissionLink() {
    assertForeignKeys(jdbc);
  }

  @ParameterizedTest(name = "V{0} upgrades through V13")
  @ValueSource(ints = {1, 7})
  void upgradesExistingSchemaAndPreservesValidV7Links(int version) throws Exception {
    var config = flyway.getConfiguration();
    String schema = "k4_v8_upgrade_from_" + version;
    var baseline =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations(config.getLocations())
            .placeholders(config.getPlaceholders())
            .target(Integer.toString(version))
            .load();
    assertThat(baseline.migrate().migrationsExecuted).isEqualTo(version);

    try (var connection = config.getDataSource().getConnection()) {
      String originalSchema = connection.getSchema();
      try {
        connection.setSchema(schema);
        var scoped = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        Fixture existing = version == 7 ? seedParents(scoped) : null;
        if (existing != null) {
          insertValidReferences(scoped, existing);
        }

        var upgraded =
            Flyway.configure()
                .dataSource(config.getDataSource())
                .schemas(schema)
                .locations(config.getLocations())
                .placeholders(config.getPlaceholders())
                .load();
        assertThat(upgraded.migrate().migrations)
            .extracting(migration -> migration.version)
            .containsExactly(
                IntStream.concat(IntStream.rangeClosed(version + 1, 11), IntStream.of(13))
                    .mapToObj(Integer::toString)
                    .toArray(String[]::new));
        upgraded.validate();
        assertThat(upgraded.migrate().migrationsExecuted).isZero();
        assertForeignKeys(scoped);
        if (existing != null) {
          assertThat(
                  scoped.queryForMap(
                      "SELECT payment_id, hold_transaction_id, amount, status FROM wallet_holds"
                          + " WHERE payment_id = ?",
                      existing.paymentId()))
              .containsEntry("payment_id", existing.paymentId())
              .containsEntry("hold_transaction_id", existing.journalId())
              .containsEntry("amount", new BigDecimal("352.50"))
              .containsEntry("status", "HELD");
          assertThat(
                  scoped.queryForObject("SELECT count(*) FROM idempotency_records", Integer.class))
              .isEqualTo(2);
        }
      } finally {
        connection.setSchema(originalSchema);
      }
    }
  }

  @ParameterizedTest(name = "{0}.{1} rejects a missing parent")
  @CsvSource({
    "ledger_accounts, biller_id",
    "ledger_transactions, payment_id",
    "wallet_holds, payment_id",
    "idempotency_records, payment_id",
    "idempotency_records, topup_id"
  })
  void rejectsOrphanInserts(String table, String column) {
    Fixture parents = seedParents(jdbc);
    assertForeignKeyViolation(
        () -> insertReference(jdbc, table, column, UUID.randomUUID(), parents));
  }

  @ParameterizedTest(name = "{0}.{1} cannot be changed to a missing parent")
  @CsvSource({
    "ledger_accounts, biller_id",
    "ledger_transactions, payment_id",
    "wallet_holds, payment_id",
    "idempotency_records, payment_id",
    "idempotency_records, topup_id"
  })
  void rejectsOrphanUpdates(String table, String column) {
    Fixture parents = seedParents(jdbc);
    UUID parentId =
        switch (column) {
          case "biller_id" -> parents.billerId();
          case "topup_id" -> parents.topUpId();
          default -> parents.paymentId();
        };
    UUID childId = insertReference(jdbc, table, column, parentId, parents);

    assertForeignKeyViolation(
        () ->
            jdbc.update(
                "UPDATE " + table + " SET " + column + " = ? WHERE id = ?",
                UUID.randomUUID(),
                childId));
    assertThat(
            jdbc.queryForObject(
                "SELECT " + column + " FROM " + table + " WHERE id = ?", UUID.class, childId))
        .isEqualTo(parentId);
  }

  @Test
  void acceptsValidParentsAndNullOptionalTargets() {
    Fixture parents = seedParents(jdbc);
    insertValidReferences(jdbc, parents);

    insertReference(jdbc, "idempotency_records", "payment_id", null, parents);
    jdbc.update(
        "INSERT INTO ledger_transactions (topup_id, operation_key, operation_type)"
            + " VALUES (?, ?, 'TOPUP')",
        parents.topUpId(),
        parents.topUpId() + ":TOPUP");
    jdbc.update(
        "INSERT INTO ledger_accounts (code, account_kind, normal_side)"
            + " VALUES (?, 'FEE_REVENUE', 'CREDIT')",
        "FEE_REVENUE:" + UUID.randomUUID());

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM idempotency_records WHERE initiator_account_id = ?",
                Integer.class,
                parents.accountId()))
        .isEqualTo(3);
  }

  @Test
  void referencedBillerPaymentAndTopUpCannotBeDeleted() {
    Fixture parents = seedParents(jdbc);
    insertValidReferences(jdbc, parents);

    assertAll(
        () ->
            assertForeignKeyViolation(
                () -> jdbc.update("DELETE FROM billers WHERE id = ?", parents.billerId())),
        () ->
            assertForeignKeyViolation(
                () -> jdbc.update("DELETE FROM payments WHERE id = ?", parents.paymentId())),
        () ->
            assertForeignKeyViolation(
                () -> jdbc.update("DELETE FROM wallet_topups WHERE id = ?", parents.topUpId())));
  }

  private void assertForeignKeys(JdbcTemplate database) {
    assertThat(
            database.queryForList(
                """
                SELECT child.relname || '.' || child_column.attname || '->'
                    || parent.relname || '.' || parent_column.attname || ':'
                    || c.confdeltype::text || ':' || c.convalidated::text
                FROM pg_constraint c
                JOIN pg_class child ON child.oid = c.conrelid
                JOIN pg_namespace ns ON ns.oid = child.relnamespace
                JOIN pg_class parent ON parent.oid = c.confrelid
                JOIN pg_attribute child_column
                    ON child_column.attrelid = child.oid AND child_column.attnum = c.conkey[1]
                JOIN pg_attribute parent_column
                    ON parent_column.attrelid = parent.oid AND parent_column.attnum = c.confkey[1]
                WHERE c.contype = 'f' AND ns.nspname = current_schema()
                  AND (child.relname, child_column.attname) IN (
                    ('ledger_accounts', 'biller_id'), ('ledger_transactions', 'payment_id'),
                    ('wallet_holds', 'payment_id'), ('idempotency_records', 'payment_id'),
                    ('idempotency_records', 'topup_id'), ('payments', 'commission_transaction_id'))
                """,
                String.class))
        .containsExactlyInAnyOrder(
            "ledger_accounts.biller_id->billers.id:r:true",
            "ledger_transactions.payment_id->payments.id:r:true",
            "wallet_holds.payment_id->payments.id:r:true",
            "idempotency_records.payment_id->payments.id:r:true",
            "idempotency_records.topup_id->wallet_topups.id:r:true",
            "payments.commission_transaction_id->ledger_transactions.id:r:true");
  }

  private void assertForeignKeyViolation(Executable write) {
    var failure = assertThrows(DataIntegrityViolationException.class, write);
    assertThat(failure.getMostSpecificCause())
        .isInstanceOfSatisfying(
            SQLException.class, cause -> assertThat(cause.getSQLState()).isEqualTo("23503"));
  }

  private Fixture seedParents(JdbcTemplate database) {
    UUID accountId = UUID.randomUUID();
    UUID walletId = UUID.randomUUID();
    UUID billerId = UUID.randomUUID();
    UUID paymentId = UUID.randomUUID();
    UUID topUpId = UUID.randomUUID();
    UUID journalId = UUID.randomUUID();
    database.update(
        "INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)"
            + " VALUES (?, 'CUSTOMER', 'V8 Fixture', ?, ?, 'synthetic-hash')",
        accountId,
        String.format("010%08d", PHONE_SEQUENCE.incrementAndGet()),
        accountId + "@example.test");
    database.update(
        "INSERT INTO wallets (id, owner_account_id) VALUES (?, ?)", walletId, accountId);
    database.update(
        "INSERT INTO billers (id, code, name, integration_key) VALUES (?, ?, 'V8 Fixture', 'V8')",
        billerId,
        "V8_" + billerId.toString().replace("-", "").toUpperCase(Locale.ROOT));
    database.update(
        """
        INSERT INTO payments (id, reference, customer_account_id, initiated_by_account_id,
            funding_wallet_id, service_id, input_values, bill_amount, fee_amount, total_amount, status)
        VALUES (?, ?, ?, ?, ?, ?, '{"meter_number":"1000000001"}'::jsonb,
            350.00, 2.50, 352.50, 'Initiated')
        """,
        paymentId,
        "PL-V8-" + paymentId,
        accountId,
        accountId,
        walletId,
        ELECTRICITY_SERVICE_ID);
    database.update(
        "INSERT INTO wallet_topups (id, wallet_id, initiated_by_account_id, method, amount, status)"
            + " VALUES (?, ?, ?, 'CARD', 500.00, 'PENDING')",
        topUpId,
        walletId,
        accountId);
    database.update(
        "INSERT INTO ledger_transactions (id, payment_id, operation_key, operation_type)"
            + " VALUES (?, ?, ?, 'HOLD')",
        journalId,
        paymentId,
        paymentId + ":HOLD");
    return new Fixture(accountId, walletId, billerId, paymentId, topUpId, journalId);
  }

  private void insertValidReferences(JdbcTemplate database, Fixture parents) {
    insertReference(database, "ledger_accounts", "biller_id", parents.billerId(), parents);
    insertReference(database, "ledger_transactions", "payment_id", parents.paymentId(), parents);
    insertReference(database, "wallet_holds", "payment_id", parents.paymentId(), parents);
    insertReference(database, "idempotency_records", "payment_id", parents.paymentId(), parents);
    insertReference(database, "idempotency_records", "topup_id", parents.topUpId(), parents);
  }

  private UUID insertReference(
      JdbcTemplate database, String table, String column, UUID targetId, Fixture parents) {
    UUID id = UUID.randomUUID();
    switch (table) {
      case "ledger_accounts" ->
          database.update(
              "INSERT INTO ledger_accounts (id, biller_id, code, account_kind, normal_side)"
                  + " VALUES (?, ?, ?, 'BILLER_PAYABLE', 'CREDIT')",
              id,
              targetId,
              "BILLER_PAYABLE:" + id);
      case "ledger_transactions" ->
          database.update(
              "INSERT INTO ledger_transactions (id, payment_id, operation_key, operation_type)"
                  + " VALUES (?, ?, ?, 'CAPTURE')",
              id,
              targetId,
              targetId + ":CAPTURE");
      case "wallet_holds" ->
          database.update(
              "INSERT INTO wallet_holds (id, wallet_id, payment_id, hold_transaction_id, amount, status)"
                  + " VALUES (?, ?, ?, ?, 352.50, 'HELD')",
              id,
              parents.walletId(),
              targetId,
              parents.journalId());
      case "idempotency_records" ->
          database.update(
              "INSERT INTO idempotency_records (id, initiator_account_id, operation, idempotency_key,"
                  + " request_hash, status, "
                  + column
                  + ") VALUES (?, ?, 'V8_FIXTURE', ?, 'synthetic-hash', 'CLAIMED', ?)",
              id,
              parents.accountId(),
              id.toString(),
              targetId);
      default -> throw new IllegalArgumentException("Unknown fixture table: " + table);
    }
    return id;
  }

  private record Fixture(
      UUID accountId, UUID walletId, UUID billerId, UUID paymentId, UUID topUpId, UUID journalId) {}
}
