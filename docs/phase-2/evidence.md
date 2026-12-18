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

## K1 — Account access port

On `feat/k1-account-access`, Karim's AccountAccessPort work was delivered in this
red/green sequence:

- `13c35fb` — contract-presence test
- `6f0ae42` — public account-access API and DTOs
- `f078f4a` — PostgreSQL integration tests
- `890e2f5` — wallet-owned implementation and passing tests

The public API is in `com.paylink.wallet.api`. `AccountAccessPort` exposes
`findById`, `lockCustomer`, `findContact`, and `applyVelocityBlock`. An account
snapshot contains the account ID, optional wallet ID, role, verification level,
status, and optional effective restriction. For example, an active BASIC
customer with a wallet and no current restriction is represented as
`AccountAccess(id, Optional.of(walletId), "CUSTOMER", "BASIC", "ACTIVE", Optional.empty())`.
Contact snapshots contain email and an optional phone number.

The PostgreSQL tests check account and contact lookup, that a customer row lock
remains held until the caller's transaction ends, and velocity-block behavior.
Velocity blocks affect active customers, preserve an existing manual block, and
leave disabled accounts unchanged; a non-customer target is rejected with
`IllegalStateException`. Lookup recalculates whether a velocity restriction is
currently effective after expiry, but does not clear the stored expired block
fields.

This is a port and persistence implementation, not the remaining K1 user-facing
features. No verification or support block/unblock endpoints, staff provisioning,
or top-ups were added. K2 `AuditPort` was not available: the optional audit
reason is saved in V2's `block_reason` field, but this operation does not append
an audit event. The existing V2 migration was not changed.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-12 | `890e2f5e1247219d51939ddd2b42219d8fb1cf70` | `.\mvnw.cmd -Dtest=AccountAccessPortContractTest test -B` | 1 passed, no failures, errors, or skips; Spotless check passed. |
| 2026-12-12 | `890e2f5e1247219d51939ddd2b42219d8fb1cf70` | `.\mvnw.cmd verify -B` | 42 passed, no failures, errors, or skips. PostgreSQL 16 Testcontainers, Flyway fresh and V1-upgrade migrations through V3, startup/OpenAPI checks, and Spotless ran. |

## K1 — Local synthetic staff and agent provisioning

Provisioning is opt-in and runs only with the Spring `local` profile. Credentials are supplied through local environment configuration and are not committed; stored passwords use BCrypt. The configured `AGENT` receives one wallet with `WALLET_AVAILABLE` and `WALLET_HELD` ledger accounts. `SUPPORT` and `ADMIN` accounts have no wallet by default. Public signup still creates only `CUSTOMER` / `BASIC` accounts. A same-role account already using a configured email is retained; using an email already assigned to another role stops startup safely.

The red/green implementation commits were `b3723f5` (configured staff and agent provisioning tests) and `97b2956` (local provisioning implementation). The integration coverage is in [AccountApiTest](../../src/test/java/com/paylink/wallet/AccountApiTest.java).

Implementation files in the green commit:

- `.env.example`
- `docker-compose.yml`
- `src/main/java/com/paylink/wallet/domain/AccountCredentialRules.java`
- `src/main/java/com/paylink/wallet/infrastructure/AccountEntity.java`
- `src/main/java/com/paylink/wallet/infrastructure/LocalAccountProvisioningRunner.java`
- `src/main/java/com/paylink/wallet/infrastructure/LocalProvisioningConfiguration.java`
- `src/main/java/com/paylink/wallet/infrastructure/LocalProvisioningProperties.java`
- `src/main/resources/application.yml`
- `src/test/java/com/paylink/wallet/AccountApiTest.java`

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-12 | `97b2956f479aa37ef6028b5243a171b1507d4f95` | `.\mvnw.cmd verify -B` | 44 passed, no failures, errors, or skips. PostgreSQL Testcontainers and Spotless ran. |
| 2026-12-12 | `97b2956f479aa37ef6028b5243a171b1507d4f95` | `docker compose config --quiet` | Passed. |
| 2026-12-12 | `97b2956f479aa37ef6028b5243a171b1507d4f95` | `git diff --check` | Passed. |

## K1 — Mock verification (FR-2)

On `feat/k1-account-access`, Karim's mock verification was delivered in this
red/green sequence; no separate refactor commit was needed because the green
code already mirrors the existing controller/service/store patterns and is
Spotless-clean:

- `57f0b67` — red HTTP tests for `POST /api/v1/me/verification`
- `d363592` — verification endpoint, service, store and audit

Only a logged-in `CUSTOMER` can call the route; other roles receive `403
FORBIDDEN` and unauthenticated callers receive `401` from the shared security
filter. The request carries only a mock identity fixture,
`{"mockId": "demo-verified-id"}`; the value is validated and discarded, never
stored and never written to audit metadata. A `BASIC` account becomes
`VERIFIED` (`200` with `accountId` and `verificationLevel`); an invalid,
missing or blank fixture returns `400 VALIDATION_ERROR`, and an already
verified account returns `400 ALREADY_VERIFIED` ("Customer is already
verified"). A second verification creates no second wallet. The upgrade and
its `ACCOUNT_VERIFIED` audit event (actor = the customer, reason "Mock
identity fixture", correlation ID from `X-Correlation-Id` when supplied,
`verificationLevel` old `BASIC` → new `VERIFIED`) commit in one transaction
through the K2 `AuditPort`. No migration was needed: V2 already allows
`BASIC` and `VERIFIED`, and daily limits follow the level through the fraud
limit policies.

Implementation files in the green commit:

- `src/main/java/com/paylink/wallet/api/VerificationController.java`
- `src/main/java/com/paylink/wallet/api/VerificationRequest.java`
- `src/main/java/com/paylink/wallet/api/VerificationResponse.java`
- `src/main/java/com/paylink/wallet/domain/VerificationService.java`
- `src/main/java/com/paylink/wallet/domain/VerificationStore.java`
- `src/main/java/com/paylink/wallet/infrastructure/JpaVerificationStore.java`
- `src/test/java/com/paylink/wallet/VerificationApiTest.java`

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-12 | `57f0b679f660f8a846b5a8018c73744efe43685e` (red) | `.\mvnw.cmd -Dtest=VerificationApiTest test -B` | 6 run, 5 expected failures (`404` because the route was absent), 0 errors, 0 skipped; the authentication test already passed through the existing security filter. |
| 2026-12-12 | `d3635926dd4af5b30e41e497b79bc67719e11fc5` (green) | `.\mvnw.cmd -Dtest=VerificationApiTest test -B` | 6 passed, no failures, errors, or skips. |
| 2026-12-12 | `d3635926dd4af5b30e41e497b79bc67719e11fc5` (green) | `.\mvnw.cmd verify -B` | 72 passed, no failures, errors, or skips. |

## K1 — Support block and unblock

On `feat/k1-account-access`, Karim's support block/unblock operations were
delivered in this red/green sequence; no separate refactor commit was needed
for the same reason as mock verification:

- `3342271` — red HTTP tests for the support block/unblock routes
- `7a7363b` — support endpoints, service, store and audit

Only a logged-in `SUPPORT` account can call
`POST /api/v1/support/accounts/{accountId}/block` and `.../unblock`; both
require a non-blank `reason` (`400 VALIDATION_ERROR` otherwise). Unknown
accounts return `404 NOT_FOUND` and other roles return `403 FORBIDDEN`.
Success returns `200` with the effective restriction afterwards
(`accountId`, `blocked`, `blockSource`, `blockReasonCode`, `blockedUntil`).
Blocking sets an indefinite manual block (`MANUAL` / `MANUAL_REVIEW`, reason
text, support actor, no expiry) under the target account row lock; an
already-issued JWT then receives `403 ACCOUNT_BLOCKED` on protected routes.
Unblocking clears all block fields together only when the effective source
is `MANUAL`; an active velocity block is preserved and reported unchanged,
and an expired velocity row counts as no effective restriction. Changes
write `ACCOUNT_BLOCKED` / `ACCOUNT_UNBLOCKED` audit events in the same
transaction (actor = support user, supplied reason, correlation ID, old/new
restriction source); no-change outcomes write no audit row. A manual block
applied after an expired velocity block has no expiry, so the old velocity
expiry cannot weaken it.

Implementation files in the green commit:

- `src/main/java/com/paylink/wallet/api/SupportAccountController.java`
- `src/main/java/com/paylink/wallet/api/SupportAccountRequest.java`
- `src/main/java/com/paylink/wallet/api/SupportAccountResponse.java`
- `src/main/java/com/paylink/wallet/domain/AccountRestrictionService.java`
- `src/main/java/com/paylink/wallet/domain/AccountRestrictionStore.java`
- `src/main/java/com/paylink/wallet/infrastructure/JpaAccountRestrictionStore.java`
- `src/test/java/com/paylink/wallet/AccountBlockApiTest.java`

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-12 | `3342271f6c55c0b2c40752305ad56ea4ec4df6b8` (red) | `.\mvnw.cmd -Dtest=AccountBlockApiTest test -B` | 7 run, 7 expected failures (`404` because the routes were absent), 0 errors, 0 skipped. |
| 2026-12-13 | `7a7363b78be100e2d869801a342f98d00b11963e` (green) | `.\mvnw.cmd -Dtest=AccountBlockApiTest test -B` | 7 passed, no failures, errors, or skips. |
| 2026-12-13 | `7a7363b78be100e2d869801a342f98d00b11963e` (green) | `.\mvnw.cmd verify -B` | 79 passed, no failures, errors, or skips. This is the final K1 regression result for this branch head. |
| 2026-12-13 | `7a7363b78be100e2d869801a342f98d00b11963e` (green) | `docker compose config --quiet` | Passed. |

## K3 — Wallet reads and top-ups

On `feat/wallet-topups`, branched from the merged `main` tip `8c093b0` after
K1 (PR #28) and K2 (PR #25) landed, Karim's wallet reads and top-ups were
delivered in this red/green sequence; no separate refactor commit was needed
because the green code follows the existing controller/service/store patterns
and is Spotless-clean:

- `3d3a0f1` — red HTTP tests for wallet reads and both top-up routes
- `4ff0941` — wallet reads, card/agent top-ups, ledger posting, idempotency
  subject linkage, and an `JpaWalletStore` type-safety cleanup

`GET /api/v1/wallet` returns the caller's wallet with `available` and `held`
derived from ledger entries (credits minus debits per ledger account kind),
never from a stored balance column.
`GET /api/v1/wallet/transactions` returns the caller's newest-first history
page (one row per journal, net signed amount for that wallet, reference =
top-up ID) with the total number of distinct transactions. Callers without a
wallet (SUPPORT/ADMIN) receive `403 FORBIDDEN` on both reads.

Card top-ups (`POST /api/v1/wallet/topups/card`, CUSTOMER only) accept
`demo-approved` and `demo-declined` synthetic tokens; the token is write-only,
never stored, and never audited. An approved top-up claims the
`Idempotency-Key`, posts one balanced journal (debit `TOPUP_CLEARING`, credit
the customer's `WALLET_AVAILABLE`) with its `wallet_topups` row and
`TOPUP_COMPLETED` audit in a single transaction, then finishes the claim with
the saved `201` body and a `FinancialSubject` link (`topup_id`). A replay
returns the identical status/body and posts nothing; the same key with a
different amount returns `409 IDEMPOTENCY_CONFLICT`. A declined top-up saves
only the `422 TOPUP_DECLINED` idempotency outcome — no top-up row, journal,
entries or audit. Invalid amounts (missing, non-numeric, more than two
decimal places, or not positive), an unknown token, or a missing
`Idempotency-Key` return `400 VALIDATION_ERROR`, using exact `BigDecimal`
scale-2 values.

Agent cash top-ups (`POST /api/v1/agent/customers/{customerId}/topups/cash`,
AGENT only) credit only the target customer and never debit the agent; the
agent is recorded as the top-up initiator and audit actor. Unknown,
non-customer, disabled or currently blocked targets return `404 NOT_FOUND`
and post nothing (the claim rolls back with the transaction). No migration
was needed: the V4 tables already exist, and the `TOPUP_CLEARING` system
ledger account is ensured idempotently inside the posting transaction
because no migration seeds it. The K2 follow-up is closed for top-ups:
`JdbcIdempotencyAdapter.finish` now records `topup_id`/`payment_id` from the
`FinancialSubject` (claim semantics unchanged; atomicity comes from the
caller's transaction).

Two test-helper fixes landed inside the green commit and are recorded here
for honesty: the declined-case journal count is now scoped to the customer's
wallet (it previously counted journals from other tests in the shared test
database), and the balance helper normalizes SQL `0` to scale-2 `0.00`. The
disabled/blocked-target test was also added in the green commit after a
first run showed both targets wrongly returning `201`; the store status/block
check then made it pass. In `JpaWalletStore`, native-query row reads use
`Object[].class` with targeted `@SuppressWarnings("unchecked")` (JPA's native
`Query.getResultList()` is raw by design); `javac -Xlint:unchecked` on the
file reports no warnings.

Implementation files in the green commit:

- `src/main/java/com/paylink/wallet/api/AgentCashTopUpRequest.java`
- `src/main/java/com/paylink/wallet/api/CardTopUpRequest.java`
- `src/main/java/com/paylink/wallet/api/TopUpResponse.java`
- `src/main/java/com/paylink/wallet/api/WalletController.java`
- `src/main/java/com/paylink/wallet/api/WalletSummaryResponse.java`
- `src/main/java/com/paylink/wallet/api/WalletTransactionPageResponse.java`
- `src/main/java/com/paylink/wallet/domain/LedgerReader.java`
- `src/main/java/com/paylink/wallet/domain/TopUpService.java`
- `src/main/java/com/paylink/wallet/domain/WalletStore.java`
- `src/main/java/com/paylink/wallet/infrastructure/JdbcIdempotencyAdapter.java` (modified: subject linkage)
- `src/main/java/com/paylink/wallet/infrastructure/JpaWalletStore.java`
- `src/test/java/com/paylink/wallet/WalletTopUpApiTest.java`

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-15 | `8c093b043d04f76ca19284cedaef62b6ae791767` (baseline) | `.\mvnw.cmd verify -B` | 152 passed, no failures, errors, or skips (after starting Docker Desktop; the first attempt failed only on missing Docker). |
| 2026-12-15 | `3d3a0f1af17242b2d29d7cf72b5e92a8df2ec779` (red) | `.\mvnw.cmd -Dtest=WalletTopUpApiTest test -B` | 10 run, 10 expected failures (`404` because the routes were absent), 0 errors, 0 skipped. |
| 2026-12-15 | `4ff0941f68f956187e2560889333a3c6e01bdda6` (green) | `.\mvnw.cmd -Dtest=WalletTopUpApiTest test -B` | 11 passed, no failures, errors, or skips (the eleventh case covers disabled/blocked agent-cash targets). |
| 2026-12-15 | `4ff0941f68f956187e2560889333a3c6e01bdda6` (green) | `.\mvnw.cmd verify -B` | 163 passed, no failures, errors, or skips. |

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

## Z1 - Fee quotes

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

The Z1 code and persisted-audit checks are complete.

On 2026-12-14 the synced branch head `c1c2599`, which includes current `main`,
passed `.\mvnw.cmd clean verify -B` with **106 tests**, no failures, errors or
skips. Spotless passed, and Flyway applied V1-V5 on PostgreSQL 16
Testcontainers. The remaining work is process only: push the branch and
complete PR #15 review and merge.
## E2 - Single-payment limits: first failing test (FR-18)
On 2026-12-13 the catalog audit was wired to the shared V4 audit provider on
`feat/catalog-audit` (based on `2694a93`). The new
[CatalogAuditAdapter](../../src/main/java/com/paylink/biller/infrastructure/CatalogAuditAdapter.java)
implements the catalog's internal `CatalogAudit` port using Karim's public
`AuditPort`, so admin biller/service writes now persist `audit_events` rows in
the same transaction as the catalog change instead of returning `503`.

[CatalogAuditIntegrationTest](../../src/test/java/com/paylink/biller/CatalogAuditIntegrationTest.java)
does not mock the audit port. It seeds a real ADMIN account (required by the
`actor_account_id` foreign key), creates a biller and a service, and updates a
biller, then asserts the `audit_events` rows (actor, action, subject type/ID,
reason, correlation ID, before/after metadata, occurrence time) and that
`GET /api/v1/admin/audit-events` returns the biller creation. Before the
adapter, both cases failed with `503` where `201` was expected (2 failures,
0 errors, 0 skipped). With the adapter both pass.
`CatalogApiTest` still passes unchanged (16 cases) because its mock replaces
the port in that suite. An earlier full run stopped on a Docker container
startup failure after the local disk filled; the rerun below passed in full.

- `.\mvnw.cmd "-Dtest=CatalogAuditIntegrationTest" test -B`: **2 passed**, no
  failures, errors, or skips.
- `.\mvnw.cmd "-Dtest=CatalogApiTest" test -B`: **16 passed**, no failures,
  errors, or skips.
- `.\mvnw.cmd verify -B`: **57 passed**, no failures, errors, or skips;
  `BUILD SUCCESS`.

## E2 — Single-payment limits: first failing test (FR-18)

On 2026-12-10, on `feat/payment-limits` based on `b38bee2`, ran:

```powershell
.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B
```

[FraudRuleChainTest](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
uses a fresh active, unrestricted VERIFIED customer fixture for each amount,
with zero prior attempts and `0.00` EGP of bill principal used that Cairo day.
The clock is fixed at `2026-12-10T10:00:00Z` in `Africa/Cairo`. The in-memory
policy sets a `30,000.00` EGP daily cap. The synthetic catalog allows
`1.00`–`20,000.00` EGP, so it covers all four inputs.

| Bill principal (EGP, excluding fees) | Expected single-payment decision |
|---:|---|
| 4.99 | Reject: below the 5.00 minimum |
| 5.00 | Allow |
| 10,000.00 | Allow |
| 10,000.01 | Reject: above the 10,000.00 maximum |

**Observed: 4 cases ran, 4 failures, 0 errors, 0 skipped (exit 1).** All four
stopped at the assertion that a rule chain was available. The first failure was:

```text
No FraudRuleChain implementation to evaluate 4.99 EGP ==> expected: not <null>
```

The other three reported the same missing implementation for their own amount.
The [internal interface](../../src/main/java/com/paylink/fraud/domain/FraudRuleChain.java)
declares the check, but no implementation was found. `check` was never called;
none of the four expected decisions has been verified.

Two earlier invocations stopped before JUnit: first `JAVA_HOME` was unset,
then Spotless flagged formatting in the two new Java files. On the recorded
run, `JAVA_HOME` pointed to JDK 25.0.2 for that shell, Spotless passed, and
compilation targeted Java 21. Only `FraudRuleChainTest` ran.

## E2 — Single-payment limits: passing implementation (FR-18)

On 2026-12-10, `feat/payment-limits` ran the same four cases from `b45864c`
against [ConfiguredFraudRuleChain](../../src/main/java/com/paylink/fraud/domain/ConfiguredFraudRuleChain.java).
The rule looks up the customer's policy by verification level and compares the
bill principal with the tighter of the policy and catalog bounds. The test's
in-memory VERIFIED policy supplies both effective bounds in these four cases.

| Bill principal (EGP) | Observed decision | Violated limit (EGP) |
|---:|---|---:|
| 4.99 | `BELOW_SINGLE_MINIMUM` | 5.00 |
| 5.00 | `ALLOWED` | — |
| 10,000.00 | `ALLOWED` | — |
| 10,000.01 | `ABOVE_SINGLE_MAXIMUM` | 10,000.00 |

- `.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B`: **4 passed**, 0 failures,
  0 errors, 0 skipped. Each case reached the decision assertion.
- `.\mvnw.cmd verify -B`: **25 tests passed**, including application startup
  on PostgreSQL 16.16 with V1–V3. Packaging then failed because Maven could
  not resolve the `repo.maven.apache.org` host to download build dependencies.
- `.\mvnw.cmd -U verify -B`: the retry ran **25 tests**, with 0 failures,
  0 errors and 0 skipped, packaged `target/app.jar`, and reported `BUILD SUCCESS`.

The four decisions verify the single-payment rule with a test policy. V6
database-backed policies and payment admission were not exercised by those cases.

## E2 — BASIC daily payment limit: first failing test (FR-18)

On 2026-12-11, the `feat/payment-limits` worktree at `309cc38` included the
pending merge from `21fd290`. Before adding the daily-limit test, the combined
tree passed all 33 existing tests with `.\mvnw.cmd verify -B` and built
`target/app.jar`. For the new cases, ran:

```powershell
.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B
```

Each case in [FraudRuleChainTest](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
starts with a fresh active, unrestricted BASIC customer, zero recent attempts,
and **4,800.00 EGP** of bill principal already used on **2026-12-10** in
`Africa/Cairo` (fixed clock). The in-memory policy allows single payments of
5.00–10,000.00 EGP and sets a 5,000.00 EGP daily limit. Both bills also fit
the catalog bounds.

| New bill (EGP) | Daily total (EGP) | Expected decision and limit | Observed decision and limit | Result |
|---:|---:|---|---|---|
| 200.00 | 5,000.00 | `ALLOWED`, no violated limit | `ALLOWED`, no violated limit | Pass |
| 200.01 | 5,000.01 | `DAILY_LIMIT_EXCEEDED`, 5,000.00 EGP | `ALLOWED`, no violated limit | Fail |

**6 cases ran: 5 passed, 1 failed, 0 errors, 0 skipped (exit 1).** Formatting
and compilation passed. The four existing single-payment cases passed. Only
the one-piaster-over case failed: both its decision and its reported limit
were wrong. This test supplies prior usage directly; counting active holds
and completed payments and excluding released holds is a separate check.

## E2 — BASIC daily payment limit: passing implementation (FR-18)

On 2026-12-11, the [test from `f16b583`](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
ran unchanged against the updated [rule](../../src/main/java/com/paylink/fraud/domain/ConfiguredFraudRuleChain.java).
After checking the single-payment bounds, the rule adds the new bill principal
to the supplied Cairo-day principal. It rejects only totals above the daily
limit in the customer's policy. Each case started with 4,800.00 EGP already
counted on the same fixed Cairo day.

| New bill (EGP) | Daily total (EGP) | Observed decision | Violated limit (EGP) |
|---:|---:|---|---:|
| 200.00 | 5,000.00 | `ALLOWED` | — |
| 200.01 | 5,000.01 | `DAILY_LIMIT_EXCEEDED` | 5,000.00 |

- `.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B`: **6 passed**, including
  all four single-payment cases; 0 failures, 0 errors, 0 skipped.
- `.\mvnw.cmd verify -B`: **35 passed**, 0 failures, 0 errors, 0 skipped;
  Maven built `target/app.jar` and reported `BUILD SUCCESS`.

The daily cases verify the decision for supplied usage. Calculating that usage
from active holds and completed payments, excluding releases, remains a separate
integration check.

## E2 — Distinct-attempt velocity limit: first failing test (FR-19)

On 2026-12-11, ran the test as local edits on `feat/payment-limits` at `9aa781d`:

```powershell
.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B
```

[FraudRuleChainTest](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
uses a fresh active, unrestricted BASIC customer for each case, a valid
`100.00` EGP bill, and `0.00` EGP already counted that Cairo day. The clock is
fixed at `2026-12-10T10:00:00Z` in `Africa/Cairo`. The in-memory policy sets a
cap of five distinct attempts in 60 seconds and a 10-minute block duration.
The supplied count covers prior distinct attempts in that window; it excludes
the distinct attempt being checked.

| Prior distinct attempts | Current attempt | Expected decision | Observed decision | Result |
|---:|---|---|---|---|
| 4 | Fifth | `ALLOWED`, no block expiry | `ALLOWED`, no block expiry | Pass |
| 5 | Sixth | `VELOCITY_LIMIT_EXCEEDED`, block until `2026-12-10T10:10:00Z` | `ALLOWED`, no block expiry | Fail |

**8 cases ran: 7 passed, 1 failed, 0 errors, 0 skipped (exit 1).** Spotless
passed. Maven ran with OpenJDK 25.0.2 via `JAVA_HOME` set for that shell and
compiled for Java 21. The six existing amount cases and the fifth-attempt case
passed. The sixth attempt failed on both the outcome and the expiry. Neither
velocity case expected or returned a violated EGP limit.

The rule still ignores the attempt count. These cases test only the decision
given supplied usage. Counting attempts in the window, excluding same-key
replays, applying an audited account block, and migrations remain separate work.

## E2 — Distinct-attempt velocity limit: passing implementation (FR-19)

On 2026-12-12, the [test from `55e54ad`](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
ran unchanged against the updated [rule](../../src/main/java/com/paylink/fraud/domain/ConfiguredFraudRuleChain.java).
Before checking amounts, the rule compares the supplied prior-attempt count with
the policy cap. At four prior attempts the current request is the fifth and
continues to the amount checks. At five it is the sixth and is rejected, with an
expiry of the current time plus the configured 10-minute duration.

| Prior distinct attempts | Current attempt | Observed decision | Block expiry (UTC) |
|---:|---|---|---|
| 4 | Fifth | `ALLOWED` | — |
| 5 | Sixth | `VELOCITY_LIMIT_EXCEEDED` | `2026-12-10T10:10:00Z` |

- `.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B`: **8 passed**, including all
  six amount cases; 0 failures, 0 errors, 0 skipped.
- `.\mvnw.cmd verify -B`: **37 passed**, 0 failures, 0 errors, 0 skipped;
  Maven built `target/app.jar` and reported `BUILD SUCCESS`.

The rule reads time from a `Clock` bean when one exists and otherwise uses the
system UTC clock, so the focused test uses its fixed clock without requiring a
production clock bean. These cases verify the decision for supplied usage.
Counting attempts in the 60-second window, excluding same-key replays, applying
an audited account block, and migrations remain separate work.

## E2 — Restricted-account check: first failing test (E2 fraud chain)

On 2026-12-12, local edits on `feat/payment-limits` at `cbdc747` added two
independent cases to
[FraudRuleChainTest](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java).
Both use the fixed `2026-12-10T10:00:00Z` clock in `Africa/Cairo`, a valid
`100.00` EGP bill inside the catalog and policy bounds, no prior principal, and
no prior distinct attempts. The customer is BASIC and active in both cases; only
the `restricted` flag changes.

The first case is the control: an active, unrestricted customer must stay
`ALLOWED`. The second requires the chain to reject a restricted customer with
the new `ACCOUNT_RESTRICTED` outcome. Because no EGP limit is crossed and the
`Customer` record carries no block expiry, both cases expect no violated limit
and no block expiry.

| Customer | Expected decision | Observed decision | Result |
|---|---|---|---|
| Active, unrestricted | `ALLOWED`, no limit, no expiry | `ALLOWED`, no limit, no expiry | Pass |
| Active, restricted | `ACCOUNT_RESTRICTED`, no limit, no expiry | `ALLOWED`, no limit, no expiry | Fail |

Command:

```powershell
.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B
```

**Observed: 10 cases ran, 9 passed, 1 failed, 0 errors, 0 skipped (exit 1).**
Spotless and compilation passed with Java 21. The failure was:

```text
outcome ==> expected: <ACCOUNT_RESTRICTED> but was: <ALLOWED>
```

The test-compile step required the `ACCOUNT_RESTRICTED` enum constant, but the
rule chain still ignores both `Customer.active` and `Customer.restricted`. The
control case passed, and the restricted case's limit and expiry assertions also
passed; only the outcome was wrong. This test covers supplied customer flags
only. Disabled accounts (`active = false`), real Account-port restrictions, block
expiry, database policies, and ordering against velocity and amount checks remain
separate work.

## E2 — Restricted-account check: passing implementation (E2 fraud chain)

On 2026-12-12, the [test from `e21fcd6`](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
ran unchanged against the updated
[rule](../../src/main/java/com/paylink/fraud/domain/ConfiguredFraudRuleChain.java).
The rule now rejects an inactive or restricted customer with
`ACCOUNT_RESTRICTED` before policy lookup, velocity and amount checks. The
decision carries no violated EGP limit and no block expiry.

| Customer | Observed decision | Violated limit | Block expiry |
|---|---|---|---|
| Active, unrestricted | `ALLOWED` | — | — |
| Active, restricted | `ACCOUNT_RESTRICTED` | — | — |

- `.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B`: **10 passed**, 0 failures,
  0 errors, 0 skipped.
- `.\mvnw.cmd verify -B`: **39 passed**, 0 failures, 0 errors, 0 skipped;
  Maven built `target/app.jar` and reported `BUILD SUCCESS`.

This verifies the decision for supplied customer flags. Disabled accounts
(`active = false`) share the same rejection branch but do not yet have a
dedicated case. Real Account-port restrictions, block expiry, database policies,
and ordering against velocity and amount checks remain separate work.

## E2 — Restricted-account coverage: disabled account and check order (E2 fraud chain)

On 2026-12-12, local edits on `feat/payment-limits` after `e172fd4` added two
coverage cases to
[FraudRuleChainTest](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java).
Both use the fixed `2026-12-10T10:00:00Z` clock in `Africa/Cairo` and valid
policy/catalog bounds unless stated otherwise.

| Case | Customer and usage | Expected decision | Observed decision | Result |
|---|---|---|---|---|
| Disabled account | `active = false`, `restricted = false`, 0 attempts, `100.00` EGP bill | `ACCOUNT_RESTRICTED`, no limit, no expiry | `ACCOUNT_RESTRICTED`, no limit, no expiry | Pass |
| Restriction before velocity/amount | `active = true`, `restricted = true`, 5 prior attempts, `4.99` EGP bill | `ACCOUNT_RESTRICTED`, no limit, no expiry | `ACCOUNT_RESTRICTED`, no limit, no expiry | Pass |

- `.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B`: **12 passed**, 0 failures,
  0 errors, 0 skipped.
- `.\mvnw.cmd verify -B`: **45 passed**, 0 failures, 0 errors, 0 skipped;
  Maven built `target/app.jar` and reported `BUILD SUCCESS`.

Both cases passed immediately because the green fix already rejected inactive
and restricted customers before other checks. This is coverage, not a new
red/green step. It verifies the disabled branch and proves that a restricted
customer with a velocity-cap count and a below-minimum bill is reported as
`ACCOUNT_RESTRICTED`, not as a velocity or amount failure. Real Account-port
restrictions, block expiry, database policies, and usage counting remain
separate work.

## E2 — V6 limit policies migration: seeds, upgrade and constraints

On 2026-12-16, on `feat/e2-limit-policies` branched from `b0e2cbc` (the PR #31
merge, after V5 fees landed), added
[V6__limit_policies.sql](../../src/main/resources/db/migration/V6__limit_policies.sql)
test-first. Red commit `c136e7c` added
[LimitPolicyMigrationTest](../../src/test/java/com/paylink/fraud/LimitPolicyMigrationTest.java)
only: 4 run, 1 failure (a V5 database upgraded by no migration instead of `6`),
3 errors (`relation "limit_policies" does not exist`).

V6 creates `limit_policies` with the er-model columns (`verification_level`,
`min_payment`, `max_payment`, `daily_payment_limit`, `velocity_max_payments`,
`velocity_window_seconds`, `velocity_block_seconds`, `effective_from`,
`effective_to`, `created_at`), `UNIQUE (verification_level, effective_from)`,
checks for a known level, positive amounts/counts, `min_payment <= max_payment`,
non-NaN money, and a sane effective period, plus a gist exclusion constraint so
effective periods for one level cannot overlap (the `btree_gist` extension is
created by V5). Seeds: both levels single 5.00–10,000.00 EGP, velocity 5
attempts / 60 seconds / 600-second block from `1970-01-01`; daily limit BASIC
5,000.00 EGP and VERIFIED 30,000.00 EGP. V1–V5 untouched. The two existing
upgrade assertions that enumerate applied migrations
(`FeeAdminApiTest`, `NotificationStoreIntegrationTest`) now expect `6` as well.

- Baseline on fresh `b0e2cbc`: `FraudRuleChainTest` **12 passed**; full
  `verify -B` **163 passed**, 0 failures/errors/skips.
- `.\mvnw.cmd "-Dtest=LimitPolicyMigrationTest" test -B` after V6: **4 passed**.
- `.\mvnw.cmd verify -B` after V6 and the expectation updates: **167 passed**,
  0 failures, 0 errors, 0 skipped; Maven built `target/app.jar`, BUILD SUCCESS.
- One intervening full run failed once in the pre-existing
  `WalletTopUpApiTest.agentCashTopUpToDisabledOrBlockedCustomerReturns404`
  (expected 404, got 201); that class passed 11/11 on rerun alone and the full
  suite then passed 167/167. The top-up path does not read `limit_policies`, so
  this is recorded as a pre-existing intermittent failure, unchanged here.

The DB-backed `PolicyLookup` adapter, AccountAccess mapping, audited velocity
block application, payment usage counting and admin limit routes remain
separate slices; no production Java changed in this slice.

## E2 — DB-backed limit policy lookup adapter

On 2026-12-16, on `feat/e2-limit-policies` after `c3cb63b` (V6), added the
production `PolicyLookup` bean test-first. Red commit `c7d2fcf` added
[LimitPolicyLookupIntegrationTest](../../src/test/java/com/paylink/fraud/LimitPolicyLookupIntegrationTest.java)
only: 3 run, 3 failures, 0 errors — every case failed the “a DB-backed
PolicyLookup bean” assertion because no such bean existed (for a
non-restricted customer the chain would throw `IllegalStateException`).

Green adds
[JpaLimitPolicyLookup](../../src/main/java/com/paylink/fraud/infrastructure/JpaLimitPolicyLookup.java),
a package-private `@Repository` (the `JpaAccountAccessStore` pattern) using an
`EntityManager` native query. It selects the currently effective
`limit_policies` row for the level (`effective_from <= now`, not yet expired,
latest `effective_from` first) and maps it to `LimitPolicy`, converting the
second columns to `Duration`s. The clock follows the `CatalogAuditAdapter`
pattern (`Optional<Clock>`, system UTC fallback; no production `Clock` bean
exists today). `FraudRuleChain` and `ConfiguredFraudRuleChain` are unchanged,
and fraud imports no wallet/payment types.

- `.\mvnw.cmd "-Dtest=LimitPolicyLookupIntegrationTest,FraudRuleChainTest" test -B`:
  **15 passed** (3 new adapter tests, 12 unchanged chain tests), 0 skipped.
  The delete-the-row case runs in a rolled-back transaction and proves the
  values come from the database rather than constants.
- `.\mvnw.cmd verify -B`: **170 passed**, 0 failures, 0 errors, 0 skipped;
  Maven built `target/app.jar`, BUILD SUCCESS. No intermittent
  `WalletTopUpApiTest` failure occurred in this run.

AccountAccess mapping (Option 1 vs 2), audited velocity-block application,
payment usage counting and admin limit routes remain separate slices.

## E2 — Account access mapping to the fraud customer (Option 1)

On 2026-12-16, on `feat/e2-limit-policies` after `48f3724`, added the
`AccountAccessPort`-to-fraud-`Customer` mapping test-first (draft PR #32).
Red commit `5bce899` added the `CustomerLookup` domain port, an empty-stub
`AccountAccessCustomerLookup`, and `AccountCustomerLookupTest`: 10 run,
9 failures, 0 errors (the unknown-account case passed against the stub).

Green implements the Option 1 mapping in
[AccountAccessCustomerLookup](../../src/main/java/com/paylink/fraud/infrastructure/AccountAccessCustomerLookup.java):
`active` is `"ACTIVE".equals(status)` (the wallet entity’s own predicate);
`restricted` is a present restriction with no expiry or an expiry strictly
after the lookup clock (the wallet store already returns only effective
restrictions, and the fraud side re-checks expiry so it is correct for any
`AccountAccess` snapshot; a restriction expiring exactly now is not
restricted, matching `AccountEntity.effectiveRestrictionAt`); the level is
`VerificationLevel.valueOf(...)`, failing fast on unknown values. The
`Customer` record and chain decisions are unchanged, so an active wallet
restriction still yields `ACCOUNT_RESTRICTED` with empty limit/expiry.
Cases cover: ACTIVE BASIC/VERIFIED unrestricted, DISABLED inactive,
manual restriction without expiry, unexpired velocity restriction,
expired-by-one-second and expiring-exactly-now restrictions, DISABLED with
both flags, unknown account, and unknown level.

- `.\mvnw.cmd "-Dtest=AccountCustomerLookupTest,FraudRuleChainTest" test -B`:
  **22 passed** (10 new mapping tests, 12 unchanged chain tests).
- `.\mvnw.cmd verify -B`: **180 passed**, 0 failures, 0 errors, 0 skipped;
  Maven built `target/app.jar`, BUILD SUCCESS.

The lookup bean is not called by production code yet; the fraud admission
service (separate slice) will consume `CustomerLookup`, deciding then
whether it needs the locked variant (`lockCustomer`). Usage counting,
audited velocity-block application and admin limit routes remain separate.

## E2 — Admin limit routes with audited revisions

On 2026-12-16, on `feat/e2-limit-policies` after `dd79a1f`, added the two
audited admin routes from E2 guide item 04 test-first, following the Z1
fee-admin patterns. Red commit `c56dc75` added `LimitAdminApiTest` only:
9 run, 8 failures, 0 errors (all routes returned 404; the unauthenticated
401 case passed).

Green adds `LimitAdminController` (`GET /api/v1/admin/limits`,
`PATCH /api/v1/admin/limits/{verificationLevel}`), domain
`LimitPolicyAdministration`/`LimitPolicyStore`/`LimitPolicyAudit`, JPA store,
`AuditPortLimitPolicyAudit`, and conditional auto-configuration. PATCH is
full replacement of the three amounts (decimal strings, `reason` required):
amounts must be positive with min ≤ max, otherwise 400 and nothing changes.
The currently effective row is locked (`FOR UPDATE`), closed with
`effective_to = now`, and a new revision inserted with the unchanged
velocity values; the `LIMIT_POLICY_UPDATED` audit event (actor, reason,
correlation, before/after metadata) appends in the same transaction. A
no-change patch returns the current policy without writing. Admin-only
access follows the fee controller (401 unauthenticated, 403 non-ADMIN);
unknown levels are 400. Responses carry velocity fields so the effective
policy is fully visible, and because the lookup adapter reads the effective
row per call, patches affect new checks without restart.

- `.\mvnw.cmd "-Dtest=LimitAdminApiTest" test -B`: **9 passed** — seeded
  listing, 401/403 gates, valid PATCH reflected in GET and in
  `PolicyLookup`, revision closing + audit contents, and min>max /
  non-positive / missing-reason / unknown-level patches leaving the seeded
  row and audit count intact.
- `.\mvnw.cmd verify -B`: **189 passed**, 0 failures, 0 errors, 0 skipped;
  Maven built `target/app.jar`, BUILD SUCCESS.

Concurrent PATCHes are serialized by the row lock but have no dedicated
concurrency test yet. Velocity amounts are not patchable (guide patch body
has no velocity fields). Usage counting and the audited velocity block in
the admission flow remain the separate Slice C / E3 work.

## A2 - ElectroCo v1 mock (FR-15, HC2 provider fixture)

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

## Z2 - Notification delivery (FR-22, FR-23, HC5 domain behaviour)

On 2026-12-17 `main` at `38133c6` passed `.\mvnw.cmd clean verify -B` with
**203 tests** and no failures, errors or skips. The notification tests cover:

| Area | Evidence |
|---|---|
| Templates | Completed and failed messages render for SMS, email and push with the state, two-decimal amount and biller; a blank failure reason is rejected. |
| Intake | One SMS and one push row per `PaymentOutcome.v1` event, keyed `payment.outcome.v1:<eventId>` plus the composite identity `(event_key, recipient_account_id, channel)`; a replayed event creates no second row, and a recipient without a push token still gets the SMS. |
| Retries | A failed attempt schedules `RETRY_PENDING` at the configured delay; early retries make no transport call; failure then success reaches `SENT`; three retries after the first attempt end in `UNDELIVERED`; terminal rows are never sent again. |
| Provider outage | A thrown transport exception becomes `TRANSPORT_ERROR` inside the notification module and never reaches the caller, so a notification failure cannot roll back a payment. The mock transport simulates an outage for a configured number of attempts, records every attempt and logs it as `SIMULATED`. |
| Persistence | The V10 table stores template code, destination, rendered subject/body, status, retry count, next/last attempt, error code and sent/created times. `findUnfinished` returns `PENDING` and due `RETRY_PENDING` rows; duplicate inserts are ignored; the Support read model returns channel, status, retry count and timestamps without destination or content. |
| Scheduler | The Spring scheduler and scheduled poller deliver due rows through the JPA store. Future retries and terminal rows are untouched, and a second run makes no extra transport calls. |
| Configuration | `paylink.notifications.retry-count` defaults to `3`, `retry-delay` to `1m` and `poll-interval` to `30s`, overridable through the corresponding environment variables; negative retry values and a non-positive poll interval stop startup. |

### V10 persistence and migration order

`V10__notifications.sql` lives under `src/main/resources/db/notification`, outside
Flyway's default scan. The planning rule requires V10 after V9, and main still
has no V9, so the schema is activated only by the temporary
`paylink.notifications.persistence-enabled` switch in tests and local checks.
Default startup verifies that V10 is not applied and that the store, scheduler
and Support read port beans are absent. The V1-to-V10 test applies exactly V2,
V3, V4, V5, V6 and V10 in a separate schema and proves a repeat migrate changes nothing.

HC5's domain and persistence behaviour is proven: an outage produces
`RETRY_PENDING`, recovery produces `SENT`, exhaustion produces `UNDELIVERED`, and
the notification path never modifies the payment outcome. The end-to-end HC5 run
still needs V9 to activate V10 and the Payments `PaymentOutcome.v1` publisher.
The temporary persistence switch must be removed when V9 and V10 become part of
the default migration path.

### Stage A intake wiring

`AccountAccessNotificationContacts` adapts the wallet
`AccountAccessPort.findContact` read model to notification destinations.
`PaymentOutcomeListener` is an after-commit `PaymentOutcomeEvent` listener, and
`NotificationPersistenceConfiguration` registers the listener and the
`PaymentOutcomeNotifier` bean. An intake failure is logged and cannot escape to
the already-committed payment transaction.

The real-port integration test publishes a synthetic `Completed` outcome through
the Spring event publisher and reads the Support history. It stores one SMS row
for the seeded account and proves the adapter, listener, notifier and V10 store
work together. The final push-token slice adds V14 `accounts.push_token`, the
CUSTOMER-only `PUT /api/v1/me/push-token` endpoint, the optional `pushToken` on
`AccountContact`, and the real contact adapter mapping; the real-port test now
also proves a stored token creates both SMS and PUSH rows with the token as the
push destination, while a missing token still creates SMS only (see the
push-token section below).

## A2 - AquaCo water-biller mock (FR-15, HC3 provider fixture)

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
## K2 - Wallet audit and idempotency (shared providers)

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

## A2 — TopUpNet mobile top-up mock (FR-14, HC6 provider fixture)

On 2026-12-13 the [contract tests](../../mock-billers/topupnet/src/test/java/com/paylink/mock/topupnet/TopUpNetContractTest.java)
compiled and failed six times as expected: `GET /health`, `POST /v1/topups`
and `GET /v1/topups/{reference}` returned `404`. There were no test errors or
skips. The separate PayLink root `.\mvnw.cmd verify -B` passed all 55 tests.

With the routes added, `.\mvnw.cmd -f mock-billers/topupnet/pom.xml verify -B`
passed the **same six tests** on 2026-12-13 with no errors or skips, and the
separate PayLink root `.\mvnw.cmd verify -B` passed all 55 tests.

The [Docker build and wire examples](../../mock-billers/README.md#topupnet-v1)
were checked on the local PayLink network. The build ran all six mock tests.
Image `paylink-topupnet:v1`
(`sha256:d41533fd14b7ad9106c9559016ccb24a18a8a5a4802fa97ac4afd421bdf5a6f9`)
reported healthy, and the mock called a host listener through
`host.docker.internal`.

| Live request | Observed result |
|---|---|
| Create `PL-A2-TOPUP` for `01000000001`, then look up the reference | `202` with `TU-PL-A2-TOPUP`; one `SUCCESS` callback arrived; the status became `SUCCESS`. |
| Create `PL-A2-TOPUP-FAIL` for `01000000009` | `202`; the callback was `FAILED` with `PROVIDER_DECLINED`; the status matched. |
| Create `PL-A2-TOPUP-DOUBLE` for `01000000012` | `202`; the same `SUCCESS` callback arrived twice (HC6 fixture). |
| Reuse `PL-A2-TOPUP` with `51.00`; look up an unknown reference; send a 9-digit phone | `409`; `404`; `400`. |

The double-callback run exercises the provider side of HC6. PayLink's single
completion, duplicate-callback logging and wallet hold require the Payments
integration.

## E3 — Two simultaneous payment requests (HC1, first red)

On 2026-12-10, [PaymentReplayTest](../../src/test/java/com/paylink/payment/PaymentReplayTest.java)
ran locally on `feat/payment-lifecycle`, based on `b38bee2`. From the project root with Docker running:

```powershell
.\mvnw.cmd "-Dtest=PaymentReplayTest" test -B -l target/payment-replay-red.log
```

PostgreSQL 16 started, Flyway applied V1–V3, and signup returned `201`.
Two concurrent Spring MVC requests used the same customer principal, request body and
`Idempotency-Key: demo-pay-01`. Excerpt from the actual first run:

```text
Two same-key POST /api/v1/payments requests ==> expected: <[202, 202]> but was: <[404, 404]>
500.00 EGP card top-up fixture ==> expected: <201> but was: <404>
ElectroCo quote fixture ==> expected: <200> but was: <404>
[ERROR] Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
```

Because the inquiry route was missing, the two requests used a synthetic quote ID to probe
the payment route. A passing run requires a funded wallet and a real quote returned by the
inquiry route. The identical-response, single-payment and single `352.50` EGP hold checks
were **not reached**; this is the red checkpoint, not proof of duplicate-charge protection.

## E3 — V7 payments, inquiries and status history migration

On 2026-12-17, the V7 schema slice added the three Payment Processing tables from the
approved ER model test-first. The red commit `6f9e51e` added
[PaymentMigrationTest](../../src/test/java/com/paylink/payment/PaymentMigrationTest.java).
Run `.\mvnw.cmd "-Dtest=PaymentMigrationTest" test -B` compiled and ran 6 tests:
2 failed and 4 errors, 0 skipped. The fresh database was still at migration 6, the V6→V7
upgrade returned no V7 migration, and inserts failed because `bill_inquiries`, `payments`
and `payment_status_history` did not exist.

The green step added `V7__payments.sql` with the three tables, amount/status/commission/
history checks, indexes and the append-only history trigger. Existing upgrade expectations
in `FeeAdminApiTest`, `LimitPolicyMigrationTest` and `NotificationStoreIntegrationTest` now
include migration 7. The focused run passed 6/6. Full `.\mvnw.cmd verify -B` ran 196 tests:
**195 passed, 1 failed, 0 errors, 0 skipped**; Flyway applied V1–V7. The only failure was
the intentional red `PaymentReplayTest` (`404` on the inquiry/payment routes), so Maven
stopped before packaging. E1 inquiry and E3 admission remain unimplemented.

## E1 — Bill inquiry endpoint with fixture biller and validated quote (FR-8)

On 2026-12-17, the bill-inquiry route was added test-first. Red commit `7a2054f` added
`BillInquiryApiTest` and `BillInquiryUnavailableApiTest`. Focused
`.\mvnw.cmd "-Dtest=BillInquiryApiTest,BillInquiryUnavailableApiTest" test -B` compiled and
ran 5 tests: 4 failed and 1 error, 0 skipped, because `POST /api/v1/bill-inquiries` returned
`404`.

The green step added `BillInquiryController`, `BillInquiryService`, `BillInquiryStore` /
`JpaBillInquiryStore`, and `BillerInquiryPort` with the temporary
`FixtureBillerInquiryAdapter`. The fixture returns the configured `350.00` bill amount (and
synthetic biller reference) for the seeded billers; it is disabled with
`paylink.billers.inquiry.fixture-enabled=false`, and a missing adapter returns
`503 BILLER_UNAVAILABLE` without persisting a row. The route uses the real `CatalogPort` and
`FeeQuotePort`, applies configurable `paylink.payments.quote-validity` (default `5m`), and
persists a `QUOTED` row in V7 `bill_inquiries`. The focused run passed 5/5. Full
`.\mvnw.cmd verify -B` ran 201 tests: **200 passed, 1 failed, 0 errors, 0 skipped**. The
only failure is the intentional red `PaymentReplayTest`: its funding and inquiry fixtures
now pass, and it fails only because `POST /api/v1/payments` is still `404`. Maven stopped
before packaging. The real biller adapter remains pending Alaa's integration port.
## A3 — Normalized biller adapters (FR-15, HC8)

On 2026-12-17, branch `feat/biller-adapters` (from `main` at `fa8d92f`)
added the normalized biller adapter slice:

- `com.paylink.integration.api`: `BillerPort`, `BillerOutcome`
  (`CONFIRMED`, `REFUSED`, `ACCEPTED`, `NO_FINAL_RESULT`), `BillerInquiry`,
  `BillerInquiryResult`, `BillerSubmission`, `BillerStatusQuery`,
  `BillerResult`.
- `com.paylink.integration.infrastructure`: `BillerAdapter`,
  `BillerAdapterRegistry` (routes by configured biller code; unknown billers
  return `NO_FINAL_RESULT` / `BILLER_NOT_CONFIGURED`), `BillerHttp`,
  `ElectroCoAdapter` (v1 REST/JSON), `AquaCoAdapter` (v1 SOAP/XML; provider
  `OVER_BILL` maps to `AMOUNT_EXCEEDS_BILL` with a safe message), and
  `TopUpNetAdapter` (v1 REST/JSON asynchronous `ACCEPTED` plus status query).
- `src/main/resources/application.yml`: `paylink.integration.deadline`
  (default `10s`) and per-biller codes, base URLs and TopUpNet callback URL,
  all overridable through `PAYLINK_BILLER_DEADLINE`,
  `PAYLINK_*_BILLER_CODE`, `PAYLINK_*_BASE_URL` and
  `PAYLINK_TOPUPNET_CALLBACK_URL`.

TDD evidence: `b895b9c` added
[`BillerContractTest`](../../src/test/java/com/paylink/integration/BillerContractTest.java)
(local JDK HTTP stub, six cases); its red run failed at compilation because
the new packages did not exist. `09ac45f` added the implementation and
configuration; focused `BillerContractTest` passed 6/6 and full
`.\mvnw.cmd verify -B` passed 195/195 with BUILD SUCCESS.

Deferred until the dependencies exist on `main`: the callback endpoint,
`TopUpCallbackTest`, and `V9` migration (`PaymentResultPort`, `V7` payments
migration and `V8` are not yet on `main`). The current TopUpNet mock callback
body has no `eventId` and sends no `X-Mock-Callback-Token` header; alignment
is needed before wiring live callbacks.
## K4 — Payment wallet reserve port (V7 dependency)

On `feat/wallet-reserve`, branched from the merged `main` tip `fa8d92f`
(PR #32), Karim's `WalletPort.reserve` slice was delivered in a red/green
sequence so Mariam ElSayed's V7 payment work (PR #33) can hold real money:

- `69104bafa451ffb1e229b4a5bc78493763c10a0d` — red contract tests plus the
  public `WalletPort` and `ReserveResult` API
- `a1db5321def46c7913ee885084168136093f3993` — `WalletPostingService`, the
  JPA store and three test-helper corrections

`WalletPort.reserve(paymentId, walletId, total, audit)` must run inside the
caller's transaction so the payment row, hold, journal and audit commit or roll
back together; without one it throws `IllegalStateException`. It locks the
wallet row (`FOR UPDATE`), then either replays the existing hold for that
payment, returns `CONFLICT` for a different amount, returns
`INSUFFICIENT_FUNDS` when the ledger-derived available balance is too small, or
posts one balanced `HOLD` journal (debit `WALLET_AVAILABLE`, credit
`WALLET_HELD`), the `wallet_holds` row and a `HOLD_RESERVED` audit event linked
to that journal. A failed or rolled-back caller leaves no hold, journal, entries
or audit. Identical retries move no money and write no second audit. Amounts
must be positive with at most two decimals; unknown wallets are rejected.
Customer-first locking remains the caller's responsibility
(`AccountAccessPort.lockCustomer`), and the store locks only the wallet.

Two concurrent `352.50` payments against one `500.00` wallet serialize on the
wallet row: exactly one holds, the other reports `INSUFFICIENT_FUNDS`, and the
available balance never goes negative. Capture, release, `ledgerByPayment`,
HTTP routes and the V8 payment foreign keys remain for the next K4 slice.

Three test-helper corrections landed inside the green commit and are recorded
here for honesty: the rollback case compared a whole `ReserveResult` to the
`HELD` enum (now compares `.status()`), the three-decimal case passed through a
helper that pre-rounded the amount (now passes the raw `352.501`), and the
unknown-wallet check moved into the service because Spring wraps exceptions
thrown inside a repository bean, which hid the expected
`IllegalArgumentException`.

Implementation files:

- `src/main/java/com/paylink/wallet/api/WalletPort.java`
- `src/main/java/com/paylink/wallet/api/ReserveResult.java`
- `src/main/java/com/paylink/wallet/domain/WalletPostingStore.java`
- `src/main/java/com/paylink/wallet/domain/WalletPostingService.java`
- `src/main/java/com/paylink/wallet/infrastructure/JpaWalletPostingStore.java`
- `src/test/java/com/paylink/wallet/WalletReservePortIntegrationTest.java`

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `69104bafa451ffb1e229b4a5bc78493763c10a0d` (red) | `.\mvnw.cmd "-Dtest=WalletReservePortIntegrationTest" test -B` | 8 run, 3 failures and 5 errors, all "no qualifying bean of type `WalletPort`"; 0 skipped. |
| 2026-12-17 | `a1db5321def46c7913ee885084168136093f3993` (green) | `.\mvnw.cmd "-Dtest=WalletReservePortIntegrationTest" test -B` | 8 passed, no failures, errors, or skips. |
| 2026-12-17 | `a1db5321def46c7913ee885084168136093f3993` (green) | `.\mvnw.cmd verify -B` | 197 passed (189 existing + 8 new), no failures, errors, or skips; BUILD SUCCESS. |

## E2 - Fraud admission service: lock, usage and velocity block (Slice C)

On 2026-12-17, `FraudAdmissionService.check(customerId, bill, auditContext)` was added
test-first for payment admission (E3 will call it later). It runs inside one transaction:
it locks the customer row through `CustomerLookup.lockById` (wallet
`AccountAccessPort.lockCustomer`), rejects inactive or restricted customers as
`ACCOUNT_RESTRICTED` without calling the usage port, loads the effective DB limit policy
for the customer's verification level (a missing policy fails fast), asks the new
payment-side `PaymentUsagePort` for prior principal on the original Cairo day (explicit
`Africa/Cairo` zone) and prior distinct attempts in the configured velocity window, then
runs `FraudRuleChain`. On `VELOCITY_LIMIT_EXCEEDED` it applies the velocity block through
`AccountAccessPort.applyVelocityBlock` in the same transaction, so the block commits or
rolls back with the caller's work.

Red commit `4908bbe` (`test: cover fraud admission checks with locked customer usage and
velocity block (OpenCode)`) added `PaymentUsagePort` / `UsageSnapshot`,
`CustomerLookup.lockById`, the `FraudAdmissionService` red stub, and the integration and
lookup tests. Focused
`.\mvnw.cmd "-Dtest=FraudAdmissionServiceIntegrationTest,AccountCustomerLookupTest" test -B`
ran 19 tests: 8 failed, 0 errors, 0 skipped, because the stub returned empty and the
lookup stub never called `lockCustomer`.

The green step implemented `lockById` and `FraudAdmissionService`. The first full run
after the green implementation failed with 12 context errors in `FraudRuleChainTest`:
its slice context scans the `com.paylink.fraud.domain` package and therefore tried to
create the new orchestrator without wallet beans. Its `Fixture` now excludes
`FraudAdmissionService` with an assignable-type component-scan filter; production
wiring is unchanged.

| Date | Tested state | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `4908bbe` (red) | `.\mvnw.cmd "-Dtest=FraudAdmissionServiceIntegrationTest,AccountCustomerLookupTest" test -B` | 19 run, 8 failed, 0 errors, 0 skipped (intentional stubs). |
| 2026-12-17 | green working tree | `.\mvnw.cmd "-Dtest=FraudAdmissionServiceIntegrationTest,AccountCustomerLookupTest" test -B` | 19 passed (7 admission integration cases + 12 lookup cases), 0 failures/errors/skips. |
| 2026-12-17 | green working tree | `.\mvnw.cmd "-Dtest=FraudRuleChainTest" test -B` | 12 passed after the fixture exclusion; 0 failures/errors/skips. |
| 2026-12-17 | green working tree | `.\mvnw.cmd verify -B` | 224 run: 223 passed, 1 failed, 0 errors, 0 skipped. The only failure is the intentional red `PaymentReplayTest` (`POST /api/v1/payments` returns 404 until E3 is implemented); Maven stops before packaging. |

What is proven: real PostgreSQL accounts are locked and mapped; inactive or restricted
customers are rejected before usage is consulted; daily and velocity limits use the
`PaymentUsagePort` snapshot with the explicit Cairo day and velocity window; a velocity
breach sets `is_blocked`, `block_source = 'VELOCITY'`, `block_reason_code =
'VELOCITY_LIMIT'`, `blocked_until` and the audit reason on the account row while
preserving manual blocks and disabled accounts.

What remains: a real `PaymentUsagePort` adapter over V7 `payments` (active holds plus
completed payments per Cairo day and recent distinct attempts, excluding replays with no
payment row) and wiring `FraudAdmissionService` into E3 `POST /api/v1/payments`, where
idempotency claims happen before usage is read.

Implementation files:

- `src/main/java/com/paylink/fraud/domain/FraudAdmissionService.java`
- `src/main/java/com/paylink/fraud/domain/CustomerLookup.java`
- `src/main/java/com/paylink/fraud/infrastructure/AccountAccessCustomerLookup.java`
- `src/main/java/com/paylink/payment/api/PaymentUsagePort.java`
- `src/test/java/com/paylink/fraud/FraudAdmissionServiceIntegrationTest.java`
- `src/test/java/com/paylink/fraud/infrastructure/AccountCustomerLookupTest.java`
- `src/test/java/com/paylink/fraud/FraudRuleChainTest.java`

## E2 - Real payment usage adapter over V7 payments (Slice C)

`JdbcPaymentUsagePort` implements `PaymentUsagePort` over the V7 `payments` table. For a
customer and Cairo day, `usedBillPrincipal` is the sum of `bill_amount` (fees excluded)
for payments created inside that `Africa/Cairo` day (`[day start, next day start)`) with
status `FundsHeld`, `SentToBiller`, `Unknown` or `Completed`; `Initiated`, `Failed`,
`Rejected` and `Refunded` are excluded. `recentDistinctAttempts` counts that customer's
payment rows with `created_at` inside the inclusive `[windowStart, windowEnd]` window
regardless of status; each row is one attempt, other customers are excluded, and E3
idempotency means same-key replays create no additional row. Amounts are returned with
scale 2 (`HALF_UP`); no payments returns `0.00` and `0`.

Red commit `ec05b22` (`test: cover payment usage port daily principal and velocity
attempts (OpenCode)`) added `PaymentUsagePortIntegrationTest` with real seeded accounts,
wallets and payments. Focused
`.\mvnw.cmd "-Dtest=PaymentUsagePortIntegrationTest" test -B` ran 5 tests: 5 failed,
0 errors, 0 skipped, all on the missing `PaymentUsagePort` bean.

The green step added `JdbcPaymentUsagePort`. `FraudAdmissionServiceIntegrationTest` now
marks its recording usage bean `@Primary` so its full-context test still selects the
fake alongside the new real adapter bean. Focused
`.\mvnw.cmd "-Dtest=PaymentUsagePortIntegrationTest,FraudAdmissionServiceIntegrationTest,AccountCustomerLookupTest" test -B`
passed 24/24.

| Date | Tested state | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `ec05b22` (red) | `.\mvnw.cmd "-Dtest=PaymentUsagePortIntegrationTest" test -B` | 5 run, 5 failed, 0 errors, 0 skipped (no `PaymentUsagePort` bean). |
| 2026-12-17 | green working tree | `.\mvnw.cmd "-Dtest=PaymentUsagePortIntegrationTest,FraudAdmissionServiceIntegrationTest,AccountCustomerLookupTest" test -B` | 24 passed (5 usage + 7 admission + 12 lookup), 0 failures/errors/skips. |
| 2026-12-17 | green working tree | `.\mvnw.cmd verify -B` | 229 run: 228 passed, 1 failed, 0 errors, 0 skipped. The only failure is the intentional red `PaymentReplayTest` (`POST /api/v1/payments` returns 404 until E3 is implemented); Maven stops before packaging. |

What remains for E3: wiring `FraudAdmissionService` and `PaymentUsagePort` into
`POST /api/v1/payments` with idempotency claim before the usage read, quote
validation/reprice, wallet reserve, payment + history persistence, and the read/agent
routes.

Implementation files:

- `src/main/java/com/paylink/payment/infrastructure/JdbcPaymentUsagePort.java`
- `src/test/java/com/paylink/payment/PaymentUsagePortIntegrationTest.java`
- `src/test/java/com/paylink/fraud/FraudAdmissionServiceIntegrationTest.java`

## A4 - Settlement load and reconciliation report (FR-24, FR-25, HC7)

Merged in PR #36 (`aa7757e`); V11 persistence enabled by default in PR #58
(`27d6649`); V12 Stage B outbox/consumer merged in PR #73 (`b77ea93`); latest
`main` also includes V13 K2 indexes (`d8ede56`). On `feat/settlement-report`,
`SettlementReportTest` covers the A4 acceptance criteria with PostgreSQL 16
Testcontainers and fakes for the payment ports:

- a valid complete UTF-8 CSV (`<BILLER>-<YYYY-MM-DD>.csv`, agreed header and
  strict amount/currency/status/date checks) is stored as `PROCESSED`, its rows
  are persisted, matched payments produce no discrepancy, and
  `SettlementFileReady.v1` is published in-app after commit;
- HC7: `SUCCESS` claims against `FAILED` or `REFUNDED` local payments create one
  `STATUS_MISMATCH` row per payment and never call `PaymentResultPort.resolve`;
  replaying the same file returns the same `fileId` with no new rows or events;
- a complete valid file confirms covered `UNKNOWN` payments (`CONFIRMED`) and
  refuses absent `UNKNOWN` payments with `ABSENT_FROM_SETTLEMENT`; an amount
  mismatch or missing local reference creates a discrepancy without resolving;
- empty, malformed, duplicate-reference or wrong-date files are stored as
  `REJECTED` with the error code, write no records/discrepancies, publish no
  event and never release holds; a second processed version for the same
  biller/day is rejected as `CONFLICTING_VERSION`;
- the nightly job scans `PAYLINK_SETTLEMENT_DIR` with an injectable `Clock` and
  is idempotent; `GET /api/v1/support/reconciliation/reports` requires
  `SUPPORT`, validates query parameters, and returns the file with counts and
  discrepancies.

`SettlementReconciliationService` handles import, validation, comparison and
resolution through `CatalogPort`, `PaymentLookupPort` and `PaymentResultPort`.
`CatalogPort` gained `findBillerId(String)` so reconciliation resolves the
biller ID through the catalog port instead of reading catalog tables.
`V11__settlement_reconciliation.sql` lives in `db/reconciliation` and is
included in Flyway's default scan; `paylink.reconciliation.persistence-enabled`
is on by default since PR #58 (`27d6649`), and V8 supplied the deferred
payment/ledger foreign keys.

**Stage B completion (PR #73, `b77ea93`):**

- `SettlementReconciliationService.importFile` appends the
  `SettlementFileReady` outbox row (`settlement.file-ready.v1:<fileId>`) in the
  same transaction as the stored file/records/discrepancies, and preserves the
  Stage A after-commit in-app event.
- The V12 outbox relay publishes the durable envelope to `paylink.events` with
  routing key `settlement.file-ready.v1`.
- `ReconciliationBrokerConfiguration` declares durable `paylink.reconciliation`
  and `paylink.reconciliation.dlq` queues plus the `settlement.file-ready.v1`
  binding; `SettlementFileReadyBrokerListener` validates the envelope and the
  matching stored `PROCESSED` file through `CatalogPort`/`SettlementStore` and
  acknowledges idempotently. Poison or mismatched envelopes reject to the DLQ,
  and replayed messages/files add no report rows.
- `OutboxDeliveryTest.settlementFileReadyIsStoredInOutboxAndReplayDoesNotDuplicateReportRows`
  plus `SettlementFileReadyBrokerListenerTest` (7 cases) and
  `ReconciliationBrokerConfigurationTest` (2 cases) cover this path.
- Compose sets `PAYLINK_SETTLEMENT_DIR=/app/settlement-files`,
  `PAYLINK_RECONCILIATION_CRON` (default nightly `0 0 1 * * *`,
  Africa/Cairo), mounts the `settlement-files` named volume, and enables the
  relay and reconciliation broker consumer by default. Copy
  `docs/release/ELECTROCO-2026-12-14.csv.example` into the app container with
  `docker compose cp` (or shorten the cron for a demo) to exercise the scan and
  Support report.

Implementation files:

- `src/main/java/com/paylink/payment/api/PaymentLookupPort.java`
- `src/main/java/com/paylink/payment/api/PaymentSnapshot.java`
- `src/main/java/com/paylink/payment/api/PaymentState.java`
- `src/main/java/com/paylink/payment/api/PaymentResultPort.java`
- `src/main/java/com/paylink/payment/api/FinalOutcome.java`
- `src/main/java/com/paylink/payment/api/ResolutionSource.java`
- `src/main/java/com/paylink/payment/api/ResolutionResult.java`
- `src/main/java/com/paylink/payment/api/FailureReason.java`
- `src/main/java/com/paylink/reconciliation/api/SettlementFileReadyEvent.java`
- `src/main/java/com/paylink/reconciliation/api/ReconciliationReportController.java`
- `src/main/java/com/paylink/reconciliation/domain/*.java`
- `src/main/java/com/paylink/reconciliation/infrastructure/*.java`
  (`SettlementFileReadyBrokerListener` and `ReconciliationBrokerConfiguration`
  added in PR #73 for Stage B)
- `src/main/resources/db/reconciliation/V11__settlement_reconciliation.sql`
- `src/main/resources/db/migration/V12__outbox_events.sql` (shared V12 outbox)
- `src/test/java/com/paylink/reconciliation/SettlementReportTest.java`
- `src/test/java/com/paylink/reconciliation/infrastructure/SettlementFileReadyBrokerListenerTest.java`
- `src/test/java/com/paylink/reconciliation/infrastructure/ReconciliationBrokerConfigurationTest.java`
- `docs/release/ELECTROCO-2026-12-14.csv.example`
- `docker-compose.yml` (`settlement-files` volume and A4 environment)

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | working tree (test-only) | `.\mvnw.cmd "-Dtest=SettlementReportTest" test -B` | Compilation failed: production classes and shared payment API symbols did not exist yet; no production code existed when the test was first written. |
| 2026-12-17 | working tree (implementation) | `.\mvnw.cmd "-Dtest=SettlementReportTest" test -B` | 16 passed, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS. |
| 2026-12-17 | working tree (implementation) | `.\mvnw.cmd verify -B` | 219 passed, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS. |
| 2026-12-18 | PR #73 merged tree (`b77ea93`, tested head `5269f18`/`56c629f`) | `OutboxDeliveryTest`, `SettlementFileReadyBrokerListenerTest`, `ReconciliationBrokerConfigurationTest` focused; full `.\mvnw.cmd verify -B` (E5 runs) | Red `OutboxDeliveryTest` 5 failures on missing V12; green 5/5 + listener/config 9/9, merged focused 19/19; full **412 tests, 0 failures, 0 errors, 0 skipped**, Spotless 326 files clean, domain coverage gate met. |
| 2026-12-18 | `d8ede56` + A4 Compose/sample docs on `feat/a4-stage-b-finish` (working tree) | `docker compose --env-file .env.example -f docker-compose.yml -f docker-compose.deploy.yml config --quiet`; disposable `paylink-a4-smoke` stack (`up -d --build --wait`, `PAYLINK_RECONCILIATION_CRON='*/10 * * * * *'`, synthetic Support account); copied `ELECTROCO-2026-12-14.csv.example` into `app:/app/settlement-files/ELECTROCO-2026-12-14.csv`; scanned, replayed, queried PostgreSQL/RabbitMQ/Support report | Both Compose configs valid; all six containers healthy; cron imported `ELECTROCO-2026-12-14.csv` as `PROCESSED` (`fileId=cc137e06-8542-45ea-856b-1e734d4bfcf0`, `new=true`); one `SettlementFileReady` outbox row published (`attempt_count=1`, event key `settlement.file-ready.v1:<fileId>`); reconciliation broker listener processed it; `paylink.reconciliation` had 1 consumer/0 messages and DLQ 0 with binding `paylink.events -> paylink.reconciliation` for `settlement.file-ready.v1`; Support report returned `PROCESSED`, `recordCount=1`, `matchedCount=0`, `discrepancyCount=1` (`MISSING_LOCAL_PAYMENT`/`OPEN`, biller reference `EL-SETTLE-0001`, 350.00, `CONFIRMED`); re-copying the same file produced `new=false` and counts stayed `1/1/1/1`; stack and volumes removed; focused A4/outbox rerun on the V13 tree passed **30/30** (`SettlementReportTest` 16, `OutboxDeliveryTest` 5, `SettlementFileReadyBrokerListenerTest` 7, `ReconciliationBrokerConfigurationTest` 2). |

Live Compose A4 smoke details (2026-12-18): the sample CSV is deliberately a
synthetic reference not present in the local database, so it exercises the
`MISSING_LOCAL_PAYMENT` discrepancy path and Support report end to end. Copy a
real `PL-...` payment reference into a settlement CSV to show a matched row
instead. Existing Testcontainers tests still cover HC7 `STATUS_MISMATCH`,
strict CSV rejection, conflicting versions and Support authorization.

## Z4 - Build, coverage and API checks (hosted build gate)

On 2026-12-17 the `chore/phase2-build-checks` branch, based on `aa7757e`, turns
the Phase 1 CI job into the Phase 2 hosted build gate from the plan (p. 13):

- `pom.xml` JaCoCo gains a `check-domain-coverage` execution bound to `verify`.
  It analyzes only `**/domain/**` classes (101 of 247 bundle classes) and fails
  the build when aggregate domain LINE coverage is at or below the configured
  0.70 minimum. The restriction was proven empirically before setting 0.70: at a
  temporary 0.90 minimum the check still passed ("Analyzed bundle 'paylink' with
  101 classes", BUILD SUCCESS), which the whole-bundle ratio of 89.21% would not.
- `.github/workflows/ci.yml` keeps the existing triggers (push any branch/tag,
  PR to `main`) and `./mvnw verify -B` with no skip flags, and adds:
  - a "Print and assert domain coverage" step that sums LINE counters over the
    `jacoco.xml` domain packages, prints covered/total/ratio, and fails when no
    domain lines are measured or the ratio is not strictly above 70%;
  - a Surefire test-results artifact upload (`target/surefire-reports/`) with
    `if: always()`, next to the existing JaCoCo report upload;
  - an OpenAPI business-operation counter in the existing health/OpenAPI smoke
    step: distinct method+path pairs from `/v3/api-docs`, `/actuator` excluded,
    asserted at 20 or more and printed in full.

Measured on `aa7757e` before the gate was added (`.\mvnw.cmd verify -B`, 219
passed, 0 failures/errors/skipped):

| Domain package | Covered / total lines | Ratio |
|---|---|---|
| `com.paylink.biller.domain` | 781 / 853 | 91.6% |
| `com.paylink.fraud.domain` | 333 / 342 | 97.4% |
| `com.paylink.wallet.domain` | 1140 / 1197 | 95.2% |
| `com.paylink.fee.domain` | 801 / 856 | 93.6% |
| `com.paylink.notification.domain` | 536 / 544 | 98.5% |
| `com.paylink.reconciliation.domain` | 900 / 1041 | 86.5% |
| **All domain packages** | **4491 / 4833** | **92.92%** |

There is no `com.paylink.payment.domain` package on `main` yet (V7/payment flow
is on ElSayed's branch), so the aggregate covers the six existing packages.

Local Compose smoke on this branch (`docker compose --env-file .env.example up
-d --build --wait`, then removed with `down --volumes --remove-orphans`):
`/actuator/health` returned UP for app+db, `/v3/api-docs` returned OpenAPI
3.1.0, and the new counter found **21 business operations** (the reconciliation
report route is absent while `paylink.reconciliation.persistence-enabled` is
false, so it is not counted). The counter and coverage scripts were also run
directly against the downloaded `openapi.json` and `jacoco.xml` (21 >= 20;
92.92% > 70%), and `ci.yml` was parsed as YAML in a throwaway container with
both embedded Python blocks compile-checked. The hosted run on this branch is
still pending push/PR; mock-image smoke in CI waits for the `feat/compose-mocks`
merge (Z3 Stage A), after which the mock health checks from that branch can be
asserted here.
## Z3 - Compose mock stack (Stage A)

On 2026-12-17 the `feat/compose-mocks` branch, based on `aa7757e`, added the
three mock billers to [docker-compose.yml](../../docker-compose.yml) with app and
mock healthchecks and the provider URLs consumed by the integration adapters.
RabbitMQ and the V12 outbox are not added yet.

Validation:

- `docker compose --env-file .env.example config --quiet` passed.
- `docker compose --env-file .env.example up -d --build --wait --wait-timeout 300`
  built the app and all three mock images and reported all five services healthy.
- `http://localhost:8080/actuator/health` returned
  `{"groups":["liveness","readiness"],"status":"UP"}`.
- `http://localhost:8081/health`, `http://localhost:8082/health` and
  `http://localhost:8083/health` each returned `{"status":"UP"}`.
- From inside the app container, `curl` against `http://electroco:8080/health`,
  `http://aquaco:8080/health` and `http://topupnet:8080/health` returned UP,
  proving the internal service-name URLs.
- `http://localhost:8080/v3/api-docs` returned OpenAPI `3.1.0`.
- The stack was removed with `docker compose ... down --volumes --remove-orphans`.

The app now receives the real adapter environment names:
`PAYLINK_ELECTROCO_BASE_URL`, `PAYLINK_AQUACO_BASE_URL`,
`PAYLINK_TOPUPNET_BASE_URL`, `PAYLINK_TOPUPNET_CALLBACK_URL` and
`PAYLINK_BILLER_DEADLINE`. The smoke checks prove the stack wiring only; payment
execution and the TopUpNet callback route are not on main yet, so no payment or
receipt flow was exercised. Stage B (RabbitMQ, V12 outbox and the two consumers)
remains blocked on the publisher and broker work.

## Z3 - Broker service in the Compose stack (Stage B prep)

On 2026-12-17 the stacked `feat/compose-broker` branch (based on
`feat/compose-mocks` `72700ac`, so its PR opens only after that branch merges)
adds the Stage B broker infrastructure from the Z3 ticket without any event
producer or consumer behavior:

- `docker-compose.yml` gains a `rabbitmq` service
  (`rabbitmq:4-management-alpine`, AMQP 5672 and management 15672 on
  configurable host ports, `rabbitmq-data` volume, `rabbitmq-diagnostics -q
  ping` healthcheck). The app now also waits for `rabbitmq: service_healthy`
  and receives `PAYLINK_RABBITMQ_HOST/PORT/USERNAME/PASSWORD/VIRTUAL_HOST`.
- `pom.xml` gains `spring-boot-starter-amqp`; `application.yml` gains the
  matching `spring.rabbitmq` block (host default `rabbitmq` for Compose).
  No `@RabbitListener`, publisher, exchange or queue declaration exists yet:
  the connection factory is lazy, so tests still start without a broker.
- `.env.example` documents the local-demo broker defaults
  (`RABBITMQ_USER=paylink`, `RABBITMQ_PASSWORD=changeme`); no real secret.

Validation:

- `docker compose --env-file .env.example config --quiet` passed.
- `.\mvnw.cmd verify -B` passed 219 tests, 0 failures/errors/skipped, with the
  AMQP starter on the classpath and no broker reachable from the test JVM.
- `docker compose --env-file .env.example up -d --build --wait --wait-timeout 600`
  reported all six services healthy (db, app, three mocks, rabbitmq).
- `rabbitmq-diagnostics -q ping` inside the broker printed "Ping succeeded";
  the management healthcheck returned `{"status":"ok"}` both from the host
  (`paylink:changeme` from `.env.example`) and from inside the app container
  against `http://rabbitmq:15672/...`, proving service-name reachability.
- `/actuator/health` returned UP. The smoke stack was removed with
  `down --volumes --remove-orphans` (smoke cleanup only; normal runs keep the
  `rabbitmq-data` volume).

Still blocked, unchanged: ElSayed's V12 outbox publisher is the producer these
consumers will bind to (`paylink.events` exchange, `payment.outcome.v1` and
`settlement.file-ready.v1` routing keys per `docs/phase-2/contracts.md`), and
the in-app Stage A listeners stay enabled until the broker bindings pass.
This branch also predates the Z4 coverage/OpenAPI gates, so it must be
rebased onto `main` after both prerequisite PRs merge and revalidated there.
## E3 - V7 payments migration (payments schema prerequisite)

On 2026-12-17, the V7 schema from PR #33 was extracted onto a small branch from
latest `main` (`b6d4c10`) so V8/V9/V10/V11 work is no longer blocked on the full
payment admission endpoint. The red commit `53f15be` added
`PaymentMigrationTest`; focused `.\mvnw.cmd "-Dtest=PaymentMigrationTest" test -B`
compiled and ran 6 tests: 2 failed and 4 errors, 0 skipped. The fresh database was
still at V6, the V6->V7 upgrade returned no V7 migration, and inserts failed
because `bill_inquiries`, `payments` and `payment_status_history` did not exist.

The green step added `src/main/resources/db/migration/V7__payments.sql` with the
three Payment Processing tables, amount/status/commission/history checks, indexes
and the append-only history trigger. Existing migration expectations in
`FeeAdminApiTest`, `LimitPolicyMigrationTest` and `NotificationStoreIntegrationTest`
now include migration 7. The focused run passed 30/30 (12 + 4 + 8 + 6). Full
`.\mvnw.cmd verify -B` passed 225/225 with 0 failures, 0 errors, 0 skipped; the
domain coverage check passed and Maven built `target/app.jar`. V7 is intended to
merge before the rest of PR #33 (E1/E2/E3 admission remain on
`feat/payment-lifecycle`).

## E3 - Customer payment admission: replay-safe POST /api/v1/payments (HC1, FR-9, FR-10, FR-17)

On 2026-12-17, the red commit `3646a36` added `PaymentAdmissionApiTest` with 11
real-JWT/PostgreSQL cases covering successful admission, same-key replay,
same-key different-quote conflict, validation, unknown/foreign quote, expired
quote, changed price, insufficient funds, daily limit, velocity block, and
role/authentication checks. Focused `.\mvnw.cmd "-Dtest=PaymentAdmissionApiTest"
test -B` compiled and ran 11 tests: 11 failed, 0 errors, 0 skipped; every case
failed on the missing `POST /api/v1/payments` route (`404`) while the register,
500.00 card top-up and 350.00 + 2.50 inquiry fixtures succeeded.

The green step added `PaymentController` (`POST /api/v1/payments`, customer-only,
required `Idempotency-Key`), `PaymentAdmissionService`, `PaymentStore` /
`JdbcPaymentStore`, request/response DTOs, and `BillInquiryStore.findQuoted`.
Admission claims the idempotency key before reading the quote, revalidates quote
ownership/expiry and re-prices the service through `CatalogPort`/`FeeQuotePort`,
runs `FraudAdmissionService` (locking the customer), records `Initiated` then
`FundsHeld` (or `Rejected`) in `payments` plus two `payment_status_history` rows,
and reserves the total through `WalletPort.reserve` in the same transaction.
Per the build guide, insufficient funds and amount-limit rejections save `422`
with `paymentReference` and a `Rejected` payment; a velocity block saves `403`
`ACCOUNT_BLOCKED` with `paymentReference` and applies the 10-minute block; the
saved response is replayed for the same key, while a different quote with the
same key returns `409 IDEMPOTENCY_CONFLICT`. Expired or re-priced quotes return
`409 REQUOTE_REQUIRED` and persist nothing.

Focused `.\mvnw.cmd "-Dtest=PaymentAdmissionApiTest,PaymentReplayTest" test -B`
passed 12/12 (11 new cases + the previously red HC1 concurrent replay test),
0 failures, 0 errors, 0 skipped. Full `.\mvnw.cmd verify -B` passed 256/256 with
0 failures, 0 errors, 0 skipped; Spotless, the JaCoCo domain coverage check
("All coverage checks have been met.") and `target/app.jar` packaging succeeded.
Still pending for E3: state-transition unit test, `GET /api/v1/payments/{reference}`,
agent-assisted admission, and dispatch after commit.

## K4 — V8 deferred foreign keys: test step

On 2026-12-17, `feat/wallet-resolution` started from freshly fetched
`origin/main` at `fcef10c4ead1222f361faab16fd13c18f02820dd` in the isolated
`D:\coding\PayLink_Project_Resolution` worktree. GitHub's merged-main
[CI run](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50071438286)
had completed successfully. The only open PR was draft #33 at
`85d1555c46dbd50024514a38092e48d4531511c3`; its payment-admission work was
left outside this wallet slice. Existing worktrees and the original checkout's
untracked `docs/planning/` material were preserved.

The first baseline `verify` could not initialize Docker-backed tests (100
reported tests, 21 initialization errors, no assertion failures or skips).
After `docker desktop start`, the unchanged baseline classes passed
`.\mvnw.cmd verify -B`: **225 tests, 0 failures, 0 errors, 0 skipped**,
Spotless and the domain-coverage gate passed, and Maven built `target/app.jar`.
Maven ran on Java 25.0.2 and compiled for Java 21.
`docker compose config --quiet` also passed.

[LedgerPaymentForeignKeyMigrationTest](../../src/test/java/com/paylink/wallet/LedgerPaymentForeignKeyMigrationTest.java)
specifies the five deferred links supported by V2/V4 and the approved physical
relationship inventory:

- `ledger_accounts.biller_id` to `billers.id`;
- `ledger_transactions.payment_id` to `payments.id`;
- `wallet_holds.payment_id` to `payments.id`;
- `idempotency_records.payment_id` to `payments.id`;
- `idempotency_records.topup_id` to `wallet_topups.id`.

The tests require validated `ON DELETE RESTRICT` foreign keys, rejection of
orphan inserts and updates with PostgreSQL SQLSTATE `23503`, valid and null
optional references, and preservation of referenced parents. Fresh startup and
separate V1/V7 upgrade schemas must reach V8 without later migrations. The V7
upgrade includes existing valid journal, hold and claim links, and a repeat
migrate must apply nothing. The existing V7
`payments.commission_transaction_id` foreign key must remain present exactly
once. No production code or migration is included in this test step.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `fcef10c4ead1222f361faab16fd13c18f02820dd` plus local test edits (red, uncommitted) | `.\mvnw.cmd "-Dtest=LedgerPaymentForeignKeyMigrationTest" test -B` | Compiled; **16 run, 15 expected assertion failures, 0 errors, 0 skipped**. V8 and the five foreign keys are absent; orphan inserts/updates and deletion of referenced parents are currently accepted. The valid/null-reference control passed. Spotless passed. |

An earlier targeted attempt had 14 assertion failures and one test-query error:
PostgreSQL could not choose an operator for concatenating `text` with its internal
`"char"` deletion-rule field. Adding `c.confdeltype::text` corrected only the
metadata query before the recorded red rerun; no application fix was made.

Next, after separate edit and red-commit approvals, add V8 and valid V7 payment
parents to affected reserve fixtures, and update migration-version assertions.
Capture/release, commission and ledger lookup then proceed in further red/green
steps. K5/K6 and payment admission are outside this work. There is no production
implementation to refactor at this red step.

The red step was committed as `b7a78fe` after edit and commit approval.

## K4 — V8 deferred foreign keys: green step

[V8__ledger_payment_foreign_keys.sql](../../src/main/resources/db/migration/V8__ledger_payment_foreign_keys.sql)
adds the five deferred validated foreign keys with `ON DELETE RESTRICT`:
`ledger_accounts.biller_id` to `billers.id`,
`ledger_transactions.payment_id` to `payments.id`,
`wallet_holds.payment_id` to `payments.id`,
`idempotency_records.payment_id` to `payments.id`, and
`idempotency_records.topup_id` to `wallet_topups.id`. V7's commission journal
link was already present and was not duplicated. No column, constraint or
migration was weakened.

Existing migration expectations now include V8 in `FeeAdminApiTest`,
`LimitPolicyMigrationTest`, `NotificationStoreIntegrationTest` and
`PaymentMigrationTest`. The rename of `PaymentMigrationTest`'s fresh-database
method changed its execution order under JUnit's default ordering, so the
existing "empty payment tables" assertion ran after inserting tests. That class
now uses `@TestMethodOrder(OrderAnnotation.class)` with `@Order(1)` on the
fresh-database check; the empty-table assertions were kept unchanged.
`WalletReservePortIntegrationTest` now inserts a real V7 payment for each hold
scenario instead of using random payment UUIDs, so V8 validates real parents.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `b7a78fe` plus local green edits (uncommitted) | `.\mvnw.cmd "-Dtest=LedgerPaymentForeignKeyMigrationTest,WalletReservePortIntegrationTest,PaymentMigrationTest,FeeAdminApiTest,LimitPolicyMigrationTest,NotificationStoreIntegrationTest" test -B` | First run: 53/54 passed; `PaymentMigrationTest` ordering issue fixed. Focused `PaymentMigrationTest` rerun: 6/6 passed. |
| 2026-12-17 | `b7a78fe` plus local green edits (uncommitted) | `.\mvnw.cmd verify -B` | **241 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed, domain coverage checks met, and `target/app.jar` was built. |

Next: capture/release resolution, then positive commission posting and immutable
ledger-by-payment lookup as separate red/green steps. K5/K6 and payment
admission remain outside this work.

## K4 — capture without commission: test step

[WalletCapturePortIntegrationTest](../../src/test/java/com/paylink/wallet/WalletCapturePortIntegrationTest.java)
specifies capture with no agent commission. A confirmed payment must consume
the held funds, debit `WALLET_HELD` and credit system `BILLER_PAYABLE` for the
biller plus `FEE_REVENUE` for the fee in one balanced `CAPTURE` journal, mark
the hold `CAPTURED`, and write one `PAYMENT_CAPTURED` audit event. The tests
also cover identical replay, conflicts on the held total and on a different
split after capture, caller-transaction enforcement, rollback with the caller,
and rejection of invalid amounts. No commission journal is expected in this
slice.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `24ed49a` plus local test edits (red, uncommitted) | `.\mvnw.cmd "-Dtest=WalletCapturePortIntegrationTest" test -B` | Expected compilation failure: `CaptureResult` is absent from `com.paylink.wallet.api` and `WalletPort` has no `capture(...)` method. Spotless passed. No production code changed. |

Next: after edit approval and a separate red-commit approval, add the public
result shape and capture implementation for this no-commission slice. Release,
positive commission posting and ledger lookup remain separate steps.

## K4 — capture without commission: green step

[AgentCommission](../../src/main/java/com/paylink/wallet/api/AgentCommission.java)
and [CaptureResult](../../src/main/java/com/paylink/wallet/api/CaptureResult.java)
add the public API shapes; `WalletPort.capture(...)` now matches the K4 contract.
`WalletPostingService` validates positive bill and non-negative fee amounts,
requires the caller's transaction, rejects a non-empty commission explicitly in
this slice, and writes one `PAYMENT_CAPTURED` audit event only when a new
capture journal is created. `JpaWalletPostingStore` locks the hold's wallet
before the hold, consumes a `HELD` hold whose total matches bill plus fee,
creates system `BILLER_PAYABLE` and optional `FEE_REVENUE` accounts on demand,
posts one balanced `CAPTURE` journal, marks the hold `CAPTURED` with the
resolution journal, and verifies the journal lines for identical replays.
Conflicts post nothing and leave the hold unchanged.

The red test's three-decimal fee assertion was corrected to call
`WalletPort.capture` with the raw `BigDecimal("2.501")`; the previous version
went through the test helper's `setScale(2)` and could not exercise service
validation. No assertion was removed.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `45a044d` plus local green edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletCapturePortIntegrationTest" test -B` | **7 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed. |
| 2026-12-17 | `45a044d` plus local green edits (uncommitted) | `.\mvnw.cmd verify -B` | **248 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed, domain coverage checks met, and `target/app.jar` was built. |

Next: release and conflict resolution red tests, then positive commission
posting and immutable ledger-by-payment lookup as separate steps. K5/K6 and
payment admission remain outside this work.

## K4 — capture without commission: warning cleanup

`JpaWalletPostingStore.capture` and its `captureMatches` helper now carry
`@SuppressWarnings("unchecked")` for JPA's raw `getResultList()` result, matching
the existing `reserve` method. No SQL, lock, posting or validation behavior
changed; the IDE's unchecked-conversion warning for `List<Object[]>` is
suppressed at the two methods that read native `Object[]` rows.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `44db1c8` plus local warning cleanup (uncommitted) | `.\mvnw.cmd verify -B` | **248 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed, domain coverage checks met, and `target/app.jar` was built. |

## K4 — release and conflict resolution: test step

[WalletReleasePortIntegrationTest](../../src/test/java/com/paylink/wallet/WalletReleasePortIntegrationTest.java)
specifies release with no new production code. Releasing a held payment must
debit `WALLET_HELD` and credit `WALLET_AVAILABLE` in one balanced `RELEASE`
journal keyed `{paymentId}:RELEASE`, mark the hold `RELEASED` with the release
journal as `resolution_transaction_id`, and write one `HOLD_RELEASED` audit
event carrying the caller's actor, reason and release journal ID. The tests
also cover identical replay without new journals or audit, a capture after
release conflicting without posting, a release after capture conflicting and
leaving the capture intact, caller-transaction enforcement, rollback with the
caller, and release with no hold conflicting without posting. The proposed
public shape is `ReleaseResult` with `RELEASED`/`CONFLICT` statuses, an optional
journal ID, and `released(...)`/`conflict()` factories following
`ReserveResult` and `CaptureResult`.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `d0d68e9` plus local test edits (red, uncommitted) | `.\mvnw.cmd "-Dtest=WalletReleasePortIntegrationTest" test -B` | Expected test-compilation failure: 15 errors, all from the missing `ReleaseResult` type and `WalletPort.release(...)` method. Spotless passed after `spotless:apply`. No production code changed. |

Next: after edit approval and a separate red-commit approval, add `ReleaseResult`,
`WalletPort.release`, the store release outcome and the release posting/audit
implementation, and make capture and release conflict on the other resolution.
Positive commission posting and immutable ledger lookup remain separate steps.

## K4 — release and conflict resolution: green step

[ReleaseResult](../../src/main/java/com/paylink/wallet/api/ReleaseResult.java)
adds the public result shape with `RELEASED`/`CONFLICT` statuses, an optional
release journal ID, and `released(...)`/`conflict()` factories following the
existing reserve and capture results. `WalletPort` now declares
`release(UUID, AuditContext)`, and `WalletPostingStore` adds a `release` method
and `ReleaseOutcome`. `WalletPostingService` requires the caller's transaction,
asks the store to release, and writes one `HOLD_RELEASED` audit event only when
a new release journal was posted, carrying the caller's actor, reason,
correlation ID and the release journal ID.

`JpaWalletPostingStore.release` finds the hold's wallet, locks the wallet then
the hold, and conflicts without posting when the hold is missing or already
resolved. A `HELD` hold gets one balanced `RELEASE` journal keyed
`{paymentId}:RELEASE` that debits `WALLET_HELD` and credits `WALLET_AVAILABLE`
for the held amount; the hold becomes `RELEASED` with the release journal as
`resolution_transaction_id`. A `RELEASED` replay verifies that the existing
journal still has exactly the two expected wallet entries for the held amount
and returns the same result without posting; a mismatched journal conflicts.
Capture already rejected any hold not in `HELD` (including `RELEASED`), so a
capture after release conflicts and posts nothing.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `4a88761` plus local green edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletReleasePortIntegrationTest" test -B` | **7 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed. |
| 2026-12-17 | `4a88761` plus local green edits (uncommitted) | `.\mvnw.cmd verify -B` | **255 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed, domain coverage checks met, and `target/app.jar` was built. Surefire logged shutdown connection warnings after the tests and still exited with BUILD SUCCESS. |

Next: positive agent commission posting, then immutable ledger-by-payment lookup
as separate red/green steps. K5/K6 and payment admission remain outside this
work.

## K4 — positive agent commission posting: test step

[WalletCommissionPortIntegrationTest](../../src/test/java/com/paylink/wallet/WalletCommissionPortIntegrationTest.java)
specifies positive agent commission posting without changing production code.
A positive commission must post a separate balanced `COMMISSION` journal keyed
`{paymentId}:COMMISSION` that debits system `COMMISSION_EXPENSE` and credits the
agent wallet's `WALLET_AVAILABLE`, return that journal ID from `capture`, and
write one `COMMISSION_POSTED` audit event with the caller's actor, reason and
commission journal ID. The tests also cover identical replay returning the same
capture and commission journals, zero or absent commission posting no commission
journal, mismatched commission replays, capture conflict with commission, and
rollback of the commission journal, audit and agent credit with the caller. No
production code changed.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `3347ba3` plus local test edits (red, uncommitted) | `.\mvnw.cmd "-Dtest=WalletCommissionPortIntegrationTest" test -B` | Expected RED: **10 tests run, 2 failures, 7 errors, 1 passed, 0 skipped**. Nine commission cases failed with `UnsupportedOperationException: Agent commission posting is not implemented in this step`; the absent-commission test already passes. Spotless passed after `spotless:apply`. |

Next: after edit approval and a separate red-commit approval, validate and post
the positive commission journal, audit and replay/conflict handling. Immutable
ledger-by-payment lookup remains a separate step.

## K4 — positive agent commission posting: green step

`WalletPostingService.capture` now validates the optional commission amount as a
non-negative scale-2 decimal; negative values and values with more than two
decimals raise `IllegalArgumentException`. Zero or absent commission remains
commissionless.

When a positive commission is present, `JpaWalletPostingStore.capture` resolves
the agent's wallet and `WALLET_AVAILABLE` ledger account, ensures the debit-normal
system `COMMISSION_EXPENSE` account, and posts a second balanced `COMMISSION`
journal keyed `{paymentId}:COMMISSION` with one `DEBIT` to `COMMISSION_EXPENSE`
and one `CREDIT` to the agent wallet's `WALLET_AVAILABLE`. `CaptureResult` returns
that journal ID. The service records one `COMMISSION_POSTED` audit event for the
payment with the caller's actor, reason and correlation ID, the commission
journal ID, and the agent account and amount metadata.

Captured replays verify both the existing capture journal and the commission
journal entries. Identical requests return the same capture and commission
journal IDs without new postings; a different agent or amount, a commission on a
commissionless capture, or a commissionless request after a commission capture
returns `CONFLICT` and posts nothing. The commission journal, agent credit and
audit roll back with a failed caller transaction.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `333025f` plus local green edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletCommissionPortIntegrationTest,WalletCapturePortIntegrationTest,WalletReleasePortIntegrationTest" test -B` | **24 tests, 0 failures, 0 errors, 0 skipped** (commission 10/10). Spotless passed after `spotless:apply`. |
| 2026-12-17 | `333025f` plus local green edits (uncommitted) | `.\mvnw.cmd verify -B` | **265 tests, 0 failures, 0 errors, 0 skipped**. Spotless and domain coverage checks passed, and `target/app.jar` was built. |

Next: immutable ledger-by-payment lookup, as a separate red/green step. K5/K6
and payment admission remain outside this work.

## K4 - immutable ledger-by-payment lookup: test step

[WalletLedgerLookupPortIntegrationTest](../../src/test/java/com/paylink/wallet/WalletLedgerLookupPortIntegrationTest.java)
specifies the read-only ledger lookup for Support without changing production
code. `WalletPort.ledgerByPayment(UUID)` must return an immutable list of
immutable `JournalSummary` values carrying journal ID, operation type and
posting time, in posting order: `HOLD`, `CAPTURE`, `COMMISSION` for a captured
payment with commission and `HOLD`, `RELEASE` for a released payment. The tests
also cover isolation from another payment's journals and top-up funding, empty
results for a payment with no journals and an unknown ID, rejection of a null
payment ID, snapshot stability across later postings, and no new journals or
audit rows from lookups.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `49d2d86` plus local test edits (red, uncommitted) | `.\mvnw.cmd "-Dtest=WalletLedgerLookupPortIntegrationTest" test -B` | Expected RED: test compilation failed with **19 errors**, all from the missing `com.paylink.wallet.api.JournalSummary` type and `WalletPort.ledgerByPayment(UUID)` method; 0 tests ran. Spotless passed after `spotless:apply`. |

Next: after edit approval and a separate red-commit approval, implement the
read-only ledger-by-payment lookup. K5/K6 and payment admission remain outside
this work.

## K4 - immutable ledger-by-payment lookup: green step

[JournalSummary](../../src/main/java/com/paylink/wallet/api/JournalSummary.java)
adds the immutable public summary (journal ID, operation type, posting time),
and `WalletPort.ledgerByPayment(UUID)` now declares the Support lookup.
`WalletPostingService` rejects a null payment ID and delegates to
`WalletPostingStore.ledgerByPayment`.

`JpaWalletPostingStore.ledgerByPayment` runs a read-only native query over
`ledger_transactions` filtered by `payment_id`, ordered by `posted_at` with
`HOLD`, `CAPTURE`, `COMMISSION`, `RELEASE` priority for equal transaction
timestamps and the journal ID as the final tie-breaker. It returns an immutable
list of `JournalSummary` values converted to `Instant`. Lookups create no
journals, entries or audit rows and leave other payments and top-up funding
excluded.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `086a07d` plus local green edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletLedgerLookupPortIntegrationTest" test -B` | **4 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed after `spotless:apply`. |
| 2026-12-17 | `086a07d` plus local green edits (uncommitted) | `.\mvnw.cmd verify -B` | **269 tests, 0 failures, 0 errors, 0 skipped**. Spotless and domain coverage checks passed, and `target/app.jar` was built. |

Next: finish the K4 wallet slice and hand off for review. K5/K6 and payment
admission remain outside this work.

## E3 - Payment state machine: legal transitions and illegal-transition rejection (section 2.5)

On 2026-12-17, the red commit `75bb0d3` added `PaymentStateMachineTest` with four
cases (the nine legal transition pairs, all 55 other pairs rejected, final states
have no outgoing transition, enum and stored database name mapping) plus a
compiling `PaymentStateMachine` stub. Focused `.\mvnw.cmd
"-Dtest=PaymentStateMachineTest" test -B` ran 4 tests: 3 failed, 0 errors,
0 skipped. The stub allowed all 55 illegal pairs (`expected: 55`, including
`INITIATED -> INITIATED`), did not throw for final states, and returned
`COMPLETED` instead of `Completed`.

The green step implemented the exact nine allowed pairs
(`Initiated -> FundsHeld|Rejected`, `FundsHeld -> SentToBiller`,
`SentToBiller -> Completed|Failed|Unknown`, `Unknown -> Completed|Failed`,
`Failed -> Refunded`) and the stored-name mapping in `PaymentStateMachine`, and
wired `JdbcPaymentStore` so `Initiated -> FundsHeld` and `Initiated -> Rejected`
pass through `PaymentStateMachine.transition` and store state names through
`storedName`. Focused `PaymentStateMachineTest`, `PaymentAdmissionApiTest` and
`PaymentReplayTest` passed 16/16; full `.\mvnw.cmd verify -B` passed 304/304 with
0 failures, 0 errors, 0 skipped, Spotless and the domain coverage check passed,
and `target/app.jar` was built.

## E3 - Payment status read: GET /api/v1/payments/{reference} (authorized participant)

On 2026-12-18, the red commit `493e21b` added `PaymentStatusApiTest` with six
real-JWT/PostgreSQL cases: the owner reads a `FundsHeld` payment's status and
amounts, the owner reads a `Rejected` payment's failure code and reason, an
unknown reference returns `404 NOT_FOUND`, another customer receives `403
FORBIDDEN`, an unauthenticated request receives `401 UNAUTHENTICATED`, and an
agent who did not initiate the payment receives `403 FORBIDDEN`. Focused
`.\mvnw.cmd "-Dtest=PaymentStatusApiTest" test -B` ran 6 tests: 5 failed,
1 passed, 0 errors, 0 skipped. The owner and forbidden cases received `404`
instead of `200`/`403`, the unknown-reference case received Spring's default
`404` body without a `code` field, and the unauthenticated `401` case passed
through the existing security filter.

The green step added `PaymentStatusResponse`, `PaymentStatusService`,
`PaymentStore.findByReference` with its read-only `JdbcPaymentStore` query
(stored status parsed through `PaymentStateMachine.fromStored`), and
`GET /api/v1/payments/{reference}` in `PaymentController` with `404 NOT_FOUND`
and `403 FORBIDDEN` mapping. Only the payment's customer or the account that
initiated it may read it. Focused `PaymentStatusApiTest`,
`PaymentAdmissionApiTest` and `PaymentReplayTest` passed 18/18; full
`.\mvnw.cmd verify -B` passed 310/310 with 0 failures, 0 errors, 0 skipped,
Spotless and the domain coverage check passed, and `target/app.jar` was built.

## K5 - audit-insert failure rollback: initial regression proof

[WalletAuditRollbackIntegrationTest](../../src/test/java/com/paylink/wallet/WalletAuditRollbackIntegrationTest.java)
adds two PostgreSQL 16 regression cases on `feat/wallet-audit-proof`, based on
merged K4 `ca382ce20da3fb22d595cb2f6e4a6a4da90aeba8`. Production code and
Flyway migrations are unchanged. The real `TopUpService` funds synthetic
customers with `500.00`; real V7 payment parents satisfy the V8 foreign keys.
The tests call the real wallet port, store and audit adapter in caller-owned
transactions, without a fake payment-admission implementation.

A test-only `BEFORE INSERT` trigger rejects the selected payment audit. Its
switches use PostgreSQL transaction-local settings, so rollback disables the
fault before the retry. Before raising the distinct SQLSTATE `P9991`, the
trigger verifies that the journal and entries already exist in that same
transaction. The commission fault additionally verifies the captured hold,
capture entries and earlier persisted `PAYMENT_CAPTURED` audit. A missing
precondition raises `P9992`, which cannot satisfy the expected-fault assertion.

- Reserve audit failure: no hold, journal, entry or audit survives; available
  stays `500.00` and held stays `0.00`. A successful retry then leaves one hold,
  one two-line journal and one audit, at `147.50` available / `352.50` held.
- Commission audit failure: capture, commission and the earlier capture audit
  all roll back. The original hold and hold audit retain their IDs; available
  stays `147.50`, held stays `352.50` and the agent remains at `0.00`.
  A successful retry captures once and credits the agent `1.00`.
- Both cases compare complete row snapshots of ledger accounts, holds,
  journals, entries and audits before/after failure, including preexisting
  top-up ledger and audit records. Replaying the successful retry returns
  identical result IDs and leaves those snapshots unchanged.

The initial focused run compiled but produced two setup errors because the
new customer fixture omitted V2's required mobile number. The helper now
supplies distinct synthetic numbers. This was a test-fixture correction, not
a production defect or a meaningful TDD red result. After that correction,
the existing implementation passed both cases without production changes;
no artificial green or refactor step was introduced. The class uses
`@DirtiesContext(AFTER_CLASS)` to release its own cached context, not to claim
the existing suite-wide shutdown problem is fixed.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `ca382ce` plus local test edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletAuditRollbackIntegrationTest" test -B` (Java 25.0.2; first setup run) | 2 tests, 0 failures, 2 fixture errors, 0 skipped; missing customer mobile number. |
| 2026-12-17 | `ca382ce` plus corrected local test edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletAuditRollbackIntegrationTest" test -B` (Java 25.0.2) | **2 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed; the class's Hikari pool closed normally. |
| 2026-12-17 | `ca382ce` plus corrected local test edits (uncommitted) | `.\mvnw.cmd verify -B` (Java 25.0.2) | **271 tests, 0 failures, 0 errors, 0 skipped**. Spotless and domain coverage passed; `target/app.jar` built. Existing suite-wide Surefire 30-second shutdown timeout reproduced; Maven still reported `BUILD SUCCESS` and exit code 0. |
| 2026-12-17 | `ca382ce` plus corrected local test edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletAuditRollbackIntegrationTest" test -B` (Temurin Java 21.0.13.1) | **2 tests, 0 failures, 0 errors, 0 skipped**. Spotless passed; the class's Hikari pool closed normally without the Surefire shutdown timeout. |
| 2026-12-17 | `ca382ce` plus corrected local test edits (uncommitted) | `.\mvnw.cmd clean verify -B` (Temurin Java 21.0.13.1) | **271 tests, 0 failures, 0 errors, 0 skipped**, independently totaled from 42 Surefire XML reports, all reporting Java 21.0.13.1. Spotless and domain coverage passed (**1193/1277 domain lines, 93.42%**); `target/app.jar` built. Existing suite-wide Surefire 30-second shutdown timeout reproduced; Maven reported `BUILD SUCCESS`, exit code 0. |

The Java 21 runs select a checksum-verified portable Temurin JDK through
process-local `JAVA_HOME` and `PATH`; system Java and repository build settings
are unchanged. The JDK is under
`C:\Users\PC\AppData\Local\Temp\opencode\paylink-jdk21\jdk-21.0.13.1+2`.
Focused and full Java 21 logs are under the same OpenCode temp directory as
`k5-audit-focused-java21.log` and `k5-audit-clean-verify-java21.log`. The full
suite timeout also occurs on Java 21, so changing Java alone does not fix it.
Test/container lifecycle cleanup remains a separate test-infrastructure task;
this regression proof does not claim clean shutdown for the whole suite.

These two cases do not establish full HC4,
suite-wide audit completeness, top-up/release audit-failure coverage, funded
load fixtures, or K6 rollback evidence. Those remain separate work; payment
admission and PR #33 are unchanged.

## K5 - top-up and release audit-insert failure regression proof

The next local step extends
[WalletAuditRollbackIntegrationTest](../../src/test/java/com/paylink/wallet/WalletAuditRollbackIntegrationTest.java)
from the initial proof commit `8003b756cd8b8fca69c48262a0a1caf2f0b690f1` on
`feat/wallet-audit-proof`. It adds a parameterized card/agent-cash top-up test
(two cases) and a release test, for five cases in the class. No production
code, Flyway migration, build configuration or payment-admission code changed.

The test-only fault control is now a disposable `k5_audit_faults` table keyed
by correlation ID and audit action, with the expected idempotency key for a
top-up. This replaces the first step's transaction-local settings. Fault
controls are committed before the operation and removed in `finally`, so the
top-up tests call the real `TopUpService` without an outer test transaction.
The tests therefore exercise the service's own transaction boundary rather
than supplying one that could conceal a missing service transaction.

The real audit adapter still reaches a test-only `BEFORE INSERT` trigger.
Before faulting `TOPUP_COMPLETED`, the trigger verifies a completed top-up,
its two-line journal and the matching still-`CLAIMED` idempotency record. The
release fault verifies its two-line journal and a resolved `RELEASED` hold.
As before, only the intended post-write fault raises `P9991`; failed
preconditions raise `P9992` and fail the expected-fault assertion. Snapshots
now include `wallet_topups` and `idempotency_records` as well as all ledger,
hold and audit rows. The instrumentation table is not business state and is
excluded from those snapshots.

- Card and agent cash: start with `500.00` in the customer wallet, attempt
  `100.00` and reject its audit insert. Every business snapshot must match
  the baseline, including no surviving new claim or top-up. Retry the same
  key and correlation after disarming: one completed top-up, two journal
  lines, a linked completed claim and saved `201` body, and one real audit.
  Available becomes `600.00`; replay returns the identical outcome/body and
  leaves every snapshot unchanged. Agent available/held remain `0.00` for
  the cash case, and the top-up/audit record the agent as initiator/actor.
- Release: reject `HOLD_RELEASED` after the resolution writes. The original
  hold and hold audit keep their IDs, no release rows survive, and balances
  remain `147.50` available / `352.50` held. Retry releases once to
  `500.00` / `0.00`; replay keeps the same journal ID and changes no rows.
- The original reserve and commission cases also run against the new
  correlation-scoped fault controls and stricter snapshots.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `8003b75` plus local test edits (uncommitted) | `.\mvnw.cmd spotless:apply -B` (Temurin Java 21.0.13.1) | Passed; only the edited test required formatting. |
| 2026-12-17 | `8003b75` plus local test edits (uncommitted) | `.\mvnw.cmd "-Dtest=WalletAuditRollbackIntegrationTest" test -B` (Temurin Java 21.0.13.1) | **5 tests, 0 failures, 0 errors, 0 skipped**. The new cases passed against the existing implementation without a production fix; the class's database pool closed normally. |
| 2026-12-17 | `8003b75` plus local test edits (uncommitted) | `.\mvnw.cmd clean verify -B` (Temurin Java 21.0.13.1) | **274 tests, 0 failures, 0 errors, 0 skipped** across 42 Surefire XML reports, all reporting Java 21.0.13.1. All five audit-failure cases passed. Spotless and domain coverage passed (**1193/1277 domain lines, 93.42%**); `target/app.jar` built and repackaged successfully. The known suite-wide Surefire 30-second shutdown timeout reproduced; Maven reported `BUILD SUCCESS`, exit code 0. |

Both runs selected the portable Temurin JDK listed above through process-local
`JAVA_HOME` and `PATH`. The focused and full logs are in
`C:\Users\PC\AppData\Local\Temp\opencode\` as
`k5-audit-topup-release-focused-java21.log` and
`k5-audit-topup-release-clean-verify-java21.log`.

The full run again logged: "Surefire is going to kill self fork JVM. The exit
has elapsed 30 seconds after System.exit(0)." The separate lifecycle issue
remains open despite the successful verification and packaging result.
This is regression proof of existing behavior; no production fix or artificial
red/green sequence was needed. It does not establish full HC4, suite-wide
audit completeness, funded load fixtures, full K5 completion or K6 evidence.
After this proof is approved and integrated, measure audit completeness, then
prepare funded load fixtures. Full HC4 still awaits real payment admission;
payment-admission work and PR #33 remain untouched.

### Synchronization with merged A3 callbacks before first push

The extension edits and exact commit message were separately approved and saved
locally as `b2aad615658b0327f7e1d8d9c73f5a66557a8493`. Before the first push,
`origin/main` advanced to `cc43c5386c73b650019244520f6d79008102c64d` through
PR #42 (TopUpNet callbacks and V9 attempt/event tables). A local
`git merge --no-commit --no-ff origin/main` prepares that synchronization without
automatically writing a merge commit. The sole conflict was in the prompt log;
both wallet-proof rows and Alaa's callback row were preserved exactly once.
All other incoming source, configuration, migration and test files match the
merged main commit; the wallet audit test itself is unchanged.

| Date | Tested base | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `b2aad61` plus the uncommitted merge of `cc43c53` | `.\mvnw.cmd clean verify -B` (Temurin Java 21.0.13.1) | **286 tests, 0 failures, 0 errors, 0 skipped** across 43 Surefire XML reports, all reporting Java 21.0.13.1. All five wallet audit-failure cases passed. Spotless and domain coverage passed (**1289/1380 domain lines, 93.41%**); `target/app.jar` built and repackaged. The known suite-wide Surefire 30-second shutdown timeout reproduced; Maven reported `BUILD SUCCESS`, exit code 0. |
| 2026-12-17 | `b2aad61` plus the uncommitted merge of `cc43c53` | `.\mvnw.cmd -f mock-billers/topupnet/pom.xml verify -B` (Temurin Java 21.0.13.1) | **6 tests, 0 failures, 0 errors, 0 skipped**. The mock's `target/app.jar` built and repackaged; `BUILD SUCCESS`, exit code 0. The log contains one asynchronous callback-delivery warning (`HTTP/1.1 header parser received no bytes`). |

Both runs use the same portable JDK through process-local `JAVA_HOME` and `PATH`.
The known application shutdown issue remains separate from this task; the mock
callback warning is recorded without claiming all asynchronous cleanup is fixed.
The synchronization logs are in `C:\Users\PC\AppData\Local\Temp\opencode\` as
`k5-audit-sync-main-cc43c53-clean-verify-java21.log` and
`k5-audit-sync-main-cc43c53-topupnet-verify-java21.log`. Merge edits and the exact
merge commit still require separate approval; no push or PR has been made.

## Z5 - Deploy from main and prove rollback (draft, execution blocked)

On 2026-12-17 the `feat/local-deployment` branch, based on `9d04d00`, implements
the Z5 deploy path as a draft. **No deployment has executed**: there is no
registered self-hosted runner yet, so this section records design and local
validation only — hosted deploy/rollback evidence remains to be captured after
the blockers below clear.

- `.github/workflows/ci.yml`: the existing `build` job (the required check,
  unchanged) gains a main-push-only packaging step that builds the app and
  three mock images tagged by commit SHA via the new
  `docker-compose.deploy.yml` override, saves them to a 7-day artifact
  (`deploy-images-<sha>.tar`), and prints their image IDs. A new `deploy` job
  `needs: build` and runs only on `push` to `main` (branch/PR/tag pushes and
  failed builds can never deploy), on `[self-hosted, paylink-local]`,
  serialized with `cancel-in-progress: false`. It snapshots the previous
  manifest, loads the exact tested images (`docker load`, no rebuild), brings
  up Compose project `paylink-local` with the persistent host env
  (`$HOME/paylink-local-deployment/.env`) plus a generated `.release.env`
  selecting the candidate SHA tag, probes health/OpenAPI, and records the new
  manifest (SHA, run URL, image IDs). The ElectroCo v2 payment probe step is
  gated off (`PAYLINK_DEPLOY_PROBE_V2_PAYMENT=false`) and fails loudly if
  enabled before the v2 adapter and payments flow exist.
- `docker-compose.deploy.yml`: deploy-only override pinning
  `paylink-app/electroco/aquaco/topupnet:${PAYLINK_IMAGE_TAG:-local}`.
  Normal local development still uses `docker-compose.yml` alone.
- `docs/deployment/local-runbook.md`: host prerequisites (runner labels,
  persistent host `.env`, ports), the manual rehearsal commands mirroring the
  job, the rollback drill (redeploy previous SHA tag on the same
  project/volume, repeat probes and wallet/ledger data checks, never
  `down -v`), the backward-compatible-migrations rule, and the evidence each
  real deployment must capture.

Local validation on this branch:

- `ci.yml` parsed as YAML in a throwaway container and structurally asserted:
  jobs are exactly `build` + `deploy`; `deploy.needs == build`; deploy and
  packaging steps carry `github.event_name == 'push' && github.ref ==
  'refs/heads/main'`; `runs-on == [self-hosted, paylink-local]`;
  `cancel-in-progress == false`; required `build` job unchanged/hosted.
- `docker compose --env-file .env.example -f docker-compose.yml
  -f docker-compose.deploy.yml config` resolved image tags
  `paylink-*:local` by default and `paylink-*:deadbeefcafe` with
  `PAYLINK_IMAGE_TAG=deadbeefcafe` (app/electroco/aquaco/topupnet), with
  postgres/rabbitmq keeping their pinned upstream tags.
- Full smoke with the override (`up -d --build --wait`): all six services
  healthy using `paylink-*:local` images, `/actuator/health` UP; stack
  removed with `down --volumes --remove-orphans` (disposable smoke project
  only — the deploy project `paylink-local` and its volumes are never
  recreated by these checks).

Blocked before any real deploy evidence: (1) no `self-hosted`/`paylink-local`
runner is registered on the team host yet — deploy jobs queue by design until
one is; (2) the ElectroCo v2 payment probe needs Alaa's v2 adapter/mock and
ElSayed's merged payments flow, neither of which exists on `main`; (3) the
rollback drill needs its paired rehearsal with Karim (before/after
wallet/ledger checks on synthetic data); (4) the host
`$HOME/paylink-local-deployment/.env` must be prepared by the operator. The
runbook lists these as preconditions rather than claiming a deployment.
## Z2 - V10 activation in the default Flyway path

On 2026-12-17 the `feat/notifications-v10-activation` branch, based on `9d04d00`
(PR #44), removes the temporary Z2 persistence gate now that V9 has landed
(PR #42). The switch existed only while V10 stayed outside Flyway's default
scan; the Z2 section above required removing it once V9 and V10 were part of
the default path:

- `V10__notifications.sql` moved unchanged from `db/notification` to
  `db/migration`, so a fresh database now applies V1-V10 in order.
- `@ConditionalOnProperty(...persistence-enabled...)` removed from
  `NotificationPersistenceConfiguration`, and the
  `paylink.notifications.persistence-enabled` property removed from
  `application.yml`. The store, scheduler, poller, notifier, and after-commit
  listener are now always registered at default startup. V11 reconciliation
  keeps its own gate (Alaa to activate with her module).
- Tests updated to the through-V10 default: migration-version expectations in
  `FeeAdminApiTest`, `LimitPolicyMigrationTest`, `PaymentMigrationTest`, and
  `LedgerPaymentForeignKeyMigrationTest` (lists and current versions 9 -> 10);
  `NotificationStoreIntegrationTest` no longer sets the property or a custom
  Flyway location; `PaylinkApplicationTests` now asserts V10 applied and the
  notification beans present at default startup instead of absent.

Red/green evidence: with only the production move/switch removal applied, the
targeted run (`FeeAdminApiTest, LimitPolicyMigrationTest, PaymentMigrationTest,
LedgerPaymentForeignKeyMigrationTest, NotificationStoreIntegrationTest`) failed
as expected — 46 run, 7 failures, all migration-expectation mismatches
(`expected "9" but was "10"` / unexpected element "10"). After the test
updates the same targeted run passed 46/46. A first full run then exposed one
more obsolete expectation (`defaultStartupLeavesNotificationPersistenceDisabledBeforeV9`,
286 run, 1 failure), which the flipped startup test above resolves.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | working tree (red, production only) | `.\mvnw.cmd "-Dtest=FeeAdminApiTest,LimitPolicyMigrationTest,PaymentMigrationTest,LedgerPaymentForeignKeyMigrationTest,NotificationStoreIntegrationTest" test -B` | 46 run, 7 failures, 0 errors/skipped — migration lists/current version expected through V9, Flyway now at V10. |
| 2026-12-17 | working tree (green targeted) | same command | 46 passed, 0 failures/errors/skipped; BUILD SUCCESS (after `spotless:apply` for one formatting fix). |
| 2026-12-17 | working tree (full) | `.\mvnw.cmd verify -B` | 286 passed, 0 failures, 0 errors, 0 skipped; JaCoCo domain-coverage check met; BUILD SUCCESS. |
| 2026-12-17 | working tree (Compose smoke) | `docker compose --env-file .env.example up -d --build --wait` | All six services healthy; `/actuator/health` UP; fresh database `flyway_schema_history` ends at version 10; stack removed with `down --volumes --remove-orphans`. |

Still blocked, unchanged: end-to-end HC5 against a production
`PaymentOutcome` publisher (ElSayed's payment flow is unmerged and publishes
no outcome event yet) and the broker switch of the same handler (V12 outbox).
Push-device destinations now use the V14 `accounts.push_token` contract and
`PUT /api/v1/me/push-token` endpoint (final slice below).

## Z6 - Demo payment half enabled (full flows live-tested)

On 2026-12-18 the `feat/demo-payment-flip` branch, based on `8220f38`
(PR #56), flips the demo payment half on now that the payments flow has
merged (dispatch PR #53, resolution PR #54, Unknown retry PR #55,
ElectroCo v2 PR #50): `PAYLINK_DEMO_PAYMENT_ENABLED` defaults to `true`
(set it `false` to run only register/login/top-up/wallet, exit 3), the
BLOCKED text is replaced, and the README limitation paragraph is removed.
Inquiry still uses the fixture biller adapter (350.00 EGP by default);
submit/status go to the live mock adapters.

Live testing against the Compose stack found and fixed three real issues
in the previously guarded code path:

1. **Poll window too short.** Payments were observed going
   `SentToBiller` → `Unknown` at the 10s dispatch deadline and resolving
   only on the first scheduled status-query retry (+1m; attempts in
   `biller_attempts`: SUBMIT then STATUS_QUERY/RESOLUTION ~83s later,
   payment ends `Completed`). The poll window is now 60 attempts × 2s with
   a comment explaining the retry-driven resolution.
2. **Status literals are TitleCase.** The merged status endpoint returns
   `Completed`/`Refunded`/`SentToBiller`/`Unknown` (matching the
   `payments_status_check` enum), not uppercase — terminal/intermediate
   comparisons updated (`Failed` remains an intermediate state in refund
   mode: lifecycle `Failed -> Refunded`).
3. Earlier first-half bugs carried over (11-digit phone; top-up HTTP 201).

Final live results (Git Bash, stack with login enabled):

| Run | Result |
|---|---|
| `./scripts/demo.sh success` | quote `bill=350.00 fee=2.50 total=352.50`, payment `SentToBiller → Unknown → Completed` via retry, wallet `available=147.50 held=0.00`, **exit 0** |
| `./scripts/demo.sh refund` | AquaCo refusal payment `SentToBiller → Unknown → Refunded` via retry, wallet `available=500.00 held=0.00` restored, **exit 0** |
| token-leak grep over captured outputs | 0 matches (`eyJ`/`Bearer`) |

`bash -n` clean. No Java/config changed. Still blocked: SMS/push receipt
assertion in the demo (no production `PaymentOutcome` publisher on `main`
yet — grep finds only the record, notifier, and listener), the workload
measurement, and the video. The observed submit-to-resolution latency via
the +1m retry is recorded here as observed behavior of the merged
dispatch/resolution flow, not changed by this demo-only branch.

## A5 - ElectroCo v2 isolated change (change request, section 4.2)

On `feat/electroco-v2` from green `main` at `e9c6c50` (saved v1 baseline),
`ElectroCoAdapter` and the ElectroCo mock moved to the signed v2 wire while
every other module stayed untouched:

- v1 baseline at `e9c6c50`: `BillerContractTest` 6/6 and
  `ElectroCoV1ContractTest` 3/3 passed. Baseline v1 trace: inquiry
  `POST /v1/inquiries {"meterNumber":"1000000001"}` returned
  `{"amountEgp":"350.00","invoiceRef":"EL-INV-1000000001"}` (normalized
  `CONFIRMED`), payment
  `POST /v1/payments {"reference":"PL-001","meterNumber":"1000000001","amountEgp":"350.00"}`
  returned `{"status":"CONFIRMED","providerRef":"EL-PL-001"}`, and
  `GET /v1/payments/PL-001` returned the same receipt.
- v2 wire: `POST /v2/inquiries {meterId}` returns `{amountPiasters, invoiceRef}`;
  `POST /v2/payments {requestRef, meterId, amountPiasters}` returns
  `{status, receiptRef}`; `GET /v2/payments/{requestRef}` is a signed empty-body
  query. `350.00` EGP round trips to `35000` piasters; non-integer wire amounts
  are rejected. `X-ElectroCo-Signature` carries lowercase hex HMAC-SHA256 over
  UTF-8 `METHOD` + newline + raw path + newline + raw body; the mock rejects
  missing, wrong or tampered signatures with `401` before handling.
- `paylink.integration.adapters.electroco.signing-secret`
  (`PAYLINK_ELECTROCO_SIGNING_SECRET`) and `electroco.signing-secret`
  (`ELECTROCO_SIGNING_SECRET`) share the local synthetic default
  `paylink-local-electroco-secret`.
- TDD: `711ff4f` added failing `ElectroCoV2ContractTest` in the app and the
  mock (mock 6/6 failed on missing `/v2/...` routes; app compilation failed
  because the adapter had no signing-secret constructor). `057043e` added the
  signed v2 adapter, the v2 mock routes and signature validation, updated the
  existing ElectroCo stubs to v2 with unchanged normalized assertions, and
  documented the wire in `mock-billers/README.md`.

Diff scope for `e9c6c50..057043e`: only `ElectroCoAdapter`,
`application.yml`, `mock-billers/electroco/`, `mock-billers/README.md` and the
ElectroCo tests - no Payment, Catalog, Fees or Wallet edits.

| Date | Tested SHA | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-18 | `e9c6c50` (v1 baseline) | `.\mvnw.cmd "-Dtest=BillerContractTest" test -B`; `.\mvnw.cmd -f mock-billers\electroco\pom.xml test -B` | 6/6 and 3/3 passed; BUILD SUCCESS. |
| 2026-12-18 | `711ff4f` (red) | `.\mvnw.cmd -f mock-billers\electroco\pom.xml "-Dtest=ElectroCoV2ContractTest" test -B`; `.\mvnw.cmd "-Dtest=ElectroCoV2ContractTest" test -B` | Mock 6 run, 6 failures (404 on `/v2` routes); app build failed on the missing adapter signing-secret constructor. |
| 2026-12-18 | `057043e` (green targeted) | `.\mvnw.cmd "-Dtest=ElectroCoV2ContractTest,BillerContractTest" test -B`; `.\mvnw.cmd -f mock-billers\electroco\pom.xml test -B` | 10/10 and 9/9 passed (V1 3, V2 6); BUILD SUCCESS. |
| 2026-12-18 | `057043e` (full) | `.\mvnw.cmd verify -B` | 290 passed, 0 failures, 0 errors, 0 skipped; Spotless, domain coverage and `target/app.jar` passed; BUILD SUCCESS. |

## Z4 - CI Compose wait timeout raised to 300s

On 2026-12-18 the `chore/ci-wait-timeout` branch, based on `9f8c8eb`, raises
the hosted `build` job's Compose smoke `--wait-timeout` from 120s to 300s.
Since PR #44 the stack has six first-boot services (db, app, three mock
billers, RabbitMQ); 120s was sized for the old two-service Phase 1 stack and
risks a flaky hosted timeout even though the same stack is locally healthy in
~30s. The `deploy` job already used 300s. No other workflow behavior changes:
triggers, the required `build` check name, coverage/OpenAPI gates, and the
main-push-only packaging/deploy conditions are untouched.

Validation: `ci.yml` re-parsed as YAML in a throwaway container with the Z5
structural assertions still passing (jobs, needs, conditions, runner labels,
concurrency); `docker compose --env-file .env.example config --quiet`
passed. No Java/build inputs changed, so no Maven run was needed.

## Z6 - Demo CLI first half, README, and deployment comparison

On 2026-12-17 the `feat/demo-cli` branch, based on `e9c6c50` (PR #45), starts
Z6 with everything that is honestly exercisable today. The payment half of
the demo, the workload measurement, and the video remain blocked and are
guarded/documented rather than claimed:

- `scripts/demo.sh` (`success`/`refund`): health preflight, register a fresh
  synthetic customer (unique email/phone per run), login (access token
  captured by `sed` extraction, never printed), card top-up of `500.00` EGP
  with `demo-approved` + a unique `Idempotency-Key`, then `GET /wallet`
  asserting `available=500.00 held=0.00`. The inquiry → pay → poll half
  (ElectroCo `meter_number=1000000001` for success expecting `COMPLETED` and
  `147.50/0.00`; AquaCo `customer_number=2000000009` refusal for refund
  expecting `REFUNDED` and `500.00/0.00`) is implemented against the
  `feat/payment-lifecycle` shapes (`BillInquiryRequest/Response`,
  `PaymentAdmissionRequest{quoteId}`) but guarded by
  `PAYLINK_DEMO_PAYMENT_ENABLED=true`; by default the script prints the exact
  missing pieces and exits 3 (blocked).
- `README.md`: two-command run (`docker compose up --build --wait`, then
  `./scripts/demo.sh success`, Git Bash on Windows), the
  `PAYLINK_LOGIN_JWT_SIGNING_KEY` prerequisite for login/demo, and the
  guarded-payment limitation stated plainly.
- `docs/deployment/comparison.md`: local Docker host vs cloud VM vs managed
  containers (cost assumptions, scaling, operations, reproducibility,
  data safety, demo access) with a recommendation for the assessed demo.

Live validation (Git Bash on this machine, stack started with
`PAYLINK_LOGIN_JWT_SIGNING_KEY` set, `--env-file .env.example`):

| Run | Result |
|---|---|
| `bash -n scripts/demo.sh` | syntax OK (shellcheck not installed on this machine) |
| `./scripts/demo.sh success` (1st live run) | FAIL at register: generated phone had 12 digits — fixed to `010` + 8 digits (11 total) |
| `./scripts/demo.sh success` (2nd run) | FAIL at top-up: expected HTTP 200, actual **201** — fixed to accept 200/201 |
| `./scripts/demo.sh success` and `./scripts/demo.sh refund` (final) | Register/login/top-up/wallet passed (`available=500.00 held=0.00`), then the documented BLOCKED message, exit 3, in both modes |
| `PAYLINK_DEMO_PAYMENT_ENABLED=true ./scripts/demo.sh success` | Clean FAIL: `POST /api/v1/bill-inquiries` returned 404 as expected pre-merge (exit 1, no hang) |
| token-leak grep over all captured outputs | 0 matches for `eyJ`/`Bearer` — tokens never printed |

No Java or configuration changed, so no Maven run was needed; the Compose
stack stayed healthy throughout and was removed with
`down --volumes --remove-orphans` after the checks.

Still blocked for Z6 completion: the payment half end-to-end (needs
ElSayed's payments flow merged — inquiry is fixture-only on her branch and
there is no `GET /payments/{reference}` or outcome publisher yet), the
100 payments/s × 60s workload (needs Karim's funded synthetic accounts plus
that same payments flow; no numbers are quoted), and the 8-minute video
(segments need ElectroCo v2 (Alaa) and a real Z5 deployment).

## Phase 2 UI - simple customer web app and Compose startup fix

Added a simple multi-page customer web app on `feat/demo-ui` (worktree
`D:\coding\PayLink_Project_DemoUI`) without new Maven dependencies:

- Static pages under `src/main/resources/static/`: `index.html` (landing),
  `login.html`, `register.html`, `dashboard.html` (account/verification,
  wallet balances, recent transactions), `topup.html` (card top-up with hidden
  automatic idempotency key), `billers.html` (active billers and required
  fields), and `pay-bill.html` (normal page stating payment/refund controls are
  pending the payment API; no fake payments). Shared `css/app.css` and
  `js/app.js`; the token is kept only in `sessionStorage` and never rendered.
- TDD history: red commits `4c9a15e` and `a9298e9` added/revised
  `DemoUiTest`; both runs failed genuinely (initial single-page test 404;
  revised multi-page test failed on missing page links/assets). Green commit
  `82df64b` added the pages/assets; focused Java 21 `DemoUiTest` passed 1/1
  with 0 failures/errors/skips, `node --check` passed, and live browser smoke
  covered register -> login -> verify -> 2000.00 top-up -> dashboard wallet
  (`2000.00 EGP` available) -> billers (AquaCo/ElectroCo/TopUpNet; ElectroCo
  service and required `meter_number`) -> pay-bill pending page.
- Compose fix commit `6a5e677`: removed the RabbitMQ named volume from
  `docker-compose.yml` (mounting it caused `.erlang.cookie: eacces` on this
  Windows Docker setup and blocked app startup) and added local-demo defaults
  including `PAYLINK_LOGIN_JWT_SIGNING_KEY` to `.env.example`; README now
  documents copying `.env.example` to `.env` and running
  `docker compose up --build --wait`. Fresh validation: all six Compose
  services (`app`, `db`, `rabbitmq`, `electroco`, `aquaco`, `topupnet`) were
  healthy, `http://localhost:8080/` loaded, and register/login through the
  Compose app returned `BASIC`/`ACTIVE` with a token. Stack was stopped after
  the check.
- Synced with `origin/main` at `0297d57`; merge commit `84f05f6` preserved the
  README conflict by keeping both the UI/env/Compose instructions and main's
  `scripts/demo.sh` second command note. Full Java 21
  `.\mvnw.cmd verify -B` on the merged tree passed **287 tests, 0 failures, 0
  errors, 0 skipped**; Spotless, domain coverage and `target/app.jar` passed.
  The known Surefire 30-second shutdown timeout reproduced despite
  `BUILD SUCCESS` and exit code 0. Logs:
  `demo-ui-pages-red-java21.log`, `demo-ui-pages-green-java21.log`,
  `demo-ui-compose-up.log`, `demo-ui-merge-0297d57-verify-java21.log` in
  `C:\Users\PC\AppData\Local\Temp\opencode\`.

The web app satisfies the simple-UI requirement for current account, wallet,
top-up and biller-catalog features only. Bill inquiry/payment/refund UI and
the demo video's pay/refund segments remain blocked on the payment flow; no
payment behavior was fabricated.

## E6 - architecture, quality analysis, pattern notes and evidence index

On 2026-12-18, branch `docs/phase-2-architecture` from `origin/main` added the
E6 documentation package. PR #33 (`feat/payment-lifecycle`) merged to `main`
as `5f2c032` (head `7874c85`, same tree `ccc32ba`) while the docs were being
drafted:

- `docs/adr/0002-architecture-style.md` compares a service split from the
  start, an in-process-only modular monolith and the chosen modular monolith
  with selective event-driven evolution.
- `docs/adr/0003-module-communication.md` compares public ports and immutable
  DTOs with shared repositories/direct table access and in-monolith RPC, using
  real repository examples and the remaining production port gaps.
- `docs/adr/0005-broker-evolution.md` compares in-app events, direct publish
  and a transactional outbox with a relay and RabbitMQ consumers/planned V12,
  and records the existing Compose broker proof and before/after traces.
- `docs/patterns/state.md` records the payment state machine problem, red
  commit `75bb0d3`, actual prompt/answer, critique and green commit `8b9a9b1`
  (PR #33, not yet on `main`).
- `docs/patterns/chain-of-responsibility.md` records the fraud chain's red and
  green commits, boundary outcomes, critique and final code/tests on `main`.
- `docs/design/quality-analysis.md` covers performance, availability and
  modifiability using only existing measured data; it states explicitly that
  no latency or throughput benchmark exists and marks E4/E5 end-to-end gaps.
- `docs/phase-2/evidence-index.md` indexes tested SHAs, HC1-HC8 status,
  red/green commit links, architecture/pattern notes and known gaps.

No Java, configuration or migration files changed on this branch. References
to PR #33 files use immutable GitHub commit/blob links; the same files are now
on `main` at `5f2c032`.

Validation on the working tree before commit:

- Markdown link check across the seven new docs: **82 links checked, 0 broken**
  (relative repository files plus GitHub commit and commit-file links; commit
  SHAs and blob paths verified through `git cat-file`).
- Commit SHAs, test counts and HC statuses were cross-checked against
  `docs/phase-2/evidence.md`, `docs/prompt-log.md` and git history. Where
  evidence was absent (HC2, HC3, full HC4, end-to-end HC5, E4, E5, latency/
  throughput), the documents say so rather than inferring results.
- Whitespace/trailing-space check on new and edited docs: clean.
- Documentation-only task: no Java tests were invented or claimed; hosted CI
  will run on the PR as usual.

## E3 - Dispatch after hold commit, ambiguous send and crash resume

On 2026-12-18, branch `feat/payment-dispatch` from `origin/main` at `ead4a00`
added dispatch after the admission transaction commits, without changing the
V7/V9 schema or adding a migration.

The red commit `c1c00c0` added `PaymentDispatchApiTest` (four cases) and
`PaymentDispatchRecoveryTest` (two cases) with a compiling no-op
`PaymentDispatchService` stub and temporary bean wiring. Focused
`.\mvnw.cmd "-Dtest=PaymentDispatchApiTest,PaymentDispatchRecoveryTest" test -B`
ran **6 tests: 4 failures, 1 error, 0 skipped**. The success case errored
because no deadline was stored (`next_query_at` was null); the ambiguous and
throwing cases failed because the biller was never called; the recovery cases
failed because `resumePending()` returned `0`; the rejected-admission case
passed because nothing should be dispatched for a rejection.

The green step:

- publishes `PaymentAdmittedEvent` inside the admission transaction after the
  `FundsHeld` response is saved; `PaymentAdmittedListener` catches the event
  only in `AFTER_COMMIT` phase, so rejected or rolled-back work never dispatches;
- claims a `FundsHeld` payment in a short transaction: locks the row, moves it
  to `SentToBiller` through `PaymentStateMachine`, stores the configured
  deadline in `payments.next_query_at`, appends history row 3
  (`FundsHeld -> SentToBiller`, event `SENT_TO_BILLER`, system actor), and
  inserts a started `biller_attempts` row (`operation=SUBMIT`);
- calls `BillerPort.submit` outside any database transaction using the stable
  `payments.reference`, records the normalized outcome, provider reference and
  response JSON on the attempt, and copies a returned provider reference to
  `payments.biller_reference`;
- on `NO_FINAL_RESULT` or a thrown provider exception, records the submit
  attempt and makes one `queryStatus` call (`operation=STATUS_QUERY`) with the
  original payment reference; it never submits that send a second time;
- leaves the payment in `SentToBiller` after recording immediate
  `CONFIRMED`/`REFUSED`/`ACCEPTED` outcomes; E4's resolver, timeout-to-`Unknown`
  and capture/release/commission remain separate work;
- exposes `resumePending()` scanning only `FundsHeld` payments for a crash
  before any dispatch claim, and wires a startup `ApplicationRunner` to call it
  when dispatch is enabled; concurrent resume claims the row once;
- adds `paylink.payments.dispatch-deadline` (default `10s`) and
  `paylink.payments.dispatch-enabled` (default `true`) configuration. Existing
  admission, status-read and replay tests set `dispatch-enabled=false` so they
  keep testing admission in isolation without real HTTP calls.

Focused green run:
`.\mvnw.cmd "-Dtest=PaymentDispatchApiTest,PaymentDispatchRecoveryTest,PaymentAdmissionApiTest,PaymentStatusApiTest,PaymentReplayTest" test -B`
passed **24/24** (dispatch API 4, recovery 2, admission 11, replay 1, status 6).
Full `.\mvnw.cmd verify -B` on the working tree passed **338 tests, 0 failures,
0 errors, 0 skipped**, Spotless and domain coverage checks passed and
`target/app.jar` was built; the known end-of-suite Surefire shutdown warning
still printed while Maven reported `BUILD SUCCESS` (exit 0, 4m43s).

## E4 - Payment result resolution: capture/refund, replay and serialization

On 2026-12-18, local stacked branch `feat/payment-resolution` from
`feat/payment-dispatch` (`698f3c3`, PR #53 still open) implemented the first E4
slice: the production `PaymentResultPort.resolve`.

Red commit `fc01096` added `PaymentResolutionTest` (6 real-PostgreSQL cases)
and a compiling `PaymentResolutionService` stub returning `NOT_FOUND`, plus
temporary bean wiring. The first run failed on a fixture typo (synthetic phone
prefix `014` rejected at registration); after changing it to `012`, focused
`.\mvnw.cmd "-Dtest=PaymentResolutionTest" test -B` ran **6 tests: 6 failures,
0 errors, 0 skipped**, with `expected: <APPLIED> but was: <NOT_FOUND>` and the
expected missing-behaviour assertions.

The green step:

- runs resolution inside a `TransactionTemplate` transaction after locking the
  payment row by reference (`SELECT ... FOR UPDATE`), serializing
  callback/query/settlement races;
- checks the biller code through `CatalogPort.findService(serviceId)`; an
  unknown reference or wrong biller returns `NOT_FOUND`, while
  `Initiated`/`FundsHeld`/`Rejected` returns `CONFLICT`;
- checks prior `RESOLUTION` rows in V9 `biller_attempts` by source + sourceKey:
  identical outcome returns `DUPLICATE`, different outcome returns `CONFLICT`;
  final `Completed`/`Failed`/`Refunded` with matching outcome returns
  `DUPLICATE`, otherwise `CONFLICT`; no new migration;
- `CONFIRMED` from `SentToBiller` or `Unknown`: calls `WalletPort.capture` with
  biller ID, bill, fee and an optional positive `AgentCommission` snapshot,
  records `PAYMENT_COMPLETED` history and finalizes `Completed`; a posted
  commission journal ID/time is stored on the payment snapshot;
- `REFUSED` from `SentToBiller` or `Unknown`: records `Failed` +
  `PAYMENT_FAILED` history with failure code/reason, calls `WalletPort.release`
  with the failure message as audit reason, then records `Refunded` +
  `PAYMENT_REFUNDED` history and finalizes; both paths set rollback-only and
  return `CONFLICT` if wallet posting conflicts;
- records the applied source/outcome in `biller_attempts`
  (`operation=RESOLUTION`, `normalized_response` JSON carries source/sourceKey).

A first full `verify -B` run after the green code failed with 28 context errors
(`TopUpCallbackTest` 12 and `SettlementReportTest` 16) because those tests
define their own `PaymentResultPort` fake beans and the new production bean
made the type ambiguous. Marking both test fakes `@Primary` fixed the test
contexts without changing production behaviour.

Observed validation: focused `PaymentResolutionTest` **6/6**; full
`.\mvnw.cmd verify -B` passed **344 tests, 0 failures, 0 errors, 0 skipped**,
Spotless and domain coverage checks passed, `target/app.jar` built, BUILD
SUCCESS (5m07s; known end-of-suite Surefire warning still printed).

Remaining E4 work not in this slice: timeout-to-`Unknown` and status-query
retry worker (+1/+5/+15 min), `PaymentLookupPort.listForSettlement`, Support
read endpoint, `PaymentOutcome.v1` after-commit publisher, and enabling
callbacks/reconciliation by default.

## K5 - combined completion: measured audit completeness and funded load fixture

PR #43 was merged into `main` as
`3886622bbc3d33d06ca084f2f9dac4ec920e1829`. The remaining K5 work is kept on
one branch, `feat/k5-completion`, in `D:\coding\PayLink_Project_K5`; no commit
from this branch has been pushed and no PR has been opened yet. All runs below
use the portable Temurin Java `21.0.13.1` JDK through process-local `JAVA_HOME`
and `PATH`; system Java and repository build settings are unchanged.

### Measured audit completeness

Added
[AuditCompletenessIntegrationTest](../../src/test/java/com/paylink/wallet/AuditCompletenessIntegrationTest.java)
and committed it as `07799d0`. It is a real PostgreSQL 16/Testcontainers
characterization test of existing behavior, with no production changes.

- Exercises two top-ups (card and agent cash), two holds, one capture with agent
  commission and one release: **7/7 money movements audited = 100.00%**.
- Exercises five named admin changes (`BILLER_CREATED`, `BILLER_UPDATED`,
  `FEE_RULE_CREATED`, `FEE_RULE_UPDATED`, `LIMIT_POLICY_UPDATED`): **5/5
  sampled admin changes audited = 100.00%**.
- Verifies balanced journals, idempotent replay leaves audit and journal rows
  unchanged, and audit action, subject, journal link, actor, reason,
  correlation and occurrence timestamp.
- Rolled-back negative controls delete or corrupt audit rows (missing, duplicate,
  wrong subject, wrong actor, missing reason) and confirm the report detects
  each break before restoring the complete evidence.
- An assertion also requires exactly 12 audit rows, so an unexpected or orphan
  audit record cannot hide behind the percentage.
- Writes the bounded report to the ignored file `target/k5-audit-completeness.txt`.
  This measurement covers the exercised wallet movements and named admin samples
  only; it does not cover full payment admission/HC4, other admin actions or load
  fixtures.

Focused Java 21 validation of this test plus the five existing
`WalletAuditRollbackIntegrationTest` cases passed **6 tests, 0 failures, 0 errors,
0 skipped** (`k5-completeness-focused-java21.log`). No artificial red/green
sequence was created for this characterization test.

### Funded load fixture: Java 21 tool and acceptance tests

The assistant-created Python spec `scripts/load/test_prepare_wallets.py` was
read, its two acceptance cases were ported to Java/JUnit, and the Python file
was deleted from disk before it was ever tracked. Its old Python red log is not
cited as Java TDD evidence.

- Red commit `a6ba212` added
  [PrepareWalletsAcceptanceTest](../../src/test/java/com/paylink/load/PrepareWalletsAcceptanceTest.java).
  It starts a local JDK `HttpServer` API double and launches the tool as a Java
  subprocess. Focused Java 21 run produced **2 tests, 2 failures, 0 errors, 0
  skipped**; both failed genuinely because
  `com.paylink.load.PrepareWallets` did not exist yet
  (`k5-load-java-red.log`).
- Green commit `3a3f342` added
  [PrepareWallets](../../src/main/java/com/paylink/load/PrepareWallets.java), a
  plain Java 21 CLI using the JDK `HttpClient` and the project's Jackson
  dependency. No new Maven dependency or `pom.xml` change was needed.
  - Reads `PAYLINK_LOAD_PASSWORD` from the environment and never prints or writes
    the password or access tokens to stdout, stderr or the manifest.
  - Calls only existing HTTP APIs in order: register, login, verify when not
    already verified, card top-up with a deterministic `Idempotency-Key`, and
    wallet read.
  - Uses deterministic synthetic `@example.test` emails, consecutive synthetic
    phones and reusable idempotency keys per `--run-id`, so the same run reuses
    the original top-up instead of crediting twice.
  - Requires `VERIFIED` and at least `2000.00` available per customer, and writes
    the manifest atomically only after every customer succeeds. Funding failures
    exit nonzero, mention "fund", and publish no ready manifest.
- Focused green run on Java 21 passed **2 tests, 0 failures, 0 errors, 0
  skipped** (`k5-load-java-green.log`). Spotless was already clean; no
  meaningful refactor was needed, so no empty refactor commit was invented.

### Full 1,500-customer fixture verification

Against a disposable PostgreSQL 16 container and the packaged Spring Boot
application on Java 21.0.13.1:

- Ran the tool with `--count 1500 --run-id k5-load-1500 --phone-start
  01071000000` and a random synthetic password in `PAYLINK_LOAD_PASSWORD`.
- Tool exited `0` in **359.7 seconds** and printed `Prepared 1500 verified funded
  customers`.
- Manifest contains **1,500 customers**, minimum available `2000.00`, and every
  customer is `VERIFIED` with `ready: true`.
- Direct database query confirmed **1,500 matching accounts**, **1,500
  top-ups**, **1,500 verified customers**, and minimum ledger balance
  **`2000.00`** (enough for four `352.50` payments).
- The manifest and app/database were disposable and are not committed; the
  disposable app process and container were stopped and removed after the check.
- Log: `k5-load-real-1500.log`; manifest:
  `k5-load-manifest-1500.json` in the OpenCode temp directory.

Run instructions for Azzam / load runs (Java 21, against a running PayLink
application with `target/app.jar` built by `.\mvnw.cmd clean verify -B` or
`./mvnw clean verify -B`):

```powershell
$env:PAYLINK_LOAD_PASSWORD = "<synthetic-password>"
java "-Dloader.main=com.paylink.load.PrepareWallets" -cp target/app.jar `
  org.springframework.boot.loader.launch.PropertiesLauncher `
  --base-url http://localhost:8080 --count 1500 --run-id k5-load-1500 `
  --phone-start 01071000000 --output k5-load-manifest-1500.json
```

```bash
PAYLINK_LOAD_PASSWORD='<synthetic-password>' java \
  -Dloader.main=com.paylink.load.PrepareWallets -cp target/app.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher \
  --base-url http://localhost:8080 --count 1500 --run-id k5-load-1500 \
  --phone-start 01071000000 --output k5-load-manifest-1500.json
```

The manifest contains each synthetic email/phone and its ready balance, never
the password or access tokens. The verified 1,500-customer manifest remains at
`C:\Users\PC\AppData\Local\Temp\opencode\k5-load-manifest-1500.json` (not
committed); the command above reproduces it deterministically with the same
`--run-id` and `--phone-start`.

### Full HC4 acceptance: two simultaneous payments from one wallet

Added
[Hc4ConcurrentPaymentAcceptanceTest](../../src/test/java/com/paylink/payment/Hc4ConcurrentPaymentAcceptanceTest.java)
on `feat/k5-completion` after syncing `02a25a6`. It is a real PostgreSQL
16/Testcontainers acceptance test through the secured HTTP API, using two
separate quotes and idempotency keys and a mocked `BillerPort` so the winner
stays pending until confirmation.

- Customer funded `500.00`; two `352.50` payments (`350.00` bill + `2.50` fee)
  are submitted simultaneously through `POST /api/v1/payments` with separate
  quotes and keys.
- A `CountDownLatch` holds the mocked biller `submit` call while both admissions
  are observed. While the biller fake is held, the loser has already returned
  `422 INSUFFICIENT_FUNDS` with a persisted `Rejected` payment and
  `Initiated -> Rejected` history, the winner is `SentToBiller` with a `HELD`
  `352.50` hold and one `STARTED` `SUBMIT` attempt, wallet ledger balances are
  **`147.50` available / `352.50` held**, and no capture journal exists yet.
- Releasing the biller lets the winner finish `202` (`FundsHeld`) with its
  `SUBMIT` attempt `COMPLETED`/`ACCEPTED`; the loser never reaches the biller.
- Confirming the winner through the production `PaymentResultPort`
  (`CONFIRMED` / `CALLBACK`) moves it to `Completed`, marks the hold `CAPTURED`,
  and posts exactly one balanced `HOLD` and one balanced `CAPTURE` journal with
  one `PAYMENT_CAPTURED` audit row. Replaying the same key and confirming with
  a new source key both return `DUPLICATE`; balances stay `147.50` available /
  `0.00` held, with no negative balance and no duplicate journal. The loser
  remains `Rejected` with zero journals.
- Focused Java 21 run after the biller-latch hardening passed **1 test, 0
  failures, 0 errors, 0 skipped** (`k5-hc4-latch-focused-java21.log`). No
  production code changed; this is an acceptance/characterization test of the
  merged payment flow, not a fabricated red/green cycle.

### Surefire 30-second shutdown timeout fix

The thread dump in `target/surefire-reports/2026-12-18T10-01-18_521-jvmRun1.dump`
from the prior full run showed `main` waiting in
`ApplicationShutdownHooks.runHooks` for `SpringApplicationShutdownHook`, which
was blocked in `HikariPool.shutdown` (`addConnectionExecutor.awaitTermination`).
The full suite creates many distinct Spring test contexts (PostgreSQL
Testcontainers + Hikari pool + scheduler + HTTP server each); the default test
context cache keeps up to 32 alive. On `System.exit(0)`, Spring closed all
cached contexts sequentially, each Hikari pool waiting roughly 0.5–4.5 seconds
against stopped containers, so shutdown exceeded Surefire's 30-second exit
grace period.

Fix: added `src/test/resources/spring.properties` with
`spring.test.context.cache.maxSize=4`. Older contexts are now evicted and closed
during the test run, leaving only four at JVM exit. No production code or
`pom.xml` change was needed. Full Java 21 validation after the fix: **348 tests,
0 failures, 0 errors, 0 skipped** across 59 Surefire XML reports; Spotless clean
(285 files); domain coverage **1746/1879 (92.92%)**; `target/app.jar` built;
`BUILD SUCCESS` in **7m01s**; **no “Surefire is going to kill self fork JVM”
line and no dump file generated** (`k5-surefire-fix-verify-java21.log`).

### Combined verification and K5 scope status

| Date | Tested tree | Command (Windows) | Result |
|---|---|---|---|
| 2026-12-17 | `3886622` plus `07799d0`, `a6ba212`, `3a3f342` | `.\mvnw.cmd clean verify -B` (Temurin Java 21.0.13.1) | **289 tests, 0 failures, 0 errors, 0 skipped** across 45 Surefire XML reports. Spotless passed, domain coverage passed (**1289/1380 domain lines, 93.41%**), and `target/app.jar` built. The known suite-wide Surefire 30-second shutdown timeout reproduced despite `BUILD SUCCESS` and exit code 0. Log: `k5-completion-clean-verify-java21.log`. |
| 2026-12-18 | `bb10590` merged with `origin/main` (`02a25a6`, PR #54) — uncommitted merge | `.\mvnw.cmd clean verify -B` (Temurin Java 21.0.13.1) | **347 tests, 0 failures, 0 errors, 0 skipped** across 58 Surefire XML reports. Spotless passed (284 Java files clean), domain coverage passed (**1746/1879 domain lines, 92.92%**), and `target/app.jar` built. The known suite-wide Surefire 30-second shutdown timeout reproduced despite `BUILD SUCCESS` and exit code 0. Log: `k5-sync-02a25a6-verify-java21.log`. |
| 2026-12-18 | `5637751` plus `Hc4ConcurrentPaymentAcceptanceTest` (uncommitted) | `.\mvnw.cmd clean verify -B` (Temurin Java 21.0.13.1) | **348 tests, 0 failures, 0 errors, 0 skipped** across 59 Surefire XML reports. Spotless passed (285 Java files clean), domain coverage passed (**1746/1879 domain lines, 92.92%**), and `target/app.jar` built. The known suite-wide Surefire 30-second shutdown timeout reproduced despite `BUILD SUCCESS` and exit code 0. Log: `k5-hc4-clean-verify-java21.log`. |
| 2026-12-18 | `524cc7b` plus HC4 biller-latch hardening and `spring.properties` (uncommitted) | `.\mvnw.cmd clean verify -B` (Temurin Java 21.0.13.1) | **348 tests, 0 failures, 0 errors, 0 skipped** across 59 Surefire XML reports. Spotless passed (285 Java files clean), domain coverage passed (**1746/1879 domain lines, 92.92%**), and `target/app.jar` built; **BUILD SUCCESS in 7m01s with no Surefire kill warning and no dump file**. Log: `k5-surefire-fix-verify-java21.log`. |

Linux equivalent for every Maven command above: `./mvnw clean verify -B` with
Java 21 and Docker.

### Sync with `origin/main` (`02a25a6`)

On 2026-12-18, `feat/k5-completion` (`bb10590`) was synchronized with
`origin/main` at `02a25a6` (merged PR #54 payment resolution; includes PR #33
payment admission, PR #53 dispatch, PR #50 ElectroCo v2, PR #49 demo UI and
PR #52 architecture docs). Only two files conflicted: `docs/phase-2/evidence.md`
and `docs/prompt-log.md`. Both were resolved by preserving every incoming main
entry and every K5 entry; no source, test, configuration or migration conflict
occurred. The resolved merge was committed as `5637751` and pushed to
`origin/feat/k5-completion`.

K5 scope is now complete on `feat/k5-completion`: measured audit completeness,
the funded load fixture, and full HC4 acceptance (with the biller fake held
while both admissions are observed) all have passing evidence. The earlier
PR #33 blocker cleared after syncing `02a25a6` (payment admission, dispatch and
result resolution are now on `main`). The known Surefire 30-second shutdown
timeout was diagnosed and fixed by capping the Spring test context cache, and
the full run now exits cleanly. K6 rollback evidence remains a separate task.
The HC4 hardening, `spring.properties`, and evidence edits await separate
commit and push approval; the PR has not yet been opened.
Remaining E4 work not in this slice: `PaymentLookupPort.listForSettlement`,
Support read endpoint, `PaymentOutcome.v1` after-commit publisher, and enabling
callbacks/reconciliation by default. The timeout-to-`Unknown` / status-query
retry worker is the next subsection.

## E4 - Payment timeout to Unknown and status-query retry worker (HC2)

On 2026-12-18, local branch `feat/payment-unknown-retry` from `bd894dc`
(the PR #54 head, merged into `main` as `02a25a6` after the red commit;
`git diff bd894dc..origin/main` was empty, so the merge tree is identical)
implemented the E4 timeout/retry slice. No PR exists for this branch yet.

Red commit `9aaf992` added `UnknownRetryTest` (5 real-PostgreSQL cases, a
mutable clock starting `2026-12-18T10:00:00Z`, a fake `BillerPort` and the
default 10s dispatch deadline): no timeout/query before the deadline and
`Unknown` with the hold kept at it, queries at +1/+5/+15 minutes from
`Unknown` then stop keeping the hold, final CONFIRMED capture plus
commission once, final REFUSED Failed-then-Refunded once with the reason
retained, and a callback after timeout preventing any status query. The
first run failed on a fixture typo (phone prefix `014` rejected at
registration); after changing it to `012`, the focused run was **5 tests:
5 failures, 0 errors, 0 skipped**, `expected: <1> but was: <0>` at the
timeout step (the stub was a no-op). Spotless passed.

The green step:

- `PaymentUnknownRetryService.runOnce()` first times out due
  `SentToBiller` payments, then runs due Unknown status queries;
- the timeout locks the payment, re-checks the deadline, sets `Unknown`,
  `query_retry_count = 0` and `next_query_at = now + 1m` (first offset),
  and writes a `PAYMENT_TIMEOUT` history row ("No final biller result
  within the dispatch deadline"); the wallet hold is untouched;
- each query is claimed under lock (`Unknown` status, due time, retries
  remaining): the count increments, `next_query_at` clears and a STARTED
  `STATUS_QUERY` attempt is recorded; `BillerPort.queryStatus` is then
  called outside that transaction with the original payment reference and
  the stored provider reference, and a thrown exception is recorded as a
  non-final `PROVIDER_ERROR` result;
- a non-final answer schedules the next query at
  `unknownAt + offset[retryNumber]` measured from when the payment became
  Unknown (+5m, then +15m by default); after the third non-final answer
  `next_query_at` is `NULL` and the payment stays `Unknown` with the hold
  kept for a later callback or settlement;
- a final CONFIRMED/REFUSED answer goes through the existing
  `PaymentResultPort.resolve` with source `STATUS_QUERY` and sourceKey
  `status-query:{paymentId}:{retryNumber}`, so the resolver records the
  RESOLUTION attempt and applies capture (+ optional commission) or
  Failed-release-Refunded exactly once;
- configuration: `paylink.payments.unknown-retry-offsets` (default
  `1m,5m,15m`, env `PAYLINK_PAYMENT_UNKNOWN_RETRY_OFFSETS`, validated
  positive and strictly ascending), `retry-worker-enabled` (default
  `true`) and `retry-poll-interval` (default `30s`); the scheduled
  `PaymentUnknownRetryJob` polls `runOnce()` and logs failures without
  dying. No new migration.

Two green-step mistakes were found by actually running the tests and are
recorded here rather than hidden. First, the initial focused run failed
to compile with 2 errors: `Duration.isGreaterThan(...)` does not exist in
Java (in `PaymentUnknownRetryService` and `PaymentProperties`); replacing
it with `offset.compareTo(previous) <= 0` keeps the intended
strictly-ascending check unchanged. Second, the next focused run was
17 run / 1 failure (`finalStatusQueryRefusesAndRefundsOnceWithReason`
line 313: `expected: <1> but was: <2>`): all 5 tests share one database
and reset the same start clock, and the worker by design scans every due
payment, so a leftover Unknown payment from an earlier test was counted
too. The same test passed 1/1 on its own. A test-only line in `setUp()`
(`UPDATE payments SET next_query_at = NULL`) now clears earlier tests'
retry times before each test; no production code or original assertion
changed for this fix.

Observed validation: Spotless BUILD SUCCESS; `UnknownRetryTest` **5/5**;
focused `UnknownRetryTest,PaymentResolutionTest,PaymentDispatchApiTest,
PaymentDispatchRecoveryTest` **17/17** (5 + 6 + 4 + 2); full
`.\mvnw.cmd verify -B` passed **349 tests, 0 failures, 0 errors,
0 skipped**, Spotless and coverage checks passed, `target/app.jar` built,
BUILD SUCCESS (5m15s, exit 0).

Not yet proven: HC2's literal end-to-end scenario (the ElectroCo mock
taking 12s) is not run by this slice; these tests use a fake `BillerPort`
and an adjustable clock, so HC2 is recorded as partial in the evidence
index. Remaining E4 work at that point: `PaymentLookupPort.listForSettlement`,
the Support read endpoint, the `PaymentOutcome.v1` after-commit publisher,
and enabling callbacks/reconciliation by default. The settlement lookup is
the next subsection.

## E4 - Settlement lookup and V11 reconciliation enabled (HC7)

On 2026-12-18, local branch `feat/settlement-lookup` from `f64ad9d`
(PR #55 merge) implemented the production settlement lookup and enabled
V11 reconciliation by default.

Red commit `d22db76` added `SettlementLookupTest` (4 real-PostgreSQL
cases over directly inserted payment rows for the seeded ELECTROCO/AQUACO
services): a payment finalized on the settlement date returns its id,
reference, biller reference, bill principal excluding fee, currency `EGP`
and mapped state; another biller/date is excluded; an `Unknown` payment
created on the date is included; the date rule is
`COALESCE(finalized_at, created_at)` on that UTC day (created Dec 13 /
finalized Dec 14 lists on Dec 14, created Dec 14 / finalized Dec 15 lists
on Dec 15); biller codes match case-insensitively and an unknown biller
returns empty; stored states map (`SentToBiller`, `Refunded`) and a null
biller reference is preserved. Focused run: **4 tests, 0 failures,
4 errors, 0 skipped** — every test errored with
`NoSuchBeanDefinitionException` for `PaymentLookupPort`, because no
production bean existed yet (unlike earlier slices there was no stub, so
the red failure is at wiring rather than assertions). Spotless passed.

The green step:

- new `JdbcPaymentLookup` (payment infrastructure) implements
  `PaymentLookupPort` read-only: it joins `payments` to
  `biller_services` to `billers`, matches the normalized (stripped,
  upper-case) biller code, and selects payments whose
  `COALESCE(finalized_at, created_at)` falls in the half-open UTC day
  `[settlementDate 00:00, next day 00:00)`, ordered by that timestamp then
  reference; `bill_amount` is the principal excluding fee, currency is
  the constant `EGP` (team decision 9 fixes settlement currency and the
  payments table has no currency column), and status text is mapped with
  `PaymentStateMachine.fromStored`;
- `PaymentConfiguration` registers it as the `PaymentLookupPort` bean
  (always present; read-only when reconciliation is off);
- `application.yml` puts `classpath:db/reconciliation` in the default
  Flyway locations (so V11 tables are created by default) and flips
  `paylink.reconciliation.persistence-enabled` to default `true` (env
  override unchanged); the stale "temporary activation" comments in
  `application.yml` and `ReconciliationConfiguration` are updated;
- `SettlementReportTest`'s fake lookup is marked `@Primary` (same pattern
  as the PR #54 fakes) so that test keeps using its fake;
- five migration tests that pinned the latest version at V10
  (`PaymentMigrationTest`, `FeeAdminApiTest`, `LimitPolicyMigrationTest`,
  `NotificationStoreIntegrationTest`,
  `LedgerPaymentForeignKeyMigrationTest`) now expect V11.

That last group was found by running, not guessed: focused
`SettlementLookupTest,SettlementReportTest` passed **20/20** (4 + 16),
but the first full `verify -B` failed with **353 run, 8 failures,
0 errors** — every failure was a migration test expecting the version
list to end at `"10"` while the actual list ended `…, "10", "11"]`,
because a fresh database now legitimately ends at V11. Updating those
pinned expectations (lists, ranges, latest-version assertions and
method names) is the required maintenance for enabling V11 by default,
the same change the earlier V10 activation needed; keeping V11 out of
the default scan while defaulting persistence on was rejected because
reconciliation would then fail at runtime on missing tables. After the
test-only fix the affected classes passed **46/46**.

Observed validation: Spotless BUILD SUCCESS; focused lookup + report
**20/20**; full `.\mvnw.cmd verify -B` passed **353 tests, 0 failures,
0 errors, 0 skipped**, coverage checks passed, `target/app.jar` built,
BUILD SUCCESS (4m07s, exit 0).

Not yet proven: HC7's end-to-end proof — a real settlement file compared
against real payment rows flagging the discrepancy for support — is
still pending (`SettlementReportTest` drives reconciliation through its
`@Primary` fake lookup), so HC7 remains Partial in the evidence index.
The production pieces are now in place for that run: a live
`PaymentLookupPort`, V11 tables in the default Flyway scan and
reconciliation persistence on by default. Remaining E4 work: the
Support read endpoint, the `PaymentOutcome.v1` after-commit publisher,
and enabling callbacks/reconciliation by default.

## Demo payment flow - web UI and CLI (2026-12-18)

On branch `feat/demo-payment` from `origin/main` at `8220f38`, the customer
Pay bill page was wired to the real bill inquiry, payment admission and status
endpoints, and the guarded demo CLI payment path was updated and exercised
against the disposable Compose/mock stack.

### TDD and web UI

- Red commit `5cb4b13` extended
  [DemoUiTest](../../src/test/java/com/paylink/DemoUiTest.java) to require the
  real pay-bill controls, API wiring, `sessionStorage`-only session handling
  and safe text rendering, and to reject the placeholder and inline handlers.
  Java 21 focused run: **1 test, 1 failure, 0 errors, 0 skipped** -
  `Pay-bill page is missing id="pay-bill-form"`.
- Green commit `8843688` replaced the `pay-bill.html` placeholder with biller
  and service selectors, dynamic required fields, quote/pay/status panels and
  no inline scripts or event handlers. `js/app.js` now loads
  `/api/v1/billers` and `/api/v1/billers/{code}/services`, posts
  `/api/v1/bill-inquiries`, pays through `/api/v1/payments` with an
  `Idempotency-Key`, polls `/api/v1/payments/{reference}`, and renders real
  PascalCase states and failure/refund reasons with `textContent`. Tokens stay
  in `sessionStorage` only; the script does not use `localStorage` or
  `innerHTML`. Small styles were added to `css/app.css`.
- Validation: `node --check src/main/resources/static/js/app.js` passed; Java
  21 `.\mvnw.cmd "-Dtest=DemoUiTest" test -B` passed **1/1** with 0 failures,
  0 errors and 0 skipped. Live HTTP smoke returned `200` HTML for
  `/pay-bill.html` and `200` JavaScript for `/js/app.js`.

### Demo CLI

- Commit `a802701` updated `scripts/demo.sh`: expected terminal states now use
  the real API casing (`Completed` and `Refunded`), the disabled-mode message
  reflects the default guard, and the synthetic email/phone suffix includes the
  process ID so back-to-back runs do not collide. `README.md` demo instructions
  now document the guarded run and the enabled `success`/`refund` commands.
  `bash -n scripts/demo.sh` passed.
- Disposable Compose project `paylink-demo-payment-smoke` (all six services
  healthy; an initial combined `up` hit a RabbitMQ cookie EACCES, and restarting
  the `rabbitmq` service brought it up healthy):
  - Default guard run: register/login/top-up/wallet passed, printed the
    `BLOCKED` message and exited `3`.
  - `PAYLINK_DEMO_PAYMENT_ENABLED=true ./scripts/demo.sh success`: inquiry
    quoted `350.00 + 2.50 = 352.50`, payment was admitted, then the script
    observed real statuses `SentToBiller` -> `Unknown` and exited `1` after
    not reaching `Completed` within its 30-second poll window.
  - `PAYLINK_DEMO_PAYMENT_ENABLED=true ./scripts/demo.sh refund`: inquiry and
    admission passed, then real statuses `SentToBiller` -> `Unknown`; it exited
    `1` after not reaching `Refunded` within the poll window.
- Known blocker outside this lane: `PaymentDispatchService` records immediate
  `CONFIRMED`/`REFUSED` biller results on `biller_attempts` but does not call
  `PaymentResultPort.resolve`; callbacks and reconciliation are disabled by
  default. Final live `Completed`/`Refunded` verification is therefore pending
  the HC/events dispatch-resolution fix. No payment production code or
  migrations were changed by this task.
- Cleanup: `docker compose -p paylink-demo-payment-smoke down -v --remove-orphans`
  removed the stack, network and volume; disposable test images and
  Testcontainers containers/anonymous volume from this session were removed.
  Existing unrelated old containers/volumes were left untouched.
and enabling live callbacks by default.

## Z3 - Notification broker consumer prep (Stage B, gated)

On 2026-12-18 the `feat/notification-broker-consumer` branch, based on
`8220f38`, builds the notification side of Stage B event delivery while the
producer does not exist yet. This is prep, not activation: every new bean is
gated behind `paylink.notifications.broker-enabled` (default `false`), the
Stage A in-app listener remains the only active intake, and the
reconciliation queue/consumer stays with Alaa's module.

- `NotificationBrokerConfiguration` declares the durable topic exchange
  `paylink.events`, durable queue `paylink.notifications` bound with
  `payment.outcome.v1` and dead-lettering (default exchange) to
  `paylink.notifications.dlq`, plus the DLQ itself.
- `PaymentOutcomeBrokerListener` parses the versioned contract envelope
  (`eventId/type/schemaVersion/occurredAt/correlationId/payload`) into the
  existing `PaymentOutcomeEvent` and calls the same `PaymentOutcomeNotifier`
  handler as Stage A; the store's `(event_key, recipient, channel)` identity
  deduplicates replays. Malformed JSON, unsupported type/version, or missing
  required payload fields reject straight to the DLQ
  (`AmqpRejectAndDontRequeueException`); handler failures go through the
  configured container retry (3 attempts, 1s→10s backoff,
  `default-requeue-rejected=false`) and then to the DLQ.
- `application.yml`: `paylink.notifications.broker-enabled` (default false,
  flip only after ElSayed's V12 outbox publisher lands, together with
  retiring the in-app listener), listener retry settings, and
  `management.health.rabbit.enabled=false` by default — with the RabbitMQ
  starter on the classpath the actuator Rabbit indicator otherwise reports
  `DOWN` whenever no broker is reachable, which broke the default-startup
  health test and would misreport app health before Stage B is enabled.
- **Dependency correction:** PR #44 added `spring-boot-starter-amqp`, which in
  Spring Boot 4 is the generic **AMQP 1.0** starter (no RabbitMQ classes at
  all — verified against the downloaded jars, zero `RabbitListener`/
  `RabbitTemplate` hits). It was inert because nothing referenced it. This
  branch replaces it with `spring-boot-starter-rabbitmq` (spring-rabbit +
  `amqp-client`), the Boot 4 RabbitMQ starter.

Red/green evidence (test-first):

| Date | Command | Result |
|---|---|---|
| 2026-12-18 | `.\mvnw.cmd "-Dtest=PaymentOutcomeBrokerListenerTest" test -B` (tests only) | Compilation failure as expected: `PaymentOutcomeBrokerListener` did not exist yet. |
| 2026-12-18 | same + `NotificationBrokerIntegrationTest` after implementing | 8 run, 0 failures — 6 unit (COMPLETED→SMS+push rows, FAILED reason in rendered content, malformed/wrong-version/missing-recipient rejected to DLQ, replay deduped) and 2 container (real RabbitMQ + PostgreSQL: published contract event creates the receipt row, replay stays 1 row, malformed message received from the DLQ). |
| 2026-12-18 | `.\mvnw.cmd verify -B` | First run: 361 run, **1 failure** — `healthEndpointIsAvailable` saw `DOWN` from the new Rabbit health indicator (fixed by the `management.health.rabbit.enabled=false` default above). Re-run: **361 passed, 0 failures/errors/skipped**, JaCoCo domain-coverage check met, BUILD SUCCESS. |

`testcontainers-rabbitmq` added as a test dependency for the container test.
Still blocked for activation: ElSayed's V12 outbox publisher and the
`PaymentOutcome.v1` after-commit publisher (her remaining E4 work, per the
section above), at which point this consumer flips on and the Stage A
listener retires; the reconciliation-side queue/binding is Alaa's follow-up
in her module.

## K6 - data ownership and rollback evidence

On 2026-12-18, branch `docs/k6-ownership` (from `origin/main` at
`8220f38e180626c8986496afd22f82c0fbb47f66`) added
[ADR 0004 - data ownership](../adr/0004-data-ownership.md). The ADR compares
one owner per table through public ports with shared writes/direct table
access, chooses one owner per table, documents the money transaction boundary,
the customer -> wallet and payment -> wallet/hold lock orders, physical
foreign keys versus repository ownership, tested failure behavior, trade-offs
and the two current boundary exceptions (`JdbcPaymentStore` writing
`biller_attempts`; `JdbcSettlementStore` joining `billers` for report reads).

### Migration evidence

Java 21 (Temurin `21.0.13.1+2`, extracted to the temp OpenCode directory) was
used for the targeted migration checks:

```powershell
$env:JAVA_HOME='C:\Users\PC\AppData\Local\Temp\opencode\paylink-jdk21\jdk-21.0.13.1+2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd "-Dtest=LedgerPaymentForeignKeyMigrationTest,PaymentMigrationTest,FeeAdminApiTest,NotificationStoreIntegrationTest" test -B
```

Observed result: **42 tests passed, 0 failures, 0 errors, 0 skipped**, `BUILD
SUCCESS` in 1m42s (`k6-migration-tests-java21.log`):

| Class | Tests |
|---|---:|
| `LedgerPaymentForeignKeyMigrationTest` | 16 passed |
| `PaymentMigrationTest` | 6 passed |
| `FeeAdminApiTest` | 12 passed |
| `NotificationStoreIntegrationTest` | 8 passed |

- Fresh database: Flyway applied V1 through V10 in version order; the log shows
  `Migrating schema "public" to version "1 - init"` through `"10 -
  notifications"`; the test asserts the exact history order `1,2,3,4,5,6,7,8,9,10`
  and calls `flyway.validate()`.
- Saved V1 upgrade: separate schema `k4_v8_upgrade_from_1` applied V1 only
  (`migrationsExecuted == 1`), then upgraded through V2-V10 in order
  (`Successfully applied 9 migrations ... now at version v10`), `validate()`
  succeeded, and a repeat migrate applied zero changes (`Schema ... is up to
  date. No migration necessary.`). Separate `z1_upgrade` and `z2_upgrade`
  V1-to-V10 tests also validated and repeated with zero migrations. The V7
  upgrade schema `k4_v8_upgrade_from_7` applied V8-V10, validated, preserved
  existing valid links and repeated with zero changes.
- Neither V1 nor any applied migration was changed: `git diff --exit-code
  origin/main -- src/main/resources/db/migration` exited 0 (empty diff) and no
  new migration was added by this branch.

### Local rollback rehearsal

**No hosted deployment occurred.** There is no registered
`self-hosted`/`paylink-local` runner, no hosted deployment manifest and no
`paylink-local` stack or volume on this host. The rehearsal below is a local
disposable run only, using isolated Compose project
`paylink-k6-rehearsal` (not the production-like `paylink-local` project).
The commands and results were real; no hosted deploy is claimed.

- Previous commit/image tag: `f64ad9d59382e462c7ce24dc8be2b536472a9a50`
  (`f64ad9d`, main before PR #56).
- Candidate commit/image tag: `8220f38e180626c8986496afd22f82c0fbb47f66`
  (`8220f38`, current main app code; this docs branch changes only docs).
- Configuration: temporary `.env` copied from the repository `.env.example`
  (SHA-256 `a4510ccbdc0c663c5b7d22b4f7db4e349b17dfffcfa7d727e6dcf6fe21f60074`;
  no new secrets committed), plus temporary `.release.env` selecting the image
  tag. The base + `docker-compose.deploy.yml` override were used.
- Images built locally by the deploy override (`docker compose ... build app
  electroco aquaco topupnet`), not loaded from a hosted artifact:

| Image | Previous `f64ad9d` image ID | Candidate `8220f38` image ID |
|---|---|---|
| `paylink-app` | `sha256:870eb267bc5ef9747826476ca40b2028190777cf5ce9fd6b5b068bdacca21c24` | `sha256:8e2d3495a7f82dd4d4cdb04b962895eb02eb1b81955f2ca952d32ec967613a5b` |
| `paylink-electroco` | `sha256:0d7b1e795de92ee024a5c704515ffbde9e38be86f328d024430c1b4a69cff949` | `sha256:fb5895aa6e445d39cf5c4a5fbbd3ed256fb15b6ddad07729e1aaa7521dc62f6a` |
| `paylink-aquaco` | `sha256:0610736f4968dfe2d1b2327c569640ba472f64a5af7b3ee5e70f7bf9990cd8e7` | `sha256:3b17be05bb7882ee92dbd3b69afd957419fc28369a3accc634ef46860fcfb8c9` |
| `paylink-topupnet` | `sha256:92f8dcba042db9515ffc0849f56885c3468ace2c2571e73ec45fcbd7d1789b40` | `sha256:435f906acc04113b13b67e05d0df256dcee2f6565bb826e0c4f111a7870e6d47` |

Pinned infrastructure images: `postgres:16-alpine`
`sha256:a0aa83bb6b608d6d3471e79745b6be0fd25f09d1ae6a2ad87bb4b0074816ffbf`;
`rabbitmq:4-management-alpine`
`sha256:edcee80e7b2a6c010fcd8b243e3b70b92fa1f2785abcaac73d54cee3f2028d3b`.

Local Docker Desktop detail: the first `up` attempt failed because
`rabbitmq:4-management-alpine` exited with
`Error when reading /var/lib/rabbitmq/.erlang.cookie: eacces`. A temporary
override outside the repository added `tmpfs: /var/lib/rabbitmq` for the
rehearsal only; after that all six services became healthy. This is a local
Windows Docker Desktop workaround; no repository Compose file was changed.

Steps and observed results:

1. Started the previous `f64ad9d` stack on project `paylink-k6-rehearsal`
   with volume `paylink-k6-rehearsal_pgdata`; all six services reported
   healthy. Probes: `/actuator/health` returned `UP`; `/v3/api-docs` returned
   OpenAPI `3.1.0`.
2. Seeded one synthetic customer through the HTTP API: register
   (`k6.rehearsal@example.test`, account
   `0d09d960-eea2-44e6-a35a-704a1fb9dec6`, wallet
   `2ca742a3-272c-4e01-a984-fe3830a17535`), login, card top-up `500.00`
   (`demo-approved`, top-up `7ad0545f-ec74-4515-a41f-b8cc165079a3`).
   `GET /api/v1/wallet` returned `500.00` available / `0.00` held and
   `GET /api/v1/wallet/transactions` returned one `TOPUP` of `500.00`.
3. Captured the before snapshot: Flyway versions/checksums 1-10, account and
   wallet rows, ledger-derived balances, journal
   `4bbb6690-8c8a-4169-942c-9d4222d03077` (`TOPUP`, key
   `TOPUP:7ad0545f-ec74-4515-a41f-b8cc165079a3`), entries
   `5c629802-a869-446a-bc6b-2ef18ac4223d` and
   `d0d33883-3b32-4064-8017-b05c09c0caed`, audit
   `bc41596b-c1d0-4ffa-836d-3ac2b3646077` (`TOPUP_COMPLETED`), idempotency
   claim `4cc3efa9-a4cc-4a35-a560-46352c82d611`; counts
   `journals=1, entries=2, topups=1, audits=1, idempotency=1, holds=0`.
4. Deployed the candidate `8220f38` images with `up -d --no-build --wait`
   retaining the same PostgreSQL volume. All six services became healthy;
   `/actuator/health` returned `UP`, `/v3/api-docs` returned OpenAPI `3.1.0`;
   the same synthetic login/wallet/transactions returned the same `500.00`
   available, `0.00` held and the same top-up reference/time. Candidate DB
   values for wallet/ledger/top-up/audit/idempotency were identical to the
   before snapshot; Flyway remained at V10 with the same checksums.
5. Rolled back by setting `PAYLINK_IMAGE_TAG=f64ad9d` and running
   `up -d --no-build --wait` on the same project/volume (no volume removal).
   All six services became healthy on the previous image tags; health `UP`,
   OpenAPI `3.1.0`, wallet `500.00` / `0.00`, and the same transaction
   reference/time. The full after-rollback DB snapshot was byte-identical to
   the before snapshot (SHA-256
   `060B78EE8450D8E3166A1654579F45922752BDACBCB32E7916C598493EE02616`,
   diff count 0). Volume mount confirmed
   `paylink-k6-rehearsal_pgdata -> /var/lib/postgresql/data`.
6. Schema compatibility: candidate added no Flyway migration, so both commits
   use V1-V10 and the previous `f64ad9d` application started healthy and
   validated the same schema after rollback. No schema rollback was needed.
   For a future breaking migration, Flyway is forward-only and rollback would
   require an explicit, approved `pg_dump` backup before deploy and a rehearsed
   restore; never improvise a restore during an incident.
7. Cleanup: `docker compose ... down --remove-orphans` (without `-v`) removed
   containers and the project network; the disposable volume
   `paylink-k6-rehearsal_pgdata` was then removed explicitly with
   `docker volume rm`; local rehearsal image tags were removed. No
   `paylink-k6-rehearsal` container or volume remains. Logs/snapshots remain in
   the OpenCode temp directory, not in the repository.

### Pair-work notes

**Wallet validation walkthrough prepared for ElSayed** (prepared notes; this
AI session did not claim a live human pairing session):

1. Start a disposable app/database, register a synthetic customer, login and
   card top-up `500.00`; `GET /api/v1/wallet` must show `500.00` available /
   `0.00` held.
2. Create two quotes and submit two `352.50` payments concurrently through
   `POST /api/v1/payments` with separate idempotency keys. Exactly one must
   hold; the other must return `422 INSUFFICIENT_FUNDS` and persist `Rejected`.
   While pending, wallet must show `147.50` available / `352.50` held.
3. Confirm the winner through `PaymentResultPort`; the hold becomes
   `CAPTURED`, one balanced `CAPTURE` journal exists, the wallet stays
   `147.50` / `0.00`, replay returns `DUPLICATE`, and no negative balance or
   duplicate journal exists. A refused payment instead releases the hold
   through `HOLD_RELEASED` and returns the `352.50` to available.
4. Lock choice: admission locks the customer before the funding wallet and
   reads the ledger-derived balance only after the wallet lock; resolution
   locks the payment before the funding wallet and hold. This serializes
   competing admissions and keeps lock order consistent across admission,
   resolution and top-up.
5. One real AI correction from the evidence: in the K4 top-up tests, the
   first run showed disabled and blocked agent-cash targets both wrongly
   returning `201`; the store's target status/block check was added and the
   test then passed. A separate test-helper correction stopped pre-rounding
   `352.501` before the wallet call so the three-decimal rejection is actually
   tested.

**Exact links for Alaa:**

- ADR: [ADR 0004 - data ownership](../adr/0004-data-ownership.md)
- HC4: [hard case 4](../context/hard-cases.md),
  [HC4 row in evidence-index](evidence-index.md#hard-cases-brief-section-27),
  [Hc4ConcurrentPaymentAcceptanceTest](../../src/test/java/com/paylink/payment/Hc4ConcurrentPaymentAcceptanceTest.java),
  [full HC4 acceptance](evidence.md#k5---combined-completion-measured-audit-completeness-and-funded-load-fixture)
- Coverage: [Z4 build/coverage/API checks](evidence.md#z4---build-coverage-and-api-checks-hosted-build-gate),
  [quality analysis](../design/quality-analysis.md),
  [JaCoCo gate in pom.xml](../../pom.xml),
  [CI coverage step](../../.github/workflows/ci.yml), and the K5 combined
  result **1746/1879 domain lines (92.92%)**
- Audit: [K5 measured audit completeness](evidence.md#k5---combined-completion-measured-audit-completeness-and-funded-load-fixture),
  [K5 audit-insert failure rollback](evidence.md#k5---audit-insert-failure-rollback-initial-regression-proof),
  [K5 top-up/release audit-insert failure](evidence.md#k5---top-up-and-release-audit-insert-failure-regression-proof),
  [AuditCompletenessIntegrationTest](../../src/test/java/com/paylink/wallet/AuditCompletenessIntegrationTest.java),
  [WalletAuditRollbackIntegrationTest](../../src/test/java/com/paylink/wallet/WalletAuditRollbackIntegrationTest.java),
  [audit/idempotency ports in contracts](contracts.md#public-ports)

### K6 blockers and status

- **Hosted deploy/rollback remains blocked:** no `self-hosted`/`paylink-local`
  runner, host `.env` or previous hosted manifest exists; this evidence is a
  local disposable rehearsal only.
- **Local Windows Docker Desktop RabbitMQ workaround:** recorded above; a
  normal local Compose run on this host may need the same tmpfs/volume fix.
- **Human pairing session:** the walkthrough and links are prepared; actual
  human practice with ElSayed/Alaa remains to be signed off separately.
- No payment/demo/notification code, CI workflow, shared Compose/YAML hotspot,
  README or Flyway migration was edited.

## E4 - Support payment view (history, journals, notifications)

On 2026-12-18, local branch `feat/support-payment-view` from `27d6649`
(PR #58 merge), synced with `6c303eb` (PR #60 merge) as merge commit
`1c7cc2f`, implemented `GET /api/v1/support/payments/{reference}`
(SUPPORT only): one JSON view joining the stored payment, its status
history, its wallet ledger journals and its notification delivery rows.

Red commit `f0648f6` added `SupportPaymentApiTest` (5 real-PostgreSQL
cases, mock `BillerPort` returning ACCEPTED): SUPPORT views a
`Completed` payment built through the real flow (register, top-up
`500.00`, inquiry `350.00` + `2.50` fee, admit, dispatch, resolve
CONFIRMED) with one directly inserted SENT SMS notification row;
SUPPORT views a `Refunded` payment (resolve REFUSED,
`AMOUNT_EXCEEDS_BILL`) with an UNDELIVERED SMS row; the owning CUSTOMER
gets 403; an unknown reference gets 404 `NOT_FOUND` for SUPPORT; an
unauthenticated request gets 401. Focused run: **5 tests, 5 failures,
0 errors, 0 skipped** — the Completed and Refunded cases expected `200`
but got `404` because no endpoint existed yet, and the 401/403/404-code
cases failed on Spring's default 404 body. Spotless passed.

The green step (`95a12b4`):

- `PaymentStore.findSupportPayment` returns a new `SupportPayment`
  snapshot (stored status name, biller code/reference, scale-2 bill,
  fee and total, failure code/reason, created/finalized times) with
  ordered `HistoryEntry` rows; `JdbcPaymentStore` implements it with a
  `payments` to `biller_services` to `billers` join plus a
  `payment_status_history` query ordered by sequence;
- new `SupportPaymentService` joins that snapshot with
  `WalletPort.ledgerByPayment(paymentId)` (HOLD/CAPTURE/RELEASE journals
  in posting order) and `NotificationReadPort.byPayment(reference)` in a
  read-only transaction, reusing `PaymentNotFoundException`;
- new `SupportPaymentController` checks the SUPPORT role before any
  query (401 `UNAUTHENTICATED`, 403 `FORBIDDEN`, following
  `ReconciliationReportController`), returns amounts as scale-2 strings
  with currency `EGP`, omits null biller reference/failure/finalized
  fields, and maps unknown references to 404 `NOT_FOUND`;
- `PaymentConfiguration` registers the `SupportPaymentService` bean.
  No wallet, notification or migration files changed: both reads go
  through the existing public ports.

Observed validation: Spotless BUILD SUCCESS; `SupportPaymentApiTest`
**5/5**; `SupportPaymentApiTest,PaymentStatusApiTest,SettlementReportTest`
**27/27**; full `.\mvnw.cmd verify -B` **362 tests, 0 failures,
0 errors, 0 skipped**, BUILD SUCCESS on the green tree, and re-run
green (**362/362**, BUILD SUCCESS) on the tree synced with `6c303eb`
(PR #60 touched no Java: README, evidence, prompt-log and `demo.sh`
only). After merging `1920037` (PR #61, which adds
`TopUpCallbackEndToEndTest`), the merged tree was re-run green:
**363 tests, 0 failures, 0 errors, 0 skipped**, BUILD SUCCESS.

Not yet proven: this view only reads notification rows that already
exist, so it proves no new hard case by itself. HC3 (refusal-to-SMS)
and HC5 (completion-to-SMS) remain Partial in the evidence index until
the production `PaymentOutcome.v1` after-commit publisher lands.
Remaining E4 work: that publisher. Live TopUpNet callbacks were enabled by
the A3 slice below.

## A3 - TopUpNet callback activation and HC6 end-to-end proof

**Baseline:** `6c303eb` on `feat/a3-callback-activation` (fast-forward synced
with `origin/main`, including PR #58 settlement lookup/V11 and PR #60 demo
payment flows before commits).

**Approved edits**

- `src/test/java/com/paylink/integration/TopUpCallbackEndToEndTest.java`:
  real Spring Boot/PostgreSQL/Testcontainers test using the default
  configuration, a TopUpNet HTTP stub, the production callback controller and
  the real `PaymentResolutionService`.
- `src/main/resources/application.yml`: enable callbacks by default
  (`paylink.integration.callbacks.enabled=true`) and give the local-demo token
  a matching default (`local-topupnet-callback-token`; override with
  `PAYLINK_TOPUPNET_CALLBACK_TOKEN`).
- `docker-compose.yml`: pass the same token env var to the app and TopUpNet
  mock (`PAYLINK_TOPUPNET_CALLBACK_TOKEN`).
- `.env.example`: document the local-demo shared token.

**Red/green TDD cycle**

- Red commit `6b3d6f2`: before enabling callbacks, the new end-to-end test
  failed with `Status expected:<401> but was:<404>` because the callback route
  was disabled by default.
- Green commit `0d59b97`: after enabling the callback configuration and
  sharing the local-demo token in Compose, the test passes.

**Observed behavior (HC6)**

1. A synthetic customer tops up `500.00`, gets a TopUpNet quote, and submits a
   payment. The real TopUpNet adapter posts `amountEgp: "50.00"` to the stub's
   `/v1/topups`; the payment becomes `SentToBiller` with a hold.
2. A callback with a wrong `X-Mock-Callback-Token` returns `401` and stores no
   callback event.
3. A valid `SUCCESS` callback with the default token returns `200`
   `PROCESSED`/`CONFIRMED`: the payment becomes `Completed`, the hold becomes
   `CAPTURED`, exactly one capture journal and one `RESOLUTION` attempt exist,
   and the wallet reflects one debit.
4. Replaying the same callback returns `200` `DUPLICATE` with `duplicate_count`
   1, the same `first_received_at`, and no second capture, resolution attempt,
   journal, or balance change.
5. `TopUpCallbackTest` (12/12) covers validation, dedupe, conflict and
   concurrent/duplicate behavior; `TopUpNetContractTest` (6/6) covers the
   mock's double-callback contract.

**Validation actually run on the synced working tree**

| Command | Result |
|---|---|
| `.\mvnw.cmd "-Dtest=TopUpCallbackEndToEndTest,TopUpCallbackTest,SettlementLookupTest" test -B` | 17/17 passed (1 + 12 + 4) |
| `.\mvnw.cmd -f mock-billers\topupnet\pom.xml test -B` | 6/6 passed |
| `docker compose config --quiet` | exit 0 |
| `.\mvnw.cmd verify -B` | **358 tests, 0 failures, 0 errors, 0 skipped**; Spotless and coverage passed; `target/app.jar` built; BUILD SUCCESS |

No push or PR was created in this slice. HC6 is marked **Proven**; the rest of
Phase 2's pending HC/notification gaps remain as recorded in
`evidence-index.md`.

## Z5 - ElectroCo v2 payment probe implemented (local validation; hosted run still blocked)

On 2026-12-18, on `feat/deploy-v2-probe` from `1920037` (PR #61), the deploy
job's gated-off ElectroCo v2 probe step is replaced with a real, always-on
payment probe. Both preconditions in the old step's comment are now satisfied
on `main`: the signed ElectroCo v2 adapter/mock merged in PR #50, and the
payments dispatch/resolution/Unknown-retry flow merged in PR #53–#55 (live
callbacks followed in PR #61). The stale `PAYLINK_DEPLOY_PROBE_V2_PAYMENT`
gate is removed; `docs/deployment/local-runbook.md` blocker #2 is deleted
with the remaining blockers renumbered.

The probe runs in the `deploy` job after the health/OpenAPI probe and before
*Record deployed manifest*, so a failed probe leaves no success manifest. It
is inline `python3` (standard library only, same style as the existing
coverage/OpenAPI steps; app port discovered with the same
`docker compose ... config --format json` extraction as the health probe). It
registers a fresh synthetic customer (timestamp email, 11-digit `010` phone),
logs in (token captured, never printed), tops up `500.00` EGP with
`demo-approved`, asserts wallet `500.00`/`0.00`, inquires ELECTROCO
`meter_number=1000000001` and asserts quote `350.00`/`2.50`/`352.50`, pays by
`quoteId`, then polls `GET /api/v1/payments/{reference}` every 2s for up to
150s — generously, because a live payment can sit in `Unknown` until the
first +1m status retry — failing immediately on `Failed`/`Refunded`/
`Rejected`, and finally asserts wallet `147.50`/`0.00`. Only
`.github/workflows/ci.yml` and the runbook change; no Java, configuration, or
migration changes, so no Maven run is claimed (the same CI/docs-only
precedent as the Z4 timeout section).

**Validation actually run on the working tree**

| Step | Result |
|---|---|
| Throwaway `python:3-alpine` + PyYAML parse of `ci.yml` | Jobs are exactly `build` + `deploy`; `needs`, main-push condition, runner labels and concurrency intact; probe step found exactly once; embedded probe Python compiles (109 lines); no `PAYLINK_DEPLOY_PROBE_V2_PAYMENT` gate remains |
| `docker compose --project-name paylink-probe-test --env-file .env.example -f docker-compose.yml -f docker-compose.deploy.yml up -d --build --wait` | All six services healthy on the deploy override images (`paylink-*:local`, Postgres, RabbitMQ); the persistent host project `paylink-local` was not touched |
| The identical probe code extracted from `ci.yml` (not a copy) run against that stack | Quote asserted `bill=350.00 fee=2.50 total=352.50`; payment `PL-FBFF560B267A4EB19CF40D5C8A662628` observed `SentToBiller -> Unknown -> Completed`; final wallet assertion `147.50`/`0.00` passed; probe printed its success line with no token/`Bearer` material in the captured output |
| `docker compose --project-name paylink-probe-test ... down --volumes --remove-orphans` | Disposable smoke project removed |

At the time of that branch validation, hosted evidence was still blocked by
runner registration, host `.env` preparation and the rollback rehearsal. Those
items were completed on 2026-12-18; the real deployment and rollback evidence
follow.

## Z5 - First real deployment and rollback drill (2026-12-18)

On 2026-12-18 the local deployment path ran for real on a self-hosted runner,
and the rollback procedure was exercised on the `paylink-local` Compose
project. Every result below was observed; no tokens or host secrets are
recorded.

### Host and runner

- Host: Ubuntu 26.04 under WSL2 on the Windows laptop running Docker Desktop
  4.102.0 with WSL integration enabled for Ubuntu.
- Runner: GitHub Actions runner `2.339.1` at `/home/loq/actions-runner`,
  registered as `paylink-local-wsl` with labels `self-hosted` and
  `paylink-local`; systemd service
  `actions.runner.NOT-Kimo-PayLink_Project.paylink-local-wsl.service` installed,
  enabled and active under user `loq`.
- Persistent host env: `/home/loq/paylink-local-deployment/.env` (outside the
  runner workspace, mode `600`) with freshly generated local-only PostgreSQL
  and RabbitMQ passwords and a valid 32-byte Base64
  `PAYLINK_LOGIN_JWT_SIGNING_KEY`; values were not printed or committed.
- The runner picked up the pending main deploy job. One older queued main run
  at `4c8b73c` (run `50186466788`) was cancelled before it could deploy a
  stale build; the current main job then ran.

### Deployment (run 50313104454)

| Item | Result |
|---|---|
| Run | [50313104454](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50313104454), push to `main`, SHA `61dc73bb010204f6260dbb43cbb2bfed3dd577aa` |
| Jobs | `build` success; `Deploy to local host` success (14:44:23Z-14:50:44Z) on `paylink-local-wsl` |
| Deploy steps | Checkout, download deploy images, record previous release and load candidate images, deploy with no build, health/OpenAPI probe, ElectroCo v2 payment probe and record deployed manifest all succeeded |
| Stack | Six healthy containers: app, PostgreSQL, RabbitMQ, ElectroCo, AquaCo, TopUpNet |
| Health/OpenAPI | `/actuator/health` `UP`; `/v3/api-docs` OpenAPI `3.1.0` |
| Probe | Quote `350.00` bill + `2.50` fee = `352.50`; payment `PL-1A2E07D5E9144409AB0B195885767308` reached `Completed`; wallet `147.50` available / `0.00` held |
| Manifest | `/home/loq/paylink-local-deployment/manifest.txt` (`sha: 61dc73bb...`, `run-id: 50313104454`) |
| Image IDs | `paylink-app` `a33b6e92f46c`, `paylink-electroco` `7e0dbf10b8b6`, `paylink-aquaco` `46578075020f`, `paylink-topupnet` `87a632cc18ef`, all tagged `61dc73b...`; previous manifest `(none recorded)` because this was the first deployment |

### Rollback drill (same `paylink-local` project and volume)

- Previous main release prepared for rollback:
  `9c3abd63837490e059f0311a31946f30bdf53511` (artifact ID `17233605377`,
  `deploy-images-9c3abd...tar`), downloaded to
  `/home/loq/paylink-local-deployment/rollback/` and loaded with `docker load`.
  Its schema level is identical (V11; no migrations changed between
  `9c3abd6` and `61dc73b`).
- Before rollback: wallet `147.50`/`0.00`, payment
  `PL-1A2E07D5E9144409AB0B195885767308` `Completed`
  (`350.00`/`2.50`/`352.50`), data counts
  (accounts/wallets/ledger_transactions/ledger_entries/wallet_holds/payments/
  payment_status_history/biller_attempts/audit_events):
  `1/1/3/7/1/1/5/3/3`.
- Rollback (15:00:45Z-15:01:47Z) switched `.release.env` to `9c3abd...` and
  ran Compose `up -d --no-build --wait` on the same project: only app and the
  three mocks were recreated; PostgreSQL and RabbitMQ stayed running and
  volumes were never removed. All six services were healthy on `9c3abd...`
  images; health `UP`, OpenAPI `3.1.0`, wallet `147.50`/`0.00`, payment still
  `Completed`, data counts still `1/1/3/7/1/1/5/3/3`.
- Roll forward (15:02:16Z-15:02:48Z) restored `.release.env` to `61dc73b...`
  and ran the same Compose command: all six services healthy on `61dc73b...`
  images; health `UP`, OpenAPI `3.1.0`, wallet and payment unchanged, data
  counts still `1/1/3/7/1/1/5/3/3`. The manifest remains the `61dc73b`
  deployment above.
- Post-drill verification (2026-12-18): the live `paylink-local` stack was
  checked again and still has all six containers healthy on the `61dc73b`
  images, health `UP`, OpenAPI `3.1.0`, payment
  `PL-1A2E07D5E9144409AB0B195885767308` `Completed` (`350.00`/`2.50`/`352.50`),
  data counts `1/1/3/7/1/1/5/3/3`, and Flyway schema history at V11.
- Completed by Mariam Azzam; the rollback artifact remains on the host at
  `/home/loq/paylink-local-deployment/rollback/`.

## Z6 - Workload measurement at the plan rate (100/s x 60s, local disposable stack)

On 2026-12-18, on `feat/demo-workload` from `b52732d` (PR #63), the Z6
workload measurement was actually run — no target numbers are quoted as
results. The new `scripts/workload.py` driver (Python standard library only)
logs in each prepared customer once (tokens in memory only, never printed),
then schedules one ElectroCo payment every 10ms (fresh inquiry + pay by
`quoteId`, distinct `z6-workload-<runId>-<index>` idempotency keys,
round-robin across customers), records per-second admitted counts, errors,
and inquiry+pay latency, and finally polls every admitted reference to a
terminal state. Customers were prepared with Karim's merged
`PrepareWallets` tool using the documented K5 command shape
(`-Dloader.main=com.paylink.load.PrepareWallets`, `--count 1500`, `--run-id
k5-load-1500`, `--phone-start 01071000000`; password supplied only via the
`PAYLINK_LOAD_PASSWORD` environment variable). At 4 payments per customer
the planned 6,000 payments total 1,410.00 EGP per customer — inside the
2,000.00 funded balance, the VERIFIED 30,000.00 EGP daily limit, and the
velocity cap. A 4-customer/4-payment smoke run first validated the driver
end to end (4 admitted, 0 errors, all `Completed` after an 80.4s outcome
phase through the `Unknown` -> +1m retry path).

**Full run actually measured** (disposable Compose project
`paylink-load-test`, `.env.example`, app code at `b52732d`; started
2026-12-18T11:38:25Z; driver `--rate 100 --duration 60 --concurrency 100
--outcome-timeout 900`; manifest and results JSON kept as local run
artifacts, not committed):

| Metric | Measured result |
|---|---|
| Planned / admitted / admission errors | 6,000 / **6,000** / **0** (no errors by stage/status) |
| Run elapsed | 60.7s for the admission phase |
| Accepted per-second buckets (60 x 1s by admission completion) | average **100.0/s**, min 23, max 135; **19 of 60 buckets below 95** (ramp-up: first buckets 23, 50, 58, 50, 69, 64, 70, ...) |
| Inquiry+pay latency | min 95.3ms, p50 939.2ms, **p95 1,677.6ms**, max 3,260.8ms (at concurrency 100 on this local Docker Desktop stack) |
| Eventual outcomes | **Completed 6,000 / 6,000**, 0 pending, after a 213.2s outcome-polling phase (10s rounds); resolution rides the dispatched -> `Unknown` (10s) -> +1m status-retry path observed in the demo flows |

Reading of the result, honestly: the disposable local stack sustained the
planned admission volume at an average of 100 accepted payments/s over the
60s window with zero admission errors, and every payment eventually
completed. It did **not** sustain >=95 accepted/s in every individual
second (the driver's strict `targetMet` flag is therefore `false`):
completion-time buckets jitter with the ~1-3s admission latency at
concurrency 100, especially during ramp-up. This is a local-machine
measurement, not a hosted capacity claim. The disposable stack was torn
down with `down --volumes --remove-orphans` after the run.

Still blocked for Z6 completion: the 8-minute video recording (its SMS
segment needs the `PaymentOutcome.v1` publisher and its deployment segment
needs a real hosted Z5 run), and a receipt assertion on the refund demo
path (also publisher-dependent).

## E1/E2 gaps — real biller inquiry, agent inquiry, EGP currency, audited velocity blocks and concurrent daily-limit proof

On 2026-12-18, local branch `feat/e1-e2-gaps` started from `origin/main`
`1920037` (PR #61 callback activation). Red commit `966b523`
(`test: cover inquiry currency, agent inquiry, real biller wiring, velocity audit and daily-limit race (OpenCode)`)
added or extended tests for the five remaining E1/E2 gaps. Focused
`.\mvnw.cmd "-Dtest=BillInquiryApiTest,BillerInquiryIntegrationTest,AccountAccessPortIntegrationTest,FraudAdmissionServiceIntegrationTest,DailyLimitConcurrencyAcceptanceTest" test -B`
ran **28 tests: 9 failures, 2 errors, 0 skipped**:

- `BillInquiryApiTest` (8 run, 4 failures + 2 errors): missing `currency`
  (`JsonNode No value for property 'currency'`); agent inquiry still `403`
  without `customerId` support; missing agent `customerId` still `403` instead
  of `400`; customer sending another account's `customerId` still `200`.
- `BillerInquiryIntegrationTest` (3 run, 3 failures): default inquiry still
  used the `350.00` fixture and never called the mocked `BillerPort`; a
  biller failure returned `200` instead of `503`.
- `FraudAdmissionServiceIntegrationTest` (7 run, 1 failure) and
  `AccountAccessPortIntegrationTest` (9 run, 1 failure): velocity-block
  `ACCOUNT_VELOCITY_BLOCKED` audit count was `0` instead of `1`.
- `DailyLimitConcurrencyAcceptanceTest` (1 run, 1 passed immediately):
  proof-only test — the existing customer lock already serialized the two
  same-day payments correctly, so no production change was needed for it.

Green commit `1d8d63e`
(`feat: wire real biller inquiry, agent inquiry currency, and velocity block audit (OpenCode)`):

- `BillInquiryResponse` adds `currency`; `BillInquiryService` returns the
  constant `EGP` (consistent with the database EGP-only constraint and
  decision 9).
- `BillInquiryRequest` adds optional `customerId`. `BillInquiryController`
  accepts `CUSTOMER` (own account only; another `customerId` gets
  `403 FORBIDDEN`) and `AGENT` (requires `customerId`, else
  `400 VALIDATION_ERROR`); other roles stay `403`. `BillInquiryService`
  checks the target through `AccountAccessPort` as an active, unrestricted
  `CUSTOMER` else `404 NOT_FOUND` or `403 ACCOUNT_BLOCKED`, and stores
  `customer_account_id = target` plus `initiated_by_account_id = actor`.
- New `BillerPortInquiryAdapter` delegates to integration `BillerPort.inquire`;
  only `CONFIRMED` with an amount becomes a `QuotedBill` (biller reference
  optional, as with TopUpNet). Anything else returns empty, mapped to
  `503 BILLER_UNAVAILABLE` without persisting. `PaymentConfiguration` registers
  this adapter by default; `FixtureBillerInquiryAdapter` is opt-in through
  `paylink.billers.inquiry.fixture-enabled=true` and the `application.yml`
  default is now `false`.
- `AccountAccessService` now injects `AuditPort` and appends one
  `ACCOUNT_VELOCITY_BLOCKED` audit row (`subject_type = ACCOUNT`, customer ID,
  actor/reason/correlation from `AuditContext`, metadata `source = VELOCITY`,
  `reasonCode = VELOCITY_LIMIT`, `blockedUntil`) only when the block result is
  `APPLIED`. Manual-block preservation, disabled accounts and invalid targets
  append no velocity audit row.
- Existing fixture-dependent payment tests, plus B3's `SupportPaymentApiTest`
  after the merge, explicitly opt into the fixture property.

Two honest validation corrections happened during green/merge work:
`BillerInquiryIntegrationTest`'s "failure saves nothing" check first counted
all inquiries for the shared test customer and saw one row left by another test
in the same class; it now compares before/after counts. `SupportPaymentApiTest`
on `origin/main` relied on the fixture default and was given the same explicit
fixture opt-in during merge `fb7c2ec`.

| Validation | Result |
|---|---|
| Focused red run (5 classes) | 28 run: 9 failures, 2 errors, 0 skipped; daily-limit proof passed 1/1 |
| Focused green run (6 classes: adds `BillInquiryUnavailableApiTest`) | 29 passed, 0 failures/errors/skips |
| Pre-merge full `.\mvnw.cmd verify -B` on green tree | **367 tests, 0 failures, 0 errors, 0 skipped**; Spotless and coverage met; `target/app.jar` built; BUILD SUCCESS |
| Focused merge set (`SupportPaymentApiTest,TopUpCallbackEndToEndTest,NotificationBrokerIntegrationTest,PaymentOutcomeBrokerListenerTest`) | 14 passed, 0 failures/errors/skips |
| Full `.\mvnw.cmd verify -B` after merging `origin/main` `56263e0` (merge `fb7c2ec`) | **380 tests, 0 failures, 0 errors, 0 skipped**; Spotless and coverage met; `target/app.jar` built; BUILD SUCCESS |

What is proven: bill inquiry responses include `EGP`; customers and agents can
inquire with the target customer and initiator stored correctly; agents cannot
inquire without a valid active customer; default inquiry goes through the real
normalized `BillerPort` and fails closed with `503` when no quote is produced;
applied velocity blocks leave an audit row in the same transaction (and
non-applied cases leave none); two simultaneous same-wallet admissions with
bills `3000.00` and `2500.00` against a `5000.00` BASIC daily limit produce one
`202 FundsHeld` and one persisted `422 DAILY_LIMIT_EXCEEDED Rejected`, one hold,
and a non-negative available balance. This slice does not add the agent-assisted
payment endpoint (C/E3), payment outcome publisher (B4), remaining B5 end-to-end
proofs or E5 outbox/relay/consumer work.

## A6 - Final evidence pack, Must-story trace, outage run and release docs

**Snapshot:** 2026-12-18. Branch `docs/a6-evidence-release` is fast-forwarded
to `origin/main` at `bff7178`, the merge of PR #64 (`feat/e1-e2-gaps`, red
`966b523`, green `1d8d63e`, synced with `56263e0` as `fb7c2ec`, docs
`ac85ca4`), after PR #62 (`feat/notification-broker-consumer`), PR #59
(`feat/demo-payment`), PR #63 (`feat/support-payment-view`), PR #61
(A3 TopUpNet callback activation), PR #60 (`feat/demo-payment-flip`) and
PR #58 (`feat/settlement-lookup`). This A6 slice updates documentation only:
the Adapter pattern note, this evidence section, `evidence-index.md`, the
release demo guide, the final PDF report and the prompt log. No production
Java, migration, Compose or workflow file is changed by A6.

### Validation actually run on `bff7178`

| Command / run | Result |
|---|---|
| Local `.\mvnw.cmd verify -B` on `bff7178` (Java 21, Docker) | **380 tests, 0 failures, 0 errors, 0 skipped** across 67 Surefire XML reports; Spotless kept 301 files clean; JaCoCo unique LINE counters: domain **1,875 / 2,021 = 92.78%**, overall **5,175 / 5,938 = 87.15%**; all coverage checks met; `target/app.jar` built (71,304,779 bytes, SHA-256 prefix `6bc7a6a86113e54d`); **BUILD SUCCESS** in 5m20s. Note: the repository's CI shell step sums nested package counters and prints a higher raw domain total (7,512 / 8,106 = 92.67%); both calculations pass the strictly-greater-than-70% gate. |
| PR #64 local validation (recorded in PR #64 evidence) | Red `966b523` focused 28 run: 9 failures, 2 errors (daily-limit proof 1/1 passed immediately); green focused 29/29; full **367/367** pre-merge and **380/380** on merged tree `fb7c2ec`; Spotless and coverage met; JAR built. Cross-checked by the fresh `bff7178` run above. |
| Hosted PR #64 CI on head `ac85ca4` (tree `1b95e816b57c92a57b9416c6e4f00fd34e4a4716`, identical to merge `bff7178`'s tree) | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) (`pull_request`) and [50289584841](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289584841) (`push`): **PASS** (build, Spotless, tests, coverage gate, Compose config/build/up, health and OpenAPI checks); deploy skipped. |
| Main push run [50290713169](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50290713169) on `bff7178` | **Pending/queued at snapshot preparation**; do not cite as passed until observed complete. Previous main run [50286783668](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50286783668) on `56263e0` completed as **cancelled**. Earlier main runs were cancelled/superseded. |
| Prior tree `56263e0` history | PR #62 head `6ca69dd` passed hosted runs [50285808873](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50285808873) and [50285801050](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50285801050); local fresh verify passed 371/371. Retained as historical evidence, not the current snapshot. |

### E1/E2 gap closure merged in PR #64

- **Bill inquiry:** `POST /api/v1/bill-inquiries` returns `currency=EGP`;
  customer inquiry is own-account only (`403` for another `customerId`);
  agent inquiry requires a valid `customerId` (`400` missing; `404`/`403` for
  unknown or blocked targets) and stores target customer plus agent initiator.
- **Default real biller path:** `BillerPortInquiryAdapter` delegates to the
  normalized integration `BillerPort` by default; only a `CONFIRMED` quote
  with amount yields a quote, otherwise `503 BILLER_UNAVAILABLE` with nothing
  persisted. The fixed fixture is explicit test opt-in
  (`paylink.billers.inquiry.fixture-enabled=true`).
- **Velocity audit and daily-limit race:** `AccountAccessService` appends one
  `ACCOUNT_VELOCITY_BLOCKED` audit row in the same transaction only when a
  velocity block is `APPLIED`; manual blocks, disabled accounts and invalid
  targets append no velocity audit row. `DailyLimitConcurrencyAcceptanceTest`
  proves two simultaneous same-wallet payments (`3000.00` + `2500.00` against
  a `5000.00` BASIC limit) serialize to one `202 FundsHeld` and one persisted
  `422 DAILY_LIMIT_EXCEEDED Rejected`, one hold and non-negative balance.
- **Tooling notes:** PR #64 added or extended 14 test files and adjusted
  fixture opt-in on existing payment tests. The test-isolation count for
  "failure saves nothing" was corrected to compare before/after counts, and
  `SupportPaymentApiTest` from main needed the fixture opt-in during merge.

### Must-story trace (20 Must stories in `docs/requirements.md`)

Counts are from the fresh `bff7178` run (67 XML reports, 380 tests, 0
failures/errors/skipped). Every row shares the same whole-tree validation; the
hosted CI URL is not repeated per row. **Partial** means the core acceptance
path is automated but a named end-to-end or edge-case gap remains; those gaps
are listed after the table.

| Story | API / behaviour | Automated evidence (fresh `bff7178` run) | Result on `bff7178` | Hosted CI (tree-equal `ac85ca4`) |
|---|---|---|---|---|
| US #1 Customer Authentication | `POST /api/v1/auth/login`; JWT and live role/status enforcement on protected routes | `AccountApiTest` 15, `AccountBlockApiTest` 7, `VerificationApiTest` 6 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #2 User Sign up | `POST /api/v1/auth/register`; customer + BASIC + wallet provisioning; duplicate/privileged-role rejection | `AccountApiTest` 15 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #4 View Wallet Balance & History | `GET /api/v1/wallet`, `GET /api/v1/wallet/transactions`; ledger-derived available/held and newest-first history | `WalletTopUpApiTest` 11, `WalletLedgerLookupPortIntegrationTest` 4, `DemoUiTest` 1 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #5 Top Up via Card or Agent | `POST /api/v1/wallet/topups/card`, `POST /api/v1/agent/customers/{customerId}/topups/cash`; simulated card success/decline and agent cash | `WalletTopUpApiTest` 11, `IdempotencyPortIntegrationTest` 2 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #6 Ledger Immutability & Computed Balances | Append-only journals; `WalletPort` reserve/capture/release/ledgerByPayment; balances derived from entries | `WalletReservePortIntegrationTest` 8, `WalletCapturePortIntegrationTest` 7, `WalletReleasePortIntegrationTest` 7, `WalletCommissionPortIntegrationTest` 10, `WalletLedgerLookupPortIntegrationTest` 4, `AuditCompletenessIntegrationTest` 1, `WalletAuditRollbackIntegrationTest` 5 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #7 Biller & Service Management | Admin `POST/PATCH /api/v1/admin/billers`, services and required fields; disable removes from active resolution; audited | `CatalogApiTest` 16, `CatalogAuditIntegrationTest` 2, `AdminAuditApiTest` 4 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #8 Browse Billers & Required Fields | `GET /api/v1/billers`, `GET /api/v1/billers/{billerCode}/services` with min/max and required inputs | `CatalogApiTest` 16 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #9 Bill Inquiry | `POST /api/v1/bill-inquiries`: EGP quote with bill/fee/total, expiry, invalid/unauthorized rejection, agent targeting, real biller inquiry default, 503 unavailable | `BillInquiryApiTest` 8, `BillInquiryUnavailableApiTest` 1, `BillerInquiryIntegrationTest` 3 | **Pass** (PR #64 wired real `BillerPort` inquiry by default; fixture is explicit test opt-in) | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #10 Wallet Bill Payment | Admission `POST /api/v1/payments`, dispatch, status `GET /api/v1/payments/{ref}`, resolution capture/refund | `PaymentAdmissionApiTest` 11, `PaymentDispatchApiTest` 4, `PaymentDispatchRecoveryTest` 2, `PaymentResolutionTest` 6, `Hc4ConcurrentPaymentAcceptanceTest` 1, `DemoUiTest` 1 | **Pass** (live outage run exercised Completed and Refunded paths) | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #11 Idempotent Payment Requests | `POST /api/v1/payments` with `Idempotency-Key`: claim/replay/conflict with same result | `PaymentReplayTest` 1, `PaymentAdmissionApiTest` 11, `IdempotencyPortIntegrationTest` 2 | **Partial (HC1)** - concurrent and saved-response replay proven; explicit replay after completion not covered | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #12 Payment Life Cycle Management | State machine allowed/illegal transitions and status history | `PaymentStateMachineTest` 4, `PaymentStatusApiTest` 6, `PaymentResolutionTest` 6, `UnknownRetryTest` 5 | **Pass** (final states resolved via callback or retry worker; see US #14 limitation) | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #13 Hold and Release Funds | Hold before biller contact; capture on confirm; release on refusal with zero negative balance | `WalletReservePortIntegrationTest` 8, `WalletReleasePortIntegrationTest` 7, `PaymentResolutionTest` 6 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #14 Unknown Payment Handling | 10s deadline -> Unknown with hold kept; +1/+5/+15m status queries; stop after 3 non-final | `UnknownRetryTest` 5, `PaymentDispatchApiTest` 4, `PaymentDispatchRecoveryTest` 2 | **Partial (HC2)** - worker proven with fake biller/adjustable clock and outage run showed Unknown; literal ElectroCo 12s mock end-to-end case not run | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #15 Async TopUpNet Callback | `POST /api/v1/callbacks/topupnet`: token check, first success completes/captures, second returns DUPLICATE | `TopUpCallbackTest` 12, `TopUpCallbackEndToEndTest` 1, mock `TopUpNetContractTest` 6/6 | **Partial (HC6 Proven)** - callback/dedupe, failure/late paths and no double capture pass; customer notification leg is missing because production `PaymentOutcome.v1` publisher is absent | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #16 Multi-Biller Support | Normalized adapter/registry for ElectroCo v2, AquaCo SOAP/XML, TopUpNet async REST; real biller inquiry path | `BillerContractTest` 6, `ElectroCoV2ContractTest` 4, `TopUpCallbackEndToEndTest` 1, `BillerInquiryIntegrationTest` 3; mock contracts ElectroCo v1 3 / v2 6, TopUpNet 6; outage run all three mocks | **Partial (HC8)** - adapters and live inquiry pass; full new-biller onboarding acceptance test missing | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #17 Fee Calculation and Promotion | `FeeQuotePort` fixed, percentage with minimum, tiered and promo/admin rules with exact decimals | `FeeQuoteTest` 11, `FeeAdminApiTest` 12, `FeeRuleAuditIntegrationTest` 1 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #19 Payment Limits | Single-payment min/max, daily limit, velocity limit and restricted-account chain; audited admin updates; concurrent daily-limit serialization | `FraudRuleChainTest` 12, `FraudAdmissionServiceIntegrationTest` 7, `LimitAdminApiTest` 9, `LimitPolicyLookupIntegrationTest` 3, `LimitPolicyMigrationTest` 4, `PaymentAdmissionApiTest` 11, `DailyLimitConcurrencyAcceptanceTest` 1 | **Pass** (PR #64 closes velocity audit gap and adds concurrent daily-limit proof) | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #21 Search Payments by Reference | `GET /api/v1/support/payments/{reference}` (SUPPORT only): state history, ledger journals, notification rows, 401/403/404 | `SupportPaymentApiTest` 5 | **Pass** | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #23 Completion/Failure Notifications | SMS/push templates, retry, UNDELIVERED, dedupe and after-commit/broker listener | `PaymentOutcomeNotifierTest` 5, `NotificationDeliveryTest` 9, `NotificationSchedulerTest` 2, `NotificationStoreIntegrationTest` 8, `PaymentOutcomeTemplatesTest` 8, `MockNotificationTransportTest` 5, `PaymentOutcomeListenerTest` 1, `PaymentOutcomeBrokerListenerTest` 6, `NotificationBrokerIntegrationTest` 2 | **Partial (HC3/HC5)** - delivery/broker prep passes, but production `PaymentOutcome.v1` publisher/V12 outbox is missing, so completion/failure does not yet emit automatic SMS/push end-to-end; broker consumer gated `false` | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |
| US #26 Audit Log for Money Movements/Admin | Audit appended with money/admin audit rows, velocity-block audit row and admin search `GET /api/v1/admin/audit-events`; rollback leaves no audit | `WalletAuditRollbackIntegrationTest` 5, `AuditCompletenessIntegrationTest` 1, `AuditIntegrationTest` 1, `AuditPortIntegrationTest` 2, `AdminAuditApiTest` 4, `CatalogAuditIntegrationTest` 2, `FeeRuleAuditIntegrationTest` 1, `AccountAccessPortIntegrationTest` 9, `FraudAdmissionServiceIntegrationTest` 7 | **Pass** (PR #64 appends `ACCOUNT_VELOCITY_BLOCKED` only on applied velocity block; manual/disabled/invalid cases append none) | [50289792487](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50289792487) |

Must-story totals: **15 Pass, 5 Partial, 0 fail** on the automated coverage above.
The 5 Partial rows are US #11 (HC1 after-completion replay), US #14 (HC2
literal 12s end-to-end), US #15 (HC6 callback/dedupe Proven, customer
notification leg missing), US #16 (HC8 full onboarding test) and US #23
(HC3/HC5 publisher/SMS end-to-end). These gaps are not hidden or marked
Proven.

### Outage and multi-biller run on the original project

On 2026-12-18, against `main` at `1920037` (before this documentation-only A6
slice and before PR #62/SDK additions and PR #64), an isolated Compose project
`paylink-a6-outage` was started from the original repository with all six
services (`db`, `app`, `electroco`, `aquaco`, `topupnet`, `rabbitmq`) healthy.
Image IDs observed: app `3c92b0b8c48c`, ElectroCo `349f60679777`, TopUpNet
`f2b8c7bbb97a`, AquaCo `8252006895e8`, RabbitMQ `edcee80e7b2a`, PostgreSQL
`f2f98726820d`.

1. **ElectroCo stopped:** `docker stop` on the ElectroCo container exited
   `143`, and `http://localhost:8081` became unreachable. ElectroCo remained
   stopped for the next two flows.
2. **AquaCo refusal while ElectroCo was down:** reference
   `PL-0855065CC1F141BB9B9EFCFCC53B3D84`, quote `350.00 + 2.50 = 352.50`,
   statuses observed `SentToBiller -> Unknown -> Refunded`, final wallet
   `available=500.00 held=0.00` (hold released).
3. **TopUpNet callback while ElectroCo was down:** reference
   `PL-E796EC52A7F14A94A6AB2E11E66AE42F`, quote `50.00 + 1.00 = 51.00`,
   statuses `SentToBiller -> Completed`, final wallet
   `available=449.00 held=0.00`. This also re-observed the HC6 callback path
   outside ElectroCo.
4. **ElectroCo restarted:** health recovered within 3 seconds. Reference
   `PL-C1D751B0BB9049EBB6FE43C2A2249DE0`, quote `350.00 + 2.50 = 352.50`,
   statuses `SentToBiller -> Unknown -> Completed`, final wallet
   `available=147.50 held=0.00`.

Cleanup: `docker compose -p paylink-a6-outage down -v --remove-orphans`
removed the isolated project/network/volume; the temporary `.env` was removed
and the stack is not left running. No shared or unrelated containers were
removed. This run demonstrates graceful degradation/recovery with real HTTP
mock billers and PostgreSQL; it is not a load or latency benchmark.

### A6 interpretation and remaining release actions

- **Patterns:** `docs/patterns/adapter.md` completes the fifth pattern note
  with problem, before code, real prompt/answer, critique, final code and the
  full pattern-to-folder map. Existing notes for State, Strategy, Chain of
  Responsibility and Observer are linked from `evidence-index.md`; the chain
  note now records the applied velocity-block audit fix from PR #64.
- **Five-pattern coverage:** Adapter delegates to normalized `BillerPort` on
  the default inquiry path (PR #64); State uses `PaymentStateMachine` and
  replay-safe resolver; Strategy uses `FeeStrategy`; Chain of Responsibility
  uses `FraudRuleChain`; Observer uses after-commit listeners plus the gated
  RabbitMQ consumer. Known limits remain those in the quality analysis and
  hard-case gaps.
- **ElectroCo v2:** the exact changed-file report and diff scope are in A5
  above; `docs/release/final-report.pdf` repeats the file list and SHA range
  `e9c6c50..057043e` (8 files: `ElectroCoAdapter.java`, `application.yml`,
  `mock-billers/electroco/` controller/properties/tests,
  `mock-billers/README.md`, `BillerContractTest.java`,
  `ElectroCoV2ContractTest.java`; no Payment, Catalog, Fees or Wallet file).
- **Outage/rollback:** local rollback rehearsal (K6) and the outage run above
  are recorded. At the time of this A6 pack, hosted deployment had not
  executed because no self-hosted `paylink-local` runner existed; that gap was
  closed on 2026-12-18 by the real deployment run 50313104454 and rollback
  drill on `paylink-local` recorded in the Z5 section above (completed by
  Mariam Azzam). The final report PDF still predates that run and needs
  refresh by its owner.
- **Documentation/evidence drift found during A6:** `README.md` still has
  duplicated merge paragraphs, `scripts/demo.sh` at `bff7178` still fails
  `bash -n` (exit 2; `BLOCKED` heredoc at line 125 and later nested heredoc),
  and `docs/design/quality-analysis.md` retains some older branch-scoped
  wording (e.g. treats `feat/e1-e2-gaps` as unmerged and says live callbacks
  are off although PR #61 enabled them). Those files were outside the approved
  A6 six-file edit list and were left untouched; this evidence pack and the
  final PDF use the merged facts above. The CI shell domain-coverage step also
  sums nested package counters and prints a higher raw total than JaCoCo's
  unique package-level lines; both ratios pass the >70% gate and neither is
  changed here.
- **Tag and course submission:** after this docs PR is approved, merged and
  CI is green on the merge commit, create tag `final` on that commit, wait for
  the tag CI run, upload `docs/release/final-report.pdf` to the course page
  and record the tag SHA/CI URL/receipt. Those actions require separate user
  approval and are not claimed as done in this evidence snapshot.
## K2 follow-up hardening (Karim lane)

On 2026-12-18, on `feat/hc-payment-events` after syncing `origin/main` through PR #64 (`bff7178`), velocity-block audit and real biller inquiry are taken from PR #64 and were not duplicated. The remaining unique Karim follow-ups kept on this branch are:

- **K2 shared-port hardening:** `ClaimResult.Status.IN_PROGRESS` is returned for an existing committed `CLAIMED` row with the same request hash instead of treating it as `NEW`. `TopUpService` and `PaymentAdmissionService` return `409 IDEMPOTENCY_IN_PROGRESS` without posting money; finish followed by retry still replays the saved response.
- **Admin audit test hardening:** `AdminAuditApiTest` covers default limit 50, malformed `from`/`to`/UUID filters, `from >= to`, and equal-`occurred_at` tie-breaking by descending id.
- **Tests:** `IdempotencyPortIntegrationTest` committed-`CLAIMED` regression and `AdminAuditApiTest` hardening; our HC/events acceptance tests remain on the branch with explicit fixture opt-ins where PR #64 changed the inquiry default.
- **Validation actually run:** focused Karim set passed **47/47, 0 failures/errors/skips**, `BUILD SUCCESS` before PR #64 sync. After syncing PR #64 (`bff7178`) and removing duplicate velocity/inquiry changes, the focused set (Karim unique tests plus HC1/HC2/HC3/HC5/HC6/HC7/HC8 and SupportPaymentApiTest) passed **51/51, 0 failures/errors/skips**, `BUILD SUCCESS`; full `.\mvnw.cmd verify -B` passed **393 tests, 0 failures, 0 errors, 0 skipped**, Spotless and domain coverage met, `target/app.jar` built, `BUILD SUCCESS`.

Not done in this slice: the K2 later migration (drop redundant `idempotency_records_lookup_idx`; add `audit_events (occurred_at DESC, id DESC)` and `actor_account_id` indexes) remains pending migration-number coordination because V12 is reserved for the Stage B outbox. K6 hosted deploy/rollback and human pairing remain external blockers recorded in the K6 section.

### K2 index migration (Karim lane, `feat/k2-audit-indexes`)

On 2026-12-18, branch `feat/k2-audit-indexes` (from `origin/main` `e7302b7`, later synced through PR #73 V12 outbox and PR #74/#75 docs) adds the deferred K2 cleanup as `V13__k2_audit_indexes.sql`: it drops the redundant `idempotency_records_lookup_idx` index (the unique constraint on `(initiator_account_id, operation, idempotency_key)` remains) and adds `audit_events_occurred_at_id_idx` on `(occurred_at DESC, id DESC)` and `audit_events_actor_account_id_idx` on `(actor_account_id)`. V12 is now merged on `main` via PR #73 (`b77ea93`), so the branch applies V12 then V13 in order on fresh and upgraded schemas.

- **Red `b7e7235`:** new `AuditIndexMigrationTest` failed 2/2 before the migration existed (fresh schema still at V11; V11 upgrade produced no V13 migration).
- **Green `402154d`:** added V13 and updated the existing migration expectations (`LedgerPaymentForeignKeyMigrationTest`, `PaymentMigrationTest`, `LimitPolicyMigrationTest`, `FeeAdminApiTest`, `NotificationStoreIntegrationTest`) to include V13. Full `.\mvnw.cmd verify -B` on the branch passed **395 tests, 0 failures, 0 errors, 0 skipped**, with Spotless and coverage met and `target/app.jar` built (BUILD SUCCESS in 9m22s).
- **Sync `ccb00ea` with `origin/main` `b77ea93` (PR #73 V12):** resolved the five migration expectations to include `12` before `13`, updated `AuditIndexMigrationTest`'s V11 upgrade expectation to exactly `12` then `13`, and preserved both K2 and incoming evidence sections.
- **Validation on synced branch `5766b52` (Java 21.0.13.1, local Compose stopped):** full `.\mvnw.cmd verify -B` passed **414 tests, 0 failures, 0 errors, 0 skipped**, Spotless clean (327 files), domain coverage gate met, `target/app.jar` built, **BUILD SUCCESS in 10m52s**. An earlier run while the local Compose stack was listening on mock ports failed only `BillInquiryUnavailableApiTest` (expected `503` when no biller adapter is reachable, got `200` from the local ElectroCo mock on `localhost:8081`); the focused test passed 1/1 after stopping the stack.
- **Branch status:** validated locally, not pushed yet; push/PR require separate approval.

## E3 - Agent-assisted payment admission (PDF E3 p.5 / E2 p.4 step 03)

**Snapshot:** 2026-12-18. Branch `feat/agent-assisted-payment` (worktree
`PayLink-agent-payment`), started from `origin/main` `faf698a` and synced with
`origin/main` `e7302b7` (PR #69 evidence-index refresh after PR #68, #67, #66,
#65, #64). Merged to `origin/main` via PR #71 as `61dc73b` (tree equal to PR
head `f2c8d5d`).

### TDD commits and exact files

- **Red `ba054ad`** (`test: cover agent-assisted payment admission, commission snapshot and validation (OpenCode)`):
  added `src/test/java/com/paylink/payment/AgentPaymentApiTest.java` with five
  real-JWT/PostgreSQL cases:
  `agentPaysCustomerQuoteWithCommissionSnapshotAndAgentHistory`,
  `agentPaymentConfirmationCreditsSnapshottedCommissionOnceAndAgentCanReadStatus`,
  `agentPaymentReplayConflictAndAuthorizationRules`,
  `agentPaymentRejectsExpiredRepricedQuoteAndInsufficientFunds` and
  `agentAssistedAttemptCountsTowardCustomerVelocityLimit`. Focused
  `.\mvnw.cmd "-Dtest=AgentPaymentApiTest" test -B` ran **5 tests: 4 failures,
  1 error, 0 skipped** — all on the missing agent endpoint (`404`).
- **Green `8593d5a`** (`feat: add agent-assisted payment admission with commission snapshot and velocity accounting (OpenCode)`):
  - `src/main/java/com/paylink/payment/api/PaymentController.java` — added
    `POST /api/v1/agent/customers/{customerId}/payments`; agent role check
    (`401 UNAUTHENTICATED` for no/invalid principal, `403 FORBIDDEN` for
    non-`AGENT`), required `quoteId` (`400 VALIDATION_ERROR`), shared
    admission response helper. Customer route behavior unchanged.
  - `src/main/java/com/paylink/payment/domain/PaymentAdmissionService.java` —
    added `admitForAgent(...)` and one shared private admission method taking
    actor account ID/type. Agent path checks the quote belongs to the target
    customer **and** was initiated by the calling agent (else `404 NOT_FOUND`),
    re-prices with `agentAssisted=true` (fee/total change or expiry ->
    `409 REQUOTE_REQUIRED`), snapshots `fresh.agentCommission()` (agent ID,
    rate, amount), records `AGENT` actor in `AuditContext` and history rows,
    stores the agent as `initiated_by_account_id`, runs fraud/velocity checks
    and reserves the wallet against the target customer, and claims the
    idempotency key under the agent account. Customer path keeps `CUSTOMER`
    actor, customer initiator, `agentAssisted=false` and null commission.
  - `src/main/java/com/paylink/payment/domain/PaymentStore.java` —
    `NewPayment` adds `commissionAgentAccountId`, `commissionRate`,
    `commissionAmount`.
  - `src/main/java/com/paylink/payment/infrastructure/JdbcPaymentStore.java` —
    `insertInitiated` writes `commission_agent_account_id`, `commission_rate`,
    `commission_amount` (CAST to UUID/NUMERIC) and uses
    `initiatedByAccountId` for the first history row's actor (identical to the
    customer ID on the customer path).
  - `src/test/java/com/paylink/payment/AgentPaymentApiTest.java` — one
    isolation fix in `agentPaymentRejectsExpiredRepricedQuoteAndInsufficientFunds`:
    expected `paymentCount(customer.accountId())` changed from `1` to `0`
    (that customer has no payment; expired/repriced attempts create none and
    the rejected payment belongs to the unfunded customer).
- **Sync merge `70abf8c`** (`Merge origin/main (PR #65, #69) into feat/agent-assisted-payment (OpenCode)`):
  clean auto-merge, no conflicts; only origin/main's `.github/workflows/ci.yml`,
  `docs/deployment/local-runbook.md`, `docs/phase-2/evidence-index.md`,
  `docs/phase-2/evidence.md` and `docs/prompt-log.md` came in; no Java files
  changed.

### Observed behavior (AgentPaymentApiTest)

- Agent pays a customer's agent-created quote: `202 FundsHeld`, bill `350.00`,
  agent fee `2.50`, total `352.50`; payment row has
  `customer_account_id = customer`, `initiated_by_account_id = agent`,
  `funding_wallet_id = customer wallet`, `commission_agent_account_id = agent`,
  `commission_rate = 0.40`, `commission_amount = 1.00`; commission transaction
  and credited time stay null until confirmation; both history rows
  (`Initiated`/`PAYMENT_INITIATED` and `FundsHeld`/`FUNDS_HELD`) have the
  agent as actor; `HOLD_RESERVED` audit has `actor_type=AGENT` and the agent
  ID; one `HELD` `352.50` hold on the customer wallet; balances `147.50`
  available / `352.50` held on the customer, `0.00` on the agent; idempotency
  record under the agent is `COMPLETED`/`202`; replay returns the same `202`
  body; the agent has no payment rows of its own.
- Confirmation through the existing resolver credits the snapshotted `1.00`
  commission to the agent once: `Commission` journal keyed
  `{paymentId}:COMMISSION`, one `COMMISSION_POSTED` audit, agent wallet
  `1.00`, customer `147.50`/`0.00`; duplicate resolution returns `DUPLICATE`;
  the initiating agent and customer read status `200`, another agent gets
  `403 FORBIDDEN`.
- Authorization/replay: customer call `403 FORBIDDEN`; unauthenticated `401
  UNAUTHENTICATED`; missing key or missing quote `400 VALIDATION_ERROR`;
  another agent's quote and a customer-created quote `404 NOT_FOUND`; same
  agent/key/quote replays `202`; same key with a different quote `409
  IDEMPOTENCY_CONFLICT`; one payment, one hold, one idempotency record.
- Expired quote and repriced quote (`fee 3.00`, `total 353.00` vs quote)
  return `409 REQUOTE_REQUIRED` with no payment; insufficient funds returns
  `422 INSUFFICIENT_FUNDS` with a persisted `Rejected` payment (agent as
  initiator and commission agent, both history rows actor = agent), no hold,
  customer balance unchanged, replay of the same key returns the same `422`
  body and adds no payment.
- Velocity: five seeded same-day attempts plus an agent-assisted sixth
  attempt returns `403 ACCOUNT_BLOCKED` / `VELOCITY_LIMIT_EXCEEDED`; the
  persisted `Rejected` payment has agent initiator and commission agent, two
  agent-actor history rows, the customer account is blocked with source
  `VELOCITY` and reason `VELOCITY_LIMIT`, `ACCOUNT_VELOCITY_BLOCKED` audit
  has `actor_type=AGENT` and agent ID, customer payment count rises 5 -> 6,
  no hold, wallet unchanged, idempotency `COMPLETED`/`403` linked to the
  payment.

### Validation actually run

| Validation | Result |
|---|---|
| `.\mvnw.cmd spotless:apply -B` then `spotless:check -B` | Clean: 312 Java files, 0 changes needed; BUILD SUCCESS |
| `.\mvnw.cmd "-Dtest=AgentPaymentApiTest" test -B` on green edits and again after merge `70abf8c` | **5 passed, 0 failures, 0 errors, 0 skipped** both times (red baseline: 4 failures, 1 error) |
| Customer-path regression `.\mvnw.cmd "-Dtest=PaymentAdmissionApiTest,PaymentReplayTest,PaymentResolutionTest,PaymentStatusApiTest" test -B` | **24 passed** (11 + 1 +6 + 6), 0 failures/errors/skips |
| Full `.\mvnw.cmd verify -B` on merged tree `70abf8c` (Java 25.0.2) | **398 tests, 0 failures, 0 errors, 0 skipped** across 75 Surefire XML reports; Spotless 312 files clean; JaCoCo domain LINE **1,906 / 2,061 = 92.48%**, coverage gate met; `target/app.jar` built (71,311,175 bytes); **BUILD SUCCESS** in 5m57s (exit 0) |

This slice adds the agent-assisted payment endpoint only: no V12 outbox/relay
(E5) or notification broker activation is included.

## E5 — Transactional outbox, relay and broker cutover

**Snapshot:** 2026-12-18. Branch `feat/payment-event-outbox` (worktree
`PayLink-e5-outbox`), red commit `b5491df` (based on `origin/main` `e7302b7`),
green commit `ee6b189`, docs commit `6054289`, synced with `origin/main`
`61dc73b` (PR #70 demo heredoc repair, PR #71 agent-assisted payment) as merge
commit `5269f18`, then synced with `origin/main` `39ead82` (PR #72 Z5
deployment/rollback evidence, docs-only) as merge `56c629f`. Merged to
`origin/main` via PR #73 as `b77ea93` (tree equal to PR head `56c629f`; hosted
PR CI passed both `build` runs 50335526838 and 50335518579). This slice changes
no dependency versions and no consumer repositories: both consumers read
through existing module ports.

### TDD and implementation

- **Red `b5491df`** (`test: add E5 outbox delivery acceptance test (OpenCode)`):
  added `src/test/java/com/paylink/outbox/OutboxDeliveryTest.java` with five
  PostgreSQL 16 + RabbitMQ 4 Testcontainers cases.
  `.\mvnw.cmd "-Dtest=OutboxDeliveryTest" test -B` ran **5 tests: 5 failures,
  0 errors, 0 skipped** — every case failed because `outbox_events` did not
  exist yet (V12 missing).
- **Green `ee6b189`** (`feat: add V12 transactional outbox, relay and Stage B broker consumers (OpenCode)`):
  - `src/main/resources/db/migration/V12__outbox_events.sql` — `outbox_events`
    with UUID primary key `id`, unique non-blank `event_key`, `type`,
    `schema_version` (positive), `routing_key`, `occurred_at`,
    `correlation_id`, JSONB `payload`, `attempt_count` (non-negative, default
    0), `next_attempt_at`, `published_at`, `created_at`, plus partial pending
    index `outbox_events_pending_idx (next_attempt_at, occurred_at, id)`.
  - `com.paylink.events.api.OutboxEvent` / `OutboxPort` — immutable event record
    and public `append(OutboxEvent)` port.
  - `com.paylink.events.infrastructure.JdbcOutboxAdapter` — validates JSON
    object payloads and inserts in the caller's transaction; claims ready rows
    with `FOR UPDATE SKIP LOCKED`, increments `attempt_count`, sets a lease,
    marks published only when `published_at IS NULL`, or schedules retry.
  - `OutboxRelay`, `OutboxRelayJob`, `RabbitOutboxPublisher`,
    `OutboxConfiguration`, `OutboxProperties` — scheduled relay gated by
    `paylink.events.relay.enabled`; publishes the stable envelope to
    `paylink.events` through `RabbitTemplate.invoke` and waits for correlated
    publisher confirms before marking published; failures schedule
    `next_attempt_at = now + retry-delay`. `EventBrokerConfiguration` owns the
    shared durable `paylink.events` topic exchange so either consumer can be
    enabled independently.
  - `PaymentResolutionService` / `PaymentConfiguration` — appends
    `PaymentOutcome` (type `PaymentOutcome`, routing key
    `payment.outcome.v1`, logical key
    `payment.outcome.v1:<paymentReference>`) in the resolution transaction
    before commit; preserves the Stage A in-app event for fallback.
  - `SettlementReconciliationService` / `ReconciliationConfiguration` /
    `SettlementStore` / `JdbcSettlementStore` — appends `SettlementFileReady`
    (type `SettlementFileReady`, routing key `settlement.file-ready.v1`,
    logical key `settlement.file-ready.v1:<fileId>`) in the import transaction;
    adds `findFileById` for consumer validation; preserves the Stage A event.
  - `NotificationPersistenceConfiguration` / `NotificationBrokerConfiguration` —
    Stage A listeners are conditional and disabled when
    `paylink.notifications.broker-enabled=true`, leaving the RabbitMQ consumer
    as the only notification intake path; shared exchange declaration moved to
    the events module.
  - `ReconciliationBrokerConfiguration` / `SettlementFileReadyBrokerListener` —
    declares `paylink.reconciliation`, `paylink.reconciliation.dlq`, and the
    `settlement.file-ready.v1` binding; validates envelope type/version,
    required `eventId`/`occurredAt`/`correlationId`, payload fields, known
    biller, and a matching stored `PROCESSED` file; malformed or mismatched
    messages reject to the DLQ and replays add no report rows.
  - `SettlementFileReadyBrokerListenerTest` (7 cases) and
    `ReconciliationBrokerConfigurationTest` (2 cases) — added in the green
    commit to cover listener validation/topology (9 tests).
  - `application.yml`, `docker-compose.yml`, `.env.example` — relay and
    consumer properties; Compose sets `PAYLINK_NOTIFICATIONS_BROKER_ENABLED`,
    `PAYLINK_RECONCILIATION_BROKER_ENABLED` and `PAYLINK_EVENTS_RELAY_ENABLED`
    to `true` by default, while tests keep them off.
  - Five pinned migration tests (`FeeAdminApiTest`, `LimitPolicyMigrationTest`,
    `NotificationStoreIntegrationTest`, `PaymentMigrationTest`,
    `LedgerPaymentForeignKeyMigrationTest`) now expect V12 as the latest
    migration. `docs/adr/0005-broker-evolution.md`,
    `docs/design/database/er-diagram-notes.md`,
    `docs/design/quality-analysis.md`, `docs/release/demo.md` and this
    evidence/index/prompt-log set record the implementation.

### Observed Stage B traces (`OutboxDeliveryTest`)

- `v12OutboxTableHasRequiredColumnsAndUniqueLogicalEventKey`: the V12 table has
  all eleven tested columns and exactly one UNIQUE constraint on `event_key`.
- `rolledBackResolutionLeavesNoOutboxRowOrNotification`: resolving inside a
  rolled-back `TransactionTemplate` leaves the payment `SentToBiller`, hold
  `HELD`, one journal, `0` outbox rows and `0` notification rows.
- `brokerOutageKeepsPaymentCompletedWithPendingOutboxRowAndDeliversAfterRestart`:
  after `rabbitmqctl stop_app`, resolving a funded payment applies
  `Completed`/`CAPTURED` with two journals and no notification; the outbox row
  has `published_at` null and `attempt_count >= 1`. After `start_app`, the relay
  publishes it (`published_at` not null) and exactly one notification row
  appears.
- `replayedPaymentOutcomeDoesNotDuplicateNotificationOrPosting`: after the
  relayed outcome creates one notification, publishing the same envelope twice
  directly to `paylink.events` / `payment.outcome.v1` keeps one notification
  and two journals.
- `settlementFileReadyIsStoredInOutboxAndReplayDoesNotDuplicateReportRows`:
  importing a valid CSV stores one `PROCESSED` file and its outbox row; after
  relay delivery, replaying the envelope twice on
  `settlement.file-ready.v1` keeps one file, one record and one discrepancy.

### Live Compose smoke (local, disposable)

Built the green working tree into a disposable Compose project
`paylink-e5-smoke` with overridden host ports (`SERVER_PORT=18080`, mock ports
`18081`–`18083`, RabbitMQ `15673`/management `25672`) and the default Compose
Stage B flags (`PAYLINK_NOTIFICATIONS_BROKER_ENABLED`,
`PAYLINK_RECONCILIATION_BROKER_ENABLED`, `PAYLINK_EVENTS_RELAY_ENABLED=true`).
`docker compose -p paylink-e5-smoke up -d --build --wait --wait-timeout 300`
reported all six containers healthy (`app`, `db`, `rabbitmq`, `electroco`,
`aquaco`, `topupnet`).

- RabbitMQ topology observed with `rabbitmqctl list_queues` and `list_bindings`:
  `paylink.notifications` (1 consumer), `paylink.reconciliation` (1 consumer),
  both DLQs present, and `paylink.events` bound to
  `payment.outcome.v1 -> paylink.notifications` and
  `settlement.file-ready.v1 -> paylink.reconciliation`.
- A synthetic customer registered, logged in, topped up `500.00`,
  inquired ElectroCo (`350.00` + `2.50` = `352.50`) and paid a fast meter; the
  payment reached `Completed` with wallet `147.50` available / `0.00` held.
  Payment reference `PL-FED42CFC639E47C3A232E6DB8C906E90`.
- PostgreSQL after the flow: one `outbox_events` row
  (`PaymentOutcome`, routing key `payment.outcome.v1`, event key
  `payment.outcome.v1:PL-FED42CFC639E47C3A232E6DB8C906E90`, `attempt_count = 1`,
  `published_at` set) and one notification row
  (`payment.outcome.v1:<generated event UUID>`, SMS, same payment reference,
  status `SENT`).
- Cleanup: `docker compose -p paylink-e5-smoke down -v --remove-orphans`
  removed all containers, the disposable volume and network. No real or
  personal data was used.

### Stage A v1 baseline and handoff

- **Stage A v1 SHA:** `fb246f2` (`feat: publish payment outcomes to notifications
  and enable TopUpNet callbacks (OpenCode)`, merged as `d529857` in PR #67).
  Its in-process after-commit `PaymentOutcomeEvent` publisher feeds
  `PaymentOutcomeEventAdapter` -> `PaymentOutcomeNotifier`; HC3
  (`Hc3RefusalSmsAcceptanceTest`) and HC5 (`Hc5SmsOutageAcceptanceTest`) pass
  in the 412-test merged run below.
- **Stage B wire examples:** the contract sample envelopes remain in
  [contracts.md](contracts.md#events-and-fixtures); exchange `paylink.events`,
  routing keys `payment.outcome.v1` and `settlement.file-ready.v1`; logical
  outbox keys `payment.outcome.v1:<paymentReference>` and
  `settlement.file-ready.v1:<fileId>`; event ID equals the outbox UUID and is
  preserved across retries. Handoff for Azzam/Alaa: V12 red `b5491df`, green
  `ee6b189`, sync merges `5269f18` and `56c629f`, merged as `b77ea93`; restart/replay proofs are the tests linked
  above.
- **Cutover:** when the notification broker flag is true the non-broker
  `PaymentOutcomeEventAdapter`/`PaymentOutcomeListener` beans are not created;
  Compose enables both consumers and the relay by default. Non-Compose tests
  keep the broker flags off and continue to exercise the Stage A fallback.

### Validation actually run

| Validation | Result |
|---|---|
| `.\mvnw.cmd "-Dtest=OutboxDeliveryTest" test -B` (green tree) | **5 passed**, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS (Surefire printed a post-exit self-kill warning for lingering test/broker threads after all 5 tests passed) |
| `.\mvnw.cmd "-Dtest=SettlementFileReadyBrokerListenerTest,ReconciliationBrokerConfigurationTest" test -B` | **9 passed** (7 listener + 2 topology), 0 failures, 0 errors, 0 skipped; BUILD SUCCESS |
| Focused merged set on `5269f18`: `OutboxDeliveryTest,AgentPaymentApiTest,SettlementFileReadyBrokerListenerTest,ReconciliationBrokerConfigurationTest` | **19 passed** (5 + 5 + 2 + 7), 0 failures, 0 errors, 0 skipped; BUILD SUCCESS in 1m46s |
| Full `.\mvnw.cmd verify -B` on merged tree `5269f18` (Java 25.0.2, Docker/Testcontainers) | **412 tests, 0 failures, 0 errors, 0 skipped** across 78 Surefire XML reports; Spotless 326 files clean; JaCoCo domain LINE **1,939 / 2,094 = 92.60%**; coverage gate met; `target/app.jar` built (71,337,559 bytes); BUILD SUCCESS in 7m01s (earlier green-tree run `ee6b189` before sync: 407 tests across 77 XML reports, 325 files clean, BUILD SUCCESS in 6m22s) |
| Full `.\mvnw.cmd verify -B` on the PR #72 docs-synced tree (code identical to `56c629f`, Java 25.0.2, Docker/Testcontainers) | **412 tests, 0 failures, 0 errors, 0 skipped** across 78 Surefire XML reports; Spotless 326 files clean; coverage gate met; `target/app.jar` built (71,337,559 bytes); BUILD SUCCESS in 7m49s |
| `docker compose config --quiet` | Passed |
| Disposable Compose smoke `docker compose -p paylink-e5-smoke up -d --build --wait --wait-timeout 300` + HTTP payment + DB/RabbitMQ checks | All six containers healthy; both queues have 1 consumer and both `paylink.events` bindings present; payment `PL-FED42CFC639E47C3A232E6DB8C906E90` `Completed` (wallet `147.50`/`0.00`); `outbox_events` row published (`attempt_count = 1`); SMS notification row `SENT`; stack removed with `down -v --remove-orphans` |

### Remaining

Merged into `main` via PR #73 (`b77ea93`), after the earlier Z5 main
deployment/rollback at `61dc73b` (run 50313104454). The existing `main` deploy
job runs on `paylink-local-wsl` for later `main` pushes (including the V12
image) and its ElectroCo v2 probe verifies the stack. Hosted capacity and real
broker load remain separate release checks. Real push destinations are wired
through the V14 `accounts.push_token` contract and `PUT /api/v1/me/push-token`
endpoint (final slice below); the mock notification transport still simulates
delivery. The final tag/submission packet requires separate explicit approval
(see `evidence-index.md`).

## E6 - Final evidence-index refresh (docs-only, application code at `b77ea93`)

On 2026-12-18, branch `docs/e6-final-evidence-refresh` (worktree
`PayLink-e6-final`) started from `origin/main` `b77ea93` (merge of PR #73
E5/V12 outbox, relay and Stage B consumers), includes the docs-cleanup commit
`5ff5368` from PR #74 (merged to `main` as `e650609`), and refreshes the final
evidence/architecture pack against the E6 ticket (p.8). No Java, migration,
Compose or workflow file is changed.

- **Final snapshot:** `evidence-index.md` names `origin/main` `e650609`
  (PR #74 docs cleanup; application code and tested head `b77ea93`/PR #73),
  includes PR #72 real deployment and PR #71 agent-assisted payment,
  and records the E5/V12 merged row: **412 tests, 0 failures, 0 errors, 0
  skipped** across 78 Surefire XML reports, Spotless 326 files clean, JaCoCo
  domain LINE **1,939 / 2,094 = 92.60%**, `target/app.jar` built, disposable
  Compose smoke (payment `PL-FED42CFC639E47C3A232E6DB8C906E90` `Completed`,
  outbox row published, SMS `SENT`, both consumers/bindings), and hosted PR CI
  **PASS** runs 50335526838 and 50335518579.
- **Hard cases:** HC1–HC8 remain **Proven** on `d529857`/`7a7e24c` and pass in
  the 412-test PR #73 merged runs; Stage B is merged in PR #73 with Compose
  enabling relay/consumers by default and Stage A fallback outside Compose.
- **Known gaps updated:** push-token destinations are wired in the final slice
  (V14 `accounts.push_token`, `PUT /api/v1/me/push-token`, real contact
  adapter mapping, tests below); Z6 is a local-machine measurement
  (6,000 admitted / 0 errors / 60.7s; strict every-second target not met; p95
  1,677.6ms; all 6,000 Completed after 213.2s; not a hosted capacity claim);
  real Z5 deployment/rollback executed at `61dc73b` (run 50313104454, counts
  `1/1/3/7/1/1/5/3/3` unchanged); the refresh in this branch replaces the old
  A6 `bff7178` report with the current evidence pack; final tag, tag CI, PDF
  upload and receipt require separate explicit approval.
- **Must-story delta since A6 (`bff7178`, 15 Pass / 5 Partial):** the five
  A6 Partial rows now have automated end-to-end evidence: US #11 (HC1
  after-completion replay, `Hc1ReplayAfterCompletionAcceptanceTest` 1/1),
  US #14 (HC2 literal 12s ElectroCo delay,
  `Hc2DelayedElectroCoAcceptanceTest` 2/2), US #15 (HC6 callback/dedupe plus
  outcome publisher PR #67 and Stage B outbox/consumer PR #73), US #16 (HC8
  new-biller onboarding, `Hc8NewBillerOnboardingAcceptanceTest` 1/1) and
  US #23 (completion/failure publisher PR #67 plus V12 outbox/relay/consumers
  PR #73; real push destinations now supported through V14
  `accounts.push_token` and `PUT /api/v1/me/push-token`). All 20 Must stories
  therefore have automated end-to-end evidence.
- **Architecture/pattern docs aligned:** `AGENTS.md` (Events/Outbox module,
  migrations V1–V12 at that snapshot, now V1–V14 after V13/V14), `README.md`
  (CI and real local deployment), ADRs
  0002/0003/0005 (Stage B merged in PR #73), `quality-analysis.md` (baseline
  `b77ea93`, measured local Z6 performance, merged broker path),
  `patterns/state.md` (agent-assisted admission merged PR #71) and
  `patterns/observer.md` (HC5 proven PR #67; V12 Stage B merged PR #73).
- **Validation:** docs-only. Markdown file links checked (116 links, 0 broken);
  `git diff --check` clean; no Java/config change since `b77ea93`, where hosted
  main push run
  [50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652)
  passed `build` (8m23s) and `Deploy to local host` on `paylink-local-wsl`
  (ElectroCo v2 probe payment `PL-612F68B4CE314A1BA5BDD6DDCE9FC5F1`
  `Completed`, wallet `147.50`/`0.00`, manifest recorded).

## Z2 — Account push token and real push destinations (V14 final slice)

On 2026-12-18, branch `feat/final-release-gaps` (from `origin/main` `d8ede56`,
PR #77) closed the last documented notification delivery gap: the real account
contact now carries an optional push token, so Completed/Failed outcomes create
both SMS and PUSH notification rows when a token exists (and SMS only when it
does not). This touches only the wallet contact/account slice, one migration,
the notification contact adapter, tests and docs; payment money logic and the
V12 outbox/relay were not changed.

- **Schema `V14__account_push_token.sql`:** adds nullable
  `accounts.push_token VARCHAR(255)` with check
  `accounts_push_token_valid` (non-blank, trimmed, no whitespace/control
  characters). Fresh databases migrate V1–V14 and a V13-upgraded schema applies
  exactly V14 while existing accounts keep `push_token = null`.
- **API:** `PUT /api/v1/me/push-token` (`PushTokenController`,
  `PushTokenRequest`, `PushTokenResponse`, `PushTokenService`,
  `JpaPushTokenStore`) is CUSTOMER-only, requires authentication, validates a
  non-blank token up to 255 characters with no whitespace/control characters,
  returns 200 `{accountId, pushTokenRegistered:true}` without ever echoing the
  token, and replaces the stored token on repeat calls. Non-customers get 403,
  unauthenticated callers 401, invalid/missing bodies 400 with no stored change.
- **Contact contract:** `AccountContact` is now
  `(UUID accountId, String email, Optional<String> phone, Optional<String>
  pushToken)`; `JpaAccountAccessStore.findContact` reads `accounts.push_token`
  and `AccountAccessNotificationContacts` maps it into
  `NotificationContact.pushToken`. `PaymentOutcomeNotifier` already rendered
  SMS+PUSH (or SMS only without token), so no money-path change was required.
- **Tests:** new `PushTokenApiTest` (4 HTTP/PostgreSQL cases: register/replace
  and real-port contact visibility, invalid/missing/too-long tokens leave the
  old value unchanged, non-customer 403, unauthenticated 401), new
  `AccountPushTokenMigrationTest` (3 cases: fresh V14 column/constraint, valid
  synthetic token vs blank/whitespace rejection, V13 upgrade with existing
  account unchanged), updated `AccountAccessNotificationContactsTest` (3
  mapping cases), updated `AccountAccessPortIntegrationTest` contact assertion,
  and `NotificationStoreIntegrationTest` now has a real-port case proving a
  stored token creates one SMS and one PUSH row with that token destination
  while a missing token still creates SMS only. Six pinned migration
  expectations now include V14.
- **Focused validation:**
  `.\mvnw.cmd "-Dtest=PushTokenApiTest,AccountPushTokenMigrationTest,AccountAccessPortIntegrationTest,AccountAccessNotificationContactsTest,NotificationStoreIntegrationTest" test -B`
  passed **29 tests, 0 failures, 0 errors, 0 skipped**.
- **Full validation on the final working tree:** `.\mvnw.cmd clean verify -B`
  passed **423 tests, 0 failures, 0 errors, 0 skipped** across
  81 Surefire XML reports; Spotless 335 files clean;
  JaCoCo domain LINE **1,946 / 2,104 = 92.49%**; coverage gate met; `target/app.jar`
  built (71,348,896 bytes); **BUILD SUCCESS in 8m05s** (Java
  21.0.13.1, Docker/Testcontainers; mock biller base URLs overridden to an
  unused local port in the shell so the running `paylink-local` deployed mocks
  on 8081–8083 did not satisfy the unreachable-biller test — the first run
  passed 422/423 with only `BillInquiryUnavailableApiTest` returning 200 from
  the deployed ElectroCo mock). `docker compose --env-file .env.example config
  --quiet` and `bash -n scripts/demo.sh` passed.

### Z5 deploy fix found while rechecking `d8ede56`

The merge push run
[50352763523](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50352763523)
on `main` `d8ede56` passed the hosted `build` job but failed in
`Deploy to local host` at `Deploy candidate images (no build)`: on the existing
`paylink-local` project, Compose preserved the old RabbitMQ anonymous volume
at `/var/lib/rabbitmq` over the new tmpfs mount, so RabbitMQ exited with
`Error when reading /var/lib/rabbitmq/.erlang.cookie: eacces` and the app
container was left Created. A disposable Compose reproduction confirmed:
without `--renew-anon-volumes` the old anonymous volume replaced tmpfs and
RabbitMQ failed; with `--renew-anon-volumes` the container mounts empty tmpfs
at `/var/lib/rabbitmq` and RabbitMQ runs while the named `pgdata` volume is
untouched. The deploy job and runbook deploy/rollback/manual commands now pass
`--renew-anon-volumes`; main push run
[50361309436](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50361309436)
on `def405d` (PR #78 merge) then passed `build` and `Deploy to local host` on
`paylink-local-wsl`, verifying the fix. A manual stack still in the failed
state needs the same command or removal of the old RabbitMQ anonymous volume.
