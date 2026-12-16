package com.paylink.integration.infrastructure;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import java.math.BigDecimal;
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

/** ElectroCo v1 REST/JSON adapter. Provider field names stay inside this class. */
@Component
public class ElectroCoAdapter implements BillerAdapter {

  private final String billerCode;
  private final URI baseUrl;
  private final Duration deadline;
  private final ObjectMapper json;
  private final HttpClient client;

  public ElectroCoAdapter(
      @Value("${paylink.integration.adapters.electroco.biller-code:ELECTROCO}") String billerCode,
      @Value("${paylink.integration.adapters.electroco.base-url:http://localhost:8081}")
          String baseUrl,
      @Value("${paylink.integration.deadline:10s}") Duration deadline,
      ObjectMapper json) {
    if (billerCode == null || billerCode.isBlank()) {
      throw new IllegalArgumentException("ElectroCo biller code is required");
    }
    this.billerCode = billerCode.strip();
    this.baseUrl = BillerHttp.absoluteHttpUri(baseUrl, "ElectroCo base URL");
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
    Optional<String> meter = BillerHttp.input(request.inputs(), "meter_number");
    if (meter.isEmpty()) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT, "INVALID_INPUT", "A meter number is required.");
    }
    String body = json.writeValueAsString(Map.of("meterNumber", meter.get()));
    Optional<HttpResponse<String>> response = BillerHttp.send(client, post("/v1/inquiries", body));
    if (response.isEmpty() || !successful(response.get().statusCode())) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT,
          "PROVIDER_UNAVAILABLE",
          "ElectroCo did not return a final result.");
    }
    Optional<JsonNode> parsed = BillerHttp.parseJson(json, response.get().body());
    if (parsed.isEmpty()) {
      return unexpectedInquiry();
    }
    JsonNode node = parsed.get();
    Optional<BigDecimal> amount = BillerHttp.decimal(node, "amountEgp");
    if (amount.isEmpty() || amount.get().signum() <= 0) {
      return unexpectedInquiry();
    }
    return BillerInquiryResult.quoted(amount.get(), BillerHttp.text(node, "invoiceRef"));
  }

  @Override
  public BillerResult submit(BillerSubmission request) {
    Optional<String> meter = BillerHttp.input(request.inputs(), "meter_number");
    if (meter.isEmpty()) {
      return BillerResult.noFinalResult("INVALID_INPUT", "A meter number is required.");
    }
    String body =
        json.writeValueAsString(
            Map.of(
                "reference", request.paymentReference(),
                "meterNumber", meter.get(),
                "amountEgp", request.billAmount().toPlainString()));
    return exchange(post("/v1/payments", body));
  }

  @Override
  public BillerResult queryStatus(BillerStatusQuery request) {
    return exchange(get("/v1/payments/" + encode(request.paymentReference())));
  }

  private BillerResult exchange(HttpRequest request) {
    Optional<HttpResponse<String>> response = BillerHttp.send(client, request);
    if (response.isEmpty()) {
      return unavailable();
    }
    int status = response.get().statusCode();
    if (!successful(status)) {
      if (status == 409) {
        return BillerResult.noFinalResult(
            "REFERENCE_CONFLICT", "ElectroCo reported a conflicting payment reference.");
      }
      if (status == 400) {
        return BillerResult.noFinalResult(
            "PROVIDER_REJECTED_REQUEST", "ElectroCo rejected the request as invalid.");
      }
      return unavailable();
    }
    Optional<JsonNode> parsed = BillerHttp.parseJson(json, response.get().body());
    if (parsed.isEmpty()) {
      return unexpected();
    }
    return resultFrom(parsed.get());
  }

  private BillerResult resultFrom(JsonNode node) {
    Optional<String> status = BillerHttp.text(node, "status");
    if (status.isEmpty()) {
      return unexpected();
    }
    String providerRef = BillerHttp.text(node, "providerRef").orElse(null);
    return switch (status.get()) {
      case "CONFIRMED" -> BillerResult.confirmed(providerRef);
      case "REFUSED" -> BillerResult.refused("PROVIDER_DECLINED", "ElectroCo refused the payment.");
      case "ACCEPTED" -> BillerResult.accepted(providerRef);
      default -> unexpected();
    };
  }

  private HttpRequest post(String path, String body) {
    return HttpRequest.newBuilder(baseUrl.resolve(path))
        .timeout(deadline)
        .header("Content-Type", "application/json")
        .header("Accept", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
  }

  private HttpRequest get(String path) {
    return HttpRequest.newBuilder(baseUrl.resolve(path))
        .timeout(deadline)
        .header("Accept", "application/json")
        .GET()
        .build();
  }

  private static String encode(String reference) {
    return URLEncoder.encode(reference, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static boolean successful(int status) {
    return status / 100 == 2;
  }

  private static BillerResult unavailable() {
    return BillerResult.noFinalResult(
        "PROVIDER_UNAVAILABLE", "ElectroCo did not return a final result.");
  }

  private static BillerResult unexpected() {
    return BillerResult.noFinalResult(
        "UNEXPECTED_RESPONSE", "ElectroCo returned an unrecognized payment outcome.");
  }

  private static BillerInquiryResult unexpectedInquiry() {
    return BillerInquiryResult.failed(
        BillerOutcome.NO_FINAL_RESULT,
        "UNEXPECTED_RESPONSE",
        "ElectroCo returned an unrecognized inquiry response.");
  }
}
