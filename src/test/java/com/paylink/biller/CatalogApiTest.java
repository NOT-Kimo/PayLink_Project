package com.paylink.biller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.biller.api.CatalogPort;
import com.paylink.biller.api.CatalogResolution.Status;
import com.paylink.biller.domain.CatalogAudit;
import com.paylink.biller.domain.CatalogException;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
class CatalogApiTest {
  private static final String BILLERS = "/api/v1/billers";
  private static final String SERVICES = BILLERS + "/{billerCode}/services";
  private static final String ADMIN_BILLERS = "/api/v1/admin/billers";
  private static final String ADMIN_BILLER = ADMIN_BILLERS + "/{billerCode}";
  private static final String ADMIN_SERVICES = ADMIN_BILLER + "/services";
  private static final String ADMIN_SERVICE = ADMIN_SERVICES + "/{serviceCode}";

  private static final RequestPostProcessor ADMIN = account(new UUID(0, 301), "ADMIN");
  private static final RequestPostProcessor CUSTOMER = account(new UUID(0, 302), "CUSTOMER");
  private static final RequestPostProcessor AGENT = account(new UUID(0, 303), "AGENT");

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired private WebApplicationContext context;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private CatalogPort catalog;
  @MockitoBean private CatalogAudit audit;
  private MockMvc mvc;

  @DynamicPropertySource
  static void configureDatasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @Test
  void customersAndAgentsCanBrowseSeededBillersAndServiceFields() throws Exception {
    mvc.perform(get(BILLERS).with(CUSTOMER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].code", hasItems("ELECTROCO", "AQUACO", "TOPUPNET")));

    mvc.perform(get(SERVICES, "ELECTROCO").with(CUSTOMER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].code").value("ELECTRICITY"))
        .andExpect(jsonPath("$[0].currency").value("EGP"))
        .andExpect(jsonPath("$[0].minAmount").value("5.00"))
        .andExpect(jsonPath("$[0].maxAmount").value("10000.00"))
        .andExpect(jsonPath("$[0].fields[0].fieldCode").value("meter_number"))
        .andExpect(jsonPath("$[0].fields[0].required").value(true));

    mvc.perform(get(SERVICES, "AQUACO").with(AGENT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].code").value("WATER"))
        .andExpect(jsonPath("$[0].fields[0].fieldCode").value("customer_number"));

    mvc.perform(get(SERVICES, "TOPUPNET").with(AGENT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].code").value("TOPUP"))
        .andExpect(jsonPath("$[0].fields[*].fieldCode", contains("phone_number", "topup_amount")));
  }

  @Test
  void administratorCanCreateEditAndDisableBillersAndServices() throws Exception {
    String biller = "DEMO_CATALOG";
    String service = "DEMO_SERVICE";
    mvc.perform(createBiller(biller).with(ADMIN))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("ACTIVE"));
    mvc.perform(createService(biller, service).with(ADMIN))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("ACTIVE"));

    mvc.perform(
            patch(ADMIN_SERVICE, biller, service)
                .with(ADMIN)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"name":"Updated service","maxAmount":"600.00"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.minAmount").value("5.00"));
    mvc.perform(get(SERVICES, biller).with(CUSTOMER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].name").value("Updated service"))
        .andExpect(jsonPath("$[0].maxAmount").value("600.00"))
        .andExpect(jsonPath("$[0].fields[0].fieldCode").value("account_number"));

    var inputs = Map.of("account_number", "1234567890");
    var resolved = catalog.resolveActive(biller, service, inputs);
    assertThat(resolved.status()).isEqualTo(Status.RESOLVED);
    UUID serviceId = resolved.service().orElseThrow().serviceId();

    mvc.perform(
            patch(ADMIN_SERVICE, biller, service)
                .with(ADMIN)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"status":"DISABLED"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("DISABLED"));
    mvc.perform(get(SERVICES, biller).with(CUSTOMER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
    assertThat(catalog.resolveActive(biller, service, inputs).status()).isEqualTo(Status.INACTIVE);
    assertThat(catalog.findService(serviceId)).isEqualTo(resolved.service());

    mvc.perform(
            patch(ADMIN_BILLER, biller)
                .with(ADMIN)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"name":"Disabled demo biller","status":"DISABLED"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Disabled demo biller"))
        .andExpect(jsonPath("$.status").value("DISABLED"));
    mvc.perform(get(BILLERS).with(CUSTOMER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].code", not(hasItem(biller))));
    mvc.perform(get(SERVICES, biller).with(AGENT)).andExpect(status().isNotFound());
  }

  @Test
  void catalogPortNormalizesInputAndRejectsInvalidOrUnknownServices() {
    var inputs = Map.of("phone_number", " 01000000001 ", "topup_amount", "50.125");
    var resolved = catalog.resolveActive(" topupnet ", "topup", inputs);
    assertThat(resolved.status()).isEqualTo(Status.RESOLVED);
    assertThat(resolved.normalizedInputs())
        .isEqualTo(Map.of("phone_number", "01000000001", "topup_amount", "50.13"));
    assertThat(resolved.service().orElseThrow().serviceId()).isEqualTo(new UUID(0, 3));

    assertThat(catalog.resolveActive("TOPUPNET", "OTHER", inputs).status())
        .isEqualTo(Status.NOT_FOUND);
    assertThat(catalog.resolveActive("TOPUPNET", "TOPUP", Map.of()).status())
        .isEqualTo(Status.INVALID_INPUT);
    assertThat(
            catalog
                .resolveActive(
                    "TOPUPNET", "TOPUP", Map.of("phone_number", "01234", "topup_amount", "50.00"))
                .status())
        .isEqualTo(Status.INVALID_INPUT);
    assertThat(
            catalog
                .resolveActive(
                    "TOPUPNET",
                    "TOPUP",
                    Map.of("phone_number", "01000000001", "topup_amount", "4.99"))
                .status())
        .isEqualTo(Status.INVALID_INPUT);
    assertThat(
            catalog
                .resolveActive(
                    "ELECTROCO", "ELECTRICITY", Map.of("meter_number", "1000000001", "extra", "x"))
                .status())
        .isEqualTo(Status.INVALID_INPUT);
  }

  @Test
  void serviceFieldReplacementChangesTheRulesAndIncludesBothVersionsInTheAudit() throws Exception {
    String biller = "FIELDS_TEST";
    String service = "FIELDS_SERVICE";
    mvc.perform(createBiller(biller).with(ADMIN)).andExpect(status().isCreated());
    mvc.perform(createService(biller, service).with(ADMIN)).andExpect(status().isCreated());

    mvc.perform(
            patch(ADMIN_SERVICE, biller, service)
                .with(ADMIN)
                .contentType(APPLICATION_JSON)
                .header("X-Correlation-Id", "test-field-update")
                .content(
                    """
                    {"reason":"Accept six-digit accounts instead",
                     "fields":[{"fieldCode":"account_number","label":"Six-digit account",
                                 "dataType":"STRING","required":true,
                                 "validationPattern":"^[0-9]{6}$"}]}
                    """))
        .andExpect(status().isOk());
    mvc.perform(get(SERVICES, biller).with(AGENT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].fields[*].label", contains("Six-digit account")));
    assertThat(catalog.resolveActive(biller, service, Map.of("account_number", "123456")).status())
        .isEqualTo(Status.RESOLVED);
    assertThat(
            catalog.resolveActive(biller, service, Map.of("account_number", "1234567890")).status())
        .isEqualTo(Status.INVALID_INPUT);

    var changes = ArgumentCaptor.forClass(CatalogAudit.Change.class);
    verify(audit, times(3)).append(changes.capture());
    var edit = changes.getAllValues().getLast();
    assertThat(edit.actor())
        .isEqualTo(
            new CatalogAudit.Actor(
                new UUID(0, 301), "Accept six-digit accounts instead", "test-field-update"));
    assertThat(edit.action()).isEqualTo(CatalogAudit.Action.SERVICE_UPDATED);
    assertThat(edit.before()).isEqualTo(changes.getAllValues().get(1).after());
    assertThat(edit.after()).isNotEqualTo(edit.before());
  }

  @Test
  void auditFailureRollsBackTheCatalogChange() throws Exception {
    doThrow(
            new CatalogException(
                CatalogException.Code.CATALOG_AUDIT_UNAVAILABLE, "Synthetic audit failure"))
        .when(audit)
        .append(any());

    mvc.perform(createBiller("AUDIT_ROLLBACK").with(ADMIN))
        .andExpect(status().isServiceUnavailable());
    mvc.perform(get(BILLERS).with(CUSTOMER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[*].code", not(hasItem("AUDIT_ROLLBACK"))));
  }

  @Test
  void duplicateBillerAndServiceCodesReturnConflict() throws Exception {
    String biller = "DUPLICATE_TEST";
    String service = "SCOPED_SERVICE";
    mvc.perform(createBiller(biller).with(ADMIN)).andExpect(status().isCreated());
    mvc.perform(createBiller(biller).with(ADMIN)).andExpect(status().isConflict());
    mvc.perform(createService(biller, service).with(ADMIN)).andExpect(status().isCreated());
    mvc.perform(createService(biller, service).with(ADMIN)).andExpect(status().isConflict());

    mvc.perform(createBiller("DUPLICATE_OTHER").with(ADMIN)).andExpect(status().isCreated());
    mvc.perform(createService("DUPLICATE_OTHER", service).with(ADMIN))
        .andExpect(status().isCreated());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        """
        {"minAmount":"500.01","maxAmount":"500.00"}
        """,
        """
        {"currency":"USD"}
        """,
        """
        {"minAmount":5.00}
        """,
        """
        {"fields":[{"fieldCode":"meter_number","label":"Meter number","dataType":"STRING",
                    "required":true,"validationPattern":"["}]}
        """,
        """
        {"fields":[{"fieldCode":"meter_number","label":"Meter","dataType":"STRING","required":true},
                   {"fieldCode":"meter_number","label":"Second meter","dataType":"STRING",
                    "required":false}]}
        """
      })
  void invalidServiceChangesLeaveTheSavedServiceUnchanged(String body) throws Exception {
    mvc.perform(
            patch(ADMIN_SERVICE, "ELECTROCO", "ELECTRICITY")
                .with(ADMIN)
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    mvc.perform(get(SERVICES, "ELECTROCO").with(CUSTOMER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].minAmount").value("5.00"))
        .andExpect(jsonPath("$[0].maxAmount").value("10000.00"))
        .andExpect(jsonPath("$[0].fields[*].fieldCode", contains("meter_number")));
  }

  @ParameterizedTest
  @MethodSource("adminRequests")
  void adminWritesRequireAnAuthenticatedAdministrator(MockHttpServletRequestBuilder request)
      throws Exception {
    mvc.perform(request)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    mvc.perform(request.with(CUSTOMER))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
  }

  static Stream<MockHttpServletRequestBuilder> adminRequests() {
    return Stream.of(
        createBiller("FORBIDDEN_TEST"),
        patch(ADMIN_BILLER, "ELECTROCO")
            .contentType(APPLICATION_JSON)
            .content(
                """
                {"name":"Unapproved edit"}
                """),
        createService("ELECTROCO", "FORBIDDEN_TEST"),
        patch(ADMIN_SERVICE, "ELECTROCO", "ELECTRICITY")
            .contentType(APPLICATION_JSON)
            .content(
                """
                {"status":"DISABLED"}
                """));
  }

  @Test
  void migrationFromV1InstallsCatalogBeforeDependentMigrations() {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("catalog_upgrade")
        .target("1")
        .load()
        .migrate();
    Flyway upgrade =
        Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .schemas("catalog_upgrade")
            .target("3")
            .load();
    assertThatCode(upgrade::migrate).doesNotThrowAnyException();

    assertThat(upgrade.info().current().getVersion().getVersion()).isEqualTo("3");
    assertThat(
            jdbc.queryForList(
                """
                SELECT service.id
                FROM catalog_upgrade.biller_services service
                JOIN catalog_upgrade.billers biller ON biller.id = service.biller_id
                WHERE (biller.code, service.code) IN (
                    ('ELECTROCO', 'ELECTRICITY'), ('AQUACO', 'WATER'), ('TOPUPNET', 'TOPUP'))
                ORDER BY service.id
                """,
                UUID.class))
        .containsExactly(new UUID(0, 1), new UUID(0, 2), new UUID(0, 3));
    assertThat(
            jdbc.queryForList(
                "SELECT DISTINCT currency FROM catalog_upgrade.biller_services", String.class))
        .containsExactly("EGP");
    assertThatThrownBy(
            () -> jdbc.update("UPDATE catalog_upgrade.biller_services SET currency = 'USD'"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static MockHttpServletRequestBuilder createBiller(String code) {
    return post(ADMIN_BILLERS)
        .contentType(APPLICATION_JSON)
        .content(
            """
            {"code":"%s","name":"Demo biller"}
            """
                .formatted(code));
  }

  private static MockHttpServletRequestBuilder createService(
      String billerCode, String serviceCode) {
    return post(ADMIN_SERVICES, billerCode)
        .contentType(APPLICATION_JSON)
        .content(
            """
            {"code":"%s","name":"Demo service","minAmount":"5.00","maxAmount":"500.00",
             "fields":[{"fieldCode":"account_number","label":"Account number","dataType":"STRING",
                        "required":true,"validationPattern":"^[0-9]{10}$"}]}
            """
                .formatted(serviceCode));
  }

  private static RequestPostProcessor account(UUID accountId, String role) {
    return request -> {
      request.setUserPrincipal(accountId::toString);
      request.addUserRole(role);
      return request;
    };
  }
}
