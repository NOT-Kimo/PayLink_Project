package com.paylink.mock.electroco;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    classes = ElectroCoV1ContractTest.TestServer.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ElectroCoV1ContractTest {

  @LocalServerPort private int port;
  @Autowired private ObjectMapper objectMapper;

  @Test
  void healthEndpoint() throws Exception {
    assertEquals("UP", get("/health").path("status").asString());
  }

  @Test
  void normalMeterQuotesConfirmsAndCanBeLookedUpByPayLinkReference() throws Exception {
    String meter = "1000000001";
    String reference = "PL-ELECTROCO-FAST";
    String amount = inquiryAmount(meter);

    JsonNode payment = pay(reference, meter, amount);
    assertConfirmed(payment);
    assertEquals(payment, get("/v1/payments/" + reference));
    assertEquals(payment, get("/v1/payments/" + reference));
  }

  @Test
  void slowMeterQuotesSameAmountAndDelaysPaymentResponse() throws Exception {
    String meter = "1000000012";
    String reference = "PL-ELECTROCO-SLOW";
    String amount = inquiryAmount(meter);

    long startedAt = System.nanoTime();
    JsonNode payment = pay(reference, meter, amount);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

    assertThat(elapsed).isGreaterThanOrEqualTo(Duration.ofSeconds(12));
    assertConfirmed(payment);
    assertEquals(payment, get("/v1/payments/" + reference));
  }

  private String inquiryAmount(String meter) throws Exception {
    JsonNode quote = post("/v1/inquiries", Map.of("meterNumber", meter));
    assertThat(quote.path("amountEgp").isString()).isTrue();
    String amount = quote.path("amountEgp").asString();
    assertEquals("350.00", amount);
    assertThat(quote.path("invoiceRef").asString()).isNotBlank();
    return amount;
  }

  private JsonNode pay(String reference, String meter, String amount) throws Exception {
    return post(
        "/v1/payments", Map.of("reference", reference, "meterNumber", meter, "amountEgp", amount));
  }

  private void assertConfirmed(JsonNode payment) {
    assertEquals("CONFIRMED", payment.path("status").asString());
    assertThat(payment.path("providerRef").asString()).isNotBlank();
  }

  private JsonNode get(String path) throws Exception {
    return send(request(path).GET().build());
  }

  private JsonNode post(String path, Map<String, String> body) throws Exception {
    return send(
        request(path)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
            .build());
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .timeout(Duration.ofSeconds(25));
  }

  private JsonNode send(HttpRequest request) throws Exception {
    try (HttpClient client = HttpClient.newHttpClient()) {
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(
          200,
          response.statusCode(),
          () -> request.method() + " " + request.uri().getPath() + ": " + response.body());
      return objectMapper.readTree(response.body());
    }
  }

  // Start a real HTTP server even before the mock has any routes.
  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @ComponentScan("com.paylink.mock.electroco.api")
  static class TestServer {}
}
