package com.paylink.payment;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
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
class PaymentReplayTest {
  @Container static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @DynamicPropertySource
  static void configureDatasource(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", postgres::getJdbcUrl);
    properties.add("spring.datasource.username", postgres::getUsername);
    properties.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired private WebApplicationContext context;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void concurrentPostsWithTheSameKeyReturnOneAdmissionAndReserveTheTotalOnce() throws Exception {
    MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
    var signup =
        mvc.perform(
                post("/api/v1/auth/register")
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"displayName":"Replay Fixture","email":"replay@example.test",
                         "phone":"01000000042","password":"Demo-Only-HC1!23"}
                        """))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();
    JsonNode account = json.readTree(signup.getContentAsString());
    UUID accountId = UUID.fromString(account.required("accountId").asString());
    UUID walletId = UUID.fromString(account.required("walletId").asString());
    RequestPostProcessor customer =
        request -> {
          request.setUserPrincipal(accountId::toString);
          request.addUserRole("CUSTOMER");
          return request;
        };

    var funding =
        mvc.perform(
                post("/api/v1/wallet/topups/card")
                    .with(customer)
                    .header("Idempotency-Key", "hc1-fund")
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"amount":"500.00","paymentToken":"demo-approved"}
                        """))
            .andReturn()
            .getResponse();
    var inquiry =
        mvc.perform(
                post("/api/v1/bill-inquiries")
                    .with(customer)
                    .contentType(APPLICATION_JSON)
                    .content(
                        """
                        {"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY",
                         "inputs":{"meter_number":"1000000001"}}
                        """))
            .andReturn()
            .getResponse();

    // While inquiry is missing, probe payment routing with a synthetic ID. The fixture
    // assertions below must also pass before either reply can count as a successful admission.
    UUID quoteId =
        inquiry.getStatus() == 200
            ? UUID.fromString(
                json.readTree(inquiry.getContentAsString()).required("quoteId").asString())
            : new UUID(0, 42);
    String body = json.writeValueAsString(Map.of("quoteId", quoteId));
    var start = new CyclicBarrier(2);
    Callable<MockHttpServletResponse> pay =
        () -> {
          start.await(10, SECONDS);
          return mvc.perform(
                  post("/api/v1/payments")
                      .with(customer)
                      .header("Idempotency-Key", "demo-pay-01")
                      .contentType(APPLICATION_JSON)
                      .content(body))
              .andReturn()
              .getResponse();
        };

    var callers = Executors.newVirtualThreadPerTaskExecutor();
    try {
      var first = callers.submit(pay);
      var second = callers.submit(pay);
      var original = first.get(15, SECONDS);
      var replay = second.get(15, SECONDS);
      assertAll(
          () ->
              assertEquals(
                  List.of(202, 202),
                  List.of(original.getStatus(), replay.getStatus()),
                  "Two same-key POST /api/v1/payments requests"),
          () -> assertEquals(201, funding.getStatus(), "500.00 EGP card top-up fixture"),
          () -> assertEquals(200, inquiry.getStatus(), "ElectroCo quote fixture"));

      JsonNode quote = json.readTree(inquiry.getContentAsString());
      assertEquals("350.00", quote.required("billAmount").asString());
      assertEquals("2.50", quote.required("fee").asString());
      assertEquals("352.50", quote.required("total").asString());

      JsonNode admitted = json.readTree(original.getContentAsString());
      assertEquals(
          admitted, json.readTree(replay.getContentAsString()), "Replay the entire response");
      assertEquals("FundsHeld", admitted.required("status").asString());
      String reference = admitted.required("reference").asString();
      assertFalse(reference.isBlank());

      var payments =
          jdbc.queryForList(
              "SELECT id, reference FROM payments WHERE customer_account_id = ?", accountId);
      assertEquals(1, payments.size(), "One payment for this customer");
      var payment = payments.getFirst();
      assertEquals(reference, payment.get("reference"));
      assertEquals(
          List.of(Map.of("payment_id", payment.get("id"), "amount", new BigDecimal("352.50"))),
          jdbc.queryForList(
              "SELECT payment_id, amount FROM wallet_holds WHERE wallet_id = ?", walletId),
          "Exactly one hold for bill plus fee");
    } finally {
      callers.shutdownNow();
    }
  }
}
