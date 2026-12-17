package com.paylink.integration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import com.paylink.integration.infrastructure.AquaCoAdapter;
import com.paylink.integration.infrastructure.BillerAdapterRegistry;
import com.paylink.integration.infrastructure.ElectroCoAdapter;
import com.paylink.integration.infrastructure.TopUpNetAdapter;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class BillerContractTest {

  private static final UUID PAYMENT_ID = UUID.fromString("00000000-0000-4000-8000-000000000042");
  private static final String ELECTROCO_SECRET = "test-electroco-secret";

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
  void electroCoQuotesBillAndConfirmsWithStableReference() throws Exception {
    URI base =
        stub(
            (exchange, body) -> {
              switch (exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath()) {
                case "POST /v2/inquiries" ->
                    respond(
                        exchange,
                        200,
                        "{\"amountPiasters\":35000,\"invoiceRef\":\"EL-INV-1000000001\"}");
                case "POST /v2/payments" ->
                    respond(
                        exchange, 200, "{\"status\":\"CONFIRMED\",\"receiptRef\":\"EL-PL-001\"}");
                case "GET /v2/payments/PL-001" ->
                    respond(
                        exchange, 200, "{\"status\":\"CONFIRMED\",\"receiptRef\":\"EL-PL-001\"}");
                default -> respond(exchange, 404, "{}");
              }
            });
    ElectroCoAdapter adapter =
        new ElectroCoAdapter(
            "ELECTROCO", base.toString(), Duration.ofSeconds(2), ELECTROCO_SECRET, json);

    BillerInquiryResult inquiry =
        adapter.inquire(
            new BillerInquiry("ELECTROCO", "ELECTRICITY", Map.of("meter_number", "1000000001")));

    assertEquals(BillerOutcome.CONFIRMED, inquiry.outcome());
    assertEquals(new BigDecimal("350.00"), inquiry.billAmount().orElseThrow());
    assertEquals(Optional.of("EL-INV-1000000001"), inquiry.billerReference());

    BillerResult payment =
        adapter.submit(
            new BillerSubmission(
                "ELECTROCO",
                "ELECTRICITY",
                PAYMENT_ID,
                "PL-001",
                Map.of("meter_number", "1000000001"),
                new BigDecimal("350.00")));

    assertEquals(BillerOutcome.CONFIRMED, payment.outcome());
    assertEquals(Optional.of("EL-PL-001"), payment.billerReference());

    BillerResult status =
        adapter.queryStatus(
            new BillerStatusQuery("ELECTROCO", PAYMENT_ID, "PL-001", Optional.of("EL-PL-001")));

    assertEquals(BillerOutcome.CONFIRMED, status.outcome());
    assertEquals(Optional.of("EL-PL-001"), status.billerReference());
    assertEquals(
        1,
        requests.stream()
            .filter(request -> request.method().equals("POST"))
            .filter(request -> request.path().equals("/v2/payments"))
            .count());

    JsonNode paymentBody =
        json.readTree(
            requests.stream()
                .filter(request -> request.path().equals("/v2/payments"))
                .findFirst()
                .orElseThrow()
                .body());
    assertEquals("PL-001", paymentBody.get("requestRef").asString());
    assertEquals("1000000001", paymentBody.get("meterId").asString());
    assertEquals(35000, paymentBody.get("amountPiasters").asInt());
  }

  @Test
  void aquaCoRefusalMapsOverBillToSafeReasonAndMessage() throws Exception {
    URI base =
        stub(
            (exchange, body) -> {
              if (!exchange.getRequestURI().getPath().equals("/soap")) {
                respond(exchange, 404, "{}");
              } else if (body.contains("<Payment>")) {
                respond(
                    exchange,
                    200,
                    soap(
                        "<PaymentResponse><Result>REFUSED</Result>"
                            + "<Code>OVER_BILL</Code></PaymentResponse>"));
              } else {
                respond(
                    exchange,
                    200,
                    soap(
                        "<InquiryResponse><AmountEGP>350.00</AmountEGP>"
                            + "<BillRef>AQ-INV-2000000001</BillRef></InquiryResponse>"));
              }
            });
    AquaCoAdapter adapter = new AquaCoAdapter("AQUACO", base.toString(), Duration.ofSeconds(2));

    BillerInquiryResult inquiry =
        adapter.inquire(
            new BillerInquiry("AQUACO", "WATER", Map.of("customer_number", "2000000001")));

    assertEquals(BillerOutcome.CONFIRMED, inquiry.outcome());
    assertEquals(new BigDecimal("350.00"), inquiry.billAmount().orElseThrow());
    assertEquals(Optional.of("AQ-INV-2000000001"), inquiry.billerReference());
    assertTrue(requests.getFirst().body().contains("<CustomerNumber>2000000001</CustomerNumber>"));

    BillerResult refused =
        adapter.submit(
            new BillerSubmission(
                "AQUACO",
                "WATER",
                PAYMENT_ID,
                "PL-002",
                Map.of("customer_number", "2000000009"),
                new BigDecimal("350.00")));

    assertEquals(BillerOutcome.REFUSED, refused.outcome());
    assertEquals(Optional.of("AMOUNT_EXCEEDS_BILL"), refused.reasonCode());
    assertTrue(refused.message().orElseThrow().toLowerCase().contains("exceeds the bill"));
    assertTrue(refused.billerReference().isEmpty());
    RecordedRequest paymentRequest =
        requests.stream()
            .filter(request -> request.body().contains("<Payment>"))
            .findFirst()
            .orElseThrow();
    assertTrue(paymentRequest.body().contains("<PayLinkRef>PL-002</PayLinkRef>"));
    assertTrue(paymentRequest.body().contains("<AmountEGP>350.00</AmountEGP>"));
  }

  @Test
  void topUpNetAcceptsAsynchronousSubmissionAndQueriesWithoutResubmitting() throws Exception {
    AtomicInteger statusCalls = new AtomicInteger();
    URI base =
        stub(
            (exchange, body) -> {
              switch (exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath()) {
                case "POST /v1/topups" ->
                    respond(
                        exchange, 202, "{\"status\":\"ACCEPTED\",\"providerRef\":\"TU-PL-003\"}");
                case "GET /v1/topups/PL-003" -> {
                  if (statusCalls.getAndIncrement() == 0) {
                    respond(
                        exchange,
                        200,
                        "{\"reference\":\"PL-003\",\"providerRef\":\"TU-PL-003\","
                            + "\"status\":\"PENDING\"}");
                  } else {
                    respond(
                        exchange,
                        200,
                        "{\"reference\":\"PL-003\",\"providerRef\":\"TU-PL-003\","
                            + "\"status\":\"SUCCESS\"}");
                  }
                }
                default -> respond(exchange, 404, "{}");
              }
            });
    TopUpNetAdapter adapter =
        new TopUpNetAdapter(
            "TOPUPNET",
            base.toString(),
            "http://app:8080/api/v1/callbacks/topupnet",
            Duration.ofSeconds(2),
            json);

    BillerResult accepted =
        adapter.submit(
            new BillerSubmission(
                "TOPUPNET",
                "TOPUP",
                PAYMENT_ID,
                "PL-003",
                Map.of("phone_number", "01000000001", "topup_amount", "50.00"),
                new BigDecimal("50.00")));

    assertEquals(BillerOutcome.ACCEPTED, accepted.outcome());
    assertEquals(Optional.of("TU-PL-003"), accepted.billerReference());

    JsonNode submission =
        json.readTree(
            requests.stream()
                .filter(request -> request.path().equals("/v1/topups"))
                .findFirst()
                .orElseThrow()
                .body());
    assertEquals("01000000001", submission.get("phoneNumber").asString());
    assertEquals("50.00", submission.get("amountEgp").asString());
    assertEquals("PL-003", submission.get("reference").asString());
    assertEquals(
        "http://app:8080/api/v1/callbacks/topupnet", submission.get("callbackUrl").asString());

    BillerResult pending =
        adapter.queryStatus(
            new BillerStatusQuery("TOPUPNET", PAYMENT_ID, "PL-003", Optional.empty()));
    assertEquals(BillerOutcome.ACCEPTED, pending.outcome());

    BillerResult completed =
        adapter.queryStatus(
            new BillerStatusQuery("TOPUPNET", PAYMENT_ID, "PL-003", Optional.empty()));
    assertEquals(BillerOutcome.CONFIRMED, completed.outcome());
    assertEquals(Optional.of("TU-PL-003"), completed.billerReference());
    assertEquals(
        1,
        requests.stream()
            .filter(request -> request.path().equals("/v1/topups"))
            .filter(request -> request.method().equals("POST"))
            .count());
  }

  @Test
  void topUpNetFailedStatusMapsToRefusedWithSafeReason() throws Exception {
    URI base =
        stub(
            (exchange, body) ->
                respond(
                    exchange,
                    200,
                    "{\"reference\":\"PL-004\",\"providerRef\":\"TU-PL-004\","
                        + "\"status\":\"FAILED\",\"reason\":\"PROVIDER_DECLINED\"}"));
    TopUpNetAdapter adapter =
        new TopUpNetAdapter(
            "TOPUPNET",
            base.toString(),
            "http://app:8080/api/v1/callbacks/topupnet",
            Duration.ofSeconds(2),
            json);

    BillerResult result =
        adapter.queryStatus(
            new BillerStatusQuery("TOPUPNET", PAYMENT_ID, "PL-004", Optional.empty()));

    assertEquals(BillerOutcome.REFUSED, result.outcome());
    assertEquals(Optional.of("PROVIDER_DECLINED"), result.reasonCode());
    assertTrue(result.message().orElseThrow().toLowerCase().contains("declined"));
  }

  @Test
  void elapsedLiveDeadlineReturnsNoFinalResult() throws Exception {
    URI base =
        stub(
            (exchange, body) -> {
              try {
                Thread.sleep(600);
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              }
              respond(exchange, 200, "{\"status\":\"CONFIRMED\",\"providerRef\":\"EL-PL-SLOW\"}");
            });
    ElectroCoAdapter adapter =
        new ElectroCoAdapter(
            "ELECTROCO", base.toString(), Duration.ofMillis(120), ELECTROCO_SECRET, json);

    long started = System.nanoTime();
    BillerResult result =
        adapter.submit(
            new BillerSubmission(
                "ELECTROCO",
                "ELECTRICITY",
                PAYMENT_ID,
                "PL-005",
                Map.of("meter_number", "1000000012"),
                new BigDecimal("350.00")));
    long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

    assertEquals(BillerOutcome.NO_FINAL_RESULT, result.outcome());
    assertEquals(Optional.of("PROVIDER_UNAVAILABLE"), result.reasonCode());
    assertTrue(result.billerReference().isEmpty());
    assertTrue(elapsedMillis < 600, "Caller should stop at its own configured deadline");
  }

  @Test
  void registryRejectsUnknownBillerWithoutCallingAProvider() {
    BillerAdapterRegistry registry = new BillerAdapterRegistry(List.of());

    BillerResult result =
        registry.queryStatus(
            new BillerStatusQuery("UNKNOWN", PAYMENT_ID, "PL-006", Optional.empty()));

    assertEquals(BillerOutcome.NO_FINAL_RESULT, result.outcome());
    assertEquals(Optional.of("BILLER_NOT_CONFIGURED"), result.reasonCode());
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
                  exchange.getRequestMethod(), exchange.getRequestURI().getPath(), body));
          try {
            stub.handle(exchange, body);
          } finally {
            exchange.close();
          }
        });
    server.start();
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }

  private static String soap(String body) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\">"
        + "<soap:Body>"
        + body
        + "</soap:Body></soap:Envelope>";
  }

  private record RecordedRequest(String method, String path, String body) {}

  @FunctionalInterface
  private interface Stub {
    void handle(HttpExchange exchange, String body) throws IOException;
  }
}
