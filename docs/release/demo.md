# PayLink final demo guide (8 minutes)

**Prepared:** 2026-12-18. **Evidence snapshot:** `origin/main` `def405d`
(PR #78 merge: V14 `accounts.push_token` and `PUT /api/v1/me/push-token` plus
the `--renew-anon-volumes` deploy fix, after PR #77 V13 audit indexes/RabbitMQ
tmpfs, PR #73 V12 outbox/relay/consumers and PR #75/#76 evidence/docs
refreshes). The local `feat/a4-stage-b-finish` branch adds the optional A4
settlement steps below. Earlier main pushes `39ead82` and `b77ea93`
auto-deployed on `paylink-local-wsl` (run
[50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652)
for `b77ea93`), and `def405d` run
[50361309436](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50361309436)
passed `build` and `Deploy to local host`. This guide is the recording script
for the 8-minute demo; the video recording is excluded from the current release
checklist.

> **Important:** `scripts/demo.sh` is repaired (`fix/demo-skipped-heredoc`):
> `bash -n` is clean, and both full flows were re-run live on a disposable
> current-main stack — `success` reached `Completed` with wallet
> `147.50`/`0.00`, and `refund` reached `Refunded` with wallet
> `500.00`/`0.00`; the resulting `COMPLETED.SMS` and `FAILED.SMS` notification
> rows were observed `SENT`. The web UI and direct HTTP steps below remain an
> equivalent recording path. No secret or real personal data is used; every
> customer, phone, meter and reference below is a local synthetic fixture.

## Before recording (do these off-camera)

1. Start Docker Desktop/Engine, then from the repository root:

   ```bash
   cp .env.example .env      # Windows PowerShell: Copy-Item .env.example .env
   docker compose up --build --wait
   ```

2. Confirm six healthy services and the app endpoints:

   ```bash
   docker compose ps
   curl -s http://localhost:8080/actuator/health
   curl -s http://localhost:8080/v3/api-docs | head -c 200
   ```

   Expected: `db`, `app`, `electroco`, `aquaco`, `topupnet` and `rabbitmq`
   healthy; `/actuator/health` returns `{"status":"UP"}`; `/v3/api-docs`
   returns an OpenAPI 3 document.

3. Open `http://localhost:8080/` in a clean browser window (or a private
   window) and have these tabs ready: the PayLink app, the GitHub Actions run
   for the latest real `main` deployment
   (`https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652`),
   and a terminal at the repository root.

4. Keep the `.env` defaults for the demo: bill inquiry fixture is **off**
   (`paylink.billers.inquiry.fixture-enabled=false`), so **Get bill quote**
   calls the real normalized `BillerPort` and the local mock billers (ElectroCo
   v2 signed REST/JSON, AquaCo SOAP/XML; both return `350.00` by default);
   ElectroCo/AquaCo/TopUpNet mocks started; dispatch enabled; payment retry
   worker enabled (`PAYLINK_PAYMENT_RETRY_WORKER_ENABLED=true`); TopUpNet
   callbacks enabled. Do not change any production code or database volume
   during recording.

## 8-minute run sheet

| Time | Segment | What to show | Expected result |
|---|---|---|---|
| 0:00-0:45 | Start and architecture | Show `docker compose ps` and the web home page; state this is one modular monolith with PostgreSQL, three mock billers and RabbitMQ. | Six healthy containers; app at `localhost:8080`. |
| 0:45-1:45 | Register and fund wallet | Register a fresh synthetic customer, sign in, open **Top up**, top up `500.00` EGP via simulated card. | Dashboard shows `available=500.00`, `held=0.00`; a card top-up credit appears in history. |
| 1:45-4:15 | Successful bill payment (ElectroCo) | Open **Pay bill**, choose ElectroCo and its electricity service, enter synthetic meter `1000000001`, request quote, pay, then wait for status and refresh wallet. | Quote shows bill `350.00` + fee `2.50` = total `352.50`. Payment goes `SentToBiller -> Unknown -> Completed`; final wallet `available=147.50`, `held=0.00`; one capture is recorded. |
| 4:15-6:30 | Refused payment and refund (AquaCo) | Sign out (or use a second private window), register another synthetic customer, top up `500.00`, open **Pay bill**, choose AquaCo water service, enter refusal fixture customer `2000000009`, request quote and pay. | Quote shows `350.00 + 2.50 = 352.50`. Payment goes `SentToBiller -> Unknown -> Refunded`; final wallet is restored to `available=500.00`, `held=0.00`; failure reason is shown. |
| 6:30-7:30 | Tests, coverage and pipeline | In the terminal show `target/site/jacoco/index.html` or the recorded `verify` result; show the green main run [50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652), its build and `Deploy to local host` job steps, and the recorded manifest. | Build green and deploy succeeded on the self-hosted `paylink-local-wsl` runner at SHA `b77ea93`; health `UP`, OpenAPI `3.1.0`, ElectroCo v2 probe `Completed` with wallet `147.50`/`0.00`. |
| 7:30-8:00 | Outage, rollback and close | Show `docker compose stop electroco` and health/recovery evidence or the summary table, then mention the K6 rollback run and the real rollback drill on `paylink-local` (previous main `9c3abd6` -> `61dc73b`, data counts unchanged). | A stopped ElectroCo container does not stop the app; TopUpNet callback and AquaCo paths still run; ElectroCo recovers after restart. Rollback drill passed on the same `paylink-local` project and volume with counts `1/1/3/7/1/1/5/3/3`. |

## Detailed steps

### 1. Register and sign in

1. On `http://localhost:8080/`, click **Create account** and register a fresh
   synthetic email/phone/password (use a different email each run; do not use
   real personal details).
2. Sign in at **Login**. A successful response is `201` for registration and
   `200` for login; the browser keeps the token in `sessionStorage` only.
3. The dashboard should show a `BASIC` active customer and a wallet with
   `0.00` EGP available.

### 2. Top up 500.00 EGP

1. Open **Top up**, change **Amount (EGP)** to `500.00`, keep **Card result**
   as **Approved (demo-approved)** and submit.
2. Return to **Dashboard** and refresh. Expected wallet:
   `available=500.00`, `held=0.00`; transaction history shows the credit.

### 3. Pay a bill successfully through ElectroCo

1. Open **Pay bill**, choose biller **ElectroCo** and the electricity service.
2. Enter the local fixture meter `1000000001` and click **Get bill quote**.
   The default quote goes through the normalized `BillerPort` to the signed v2
   ElectroCo mock (`POST /v2/inquiries`); the fixture path is only test opt-in.
3. The quote panel should show `bill=350.00`, `fee=2.50`, `total=352.50`;
   the API response also includes `currency=EGP`.
4. Click **Pay from wallet** (the UI sends `POST /api/v1/payments` with an
   `Idempotency-Key`). The payment is admitted and the status panel polls.
5. Expected timing with default configuration: the payment is admitted as
   `SentToBiller` with `352.50` held; after the 10-second deadline and the
   retry worker's first configured status-query window (`1m`, polled every
   `30s`), it is resolved to `Completed` and captured once. This can take up
   to about two minutes; the UI polls for 60 seconds, so click **Check
   status** if it stops at `Unknown`.
6. Verify the dashboard shows final wallet
   `available=147.50`, `held=0.00`, and the history shows the payment capture.
   While the payment is pending, the dashboard shows the hold
   (`available=147.50`, `held=352.50`); you may briefly show that state to
   explain the ledger hold.

### 4. Show a refused payment being refunded through AquaCo

1. Sign out and register another fresh synthetic customer, or use a second
   private browser window; top up `500.00` EGP so the refund is easy to see.
2. Open **Pay bill**, choose biller **AquaCo** and the water service, and enter
   customer number `2000000009` (the local mock's configured refusal fixture).
3. Request the quote: bill `350.00` + fee `2.50` = total `352.50`. This also
   goes through the real SOAP `Inquiry` operation on the local AquaCo mock.
4. Pay and wait for resolution. The mock returns `OVER_BILL`; the adapter maps
   it to a refusal, the payment goes `SentToBiller -> Unknown -> Refunded`,
   and the held amount is released.
5. Verify final wallet `available=500.00`, `held=0.00` and that the status
   panel shows a refusal/failure reason. No negative balance or double capture
   occurs.

### 5. Show the pipeline and tests

- From the terminal, show the latest recorded full validation from
  `docs/phase-2/evidence.md` (final tree: `origin/main` `def405d` plus V14
  push-token and deploy-fix slice): `.\mvnw.cmd verify -B` passed
  **423 tests, 0 failures, 0 errors, 0 skipped** across 81 Surefire XML
  reports in 8m05s; Spotless kept **335 files clean**; domain line coverage
  was **1,946/2,104 = 92.49%**; coverage gate met; `target/app.jar` was built
  (71,348,896 bytes).
- Show the green `main` deployment run
  [50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652)
  at `b77ea93227c06de7b5e13a9393b34f8ab42df529`: the `build` job passed and
  `Deploy to local host` passed on the self-hosted runner `paylink-local-wsl`
  (labels `self-hosted`, `paylink-local`). The deploy job downloaded the
  SHA-tagged images, ran Compose with `--wait`, probed health (`UP`) and
  OpenAPI (`3.1.0`), ran the ElectroCo v2 payment probe (payment
  `PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1` `Completed`, wallet `147.50`/`0.00`),
  and wrote `/home/loq/paylink-local-deployment/manifest.txt`.
- Show the Stage B broker proof on that stack: one published `outbox_events`
  row for the probe (`attempt_count=1`), SMS
  `payment.outcome.v1.COMPLETED.SMS` in `notifications` with status `SENT`,
  and `rabbitmqctl list_queues name consumers` showing one consumer on both
  `paylink.notifications` and `paylink.reconciliation`, with bindings for
  `payment.outcome.v1` and `settlement.file-ready.v1` on `paylink.events`.
  Compose enables `PAYLINK_EVENTS_RELAY_ENABLED`,
  `PAYLINK_NOTIFICATIONS_BROKER_ENABLED` and
  `PAYLINK_RECONCILIATION_BROKER_ENABLED=true` by default.

#### Optional: show A4 settlement import and Support report

Compose mounts a named volume at `/app/settlement-files` and sets
`PAYLINK_SETTLEMENT_DIR=/app/settlement-files`; the scan uses
`PAYLINK_RECONCILIATION_CRON` (default `0 0 1 * * *`, Africa/Cairo). Copy the
synthetic sample, or a CSV built from a real payment reference from this demo
session, into the app container:

```bash
docker compose cp docs/release/ELECTROCO-2026-12-14.csv.example \
  app:/app/settlement-files/ELECTROCO-2026-12-14.csv
```

For a short demo, override the cron before `docker compose up` (for example
`PAYLINK_RECONCILIATION_CRON='*/10 * * * * *'`), wait for the log line
`Settlement file ELECTROCO-2026-12-14.csv imported`, then show:

- `settlement_files` / `settlement_records` / `reconciliation_discrepancies`
  rows in PostgreSQL: the sample reference is not a local payment, so the
  report shows one `MISSING_LOCAL_PAYMENT` discrepancy; replace the sample
  reference with a real `PL-...` payment reference from the session to show a
  matched row instead;
- one `outbox_events` row with type `SettlementFileReady`, routing key
  `settlement.file-ready.v1`, and `published_at` set after the relay publishes
  it;
- `rabbitmqctl list_queues name consumers messages` shows
  `paylink.reconciliation` has one consumer and no ready/unacked messages (the
  idempotent broker consumer validated and acknowledged the envelope; the DLQ
  stays empty);
- with a SUPPORT bearer token,
  `GET /api/v1/support/reconciliation/reports?billerCode=ELECTROCO&settlementDate=2026-12-14`
  returns the file status `PROCESSED`, counts and discrepancies.

Explain that the broker consumer validates the already-committed `PROCESSED`
file idempotently: replaying the same file or envelope creates no duplicate
report rows.

- Explain the rollback drill: on 2026-12-18 the same `paylink-local` project
  was rolled back from `61dc73b` to previous main `9c3abd6` using the retained
  tested image artifact, then rolled forward to `61dc73b`; PostgreSQL and
  RabbitMQ stayed running, health/OpenAPI and wallet/payment checks stayed
  green, and data counts stayed `1/1/3/7/1/1/5/3/3` before and after. The
  drill was completed by Mariam Azzam. See
  `docs/phase-2/evidence.md` (Z5).
- Mention the PR #64 gap closure: EGP bill inquiries, agent `customerId`
  targeting/authorization, real normalized `BillerPort` inquiry default,
  `ACCOUNT_VELOCITY_BLOCKED` audit row only on applied velocity blocks, and
  the concurrent daily-limit acceptance test.

### 6. Optional local continuity check (if time permits)

- In the terminal: `docker compose stop electroco`; show `docker compose ps`
  shows the container exited and `http://localhost:8081` is unreachable while
  the app and other mock billers remain healthy.
- Restart with `docker compose start electroco`; within a few seconds the
  ElectroCo health endpoint returns UP and a new ElectroCo payment can succeed.
- Link the recorded outage run in `docs/phase-2/evidence.md` (isolated project
  `paylink-a6-outage`, cleaned up afterwards). Rollback is documented in
  `docs/deployment/local-runbook.md`, rehearsed locally in the K6 run, and
  drilled on the real `paylink-local` stack on 2026-12-18 (see Z5 evidence).

## Cleanup after recording

Do not delete volumes containing data you want to keep. For a disposable
recording stack only:

```bash
docker compose down --remove-orphans
```

If you need to remove the demo database too, remove the project volume
explicitly with `docker compose down -v` only after confirming it is
disposable; the K6 runbook forbids deleting the `paylink-local` volume during
rollback.

## Caveats to state on camera

1. `scripts/demo.sh` is runnable again after the heredoc repair
   (`bash -n scripts/demo.sh` is clean); the web UI above remains an
   equivalent recording path.
2. Real deployment/rollback is recorded: the rollout and rollback drill were
   performed on `paylink-local` (`9c3abd6` -> `61dc73b`), keeping data counts
   unchanged, and later main pushes auto-deployed `39ead82` and `b77ea93`
   (latest run 50337132652). See `docs/phase-2/evidence.md` (Z5); the
   deployment and rollback drill were completed by Mariam Azzam.
3. Payment outcomes are published in-process after commit by default (PR #67,
   Stage A), so HC3/HC5 acceptance tests and non-Compose runs keep the
   after-commit SMS path. Inside Compose, the E5/V12 outbox relay and both
   RabbitMQ consumers are enabled by default (`PAYLINK_EVENTS_RELAY_ENABLED`,
   `PAYLINK_NOTIFICATIONS_BROKER_ENABLED`,
   `PAYLINK_RECONCILIATION_BROKER_ENABLED=true`): payment outcomes are stored
   in `outbox_events` in the resolution transaction, published to RabbitMQ
   with confirms, and the notification consumer creates the SMS row with
   replay dedupe, while the Stage A listeners are off. The demo script still
   asserts wallet/status only and does not assert SMS rows.
4. Payment resolution in the happy/refund demo uses the default timeout/retry
   worker, so expect a short wait while explaining the hold state.
5. Bill inquiry uses the real mock billers by default; there is no fixture
   shortcut in the demo. If the standalone mock biller services are not
   running or are misconfigured, `POST /api/v1/bill-inquiries` fails closed
   with `503 BILLER_UNAVAILABLE` and persists nothing.
