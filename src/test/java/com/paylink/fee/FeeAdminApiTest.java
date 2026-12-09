package com.paylink.fee;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

import com.paylink.fee.api.FeeQuote;
import com.paylink.fee.api.FeeQuotePort;
import com.paylink.fee.domain.FeeRuleAudit;
import com.paylink.fee.domain.FeeStrategy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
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
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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

@SpringBootTest
@Testcontainers
@Import(FeeAdminApiTest.TimeFixture.class)
class FeeAdminApiTest {
  private static final String RULES = "/api/v1/admin/fee-rules";
  private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
  private static final UUID SERVICE_ID = new UUID(0, 101);
  private static final UUID BILLER_ID = new UUID(0, 201);
  private static final UUID ADMIN_ID = new UUID(0, 301);
  private static final RequestPostProcessor ADMIN = actor(ADMIN_ID, "ADMIN");
  private static final RequestPostProcessor CUSTOMER = actor(new UUID(0, 302), "CUSTOMER");

  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void datasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class TimeFixture {
    @Bean
    @Primary
    Clock feeAdminTestClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @MockitoBean private FeeRuleAudit audit;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).build();
  }

  @Test
  void savedEditsRepriceImmediatelyAndRejectedEditsLeaveTheRuleAndAuditUnchanged()
      throws Exception {
    UUID id = create(fixedRule(SERVICE_ID));
    FeeQuotePort pricing = context.getBean(FeeQuotePort.class);
    FeeQuote first = quote(pricing, SERVICE_ID);
    assertEquals(id, first.feeRuleId());
    assertEquals(new BigDecimal("2.50"), first.fee());

    mvc.perform(edit(id, "3.25", "Adjust test fee").with(ADMIN)).andExpect(status().isOk());
    FeeQuote updated = quote(pricing, SERVICE_ID);
    assertEquals(id, updated.feeRuleId());
    assertEquals(new BigDecimal("3.25"), updated.fee());
    assertEquals(new BigDecimal("353.25"), updated.total());

    mvc.perform(edit(id, "-1.00", "Invalid fee").with(ADMIN))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    mvc.perform(edit(id, "1.00", "Customer change").with(CUSTOMER))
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
      assertEquals(ADMIN_ID, change.actorAccountId());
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

    mvc.perform(edit(id, "3.25", "Try to adjust test fee").with(ADMIN))
        .andExpect(status().is5xxServerError());
    assertEquals(original, quote(pricing, serviceId));
  }

  @Test
  void promotionsMayTouchButCannotOverlapForTheSameBiller() throws Exception {
    Instant before = NOW.minusSeconds(60);
    Instant after = NOW.plusSeconds(60);
    UUID expired = create(promotion(BILLER_ID, before, NOW));
    mvc.perform(postRule(promotion(BILLER_ID, before, after)).with(ADMIN))
        .andExpect(status().isConflict());
    UUID active = create(promotion(BILLER_ID, NOW, after));
    UUID otherBiller = create(promotion(new UUID(0, 202), before, after));

    JsonNode listed = read(get(RULES).with(ADMIN), 200);
    assertThat(listed.findValuesAsString("ruleId"))
        .contains(active.toString(), otherBiller.toString())
        .doesNotContain(expired.toString());
  }

  @Test
  void rejectsGapsBetweenFeeTiers() throws Exception {
    String gappedTiers =
        """
        {"type":"TIERED","serviceId":"%s","effectiveFrom":"%s","enabled":true,
         "tiers":[{"lowerBound":"0.00","upperBound":"200.00","fee":"2.00"},
                  {"lowerBound":"201.00","upperBound":null,"fee":"4.00"}],
         "reason":"Set internet tiers"}
        """
            .formatted(new UUID(0, 102), NOW);
    mvc.perform(postRule(gappedTiers).with(ADMIN))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @ParameterizedTest
  @MethodSource("adminRequests")
  void requiresAnAuthenticatedAdministrator(MockHttpServletRequestBuilder request)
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
        get(RULES),
        postRule(fixedRule(SERVICE_ID)),
        edit(new UUID(0, 401), "1.00", "Edit test fee"));
  }

  private UUID create(String body) throws Exception {
    return UUID.fromString(read(postRule(body).with(ADMIN), 201).required("ruleId").asString());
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

  private static RequestPostProcessor actor(UUID accountId, String role) {
    return request -> {
      request.setUserPrincipal(accountId::toString);
      request.addUserRole(role);
      return request;
    };
  }
}
