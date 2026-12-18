# Adapter - normalized biller integration

## Problem

Payments must talk to three billers that expose three different wires:
ElectroCo is signed REST/JSON (v2 after the change request), AquaCo is
SOAP-style XML, and TopUpNet is asynchronous REST/JSON that accepts a payment
and later calls back. Payment code must send one stable bill principal and
payment reference and receive one normalized outcome (`CONFIRMED`, `REFUSED`,
`ACCEPTED`, `NO_FINAL_RESULT`) with a safe reason code. Provider field names,
XML/JSON parsing, HMAC signing, piaster conversion and HTTP error mapping must
not leak into Payment or other modules. Adding or changing a provider must
touch only integration code, configuration, its mock and integration tests.

## Before code

Before the adapter slice there was no `com.paylink.integration` production
package: tests exercised billers against local HTTP stubs directly, and the
provider protocols had no common port. The red commit
[`b895b9c`](https://github.com/NOT-Kimo/PayLink_Project/commit/b895b9c)
added `BillerContractTest` first with six cases against a local JDK HTTP stub:
ElectroCo inquiry/payment/status, AquaCo `OVER_BILL` refusal, TopUpNet
asynchronous accept/status and failed status, an elapsed live deadline and an
unknown biller routed through the registry. That test commit failed at
compilation because `com.paylink.integration.api` and
`com.paylink.integration.infrastructure` did not exist yet; the normalized
contract existed only as the failing test.

The provider differences that the Adapter had to absorb:

| Biller | Wire in the initial slice | Provider-specific detail that must stay inside its adapter |
|---|---|---|
| ElectroCo | REST/JSON | inquiry/payment/status payloads; later moved to signed v2 and piasters |
| AquaCo | SOAP-style XML | XML escaping, SOAP envelope, `OVER_BILL` refusal code |
| TopUpNet | REST/JSON, async | `ACCEPTED` acknowledgement, callback URL, later status query |

## AI prompt and actual answer

The recorded prompts are from `docs/prompt-log.md` (2026-12-17 rows 91–92,
author Alaa, OpenCode / DeepSeek V4.1 Flash Free; 2026-12-18 row 132, author
Alaa, OpenCode / DeepSeek V4.1 Flash 1214 Free):

> On `feat/biller-adapters` from updated `main` (`fa8d92f`), write the failing
> `BillerContractTest` first for the normalized ElectroCo, AquaCo and TopUpNet
> adapters against local HTTP fixtures, covering refusal mapping, timeout and
> unknown-biller routing; keep commit and push approvals separate.

Actual answer: `BillerContractTest` was added with a local JDK HTTP stub and
six cases. The red run failed at compilation because
`com.paylink.integration.api` and `com.paylink.integration.infrastructure` did
not exist yet; no production code changed. Committed as `b895b9c` after
approval.

> Implement the minimal green `BillerPort` API, per-provider adapters and
> registry, add configuration, then rerun focused and full validation; record
> the results without committing or pushing beyond the approved scope.

Actual answer: added `BillerPort`, normalized outcome/DTOs,
`ElectroCoAdapter`, `AquaCoAdapter`, `TopUpNetAdapter`, `BillerHttp` and
`BillerAdapterRegistry` with a configurable `10s` deadline; AquaCo `OVER_BILL`
maps to `AMOUNT_EXCEEDS_BILL`. Focused `BillerContractTest` passed 6/6 and
full `verify -B` passed **195/195** with BUILD SUCCESS (`09ac45f`).

After the ElectroCo v2 change request, the prompt
([`057043e`](https://github.com/NOT-Kimo/PayLink_Project/commit/057043e)
slice) read:

> Implement A5 ElectroCo v2 on `feat/electroco-v2` from green `main`
> (`e9c6c50`): record the v1 baseline, add failing v2 contract tests for the
> mock and adapter, then move only the ElectroCo adapter/config/mock to the
> signed v2 wire with integer piaster amounts and HMAC-SHA256 signatures; keep
> v1 baseline routes and normalized BillerPort behaviour, keep
> Payment/Catalog/Fees/Wallet untouched, and keep edit/commit/push approvals
> separate.

Actual answer: baseline `e9c6c50` passed `BillerContractTest` 6/6 and
`ElectroCoV1ContractTest` 3/3; red commit `711ff4f` added failing
`ElectroCoV2ContractTest` in app and mock (mock 6 failures on missing `/v2`
routes, app compile failure on missing signing-secret constructor); green
`057043e` signed `METHOD\nrawPath\nbody` with HMAC-SHA256
(`X-ElectroCo-Signature`), converted EGP to/from piasters exactly, rejected
non-integer piasters, and added 401 signature checks to mock `/v2` routes.
Targeted app **10/10**, mock **9/9** and full **290/290** passed.

## Critique and correction

The first green answer was useful because provider DTOs and HTTP calls stayed
inside the integration package and the normalized result prevented provider
types from leaking into Payments. It still needed correction and had real
risks:

- **Callback mismatch found later:** the initial TopUpNet mock and adapter
  slice did not align the callback contract. `docs/phase-2/evidence.md` records
  that the TopUpNet mock callback body had no `eventId` and sent no
  `X-Mock-Callback-Token` header, so live callbacks could not be enabled yet.
  The callback slice (`6a9420a`) added those fields and token validation, and
  the A3 activation (`0d59b97`) enabled the route by default and proved HC6
  end-to-end with a shared local-demo token. This was a real integration gap,
  not something the first 6/6 contract test caught.
- **Configuration errors are shaped like transient results:** an unknown
  biller returns `NO_FINAL_RESULT` with `BILLER_NOT_CONFIGURED` instead of
  throwing. This keeps Payment on its normalized error path and is covered by
  the registry test, but operators must alert on that reason code because a
  missing deployment configuration otherwise looks like a biller no-result.
  It is safe for money (no hold is captured) but slower to diagnose.
- **Duplicate wire logic was avoided only for canonical helpers:** the three
  adapters share `BillerHttp` for URI validation, timeouts, JSON parsing and
  safe text, but each keeps its own outcome mapping. That duplication is
  deliberate because ElectroCo, AquaCo and TopUpNet use different status
  vocabularies; pushing them into one generic mapper would hide provider
  semantics.
- **Signing is exact-string sensitive:** the ElectroCo v2 answer signs
  `METHOD + "\n" + rawPath + "\n" + body` with HMAC-SHA256 and lowercase hex.
  Any future proxy or JSON re-serialization that changes the raw body would
  break signatures. The contract test verifies the canonical signature and
  that a tampered signature yields `NO_FINAL_RESULT`; this constraint must be
  kept when changing HTTP clients.
- **Default inquiry path correction (PR #64, `bff7178`):** after the
  adapters existed, the Payment module's bill-inquiry path still served a
  fixed fixture quote. Commit `1d8d63e` (merged in `bff7178`) added
  `BillerPortInquiryAdapter` as the default, returned `currency=EGP` and
  agent target validation, made the fixture explicit test opt-in
  (`paylink.billers.inquiry.fixture-enabled=true`), and failed closed with
  `503 BILLER_UNAVAILABLE` without persisting when no bill quote is produced.
  Contract-tested adapters are not proven until every production path uses
  them.
- **Amount handling correction:** `request.billAmount().movePointRight(2)
  .longValueExact()` rejects non-whole piasters instead of silently rounding;
  incoming piasters must be integral and positive. The adapter test covers a
  non-integer amount and a wrong signature. Money remains exact `BigDecimal`
  scale 2 at module boundaries.

## Final code and tests

Public port and normalized DTOs live in
`src/main/java/com/paylink/integration/api/`; the adapter contract and
implementations live in
`src/main/java/com/paylink/integration/infrastructure/`:

- [BillerPort.java](https://github.com/NOT-Kimo/PayLink_Project/blob/09ac45f/src/main/java/com/paylink/integration/api/BillerPort.java)
  exposes `inquire`, `submit` and `queryStatus` using normalized requests.
- [BillerAdapter.java](https://github.com/NOT-Kimo/PayLink_Project/blob/09ac45f/src/main/java/com/paylink/integration/infrastructure/BillerAdapter.java)
  adds the configured `billerCode()` identity.
- [BillerAdapterRegistry.java](https://github.com/NOT-Kimo/PayLink_Project/blob/09ac45f/src/main/java/com/paylink/integration/infrastructure/BillerAdapterRegistry.java)
  is the `@Primary` `BillerPort`: case-insensitive lookup by biller code,
  duplicate-code rejection and `BILLER_NOT_CONFIGURED` for unknown codes.
- [ElectroCoAdapter.java](https://github.com/NOT-Kimo/PayLink_Project/blob/057043e/src/main/java/com/paylink/integration/infrastructure/ElectroCoAdapter.java)
  implements signed v2 REST/JSON: `/v2/inquiries`, `/v2/payments`,
  `/v2/payments/{ref}`, `amountPiasters` conversion and HMAC-SHA256
  `X-ElectroCo-Signature`.
- [AquaCoAdapter.java](https://github.com/NOT-Kimo/PayLink_Project/blob/09ac45f/src/main/java/com/paylink/integration/infrastructure/AquaCoAdapter.java)
  builds SOAP-style XML, escapes values, parses responses with DOCTYPE
  disabled and maps `OVER_BILL` to `AMOUNT_EXCEEDS_BILL`.
- [TopUpNetAdapter.java](https://github.com/NOT-Kimo/PayLink_Project/blob/09ac45f/src/main/java/com/paylink/integration/infrastructure/TopUpNetAdapter.java)
  sends REST/JSON top-ups with the callback URL, maps `ACCEPTED` as a
  non-final acknowledgement and queries status without resubmitting.
- [application.yml](../../src/main/resources/application.yml) supplies
  `paylink.integration.deadline` and per-biller codes/base URLs/secrets via
  environment overrides.

Representative final code from `ElectroCoAdapter` (signing and integer
piaster conversion):

```java
private String signature(String method, String path, String body) {
  Mac mac = Mac.getInstance("HmacSHA256");
  mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
  byte[] canonical = (method + "\n" + path + "\n" + body).getBytes(StandardCharsets.UTF_8);
  return HexFormat.of().formatHex(mac.doFinal(canonical));
}

long piasters;
try {
  piasters = request.billAmount().movePointRight(2).longValueExact();
} catch (ArithmeticException notWholePiasters) {
  return BillerResult.noFinalResult(
      "INVALID_INPUT", "The bill amount is not a whole number of piasters.");
}

private static BillerResult refusal(String providerCode) {
  if ("OVER_BILL".equals(providerCode)) {
    return BillerResult.refused("AMOUNT_EXCEEDS_BILL", "Payment exceeds the bill amount.");
  }
  return BillerResult.refused("PROVIDER_DECLINED", "AquaCo refused the payment.");
}
```

Tests and evidence:

- [BillerContractTest.java](../../src/test/java/com/paylink/integration/BillerContractTest.java):
  6 cases (provider normality, `OVER_BILL` mapping, async TopUpNet, failed
  status, elapsed deadline and unknown biller), green on `09ac45f` and
  updated for v2 in `057043e`.
- [ElectroCoV2ContractTest.java](../../src/test/java/com/paylink/integration/ElectroCoV2ContractTest.java):
  4 cases for signed inquiry/payment/status, exact piasters, non-integer
  rejection and wrong-signature handling.
- [TopUpCallbackEndToEndTest.java](../../src/test/java/com/paylink/integration/TopUpCallbackEndToEndTest.java):
  1 end-to-end case proving the TopUpNet callback route completes once and
  ignores a replay (HC6, green `0d59b97`).
- [Mock biller tests](../../mock-billers/README.md): TopUpNet mock 6/6,
  ElectroCo mock v1 3/3 and v2 6/6 on the recorded runs in `evidence.md`.
- [BillerInquiryIntegrationTest.java](../../src/test/java/com/paylink/payment/BillerInquiryIntegrationTest.java)
  (3 cases) and `BillInquiryUnavailableApiTest` (1 case), merged in `bff7178`:
  default inquiry calls the real normalized `BillerPort`, returns `EGP`, and
  returns `503 BILLER_UNAVAILABLE` without saving when no quote is produced.

## Pattern-to-folder map

The five required patterns and the folders that contain their real
implementations and tests:

| Pattern | Production folders / entry points | Main tests |
|---|---|---|
| Adapter | `src/main/java/com/paylink/integration/api/` (`BillerPort`, normalized DTOs); `src/main/java/com/paylink/integration/infrastructure/` (`BillerAdapter`, `BillerAdapterRegistry`, `ElectroCoAdapter`, `AquaCoAdapter`, `TopUpNetAdapter`, `BillerHttp`); `src/main/java/com/paylink/payment/infrastructure/BillerPortInquiryAdapter.java` | `src/test/java/com/paylink/integration/` (`BillerContractTest`, `ElectroCoV2ContractTest`, callback tests); `src/test/java/com/paylink/payment/BillerInquiryIntegrationTest.java`, `BillInquiryUnavailableApiTest.java` |
| State | `src/main/java/com/paylink/payment/domain/PaymentStateMachine.java`; `src/main/java/com/paylink/payment/domain/PaymentResolutionService.java`; `src/main/java/com/paylink/payment/infrastructure/JdbcPaymentStore.java` | `src/test/java/com/paylink/payment/PaymentStateMachineTest.java`, `PaymentResolutionTest.java`, `PaymentStatusApiTest.java` |
| Strategy | `src/main/java/com/paylink/fee/domain/FeeStrategy.java`, `FeeCalculator.java`; `src/main/java/com/paylink/fee/infrastructure/JpaFeeRuleStore.java` | `src/test/java/com/paylink/fee/FeeQuoteTest.java`, `FeeAdminApiTest.java` |
| Chain of Responsibility | `src/main/java/com/paylink/fraud/domain/FraudRuleChain.java`, `ConfiguredFraudRuleChain.java`, `FraudAdmissionService.java` | `src/test/java/com/paylink/fraud/FraudRuleChainTest.java`, `FraudAdmissionServiceIntegrationTest.java` |
| Observer | `src/main/java/com/paylink/notification/domain/PaymentOutcomeNotifier.java`; `src/main/java/com/paylink/notification/infrastructure/PaymentOutcomeListener.java`, `PaymentOutcomeBrokerListener.java`; `src/main/java/com/paylink/reconciliation/domain/SettlementFileReadyPublisher.java` | `src/test/java/com/paylink/notification/PaymentOutcomeNotifierTest.java`, `NotificationDeliveryTest.java`, `infrastructure/PaymentOutcomeListenerTest.java`, `infrastructure/PaymentOutcomeBrokerListenerTest.java` |
