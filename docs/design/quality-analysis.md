# Quality Analysis — Architecture Choice

**Scope:** one-page assessment of performance, availability and modifiability
for the modular monolith with public ports and selective event evolution
([ADR 0002](../adr/0002-architecture-style.md),
[ADR 0003](../adr/0003-module-communication.md),
[ADR 0005](../adr/0005-broker-evolution.md)). **Date:** 2026-12-18.
**Baseline:** `origin/main` at `e650609` (PR #74 docs cleanup `5ff5368`);
application code and tested head `b77ea93` (PR #73 merge of E5 V12 outbox,
relay and Stage B broker consumers; red `b5491df`, green `ee6b189`, docs
`6054289`), after PR #72 Z5 real deployment evidence (`39ead82`) and PR #71
agent-assisted payment (`61dc73b`).

## Performance

**No hosted request-latency or throughput benchmark has been run, so no
capacity claim is made.** The only load measurement is the local Z6 workload
run, which is recorded as a local-machine result only:

- **Z6 local run** (app `b52732d`, 1,500 funded customers prepared through
  `PrepareWallets`, disposable Compose project `paylink-load-test`, before
  V12): `scripts/workload.py` scheduled 6,000 ElectroCo payments at 100/s for
  60s and admitted **6,000 with 0 errors in 60.7s**. Per-second accepted
  buckets averaged 100.0/s but ranged 23–135, with 19 of 60 buckets below 95,
  so the strict every-second target is **not** met. Inquiry+pay latency at
  concurrency 100 was p50 939.2ms, p95 1,677.6ms, max 3,260.8ms; all 6,000
  payments eventually reached `Completed` after a 213.2s outcome phase
  through the `Unknown` → +1m retry path.
- PR #33 merged tree `7874c85`: full `verify -B` ran 332 tests in 4m44s
  locally and hosted CI `build` passed in 3m42s (run `50190877296`). These
  include Testcontainers startup, tests, packaging and Compose smoke, so they
  are build facts, not payment latency.
- The architecture keeps admission and money posting in one PostgreSQL
  transaction and avoids network calls inside money locks; the biller deadline
  is configured as `10s` in `application.yml`. The E5 relay adds a periodic
  `FOR UPDATE SKIP LOCKED` claim plus a RabbitMQ publish with correlated
  confirms. Neither fact is a measured latency figure, and relay throughput
  under backlog was not benchmarked.

**Remaining measurement:** sustained funded load on hosted hardware, and
latency/throughput with the V12 relay enabled (including broker-outage
backlog). Do not quote the local Z6 numbers as a capacity claim.

## Availability

- **Biller outage:** `BillerContractTest` (6 cases) exercises the normalized
  ElectroCo, AquaCo and TopUpNet adapters against a local HTTP stub, including
  refusal mapping and timeouts. Bill inquiry uses the real normalized
  `BillerPort` adapters by default (PR #64): a provider failure or missing
  amount returns `503 BILLER_UNAVAILABLE` without saving; the fixed fixture is
  explicit test opt-in. Admission rejects fraud/insufficient-funds cases before
  any biller call. Payment dispatch (PR #53) claims `SentToBiller` with a
  configured deadline and a started `SUBMIT` attempt before calling the biller
  outside the transaction; an ambiguous submit (`NO_FINAL_RESULT` or thrown
  exception) makes one status query with the original payment reference and
  never a second submit, and `resumePending()` recovers a crash before claim.
  The production resolver (PR #54) captures a confirmed hold (with optional
  agent commission) before `Completed` commits and records `Failed` → hold
  release → `Refunded` on refusal. The timeout worker (PR #55) marks
  `SentToBiller` → `Unknown` at the deadline (hold kept) and schedules
  +1/+5/+15 minute status-only queries. On `d529857`/`7a7e24c` the acceptance
  tests prove HC2 (literal 12s ElectroCo delay), HC3 (refusal to SMS) and HC7
  (settlement mismatch), and HC8 proves that a new biller needs only an adapter
  and configuration; see the
  [hard-case table](../phase-2/evidence-index.md#hard-cases-brief-section-27).
- **Broker outage:** the Compose stack has a healthy RabbitMQ service
  (healthcheck, management endpoint, `rabbitmq-diagnostics -q ping`
  succeeded), and tests pass with no broker reachable because the connection
  factory is lazy. V12 `outbox_events`, the relay and both broker consumers
  are merged in PR #73 (`b77ea93`); Compose enables them by default.
  `OutboxDeliveryTest.brokerOutageKeepsPaymentCompletedWithPendingOutboxRowAndDeliversAfterRestart`
  stops the RabbitMQ app after a funded payment, resolves the payment, and
  observes `Completed`, `CAPTURED` hold and two ledger journals while the outbox
  row stays pending (`published_at` null, `attempt_count >= 1`) and no
  notification exists; after `start_app`, the relay confirms the publish and
  exactly one SMS row appears. `rolledBackResolutionLeavesNoOutboxRowOrNotification`,
  `replayedPaymentOutcomeDoesNotDuplicateNotificationOrPosting` and
  `settlementFileReadyIsStoredInOutboxAndReplayDoesNotDuplicateReportRows` prove
  rollback and replay safety. A disposable Compose stack with the broker flags
  enabled (project `paylink-e5-smoke`) ran one live ElectroCo payment to
  `Completed`; RabbitMQ showed one consumer on each of `paylink.notifications`
  and `paylink.reconciliation` with both `paylink.events` bindings, the outbox
  row was published with `attempt_count = 1`, and one SMS notification row
  reached `SENT`. This is local Testcontainers/Compose evidence, not a hosted
  broker capacity claim. See
  [ADR 0005](../adr/0005-broker-evolution.md).
- **Notification outage:** simulated transport failures are converted to
  `TRANSPORT_ERROR`; configured retries end in `UNDELIVERED` and cannot roll
  back a committed payment. Stage A after-commit intake logs failure rather
  than escaping to the caller and HC3/HC5 acceptance tests pass on `main`
  (`fb246f2`, merged `d529857`). In Stage B, `PaymentOutcomeBrokerListener`
  consumes `PaymentOutcome.v1` from RabbitMQ and delegates to the same notifier;
  the notification store deduplicates by event ID, and enabling
  `paylink.notifications.broker-enabled=true` disables the Stage A listeners so
  the broker is the only intake path. Compose enables the relay and consumers by
  default; real push destinations are wired through `accounts.push_token` (V14),
  `PUT /api/v1/me/push-token`, and the wallet contact port, so an account with a
  stored token receives both SMS and PUSH rows while a missing token still sends
  SMS only.
- **Money consistency:** `WalletAuditRollbackIntegrationTest` (5/5 on `main`)
  injects audit-insert failures and proves that reserve, top-up and release
  attempts roll back completely and can be retried safely. This is direct
  evidence that an audit failure cannot leave an unaudited money posting.
  Applied velocity blocks also append an `ACCOUNT_VELOCITY_BLOCKED` audit row
  in the same transaction (PR #64), and a concurrent daily-limit acceptance
  test proves two same-day payments cannot both exceed the daily limit on one
  wallet.
- **Integrations and persistence:** live TopUpNet callbacks are enabled by
  default (PR #61) and V11 reconciliation persistence is on; fresh databases now
  migrate through V14. The Stage B reconciliation consumer
  (`SettlementFileReadyBrokerListener`) validates the stored processed file from
  the `paylink.reconciliation` queue, rejects poison envelopes to its DLQ, and
  adds no report rows on replay (`OutboxDeliveryTest` and the listener/config
  unit tests). Push destinations use the stored account token as described
  above.

## Modifiability

- **Evidence from the ElectroCo v2 change:** commit `057043e` moved ElectroCo
  to the signed v2 API with integer piaster amounts and HMAC-SHA256 signatures.
  Its diff touched only `ElectroCoAdapter`, `application.yml`, the ElectroCo
  mock (controller, properties, tests, README) and the existing ElectroCo
  contract test; no Payment, Catalog, Fees or Wallet files changed. Baseline
  tests were 6/6 (adapter) and 3/3 (mock v1); after the change, targeted tests
  passed 10/10 (app) and 9/9 (mock), and full `verify -B` passed 290/290 at
  `057043e`. The exact file list and traces are in the A5 section of
  [evidence.md](../phase-2/evidence.md).
- **Boundaries:** adapters are selected by configured biller code in
  `BillerAdapterRegistry`; an unknown code returns a normalized
  `NO_FINAL_RESULT` / `BILLER_NOT_CONFIGURED` rather than leaking provider
  types. Modules communicate through public ports, so a wire or provider change
  stops at its adapter, and the Stage B consumers stay at module edges: the
  reconciliation listener validates through `CatalogPort` and `SettlementStore`,
  and the notification listener delegates to `PaymentOutcomeNotifier`.
  `Hc8NewBillerOnboardingAcceptanceTest` (1/1, PR #67) proves a new biller is
  onboarded with only an adapter and configuration; the ElectroCo v2 change
  proves protocol-change isolation as well.
- **Trade-off:** one deployable and one shared database make changes fast now
  but require migration coordination and boundary discipline. The public ports
  documented in [contracts.md](../phase-2/contracts.md) keep a later module
  extraction possible without rewriting callers.

## Summary

| Quality | Status | Evidence |
|---|---|---|
| Performance | Local workload measured; no hosted capacity claim | Z6 local stack: 6,000 admitted / 0 errors in 60.7s, strict every-second target not met (19/60 buckets below 95), p95 1,677.6ms at concurrency 100; build/startup timings only otherwise; V12 relay throughput not benchmarked |
| Availability — money consistency | Proven in integration tests | K5 audit rollback 5/5; audit completeness 7/7 money movements and 5/5 admin samples; HC4 acceptance 1/1; wallet reserve/capture/release tests |
| Availability — biller/broker end-to-end | Proven (HC1–HC8 on `d529857`/`7a7e24c`; E5 broker path merged in PR #73, verified on Testcontainers and disposable Compose; no hosted load claim) | Dispatch with deadline, ambiguous query and resume tests; timeout/retry worker tests with fake biller/clock; resolver capture/refund tests; production settlement lookup tests (real PostgreSQL rows) with V11/V12 enabled by default; adapter/fixture tests and Compose broker health; `OutboxDeliveryTest` proves payment completion during broker outage, pending outbox row, confirm-then-resume delivery, rollback-leaves-no-row and replay dedupe; HC3/HC5 pass on main (Stage A) and listener/config tests cover Stage B validation |
| Modifiability | Demonstrated for ElectroCo v2 | `057043e` touched only integration, config, mock, docs and tests; HC8 new-biller onboarding acceptance test 1/1 |
