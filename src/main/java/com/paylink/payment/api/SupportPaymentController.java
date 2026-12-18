package com.paylink.payment.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.paylink.notification.api.NotificationReadPort.NotificationSummary;
import com.paylink.payment.domain.PaymentStatusService.PaymentNotFoundException;
import com.paylink.payment.domain.PaymentStore.HistoryEntry;
import com.paylink.payment.domain.PaymentStore.SupportPayment;
import com.paylink.payment.domain.SupportPaymentService;
import com.paylink.payment.domain.SupportPaymentService.SupportPaymentView;
import com.paylink.wallet.api.JournalSummary;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Support payments")
class SupportPaymentController {

  private static final String CURRENCY = "EGP";

  private final SupportPaymentService supports;

  SupportPaymentController(SupportPaymentService supports) {
    this.supports = supports;
  }

  @GetMapping(
      path = "/api/v1/support/payments/{reference}",
      produces = MediaType.APPLICATION_JSON_VALUE)
  SupportPaymentResponse payment(@PathVariable String reference, HttpServletRequest request) {
    requireSupport(request);
    return SupportPaymentResponse.from(supports.read(reference));
  }

  private static void requireSupport(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new AccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("SUPPORT")) {
      throw new AccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "This role cannot view support payments");
    }
  }

  @ExceptionHandler
  ResponseEntity<ErrorBody> accessProblem(AccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler(PaymentNotFoundException.class)
  ResponseEntity<ErrorBody> paymentNotFound(PaymentNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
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

  record ErrorBody(String code, String message) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record SupportPaymentResponse(
      String reference,
      String status,
      String billerCode,
      String billerReference,
      String billAmount,
      String fee,
      String total,
      String currency,
      String failureCode,
      String reason,
      Instant createdAt,
      Instant finalizedAt,
      List<HistoryResponse> history,
      List<JournalResponse> journals,
      List<NotificationResponse> notifications) {

    static SupportPaymentResponse from(SupportPaymentView view) {
      SupportPayment payment = view.payment();
      return new SupportPaymentResponse(
          payment.reference(),
          payment.status(),
          payment.billerCode(),
          payment.billerReference(),
          money(payment.billAmount()),
          money(payment.feeAmount()),
          money(payment.totalAmount()),
          CURRENCY,
          payment.failureCode(),
          payment.failureReason(),
          payment.createdAt(),
          payment.finalizedAt(),
          payment.history().stream().map(HistoryResponse::from).toList(),
          view.journals().stream().map(JournalResponse::from).toList(),
          view.notifications().stream().map(NotificationResponse::from).toList());
    }

    private static String money(BigDecimal amount) {
      return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record HistoryResponse(
      int sequence,
      String previousState,
      String newState,
      String event,
      String reason,
      UUID actorAccountId,
      Instant occurredAt) {

    static HistoryResponse from(HistoryEntry entry) {
      return new HistoryResponse(
          entry.sequence(),
          entry.previousState(),
          entry.newState(),
          entry.event(),
          entry.reason(),
          entry.actorAccountId(),
          entry.occurredAt());
    }
  }

  record JournalResponse(UUID journalId, String operationType, Instant postedAt) {

    static JournalResponse from(JournalSummary journal) {
      return new JournalResponse(journal.journalId(), journal.operationType(), journal.postedAt());
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record NotificationResponse(
      String channel,
      String status,
      int retryCount,
      Instant createdAt,
      Instant lastAttemptAt,
      Instant sentAt) {

    static NotificationResponse from(NotificationSummary notification) {
      return new NotificationResponse(
          notification.channel().name(),
          notification.status().name(),
          notification.retryCount(),
          notification.createdAt(),
          notification.lastAttemptAt(),
          notification.sentAt());
    }
  }
}
