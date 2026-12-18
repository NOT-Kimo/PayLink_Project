# PayLink ER Diagram Notes

The **approved target design has 24 business tables**. It supersedes the original
28-table proposal and describes the planned schema. Flyway V1 is an empty baseline.

## Reading order and shared definitions

1. Start with [`er-diagram.puml`](er-diagram.puml): all 24 names, minimal attributes
   and selected main relationships. Missing edges or attributes in this view are
   intentional omissions, not removed foreign keys or columns.
2. Use the [module-view index](README.md) to inspect full local attributes with
   small external references. Accounts & Wallet has separate ownership/reservation
   and ledger views, giving nine manageable detail views in total.
3. Consult [`er-diagram-full.puml`](er-diagram-full.puml) as the complete appendix,
   not as the introductory diagram.

The full attributes are defined once in [`er-model/`](er-model/), then included
by the detail views and appendix. The complete physical FK inventory is
[`er-model/relationships.iuml`](er-model/relationships.iuml). Composite constraints
and lengthy rules live in this file, not inside table boxes.

The [archived 28-table source](archive/er-diagram-28-tables.puml) is historical
only and must not be counted as part of the current design.

## Notation and scope

- PlantUML Information Engineering notation uses crow's-foot cardinalities.
- `*` marks a required (`NOT NULL`) attribute. `PK`, `FK` and `UQ` mark keys.
- Solid relationships represent intended physical foreign keys in the modular
  monolith. Dotted relationships and `logical reference` attributes are
  application-resolved, not foreign keys. `config reference` resolves a resource
  or external configuration key, not another database table.
- Tables marked `external` in a module view show only selected attributes. They
  are the same tables defined fully in their owning view, not additional tables.
- A relationship label containing two column names represents two independent
  foreign keys with the same endpoints and nullability, not a composite key.
- Crow's-foot notation cannot express every invariant. For example, a wallet
  has exactly two ledger accounts and a journal has at least two entries.
- IDs are UUIDs. Money uses `NUMERIC(19,2)` and Java `BigDecimal`, rounded with
  `RoundingMode.HALF_UP`. Rates use `NUMERIC(9,6)` as fractions: the configured
  1.5% fee is represented as `0.015000`, not `1.5`.
- Timestamps use `TIMESTAMPTZ`; calendar settlement dates use `DATE`.
- JSONB holds service-defined inputs, normalized integration data and response
  snapshots. It does not replace relational money, status or ownership fields.
  Input keys must be validated against `service_input_fields`.
- Money records, history and audit records must not be cascade-deleted when an
  account, biller or service is disabled. Use restrictive foreign-key deletion
  rules and status changes rather than deleting referenced business records.

## Table inventory

| Module / area | Tables | Count |
|---|---|---:|
| Accounts & Wallet | `accounts`, `wallets`, `ledger_accounts`, `ledger_transactions`, `ledger_entries`, `wallet_holds`, `wallet_topups` | 7 |
| Biller Catalog | `billers`, `biller_services`, `service_input_fields` | 3 |
| Payment Processing | `bill_inquiries`, `payments`, `payment_status_history`, `idempotency_records` | 4 |
| Biller Integration | `biller_attempts`, `callback_events` | 2 |
| Fees & Commissions | `fee_rules`, `fee_tiers` | 2 |
| Notifications | `notifications` | 1 |
| Fraud Checks & Audit | `limit_policies`, `audit_events` | 2 |
| Reconciliation | `settlement_files`, `settlement_records`, `reconciliation_discrepancies` | 3 |
| **Total** | | **24** |

`audit_events` is cross-cutting, shown next to Fraud Checks for convenience.
Blocking state belongs to Accounts & Wallet. These groupings introduce no new
application module.

## The four consolidations

| Former table | Current representation | Preserved behavior / trade-off |
|---|---|---|
| `agent_commissions` | `payments.commission_*` snapshots and the linked ledger credit | One commission per payment, beneficiary identity and exactly-once positive credit; Fees calculates, Payment stores the applied result, Wallet posts money |
| `account_blocks` | Current block fields in `accounts`; block/unblock history in `audit_events` | Temporary/manual blocks and actor/reason/history; this design deliberately has one effective current block, not independent overlapping blocks |
| `promotions` | Biller-scoped `PROMOTION` rows in `fee_rules` | Runtime configuration, promotion name/window, zero-fee override and explicit precedence over service pricing |
| `notification_templates` | Resource/configuration templates resolved by `notifications.template_code` | Templating and unchanged retry content through rendered-message snapshots; no database template editor is promised |

`idempotency_records` remains a separate table. Shared request claiming,
pre-creation outcomes and original-response replay are not folded into payments
or top-ups merely to reduce the table count.

The accepted decomposition and ownership decision is recorded in
[`ADR 0001`](../../adr/0001-database-table-consolidation.md).

## Phase 2 migration order

Follow the [migration handoff](../../phase-2/contracts.md#migration-handoff).
V2 creates accounts, wallets and ledger accounts before V3 creates the catalog.
In V4, create both top-up and journal tables before adding their reciprocal
foreign keys. V8 attaches deferred cross-module foreign keys after V7 creates
payments, including the links between payments and journals. Verify the migration
chain on PostgreSQL from an empty database and from the tagged V1 schema.

V12 adds the Stage B outbox infrastructure table `outbox_events` outside the
24-table business design. Its columns are `id` (UUID primary key, stable event
ID across retries), unique logical `event_key`, `type`, `schema_version`,
`routing_key`, `occurred_at`, `correlation_id`, JSONB `payload`,
`attempt_count`, `next_attempt_at`, `published_at` and `created_at`. A partial
index `outbox_events_pending_idx` on `(next_attempt_at, occurred_at, id)`
covers pending rows (`WHERE published_at IS NULL`) for relay claiming. Business
modules append through `com.paylink.events.api.OutboxPort` in their own
transactions; the events infrastructure owns the table. See
[ADR 0005](../../adr/0005-broker-evolution.md).

## Accounts and payment ownership

- `accounts.account_type` identifies one primary role: `CUSTOMER`, `AGENT`,
  `ADMIN` or `SUPPORT`. Verification levels are `BASIC` and `VERIFIED`; wallet
  eligibility and payment permissions must be checked through public ports.
- All roles sign in with email and password. In V2, store a normalized, unique
  email and save only the BCrypt hash in `accounts.password_hash`. Public signup
  requires a valid Egyptian mobile number. JWT signing keys and provisioned
  staff and agent credentials come from local configuration.
- `accounts.push_token` (V14) is an optional customer device destination used
  by Notifications. Customers register or replace it through
  `PUT /api/v1/me/push-token`; the token is write-only and never returned in
  API responses. Existing accounts remain valid with a null token.
- Customer and agent accounts own one EGP wallet each. Staff need not have one.
  Create the wallet and its available/held ledger accounts atomically.
- An account's persistent status is `ACTIVE` or `DISABLED`. Blocking is a
  separate current condition, using `is_blocked`, source, reason and timestamps.
  An effective block requires `is_blocked = true`, `blocked_at <= now`, and
  either no `blocked_until` or an expiry later than now. A null expiry means an
  indefinite block only when the block flag is true.
- `block_source` is `MANUAL` or `VELOCITY`. Active blocks require a source,
  reason code and start time. Manual blocks record the staff account in
  `blocked_by_account_id`; automatic velocity blocks have no account actor and
  require a finite expiry. Expiry must be later than the block start.
- An automatic velocity block must not shorten or overwrite an indefinite
  manual block. This single-current-block policy intentionally does not model
  independently revocable, overlapping restrictions.
- Explicit unblocking clears the current block flag and fields, while an audit
  event preserves the previous block details, actor, time and reason. Apply block
  changes and their audit event in the same transaction; never delete history.
- Payments and inquiries distinguish the customer from the initiating account.
  `funding_wallet_id` identifies the customer's wallet for both customer and
  agent-assisted payments. The agent's wallet receives any earned commission.
- When a payment references an inquiry, its customer, service and validated
  inputs must agree with that inquiry. An expired quote or changed price requires
  a fresh quote. The configurable default validity is five minutes.

## Ledger and wallet correctness

The accounting model is double-entry. Every posted transaction has at least two
positive entries, and its total debits equal its total credits. Every account
used by a transaction must have the same currency as the transaction.

Wallet ledger accounts are `WALLET_AVAILABLE` and `WALLET_HELD`, both with a
credit-normal balance. System account kinds are `BILLER_PAYABLE`, `FEE_REVENUE`,
`COMMISSION_EXPENSE` and `TOPUP_CLEARING`. The latter two are debit-normal;
biller payables and fee revenue are credit-normal.

Balances are sums of entries relative to the account's normal side. **Neither
wallets nor ledger accounts contain mutable balance columns.** Hold records are
operational metadata; do not add their amounts to a ledger-derived held balance.

| Operation | Debit | Credit |
|---|---|---|
| Successful top-up | Top-up clearing | Recipient wallet available |
| Reserve payment total | Funding wallet available | Funding wallet held |
| Confirm payment | Funding wallet held: total | Biller payable: bill amount; fee revenue: fee amount |
| Credit positive agent commission | Commission expense | Agent wallet available |
| Release a failed payment hold | Funding wallet held | Funding wallet available |

- Each journal links to exactly one payment or top-up. Payment journals include
  hold, capture, release and commission operations. Stable `operation_key`
  values distinguish these operations and prevent duplicate posting.
- The hold's journal must be the payment's hold operation. Its optional
  resolution journal must be that same payment's capture or release operation.
  The hold wallet and amount must match the payment funding wallet and total.
- A completed top-up links to its top-up journal. For agent cash, debit system
  `TOPUP_CLEARING`, credit the customer's `WALLET_AVAILABLE` ledger account, and
  record the agent as the initiator.
- On completion of an agent-assisted payment, `payments` stores the commission
  beneficiary, applied fractional rate and rounded amount. They are not derived
  from a later fee configuration or the account's current role.
- A positive commission requires `commission_transaction_id` and
  `commission_credited_at`. The journal must source that same payment and credit
  the beneficiary agent's available ledger account. Its unique operation key and
  the unique credit-journal reference prevent duplicate crediting.
- A zero-fee promotion produces a zero commission: retain the beneficiary/rate
  and zero amount, but no commission journal or credit timestamp. Do not create
  zero-value ledger entries. Payments with no agent have null commission fields.
- The applied commission snapshot and positive credit are recorded atomically
  with completion. Pending or unsuccessful payments do not earn commission.
- Rule references are for traceability; payment amounts and commission rates
  are snapshots and must not be recomputed after configuration changes.

Foreign keys and row-level checks alone cannot guarantee balanced journals,
exactly two wallet ledger accounts or nonnegative available balances. Enforce
these with transactional domain logic and, where appropriate, deferred database
constraints/triggers. Journal entries and their audit events must commit together.

Payment admission locks the customer before the funding wallet. Read the
ledger-derived available balance after locking the wallet and check the daily
limit in the same transaction as reservation. Resolution locks the payment
before locking the wallets it touches in a consistent ID order.

## Payment lifecycle and asynchronous safety

The only allowed transitions are those in
[`payment-lifecycle.md`](../../context/payment-lifecycle.md):

| From | To | Event |
|---|---|---|
| Initiated | FundsHeld | Fraud checks pass and funds are sufficient |
| Initiated | Rejected | Fraud checks fail or funds are insufficient |
| FundsHeld | SentToBiller | Request sent to biller |
| SentToBiller | Completed | Biller confirms |
| SentToBiller | Failed | Biller refuses |
| SentToBiller | Unknown | Timeout |
| Unknown | Completed | Callback, status query or settlement confirms |
| Unknown | Failed | Biller refuses or reconciliation confirms no payment |
| Failed | Refunded | Hold released |

`Completed`, `Rejected` and `Refunded` are final. `Unknown` retains the hold and
is never automatically refunded because retries are exhausted. There is no
`Completed -> Refunded` transition in this design.

- Create the initial history row and every subsequent history row atomically
  with the payment state update. Serialize updates with `payments.version` or
  a row lock. Completion, capture and commission credit must occur once.
- Claim the unique initiator/operation/idempotency-key combination before
  creating a payment or top-up. Match the canonical request hash and return the
  stored response for duplicates. Do not silently expire financial idempotency
  records without a defined retention policy.
- `query_retry_count` and `next_query_at` persist Unknown-payment retry progress.
  Retries query the original payment status; they do not submit a new charge.
- Callback `event_key` uses the provider event ID, or a deterministic key from
  biller, payment reference and normalized result when no event ID exists.
  Duplicate callbacks increment the count and create an ignored-callback audit
  event. Unknown references are retained for investigation. Conflicting results
  must not bypass final-state rules.
- Notifications persist rendered content and delivery state independently of
  the payment outcome. A failed delivery never changes a completed payment.
  With three configured retries, there can be four attempts including the first.
- Every journal has at least one linked audit event. Admin actions, verification
  changes, blocking and unblocking are audited with an actor, time and reason.
  System/integration actions can have no account actor but must identify an
  `actor_type`. Generic audit subjects are logical references by type and UUID.

## Configuration and reconciliation

- Fee rules (including promotion rows), service restrictions and limit policies
  are database configuration, allowing runtime edits through the owning module.
- `fee_rules.rule_type` is `FIXED`, `PERCENTAGE`, `TIERED` or `PROMOTION`.
  Ordinary rules target a service (`service_id` required, `biller_id` null).
  Promotion rules target a biller (`biller_id` required, `service_id` null).
  Every row has exactly one target; fields and tier membership must match its type.
- A promotion requires a name, finite end time and `fixed_amount = 0`; percentage,
  minimum-fee and tier fields do not apply. An enabled promotion active for the
  service's biller overrides the normal fee. Otherwise use the active service
  rule. This preserves promotion behavior without a separate promotion table.
- `payments.fee_rule_id` references its ordinary service rule, while optional
  `promotion_rule_id` references the applied biller promotion. Validate the rule
  types and service/biller scope through the Catalog and Fees public ports.
- Notification templates remain resource/configuration data, not database rows.
  Store the resolved template code, destination and rendered content before
  attempting delivery; later template edits must not rewrite queued messages.
- Commission percentage, biller timeouts, query retry schedule and notification
  retry count remain external application configuration. This ER diagram does
  not add extra settings tables or hard-code those numbers in application logic.
- Fee and limit effective intervals are start-inclusive/end-exclusive. Enabled
  ordinary rules must not overlap per service; enabled promotion rules must not
  overlap per biller. A promotion may overlap the ordinary service rule because
  override precedence is explicit. Limit policies must not overlap per
  verification level. A finite end must be later than its start.
- A tier covers `(lower_bound, upper_bound]`. For the configured internet rule,
  the first tier ends at 200.00 and the second starts above 200.00. A null upper
  bound is unbounded. Validate that tiers cover the permitted service amounts.
- Apply both service restrictions and the applicable account policy. Derive
  daily and velocity usage from payment records. For the daily limit, use the
  original payment day in `Africa/Cairo` and count principal for active holds
  and completed payments. Exclude released holds.
- Import one final, complete UTF-8 settlement CSV per biller and date, as
  defined in [decision 9](../../requirements/open-questions.md). Only a valid
  file covering the payment can establish absence as failure. Missing, empty,
  or invalid files leave `Unknown` payments held.
- Settlement-file processing metadata serves as the comparison/report context;
  a separate reconciliation-run or materialized daily-report table is not needed
  for this scope. Daily payment/fee/commission totals can be derived from records
  through the owning modules' reporting ports.
- Compare normalized settlement amounts with the payment **bill amount**, not
  the wallet total including the PayLink fee. Preserve local and biller snapshots
  in discrepancies so later changes do not rewrite the reported evidence.
- A record absent locally has a null `payment_id`. A local payment absent from
  the settlement file has no `settlement_record_id`. A discrepancy always belongs
  to a settlement file and has at least one of those references.
- The discrepancy composite unique key uses PostgreSQL `NULLS NOT DISTINCT` so
  repeating comparison of the same file does not duplicate unmatched cases.
- A settlement confirmation conflicting with `Failed`, `Refunded` or another
  final state is flagged for support review; it does not revive that payment.

## Composite keys and other database/domain constraints

Single-column keys are marked in the diagrams. The following composite keys
belong to the physical schema even though they are omitted from the table boxes:

| Table | Composite unique key |
|---|---|
| `ledger_accounts` | `(wallet_id, account_kind)`; `(biller_id, account_kind, currency)` |
| `ledger_entries` | `(transaction_id, line_number)` |
| `wallet_topups` | `(method, external_reference)`; null external references may repeat |
| `biller_services` | `(biller_id, code)` |
| `service_input_fields` | `(service_id, field_code)` |
| `payment_status_history` | `(payment_id, sequence_number)` |
| `idempotency_records` | `(initiator_account_id, operation, idempotency_key)` |
| `biller_attempts` | `(payment_id, attempt_number)` |
| `callback_events` | `(biller_id, event_key)` |
| `fee_tiers` | `(fee_rule_id, lower_bound)` |
| `notifications` | `(event_key, recipient_account_id, channel)` |
| `limit_policies` | `(verification_level, effective_from)` |
| `settlement_files` | `(biller_id, content_hash)` |
| `settlement_records` | `(settlement_file_id, row_number)` |
| `reconciliation_discrepancies` | `(settlement_file_id, settlement_record_id, payment_id, discrepancy_type) NULLS NOT DISTINCT` |

Additional conditional checks and consistency rules:

- Each wallet has exactly two ledger accounts, available and held. Only those
  kinds have a `wallet_id`; `BILLER_PAYABLE` has a biller and no wallet; other
  system accounts have neither owner reference. Account kind and normal side
  must agree with the accounting model described above.
- A journal has exactly one source (`payment_id` XOR `topup_id`). Each journal
  has at least two positive entries, valid `DEBIT`/`CREDIT` sides, matching
  currencies, equal debit/credit totals and at least one linked audit event.
- Payment/top-up amounts and hold amounts are positive; fees and commissions
  are nonnegative. Payment and successful-inquiry totals equal bill amount plus
  fee amount. Successful inquiries require all quoted amounts. Range limits,
  durations and attempt/line/sequence numbers are positive; retry/duplicate
  counters are nonnegative. Service minimum must not exceed its maximum.
- A completed top-up requires its completion journal and time. The journal's
  source, recipient ledger account and amount must agree with the top-up.
- Holds use `ACTIVE`, `CAPTURED`, `RELEASED`. Only resolved holds have a resolution
  journal/time. Journal source and operation must match the hold's payment and
  resolution type. A payment can have at most one hold and one commission credit.
- Payment history is append-only, starts with `Initiated` and no previous state,
  and agrees with the payment's current state. A charged payment must retain its
  validated inputs, amounts and applicable rule references as historical facts.
- Idempotency records have at most one payment/top-up target. In-progress or
  validation-error records may have neither; completed records retain the
  response required by the API contract. Enforce hash matching when replaying.
- Fee-rule parameter fields match their type. Tiers belong only to a `TIERED`
  rule, have nonnegative fees, and cover valid amounts without overlaps/gaps.
- Notification channel is `SMS`, `EMAIL` or `PUSH`; delivery states include
  `PENDING`, `RETRY_PENDING`, `SENT`, `UNDELIVERED`. Snapshot content and channel
  must match the selected configuration template. Mark exhausted failures
  undelivered without modifying the payment outcome.
- A settlement record has at least one internal or biller reference. Matched
  payments must belong to the file's biller. A discrepancy's optional record
  must belong to its referenced file, and payment references must be consistent
  when both sides have been matched. Preserve snapshot evidence after resolution.
- Audit records and posted money/history records are append-only. Audit metadata
  must be sufficient to explain an action but redacted of credentials and
  unnecessary personal data. Every administrative action has a user actor;
  automatic/integration actions identify their actor type and correlation context.

Cross-row sums, exact child counts, actor eligibility, rule overlap and lifecycle
checks are not ordinary row-level `CHECK` constraints. Implement them in the
owning module's transactional logic, with suitable locking and database
constraints/triggers where appropriate. The diagrams do not claim these are
enforced simply by drawing a relationship.

## Deferred features — implement only if needed later

These features are intentionally excluded from the approved 24 tables. This
section preserves them as a backlog, not an instruction to implement them now.

| Deferred feature | Possible future addition | Decision required before implementation |
|---|---|---|
| Completed-payment refunds (FR-27, Could) | `refund_requests` and a separate refund workflow linked to the original payment and refund journals | Eligibility, approval, biller reversal, refund period and agent commission treatment; keep the original payment lifecycle final |
| NetCo outbound batch tracking | Batch-export metadata and batch-item membership tables | Whether NetCo is in scope; CSV contract, export schedule, result correlation and duplicate handling; settlement import tables already cover reconciliation input |
| Persistent sessions or detailed verification evidence | Session or verification records if a later flow requires them | Session lifecycle or verification evidence policy; the current flow uses JWT access tokens and mock verification |

See the [recorded decisions](../../requirements/open-questions.md) and the
[Phase 2 contracts](../../phase-2/contracts.md) for the agreed business rules
and integration choices.

## Module boundaries and rendering

Physical foreign keys provide integrity; they do **not** authorize a module to
query another module's repositories or tables. Business operations communicate
through public ports. Phase 2 keeps the modular monolith as Notifications and
Reconciliation move to broker-based event delivery. If either module becomes a
separate service in a later phase, its cross-service foreign keys become logical
references and its local data is maintained through events and APIs.

Table ownership follows the inventory. Fees calculates fees and commission;
Payment Processing owns the applied payment/commission snapshots; Accounts &
Wallet owns blocking state, holds and ledger posting. Fraud Checks asks the
Accounts port about effective blocks and requests block changes through that
port. Audit receives actions through its public interface. No consolidation
permits cross-module repository access.

Open `er-diagram.puml` in a PlantUML-compatible editor, or render an SVG with:

```text
java -jar path/to/plantuml.jar -tsvg docs/design/database/er-diagram.puml
```

Render a module or appendix by passing its `.puml` path instead. Each view uses
relative includes, so retain `er-model/` alongside the sources. The shared style
uses bundled Smetana; the payment view overrides it with bundled ELK to avoid
clipping issues. Use PlantUML 1.2024.6 or newer for bundled ELK (validated with
1.2025.10).

The full appendix has an isolated presentation file,
[`er-model/appendix-style.iuml`](er-model/appendix-style.iuml). It uses the default
Graphviz renderer for module colors, compact routing and consistent typography;
no schema definition or other view is changed by this theme. The validated
Windows PlantUML JAR supplies Graphviz. On installations without bundled
Graphviz, install it and make `dot` available. Use an image-size limit of 8192
for large PNG previews, or export SVG for zooming. Generated images are derived
artifacts, not the source of truth.
