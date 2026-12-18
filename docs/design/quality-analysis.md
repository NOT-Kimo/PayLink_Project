# Quality Analysis — Architecture Choice

**Scope:** one-page assessment of performance, availability and modifiability
for the modular monolith with public ports and selective event evolution
([ADR 0002](../adr/0002-architecture-style.md),
[ADR 0003](../adr/0003-module-communication.md),
[ADR 0005](../adr/0005-broker-evolution.md)). **Date:** 2026-12-18.
**Baseline:** `origin/main` at `ead4a00` (PR #33 merged as `5f2c032`; PR #52
E6 docs merged as `ead4a00`). Dispatch work is on `feat/payment-dispatch`;
result resolution is on local stacked `feat/payment-resolution`.

## Performance

**No request-latency or throughput benchmark has been measured for this
repository, so none is claimed here.** In particular, test counts and test-run
times are build facts, not service performance measurements.

Facts that do exist:

- PR #33 merged tree `7874c85`: full `verify -B` ran **332 tests** in 4m44s
  locally; hosted CI `build` passed in 3m42s (run `50190877296`). These include
  Testcontainers startup, all tests, packaging and Compose smoke, so they are
  not payment latency.
- Compose smoke evidence records all six services healthy; the later CI
  evidence describes the same stack as locally healthy in about 30 seconds.
  That is startup time for a local development stack, not a load result.
- The architecture keeps admission and money posting in one PostgreSQL
  transaction and avoids network calls inside money locks; the biller deadline
  is configured as `10s` in `application.yml`. Neither fact is a measured
  latency figure.

**Remaining measurement:** request latency, throughput and contention under a
sustained funded load test of admission through `POST /api/v1/payments`.
HC4 concurrency proof (two simultaneous payments, one hold, one rejection) and
the 1,500-customer funded load fixture now exist on `feat/k5-completion`, but no
100 payments/sec benchmark has been measured; do not quote throughput or latency
numbers until measured.

## Availability

- **Biller outage:** `BillerContractTest` (6 cases on `main`) exercises the
  normalized ElectroCo, AquaCo and TopUpNet adapters against a local HTTP stub,
  including refusal mapping and timeouts. Bill inquiry now uses the real
  normalized `BillerPort` adapters by default on `feat/e1-e2-gaps`, returning
  `503 BILLER_UNAVAILABLE` without saving when a provider fails or returns no
  amount; the fixed fixture is explicit test opt-in. Admission rejects
  fraud/insufficient-funds cases before any biller call. On
  `feat/payment-dispatch`, admission claims `SentToBiller` with a configured
  deadline and a started `SUBMIT` attempt before calling the biller outside the
  transaction; an ambiguous submit (`NO_FINAL_RESULT` or thrown exception)
  makes one status query using the original payment reference and never a
  second submit, and `resumePending()` recovers a crash before claim. However,
  dispatch alone does not prove timeout-to-`Unknown` with money still held
  (HC2) or refusal-to-`Failed`/`Refunded` with receipt (HC3). Immediate
  provider outcomes are recorded on the attempt while the payment stays
  `SentToBiller` until final resolution. On `feat/payment-resolution`
  (merged as PR #54), the production resolver now captures a confirmed hold
  (with optional agent commission) before `Completed` commits, and records
  `Failed` then releases the hold and records `Refunded` on refusal with the
  failure reason retained; replay/source-key and concurrent
  callback-vs-query tests pass. On `feat/payment-unknown-retry`, a production
  timeout worker now marks `SentToBiller -> Unknown` at the configured
  deadline (hold kept, `PAYMENT_TIMEOUT` history) and schedules +1/+5/+15
  minute status-only queries, stopping after three non-final answers with
  the hold kept; `UnknownRetryTest` (5 cases, fake biller and adjustable
  clock) proves that behaviour, including final-answer capture/refund once
  through the resolver. The literal ElectroCo 12s end-to-end scenario (HC2)
  and the end-to-end refusal-to-SMS part of HC3 remain **not yet proven**.
- **Broker outage:** the Compose stack has a healthy RabbitMQ service
  (healthcheck, management endpoint, `rabbitmq-diagnostics -q ping`
  succeeded), and tests pass with no broker reachable because the connection
  factory is lazy. This is infrastructure readiness only: there is no V12
  outbox, relay, producer or consumer yet, so "payment still completes while
  the broker is down and resumes after restart" is **not yet proven**.
  [ADR 0005](../adr/0005-broker-evolution.md) keeps this gap explicit.
- **Notification outage:** simulated transport failures are converted to
  `TRANSPORT_ERROR`; configured retries end in `UNDELIVERED` and cannot roll
  back a committed payment. The Stage A after-commit listener logs intake
  failure rather than escaping to the caller. Full HC5 with a real completed
  payment still awaits the production `PaymentOutcome.v1` publisher.
- **Money consistency:** `WalletAuditRollbackIntegrationTest` (5/5 on `main`)
  injects audit-insert failures and proves that reserve, top-up and release
  attempts roll back completely and can be retried safely. This is direct
  evidence that an audit failure cannot leave an unaudited money posting.
  On `feat/e1-e2-gaps`, applied velocity blocks also append an
  `ACCOUNT_VELOCITY_BLOCKED` audit row in the same transaction, and a
  concurrent daily-limit acceptance test proves two same-day payments cannot
  both exceed the daily limit on one wallet.
- **Disabled integrations:** live callback processing is still off by default
  pending its own wiring slice. V11 reconciliation is no longer off: on
  `feat/settlement-lookup` a production `PaymentLookupPort`
  (`JdbcPaymentLookup`) exists and both the Flyway scan
  (`classpath:db/reconciliation`) and `paylink.reconciliation.persistence-enabled`
  default to on, so a fresh database ends at V11 with the settlement tables
  ready. The Support payment view (`GET /api/v1/support/payments/{reference}`)
  on `feat/support-payment-view` joins stored payment, journal and
  notification state for support reads; it is not counted as proven HC3/HC5
  availability either, because it produces no notification and the HC3/HC5
  end-to-end publisher is still pending. That wiring is not counted as
  proven availability either: the HC7
  end-to-end run (a real settlement file against real payment rows flagging
  the discrepancy) is still pending, and a consumer test with fakes is not
  counted as production availability.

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
  stops at its adapter. A complete "add a brand-new biller" acceptance test is
  still missing; the ElectroCo v2 change proves protocol-change isolation, not
  every step of onboarding a new biller.
- **Trade-off:** one deployable and one shared database make changes fast now
  but require migration coordination and boundary discipline. The public ports
  documented in [contracts.md](../phase-2/contracts.md) keep a later module
  extraction possible without rewriting callers.

## Summary

| Quality | Status | Evidence |
|---|---|---|
| Performance | Not measured | No latency/throughput benchmark; build and startup timings only |
| Availability — money consistency | Proven in integration tests | K5 audit rollback 5/5; audit completeness 7/7 money movements and 5/5 admin samples; HC4 acceptance 1/1; wallet reserve/capture/release tests |
| Availability — biller/broker end-to-end | Partial / pending | Dispatch with deadline, ambiguous query and resume tests; timeout/retry worker tests with fake biller/clock; resolver capture/refund tests; production settlement lookup tests (real PostgreSQL rows) with V11 enabled by default; adapter/fixture tests and Compose broker health; literal HC2 ElectroCo end-to-end, HC3 refusal-to-SMS end-to-end, HC7 real-file end-to-end and E5 flows missing |
| Modifiability | Demonstrated for ElectroCo v2 | `057043e` touched only integration, config, mock, docs and tests |
