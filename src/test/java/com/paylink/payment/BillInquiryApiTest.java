package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "paylink.billers.inquiry.fixture-enabled=true")
@Testcontainers
class BillInquiryApiTest {

  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String FIXTURE_PASSWORD = "Bill-Inquiry-Test!23";
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
  private static final UUID ELECTRICITY_SERVICE_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");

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
    Clock billInquiryTestClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;

  private MockMvc mvc;
  private static UUID customerAccountId;
  private static UUID agentAccountId;
  private static UUID supportAccountId;
  private static String customerToken;
  private static String agentToken;
  private static String supportToken;

  @BeforeEach
  void setUp() throws Exception {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    authenticate();
  }

  @Test
  void customerInquiresElectricityAndPersistsQuotedInquiry() throws Exception {
    JsonNode body =
        read(
            post(INQUIRIES)
                .with(bearer(customerToken))
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                     "inputs":{"meter_number":"1000000001"}}
                    """),
            200);

    UUID quoteId = UUID.fromString(body.required("quoteId").asString());
    Instant expiresAt = Instant.parse(body.required("expiresAt").asString());
    assertThat(body.required("billerReference").asString()).isEqualTo("EL-INV-1000000001");
    assertThat(body.required("billAmount").asString()).isEqualTo("350.00");
    assertThat(body.required("fee").asString()).isEqualTo("2.50");
    assertThat(body.required("total").asString()).isEqualTo("352.50");
    assertThat(body.required("currency").asString()).isEqualTo("EGP");
    assertThat(expiresAt).isEqualTo(NOW.plus(Duration.ofMinutes(5)));

    Map<String, Object> row =
        jdbc.queryForMap(
            """
            SELECT customer_account_id, initiated_by_account_id, service_id, status,
                   biller_reference, bill_amount, fee_amount, total_amount, input_values::text
            FROM bill_inquiries WHERE id = ?
            """,
            quoteId);
    assertThat(row.get("customer_account_id")).isEqualTo(customerAccountId);
    assertThat(row.get("initiated_by_account_id")).isEqualTo(customerAccountId);
    assertThat(row.get("service_id")).isEqualTo(ELECTRICITY_SERVICE_ID);
    assertThat(row.get("status")).isEqualTo("QUOTED");
    assertThat(row.get("biller_reference")).isEqualTo("EL-INV-1000000001");
    assertThat((java.math.BigDecimal) row.get("bill_amount")).isEqualByComparingTo("350.00");
    assertThat((java.math.BigDecimal) row.get("fee_amount")).isEqualByComparingTo("2.50");
    assertThat((java.math.BigDecimal) row.get("total_amount")).isEqualByComparingTo("352.50");
    assertThat(json.readTree((String) row.get("input_values")).required("meter_number").asString())
        .isEqualTo("1000000001");
    Timestamp storedExpiry =
        jdbc.queryForObject(
            "SELECT expires_at FROM bill_inquiries WHERE id = ?", Timestamp.class, quoteId);
    assertThat(storedExpiry.toInstant()).isEqualTo(expiresAt);
  }

  @Test
  void invalidInputsReturn400AndPersistNothing() throws Exception {
    int before = countInquiries();

    JsonNode body =
        read(
            post(INQUIRIES)
                .with(bearer(customerToken))
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                     "inputs":{"meter_number":"123"}}
                    """),
            400);

    assertThat(body.required("code").asString()).isEqualTo("VALIDATION_ERROR");
    assertThat(countInquiries()).isEqualTo(before);
  }

  @Test
  void unknownServiceReturns404AndDisabledServiceReturns409() throws Exception {
    JsonNode unknown =
        read(
            post(INQUIRIES)
                .with(bearer(customerToken))
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"billerCode":"NOPE","serviceCode":"NOPE","inputs":{}}
                    """),
            404);
    assertThat(unknown.required("code").asString()).isEqualTo("NOT_FOUND");

    UUID billerId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO billers (id, code, name, integration_key)
        VALUES (?, 'DISABLEDCO', 'Disabled Co', 'DISABLEDCO')
        """,
        billerId);
    jdbc.update(
        """
        INSERT INTO biller_services (biller_id, code, name, category, inquiry_supported,
            min_amount, max_amount, status)
        VALUES (?, 'OFF', 'Disabled Service', 'ELECTRICITY', true, 5.00, 10000.00, 'DISABLED')
        """,
        billerId);

    JsonNode disabled =
        read(
            post(INQUIRIES)
                .with(bearer(customerToken))
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"billerCode":"DISABLEDCO","serviceCode":"OFF","inputs":{}}
                    """),
            409);
    assertThat(disabled.required("code").asString()).isEqualTo("SERVICE_INACTIVE");
  }

  @Test
  void unauthenticatedAndNonCustomerCallersAreRejected() throws Exception {
    String requestBody =
        """
        {"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
         "inputs":{"meter_number":"1000000001"}}
        """;

    var unauthenticated =
        mvc.perform(post(INQUIRIES).contentType(APPLICATION_JSON).content(requestBody))
            .andReturn()
            .getResponse();
    assertEquals(401, unauthenticated.getStatus());

    JsonNode forbidden =
        read(
            post(INQUIRIES)
                .with(bearer(supportToken))
                .contentType(APPLICATION_JSON)
                .content(requestBody),
            403);
    assertThat(forbidden.required("code").asString()).isEqualTo("FORBIDDEN");

    JsonNode missingCustomer =
        read(
            post(INQUIRIES)
                .with(bearer(agentToken))
                .contentType(APPLICATION_JSON)
                .content(requestBody),
            400);
    assertThat(missingCustomer.required("code").asString()).isEqualTo("VALIDATION_ERROR");
  }

  @Test
  void agentInquiresForCustomerAndQuoteIsStoredForTargetCustomer() throws Exception {
    JsonNode body = agentInquiry(customerAccountId, 200);

    UUID quoteId = UUID.fromString(body.required("quoteId").asString());
    assertThat(body.required("billerReference").asString()).isEqualTo("EL-INV-1000000001");
    assertThat(body.required("billAmount").asString()).isEqualTo("350.00");
    assertThat(body.required("fee").asString()).isEqualTo("2.50");
    assertThat(body.required("total").asString()).isEqualTo("352.50");
    assertThat(body.required("currency").asString()).isEqualTo("EGP");

    Map<String, Object> row =
        jdbc.queryForMap(
            """
            SELECT customer_account_id, initiated_by_account_id, status
            FROM bill_inquiries WHERE id = ?
            """,
            quoteId);
    assertThat(row.get("customer_account_id")).isEqualTo(customerAccountId);
    assertThat(row.get("initiated_by_account_id")).isEqualTo(agentAccountId);
    assertThat(row.get("status")).isEqualTo("QUOTED");
  }

  @Test
  void customerCannotInquireForAnotherCustomerId() throws Exception {
    int before = countInquiries();

    JsonNode body =
        read(
            post(INQUIRIES)
                .with(bearer(customerToken))
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"customerId":"%s","billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                     "inputs":{"meter_number":"1000000001"}}
                    """
                        .formatted(agentAccountId)),
            403);

    assertThat(body.required("code").asString()).isEqualTo("FORBIDDEN");
    assertThat(countInquiries()).isEqualTo(before);
  }

  @Test
  void customerMaySendOwnCustomerId() throws Exception {
    JsonNode body =
        read(
            post(INQUIRIES)
                .with(bearer(customerToken))
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"customerId":"%s","billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                     "inputs":{"meter_number":"1000000001"}}
                    """
                        .formatted(customerAccountId)),
            200);

    UUID quoteId = UUID.fromString(body.required("quoteId").asString());
    assertThat(body.required("currency").asString()).isEqualTo("EGP");
    assertThat(
            jdbc.queryForObject(
                "SELECT customer_account_id FROM bill_inquiries WHERE id = ?", UUID.class, quoteId))
        .isEqualTo(customerAccountId);
  }

  @Test
  void agentInquiryRejectsUnknownNonCustomerAndBlockedTargets() throws Exception {
    int before = countInquiries();

    JsonNode unknown = agentInquiry(UUID.randomUUID(), 404);
    assertThat(unknown.required("code").asString()).isEqualTo("NOT_FOUND");

    JsonNode nonCustomer = agentInquiry(supportAccountId, 404);
    assertThat(nonCustomer.required("code").asString()).isEqualTo("NOT_FOUND");

    UUID blockedId = register("inquiry.blocked@example.test", "01000000084");
    jdbc.update(
        """
        UPDATE accounts
        SET is_blocked = TRUE,
            block_source = 'MANUAL',
            block_reason_code = 'MANUAL_REVIEW',
            block_reason = 'Synthetic manual review',
            blocked_by_account_id = ?,
            blocked_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        supportAccountId,
        blockedId);
    JsonNode blocked = agentInquiry(blockedId, 403);
    assertThat(blocked.required("code").asString()).isEqualTo("ACCOUNT_BLOCKED");

    assertThat(countInquiries()).isEqualTo(before);
  }

  private void authenticate() throws Exception {
    if (customerToken != null) {
      return;
    }
    customerAccountId = register("inquiry.customer@example.test", "01000000081");
    agentAccountId = register("inquiry.agent@example.test", "01000000082");
    supportAccountId = register("inquiry.support@example.test", "01000000085");
    jdbc.update("UPDATE accounts SET account_type = 'AGENT' WHERE id = ?", agentAccountId);
    jdbc.update("UPDATE accounts SET account_type = 'SUPPORT' WHERE id = ?", supportAccountId);
    customerToken = login("inquiry.customer@example.test");
    agentToken = login("inquiry.agent@example.test");
    supportToken = login("inquiry.support@example.test");
  }

  private JsonNode agentInquiry(UUID customerId, int expectedStatus) throws Exception {
    return read(
        post(INQUIRIES)
            .with(bearer(agentToken))
            .contentType(APPLICATION_JSON)
            .content(
                """
                {"customerId":"%s","billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                 "inputs":{"meter_number":"1000000001"}}
                """
                    .formatted(customerId)),
        expectedStatus);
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
                                "Bill Inquiry Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                FIXTURE_PASSWORD))))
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

  private int countInquiries() {
    return jdbc.queryForObject("SELECT count(*) FROM bill_inquiries", Integer.class);
  }

  private static org.springframework.test.web.servlet.request.RequestPostProcessor bearer(
      String token) {
    return request -> {
      request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
      return request;
    };
  }
}
