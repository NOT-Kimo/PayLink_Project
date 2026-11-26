# ADR 0001: Consolidate the Target ER Design to 24 Tables

- **Status:** Accepted for the design deliverable; implementation remains pending
- **Date:** 2026-11-24
- **Decision source:** User approval to replace the 28-table proposal with the
  discussed 24-table design and overview/module/appendix views

## Context

The initial ER diagram represented 28 tables and every attribute/foreign key on
one canvas. The user found it visually overloaded and questioned whether each
separate table was necessary. The requirements mandate ledger-derived balances,
idempotency, asynchronous processing, auditability and configurable fees/limits,
but do not mandate the original table decomposition.

## Options considered

1. **Keep 28 tables and change presentation only.** Separate commission, block,
   promotion and template tables keep those concepts independent and allow richer
   evolution, but add persistence and relationships the current scope does not
   require. This would improve the diagram without reducing the data-model burden.
2. **Consolidate four tables and separate presentation views.** Store the current
   block on accounts, commission snapshots on payments, promotion overrides in
   fee rules and notification templates in resource/configuration files. Retain
   ledger, hold, history, idempotency, delivery and reconciliation records.

## Decision

Choose option 2, producing a **24-table target design**:

- Accounts & Wallet owns current blocking state and applies changes through its
  public port; audit events retain block/unblock history.
- Fees & Commissions calculates fees and commission through its public port.
  Payment Processing owns applied commission snapshots, while Accounts & Wallet
  owns the actual, uniquely identified ledger credit.
- Fees & Commissions owns both service fee rules and biller-scoped promotion
  overrides. Explicit scope/type checks and override precedence replace a separate
  promotion table.
- Notifications resolves configuration templates and owns persisted rendered
  messages and delivery state; no database-backed template editor is included.
- Keep the shared idempotency table rather than weakening request claiming or
  original-response replay to remove an additional table.
- Publish a minimal overview, nine focused detail views and a complete appendix.
  Detail views and appendix include one shared set of full attribute definitions.

The inventory, conditional constraints and deferred features are maintained in
[`docs/design/database/er-diagram-notes.md`](../design/database/er-diagram-notes.md).

## Consequences and limits

- Fewer tables do not mean fewer safeguards: ledger posting, holds, completion,
  commission credit, history and audit still require atomic transactions and
  uniqueness/locking guarantees.
- Accounts model one effective current block, not independently revocable
  overlapping restrictions. Automatic blocking must not override an indefinite
  manual block; richer restrictions would need a later explicit design decision.
- Payments have additional nullable commission fields. Promotions introduce
  conditional service/biller targets in fee rules. Their consistency rules must
  be enforced rather than assumed from the diagram.
- Templates can be changed through configuration resources, but database runtime
  template editing is not promised. Fee and limit runtime edits remain supported
  by their owning database tables.
- A physical FK does not allow cross-module repository access. Ports remain the
  only business interaction mechanism, including reporting and fraud checks.
- No migration, Java implementation, authentication flow or Phase 2 service
  extraction is authorized or performed by this design decision.
