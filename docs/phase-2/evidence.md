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
