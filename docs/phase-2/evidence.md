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
It uses a fixed clock, synthetic servlet principals and PostgreSQL Testcontainers.
An audit test double captures the actor, reason, correlation ID and before/after fee rule;
it can also fail an append to exercise rollback. The production audit adapter depends on V4.

At red commit `b87d3c9`, the seven original cases compiled and failed on missing
routes (`404` instead of, for example, `201` on creation). Run the current tests
with `.\mvnw.cmd "-Dtest=FeeAdminApiTest" test -B`.

The PostgreSQL tests now exercise all three routes, the V5 seed prices, live
repricing, tier replacement, adjacent and overlapping promotions, concurrent
creates, role checks and rollback when audit fails. Since the V3 sync, Flyway
supplies the electricity, water and mobile service IDs from the real Catalog
schema. The test SQL inserts only the additional billers and services for the
admin scenarios after Flyway completes. The separate V1 upgrade applies V2,
V3 and the test-enabled V5, without synthetic migration versions or extra data.

On 2026-12-09, `.\mvnw.cmd verify -B` passed **26 tests with no skips**:
11 admin/database cases, 11 pricing cases and 4 startup/smoke tests, using
synthetic Catalog identities and an audit test double. Two
concurrent creates for the same scope returned one `201` and one `409`, with
one audit append. The OpenAPI check found all three operations and their write
schemas. A repeat migration after the V1 upgrade applied zero changes.

### Integration handoff before the Z1 PR

- **Catalog / V3:** once Alaa publishes the Java port, implement the fee-side [FeeRuleCatalog](../../src/main/java/com/paylink/fee/domain/FeeRuleCatalog.java)
  using `CatalogPort.findService`. Return the owning biller UUID and canonical code,
  plus the permitted principal range. Supply the active electricity, water and
  mobile service UUIDs through `PAYLINK_FEE_ELECTRICITY_SERVICE_ID`,
  `PAYLINK_FEE_WATER_SERVICE_ID` and `PAYLINK_FEE_MOBILE_SERVICE_ID` for migration.
- **Accounts / V4:** once Karim publishes the Java port, bind [FeeRuleAudit](../../src/main/java/com/paylink/fee/domain/FeeRuleAudit.java)
  to the shared `AuditPort.append` in the rule change's transaction. `before`
  is absent on creation; `after` identifies the subject and saved fields. K1
  supplies a validated servlet principal named by account UUID and the `ADMIN`
  role, including current-account restriction checks.
- **Migration order:** until V4 lands, the complete
  [V5 script](../../src/main/resources/db/fee/V5__fee_rules_tiers.sql) is outside
  Flyway's default scan. The Z1 test adds `classpath:db/fee` to its locations.
  Once V4 lands, move the unchanged script to
  `src/main/resources/db/migration/V5__fee_rules_tiers.sql`, switch the integration
  fixture to the shared providers and verify both a fresh install and upgrade
  against the actual V2–V4 migrations before merge. No shared audit persistence
  or JWT integration result is claimed by the isolated fee tests.
