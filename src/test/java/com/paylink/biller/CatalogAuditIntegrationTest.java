package com.paylink.biller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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

@SpringBootTest
@Testcontainers
class CatalogAuditIntegrationTest {

  private static final String ADMIN_BILLERS = "/api/v1/admin/billers";
  private static final String ADMIN_SERVICES = ADMIN_BILLERS + "/{billerCode}/services";
  private static final String AUDIT_EVENTS = "/api/v1/admin/audit-events";
  private static final byte[] TEST_SIGNING_KEY = new byte[32];

  private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-4000-8000-000000000401");
  private static final RequestPostProcessor ADMIN = account(ADMIN_ID, "ADMIN");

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
    jdbc.update(
        """
        INSERT INTO accounts (id, account_type, display_name, email, password_hash)
        VALUES (?, 'ADMIN', 'Catalog Audit Fixture Admin', 'catalog.audit.admin@example.test',
            'fixture')
        ON CONFLICT (id) DO NOTHING
        """,
        ADMIN_ID);
  }

  @Test
  void creatingBillerAndServiceWritesRealAuditEvents() throws Exception {
    UUID billerId = createBiller("AUDIT_CATALOG", "catalog-audit-biller");

    mvc.perform(createService("AUDIT_CATALOG", "AUDIT_SERVICE", "catalog-audit-service"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.code").value("AUDIT_SERVICE"));
    UUID serviceId =
        jdbc.queryForObject(
            """
            SELECT service.id FROM biller_services service
            JOIN billers biller ON biller.id = service.biller_id
            WHERE biller.code = 'AUDIT_CATALOG' AND service.code = 'AUDIT_SERVICE'
            """,
            UUID.class);

    Map<String, Object> billerAudit = auditRow("catalog-audit-biller");
    assertThat(billerAudit.get("actor_type")).isEqualTo("ADMIN");
    assertThat(billerAudit.get("actor_account_id")).isEqualTo(ADMIN_ID);
    assertThat(billerAudit.get("action")).isEqualTo("BILLER_CREATED");
    assertThat(billerAudit.get("subject_type")).isEqualTo("BILLER");
    assertThat(billerAudit.get("subject_id")).isEqualTo(billerId);
    assertThat(billerAudit.get("reason")).isEqualTo("Wire real catalog audit");
    assertThat((String) billerAudit.get("metadata"))
        .contains("AUDIT_CATALOG")
        .contains("Audit catalog biller");
    assertThat(billerAudit.get("occurred_at")).isNotNull();

    Map<String, Object> serviceAudit = auditRow("catalog-audit-service");
    assertThat(serviceAudit.get("actor_account_id")).isEqualTo(ADMIN_ID);
    assertThat(serviceAudit.get("action")).isEqualTo("SERVICE_CREATED");
    assertThat(serviceAudit.get("subject_type")).isEqualTo("BILLER_SERVICE");
    assertThat(serviceAudit.get("subject_id")).isEqualTo(serviceId);
    assertThat((String) serviceAudit.get("metadata")).contains("AUDIT_SERVICE").contains("5.00");

    mvc.perform(get(AUDIT_EVENTS).param("correlationId", "catalog-audit-biller").with(ADMIN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].actorType").value("ADMIN"))
        .andExpect(jsonPath("$[0].actorAccountId").value(ADMIN_ID.toString()))
        .andExpect(jsonPath("$[0].action").value("BILLER_CREATED"))
        .andExpect(jsonPath("$[0].subjectType").value("BILLER"))
        .andExpect(jsonPath("$[0].subjectId").value(billerId.toString()))
        .andExpect(jsonPath("$[0].reason").value("Wire real catalog audit"))
        .andExpect(jsonPath("$[0].correlationId").value("catalog-audit-biller"));
  }

  @Test
  void updatingBillerWritesBeforeAndAfterAuditEvent() throws Exception {
    UUID billerId = createBiller("AUDIT_UPDATE", "catalog-audit-update-create");

    mvc.perform(
            patch(ADMIN_BILLERS + "/{billerCode}", "AUDIT_UPDATE")
                .with(ADMIN)
                .header("X-Correlation-Id", "catalog-audit-update")
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"name":"Renamed audit biller","status":"DISABLED",
                     "reason":"Disable for audit check"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.billerId").value(billerId.toString()))
        .andExpect(jsonPath("$.status").value("DISABLED"));

    Map<String, Object> updateAudit = auditRow("catalog-audit-update");
    assertThat(updateAudit.get("action")).isEqualTo("BILLER_UPDATED");
    assertThat(updateAudit.get("subject_type")).isEqualTo("BILLER");
    assertThat(updateAudit.get("subject_id")).isEqualTo(billerId);
    assertThat(updateAudit.get("reason")).isEqualTo("Disable for audit check");
    assertThat((String) updateAudit.get("metadata"))
        .contains("AUDIT_UPDATE")
        .contains("Audit catalog biller")
        .contains("Renamed audit biller")
        .contains("ACTIVE")
        .contains("DISABLED");
  }

  private UUID createBiller(String code, String correlationId) throws Exception {
    mvc.perform(createBillerRequest(code, correlationId))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.code").value(code));
    return jdbc.queryForObject("SELECT id FROM billers WHERE code = ?", UUID.class, code);
  }

  private MockHttpServletRequestBuilder createBillerRequest(String code, String correlationId) {
    return post(ADMIN_BILLERS)
        .with(ADMIN)
        .header("X-Correlation-Id", correlationId)
        .contentType(APPLICATION_JSON)
        .content(
            """
            {"code":"%s","name":"Audit catalog biller","reason":"Wire real catalog audit"}
            """
                .formatted(code));
  }

  private MockHttpServletRequestBuilder createService(
      String billerCode, String serviceCode, String correlationId) {
    return post(ADMIN_SERVICES, billerCode)
        .with(ADMIN)
        .header("X-Correlation-Id", correlationId)
        .contentType(APPLICATION_JSON)
        .content(
            """
            {"code":"%s","name":"Audit service","minAmount":"5.00","maxAmount":"500.00",
             "reason":"Wire real catalog audit",
             "fields":[{"fieldCode":"account_number","label":"Account number",
                        "dataType":"STRING","required":true,
                        "validationPattern":"^[0-9]{10}$"}]}
            """
                .formatted(serviceCode));
  }

  private Map<String, Object> auditRow(String correlationId) {
    return jdbc.queryForMap(
        """
        SELECT actor_type, actor_account_id, action, subject_type, subject_id, reason,
               correlation_id, metadata::text AS metadata, occurred_at
        FROM audit_events WHERE correlation_id = ?
        """,
        correlationId);
  }

  private static RequestPostProcessor account(UUID accountId, String role) {
    return request -> {
      request.setUserPrincipal(accountId::toString);
      request.addUserRole(role);
      return request;
    };
  }
}
