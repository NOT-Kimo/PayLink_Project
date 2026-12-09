# Phase 2 evidence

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

First run: the seven cases compiled and failed on missing HTTP routes (all `404`).
For example, creating a rule expected `201` and received `404`. Run
`.\mvnw.cmd "-Dtest=FeeAdminApiTest" test -B` to reproduce. Live repricing,
permissions, validation and audit are acceptance assertions pending implementation.
