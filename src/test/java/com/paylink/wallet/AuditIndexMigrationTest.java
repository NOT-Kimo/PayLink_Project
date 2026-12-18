package com.paylink.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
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
class AuditIndexMigrationTest {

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
  void freshDatabaseIsAtLatestV14WithAuditIndexesAndWithoutRedundantLookupIndex() {
    String schema = currentSchema();

    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("14");
    flyway.validate();

    assertThat(indexCountInSchema(schema, "idempotency_records_lookup_idx")).isZero();
    assertThat(indexCountInSchema(schema, "audit_events_occurred_at_id_idx")).isEqualTo(1);
    assertThat(indexCountInSchema(schema, "audit_events_actor_account_id_idx")).isEqualTo(1);
    assertThat(indexDefinition(schema, "audit_events_occurred_at_id_idx"))
        .contains("(occurred_at DESC, id DESC)");
    assertThat(indexDefinition(schema, "audit_events_actor_account_id_idx"))
        .contains("(actor_account_id)");
    assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM pg_constraint c
                JOIN pg_class t ON t.oid = c.conrelid
                JOIN pg_namespace n ON n.oid = t.relnamespace
                WHERE n.nspname = current_schema()
                  AND t.relname = 'idempotency_records' AND c.contype = 'u'
                  AND pg_get_constraintdef(c.oid) =
                    'UNIQUE (initiator_account_id, operation, idempotency_key)'
                """,
                Integer.class))
        .isEqualTo(1);
  }

  @Test
  void upgradesV11SchemaToLatestAndKeepsExistingAuditRows() throws Exception {
    var config = flyway.getConfiguration();
    String schema = "k2_index_upgrade";
    var baseline =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations(config.getLocations())
            .placeholders(config.getPlaceholders())
            .target("11")
            .load();
    assertThat(baseline.migrate().migrationsExecuted).isEqualTo(11);

    try (Connection connection = config.getDataSource().getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "INSERT INTO "
              + schema
              + ".audit_events (actor_type, action, subject_type)"
              + " VALUES ('SYSTEM', 'MIGRATION_TEST', 'PAYMENT')");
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
        .containsExactly("12", "13", "14");
    upgraded.validate();
    assertThat(upgraded.migrate().migrationsExecuted).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM " + schema + ".audit_events WHERE action = 'MIGRATION_TEST'",
                Integer.class))
        .isEqualTo(1);
    assertThat(indexCountInSchema(schema, "idempotency_records_lookup_idx")).isZero();
    assertThat(indexCountInSchema(schema, "audit_events_occurred_at_id_idx")).isEqualTo(1);
    assertThat(indexCountInSchema(schema, "audit_events_actor_account_id_idx")).isEqualTo(1);
  }

  private String currentSchema() {
    return jdbc.queryForObject("SELECT current_schema()", String.class);
  }

  private int indexCountInSchema(String schema, String indexName) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM pg_indexes WHERE schemaname = ? AND indexname = ?",
        Integer.class,
        schema,
        indexName);
  }

  private String indexDefinition(String schema, String indexName) {
    return jdbc.queryForObject(
        "SELECT indexdef FROM pg_indexes WHERE schemaname = ? AND indexname = ?",
        String.class,
        schema,
        indexName);
  }
}
