package com.paylink.wallet.api;

import com.paylink.wallet.domain.LedgerReader;
import com.paylink.wallet.domain.LedgerReader.NoWalletException;
import com.paylink.wallet.domain.TopUpService;
import com.paylink.wallet.domain.TopUpService.AccountNotFoundException;
import com.paylink.wallet.domain.TopUpService.InvalidTopUpInputException;
import com.paylink.wallet.domain.TopUpService.TopUpOutcome;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WalletController {

  private final LedgerReader ledgerReader;
  private final TopUpService topUps;

  WalletController(LedgerReader ledgerReader, TopUpService topUps) {
    this.ledgerReader = ledgerReader;
    this.topUps = topUps;
  }

  @GetMapping("/api/v1/wallet")
  WalletSummaryResponse wallet(HttpServletRequest request) {
    return ledgerReader.wallet(accountId(request));
  }

  @GetMapping("/api/v1/wallet/transactions")
  WalletTransactionPageResponse transactions(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      HttpServletRequest request) {
    if (page < 0 || size < 1 || size > 100) {
      throw new IllegalArgumentException("Invalid paging parameters");
    }
    return ledgerReader.transactions(accountId(request), page, size);
  }

  @PostMapping("/api/v1/wallet/topups/card")
  ResponseEntity<String> cardTopUp(
      @Valid @RequestBody CardTopUpRequest request,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest httpRequest) {
    UUID accountId = accountId(httpRequest, "CUSTOMER");
    TopUpOutcome outcome =
        topUps.cardTopUp(
            accountId,
            request.amount(),
            request.paymentToken(),
            requireIdempotencyKey(idempotencyKey),
            correlationId(httpRequest));
    return outcomeResponse(outcome);
  }

  @PostMapping("/api/v1/agent/customers/{customerId}/topups/cash")
  ResponseEntity<String> agentCashTopUp(
      @PathVariable UUID customerId,
      @Valid @RequestBody AgentCashTopUpRequest request,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest httpRequest) {
    UUID agentAccountId = accountId(httpRequest, "AGENT");
    TopUpOutcome outcome =
        topUps.agentCashTopUp(
            agentAccountId,
            customerId,
            request.amount(),
            requireIdempotencyKey(idempotencyKey),
            correlationId(httpRequest));
    return outcomeResponse(outcome);
  }

  private static ResponseEntity<String> outcomeResponse(TopUpOutcome outcome) {
    return ResponseEntity.status(outcome.status())
        .contentType(MediaType.APPLICATION_JSON)
        .body(outcome.body());
  }

  private static String requireIdempotencyKey(String idempotencyKey) {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      throw new IllegalArgumentException("Idempotency-Key is required");
    }
    String key = idempotencyKey.strip();
    if (key.length() > 160) {
      throw new IllegalArgumentException("Idempotency-Key exceeds 160 characters");
    }
    return key;
  }

  private static UUID accountId(HttpServletRequest request, String... roles) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new WalletAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (roles.length > 0 && java.util.Arrays.stream(roles).noneMatch(request::isUserInRole)) {
      throw new WalletAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "This role cannot use the requested wallet route");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new WalletAccessException(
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
  ResponseEntity<ErrorBody> accessProblem(WalletAccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler(NoWalletException.class)
  ResponseEntity<ErrorBody> noWallet(NoWalletException exception) {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(new ErrorBody("FORBIDDEN", exception.getMessage()));
  }

  @ExceptionHandler(AccountNotFoundException.class)
  ResponseEntity<ErrorBody> accountNotFound(AccountNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
  }

  @ExceptionHandler(InvalidTopUpInputException.class)
  ResponseEntity<ErrorBody> invalidTopUp(InvalidTopUpInputException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", exception.getMessage()));
  }

  @ExceptionHandler(
      value = {MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
  ResponseEntity<ErrorBody> invalidRequest() {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", "Invalid top-up request"));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<ErrorBody> invalidRequest(IllegalArgumentException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", exception.getMessage()));
  }

  record ErrorBody(String code, String message) {}

  private static final class WalletAccessException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private WalletAccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }
}
