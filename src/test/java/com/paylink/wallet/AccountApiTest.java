package com.paylink.wallet;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
    String body =
        objectMapper.writeValueAsString(
            Map.of(
                "displayName",
                "Signup Fixture",
                "email",
                email,
                "phone",
                phone,
                "password",
                "Demo-Only-K1!23"));
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/register"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(10))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }
}
