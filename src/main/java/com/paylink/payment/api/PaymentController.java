package com.paylink.payment.api;

import com.paylink.payment.domain.PaymentAdmissionService;
import com.paylink.payment.domain.PaymentAdmissionService.AdmissionOutcome;
import com.paylink.payment.domain.PaymentAdmissionService.InvalidAdmissionException;
import com.paylink.payment.domain.PaymentAdmissionService.QuoteNotFoundException;
import com.paylink.payment.domain.PaymentAdmissionService.RequoteRequiredException;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentController {

  private final PaymentAdmissionService admissions;

  PaymentController(PaymentAdmissionService admissions) {
    this.admissions = admissions;
  }

  @PostMapping("/api/v1/payments")
  ResponseEntity<String> admit(
      @RequestBody(required = false) PaymentAdmissionRequest request,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest http) {
    UUID customerId = customerAccountId(http);
    if (request == null || request.quoteId() == null) {
      throw new InvalidAdmissionException("quoteId is required");
    }
    AdmissionOutcome outcome =
        admissions.admit(customerId, request.quoteId(), idempotencyKey, correlationId(http));
    return ResponseEntity.status(outcome.status())
        .contentType(MediaType.APPLICATION_JSON)
        .body(outcome.body());
  }

  private static UUID customerAccountId(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new PaymentAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("CUSTOMER")) {
      throw new PaymentAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "Only customers can admit payments");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new PaymentAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Invalid account identity");
    }
  }

  private static Optional<String> correlationId(HttpServletRequest request) {
    String correlationId = request.getHeader("X-Correlation-Id");
    if (correlationId == null || correlationId.isBlank()) {
      return Optional.empty();
    }
    correlationId = correlationId.strip();
    if (correlationId.length() > 120) {
      throw new InvalidAdmissionException("Correlation ID exceeds 120 characters");
    }
    return Optional.of(correlationId);
  }

  @ExceptionHandler(PaymentAccessException.class)
  ResponseEntity<ErrorBody> accessProblem(PaymentAccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler(InvalidAdmissionException.class)
  ResponseEntity<ErrorBody> invalidAdmission(InvalidAdmissionException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", exception.getMessage()));
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
  ResponseEntity<ErrorBody> malformedRequest() {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", "Invalid payment request"));
  }

  @ExceptionHandler(QuoteNotFoundException.class)
  ResponseEntity<ErrorBody> notFound(QuoteNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
  }

  @ExceptionHandler(RequoteRequiredException.class)
  ResponseEntity<ErrorBody> requote(RequoteRequiredException exception) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorBody("REQUOTE_REQUIRED", exception.getMessage()));
  }

  record ErrorBody(String code, String message) {}

  static class PaymentAccessException extends RuntimeException {
    final HttpStatus status;
    final String code;

    PaymentAccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }
}
