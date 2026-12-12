package com.paylink.wallet.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Admin audit")
class AdminAuditController {

  private final AuditQueryPort audit;

  AdminAuditController(AuditQueryPort audit) {
    this.audit = audit;
  }

  @GetMapping("/admin/audit-events")
  List<AuditEventResponse> search(
      @RequestParam(required = false) UUID actorAccountId,
      @RequestParam(required = false) String action,
      @RequestParam(required = false) String subjectType,
      @RequestParam(required = false) UUID subjectId,
      @RequestParam(required = false) String correlationId,
      @RequestParam(required = false) String from,
      @RequestParam(required = false) String to,
      @RequestParam(defaultValue = "50") int limit,
      HttpServletRequest request) {
    requireAdmin(request);
    AuditSearch search =
        new AuditSearch(
            Optional.ofNullable(actorAccountId),
            optionalText(action),
            optionalText(subjectType),
            Optional.ofNullable(subjectId),
            optionalText(correlationId),
            optionalInstant(from, "from"),
            optionalInstant(to, "to"),
            limit);
    return audit.search(search).stream().map(AuditEventResponse::from).toList();
  }

  private static void requireAdmin(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new AuditAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("ADMIN")) {
      throw new AuditAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "This role cannot search audit events");
    }
  }

  private static Optional<String> optionalText(String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    return Optional.of(value.strip());
  }

  private static Optional<Instant> optionalInstant(String value, String parameter) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(Instant.parse(value.strip()));
    } catch (DateTimeParseException exception) {
      throw new IllegalArgumentException(parameter + " must be an ISO-8601 instant", exception);
    }
  }

  @ExceptionHandler
  ResponseEntity<ErrorBody> auditAccessProblem(AuditAccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  ErrorBody invalidFilter(MethodArgumentTypeMismatchException exception) {
    return new ErrorBody("VALIDATION_ERROR", "Invalid " + exception.getName() + " filter");
  }

  @ExceptionHandler
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  ErrorBody invalidSearch(IllegalArgumentException exception) {
    return new ErrorBody("VALIDATION_ERROR", exception.getMessage());
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record AuditEventResponse(
      UUID id,
      String actorType,
      UUID actorAccountId,
      String action,
      String subjectType,
      UUID subjectId,
      UUID ledgerTransactionId,
      String reason,
      String correlationId,
      Instant occurredAt) {

    static AuditEventResponse from(AuditRecord record) {
      return new AuditEventResponse(
          record.id(),
          record.actorType(),
          record.actorAccountId().orElse(null),
          record.action(),
          record.subjectType(),
          record.subjectId().orElse(null),
          record.ledgerTransactionId().orElse(null),
          record.reason().orElse(null),
          record.correlationId().orElse(null),
          record.occurredAt());
    }
  }

  record ErrorBody(String code, String message) {}

  private static final class AuditAccessException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private AuditAccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }
}
