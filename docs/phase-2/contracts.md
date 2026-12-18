# Phase 2 Integration Contracts

**Phase 2 implementation baseline.** Use these public interfaces and fixtures
when wiring the modules together. The [requirements](../requirements.md),
[recorded decisions](../requirements/open-questions.md), and
[payment lifecycle](../context/payment-lifecycle.md) govern business behavior.

## Shared conventions

- Put public ports and their DTOs in the owning module's `api` package. Other
  modules call ports using immutable DTOs; each module owns its tables and
  repositories. See the [database design](../design/database/README.md).
- Use `UUID` for internal IDs, opaque strings for public payment references,
  `Instant` for timestamps, and `LocalDate` for settlement dates. EGP money is
  scale-2 `BigDecimal` with `RoundingMode.HALF_UP` in Java and decimal strings
  such as `"352.50"` in JSON.
- The provider of each port supplies a synthetic fixture. Consumers start with
  fakes that match the contract and switch to the real provider when its PR lands.

## Public ports

DTOs carry values across module boundaries; JPA entities and biller wire formats
stay private.

### Karim — Accounts, wallet, audit, and replay

**`AccountAccessPort`** for Payments, Fraud, and Notifications:

```java
Optional<AccountAccess> findById(UUID accountId);
Optional<AccountAccess> lockCustomer(UUID customerId);
Optional<AccountContact> findContact(UUID accountId);
void applyVelocityBlock(UUID customerId, Instant blockedUntil, AuditContext audit);
```

`AccountAccess` includes account ID, optional wallet ID, role (`CUSTOMER`, `AGENT`,
`SUPPORT`, `ADMIN`), verification (`BASIC`, `VERIFIED`), status (`ACTIVE`,
`DISABLED`), and any effective restriction (source, reason code, optional expiry).
Each customer or agent wallet has one `WALLET_AVAILABLE` and one `WALLET_HELD`
ledger account; staff need no wallet by default. `lockCustomer` returns the
current customer snapshot and holds the lock until the caller's transaction ends.
`AccountContact` supplies available delivery addresses to Notifications:
account ID, email, optional phone, and optional push token registered through
`PUT /api/v1/me/push-token` (CUSTOMER only; the token is write-only, never
echoed, and stored in `accounts.push_token` from V14). Notifications map the
phone to SMS and the token to push.
K1 uses normalized, unique login email addresses and stores BCrypt hashes in
`accounts.password_hash`. Supply JWT signing keys and provisioned staff and
agent credentials through local configuration.
Protected requests must check current account status and restrictions even when
the JWT is still valid. Velocity expiry does not clear a manual block or enable
a disabled account. Background payment resolution continues during a block.

**`WalletPort`** for Payments and Support:

```java
ReserveResult reserve(UUID paymentId, UUID walletId, BigDecimal total, AuditContext audit);
CaptureResult capture(UUID paymentId, UUID billerId, BigDecimal billAmount, BigDecimal fee,
    Optional<AgentCommission> commission, AuditContext audit);
ReleaseResult release(UUID paymentId, AuditContext audit);
List<JournalSummary> ledgerByPayment(UUID paymentId);
```

- `reserve` returns the hold and journal IDs, or `INSUFFICIENT_FUNDS` with no
  posting. Customer and agent-assisted payments both reserve from the customer's
  wallet. `capture` consumes the hold and returns the capture and optional
  commission journal IDs. `AgentCommission` carries the agent account ID and
  snapshotted amount. Wallet posts a commission credit only for a positive amount.
  `release` returns the release journal ID, using the reason in `audit`.
- Admission locks the customer first, then the funding wallet, and reads the
  ledger-derived balance after locking. Resolution locks the payment first, then
  all touched wallets in a consistent ID order. Money writes join the caller's
  transaction; make biller calls after the hold transaction commits.
- Wallet postings use stable keys per payment and operation. Identical retries
  return the same journal IDs; a conflicting amount or resolution posts nothing.
  Journal changes and audit commit together. `ledgerByPayment` returns immutable
  journal IDs, operation types, and posting timestamps for Support.
- An agent cash top-up debits system `TOPUP_CLEARING`, credits the customer's
  `WALLET_AVAILABLE` ledger account, and records the agent as the initiator.

**`AuditPort`** and **`IdempotencyPort`** are shared providers owned by Karim:

```java
void append(AuditEvent event);
ClaimResult claim(UUID initiatorAccountId, String operation, String key, String requestHash);
void finish(UUID claimId, SavedResponse response, Optional<FinancialSubject> subject);
```

`AuditContext` carries actor type, actor account ID when applicable, reason, and
correlation ID. `AuditEvent` adds action, subject type/ID, optional journal ID,
and redacted changes. Audit stores the occurrence time and joins the caller's
transaction so a rolled-back change leaves no success audit record.

`claim` returns `NEW` (claim ID), `REPLAY` (saved HTTP status and JSON body), or
`CONFLICT`. Scope the key to initiator and operation. Hash the canonical intent
(target, normalized inputs/amount, or quote ID) before side effects. Exclude
credentials and mutable price rules. Claim and finish in the same short database
transaction as the protected write; a concurrent same-intent request waits for
the first saved response. `FinancialSubject` links the claim to the recorded
payment or top-up when there is one. Replays do not rewrite the response, post
money, or count toward velocity.

**`AuditQueryPort`** backs the admin audit search:

```java
List<AuditRecord> search(AuditSearch search);
```

`AuditSearch` filters by actor account, action, subject type/ID, correlation ID,
and an inclusive `from` / exclusive `to` time range, with a `limit` from 1 to
200. Results are newest first. `GET /api/v1/admin/audit-events` is Admin-only
and returns identifiers and reasons; it never returns stored metadata,
credentials, or sensitive inputs.

### Alaa — Catalog and biller integration

```java
CatalogResolution resolveActive(String billerCode, String serviceCode, Map<String, String> inputs);
Optional<ServiceIdentity> findService(UUID serviceId);

BillerInquiryResult inquire(BillerInquiry request);
BillerResult submit(BillerSubmission request);
BillerResult queryStatus(BillerStatusQuery request);
```

- `CatalogPort.resolveActive` returns the biller and service UUIDs, codes,
  normalized inputs, and amount bounds, or `NOT_FOUND`, `INACTIVE`, or
  `INVALID_INPUT`. `findService` resolves recorded service IDs for historical
  reads and in-flight payments, including after a service is disabled.
- The Java success status is `RESOLVED`; its `ServiceIdentity` holds both UUIDs,
  the canonical codes and inclusive EGP bounds. Biller/service codes are
  case-insensitive on lookup. Input keys are the configured field codes;
  string values are trimmed without changing leading zeros, and decimal
  amount fields are normalized to two places and checked against service
  bounds. Reject missing required fields and unexpected keys.
- `BillerPort` uses the catalog codes and normalized inputs. Inquiry returns the
  bill amount and biller reference when known. Submit sends the bill principal
  and a stable PayLink payment reference. Status queries use that same reference
  and the biller reference when available. Replies carry normalized outcomes
  (`CONFIRMED`, `REFUSED`, `ACCEPTED`, `NO_FINAL_RESULT`), a biller reference, and
  a safe reason code/message where available. `ACCEPTED` is an acknowledgement;
  it leaves the payment `SentToBiller` until a final result or timeout. Retries
  query status using the original reference. ElectroCo v2 mapping and signing
  stay in its adapter.

**V3 catalog fixture** for Payments and Fees (all three use `5.00`–`10000.00` EGP):

| Biller / service | Biller ID | Service ID | Example normalized inputs |
|---|---|---|---|
| `ELECTROCO` / `ELECTRICITY` | `00000000-0000-0000-0000-000000000011` | `00000000-0000-0000-0000-000000000001` | `{"meter_number":"1000000001"}` |
| `AQUACO` / `WATER` | `00000000-0000-0000-0000-000000000012` | `00000000-0000-0000-0000-000000000002` | `{"customer_number":"2000000001"}` |
| `TOPUPNET` / `TOPUP` | `00000000-0000-0000-0000-000000000013` | `00000000-0000-0000-0000-000000000003` | `{"phone_number":"01000000001","topup_amount":"50.00"}` |

The versioned seed rows are the initial database configuration; subsequent
catalog changes use the admin routes. Browse as a Customer or Agent with
`GET /api/v1/billers` and `GET /api/v1/billers/{billerCode}/services`. An Admin
creates and edits billers with `POST /api/v1/admin/billers` and
`PATCH /api/v1/admin/billers/{billerCode}`; the matching service routes are
`POST /api/v1/admin/billers/{billerCode}/services` and
`PATCH /api/v1/admin/billers/{billerCode}/services/{serviceCode}`. Set
`status` to `DISABLED` to remove an entry from browse and active resolution.
The shared authentication layer supplies the account UUID as the servlet
principal and the caller's role. Admin changes accept an optional `reason`
and `X-Correlation-Id` for the audit record. Valid admin writes return
`503 CATALOG_AUDIT_UNAVAILABLE` until the shared V4 audit adapter is wired.

### Mariam ElSayed — Payment resolution and settlement lookup

```java
ResolutionResult resolve(String billerCode, String paymentReference, FinalOutcome outcome,
    ResolutionSource source, String sourceKey, Optional<FailureReason> failure);
List<PaymentSnapshot> listForSettlement(String billerCode, LocalDate settlementDate);
```

- `PaymentResultPort.resolve` takes `CONFIRMED` or `REFUSED` from `CALLBACK`,
  `STATUS_QUERY`, or `SETTLEMENT` (a valid file). The source key identifies the
  result for replay detection. Return `APPLIED`, `DUPLICATE`, `CONFLICT`, or
  `NOT_FOUND`. Payment owns transition history and serializes resolution with
  wallet posting. Timeout moves the payment to `Unknown` and keeps the hold.
  Query exhaustion also keeps it. Only a valid, complete settlement file covering
  the payment may establish its absence as failure.
- `PaymentLookupPort` supplies immutable settlement snapshots with payment
  reference, biller reference when known, bill principal, currency, and state.
  Reconciliation compares principal and reports contradictions with a final
  local outcome rather than reversing it. Use the approved CSV in
  [decision 9](../requirements/open-questions.md) for file import.

### Mariam Azzam — Pricing and delivery history

```java
FeeQuote quote(UUID serviceId, String billerCode, BigDecimal principal, boolean agentAssisted,
    Instant pricedAt);
List<DeliverySummary> byPayment(String paymentReference);
```

- `FeeQuotePort` returns fee, total, ordinary fee rule ID, optional promotion
  rule ID, and the applicable commission rate and amount for agent-assisted
  payments. Payment stores the applied quote; Wallet performs the posting.
- `NotificationReadPort` returns channel, delivery status (`PENDING`, `SENT`,
  `UNDELIVERED`), attempt count, and delivery timestamps for Support. Delivery
  failures and retries do not change the payment.

## HTTP conventions and replay fixture

Business routes start at `/api/v1`. Payment and top-up POSTs require
`Idempotency-Key`. The error body has `code` and `message`; recorded payment
rejections also include `paymentReference`. An admitted payment that is still
processing can return `202`; its status endpoint reports the current state.
Support reads one payment with history, wallet journals and notification
delivery state through `GET /api/v1/support/payments/{reference}` (SUPPORT
role only; 401/403/404 as below).

`POST /api/v1/bill-inquiries` returns `currency` (`EGP`) with the quoted
amounts. A customer inquires for their own account; sending another account's
`customerId` gets `403 FORBIDDEN`. An agent must send `customerId` for the
target customer (`400 VALIDATION_ERROR` when missing); the target must be an
existing, active, unrestricted `CUSTOMER` (`404 NOT_FOUND` or
`403 ACCOUNT_BLOCKED` otherwise), and the saved quote records that customer
plus the agent as initiator. Real normalized `BillerPort` adapters serve
inquiries by default and return `503 BILLER_UNAVAILABLE` when no bill quote is
produced; the fixed fixture is opt-in for tests through
`paylink.billers.inquiry.fixture-enabled=true`.

`POST /api/v1/agent/customers/{customerId}/payments` admits an agent-assisted
payment for a target customer and is `AGENT`-only (`401 UNAUTHENTICATED`
without a valid token, `403 FORBIDDEN` for a customer or other role). The body
carries `quoteId` and `Idempotency-Key` is required. The quote must belong to
`{customerId}` and must have been created by the calling agent; otherwise the
route returns `404 NOT_FOUND`. Admission re-prices with
`FeeQuotePort.quote(..., agentAssisted=true, ...)`; an expired quote or a
changed fee/total returns `409 REQUOTE_REQUIRED`. The payment keeps
`customer_account_id` as the target customer and reserves from the customer's
wallet, while `initiated_by_account_id`, the `PAYMENT_INITIATED` and
`FUNDS_HELD`/rejection history rows and audit actor are the agent
(`actor_type = AGENT`). The fresh agent commission rate and amount are
snapshotted on the payment (`commission_agent_account_id`, `commission_rate`,
`commission_amount`); the existing confirmed-resolution capture credits that
snapshotted commission to the agent once. Fraud and velocity checks run
against the target customer, so agent-assisted attempts count toward the
customer's limits. The idempotency key is scoped to the agent account; replays
return the saved status and body, and the same key with a different quote
returns `409 IDEMPOTENCY_CONFLICT`. The initiating agent can read
`GET /api/v1/payments/{reference}`; other agents get `403 FORBIDDEN`.

| HTTP | Error code | Meaning |
|---|---|---|
| `400` | `VALIDATION_ERROR` | Invalid input or missing required idempotency key. |
| `401` | `UNAUTHENTICATED` | Missing or invalid authentication. |
| `403` | `FORBIDDEN`, `ACCOUNT_BLOCKED` | Role, ownership, or account restriction. |
| `404` | `NOT_FOUND` | Resource does not exist. |
| `409` | `IDEMPOTENCY_CONFLICT`, `REQUOTE_REQUIRED` | Key reused for a different intent, or quote expired or price changed. Other resource conflicts also use `409`. |
| `422` | `TOPUP_DECLINED` | The simulated card provider declined the top-up. |

For `POST /api/v1/wallet/topups/card`, a customer sends `Idempotency-Key: demo-01`
with this synthetic request:

```json
{
  "amount": "500.00",
  "paymentToken": "demo-approved"
}
```

The successful `201` body is saved, and a replay by that customer returns the
same status and body with one wallet credit:

```json
{
  "topUpId": "00000000-0000-4000-8000-000000000010",
  "status": "COMPLETED",
  "amount": "500.00"
}
```

With the same key and amount `"501.00"`, return `409` and post nothing:

```json
{
  "code": "IDEMPOTENCY_CONFLICT",
  "message": "This idempotency key was already used for a different request."
}
```

For the payment fixture, fund a synthetic customer with `500.00` EGP. Reserving
`350.00` principal plus `2.50` fee leaves `147.50` available and `352.50` held.
On confirmation, capture leaves `147.50` available and `0.00` held. On the
alternative confirmed-failure path, release restores `500.00` and `0.00`.

## Events and fixtures

Both stages keep the PostgreSQL-backed modular monolith. Stage A delivers in-app
events after commit. In Stage B, write the outbox row in the transaction that
records the outcome or file, then publish with confirmation to RabbitMQ exchange
`paylink.events`. Preserve `eventId` across retries. Consumers deduplicate by
event ID and commit their effects before acknowledging the message.

`PaymentOutcome.v1` (`payment.outcome.v1`) reports `COMPLETED` or `FAILED`
after resolution. A failure event includes a safe reason; it represents the
confirmed biller failure even if the payment has already moved to `Refunded`.
There is no final outcome event for `Unknown`.

```json
{
  "eventId": "00000000-0000-4000-8000-000000000101",
  "type": "PaymentOutcome",
  "schemaVersion": 1,
  "occurredAt": "2026-12-08T14:00:00Z",
  "correlationId": "demo-payment-2",
  "payload": {
    "paymentReference": "PL-DEMO-0002",
    "recipientAccountId": "00000000-0000-4000-8000-000000000001",
    "billerCode": "AQUACO",
    "billAmount": "350.00",
    "outcome": "FAILED",
    "reasonCode": "AMOUNT_EXCEEDS_BILL",
    "message": "Payment exceeds the bill amount."
  }
}
```

`SettlementFileReady.v1` (`settlement.file-ready.v1`) identifies a validated,
stored file. Reconciliation reads its rows using `fileId`.

```json
{
  "eventId": "00000000-0000-4000-8000-000000000102",
  "type": "SettlementFileReady",
  "schemaVersion": 1,
  "occurredAt": "2026-12-09T01:00:00Z",
  "correlationId": "demo-settlement-1",
  "payload": {
    "fileId": "00000000-0000-4000-8000-000000000201",
    "billerCode": "AQUACO",
    "settlementDate": "2026-12-08"
  }
}
```

## Migration handoff

Keep the applied V1 baseline immutable. Merge in version order and verify on
PostgreSQL both from an empty database and from one with V1 applied.

| Version | Owner | Scope |
|---|---|---|
| V2 | Karim | Accounts (including `accounts.password_hash`), wallets, ledger accounts. |
| V3 | Alaa | Billers, services, required fields. |
| V4 | Karim | Top-ups, ledger journals and entries, holds, shared audit, shared idempotency. |
| V5 | Mariam Azzam | Fee rules and tiers. |
| V6 | Mariam ElSayed | Limit policies. |
| V7 | Mariam ElSayed | Inquiries, payments, state history. |
| V8 | Karim | Deferred cross-module foreign keys after the referenced tables exist, including payment/ledger links. |
| V9 | Alaa | Biller attempts and callback events. |
| V10 | Mariam Azzam | Notifications. |
| V11 | Alaa | Settlement files, rows, and discrepancies. |
| V12 | Mariam ElSayed | Stage B outbox after the in-app baseline. |
| V13 | Karim | K2 audit indexes and removal of the redundant idempotency lookup index. |
| V14 | Mariam Azzam | Optional customer push token for real push destinations. |

The contracts and fixtures come first. K1 delivers V2 before Alaa's V3;
coordinate Security/JWT dependencies with Mariam Azzam. K1's audited
verification and block/unblock operations depend on the V4 audit provider.

## Agreed decisions

| Topic | Decision | Owners |
|---|---|---|
| Quote validity | Configurable five minutes; bind to customer, service, and normalized inputs. Requote on expiry or price change. Recheck service and limits at payment time. | ElSayed, Alaa, Azzam |
| Daily-limit basis | Cairo calendar day (`Africa/Cairo`); count bill principal for active holds and completed payments on the original payment day. Exclude released holds and check atomically with reservation. | ElSayed, Karim |
| Event transport | In-app delivery after commit first, then RabbitMQ with a PostgreSQL outbox. Record the V12 infrastructure table in the event-evolution ADR before broker wiring. | ElSayed, Azzam |
| K1 registration phone | Public signup requires a valid Egyptian mobile number. Duplicate email or phone returns `409`. | Karim, Azzam |

The shared Java ports and fixtures live in `com.paylink.wallet.api`:
`AuditEvent`, `AuditPort`, `AuditQueryPort`, `AuditSearch`, `AuditRecord`,
`IdempotencyPort`, `ClaimResult`, `SavedResponse` and `FinancialSubject`. The
JDBC adapters live in `com.paylink.wallet.infrastructure` (`JdbcAuditAdapter`,
`JdbcAuditQueryAdapter`, `JdbcIdempotencyAdapter`).
