package com.paylink.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerPort;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@Testcontainers
class BillerInquiryIntegrationTest {

  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String PASSWORD = "Bill-Inquiry-Test!23";
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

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

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @MockitoBean private BillerPort billers;

  private MockMvc mvc;
  private static UUID customerAccountId;
  private static String customerToken;

  @BeforeEach
  void setUp() throws Exception {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    reset(billers);
    authenticate();
  }

  @Test
  void defaultInquiryUsesIntegrationBillerPortAndReturnsCurrency() throws Exception {
    when(billers.inquire(any()))
        .thenReturn(
            BillerInquiryResult.quoted(new BigDecimal("123.45"), Optional.of("REAL-REF-1")));

    JsonNode body = inquire("1000000001", 200);
    UUID quoteId = UUID.fromString(body.required("quoteId").asString());
    ArgumentCaptor<BillerInquiry> captured = ArgumentCaptor.forClass(BillerInquiry.class);
    verify(billers).inquire(captured.capture());
    Map<String, Object> row =
        jdbc.queryForMap(
            """
            SELECT customer_account_id, initiated_by_account_id, biller_reference,
                   bill_amount, fee_amount, total_amount, status
            FROM bill_inquiries WHERE id = ?
            """,
            quoteId);

    assertAll(
        () -> assertEquals("REAL-REF-1", body.required("billerReference").asString()),
        () -> assertEquals("123.45", body.required("billAmount").asString()),
        () -> assertEquals("2.50", body.required("fee").asString()),
        () -> assertEquals("125.95", body.required("total").asString()),
        () -> assertEquals("EGP", body.required("currency").asString()),
        () -> assertEquals("ELECTROCO", captured.getValue().billerCode()),
        () -> assertEquals("ELECTRICITY", captured.getValue().serviceCode()),
        () -> assertEquals("1000000001", captured.getValue().inputs().get("meter_number")),
        () -> assertEquals(customerAccountId, row.get("customer_account_id")),
        () -> assertEquals(customerAccountId, row.get("initiated_by_account_id")),
        () -> assertEquals("REAL-REF-1", row.get("biller_reference")),
        () -> assertThat((BigDecimal) row.get("bill_amount")).isEqualByComparingTo("123.45"),
        () -> assertThat((BigDecimal) row.get("fee_amount")).isEqualByComparingTo("2.50"),
        () -> assertThat((BigDecimal) row.get("total_amount")).isEqualByComparingTo("125.95"),
        () -> assertEquals("QUOTED", row.get("status")));
  }

  @Test
  void billerInquiryWithoutReferenceIsAllowed() throws Exception {
    when(billers.inquire(any()))
        .thenReturn(BillerInquiryResult.quoted(new BigDecimal("50.00"), Optional.empty()));

    JsonNode body = inquire("1000000002", 200);
    UUID quoteId = UUID.fromString(body.required("quoteId").asString());

    assertAll(
        () ->
            assertThat(
                    body.path("billerReference").isMissingNode()
                        || body.path("billerReference").isNull())
                .isTrue(),
        () -> assertEquals("50.00", body.required("billAmount").asString()),
        () -> assertEquals("2.50", body.required("fee").asString()),
        () -> assertEquals("52.50", body.required("total").asString()),
        () -> assertEquals("EGP", body.required("currency").asString()),
        () ->
            assertThat(
                    jdbc.queryForObject(
                        "SELECT biller_reference FROM bill_inquiries WHERE id = ?",
                        String.class,
                        quoteId))
                .isNull());
  }

  @Test
  void billerFailureOrMissingAmountReturns503WithoutPersisting() throws Exception {
    int before =
        jdbc.queryForObject(
            "SELECT count(*) FROM bill_inquiries WHERE customer_account_id = ?",
            Integer.class,
            customerAccountId);
    when(billers.inquire(any()))
        .thenReturn(
            BillerInquiryResult.failed(
                BillerOutcome.NO_FINAL_RESULT,
                "PROVIDER_UNAVAILABLE",
                "ElectroCo did not return a final result."));

    JsonNode failed = inquire("1000000003", 503);
    assertThat(failed.required("code").asString()).isEqualTo("BILLER_UNAVAILABLE");

    when(billers.inquire(any()))
        .thenReturn(
            new BillerInquiryResult(
                BillerOutcome.CONFIRMED,
                Optional.empty(),
                Optional.of("REF-NO-AMOUNT"),
                Optional.empty(),
                Optional.empty()));
    JsonNode missingAmount = inquire("1000000004", 503);
    assertThat(missingAmount.required("code").asString()).isEqualTo("BILLER_UNAVAILABLE");
    verify(billers, times(2)).inquire(any());
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM bill_inquiries WHERE customer_account_id = ?",
                Integer.class,
                customerAccountId))
        .isEqualTo(before);
  }

  private JsonNode inquire(String meterNumber, int expectedStatus) throws Exception {
    var response =
        mvc.perform(
                post(INQUIRIES)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                         "inputs":{"meter_number":"%s"}}
                        """
                            .formatted(meterNumber)))
            .andReturn()
            .getResponse();
    assertEquals(expectedStatus, response.getStatus(), response.getContentAsString());
    return json.readTree(response.getContentAsByteArray());
  }

  private void authenticate() throws Exception {
    if (customerToken != null) {
      return;
    }
    customerAccountId =
        register("biller.inquiry.customer@example.test", "01000000086", "Biller Inquiry Fixture");
    customerToken = login("biller.inquiry.customer@example.test");
  }

  private UUID register(String email, String phone, String displayName) throws Exception {
    var response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                displayName,
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                PASSWORD))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
    return UUID.fromString(
        json.readTree(response.getContentAsByteArray()).required("accountId").asString());
  }

  private String login(String email) throws Exception {
    var response =
        mvc.perform(
                post("/api/v1/auth/login")
                    .contentType(APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    return json.readTree(response.getContentAsByteArray()).required("accessToken").asString();
  }
}
