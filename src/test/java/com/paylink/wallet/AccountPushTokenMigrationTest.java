package com.paylink.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class AccountPushTokenMigrationTest {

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
  void freshDatabaseIsAtLatestV14WithNullablePushToken() {
    String schema = currentSchema();

    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("14");
    flyway.validate();
    assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = ? AND table_name = 'accounts'
                  AND column_name = 'push_token' AND is_nullable = 'YES'
                  AND character_maximum_length = 255
                """,
                Integer.class,
                schema))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM pg_constraint c
                JOIN pg_class t ON t.oid = c.conrelid
                JOIN pg_namespace n ON n.oid = t.relnamespace
                WHERE n.nspname = ? AND t.relname = 'accounts'
                  AND c.conname = 'accounts_push_token_valid'
                """,
                Integer.class,
                schema))
        .isEqualTo(1);
  }

  @Test
  void rejectsBlankOrWhitespacePushTokensAndAcceptsSyntheticTokens() {
    UUID accountId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
        VALUES (?, 'CUSTOMER', 'Push Token Fixture', '01000999999',
                'push.token.migration@example.test', 'fixture')
        """,
        accountId);

    assertThat(
            jdbc.queryForObject(
                "SELECT push_token FROM accounts WHERE id = ?", String.class, accountId))
        .isNull();
    jdbc.update("UPDATE accounts SET push_token = 'fcm-token_123:abc' WHERE id = ?", accountId);
    assertThat(
            jdbc.queryForObject(
                "SELECT push_token FROM accounts WHERE id = ?", String.class, accountId))
        .isEqualTo("fcm-token_123:abc");
    assertThatThrownBy(
            () -> jdbc.update("UPDATE accounts SET push_token = '   ' WHERE id = ?", accountId))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update("UPDATE accounts SET push_token = 'bad token' WHERE id = ?", accountId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void upgradesV13SchemaToLatestWithExistingAccountsUnchanged() throws Exception {
    var config = flyway.getConfiguration();
    String schema = "account_push_token_upgrade";
    var baseline =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations(config.getLocations())
            .placeholders(config.getPlaceholders())
            .target("13")
            .load();
    assertThat(baseline.migrate().migrationsExecuted).isEqualTo(13);

    try (Connection connection = config.getDataSource().getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "INSERT INTO "
              + schema
              + ".accounts (id, account_type, display_name, phone, email, password_hash)"
              + " VALUES ('00000000-0000-4000-8000-000000000901', 'CUSTOMER',"
              + " 'Upgrade Fixture', '01000999998', 'push.upgrade@example.test', 'fixture')");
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
        .containsExactly("14");
    upgraded.validate();
    assertThat(upgraded.migrate().migrationsExecuted).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT push_token FROM " + schema + ".accounts WHERE email = ?",
                String.class,
                "push.upgrade@example.test"))
        .isNull();
  }

  private String currentSchema() {
    return jdbc.queryForObject("SELECT current_schema()", String.class);
  }
}
