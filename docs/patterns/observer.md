# Observer — payment outcome notifications

## Problem

A completed or failed payment must produce customer receipts without making the
financial transaction depend on an SMS or push provider. A provider outage must
change only the notification state, never the payment or wallet result.

## Before code

The intake tests at
[`391f9fd`](https://github.com/NOT-Kimo/PayLink_Project/commit/391f9fd) describe
the required SMS and push rows for one `PaymentOutcome.v1` event. The retry tests
at [`7c2e364`](https://github.com/NOT-Kimo/PayLink_Project/commit/7c2e364) add
the four-attempt terminal path. Both were written while storage and the real
publisher were unavailable.

## AI prompt and actual answer

The prompt asked for retry and intake behaviour using an injected clock and mock
transports. The first implementation rendered the messages, created one SMS and
one push row, and used a stable event key. It also added a delivery engine that
scheduled retries and stopped at `SENT` or `UNDELIVERED`.

## Critique and correction

The first key embedded the recipient and channel in the event key,
`payment.outcome.v1:<eventId>:<accountId>:<channel>`. That did not match the
planned V10 unique key and would have made persistence awkward. The correction
separated the event key, recipient account and channel, added the template code
and payment reference, and changed the store to the composite identity. Red
commit `871aa97` captured the new key; green commit `f34cf75` aligned the domain
and store.

The first delivery engine rebuilt a `Notification` field by field when the state
changed. That risked dropping the recipient, template or payment reference. The
correction added `withDeliveryState`, so every retry and terminal transition
preserves the identity.

V10 persistence was initially gated behind a temporary
`paylink.notifications.persistence-enabled` switch while it lived outside
Flyway's default scan. Once V9 landed, the switch was removed and V10 moved
into the default migration path, so the store, scheduler, and after-commit
listener now register at normal startup (see the
[Z2 activation evidence](../phase-2/evidence.md#z2---v10-activation-in-the-default-flyway-path)).

## Stage A to Stage B cutover

PR #67 (`d529857`) wired the production in-process `PaymentOutcome.v1`
publisher after commit (Stage A). PR #73 (`b77ea93`) added the V12
transactional outbox, confirm/retry relay and RabbitMQ consumers:
`PaymentResolutionService` and settlement intake write `outbox_events` in the
same transaction, `OutboxRelay` publishes with confirms, and the notification
and reconciliation consumers deduplicate before effects. Compose enables the
relay and both consumers by default (`PAYLINK_EVENTS_RELAY_ENABLED`,
`PAYLINK_NOTIFICATIONS_BROKER_ENABLED`,
`PAYLINK_RECONCILIATION_BROKER_ENABLED=true`); non-Compose tests keep Stage A
defaults.

Live check on the deployed `paylink-local` stack at `b77ea93` (run 50337132652):
probe payment `PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1` produced one published
outbox row (`attempt_count=1`), SMS `payment.outcome.v1.COMPLETED.SMS` reached
`SENT`, and both `paylink.notifications` and `paylink.reconciliation` queues
had one consumer with their `paylink.events` bindings present. Real push
destinations are now wired too: V14 adds `accounts.push_token`, customers
register it through `PUT /api/v1/me/push-token`, and
`AccountAccessNotificationContacts` maps the stored token into
`NotificationContact` so a Completed/Failed outcome creates a `PUSH` row
alongside SMS when the token exists; a missing token still creates the SMS.

## Final code and tests

- [PaymentOutcomeNotifier](../../src/main/java/com/paylink/notification/domain/PaymentOutcomeNotifier.java)
- [Notification](../../src/main/java/com/paylink/notification/domain/Notification.java)
- [NotificationDelivery](../../src/main/java/com/paylink/notification/domain/NotificationDelivery.java)
- [JpaNotificationStore](../../src/main/java/com/paylink/notification/infrastructure/JpaNotificationStore.java)
- [NotificationReadPort](../../src/main/java/com/paylink/notification/api/NotificationReadPort.java)
- [OutboxPort](../../src/main/java/com/paylink/events/api/OutboxPort.java)
- [JdbcOutboxAdapter](../../src/main/java/com/paylink/events/infrastructure/JdbcOutboxAdapter.java)
- [OutboxRelay](../../src/main/java/com/paylink/events/infrastructure/OutboxRelay.java)
- [PaymentOutcomeBrokerListener](../../src/main/java/com/paylink/notification/infrastructure/PaymentOutcomeBrokerListener.java)
- [SettlementFileReadyBrokerListener](../../src/main/java/com/paylink/reconciliation/infrastructure/SettlementFileReadyBrokerListener.java)
- [PaymentOutcomeNotifierTest](../../src/test/java/com/paylink/notification/PaymentOutcomeNotifierTest.java)
- [NotificationDeliveryTest](../../src/test/java/com/paylink/notification/NotificationDeliveryTest.java)
- [NotificationStoreIntegrationTest](../../src/test/java/com/paylink/notification/infrastructure/NotificationStoreIntegrationTest.java)
- [OutboxDeliveryTest](../../src/test/java/com/paylink/outbox/OutboxDeliveryTest.java)
- [SettlementFileReadyBrokerListenerTest](../../src/test/java/com/paylink/reconciliation/infrastructure/SettlementFileReadyBrokerListenerTest.java)
- [Z2 evidence](../phase-2/evidence.md#z2---notification-delivery-fr-22-fr-23-hc5-domain-behaviour)
- [E5 outbox and broker cutover evidence](../phase-2/evidence.md#e5--transactional-outbox-relay-and-broker-cutover)

The tree at `6eb4af4` passed `.\mvnw.cmd clean verify -B` with **96 tests**, no
failures, errors or skips. All fixtures are synthetic. The full HC5 payment and
ledger proof is covered by `Hc5SmsOutageAcceptanceTest` (PR #67, merged
`d529857`), and the Stage B V12 outbox/relay plus notification broker consumer
are merged in PR #73 (`b77ea93`): Compose enables the relay and consumers by
default, while non-Compose tests keep Stage A after-commit intake as the
fallback. See [ADR 0005](../adr/0005-broker-evolution.md) and the
[hard-case table](../phase-2/evidence-index.md#hard-cases-brief-section-27).
