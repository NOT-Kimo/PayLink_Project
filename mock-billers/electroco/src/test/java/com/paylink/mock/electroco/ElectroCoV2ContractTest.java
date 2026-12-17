package com.paylink.mock.electroco;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
    classes = ElectroCoV2ContractTest.TestServer.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "electroco.signing-secret=test-electroco-secret")
class ElectroCoV2ContractTest {

  private static final String SECRET = "test-electroco-secret";
  private static final String SIGNATURE_HEADER = "X-ElectroCo-Signature";

  @LocalServerPort private int port;
  @Autowired private ObjectMapper objectMapper;

  @Test
  void signedV2InquiryQuotesIntegerPiasters() throws Exception {
    HttpResponse<String> response = signedPost("/v2/inquiries", "{\"meterId\":\"1000000001\"}");

    assertEquals(200, response.statusCode(), response.body());
    JsonNode quote = objectMapper.readTree(response.body());
    assertThat(quote.path("amountPiasters").isIntegralNumber()).isTrue();
    assertEquals(35000, quote.path("amountPiasters").asInt());
    assertEquals("EL-INV-1000000001", quote.path("invoiceRef").asString());
  }

  @Test
  void signedV2PaymentConfirmsAndStatusUsesOriginalReference() throws Exception {
    String reference = "PL-V2-FAST";
    String paymentBody =
        "{\"requestRef\":\""
            + reference
            + "\",\"meterId\":\"1000000001\",\"amountPiasters\":35000}";

    HttpResponse<String> payment = signedPost("/v2/payments", paymentBody);
    assertEquals(200, payment.statusCode(), payment.body());
    JsonNode result = objectMapper.readTree(payment.body());
    assertEquals("CONFIRMED", result.path("status").asString());
    assertEquals("EL-" + reference, result.path("receiptRef").asString());

    HttpResponse<String> status = signedGet("/v2/payments/" + reference);
    assertEquals(200, status.statusCode(), status.body());
    assertEquals(result, objectMapper.readTree(status.body()));
    assertEquals(result, objectMapper.readTree(signedGet("/v2/payments/" + reference).body()));
  }

  @Test
  void missingOrInvalidSignatureIsRejectedBeforeHandling() throws Exception {
    HttpResponse<String> unsigned =
        send(request("/v2/inquiries", "POST", "{\"meterId\":\"1000000001\"}", null));
    assertEquals(401, unsigned.statusCode());

    String body = "{\"meterId\":\"1000000001\"}";
    HttpResponse<String> wrongSignature =
        send(
            request(
                "/v2/inquiries",
                "POST",
                body,
                sign("wrong-secret", "POST", "/v2/inquiries", body)));
    assertEquals(401, wrongSignature.statusCode());

    String paymentBody =
        "{\"requestRef\":\"PL-V2-TAMPER\",\"meterId\":\"1000000001\",\"amountPiasters\":35000}";
    String signature = sign(SECRET, "POST", "/v2/payments", paymentBody);
    HttpResponse<String> tampered =
        send(request("/v2/payments", "POST", paymentBody.replace("35000", "1"), signature));
    assertEquals(401, tampered.statusCode());

    assertEquals(404, signedGet("/v2/payments/PL-V2-TAMPER").statusCode());
  }

  @Test
  void nonIntegerPiastersIsRejected() throws Exception {
    String decimalBody =
        "{\"requestRef\":\"PL-V2-DECIMAL\",\"meterId\":\"1000000001\",\"amountPiasters\":35000.5}";
    assertEquals(400, signedPost("/v2/payments", decimalBody).statusCode());

    String stringBody =
        "{\"requestRef\":\"PL-V2-STRING\",\"meterId\":\"1000000001\",\"amountPiasters\":\"35000\"}";
    assertEquals(400, signedPost("/v2/payments", stringBody).statusCode());
  }

  @Test
  void conflictingReplayIsRejectedWithoutChangingResult() throws Exception {
    String reference = "PL-V2-CONFLICT";
    String first =
        "{\"requestRef\":\""
            + reference
            + "\",\"meterId\":\"1000000001\",\"amountPiasters\":35000}";
    assertEquals(200, signedPost("/v2/payments", first).statusCode());

    String differentAmount =
        "{\"requestRef\":\""
            + reference
            + "\",\"meterId\":\"1000000001\",\"amountPiasters\":35001}";
    assertEquals(409, signedPost("/v2/payments", differentAmount).statusCode());

    HttpResponse<String> status = signedGet("/v2/payments/" + reference);
    assertEquals(200, status.statusCode());
    assertEquals(
        "EL-" + reference, objectMapper.readTree(status.body()).path("receiptRef").asString());
  }

  @Test
  void slowMeterDelaysV2PaymentReply() throws Exception {
    String reference = "PL-V2-SLOW";
    String body =
        "{\"requestRef\":\""
            + reference
            + "\",\"meterId\":\"1000000012\",\"amountPiasters\":35000}";

    long startedAt = System.nanoTime();
    HttpResponse<String> payment = signedPost("/v2/payments", body);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

    assertEquals(200, payment.statusCode(), payment.body());
    assertThat(elapsed).isGreaterThanOrEqualTo(Duration.ofSeconds(12));
    assertEquals("CONFIRMED", objectMapper.readTree(payment.body()).path("status").asString());
    assertEquals(200, signedGet("/v2/payments/" + reference).statusCode());
  }

  private HttpResponse<String> signedPost(String path, String body) throws Exception {
    return send(request(path, "POST", body, sign(SECRET, "POST", path, body)));
  }

  private HttpResponse<String> signedGet(String path) throws Exception {
    return send(request(path, "GET", null, sign(SECRET, "GET", path, "")));
  }

  private HttpResponse<String> send(HttpRequest request) throws Exception {
    try (HttpClient client = HttpClient.newHttpClient()) {
      return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
  }

  private HttpRequest request(String path, String method, String body, String signature) {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(25))
            .header("Content-Type", "application/json");
    if (signature != null) {
      builder.header(SIGNATURE_HEADER, signature);
    }
    return builder
        .method(
            method,
            body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body))
        .build();
  }

  private static String sign(String secret, String method, String path, String body)
      throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    byte[] canonical = (method + "\n" + path + "\n" + body).getBytes(StandardCharsets.UTF_8);
    return HexFormat.of().formatHex(mac.doFinal(canonical));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @ComponentScan("com.paylink.mock.electroco.api")
  static class TestServer {}
}
