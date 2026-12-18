package com.paylink.payment.domain;

import com.paylink.biller.api.CatalogPort;
import com.paylink.biller.api.ServiceIdentity;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import com.paylink.payment.domain.PaymentStore.AttemptResult;
import com.paylink.payment.domain.PaymentStore.UnknownQueryClaim;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Moves overdue SentToBiller payments to Unknown (keeping the hold) and performs the configured
 * status-only retry queries while a payment remains Unknown. Final query outcomes are applied
 * through {@link PaymentResultPort}; after the configured retries are exhausted the payment stays
 * Unknown and the hold remains for callback or settlement.
 */
public class PaymentUnknownRetryService {

  private static final Logger log = LoggerFactory.getLogger(PaymentUnknownRetryService.class);
  private static final String DEFAULT_REFUSAL_CODE = "PROVIDER_DECLINED";
  private static final String DEFAULT_REFUSAL_MESSAGE = "Biller refused the payment";

  private final PaymentStore payments;
  private final CatalogPort catalog;
  private final BillerPort billers;
  private final PaymentResultPort results;
  private final List<Duration> retryOffsets;
  private final Clock clock;

  public PaymentUnknownRetryService(
      PaymentStore payments,
      CatalogPort catalog,
      BillerPort billers,
      PaymentResultPort results,
      List<Duration> retryOffsets,
      Clock clock) {
    this.payments = Objects.requireNonNull(payments, "payments");
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.billers = Objects.requireNonNull(billers, "billers");
    this.results = Objects.requireNonNull(results, "results");
    this.retryOffsets = validateOffsets(retryOffsets);
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public int runOnce() {
    Instant now = clock.instant();
    int processed = 0;
    for (UUID paymentId : payments.findSentToBillerDue(now)) {
      if (payments.timeoutSentToBiller(paymentId, now, now.plus(retryOffsets.getFirst()))) {
        processed++;
      }
    }
    for (UUID paymentId : payments.findUnknownQueryDue(now, retryOffsets.size())) {
      if (queryUnknown(paymentId)) {
        processed++;
      }
    }
    return processed;
  }

  private boolean queryUnknown(UUID paymentId) {
    Optional<UnknownQueryClaim> claimed =
        payments.claimUnknownQuery(paymentId, clock.instant(), retryOffsets.size());
    if (claimed.isEmpty()) {
      return false;
    }
    UnknownQueryClaim claim = claimed.get();
    Optional<ServiceIdentity> service = catalog.findService(claim.serviceId());
    BillerResult result =
        service.isEmpty()
            ? BillerResult.noFinalResult("SERVICE_NOT_FOUND", "Biller service unavailable")
            : querySafely(claim, service.get());
    payments.finishAttempt(
        claim.paymentId(), claim.attemptId(), attemptResult(result), clock.instant());
    if (service.isPresent()
        && (result.outcome() == BillerOutcome.CONFIRMED
            || result.outcome() == BillerOutcome.REFUSED)) {
      resolveFinal(claim, service.get(), result);
      return true;
    }
    Instant nextQueryAt =
        claim.retryNumber() < retryOffsets.size()
            ? claim.unknownAt().plus(retryOffsets.get(claim.retryNumber()))
            : null;
    payments.scheduleUnknownQuery(
        claim.paymentId(), claim.retryNumber(), nextQueryAt, clock.instant());
    return true;
  }

  private BillerResult querySafely(UnknownQueryClaim claim, ServiceIdentity service) {
    try {
      return billers.queryStatus(
          new BillerStatusQuery(
              service.billerCode(),
              claim.paymentId(),
              claim.reference(),
              Optional.ofNullable(claim.billerReference())));
    } catch (RuntimeException exception) {
      log.warn("Biller status query failed for payment {}", claim.reference(), exception);
      return BillerResult.noFinalResult("PROVIDER_ERROR", "Biller status query failed");
    }
  }

  private void resolveFinal(UnknownQueryClaim claim, ServiceIdentity service, BillerResult result) {
    FinalOutcome outcome =
        result.outcome() == BillerOutcome.CONFIRMED ? FinalOutcome.CONFIRMED : FinalOutcome.REFUSED;
    Optional<FailureReason> failure =
        outcome == FinalOutcome.REFUSED
            ? Optional.of(
                new FailureReason(
                    result
                        .reasonCode()
                        .map(String::strip)
                        .filter(value -> !value.isEmpty())
                        .orElse(DEFAULT_REFUSAL_CODE),
                    result
                        .message()
                        .map(String::strip)
                        .filter(value -> !value.isEmpty())
                        .orElse(DEFAULT_REFUSAL_MESSAGE)))
            : Optional.empty();
    String sourceKey = "status-query:" + claim.paymentId() + ":" + claim.retryNumber();
    ResolutionResult resolution =
        results.resolve(
            service.billerCode(),
            claim.reference(),
            outcome,
            ResolutionSource.STATUS_QUERY,
            sourceKey,
            failure);
    if (resolution == ResolutionResult.CONFLICT) {
      log.warn(
          "Status-query result conflicted for payment {} attempt {}",
          claim.reference(),
          claim.attemptNumber());
    }
  }

  private static AttemptResult attemptResult(BillerResult result) {
    String outcome = result.outcome().name();
    String billerReference = result.billerReference().orElse(null);
    String reasonCode = result.reasonCode().orElse(null);
    String message = result.message().orElse(null);
    boolean noFinalResult = result.outcome() == BillerOutcome.NO_FINAL_RESULT;
    String responseCode = noFinalResult ? null : reasonCode;
    String errorCode = noFinalResult ? result.reasonCode().orElse("PROVIDER_ERROR") : null;
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("outcome", outcome);
    if (billerReference != null) {
      response.put("billerReference", billerReference);
    }
    if (reasonCode != null) {
      response.put("reasonCode", reasonCode);
    }
    if (message != null) {
      response.put("message", message);
    }
    return new AttemptResult(outcome, billerReference, responseCode, errorCode, response);
  }

  private static List<Duration> validateOffsets(List<Duration> offsets) {
    if (offsets == null || offsets.isEmpty()) {
      throw new IllegalArgumentException("At least one unknown retry offset is required");
    }
    java.util.ArrayList<Duration> copy = new java.util.ArrayList<>(offsets.size());
    Duration previous = Duration.ZERO;
    for (Duration offset : offsets) {
      if (offset == null || offset.isZero() || offset.isNegative()) {
        throw new IllegalArgumentException("Unknown retry offsets must be positive");
      }
      if (offset.compareTo(previous) <= 0) {
        throw new IllegalArgumentException("Unknown retry offsets must be strictly ascending");
      }
      copy.add(offset);
      previous = offset;
    }
    return List.copyOf(copy);
  }
}
