# Phase 2 Evidence Index

**Snapshot:** 2026-12-18. `origin/main` is `def405d`, the merge commit for
PR #78 (`feat/final-release-gaps`, final release-gap slice: V14 push-token
contract and `--renew-anon-volumes` deploy fix), on top of
PR #77 (`feat/k2-audit-indexes`: V13 audit indexes/removed redundant lookup
index and RabbitMQ tmpfs fix, after syncing PR #70–#75), on top of
PR #76 (`docs/z2-z3-stage-b-docs`, merge `3a78b71`), PR #75
(`docs/e6-final-evidence-refresh`, merge `f5e1b60`) and PR #74
(`docs/e5-evidence-cleanup`, docs cleanup `5ff5368`), after PR #73
(`feat/payment-event-outbox`, E5 V12 transactional outbox, confirm/retry
relay and Stage B broker consumers: red `b5491df`, green `ee6b189`, docs
`6054289`, sync merges `5269f18` and `56c629f`, merge `b77ea93`), PR #72
(`docs/z5-real-deployment`, real Z5 deployment and rollback evidence, docs
`1855e16`, merge `39ead82`), PR #71 (`feat/agent-assisted-payment`,
agent-assisted payment admission, red `ba054ad`, green `8593d5a`, sync
`70abf8c`, docs `384c705`, merge `61dc73b`), PR #70
(`fix/demo-skipped-heredoc`, repaired `scripts/demo.sh` and aligned README/demo
docs, merge `9c3abd6`), PR #69 (`docs/evidence-index-refresh`, merge
`e7302b7`), PR #65 (`feat/deploy-v2-probe`, ElectroCo v2 deploy probe, merge
`7a7e24c`), PR #68 (`docs/a6-evidence-release`, A6 docs pack: adapter pattern
note, demo guide, final report and evidence refresh, merge `faf698a`), PR #67
(`feat/hc-payment-events`, production in-process payment-outcome publishing,
HC1–HC8 acceptance tests and K2 idempotency/audit hardening, merge `d529857`),
PR #66 (`feat/demo-workload`, Z6 workload driver and measured run, merge
`9297247`), PR #64 (`feat/e1-e2-gaps`, red `966b523`, green `1d8d63e`, synced
with `56263e0` as `fb7c2ec`, docs `ac85ca4`, merge `bff7178`), PR #62
(`feat/notification-broker-consumer`, merge `56263e0`), PR #59
(`feat/demo-payment`, merge `a725b7d`), PR #63 (`feat/support-payment-view`,
merge `b52732d`), PR #61 (`feat/a3-callback-activation`, merge `1920037`),
PR #60 (`feat/demo-payment-flip`, `6c303eb`), PR #58
(`feat/settlement-lookup`, merge `27d6649`), PR #57 (K6 data ownership,
`55d3fa0`), PR #56 (K5 completion / HC4, `8220f38`), PR #55 (E4 timeout/retry,
`f64ad9d`), PR #54 (E4 resolution, `02a25a6`), PR #53 (E3 dispatch,
`c2a2fce`), PR #52 (E6 docs, `ead4a00`) and PR #33 (payment lifecycle,
`5f2c032`). PR #78 merged as `def405d` adds the V14 push-token contract and
the `--renew-anon-volumes` deploy fix (main run 50361309436 passed `build` and
`Deploy to local host`); the local `feat/a4-stage-b-finish` branch also adds
the A4 Compose settlement-dir/volume/sample-CSV wiring and live smoke. Earlier
rows below remain historical snapshots; commit links are immutable GitHub links
and local file links point to files on `main`.

**Stage B merged (2026-12-18):** PR #73 merged E5/V12 into `main` as `b77ea93`:
`outbox_events`, transactional `OutboxPort` enqueue for `PaymentOutcome.v1`
and `SettlementFileReady.v1`, the confirm/retry relay, notification broker
cutover and the reconciliation broker consumer. Compose enables the relay and
both consumers by default; outside Compose the broker flags remain `false` and
Stage A in-app delivery is the fallback. Full local validation on merged tree
`5269f18` and after the PR #72 docs sync passed **412/412** tests with a
disposable Compose smoke; hosted CI for PR #73 passed on head `56c629f` (runs
[50335526838](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50335526838)
`pull_request` 7m57s and
[50335518579](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50335518579)
`push` 6m23s). Main push run
[50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652)
on `b77ea93` also passed `build` (8m23s) and `Deploy to local host` on
`paylink-local-wsl` (all steps green; ElectroCo v2 probe payment
`PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1` `Completed`, wallet `147.50`/`0.00`,
manifest recorded).

**A4 Stage B finish (2026-12-18, local branch `feat/a4-stage-b-finish`):**
commits `db9521f` and `c160da5`, merged locally with `origin/main` `def405d`
pending separate commit/push approval. Base Compose mounts the named volume
`settlement-files` at
`/app/settlement-files`, sets `PAYLINK_SETTLEMENT_DIR=/app/settlement-files`
and `PAYLINK_RECONCILIATION_CRON` (default nightly `0 0 1 * * *`), and ships
the synthetic sample `docs/release/ELECTROCO-2026-12-14.csv.example`; demo
guide, runbook and A4 evidence are updated. Disposable stack
`paylink-a4-smoke` imported the sample through the cron scan (`PROCESSED`,
`new=true`), published the `SettlementFileReady` outbox row (`attempt_count=1`),
delivered it to the `paylink.reconciliation` consumer with empty DLQ, returned
the Support report (`recordCount=1`, `discrepancyCount=1`,
`MISSING_LOCAL_PAYMENT`/`OPEN`), and a replay scan returned `new=false` with
all counts unchanged (`1/1/1/1`); stack and volumes removed.

**PR #77 main update (2026-12-18):** `d8ede56` merges K2
`V13__k2_audit_indexes.sql` (drops the redundant
`idempotency_records_lookup_idx`, adds `audit_events (occurred_at DESC, id DESC)`
and `actor_account_id` indexes) and the RabbitMQ `/var/lib/rabbitmq` tmpfs fix;
V13 was validated on synced branch head `5766b52` with **414/414** local tests,
Spotless clean, coverage met and `target/app.jar` built.

**Z5 deployment update (2026-12-18):** on `main` `61dc73b`, run
[50313104454](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50313104454)
deployed on the self-hosted runner `paylink-local-wsl` and the rollback drill
passed on `paylink-local`, completed by Mariam Azzam; see
[Z5 deployment evidence](evidence.md).

## Tested heads and validation

| Tested SHA | Tree / scope | Validation actually run | Result | Source |
|---|---|---|---|---|
| `def405d` (PR #78 merge; V14 push-token + deploy fix validated on the final `feat/final-release-gaps` tree merged as `def405d`) | Final release-gap slice: V14 `accounts.push_token`, `PUT /api/v1/me/push-token`, `AccountContact.pushToken`, real contact mapping, `--renew-anon-volumes` deploy/runbook fix, refreshed evidence/report; mock biller URLs overridden to an unused local port for the local run so deployed paylink-local mocks did not answer the unreachable-biller test | Focused push-token/migration/notification set 29/29; full `clean verify -B` on final tree (Java 21.0.13.1, Docker/Testcontainers); disposable Compose reproduction of legacy anonymous-volume vs `--renew-anon-volumes`; `docker compose --env-file .env.example config --quiet`; `bash -n scripts/demo.sh` | Full **423 tests, 0 failures, 0 errors, 0 skipped** across 81 Surefire XML reports; Spotless 335 files clean; JaCoCo domain LINE **1,946 / 2,104 = 92.49%**; coverage gate met; `target/app.jar` built (71,348,896 bytes); BUILD SUCCESS in 8m05s; deploy fix validated in disposable project; main push run 50361309436 on `def405d` passed `build` and `Deploy to local host` | [Z2 push-token / Z5 deploy-fix evidence](evidence.md#z2--account-push-token-and-real-push-destinations-v14-final-slice) |
| `d8ede56` + A4 branch `feat/a4-stage-b-finish` (`db9521f`, docs `c160da5`) | K2 V13 audit indexes (`V13__k2_audit_indexes.sql`) and RabbitMQ tmpfs compatibility; A4 Compose settlement-dir/volume/sample CSV work (no Java change) | A4 branch full `.\mvnw.cmd verify -B` on `db9521f` (V12+V13) and V13 branch head `5766b52`; plain `docker compose` six-service health; A4 disposable `paylink-a4-smoke` live smoke | **414 tests, 0 failures, 0 errors, 0 skipped** across 79 Surefire XML reports on `db9521f`; Spotless 327 files clean; JaCoCo domain LINE **1,939 / 2,094 = 92.60%**; coverage gate met; `target/app.jar` built (BUILD SUCCESS in 10m30s); A4 smoke imported `ELECTROCO-2026-12-14.csv` `PROCESSED`, outbox row published (`attempt_count=1`), broker consumer processed, DLQ empty, Support report returned 1 record/1 `MISSING_LOCAL_PAYMENT` discrepancy, replay `new=false` and counts stayed `1/1/1/1`; stack removed | [K2/A4 evidence](evidence.md) / prompt log |
| `b77ea93` (`origin/main` merge of PR #73; tree equal to PR head `56c629f`, application code identical to tested `5269f18`) | E5 V12 transactional outbox (PDF E5 p.7): `outbox_events`, `OutboxPort` enqueue for `PaymentOutcome.v1` and `SettlementFileReady.v1`, confirm/retry relay, notification cutover and reconciliation broker consumer; red `b5491df`, green `ee6b189`, docs `6054289`, sync merges `5269f18` (PR #70/#71) and `56c629f` (PR #72 docs) | Red `OutboxDeliveryTest` 5 failures (missing V12); focused `OutboxDeliveryTest` 5/5; listener/config tests 9/9; merged focused set 19/19; full `.\mvnw.cmd verify -B` on merged tree `5269f18` and on the PR #72 docs-synced tree (Java 25.0.2, Docker/Testcontainers); `docker compose config --quiet`; disposable Compose smoke; hosted CI on PR #73 | Focused **19/19** merged; full **412 tests, 0 failures, 0 errors, 0 skipped** across 78 Surefire XML reports; Spotless 326 files clean; JaCoCo domain LINE **1,939 / 2,094 = 92.60%**; coverage gate met; `target/app.jar` built (71,337,559 bytes); **BUILD SUCCESS** in 7m01s (post-docs-sync run 412/412 in 7m49s); hosted PR CI **PASS** (runs 50335526838, 50335518579); main push run 50337132652 `build` **PASS** (8m23s) and `Deploy to local host` **PASS** (probe payment `PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1` `Completed`, wallet `147.50`/`0.00`); Compose smoke: all six healthy, live payment `PL-FED42CFC639E47C3A232E6DB8C906E90` `Completed`, outbox row published (`attempt_count = 1`), SMS `SENT`, both queue consumers/bindings present | [E5 evidence](evidence.md#e5--transactional-outbox-relay-and-broker-cutover) / prompt log |
| `61dc73b` | `origin/main` merge of PR #71 (`feat/agent-assisted-payment`); Z5 real deployment + rollback drill | GitHub Actions run [50313104454](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50313104454) `build` success; `Deploy to local host` success on `paylink-local-wsl`; rollback drill on the same `paylink-local` project/volume | Six healthy containers; health `UP`, OpenAPI `3.1.0`; ElectroCo v2 probe payment `PL-1A2E07D5E9144409AB0B195885767308` `Completed`, wallet `147.50`/`0.00`; rollback to `9c3abd6` and forward to `61dc73b` kept data counts `1/1/3/7/1/1/5/3/3` unchanged | [Z5 deployment evidence](evidence.md) / local runbook |
| `70abf8c` (branch `feat/agent-assisted-payment`, merged as PR #71 `61dc73b`) | Agent-assisted payment (E3 p.5 / E2 p.4 step 03): `POST /api/v1/agent/customers/{customerId}/payments`, red `ba054ad`, green `8593d5a`, sync merge `70abf8c` with `origin/main` `e7302b7` | Focused `AgentPaymentApiTest` 5/5; customer-path regression 24/24; full `.\mvnw.cmd verify -B` on merged tree (Java 25.0.2, Docker/Testcontainers) | Focused **5/5** green (red: 4 failures, 1 error); regression **24/24**; full **398 tests, 0 failures, 0 errors, 0 skipped** across 75 Surefire XML reports; Spotless 312 files clean; JaCoCo domain LINE **1,906 / 2,061 = 92.48%**; coverage gate met; `target/app.jar` built (71,311,175 bytes); **BUILD SUCCESS** in 5m57s; hosted PR #71 CI **PASS** | [E3 agent-assisted evidence](evidence.md) / prompt log |
| `7a7e24c` | `origin/main` merge of PR #65 (probe), after PR #68, #67, #66, #64; main at the Z4 refresh snapshot | Local `.\mvnw.cmd verify -B` on a fresh checkout (Java 21.0.13.1, Docker/Testcontainers) | **393 tests, 0 failures, 0 errors, 0 skipped** across 74 Surefire XML reports; JaCoCo domain LINE coverage **7,564 / 8,194 = 92.31%**; coverage gate met; `target/app.jar` built; **BUILD SUCCESS** in 6m07s | This Z4 refresh, 2026-12-18 |
| `d529857` | PR #67 merge (`feat/hc-payment-events`): production in-process `PaymentOutcomeEvent` publishing, HC1–HC8 acceptance tests, K2 hardening (`fb246f2`, `3bbab0c`, `2613bc3`, `0fb0885`, `0d15e1e`, `264616c`) | Focused Karim set; full `verify -B` (recorded in PR #67 prompt row; re-verified as part of the `7a7e24c` run and the 412-test E5 runs) | Focused **51/51** post-sync (47/47 pre-sync), 0 failures/errors/skips; full **393/393**, 0 failures/errors/skips; Spotless and coverage met; `target/app.jar` built; BUILD SUCCESS | PR #67 evidence / prompt log |
| `9297247` | PR #66 merge (`feat/demo-workload`): Z6 workload driver (`scripts/workload.py`) + measured local run | Driver smoke 4/4; full run over 1,500 `PrepareWallets` customers on disposable Compose project `paylink-load-test` (app `b52732d`) | **6,000 planned / 6,000 admitted / 0 errors** in 60.7s; per-second buckets averaged 100.0/s but ranged 23–135 (19/60 below 95, strict every-second target not met); inquiry+pay latency p50 939.2ms, p95 1,677.6ms, max 3,260.8ms at concurrency 100; **all 6,000 eventually Completed** after a 213.2s outcome phase; local-machine result only | [Z6 evidence](evidence.md) / prompt log |
| `7a7e24c` | PR #65 merge (`feat/deploy-v2-probe`): always-on ElectroCo v2 payment probe in the deploy job, runbook update | Throwaway-container YAML/structure parse of `ci.yml`; disposable deploy-override Compose project `paylink-probe-test` (all six healthy); identical probe code extracted from `ci.yml` run live | YAML parsed, probe Python compiled (109 lines), stale `PAYLINK_DEPLOY_PROBE_V2_PAYMENT` gate gone; quote 350.00/2.50/352.50, payment `PL-FBFF560B267A4EB19CF40D5C8A662628` `SentToBiller -> Unknown -> Completed`, wallet `147.50`/`0.00`, no token in output; hosted deployment not executed at that time (later executed in the Z5 row above) | [Z5 evidence](evidence.md) / prompt log |
| `bff7178` | `origin/main` merge of PR #64; tree `1b95e816b57c92a57b9416c6e4f00fd34e4a4716` (identical to PR #64 head `ac85ca4`) | Local `.\mvnw.cmd verify -B` on fresh `bff7178` checkout (Java 21, Docker/Testcontainers) | **380 tests, 0 failures, 0 errors, 0 skipped** across 67 Surefire XML reports; Spotless kept 301 files clean; JaCoCo unique LINE counters: domain **1,875 / 2,021 = 92.78%**, overall **5,175 / 5,938 = 87.15%**; coverage checks met; `target/app.jar` built (71,304,779 bytes, SHA-256 prefix `6bc7a6a86113e54d`); **BUILD SUCCESS** in 5m20s | A6 local validation log |
| `ac85ca4` | PR #64 head (`feat/e1-e2-gaps`, docs commit on `fb7c2ec`); tree equal to merge `bff7178` | GitHub Actions CI runs [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) (`pull_request`) and [50289584841](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289584841) (`push`) | **PASS**; build, Spotless, tests, coverage >70% gate, Compose config/build/up, health and OpenAPI checks passed; deploy skipped (not main push) | Hosted CI |
| `fb7c2ec` | PR #64 merge of `origin/main` `56263e0` into `feat/e1-e2-gaps` (pre-docs) | PR #64 recorded focused and full runs | Red `966b523` focused 28 run: 9 failures, 2 errors (daily-limit proof 1/1 passed immediately); green focused 29/29; full **367/367** pre-merge and **380/380** merged, 0 failures/errors/skips; Spotless, coverage and `target/app.jar` passed | PR #64 evidence |
| `50290713169` | Main push CI on `bff7178` (historical A6 snapshot) | GitHub Actions run [50290713169](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50290713169) | Was pending at the A6 snapshot; later main runs through PR #73 supersede it. Previous main run [50286783668](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50286783668) on `56263e0` was cancelled. | Hosted CI run list |
| `6ca69dd` | PR #62 head (feat/notification-broker-consumer); tree equal to merge `56263e0` | Hosted CI runs [50285808873](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50285808873) (`pull_request`) and [50285801050](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50285801050) (`push`); fresh local `verify -B` on `56263e0` | Hosted CI **PASS**; local historical run **371/371** (65 XML reports), domain gate met; consumer was gated off at that snapshot (Stage B activation later merged in PR #73). | [Z3 broker evidence](evidence.md) / hosted CI |
| `2ef0f2f` | PR #59 head (feat/demo-payment); tree equal to merge `a725b7d` | Hosted CI runs [50284742117](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50284742117) (`pull_request`) and [50284732009](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50284732009) (`push`); local `DemoUiTest` 1/1 and `node --check`; live Compose smoke on the earlier branch | Hosted CI **PASS**; `DemoUiTest` and syntax check passed; the earlier live CLI smoke reached `SentToBiller -> Unknown` and stopped before final states because dispatch did not yet call the resolver (E4 resolver/worker merged later). Do not claim a recorded final `Completed`/`Refunded` video. | [Demo evidence](evidence.md) / hosted CI |
| `4f382e0` | PR #63 head (feat/support-payment-view); tree equal to merge `b52732d` | Hosted CI runs [50283668282](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50283668282) (`pull_request`) and [50283425793](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50283425793) (`push`); local focused `SupportPaymentApiTest` 5/5; full verify 362/362 on pre-PR-#61 tree and 363/363 on merged `1920037` tree | Hosted CI **PASS**; focused and full local runs passed; Support read endpoint is merged. | [Support evidence](evidence.md) / hosted CI |
| `43c7c7a` | PR #61 head (feat/a3-callback-activation); tree equal to merge `1920037` | Hosted CI runs [50280658483](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50280658483) (`pull_request`) and [50280610833](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50280610833) (`push`); green `0d59b97` focused 17/17, mock 6/6, full 358/358 | Hosted CI **PASS**; HC6 callback activation merged and proven end-to-end. | [A3 evidence](evidence.md) / hosted CI |
| `057043e` | ElectroCo v2 green (range `e9c6c50..057043e`) | Focused `ElectroCoV2ContractTest,BillerContractTest`; mock tests; full `verify -B` | 10/10 app, 9/9 mock; **290/290** full; Spotless, coverage and `target/app.jar` passed | [A5 evidence](evidence.md) |
| `7874c85` | PR #33 head (payment lifecycle); tree `ccc32ba`, merge `5f2c032` | Local `verify -B`; hosted CI run `50190877296` (`pull_request`) | **332 tests** local, 0 failures/errors/skips; hosted CI **PASS** | [PR #33](https://github.com/NOT-Kimo/PayLink_Project/pull/33) |
| working tree on `feat/payment-dispatch` | E3 dispatch after hold commit (base `ead4a00`) | Focused dispatch + admission + status + replay; full `verify -B` | 24/24 focused; **338/338** full; coverage met; JAR built | [Dispatch evidence](evidence.md) |
| `8220f38` | K5 completion / HC4 acceptance (PR #56 merge) | Focused `Hc4ConcurrentPaymentAcceptanceTest`; full `verify -B` after hold-latch hardening and `spring.properties` | 1/1 focused; **348/348** full; domain coverage 1746/1879 (92.92%); JAR built; no Surefire kill timeout | [K5 evidence](evidence.md) |
| working tree on `docs/k6-ownership` | K6 ADR 0004 and local rollback rehearsal (range from `8220f38`) | Targeted migration tests 42/42; disposable Compose project `paylink-k6-rehearsal` with previous `f64ad9d` and candidate `8220f38` | Fresh V1–V10 and saved-V1 upgrade validated; local rollback health/business checks passed; **no hosted deploy claimed at that snapshot** (real deploy later executed, Z5 row above) | [K6 evidence](evidence.md) / [ADR 0004](../adr/0004-data-ownership.md) |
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
end-to-end gap remains; **Pending** = not implemented. **All eight HC1–HC8 are
Proven on `d529857`/`7a7e24c`, and the acceptance tests also pass in the
412-test PR #73 merged runs (`5269f18`/`56c629f`).** Production payment-outcome
publishing is in-process after commit by default (PR #67:
`PaymentResolutionService` publishes `PaymentOutcomeEvent` and
`PaymentOutcomeEventAdapter` delivers it to `PaymentOutcomeNotifier`). Stage B
is merged in PR #73 (`b77ea93`): V12 `outbox_events`, the confirm/retry relay
and both broker consumers; Compose enables the relay/consumers by default,
while non-Compose tests keep the broker flags off and exercise the Stage A
fallback.

| HC | Required outcome | Status | Evidence / final status at `b77ea93` |
|---|---|---|---|
| HC1 | Same payment twice -> one payment, one charge, second returns first result | **Proven** | `Hc1ReplayAfterCompletionAcceptanceTest` 1/1 (`sameKeyReplayAfterCompletionReturnsOriginalResponseAndPostsNothingTwice`): after completion, replaying the same key through admission returns the original response and posts nothing twice; `PaymentReplayTest` 1, `PaymentAdmissionApiTest` 11 and `IdempotencyPortIntegrationTest` 2 cover concurrent/saved-response replay. PR #67, passes in the fresh 393-test `7a7e24c` run and the 412-test PR #73 runs. |
| HC2 | ElectroCo takes 12s -> `Unknown`, money stays held, retried later | **Proven** | `Hc2DelayedElectroCoAcceptanceTest` 2/2: the literal ElectroCo v2 delayed fixture (12s) against the real adapter, dispatch, retry worker and PostgreSQL with the 10s deadline becomes `Unknown` with the hold kept, then a status query completes once with the original reference; non-final answers stop after three queries keeping the hold. `UnknownRetryTest` 5 covers the clock-controlled path. PR #67, passes in the fresh 393-test `7a7e24c` run and the 412-test PR #73 runs. |
| HC3 | AquaCo refuses -> `Failed`, hold released, customer SMS with reason | **Proven** | `Hc3RefusalSmsAcceptanceTest` 1/1: refused AquaCo `OVER_BILL` payment becomes `Failed` then `Refunded`, releases once, and the SMS row contains the clear reason via the production after-commit outcome publisher and notifier; plus `PaymentResolutionTest` 6 and `WalletReleasePortIntegrationTest` 7. PR #67, passes in the fresh 393-test `7a7e24c` run and the 412-test PR #73 runs; Stage B notification consumer replay/outage coverage in PR #73. |
| HC4 | Two payments same wallet at once, balance covers one -> one succeeds, other Rejected, balance never negative | **Proven** | `Hc4ConcurrentPaymentAcceptanceTest` 1 (real PostgreSQL, secured POST, biller hold latch): funded `500.00`, simultaneous `352.50` admissions yield one `202`/`FundsHeld`/`SentToBiller` winner and one persisted `422`/`Rejected` loser; one `HELD` `352.50` hold; balances `147.50` available / `352.50` held; after release one `CONFIRMED` capture to `Completed` with `DUPLICATE` replays, balanced journals, no negative balance. Passes in the fresh 393-test `7a7e24c` run and the 412-test PR #73 runs. |
| HC5 | SMS provider down when payment completes -> payment completes, SMS retried then undelivered | **Proven** | `Hc5SmsOutageAcceptanceTest` 1/1 (`paymentCompletesWhileSmsFailsFourAttemptsThenBecomesUndelivered`): the payment completes while the SMS provider is down; the notification retries then ends `UNDELIVERED` after the configured attempts, proving the completion-to-SMS path through the production after-commit outcome publisher (PR #67); plus templates/retries/dedupe tests. Stage B notification broker path merged in PR #73 (Compose enables it; Stage A remains the non-Compose fallback). Passes in the fresh 393-test `7a7e24c` run and the 412-test PR #73 runs. |
| HC6 | TopUpNet calls success callback twice -> completes once, second ignored/logged | **Proven** | `TopUpCallbackEndToEndTest` 1 (production default config + PostgreSQL) proves wrong-token 401/no row, then two success callbacks with the shared local-demo token: first `PROCESSED`/`CONFIRMED` completes once, captures one hold, posts one capture journal and one `RESOLUTION` attempt; duplicate `200 DUPLICATE` with `duplicate_count` 1 and no second capture/resolution/balance change. `TopUpCallbackTest` 12 and mock `TopUpNetContractTest` 6/6. Red `6b3d6f2`, green `0d59b97`, merge `1920037`; passes in fresh 393-test `7a7e24c` run and 412-test PR #73 runs. |
| HC7 | Settlement lists a payment PayLink has as Failed -> discrepancy flagged for support | **Proven** | `Hc7SettlementMismatchAcceptanceTest` 1/1 (`settlementSuccessForLocalRefundedPaymentFlagsDiscrepancyAndKeepsMoneyAsPosted`): a real `Failed`/`Refunded` payment against a settlement `SUCCESS` row flags a Support discrepancy and keeps the money as posted (no reversal); plus `SettlementReportTest` 16, `SettlementLookupTest` 4 and production `JdbcPaymentLookup` with V11 enabled by default (`27d6649`). PR #67, passes in the fresh 393-test `7a7e24c` run and the 412-test PR #73 runs. |
| HC8 | New biller requires only integration + config; ElectroCo v2 change isolated | **Proven** | `Hc8NewBillerOnboardingAcceptanceTest` 1/1 (`newBillerOnboardedWithOnlyAdapterAndConfigurationHandlesInquiryPaymentAndResolution`): a new biller is onboarded with only an adapter and configuration and handles inquiry, payment and resolution; ElectroCo v2 (`711ff4f` red, `057043e` green) changed only adapter/config/mock/README/tests (8 files, no Payment/Catalog/Fees/Wallet). PR #67, passes in the fresh 393-test `7a7e24c` run and the 412-test PR #73 runs. |

## TDD and proof links

| Ticket / slice | Red commit | Green commit | Focused / full result |
|---|---|---|---|
| E3 customer admission | [`3646a36`](https://github.com/NOT-Kimo/PayLink_Project/commit/3646a36) | [`a826c66`](https://github.com/NOT-Kimo/PayLink_Project/commit/a826c66) | 11 red failures on missing route; green 12/12, full 256/256 |
| E3 payment state machine | [`75bb0d3`](https://github.com/NOT-Kimo/PayLink_Project/commit/75bb0d3) | [`8b9a9b1`](https://github.com/NOT-Kimo/PayLink_Project/commit/8b9a9b1) | Red 4 run, 3 failed; green 16/16, full 304/304 |
| E3 payment status read | [`493e21b`](https://github.com/NOT-Kimo/PayLink_Project/commit/493e21b) | [`0227679`](https://github.com/NOT-Kimo/PayLink_Project/commit/0227679) | Red 6 run, 5 failed; green 18/18, full 310/310 |
| E3 dispatch after hold commit | [`c1c00c0`](https://github.com/NOT-Kimo/PayLink_Project/commit/c1c00c0) | working tree on `feat/payment-dispatch` | Red 6 run, 4 failed, 1 error; green 24/24 focused, full 338/338 |
| E3 agent-assisted payment (PR #71) | [`ba054ad`](https://github.com/NOT-Kimo/PayLink_Project/commit/ba054ad) | [`8593d5a`](https://github.com/NOT-Kimo/PayLink_Project/commit/8593d5a), sync merge `70abf8c`, docs `384c705`, merged `61dc73b` | Red 5 run: 4 failed, 1 error (404 missing endpoint); green focused `AgentPaymentApiTest` 5/5, customer-path regression 24/24, full **398/398** on merged tree `70abf8c`; merged in `61dc73b` (tree equal to PR head `f2c8d5d`) |
| E5 V12 outbox + relay + Stage B consumers (PR #73) | [`b5491df`](https://github.com/NOT-Kimo/PayLink_Project/commit/b5491df) | [`ee6b189`](https://github.com/NOT-Kimo/PayLink_Project/commit/ee6b189), docs `6054289`, sync merges `5269f18` and `56c629f`, merged `b77ea93` | Red `OutboxDeliveryTest` 5 failures (missing V12); green focused 5/5, listener/config 9/9, merged focused 19/19, full **412/412** on merged tree and PR #72 docs-synced tree; disposable Compose smoke passed; hosted PR CI **PASS** (runs 50335526838, 50335518579) |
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
| PR #62 broker consumer prep | listener unit test compile failure | PR #62 head `6ca69dd` | 8 broker tests (unit + RabbitMQ Testcontainers), full tree 371/371; consumer gated off until PR #73 |
| PR #67 outcome publishing + HC1–HC8 acceptance + K2 hardening | `3bbab0c`, `2613bc3` (HC acceptance tests); velocity/idempotency tests `0d15e1e` | [`fb246f2`](https://github.com/NOT-Kimo/PayLink_Project/commit/fb246f2) (publish outcomes), `0fb0885` (audit/idempotency hardening), merge `d529857` | Focused Karim set 47/47 pre-sync and 51/51 post-sync; full **393/393** (0 failures/errors/skips) on the `7a7e24c` combined tree; all HC1–HC8 Proven |
| PR #66 Z6 workload driver + measured run | — | [`ccc5f8e`](https://github.com/NOT-Kimo/PayLink_Project/commit/ccc5f8e), merge `9297247` | Smoke 4/4 Completed; full run 6,000 planned / 6,000 admitted / 0 errors, all 6,000 eventually Completed; local disposable stack |
| PR #65 Z5 ElectroCo v2 deploy probe | — | [`fd43648`](https://github.com/NOT-Kimo/PayLink_Project/commit/fd43648), merge `7a7e24c` | YAML/structure parse in throwaway container; identical probe code passed live on disposable deploy-override stack (wallet `147.50`/`0.00`); hosted deploy not executed at that time (real deploy and rollback drill recorded in the next row) |
| Z5 first real deployment + rollback drill | — | Run [50313104454](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50313104454) on `main` `61dc73b` | `Deploy to local host` success on `paylink-local-wsl`; health `UP`, OpenAPI `3.1.0`; ElectroCo v2 probe payment `PL-1A2E07D5E9144409AB0B195885767308` `Completed`, wallet `147.50`/`0.00`; rollback to `9c3abd6` and forward to `61dc73b` kept data counts `1/1/3/7/1/1/5/3/3` unchanged |

## Architecture, patterns and release docs

- [ADR 0001 — database table consolidation](../adr/0001-database-table-consolidation.md)
- [ADR 0002 — architecture style](../adr/0002-architecture-style.md)
- [ADR 0003 — module communication](../adr/0003-module-communication.md)
- [ADR 0004 — data ownership](../adr/0004-data-ownership.md)
- [ADR 0005 — broker evolution](../adr/0005-broker-evolution.md)
- [Quality analysis](../design/quality-analysis.md) (one-page assessment
  refreshed at `b77ea93`: measured local Z6 workload, HC1–HC8, E5 broker
  evidence)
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

## Known gaps and release status at `b77ea93`

1. **Notification delivery:** Stage A in-process after-commit publishing is
   merged in PR #67 and remains the default outside Compose/tests. Stage B is
   merged in PR #73 (`b77ea93`): V12 `outbox_events`, the confirm/retry relay
   to `paylink.events`, the notification broker consumer cutover and the
   reconciliation broker consumer with DLQ. Compose enables
   `PAYLINK_EVENTS_RELAY_ENABLED`, `PAYLINK_NOTIFICATIONS_BROKER_ENABLED` and
   `PAYLINK_RECONCILIATION_BROKER_ENABLED` by default; non-Compose defaults
   stay `false` and exercise Stage A fallback. Compose also mounts the
   `settlement-files` volume at `/app/settlement-files` and scans it on
   `PAYLINK_RECONCILIATION_CRON`; the A4 live Compose smoke (sample CSV ->
   outbox -> broker consumer -> Support report, replay unchanged) passed on
   2026-12-18. Real push destinations are wired through V14
   `accounts.push_token`, the CUSTOMER-only write-only
   `PUT /api/v1/me/push-token` endpoint, `AccountContact.pushToken`, and the
   real contact adapter mapping; a missing token still sends SMS only.
2. **Performance measured (local, Z6):** on a disposable local stack
   (`paylink-load-test`, app `b52732d`, 1,500 customers prepared through
   `PrepareWallets` with up to 4 payments each), `scripts/workload.py`
   scheduled 6,000 ElectroCo payments at 100/s for 60s: **6,000 admitted,
   0 errors** in 60.7s. Per-second accepted buckets averaged 100.0/s but
   ranged 23–135 (19 of 60 buckets below 95, so the strict every-second
   target is reported as not met); inquiry+pay latency p50 939.2ms, p95
   1,677.6ms, max 3,260.8ms at concurrency 100; all 6,000 eventually
   `Completed` after a 213.2s outcome-polling phase through the `Unknown` →
   +1m retry path. This is a local-machine measurement, not a hosted capacity
   claim; V12 relay throughput under backlog and hosted load were not
   benchmarked.
3. **Hosted deployment/rollback - executed 2026-12-18:** on `main` `61dc73b`,
   run [50313104454](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50313104454)
   deployed to `paylink-local-wsl` (labels `self-hosted`, `paylink-local`)
   with health/OpenAPI and the ElectroCo v2 payment probe green (payment
   `PL-1A2E07D5E9144409AB0B195885767308` `Completed`, wallet
   `147.50`/`0.00`) and wrote the manifest. A rollback drill on the same
   `paylink-local` project to previous main `9c3abd6` and back to `61dc73b`
   kept data counts `1/1/3/7/1/1/5/3/3` unchanged. Runner setup, host env and
   rollback artifact are documented in the
   [local runbook](../deployment/local-runbook.md) and
   [Z5 evidence](evidence.md); completed by Mariam Azzam; keep the WSL runner
   host online for future `main` pushes. The later main push run
   [50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652)
   on `b77ea93` (PR #73/V12) also passed `build` and `Deploy to local host`,
   with probe payment `PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1` `Completed` and
   wallet `147.50`/`0.00`. The merge run on `d8ede56` (50352763523) passed the
   hosted build but its deploy step failed because Compose preserved the old
   RabbitMQ anonymous volume over the new tmpfs mount (`eacces` reading
   `.erlang.cookie`). The fix adds `--renew-anon-volumes` to the
   deploy/runbook commands; a disposable reproduction confirmed the old
   anonymous volume is preserved over tmpfs without it and replaced by empty
   tmpfs with it, while PostgreSQL's named `pgdata` volume is untouched. Main
   push run [50361309436](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50361309436)
   on `def405d` (PR #78 merge) then passed `build` and `Deploy to local host`
   on `paylink-local-wsl`, confirming the fix.
4. **K6 data-ownership exceptions:** ADR 0004 records two existing boundary
   exceptions for follow-up (`JdbcPaymentStore` writes `biller_attempts`;
   `JdbcSettlementStore` joins `billers` for report reads).
5. **Documentation/evidence refreshed:** the `scripts/demo.sh` heredoc defect
   at `7a7e24c` is fixed in PR #70 (`9c3abd6`), with both full flows re-run
   live and notification rows observed `SENT`. README, AGENTS, ADRs 0002-0005,
   ER notes, State/Observer pattern notes, quality analysis, demo guide,
   evidence and this index are aligned with the merged tree (`def405d`
   plus the A4 Compose settlement-dir/volume/sample-CSV work on local
   `feat/a4-stage-b-finish`). The final report PDF
   (`docs/release/final-report.pdf`) is refreshed to the 15-page combined
   evidence pack covering PR #70–#78, V12/Stage B, V13, V14 push tokens, the
   A4 settlement smoke and the real deployment; the demo video is excluded
   from the current checklist by team decision. The CI domain-coverage step
   sums package counters and passed the >70% gate; the PR #78 local validation
   recorded **423 tests, 0 failures, 0 errors, 0 skipped** across 81 Surefire
   XML reports, Spotless 335 files clean, JaCoCo domain LINE **1,946 / 2,104 =
   92.49%**, coverage gate met, `target/app.jar` built (71,348,896 bytes),
   BUILD SUCCESS in 8m05s; main push run 50361309436 on `def405d` passed
   `build` and `Deploy to local host`. The A4 branch recorded **414 tests** on
   `db9521f` (V12+V13; Spotless 327 files clean, JaCoCo domain LINE
   **1,939 / 2,094 = 92.60%**, `target/app.jar` built) and the disposable
   `paylink-a4-smoke` settlement flow.
6. **Agent-assisted payment merged:** PR #71 (`feat/agent-assisted-payment`,
   red `ba054ad`, green `8593d5a`, docs `384c705`, merge `61dc73b`) adds
   `POST /api/v1/agent/customers/{customerId}/payments` with AGENT-only
   access, agent-created-quote ownership check, agent-assisted repricing with
   commission snapshot, AGENT actor in history/audit, target-customer wallet
   reservation and customer velocity counting. Focused `AgentPaymentApiTest`
   5/5, regression 24/24, full 398/398 on the merged branch tree; hosted CI
   passed on PR head `f2c8d5d` and main run 50313104454 built `61dc73b`.
7. **Final tag/submission:** the `final` tag, tag CI verification, updated
   release PDF upload and receipt have not been done. They require separate
   explicit user approval after review/merge and must point at the approved
   tagged commit containing this evidence pack. The demo video is excluded from
   this checklist by team decision; the CLI/web demo guide remains available at
   `docs/release/demo.md`.

## E5 merged — transactional outbox, relay and broker cutover (PR #73, `b77ea93`)

**Snapshot:** 2026-12-18. Merged into `main` via PR #73 as `b77ea93` (branch
head `56c629f`: red `b5491df`, green `ee6b189`, docs `6054289`, sync merge
`5269f18` with `origin/main` `61dc73b`, then docs-only sync `56c629f` with
`origin/main` `39ead82`/PR #72). Docs cleanup PR #74 merged later as `e650609`
without application-code change. Hosted CI on PR #73 passed both `build` runs
(50335526838 `pull_request` 7m57s, 50335518579 `push` 6m23s).

| Tested head | Scope | Validation actually run | Result | Source |
|---|---|---|---|---|
| `5269f18` / `56c629f` (merged in `b77ea93`) | E5 V12 `outbox_events`, transactional `OutboxPort` enqueue for `PaymentOutcome.v1` and `SettlementFileReady.v1`, confirm/retry relay, notification cutover and reconciliation broker consumer; red `b5491df`, green `ee6b189`, docs `6054289` | Red `OutboxDeliveryTest` (5 failures on missing V12); green `OutboxDeliveryTest` 5/5; `SettlementFileReadyBrokerListenerTest` 7 + `ReconciliationBrokerConfigurationTest` 2; merged focused set `OutboxDeliveryTest,AgentPaymentApiTest,SettlementFileReadyBrokerListenerTest,ReconciliationBrokerConfigurationTest` 19/19; full `.\mvnw.cmd verify -B` on merged tree `5269f18` and PR #72 docs-synced tree; `docker compose config --quiet`; disposable six-container Compose smoke | **412 tests, 0 failures, 0 errors, 0 skipped** across 78 Surefire XML reports; Spotless 326 files clean; JaCoCo domain LINE **1,939 / 2,094 = 92.60%**; coverage gate met; `target/app.jar` built (71,337,559 bytes); BUILD SUCCESS in 7m01s (pre-merge green `ee6b189`: 407 tests, 77 reports, 325 files clean, 6m22s; docs-synced run repeated 412/412 in 7m49s); Compose smoke: all six healthy, live payment `PL-FED42CFC639E47C3A232E6DB8C906E90` `Completed`, outbox row published (`attempt_count = 1`), SMS `SENT`, both queue consumers/bindings present, stack removed | [E5 evidence](evidence.md#e5--transactional-outbox-relay-and-broker-cutover) / prompt log |

- **Stage A v1 baseline:** `fb246f2` (merged `d529857`, PR #67) publishes
  `PaymentOutcome.v1` in-process after commit; HC3/HC5 pass in the 412-test
  merged run. Stage B merged in PR #73 keeps Stage A as the fallback when the
  broker flags are off.
- **Stage B proof:** `OutboxDeliveryTest` covers rollback-leaves-no-row,
  broker stop -> payment `Completed` with pending row (`published_at` null,
  `attempt_count >= 1`) -> restart -> published and one notification, outcome
  replay dedupe, settlement outbox row and replay dedupe; listener/config tests
  cover reconciliation validation/topology.
- **Cutover:** Compose enables `PAYLINK_NOTIFICATIONS_BROKER_ENABLED`,
  `PAYLINK_RECONCILIATION_BROKER_ENABLED` and `PAYLINK_EVENTS_RELAY_ENABLED`
  by default; non-Compose tests keep them off and Stage A listeners are
  conditional on the notification broker flag being false.
- **Handoff:** exchange `paylink.events`; routing keys `payment.outcome.v1` and
  `settlement.file-ready.v1`; sample envelopes in
  [contracts.md](contracts.md#events-and-fixtures); V12 path
  `src/main/resources/db/migration/V12__outbox_events.sql`.
- **Post-merge:** PR #73 merged as `b77ea93`; main push run
  [50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652)
  passed `build` and `Deploy to local host` on `paylink-local-wsl` with probe
  payment `PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1` `Completed` and wallet
  `147.50`/`0.00` (manifest recorded). Earlier Z5 main deployment/rollback at
  `61dc73b` is recorded above and in [evidence.md](evidence.md) (Z5); the
  deploy job runs on `paylink-local-wsl` for later `main` pushes and its
  ElectroCo v2 probe verifies the stack.
- **Still to do:** explicit approval for the final tag/tag CI/upload; hosted
  load and real broker backlog capacity remain separate release checks; the
  V14 push-token slice wires real push destinations and refreshes the report.
