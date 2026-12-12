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
it can also fail an append to exercise rollback. The production audit adapter depends on V4.

At red commit `b87d3c9`, the seven original cases compiled and failed on missing
routes (`404` instead of, for example, `201` on creation). Run the current tests
with `.\mvnw.cmd "-Dtest=FeeAdminApiTest" test -B`.

The PostgreSQL tests now exercise all three routes, the V5 seed prices, live
repricing, tier replacement, adjacent and overlapping promotions, concurrent
creates, role checks and rollback when audit fails. Since the V3 sync, the fee
test points V5's placeholders at the electricity, water and mobile IDs seeded
by the real Catalog migration. The test SQL inserts only the additional billers
and services for the admin scenarios after Flyway completes. The separate V1
upgrade applies V2, V3 and the test-enabled V5, without synthetic migration
versions or extra data.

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
tiers that miss either bound of a service. It enables persistence and adds
`classpath:db/fee` to Flyway's locations. The default startup test verifies that
Flyway leaves V5 unapplied and that no fee store or quote provider is registered.

At red commit `3ea9936`, removing the Catalog double before adding the adapter
produced five expected HTTP assertion failures and one missing `FeeQuotePort`
error in `.\mvnw.cmd "-Dtest=FeeAdminApiTest,PaylinkApplicationTests" test -B`
(15 tests, no skips).

On 2026-12-10, `.\mvnw.cmd verify -B` passed **43 tests** on V3 sync `95f3d72`
and **44 tests** after adding the real Catalog adapter and the default-startup
check. Both runs had zero failures and zero skips. The fee admin tests still
used synthetic principals and the audit test double; the real K1 token flow is
recorded above.

### Before PR #15 is ready

- **Accounts / V4:** once Karim publishes the Java port, bind [FeeRuleAudit](../../src/main/java/com/paylink/fee/domain/FeeRuleAudit.java)
  to the shared `AuditPort.append` in the rule change's transaction. `before`
  is absent on creation; `after` identifies the subject and saved fields.
  [Karim confirmed](https://github.com/NOT-Kimo/PayLink_Project/pull/15#issuecomment-7568029759)
  that K1 will expose the verified account UUID as the servlet principal name
  and the current `ADMIN` role after account restriction checks.
- **Migration order:** until V4 lands, the complete
  [V5 script](../../src/main/resources/db/fee/V5__fee_rules_tiers.sql) is outside
  Flyway's default scan. Once V4 lands, move the script to
  `src/main/resources/db/migration/V5__fee_rules_tiers.sql`, remove the temporary
  persistence opt-in and default the three fee service placeholders to the V3 IDs:
  electricity `00000000-0000-0000-0000-000000000001`,
  water `00000000-0000-0000-0000-000000000002` and mobile `00000000-0000-0000-0000-000000000003`.
  Verify a fresh install and a V1 upgrade through V5 with the real migrations.
  The persisted audit record still needs verification; the real K1 admin edit
  is covered above.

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
