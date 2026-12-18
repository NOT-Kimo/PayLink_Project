# Chain of Responsibility — fraud and limit checks

## Problem

Before PayLink holds wallet money or contacts a biller, it must reject
inactive, restricted, too-fast, out-of-range or over-daily-limit payments. The
order matters: a restricted account must be rejected before limits are looked
up, and velocity must be checked before single-payment and daily amounts. The
rules read policy from the database, use the bill principal rather than the
fee-inclusive total, and must be deterministic under a fixed clock.

## Before code

The chain grew in small TDD slices on `feat/payment-limits`:

- Single-payment bounds: red commit
  [`b45864c`](https://github.com/NOT-Kimo/PayLink_Project/commit/b45864c) ran
  4 cases; all 4 failed with no `FraudRuleChain` implementation available.
  Values `4.99` and `10,000.01` were expected to be rejected; `5.00` and
  `10,000.00` were allowed.
- BASIC daily limit: red commit
  [`f16b583`](https://github.com/NOT-Kimo/PayLink_Project/commit/f16b583)
  added two cases. One passed and one failed: with `4,800.00` EGP already used,
  a `200.01` bill was wrongly allowed and reported no violated limit.
- Velocity: red commit
  [`55e54ad`](https://github.com/NOT-Kimo/PayLink_Project/commit/55e54ad) ran
  8 cases: 7 passed, 1 failed. The sixth distinct attempt was allowed with no
  block expiry instead of returning `VELOCITY_LIMIT_EXCEEDED` for 10 minutes.
- Restricted account: red commit
  [`e21fcd6`](https://github.com/NOT-Kimo/PayLink_Project/commit/e21fcd6) ran
  10 cases: 9 passed, 1 failed. An active restricted customer was returned as
  `ALLOWED` instead of `ACCOUNT_RESTRICTED`.

These outcomes are recorded in the E2 sections of
[evidence.md](../phase-2/evidence.md) and the prompt log rows dated 2026-12-11
and 2026-12-12 in [prompt-log.md](../prompt-log.md).

## AI prompt and actual answer

The recorded prompts asked for boundary tests first with a fixed Cairo clock,
then minimal fixes: allow `5.00` and `10,000.00`, reject `4.99` and
`10,000.01`; allow a `200.00` bill at a `4,800.00` used total, reject
`200.01`; allow the fifth attempt and reject the sixth with a 10-minute expiry;
reject inactive or restricted customers before any other rule.

The answers built `ConfiguredFraudRuleChain`, one implementation of
`FraudRuleChain` that returns a `Decision` early:

1. inactive or restricted customer -> `ACCOUNT_RESTRICTED` before policy lookup;
2. load the policy for the verification level, failing fast if none exists;
3. prior distinct attempts at or above the velocity cap ->
   `VELOCITY_LIMIT_EXCEEDED` with `now + block duration`;
4. bill principal below the tighter of policy/catalog minimum or above the
   tighter maximum -> `BELOW_SINGLE_MINIMUM` / `ABOVE_SINGLE_MAXIMUM`;
5. principal plus already-used Cairo-day principal above the daily limit ->
   `DAILY_LIMIT_EXCEEDED` (equality is allowed);
6. otherwise `ALLOWED`.

The green commits are `309cc38` (single bounds), `1e89af4` (daily limit),
`cbdc747` (velocity) and `adeb6d7` (restricted accounts). `456dba1` added
disabled-account and precedence coverage; all 12 focused cases and 45 full
tests passed at that point (prompt log entry dated 2026-12-12).

## Critique and correction

The first AI answers were wrong in specific, test-visible ways: the daily rule
ignored the new principal, the velocity rule ignored the supplied attempt
count and expiry, and the chain did not check account status at all. The tests
forced each correction.

The chosen implementation is an ordered chain inside one small class (early
returns), not a linked list of separate handler objects. That is deliberate:
the order is a business rule and is easier to audit in one place. The risk is
that a new rule could be inserted in the wrong position or make the class grow;
the precedence cases in
[FraudRuleChainTest](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
protect the important order. Policy lookup is fail-fast rather than silently
defaulting, so a missing database policy fails admission instead of allowing a
payment.

The velocity block is applied through `AccountAccessPort`; on
`feat/e1-e2-gaps` that operation now appends an `ACCOUNT_VELOCITY_BLOCKED`
audit row (subject, actor, reason, correlation and source/reasonCode/
blockedUntil metadata) only when the block is actually `APPLIED`, leaving no
row when a manual block is preserved, the account is disabled, or the target
is invalid. The rule chain itself only decides a result from supplied
customer, bill and usage values; counting attempts, applying the block and
recording the rejection are orchestration work outside this class.

## Final code and tests

- [FraudRuleChain.java](../../src/main/java/com/paylink/fraud/domain/FraudRuleChain.java)
- [ConfiguredFraudRuleChain.java](../../src/main/java/com/paylink/fraud/domain/ConfiguredFraudRuleChain.java)
- [FraudRuleChainTest.java](../../src/test/java/com/paylink/fraud/FraudRuleChainTest.java)
- [LimitPolicyLookupIntegrationTest.java](../../src/test/java/com/paylink/fraud/LimitPolicyLookupIntegrationTest.java)
- PR #33 orchestration (merged via `5f2c032`, head `7874c85`):
  [FraudAdmissionService.java](https://github.com/NOT-Kimo/PayLink_Project/blob/7874c85/src/main/java/com/paylink/fraud/domain/FraudAdmissionService.java),
  [FraudAdmissionServiceIntegrationTest.java](https://github.com/NOT-Kimo/PayLink_Project/blob/7874c85/src/test/java/com/paylink/fraud/FraudAdmissionServiceIntegrationTest.java),
  [PaymentUsagePort.java](https://github.com/NOT-Kimo/PayLink_Project/blob/7874c85/src/main/java/com/paylink/payment/api/PaymentUsagePort.java),
  [JdbcPaymentUsagePort.java](https://github.com/NOT-Kimo/PayLink_Project/blob/7874c85/src/main/java/com/paylink/payment/infrastructure/JdbcPaymentUsagePort.java)

`FraudRuleChainTest` passes 12/12 cases on `main` at `5f2c032`. On PR #33 head
`7874c85`, the merged tree passed **332 tests** with no failures, errors or
skips, including the admission integration tests (allowed, daily limit,
velocity block, manual block, disabled, unknown and missing policy cases) and
the usage-port tests. The database policy lookup, account-access mapping and
audited admin limit routes are recorded in the E2 sections of
[evidence.md](../phase-2/evidence.md).
