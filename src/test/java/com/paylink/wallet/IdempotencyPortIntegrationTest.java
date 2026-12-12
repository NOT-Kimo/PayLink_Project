package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.ClaimResult;
import com.paylink.wallet.api.IdempotencyPort;
import com.paylink.wallet.api.SavedResponse;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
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
class IdempotencyPortIntegrationTest {

  private static final byte[] TEST_SIGNING_KEY = new byte[32];

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private IdempotencyPort idempotency;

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
  void claimsFinishesAndReplaysIdempotentResponse() {
    UUID initiator = UUID.randomUUID();
    assertEquals(
        1,
        jdbc.update(
            """
            INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
            VALUES (?, 'CUSTOMER', 'Idempotency Fixture', '01000000099',
                    'idempotency.fixture@example.test', 'fixture')
            """,
            initiator));

    String operation = "PAYMENT_CREATE";
    String key = "client-key-1";
    String requestHash = "sha256:original";

    ClaimResult first = idempotency.claim(initiator, operation, key, requestHash);
    assertEquals(ClaimResult.Status.NEW, first.status());
    assertTrue(first.claimId().isPresent());
    UUID claimId = first.claimId().orElseThrow();

    ClaimResult conflict = idempotency.claim(initiator, operation, key, "sha256:different");
    assertEquals(ClaimResult.Status.CONFLICT, conflict.status());

    SavedResponse saved = new SavedResponse(201, "{\"paymentId\":\"saved-payment\"}");
    idempotency.finish(claimId, saved, Optional.empty());

    ClaimResult replay = idempotency.claim(initiator, operation, key, requestHash);
    assertEquals(ClaimResult.Status.REPLAY, replay.status());
    assertEquals(Optional.of(saved), replay.response());
  }
}
