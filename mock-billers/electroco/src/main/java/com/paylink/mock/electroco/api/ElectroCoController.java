package com.paylink.mock.electroco.api;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
class ElectroCoController {

  private static final Pattern METER_NUMBER = Pattern.compile("[0-9]{10}");
  private static final Pattern DECIMAL_AMOUNT = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");
  private static final String SIGNATURE_HEADER = "X-ElectroCo-Signature";

  private final BigDecimal billAmount;
  private final long billAmountPiasters;
  private final String slowMeter;
  private final String signingSecret;
  private final ObjectMapper json;
  private final Executor delayedReplies;
  private final ConcurrentMap<String, Payment> payments = new ConcurrentHashMap<>();

  ElectroCoController(
      @Value("${electroco.bill-amount-egp}") BigDecimal billAmount,
      @Value("${electroco.slow-meter-number}") String slowMeter,
      @Value("${electroco.slow-payment-delay}") Duration delay,
      @Value("${electroco.signing-secret}") String signingSecret,
      ObjectMapper json) {
    this.billAmount = billAmount.setScale(2, RoundingMode.HALF_UP);
    this.billAmountPiasters = this.billAmount.movePointRight(2).longValueExact();
    this.slowMeter = slowMeter;
    if (this.billAmount.signum() <= 0
        || delay.isNegative()
        || !METER_NUMBER.matcher(slowMeter).matches()) {
      throw new IllegalArgumentException("Invalid ElectroCo bill amount, meter or response delay");
    }
    if (signingSecret == null || signingSecret.isBlank()) {
      throw new IllegalArgumentException("ElectroCo signing secret is required");
    }
    this.signingSecret = signingSecret;
    this.json = json;
    this.delayedReplies =
        CompletableFuture.delayedExecutor(delay.toMillis(), TimeUnit.MILLISECONDS);
  }

  @GetMapping("/health")
  Map<String, String> health() {
    return Map.of("status", "UP");
  }

  @PostMapping("/v1/inquiries")
  InquiryResult inquire(@RequestBody InquiryRequest request) {
    requireMeter(request.meterNumber());
    return new InquiryResult(billAmount.toPlainString(), "EL-INV-" + request.meterNumber());
  }

  @PostMapping("/v1/payments")
  CompletableFuture<PaymentResult> pay(@RequestBody PaymentRequest request) {
    requireMeter(request.meterNumber());
    if (request.reference() == null || request.reference().isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing PayLink reference");
    }
    BigDecimal amount = positiveAmount(request.amountEgp());
    Payment payment = new Payment(request.meterNumber(), amount);
    PaymentResult result = new PaymentResult("CONFIRMED", "EL-" + request.reference());

    // Record the result before delaying the reply: a client can time out and then query it.
    Payment previous = payments.putIfAbsent(request.reference(), payment);
    if (previous != null && !previous.equals(payment)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Reference already used for another payment");
    }
    if (slowMeter.equals(request.meterNumber())) {
      return CompletableFuture.supplyAsync(() -> result, delayedReplies);
    }
    return CompletableFuture.completedFuture(result);
  }

  @GetMapping("/v1/payments/{reference}")
  PaymentResult status(@PathVariable String reference) {
    requireKnownPayment(reference);
    return new PaymentResult("CONFIRMED", "EL-" + reference);
  }

  @PostMapping("/v2/inquiries")
  InquiryResultV2 inquireV2(
      @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
      @RequestBody(required = false) String rawBody,
      HttpServletRequest request) {
    verifySignature(request, rawBody, signature);
    JsonNode body = parseBody(rawBody);
    String meterId = requiredText(body, "meterId");
    requireMeter(meterId);
    return new InquiryResultV2(billAmountPiasters, "EL-INV-" + meterId);
  }

  @PostMapping("/v2/payments")
  CompletableFuture<PaymentResultV2> payV2(
      @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
      @RequestBody(required = false) String rawBody,
      HttpServletRequest request) {
    verifySignature(request, rawBody, signature);
    JsonNode body = parseBody(rawBody);
    String reference = requiredText(body, "requestRef");
    String meterId = requiredText(body, "meterId");
    requireMeter(meterId);
    BigDecimal amount = piastersToEgp(body.get("amountPiasters"));
    Payment payment = new Payment(meterId, amount);
    PaymentResultV2 result = new PaymentResultV2("CONFIRMED", "EL-" + reference);

    Payment previous = payments.putIfAbsent(reference, payment);
    if (previous != null && !previous.equals(payment)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Reference already used for another payment");
    }
    if (slowMeter.equals(meterId)) {
      return CompletableFuture.supplyAsync(() -> result, delayedReplies);
    }
    return CompletableFuture.completedFuture(result);
  }

  @GetMapping("/v2/payments/{requestRef}")
  PaymentResultV2 statusV2(
      @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
      @PathVariable String requestRef,
      HttpServletRequest request) {
    verifySignature(request, "", signature);
    requireKnownPayment(requestRef);
    return new PaymentResultV2("CONFIRMED", "EL-" + requestRef);
  }

  private void requireKnownPayment(String reference) {
    if (!payments.containsKey(reference)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown PayLink reference");
    }
  }

  private void verifySignature(HttpServletRequest request, String rawBody, String provided) {
    if (provided == null || provided.isBlank()) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing request signature");
    }
    String canonical =
        request.getMethod()
            + "\n"
            + request.getRequestURI()
            + "\n"
            + (rawBody == null ? "" : rawBody);
    byte[] expected = hmacHex(canonical).getBytes(StandardCharsets.UTF_8);
    byte[] actual = provided.getBytes(StandardCharsets.UTF_8);
    if (!MessageDigest.isEqual(expected, actual)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid request signature");
    }
  }

  private String hmacHex(String canonical) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException unavailable) {
      throw new IllegalStateException("HmacSHA256 is unavailable", unavailable);
    }
  }

  private JsonNode parseBody(String rawBody) {
    if (rawBody == null || rawBody.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a JSON body");
    }
    try {
      JsonNode node = json.readTree(rawBody);
      if (node == null || !node.isObject()) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a JSON object");
      }
      return node;
    } catch (ResponseStatusException invalid) {
      throw invalid;
    } catch (RuntimeException malformed) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a JSON body");
    }
  }

  private static String requiredText(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing " + field);
    }
    return value.asString();
  }

  private static BigDecimal piastersToEgp(JsonNode node) {
    if (node == null || !node.isIntegralNumber()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Expected an integer piaster amount");
    }
    BigDecimal amount;
    try {
      amount = new BigDecimal(node.bigIntegerValue(), 2);
    } catch (RuntimeException invalid) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Expected an integer piaster amount");
    }
    if (amount.signum() <= 0) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Expected a positive piaster amount");
    }
    return amount;
  }

  private static void requireMeter(String meter) {
    if (meter == null || !METER_NUMBER.matcher(meter).matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a 10-digit meter number");
    }
  }

  private static BigDecimal positiveAmount(String value) {
    if (value == null || !DECIMAL_AMOUNT.matcher(value).matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected a decimal amount in EGP");
    }
    BigDecimal amount = new BigDecimal(value).setScale(2, RoundingMode.HALF_UP);
    if (amount.signum() <= 0) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Expected a positive amount in EGP");
    }
    return amount;
  }

  record InquiryRequest(String meterNumber) {}

  record InquiryResult(String amountEgp, String invoiceRef) {}

  record PaymentRequest(String reference, String meterNumber, String amountEgp) {}

  record PaymentResult(String status, String providerRef) {}

  record InquiryResultV2(long amountPiasters, String invoiceRef) {}

  record PaymentResultV2(String status, String receiptRef) {}

  private record Payment(String meterNumber, BigDecimal amountEgp) {}
}
