package com.paylink.payment.api;

import com.paylink.payment.domain.BillInquiryService;
import com.paylink.payment.domain.BillInquiryService.BillerInquiryFailedException;
import com.paylink.payment.domain.BillInquiryService.BillerUnavailableException;
import com.paylink.payment.domain.BillInquiryService.InquiryNotFoundException;
import com.paylink.payment.domain.BillInquiryService.InvalidInquiryException;
import com.paylink.payment.domain.BillInquiryService.ServiceInactiveException;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BillInquiryController {

  private final BillInquiryService inquiries;

  BillInquiryController(BillInquiryService inquiries) {
    this.inquiries = inquiries;
  }

  @PostMapping("/api/v1/bill-inquiries")
  ResponseEntity<BillInquiryResponse> inquire(
      @RequestBody(required = false) BillInquiryRequest request, HttpServletRequest http) {
    UUID accountId = customerAccountId(http);
    return ResponseEntity.ok(inquiries.inquire(accountId, request));
  }

  private static UUID customerAccountId(HttpServletRequest request) {
    Principal principal = request.getUserPrincipal();
    if (principal == null || principal.getName() == null) {
      throw new InquiryAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }
    if (!request.isUserInRole("CUSTOMER")) {
      throw new InquiryAccessException(
          HttpStatus.FORBIDDEN, "FORBIDDEN", "Only customers can inquire about bills");
    }
    try {
      return UUID.fromString(principal.getName());
    } catch (IllegalArgumentException invalid) {
      throw new InquiryAccessException(
          HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Invalid account identity");
    }
  }

  @ExceptionHandler(InquiryAccessException.class)
  ResponseEntity<ErrorBody> accessProblem(InquiryAccessException exception) {
    return ResponseEntity.status(exception.status)
        .body(new ErrorBody(exception.code, exception.getMessage()));
  }

  @ExceptionHandler(InvalidInquiryException.class)
  ResponseEntity<ErrorBody> invalidInquiry(InvalidInquiryException exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", exception.getMessage()));
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
  ResponseEntity<ErrorBody> malformedRequest() {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(new ErrorBody("VALIDATION_ERROR", "Invalid bill inquiry request"));
  }

  @ExceptionHandler(InquiryNotFoundException.class)
  ResponseEntity<ErrorBody> notFound(InquiryNotFoundException exception) {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(new ErrorBody("NOT_FOUND", exception.getMessage()));
  }

  @ExceptionHandler(ServiceInactiveException.class)
  ResponseEntity<ErrorBody> inactive(ServiceInactiveException exception) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(new ErrorBody("SERVICE_INACTIVE", exception.getMessage()));
  }

  @ExceptionHandler(BillerUnavailableException.class)
  ResponseEntity<ErrorBody> billerUnavailable(BillerUnavailableException exception) {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(new ErrorBody("BILLER_UNAVAILABLE", exception.getMessage()));
  }

  @ExceptionHandler(BillerInquiryFailedException.class)
  ResponseEntity<ErrorBody> billerFailed(BillerInquiryFailedException exception) {
    return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
        .body(new ErrorBody("BILLER_INQUIRY_FAILED", exception.getMessage()));
  }

  record ErrorBody(String code, String message) {}

  static class InquiryAccessException extends RuntimeException {
    final HttpStatus status;
    final String code;

    InquiryAccessException(HttpStatus status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }
}
