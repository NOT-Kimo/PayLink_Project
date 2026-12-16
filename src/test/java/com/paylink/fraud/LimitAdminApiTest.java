package com.paylink.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.PolicyLookup;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
class LimitAdminApiTest {

  private static final String LIMITS = "/api/v1/admin/limits";
  private static final String FIXTURE_PASSWORD = "Limit-Admin-Test!23";
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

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
    Clock limitAdminTestClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PolicyLookup policies;

  private MockMvc mvc;
  private static UUID adminAccountId;
  private static String adminToken;
  private static String customerToken;

  @BeforeEach
  void setUp() throws Exception {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    authenticate();
    resetPolicies();
  }

  @Test
  void adminListsSeededEffectivePolicies() throws Exception {
    JsonNode body = read(get(LIMITS).with(admin()), 200);

    assertThat(body.size()).isEqualTo(2);
    assertPolicy(policy(body, "BASIC"), "5.00", "10000.00", "5000.00");
    assertPolicy(policy(body, "VERIFIED"), "5.00", "10000.00", "30000.00");
  }

  @Test
  void customerIsForbiddenFromListingAndPatching() throws Exception {
    assertEquals(
        403, mvc.perform(get(LIMITS).with(customer())).andReturn().getResponse().getStatus());
    assertEquals(
        403,
        mvc.perform(
                patch(LIMITS + "/BASIC")
                    .with(customer())
                    .contentType(APPLICATION_JSON)
                    .content(patchBody("5.00", "9000.00", "6000.00", "Try to edit limits")))
            .andReturn()
            .getResponse()
            .getStatus());
  }

  @Test
  void unauthenticatedRequestIsRejected() throws Exception {
    assertEquals(401, mvc.perform(get(LIMITS)).andReturn().getResponse().getStatus());
  }

  @Test
  void adminPatchesBasicPolicyAndLookupReflectsIt() throws Exception {
    JsonNode patched =
        read(
            patch(LIMITS + "/BASIC")
                .with(admin())
                .header("X-Correlation-Id", "limits-patch-1")
                .contentType(APPLICATION_JSON)
                .content(patchBody("5.00", "9000.00", "6000.00", "Raise BASIC daily cap")),
            200);

    assertPolicy(patched, "5.00", "9000.00", "6000.00");
    assertThat(policy(read(get(LIMITS).with(admin()), 200), "BASIC")).isEqualTo(patched);
    assertThat(policies.forLevel(VerificationLevel.BASIC))
        .contains(
            new LimitPolicy(
                egp("5.00"),
                egp("9000.00"),
                egp("6000.00"),
                5,
                Duration.ofSeconds(60),
                Duration.ofSeconds(600)));
    assertThat(policies.forLevel(VerificationLevel.VERIFIED))
        .contains(
            new LimitPolicy(
                egp("5.00"),
                egp("10000.00"),
                egp("30000.00"),
                5,
                Duration.ofSeconds(60),
                Duration.ofSeconds(600)));
  }

  @Test
  void patchClosesPreviousRevisionAndWritesAudit() throws Exception {
    read(
        patch(LIMITS + "/BASIC")
            .with(admin())
            .header("X-Correlation-Id", "limits-patch-2")
            .contentType(APPLICATION_JSON)
            .content(patchBody("5.00", "10000.00", "6000.00", "Raise BASIC daily cap")),
        200);

    var revisions =
        jdbc.queryForList(
            """
            SELECT effective_from, effective_to FROM limit_policies
            WHERE verification_level = 'BASIC' ORDER BY effective_from
            """);
    assertThat(revisions).hasSize(2);
    assertThat(revisions.get(0).get("effective_to")).isNotNull();
    assertThat(revisions.get(1).get("effective_from"))
        .isEqualTo(revisions.get(0).get("effective_to"));
    assertThat(revisions.get(1).get("effective_to")).isNull();

    assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'LIMIT_POLICY_UPDATED'"))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT actor_account_id FROM audit_events WHERE action = 'LIMIT_POLICY_UPDATED'",
                UUID.class))
        .isEqualTo(adminAccountId);
    assertThat(
            jdbc.queryForObject(
                "SELECT reason FROM audit_events WHERE action = 'LIMIT_POLICY_UPDATED'",
                String.class))
        .isEqualTo("Raise BASIC daily cap");
    assertThat(
            jdbc.queryForObject(
                "SELECT correlation_id FROM audit_events"
                    + " WHERE action = 'LIMIT_POLICY_UPDATED'",
                String.class))
        .isEqualTo("limits-patch-2");
    String metadata =
        jdbc.queryForObject(
            "SELECT metadata::text FROM audit_events WHERE action = 'LIMIT_POLICY_UPDATED'",
            String.class);
    assertThat(metadata).contains("BASIC", "5000.00", "6000.00");
  }

  @Test
  void patchWithMinimumAboveMaximumLeavesPolicyAndAuditIntact() throws Exception {
    JsonNode body =
        read(
            patch(LIMITS + "/BASIC")
                .with(admin())
                .contentType(APPLICATION_JSON)
                .content(patchBody("500.00", "100.00", "6000.00", "Bad bounds")),
            400);

    assertThat(body.required("code").asString()).isEqualTo("VALIDATION_ERROR");
    assertBasicIntact();
  }

  @Test
  void patchWithNonPositiveDailyLimitLeavesPolicyAndAuditIntact() throws Exception {
    read(
        patch(LIMITS + "/BASIC")
            .with(admin())
            .contentType(APPLICATION_JSON)
            .content(patchBody("5.00", "10000.00", "0.00", "Zero daily")),
        400);

    assertBasicIntact();
  }

  @Test
  void patchWithoutReasonLeavesPolicyAndAuditIntact() throws Exception {
    read(
        patch(LIMITS + "/BASIC")
            .with(admin())
            .contentType(APPLICATION_JSON)
            .content(
                "{\"minAmount\":\"5.00\",\"maxAmount\":\"9000.00\",\"dailyLimit\":\"6000.00\"}"),
        400);

    assertBasicIntact();
  }

  @Test
  void patchWithUnknownLevelLeavesPolicyAndAuditIntact() throws Exception {
    read(
        patch(LIMITS + "/GOLD")
            .with(admin())
            .contentType(APPLICATION_JSON)
            .content(patchBody("5.00", "9000.00", "6000.00", "Wrong level")),
        400);

    assertBasicIntact();
  }

  private void assertBasicIntact() {
    assertThat(count("SELECT count(*) FROM limit_policies WHERE verification_level = 'BASIC'"))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT daily_payment_limit FROM limit_policies WHERE verification_level = 'BASIC'",
                BigDecimal.class))
        .isEqualByComparingTo("5000.00");
    assertThat(count("SELECT count(*) FROM audit_events WHERE action = 'LIMIT_POLICY_UPDATED'"))
        .isEqualTo(0);
  }

  private void resetPolicies() {
    jdbc.update("DELETE FROM limit_policies");
    jdbc.update("DELETE FROM audit_events WHERE action = 'LIMIT_POLICY_UPDATED'");
    jdbc.update(
        """
        INSERT INTO limit_policies (verification_level, min_payment, max_payment,
            daily_payment_limit, velocity_max_payments, velocity_window_seconds,
            velocity_block_seconds, effective_from, effective_to)
        VALUES ('BASIC', 5.00, 10000.00, 5000.00, 5, 60, 600, '1970-01-01 00:00:00+00', NULL),
               ('VERIFIED', 5.00, 10000.00, 30000.00, 5, 60, 600, '1970-01-01 00:00:00+00', NULL)
        """);
  }

  private void authenticate() throws Exception {
    if (adminToken != null) {
      return;
    }
    adminAccountId = register("limits.admin@example.test", "01000000071");
    register("limits.customer@example.test", "01000000072");
    jdbc.update("UPDATE accounts SET account_type = 'ADMIN' WHERE id = ?", adminAccountId);
    adminToken = login("limits.admin@example.test");
    customerToken = login("limits.customer@example.test");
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
                                "Limit Admin Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                FIXTURE_PASSWORD))))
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
                    .content(
                        json.writeValueAsString(
                            Map.of("email", email, "password", FIXTURE_PASSWORD))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    return json.readTree(body).required("accessToken").asString();
  }

  private JsonNode read(MockHttpServletRequestBuilder request, int expectedStatus)
      throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertEquals(expectedStatus, response.getStatus(), response.getContentAsString());
    return json.readTree(response.getContentAsByteArray());
  }

  private static String patchBody(String min, String max, String daily, String reason) {
    return "{\"minAmount\":\""
        + min
        + "\",\"maxAmount\":\""
        + max
        + "\",\"dailyLimit\":\""
        + daily
        + "\",\"reason\":\""
        + reason
        + "\"}";
  }

  private static JsonNode policy(JsonNode body, String level) {
    if (!body.isArray()) {
      return body;
    }
    for (JsonNode entry : body) {
      if (level.equals(entry.required("verificationLevel").asString())) {
        return entry;
      }
    }
    throw new AssertionError("No policy for " + level + " in " + body);
  }

  private static void assertPolicy(JsonNode policy, String min, String max, String daily) {
    assertThat(policy.required("minAmount").asString()).isEqualTo(min);
    assertThat(policy.required("maxAmount").asString()).isEqualTo(max);
    assertThat(policy.required("dailyLimit").asString()).isEqualTo(daily);
    assertThat(policy.required("velocityMaxAttempts").asInt()).isEqualTo(5);
    assertThat(policy.required("velocityWindowSeconds").asInt()).isEqualTo(60);
    assertThat(policy.required("velocityBlockSeconds").asInt()).isEqualTo(600);
  }

  private int count(String sql) {
    return jdbc.queryForObject(sql, Integer.class);
  }

  private static BigDecimal egp(String value) {
    return new BigDecimal(value);
  }

  private static RequestPostProcessor admin() {
    return bearer(adminToken);
  }

  private static RequestPostProcessor customer() {
    return bearer(customerToken);
  }

  private static RequestPostProcessor bearer(String token) {
    return request -> {
      request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
      return request;
    };
  }
}
