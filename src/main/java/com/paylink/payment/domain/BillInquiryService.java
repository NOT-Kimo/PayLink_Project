package com.paylink.payment.domain;

import com.paylink.biller.api.CatalogPort;
import com.paylink.biller.api.CatalogResolution;
import com.paylink.biller.api.ServiceIdentity;
import com.paylink.fee.api.FeeQuote;
import com.paylink.fee.api.FeeQuotePort;
import com.paylink.payment.api.BillInquiryRequest;
import com.paylink.payment.api.BillInquiryResponse;
import com.paylink.payment.domain.BillerInquiryPort.BillerInquiry;
import com.paylink.payment.domain.BillerInquiryPort.QuotedBill;
import com.paylink.wallet.api.AccountAccessPort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;

public class BillInquiryService {

  private static final String CURRENCY = "EGP";

  private final CatalogPort catalog;
  private final FeeQuotePort feeQuotes;
  private final BillInquiryStore store;
  private final AccountAccessPort accounts;
  private final ObjectProvider<BillerInquiryPort> billerInquiries;
  private final Clock clock;
  private final Duration quoteValidity;

  public BillInquiryService(
      CatalogPort catalog,
      FeeQuotePort feeQuotes,
      BillInquiryStore store,
      AccountAccessPort accounts,
      ObjectProvider<BillerInquiryPort> billerInquiries,
      Clock clock,
      Duration quoteValidity) {
    this.catalog = Objects.requireNonNull(catalog);
    this.feeQuotes = Objects.requireNonNull(feeQuotes);
    this.store = Objects.requireNonNull(store);
    this.accounts = Objects.requireNonNull(accounts);
    this.billerInquiries = Objects.requireNonNull(billerInquiries);
    this.clock = Objects.requireNonNull(clock);
    this.quoteValidity = Objects.requireNonNull(quoteValidity);
    if (quoteValidity.isZero() || quoteValidity.isNegative()) {
      throw new IllegalArgumentException("Quote validity must be positive");
    }
  }

  @Transactional
  public BillInquiryResponse inquire(
      UUID actorAccountId, String actorRole, UUID customerId, BillInquiryRequest request) {
    Objects.requireNonNull(actorAccountId);
    Objects.requireNonNull(actorRole);
    Objects.requireNonNull(customerId);
    if (request == null
        || request.billerCode() == null
        || request.billerCode().isBlank()
        || request.serviceCode() == null
        || request.serviceCode().isBlank()
        || request.inputs() == null) {
      throw new InvalidInquiryException("Biller, service and inputs are required");
    }
    var customer =
        accounts
            .findById(customerId)
            .filter(account -> "CUSTOMER".equals(account.role()))
            .orElseThrow(CustomerNotFoundException::new);
    if (!"ACTIVE".equals(customer.status()) || customer.restriction().isPresent()) {
      throw new CustomerBlockedException();
    }

    CatalogResolution resolution =
        catalog.resolveActive(request.billerCode(), request.serviceCode(), request.inputs());
    switch (resolution.status()) {
      case INVALID_INPUT -> throw new InvalidInquiryException("Invalid bill details");
      case NOT_FOUND -> throw new InquiryNotFoundException();
      case INACTIVE -> throw new ServiceInactiveException();
      case RESOLVED -> {}
    }
    ServiceIdentity service =
        resolution
            .service()
            .orElseThrow(() -> new IllegalStateException("Resolved service is missing"));

    BillerInquiryPort port = billerInquiries.getIfAvailable();
    if (port == null) {
      throw new BillerUnavailableException();
    }
    QuotedBill quoted =
        port.inquire(
                new BillerInquiry(
                    service.billerCode(), service.serviceCode(), resolution.normalizedInputs()))
            .orElseThrow(BillerUnavailableException::new);
    BigDecimal billAmount = money(quoted.billAmount());
    if (billAmount.signum() <= 0
        || billAmount.compareTo(service.minAmount()) < 0
        || billAmount.compareTo(service.maxAmount()) > 0) {
      throw new BillerInquiryFailedException("Bill amount is outside the service range");
    }

    Instant now = clock.instant();
    FeeQuote feeQuote =
        feeQuotes.quote(service.serviceId(), service.billerCode(), billAmount, false, now);
    UUID quoteId = UUID.randomUUID();
    Instant expiresAt = now.plus(quoteValidity);
    store.saveQuoted(
        new BillInquiryStore.BillInquiry(
            quoteId,
            customerId,
            actorAccountId,
            service.serviceId(),
            resolution.normalizedInputs(),
            quoted.billerReference(),
            billAmount,
            money(feeQuote.fee()),
            money(feeQuote.total()),
            expiresAt,
            now));
    return new BillInquiryResponse(
        quoteId,
        service.billerCode(),
        service.serviceCode(),
        quoted.billerReference(),
        billAmount.toPlainString(),
        money(feeQuote.fee()).toPlainString(),
        money(feeQuote.total()).toPlainString(),
        CURRENCY,
        expiresAt);
  }

  private static BigDecimal money(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_UP);
  }

  public static class InvalidInquiryException extends RuntimeException {
    public InvalidInquiryException(String message) {
      super(message);
    }
  }

  public static class InquiryNotFoundException extends RuntimeException {
    public InquiryNotFoundException() {
      super("Biller service not found");
    }
  }

  public static class CustomerNotFoundException extends RuntimeException {
    public CustomerNotFoundException() {
      super("Customer not found");
    }
  }

  public static class CustomerBlockedException extends RuntimeException {
    public CustomerBlockedException() {
      super("Customer account is blocked");
    }
  }

  public static class ServiceInactiveException extends RuntimeException {
    public ServiceInactiveException() {
      super("Biller service is inactive");
    }
  }

  public static class BillerUnavailableException extends RuntimeException {
    public BillerUnavailableException() {
      super("Biller inquiry is unavailable");
    }
  }

  public static class BillerInquiryFailedException extends RuntimeException {
    public BillerInquiryFailedException(String message) {
      super(message);
    }
  }
}
