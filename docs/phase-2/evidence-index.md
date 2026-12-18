# Phase 2 Evidence Index

**Snapshot:** 2026-12-18. `origin/main` is `56263e0`, merging PR #62
(`feat/notification-broker-consumer` prep), PR #59 (`feat/demo-payment`) and
PR #63 (`feat/support-payment-view`, E4 Support payment view; red `f0648f6`,
green `95a12b4`, docs `d9ae8a0`), after PR #61 (`feat/a3-callback-activation`,
HC6 proven, `1920037`), PR #60 (`feat/demo-payment-flip`, `6c303eb`), PR #58
(`feat/settlement-lookup`, `27d6649`), PR #57 (`55d3fa0`), PR #56 (`8220f38`),
PR #55 (`f64ad9d`), PR #54 (`02a25a6`), PR #53 (`c2a2fce`), PR #52 (`ead4a00`)
and PR #33 (`5f2c032`). The E1/E2 gap slice is on `feat/e1-e2-gaps` (red
`966b523`, green `1d8d63e`, synced with `56263e0` as `fb7c2ec`). Commit links
below are immutable GitHub links; local file links point to files present on
the branch/main.

## Tested heads and validation

| Tested SHA | Tree / scope | Validation actually run | Result | Source |
|---|---|---|---|---|
| `7874c85` | PR #33 head merged with main `97b687f` (merged to `main` as `5f2c032`; same tree `ccc32ba`) | Local `.\mvnw.cmd verify -B` (JDK 25.0.2, Docker) | **332 tests, 0 failures, 0 errors, 0 skipped**; coverage met; `target/app.jar` built; BUILD SUCCESS. Known end-of-suite Surefire warning still printed. | PR #33 merge session, 2026-12-18 |
| `7874c85` | PR #33 hosted CI | GitHub Actions `build` (`pull_request`, run `50190877296`) | **PASS** in 3m42s; deploy skipped | [PR #33](https://github.com/NOT-Kimo/PayLink_Project/pull/33) |
| `5f2c032` | PR #33 merge commit on `main` | Tree equality checked against tested head `7874c85` (`ccc32ba`); no separate local test run claimed on the merge commit | Same tree as the 332-test/CI-passed head | GitHub PR #33 |
| working tree on `feat/payment-dispatch` | E3 dispatch after hold commit (base `ead4a00`) | Focused dispatch + admission + status + replay; full `verify -B` | 24/24 focused; **338/338** full, 0 failures/errors/skips; coverage met; `target/app.jar` built; BUILD SUCCESS | [Dispatch evidence](evidence.md) / prompt log |
| working tree on `feat/k5-completion` (`524cc7b` plus HC4 biller-latch hardening and `spring.properties`, synced with `02a25a6`) | K5 audit completeness, funded load fixture, HC4 acceptance, Surefire exit fix | Focused `Hc4ConcurrentPaymentAcceptanceTest`; full `verify -B` (Java 21.0.13.1; Linux `./mvnw clean verify -B`) | 1/1 focused; **348/348** full, 0 failures/errors/skips; Spotless clean; domain coverage 1746/1879 (92.92%); `target/app.jar` built; BUILD SUCCESS in 7m01s with no Surefire kill warning/dump | [K5 evidence](evidence.md) / prompt log |
| working tree on `docs/k6-ownership` (base `8220f38`) | K6 ADR 0004, migration checks, local rollback rehearsal | Java 21 targeted `LedgerPaymentForeignKeyMigrationTest,PaymentMigrationTest,FeeAdminApiTest,NotificationStoreIntegrationTest`; local Compose project `paylink-k6-rehearsal` with previous `f64ad9d` and candidate `8220f38` images | **42/42** migration tests passed; fresh V1–V10 and saved V1 upgrade validated with no migration edits; local rollback health/business checks passed with identical before/after snapshot; **no hosted deploy claimed** | [K6 evidence](evidence.md) / [ADR 0004](../adr/0004-data-ownership.md) / prompt log |
| working tree on `feat/payment-resolution` | E4 payment result resolution (base `698f3c3`) | Focused `PaymentResolutionTest`; full `verify -B` | 6/6 focused; **344/344** full, 0 failures/errors/skips; coverage met; `target/app.jar` built; BUILD SUCCESS | [Resolution evidence](evidence.md) / prompt log |
| working tree on `feat/payment-unknown-retry` | E4 timeout to `Unknown` + status-query retry (base `bd894dc`, red `9aaf992`) | Focused `UnknownRetryTest,PaymentResolutionTest,PaymentDispatchApiTest,PaymentDispatchRecoveryTest`; full `verify -B` | 17/17 focused; **349/349** full, 0 failures/errors/skips; coverage met; `target/app.jar` built; BUILD SUCCESS | [Timeout/retry evidence](evidence.md) / prompt log |
| working tree on `feat/settlement-lookup` | E4 settlement lookup + V11 enabled by default (base `f64ad9d`, red `d22db76`) | Focused `SettlementLookupTest,SettlementReportTest`; full `verify -B` | 20/20 focused; **353/353** full, 0 failures/errors/skips; coverage met; `target/app.jar` built; BUILD SUCCESS | [Settlement lookup evidence](evidence.md) / prompt log |
| working tree on `feat/support-payment-view` | E4 Support payment view (base `27d6649`, red `f0648f6`, green `95a12b4`, docs `d9ae8a0`, synced with `6c303eb` as `1c7cc2f` and with `1920037` in the merge) | Focused `SupportPaymentApiTest,PaymentStatusApiTest,SettlementReportTest`; full `verify -B` on the green tree, re-run on the `6c303eb` tree and on the merged `1920037` tree | 27/27 focused set; **362/362** full on the pre-PR-#61 tree, 0 failures/errors/skips; **363/363** on the merged `1920037` tree (PR #61 adds `TopUpCallbackEndToEndTest`); coverage met; `target/app.jar` built; BUILD SUCCESS all runs | [Support payment evidence](evidence.md) / prompt log |
| working tree on `feat/e1-e2-gaps` | E1/E2 gaps (base `1920037`, red `966b523`, green `1d8d63e`, synced with `56263e0` as `fb7c2ec`) | Focused inquiry/agent/real-biller/audit/daily-limit set; full `verify -B` before merge and on the merged tree | Red 28 run, 9 failures, 2 errors (daily-limit proof passed 1/1); green focused 29/29; **367/367** full pre-merge, **380/380** full merged, 0 failures/errors/skips; coverage met; `target/app.jar` built; BUILD SUCCESS | [E1/E2 evidence](evidence.md) / prompt log |
| `0227679` | PR #33 status read | Focused `PaymentStatusApiTest` + admission + replay; full `verify -B` | 18/18 focused; **310/310** full; coverage met; JAR built | PR #33 evidence / prompt log |
| `8b9a9b1` | PR #33 state machine | Focused state machine + admission + replay; full `verify -B` | 16/16 focused; **304/304** full; coverage met; JAR built | PR #33 evidence / prompt log |
| `a826c66` | PR #33 customer admission | Focused admission + replay; full `verify -B` | 12/12 focused; **256/256** full; coverage met; JAR built | PR #33 evidence / prompt log |
| `057043e` | Main, ElectroCo v2 green | `ElectroCoV2ContractTest,BillerContractTest`; mock tests; full `verify -B` | 10/10 and 9/9; **290/290** full; spotless, coverage, JAR | [A5 evidence](evidence.md) |
| `0d59b97` | A3 callback activation (red `6b3d6f2`) on `main` `6c303eb` | Focused `TopUpCallbackEndToEndTest,TopUpCallbackTest,SettlementLookupTest`; TopUpNet mock test; `docker compose config --quiet`; full `verify -B` | 17/17 focused; mock 6/6; Compose config valid; **358 tests, 0 failures, 0 errors, 0 skipped**; Spotless and coverage met; `target/app.jar` built; BUILD SUCCESS | [A3 evidence](evidence.md) / prompt log |
| `97b687f` | Main baseline before PR #33 merge | Evidence on main records earlier slices; E6 changes docs only | No new Java tests claimed for E6 | `evidence.md` |

## Hard cases (brief section 2.7)

Status terms: **proven** = matching automated evidence exists; **partial** =
some real tests exist but the full end-to-end case is not proven; **pending** =
required flow is not implemented yet.

| HC | Required outcome | Status | Evidence / gap |
|---|---|---|---|
| HC1 | Same payment twice -> one payment, one charge, second returns first result | **Partial** | Concurrent same-key POST `PaymentReplayTest` (1 case) and saved-response replay/rejections in `PaymentAdmissionApiTest` (11 cases) merged via PR #33 (head `7874c85`, merge `5f2c032`); red `3646a36`/green `a826c66`. "After completion" replay through admission is not yet explicitly tested; completion now exists on `feat/payment-resolution`. |
| HC2 | ElectroCo takes 12s -> `Unknown`, money stays held, retried later | **Partial** | `UnknownRetryTest` (5 cases) on `feat/payment-unknown-retry` proves, with a fake `BillerPort` and adjustable clock: at the 10s deadline the payment becomes `Unknown` with the hold kept, status queries run at +1/+5/+15 minutes with the original reference, a final answer resolves once, and after three non-final answers querying stops with the hold kept. The literal ElectroCo 12s delayed-mock end-to-end scenario is not yet run, so HC2 is not fully proven. |
| HC3 | AquaCo refuses -> `Failed`, hold released, customer SMS with reason | **Partial** | AquaCo `OVER_BILL` fixture and `WalletPort.release` tests exist; `PaymentResolutionTest` on `feat/payment-resolution` proves `Failed -> Refunded` once with failure reason retained in payment, history and release audit. The Support view on `feat/support-payment-view` can now show support the failure reason and stored notification state, but the refusal-to-SMS path and production `PaymentOutcome.v1` publisher are still missing. |
| HC4 | Two payments same wallet at once, balance covers one -> one succeeds, other Rejected, balance never negative | **Proven** | `Hc4ConcurrentPaymentAcceptanceTest` (1 case on `feat/k5-completion`, synced with `02a25a6`): funded `500.00`, two simultaneous `352.50` admissions through `POST /api/v1/payments`, one `202` hold plus one persisted `422` `Rejected`, `147.50` available / `352.50` held while pending, single `CONFIRMED` capture with replay `DUPLICATE`, balanced journals and no negative balance. Lower-layer concurrency remains covered by `WalletReservePortIntegrationTest`. |
| HC5 | SMS provider down when payment completes -> payment completes, SMS retried then undelivered | **Partial** | Notification templates, retries, outage/`UNDELIVERED`, intake dedupe and after-commit listener tests pass on `main`; the Support view on `feat/support-payment-view` now exposes stored notification delivery state per payment, but the full payment-completion-to-SMS path is still blocked on the production `PaymentOutcome.v1` publisher. |
| HC6 | TopUpNet calls success callback twice -> completes once, second ignored/logged | **Proven** | `TopUpCallbackEndToEndTest` (1/1 with production default config and PostgreSQL, plus `TopUpCallbackTest` 12/12) admits and dispatches a TopUpNet payment, rejects a wrong-token callback with 401 and no stored event, then accepts the success callback twice with the shared local-demo token: first `PROCESSED`/`CONFIRMED` completes once, captures one hold, posts one capture journal and one `RESOLUTION` attempt; the duplicate returns `DUPLICATE` with `duplicate_count` 1 and no second capture/resolution or balance change. TopUpNet mock contract 6/6. Commits `6b3d6f2`/`0d59b97` on `main` `6c303eb`; full 358/358. |
| HC7 | Settlement lists a payment PayLink has as Failed -> discrepancy flagged for support | **Partial** | `SettlementReportTest` (16/16, fake lookup marked `@Primary`) proves `STATUS_MISMATCH` reporting without resolving. On `feat/settlement-lookup` the production `JdbcPaymentLookup` exists and V11 is enabled by default (Flyway scan + `paylink.reconciliation.persistence-enabled=true`), but the end-to-end run of a real settlement file against real payment rows flagging the discrepancy is not yet proven, so HC7 remains Partial. |
| HC8 | New biller requires only integration + config; ElectroCo v2 change isolated | **Partial** | ElectroCo v2 (`711ff4f` red, `057043e` green) changed only adapter, config, mock, README and ElectroCo tests; full new-biller onboarding acceptance test is not present. |

## TDD and proof links

| Ticket / slice | Red commit | Green commit | Focused / full result |
|---|---|---|---|
| E3 customer admission | [`3646a36`](https://github.com/NOT-Kimo/PayLink_Project/commit/3646a36) | [`a826c66`](https://github.com/NOT-Kimo/PayLink_Project/commit/a826c66) | 11 red failures on missing route; green 12/12, full 256/256 |
| E3 payment state machine | [`75bb0d3`](https://github.com/NOT-Kimo/PayLink_Project/commit/75bb0d3) | [`8b9a9b1`](https://github.com/NOT-Kimo/PayLink_Project/commit/8b9a9b1) | Red 4 run, 3 failed; green 16/16, full 304/304 |
| E3 payment status read | [`493e21b`](https://github.com/NOT-Kimo/PayLink_Project/commit/493e21b) | [`0227679`](https://github.com/NOT-Kimo/PayLink_Project/commit/0227679) | Red 6 run, 5 failed; green 18/18, full 310/310 |
| E3 dispatch after hold commit | [`c1c00c0`](https://github.com/NOT-Kimo/PayLink_Project/commit/c1c00c0) | working tree on `feat/payment-dispatch` | Red 6 run, 4 failed, 1 error; green 24/24 focused, full 338/338 |
| E4 payment result resolution | [`fc01096`](https://github.com/NOT-Kimo/PayLink_Project/commit/fc01096) | working tree on `feat/payment-resolution` | Red 6 run, 6 failed; green 6/6 focused, full 344/344 |
| E4 timeout/retry worker (HC2) | [`9aaf992`](https://github.com/NOT-Kimo/PayLink_Project/commit/9aaf992) | [`d9d8058`](https://github.com/NOT-Kimo/PayLink_Project/commit/d9d8058) (PR #55) | Red 5 run, 5 failed; green 5/5 `UnknownRetryTest`, 17/17 focused set, full 349/349 |
| E4 settlement lookup + V11 enable (HC7) | [`d22db76`](https://github.com/NOT-Kimo/PayLink_Project/commit/d22db76) | working tree on `feat/settlement-lookup` | Red 4 run, 4 errors (no `PaymentLookupPort` bean); green 4/4 `SettlementLookupTest`, 20/20 with report, full 353/353 |
| E4 support payment view | [`f0648f6`](https://github.com/NOT-Kimo/PayLink_Project/commit/f0648f6) | [`95a12b4`](https://github.com/NOT-Kimo/PayLink_Project/commit/95a12b4) | Red 5 run, 5 failed (404, no endpoint); green 5/5 `SupportPaymentApiTest`, 27/27 with status + report, full 362/362 |
| E2 single-payment bounds | [`b45864c`](https://github.com/NOT-Kimo/PayLink_Project/commit/b45864c) | [`309cc38`](https://github.com/NOT-Kimo/PayLink_Project/commit/309cc38) | Red 4/4 failed; green 4 focused, 25 full |
| E2 BASIC daily limit | [`f16b583`](https://github.com/NOT-Kimo/PayLink_Project/commit/f16b583) | [`1e89af4`](https://github.com/NOT-Kimo/PayLink_Project/commit/1e89af4) | Red 6 run, 1 failed; green 6 focused, 35 full |
| E2 velocity | [`55e54ad`](https://github.com/NOT-Kimo/PayLink_Project/commit/55e54ad) | [`cbdc747`](https://github.com/NOT-Kimo/PayLink_Project/commit/cbdc747) | Red 8 run, 1 failed; green 8 focused, 37 full |
| E2 restricted account | [`e21fcd6`](https://github.com/NOT-Kimo/PayLink_Project/commit/e21fcd6) | [`adeb6d7`](https://github.com/NOT-Kimo/PayLink_Project/commit/adeb6d7) | Red 10 run, 1 failed; green 10 focused, 39 full; coverage `456dba1` 12/45 |
| ElectroCo v2 | [`711ff4f`](https://github.com/NOT-Kimo/PayLink_Project/commit/711ff4f) | [`057043e`](https://github.com/NOT-Kimo/PayLink_Project/commit/057043e) | Mock 6 failed; green targeted 10/10 + 9/9, full 290/290 |
| A3 callback activation (HC6) | [`6b3d6f2`](https://github.com/NOT-Kimo/PayLink_Project/commit/6b3d6f2) | [`0d59b97`](https://github.com/NOT-Kimo/PayLink_Project/commit/0d59b97) | Red 1 failed (expected 401, callbacks disabled returned 404); green 17/17 focused, mock 6/6, full 358/358 |
| TopUpNet callback + V9 | — | [`6a9420a`](https://github.com/NOT-Kimo/PayLink_Project/commit/6a9420a) | `TopUpCallbackTest` 12/12, mock 6/6, full 281/281 (prompt log) |
| E1/E2 gaps (currency, agent inquiry, real biller, velocity audit, daily-limit race) | [`966b523`](https://github.com/NOT-Kimo/PayLink_Project/commit/966b523) | [`1d8d63e`](https://github.com/NOT-Kimo/PayLink_Project/commit/1d8d63e) | Red 28 run, 9 failed, 2 errors (daily-limit proof 1/1); green focused 29/29, full 367/367 pre-merge and 380/380 merged |
| K5 audit rollback proof | regression proof | [`8003b75`](https://github.com/NOT-Kimo/PayLink_Project/commit/8003b75), [`b2aad61`](https://github.com/NOT-Kimo/PayLink_Project/commit/b2aad61) | 5/5 cases, no production fix; full 274/274 and later 286/286 |

## Architecture and pattern notes (E6)

- [ADR 0001 — database table consolidation](../adr/0001-database-table-consolidation.md)
- [ADR 0002 — architecture style](../adr/0002-architecture-style.md)
- [ADR 0003 — module communication](../adr/0003-module-communication.md)
- [ADR 0004 — data ownership](../adr/0004-data-ownership.md)
- [ADR 0005 — broker evolution](../adr/0005-broker-evolution.md)
- [Quality analysis](../design/quality-analysis.md)
- [State pattern note](../patterns/state.md)
- [Chain of Responsibility pattern note](../patterns/chain-of-responsibility.md)
- [Observer pattern note](../patterns/observer.md)
- [Strategy pattern note](../patterns/strategy.md)

## Known gaps at this snapshot

1. Dispatch records immediate provider results on `biller_attempts` and leaves
   the payment `SentToBiller`; the production resolver (PR #54), the
   timeout-to-`Unknown` / +1/+5/+15 minute retry worker (PR #55), the
   production `PaymentLookupPort` with V11 reconciliation enabled by default
   (PR #58), the active TopUpNet callback route (A3) and, on
   `feat/support-payment-view`, the Support read endpoint exist, but the
   `PaymentOutcome.v1` publisher is still missing. HC6 is proven end-to-end;
   HC2 remains partial (literal ElectroCo 12s end-to-end scenario pending),
   HC7 remains partial (real-file end-to-end pending), and HC3/HC5
   end-to-end notification proof is pending.
2. E5 V12 outbox, relay, RabbitMQ consumers and broker restart/replay tests
   are not implemented; only broker infrastructure exists.
3. A complete new-biller acceptance test is still missing; ElectroCo v2 proves
   the integration-and-config-only change scope but not full onboarding.
4. Velocity blocks now append an `ACCOUNT_VELOCITY_BLOCKED` audit row only when
   applied, and concurrent same-day payments are proven against the daily limit
   on `feat/e1-e2-gaps`; both remaining E1/E2 gaps are closed there (pending
   merge).
5. No latency or throughput benchmark has been measured; do not infer
   performance numbers from test durations.
6. Hosted deployment/rollback is still not executed: no self-hosted
   `paylink-local` runner, host `.env` or hosted previous manifest exists. K6
   provides only a local disposable rehearsal (project `paylink-k6-rehearsal`);
   hosted deploy/rollback evidence and human K6 pair-work sign-off remain open.
7. K6 ADR 0004 records two existing data-ownership boundary exceptions for
   follow-up: `JdbcPaymentStore` writes `biller_attempts` and
   `JdbcSettlementStore` joins `billers` for report reads.
