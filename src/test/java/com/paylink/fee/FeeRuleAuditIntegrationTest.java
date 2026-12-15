package com.paylink.fee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Testcontainers
@Import(FeeRuleAuditIntegrationTest.Dependencies.class)
class FeeRuleAuditIntegrationTest {
  private static final String RULES = "/api/v1/admin/fee-rules";
  private static final String PASSWORD = "Fee-Audit-Test!23";
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");
  private static final UUID SERVICE_ID = new UUID(0, 101);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
    properties.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Dependencies {
    @Bean
    @Primary
    Clock feeAuditTestClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  private MockMvc mvc;
  private static UUID adminAccountId;
  private static String adminToken;

  @BeforeAll
  static void insertCatalogScenarios(@Autowired DataSource dataSource) {
    new ResourceDatabasePopulator(new ClassPathResource("fee/catalog-fixture.sql"))
        .execute(dataSource);
  }

  @BeforeEach
  void setUp() throws Exception {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    authenticate();
  }

  @Test
  void persistsCreateAndEditAuditEvents() throws Exception {
    byte[] createdBody =
        mvc.perform(
                post(RULES)
                    .contentType(APPLICATION_JSON)
                    .header("X-Correlation-Id", "fee-audit-create")
                    .content(
                        """
                        {"type":"FIXED","serviceId":"%s","amount":"2.50",
                         "effectiveFrom":"%s","enabled":true,"reason":"Persist audit create"}
                        """
                            .formatted(SERVICE_ID, NOW))
                    .with(admin()))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    UUID ruleId = UUID.fromString(json.readTree(createdBody).required("ruleId").asString());

    mvc.perform(
            patch(RULES + "/{ruleId}", ruleId)
                .contentType(APPLICATION_JSON)
                .header("X-Correlation-Id", "fee-audit-edit")
                .content("{\"amount\":\"3.25\",\"reason\":\"Persist audit edit\"}")
                .with(admin()))
        .andExpect(status().isOk());

    List<Map<String, Object>> rows =
        jdbc.queryForList(
            """
            SELECT action, actor_type, actor_account_id, subject_type, subject_id,
                   reason, correlation_id, metadata::text AS metadata, occurred_at
            FROM audit_events
            WHERE subject_id = ?
            ORDER BY action
            """,
            ruleId);

    assertEquals(2, rows.size());
    Map<String, Object> created = rows.getFirst();
    assertEquals("FEE_RULE_CREATED", created.get("action"));
    assertEquals("ADMIN", created.get("actor_type"));
    assertEquals(adminAccountId, created.get("actor_account_id"));
    assertEquals("FEE_RULE", created.get("subject_type"));
    assertEquals(ruleId, created.get("subject_id"));
    assertEquals("Persist audit create", created.get("reason"));
    assertEquals("fee-audit-create", created.get("correlation_id"));
    assertEquals(NOW, ((Timestamp) created.get("occurred_at")).toInstant());
    JsonNode createdChanges = json.readTree((String) created.get("metadata"));
    assertTrue(createdChanges.path("before").isMissingNode());
    assertEquals("FIXED", createdChanges.path("after").path("type").asString());
    assertEquals("2.50", createdChanges.path("after").path("amount").asString());

    Map<String, Object> updated = rows.getLast();
    assertEquals("FEE_RULE_UPDATED", updated.get("action"));
    assertEquals("fee-audit-edit", updated.get("correlation_id"));
    assertEquals(NOW, ((Timestamp) updated.get("occurred_at")).toInstant());
    JsonNode updatedChanges = json.readTree((String) updated.get("metadata"));
    assertEquals("2.50", updatedChanges.path("before").path("amount").asString());
    assertEquals("3.25", updatedChanges.path("after").path("amount").asString());
  }

  private void authenticate() throws Exception {
    if (adminToken != null) {
      return;
    }
    adminAccountId = register("fee.audit@example.test", "01000000033");
    jdbc.update("UPDATE accounts SET account_type = 'ADMIN' WHERE id = ?", adminAccountId);
    adminToken = login("fee.audit@example.test");
  }

  private UUID register(String email, String phone) throws Exception {
    byte[] body =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Fee Audit Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                PASSWORD))))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    return UUID.fromString(json.readTree(body).required("accountId").asString());
  }

  private String login(String email) throws Exception {
    byte[] body =
        mvc.perform(
                post("/api/v1/auth/login")
                    .contentType(APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    return json.readTree(body).required("accessToken").asString();
  }

  private RequestPostProcessor admin() {
    return request -> {
      request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken);
      return request;
    };
  }
}
