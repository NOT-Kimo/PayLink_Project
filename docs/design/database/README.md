# PayLink Database Design

[Back to the design pack](../README.md)

The current target design has **24 tables**. Read the views in this order:

1. **[Clean overview](er-diagram.puml)** — all table names, two or three attributes
   per table, and only the main business relationships.
2. **Module details** — full local attributes and small, explicitly marked
   external references:

   | View | Local tables |
   |---|---:|
   | [Accounts, wallets, top-ups and holds](er-modules/01-accounts-and-wallets.puml) | 4 |
   | [Ledger](er-modules/02-ledger.puml) | 3 |
   | [Biller Catalog](er-modules/03-biller-catalog.puml) | 3 |
   | [Payment Processing](er-modules/04-payments.puml) | 4 |
   | [Biller Integration](er-modules/05-biller-integration.puml) | 2 |
   | [Fees & Commissions](er-modules/06-fees-and-commissions.puml) | 2 |
   | [Notifications](er-modules/07-notifications.puml) | 1 |
   | [Fraud Checks & Audit](er-modules/08-fraud-and-audit.puml) | 2 |
   | [Reconciliation](er-modules/09-reconciliation.puml) | 3 |
   | **Total unique local tables** | **24** |

   Accounts & Wallet is split into two views for readability. Audit is a
   cross-cutting area, shown beside Fraud Checks rather than a new module.
3. **[Full appendix](er-diagram-full.puml)** — all attributes and every foreign
   key, for integrity review rather than an introductory overview.

Rules, composite constraints, table ownership, design decisions and the deferred
feature backlog are in **[er-diagram-notes.md](er-diagram-notes.md)**.

Full attributes are defined once in `er-model/*.iuml` and included by the module
views and appendix, preventing their definitions from drifting. Keep these
include files with the diagrams when sharing or rendering the source.

The [historical 28-table diagram](archive/er-diagram-28-tables.puml) is preserved
for comparison only. It is **superseded**, not part of the current schema or
appendix. This deliverable contains design sources, not implemented SQL tables.
