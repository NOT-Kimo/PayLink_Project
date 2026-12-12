package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.wallet.domain.LoginTokenIssuer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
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
class AccountApiTest {

  private static final String FIXTURE_PASSWORD = "Demo-Only-K1!23";
  private static final String WRONG_PASSWORD = "Wrong-Demo-Only-K1!23";
  private static final byte[] TEST_SIGNING_KEY = SecureRandom.getSeed(32);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @LocalServerPort private int port;

  @Autowired private ObjectMapper objectMapper;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PasswordEncoder passwordEncoder;

  @Autowired private LoginTokenIssuer loginTokens;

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
    registerProvisioningFixture(registry, 2, "ADMIN", "Admin", null);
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
    registry.add(prefix + "password", () -> "Demo-Only-Provision!23");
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
  void localConfigurationProvisionsAgentWalletAndStaffWithoutWallets() {
    assertEquals(
        3,
        jdbc.queryForObject(
            "SELECT count(*) FROM accounts WHERE email IN (?, ?, ?)",
            Integer.class,
            "provision.agent@example.test",
            "provision.support@example.test",
            "provision.admin@example.test"),
        "Expected the three configured synthetic accounts to be provisioned");
    UUID agentId = accountIdFor("provision.agent@example.test");
    UUID supportId = accountIdFor("provision.support@example.test");
    UUID adminId = accountIdFor("provision.admin@example.test");

    assertAll(
        () -> assertEquals("AGENT", accountType(agentId)),
        () ->
            assertTrue(
                passwordEncoder.matches(
                    "Demo-Only-Provision!23",
                    jdbc.queryForObject(
                        "SELECT password_hash FROM accounts WHERE id = ?", String.class, agentId))),
        () -> assertEquals(1, walletCount(agentId)),
        () ->
            assertEquals(
                List.of("WALLET_AVAILABLE", "WALLET_HELD"),
                jdbc.queryForList(
                    "SELECT account_kind FROM ledger_accounts WHERE wallet_id = "
                        + "(SELECT id FROM wallets WHERE owner_account_id = ?) "
                        + "ORDER BY account_kind",
                    String.class,
                    agentId)),
        () -> assertEquals("SUPPORT", accountType(supportId)),
        () -> assertEquals(0, walletCount(supportId)),
        () -> assertEquals("ADMIN", accountType(adminId)),
        () -> assertEquals(0, walletCount(adminId)));
  }

  @Test
  void publicRegistrationCannotChooseAPrivilegedRole() throws Exception {
    HttpResponse<String> response =
        postJson(
            "/api/v1/auth/register",
            Map.of(
                "displayName", "Role Boundary Fixture",
                "email", "role.boundary@example.test",
                "phone", "01000000032",
                "password", FIXTURE_PASSWORD,
                "role", "ADMIN",
                "accountType", "ADMIN"));

    assertEquals(201, response.statusCode(), response.body());
    UUID accountId =
        UUID.fromString(objectMapper.readTree(response.body()).path("accountId").asString());
    assertAll(
        () -> assertEquals("CUSTOMER", accountType(accountId)),
        () ->
            assertEquals(
                "BASIC",
                jdbc.queryForObject(
                    "SELECT verification_level FROM accounts WHERE id = ?",
                    String.class,
                    accountId)),
        () -> assertEquals(1, walletCount(accountId)));
  }

  private UUID accountIdFor(String email) {
    return jdbc.queryForObject("SELECT id FROM accounts WHERE email = ?", UUID.class, email);
  }

  private String accountType(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT account_type FROM accounts WHERE id = ?", String.class, accountId);
  }

  private int walletCount(UUID accountId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM wallets WHERE owner_account_id = ?", Integer.class, accountId);
  }

  @Test
  void activeCustomerLogsInWithCaseVariedEmail() throws Exception {
    UUID accountId = registerLoginCustomer("login.active@example.test", "01000000011");

    long beforeLogin = Instant.now().getEpochSecond();
    HttpResponse<String> response = login("  Login.Active@Example.Test  ", FIXTURE_PASSWORD);
    long afterLogin = Instant.now().getEpochSecond();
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

    String[] parts = accessToken.asString().split("\\.");
    Base64.Decoder decoder = Base64.getUrlDecoder();
    JsonNode header = objectMapper.readTree(decoder.decode(parts[0]));
    assertEquals("HS256", header.path("alg").asString());
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(TEST_SIGNING_KEY, "HmacSHA256"));
    byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
    assertArrayEquals(mac.doFinal(signingInput), decoder.decode(parts[2]));

    JsonNode claims = objectMapper.readTree(decoder.decode(parts[1]));
    assertEquals(accountId.toString(), claims.path("sub").asString());
    assertTrue(claims.path("iat").isIntegralNumber());
    assertTrue(claims.path("exp").isIntegralNumber());
    long issuedAt = claims.path("iat").asLong();
    assertTrue(issuedAt >= beforeLogin && issuedAt <= afterLogin, "Expected a current issue time");
    assertEquals(expiresIn.asLong(), claims.path("exp").asLong() - issuedAt);
  }

  @Test
  void loginRejectsUnknownEmail() throws Exception {
    assertInvalidCredentials(login("login.unknown@example.test", FIXTURE_PASSWORD));
  }

  @Test
  void loginRejectsWrongPassword() throws Exception {
    String email = "login.wrong-password@example.test";
    registerLoginCustomer(email, "01000000012");

    assertInvalidCredentials(login(email, WRONG_PASSWORD));
  }

  @Test
  void loginRejectsBlockedCustomerWithCorrectCredentials() throws Exception {
    String email = "login.blocked@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000013");
    setVelocityBlockWindow(accountId, 0, 1);

    assertInvalidCredentials(login(email, WRONG_PASSWORD));
    assertAccountBlocked(login(email, FIXTURE_PASSWORD));
  }

  @ParameterizedTest
  @CsvSource({"expired, -2, -1, 01000000015", "scheduled, 1, 2, 01000000016"})
  void loginAllowsCustomerOutsideVelocityBlockWindow(
      String scenario, int startsInHours, int endsInHours, String phone) throws Exception {
    String email = "login." + scenario + "@example.test";
    UUID accountId = registerLoginCustomer(email, phone);
    setVelocityBlockWindow(accountId, startsInHours, endsInHours);

    HttpResponse<String> response = login(email, FIXTURE_PASSWORD);
    assertEquals(200, response.statusCode(), response.body());
    assertEquals(
        accountId.toString(), objectMapper.readTree(response.body()).path("accountId").asString());
    assertEquals(
        Boolean.TRUE,
        jdbc.queryForObject(
            "SELECT is_blocked FROM accounts WHERE id = ?", Boolean.class, accountId));
  }

  @Test
  void loginRejectsIndefiniteManualBlock() throws Exception {
    String email = "login.manual-block@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000017");
    UUID supportId = UUID.randomUUID();
    assertEquals(
        1,
        jdbc.update(
            """
            INSERT INTO accounts (id, account_type, display_name, email, password_hash)
            SELECT ?, 'SUPPORT', 'Support Fixture', 'login.support@example.test', password_hash
            FROM accounts WHERE id = ?
            """,
            supportId,
            accountId));

    assertEquals(
        1,
        jdbc.update(
            """
            UPDATE accounts
            SET is_blocked = TRUE,
                block_source = 'MANUAL',
                block_reason_code = 'MANUAL_REVIEW',
                blocked_at = CURRENT_TIMESTAMP,
                blocked_by_account_id = ?
            WHERE id = ?
            """,
            supportId,
            accountId));

    assertAccountBlocked(login(email, FIXTURE_PASSWORD));
  }

  @Test
  void loginRejectsDisabledCustomerWithCorrectCredentials() throws Exception {
    String email = "login.disabled@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000014");
    assertEquals(1, jdbc.update("UPDATE accounts SET status = 'DISABLED' WHERE id = ?", accountId));
    setVelocityBlockWindow(accountId, -2, -1);

    assertInvalidCredentials(login(email, WRONG_PASSWORD));
    HttpResponse<String> response = login(email, FIXTURE_PASSWORD);
    assertEquals(403, response.statusCode(), response.body());
  }

  @Test
  void customerCanBrowseBillersWithLoginTokenUntilBlocked() throws Exception {
    String email = "browse.blocked@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000021");
    String token = loginAccessToken(email);

    HttpResponse<String> beforeBlock = browseBillers(token);
    setVelocityBlockWindow(accountId, 0, 1);
    HttpResponse<String> afterBlock = browseBillers(token);

    assertAll(
        () -> assertEquals(200, beforeBlock.statusCode(), beforeBlock.body()),
        () -> assertAccountBlocked(afterBlock));
  }

  @Test
  void disabledCustomerCannotBrowseBillersWithPreviouslyIssuedToken() throws Exception {
    String email = "browse.disabled@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000022");
    String token = loginAccessToken(email);

    assertEquals(1, jdbc.update("UPDATE accounts SET status = 'DISABLED' WHERE id = ?", accountId));

    HttpResponse<String> response = browseBillers(token);
    assertEquals(403, response.statusCode(), response.body());
  }

  @Test
  void protectedRouteRejectsMissingTokenInvalidSignatureAndExpiredToken() throws Exception {
    String email = "browse.invalid-token@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000023");
    String validToken = loginAccessToken(email);
    int signatureStart = validToken.lastIndexOf('.') + 1;
    char differentCharacter = validToken.charAt(signatureStart) == 'A' ? 'B' : 'A';
    String invalidSignature =
        validToken.substring(0, signatureStart)
            + differentCharacter
            + validToken.substring(signatureStart + 1);
    String expiredToken = loginTokens.issue(accountId, Instant.EPOCH).orElseThrow().value();

    assertAll(
        () -> assertUnauthenticated(browseBillers(null)),
        () -> assertUnauthenticated(browseBillers(invalidSignature)),
        () -> assertUnauthenticated(browseBillers(expiredToken)));
  }

  @Test
  void protectedRouteUsesCurrentRoleForPreviouslyIssuedToken() throws Exception {
    String email = "browse.role@example.test";
    UUID accountId = registerLoginCustomer(email, "01000000024");
    String token = loginAccessToken(email);

    assertEquals(
        1, jdbc.update("UPDATE accounts SET account_type = 'SUPPORT' WHERE id = ?", accountId));

    HttpResponse<String> response = browseBillers(token);
    assertEquals(403, response.statusCode(), response.body());
    assertEquals("FORBIDDEN", objectMapper.readTree(response.body()).path("code").asString());
  }

  private void setVelocityBlockWindow(UUID accountId, int startsInHours, int endsInHours) {
    assertEquals(
        1,
        jdbc.update(
            """
            UPDATE accounts
            SET is_blocked = TRUE,
                block_source = 'VELOCITY',
                block_reason_code = 'VELOCITY_LIMIT',
                blocked_at = CURRENT_TIMESTAMP + ? * INTERVAL '1 hour',
                blocked_until = CURRENT_TIMESTAMP + ? * INTERVAL '1 hour'
            WHERE id = ?
            """,
            startsInHours,
            endsInHours,
            accountId));
  }

  private void assertAccountBlocked(HttpResponse<String> response) {
    assertEquals(403, response.statusCode(), response.body());
    JsonNode error = objectMapper.readTree(response.body());
    assertEquals("ACCOUNT_BLOCKED", error.path("code").asString());
    assertEquals("Account is temporarily blocked", error.path("message").asString());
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

  private void assertUnauthenticated(HttpResponse<String> response) {
    assertEquals(401, response.statusCode(), response.body());
    assertEquals("UNAUTHENTICATED", objectMapper.readTree(response.body()).path("code").asString());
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

  private String loginAccessToken(String email) throws IOException, InterruptedException {
    HttpResponse<String> response = login(email, FIXTURE_PASSWORD);
    assertEquals(200, response.statusCode(), "Fixture customer must be able to log in");
    return objectMapper.readTree(response.body()).required("accessToken").asString();
  }

  private HttpResponse<String> browseBillers(String token)
      throws IOException, InterruptedException {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/billers"))
            .timeout(Duration.ofSeconds(10))
            .GET();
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
