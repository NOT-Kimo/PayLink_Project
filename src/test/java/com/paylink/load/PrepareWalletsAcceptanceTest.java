package com.paylink.load;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** CLI acceptance tests for K5 funding; the HTTP server is a disposable API double. */
class PrepareWalletsAcceptanceTest {

  private static final String MAIN_CLASS = "com.paylink.load.PrepareWallets";

  private final ObjectMapper json = new ObjectMapper();
  private final Map<String, Account> accounts = new HashMap<>();
  private final Map<String, Account> tokens = new HashMap<>();
  private final Map<String, TopUp> topUps = new HashMap<>();
  private final AtomicBoolean failFunding = new AtomicBoolean();
  private HttpServer server;
  private String baseUrl;

  @TempDir Path temporary;

  @BeforeEach
  void startApiDouble() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(
        Executors.newSingleThreadExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "fake-paylink-api");
              thread.setDaemon(true);
              return thread;
            }));
    server.createContext("/", this::handle);
    server.start();
    baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @AfterEach
  void stopApiDouble() {
    if (server != null) {
      server.stop(0);
    }
  }

  @Test
  void preparesVerifiedFundedCustomersAndRerunDoesNotCreditTwice() throws Exception {
    Path output = temporary.resolve("customers.json");
    String password = "Synthetic-" + UUID.randomUUID().toString().replace("-", "") + "!";

    Result first = prepare(output, password);
    assertEquals(0, first.exitCode(), first.combinedOutput());
    JsonNode manifest = json.readTree(Files.readString(output, UTF_8));
    JsonNode customers = manifest.path("customers");
    assertEquals(2, customers.size());
    assertEquals(2, accounts.size());
    assertEquals(2, topUps.size());
    Set<String> phones = new HashSet<>();
    for (JsonNode row : customers) {
      String email = row.path("email").asString();
      Account account = accounts.get(email);
      assertTrue(email.endsWith("@example.test"), email);
      assertEquals(account.accountId, row.path("accountId").asString());
      assertEquals(account.walletId, row.path("walletId").asString());
      assertEquals("VERIFIED", account.verificationLevel);
      assertEquals(new BigDecimal("2000.00"), account.available);
      assertTrue(
          account.available.compareTo(new BigDecimal("352.50").multiply(BigDecimal.valueOf(4)))
              >= 0);
      phones.add(account.phone);
    }
    assertEquals(Set.of("01070000000", "01070000001"), phones);

    Result second = prepare(output, password);
    assertEquals(0, second.exitCode(), second.combinedOutput());
    assertEquals(2, topUps.size(), "The same run must reuse funding keys");
    assertTrue(
        accounts.values().stream()
            .allMatch(account -> account.available.compareTo(new BigDecimal("2000.00")) == 0));
    for (String text :
        new String[] {
          Files.readString(output, UTF_8),
          first.stdout(),
          first.stderr(),
          second.stdout(),
          second.stderr()
        }) {
      assertFalse(text.contains(password), "Password leaked in output");
      assertFalse(text.contains("synthetic-test-token-"), "Token leaked in output");
    }
  }

  @Test
  void failedFundingDoesNotPublishReadyManifest() throws Exception {
    failFunding.set(true);
    Path output = temporary.resolve("customers.json");
    String password = "Synthetic-" + UUID.randomUUID().toString().replace("-", "") + "!";

    Result result = prepare(output, password);

    assertNotEquals(0, result.exitCode());
    assertTrue(result.combinedOutput().toLowerCase().contains("fund"), result.combinedOutput());
    assertFalse(Files.exists(output), "An incomplete run must not look ready");
    assertFalse(result.combinedOutput().contains(password), "Password leaked in output");
  }

  private Result prepare(Path output, String password) throws Exception {
    ProcessBuilder builder =
        new ProcessBuilder(
            javaExecutable(),
            "-cp",
            System.getProperty("java.class.path"),
            MAIN_CLASS,
            "--base-url",
            baseUrl,
            "--count",
            "2",
            "--run-id",
            "k5-acceptance",
            "--phone-start",
            "01070000000",
            "--output",
            output.toString());
    builder.environment().put("PAYLINK_LOAD_PASSWORD", password);
    Process process = builder.start();
    CompletableFuture<String> stdout =
        CompletableFuture.supplyAsync(() -> read(process.getInputStream()));
    CompletableFuture<String> stderr =
        CompletableFuture.supplyAsync(() -> read(process.getErrorStream()));
    try {
      boolean finished = process.waitFor(30, TimeUnit.SECONDS);
      if (!finished) {
        process.destroyForcibly();
        throw new AssertionError("Load preparation tool did not finish within 30 seconds");
      }
      return new Result(process.exitValue(), stdout.get(), stderr.get());
    } finally {
      process.destroyForcibly();
    }
  }

  private static String javaExecutable() {
    return Path.of(System.getProperty("java.home"), "bin", "java").toString();
  }

  private static String read(java.io.InputStream stream) {
    try {
      return new String(stream.readAllBytes(), UTF_8);
    } catch (IOException failure) {
      throw new RuntimeException(failure);
    }
  }

  private void handle(HttpExchange exchange) throws IOException {
    try {
      String path = exchange.getRequestURI().getPath();
      String method = exchange.getRequestMethod();
      byte[] raw = exchange.getRequestBody().readAllBytes();
      JsonNode body = raw.length == 0 ? null : json.readTree(new String(raw, UTF_8));

      if (method.equals("POST") && path.equals("/api/v1/auth/register")) {
        register(exchange, body);
        return;
      }
      if (method.equals("POST") && path.equals("/api/v1/auth/login")) {
        login(exchange, body);
        return;
      }

      Account account = authenticate(exchange);
      if (account == null) {
        reply(exchange, 401, Map.of("code", "UNAUTHENTICATED"));
        return;
      }
      if (method.equals("POST") && path.equals("/api/v1/me/verification")) {
        verify(exchange, body, account);
        return;
      }
      if (method.equals("POST") && path.equals("/api/v1/wallet/topups/card")) {
        cardTopUp(exchange, body, account);
        return;
      }
      if (method.equals("GET") && path.equals("/api/v1/wallet")) {
        reply(
            exchange,
            200,
            Map.of(
                "walletId",
                account.walletId,
                "currency",
                "EGP",
                "available",
                account.available.toPlainString(),
                "held",
                "0.00"));
        return;
      }
      reply(exchange, 404, Map.of("code", "NOT_FOUND"));
    } finally {
      exchange.close();
    }
  }

  private void register(HttpExchange exchange, JsonNode body) throws IOException {
    String email = body.path("email").asString();
    if (accounts.containsKey(email)) {
      reply(exchange, 409, Map.of("code", "ACCOUNT_CONFLICT"));
      return;
    }
    Account account =
        new Account(
            UUID.randomUUID().toString(),
            UUID.randomUUID().toString(),
            "BASIC",
            body.path("phone").asString(),
            new BigDecimal("0.00"));
    accounts.put(email, account);
    reply(
        exchange,
        201,
        Map.of(
            "accountId", account.accountId,
            "walletId", account.walletId,
            "verificationLevel", account.verificationLevel));
  }

  private void login(HttpExchange exchange, JsonNode body) throws IOException {
    Account account = accounts.get(body.path("email").asString());
    if (account == null) {
      reply(exchange, 401, Map.of("code", "UNAUTHENTICATED"));
      return;
    }
    String token = "synthetic-test-token-" + account.accountId;
    tokens.put(token, account);
    reply(
        exchange,
        200,
        Map.of(
            "accountId",
            account.accountId,
            "verificationLevel",
            account.verificationLevel,
            "status",
            "ACTIVE",
            "accessToken",
            token,
            "expiresIn",
            900));
  }

  private void verify(HttpExchange exchange, JsonNode body, Account account) throws IOException {
    JsonNode expected = json.readTree("{\"mockId\":\"demo-verified-id\"}");
    if (!expected.equals(body)) {
      reply(exchange, 400, Map.of("code", "VALIDATION_ERROR"));
      return;
    }
    account.verificationLevel = "VERIFIED";
    reply(exchange, 200, Map.of("accountId", account.accountId, "verificationLevel", "VERIFIED"));
  }

  private void cardTopUp(HttpExchange exchange, JsonNode body, Account account) throws IOException {
    if (failFunding.get()) {
      reply(exchange, 503, Map.of("code", "UNAVAILABLE"));
      return;
    }
    JsonNode expected =
        json.readTree("{\"amount\":\"2000.00\",\"paymentToken\":\"demo-approved\"}");
    if (!expected.equals(body)) {
      reply(exchange, 400, Map.of("code", "VALIDATION_ERROR"));
      return;
    }
    String idempotencyKey = exchange.getRequestHeaders().getFirst("Idempotency-Key");
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      reply(exchange, 400, Map.of("code", "MISSING_KEY"));
      return;
    }
    String key = account.accountId + ":" + idempotencyKey;
    TopUp topUp = topUps.get(key);
    if (topUp == null) {
      topUp = new TopUp(UUID.randomUUID().toString(), "COMPLETED", "2000.00");
      topUps.put(key, topUp);
      account.available = account.available.add(new BigDecimal("2000.00"));
    }
    reply(
        exchange, 201, Map.of("topUpId", topUp.id, "status", topUp.status, "amount", topUp.amount));
  }

  private Account authenticate(HttpExchange exchange) {
    String authorization = exchange.getRequestHeaders().getFirst("Authorization");
    if (authorization == null || !authorization.startsWith("Bearer ")) {
      return null;
    }
    return tokens.get(authorization.substring("Bearer ".length()));
  }

  private void reply(HttpExchange exchange, int status, Map<String, ?> body) throws IOException {
    byte[] bytes = json.writeValueAsString(body).getBytes(UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }

  private static final class Account {
    final String accountId;
    final String walletId;
    String verificationLevel;
    final String phone;
    BigDecimal available;

    Account(
        String accountId,
        String walletId,
        String verificationLevel,
        String phone,
        BigDecimal available) {
      this.accountId = accountId;
      this.walletId = walletId;
      this.verificationLevel = verificationLevel;
      this.phone = phone;
      this.available = available;
    }
  }

  private record TopUp(String id, String status, String amount) {}

  private record Result(int exitCode, String stdout, String stderr) {
    String combinedOutput() {
      return stdout + stderr;
    }
  }
}
