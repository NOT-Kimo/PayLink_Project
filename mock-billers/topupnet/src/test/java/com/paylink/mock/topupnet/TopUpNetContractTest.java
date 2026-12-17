package com.paylink.mock.topupnet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
    classes = TopUpNetContractTest.TestServer.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "topupnet.callback-token=test-topupnet-callback-token")
class TopUpNetContractTest {

  private final HttpClient client = HttpClient.newHttpClient();
  private final BlockingQueue<CapturedCallback> callbacks = new ArrayBlockingQueue<>(10);
  private HttpServer callbackServer;
  private String callbackUrl;

  @LocalServerPort private int port;
  @Autowired private ObjectMapper json;

  @BeforeEach
  void startCallbackServer() throws IOException {
    callbackServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    callbackServer.createContext(
        "/callbacks",
        exchange -> {
          String body =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          String token = exchange.getRequestHeaders().getFirst("X-Mock-Callback-Token");
          callbacks.add(new CapturedCallback(body, token));
          byte[] accepted = "{}".getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, accepted.length);
          exchange.getResponseBody().write(accepted);
          exchange.close();
        });
    callbackServer.start();
    callbackUrl = "http://127.0.0.1:" + callbackServer.getAddress().getPort() + "/callbacks";
  }

  @AfterEach
  void stopCallbackServer() {
    callbackServer.stop(0);
    client.close();
  }

  @Test
  void healthReportsUp() throws Exception {
    var response =
        client.send(request("/health").GET().build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), () -> "GET /health: " + response.body());
    assertEquals("UP", json.readTree(response.body()).path("status").asString());
  }

  @Test
  void acceptsFirstThenSendsSuccessCallbackOnce() throws Exception {
    long started = System.nanoTime();
    HttpResponse<String> reply = postTopUp("01000000001", "PL-TOPUP-OK", "50.00");

    assertEquals(202, reply.statusCode(), () -> "POST /v1/topups: " + reply.body());
    JsonNode accepted = json.readTree(reply.body());
    assertEquals("ACCEPTED", accepted.path("status").asString());
    String providerRef = accepted.path("providerRef").asString();
    assertEquals("TU-PL-TOPUP-OK", providerRef);
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));

    assertEquals("PENDING", status("PL-TOPUP-OK").path("status").asString());

    JsonNode callback = awaitCallback();
    assertEquals("evt-PL-TOPUP-OK", callback.path("eventId").asString());
    assertEquals("PL-TOPUP-OK", callback.path("reference").asString());
    assertEquals(providerRef, callback.path("providerRef").asString());
    assertEquals("SUCCESS", callback.path("status").asString());
    assertThat(Duration.ofNanos(System.nanoTime() - started))
        .isGreaterThanOrEqualTo(Duration.ofSeconds(2));

    JsonNode finalStatus = status("PL-TOPUP-OK");
    assertEquals("SUCCESS", finalStatus.path("status").asString());
    assertEquals(providerRef, finalStatus.path("providerRef").asString());

    HttpResponse<String> replay = postTopUp("01000000001", "PL-TOPUP-OK", "50.00");
    assertEquals(202, replay.statusCode());
    assertEquals(providerRef, json.readTree(replay.body()).path("providerRef").asString());
    assertNull(callbacks.poll(1, TimeUnit.SECONDS), "A replay must not send another callback");
  }

  @Test
  void failureFixtureSendsFailedCallbackWithReason() throws Exception {
    assertEquals(202, postTopUp("01000000009", "PL-TOPUP-FAIL", "50.00").statusCode());

    JsonNode callback = awaitCallback();
    assertEquals("evt-PL-TOPUP-FAIL", callback.path("eventId").asString());
    assertEquals("PL-TOPUP-FAIL", callback.path("reference").asString());
    assertEquals("FAILED", callback.path("status").asString());
    assertEquals("PROVIDER_DECLINED", callback.path("reasonCode").asString());

    JsonNode status = status("PL-TOPUP-FAIL");
    assertEquals("FAILED", status.path("status").asString());
    assertEquals("PROVIDER_DECLINED", status.path("reason").asString());
  }

  @Test
  void doubleCallbackFixtureSendsSuccessTwice() throws Exception {
    assertEquals(202, postTopUp("01000000012", "PL-TOPUP-DOUBLE", "50.00").statusCode());

    JsonNode first = awaitCallback();
    JsonNode second = awaitCallback();
    for (JsonNode callback : List.of(first, second)) {
      assertEquals("evt-PL-TOPUP-DOUBLE", callback.path("eventId").asString());
      assertEquals("PL-TOPUP-DOUBLE", callback.path("reference").asString());
      assertEquals("SUCCESS", callback.path("status").asString());
    }
    assertEquals(first.path("providerRef").asString(), second.path("providerRef").asString());
    assertNull(callbacks.poll(1, TimeUnit.SECONDS), "Expected exactly two callbacks");
  }

  @Test
  void reusesAProviderReferenceRejectsConflictsAndReturns404ForUnknownReferences()
      throws Exception {
    assertEquals(202, postTopUp("01000000001", "PL-TOPUP-DUP", "50.00").statusCode());
    HttpResponse<String> replay = postTopUp("01000000001", "PL-TOPUP-DUP", "50.00");
    assertEquals(202, replay.statusCode());
    assertEquals("TU-PL-TOPUP-DUP", json.readTree(replay.body()).path("providerRef").asString());

    HttpResponse<String> conflict = postTopUp("01000000001", "PL-TOPUP-DUP", "51.00");
    assertEquals(409, conflict.statusCode(), () -> "Expected 409: " + conflict.body());

    assertEquals(404, statusReply("PL-TOPUP-MISSING").statusCode());
    awaitCallback();
  }

  @Test
  void rejectsInvalidTopUpRequests() throws Exception {
    assertBadRequest(postTopUp("010000000", "PL-TOPUP-B1", "50.00"));
    assertBadRequest(postTopUp("01000000001", "PL TOPUP", "50.00"));
    assertBadRequest(postTopUp("01000000001", "PL-TOPUP-B3", "0.00"));
    assertBadRequest(postTopUp("01000000001", "PL-TOPUP-B4", "-5.00"));
    assertBadRequest(postTopUp("01000000001", "PL-TOPUP-B5", "50.00", ""));
    assertBadRequest(
        postTopUp("01000000001", "PL-TOPUP-B6", "50.00", "ftp://example.com/callbacks"));
  }

  private HttpResponse<String> postTopUp(String phone, String reference, String amount)
      throws Exception {
    return postTopUp(phone, reference, amount, callbackUrl);
  }

  private HttpResponse<String> postTopUp(
      String phone, String reference, String amount, String callback) throws Exception {
    String body =
        "{\"phoneNumber\":\""
            + phone
            + "\",\"reference\":\""
            + reference
            + "\",\"amountEgp\":\""
            + amount
            + "\",\"callbackUrl\":\""
            + callback
            + "\"}";
    HttpRequest post =
        request("/v1/topups")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    return client.send(post, HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode status(String reference) throws Exception {
    HttpResponse<String> response = statusReply(reference);
    assertEquals(
        200, response.statusCode(), () -> "GET /v1/topups/" + reference + ": " + response.body());
    return json.readTree(response.body());
  }

  private HttpResponse<String> statusReply(String reference) throws Exception {
    return client.send(
        request("/v1/topups/" + reference).GET().build(), HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode awaitCallback() throws Exception {
    CapturedCallback callback = callbacks.poll(10, TimeUnit.SECONDS);
    assertNotNull(callback, "Expected a callback within 10 seconds");
    assertEquals("test-topupnet-callback-token", callback.token());
    return json.readTree(callback.body());
  }

  private record CapturedCallback(String body, String token) {}

  private static void assertBadRequest(HttpResponse<String> response) {
    assertEquals(400, response.statusCode(), () -> "Expected 400 but got: " + response.body());
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .timeout(Duration.ofSeconds(10));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @ComponentScan("com.paylink.mock.topupnet.api")
  static class TestServer {}
}
