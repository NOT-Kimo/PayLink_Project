package com.paylink.reconciliation.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.paylink.reconciliation.domain.SettlementReportReader;
import com.paylink.reconciliation.domain.SettlementReportReader.DiscrepancyView;
import com.paylink.reconciliation.domain.SettlementReportReader.SettlementReportView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping(
    path = "/api/v1/support/reconciliation/reports",
    produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Reconciliation reports")
@ConditionalOnProperty(name = "paylink.reconciliation.persistence-enabled", havingValue = "true")
class ReconciliationReportController {

  private final SettlementReportReader reports;

  ReconciliationReportController(SettlementReportReader reports) {
    this.reports = reports;
  }

  @GetMapping
  ReportPage reports(
      @RequestParam String billerCode,
      @RequestParam String settlementDate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      HttpServletRequest request) {
    requireSupport(request);
    String normalizedBiller = billerCode == null ? "" : billerCode.strip();
    if (normalizedBiller.isEmpty()) {
      throw new IllegalArgumentException("billerCode is required");
    }
    LocalDate date;
    try {
      date = LocalDate.parse(settlementDate == null ? "" : settlementDate.strip());
    } catch (DateTimeParseException invalidDate) {
      throw new IllegalArgumentException("settlementDate must be an ISO-8601 date");
    }
    if (page < 0) {
      throw new IllegalArgumentException("page must be zero or positive");
    }
    if (size < 1 || size > 100) {
      throw new IllegalArgumentException("size must be between 1 and 100");
    }
    List<ReportResponse> content =
        reports.findReports(normalizedBiller, date, page, size).stream()
            .map(ReportResponse::from)
            .toList();
    return new ReportPage(content, page, size, reports.countReports(normalizedBiller, date));
  }

  private static void requireSupport(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new AccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("SUPPORT")) {
      throw new AccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "This role cannot view reconciliation reports");
    }
  }

  @ExceptionHandler
  ResponseEntity<ErrorBody> accessProblem(AccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler({
    IllegalArgumentException.class,
    MethodArgumentTypeMismatchException.class,
    MissingServletRequestParameterException.class,
    MethodArgumentNotValidException.class
  })
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  ErrorBody invalidQuery(Exception exception) {
    String message =
        exception instanceof IllegalArgumentException && exception.getMessage() != null
            ? exception.getMessage()
            : "Invalid reconciliation report query";
    return new ErrorBody("VALIDATION_ERROR", message);
  }

  private static final class AccessException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private AccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  record ReportPage(List<ReportResponse> content, int page, int size, long totalElements) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record ReportResponse(
      UUID fileId,
      String billerCode,
      LocalDate settlementDate,
      String fileName,
      String status,
      String errorCode,
      Instant receivedAt,
      Instant processedAt,
      int recordCount,
      int matchedCount,
      int discrepancyCount,
      List<DiscrepancyResponse> discrepancies) {

    static ReportResponse from(SettlementReportView view) {
      return new ReportResponse(
          view.fileId(),
          view.billerCode(),
          view.settlementDate(),
          view.fileName(),
          view.status(),
          view.errorCode(),
          view.receivedAt(),
          view.processedAt(),
          view.recordCount(),
          view.matchedCount(),
          view.discrepancyCount(),
          view.discrepancies().stream().map(DiscrepancyResponse::from).toList());
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record DiscrepancyResponse(
      UUID id,
      String type,
      String status,
      String paymentReference,
      String billerReference,
      String localStatus,
      String billerStatus,
      String localAmount,
      String billerAmount,
      Instant detectedAt) {

    static DiscrepancyResponse from(DiscrepancyView view) {
      return new DiscrepancyResponse(
          view.id(),
          view.type(),
          view.status(),
          view.paymentReference(),
          view.billerReference(),
          view.localStatus(),
          view.billerStatus(),
          money(view.localAmount()),
          money(view.billerAmount()),
          view.detectedAt());
    }

    private static String money(BigDecimal amount) {
      return amount == null ? null : amount.setScale(2).toPlainString();
    }
  }

  record ErrorBody(String code, String message) {}
}
