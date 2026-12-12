package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.paylink.wallet.api.AuditEvent;
import com.paylink.wallet.api.AuditPort;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
class AuditPortIntegrationTest {

  private static final byte[] TEST_SIGNING_KEY = new byte[32];
  private static final UUID SUBJECT_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private AuditPort audit;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PlatformTransactionManager transactionManager;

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
  void appendsImmutableAuditEvent() {
    Instant occurredAt = Instant.parse("2026-12-12T18:00:00Z");
    audit.append(
        new AuditEvent(
            "SYSTEM",
            Optional.empty(),
            "ACCOUNT_VERIFIED",
            "ACCOUNT",
            SUBJECT_ID,
            Optional.empty(),
            Optional.of("Mock identity fixture"),
            Optional.of("verification-1"),
            Map.of("verificationLevel", Map.of("old", "BASIC", "new", "VERIFIED")),
            occurredAt));

    var row =
        jdbc.queryForMap(
            """
            SELECT actor_type, action, subject_type, subject_id, reason,
                   correlation_id, metadata::text AS metadata, occurred_at
            FROM audit_events
            WHERE subject_id = ?
            """,
            SUBJECT_ID);
    assertEquals("SYSTEM", row.get("actor_type"));
    assertEquals("ACCOUNT_VERIFIED", row.get("action"));
    assertEquals("ACCOUNT", row.get("subject_type"));
    assertEquals(SUBJECT_ID, row.get("subject_id"));
    assertEquals("Mock identity fixture", row.get("reason"));
    assertEquals("verification-1", row.get("correlation_id"));
    assertEquals(
        "{\"verificationLevel\": {\"new\": \"VERIFIED\", \"old\": \"BASIC\"}}",
        row.get("metadata"));
    assertNotNull(row.get("occurred_at"));
  }

  @Test
  void rollsBackWithCallerTransaction() {
    UUID subjectId = UUID.fromString("00000000-0000-4000-8000-000000000002");
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);

    assertThrows(
        IllegalStateException.class,
        () ->
            transactions.executeWithoutResult(
                status -> {
                  audit.append(
                      new AuditEvent(
                          "SYSTEM",
                          Optional.empty(),
                          "ACCOUNT_VERIFIED",
                          "ACCOUNT",
                          subjectId,
                          Optional.empty(),
                          Optional.of("Rollback fixture"),
                          Optional.empty(),
                          Map.of(),
                          Instant.parse("2026-12-12T18:05:00Z")));
                  throw new IllegalStateException("force rollback");
                }));

    assertEquals(
        0,
        jdbc.queryForObject(
            "SELECT count(*) FROM audit_events WHERE subject_id = ?", Integer.class, subjectId));
  }
}
