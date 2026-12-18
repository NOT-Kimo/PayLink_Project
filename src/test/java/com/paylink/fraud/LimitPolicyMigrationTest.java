package com.paylink.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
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
class LimitPolicyMigrationTest {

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
  void seedsBasicAndVerifiedPoliciesWithAgreedValues() {
    assertThat(policy("BASIC"))
        .containsEntry("min_payment", new BigDecimal("5.00"))
        .containsEntry("max_payment", new BigDecimal("10000.00"))
        .containsEntry("daily_payment_limit", new BigDecimal("5000.00"))
        .containsEntry("velocity_max_payments", 5)
        .containsEntry("velocity_window_seconds", 60)
        .containsEntry("velocity_block_seconds", 600);
    assertThat(policy("VERIFIED"))
        .containsEntry("min_payment", new BigDecimal("5.00"))
        .containsEntry("max_payment", new BigDecimal("10000.00"))
        .containsEntry("daily_payment_limit", new BigDecimal("30000.00"))
        .containsEntry("velocity_max_payments", 5)
        .containsEntry("velocity_window_seconds", 60)
        .containsEntry("velocity_block_seconds", 600);
  }

  @Test
  void upgradesV5DatabaseToV6WithSeededPolicies() throws Exception {
    var config = flyway.getConfiguration();
    String schema = "e2_limit_upgrade";
    var baseline =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations("classpath:db/migration")
            .placeholders(config.getPlaceholders())
            .target("5")
            .load();
    assertThat(baseline.migrate().migrationsExecuted).isEqualTo(5);

    var upgraded =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations(config.getLocations())
            .placeholders(config.getPlaceholders())
            .load();
    assertThat(upgraded.migrate().migrations)
        .extracting(migration -> migration.version)
        .containsExactly("6", "7", "8", "9", "10", "11", "12", "13", "14");
    upgraded.validate();
    assertThat(countInSchema(config.getDataSource(), schema)).isEqualTo(2);
  }

  @Test
  void rejectsPolicyWithMinimumAboveMaximum() {
    assertThat(count()).isEqualTo(2);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO limit_policies (verification_level, min_payment, max_payment,
                        daily_payment_limit, velocity_max_payments, velocity_window_seconds,
                        velocity_block_seconds, effective_from, effective_to)
                    VALUES ('BASIC', 100.00, 5.00, 5000.00, 5, 60, 600,
                        '2100-01-01 00:00:00+00', NULL)
                    """))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void rejectsOverlappingEffectivePeriodForSameLevel() {
    assertThat(count()).isEqualTo(2);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO limit_policies (verification_level, min_payment, max_payment,
                        daily_payment_limit, velocity_max_payments, velocity_window_seconds,
                        velocity_block_seconds, effective_from, effective_to)
                    VALUES ('BASIC', 5.00, 10000.00, 5000.00, 5, 60, 600,
                        '2020-01-01 00:00:00+00', '2030-01-01 00:00:00+00')
                    """))
        .isInstanceOf(DataAccessException.class);
  }

  private java.util.Map<String, Object> policy(String level) {
    return jdbc.queryForMap(
        """
        SELECT min_payment, max_payment, daily_payment_limit, velocity_max_payments,
               velocity_window_seconds, velocity_block_seconds
        FROM limit_policies WHERE verification_level = ?
        """,
        level);
  }

  private int count() {
    return jdbc.queryForObject("SELECT count(*) FROM limit_policies", Integer.class);
  }

  private int countInSchema(DataSource dataSource, String schema) throws Exception {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("SET search_path TO " + schema);
      var results = statement.executeQuery("SELECT count(*) FROM limit_policies");
      results.next();
      return results.getInt(1);
    }
  }
}
