package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.ClaimResult;
import com.paylink.wallet.api.IdempotencyPort;
import com.paylink.wallet.api.SavedResponse;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
class IdempotencyPortIntegrationTest {

  private static final byte[] TEST_SIGNING_KEY = new byte[32];

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private IdempotencyPort idempotency;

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

  @Test
  void committedUnfinishedClaimIsInProgressUntilFinishedThenReplays() {
    UUID initiator = UUID.randomUUID();
    assertEquals(
        1,
        jdbc.update(
            """
            INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
            VALUES (?, 'CUSTOMER', 'In Progress Idempotency Fixture', '01000000097',
                    'in.progress.idempotency.fixture@example.test', 'fixture')
            """,
            initiator));

    String operation = "PAYMENT_CREATE";
    String key = "in-progress-key";
    String requestHash = "sha256:in-progress";
    ClaimResult first = idempotency.claim(initiator, operation, key, requestHash);
    assertEquals(ClaimResult.Status.NEW, first.status());
    UUID claimId = first.claimId().orElseThrow();

    // Calling the port directly commits the CLAIMED row (no outer transaction).
    ClaimResult retry = idempotency.claim(initiator, operation, key, requestHash);
    assertEquals(ClaimResult.Status.IN_PROGRESS, retry.status());
    assertTrue(retry.claimId().isEmpty());
    assertTrue(retry.response().isEmpty());

    SavedResponse saved = new SavedResponse(201, "{\"paymentId\":\"finished-after-in-progress\"}");
    idempotency.finish(claimId, saved, Optional.empty());

    ClaimResult replay = idempotency.claim(initiator, operation, key, requestHash);
    assertEquals(ClaimResult.Status.REPLAY, replay.status());
    assertEquals(Optional.of(saved), replay.response());
  }

  @Test
  void waitsForConcurrentSameIntentClaimAndReplaysSavedResponse() throws Exception {
    UUID initiator = UUID.randomUUID();
    assertEquals(
        1,
        jdbc.update(
            """
            INSERT INTO accounts (id, account_type, display_name, phone, email, password_hash)
            VALUES (?, 'CUSTOMER', 'Concurrent Idempotency Fixture', '01000000098',
                    'concurrent.idempotency.fixture@example.test', 'fixture')
            """,
            initiator));

    String operation = "PAYMENT_CREATE";
    String key = "concurrent-key";
    String requestHash = "sha256:concurrent";
    SavedResponse saved = new SavedResponse(201, "{\"paymentId\":\"winner\"}");
    CountDownLatch firstClaimed = new CountDownLatch(1);
    CountDownLatch allowFinish = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<ClaimResult> winner =
          executor.submit(
              () ->
                  new TransactionTemplate(transactionManager)
                      .execute(
                          status -> {
                            ClaimResult claim =
                                idempotency.claim(initiator, operation, key, requestHash);
                            assertEquals(ClaimResult.Status.NEW, claim.status());
                            firstClaimed.countDown();
                            await(allowFinish);
                            idempotency.finish(
                                claim.claimId().orElseThrow(), saved, Optional.empty());
                            return claim;
                          }));

      assertTrue(firstClaimed.await(10, TimeUnit.SECONDS));

      Future<ClaimResult> loser =
          executor.submit(() -> idempotency.claim(initiator, operation, key, requestHash));
      Thread.sleep(300);
      assertFalse(loser.isDone(), "Concurrent claim must wait for the first saved response");
      allowFinish.countDown();

      ClaimResult replay = loser.get(10, TimeUnit.SECONDS);
      assertEquals(ClaimResult.Status.REPLAY, replay.status());
      assertEquals(Optional.of(saved), replay.response());
      assertEquals(ClaimResult.Status.NEW, winner.get(10, TimeUnit.SECONDS).status());
    } finally {
      allowFinish.countDown();
      executor.shutdownNow();
    }

    assertEquals(
        1,
        jdbc.queryForObject(
            """
            SELECT count(*) FROM idempotency_records
            WHERE initiator_account_id = ? AND operation = ? AND idempotency_key = ?
            """,
            Integer.class,
            initiator,
            operation,
            key));
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Timed out waiting for concurrent test step");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(
          "Interrupted while waiting for concurrent test step", exception);
    }
  }
}
