# Strategy — fee pricing

## Problem

The same payment flow must price electricity, water, mobile top-ups and internet
through different rules: a fixed fee, a percentage with a minimum, contiguous
tiers, and a biller promotion that overrides the fee for a limited window. Agent
payments also need a commission estimate without posting money in the fee
module.

## Before code

The first failing pricing tests are at
[red commit `744cde2`](https://github.com/NOT-Kimo/PayLink_Project/commit/744cde2).
All ten cases failed because the fee module did not yet provide a
[`FeeQuotePort`](../../src/main/java/com/paylink/fee/api/FeeQuotePort.java).
The original test prompt is recorded in the
[prompt log](../prompt-log.md): start from the two planning PDFs, add the quote
contract and write the first failing pricing cases before implementation.

## AI prompt and actual answer

The prompt asked for the exact plan values: fixed `2.50`, percentage `1.5%` with
a `1.00` minimum, tiers `2.00` up to `200.00` and `4.00` above, a promotion
window with an inclusive start and exclusive end, and a `40%` agent estimate.
The first answer introduced four immutable `FeeStrategy` implementations and a
`FeeCalculator` that chooses an ordinary rule plus an optional biller promotion.

The tests forced two important details:

- the promotion is an overlay on the ordinary rule, so the ordinary rule ID and
  commission rate remain available while the fee becomes `0.00`;
- agent commission is calculated from the rounded fee, not the raw percentage
  result. For example, a `67.55` mobile principal produces a `1.01` fee and a
  `0.40` commission.

## Critique and correction

The early implementation exercised the calculator through a synthetic
`FeeRuleSource`. That was useful while V3 and V4 were missing, but it was not
enough to prove the real path. The review correction replaced the fake with the
production [`JpaFeeRuleStore`](../../src/main/java/com/paylink/fee/infrastructure/JpaFeeRuleStore.java)
and the real Catalog adapter, then activated V5 on the default Flyway path.
The same change made the admin routes use the real V4 `AuditPort` instead of
only a test double. The tests now cover the database, authentication and audit
boundaries rather than only the strategy objects.

Keeping rule selection in the domain and persistence behind the
`FeeRuleSource` port also protects the module boundary: Payments receives a
`FeeQuotePort` and does not read fee tables. The wallet still owns commission
posting; this module only returns an estimate.

## Final code and tests

- [FeeStrategy](../../src/main/java/com/paylink/fee/domain/FeeStrategy.java)
- [FeeCalculator](../../src/main/java/com/paylink/fee/domain/FeeCalculator.java)
- [JpaFeeRuleStore](../../src/main/java/com/paylink/fee/infrastructure/JpaFeeRuleStore.java)
- [FeeQuoteTest](../../src/test/java/com/paylink/fee/FeeQuoteTest.java)
- [FeeAdminApiTest](../../src/test/java/com/paylink/fee/FeeAdminApiTest.java)
- [FeeRuleAuditIntegrationTest](../../src/test/java/com/paylink/fee/FeeRuleAuditIntegrationTest.java)
- [Z1 fee evidence](../phase-2/evidence.md#z1---fee-quotes)

The tested tree at `e103576` passed `.\mvnw.cmd clean verify -B` with **68
tests**, no failures, errors or skips. All fixture amounts are synthetic.
