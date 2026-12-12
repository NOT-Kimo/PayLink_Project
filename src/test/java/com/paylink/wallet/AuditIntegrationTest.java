package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import java.util.List;
import java.util.Set;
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
class AuditIntegrationTest {

  private static final byte[] TEST_SIGNING_KEY = new byte[32];

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private JdbcTemplate jdbc;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
  }

  @Test
  void v4CreatesSharedAuditAndReplayTables() {
    assertEquals(
        Set.of(
            "wallet_topups",
            "ledger_transactions",
            "ledger_entries",
            "wallet_holds",
            "audit_events",
            "idempotency_records"),
        Set.copyOf(
            jdbc.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN (?, ?, ?, ?, ?, ?)
                ORDER BY table_name
                """,
                String.class,
                "wallet_topups",
                "ledger_transactions",
                "ledger_entries",
                "wallet_holds",
                "audit_events",
                "idempotency_records")));

    assertNotNull(
        jdbc.queryForObject(
            """
            SELECT 1
            FROM pg_constraint
            WHERE conrelid = 'idempotency_records'::regclass
              AND contype = 'u'
              AND pg_get_constraintdef(oid) LIKE '%initiator_account_id%'
              AND pg_get_constraintdef(oid) LIKE '%operation%'
              AND pg_get_constraintdef(oid) LIKE '%idempotency_key%'
            """,
            Integer.class));

    assertColumns(
        "audit_events",
        Set.of(
            "actor_account_id",
            "ledger_transaction_id",
            "actor_type",
            "action",
            "subject_type",
            "subject_id",
            "reason",
            "correlation_id",
            "metadata",
            "occurred_at"));
    assertColumns(
        "idempotency_records",
        Set.of(
            "initiator_account_id",
            "operation",
            "idempotency_key",
            "request_hash",
            "status",
            "response_body"));
  }

  private void assertColumns(String table, Set<String> expectedColumns) {
    List<String> columns =
        jdbc.queryForList(
            """
            SELECT column_name
            FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name = ?
            """,
            String.class,
            table);
    assertTrue(
        Set.copyOf(columns).containsAll(expectedColumns),
        () ->
            "Missing columns from "
                + table
                + ": "
                + difference(expectedColumns, Set.copyOf(columns)));
  }

  private Set<String> difference(Set<String> expected, Set<String> actual) {
    return expected.stream()
        .filter(column -> !actual.contains(column))
        .collect(java.util.stream.Collectors.toSet());
  }
}
