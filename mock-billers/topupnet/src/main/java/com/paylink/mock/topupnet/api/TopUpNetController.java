package com.paylink.mock.topupnet.api;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
class TopUpNetController {

  private static final Logger log = LoggerFactory.getLogger(TopUpNetController.class);
  private static final Pattern PHONE_NUMBER = Pattern.compile("01[0-9]{9}");
  private static final Pattern DECIMAL_AMOUNT = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");
  private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9._-]{1,64}");
  private static final String DECLINED_REASON = "PROVIDER_DECLINED";
  private static final String CALLBACK_TOKEN_HEADER = "X-Mock-Callback-Token";

  private final Duration callbackDelay;
  private final String failurePhoneNumber;
  private final String doubleCallbackPhoneNumber;
  private final String callbackToken;
  private final ConcurrentMap<String, TopUp> topUps = new ConcurrentHashMap<>();
  private final ScheduledExecutorService callbacks;
  private final HttpClient httpClient;

  TopUpNetController(
      @Value("${topupnet.callback-delay}") Duration callbackDelay,
      @Value("${topupnet.failure-phone-number}") String failurePhoneNumber,
      @Value("${topupnet.double-callback-phone-number}") String doubleCallbackPhoneNumber,
      @Value("${topupnet.callback-token}") String callbackToken) {
    this.callbackDelay = callbackDelay;
    this.failurePhoneNumber = failurePhoneNumber;
    this.doubleCallbackPhoneNumber = doubleCallbackPhoneNumber;
    if (callbackDelay.isNegative()
        || callbackDelay.compareTo(Duration.ofMinutes(1)) > 0
        || !PHONE_NUMBER.matcher(failurePhoneNumber).matches()
        || !PHONE_NUMBER.matcher(doubleCallbackPhoneNumber).matches()
        || callbackToken == null
        || callbackToken.isBlank()) {
      throw new IllegalArgumentException(
          "Invalid TopUpNet callback delay, token, failure phone or double-callback phone");
    }
    this.callbackToken = callbackToken;
    this.callbacks =
        Executors.newSingleThreadScheduledExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "topupnet-callbacks");
              thread.setDaemon(true);
              return thread;
            });
    this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  }

  @GetMapping("/health")
  Map<String, String> health() {
    return Map.of("status", "UP");
  }

  @PostMapping(value = "/v1/topups", consumes = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<Map<String, String>> create(@RequestBody JsonNode request) {
    String phoneNumber = requirePhone(text(request, "phoneNumber"));
    String reference = requireReference(text(request, "reference"));
    BigDecimal amount = positiveAmount(text(request, "amountEgp"));
    URI callbackUrl = requireCallbackUrl(text(request, "callbackUrl"));

    TopUp proposed = new TopUp(phoneNumber, amount, callbackUrl, "TU-" + reference);
    TopUp previous = topUps.putIfAbsent(reference, proposed);
    if (previous != null && !previous.hasDetails(phoneNumber, amount, callbackUrl)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Reference already used for another top-up");
    }
    // A replay returns the original provider reference and schedules no second callback.
    if (previous == null) {
      schedule(reference, proposed);
    }
    TopUp accepted = previous == null ? proposed : previous;
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(Map.of("status", "ACCEPTED", "providerRef", accepted.providerRef()));
  }

  @GetMapping("/v1/topups/{reference}")
  Map<String, String> status(@PathVariable String reference) {
    TopUp topUp = topUps.get(reference);
    if (topUp == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown PayLink reference");
    }
    Map<String, String> body = new LinkedHashMap<>();
    body.put("reference", reference);
    body.put("providerRef", topUp.providerRef());
    body.put("status", topUp.status);
    if (topUp.reason != null) {
      body.put("reason", topUp.reason);
    }
    return body;
  }

  private void schedule(String reference, TopUp topUp) {
    boolean failed = failurePhoneNumber.equals(topUp.phoneNumber());
    boolean doubled = doubleCallbackPhoneNumber.equals(topUp.phoneNumber());
    callbacks.schedule(
        () -> complete(reference, topUp, failed, doubled),
        callbackDelay.toMillis(),
        TimeUnit.MILLISECONDS);
  }

  private void complete(String reference, TopUp topUp, boolean failed, boolean doubled) {
    topUp.reason = failed ? DECLINED_REASON : null;
    topUp.status = failed ? "FAILED" : "SUCCESS";
    String body = callbackBody(reference, topUp);
    deliver(topUp.callbackUrl(), body);
    if (doubled) {
      // Duplicate fixture: send the same event again so exactly-once callbacks can be tested.
      deliver(topUp.callbackUrl(), body);
    }
  }

  private static String callbackBody(String reference, TopUp topUp) {
    StringBuilder body =
        new StringBuilder("{\"eventId\":\"evt-")
            .append(reference)
            .append("\",\"reference\":\"")
            .append(reference)
            .append("\",\"providerRef\":\"")
            .append(topUp.providerRef())
            .append("\",\"status\":\"")
            .append(topUp.status)
            .append('"');
    if (topUp.reason != null) {
      body.append(",\"reasonCode\":\"").append(topUp.reason).append('"');
    }
    return body.append('}').toString();
  }

  private void deliver(URI callbackUrl, String body) {
    try {
      HttpRequest request =
          HttpRequest.newBuilder(callbackUrl)
              .timeout(Duration.ofSeconds(5))
              .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
              .header(CALLBACK_TOKEN_HEADER, callbackToken)
              .POST(HttpRequest.BodyPublishers.ofString(body))
              .build();
      HttpResponse<Void> response =
          httpClient.send(request, HttpResponse.BodyHandlers.discarding());
      if (response.statusCode() / 100 != 2) {
        log.warn("Callback to {} returned HTTP {}", callbackUrl, response.statusCode());
      }
    } catch (IOException failed) {
      log.warn("Callback to {} failed: {}", callbackUrl, failed.toString());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      log.warn("Callback to {} was interrupted", callbackUrl);
    }
  }

  @PreDestroy
  void shutdown() {
    callbacks.shutdownNow();
  }

  private static String text(JsonNode request, String field) {
    JsonNode value = request.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      return null;
    }
    return value.asString();
  }

  private static String requirePhone(String phoneNumber) {
    if (phoneNumber == null || !PHONE_NUMBER.matcher(phoneNumber).matches()) {
      throw badRequest("Expected an 11-digit mobile number starting with 01");
    }
    return phoneNumber;
  }

  private static String requireReference(String reference) {
    if (reference == null || !REFERENCE.matcher(reference).matches()) {
      throw badRequest(
          "Expected a PayLink reference of letters, digits, dots, dashes or underscores");
    }
    return reference;
  }

  private static BigDecimal positiveAmount(String value) {
    if (value == null || !DECIMAL_AMOUNT.matcher(value).matches()) {
      throw badRequest("Expected a decimal amount in EGP");
    }
    BigDecimal amount = new BigDecimal(value).setScale(2, RoundingMode.HALF_UP);
    if (amount.signum() <= 0) {
      throw badRequest("Expected a positive amount in EGP");
    }
    return amount;
  }

  private static URI requireCallbackUrl(String value) {
    if (value == null) {
      throw badRequest("Expected a callback URL");
    }
    try {
      URI url = URI.create(value);
      String scheme = url.getScheme();
      if (scheme == null
          || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
          || url.getHost() == null) {
        throw badRequest("Expected an absolute http or https callback URL");
      }
      return url;
    } catch (IllegalArgumentException malformed) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Malformed callback URL", malformed);
    }
  }

  private static ResponseStatusException badRequest(String reason) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
  }

  private static final class TopUp {

    private final String phoneNumber;
    private final BigDecimal amount;
    private final URI callbackUrl;
    private final String providerRef;
    private volatile String status = "PENDING";
    private volatile String reason;

    private TopUp(String phoneNumber, BigDecimal amount, URI callbackUrl, String providerRef) {
      this.phoneNumber = phoneNumber;
      this.amount = amount;
      this.callbackUrl = callbackUrl;
      this.providerRef = providerRef;
    }

    private boolean hasDetails(String phoneNumber, BigDecimal amount, URI callbackUrl) {
      return this.phoneNumber.equals(phoneNumber)
          && this.amount.compareTo(amount) == 0
          && this.callbackUrl.equals(callbackUrl);
    }

    private String phoneNumber() {
      return phoneNumber;
    }

    private URI callbackUrl() {
      return callbackUrl;
    }

    private String providerRef() {
      return providerRef;
    }
  }
}
