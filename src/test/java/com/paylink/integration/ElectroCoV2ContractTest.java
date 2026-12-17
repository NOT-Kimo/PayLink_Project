package com.paylink.integration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import com.paylink.integration.infrastructure.ElectroCoAdapter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ElectroCoV2ContractTest {

  private static final UUID PAYMENT_ID = UUID.fromString("00000000-0000-4000-8000-000000000042");
  private static final String SECRET = "test-electroco-secret";

  private final ObjectMapper json = new ObjectMapper();
  private final List<RecordedRequest> requests = Collections.synchronizedList(new ArrayList<>());
  private HttpServer server;

  @AfterEach
  void stopStub() {
    if (server != null) {
      server.stop(0);
      server = null;
    }
  }

  @Test
  void inquirySignsV2RequestAndConvertsIntegerPiastersToEgp() throws Exception {
    URI base =
        stub(
            (exchange, body) -> {
              if ("POST".equals(exchange.getRequestMethod())
                  && "/v2/inquiries".equals(exchange.getRequestURI().getPath())) {
                respond(
                    exchange,
                    200,
                    "{\"amountPiasters\":35000,\"invoiceRef\":\"EL-INV-1000000001\"}");
              } else {
                respond(exchange, 404, "{}");
              }
            });
    ElectroCoAdapter adapter = adapter(base, SECRET, Duration.ofSeconds(2));

    BillerInquiryResult inquiry =
        adapter.inquire(
            new BillerInquiry("ELECTROCO", "ELECTRICITY", Map.of("meter_number", "1000000001")));

    assertEquals(BillerOutcome.CONFIRMED, inquiry.outcome());
    assertEquals(new BigDecimal("350.00"), inquiry.billAmount().orElseThrow());
    assertEquals(Optional.of("EL-INV-1000000001"), inquiry.billerReference());

    RecordedRequest request = single("POST", "/v2/inquiries");
    JsonNode sent = json.readTree(request.body());
    assertEquals("1000000001", sent.get("meterId").asString());
    assertTrue(sent.get("meterNumber") == null);
    assertEquals(expectedSignature("POST", "/v2/inquiries", request.body()), request.signature());
  }

  @Test
  void paymentSendsExactPiastersAndSignedStatusUsesOriginalReference() throws Exception {
    String reference = "PL-V2-001";
    URI base =
        stub(
            (exchange, body) -> {
              String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
              switch (route) {
                case "POST /v2/payments" ->
                    respond(
                        exchange,
                        200,
                        "{\"status\":\"CONFIRMED\",\"receiptRef\":\"EL-PL-V2-001\"}");
                case "GET /v2/payments/PL-V2-001" ->
                    respond(
                        exchange,
                        200,
                        "{\"status\":\"CONFIRMED\",\"receiptRef\":\"EL-PL-V2-001\"}");
                default -> respond(exchange, 404, "{}");
              }
            });
    ElectroCoAdapter adapter = adapter(base, SECRET, Duration.ofSeconds(2));

    BillerResult payment =
        adapter.submit(
            new BillerSubmission(
                "ELECTROCO",
                "ELECTRICITY",
                PAYMENT_ID,
                reference,
                Map.of("meter_number", "1000000001"),
                new BigDecimal("350.55")));

    assertEquals(BillerOutcome.CONFIRMED, payment.outcome());
    assertEquals(Optional.of("EL-PL-V2-001"), payment.billerReference());

    RecordedRequest submit = single("POST", "/v2/payments");
    JsonNode sent = json.readTree(submit.body());
    assertEquals(reference, sent.get("requestRef").asString());
    assertEquals("1000000001", sent.get("meterId").asString());
    assertTrue(sent.get("amountPiasters").isIntegralNumber());
    assertEquals(35055L, sent.get("amountPiasters").asLong());
    assertEquals(expectedSignature("POST", "/v2/payments", submit.body()), submit.signature());

    BillerResult status =
        adapter.queryStatus(
            new BillerStatusQuery("ELECTROCO", PAYMENT_ID, reference, Optional.of("EL-PL-V2-001")));

    assertEquals(BillerOutcome.CONFIRMED, status.outcome());
    assertEquals(Optional.of("EL-PL-V2-001"), status.billerReference());
    RecordedRequest query = single("GET", "/v2/payments/" + reference);
    assertEquals("", query.body());
    assertEquals(expectedSignature("GET", "/v2/payments/" + reference, ""), query.signature());
  }

  @Test
  void nonIntegerPiastersFromProviderIsNotAcceptedAsAnAmount() throws Exception {
    URI base =
        stub(
            (exchange, body) -> {
              if ("/v2/inquiries".equals(exchange.getRequestURI().getPath())) {
                respond(
                    exchange,
                    200,
                    "{\"amountPiasters\":35000.5,\"invoiceRef\":\"EL-INV-1000000001\"}");
              } else {
                respond(exchange, 200, "{\"status\":\"CONFIRMED\",\"receiptRef\":\"EL-PL-X\"}");
              }
            });
    ElectroCoAdapter adapter = adapter(base, SECRET, Duration.ofSeconds(2));

    BillerInquiryResult inquiry =
        adapter.inquire(
            new BillerInquiry("ELECTROCO", "ELECTRICITY", Map.of("meter_number", "1000000001")));

    assertEquals(BillerOutcome.NO_FINAL_RESULT, inquiry.outcome());
    assertEquals(Optional.of("UNEXPECTED_RESPONSE"), inquiry.reasonCode());
  }

  @Test
  void providerRejectingBadSignatureBecomesNoFinalResult() throws Exception {
    URI base = stub((exchange, body) -> respond(exchange, 401, "{}"));
    ElectroCoAdapter adapter = adapter(base, "wrong-secret", Duration.ofSeconds(2));

    BillerResult result =
        adapter.submit(
            new BillerSubmission(
                "ELECTROCO",
                "ELECTRICITY",
                PAYMENT_ID,
                "PL-V2-BAD-SIG",
                Map.of("meter_number", "1000000001"),
                new BigDecimal("350.00")));

    assertEquals(BillerOutcome.NO_FINAL_RESULT, result.outcome());
    assertEquals(Optional.of("PROVIDER_UNAVAILABLE"), result.reasonCode());
    RecordedRequest sent = single("POST", "/v2/payments");
    assertNotEquals(expectedSignature("POST", "/v2/payments", sent.body()), sent.signature());
  }

  private ElectroCoAdapter adapter(URI base, String secret, Duration deadline) {
    return new ElectroCoAdapter("ELECTROCO", base.toString(), deadline, secret, json);
  }

  private URI stub(Stub stub) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(
        Executors.newSingleThreadExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "biller-stub");
              thread.setDaemon(true);
              return thread;
            }));
    server.createContext(
        "/",
        exchange -> {
          String body = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
          requests.add(
              new RecordedRequest(
                  exchange.getRequestMethod(),
                  exchange.getRequestURI().getPath(),
                  body,
                  exchange.getRequestHeaders().getFirst("X-ElectroCo-Signature")));
          try {
            stub.handle(exchange, body);
          } finally {
            exchange.close();
          }
        });
    server.start();
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }

  private RecordedRequest single(String method, String path) {
    List<RecordedRequest> matches =
        requests.stream()
            .filter(request -> request.method().equals(method) && request.path().equals(path))
            .toList();
    assertEquals(1, matches.size(), "Expected one " + method + " " + path);
    return matches.get(0);
  }

  private static String expectedSignature(String method, String path, String body)
      throws Exception {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(SECRET.getBytes(UTF_8), "HmacSHA256"));
    byte[] canonical = (method + "\n" + path + "\n" + body).getBytes(UTF_8);
    return HexFormat.of().formatHex(mac.doFinal(canonical));
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }

  private record RecordedRequest(String method, String path, String body, String signature) {}

  @FunctionalInterface
  private interface Stub {
    void handle(HttpExchange exchange, String body) throws IOException;
  }
}
