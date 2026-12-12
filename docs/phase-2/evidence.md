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

## Z1 — Fee quotes

[FeeQuotePort contract](contracts.md#mariam-azzam--pricing-and-delivery-history) ·
[pricing strategies](../../src/main/java/com/paylink/fee/domain/FeeStrategy.java) ·
[executable fixture](../../src/test/java/com/paylink/fee/FeeQuoteTest.java)

For Payments, the fixture uses service `00000000-0000-0000-0000-000000000001`,
biller `ELECTROCO`, principal `350.00` EGP, and `agentAssisted=true`. The ordinary
fee rule is `00000000-0000-0000-0000-00000000000b`; the biller promotion is
`00000000-0000-0000-0000-000000000015`. Both are synthetic rule IDs.

| `pricedAt` (UTC) | Fee | Total | Commission rate / amount | Applied rules |
|---|---:|---:|---|---|
| `2026-12-09T23:59:59Z` | 2.50 | 352.50 | 0.40 / 1.00 | Ordinary |
| `2026-12-10T00:00:00Z` (promotion starts) | 0.00 | 350.00 | 0.40 / 0.00 | Ordinary and promotion |
| `2026-12-11T00:00:00Z` (promotion ends) | 2.50 | 352.50 | 0.40 / 1.00 | Ordinary |

Run `.\mvnw.cmd "-Dtest=FeeQuoteTest" test -B` on Windows, or
`./mvnw -Dtest=FeeQuoteTest test -B` on Linux/macOS. At red commit `744cde2`,
the ten original cases failed with “Payments must be able to obtain a
FeeQuotePort from the fee module”. The fixture supplies rule data to the
calculator and exercises the [agreed promotion window](../requirements/open-questions.md).

On 2026-12-09, `.\mvnw.cmd verify -B` for pricing commit `1dacb5c` passed all 11 pricing cases and the 4
existing application/smoke tests, with no skips. The additional case uses a
`67.55` mobile principal: the service fee rounds to `1.01` and the 40% agent
estimate on that rounded fee is `0.40`.

## Z1 — Admin fee rules

[FeeAdminApiTest](../../src/test/java/com/paylink/fee/FeeAdminApiTest.java) specifies
`GET`/`POST /api/v1/admin/fee-rules` and `PATCH /api/v1/admin/fee-rules/{ruleId}`.
It uses a fixed clock, real K1 login tokens and PostgreSQL Testcontainers.
An audit test double captures the actor, reason, correlation ID and before/after fee rule;
it can also fail an append to exercise rollback. The production audit adapter will use the
V4 `AuditPort`; it is the remaining Z1 item.

At red commit `b87d3c9`, the seven original cases compiled and failed on missing
routes (`404` instead of, for example, `201` on creation). Run the current tests
with `.\mvnw.cmd "-Dtest=FeeAdminApiTest" test -B`.

The PostgreSQL tests now exercise all three routes, the V5 seed prices, live
repricing, tier replacement, adjacent and overlapping promotions, concurrent
creates, role checks and rollback when audit fails. The tests use the production
Flyway locations and placeholder defaults, whose electricity, water and mobile
IDs match the real Catalog migration. The test SQL inserts only the additional
billers and services for the admin scenarios after Flyway completes. The separate
V1 upgrade applies V2, V3, V4 and V5, without synthetic migration versions or
extra data.

On 2026-12-09, `.\mvnw.cmd verify -B` passed **26 tests with no skips**:
11 admin/database cases, 11 pricing cases and 4 startup/smoke tests, using
synthetic Catalog identities and an audit test double. Two
concurrent creates for the same scope returned one `201` and one `409`, with
one audit append. The OpenAPI check found all three operations and their write
schemas. A repeat migration after the V1 upgrade applied zero changes.

### Real K1 authentication

At red commit `cc11101`, `FeeAdminApiTest` applied the production security chain
through `springSecurity()` and added a malformed-token case while keeping the
synthetic principals. The targeted run failed **8 of 11 cases**: every synthetic
admin call returned `401`, and the three customer-role checks returned `401`
instead of `403`.

The green step registers a customer and an administrator through the real
`POST /api/v1/auth/register` route, promotes the administrator row to `ADMIN`,
and logs both in through `POST /api/v1/auth/login` with a test-scoped signing
key. Every admin request then sends the issued JWT as a Bearer token.
`.\mvnw.cmd "-Dtest=FeeAdminApiTest" test -B` passed **12 cases with no skips**:
missing and malformed tokens return `401 UNAUTHENTICATED`, the customer token
returns `403 FORBIDDEN`, and an active admin token can list, create and edit
rules. The audit test double records the token's account UUID as the actor.

### Catalog integration

[FeeStoreConfiguration](../../src/main/java/com/paylink/fee/infrastructure/FeeStoreConfiguration.java)
maps `CatalogPort.findService` to the owning biller UUID, canonical code and
permitted principal range. `FeeAdminApiTest` uses the real port and rejects
tiers that miss either bound of a service. The tests now use the production
Flyway location. The default startup test verifies that Flyway applies V5 and
registers the fee store and quote provider.

At red commit `3ea9936`, removing the Catalog double before adding the adapter
produced five expected HTTP assertion failures and one missing `FeeQuotePort`
error in `.\mvnw.cmd "-Dtest=FeeAdminApiTest,PaylinkApplicationTests" test -B`
(15 tests, no skips).

On 2026-12-10, `.\mvnw.cmd verify -B` passed **43 tests** on V3 sync `95f3d72`
and **44 tests** after adding the real Catalog adapter and the default-startup
check. Both runs had zero failures and zero skips. The fee admin tests still
used synthetic principals and the audit test double; the real K1 token flow is
recorded above.

### V5 activation

At red commit `bf985f1`, the startup test required V5, a `FeeRuleStore` bean and
a working `FeeQuotePort`, and `FeeAdminApiTest` stopped using its test-only
Flyway location and persistence switch. The targeted run failed 7 of 16 cases
with `503` and one missing `FeeQuotePort`; normal startup still stopped at V4.

The green step at `97e5eea` moved V5 into `db/migration`, defaulted the three
catalog placeholders to the V3 IDs and removed the temporary persistence
opt-in. `.\mvnw.cmd clean verify -B` passed **67 tests** with no failures, errors
or skips. Default startup now applies V1-V5 and quotes the seeded electricity
rule at `350.00` principal: fee `2.50`, total `352.50`, agent commission `1.00`.
The V1-to-V5 upgrade applied V2-V5 and a repeat migrate applied zero changes.

### Persisted audit

At red commit `f213609`,
[FeeRuleAuditIntegrationTest](../../src/test/java/com/paylink/fee/FeeRuleAuditIntegrationTest.java)
created and edited a rule through the real admin API, then expected two rows in
`audit_events`. The test failed with `503` because production had no
`FeeRuleAudit` adapter.

The green step at `63f2510` binds `FeeRuleAudit` to the shared
`AuditPort.append` through `AuditPortFeeRuleAudit`, in the rule change's
transaction. Creation writes `FEE_RULE_CREATED` with no `before`; an edit writes
`FEE_RULE_UPDATED` with `before` and `after`. The event records the admin account
as actor, the saved rule as subject, and the reason, correlation ID and redacted
rule fields as JSONB metadata. `FeeAuditConfiguration` backs off when a test
supplies its own `FeeRuleAudit`, so the admin rollback test double still works.
`.\mvnw.cmd clean verify -B` passed **68 tests** with no failures, errors or
skips.

### PR readiness

The Z1 code and persisted-audit checks are complete. The remaining work is
process only: merge the latest `origin/main`, rerun validation, push the branch
and complete PR #15 review.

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

## A2 — AquaCo water-biller mock (FR-15, HC3 provider fixture)

On 2026-12-11 the [contract tests](../../mock-billers/aquaco/src/test/java/com/paylink/mock/aquaco/AquaCoContractTest.java)
compiled and failed four times as expected: `GET /health` and the three
`POST /soap` operations (inquiry, payment, status) returned `404`. There were
no test errors or skips. The separate PayLink root `.\mvnw.cmd verify -B`
passed all 29 tests.

With the routes added, `.\mvnw.cmd -f mock-billers/aquaco/pom.xml verify -B`
passed the **same four tests** on 2026-12-12 with no errors or skips, and the
separate PayLink root `.\mvnw.cmd verify -B` passed all 33 tests.

The [Docker build and wire examples](../../mock-billers/README.md#aquaco-v1)
were checked on the local PayLink network. The build ran all four mock tests.
Image `paylink-aquaco:v1` (`sha256:768b99f03d6f2ca22c24eb4b104bfd2379ca0a854e0761b5f56308777da803be`)
reported healthy.

| Live request | Observed result |
|---|---|
| Inquire for `2000000001`, pay `350.00` with `PL-A2-AQUA`, then look up the reference | Quote `350.00`, bill `AQ-INV-2000000001`; payment confirmed in 2.512 s; lookup returned `AQ-PL-A2-AQUA` in 0.006 s; the replay returned the same receipt. |
| Pay `350.01` with `PL-A2-OVER`, then look up the reference | `REFUSED`, `OVER_BILL`; the lookup returned the same refusal in 0.009 s. |
| Pay `350.00` for refusal fixture `2000000009` | `REFUSED`, `OVER_BILL`. |
| Pay with a 1 s client timeout using `PL-A2-TIMEOUT` | The client timed out; a status lookup (no second submission) returned `CONFIRMED`, `AQ-PL-A2-TIMEOUT`. |
| Reuse `PL-A2-AQUA` with `349.99`; look up an unknown reference | `409`; the unknown reference returned `404`. |

The refusal run exercises the provider side of HC3. PayLink's `Failed`
transition, hold release and SMS require the Payments and Notifications
integration.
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
