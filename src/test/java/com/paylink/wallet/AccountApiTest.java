package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class AccountApiTest {

  private static final String FIXTURE_PASSWORD = "Demo-Only-K1!23";

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @LocalServerPort private int port;

  @Autowired private ObjectMapper objectMapper;

  @Autowired private JdbcTemplate jdbc;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Test
  void registrationProvisionsCustomerWalletAndRejectsDuplicateEmailOrPhone() throws Exception {
    String normalizedEmail = "signup.customer@example.test";
    String phone = "01000000001";
    HttpResponse<String> created = register("Signup.Customer@Example.Test", phone);
    assertEquals(201, created.statusCode(), created.body());

    JsonNode signup = objectMapper.readTree(created.body());
    assertEquals("BASIC", signup.path("verificationLevel").asString());
    UUID accountId = UUID.fromString(signup.path("accountId").asString());
    UUID walletId = UUID.fromString(signup.path("walletId").asString());
    assertProvisionedCustomer(normalizedEmail, accountId, walletId);

    Map<String, Object> countsAfterSignup = rowCounts();
    HttpResponse<String> duplicateEmail = register(normalizedEmail, "01100000002");
    assertEquals(409, duplicateEmail.statusCode(), duplicateEmail.body());
    assertEquals(countsAfterSignup, rowCounts(), "Duplicate email changed row counts");

    HttpResponse<String> duplicatePhone = register("another.customer@example.test", phone);
    assertEquals(409, duplicatePhone.statusCode(), duplicatePhone.body());
    assertEquals(countsAfterSignup, rowCounts(), "Duplicate phone changed row counts");
  }

  @Test
  void activeCustomerLogsInWithCaseVariedEmail() throws Exception {
    UUID accountId = registerLoginCustomer("login.active@example.test", "01000000011");

    HttpResponse<String> response = login("Login.Active@Example.Test", FIXTURE_PASSWORD);
    assertEquals(200, response.statusCode(), response.body());

    JsonNode body = objectMapper.readTree(response.body());
    JsonNode accessToken = body.path("accessToken");
    assertTrue(
        accessToken.isString()
            && accessToken.asString().matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"),
        "Expected accessToken in signed JWT format");
    JsonNode expiresIn = body.path("expiresIn");
    assertTrue(expiresIn.isIntegralNumber(), "expiresIn should be an integer number of seconds");
    assertEquals(Duration.ofMinutes(15).toSeconds(), expiresIn.asLong());
    assertEquals(accountId.toString(), body.path("accountId").asString());
    assertEquals("BASIC", body.path("verificationLevel").asString());
    assertEquals("ACTIVE", body.path("status").asString());
  }

  @Test
  void loginRejectsUnknownEmail() throws Exception {
    assertInvalidCredentials(login("login.unknown@example.test", FIXTURE_PASSWORD));
  }

  @Test
  void loginRejectsWrongPassword() throws Exception {
    String email = "login.wrong-password@example.test";
    registerLoginCustomer(email, "01000000012");

    assertInvalidCredentials(login(email, "Wrong-Demo-Only-K1!23"));
  }

  @Test
  void loginRejectsBlockedCustomerWithCorrectCredentials() throws Exception {
    String email = "login.blocked@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000013");
    assertEquals(
        1,
        jdbc.update(
            """
            UPDATE accounts
            SET is_blocked = TRUE,
                block_source = 'VELOCITY',
                block_reason_code = 'VELOCITY_LIMIT',
                blocked_at = CURRENT_TIMESTAMP,
                blocked_until = CURRENT_TIMESTAMP + INTERVAL '1 hour'
            WHERE id = ?
            """,
            accountId));

    HttpResponse<String> response = login(email, FIXTURE_PASSWORD);
    assertEquals(403, response.statusCode(), response.body());
    JsonNode error = objectMapper.readTree(response.body());
    assertEquals("ACCOUNT_BLOCKED", error.path("code").asString());
    assertEquals("Account is temporarily blocked", error.path("message").asString());
  }

  @Test
  void loginRejectsDisabledCustomerWithCorrectCredentials() throws Exception {
    String email = "login.disabled@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000014");
    assertEquals(1, jdbc.update("UPDATE accounts SET status = 'DISABLED' WHERE id = ?", accountId));

    HttpResponse<String> response = login(email, FIXTURE_PASSWORD);
    assertEquals(403, response.statusCode(), response.body());
  }

  private UUID registerLoginCustomer(String email, String phone)
      throws IOException, InterruptedException {
    HttpResponse<String> response = register(email, phone);
    assertEquals(201, response.statusCode(), response.body());
    return UUID.fromString(objectMapper.readTree(response.body()).path("accountId").asString());
  }

  private void assertInvalidCredentials(HttpResponse<String> response) {
    assertEquals(401, response.statusCode(), response.body());
    JsonNode error = objectMapper.readTree(response.body());
    assertEquals("UNAUTHENTICATED", error.path("code").asString());
    assertEquals("Invalid credentials", error.path("message").asString());
  }

  private void assertProvisionedCustomer(String normalizedEmail, UUID accountId, UUID walletId) {
    assertEquals(
        List.of(accountId),
        jdbc.queryForList(
            """
            SELECT id FROM accounts
            WHERE email = ? AND account_type = 'CUSTOMER' AND verification_level = 'BASIC'
            """,
            UUID.class,
            normalizedEmail));
    assertEquals(
        List.of(walletId),
        jdbc.queryForList(
            "SELECT id FROM wallets WHERE owner_account_id = ?", UUID.class, accountId));
    assertEquals(
        List.of("WALLET_AVAILABLE", "WALLET_HELD"),
        jdbc.queryForList(
            "SELECT account_kind FROM ledger_accounts WHERE wallet_id = ? ORDER BY account_kind",
            String.class,
            walletId));
  }

  private Map<String, Object> rowCounts() {
    return jdbc.queryForMap(
        """
        SELECT (SELECT count(*) FROM accounts) AS accounts,
               (SELECT count(*) FROM wallets) AS wallets,
               (SELECT count(*) FROM ledger_accounts) AS ledger_accounts
        """);
  }

  private HttpResponse<String> register(String email, String phone)
      throws IOException, InterruptedException {
    return postJson(
        "/api/v1/auth/register",
        Map.of(
            "displayName",
            "Signup Fixture",
            "email",
            email,
            "phone",
            phone,
            "password",
            FIXTURE_PASSWORD));
  }

  private HttpResponse<String> login(String email, String password)
      throws IOException, InterruptedException {
    return postJson("/api/v1/auth/login", Map.of("email", email, "password", password));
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
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }
}
