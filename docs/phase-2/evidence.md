# Phase 2 evidence

## K1 — Customer signup and login (US #1, US #2)

**Owner: Karim.** [Signup PR #16](https://github.com/NOT-Kimo/PayLink_Project/pull/16)
delivered `POST /api/v1/auth/register` and the
[V2 account and wallet migration](../../src/main/resources/db/migration/V2__accounts_wallets_ledger_accounts.sql).
The login step implements `POST /api/v1/auth/login` under the
[Phase 2 account contracts](contracts.md).

[AccountApiTest](../../src/test/java/com/paylink/wallet/AccountApiTest.java) uses
real HTTP and PostgreSQL 16 Testcontainers with synthetic accounts and a signing
key generated for the test run. It verifies wallet and ledger provisioning,
duplicate signup rejection, and login with case-varied, padded email. It checks
the JWT signature, UUID subject and 900-second default lifetime; matching `401`
responses for unknown email and incorrect password; and `403` for a current
block or disabled account with valid credentials. Expired and scheduled blocks
do not prevent login, indefinite manual blocks remain effective, and an expired
block does not re-enable a disabled account.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-09 | `a2b6aab86d53418d2619981338a6bf79fa3e38a9` (red) | `.\mvnw.cmd -Dtest=AccountApiTest test -B` | Signup passed; five expected login failures (`404` because the route was absent). No errors or skips. |
| 2026-12-10 | `ed82ce40fb9078bd60134b5afe59a2022a0569bd` (green) | `.\mvnw.cmd -Dtest=AccountApiTest test -B` | 9 passed, no failures, errors, or skips. |
| 2026-12-10 | `ed82ce40fb9078bd60134b5afe59a2022a0569bd` (green) | `.\mvnw.cmd verify -B` | 13 passed, no failures, errors, or skips. |

The 2026-12-10 integration check combined the green commit with
[`b38bee2`](https://github.com/NOT-Kimo/PayLink_Project/commit/b38bee28803046bf34c67d9cbbb35ac957579fdd)
([PR #17](https://github.com/NOT-Kimo/PayLink_Project/pull/17)). The first
targeted attempt stopped at Testcontainers initialization because Docker
Desktop was off. After starting Docker, the same targeted command passed all
**9 tests** and `.\mvnw.cmd verify -B` passed all **29 tests**, with no
failures, errors, or skips. The combined tests applied V1–V3 on fresh
PostgreSQL 16 and upgraded a separate V1 schema through V3.

### Protected-route authentication

On 2026-12-11, the tests recorded in `0dadc2e` showed that `GET /api/v1/billers`
returned `401` even with a valid login token. The implementation now accepts
the token for an active Customer (`200`) and returns `403` with that same token
after a block, disable, or role change to Support. Missing, invalidly signed, and
expired tokens return `401`.

The local implementation on `feat/account-access` passed all **13** account
tests with `.\mvnw.cmd -Dtest=AccountApiTest test -B` and all **33** tests with
`.\mvnw.cmd verify -B`, with no failures, errors, or skips.

## A1 — Biller Catalog (FR-6, FR-7)

[`4114464`](https://github.com/NOT-Kimo/PayLink_Project/commit/411446448cb226fb7609ce63c893de04f35c5c8a)
passed `.\mvnw.cmd verify -B` on 2026-12-10: **21 tests passed**, including
16 catalog cases, with no failures or skips. Flyway applied V1–V3 on fresh
PostgreSQL 16 and upgraded a separate V1 schema through V2 to V3.

[CatalogApiTest](../../src/test/java/com/paylink/biller/CatalogApiTest.java)
exercises both browse routes and all four admin routes, the three seeded
service IDs, role checks, duplicate codes, invalid bounds and fields, and
disabled services. It verifies that `CatalogPort` normalizes valid inputs and
can still find a disabled service by its recorded ID.

Role checks use servlet principal fixtures. The audit test double verifies
the actor, reason, correlation ID and before/after values, and an append
failure rolls back the catalog write. Live authentication and shared V4 audit
persistence were not exercised. Without an audit provider, a valid
authenticated admin write returns `503 CATALOG_AUDIT_UNAVAILABLE`.

## A2 — ElectroCo v1 mock (FR-15, HC2 provider fixture)

On 2026-12-11 the [contract tests](../../mock-billers/electroco/src/test/java/com/paylink/mock/electroco/ElectroCoV1ContractTest.java)
at `c466c82860b2b85ef8e8c10d026937d1b693e085` compiled and failed three times
as expected: `GET /health` and both `POST /v1/inquiries` calls returned `404`.
These results were reproduced in a clean local checkout. With the working-tree
implementation added to that checkout, the **same three tests passed** with
`.\mvnw.cmd -f mock-billers/electroco/pom.xml verify -B` (no errors or skips).
The separate PayLink root `.\mvnw.cmd verify -B` passed all 29 tests.

The [Docker build and wire examples](../../mock-billers/README.md#electroco-v1)
were checked on the local PayLink network. The build ran all three mock tests.
Image `paylink-electroco:v1` (`sha256:5490048f29baf021a28d20a85baffa886af95f343411ee97c611b58ec83851c5`)
reported healthy; the PayLink container reached `http://electroco:8080/health`.

| Live request | Observed result |
|---|---|
| Inquire for `1000000001`, pay `350.00` with `PL-A2-FAST`, then look up the reference | Quote `350.00`, invoice `EL-INV-1000000001`; payment confirmed in 0.151 s; lookup and identical replay both returned `EL-PL-A2-FAST`. |
| Inquire for `1000000012`, then pay `350.00` with `PL-A2-SLOW` | Same quote amount; payment confirmed in 12.094 s. Status returned the same receipt. |
| Pay the slow meter with a 10 s client timeout using `PL-A2-TIMEOUT` | Client timed out at 10.021 s. A status lookup (no second submission) took 0.037 s and returned `CONFIRMED`, `EL-PL-A2-TIMEOUT`. |
| Submit conflicting payments concurrently under one reference | One `200`, one `409`. A lookup and replay of the accepted payment returned the original receipt. |
| Send an invalid meter or zero principal; look up the rejected reference | Invalid requests returned `400`; the lookup returned `404`. |

The timeout run exercises the provider side of HC2. PayLink's `Unknown`
transition and wallet hold require the Payments integration.

## Z2 — Notification delivery (FR-22, FR-23, HC5 domain behaviour)

On 2026-12-12 `feat/notifications` passed `.\mvnw.cmd clean verify -B` with
**64 tests** and no failures, errors or skips. The 31 notification tests cover:

| Area | Evidence |
|---|---|
| Templates | Completed and failed messages render for SMS, email and push with the state, two-decimal amount and biller; a blank failure reason is rejected. |
| Intake | One SMS and one push row per `PaymentOutcome.v1` event, keyed `payment.outcome.v1:<eventId>:<accountId>:<channel>`; a replayed event creates no second row, and a recipient without a push token still gets the SMS. |
| Retries | A failed attempt schedules `RETRY_PENDING` at the configured delay; early retries make no transport call; failure then success reaches `SENT`; three retries after the first attempt end in `UNDELIVERED`; terminal rows are never sent again. |
| Provider outage | A thrown transport exception becomes `TRANSPORT_ERROR` inside the notification module and never reaches the caller, so a notification failure cannot roll back a payment. The mock transport simulates an outage for a configured number of attempts, records every attempt and logs it as `SIMULATED`. |
| Scheduler | Only pending rows and retries whose due time has passed are delivered; future retries and terminal rows are untouched, and a second run makes no extra transport calls. |
| Configuration | `paylink.notifications.retry-count` defaults to `3` and `retry-delay` to `1m`, overridable through `PAYLINK_NOTIFICATIONS_RETRY_COUNT` and `PAYLINK_NOTIFICATIONS_RETRY_DELAY`; negative values stop startup. |

HC5's domain behaviour is proven: an outage produces `RETRY_PENDING`, recovery
produces `SENT`, exhaustion produces `UNDELIVERED`, and the payment outcome is
never modified. The end-to-end HC5 run still needs V10 notification storage, the
scheduled poller, `AccountAccessPort.findContact`, and the Payments
`PaymentOutcome.v1` publisher. Until those land, intake is exercised with the
synthetic contract fixture only.

## K2 — Wallet audit and idempotency (shared providers)

**Owner: Karim.** Work is on local branch `feat/k2-audit-idempotency`, based on
cached `origin/main` at `a63e0b6`. The base was not confirmed against GitHub
because `git fetch origin` could not connect during the session.

The [V4 migration](../../src/main/resources/db/migration/V4__wallet_ledger_audit_idempotency.sql)
adds wallet top-ups, ledger journals and entries, wallet holds, audit events
and idempotency records. It enforces positive two-decimal money amounts,
`DEBIT`/`CREDIT` entry sides, a unique ledger operation key, scoped
`(initiator, operation, idempotency key)` uniqueness, unique hold/capture/
release transaction references, and audit lookup indexes. Payment foreign keys
are deferred to V8.

The `com.paylink.wallet.api` package publishes `AuditEvent`,
`FinancialSubject`, `SavedResponse`, `ClaimResult`, `AuditPort`,
`IdempotencyPort`, `AuditQueryPort`, `AuditSearch` and `AuditRecord`.
`JdbcAuditAdapter` writes audit rows with JSONB metadata in the caller's
transaction, so a failed financial write leaves no success audit.
`JdbcIdempotencyAdapter` claims a scoped key with `INSERT ... ON CONFLICT DO
NOTHING`, replays a completed response, and stores the response and
`finished_at` when the claim finishes. `JdbcAuditQueryAdapter` backs the
admin-only `GET /api/v1/admin/audit-events` search route with optional actor,
action, subject, correlation and time-range filters, newest-first ordering and
a `1..200` limit. The route returns identifiers and reasons but never the stored
JSONB metadata, credentials or sensitive inputs.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-12 | `6383469` (audit green) | `.\mvnw.cmd -Dtest=AuditPortIntegrationTest test -B` | 1 passed, no failures, errors, or skips. |
| 2026-12-12 | `e147aa7` (idempotency red) | `.\mvnw.cmd -Dtest=IdempotencyPortIntegrationTest test -B` | 1 error: no `IdempotencyPort` bean. Flyway applied V1–V4. |
| 2026-12-12 | `b90661f` (idempotency green) | `.\mvnw.cmd -Dtest=IdempotencyPortIntegrationTest test -B` | 1 passed, no failures, errors, or skips. |
| 2026-12-12 | `84ada77` (concurrency test) | `.\mvnw.cmd -Dtest=IdempotencyPortIntegrationTest test -B` | 2 passed, no failures, errors, or skips. |
| 2026-12-12 | `57023bf` (audit rollback) | `.\mvnw.cmd -Dtest=AuditPortIntegrationTest test -B` | 2 passed, no failures, errors, or skips. The rollback test passed on first run as a regression check. |
| 2026-12-12 | `2bf513e` (admin audit red) | `.\mvnw.cmd -Dtest=AdminAuditApiTest test -B` | 4 failures, 0 errors, 0 skipped; every request returned `404` because the route was absent. |
| 2026-12-12 | `ac8d267` (admin audit green) | `.\mvnw.cmd -Dtest=AdminAuditApiTest test -B` | 4 passed, no failures, errors, or skips. |

`AuditIntegrationTest` checks the V4 tables, required columns and the scoped
idempotency unique constraint. `K2ContractPresenceTest` checks the public DTOs
and port signatures. `AuditPortIntegrationTest` appends a synthetic `SYSTEM`
event, asserts every persisted field and the JSONB metadata, and forces a
caller transaction to roll back to prove the audit row disappears with it.
`IdempotencyPortIntegrationTest` expects `NEW` plus a claim ID for the first
claim, `CONFLICT` when the same key carries a different request hash, and
`REPLAY` of the saved `201` response after `finish` when the original hash
returns. A second test holds the winner's transaction open, asserts the
concurrent same-intent claim waits, and checks one stored row replays the
winner's saved response. `AdminAuditApiTest` covers the admin-only search,
newest-first ordering, every supported filter, the response limit, forbidden
customer/support access and metadata redaction. Payment/top-up linkage through
`FinancialSubject` is deferred to those slices.

Full validation at `ac8d267` passed `.\mvnw.cmd verify -B` with **43 tests**, no
failures, errors, or skips; `docker compose config --quiet` also passed. The
earlier validation at `84ada77` passed 38 tests. A separate V1-to-V4 Flyway
upgrade check on PostgreSQL 16 applied exactly V2–V4 over V1, preserved the V1
checksum, created all 12 tables, and kept the scoped idempotency unique
constraint.

Outstanding K2 work: the HTTP `409 IDEMPOTENCY_CONFLICT` response belongs with
the payment/top-up routes in K3/K4, which do not exist yet. The audit rollback
check and admin audit-events route are complete.
