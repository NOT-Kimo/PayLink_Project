package com.paylink.wallet;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Testcontainers
class AdminAuditApiTest {

  private static final String AUDIT_EVENTS = "/api/v1/admin/audit-events";
  private static final byte[] TEST_SIGNING_KEY = new byte[32];

  private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-4000-8000-000000000101");
  private static final UUID VERIFIED_SUBJECT =
      UUID.fromString("00000000-0000-4000-8000-000000000201");
  private static final UUID PAYMENT_SUBJECT =
      UUID.fromString("00000000-0000-4000-8000-000000000202");
  private static final UUID BLOCKED_SUBJECT =
      UUID.fromString("00000000-0000-4000-8000-000000000203");

  private static final RequestPostProcessor ADMIN = account(ADMIN_ID, "ADMIN");
  private static final RequestPostProcessor CUSTOMER =
      account(UUID.fromString("00000000-0000-4000-8000-000000000102"), "CUSTOMER");
  private static final RequestPostProcessor SUPPORT =
      account(UUID.fromString("00000000-0000-4000-8000-000000000103"), "SUPPORT");

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private WebApplicationContext context;

  @Autowired private JdbcTemplate jdbc;

  private MockMvc mvc;

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", postgres::getJdbcUrl);
    registry.add("spring.datasource.username", postgres::getUsername);
    registry.add("spring.datasource.password", postgres::getPassword);
    registry.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
  }

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
    jdbc.update("DELETE FROM audit_events");
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, email, password_hash)
        VALUES (?, 'ADMIN', 'Audit Fixture Admin', 'audit.fixture.admin@example.test', 'fixture')
        ON CONFLICT (id) DO NOTHING
        """,
        ADMIN_ID);

    insertAuditEvent(
        UUID.fromString("00000000-0000-4000-8000-000000000301"),
        "ADMIN",
        ADMIN_ID,
        "ACCOUNT_VERIFIED",
        "ACCOUNT",
        VERIFIED_SUBJECT,
        "Mock identity fixture",
        "corr-verified",
        "{\"password\":\"must-not-leak\"}",
        Instant.parse("2026-12-12T18:00:00Z"));
    insertAuditEvent(
        UUID.fromString("00000000-0000-4000-8000-000000000302"),
        "SYSTEM",
        null,
        "PAYMENT_CAPTURED",
        "PAYMENT",
        PAYMENT_SUBJECT,
        "Biller confirmed",
        "corr-payment",
        "{\"cardNumber\":\"must-not-leak\"}",
        Instant.parse("2026-12-12T18:05:00Z"));
    insertAuditEvent(
        UUID.fromString("00000000-0000-4000-8000-000000000303"),
        "ADMIN",
        ADMIN_ID,
        "ACCOUNT_BLOCKED",
        "ACCOUNT",
        BLOCKED_SUBJECT,
        "Manual review",
        "corr-block",
        "{}",
        Instant.parse("2026-12-12T18:10:00Z"));
  }

  @Test
  void administratorSearchesAuditEventsWithoutLeakingMetadata() throws Exception {
    MvcResult unfiltered =
        getAuditEvents("?limit=2", ADMIN)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(2)))
            .andExpect(jsonPath("$[0].id").value("00000000-0000-4000-8000-000000000303"))
            .andExpect(jsonPath("$[0].actorType").value("ADMIN"))
            .andExpect(jsonPath("$[0].actorAccountId").value(ADMIN_ID.toString()))
            .andExpect(jsonPath("$[0].action").value("ACCOUNT_BLOCKED"))
            .andExpect(jsonPath("$[0].subjectType").value("ACCOUNT"))
            .andExpect(jsonPath("$[0].subjectId").value(BLOCKED_SUBJECT.toString()))
            .andExpect(jsonPath("$[0].ledgerTransactionId").doesNotExist())
            .andExpect(jsonPath("$[0].reason").value("Manual review"))
            .andExpect(jsonPath("$[0].correlationId").value("corr-block"))
            .andExpect(jsonPath("$[0].occurredAt").value("2026-12-12T18:10:00Z"))
            .andExpect(jsonPath("$[0].metadata").doesNotExist())
            .andExpect(jsonPath("$[1].id").value("00000000-0000-4000-8000-000000000302"))
            .andReturn();

    String body = unfiltered.getResponse().getContentAsString();
    assertAll(
        () -> assertFalse(body.contains("metadata"), "Audit metadata must not be exposed"),
        () -> assertFalse(body.contains("must-not-leak"), "Sensitive metadata leaked"),
        () -> assertFalse(body.contains("password"), "Credential field leaked"),
        () -> assertFalse(body.contains("cardNumber"), "Sensitive input leaked"));

    assertAll(
        () ->
            getAuditEvents("?action=ACCOUNT_VERIFIED", ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value("00000000-0000-4000-8000-000000000301")),
        () ->
            getAuditEvents("?subjectType=ACCOUNT&subjectId=" + BLOCKED_SUBJECT, ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value("00000000-0000-4000-8000-000000000303")),
        () ->
            getAuditEvents("?actorAccountId=" + ADMIN_ID, ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2))),
        () ->
            getAuditEvents("?correlationId=corr-payment", ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value("00000000-0000-4000-8000-000000000302")),
        () ->
            getAuditEvents("?from=2026-12-12T18:05:00Z&to=2026-12-12T18:10:00Z", ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value("00000000-0000-4000-8000-000000000302")));
  }

  @Test
  void customerAndSupportCannotReadAuditEvents() throws Exception {
    assertAll(
        () ->
            getAuditEvents("", CUSTOMER)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN")),
        () ->
            getAuditEvents("", SUPPORT)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN")));
  }

  @Test
  void unauthenticatedCallerCannotReadAuditEvents() throws Exception {
    mvc.perform(get(AUDIT_EVENTS))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void invalidLimitIsRejected() throws Exception {
    assertAll(
        () ->
            getAuditEvents("?limit=0", ADMIN)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR")),
        () ->
            getAuditEvents("?limit=201", ADMIN)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR")));
  }

  private ResultActions getAuditEvents(String query, RequestPostProcessor principal)
      throws Exception {
    return mvc.perform(get(AUDIT_EVENTS + query).with(principal));
  }

  private void insertAuditEvent(
      UUID id,
      String actorType,
      UUID actorAccountId,
      String action,
      String subjectType,
      UUID subjectId,
      String reason,
      String correlationId,
      String metadata,
      Instant occurredAt) {
    assertEquals(
        1,
        jdbc.update(
            """
            INSERT INTO audit_events (
                id, actor_account_id, actor_type, action, subject_type, subject_id,
                reason, correlation_id, metadata, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
            """,
            id,
            actorAccountId,
            actorType,
            action,
            subjectType,
            subjectId,
            reason,
            correlationId,
            metadata,
            Timestamp.from(occurredAt)));
  }

  private static RequestPostProcessor account(UUID accountId, String role) {
    return request -> {
      request.setUserPrincipal(accountId::toString);
      request.addUserRole(role);
      return request;
    };
  }
}
