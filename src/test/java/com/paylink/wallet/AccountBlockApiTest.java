package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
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
class AccountBlockApiTest {

  private static final String FIXTURE_PASSWORD = "Demo-Only-K1!23";
  private static final String SUPPORT_EMAIL = "provision.support@example.test";
  private static final String SUPPORT_PASSWORD = "Demo-Only-Provision!23";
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
    String prefix = "paylink.provisioning.accounts[0].";
    registry.add(prefix + "role", () -> "SUPPORT");
    registry.add(prefix + "display-name", () -> "Synthetic Support");
    registry.add(prefix + "email", () -> SUPPORT_EMAIL);
    registry.add(prefix + "password", () -> SUPPORT_PASSWORD);
  }

  @Test
  void supportBlocksCustomerAndExistingTokenStopsWorking() throws Exception {
    UUID accountId = registerCustomer("block.target@example.test", "01000000051");
    String customerToken = loginAccessToken("block.target@example.test", FIXTURE_PASSWORD);
    assertEquals(200, browseBillers(customerToken).statusCode());

    UUID supportId = accountIdFor(SUPPORT_EMAIL);
    String supportToken = loginAccessToken(SUPPORT_EMAIL, SUPPORT_PASSWORD);
    HttpResponse<String> response =
        postAccountAction(
            supportToken, accountId, "block", Map.of("reason", "Manual review"), "block-1");

    assertEquals(200, response.statusCode(), response.body());
    JsonNode body = objectMapper.readTree(response.body());
    assertAll(
        () -> assertEquals(accountId.toString(), body.path("accountId").asString()),
        () -> assertEquals(true, body.path("blocked").asBoolean()),
        () -> assertEquals("MANUAL", body.path("blockSource").asString()),
        () -> assertEquals("MANUAL_REVIEW", body.path("blockReasonCode").asString()),
        () -> assertTrue(isMissingOrNull(body.path("blockedUntil"))));

    var account = jdbc.queryForMap("SELECT * FROM accounts WHERE id = ?", accountId);
    assertAll(
        () -> assertEquals(true, account.get("is_blocked")),
        () -> assertEquals("MANUAL", account.get("block_source")),
        () -> assertEquals("MANUAL_REVIEW", account.get("block_reason_code")),
        () -> assertEquals("Manual review", account.get("block_reason")),
        () -> assertEquals(supportId, account.get("blocked_by_account_id")),
        () -> assertNotNull(account.get("blocked_at")),
        () -> assertNull(account.get("blocked_until")));

    HttpResponse<String> afterBlock = browseBillers(customerToken);
    assertEquals(403, afterBlock.statusCode(), afterBlock.body());
    assertEquals(
        "ACCOUNT_BLOCKED", objectMapper.readTree(afterBlock.body()).path("code").asString());

    var audit = singleAuditRow(accountId, "ACCOUNT_BLOCKED");
    assertAll(
        () -> assertEquals("SUPPORT", audit.get("actor_type")),
        () -> assertEquals(supportId, audit.get("actor_account_id")),
        () -> assertEquals("ACCOUNT", audit.get("subject_type")),
        () -> assertEquals("Manual review", audit.get("reason")),
        () -> assertEquals("block-1", audit.get("correlation_id")),
        () -> assertTrue(audit.get("metadata").toString().contains("\"MANUAL\"")),
        () -> assertTrue(audit.get("metadata").toString().contains("\"NONE\"")),
        () -> assertNotNull(audit.get("occurred_at")));
  }

  @Test
  void supportUnblocksManuallyBlockedCustomerAndTokenWorksAgain() throws Exception {
    UUID accountId = registerCustomer("unblock.target@example.test", "01000000052");
    String customerToken = loginAccessToken("unblock.target@example.test", FIXTURE_PASSWORD);
    UUID supportId = accountIdFor(SUPPORT_EMAIL);
    String supportToken = loginAccessToken(SUPPORT_EMAIL, SUPPORT_PASSWORD);
    assertEquals(
        200,
        postAccountAction(supportToken, accountId, "block", Map.of("reason", "Manual review"), null)
            .statusCode());
    assertEquals(403, browseBillers(customerToken).statusCode());

    HttpResponse<String> response =
        postAccountAction(
            supportToken, accountId, "unblock", Map.of("reason", "Review cleared"), "unblock-1");

    assertEquals(200, response.statusCode(), response.body());
    JsonNode body = objectMapper.readTree(response.body());
    assertAll(
        () -> assertEquals(accountId.toString(), body.path("accountId").asString()),
        () -> assertEquals(false, body.path("blocked").asBoolean()),
        () -> assertTrue(isMissingOrNull(body.path("blockSource"))),
        () -> assertTrue(isMissingOrNull(body.path("blockedUntil"))));

    var account = jdbc.queryForMap("SELECT * FROM accounts WHERE id = ?", accountId);
    assertAll(
        () -> assertEquals(false, account.get("is_blocked")),
        () -> assertNull(account.get("block_source")),
        () -> assertNull(account.get("block_reason")),
        () -> assertEquals(200, browseBillers(customerToken).statusCode()));

    var audit = singleAuditRow(accountId, "ACCOUNT_UNBLOCKED");
    assertAll(
        () -> assertEquals("SUPPORT", audit.get("actor_type")),
        () -> assertEquals(supportId, audit.get("actor_account_id")),
        () -> assertEquals("Review cleared", audit.get("reason")),
        () -> assertEquals("unblock-1", audit.get("correlation_id")),
        () -> assertTrue(audit.get("metadata").toString().contains("\"MANUAL\"")),
        () -> assertTrue(audit.get("metadata").toString().contains("\"NONE\"")));
  }

  @Test
  void missingOrBlankReasonIsRejected() throws Exception {
    UUID accountId = registerCustomer("block.no-reason@example.test", "01000000053");
    String supportToken = loginAccessToken(SUPPORT_EMAIL, SUPPORT_PASSWORD);

    HttpResponse<String> blockWithoutReason =
        postAccountAction(supportToken, accountId, "block", Map.of(), null);
    HttpResponse<String> blockWithBlankReason =
        postAccountAction(supportToken, accountId, "block", Map.of("reason", "   "), null);
    HttpResponse<String> unblockWithoutReason =
        postAccountAction(supportToken, accountId, "unblock", Map.of(), null);
    HttpResponse<String> unblockWithBlankReason =
        postAccountAction(supportToken, accountId, "unblock", Map.of("reason", ""), null);

    assertAll(
        () -> assertValidationError(blockWithoutReason),
        () -> assertValidationError(blockWithBlankReason),
        () -> assertValidationError(unblockWithoutReason),
        () -> assertValidationError(unblockWithBlankReason),
        () -> assertEquals(false, isBlocked(accountId)),
        () -> assertEquals(0, auditCount(accountId)));
  }

  @Test
  void unknownAccountReturnsNotFound() throws Exception {
    UUID unknownId = UUID.randomUUID();
    String supportToken = loginAccessToken(SUPPORT_EMAIL, SUPPORT_PASSWORD);

    HttpResponse<String> block =
        postAccountAction(
            supportToken, unknownId, "block", Map.of("reason", "Manual review"), null);
    HttpResponse<String> unblock =
        postAccountAction(
            supportToken, unknownId, "unblock", Map.of("reason", "Review cleared"), null);

    assertAll(
        () -> assertNotFound(block),
        () -> assertNotFound(unblock),
        () -> assertEquals(0, auditCount(unknownId)));
  }

  @Test
  void customerRoleCannotBlockAccount() throws Exception {
    registerCustomer("block.caller@example.test", "01000000054");
    String customerToken = loginAccessToken("block.caller@example.test", FIXTURE_PASSWORD);
    UUID targetId = registerCustomer("block.victim@example.test", "01000000055");

    HttpResponse<String> response =
        postAccountAction(
            customerToken, targetId, "block", Map.of("reason", "Manual review"), null);

    assertEquals(403, response.statusCode(), response.body());
    assertAll(
        () ->
            assertEquals(
                "FORBIDDEN", objectMapper.readTree(response.body()).path("code").asString()),
        () -> assertEquals(false, isBlocked(targetId)),
        () -> assertEquals(0, auditCount(targetId)));
  }

  @Test
  void unblockDoesNotRemoveActiveVelocityBlock() throws Exception {
    UUID accountId = registerCustomer("unblock.velocity@example.test", "01000000056");
    assertEquals(
        1,
        jdbc.update(
            """
            UPDATE accounts
            SET is_blocked = TRUE,
                block_source = 'VELOCITY',
                block_reason_code = 'VELOCITY_LIMIT',
                blocked_at = CURRENT_TIMESTAMP - INTERVAL '1 minute',
                blocked_until = CURRENT_TIMESTAMP + INTERVAL '1 hour'
            WHERE id = ?
            """,
            accountId));
    Object blockedUntilBefore =
        jdbc.queryForObject(
            "SELECT blocked_until FROM accounts WHERE id = ?", Object.class, accountId);
    String supportToken = loginAccessToken(SUPPORT_EMAIL, SUPPORT_PASSWORD);

    HttpResponse<String> response =
        postAccountAction(
            supportToken, accountId, "unblock", Map.of("reason", "Review cleared"), null);

    assertEquals(200, response.statusCode(), response.body());
    JsonNode body = objectMapper.readTree(response.body());
    var account = jdbc.queryForMap("SELECT * FROM accounts WHERE id = ?", accountId);
    assertAll(
        () -> assertEquals(true, body.path("blocked").asBoolean()),
        () -> assertEquals("VELOCITY", body.path("blockSource").asString()),
        () -> assertEquals("VELOCITY_LIMIT", body.path("blockReasonCode").asString()),
        () -> assertEquals("VELOCITY", account.get("block_source")),
        () -> assertEquals(blockedUntilBefore, account.get("blocked_until")),
        () -> assertEquals(0, auditCount(accountId, "ACCOUNT_UNBLOCKED")));
  }

  @Test
  void manualBlockAfterExpiredVelocityBlockIsIndefinite() throws Exception {
    UUID accountId = registerCustomer("block.after-velocity@example.test", "01000000057");
    assertEquals(
        1,
        jdbc.update(
            """
            UPDATE accounts
            SET is_blocked = TRUE,
                block_source = 'VELOCITY',
                block_reason_code = 'VELOCITY_LIMIT',
                blocked_at = CURRENT_TIMESTAMP - INTERVAL '2 hours',
                blocked_until = CURRENT_TIMESTAMP - INTERVAL '1 hour'
            WHERE id = ?
            """,
            accountId));
    String supportToken = loginAccessToken(SUPPORT_EMAIL, SUPPORT_PASSWORD);

    HttpResponse<String> response =
        postAccountAction(
            supportToken, accountId, "block", Map.of("reason", "Manual review"), null);

    assertEquals(200, response.statusCode(), response.body());
    var account = jdbc.queryForMap("SELECT * FROM accounts WHERE id = ?", accountId);
    assertAll(
        () -> assertEquals("MANUAL", account.get("block_source")),
        () -> assertNull(account.get("blocked_until")));

    HttpResponse<String> login =
        postJson(
            "/api/v1/auth/login",
            Map.of("email", "block.after-velocity@example.test", "password", FIXTURE_PASSWORD));
    assertEquals(403, login.statusCode(), login.body());
    assertEquals("ACCOUNT_BLOCKED", objectMapper.readTree(login.body()).path("code").asString());
  }

  private static boolean isMissingOrNull(JsonNode node) {
    return node.isMissingNode() || node.isNull();
  }

  private void assertValidationError(HttpResponse<String> response) throws Exception {
    assertEquals(400, response.statusCode(), response.body());
    assertEquals(
        "VALIDATION_ERROR", objectMapper.readTree(response.body()).path("code").asString());
  }

  private void assertNotFound(HttpResponse<String> response) throws Exception {
    assertEquals(404, response.statusCode(), response.body());
    assertEquals("NOT_FOUND", objectMapper.readTree(response.body()).path("code").asString());
  }

  private UUID registerCustomer(String email, String phone) throws Exception {
    HttpResponse<String> response =
        postJson(
            "/api/v1/auth/register",
            Map.of(
                "displayName",
                "Block Fixture",
                "email",
                email,
                "phone",
                phone,
                "password",
                FIXTURE_PASSWORD));
    assertEquals(201, response.statusCode(), response.body());
    return UUID.fromString(objectMapper.readTree(response.body()).path("accountId").asString());
  }

  private UUID accountIdFor(String email) {
    return jdbc.queryForObject("SELECT id FROM accounts WHERE email = ?", UUID.class, email);
  }

  private boolean isBlocked(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT is_blocked FROM accounts WHERE id = ?", Boolean.class, accountId);
  }

  private int auditCount(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE subject_id = ?", Integer.class, accountId);
  }

  private int auditCount(UUID accountId, String action) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE subject_id = ? AND action = ?",
        Integer.class,
        accountId,
        action);
  }

  private Map<String, Object> singleAuditRow(UUID accountId, String action) {
    return jdbc.queryForMap(
        """
        SELECT actor_type, actor_account_id, subject_type, reason, correlation_id,
               metadata::text AS metadata, occurred_at
        FROM audit_events
        WHERE subject_id = ? AND action = ?
        """,
        accountId,
        action);
  }

  private String loginAccessToken(String email, String password) throws Exception {
    HttpResponse<String> response =
        postJson("/api/v1/auth/login", Map.of("email", email, "password", password));
    assertEquals(200, response.statusCode(), response.body());
    return objectMapper.readTree(response.body()).required("accessToken").asString();
  }

  private HttpResponse<String> browseBillers(String token) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/billers"))
            .header("Authorization", "Bearer " + token)
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build();
    return send(request);
  }

  private HttpResponse<String> postAccountAction(
      String token,
      UUID accountId,
      String action,
      Map<String, String> requestBody,
      String correlationId)
      throws IOException, InterruptedException {
    String body = objectMapper.writeValueAsString(requestBody);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://localhost:"
                        + port
                        + "/api/v1/support/accounts/"
                        + accountId
                        + "/"
                        + action))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(10))
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    if (correlationId != null) {
      request.header("X-Correlation-Id", correlationId);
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
