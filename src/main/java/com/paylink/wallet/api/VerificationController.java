package com.paylink.wallet.api;

import com.paylink.wallet.domain.VerificationService;
import com.paylink.wallet.domain.VerificationService.AccountNotFoundException;
import com.paylink.wallet.domain.VerificationService.AlreadyVerifiedException;
import com.paylink.wallet.domain.VerificationService.InvalidMockIdentityException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VerificationController {

  private final VerificationService verification;

  VerificationController(VerificationService verification) {
    this.verification = verification;
  }

  @PostMapping("/api/v1/me/verification")
  VerificationResponse verify(
      @Valid @RequestBody VerificationRequest request, HttpServletRequest httpRequest) {
    UUID accountId = requireCustomer(httpRequest);
    return verification.verify(accountId, request.mockId(), correlationId(httpRequest));
  }

  private static UUID requireCustomer(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new VerificationAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("CUSTOMER")) {
      throw new VerificationAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "This role cannot verify an account");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new VerificationAccessException(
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
      throw new IllegalArgumentException("Correlation ID exceeds 120 characters");
    }
    return Optional.of(correlationId);
  }

  @ExceptionHandler
  ResponseEntity<ErrorBody> accessProblem(VerificationAccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler(InvalidMockIdentityException.class)
  ResponseEntity<ErrorBody> invalidFixture(InvalidMockIdentityException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", exception.getMessage()));
  }

  @ExceptionHandler(AccountNotFoundException.class)
  ResponseEntity<ErrorBody> accountNotFound(AccountNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
  }

  @ExceptionHandler(AlreadyVerifiedException.class)
  ResponseEntity<ErrorBody> alreadyVerified(AlreadyVerifiedException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("ALREADY_VERIFIED", exception.getMessage()));
  }

  @ExceptionHandler(
      value = {MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
  ResponseEntity<ErrorBody> invalidRequest() {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", "Invalid mock identity fixture"));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<ErrorBody> invalidRequest(IllegalArgumentException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", exception.getMessage()));
  }

  record ErrorBody(String code, String message) {}

  private static final class VerificationAccessException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private VerificationAccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }
}
