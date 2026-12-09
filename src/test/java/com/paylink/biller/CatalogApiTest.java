package com.paylink.biller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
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
