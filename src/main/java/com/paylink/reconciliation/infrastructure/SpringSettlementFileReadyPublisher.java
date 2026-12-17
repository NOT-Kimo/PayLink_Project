package com.paylink.reconciliation.infrastructure;

import com.paylink.reconciliation.api.SettlementFileReadyEvent;
import com.paylink.reconciliation.domain.SettlementFileReadyPublisher;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Publishes SettlementFileReady.v1 in-app after the import transaction commits. */
final class SpringSettlementFileReadyPublisher implements SettlementFileReadyPublisher {

  private final ApplicationEventPublisher events;

  SpringSettlementFileReadyPublisher(ApplicationEventPublisher events) {
    this.events = Objects.requireNonNull(events, "events");
  }

  @Override
  public void publishAfterCommit(
      UUID fileId, String billerCode, LocalDate settlementDate, Instant occurredAt) {
    SettlementFileReadyEvent event =
        SettlementFileReadyEvent.create(fileId, billerCode, settlementDate, occurredAt);
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              events.publishEvent(event);
            }
          });
    } else {
      events.publishEvent(event);
    }
  }
}
