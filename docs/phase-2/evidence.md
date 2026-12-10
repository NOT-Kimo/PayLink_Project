# Phase 2 evidence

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
