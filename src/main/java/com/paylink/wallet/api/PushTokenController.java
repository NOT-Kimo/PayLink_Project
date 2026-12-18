package com.paylink.wallet.api;

import com.paylink.wallet.domain.PushTokenService;
import com.paylink.wallet.domain.PushTokenService.AccountNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PushTokenController {

  private final PushTokenService pushTokens;

  PushTokenController(PushTokenService pushTokens) {
    this.pushTokens = pushTokens;
  }

  @PutMapping("/api/v1/me/push-token")
  PushTokenResponse register(
      @Valid @RequestBody PushTokenRequest request, HttpServletRequest httpRequest) {
    UUID accountId = requireCustomer(httpRequest);
    pushTokens.register(accountId, request.pushToken());
    return new PushTokenResponse(accountId, true);
  }

  private static UUID requireCustomer(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new PushTokenAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("CUSTOMER")) {
      throw new PushTokenAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "This role cannot register a push token");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new PushTokenAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Invalid account identity");
    }
  }

  @ExceptionHandler(PushTokenAccessException.class)
  ResponseEntity<ErrorBody> accessProblem(PushTokenAccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler(AccountNotFoundException.class)
  ResponseEntity<ErrorBody> accountNotFound(AccountNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
  }

  @ExceptionHandler(
      value = {MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
  ResponseEntity<ErrorBody> invalidRequest() {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", "Expected a valid push token in the request body"));
  }

  record ErrorBody(String code, String message) {}

  private static final class PushTokenAccessException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private PushTokenAccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }
}
