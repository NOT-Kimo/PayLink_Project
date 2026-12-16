package com.paylink.fraud.api;

import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import com.paylink.fraud.domain.LimitPolicyAdministration;
import com.paylink.fraud.domain.LimitPolicyAdministration.Actor;
import com.paylink.fraud.domain.LimitPolicyAdministration.Amounts;
import com.paylink.fraud.domain.LimitPolicyStore.State;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.security.Principal;
import java.sql.SQLException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping(path = "/api/v1/admin/limits", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Admin limits", description = "Requires an authenticated ADMIN account.")
@ApiResponse(
    responseCode = "400",
    description = "Invalid amounts, level, reason or request",
    content = @Content(schema = @Schema(implementation = LimitAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "401",
    description = "Unauthenticated",
    content = @Content(schema = @Schema(implementation = LimitAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "403",
    description = "Admin access required",
    content = @Content(schema = @Schema(implementation = LimitAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "404",
    description = "No effective policy for the level",
    content = @Content(schema = @Schema(implementation = LimitAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "409",
    description = "Conflicting concurrent limit change",
    content = @Content(schema = @Schema(implementation = LimitAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "503",
    description = "Limit administration is unavailable",
    content = @Content(schema = @Schema(implementation = LimitAdminController.ErrorBody.class)))
public class LimitAdminController {

  private static final Set<String> PATCH_FIELDS =
      Set.of("minAmount", "maxAmount", "dailyLimit", "reason");

  public record PolicyResource(
      String verificationLevel,
      String minAmount,
      String maxAmount,
      String dailyLimit,
      int velocityMaxAttempts,
      long velocityWindowSeconds,
      long velocityBlockSeconds) {
    static PolicyResource from(State state) {
      var policy = state.policy();
      return new PolicyResource(
          state.level().name(),
          policy.singleMinimum().toPlainString(),
          policy.singleMaximum().toPlainString(),
          policy.dailyLimit().toPlainString(),
          policy.velocityMaxAttempts(),
          policy.velocityWindow().toSeconds(),
          policy.velocityBlockDuration().toSeconds());
    }
  }

  public record ErrorBody(String code, String message) {}

  private final ObjectProvider<LimitPolicyAdministration> admin;

  public LimitAdminController(ObjectProvider<LimitPolicyAdministration> admin) {
    this.admin = admin;
  }

  @GetMapping
  @Operation(summary = "List effective limit policies")
  @ApiResponse(
      responseCode = "200",
      description = "Currently effective policy per verification level",
      useReturnTypeSchema = true)
  public List<PolicyResource> list(HttpServletRequest request) {
    adminId(request);
    return administration().effectivePolicies().stream().map(PolicyResource::from).toList();
  }

  @PatchMapping(path = "/{verificationLevel}", consumes = MediaType.APPLICATION_JSON_VALUE)
  @Operation(summary = "Replace single/daily amounts and audit the revision")
  @ApiResponse(
      responseCode = "200",
      description = "Newly effective policy for the level",
      useReturnTypeSchema = true)
  public PolicyResource patch(
      @PathVariable String verificationLevel,
      HttpServletRequest request,
      @org.springframework.web.bind.annotation.RequestBody ObjectNode body) {
    Actor actor = actor(request, body);
    VerificationLevel level;
    try {
      level = VerificationLevel.valueOf(verificationLevel);
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException("Unknown verification level: " + verificationLevel);
    }
    return PolicyResource.from(administration().patch(level, amounts(body), actor));
  }

  private static Amounts amounts(ObjectNode body) {
    body.propertyNames()
        .forEach(
            name -> {
              if (!PATCH_FIELDS.contains(name)) {
                throw new IllegalArgumentException("Unknown field: " + name);
              }
            });
    return new Amounts(
        decimal(body, "minAmount"), decimal(body, "maxAmount"), decimal(body, "dailyLimit"));
  }

  private static BigDecimal decimal(ObjectNode body, String name) {
    JsonNode value = body.get(name);
    if (value == null || !value.isString()) {
      throw new IllegalArgumentException(name + " must be a decimal string");
    }
    try {
      return new BigDecimal(value.asString());
    } catch (NumberFormatException ex) {
      throw new IllegalArgumentException(name + " must be a decimal string", ex);
    }
  }

  private LimitPolicyAdministration administration() {
    var service = admin.getIfAvailable();
    if (service == null) {
      throw new Failure(
          HttpStatus.SERVICE_UNAVAILABLE,
          "LIMITS_UNAVAILABLE",
          "Limit policy storage and audit are not configured");
    }
    return service;
  }

  private static Actor actor(HttpServletRequest request, ObjectNode body) {
    UUID id = adminId(request);
    JsonNode reason = body.path("reason");
    if (!reason.isString() || reason.asString().isBlank()) {
      throw new IllegalArgumentException("A reason is required");
    }
    String correlation = request.getHeader("X-Correlation-Id");
    if (correlation == null || correlation.isBlank()) {
      correlation = UUID.randomUUID().toString();
    }
    if (correlation.length() > 120) {
      throw new IllegalArgumentException("Correlation ID exceeds 120 characters");
    }
    return new Actor(id, reason.asString().strip(), correlation);
  }

  private static UUID adminId(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new Failure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("ADMIN")) {
      throw new Failure(HttpStatus.FORBIDDEN, "FORBIDDEN", "Administrator access is required");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException ex) {
      throw new Failure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Invalid account identity");
    }
  }

  private static final class Failure extends RuntimeException {
    final HttpStatus status;
    final String code;

    Failure(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  @ExceptionHandler(Failure.class)
  ResponseEntity<ErrorBody> failure(Failure ex) {
    return ResponseEntity.status(ex.status).body(new ErrorBody(ex.code, ex.getMessage()));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<ErrorBody> invalid(IllegalArgumentException ex) {
    return ResponseEntity.badRequest().body(new ErrorBody("VALIDATION_ERROR", ex.getMessage()));
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErrorBody> malformed() {
    return ResponseEntity.badRequest()
        .body(new ErrorBody("VALIDATION_ERROR", "Invalid request body or verification level"));
  }

  @ExceptionHandler(NoSuchElementException.class)
  ResponseEntity<ErrorBody> missing(NoSuchElementException ex) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", ex.getMessage()));
  }

  @ExceptionHandler({
    PersistenceException.class,
    DataAccessException.class,
    TransactionSystemException.class
  })
  ResponseEntity<ErrorBody> databaseError(RuntimeException ex) {
    for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql) {
        return switch (sql.getSQLState()) {
          case "23P01", "23505" ->
              ResponseEntity.status(HttpStatus.CONFLICT)
                  .body(new ErrorBody("LIMIT_POLICY_CONFLICT", "Concurrent limit change"));
          case "40P01", "40001" ->
              ResponseEntity.status(HttpStatus.CONFLICT)
                  .body(
                      new ErrorBody(
                          "LIMIT_POLICY_CONFLICT", "Concurrent limit change; retry the request"));
          case "23514" ->
              ResponseEntity.badRequest()
                  .body(new ErrorBody("VALIDATION_ERROR", "Invalid limit policy"));
          case null, default -> throw ex;
        };
      }
    }
    throw ex;
  }
}
