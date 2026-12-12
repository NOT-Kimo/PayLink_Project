package com.paylink.fee;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paylink.fee.api.FeeQuote;
import com.paylink.fee.api.FeeQuotePort;
import com.paylink.fee.domain.FeeRuleAudit;
import com.paylink.fee.domain.FeeStrategy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "paylink.fees.persistence-enabled=true")
@Testcontainers
@Import(FeeAdminApiTest.Dependencies.class)
class FeeAdminApiTest {
  private static final String RULES = "/api/v1/admin/fee-rules";
  private static final String FIXTURE_PASSWORD = "Fee-Admin-Test!23";
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
  private static final UUID ELECTRICITY_SERVICE_ID = new UUID(0, 1);
  private static final UUID WATER_SERVICE_ID = new UUID(0, 2);
  private static final UUID MOBILE_SERVICE_ID = new UUID(0, 3);
  private static final UUID SERVICE_ID = new UUID(0, 101);
  private static final UUID BILLER_ID = new UUID(0, 201);

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
    properties.add("spring.flyway.locations", () -> "classpath:db/migration,classpath:db/fee");
    properties.add(
        "spring.flyway.placeholders.feeElectricityServiceId", ELECTRICITY_SERVICE_ID::toString);
    properties.add("spring.flyway.placeholders.feeWaterServiceId", WATER_SERVICE_ID::toString);
    properties.add("spring.flyway.placeholders.feeMobileServiceId", MOBILE_SERVICE_ID::toString);
    properties.add(
        "paylink.login.jwt.signing-key",
        () -> Base64.getEncoder().encodeToString(TEST_SIGNING_KEY));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Dependencies {
    @Bean
    FeeRuleAudit testAudit() {
      return mock(FeeRuleAudit.class);
    }

    @Bean
    @Primary
    Clock feeAdminTestClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private FeeRuleAudit audit;
  @Autowired private Flyway flyway;
  @Autowired private JdbcTemplate jdbc;
  private MockMvc mvc;
  private static UUID adminAccountId;
  private static String adminToken;
  private static String customerToken;

  @BeforeAll
  static void insertCatalogScenarios(@Autowired DataSource dataSource) {
    new ResourceDatabasePopulator(new ClassPathResource("fee/catalog-fixture.sql"))
        .execute(dataSource);
  }

  @BeforeEach
  void setUp() throws Exception {
    reset(audit);
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    authenticate();
  }

  @Test
  void openApiDescribesAllThreeAdminOperations() throws Exception {
    JsonNode document = read(get("/v3/api-docs"), 200);
    JsonNode paths = document.required("paths");
    var list = paths.required(RULES).required("get");
    var create = paths.required(RULES).required("post");
    var edit = paths.required(RULES + "/{ruleId}").required("patch");
    assertThat(list.required("responses").has("200")).isTrue();
    assertThat(create.required("responses").has("201")).isTrue();
    assertThat(edit.required("responses").has("200")).isTrue();
    for (JsonNode write : List.of(create, edit)) {
      String ref =
          write.requiredAt("/requestBody/content/application~1json/schema/$ref").asString();
      assertThat(document.requiredAt(ref.substring(1)).required("properties").propertyNames())
          .contains("type", "serviceId", "billerId", "amount", "tiers", "reason");
      assertThat(write.required("responses").propertyNames())
          .contains("400", "401", "403", "404", "409");
    }
  }

  @Test
  void seededServicesUseTheCatalogIdsAndConfiguredPrices() {
    FeeQuotePort pricing = context.getBean(FeeQuotePort.class);
    var electricity =
        pricing.quote(ELECTRICITY_SERVICE_ID, "ELECTROCO", new BigDecimal("350.00"), true, NOW);
    var water = pricing.quote(WATER_SERVICE_ID, "AQUACO", new BigDecimal("350.00"), false, NOW);
    var mobile = pricing.quote(MOBILE_SERVICE_ID, "TOPUPNET", new BigDecimal("100.34"), false, NOW);
    assertEquals(new BigDecimal("352.50"), electricity.total());
    assertEquals(new BigDecimal("1.00"), electricity.agentCommission().orElseThrow().amount());
    assertEquals(new BigDecimal("2.50"), water.fee());
    assertEquals(new BigDecimal("1.51"), mobile.fee());
    flyway.validate();
  }

  @Test
  void upgradesAnExistingV1AndDoesNotReseedOnRestart() {
    var config = flyway.getConfiguration();
    String schema = "z1_upgrade";
    var baseline =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations("classpath:db/migration")
            .target("1")
            .load();
    assertEquals(1, baseline.migrate().migrationsExecuted);
    var upgraded =
        Flyway.configure()
            .dataSource(config.getDataSource())
            .schemas(schema)
            .locations(config.getLocations())
            .placeholders(config.getPlaceholders())
            .load();
    assertThat(upgraded.migrate().migrations)
        .extracting(migration -> migration.version)
        .containsExactly("2", "3", "4", "5");
    upgraded.validate();
    assertEquals(0, upgraded.migrate().migrationsExecuted);
  }

  @Test
  void concurrentOverlappingCreatesSaveAndAuditOnlyOneRule() throws Exception {
    var start = new CyclicBarrier(2);
    String input = fixedRule(new UUID(0, 105));
    Callable<Integer> create =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return mvc.perform(postRule(input).with(admin())).andReturn().getResponse().getStatus();
        };
    try (var workers = Executors.newFixedThreadPool(2)) {
      var first = workers.submit(create);
      var second = workers.submit(create);
      assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(201, 409);
    }
    verify(audit).append(any());
  }

  @Test
  void savedEditsRepriceImmediatelyAndRejectedEditsLeaveTheRuleAndAuditUnchanged()
      throws Exception {
    UUID id = create(fixedRule(SERVICE_ID));
    FeeQuotePort pricing = context.getBean(FeeQuotePort.class);
    FeeQuote first = quote(pricing, SERVICE_ID);
    assertEquals(id, first.feeRuleId());
    assertEquals(new BigDecimal("2.50"), first.fee());

    mvc.perform(edit(id, "3.25", "Adjust test fee").with(admin())).andExpect(status().isOk());
    FeeQuote updated = quote(pricing, SERVICE_ID);
    assertEquals(id, updated.feeRuleId());
    assertEquals(new BigDecimal("3.25"), updated.fee());
    assertEquals(new BigDecimal("353.25"), updated.total());

    mvc.perform(edit(id, "-1.00", "Invalid fee").with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    mvc.perform(
            patch(RULES + "/{id}", id)
                .contentType(APPLICATION_JSON)
                .content("{\"rate\":\"0.015\",\"reason\":\"Invalid fixed-rule parameter\"}")
                .with(admin()))
        .andExpect(status().isBadRequest());
    mvc.perform(edit(id, "3.25", "Already current").with(admin())).andExpect(status().isOk());
    mvc.perform(edit(id, "1.00", "Customer change").with(customer()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    assertEquals(updated, quote(pricing, SERVICE_ID));

    var auditChange = ArgumentCaptor.forClass(FeeRuleAudit.Change.class);
    verify(audit, times(2)).append(auditChange.capture());
    List<FeeRuleAudit.Change> changes = auditChange.getAllValues();
    assertThat(changes)
        .extracting(FeeRuleAudit.Change::reason)
        .containsExactly("Create test fee", "Adjust test fee");
    for (FeeRuleAudit.Change change : changes) {
      assertEquals(adminAccountId, change.actorAccountId());
      assertThat(change.correlationId()).isNotBlank();
      assertEquals(SERVICE_ID, change.after().serviceId());
      assertEquals(id, change.after().rule().id());
    }
    var created = changes.getFirst();
    var edited = changes.getLast();
    assertNull(created.before());
    assertEquals(created.after(), edited.before());
    assertEquals(new FeeStrategy.Fixed(new BigDecimal("2.50")), created.after().rule().strategy());
    assertEquals(new FeeStrategy.Fixed(new BigDecimal("3.25")), edited.after().rule().strategy());
  }

  @Test
  void anAuditFailureRollsBackAnOtherwiseValidEdit() throws Exception {
    UUID serviceId = new UUID(0, 103);
    UUID id = create(fixedRule(serviceId));
    FeeQuotePort pricing = context.getBean(FeeQuotePort.class);
    FeeQuote original = quote(pricing, serviceId);
    doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Synthetic audit outage"))
        .when(audit)
        .append(any());

    mvc.perform(edit(id, "3.25", "Try to adjust test fee").with(admin()))
        .andExpect(status().is5xxServerError());
    assertEquals(original, quote(pricing, serviceId));
  }

  @Test
  void promotionsMayTouchButCannotOverlapForTheSameBiller() throws Exception {
    Instant before = NOW.minusSeconds(60);
    Instant after = NOW.plusSeconds(60);
    UUID expired = create(promotion(BILLER_ID, before, NOW));
    mvc.perform(postRule(promotion(BILLER_ID, before, after)).with(admin()))
        .andExpect(status().isConflict());
    UUID active = create(promotion(BILLER_ID, NOW, after));
    UUID otherBiller = create(promotion(new UUID(0, 202), before, after));

    JsonNode listed = read(get(RULES).with(admin()), 200);
    assertThat(listed.findValuesAsString("ruleId"))
        .contains(active.toString(), otherBiller.toString())
        .doesNotContain(expired.toString());
    UUID serviceId = new UUID(0, 104);
    UUID ordinary = create(fixedRule(serviceId));
    FeeQuotePort pricing = context.getBean(FeeQuotePort.class);
    var during = pricing.quote(serviceId, "PROMOCO", new BigDecimal("350.00"), true, NOW);
    assertEquals(ordinary, during.feeRuleId());
    assertEquals(active, during.promotionRuleId().orElseThrow());
    assertEquals(new BigDecimal("0.00"), during.agentCommission().orElseThrow().amount());
    assertEquals(
        new BigDecimal("2.50"),
        pricing.quote(serviceId, "PROMOCO", new BigDecimal("350.00"), true, after).fee());
  }

  @Test
  void feeTiersMustBeContiguousAndCoverTheCatalogServiceBounds() throws Exception {
    String tierDefinition =
        """
        {"type":"TIERED","serviceId":"%s","effectiveFrom":"%s","enabled":true,
         "tiers":[{"lowerBound":"%s","upperBound":"200.00","fee":"2.00"},
                  {"lowerBound":"%s","upperBound":"%s","fee":"4.00"}],
         "reason":"Set internet tiers"}
        """;
    UUID serviceId = new UUID(0, 102);
    mvc.perform(
            postRule(tierDefinition.formatted(serviceId, NOW, "24.99", "201.00", "400.00"))
                .with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    mvc.perform(
            postRule(tierDefinition.formatted(serviceId, NOW, "25.00", "200.00", "400.00"))
                .with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message").value("Fee tiers must cover the permitted service amounts"));
    mvc.perform(
            postRule(tierDefinition.formatted(serviceId, NOW, "24.99", "200.00", "399.99"))
                .with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.message").value("Fee tiers must cover the permitted service amounts"));
    UUID id = create(tierDefinition.formatted(serviceId, NOW, "24.99", "200.00", "400.00"));
    FeeQuotePort pricing = context.getBean(FeeQuotePort.class);
    assertEquals(
        new BigDecimal("2.00"),
        pricing.quote(serviceId, "DEMOCO", new BigDecimal("200.00"), false, NOW).fee());
    assertEquals(
        new BigDecimal("4.00"),
        pricing.quote(serviceId, "DEMOCO", new BigDecimal("200.01"), false, NOW).fee());
    mvc.perform(
            patch(RULES + "/{id}", id)
                .contentType(APPLICATION_JSON)
                .content(
                    """
        {"tiers":[{"lowerBound":"0.00","upperBound":null,"fee":"3.00"}],"reason":"Replace tiers"}
        """)
                .with(admin()))
        .andExpect(status().isOk());
    assertEquals(new BigDecimal("3.00"), quote(pricing, serviceId).fee());
  }

  @ParameterizedTest
  @MethodSource("adminRequests")
  void requiresAnAuthenticatedAdministrator(MockHttpServletRequestBuilder request)
      throws Exception {
    mvc.perform(request)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    mvc.perform(request.with(customer()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"));
  }

  @Test
  void rejectsMalformedBearerTokens() throws Exception {
    mvc.perform(get(RULES).with(bearer("not-a-token")))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  static Stream<MockHttpServletRequestBuilder> adminRequests() {
    return Stream.of(
        get(RULES),
        postRule(fixedRule(SERVICE_ID)),
        edit(new UUID(0, 401), "1.00", "Edit test fee"));
  }

  private UUID create(String body) throws Exception {
    return UUID.fromString(read(postRule(body).with(admin()), 201).required("ruleId").asString());
  }

  private JsonNode read(MockHttpServletRequestBuilder request, int expectedStatus)
      throws Exception {
    byte[] body =
        mvc.perform(request.accept(APPLICATION_JSON))
            .andExpect(status().is(expectedStatus))
            .andReturn()
            .getResponse()
            .getContentAsByteArray();
    return json.readTree(body);
  }

  private static FeeQuote quote(FeeQuotePort pricing, UUID serviceId) {
    return pricing.quote(serviceId, "DEMOCO", new BigDecimal("350.00"), false, NOW);
  }

  private static String fixedRule(UUID serviceId) {
    return """
        {"type":"FIXED","serviceId":"%s","amount":"2.50","effectiveFrom":"%s",
         "enabled":true,"reason":"Create test fee"}
        """
        .formatted(serviceId, NOW);
  }

  private static String promotion(UUID billerId, Instant start, Instant end) {
    return """
        {"type":"PROMOTION","billerId":"%s","name":"Test promotion","amount":"0.00",
         "effectiveFrom":"%s","effectiveTo":"%s","enabled":true,"reason":"Schedule test promotion"}
        """
        .formatted(billerId, start, end);
  }

  private static MockHttpServletRequestBuilder postRule(String body) {
    return post(RULES).contentType(APPLICATION_JSON).content(body);
  }

  private static MockHttpServletRequestBuilder edit(UUID id, String amount, String reason) {
    return patch(RULES + "/{ruleId}", id)
        .contentType(APPLICATION_JSON)
        .content(
            """
            {"amount":"%s","reason":"%s"}
            """
                .formatted(amount, reason));
  }

  private void authenticate() throws Exception {
    if (adminToken != null) {
      return;
    }
    adminAccountId = register("fee.admin@example.test", "01000000031");
    register("fee.customer@example.test", "01000000032");
    jdbc.update("UPDATE accounts SET account_type = 'ADMIN' WHERE id = ?", adminAccountId);
    adminToken = login("fee.admin@example.test");
    customerToken = login("fee.customer@example.test");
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
                                "Fee Admin Fixture",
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

  private RequestPostProcessor admin() {
    return bearer(adminToken);
  }

  private RequestPostProcessor customer() {
    return bearer(customerToken);
  }

  private static RequestPostProcessor bearer(String token) {
    return request -> {
      request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
      return request;
    };
  }
}
