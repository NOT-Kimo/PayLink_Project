package com.paylink.wallet.api;

import com.paylink.wallet.domain.AccountRestrictionService;
import com.paylink.wallet.domain.AccountRestrictionService.AccountNotFoundException;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
class SupportAccountController {

  private final AccountRestrictionService restrictions;

  SupportAccountController(AccountRestrictionService restrictions) {
    this.restrictions = restrictions;
  }

  @PostMapping("/api/v1/support/accounts/{accountId}/block")
  SupportAccountResponse block(
      @PathVariable UUID accountId,
      @Valid @RequestBody SupportAccountRequest request,
      HttpServletRequest httpRequest) {
    UUID actorId = requireSupport(httpRequest);
    return restrictions.block(accountId, actorId, request.reason(), correlationId(httpRequest));
  }

  @PostMapping("/api/v1/support/accounts/{accountId}/unblock")
  SupportAccountResponse unblock(
      @PathVariable UUID accountId,
      @Valid @RequestBody SupportAccountRequest request,
      HttpServletRequest httpRequest) {
    UUID actorId = requireSupport(httpRequest);
    return restrictions.unblock(accountId, actorId, request.reason(), correlationId(httpRequest));
  }

  private static UUID requireSupport(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new SupportAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("SUPPORT")) {
      throw new SupportAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "This role cannot change account restrictions");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new SupportAccessException(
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
  ResponseEntity<ErrorBody> accessProblem(SupportAccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler(AccountNotFoundException.class)
  ResponseEntity<ErrorBody> accountNotFound(AccountNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
  }

  @ExceptionHandler(
      value = {
        MethodArgumentNotValidException.class,
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class
      })
  ResponseEntity<ErrorBody> invalidRequest() {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", "A reason is required"));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<ErrorBody> invalidRequest(IllegalArgumentException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", exception.getMessage()));
  }

  record ErrorBody(String code, String message) {}

  private static final class SupportAccessException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private SupportAccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }
}
