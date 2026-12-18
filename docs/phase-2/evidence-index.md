# Phase 2 Evidence Index

**Snapshot:** 2026-12-18. `origin/main` is `bff7178`, the merge commit for
PR #64 (`feat/e1-e2-gaps`, red `966b523`, green `1d8d63e`, synced with
`56263e0` as `fb7c2ec`, docs `ac85ca4`), after PR #62
(`feat/notification-broker-consumer`, merge `56263e0`), PR #59
(`feat/demo-payment`, merge `a725b7d`), PR #63 (`feat/support-payment-view`,
merge `b52732d`), PR #61 (`feat/a3-callback-activation`, merge `1920037`),
PR #60 (`feat/demo-payment-flip`, `6c303eb`), PR #58
(`feat/settlement-lookup`, merge `27d6649`), PR #57 (K6 data ownership,
`55d3fa0`), PR #56 (K5 completion / HC4, `8220f38`), PR #55 (E4 timeout/retry,
`f64ad9d`), PR #54 (E4 resolution, `02a25a6`), PR #53 (E3 dispatch,
`c2a2fce`), PR #52 (E6 docs, `ead4a00`) and PR #33 (payment lifecycle,
`5f2c032`).

Branch `docs/a6-evidence-release` is fast-forwarded to `bff7178` and contains
the uncommitted A6 documentation pack awaiting approval: Adapter pattern note,
A6 evidence append, this index refresh, demo guide, final report PDF and prompt
log row. No production Java, migration, Compose or workflow file is changed by
A6. Commit links below are immutable GitHub links; local file links point to
files in this branch.

## Tested heads and validation

| Tested SHA | Tree / scope | Validation actually run | Result | Source |
|---|---|---|---|---|
| `bff7178` | `origin/main` merge of PR #64; tree `1b95e816b57c92a57b9416c6e4f00fd34e4a4716` (identical to PR #64 head `ac85ca4`) | Local `.\mvnw.cmd verify -B` on fresh `bff7178` checkout (Java 21, Docker/Testcontainers) | **380 tests, 0 failures, 0 errors, 0 skipped** across 67 Surefire XML reports; Spotless kept 301 files clean; JaCoCo unique LINE counters: domain **1,875 / 2,021 = 92.78%**, overall **5,175 / 5,938 = 87.15%**; coverage checks met; `target/app.jar` built (71,304,779 bytes, SHA-256 prefix `6bc7a6a86113e54d`); **BUILD SUCCESS** in 5m20s | A6 local validation log |
| `ac85ca4` | PR #64 head (`feat/e1-e2-gaps`, docs commit on `fb7c2ec`); tree equal to merge `bff7178` | GitHub Actions CI runs [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) (`pull_request`) and [50289584841](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289584841) (`push`) | **PASS**; build, Spotless, tests, coverage >70% gate, Compose config/build/up, health and OpenAPI checks passed; deploy skipped (not main push) | Hosted CI |
| `fb7c2ec` | PR #64 merge of `origin/main` `56263e0` into `feat/e1-e2-gaps` (pre-docs) | PR #64 recorded focused and full runs | Red `966b523` focused 28 run: 9 failures, 2 errors (daily-limit proof 1/1 passed immediately); green focused 29/29; full **367/367** pre-merge and **380/380** merged, 0 failures/errors/skips; Spotless, coverage and `target/app.jar` passed | PR #64 evidence |
| `50290713169` | Main push CI on `bff7178` | GitHub Actions run [50290713169](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50290713169) | **Pending/queued at this snapshot**; do not cite as passed until observed complete. Previous main run [50286783668](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50286783668) on `56263e0` completed as **cancelled**; earlier main runs were cancelled/superseded. | Hosted CI run list |
| `6ca69dd` | PR #62 head (feat/notification-broker-consumer); tree equal to merge `56263e0` | Hosted CI runs [50285808873](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50285808873) (`pull_request`) and [50285801050](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50285801050) (`push`); fresh local `verify -B` on `56263e0` | Hosted CI **PASS**; local historical run **371/371** (65 XML reports), domain gate met; consumer remains gated off (`paylink.notifications.broker-enabled=false`). Historical tree, not current `main`. | [Z3 broker evidence](evidence.md) / hosted CI |
| `2ef0f2f` | PR #59 head (feat/demo-payment); tree equal to merge `a725b7d` | Hosted CI runs [50284742117](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50284742117) (`pull_request`) and [50284732009](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50284732009) (`push`); local `DemoUiTest` 1/1 and `node --check`; live Compose smoke on the earlier branch | Hosted CI **PASS**; `DemoUiTest` and syntax check passed; the earlier live CLI smoke reached `SentToBiller -> Unknown` and stopped before final states because dispatch did not yet call the resolver (E4 resolver/worker merged later). Do not claim a recorded final `Completed`/`Refunded` video. | [Demo evidence](evidence.md) / hosted CI |
| `4f382e0` | PR #63 head (feat/support-payment-view); tree equal to merge `b52732d` | Hosted CI runs [50283668282](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50283668282) (`pull_request`) and [50283425793](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50283425793) (`push`); local focused `SupportPaymentApiTest` 5/5; full verify 362/362 on pre-PR-#61 tree and 363/363 on merged `1920037` tree | Hosted CI **PASS**; focused and full local runs passed; Support read endpoint is merged. | [Support evidence](evidence.md) / hosted CI |
| `43c7c7a` | PR #61 head (feat/a3-callback-activation); tree equal to merge `1920037` | Hosted CI runs [50280658483](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50280658483) (`pull_request`) and [50280610833](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50280610833) (`push`); green `0d59b97` focused 17/17, mock 6/6, full 358/358 | Hosted CI **PASS**; HC6 callback activation merged and proven end-to-end. | [A3 evidence](evidence.md) / hosted CI |
| `057043e` | ElectroCo v2 green (range `e9c6c50..057043e`) | Focused `ElectroCoV2ContractTest,BillerContractTest`; mock tests; full `verify -B` | 10/10 app, 9/9 mock; **290/290** full; Spotless, coverage and `target/app.jar` passed | [A5 evidence](evidence.md) |
| `7874c85` | PR #33 head (payment lifecycle); tree `ccc32ba`, merge `5f2c032` | Local `verify -B`; hosted CI run `50190877296` (`pull_request`) | **332 tests** local, 0 failures/errors/skips; hosted CI **PASS** | [PR #33](https://github.com/NOT-Kimo/PayLink_Project/pull/33) |
| working tree on `feat/payment-dispatch` | E3 dispatch after hold commit (base `ead4a00`) | Focused dispatch + admission + status + replay; full `verify -B` | 24/24 focused; **338/338** full; coverage met; JAR built | [Dispatch evidence](evidence.md) |
| `8220f38` | K5 completion / HC4 acceptance (PR #56 merge) | Focused `Hc4ConcurrentPaymentAcceptanceTest`; full `verify -B` after hold-latch hardening and `spring.properties` | 1/1 focused; **348/348** full; domain coverage 1746/1879 (92.92%); JAR built; no Surefire kill timeout | [K5 evidence](evidence.md) |
| working tree on `docs/k6-ownership` | K6 ADR 0004 and local rollback rehearsal (range from `8220f38`) | Targeted migration tests 42/42; disposable Compose project `paylink-k6-rehearsal` with previous `f64ad9d` and candidate `8220f38` | Fresh V1–V10 and saved-V1 upgrade validated; local rollback health/business checks passed; **no hosted deploy claimed** | [K6 evidence](evidence.md) / [ADR 0004](../adr/0004-data-ownership.md) |
| `02a25a6` | E4 payment resolution (PR #54 merge) | Focused `PaymentResolutionTest`; full `verify -B` | 6/6 focused; **344/344** full; coverage met; JAR built | [Resolution evidence](evidence.md) |
| `f64ad9d` | E4 timeout → `Unknown` and status-query retry (PR #55 merge; red `9aaf992`, green `d9d8058`) | Focused `UnknownRetryTest,PaymentResolutionTest,PaymentDispatchApiTest,PaymentDispatchRecoveryTest`; full `verify -B` | 17/17 focused; **349/349** full; coverage met; JAR built | [Timeout/retry evidence](evidence.md) |
| `27d6649` | E4 settlement lookup + V11 enabled by default (PR #58 merge; red `d22db76`) | Focused `SettlementLookupTest,SettlementReportTest`; full `verify -B` | 20/20 focused; **353/353** full; coverage met; JAR built | [Settlement lookup evidence](evidence.md) |
| `1920037` | A3 callback activation (PR #61 merge; red `6b3d6f2`, green `0d59b97`) | Focused `TopUpCallbackEndToEndTest,TopUpCallbackTest,SettlementLookupTest`; mock 6/6; `docker compose config --quiet`; full `verify -B` | 17/17 focused; mock 6/6; **358/358** full; Spotless/coverage met; JAR built | [A3 evidence](evidence.md) |
| `97b687f` | Main baseline before PR #33 merge | Existing `evidence.md` slices | No new Java tests claimed for E6 docs | [Evidence](evidence.md) |

**Already-recorded slices not repeated in full above:** admission/state
machine/status read (red `3646a36`/green `a826c66`, `75bb0d3`/`8b9a9b1`,
`493e21b`/`0227679`), E2 limits and fraud chain, A1/A2 biller mocks, A3/A5
adapter/callback work, wallet audit/rollback and UI route checks — all listed
with exact results in [evidence.md](evidence.md) and the prompt log.

## Hard cases (brief section 2.7)

Status vocabulary: **Proven** = matching automated end-to-end evidence exists;
**Partial** = core tests exist but the full required scenario or named
end-to-end gap remains; **Pending** = not implemented. Only **HC4 and HC6 are
Proven**.

| HC | Required outcome | Status | Evidence / gap at `bff7178` |
|---|---|---|---|
| HC1 | Same payment twice -> one payment, one charge, second returns first result | **Partial** | `PaymentReplayTest` 1 (concurrent same-key POST), `PaymentAdmissionApiTest` 11 (saved-response replay and validation/concurrent rejections), `IdempotencyPortIntegrationTest` 2; merged via PR #33. Explicit after-completion replay (beyond concurrent and saved-response paths) is not separately proven. |
| HC2 | ElectroCo takes 12s -> `Unknown`, money stays held, retried later | **Partial** | `UnknownRetryTest` 5 proves with a fake `BillerPort` and adjustable clock: at the 10s deadline the payment becomes `Unknown` with the hold kept, status-only queries run at +1/+5/+15 minutes with the original reference, a final answer resolves once, and after three non-final answers querying stops with the hold kept. The literal ElectroCo 12s delayed-mock end-to-end case has still not been run. |
| HC3 | AquaCo refuses -> `Failed`, hold released, customer SMS with reason | **Partial** | AquaCo `OVER_BILL` fixture and adapter refusal mapping, `PaymentResolutionTest` 6 and `WalletReleasePortIntegrationTest` 7 prove `Failed -> Refunded` once with the failure reason retained. The customer SMS leg is blocked on the production `PaymentOutcome.v1` publisher/outbox; HC3 is not fully proven. |
| HC4 | Two payments same wallet at once, balance covers one -> one succeeds, other Rejected, balance never negative | **Proven** | `Hc4ConcurrentPaymentAcceptanceTest` 1 (real PostgreSQL, secured POST, biller hold latch): funded `500.00`, simultaneous `352.50` admissions yield one `202`/`FundsHeld`/`SentToBiller` winner and one persisted `422`/`Rejected` loser; one `HELD` `352.50` hold; balances `147.50` available / `352.50` held; after release one `CONFIRMED` capture to `Completed` with `DUPLICATE` replays, balanced journals, no negative balance. Green `8220f38`, passes in the fresh 380-test `bff7178` run. |
| HC5 | SMS provider down when payment completes -> payment completes, SMS retried then undelivered | **Partial** | Templates, retries, outage/`UNDELIVERED`, dedupe and after-commit listener tests pass; PR #62 added a gated RabbitMQ consumer (`PaymentOutcomeBrokerListener` + 8 broker tests). The production `PaymentOutcome.v1` publisher and V12 outbox are still missing, so completion-to-SMS end-to-end is not proven. |
| HC6 | TopUpNet calls success callback twice -> completes once, second ignored/logged | **Proven** | `TopUpCallbackEndToEndTest` 1 (production default config + PostgreSQL) proves wrong-token 401/no row, then two success callbacks with the shared local-demo token: first `PROCESSED`/`CONFIRMED` completes once, captures one hold, posts one capture journal and one `RESOLUTION` attempt; duplicate `200 DUPLICATE` with `duplicate_count` 1 and no second capture/resolution/balance change. `TopUpCallbackTest` 12 and mock `TopUpNetContractTest` 6/6. Red `6b3d6f2`, green `0d59b97`, merge `1920037`; passes in fresh `bff7178` run. |
| HC7 | Settlement lists a payment PayLink has as Failed -> discrepancy flagged for support | **Partial** | `SettlementReportTest` 16 proves `STATUS_MISMATCH` reporting; `SettlementLookupTest` 4 and production `JdbcPaymentLookup` exist with V11 enabled by default (`27d6649`). A real settlement file run against real payment rows to flag the discrepancy end-to-end is still pending. |
| HC8 | New biller requires only integration + config; ElectroCo v2 change isolated | **Partial** | ElectroCo v2 (`711ff4f` red, `057043e` green) changed only adapter/config/mock/README/tests (8 files, no Payment/Catalog/Fees/Wallet); PR #64 adds the real default inquiry path and tests. Full new-biller onboarding acceptance test is still not present. |

## TDD and proof links

| Ticket / slice | Red commit | Green commit | Focused / full result |
|---|---|---|---|
| E3 customer admission | [`3646a36`](https://github.com/NOT-Kimo/PayLink_Project/commit/3646a36) | [`a826c66`](https://github.com/NOT-Kimo/PayLink_Project/commit/a826c66) | 11 red failures on missing route; green 12/12, full 256/256 |
| E3 payment state machine | [`75bb0d3`](https://github.com/NOT-Kimo/PayLink_Project/commit/75bb0d3) | [`8b9a9b1`](https://github.com/NOT-Kimo/PayLink_Project/commit/8b9a9b1) | Red 4 run, 3 failed; green 16/16, full 304/304 |
| E3 payment status read | [`493e21b`](https://github.com/NOT-Kimo/PayLink_Project/commit/493e21b) | [`0227679`](https://github.com/NOT-Kimo/PayLink_Project/commit/0227679) | Red 6 run, 5 failed; green 18/18, full 310/310 |
| E3 dispatch after hold commit | [`c1c00c0`](https://github.com/NOT-Kimo/PayLink_Project/commit/c1c00c0) | working tree on `feat/payment-dispatch` | Red 6 run, 4 failed, 1 error; green 24/24 focused, full 338/338 |
| E4 payment result resolution | [`fc01096`](https://github.com/NOT-Kimo/PayLink_Project/commit/fc01096) | working tree on `feat/payment-resolution` | Red 6/6 failed; green 6/6 focused, full 344/344 |
| E4 timeout/retry worker (HC2) | [`9aaf992`](https://github.com/NOT-Kimo/PayLink_Project/commit/9aaf992) | [`d9d8058`](https://github.com/NOT-Kimo/PayLink_Project/commit/d9d8058) (PR #55) | Red 5/5 failed; green 5/5 `UnknownRetryTest`, 17/17 focused, full 349/349 |
| E4 settlement lookup + V11 enable (HC7) | [`d22db76`](https://github.com/NOT-Kimo/PayLink_Project/commit/d22db76) | PR #58 merge `27d6649` | Red 4 errors (no lookup bean); green 4/4 lookup, 20/20 with report, full 353/353 |
| E4 support payment view | [`f0648f6`](https://github.com/NOT-Kimo/PayLink_Project/commit/f0648f6) | [`95a12b4`](https://github.com/NOT-Kimo/PayLink_Project/commit/95a12b4), merged `b52732d` | Red 5/5 failed (404); green 5/5 support, 27/27 focused, full 362/362 then 363/363 |
| A3 normalized biller adapters | [`b895b9c`](https://github.com/NOT-Kimo/PayLink_Project/commit/b895b9c) | [`09ac45f`](https://github.com/NOT-Kimo/PayLink_Project/commit/09ac45f) | Red compile failure (packages absent); green 6/6 `BillerContractTest`, full 195/195 |
| ElectroCo v2 change request (A5) | [`711ff4f`](https://github.com/NOT-Kimo/PayLink_Project/commit/711ff4f) | [`057043e`](https://github.com/NOT-Kimo/PayLink_Project/commit/057043e) | Mock red 6 failures; green app 10/10, mock 9/9, full 290/290 |
| A3 callback activation (HC6) | [`6b3d6f2`](https://github.com/NOT-Kimo/PayLink_Project/commit/6b3d6f2) | [`0d59b97`](https://github.com/NOT-Kimo/PayLink_Project/commit/0d59b97), merged `1920037` | Red 1 failed (expected 401, got 404 while disabled); green 17/17 focused, mock 6/6, full 358/358 |
| E1/E2 gaps: EGP inquiry, agent targeting, real biller inquiry, velocity audit, daily-limit race | [`966b523`](https://github.com/NOT-Kimo/PayLink_Project/commit/966b523) | [`1d8d63e`](https://github.com/NOT-Kimo/PayLink_Project/commit/1d8d63e), merged `bff7178` | Red 28 run: 9 failed, 2 errors (daily-limit proof 1/1); green 29/29 focused, full 367/367 pre-merge and 380/380 merged |
| K5 audit rollback proof | regression proof | [`8003b75`](https://github.com/NOT-Kimo/PayLink_Project/commit/8003b75), [`b2aad61`](https://github.com/NOT-Kimo/PayLink_Project/commit/b2aad61) | 5/5 rollback cases, no production fix; full 274/274 then 286/286 |
| K5 HC4 acceptance | [`8220f38`](https://github.com/NOT-Kimo/PayLink_Project/commit/8220f38) merged | hold-latch hardening on PR #56 | `Hc4ConcurrentPaymentAcceptanceTest` 1/1; full 348/348 |
| PR #62 broker consumer prep | listener unit test compile failure | PR #62 head `6ca69dd` | 8 broker tests (unit + RabbitMQ Testcontainers), full tree 371/371; consumer gated off |

## Architecture, patterns and release docs

- [ADR 0001 — database table consolidation](../adr/0001-database-table-consolidation.md)
- [ADR 0002 — architecture style](../adr/0002-architecture-style.md)
- [ADR 0003 — module communication](../adr/0003-module-communication.md)
- [ADR 0004 — data ownership](../adr/0004-data-ownership.md)
- [ADR 0005 — broker evolution](../adr/0005-broker-evolution.md)
- [Quality analysis](../design/quality-analysis.md) (one-page assessment; note
  some branch-scoped wording is older than merged `main`, see known gaps)
- [Adapter pattern note](../patterns/adapter.md) (new in A6; includes the
  pattern-to-folder map for all five patterns)
- [State](../patterns/state.md), [Strategy](../patterns/strategy.md),
  [Chain of Responsibility](../patterns/chain-of-responsibility.md),
  [Observer](../patterns/observer.md)
- [Deployment comparison](../deployment/comparison.md) and
  [local deployment runbook](../deployment/local-runbook.md)
- [A6 evidence: Must-story trace, outage run and delivery status](evidence.md)
- [8-minute demo guide](../release/demo.md)
- [Final report (PDF)](../release/final-report.pdf)

## A6 release actions and known gaps

1. **Notification publisher/outbox:** PR #62 provides a gated RabbitMQ
   consumer and topology, and Stage A in-app notification tests pass, but V12
   `outbox_events`, the relay, production `PaymentOutcome.v1` publishing and
   end-to-end completion/failure SMS remain missing. HC3/HC5 and US #15/#23
   stay Partial; broker consumer defaults off.
2. **Other Must-story gaps (5 Partial of 20):** US #11 (HC1
   after-completion replay not separately proven), US #14 (HC2 literal
   ElectroCo 12s end-to-end run missing), US #15 (HC6 Proven but customer
   notification leg missing), US #16 (HC8 full new-biller onboarding
   acceptance test missing) and US #23 (HC3/HC5 publisher/SMS end-to-end).
   US #9 (real inquiry defaults), US #19 (daily-limit race proof) and US #26
   (velocity-block audit append) are Pass after PR #64; only HC4 and HC6 are
   Proven.
3. **Performance:** no request-latency or throughput benchmark has been
   measured. Do not infer performance figures from test timings. The A6
   outage run is a continuity check, not a load test.
4. **Hosted deployment/rollback not executed:** `.github/workflows/ci.yml`
   defines a main-only `deploy` job for a self-hosted `[paylink-local]`
   runner, but no such runner, host `.env`, previous deployed manifest or
   hosted rollback has run. K6 recorded only a local disposable Compose
   rehearsal (`paylink-k6-rehearsal`), and the A6 outage run is a local
   continuity check (`paylink-a6-outage`, cleaned up), not a hosted deploy.
5. **K6 data-ownership exceptions:** ADR 0004 records two existing boundary
   exceptions for follow-up (`JdbcPaymentStore` writes `biller_attempts`;
   `JdbcSettlementStore` joins `billers` for report reads).
6. **Documentation/evidence defects found in A6:** `README.md` contains
   duplicated merge paragraphs around the demo/Web app text; `scripts/demo.sh`
   at `bff7178` fails `bash -n` (exit 2) because the `BLOCKED` heredoc at line
   125 is unterminated and swallows later heredocs before EOF;
   `docs/design/quality-analysis.md` retains older branch-scoped wording
   (e.g. live callbacks off / E1-E2 on branch); and the CI domain-coverage
   shell step sums nested package counters, printing 7,512/8,106 = 92.67%
   compared with JaCoCo's unique package-level 1,875/2,021 = 92.78% (both
   pass the >70% gate). All were outside the approved A6 edit list and left
   untouched; the demo guide uses the working web UI.
7. **Final tag/submission:** the `final` tag, tag CI verification, course
   PDF upload and receipt have not been done. They require separate explicit
   user approval after review/merge and must point at the approved tagged
   commit containing this evidence pack.
