package com.paylink.integration.infrastructure;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** TopUpNet v1 REST/JSON adapter for asynchronous mobile top-ups. */
@Component
public class TopUpNetAdapter implements BillerAdapter {

  private final String billerCode;
  private final URI baseUrl;
  private final URI callbackUrl;
  private final Duration deadline;
  private final ObjectMapper json;
  private final HttpClient client;

  public TopUpNetAdapter(
      @Value("${paylink.integration.adapters.topupnet.biller-code:TOPUPNET}") String billerCode,
      @Value("${paylink.integration.adapters.topupnet.base-url:http://localhost:8083}")
          String baseUrl,
      @Value(
              "${paylink.integration.adapters.topupnet.callback-url:http://localhost:8080/api/v1/callbacks/topupnet}")
          String callbackUrl,
      @Value("${paylink.integration.deadline:10s}") Duration deadline,
      ObjectMapper json) {
    if (billerCode == null || billerCode.isBlank()) {
      throw new IllegalArgumentException("TopUpNet biller code is required");
    }
    this.billerCode = billerCode.strip();
    this.baseUrl = BillerHttp.absoluteHttpUri(baseUrl, "TopUpNet base URL");
    this.callbackUrl = BillerHttp.absoluteHttpUri(callbackUrl, "TopUpNet callback URL");
    this.deadline = BillerHttp.positiveDeadline(deadline);
    this.json = json;
    this.client = BillerHttp.client(deadline);
  }

  @Override
  public String billerCode() {
    return billerCode;
  }

  @Override
  public BillerInquiryResult inquire(BillerInquiry request) {
    Optional<String> rawAmount = BillerHttp.input(request.inputs(), "topup_amount");
    if (rawAmount.isEmpty()) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT, "INVALID_INPUT", "A top-up amount is required.");
    }
    BigDecimal amount;
    try {
      amount = new BigDecimal(rawAmount.get()).setScale(2, RoundingMode.HALF_UP);
    } catch (NumberFormatException invalid) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT, "INVALID_INPUT", "The top-up amount is invalid.");
    }
    if (amount.signum() <= 0) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT, "INVALID_INPUT", "The top-up amount must be positive.");
    }
    return BillerInquiryResult.quoted(amount, Optional.empty());
  }

  @Override
  public BillerResult submit(BillerSubmission request) {
    Optional<String> phone = BillerHttp.input(request.inputs(), "phone_number");
    if (phone.isEmpty()) {
      return BillerResult.noFinalResult("INVALID_INPUT", "A phone number is required.");
    }
    String body =
        json.writeValueAsString(
            Map.of(
                "phoneNumber", phone.get(),
                "reference", request.paymentReference(),
                "amountEgp", request.billAmount().toPlainString(),
                "callbackUrl", callbackUrl.toString()));
    HttpRequest httpRequest =
        HttpRequest.newBuilder(baseUrl.resolve("/v1/topups"))
            .timeout(deadline)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    Optional<HttpResponse<String>> response = BillerHttp.send(client, httpRequest);
    if (response.isEmpty()) {
      return unavailable();
    }
    int status = response.get().statusCode();
    if (!successful(status)) {
      if (status == 409) {
        return BillerResult.noFinalResult(
            "REFERENCE_CONFLICT", "TopUpNet reported a conflicting payment reference.");
      }
      if (status == 400) {
        return BillerResult.noFinalResult(
            "PROVIDER_REJECTED_REQUEST", "TopUpNet rejected the request as invalid.");
      }
      return unavailable();
    }
    Optional<JsonNode> parsed = BillerHttp.parseJson(json, response.get().body());
    if (parsed.isEmpty()) {
      return unexpected();
    }
    return submissionResult(parsed.get());
  }

  @Override
  public BillerResult queryStatus(BillerStatusQuery request) {
    HttpRequest httpRequest =
        HttpRequest.newBuilder(baseUrl.resolve("/v1/topups/" + encode(request.paymentReference())))
            .timeout(deadline)
            .header("Accept", "application/json")
            .GET()
            .build();
    Optional<HttpResponse<String>> response = BillerHttp.send(client, httpRequest);
    if (response.isEmpty()) {
      return unavailable();
    }
    int status = response.get().statusCode();
    if (!successful(status)) {
      if (status == 404) {
        return BillerResult.noFinalResult(
            "NOT_FOUND", "TopUpNet did not find the payment reference.");
      }
      return unavailable();
    }
    Optional<JsonNode> parsed = BillerHttp.parseJson(json, response.get().body());
    if (parsed.isEmpty()) {
      return unexpected();
    }
    return statusResult(parsed.get());
  }

  private BillerResult submissionResult(JsonNode node) {
    Optional<String> status = BillerHttp.text(node, "status");
    if (status.isEmpty()) {
      return unexpected();
    }
    String providerRef = BillerHttp.text(node, "providerRef").orElse(null);
    return switch (status.get()) {
      case "ACCEPTED" -> BillerResult.accepted(providerRef);
      case "CONFIRMED" -> BillerResult.confirmed(providerRef);
      case "FAILED", "REFUSED" ->
          BillerResult.refused(
              "PROVIDER_DECLINED", "The mobile top-up was declined by the provider.");
      default -> unexpected();
    };
  }

  private BillerResult statusResult(JsonNode node) {
    Optional<String> status = BillerHttp.text(node, "status");
    if (status.isEmpty()) {
      return unexpected();
    }
    String providerRef = BillerHttp.text(node, "providerRef").orElse(null);
    return switch (status.get()) {
      case "PENDING" -> BillerResult.accepted(providerRef);
      case "SUCCESS" -> BillerResult.confirmed(providerRef);
      case "FAILED" ->
          BillerResult.refused(
              "PROVIDER_DECLINED", "The mobile top-up was declined by the provider.");
      default -> unexpected();
    };
  }

  private static String encode(String reference) {
    return URLEncoder.encode(reference, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static boolean successful(int status) {
    return status / 100 == 2;
  }

  private static BillerResult unavailable() {
    return BillerResult.noFinalResult(
        "PROVIDER_UNAVAILABLE", "TopUpNet did not return a final result.");
  }

  private static BillerResult unexpected() {
    return BillerResult.noFinalResult(
        "UNEXPECTED_RESPONSE", "TopUpNet returned an unrecognized top-up outcome.");
  }
}
