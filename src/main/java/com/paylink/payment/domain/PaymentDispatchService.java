package com.paylink.payment.domain;

import com.paylink.biller.api.CatalogPort;
import com.paylink.biller.api.ServiceIdentity;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerPort;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import com.paylink.payment.domain.PaymentStore.AttemptResult;
import com.paylink.payment.domain.PaymentStore.DispatchClaim;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dispatches a FundsHeld payment to the biller after the hold commits. The claim transaction stores
 * SentToBiller, the deadline and a started attempt before the network call; the network call runs
 * outside any database transaction. Ambiguous submit results query the original payment reference
 * instead of submitting again.
 */
public class PaymentDispatchService {

  private static final Logger log = LoggerFactory.getLogger(PaymentDispatchService.class);

  private final CatalogPort catalog;
  private final BillerPort billers;
  private final PaymentStore payments;
  private final Duration deadline;
  private final Clock clock;

  public PaymentDispatchService(
      CatalogPort catalog,
      BillerPort billers,
      PaymentStore payments,
      Duration deadline,
      Clock clock) {
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.billers = Objects.requireNonNull(billers, "billers");
    this.payments = Objects.requireNonNull(payments, "payments");
    this.deadline = Objects.requireNonNull(deadline, "deadline");
    if (deadline.isZero() || deadline.isNegative()) {
      throw new IllegalArgumentException("Dispatch deadline must be positive");
    }
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /**
   * Attempts to claim and submit one payment. Returns true only when this call claimed the payment;
   * a payment already claimed by another caller is left untouched.
   */
  public boolean dispatch(UUID paymentId) {
    Objects.requireNonNull(paymentId, "paymentId");
    Instant now = clock.instant();
    Optional<DispatchClaim> claimed = payments.claimForDispatch(paymentId, now, now.plus(deadline));
    if (claimed.isEmpty()) {
      return false;
    }
    DispatchClaim claim = claimed.get();
    Optional<ServiceIdentity> service = catalog.findService(claim.serviceId());
    if (service.isEmpty()) {
      finish(claim, BillerResult.noFinalResult("SERVICE_NOT_FOUND", "Biller service unavailable"));
      return true;
    }

    ServiceIdentity identity = service.get();
    BillerResult result =
        submitSafely(
            new BillerSubmission(
                identity.billerCode(),
                identity.serviceCode(),
                claim.paymentId(),
                claim.reference(),
                claim.inputValues(),
                claim.billAmount()));
    finish(claim, result);
    if (result.outcome() == BillerOutcome.NO_FINAL_RESULT) {
      queryOriginalReference(claim, identity, result.billerReference().orElse(null));
    }
    return true;
  }

  /** Resumes payments left in FundsHeld before any dispatch claim, for example after a crash. */
  public int resumePending() {
    int dispatched = 0;
    for (UUID paymentId : payments.findFundsHeldPaymentIds()) {
      if (dispatch(paymentId)) {
        dispatched++;
      }
    }
    if (dispatched > 0) {
      log.info("Resumed dispatch for {} FundsHeld payment(s)", dispatched);
    }
    return dispatched;
  }

  private BillerResult submitSafely(BillerSubmission submission) {
    try {
      return billers.submit(submission);
    } catch (RuntimeException exception) {
      log.warn("Biller submit failed for payment {}", submission.paymentReference(), exception);
      return BillerResult.noFinalResult("PROVIDER_ERROR", "Biller call failed");
    }
  }

  private void queryOriginalReference(
      DispatchClaim claim, ServiceIdentity service, String billerReference) {
    Optional<UUID> attemptId = payments.startStatusQueryAttempt(claim.paymentId(), clock.instant());
    if (attemptId.isEmpty()) {
      return;
    }
    BillerResult result;
    try {
      result =
          billers.queryStatus(
              new BillerStatusQuery(
                  service.billerCode(),
                  claim.paymentId(),
                  claim.reference(),
                  Optional.ofNullable(billerReference)));
    } catch (RuntimeException exception) {
      log.warn("Biller status query failed for payment {}", claim.reference(), exception);
      result = BillerResult.noFinalResult("PROVIDER_ERROR", "Biller status query failed");
    }
    payments.finishAttempt(
        claim.paymentId(), attemptId.get(), attemptResult(result), clock.instant());
  }

  private void finish(DispatchClaim claim, BillerResult result) {
    payments.finishAttempt(
        claim.paymentId(), claim.attemptId(), attemptResult(result), clock.instant());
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
}
