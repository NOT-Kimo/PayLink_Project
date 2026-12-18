# ADR 0005: Evolve Notifications and Reconciliation Through an Outbox and RabbitMQ

- **Status:** Accepted for Stage B evolution; implementation pending E4/E5
- **Date:** 2026-12-18
- **Decision source:** Event decision in
  [contracts.md](../phase-2/contracts.md) ("Event transport") and the Phase 2
  [brief](../brief.md) architecture requirement. Stage A is implemented on
  `main` at `5f2c032`; V12, the relay and broker consumers are not.

## Context

`PaymentOutcome.v1` and `SettlementFileReady.v1` are defined in
[contracts.md](../phase-2/contracts.md#events-and-fixtures). Each event keeps a
stable envelope: `eventId`, `type`, `schemaVersion: 1`, `occurredAt`,
`correlationId` and `payload`. Stage A delivers events in process after the
database transaction commits. Stage B must make delivery durable and move
Notifications and Reconciliation to broker consumers.

What exists on `main` at `5f2c032`:

- Notifications listens to `PaymentOutcomeEvent` with
  `@TransactionalEventListener(phase = AFTER_COMMIT, fallbackExecution = true)`
  in `PaymentOutcomeListener`; a notification failure is logged and cannot roll
  back the committed payment. Intake creates one SMS and one push row per
  event key and ignores duplicates.
- Reconciliation publishes `SettlementFileReady.v1` in app after commit in its
  acceptance tests, using `SettlementReportTest` fakes.
- Compose includes a `rabbitmq` service, `pom.xml` has
  `spring-boot-starter-amqp`, and `application.yml` has a lazy
  `spring.rabbitmq` connection block. No producer, exchange, queue,
  `@RabbitListener` or outbox row exists yet. The existing Z3 broker evidence
  records six healthy Compose services and a successful RabbitMQ ping; tests
  pass without a broker because the connection factory is lazy.

Stage A has a delivery gap: the listener runs in the same JVM after commit. If
the process stops after commit and before the listener finishes, the event can
be lost. A broker outage during an in-process call has no durable record to
retry from.

## Options considered

1. **Keep in-app after-commit events only.** This is the simplest path, needs
   no new table or broker, and already proves domain notification behaviour.
   It cannot guarantee delivery across a crash and does not satisfy the
   required event-driven evolution.
2. **Publish directly from the transaction or immediately after commit.**
   Publishing inside the transaction can send an event for work that later
   rolls back; publishing after commit can lose the event between commit and
   publish. Neither gives one atomic decision covering state and event.
3. **Transactional outbox with a relay and RabbitMQ consumers (chosen).**
   Insert the event row in the same database transaction as the payment
   outcome or validated settlement file. A relay claims ready rows, publishes
   them with broker confirmation, and marks them published only after
   confirmation. Consumers deduplicate by `eventId` and acknowledge only after
   their durable effects. A broker outage leaves rows pending and restart
   resumes them. The cost is a V12 infrastructure table, relay code,
   idempotent consumers and broker operations, which are explicit E5 work.

## Decision

Choose option 3, staged so Stage A stays usable until Stage B is proven.

Planned V12 table `outbox_events` (not created yet) will hold: ID, unique
logical event key, type/version, `occurredAt`, correlation, JSON payload,
attempt count, `nextAttemptAt` and `publishedAt`. The ER notes will be updated
with this infrastructure table when V12 is added.

Planned delivery path:

1. Payment Processing enqueues `PaymentOutcome.v1` in the payment/ledger
   transaction; Reconciliation enqueues `SettlementFileReady.v1` in the
   transaction storing its validated rows. A rolled-back transaction leaves no
   outbox row.
2. A relay claims ready rows safely, publishes to exchange `paylink.events`
   with routing keys `payment.outcome.v1` and `settlement.file-ready.v1`, and
   marks a row published only on confirmation. Failed attempts remain
   retryable; a restart resumes outstanding rows.
3. Consumers read through module ports, keep the event envelope stable, and
   deduplicate before acknowledging. The in-app path for those events is
   switched off only after broker delivery, restart and replay tests pass.

## Before and after traces

- **Before (Stage A today):** the payment or settlement transaction commits,
  then an in-process `AFTER_COMMIT` listener calls the notification notifier or
  reconciliation handler. The Phase 1 sequence diagrams
  ([pay-a-bill.puml](../design/application/sequence-diagrams/pay-a-bill.puml)
  and
  [refund-a-failed-payment.puml](../design/application/sequence-diagrams/refund-a-failed-payment.puml))
  show the synchronous Notification Service call; the actual Stage A code
  moves that call after commit. The observer note
  ([observer.md](../patterns/observer.md)) records the implemented retry and
  intake behaviour.
- **After (Stage B planned):** the same transaction also stores an outbox row;
  after commit, the relay sends it to RabbitMQ; independent consumers
  deduplicate and apply effects, then acknowledge. A consumer or broker restart
  retries from the outbox rather than losing the event.

## Consequences and limits

- **Positive:** event creation and business state commit atomically; a broker
  outage does not fail the payment transaction; consumers can be retried and
  deployed independently; the event envelope remains the public contract.
- **Negative:** duplicate delivery must be expected, so consumer deduplication
  is mandatory; the relay needs safe claiming and retry scheduling; an extra
  table and broker configuration add operational work.
- **Not yet proven:** rollback-leaves-no-event, broker-stop/restart recovery,
  redelivery-without-duplicate-effects, production `PaymentOutcome.v1`
  publishing and the consumer cutover. These are E5 acceptance tests
  (`OutboxDeliveryTest`) and remain open. Callback and reconciliation flags
  stay disabled by default until the production payment ports exist.
