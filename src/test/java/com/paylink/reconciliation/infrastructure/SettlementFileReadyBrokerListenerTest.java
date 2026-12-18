package com.paylink.reconciliation.infrastructure;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.paylink.biller.api.CatalogPort;
import com.paylink.reconciliation.domain.SettlementFileStatus;
import com.paylink.reconciliation.domain.SettlementStore;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import tools.jackson.databind.ObjectMapper;

/** Envelope validation for the Stage B reconciliation broker consumer. */
class SettlementFileReadyBrokerListenerTest {

  private static final UUID EVENT_ID = new UUID(0, 0x301);
  private static final UUID FILE_ID = new UUID(0, 0x201);
  private static final UUID BILLER_ID = new UUID(0, 0x11);
  private static final LocalDate SETTLEMENT_DATE = LocalDate.parse("2026-12-14");

  private SettlementStore store;
  private CatalogPort catalog;
  private SettlementFileReadyBrokerListener listener;

  @BeforeEach
  void setUp() {
    store = mock(SettlementStore.class);
    catalog = mock(CatalogPort.class);
    when(catalog.findBillerId("ELECTROCO")).thenReturn(Optional.of(BILLER_ID));
    when(store.findFileById(FILE_ID))
        .thenReturn(
            Optional.of(file(FILE_ID, BILLER_ID, SETTLEMENT_DATE, SettlementFileStatus.PROCESSED)));
    listener = new SettlementFileReadyBrokerListener(store, catalog, new ObjectMapper());
  }

  @Test
  void validEnvelopeVerifiesTheStoredProcessedFile() {
    assertThatCode(() -> listener.onMessage(validEnvelope())).doesNotThrowAnyException();

    verify(catalog).findBillerId("ELECTROCO");
    verify(store).findFileById(FILE_ID);
  }

  @Test
  void malformedJsonIsRejectedWithoutReadingTheStore() {
    assertThatThrownBy(() -> listener.onMessage("not-json"))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verifyNoInteractions(store, catalog);
  }

  @Test
  void wrongTypeOrSchemaVersionIsRejectedWithoutReadingTheStore() {
    assertThatThrownBy(
            () ->
                listener.onMessage(validEnvelope().replace("\"SettlementFileReady\"", "\"Other\"")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    assertThatThrownBy(
            () ->
                listener.onMessage(
                    validEnvelope().replace("\"schemaVersion\":1", "\"schemaVersion\":2")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verifyNoInteractions(store, catalog);
  }

  @Test
  void missingOrInvalidEnvelopeFieldsAreRejectedWithoutReadingTheStore() {
    assertThatThrownBy(
            () ->
                listener.onMessage(
                    validEnvelope().replace("\"eventId\":\"" + EVENT_ID + "\",", "")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    assertThatThrownBy(
            () ->
                listener.onMessage(
                    validEnvelope().replace("2026-12-09T01:00:00Z", "not-a-timestamp")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    assertThatThrownBy(
            () -> listener.onMessage(validEnvelope().replace("\"correlationId\":\"corr-1\",", "")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verifyNoInteractions(store, catalog);
  }

  @Test
  void invalidPayloadFieldsAreRejectedWithoutReadingTheStore() {
    assertThatThrownBy(
            () -> listener.onMessage(validEnvelope().replace(FILE_ID.toString(), "not-a-file-id")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    assertThatThrownBy(
            () -> listener.onMessage(validEnvelope().replace("2026-12-14", "not-a-date")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verifyNoInteractions(store, catalog);
  }

  @Test
  void unknownBillerIsRejectedBeforeReadingTheStore() {
    when(catalog.findBillerId("UNKNOWN")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> listener.onMessage(validEnvelope().replace("ELECTROCO", "UNKNOWN")))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    verifyNoInteractions(store);
  }

  @Test
  void missingOrMismatchedStoredFileIsRejected() {
    when(store.findFileById(FILE_ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> listener.onMessage(validEnvelope()))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);

    when(store.findFileById(FILE_ID))
        .thenReturn(
            Optional.of(file(FILE_ID, BILLER_ID, SETTLEMENT_DATE, SettlementFileStatus.REJECTED)));
    assertThatThrownBy(() -> listener.onMessage(validEnvelope()))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);

    when(store.findFileById(FILE_ID))
        .thenReturn(
            Optional.of(
                file(
                    FILE_ID,
                    BILLER_ID,
                    SETTLEMENT_DATE.plusDays(1),
                    SettlementFileStatus.PROCESSED)));
    assertThatThrownBy(() -> listener.onMessage(validEnvelope()))
        .isInstanceOf(AmqpRejectAndDontRequeueException.class);
  }

  private static SettlementStore.StoredFile file(
      UUID fileId, UUID billerId, LocalDate settlementDate, SettlementFileStatus status) {
    Instant now = Instant.parse("2026-12-15T01:00:00Z");
    return new SettlementStore.StoredFile(
        fileId,
        billerId,
        "ELECTROCO-" + settlementDate + ".csv",
        "content-hash",
        settlementDate,
        status,
        null,
        now,
        now);
  }

  private static String validEnvelope() {
    return """
        {"eventId":"%s","type":"SettlementFileReady","schemaVersion":1,\
        "occurredAt":"2026-12-09T01:00:00Z","correlationId":"corr-1",\
        "payload":{"fileId":"%s","billerCode":"ELECTROCO","settlementDate":"%s"}}\
        """
        .formatted(EVENT_ID, FILE_ID, SETTLEMENT_DATE);
  }
}
