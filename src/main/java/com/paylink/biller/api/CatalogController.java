package com.paylink.biller.api;

import com.paylink.biller.domain.CatalogAdministration;
import com.paylink.biller.domain.CatalogAdministration.FieldDraft;
import com.paylink.biller.domain.CatalogAdministration.ServiceChange;
import com.paylink.biller.domain.CatalogAudit.Actor;
import com.paylink.biller.domain.CatalogException;
import com.paylink.biller.domain.CatalogException.Code;
import com.paylink.biller.domain.CatalogService;
import com.paylink.biller.domain.CatalogStore.Biller;
import com.paylink.biller.domain.CatalogStore.InputField;
import com.paylink.biller.domain.CatalogStore.ServiceDefinition;
import com.paylink.biller.domain.CatalogStore.Status;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Biller catalog")
class CatalogController {

  private final CatalogService catalog;
  private final CatalogAdministration administration;

  CatalogController(CatalogService catalog, CatalogAdministration administration) {
    this.catalog = catalog;
    this.administration = administration;
  }

  @GetMapping("/billers")
  List<BillerSummary> billers(HttpServletRequest request) {
    accountId(request, "CUSTOMER", "AGENT");
    return catalog.activeBillers().stream()
        .map(biller -> new BillerSummary(biller.code(), biller.name()))
        .toList();
  }

  @GetMapping("/billers/{billerCode}/services")
  List<ServiceResponse> services(@PathVariable String billerCode, HttpServletRequest request) {
    accountId(request, "CUSTOMER", "AGENT");
    return catalog.activeServices(billerCode).stream().map(ServiceResponse::from).toList();
  }

  @PostMapping(path = "/admin/billers", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  BillerResponse createBiller(@RequestBody BillerRequest body, HttpServletRequest request) {
    Actor actor = administrator(request, body.reason(), "Create biller");
    requireActiveOnCreate(body.status());
    return BillerResponse.from(administration.createBiller(body.code(), body.name(), actor));
  }

  @PatchMapping(path = "/admin/billers/{billerCode}", consumes = MediaType.APPLICATION_JSON_VALUE)
  BillerResponse updateBiller(
      @PathVariable String billerCode,
      @RequestBody BillerRequest body,
      HttpServletRequest request) {
    Actor actor = administrator(request, body.reason(), "Update biller");
    requireUnchangedCode(body.code());
    return BillerResponse.from(
        administration.updateBiller(billerCode, body.name(), body.status(), actor));
  }

  @PostMapping(
      path = "/admin/billers/{billerCode}/services",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  ServiceResponse createService(
      @PathVariable String billerCode,
      @RequestBody ServiceRequest body,
      HttpServletRequest request) {
    Actor actor = administrator(request, body.reason(), "Create service");
    requireActiveOnCreate(body.status());
    return ServiceResponse.from(
        administration.createService(billerCode, body.code(), body.change(), actor));
  }

  @PatchMapping(
      path = "/admin/billers/{billerCode}/services/{serviceCode}",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  ServiceResponse updateService(
      @PathVariable String billerCode,
      @PathVariable String serviceCode,
      @RequestBody ServiceRequest body,
      HttpServletRequest request) {
    Actor actor = administrator(request, body.reason(), "Update service");
    requireUnchangedCode(body.code());
    return ServiceResponse.from(
        administration.updateService(billerCode, serviceCode, body.change(), actor));
  }

  private static Actor administrator(
      HttpServletRequest request, String reason, String defaultReason) {
    UUID accountId = accountId(request, "ADMIN");
    String correlationId = request.getHeader("X-Correlation-Id");
    if (correlationId == null || correlationId.isBlank()) {
      correlationId = UUID.randomUUID().toString();
    }
    if (correlationId.length() > 120) {
      throw new IllegalArgumentException("Correlation ID exceeds 120 characters");
    }
    return new Actor(
        accountId,
        reason == null || reason.isBlank() ? defaultReason : reason.strip(),
        correlationId);
  }

  private static UUID accountId(HttpServletRequest request, String... roles) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new CatalogException(Code.UNAUTHENTICATED, "Authentication is required");
    }
    if (Arrays.stream(roles).noneMatch(request::isUserInRole)) {
      throw new CatalogException(
          Code.FORBIDDEN, "This role cannot use the requested catalog route");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new CatalogException(Code.UNAUTHENTICATED, "Invalid account identity");
    }
  }

  private static void requireActiveOnCreate(Status status) {
    if (status == Status.DISABLED) {
      throw new IllegalArgumentException("New catalog entries must be active");
    }
  }

  private static void requireUnchangedCode(String code) {
    if (code != null) {
      throw new IllegalArgumentException("Catalog codes cannot be changed");
    }
  }

  @ExceptionHandler
  ResponseEntity<ErrorBody> catalogProblem(CatalogException exception) {
    HttpStatus status =
        switch (exception.code()) {
          case UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
          case FORBIDDEN -> HttpStatus.FORBIDDEN;
          case NOT_FOUND -> HttpStatus.NOT_FOUND;
          case CATALOG_CONFLICT -> HttpStatus.CONFLICT;
          case CATALOG_AUDIT_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    return ResponseEntity.status(status)
        .body(new ErrorBody(exception.code().name(), exception.getMessage()));
  }

  @ExceptionHandler
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  ErrorBody invalidFields(IllegalArgumentException exception) {
    return new ErrorBody("VALIDATION_ERROR", exception.getMessage());
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  ErrorBody invalidBody() {
    return new ErrorBody("VALIDATION_ERROR", "Invalid catalog request body");
  }

  record BillerRequest(String code, String name, Status status, String reason) {}

  record ServiceRequest(
      String code,
      String name,
      String category,
      Boolean inquirySupported,
      String currency,
      @Schema(type = "string", example = "5.00") JsonNode minAmount,
      @Schema(type = "string", example = "10000.00") JsonNode maxAmount,
      Status status,
      List<FieldDraft> fields,
      String reason) {

    ServiceChange change() {
      return new ServiceChange(
          name,
          category,
          inquirySupported,
          currency,
          decimalText(minAmount, "minAmount"),
          decimalText(maxAmount, "maxAmount"),
          status,
          fields);
    }

    private static String decimalText(JsonNode value, String field) {
      if (value == null || value.isNull()) {
        return null;
      }
      if (!value.isString()) {
        throw new IllegalArgumentException(field + " must be an EGP decimal string");
      }
      return value.asString();
    }
  }

  record BillerSummary(String code, String name) {}

  record BillerResponse(UUID billerId, String code, String name, Status status) {
    static BillerResponse from(Biller biller) {
      return new BillerResponse(biller.id(), biller.code(), biller.name(), biller.status());
    }
  }

  record ServiceResponse(
      UUID serviceId,
      String code,
      String name,
      String category,
      boolean inquirySupported,
      String currency,
      String minAmount,
      String maxAmount,
      Status status,
      List<InputField> fields) {

    static ServiceResponse from(ServiceDefinition service) {
      return new ServiceResponse(
          service.id(),
          service.code(),
          service.name(),
          service.category(),
          service.inquirySupported(),
          service.currency(),
          service.minAmount().toPlainString(),
          service.maxAmount().toPlainString(),
          service.status(),
          service.fields());
    }
  }

  record ErrorBody(String code, String message) {}
}
