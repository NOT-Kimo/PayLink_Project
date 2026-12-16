package com.paylink.mock.electroco.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ElectroCoController {

  private static final Pattern METER_NUMBER = Pattern.compile("[0-9]{10}");
  private static final Pattern DECIMAL_AMOUNT = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

  private final BigDecimal billAmount;
  private final String slowMeter;
  private final Executor delayedReplies;
  private final ConcurrentMap<String, Payment> payments = new ConcurrentHashMap<>();

  ElectroCoController(
      @Value("${electroco.bill-amount-egp}") BigDecimal billAmount,
      @Value("${electroco.slow-meter-number}") String slowMeter,
      @Value("${electroco.slow-payment-delay}") Duration delay) {
    this.billAmount = billAmount.setScale(2, RoundingMode.HALF_UP);
    this.slowMeter = slowMeter;
    if (this.billAmount.signum() <= 0
        || delay.isNegative()
        || !METER_NUMBER.matcher(slowMeter).matches()) {
      throw new IllegalArgumentException("Invalid ElectroCo bill amount, meter or response delay");
    }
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
    Payment payment =
        new Payment(
            request.meterNumber(),
            amount,
            new PaymentResult("CONFIRMED", "EL-" + request.reference()));

    // Record the result before delaying the reply: a client can time out and then query it.
    Payment previous = payments.putIfAbsent(request.reference(), payment);
    if (previous != null && !previous.equals(payment)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Reference already used for another payment");
    }
    if (slowMeter.equals(request.meterNumber())) {
      return CompletableFuture.supplyAsync(payment::result, delayedReplies);
    }
    return CompletableFuture.completedFuture(payment.result());
  }

  @GetMapping("/v1/payments/{reference}")
  PaymentResult status(@PathVariable String reference) {
    Payment payment = payments.get(reference);
    if (payment == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown PayLink reference");
    }
    return payment.result();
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

  private record Payment(String meterNumber, BigDecimal amountEgp, PaymentResult result) {}
}
