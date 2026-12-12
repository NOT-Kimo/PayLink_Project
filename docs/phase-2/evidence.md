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
