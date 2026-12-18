package com.paylink.load;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Prepares verified, funded synthetic customers for K5 load scenarios. */
public final class PrepareWallets {

  private static final String PASSWORD_ENV = "PAYLINK_LOAD_PASSWORD";
  private static final String TOP_UP_AMOUNT = "2000.00";
  private static final BigDecimal MINIMUM_BALANCE = new BigDecimal("2000.00");
  private static final Pattern RUN_ID = Pattern.compile("[A-Za-z0-9._-]{1,60}");
  private static final Pattern PHONE = Pattern.compile("01[0125][0-9]{8}");
  private static final Set<String> OPTIONS =
      Set.of("--base-url", "--count", "--run-id", "--phone-start", "--output");

  private final ObjectMapper json = new ObjectMapper();
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

  public static void main(String[] args) {
    try {
      new PrepareWallets().prepare(args, System.getenv());
    } catch (LoadException | IllegalArgumentException failure) {
      System.err.println("Error: " + failure.getMessage());
      System.exit(1);
    } catch (Exception failure) {
      System.err.println(
          "Load preparation failed: unexpected " + failure.getClass().getSimpleName());
      System.exit(1);
    }
  }

  private void prepare(String[] args, Map<String, String> environment) throws Exception {
    Configuration config = parseArguments(args);
    String password = environment.get(PASSWORD_ENV);
    if (password == null || password.isBlank()) {
      throw new LoadException(PASSWORD_ENV + " must be set");
    }
    if (password.getBytes(UTF_8).length > 72) {
      throw new LoadException(PASSWORD_ENV + " must be at most 72 UTF-8 bytes");
    }

    long phoneStart = Long.parseLong(config.phoneStart());
    List<Map<String, Object>> customers = new ArrayList<>();
    for (int index = 0; index < config.count(); index++) {
      String phone = formatPhone(phoneStart + index);
      customers.add(
          provisionCustomer(
              config.baseUrl(),
              config.runId(),
              index,
              email(config.runId(), index),
              phone,
              password));
    }

    Map<String, Object> manifest = new LinkedHashMap<>();
    manifest.put("runId", config.runId());
    manifest.put("customers", customers);
    writeManifest(config.output(), manifest);
    System.out.println(
        "Prepared " + customers.size() + " verified funded customers in " + config.output());
  }

  private Map<String, Object> provisionCustomer(
      URI baseUrl, String runId, int index, String email, String phone, String password)
      throws Exception {
    Map<String, Object> registerBody = new LinkedHashMap<>();
    registerBody.put("displayName", "Synthetic Load Customer");
    registerBody.put("email", email);
    registerBody.put("phone", phone);
    registerBody.put("password", password);
    Response registered = post(baseUrl, "/api/v1/auth/register", null, null, registerBody);
    if (registered.status() != 201) {
      boolean alreadyExists =
          registered.status() == 409 && "ACCOUNT_CONFLICT".equals(errorCode(registered.body()));
      if (!alreadyExists) {
        throw new LoadException(
            "Failed to register synthetic customer "
                + email
                + ": HTTP "
                + registered.status()
                + " "
                + errorCode(registered.body()));
      }
    }

    Map<String, Object> loginBody = new LinkedHashMap<>();
    loginBody.put("email", email);
    loginBody.put("password", password);
    Response loggedIn = post(baseUrl, "/api/v1/auth/login", null, null, loginBody);
    if (loggedIn.status() != 200) {
      throw new LoadException(
          "Failed to log in synthetic customer "
              + email
              + ": HTTP "
              + loggedIn.status()
              + " "
              + errorCode(loggedIn.body()));
    }
    JsonNode login = parse(loggedIn.body(), "reading the login response for " + email);
    String accountId = requiredText(login, "accountId", "login response for " + email);
    String verificationLevel =
        requiredText(login, "verificationLevel", "login response for " + email);
    String accessToken = requiredText(login, "accessToken", "login response for " + email);

    if (!"VERIFIED".equals(verificationLevel)) {
      Response verified =
          post(
              baseUrl,
              "/api/v1/me/verification",
              accessToken,
              null,
              Map.of("mockId", "demo-verified-id"));
      if (verified.status() == 200) {
        JsonNode verification =
            parse(verified.body(), "reading the verification response for " + email);
        verificationLevel =
            requiredText(verification, "verificationLevel", "verification response for " + email);
      } else if (!(verified.status() == 400
          && "ALREADY_VERIFIED".equals(errorCode(verified.body())))) {
        throw new LoadException(
            "Failed to verify synthetic customer "
                + email
                + ": HTTP "
                + verified.status()
                + " "
                + errorCode(verified.body()));
      } else {
        verificationLevel = "VERIFIED";
      }
    }
    if (!"VERIFIED".equals(verificationLevel)) {
      throw new LoadException("Synthetic customer " + email + " is not VERIFIED");
    }

    String idempotencyKey =
        "k5-load-" + runId + "-" + String.format(Locale.ROOT, "%04d", index) + "-funding";
    Response toppedUp =
        post(
            baseUrl,
            "/api/v1/wallet/topups/card",
            accessToken,
            idempotencyKey,
            Map.of("amount", TOP_UP_AMOUNT, "paymentToken", "demo-approved"));
    if (toppedUp.status() != 201) {
      throw new LoadException(
          "Failed to fund synthetic customer "
              + email
              + ": HTTP "
              + toppedUp.status()
              + " "
              + errorCode(toppedUp.body()));
    }
    JsonNode topUp = parse(toppedUp.body(), "reading the top-up response for " + email);
    if (!"COMPLETED".equals(textOrEmpty(topUp, "status"))) {
      throw new LoadException(
          "Failed to fund synthetic customer " + email + ": top-up was not COMPLETED");
    }

    Response walletResponse = get(baseUrl, "/api/v1/wallet", accessToken);
    if (walletResponse.status() != 200) {
      throw new LoadException(
          "Failed to read funded wallet for "
              + email
              + ": HTTP "
              + walletResponse.status()
              + " "
              + errorCode(walletResponse.body()));
    }
    JsonNode wallet = parse(walletResponse.body(), "reading the wallet response for " + email);
    String walletId = requiredText(wallet, "walletId", "wallet response for " + email);
    String currency = requiredText(wallet, "currency", "wallet response for " + email);
    String available = requiredText(wallet, "available", "wallet response for " + email);
    String held = requiredText(wallet, "held", "wallet response for " + email);
    BigDecimal availableAmount;
    try {
      availableAmount = new BigDecimal(available);
    } catch (NumberFormatException invalid) {
      throw new LoadException("Failed to fund synthetic customer " + email + ": invalid balance");
    }
    if (availableAmount.compareTo(MINIMUM_BALANCE) < 0) {
      throw new LoadException(
          "Failed to fund synthetic customer "
              + email
              + ": available "
              + available
              + " is below "
              + TOP_UP_AMOUNT);
    }

    Map<String, Object> customer = new LinkedHashMap<>();
    customer.put("index", index);
    customer.put("email", email);
    customer.put("phone", phone);
    customer.put("accountId", accountId);
    customer.put("walletId", walletId);
    customer.put("verificationLevel", verificationLevel);
    customer.put("currency", currency);
    customer.put("available", available);
    customer.put("held", held);
    customer.put("ready", true);
    return customer;
  }

  private Response post(
      URI baseUrl, String path, String token, String idempotencyKey, Map<String, ?> body)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(baseUrl.resolve(path))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), UTF_8));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    if (idempotencyKey != null) {
      request.header("Idempotency-Key", idempotencyKey);
    }
    return send(path, request.build());
  }

  private Response get(URI baseUrl, String path, String token) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(baseUrl.resolve(path))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer " + token)
            .GET()
            .build();
    return send(path, request);
  }

  private Response send(String path, HttpRequest request) {
    try {
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
      return new Response(response.statusCode(), response.body() == null ? "" : response.body());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new LoadException("Interrupted while calling " + path);
    } catch (IOException failure) {
      throw new LoadException(
          "Failed to call PayLink API " + path + ": " + failure.getClass().getSimpleName());
    }
  }

  private JsonNode parse(String body, String context) {
    try {
      return json.readTree(body);
    } catch (RuntimeException invalid) {
      throw new LoadException("Unexpected response while " + context);
    }
  }

  private static String requiredText(JsonNode node, String field, String context) {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      throw new LoadException("Missing " + field + " in " + context);
    }
    return value.asString();
  }

  private static String textOrEmpty(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || !value.isString() ? "" : value.asString();
  }

  private String errorCode(String body) {
    try {
      JsonNode code = json.readTree(body).get("code");
      return code == null || !code.isString() ? "UNKNOWN" : code.asString();
    } catch (RuntimeException invalid) {
      return "UNKNOWN";
    }
  }

  private void writeManifest(Path output, Map<String, Object> manifest) throws IOException {
    Path absolute = output.toAbsolutePath();
    Path directory = absolute.getParent();
    if (directory != null) {
      Files.createDirectories(directory);
    }
    Path temporary =
        directory.resolve(absolute.getFileName() + "." + UUID.randomUUID().toString() + ".tmp");
    try {
      Files.writeString(temporary, json.writeValueAsString(manifest) + "\n", UTF_8);
      try {
        Files.move(
            temporary,
            absolute,
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException unsupported) {
        Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private static Configuration parseArguments(String[] args) {
    Map<String, String> values = new HashMap<>();
    for (int index = 0; index < args.length; index += 2) {
      if (index + 1 >= args.length || !args[index].startsWith("--")) {
        throw new IllegalArgumentException("Expected --name value arguments");
      }
      if (!OPTIONS.contains(args[index])) {
        throw new IllegalArgumentException("Unknown option " + args[index]);
      }
      values.put(args[index], args[index + 1]);
    }
    for (String option : OPTIONS) {
      if (!values.containsKey(option) || values.get(option).isBlank()) {
        throw new IllegalArgumentException("Missing required option " + option);
      }
    }
    String baseUrl = values.get("--base-url");
    URI uri;
    try {
      uri = URI.create(baseUrl);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("--base-url must be a valid URL");
    }
    if (uri.getScheme() == null
        || !(uri.getScheme().equals("http") || uri.getScheme().equals("https"))
        || uri.getHost() == null) {
      throw new IllegalArgumentException("--base-url must be an http or https URL");
    }
    if (baseUrl.endsWith("/")) {
      baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
    }
    uri = URI.create(baseUrl);
    int count;
    try {
      count = Integer.parseInt(values.get("--count"));
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("--count must be a positive integer");
    }
    if (count < 1) {
      throw new IllegalArgumentException("--count must be a positive integer");
    }
    String runId = values.get("--run-id");
    if (!RUN_ID.matcher(runId).matches()) {
      throw new IllegalArgumentException("--run-id must match [A-Za-z0-9._-]{1,60}");
    }
    String phoneStart = values.get("--phone-start");
    if (!PHONE.matcher(phoneStart).matches()) {
      throw new IllegalArgumentException("--phone-start must be an Egyptian mobile number");
    }
    return new Configuration(uri, count, runId, phoneStart, Path.of(values.get("--output")));
  }

  private static String email(String runId, int index) {
    return "k5-load-"
        + runId.toLowerCase(Locale.ROOT)
        + "-"
        + String.format(Locale.ROOT, "%04d", index)
        + "@example.test";
  }

  private static String formatPhone(long phoneNumber) {
    String phone = String.format(Locale.ROOT, "%011d", phoneNumber);
    if (!PHONE.matcher(phone).matches()) {
      throw new LoadException("Generated synthetic phone " + phone + " is invalid");
    }
    return phone;
  }

  private record Configuration(
      URI baseUrl, int count, String runId, String phoneStart, Path output) {}

  private record Response(int status, String body) {}

  private static final class LoadException extends RuntimeException {
    LoadException(String message) {
      super(message);
    }
  }
}
