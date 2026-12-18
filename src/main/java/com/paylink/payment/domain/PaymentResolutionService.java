package com.paylink.payment.domain;

import com.paylink.biller.api.CatalogPort;
import com.paylink.biller.api.ServiceIdentity;
import com.paylink.events.api.OutboxEvent;
import com.paylink.events.api.OutboxPort;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentOutcome;
import com.paylink.payment.api.PaymentOutcomeEvent;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import com.paylink.payment.domain.PaymentStore.ResolutionPayment;
import com.paylink.wallet.api.AgentCommission;
import com.paylink.wallet.api.AuditContext;
import com.paylink.wallet.api.CaptureResult;
import com.paylink.wallet.api.ReleaseResult;
import com.paylink.wallet.api.WalletPort;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Applies one final biller result through a serialized payment transaction. The payment row is
 * locked before checking replay/conflict state; confirmation captures the hold (and optional
 * commission) before Completed commits, while refusal records Failed, releases the hold and records
 * Refunded in the same transaction.
 */
public class PaymentResolutionService implements PaymentResultPort {

  private static final String SYSTEM = "SYSTEM";
  private static final String DEFAULT_REFUSAL_CODE = "BILLER_REFUSED";
  private static final String DEFAULT_REFUSAL_MESSAGE = "Biller refused the payment";

  private final PaymentStore payments;
  private final WalletPort wallets;
  private final CatalogPort catalog;
  private final ApplicationEventPublisher events;
  private final OutboxPort outbox;
  private final ObjectMapper json;
  private final TransactionTemplate transactions;
  private final Clock clock;

  public PaymentResolutionService(
      PaymentStore payments,
      WalletPort wallets,
      CatalogPort catalog,
      ApplicationEventPublisher events,
      OutboxPort outbox,
      ObjectMapper json,
      PlatformTransactionManager transactionManager,
      Clock clock) {
    this.payments = Objects.requireNonNull(payments, "payments");
    this.wallets = Objects.requireNonNull(wallets, "wallets");
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.events = Objects.requireNonNull(events, "events");
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.json = Objects.requireNonNull(json, "json");
    this.transactions =
        new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Override
  public ResolutionResult resolve(
      String billerCode,
      String paymentReference,
      FinalOutcome outcome,
      ResolutionSource source,
      String sourceKey,
      Optional<FailureReason> failure) {
    String biller = requiredText(billerCode, "billerCode");
    String reference = requiredText(paymentReference, "paymentReference");
    FinalOutcome validOutcome = Objects.requireNonNull(outcome, "outcome");
    ResolutionSource validSource = Objects.requireNonNull(source, "source");
    String key = requiredText(sourceKey, "sourceKey");
    Optional<FailureReason> validFailure = Objects.requireNonNull(failure, "failure");
    ResolutionResult result =
        transactions.execute(
            status ->
                resolveLocked(
                    biller, reference, validOutcome, validSource, key, validFailure, status));
    return Objects.requireNonNull(result, "resolution result");
  }

  private ResolutionResult resolveLocked(
      String billerCode,
      String reference,
      FinalOutcome outcome,
      ResolutionSource source,
      String sourceKey,
      Optional<FailureReason> failure,
      TransactionStatus status) {
    Optional<ResolutionPayment> found = payments.lockByReference(reference);
    if (found.isEmpty()) {
      return ResolutionResult.NOT_FOUND;
    }
    ResolutionPayment payment = found.get();
    Optional<ServiceIdentity> service = catalog.findService(payment.serviceId());
    if (service.isEmpty() || !service.get().billerCode().equalsIgnoreCase(billerCode)) {
      return ResolutionResult.NOT_FOUND;
    }

    Optional<String> prior = payments.findResolutionOutcome(payment.id(), source.name(), sourceKey);
    if (prior.isPresent()) {
      return prior.get().equals(outcome.name())
          ? ResolutionResult.DUPLICATE
          : ResolutionResult.CONFLICT;
    }

    switch (payment.status()) {
      case COMPLETED -> {
        return outcome == FinalOutcome.CONFIRMED
            ? ResolutionResult.DUPLICATE
            : ResolutionResult.CONFLICT;
      }
      case FAILED, REFUNDED -> {
        return outcome == FinalOutcome.REFUSED
            ? ResolutionResult.DUPLICATE
            : ResolutionResult.CONFLICT;
      }
      case INITIATED, FUNDS_HELD, REJECTED -> {
        return ResolutionResult.CONFLICT;
      }
      case SENT_TO_BILLER, UNKNOWN -> {
        // Resolvable states below.
      }
    }

    return outcome == FinalOutcome.CONFIRMED
        ? confirm(payment, service.get(), source, sourceKey, status)
        : refuse(payment, service.get(), source, sourceKey, failure, status);
  }

  private ResolutionResult confirm(
      ResolutionPayment payment,
      ServiceIdentity service,
      ResolutionSource source,
      String sourceKey,
      TransactionStatus status) {
    Instant now = clock.instant();
    Optional<AgentCommission> commission =
        payment.commissionAgentAccountId() != null
                && payment.commissionAmount() != null
                && payment.commissionAmount().signum() > 0
            ? Optional.of(
                new AgentCommission(payment.commissionAgentAccountId(), payment.commissionAmount()))
            : Optional.empty();
    AuditContext audit =
        new AuditContext(
            SYSTEM,
            Optional.empty(),
            Optional.of("Payment confirmed via " + source.name()),
            Optional.empty());
    CaptureResult capture =
        wallets.capture(
            payment.id(),
            service.billerId(),
            payment.billAmount(),
            payment.feeAmount(),
            commission,
            audit);
    if (capture.status() != CaptureResult.Status.CAPTURED) {
      status.setRollbackOnly();
      return ResolutionResult.CONFLICT;
    }
    payments.completePayment(payment.id(), now);
    if (commission.isPresent()) {
      UUID commissionJournalId =
          capture
              .commissionJournalId()
              .orElseThrow(
                  () ->
                      new IllegalStateException(
                          "Commission journal missing for payment " + payment.id()));
      payments.recordCommissionPosted(payment.id(), commissionJournalId, now);
    }
    payments.recordResolution(
        payment.id(), source.name(), sourceKey, FinalOutcome.CONFIRMED.name(), null, null, now);
    publishOutcome(payment, service, PaymentOutcome.COMPLETED, null, null, now);
    return ResolutionResult.APPLIED;
  }

  private ResolutionResult refuse(
      ResolutionPayment payment,
      ServiceIdentity service,
      ResolutionSource source,
      String sourceKey,
      Optional<FailureReason> failure,
      TransactionStatus status) {
    String code =
        failure
            .map(FailureReason::code)
            .map(String::strip)
            .filter(value -> !value.isEmpty())
            .orElse(DEFAULT_REFUSAL_CODE);
    String message =
        failure
            .map(FailureReason::message)
            .map(String::strip)
            .filter(value -> !value.isEmpty())
            .orElse(DEFAULT_REFUSAL_MESSAGE);
    Instant now = clock.instant();
    AuditContext audit =
        new AuditContext(SYSTEM, Optional.empty(), Optional.of(message), Optional.empty());
    payments.markFailed(payment.id(), code, message, now);
    ReleaseResult release = wallets.release(payment.id(), audit);
    if (release.status() != ReleaseResult.Status.RELEASED) {
      status.setRollbackOnly();
      return ResolutionResult.CONFLICT;
    }
    payments.markRefunded(payment.id(), message, now);
    payments.recordResolution(
        payment.id(), source.name(), sourceKey, FinalOutcome.REFUSED.name(), code, message, now);
    publishOutcome(payment, service, PaymentOutcome.FAILED, code, message, now);
    return ResolutionResult.APPLIED;
  }

  private void publishOutcome(
      ResolutionPayment payment,
      ServiceIdentity service,
      PaymentOutcome outcome,
      String reasonCode,
      String message,
      Instant occurredAt) {
    PaymentOutcomeEvent event =
        outcomeEvent(payment, service, outcome, reasonCode, message, occurredAt);
    outbox.append(outboxEvent(event));
    events.publishEvent(event);
  }

  private OutboxEvent outboxEvent(PaymentOutcomeEvent event) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("paymentReference", event.paymentReference());
    payload.put("recipientAccountId", event.recipientAccountId().toString());
    payload.put("billerCode", event.billerCode());
    payload.put("billAmount", event.billAmount().setScale(2, RoundingMode.HALF_UP).toPlainString());
    payload.put("outcome", event.outcome().name());
    if (event.reasonCode() != null) {
      payload.put("reasonCode", event.reasonCode());
    }
    if (event.message() != null) {
      payload.put("message", event.message());
    }
    return new OutboxEvent(
        UUID.fromString(event.eventId()),
        "payment.outcome.v1:" + event.paymentReference(),
        "PaymentOutcome",
        1,
        "payment.outcome.v1",
        event.occurredAt(),
        event.correlationId(),
        json.writeValueAsString(payload));
  }

  private PaymentOutcomeEvent outcomeEvent(
      ResolutionPayment payment,
      ServiceIdentity service,
      PaymentOutcome outcome,
      String reasonCode,
      String message,
      Instant occurredAt) {
    return new PaymentOutcomeEvent(
        UUID.randomUUID().toString(),
        occurredAt,
        payment.reference(),
        payment.reference(),
        payment.customerAccountId(),
        service.billerCode(),
        payment.billAmount(),
        outcome,
        reasonCode,
        message);
  }

  private static String requiredText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " is required");
    }
    return value.strip();
  }
}
