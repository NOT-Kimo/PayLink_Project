package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@ActiveProfiles("local")
class WalletTopUpApiTest {

  private static final String FIXTURE_PASSWORD = "Demo-Only-K1!23";
  private static final String AGENT_EMAIL = "provision.agent@example.test";
  private static final String SUPPORT_EMAIL = "provision.support@example.test";
  private static final String PROVISIONED_PASSWORD = "Demo-Only-Provision!23";
  private static final byte[] TEST_SIGNING_KEY = SecureRandom.getSeed(32);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @LocalServerPort private int port;

  @Autowired private ObjectMapper objectMapper;

  @Autowired private JdbcTemplate jdbc;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
    registry.add("paylink.provisioning.enabled", () -> "true");
    registerProvisioningFixture(registry, 0, "AGENT", "Agent", "01000000031");
    registerProvisioningFixture(registry, 1, "SUPPORT", "Support", null);
  }

  private static void registerProvisioningFixture(
      DynamicPropertyRegistry registry, int index, String role, String label, String phone) {
    String prefix = "paylink.provisioning.accounts[" + index + "].";
    registry.add(prefix + "role", () -> role);
    registry.add(prefix + "display-name", () -> "Synthetic " + label);
    registry.add(prefix + "email", () -> "provision." + label.toLowerCase() + "@example.test");
    if (phone != null) {
      registry.add(prefix + "phone", () -> phone);
    }
    registry.add(prefix + "password", () -> PROVISIONED_PASSWORD);
  }

  @Test
  void customerWalletStartsAtZeroWithEmptyHistory() throws Exception {
    UUID accountId = registerCustomer("wallet.zero@example.test", "01000000061");
    String token = loginAccessToken("wallet.zero@example.test");

    HttpResponse<String> wallet = get("/api/v1/wallet", token);
    HttpResponse<String> history = get("/api/v1/wallet/transactions?page=0&size=20", token);

    assertEquals(200, wallet.statusCode(), wallet.body());
    JsonNode walletBody = objectMapper.readTree(wallet.body());
    JsonNode historyBody = objectMapper.readTree(history.body());
    assertAll(
        () ->
            assertEquals(walletIdFor(accountId).toString(), walletBody.path("walletId").asString()),
        () -> assertEquals("EGP", walletBody.path("currency").asString()),
        () -> assertEquals("0.00", walletBody.path("available").asString()),
        () -> assertEquals("0.00", walletBody.path("held").asString()),
        () -> assertEquals(200, history.statusCode(), history.body()),
        () -> assertEquals(0, historyBody.path("content").size()),
        () -> assertEquals(0, historyBody.path("totalElements").asLong()));
  }

  @Test
  void callerWithoutWalletCannotReadWalletOrHistory() throws Exception {
    String supportToken = loginAccessToken(SUPPORT_EMAIL, PROVISIONED_PASSWORD);

    HttpResponse<String> wallet = get("/api/v1/wallet", supportToken);
    HttpResponse<String> history = get("/api/v1/wallet/transactions", supportToken);

    assertAll(() -> assertForbidden(wallet), () -> assertForbidden(history));
  }

  @Test
  void approvedCardTopUpCreditsOnceLinksIdempotencyAndReplays() throws Exception {
    UUID accountId = registerCustomer("wallet.card-success@example.test", "01000000062");
    String token = loginAccessToken("wallet.card-success@example.test");
    Map<String, String> request = Map.of("amount", "500.00", "paymentToken", "demo-approved");

    HttpResponse<String> created =
        postTopUp("/api/v1/wallet/topups/card", token, "demo-01", request);
    assertEquals(201, created.statusCode(), created.body());
    JsonNode body = objectMapper.readTree(created.body());
    UUID topUpId = UUID.fromString(body.path("topUpId").asString());

    HttpResponse<String> replay =
        postTopUp("/api/v1/wallet/topups/card", token, "demo-01", request);
    assertEquals(201, replay.statusCode(), replay.body());
    JsonNode replayBody = objectMapper.readTree(replay.body());

    HttpResponse<String> wallet = get("/api/v1/wallet", token);
    HttpResponse<String> history = get("/api/v1/wallet/transactions?page=0&size=20", token);
    JsonNode historyBody = objectMapper.readTree(history.body());

    var topUp =
        jdbc.queryForMap(
            "SELECT wallet_id, initiated_by_account_id, method, external_reference, status "
                + "FROM wallet_topups WHERE id = ?",
            topUpId);
    UUID journalId =
        jdbc.queryForObject(
            "SELECT completed_transaction_id FROM wallet_topups WHERE id = ?", UUID.class, topUpId);
    assertNotNull(journalId);
    var audit = singleAuditRow("TOPUP_COMPLETED", topUpId);

    assertAll(
        () -> assertEquals(topUpId.toString(), replayBody.path("topUpId").asString()),
        () -> assertEquals("COMPLETED", body.path("status").asString()),
        () -> assertEquals("500.00", body.path("amount").asString()),
        () -> assertFalse(created.body().contains("demo-approved"), "Card token leaked"),
        () ->
            assertEquals(
                "500.00", objectMapper.readTree(wallet.body()).path("available").asString()),
        () -> assertEquals("0.00", objectMapper.readTree(wallet.body()).path("held").asString()),
        () -> assertEquals(1, historyBody.path("content").size()),
        () ->
            assertEquals(
                topUpId.toString(),
                historyBody.path("content").get(0).path("reference").asString()),
        () -> assertEquals("TOPUP", historyBody.path("content").get(0).path("type").asString()),
        () -> assertEquals("500.00", historyBody.path("content").get(0).path("amount").asString()),
        () -> assertFalse(historyBody.path("content").get(0).path("time").asString().isBlank()),
        () -> assertEquals(1, topUpCount(walletIdFor(accountId))),
        () -> assertEquals(1, journalCount(topUpId)),
        () -> assertEquals(2, entryCount(topUpId)),
        () -> assertEquals(new BigDecimal("500.00"), availableBalance(walletIdFor(accountId))),
        () -> assertEquals("CARD", topUp.get("method")),
        () -> assertEquals("COMPLETED", topUp.get("status")),
        () -> assertEquals(accountId, topUp.get("initiated_by_account_id")),
        () -> assertNull(topUp.get("external_reference")),
        () -> assertEquals(topUpId, idempotencyTopUpId(accountId)),
        () -> assertEquals("CUSTOMER", audit.get("actor_type")),
        () -> assertEquals(accountId, audit.get("actor_account_id")),
        () -> assertEquals(journalId, audit.get("ledger_transaction_id")),
        () -> assertTrue(audit.get("metadata").toString().contains("500.00")));
  }

  @Test
  void sameKeyWithDifferentAmountConflictsAndPostsNothingMore() throws Exception {
    UUID accountId = registerCustomer("wallet.card-conflict@example.test", "01000000063");
    String token = loginAccessToken("wallet.card-conflict@example.test");

    HttpResponse<String> created =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            "conflict-01",
            Map.of("amount", "500.00", "paymentToken", "demo-approved"));
    HttpResponse<String> conflict =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            "conflict-01",
            Map.of("amount", "501.00", "paymentToken", "demo-approved"));

    assertEquals(201, created.statusCode(), created.body());
    assertEquals(409, conflict.statusCode(), conflict.body());
    assertAll(
        () ->
            assertEquals(
                "IDEMPOTENCY_CONFLICT",
                objectMapper.readTree(conflict.body()).path("code").asString()),
        () -> assertEquals(new BigDecimal("500.00"), availableBalance(walletIdFor(accountId))),
        () -> assertEquals(1, topUpCount(walletIdFor(accountId))));
  }

  @Test
  void declinedCardTopUpPostsNothingAndReplaysDecline() throws Exception {
    UUID accountId = registerCustomer("wallet.card-declined@example.test", "01000000064");
    String token = loginAccessToken("wallet.card-declined@example.test");
    Map<String, String> request = Map.of("amount", "500.00", "paymentToken", "demo-declined");

    HttpResponse<String> declined =
        postTopUp("/api/v1/wallet/topups/card", token, "decline-01", request);
    HttpResponse<String> replay =
        postTopUp("/api/v1/wallet/topups/card", token, "decline-01", request);

    assertAll(
        () -> assertDeclined(declined),
        () -> assertDeclined(replay),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), availableBalance(walletIdFor(accountId))),
        () -> assertEquals(0, topUpCount(walletIdFor(accountId))),
        () -> assertEquals(0, ledgerTransactionCount(walletIdFor(accountId))),
        () -> assertEquals(0, auditCountByActor(accountId, "TOPUP_COMPLETED")));
  }

  @Test
  void invalidCardTopUpInputsReturn400AndPostNothing() throws Exception {
    UUID accountId = registerCustomer("wallet.card-invalid@example.test", "01000000065");
    String token = loginAccessToken("wallet.card-invalid@example.test");

    HttpResponse<String> missingAmount =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            "invalid-01",
            Map.of("paymentToken", "demo-approved"));
    HttpResponse<String> negativeAmount =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            "invalid-02",
            Map.of("amount", "-5.00", "paymentToken", "demo-approved"));
    HttpResponse<String> zeroAmount =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            "invalid-03",
            Map.of("amount", "0.00", "paymentToken", "demo-approved"));
    HttpResponse<String> nonNumericAmount =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            "invalid-04",
            Map.of("amount", "abc", "paymentToken", "demo-approved"));
    HttpResponse<String> missingKey =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            null,
            Map.of("amount", "500.00", "paymentToken", "demo-approved"));
    HttpResponse<String> unknownToken =
        postTopUp(
            "/api/v1/wallet/topups/card",
            token,
            "invalid-05",
            Map.of("amount", "500.00", "paymentToken", "unknown-token"));

    assertAll(
        () -> assertValidationError(missingAmount),
        () -> assertValidationError(negativeAmount),
        () -> assertValidationError(zeroAmount),
        () -> assertValidationError(nonNumericAmount),
        () -> assertValidationError(missingKey),
        () -> assertValidationError(unknownToken),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), availableBalance(walletIdFor(accountId))),
        () -> assertEquals(0, topUpCount(walletIdFor(accountId))));
  }

  @Test
  void agentCashTopUpCreditsCustomerOnlyAndReplays() throws Exception {
    UUID agentId = accountIdFor(AGENT_EMAIL);
    String agentToken = loginAccessToken(AGENT_EMAIL, PROVISIONED_PASSWORD);
    UUID customerId = registerCustomer("wallet.agent-cash@example.test", "01000000066");
    String customerToken = loginAccessToken("wallet.agent-cash@example.test");
    String path = "/api/v1/agent/customers/" + customerId + "/topups/cash";
    Map<String, String> request = Map.of("amount", "100.00");

    HttpResponse<String> created = postTopUp(path, agentToken, "demo-01", request);
    assertEquals(201, created.statusCode(), created.body());
    JsonNode body = objectMapper.readTree(created.body());
    UUID topUpId = UUID.fromString(body.path("topUpId").asString());

    HttpResponse<String> replay = postTopUp(path, agentToken, "demo-01", request);
    assertEquals(201, replay.statusCode(), replay.body());

    var topUp =
        jdbc.queryForMap(
            "SELECT wallet_id, initiated_by_account_id, method, status FROM wallet_topups WHERE id = ?",
            topUpId);
    var audit = singleAuditRow("TOPUP_COMPLETED", topUpId);

    assertAll(
        () ->
            assertEquals(
                topUpId.toString(),
                objectMapper.readTree(replay.body()).path("topUpId").asString()),
        () -> assertEquals("100.00", body.path("amount").asString()),
        () -> assertEquals("COMPLETED", body.path("status").asString()),
        () -> assertEquals(new BigDecimal("100.00"), availableBalance(walletIdFor(customerId))),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), availableBalance(walletIdFor(agentId))),
        () -> assertEquals(1, topUpCount(walletIdFor(customerId))),
        () -> assertEquals(walletIdFor(customerId), topUp.get("wallet_id")),
        () -> assertEquals(agentId, topUp.get("initiated_by_account_id")),
        () -> assertEquals("CASH", topUp.get("method")),
        () -> assertEquals(availableFor(customerToken), "100.00"),
        () -> assertEquals("AGENT", audit.get("actor_type")),
        () -> assertEquals(agentId, audit.get("actor_account_id")));
  }

  private String availableFor(String customerToken) throws Exception {
    return objectMapper
        .readTree(get("/api/v1/wallet", customerToken).body())
        .path("available")
        .asString();
  }

  @Test
  void customerCannotCallAgentCashTopUp() throws Exception {
    registerCustomer("wallet.agent-caller@example.test", "01000000067");
    String customerToken = loginAccessToken("wallet.agent-caller@example.test");
    UUID targetId = registerCustomer("wallet.agent-target@example.test", "01000000068");

    HttpResponse<String> response =
        postTopUp(
            "/api/v1/agent/customers/" + targetId + "/topups/cash",
            customerToken,
            "agent-cash-403",
            Map.of("amount", "100.00"));

    assertAll(
        () -> assertForbidden(response),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), availableBalance(walletIdFor(targetId))),
        () -> assertEquals(0, topUpCount(walletIdFor(targetId))));
  }

  @Test
  void agentCannotUseCardTopUpEndpoint() throws Exception {
    UUID agentId = accountIdFor(AGENT_EMAIL);
    String agentToken = loginAccessToken(AGENT_EMAIL, PROVISIONED_PASSWORD);

    HttpResponse<String> response =
        postTopUp(
            "/api/v1/wallet/topups/card",
            agentToken,
            "agent-card-403",
            Map.of("amount", "500.00", "paymentToken", "demo-approved"));

    assertAll(
        () -> assertForbidden(response),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), availableBalance(walletIdFor(agentId))),
        () -> assertEquals(0, initiatedTopUpCount(agentId)));
  }

  @Test
  void agentCashTopUpToDisabledOrBlockedCustomerReturns404() throws Exception {
    UUID agentId = accountIdFor(AGENT_EMAIL);
    String agentToken = loginAccessToken(AGENT_EMAIL, PROVISIONED_PASSWORD);

    UUID disabledId = registerCustomer("wallet.agent-disabled@example.test", "01000000069");
    assertEquals(
        1, jdbc.update("UPDATE accounts SET status = 'DISABLED' WHERE id = ?", disabledId));

    UUID blockedId = registerCustomer("wallet.agent-blocked@example.test", "01000000070");
    assertEquals(
        1,
        jdbc.update(
            """
            UPDATE accounts
            SET is_blocked = TRUE,
                block_source = 'MANUAL',
                block_reason_code = 'MANUAL_REVIEW',
                block_reason = 'Manual review',
                blocked_by_account_id = ?,
                blocked_at = CURRENT_TIMESTAMP,
                blocked_until = NULL
            WHERE id = ?
            """,
            agentId,
            blockedId));

    HttpResponse<String> toDisabled =
        postTopUp(
            "/api/v1/agent/customers/" + disabledId + "/topups/cash",
            agentToken,
            "agent-disabled-404",
            Map.of("amount", "100.00"));
    HttpResponse<String> toBlocked =
        postTopUp(
            "/api/v1/agent/customers/" + blockedId + "/topups/cash",
            agentToken,
            "agent-blocked-404",
            Map.of("amount", "100.00"));

    assertAll(
        () -> assertEquals(404, toDisabled.statusCode(), toDisabled.body()),
        () -> assertEquals(404, toBlocked.statusCode(), toBlocked.body()),
        () ->
            assertEquals(
                "NOT_FOUND", objectMapper.readTree(toDisabled.body()).path("code").asString()),
        () ->
            assertEquals(
                "NOT_FOUND", objectMapper.readTree(toBlocked.body()).path("code").asString()),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), availableBalance(walletIdFor(disabledId))),
        () -> assertEquals(BigDecimal.ZERO.setScale(2), availableBalance(walletIdFor(blockedId))),
        () -> assertEquals(0, topUpCount(walletIdFor(disabledId))),
        () -> assertEquals(0, topUpCount(walletIdFor(blockedId))));
  }

  @Test
  void agentCashTopUpToUnknownCustomerReturns404() throws Exception {
    String agentToken = loginAccessToken(AGENT_EMAIL, PROVISIONED_PASSWORD);
    UUID unknownId = UUID.randomUUID();

    HttpResponse<String> response =
        postTopUp(
            "/api/v1/agent/customers/" + unknownId + "/topups/cash",
            agentToken,
            "agent-unknown-404",
            Map.of("amount", "100.00"));

    assertEquals(404, response.statusCode(), response.body());
    assertEquals("NOT_FOUND", objectMapper.readTree(response.body()).path("code").asString());
  }

  private void assertForbidden(HttpResponse<String> response) throws Exception {
    assertEquals(403, response.statusCode(), response.body());
    assertEquals("FORBIDDEN", objectMapper.readTree(response.body()).path("code").asString());
  }

  private void assertDeclined(HttpResponse<String> response) throws Exception {
    assertEquals(422, response.statusCode(), response.body());
    assertEquals("TOPUP_DECLINED", objectMapper.readTree(response.body()).path("code").asString());
  }

  private void assertValidationError(HttpResponse<String> response) throws Exception {
    assertEquals(400, response.statusCode(), response.body());
    assertEquals(
        "VALIDATION_ERROR", objectMapper.readTree(response.body()).path("code").asString());
  }

  private UUID registerCustomer(String email, String phone) throws Exception {
    HttpResponse<String> response =
        postJson(
            "/api/v1/auth/register",
            Map.of(
                "displayName",
                "Wallet Fixture",
                "email",
                email,
                "phone",
                phone,
                "password",
                FIXTURE_PASSWORD));
    assertEquals(201, response.statusCode(), response.body());
    return UUID.fromString(objectMapper.readTree(response.body()).path("accountId").asString());
  }

  private String loginAccessToken(String email) throws Exception {
    return loginAccessToken(email, FIXTURE_PASSWORD);
  }

  private String loginAccessToken(String email, String password) throws Exception {
    HttpResponse<String> response =
        postJson("/api/v1/auth/login", Map.of("email", email, "password", password));
    assertEquals(200, response.statusCode(), response.body());
    return objectMapper.readTree(response.body()).required("accessToken").asString();
  }

  private UUID accountIdFor(String email) {
    return jdbc.queryForObject("SELECT id FROM accounts WHERE email = ?", UUID.class, email);
  }

  private UUID walletIdFor(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT id FROM wallets WHERE owner_account_id = ?", UUID.class, accountId);
  }

  private BigDecimal availableBalance(UUID walletId) {
    return jdbc.queryForObject(
            """
            SELECT COALESCE(SUM(CASE WHEN e.entry_side = 'CREDIT' THEN e.amount ELSE -e.amount END), 0)
            FROM ledger_entries e
            JOIN ledger_accounts la ON la.id = e.ledger_account_id
            WHERE la.wallet_id = ? AND la.account_kind = 'WALLET_AVAILABLE'
            """,
            BigDecimal.class,
            walletId)
        .setScale(2);
  }

  private int topUpCount(UUID walletId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM wallet_topups WHERE wallet_id = ?", Integer.class, walletId);
  }

  private int initiatedTopUpCount(UUID initiatorId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM wallet_topups WHERE initiated_by_account_id = ?",
        Integer.class,
        initiatorId);
  }

  private int journalCount(UUID topUpId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM ledger_transactions WHERE topup_id = ?", Integer.class, topUpId);
  }

  private int ledgerTransactionCount(UUID walletId) {
    return jdbc.queryForObject(
        """
        SELECT count(DISTINCT t.id)
        FROM ledger_transactions t
        JOIN ledger_entries e ON e.transaction_id = t.id
        JOIN ledger_accounts la ON la.id = e.ledger_account_id
        WHERE la.wallet_id = ? AND t.topup_id IS NOT NULL
        """,
        Integer.class,
        walletId);
  }

  private int entryCount(UUID topUpId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM ledger_entries e
        JOIN ledger_transactions t ON t.id = e.transaction_id
        WHERE t.topup_id = ?
        """,
        Integer.class,
        topUpId);
  }

  private UUID idempotencyTopUpId(UUID initiatorId) {
    return jdbc.queryForObject(
        """
        SELECT topup_id FROM idempotency_records
        WHERE initiator_account_id = ? AND operation = 'CARD_TOPUP' AND idempotency_key = 'demo-01'
        """,
        UUID.class,
        initiatorId);
  }

  private int auditCountByActor(UUID actorId, String action) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE actor_account_id = ? AND action = ?",
        Integer.class,
        actorId,
        action);
  }

  private Map<String, Object> singleAuditRow(String action, UUID subjectId) {
    return jdbc.queryForMap(
        """
        SELECT actor_type, actor_account_id, ledger_transaction_id, metadata::text AS metadata
        FROM audit_events
        WHERE action = ? AND subject_id = ?
        """,
        action,
        subjectId);
  }

  private HttpResponse<String> get(String path, String token) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token)
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build();
    return send(request);
  }

  private HttpResponse<String> postTopUp(
      String path, String token, String idempotencyKey, Map<String, String> requestBody)
      throws IOException, InterruptedException {
    String body = objectMapper.writeValueAsString(requestBody);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(10))
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    return send(request.build());
  }

  private HttpResponse<String> postJson(String path, Map<String, String> requestBody)
      throws IOException, InterruptedException {
    String body = objectMapper.writeValueAsString(requestBody);
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(10))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    return send(request);
  }

  private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }
}
