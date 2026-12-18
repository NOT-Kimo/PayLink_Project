# ADR 0005: Evolve Notifications and Reconciliation Through an Outbox and RabbitMQ

- **Status:** Accepted and implemented; Stage B V12 outbox, relay and both broker consumers merged in PR #73 (`b77ea93`)
- **Date:** 2026-12-18 (implementation update)
- **Decision source:** Event decision in
  [contracts.md](../phase-2/contracts.md) ("Event transport") and the Phase 2
  [brief](../brief.md) architecture requirement. Stage A was implemented at
  `fb246f2` (merged as `d529857`, PR #67); Stage B V12, the relay and both
  broker consumers are merged via PR #73 as `b77ea93` (red `b5491df`, green
  `ee6b189`, docs `6054289`, sync merges `5269f18` and `56c629f`).

## Context

`PaymentOutcome.v1` and `SettlementFileReady.v1` are defined in
[contracts.md](../phase-2/contracts.md#events-and-fixtures). Each event keeps a
stable envelope: `eventId`, `type`, `schemaVersion: 1`, `occurredAt`,
`correlationId` and `payload`. Stage A delivers events in process after the
database transaction commits. Stage B must make delivery durable and move
Notifications and Reconciliation to broker consumers.

What existed on `main` at `5f2c032` (Stage A baseline):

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

V12 table `outbox_events` holds: `id` (UUID primary key and stable event ID
across retries), unique logical `event_key`, `type`, `schema_version`,
`routing_key`, `occurred_at`, `correlation_id`, JSONB `payload`,
`attempt_count`, `next_attempt_at`, `published_at` and `created_at`. A partial
index on pending rows (`next_attempt_at, occurred_at, id`) supports relay
claiming. The ER notes record this infrastructure table outside the 24 business
tables.

Implemented delivery path:

1. `OutboxPort.append(OutboxEvent)` writes through `JdbcOutboxAdapter` in the
   caller's active database transaction. Payment Processing enqueues
   `PaymentOutcome.v1` (logical key `payment.outcome.v1:<paymentReference>`) in
   the resolution transaction; Reconciliation enqueues `SettlementFileReady.v1`
   (`settlement.file-ready.v1:<fileId>`) in the file-import transaction. A
   rolled-back transaction leaves no outbox row, and one logical event keeps
   the same row ID across retries.
2. `OutboxRelay` claims ready rows with `FOR UPDATE SKIP LOCKED`, increments
   `attempt_count` and sets a lease in `next_attempt_at`.
   `RabbitOutboxPublisher` publishes the contract envelope to exchange
   `paylink.events` with routing keys `payment.outcome.v1` and
   `settlement.file-ready.v1`, waiting for correlated publisher confirms.
   `OutboxRelay` marks a row published only after confirmation; a failed
   publish schedules `next_attempt_at = now + retry-delay`. The scheduled
   `OutboxRelayJob` is gated by `paylink.events.relay.enabled`; Compose enables
   it and ordinary tests leave it off.
3. Consumers read through module ports and keep the event envelope stable.
   `NotificationBrokerConfiguration` declares `paylink.notifications` plus its
   DLQ and `PaymentOutcomeBrokerListener` delegates to the same notifier, whose
   `(event_key, recipient, channel)` identity deduplicates replays; the Stage A
   listeners are conditional and disabled when
   `paylink.notifications.broker-enabled=true`.
   `ReconciliationBrokerConfiguration` declares `paylink.reconciliation` plus
   its DLQ bound to `settlement.file-ready.v1`; `SettlementFileReadyBrokerListener`
   validates the envelope and stored processed file and rejects poison messages
   to the DLQ without adding report rows. Compose sets both consumer flags and
   the relay flag to `true`; the safe default outside Compose and tests is
   `false`.

## Before and after traces

- **Before (Stage A baseline):** the payment or settlement transaction commits,
  then an in-process `AFTER_COMMIT` listener calls the notification notifier or
  reconciliation handler. The Phase 1 sequence diagrams
  ([pay-a-bill.puml](../design/application/sequence-diagrams/pay-a-bill.puml)
  and
  [refund-a-failed-payment.puml](../design/application/sequence-diagrams/refund-a-failed-payment.puml))
  show the synchronous Notification Service call; the actual Stage A code
  moves that call after commit. The observer note
  ([observer.md](../patterns/observer.md)) records the implemented retry and
  intake behaviour.
- **After (Stage B merged in PR #73, `b77ea93`):** the same transaction also stores an outbox row; after commit, the relay sends it to
  RabbitMQ with confirms; independent consumers deduplicate and apply effects,
  then acknowledge. A broker stop leaves the payment completed and the row
  pending (`published_at` null, `attempt_count >= 1`); restarting the broker
  publishes the same event ID and the notification consumer creates exactly one
  SMS row. A consumer or broker restart retries from the outbox rather than
  losing the event.

## Consequences and limits

- **Positive:** event creation and business state commit atomically; a broker
  outage does not fail the payment transaction; consumers can be retried and
  deployed independently; the event envelope remains the public contract.
- **Negative:** duplicate delivery must be expected, so consumer deduplication
  is mandatory; the relay needs safe claiming and retry scheduling; an extra
  table and broker configuration add operational work.
- **Proven (merged in PR #73, `b77ea93`; hosted PR CI passed):**
  `OutboxDeliveryTest` covers the V12 columns/unique key,
  rollback-leaves-no-row, broker stop/restart recovery, notification replay
  deduplication, and settlement replay without duplicate report rows.
  `SettlementFileReadyBrokerListenerTest` (7 cases) and
  `ReconciliationBrokerConfigurationTest` (2 cases) cover the reconciliation
  consumer validation and topology. Full local `verify -B` passed 412/412
  tests on the merged tree `5269f18` and 412/412 after the PR #72 docs sync
  (7m01s and 7m49s; Spotless 326 files clean; JaCoCo domain LINE 1,939 / 2,094
  = 92.60%). A disposable Compose stack with the new flags enabled came up
  healthy with one consumer on each queue, both `paylink.events` bindings, and
  one live payment whose outbox row was published and whose SMS row reached
  `SENT`. Results, commands and the trace are in
  [evidence.md](../phase-2/evidence.md#e5--transactional-outbox-relay-and-broker-cutover).
- **Remaining limits:** non-Compose tests keep the
  broker flags off by default and exercise Stage A fallback; the relay relies on
  the PostgreSQL outbox for durability (the RabbitMQ container has no named
  data volume). Real push delivery now uses the V14 `accounts.push_token`
  contract and `PUT /api/v1/me/push-token`; delivery itself remains the mock
  transport. Hosted deployment/rollback executed on `main` `61dc73b`
  (run 50313104454, Z5 evidence) and the V12 `main` push run 50337132652
  (`b77ea93`) passed build and deploy with probe payment
  `PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1` `Completed`; hosted broker
  load/capacity remains unmeasured.
