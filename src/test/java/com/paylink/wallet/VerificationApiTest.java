package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
class VerificationApiTest {

  private static final String FIXTURE_PASSWORD = "Demo-Only-K1!23";
  private static final String PROVISIONED_AGENT_PASSWORD = "Demo-Only-Provision!23";
  private static final String VALID_MOCK_ID = "demo-verified-id";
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
    registry.add(prefix + "role", () -> "AGENT");
    registry.add(prefix + "display-name", () -> "Synthetic Agent");
    registry.add(prefix + "email", () -> "provision.agent@example.test");
    registry.add(prefix + "phone", () -> "01000000031");
    registry.add(prefix + "password", () -> PROVISIONED_AGENT_PASSWORD);
  }

  @Test
  void successfulMockVerificationUpgradesBasicCustomerAndWritesAudit() throws Exception {
    UUID accountId = registerCustomer("verify.success@example.test", "01000000041");
    String token = loginAccessToken("verify.success@example.test", FIXTURE_PASSWORD);

    HttpResponse<String> response =
        postVerification(token, Map.of("mockId", VALID_MOCK_ID), "verification-success-1");

    assertEquals(200, response.statusCode(), response.body());
    JsonNode body = objectMapper.readTree(response.body());
    assertAll(
        () -> assertEquals(accountId.toString(), body.path("accountId").asString()),
        () -> assertEquals("VERIFIED", body.path("verificationLevel").asString()),
        () -> assertFalse(response.body().contains(VALID_MOCK_ID), "Fixture value leaked"),
        () -> assertEquals("VERIFIED", verificationLevel(accountId)),
        () -> assertEquals(1, walletCount(accountId)));

    var audit =
        jdbc.queryForMap(
            """
            SELECT actor_type, actor_account_id, action, subject_type, reason,
                   correlation_id, metadata::text AS metadata, occurred_at
            FROM audit_events
            WHERE subject_id = ? AND action = 'ACCOUNT_VERIFIED'
            """,
            accountId);
    assertAll(
        () -> assertEquals("CUSTOMER", audit.get("actor_type")),
        () -> assertEquals(accountId, audit.get("actor_account_id")),
        () -> assertEquals("ACCOUNT", audit.get("subject_type")),
        () -> assertEquals("Mock identity fixture", audit.get("reason")),
        () -> assertEquals("verification-success-1", audit.get("correlation_id")),
        () ->
            assertFalse(
                audit.get("metadata").toString().contains(VALID_MOCK_ID),
                "Fixture value stored in audit metadata"),
        () -> assertTrue(audit.get("metadata").toString().contains("\"BASIC\"")),
        () -> assertTrue(audit.get("metadata").toString().contains("\"VERIFIED\"")),
        () -> assertNotNull(audit.get("occurred_at")));
  }

  @Test
  void invalidOrMissingMockIdIsRejectedAndLeavesAccountBasic() throws Exception {
    UUID accountId = registerCustomer("verify.invalid@example.test", "01000000042");
    String token = loginAccessToken("verify.invalid@example.test", FIXTURE_PASSWORD);

    HttpResponse<String> wrongFixture =
        postVerification(token, Map.of("mockId", "demo-invalid-id"), null);
    HttpResponse<String> missingFixture = postVerification(token, Map.of(), null);

    assertAll(
        () -> assertValidationError(wrongFixture),
        () -> assertValidationError(missingFixture),
        () -> assertEquals("BASIC", verificationLevel(accountId)),
        () -> assertEquals(0, verificationAuditCount(accountId)));
  }

  @Test
  void alreadyVerifiedCustomerIsRejected() throws Exception {
    UUID accountId = registerCustomer("verify.already@example.test", "01000000043");
    assertEquals(
        1,
        jdbc.update("UPDATE accounts SET verification_level = 'VERIFIED' WHERE id = ?", accountId));
    String token = loginAccessToken("verify.already@example.test", FIXTURE_PASSWORD);

    HttpResponse<String> response = postVerification(token, Map.of("mockId", VALID_MOCK_ID), null);

    assertEquals(400, response.statusCode(), response.body());
    JsonNode error = objectMapper.readTree(response.body());
    assertAll(
        () -> assertEquals("ALREADY_VERIFIED", error.path("code").asString()),
        () -> assertEquals("Customer is already verified", error.path("message").asString()),
        () -> assertEquals("VERIFIED", verificationLevel(accountId)),
        () -> assertEquals(1, walletCount(accountId)),
        () -> assertEquals(0, verificationAuditCount(accountId)));
  }

  @Test
  void verificationRequiresAuthentication() throws Exception {
    UUID accountId = registerCustomer("verify.unauthenticated@example.test", "01000000044");

    HttpResponse<String> response = postVerification(null, Map.of("mockId", VALID_MOCK_ID), null);

    assertEquals(401, response.statusCode(), response.body());
    JsonNode error = objectMapper.readTree(response.body());
    assertAll(
        () -> assertEquals("UNAUTHENTICATED", error.path("code").asString()),
        () -> assertEquals("BASIC", verificationLevel(accountId)),
        () -> assertEquals(0, verificationAuditCount(accountId)));
  }

  @Test
  void secondVerificationDoesNotCreateSecondWallet() throws Exception {
    UUID accountId = registerCustomer("verify.twice@example.test", "01000000045");
    String token = loginAccessToken("verify.twice@example.test", FIXTURE_PASSWORD);

    HttpResponse<String> first = postVerification(token, Map.of("mockId", VALID_MOCK_ID), null);
    HttpResponse<String> second = postVerification(token, Map.of("mockId", VALID_MOCK_ID), null);

    assertAll(
        () -> assertEquals(200, first.statusCode(), first.body()),
        () -> assertEquals(400, second.statusCode(), second.body()),
        () -> assertEquals("VERIFIED", verificationLevel(accountId)),
        () -> assertEquals(1, walletCount(accountId)),
        () -> assertEquals(2, ledgerAccountCount(accountId)),
        () -> assertEquals(1, verificationAuditCount(accountId)));
  }

  @Test
  void nonCustomerCannotVerify() throws Exception {
    UUID agentId =
        jdbc.queryForObject(
            "SELECT id FROM accounts WHERE email = ?", UUID.class, "provision.agent@example.test");
    String token = loginAccessToken("provision.agent@example.test", PROVISIONED_AGENT_PASSWORD);

    HttpResponse<String> response = postVerification(token, Map.of("mockId", VALID_MOCK_ID), null);

    assertEquals(403, response.statusCode(), response.body());
    JsonNode error = objectMapper.readTree(response.body());
    assertAll(
        () -> assertEquals("FORBIDDEN", error.path("code").asString()),
        () -> assertEquals("BASIC", verificationLevel(agentId)),
        () -> assertEquals(0, verificationAuditCount(agentId)));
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
                "Verification Fixture",
                "email",
                email,
                "phone",
                phone,
                "password",
                FIXTURE_PASSWORD));
    assertEquals(201, response.statusCode(), response.body());
    return UUID.fromString(objectMapper.readTree(response.body()).path("accountId").asString());
  }

  private String verificationLevel(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT verification_level FROM accounts WHERE id = ?", String.class, accountId);
  }

  private int walletCount(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM wallets WHERE owner_account_id = ?", Integer.class, accountId);
  }

  private int ledgerAccountCount(UUID accountId) {
    return jdbc.queryForObject(
        """
        SELECT count(*) FROM ledger_accounts
        WHERE wallet_id = (SELECT id FROM wallets WHERE owner_account_id = ?)
        """,
        Integer.class,
        accountId);
  }

  private int verificationAuditCount(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM audit_events WHERE subject_id = ? AND action = 'ACCOUNT_VERIFIED'",
        Integer.class,
        accountId);
  }

  private String loginAccessToken(String email, String password) throws Exception {
    HttpResponse<String> response =
        postJson("/api/v1/auth/login", Map.of("email", email, "password", password));
    assertEquals(200, response.statusCode(), response.body());
    return objectMapper.readTree(response.body()).required("accessToken").asString();
  }

  private HttpResponse<String> postVerification(
      String token, Map<String, String> requestBody, String correlationId)
      throws IOException, InterruptedException {
    String body = objectMapper.writeValueAsString(requestBody);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/verification"))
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
