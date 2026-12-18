package com.paylink.payment.api;

import com.paylink.payment.domain.PaymentAdmissionService;
import com.paylink.payment.domain.PaymentAdmissionService.AdmissionOutcome;
import com.paylink.payment.domain.PaymentAdmissionService.InvalidAdmissionException;
import com.paylink.payment.domain.PaymentAdmissionService.QuoteNotFoundException;
import com.paylink.payment.domain.PaymentAdmissionService.RequoteRequiredException;
import com.paylink.payment.domain.PaymentStatusService;
import com.paylink.payment.domain.PaymentStatusService.PaymentAccessDeniedException;
import com.paylink.payment.domain.PaymentStatusService.PaymentNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentController {

  private final PaymentAdmissionService admissions;
  private final PaymentStatusService statuses;

  PaymentController(PaymentAdmissionService admissions, PaymentStatusService statuses) {
    this.admissions = admissions;
    this.statuses = statuses;
  }

  @GetMapping("/api/v1/payments/{reference}")
  PaymentStatusResponse status(@PathVariable String reference, HttpServletRequest http) {
    return statuses.read(authenticatedAccountId(http), reference);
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
    return admissionResponse(outcome);
  }

  @PostMapping("/api/v1/agent/customers/{customerId}/payments")
  ResponseEntity<String> admitForAgent(
      @PathVariable UUID customerId,
      @RequestBody(required = false) PaymentAdmissionRequest request,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest http) {
    UUID agentId = agentAccountId(http);
    if (request == null || request.quoteId() == null) {
      throw new InvalidAdmissionException("quoteId is required");
    }
    AdmissionOutcome outcome =
        admissions.admitForAgent(
            agentId, customerId, request.quoteId(), idempotencyKey, correlationId(http));
    return admissionResponse(outcome);
  }

  private static ResponseEntity<String> admissionResponse(AdmissionOutcome outcome) {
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

  private static UUID agentAccountId(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new PaymentAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("AGENT")) {
      throw new PaymentAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "Only agents can admit agent payments");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new PaymentAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Invalid account identity");
    }
  }

  private static UUID authenticatedAccountId(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new PaymentAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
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

  @ExceptionHandler(PaymentNotFoundException.class)
  ResponseEntity<ErrorBody> paymentNotFound(PaymentNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
  }

  @ExceptionHandler(PaymentAccessDeniedException.class)
  ResponseEntity<ErrorBody> paymentAccessDenied(PaymentAccessDeniedException exception) {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(new ErrorBody("FORBIDDEN", exception.getMessage()));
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
