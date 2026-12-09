package com.paylink.fee.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.paylink.fee.domain.FeeRuleAdministration;
import com.paylink.fee.domain.FeeRuleAdministration.Actor;
import com.paylink.fee.domain.FeeRuleAudit.State;
import com.paylink.fee.domain.FeeRuleDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.sql.SQLException;
import java.util.List;
import java.util.NoSuchElementException;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping(path = "/api/v1/admin/fee-rules", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Admin fee rules", description = "Requires an authenticated ADMIN account.")
@ApiResponse(
    responseCode = "400",
    description = "Invalid rule, interval, tier or request",
    content = @Content(schema = @Schema(implementation = FeeRuleAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "404",
    description = "Rule or target not found",
    content = @Content(schema = @Schema(implementation = FeeRuleAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "409",
    description = "Conflicting rule change or overlapping active windows",
    content = @Content(schema = @Schema(implementation = FeeRuleAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "503",
    description = "Fee administration is unavailable",
    content = @Content(schema = @Schema(implementation = FeeRuleAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "401",
    description = "Unauthenticated",
    content = @Content(schema = @Schema(implementation = FeeRuleAdminController.ErrorBody.class)))
@ApiResponse(
    responseCode = "403",
    description = "Admin access required",
    content = @Content(schema = @Schema(implementation = FeeRuleAdminController.ErrorBody.class)))
public class FeeRuleAdminController {
  public record Resource(UUID ruleId, @JsonUnwrapped FeeRuleDefinition fields) {
    static Resource from(State state) {
      return new Resource(state.rule().id(), FeeRuleDefinition.from(state));
    }
  }

  public record WriteBody(
      @JsonUnwrapped FeeRuleDefinition fields,
      @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason) {}

  public record ErrorBody(String code, String message) {}

  private final ObjectProvider<FeeRuleAdministration> admin;
  private final ObjectMapper json;
  private final ObjectReader definitions;

  public FeeRuleAdminController(ObjectProvider<FeeRuleAdministration> admin, ObjectMapper json) {
    this.admin = admin;
    this.json = json;
    this.definitions =
        json.readerFor(FeeRuleDefinition.class)
            .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
  }

  @GetMapping
  @Operation(summary = "List enabled fee rules effective now")
  @ApiResponse(
      responseCode = "200",
      description = "Effective service rules and biller promotions",
      useReturnTypeSchema = true)
  public List<Resource> list(HttpServletRequest request) {
    adminId(request);
    return administration().effectiveRules().stream().map(Resource::from).toList();
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  @ApiResponse(
      responseCode = "201",
      description = "Saved rule with its ruleId",
      useReturnTypeSchema = true)
  @Operation(
      summary = "Create and audit a fee rule",
      requestBody =
          @RequestBody(
              required = true,
              content =
                  @Content(
                      schema = @Schema(implementation = WriteBody.class),
                      examples =
                          @ExampleObject(
                              value =
                                  """
      {"type":"FIXED","serviceId":"00000000-0000-0000-0000-000000000001","amount":"2.50",
       "effectiveFrom":"2026-12-09T00:00:00Z","enabled":true,"reason":"Set electricity fee"}
      """))))
  public Resource create(
      HttpServletRequest request,
      @org.springframework.web.bind.annotation.RequestBody ObjectNode body) {
    Actor actor = actor(request, body);
    var fields = json.createObjectNode().put("enabled", true);
    return Resource.from(administration().create(merge(fields, body), actor));
  }

  @PatchMapping(path = "/{ruleId}", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ApiResponse(responseCode = "200", description = "Current saved rule", useReturnTypeSchema = true)
  @Operation(
      summary = "Edit and audit a fee rule",
      description = "Omitted fields are retained. Explicit null clears optional fields.",
      requestBody =
          @RequestBody(
              required = true,
              content =
                  @Content(
                      schema = @Schema(implementation = WriteBody.class),
                      examples =
                          @ExampleObject(
                              value = "{\"amount\":\"3.25\",\"reason\":\"Update service fee\"}"))))
  public Resource edit(
      @PathVariable UUID ruleId,
      HttpServletRequest request,
      @org.springframework.web.bind.annotation.RequestBody ObjectNode body) {
    Actor actor = actor(request, body);
    return Resource.from(
        administration().edit(ruleId, old -> merge(json.valueToTree(old), body), actor));
  }

  private FeeRuleDefinition merge(ObjectNode fields, ObjectNode body) {
    fields.setAll(body);
    fields.remove("reason");
    if (!fields.path("enabled").isBoolean() || !fields.path("type").isString()) {
      throw new IllegalArgumentException("A rule type and a boolean enabled value are required");
    }
    decimalStrings(fields, "amount", "rate", "minFee");
    JsonNode tiers = fields.path("tiers");
    if (tiers.isArray()) {
      tiers.forEach(tier -> decimalStrings(tier, "lowerBound", "upperBound", "fee"));
    }
    try {
      return definitions.readValue(fields);
    } catch (JacksonException ex) {
      throw new IllegalArgumentException("Unknown field or invalid fee rule value", ex);
    }
  }

  private static void decimalStrings(JsonNode fields, String... names) {
    for (String name : names) {
      JsonNode value = fields.get(name);
      if (value != null && !value.isNull() && !value.isString()) {
        throw new IllegalArgumentException(name + " must be a decimal string");
      }
    }
  }

  private FeeRuleAdministration administration() {
    var service = admin.getIfAvailable();
    if (service == null) {
      throw new Failure(
          HttpStatus.SERVICE_UNAVAILABLE,
          "FEE_RULES_UNAVAILABLE",
          "Fee rule storage and audit are not configured");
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
        .body(new ErrorBody("VALIDATION_ERROR", "Invalid request body or rule ID"));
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
          case "23P01" ->
              ResponseEntity.status(HttpStatus.CONFLICT)
                  .body(
                      new ErrorBody(
                          "FEE_RULE_OVERLAP",
                          "An enabled rule already covers this interval and scope"));
          case "40P01", "40001" ->
              ResponseEntity.status(HttpStatus.CONFLICT)
                  .body(
                      new ErrorBody(
                          "FEE_RULE_CONFLICT", "Concurrent rule change; retry the request"));
          case "23503" ->
              ResponseEntity.status(HttpStatus.NOT_FOUND)
                  .body(new ErrorBody("NOT_FOUND", "Referenced fee rule target not found"));
          case "23514" ->
              ResponseEntity.badRequest()
                  .body(new ErrorBody("VALIDATION_ERROR", "Invalid fee rule or tier set"));
          case null, default -> throw ex;
        };
      }
    }
    throw ex;
  }
}
