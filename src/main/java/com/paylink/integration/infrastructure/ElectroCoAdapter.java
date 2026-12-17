package com.paylink.integration.infrastructure;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ElectroCo v2 REST/JSON adapter. Provider field names stay inside this class. */
@Component
public class ElectroCoAdapter implements BillerAdapter {

  private static final String SIGNATURE_HEADER = "X-ElectroCo-Signature";

  private final String billerCode;
  private final URI baseUrl;
  private final Duration deadline;
  private final String signingSecret;
  private final ObjectMapper json;
  private final HttpClient client;

  public ElectroCoAdapter(
      @Value("${paylink.integration.adapters.electroco.biller-code:ELECTROCO}") String billerCode,
      @Value("${paylink.integration.adapters.electroco.base-url:http://localhost:8081}")
          String baseUrl,
      @Value("${paylink.integration.deadline:10s}") Duration deadline,
      @Value(
              "${paylink.integration.adapters.electroco.signing-secret:paylink-local-electroco-secret}")
          String signingSecret,
      ObjectMapper json) {
    if (billerCode == null || billerCode.isBlank()) {
      throw new IllegalArgumentException("ElectroCo biller code is required");
    }
    if (signingSecret == null || signingSecret.isBlank()) {
      throw new IllegalArgumentException("ElectroCo signing secret is required");
    }
    this.billerCode = billerCode.strip();
    this.baseUrl = BillerHttp.absoluteHttpUri(baseUrl, "ElectroCo base URL");
    this.deadline = BillerHttp.positiveDeadline(deadline);
    this.signingSecret = signingSecret;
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
    String body = json.writeValueAsString(Map.of("meterId", meter.get()));
    Optional<HttpResponse<String>> response = BillerHttp.send(client, post("/v2/inquiries", body));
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
    Optional<BigDecimal> amount = egpFromPiasters(node.get("amountPiasters"));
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
    long piasters;
    try {
      piasters = request.billAmount().movePointRight(2).longValueExact();
    } catch (ArithmeticException notWholePiasters) {
      return BillerResult.noFinalResult(
          "INVALID_INPUT", "The bill amount is not a whole number of piasters.");
    }
    String body =
        json.writeValueAsString(
            Map.of(
                "requestRef", request.paymentReference(),
                "meterId", meter.get(),
                "amountPiasters", piasters));
    return exchange(post("/v2/payments", body));
  }

  @Override
  public BillerResult queryStatus(BillerStatusQuery request) {
    return exchange(get("/v2/payments/" + encode(request.paymentReference())));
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
    String receiptRef = BillerHttp.text(node, "receiptRef").orElse(null);
    return switch (status.get()) {
      case "CONFIRMED" -> BillerResult.confirmed(receiptRef);
      case "REFUSED" -> BillerResult.refused("PROVIDER_DECLINED", "ElectroCo refused the payment.");
      case "ACCEPTED" -> BillerResult.accepted(receiptRef);
      default -> unexpected();
    };
  }

  private static Optional<BigDecimal> egpFromPiasters(JsonNode node) {
    if (node == null || !node.isIntegralNumber()) {
      return Optional.empty();
    }
    try {
      BigInteger piasters = node.bigIntegerValue();
      if (piasters.signum() <= 0) {
        return Optional.empty();
      }
      return Optional.of(new BigDecimal(piasters, 2));
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  private HttpRequest post(String path, String body) {
    return HttpRequest.newBuilder(baseUrl.resolve(path))
        .timeout(deadline)
        .header("Content-Type", "application/json")
        .header("Accept", "application/json")
        .header(SIGNATURE_HEADER, signature("POST", path, body))
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
  }

  private HttpRequest get(String path) {
    return HttpRequest.newBuilder(baseUrl.resolve(path))
        .timeout(deadline)
        .header("Accept", "application/json")
        .header(SIGNATURE_HEADER, signature("GET", path, ""))
        .GET()
        .build();
  }

  private String signature(String method, String path, String body) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] canonical = (method + "\n" + path + "\n" + body).getBytes(StandardCharsets.UTF_8);
      return HexFormat.of().formatHex(mac.doFinal(canonical));
    } catch (GeneralSecurityException unavailable) {
      throw new IllegalStateException("HmacSHA256 is unavailable", unavailable);
    }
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
