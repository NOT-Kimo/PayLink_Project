# AGENTS.md — PayLink Project Context

> **Purpose**: shared context for all AI tools (Copilot, Antigravity, OpenCode, etc.).
> Every AI-assisted session must read this file first.

## Project summary

PayLink is a bill-payment and wallet backend for the Egyptian market.
Customers pay utility bills (electricity, water, mobile, internet) from a
digital wallet. The system charges service fees and pays agent commissions.

## Stack (fixed)

- Java 21 (LTS), Spring Boot 4.2.0, Maven
- PostgreSQL, Spring Data JPA, Flyway (migrations)
- springdoc-openapi (API docs)
- JUnit 5 + Mockito + Testcontainers (tests), JaCoCo (coverage)
- Spotless with Google Java Format (lint)
- Docker, Docker Compose, GitHub Actions

## Module map

| Module              | Package                      | Responsibility                                                       |
|---------------------|------------------------------|----------------------------------------------------------------------|
| Accounts & Wallet   | `com.paylink.wallet`         | Customers, agents, verification, wallets, ledger, holds, top-ups     |
| Biller Catalog      | `com.paylink.biller`         | Billers, services, required fields, min/max amounts, active/disabled |
| Payment Processing  | `com.paylink.payment`        | Payment life cycle, idempotency, orchestration                       |
| Biller Integration  | `com.paylink.integration`    | One adapter per biller; timeout, retry, callback                     |
| Fees & Commissions  | `com.paylink.fee`            | Fixed, percentage, tiered, promo fees; agent commission              |
| Notifications       | `com.paylink.notification`   | SMS, email, push; retry; templates                                   |
| Fraud Checks        | `com.paylink.fraud`          | Daily limit, velocity, blocked-account checks                        |
| Reconciliation      | `com.paylink.reconciliation` | Nightly settlement-file comparison and difference report             |
| Events / Outbox     | `com.paylink.events`         | Transactional outbox port, RabbitMQ relay and shared exchange        |

## Architecture

- Layered/hexagonal modular monolith (Phase 1 & early Phase 2).
- Each module has `api/`, `domain/`, `infrastructure/` sub-packages.
- Modules communicate only through public interfaces (ports), never
  by accessing another module's repositories or tables directly.
- Notifications and Reconciliation use the Stage B transactional outbox and
  RabbitMQ consumers (merged in PR #73, E5/V12); Stage A in-app delivery
  remains the fallback when the broker flags are off.
- The database design has 24 business tables plus the V12 `outbox_events`
  infrastructure table. Start with `docs/design/database/README.md`;
  `docs/design/database/er-diagram-notes.md` records ownership, constraints
  and deferred features. See `docs/adr/0001-database-table-consolidation.md`
  for the approved consolidations. Implemented migrations V1–V14 run by
  default (`src/main/resources/db/migration`, plus V11 in
  `db/reconciliation`): V12 adds `outbox_events`, V13 adds the K2 audit
  indexes, and V14 adds the optional customer push token on `accounts`.

## Context files

| File                                   | Content                                           |
|----------------------------------------|---------------------------------------------------|
| `docs/context/business-rules.md`       | Section 2.6 — fees, limits, timeouts, rounding    |
| `docs/context/payment-lifecycle.md`    | Section 2.5 — state transitions                   |
| `docs/context/hard-cases.md`           | Section 2.7 — edge cases and required outcomes    |
| `docs/context/billers.md`              | Section 2.4 — biller protocols and behaviours     |
| `docs/context/requirements-list.md`    | Section 3 — full requirements                     |

## Workflow files

| File                               | Purpose                                        |
|------------------------------------|-------------------------------------------------|
| `docs/workflows/git-and-pull-requests.md` | Protected-main branching, syncing, PRs and conflict handling |
| `docs/workflows/new-feature.md`    | TDD workflow: failing test → code → refactor   |
| `docs/workflows/log-prompt.md`     | How to append to the prompt log                |
| `docs/workflows/update-context.md` | How to keep AGENTS.md and context files in sync |

## Non-negotiable rules

1. **Money uses exact decimals, never floats.** Use `BigDecimal` with
   scale 2 and `RoundingMode.HALF_UP`.
2. **Balances are derived from ledger entries, never overwritten.**
3. **Payment state transitions follow section 2.5 of the brief only.**
   See `docs/context/payment-lifecycle.md`.
4. **Business-rule numbers** (limits, fees, timeouts) **live in
   configuration**, not hard-coded.
5. **Adding a biller touches only `biller_integration` + config.**
6. **TDD**: failing test first, then minimal code, then refactor —
   as separate commits.
7. **Name the AI tool** in the commit message when AI wrote >50% of
   a change.
8. **Never put secrets or real personal data in the repo.**
9. **Do not implement beyond the task asked**; one small task per
   session.
10. **Use a task branch and PR for protected `main`.** Before starting work,
    read `docs/workflows/git-and-pull-requests.md`. Never commit/push new work
    directly to `main`, bypass its protection, or force-push a shared branch.
    Preserve TDD commits by merging PRs with a merge commit.
11. **Explain every round of AI edits in plain language and get user approval.**
    In chat, name every changed file and explain what changed and why. Assume
    the user knows only basic Java. Give a small before-and-after example when
    behavior changes. Ask the user to approve the edits and wait. If you revise
    the edits, explain the update and ask again. See
    [edit approval](docs/workflows/git-and-pull-requests.md#approve-the-edits).
12. **Wait for separate explicit user approval before every commit.** After
    the edits are approved, present the exact files/changes, validation results
    and a suggested commit message. The user approves or replaces the message;
    never choose the final wording on their behalf. Commit only the approved
    scope with the approved exact message. This also applies to merge commits,
    amendments and other commit-writing operations. Approval of the edits is
    not permission to commit them.
13. **Wait for separate explicit user approval before every push.** Present the
    remote, target branch and commits to be pushed. Commit approval is not push
    approval, and earlier approval does not authorize later commits or pushes.
    Leave changes local while approval is pending.
