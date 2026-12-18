# ADR 0004: One Owner per Table and Ports for Shared Data

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision source:** K6 (ownership and rollback evidence) in the local Phase 2
  plan, and the ownership rules in
  [ADR 0001](0001-database-table-consolidation.md),
  [ADR 0002](0002-architecture-style.md) and
  [ADR 0003](0003-module-communication.md).

## Context

PayLink is one Spring Boot modular monolith with one PostgreSQL database and
eight business modules. The physical schema has 24 business tables plus the
V12 `outbox_events` infrastructure table owned by `com.paylink.events` (outside
the 24-table design; see [ADR 0005](0005-broker-evolution.md)). Several tables
reference rows owned by another module: for example, ledger journals and holds
reference payments, and `ledger_accounts` references billers.

Those references are needed for integrity and for one atomic money transaction.
They also create a risk: a class in one module could query or update another
module's tables directly and appear to work in a small test while bypassing the
owner's locking, ledger, idempotency and audit rules. This ADR records who owns
each table, where the transaction boundary is, and which lock order callers
must follow.

## Options considered

| Aspect | Option 1: one owner per table through public ports (chosen) | Option 2: shared writes and direct cross-module table access |
|---|---|---|
| Who may write a table | Exactly one module owns the table and its persistence rules; other modules call that module's `api` port. | Any module may write shared tables directly when convenient. |
| Money invariants | The owning module enforces locking, ledger-derived balances, balanced journals, idempotency and audit in one place. | Each writer must repeat or bypass those rules; one missing audit or balance read can corrupt the ledger. |
| Transaction atomicity | The caller starts one local PostgreSQL transaction and calls owning ports that join it. | Atomicity still works in one database, but only if every writer remembers the same transaction and lock order. |
| Schema evolution | A table change is owned by one module and reaches others through a port contract. | A schema change can break every module that wrote the table. |
| Module extraction later | Public ports and DTOs are the seam for a later service split. | Direct SQL joins and writes make extraction expensive. |
| Tests | The owner tests its real PostgreSQL invariants; consumers use contract fakes or real ports. | Tests can pass while bypassing the owner's invariants, so failures appear only under concurrency or rollback. |
| Main cost | Explicit DTOs/adapters and coordinated port changes. | Less code for a quick query, much higher correctness and coupling risk. |

Option 2 is rejected. A physical foreign key is an integrity constraint, not
permission for another module to read or write the referenced table.

## Decision

Use **Option 1: one owner per table**, with shared cross-cutting data exposed
through public ports.

### Table ownership map (current implementation)

| Owner module | Tables it writes | Notes |
|---|---|---|
| Accounts & Wallet (`com.paylink.wallet`) | `accounts`, `wallets`, `ledger_accounts`, `ledger_transactions`, `ledger_entries`, `wallet_holds`, `wallet_topups` | Owns ledger posting, holds, top-ups, blocking state and account provisioning. |
| Accounts & Wallet shared providers | `audit_events`, `idempotency_records` | Physical persistence lives in `JdbcAuditAdapter` and `JdbcIdempotencyAdapter`; other modules reach them through `AuditPort` and `IdempotencyPort`, never direct SQL. |
| Biller Catalog (`com.paylink.biller`) | `billers`, `biller_services`, `service_input_fields` | Owns biller/service configuration and admin audit through the catalog port. |
| Payment Processing (`com.paylink.payment`) | `bill_inquiries`, `payments`, `payment_status_history` | Owns quote, payment state and history; also writes `biller_attempts` for dispatch/resolution attempts (see known exception). |
| Biller Integration (`com.paylink.integration`) | `callback_events` | Owns callback event deduplication; the ER inventory groups `biller_attempts` here, but the current payment store writes it. |
| Fees & Commissions (`com.paylink.fee`) | `fee_rules`, `fee_tiers` | Owns fee/promotion configuration. |
| Fraud Checks (`com.paylink.fraud`) | `limit_policies` | Reads account restrictions and usage through ports; writes only its policy table. |
| Notifications (`com.paylink.notification`) | `notifications` | Owns rendered messages and delivery state. |
| Reconciliation (`com.paylink.reconciliation`) | `settlement_files`, `settlement_records`, `reconciliation_discrepancies` | Owns settlement import and reports. |

### Known exceptions and follow-ups

The decision applies to new code. Existing boundary leaks found while preparing
this ADR are recorded honestly rather than hidden:

1. `JdbcPaymentStore` writes `biller_attempts` for dispatch and resolution,
   while the ER inventory groups `biller_attempts` under Biller Integration.
   Either Biller Integration should publish an attempt port used by Payment, or
   ownership should be reassigned explicitly in a later migration/design change.
2. `JdbcSettlementStore.findReports` and `countReports` join `billers` directly
   to resolve a biller code for report output. This is a read-only leak; the
   proper path is a `CatalogPort` lookup or a report-owned snapshot.
3. `audit_events` and `idempotency_records` are shared provider tables. They are
   written only by the wallet adapters and are not free-for-all shared tables.

No production code is changed by this ADR; the exceptions are follow-up work.

## Money transaction boundary

All money changes and their payment/top-up, history, hold, ledger, audit and
idempotency rows commit or roll back in **one local PostgreSQL transaction**:

- **Payment admission** (`PaymentAdmissionService.admit`): claim the idempotency
  key, revalidate and reprice the quote through `CatalogPort` and
  `FeeQuotePort`, run fraud checks (locking the customer through
  `AccountAccessPort`), insert the payment and history, call
  `WalletPort.reserve` (which locks the funding wallet and posts the hold,
  journal, entries and `HOLD_RESERVED` audit), finish the idempotency claim and
  save the response. The `PaymentAdmittedEvent` is published for an
  `AFTER_COMMIT` listener; the biller HTTP call happens after commit, outside
  the money transaction.
- **Payment resolution** (`PaymentResolutionService.resolve`): lock the payment
  by reference, check replay/conflict, call `WalletPort.capture` or `release`
  (which posts the capture/commission or release journal, updates the hold and
  appends audit), update payment state/history and record the resolution
  attempt in the same transaction. Callbacks and status queries call this
  resolver; no biller network call runs inside the transaction.
- **Top-up** (`TopUpService`): claim the idempotency key, post the top-up row,
  journal, entries and audit, finish the claim with the saved response and
  commit together. A declined card top-up stores only the replayable `422`
  outcome and posts no money.

A port that changes money requires the caller's transaction
(`Propagation.MANDATORY` on the wallet store, enforced by
`WalletPostingService.requireCallerTransaction`). A caller transaction rollback
therefore leaves no partial hold, journal, entry, top-up, audit or saved
response.

## Lock order

Callers must acquire locks in this order and read balances only after locking:

1. **Admission:** idempotency claim/unique insert, then customer row
   (`AccountAccessPort.lockCustomer`, `PESSIMISTIC_WRITE`), then funding wallet
   row (`SELECT ... FOR UPDATE`), then check the ledger-derived available
   balance and insert the hold/journal. The customer lock is taken before the
   wallet lock.
2. **Resolution:** payment row (`SELECT ... FOR UPDATE` by reference), then the
   hold's funding wallet row (`FOR UPDATE`), then the hold row (`FOR UPDATE`),
   then journals/entries/audit. The commission credit resolves the agent wallet
   by owner account for the credit entry; it does not take a second wallet row
   lock.
3. **Top-up:** target customer/account row (`PESSIMISTIC_WRITE`), then target
   wallet row (`PESSIMISTIC_WRITE`), then the top-up, journal, entries and
   audit.

Why this choice:

- Reading the available balance after locking the wallet serializes two
  concurrent admissions for the same wallet. The loser sees the winner's hold
  and returns `INSUFFICIENT_FUNDS` instead of creating a negative balance.
- Always taking customer/account before wallet, and payment before wallet/hold,
  gives concurrent admission, resolution and top-up paths a consistent order
  and avoids lock-order deadlocks.
- The wallet row lock protects the hold decision; the hold row lock protects
  capture/release state. Ledger balances remain derived from `ledger_entries`,
  never from a mutable wallet balance column.

## Physical foreign keys versus repository ownership

The physical foreign keys enforce referential integrity and restrictive
deletion, not business ownership:

- V7 creates `payments.commission_transaction_id` referencing
  `ledger_transactions.id`.
- V8 adds five validated `ON DELETE RESTRICT` foreign keys:
  `ledger_accounts.biller_id -> billers.id`,
  `ledger_transactions.payment_id -> payments.id`,
  `wallet_holds.payment_id -> payments.id`,
  `idempotency_records.payment_id -> payments.id`, and
  `idempotency_records.topup_id -> wallet_topups.id`.

`LedgerPaymentForeignKeyMigrationTest` (16 cases) proves orphan inserts and
updates fail with SQLSTATE `23503`, valid and null optional references are
accepted, and referenced billers/payments/top-ups cannot be deleted. It also
proves fresh V1–V10 migration order and V1/V7 upgrade validation.

Physical keys do **not** mean one module may query another module's tables:
`WalletPort`, `AccountAccessPort`, `AuditPort`, `IdempotencyPort`,
`CatalogPort`, `FeeQuotePort`, `PaymentUsagePort` and `PaymentResultPort` are
the only business interaction path. A foreign key lets the database reject an
orphan row; it does not make a direct cross-module write safe.

## Tested failure behavior

These real PostgreSQL tests support the decision:

- `WalletAuditRollbackIntegrationTest` (5 cases, K5 evidence): injects real
  audit-insert failures during reserve, top-up, capture/commission and release
  paths; proves the money rows, holds, journals, entries, top-up rows and
  idempotency claims roll back together and safe retry/replay works.
- `AuditCompletenessIntegrationTest`: measures **7/7 money movements** and
  **5/5 sampled admin changes** audited at **100.00%**, checks exact audit row
  counts and confirms negative controls detect missing or corrupted audit rows.
- `Hc4ConcurrentPaymentAcceptanceTest` (1 case): two simultaneous `352.50`
  payments from a `500.00` wallet produce one held winner, one persisted
  `422` `Rejected` loser, `147.50` available / `352.50` held while pending, one
  capture and no negative balance or duplicate journal.
- `WalletReservePortIntegrationTest` (8 cases): replay, conflicting amount,
  insufficient funds, caller-transaction requirement, rollback and two
  concurrent reservations competing for one wallet.
- K6 migration run on 2026-12-18 with Java 21: **42 tests passed** across
  `LedgerPaymentForeignKeyMigrationTest`, `PaymentMigrationTest`,
  `FeeAdminApiTest` and `NotificationStoreIntegrationTest`; fresh V1–V10 and
  separate V1/V6/V7 upgrade paths validated and repeat migrate applied zero
  changes.

## Consequences and trade-offs

- **Positive:** one module can enforce money and audit invariants; a failed
  write rolls back the whole business operation; concurrent admissions cannot
  overspend; ports provide a clean seam for a later service extraction; tests
  exercise real PostgreSQL constraints and locks.
- **Negative:** every cross-module call needs explicit DTO/port code; a port
  change requires coordinated updates; migrations still need version-order
  coordination because all modules share one database and one Flyway history;
  the two known boundary exceptions above need cleanup; the agent commission
  credit does not lock the agent wallet row separately and relies on the
  additive ledger model; direct reporting joins must be replaced by ports when
  modules are extracted.
- **Rollback implication:** because money rows are not cascade-deleted and
  migrations are forward-only, a deployment that adds a breaking schema change
  needs an explicit backup/restore plan. The K6 rehearsal found no schema change
  between the previous and candidate commits (both V1–V10), so the previous
  application ran against the same volume and schema after rollback.
