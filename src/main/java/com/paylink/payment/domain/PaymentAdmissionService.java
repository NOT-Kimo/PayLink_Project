package com.paylink.payment.domain;

import com.paylink.biller.api.CatalogPort;
import com.paylink.biller.api.CatalogResolution;
import com.paylink.biller.api.ServiceIdentity;
import com.paylink.fee.api.FeeQuote;
import com.paylink.fee.api.FeeQuotePort;
import com.paylink.fraud.domain.FraudAdmissionService;
import com.paylink.fraud.domain.FraudRuleChain.Bill;
import com.paylink.fraud.domain.FraudRuleChain.Decision;
import com.paylink.fraud.domain.FraudRuleChain.Outcome;
import com.paylink.payment.api.PaymentAdmissionResponse;
import com.paylink.payment.domain.BillInquiryStore.BillInquiry;
import com.paylink.payment.domain.PaymentStore.NewPayment;
import com.paylink.wallet.api.AccountAccess;
import com.paylink.wallet.api.AccountAccessPort;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.ClaimResult;
import com.paylink.wallet.api.FinancialSubject;
import com.paylink.wallet.api.IdempotencyPort;
import com.paylink.wallet.api.ReserveResult;
import com.paylink.wallet.api.SavedResponse;
import com.paylink.wallet.api.WalletPort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Admits one customer payment for a stored quote inside a single database transaction: claim the
 * idempotency key, revalidate and reprice the quote, lock the customer for fraud checks, reserve
 * the wallet total, and persist the payment with its state history and saved response.
 */
public class PaymentAdmissionService {

  private static final String OPERATION = "PAYMENT";
  private static final String PAYMENT_SUBJECT = "PAYMENT";
  private static final String CUSTOMER_ACTOR = "CUSTOMER";
  private static final String ADMISSION_REASON = "Payment admission";

  private final BillInquiryStore inquiries;
  private final CatalogPort catalog;
  private final FeeQuotePort feeQuotes;
  private final FraudAdmissionService fraud;
  private final AccountAccessPort accounts;
  private final WalletPort wallets;
  private final IdempotencyPort idempotency;
  private final PaymentStore payments;
  private final ObjectMapper json;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public PaymentAdmissionService(
      BillInquiryStore inquiries,
      CatalogPort catalog,
      FeeQuotePort feeQuotes,
      FraudAdmissionService fraud,
      AccountAccessPort accounts,
      WalletPort wallets,
      IdempotencyPort idempotency,
      PaymentStore payments,
      ObjectMapper json,
      ApplicationEventPublisher events,
      Clock clock) {
    this.inquiries = Objects.requireNonNull(inquiries);
    this.catalog = Objects.requireNonNull(catalog);
    this.feeQuotes = Objects.requireNonNull(feeQuotes);
    this.fraud = Objects.requireNonNull(fraud);
    this.accounts = Objects.requireNonNull(accounts);
    this.wallets = Objects.requireNonNull(wallets);
    this.idempotency = Objects.requireNonNull(idempotency);
    this.payments = Objects.requireNonNull(payments);
    this.json = Objects.requireNonNull(json);
    this.events = Objects.requireNonNull(events);
    this.clock = Objects.requireNonNull(clock);
  }

  @Transactional
  public AdmissionOutcome admit(
      UUID customerId, UUID quoteId, String idempotencyKey, Optional<String> correlationId) {
    Objects.requireNonNull(customerId);
    return admit(customerId, CUSTOMER_ACTOR, customerId, quoteId, idempotencyKey, correlationId);
  }

  @Transactional
  public AdmissionOutcome admitForAgent(
      UUID agentAccountId,
      UUID customerId,
      UUID quoteId,
      String idempotencyKey,
      Optional<String> correlationId) {
    Objects.requireNonNull(agentAccountId);
    Objects.requireNonNull(customerId);
    return admit(agentAccountId, "AGENT", customerId, quoteId, idempotencyKey, correlationId);
  }

  private AdmissionOutcome admit(
      UUID actorAccountId,
      String actorType,
      UUID customerId,
      UUID quoteId,
      String idempotencyKey,
      Optional<String> correlationId) {
    Objects.requireNonNull(correlationId);
    if (quoteId == null) {
      throw new InvalidAdmissionException("quoteId is required");
    }
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      throw new InvalidAdmissionException("Idempotency-Key is required");
    }
    String key = idempotencyKey.strip();
    if (key.length() > 160) {
      throw new InvalidAdmissionException("Idempotency-Key exceeds 160 characters");
    }

    String hash = sha256(OPERATION + "|" + customerId + "|" + quoteId);
    ClaimResult claim = idempotency.claim(actorAccountId, OPERATION, key, hash);
    if (claim.status() == ClaimResult.Status.CONFLICT) {
      return new AdmissionOutcome(
          409,
          json.writeValueAsString(
              Map.of(
                  "code",
                  "IDEMPOTENCY_CONFLICT",
                  "message",
                  "This idempotency key was already used for a different request.")));
    }
    if (claim.status() == ClaimResult.Status.IN_PROGRESS) {
      return new AdmissionOutcome(
          409,
          json.writeValueAsString(
              Map.of(
                  "code",
                  "IDEMPOTENCY_IN_PROGRESS",
                  "message",
                  "This idempotency key is still being processed.")));
    }
    if (claim.status() == ClaimResult.Status.REPLAY) {
      SavedResponse saved = claim.response().orElseThrow();
      return new AdmissionOutcome(saved.status(), saved.body());
    }
    UUID claimId = claim.claimId().orElseThrow();

    Instant now = clock.instant();
    BillInquiry quote = inquiries.findQuoted(quoteId).orElseThrow(QuoteNotFoundException::new);
    if (!quote.customerAccountId().equals(customerId)) {
      throw new QuoteNotFoundException();
    }
    if ("AGENT".equals(actorType) && !quote.initiatedByAccountId().equals(actorAccountId)) {
      throw new QuoteNotFoundException();
    }
    if (!quote.expiresAt().isAfter(now)) {
      throw new RequoteRequiredException("The quote has expired; request a new quote");
    }

    ServiceIdentity service =
        catalog
            .findService(quote.serviceId())
            .orElseThrow(
                () -> new RequoteRequiredException("The biller service is no longer available"));
    CatalogResolution resolution =
        catalog.resolveActive(service.billerCode(), service.serviceCode(), quote.inputValues());
    if (resolution.status() != CatalogResolution.Status.RESOLVED
        || resolution.service().isEmpty()) {
      throw new RequoteRequiredException("The biller service is no longer available");
    }
    ServiceIdentity resolved = resolution.service().get();
    if (!resolved.serviceId().equals(quote.serviceId())) {
      throw new RequoteRequiredException("The biller service is no longer available");
    }

    BigDecimal billAmount = money(quote.billAmount());
    boolean agentAssisted = "AGENT".equals(actorType);
    FeeQuote fresh =
        feeQuotes.quote(
            resolved.serviceId(), resolved.billerCode(), billAmount, agentAssisted, now);
    BigDecimal fee = money(fresh.fee());
    BigDecimal total = money(fresh.total());
    if (fee.compareTo(money(quote.feeAmount())) != 0
        || total.compareTo(money(quote.totalAmount())) != 0) {
      throw new RequoteRequiredException("The price changed; request a new quote");
    }
    UUID commissionAgentAccountId = null;
    BigDecimal commissionRate = null;
    BigDecimal commissionAmount = null;
    if (agentAssisted) {
      FeeQuote.CommissionEstimate commission =
          fresh
              .agentCommission()
              .orElseThrow(() -> new IllegalStateException("Agent commission estimate is missing"));
      commissionAgentAccountId = actorAccountId;
      commissionRate = commission.rate();
      commissionAmount = money(commission.amount());
    }

    AuditContext audit =
        new AuditContext(
            actorType, Optional.of(actorAccountId), Optional.of(ADMISSION_REASON), correlationId);
    Decision decision =
        fraud
            .check(
                customerId, new Bill(billAmount, resolved.minAmount(), resolved.maxAmount()), audit)
            .orElseThrow(() -> new IllegalStateException("Customer account not found"));
    UUID walletId =
        accounts
            .findById(customerId)
            .flatMap(AccountAccess::walletId)
            .orElseThrow(() -> new IllegalStateException("Customer wallet is missing"));

    UUID paymentId = UUID.randomUUID();
    String reference = "PL-" + paymentId.toString().replace("-", "").toUpperCase(Locale.ROOT);
    payments.insertInitiated(
        new NewPayment(
            paymentId,
            reference,
            customerId,
            actorAccountId,
            walletId,
            quote.serviceId(),
            quote.id(),
            resolution.normalizedInputs(),
            fresh.feeRuleId(),
            fresh.promotionRuleId().orElse(null),
            billAmount,
            fee,
            total,
            commissionAgentAccountId,
            commissionRate,
            commissionAmount,
            now));

    if (decision.outcome() != Outcome.ALLOWED) {
      return reject(claimId, paymentId, reference, actorAccountId, decision, now);
    }

    ReserveResult reservation = wallets.reserve(paymentId, walletId, total, audit);
    if (reservation.status() == ReserveResult.Status.HELD) {
      payments.markFundsHeld(paymentId, actorAccountId, now);
      PaymentAdmissionResponse response =
          new PaymentAdmissionResponse(
              reference,
              "FundsHeld",
              billAmount.toPlainString(),
              fee.toPlainString(),
              total.toPlainString());
      String body = json.writeValueAsString(response);
      idempotency.finish(
          claimId,
          new SavedResponse(202, body),
          Optional.of(new FinancialSubject(PAYMENT_SUBJECT, paymentId)));
      events.publishEvent(new PaymentAdmittedEvent(paymentId));
      return new AdmissionOutcome(202, body);
    }
    if (reservation.status() == ReserveResult.Status.INSUFFICIENT_FUNDS) {
      return recordedRejection(
          claimId,
          paymentId,
          reference,
          actorAccountId,
          422,
          "INSUFFICIENT_FUNDS",
          "INSUFFICIENT_FUNDS",
          "Insufficient wallet funds for this payment",
          now);
    }
    throw new IllegalStateException("Unexpected hold conflict for new payment " + paymentId);
  }

  private AdmissionOutcome reject(
      UUID claimId,
      UUID paymentId,
      String reference,
      UUID actorAccountId,
      Decision decision,
      Instant now) {
    Outcome outcome = decision.outcome();
    return switch (outcome) {
      case ACCOUNT_RESTRICTED ->
          recordedRejection(
              claimId,
              paymentId,
              reference,
              actorAccountId,
              403,
              "ACCOUNT_BLOCKED",
              outcome.name(),
              "Account is temporarily blocked",
              now);
      case VELOCITY_LIMIT_EXCEEDED ->
          recordedRejection(
              claimId,
              paymentId,
              reference,
              actorAccountId,
              403,
              "ACCOUNT_BLOCKED",
              outcome.name(),
              "Account is temporarily blocked",
              now);
      case BELOW_SINGLE_MINIMUM ->
          recordedRejection(
              claimId,
              paymentId,
              reference,
              actorAccountId,
              422,
              outcome.name(),
              outcome.name(),
              "Bill amount is below the minimum of "
                  + formatMoney(decision.violatedLimit().orElseThrow())
                  + " EGP",
              now);
      case ABOVE_SINGLE_MAXIMUM ->
          recordedRejection(
              claimId,
              paymentId,
              reference,
              actorAccountId,
              422,
              outcome.name(),
              outcome.name(),
              "Bill amount is above the maximum of "
                  + formatMoney(decision.violatedLimit().orElseThrow())
                  + " EGP",
              now);
      case DAILY_LIMIT_EXCEEDED ->
          recordedRejection(
              claimId,
              paymentId,
              reference,
              actorAccountId,
              422,
              outcome.name(),
              outcome.name(),
              "Daily limit of "
                  + formatMoney(decision.violatedLimit().orElseThrow())
                  + " EGP exceeded",
              now);
      case ALLOWED -> throw new IllegalStateException("Allowed decision cannot be rejected");
    };
  }

  private AdmissionOutcome recordedRejection(
      UUID claimId,
      UUID paymentId,
      String reference,
      UUID actorAccountId,
      int status,
      String code,
      String failureCode,
      String message,
      Instant now) {
    payments.markRejected(paymentId, actorAccountId, failureCode, message, now);
    String body = json.writeValueAsString(new RejectionBody(code, message, reference));
    idempotency.finish(
        claimId,
        new SavedResponse(status, body),
        Optional.of(new FinancialSubject(PAYMENT_SUBJECT, paymentId)));
    return new AdmissionOutcome(status, body);
  }

  private static String formatMoney(BigDecimal amount) {
    DecimalFormat format =
        new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
    return format.format(money(amount));
  }

  private static BigDecimal money(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_UP);
  }

  private static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 unavailable", exception);
    }
  }

  public record RejectionBody(String code, String message, String paymentReference) {}

  public record AdmissionOutcome(int status, String body) {}

  public static class InvalidAdmissionException extends RuntimeException {
    public InvalidAdmissionException(String message) {
      super(message);
    }
  }

  public static class QuoteNotFoundException extends RuntimeException {
    public QuoteNotFoundException() {
      super("Payment quote not found");
    }
  }

  public static class RequoteRequiredException extends RuntimeException {
    public RequoteRequiredException(String message) {
      super(message);
    }
  }
}
