# State — payment lifecycle transitions

## Problem

A payment must move through only the states allowed by section 2.5 of the
brief. Illegal moves, such as `Initiated -> Completed` or any move out of
`Completed`, `Rejected` or `Refunded`, must fail rather than silently change
money state. The Java enum names also differ from the database labels
(`FUNDS_HELD` in Java, `FundsHeld` in PostgreSQL), so ad-hoc string mapping
would be easy to get wrong.

## Before code

On PR #33 (`feat/payment-lifecycle`, merged to `main` as `5f2c032` on
2026-12-18), red commit
[`75bb0d3`](https://github.com/NOT-Kimo/PayLink_Project/commit/75bb0d3) added
`PaymentStateMachineTest` with four cases and a compiling stub:

- the nine legal transition pairs are accepted;
- all 55 other pairs from the eight states are rejected;
- `COMPLETED`, `REJECTED` and `REFUNDED` have no outgoing transition;
- enum names and stored database names map both ways.

Focused `.\mvnw.cmd "-Dtest=PaymentStateMachineTest" test -B` ran 4 tests:
**3 failed, 1 passed, 0 errors, 0 skipped**. The stub accepted all 55 illegal
pairs, did not throw for final states, and returned `COMPLETED` where the stored
name `Completed` was required. The record is in the
[PR #33 evidence](https://github.com/NOT-Kimo/PayLink_Project/blob/7874c85/docs/phase-2/evidence.md)
and the
[PR #33 prompt log](https://github.com/NOT-Kimo/PayLink_Project/blob/7874c85/docs/prompt-log.md).

## AI prompt and actual answer

The recorded prompt asked for test-first coverage of the nine legal pairs, all
55 illegal pairs, final states with no outgoing transitions and stored database
names. The first answer added the test and a stub whose job was only to compile
the contract. That exposed the three failures above before any production rule
was written.

The green prompt asked for the exact nine legal transitions and stored-name
mapping in `PaymentStateMachine`, with `JdbcPaymentStore` wired through it.
The answer added the allowed-pair map, rejected every other pair with
`IllegalPaymentTransitionException`, refused outgoing moves from final states,
and added `storedName` / `fromStored`. `JdbcPaymentStore` now calls the state
machine for `Initiated -> FundsHeld` and `Initiated -> Rejected` and stores
the database labels. Focused `PaymentStateMachineTest`,
`PaymentAdmissionApiTest` and `PaymentReplayTest` passed **16/16**; full
`verify -B` passed **304/304** with no failures, errors or skips.

## Critique and correction

The red stub was useful as a contract probe but it showed why an enum or a
plain status string is not enough: three separate defects let illegal states or
wrong labels through. The correction made the allowed pairs explicit, made
final states terminal, and put enum-to-database translation in one class.
`JdbcPaymentStore` keeps its SQL `WHERE status = ?` guard as a second line of
defence. The later status-read slice reuses `fromStored` instead of rebuilding
its own string mapping.

The trade-off is that adding a new state or transition requires touching one
central class and its tests. That is intentional: payment transitions are a
business rule, not a generic helper. The state test's 64-pair matrix (9 legal +
55 illegal) is stronger evidence than checking only the happy path.

## Final code and tests

PR #33 merged to `main` as `5f2c032` on 2026-12-18 after teammate approval on
head `7874c85`; the merge tree (`ccc32ba`) is identical to the tested PR head
tree. Links below are pinned to the commits that contain the files.

- [PaymentStateMachine.java](https://github.com/NOT-Kimo/PayLink_Project/blob/8b9a9b1/src/main/java/com/paylink/payment/domain/PaymentStateMachine.java)
- [JdbcPaymentStore.java](https://github.com/NOT-Kimo/PayLink_Project/blob/8b9a9b1/src/main/java/com/paylink/payment/infrastructure/JdbcPaymentStore.java)
- [PaymentStateMachineTest.java](https://github.com/NOT-Kimo/PayLink_Project/blob/8b9a9b1/src/test/java/com/paylink/payment/PaymentStateMachineTest.java)
- [PaymentAdmissionService.java](https://github.com/NOT-Kimo/PayLink_Project/blob/7874c85/src/main/java/com/paylink/payment/domain/PaymentAdmissionService.java)
- [PaymentStatusService.java](https://github.com/NOT-Kimo/PayLink_Project/blob/0227679/src/main/java/com/paylink/payment/domain/PaymentStatusService.java)
- [PaymentStatusApiTest.java](https://github.com/NOT-Kimo/PayLink_Project/blob/0227679/src/test/java/com/paylink/payment/PaymentStatusApiTest.java)
- [PaymentDispatchService.java](../../src/main/java/com/paylink/payment/domain/PaymentDispatchService.java)
- [PaymentDispatchApiTest.java](../../src/test/java/com/paylink/payment/PaymentDispatchApiTest.java)
- [PaymentResolutionService.java](../../src/main/java/com/paylink/payment/domain/PaymentResolutionService.java)
- [PaymentResolutionTest.java](../../src/test/java/com/paylink/payment/PaymentResolutionTest.java)
- [PaymentUnknownRetryService.java](../../src/main/java/com/paylink/payment/domain/PaymentUnknownRetryService.java)
- [UnknownRetryTest.java](../../src/test/java/com/paylink/payment/UnknownRetryTest.java)

Red/green commits: `75bb0d3` (red) and `8b9a9b1` (green). The status-read slice
at `0227679` passed focused 18/18 and full **310/310**. The merged PR #33 tree
at `7874c85` passed full `verify -B` with **332 tests, 0 failures, 0 errors, 0
skipped**, coverage checks met and `target/app.jar` built; hosted CI `build`
passed on the same head (run `50190877296`).

The `Initiated -> FundsHeld` and `Initiated -> Rejected` transitions are wired
by admission, `FundsHeld -> SentToBiller` by dispatch, and
`SentToBiller|Unknown -> Completed`, `SentToBiller|Unknown -> Failed` and
`Failed -> Refunded` by `PaymentResolutionService` (PR #54). On
`feat/payment-unknown-retry`, `SentToBiller -> Unknown` is wired by
`PaymentUnknownRetryService`: at the configured dispatch deadline it
records `Unknown` with a `PAYMENT_TIMEOUT` history row (hold kept), then
makes status-only queries at the configured offsets (+1/+5/+15 minutes by
default) that do not change the state by themselves; only a final
CONFIRMED/REFUSED answer moves the payment, through the same resolver.
Every remaining transition must use the same state
machine rather than writing status strings directly. Agent-assisted payment
admission (`feat/agent-assisted-payment`, not yet merged) reuses the same
`Initiated -> FundsHeld` and `Initiated -> Rejected` transitions; only the
`AGENT` actor on history/audit and the commission snapshot differ. See the
[payment state diagram](../design/application/payment-state-diagram.puml) and
[payment lifecycle context](../context/payment-lifecycle.md) for the business
rules.
