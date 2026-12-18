package com.paylink.integration.domain;

import com.paylink.biller.api.CatalogPort;
import com.paylink.integration.domain.CallbackEventStore.NewEvent;
import com.paylink.integration.domain.CallbackEventStore.ProcessingStatus;
import com.paylink.integration.domain.CallbackEventStore.StoredEvent;
import com.paylink.payment.api.FailureReason;
import com.paylink.payment.api.FinalOutcome;
import com.paylink.payment.api.PaymentResultPort;
import com.paylink.payment.api.ResolutionResult;
import com.paylink.payment.api.ResolutionSource;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Transactional;

/** Validates and deduplicates TopUpNet callbacks before resolving the payment outcome. */
public class TopUpCallbackService {

  private static final int MAX_EVENT_ID = 160;
  private static final int MAX_REFERENCE = 80;
  private static final int MAX_PROVIDER_REFERENCE = 120;
  private static final int MAX_REASON_CODE = 80;
  private static final Pattern REASON_CODE = Pattern.compile("[A-Z0-9_]{1,80}");
  private static final String DEFAULT_DECLINED_REASON = "PROVIDER_DECLINED";
  private static final String DECLINED_MESSAGE = "TopUpNet reported the top-up as failed.";

  private final CatalogPort catalog;
  private final PaymentResultPort payments;
  private final CallbackEventStore events;
  private final String billerCode;
  private final Clock clock;

  public TopUpCallbackService(
      CatalogPort catalog,
      PaymentResultPort payments,
      CallbackEventStore events,
      String billerCode,
      Clock clock) {
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.payments = Objects.requireNonNull(payments, "payments");
    this.events = Objects.requireNonNull(events, "events");
    if (billerCode == null || billerCode.isBlank()) {
      throw new IllegalArgumentException("TopUpNet biller code is required");
    }
    this.billerCode = billerCode.strip();
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Transactional
  public Result handle(Command command) {
    Command valid = validate(command);
    UUID billerId =
        catalog
            .findBillerId(billerCode)
            .orElseThrow(() -> new IllegalStateException("Unknown TopUpNet biller " + billerCode));
    FinalOutcome outcome =
        valid.status().equals("SUCCESS") ? FinalOutcome.CONFIRMED : FinalOutcome.REFUSED;
    Optional<String> providerRef = Optional.ofNullable(valid.providerRef());
    Optional<String> reasonCode = Optional.ofNullable(valid.reasonCode());
    Optional<FailureReason> failure =
        outcome == FinalOutcome.REFUSED
            ? Optional.of(
                new FailureReason(reasonCode.orElse(DEFAULT_DECLINED_REASON), DECLINED_MESSAGE))
            : Optional.empty();
    Map<String, String> normalizedPayload = normalizedPayload(valid, providerRef, reasonCode);

    Instant now = clock.instant();
    Optional<StoredEvent> existing = events.lockAndFind(billerId, valid.eventId());
    if (existing.isPresent()) {
      return handleExisting(existing.get(), valid, outcome, providerRef, reasonCode, now);
    }

    ResolutionResult resolution =
        payments.resolve(
            billerCode,
            valid.reference(),
            outcome,
            ResolutionSource.CALLBACK,
            valid.eventId(),
            failure);
    ProcessingStatus storedStatus =
        switch (resolution) {
          case APPLIED, DUPLICATE -> ProcessingStatus.PROCESSED;
          case NOT_FOUND -> ProcessingStatus.UNKNOWN;
          case CONFLICT -> ProcessingStatus.CONFLICT;
        };
    events.insert(
        new NewEvent(
            UUID.randomUUID(),
            billerId,
            valid.eventId(),
            valid.reference(),
            outcome,
            storedStatus,
            normalizedPayload,
            0,
            now,
            now,
            now));
    return switch (resolution) {
      case APPLIED -> new Result(Disposition.PROCESSED, valid.eventId(), outcome);
      case DUPLICATE -> new Result(Disposition.DUPLICATE, valid.eventId(), outcome);
      case NOT_FOUND -> new Result(Disposition.UNKNOWN, valid.eventId(), outcome);
      case CONFLICT -> new Result(Disposition.CONFLICT, valid.eventId(), outcome);
    };
  }

  private Result handleExisting(
      StoredEvent existing,
      Command command,
      FinalOutcome outcome,
      Optional<String> providerRef,
      Optional<String> reasonCode,
      Instant now) {
    boolean samePayload =
        existing.paymentReference().equals(command.reference())
            && existing.result() == outcome
            && existing.providerRef().equals(providerRef)
            && existing.reasonCode().equals(reasonCode);
    if (!samePayload) {
      return new Result(Disposition.EVENT_CONFLICT, command.eventId(), existing.result());
    }
    events.recordDuplicate(existing.id(), now);
    return switch (existing.processingStatus()) {
      case PROCESSED -> new Result(Disposition.DUPLICATE, command.eventId(), existing.result());
      case UNKNOWN -> new Result(Disposition.UNKNOWN, command.eventId(), existing.result());
      case CONFLICT -> new Result(Disposition.CONFLICT, command.eventId(), existing.result());
    };
  }

  private static Map<String, String> normalizedPayload(
      Command command, Optional<String> providerRef, Optional<String> reasonCode) {
    Map<String, String> payload = new LinkedHashMap<>();
    payload.put("eventId", command.eventId());
    payload.put("reference", command.reference());
    payload.put("status", command.status());
    providerRef.ifPresent(value -> payload.put("providerRef", value));
    reasonCode.ifPresent(value -> payload.put("reasonCode", value));
    return payload;
  }

  private static Command validate(Command command) {
    if (command == null) {
      throw new IllegalArgumentException("Callback payload is required");
    }
    String eventId = requiredText(command.eventId(), "eventId", MAX_EVENT_ID);
    String reference = requiredText(command.reference(), "reference", MAX_REFERENCE);
    String status = requiredText(command.status(), "status", 16);
    if (!status.equals("SUCCESS") && !status.equals("FAILED")) {
      throw new IllegalArgumentException("status must be SUCCESS or FAILED");
    }
    String providerRef = optionalText(command.providerRef(), "providerRef", MAX_PROVIDER_REFERENCE);
    String reasonCode = optionalText(command.reasonCode(), "reasonCode", MAX_REASON_CODE);
    if (reasonCode != null && !REASON_CODE.matcher(reasonCode).matches()) {
      throw new IllegalArgumentException("reasonCode contains unsupported characters");
    }
    return new Command(eventId, reference, status, providerRef, reasonCode);
  }

  private static String requiredText(String value, String field, int maxLength) {
    String normalized = optionalText(value, field, maxLength);
    if (normalized == null) {
      throw new IllegalArgumentException(field + " is required");
    }
    return normalized;
  }

  private static String optionalText(String value, String field, int maxLength) {
    if (value == null) {
      return null;
    }
    String normalized = value.strip();
    if (normalized.isEmpty()) {
      return null;
    }
    if (normalized.length() > maxLength) {
      throw new IllegalArgumentException(field + " exceeds " + maxLength + " characters");
    }
    return normalized;
  }

  public record Command(
      String eventId, String reference, String status, String providerRef, String reasonCode) {}

  public enum Disposition {
    PROCESSED,
    DUPLICATE,
    UNKNOWN,
    CONFLICT,
    EVENT_CONFLICT
  }

  public record Result(Disposition disposition, String eventId, FinalOutcome result) {}
}
