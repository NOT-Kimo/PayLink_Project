package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AccountContact;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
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
class PushTokenApiTest {

  private static final String FIXTURE_PASSWORD = "Demo-Only-K1!23";
  private static final String PROVISIONED_AGENT_PASSWORD = "Demo-Only-Provision!23";
  private static final String TOKEN = "fcm-demo-token-1";
  private static final String REPLACEMENT_TOKEN = "apns-demo-token-2";
  private static final byte[] TEST_SIGNING_KEY = SecureRandom.getSeed(32);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @LocalServerPort private int port;

  @Autowired private ObjectMapper objectMapper;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private AccountAccessPort accountAccess;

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
  void registersReplacesAndExposesPushTokenToNotifications() throws Exception {
    UUID accountId = registerCustomer("push.success@example.test", "01000000061");
    String token = loginAccessToken("push.success@example.test", FIXTURE_PASSWORD);

    HttpResponse<String> first = putPushToken(token, Map.of("pushToken", TOKEN));
    assertEquals(200, first.statusCode(), first.body());
    JsonNode body = objectMapper.readTree(first.body());
    assertAll(
        () -> assertEquals(accountId.toString(), body.path("accountId").asString()),
        () -> assertTrue(body.path("pushTokenRegistered").asBoolean()),
        () -> assertFalse(first.body().contains(TOKEN), "Token echoed in response"),
        () -> assertEquals(TOKEN, storedToken(accountId)));
    assertEquals(Optional.of(TOKEN), contact(accountId).pushToken());

    HttpResponse<String> replaced = putPushToken(token, Map.of("pushToken", REPLACEMENT_TOKEN));
    assertEquals(200, replaced.statusCode(), replaced.body());
    assertEquals(REPLACEMENT_TOKEN, storedToken(accountId));
    assertEquals(Optional.of(REPLACEMENT_TOKEN), contact(accountId).pushToken());
  }

  @Test
  void rejectsInvalidOrMissingTokensWithoutChangingTheStoredToken() throws Exception {
    UUID accountId = registerCustomer("push.invalid@example.test", "01000000062");
    String token = loginAccessToken("push.invalid@example.test", FIXTURE_PASSWORD);
    assertEquals(200, putPushToken(token, Map.of("pushToken", TOKEN)).statusCode());
    String tooLong = "a".repeat(256);

    for (Map<String, String> invalid :
        java.util.List.of(
            Map.of("pushToken", ""),
            Map.of("pushToken", "   "),
            Map.of("pushToken", "bad token"),
            Map.of("pushToken", tooLong),
            Map.<String, String>of())) {
      HttpResponse<String> response = putPushToken(token, invalid);
      assertEquals(400, response.statusCode(), response.body());
      assertEquals(
          "VALIDATION_ERROR", objectMapper.readTree(response.body()).path("code").asString());
      assertEquals(TOKEN, storedToken(accountId));
    }
  }

  @Test
  void nonCustomerCannotRegisterPushToken() throws Exception {
    UUID agentId =
        jdbc.queryForObject(
            "SELECT id FROM accounts WHERE email = ?", UUID.class, "provision.agent@example.test");
    String token = loginAccessToken("provision.agent@example.test", PROVISIONED_AGENT_PASSWORD);

    HttpResponse<String> response = putPushToken(token, Map.of("pushToken", TOKEN));

    assertEquals(403, response.statusCode(), response.body());
    assertEquals("FORBIDDEN", objectMapper.readTree(response.body()).path("code").asString());
    assertEquals(
        null,
        jdbc.queryForObject("SELECT push_token FROM accounts WHERE id = ?", String.class, agentId));
  }

  @Test
  void pushTokenRegistrationRequiresAuthentication() throws Exception {
    HttpResponse<String> response = putPushToken(null, Map.of("pushToken", TOKEN));

    assertEquals(401, response.statusCode(), response.body());
    assertEquals("UNAUTHENTICATED", objectMapper.readTree(response.body()).path("code").asString());
  }

  private AccountContact contact(UUID accountId) {
    return accountAccess.findContact(accountId).orElseThrow();
  }

  private String storedToken(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT push_token FROM accounts WHERE id = ?", String.class, accountId);
  }

  private UUID registerCustomer(String email, String phone) throws Exception {
    HttpResponse<String> response =
        postJson(
            "/api/v1/auth/register",
            Map.of(
                "displayName",
                "Push Token Fixture",
                "email",
                email,
                "phone",
                phone,
                "password",
                FIXTURE_PASSWORD));
    assertEquals(201, response.statusCode(), response.body());
    return UUID.fromString(objectMapper.readTree(response.body()).path("accountId").asString());
  }

  private String loginAccessToken(String email, String password) throws Exception {
    HttpResponse<String> response =
        postJson("/api/v1/auth/login", Map.of("email", email, "password", password));
    assertEquals(200, response.statusCode(), response.body());
    return objectMapper.readTree(response.body()).required("accessToken").asString();
  }

  private HttpResponse<String> putPushToken(String token, Map<String, String> requestBody)
      throws IOException, InterruptedException {
    String body = objectMapper.writeValueAsString(requestBody);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me/push-token"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(10))
            .PUT(HttpRequest.BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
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
