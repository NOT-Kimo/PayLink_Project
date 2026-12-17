package com.paylink;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.fee.api.FeeQuotePort;
import com.paylink.fee.domain.FeeRuleStore;
import com.paylink.notification.api.NotificationReadPort;
import com.paylink.notification.domain.NotificationScheduler;
import com.paylink.notification.domain.NotificationStore;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class PaylinkApplicationTests {

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @LocalServerPort private int port;

  @Autowired private Flyway flyway;

  @Autowired private ApplicationContext context;

  @Autowired private ObjectMapper objectMapper;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
  }

  @Test
  void baselineMigrationIsApplied() {
    boolean baselineApplied =
        Arrays.stream(flyway.info().applied())
            .filter(migration -> migration.getVersion() != null)
            .anyMatch(migration -> "1".equals(migration.getVersion().getVersion()));
    assertTrue(baselineApplied, "The baseline migration must run at startup");
  }

  @Test
  void defaultStartupAppliesNotificationSchemaAndRegistersPersistence() {
    var v10 = MigrationVersion.fromVersion("10");
    assertTrue(
        Arrays.stream(flyway.info().applied())
            .anyMatch(migration -> v10.equals(migration.getVersion())));
    assertFalse(context.getBeansOfType(NotificationStore.class).isEmpty());
    assertFalse(context.getBeansOfType(NotificationScheduler.class).isEmpty());
    assertFalse(context.getBeansOfType(NotificationReadPort.class).isEmpty());
  }

  @Test
  void defaultStartupAppliesFeeSchemaAndRegistersPricing() {
    var feeMigration = MigrationVersion.fromVersion("5");
    assertTrue(
        Arrays.stream(flyway.info().applied())
            .anyMatch(migration -> feeMigration.equals(migration.getVersion())));
    assertFalse(context.getBeansOfType(FeeRuleStore.class).isEmpty());
    FeeQuotePort pricing = context.getBean(FeeQuotePort.class);
    var quote =
        pricing.quote(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            "ELECTROCO",
            new BigDecimal("350.00"),
            true,
            Instant.parse("2026-12-12T00:00:00Z"));
    assertEquals(new BigDecimal("352.50"), quote.total());
    assertEquals(new BigDecimal("1.00"), quote.agentCommission().orElseThrow().amount());
  }

  @Test
  void healthEndpointIsAvailable() throws Exception {
    HttpResponse<String> response = get("/actuator/health");
    assertEquals(200, response.statusCode(), response.body());
    assertEquals("UP", objectMapper.readTree(response.body()).path("status").asString());
  }

  @Test
  void openApiEndpointIsAvailable() throws Exception {
    HttpResponse<String> response = get("/v3/api-docs");
    assertEquals(200, response.statusCode(), response.body());
    JsonNode document = objectMapper.readTree(response.body());
    assertEquals("3", document.path("openapi").asString().split("\\.")[0]);
  }

  private HttpResponse<String> get(String path) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(10))
            .build();
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }
}
