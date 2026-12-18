package com.paylink.payment;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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

@SpringBootTest(
    properties = {
      "paylink.payments.dispatch-enabled=false",
      "paylink.billers.inquiry.fixture-enabled=true"
    })
@Testcontainers
class PaymentStatusApiTest {

  private static final String PAYMENTS = "/api/v1/payments";
  private static final String INQUIRIES = "/api/v1/bill-inquiries";
  private static final String PASSWORD = "Status-Test!23";
  private static final byte[] TEST_SIGNING_KEY =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final AtomicInteger SEQUENCE = new AtomicInteger();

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

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
  }

  @Test
  void ownerReadsFundsHeldPaymentStatusAndAmounts() throws Exception {
    Customer owner = registerCustomer();
    fund(owner, "500.00", "status-fund-01");
    UUID quoteId = inquire(owner);
    Response admitted = postPayment(owner.token(), "status-pay-01", quoteId);
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();

    Response response = getPayment(owner.token(), reference);

    assertEquals(200, response.status(), response.body());
    JsonNode body = json.readTree(response.body());
    assertAll(
        () -> assertEquals(reference, body.required("reference").asString()),
        () -> assertEquals("FundsHeld", body.required("status").asString()),
        () -> assertEquals("350.00", body.required("billAmount").asString()),
        () -> assertEquals("2.50", body.required("fee").asString()),
        () -> assertEquals("352.50", body.required("total").asString()),
        () -> assertEquals("EGP", body.required("currency").asString()),
        () ->
            assertTrue(
                body.path("failureCode").isMissingNode() || body.path("failureCode").isNull()),
        () -> assertTrue(body.path("reason").isMissingNode() || body.path("reason").isNull()));
  }

  @Test
  void ownerReadsRejectedPaymentStatusAndReason() throws Exception {
    Customer owner = registerCustomer();
    UUID quoteId = inquire(owner);
    Response rejected = postPayment(owner.token(), "status-pay-02", quoteId);
    assertEquals(422, rejected.status(), rejected.body());
    JsonNode error = json.readTree(rejected.body());
    String reference = error.required("paymentReference").asString();
    String message = error.required("message").asString();

    Response response = getPayment(owner.token(), reference);

    assertEquals(200, response.status(), response.body());
    JsonNode body = json.readTree(response.body());
    assertAll(
        () -> assertEquals(reference, body.required("reference").asString()),
        () -> assertEquals("Rejected", body.required("status").asString()),
        () -> assertEquals("350.00", body.required("billAmount").asString()),
        () -> assertEquals("2.50", body.required("fee").asString()),
        () -> assertEquals("352.50", body.required("total").asString()),
        () -> assertEquals("EGP", body.required("currency").asString()),
        () -> assertEquals("INSUFFICIENT_FUNDS", body.required("failureCode").asString()),
        () -> assertEquals(message, body.required("reason").asString()));
  }

  @Test
  void unknownReferenceReturns404() throws Exception {
    Customer owner = registerCustomer();

    Response response = getPayment(owner.token(), "PL-UNKNOWN-0001");

    assertAll(
        () -> assertEquals(404, response.status(), response.body()),
        () ->
            assertEquals("NOT_FOUND", json.readTree(response.body()).required("code").asString()));
  }

  @Test
  void anotherCustomerCannotReadPayment() throws Exception {
    Customer owner = registerCustomer();
    fund(owner, "500.00", "status-fund-04");
    UUID quoteId = inquire(owner);
    Response admitted = postPayment(owner.token(), "status-pay-04", quoteId);
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    Customer other = registerCustomer();

    Response response = getPayment(other.token(), reference);

    assertAll(
        () -> assertEquals(403, response.status(), response.body()),
        () -> assertEquals("FORBIDDEN", json.readTree(response.body()).required("code").asString()),
        () -> assertEquals(1, paymentCount(owner.accountId())));
  }

  @Test
  void unauthenticatedRequestReturns401() throws Exception {
    var response = mvc.perform(get(PAYMENTS + "/PL-UNKNOWN-0001")).andReturn().getResponse();
    JsonNode body = json.readTree(response.getContentAsByteArray());

    assertAll(
        () -> assertEquals(401, response.getStatus()),
        () -> assertEquals("UNAUTHENTICATED", body.required("code").asString()));
  }

  @Test
  void nonParticipantAgentCannotReadPayment() throws Exception {
    Customer owner = registerCustomer();
    fund(owner, "500.00", "status-fund-06");
    UUID quoteId = inquire(owner);
    Response admitted = postPayment(owner.token(), "status-pay-06", quoteId);
    assertEquals(202, admitted.status(), admitted.body());
    String reference = json.readTree(admitted.body()).required("reference").asString();
    Customer agentAccount = registerCustomer();
    jdbc.update(
        "UPDATE accounts SET account_type = 'AGENT' WHERE id = ?", agentAccount.accountId());
    String agentToken = login(agentAccount.email());

    Response response = getPayment(agentToken, reference);

    assertAll(
        () -> assertEquals(403, response.status(), response.body()),
        () ->
            assertEquals("FORBIDDEN", json.readTree(response.body()).required("code").asString()));
  }

  private Customer registerCustomer() throws Exception {
    int sequence = SEQUENCE.incrementAndGet();
    String email = "status.customer." + sequence + "@example.test";
    String phone = String.format("010%08d", 30000000 + sequence);
    var response =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of(
                                "displayName",
                                "Status Fixture",
                                "email",
                                email,
                                "phone",
                                phone,
                                "password",
                                PASSWORD))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
    JsonNode account = json.readTree(response.getContentAsByteArray());
    return new Customer(
        UUID.fromString(account.required("accountId").asString()), login(email), email);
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

  private void fund(Customer customer, String amount, String key) throws Exception {
    var response =
        mvc.perform(
                post("/api/v1/wallet/topups/card")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                    .header("Idempotency-Key", key)
                    .contentType(APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of("amount", amount, "paymentToken", "demo-approved"))))
            .andReturn()
            .getResponse();
    assertEquals(201, response.getStatus(), response.getContentAsString());
  }

  private UUID inquire(Customer customer) throws Exception {
    var response =
        mvc.perform(
                post(INQUIRIES)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                         "inputs":{"meter_number":"1000000001"}}
                        """))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus(), response.getContentAsString());
    JsonNode body = json.readTree(response.getContentAsByteArray());
    return UUID.fromString(body.required("quoteId").asString());
  }

  private Response postPayment(String token, String idempotencyKey, UUID quoteId) throws Exception {
    MockHttpServletRequestBuilder request =
        post(PAYMENTS)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .header("Idempotency-Key", idempotencyKey)
            .contentType(APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("quoteId", quoteId.toString())));
    var response = mvc.perform(request).andReturn().getResponse();
    return new Response(response.getStatus(), response.getContentAsString());
  }

  private Response getPayment(String token, String reference) throws Exception {
    var response =
        mvc.perform(
                get(PAYMENTS + "/" + reference)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
            .andReturn()
            .getResponse();
    return new Response(response.getStatus(), response.getContentAsString());
  }

  private int paymentCount(UUID customerId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM payments WHERE customer_account_id = ?", Integer.class, customerId);
  }

  private record Customer(UUID accountId, String token, String email) {}

  private record Response(int status, String body) {}
}
