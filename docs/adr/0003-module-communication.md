# ADR 0003: Modules Communicate Through Public Ports and Immutable DTOs

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision source:** Phase 2 architecture requirement in the
  [brief](../brief.md) (section 4.2), the shared contracts in
  [contracts.md](../phase-2/contracts.md), and the module boundary rule in
  [ADR 0001](0001-database-table-consolidation.md). This ADR records the
  communication rule already used in the repository.

## Context

PayLink has eight business modules: Accounts & Wallet, Biller Catalog, Payment
Processing, Biller Integration, Fees & Commissions, Notifications, Fraud Checks
and Reconciliation. They share a PostgreSQL database and several physical
foreign keys (for example V8 links ledger transactions, holds and idempotency
records to payments). Sharing a database makes direct table reads tempting:
a class could query another module's repository and appear to work in a small
test.

That shortcut would bypass the owning module's invariants. Only Accounts &
Wallet knows how to lock a wallet, derive a balance from ledger entries and
post a hold, capture, release or commission. Replay, audit and idempotency
rules belong to the wallet module. Fraud must not write payment or wallet
tables directly. A direct read would also make later service extraction or
schema changes unsafe.

## Options considered

1. **Public ports and immutable DTOs (chosen).** The owning module publishes
   interfaces and value types in its `api` package; other modules depend only
   on those types. The owner supplies an implementation in `infrastructure`.
   Calls that change money join the caller's transaction through the port, and
   the caller uses the agreed lock order.
2. **Shared repositories or direct table access (rejected).** This is quick
   for a new query and avoids DTO mapping, but it couples every caller to
   another module's schema, invites bypassing locking and ledger rules, makes
   audit/idempotency easy to forget, and turns a database migration into a
   cross-module breaking change. Physical foreign keys are integrity
   constraints only, not permission to read or write another owner's tables.
3. **HTTP or RPC calls between modules inside the monolith (not chosen for
   Phase 2).** This gives a hard network boundary and language-independent
   contracts, but introduces serialization, latency, discovery and partial
   failure for operations that currently need one local transaction. It can
   become relevant if a module is extracted later.

## Decision

Use option 1 for all module-to-module business interactions.

Examples already in the code:

- Payment admission (merged via PR #33, merge commit `5f2c032`) uses
  `CatalogPort`, `FeeQuotePort`, `FraudAdmissionService`, `AccountAccessPort`,
  `WalletPort` and `IdempotencyPort`; it does not read another module's
  tables.
- `FraudAdmissionService` receives usage through `PaymentUsagePort`, whose
  JDBC implementation stays in Payment Processing, and requests a velocity
  block through `AccountAccessPort`.
- Bill inquiry uses `CatalogPort` and `FeeQuotePort` and stores its own quote.
- The TopUpNet callback path uses `PaymentResultPort` and `CatalogPort`; the
  reconciliation service uses `CatalogPort`, `PaymentLookupPort` and
  `PaymentResultPort`.
- `CatalogAuditAdapter` implements the catalog's internal audit port using the
  shared `AuditPort` from Accounts & Wallet.

The interface, DTO ownership and method shapes are recorded in
[contracts.md](../phase-2/contracts.md). The public API packages are the only
allowed compile-time dependency between modules. A module's `infrastructure`
adapter may call another module's public port, but never its repository.

## Consequences and limits

- **Positive:** each module can enforce locking, ledger and idempotency rules
  in one place; unit and integration tests can substitute a contract fake; a
  later module extraction has a clear seam; fraud and notifications cannot
  accidentally write money tables.
- **Negative:** every boundary call needs an explicit DTO and adapter; port
  changes require coordinated updates; a transaction that spans ports must
  follow the documented lock order to avoid deadlocks.
- **Current status:** Payment Processing supplies production
  `PaymentResultPort` and `PaymentLookupPort` implementations. The TopUpNet
  callback route (`paylink.integration.callbacks.enabled=true`) and V11
  reconciliation (`paylink.reconciliation.persistence-enabled=true`) are active
  by default. `TopUpCallbackEndToEndTest` proves the callback path with
  production wiring and PostgreSQL. Support reads (PR #63), the production
  `PaymentOutcome.v1` publisher (PR #67), and the Stage B V12 outbox relay and
  broker consumers (PR #73) are merged; Compose enables the relay and
  consumers, while Stage A remains the non-Compose fallback (see
  [ADR 0005](0005-broker-evolution.md)).
- Events are the asynchronous extension of this rule: consumers receive an
  immutable event envelope and call public ports for any effects. Stage B
  delivery is described in [ADR 0005](0005-broker-evolution.md).
