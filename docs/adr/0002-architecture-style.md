# ADR 0002: Keep a Modular Monolith and Evolve Selected Flows Through Events

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision source:** Phase 2 architecture requirement in the
  [brief](../brief.md) (section 4.2) and the repository architecture on `main`
  at `5f2c032` (after PR #33 merged on 2026-12-18). This ADR records the
  existing choice; it does not introduce a new runtime component.

## Context

PayLink must support customer and agent payments, wallet holds and ledger
postings, fraud checks, fee calculation, biller integration, notifications and
settlement reconciliation. The [requirements](../context/requirements-list.md)
and [brief](../brief.md) fix the starting point as a layered or hexagonal
modular monolith, then require Notifications and Reconciliation to evolve
through events, a broker or an equivalent service split.

Several constraints shape the choice:

- money changes, payment status history, holds, idempotency records and audit
  events must commit atomically;
- modules have different owners and must not reach into each other's tables
  (see [ADR 0001](0001-database-table-consolidation.md) and
  [ADR 0003](0003-module-communication.md));
- the team must deliver a working local Compose stack, CI checks and the
  ElectroCo v2 change in a short Phase 2 window;
- Notifications and Reconciliation need durable, retryable delivery later, but
  the production payment-result ports they depend on are still being completed.

The repository has one Spring Boot application, one PostgreSQL database, module
packages under `com.paylink.*`, and a Compose stack with `app`, `db`,
`rabbitmq`, `electroco`, `aquaco` and `topupnet`. At the time of this decision
V1-V10 migrations ran by default and V11 reconciliation was gated off; V11 is
now enabled by default (PR #58), and the V12 outbox migration and Stage B
consumers are implemented on `feat/payment-event-outbox` (pending merge).

## Options considered

1. **Split into services from the start.** Separate payment, wallet, fraud,
   fee, notification and reconciliation services would allow independent
   deployment and scaling and isolate a runtime failure to one service. They
   would also turn atomic holds, ledger postings, idempotency and audit into
   distributed transactions or sagas, add network failure modes, multiply
   deployment and observability work, and force the team to solve service
   boundaries before the payment lifecycle was proven. This is too much
   operational and consistency risk for the Phase 2 window.
2. **Modular monolith with in-process calls only.** One deployable with strict
   module boundaries and public ports is simple to run and keeps money
   transitions in one database transaction. Keeping every event in process
   forever is cheaper, but after-commit Spring listeners run inside the same
   JVM and cannot guarantee delivery after a crash or restart. It would not
   satisfy the required event-driven evolution.
3. **Modular monolith with selective event-driven evolution (chosen).** Keep
   one deployable and one transactional database, enforce module ownership
   through public ports, and move Notifications and Reconciliation to broker
   delivery in Stage B through a transactional outbox while the payment and
   settlement logic stays in the monolith. Stage A uses in-app after-commit
   events first; Stage B adds V12 outbox persistence, a relay and RabbitMQ
   consumers. This keeps money transactions local while giving the two
   event-driven modules a durable path out of the process.

## Decision

Choose option 3.

- Keep one Spring Boot application and one PostgreSQL database for Phase 2.
  Each module owns its tables and exposes an `api` package of ports and DTOs;
  implementation details stay in `domain` and `infrastructure`.
- Keep synchronous business calls in process through ports. Keep network calls
  outside database money transactions and after the hold commits.
- Use Stage A in-app after-commit events for the first working delivery path
  and evolve Notifications and Reconciliation to the Stage B outbox and
  RabbitMQ design described in [ADR 0005](0005-broker-evolution.md).
- Do not split modules into separate services in Phase 2. If a later phase
  extracts a module, the existing ports and ownership rules remain the seam.

## Consequences and limits

- **Positive:** ledger, hold, payment state, idempotency and audit can share a
  local transaction; local setup is one Compose stack; tests can use real
  PostgreSQL through Testcontainers; a module can be extracted later without
  changing its public contracts.
- **Negative:** one deployment is a shared failure domain and scales as a
  whole; modules share one database process, so discipline is enforced by
  reviews, package structure and ports rather than by the network; Flyway
  migrations must be coordinated across owners.
- Physical foreign keys protect integrity but do not permit cross-module
  repository access. The database views in
  [er-diagram-notes.md](../design/database/er-diagram-notes.md) remain design
  documentation, not a second communication channel.
- Notifications and Reconciliation are not separate services. Their Stage B
  outbox/relay and broker consumers are implemented on
  `feat/payment-event-outbox` (pending merge); see
  [ADR 0005](0005-broker-evolution.md) for the delivery path and its limits.
  Outside Compose the broker flags stay off by default, so Stage A in-app
  delivery remains the fallback.
