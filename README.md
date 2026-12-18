# PayLink

Bill-payment and wallet backend — Phase 1 scaffold.

## Prerequisites

- Java 21 (or newer)
- Docker and Docker Compose

> Maven 3.9 is included via the Maven Wrapper (`mvnw` / `mvnw.cmd`).
> No global Maven installation needed.

## Run the system

```bash
cp .env.example .env     # Windows PowerShell: Copy-Item .env.example .env
docker compose up --build --wait
```

The app starts at `http://localhost:8080`.
Health check: `http://localhost:8080/actuator/health`.
OpenAPI: `http://localhost:8080/v3/api-docs`.
Web app: `http://localhost:8080/` (login/register, dashboard wallet, top-up, biller catalog, and Pay bill pages with real bill inquiry, quote, payment and status).

Second command — the repeatable demo (registers a fresh synthetic customer,
logs in, tops up 500.00 EGP, and shows the wallet). By default it stops before
inquiry/payment with a clear `BLOCKED` message and exit code 3:
Web app: `http://localhost:8080/` (login/register, dashboard wallet, top-up and biller catalog pages).

Second command — the repeatable demo (registers a fresh synthetic customer,
logs in, tops up 500.00 EGP, inquires, pays, polls to a terminal status, and
shows the wallet; `./scripts/demo.sh refund` runs the AquaCo refusal flow):

```bash
./scripts/demo.sh success    # Windows: run it from Git Bash
```

With the payment endpoints available, enable the full flow:

```bash
PAYLINK_DEMO_PAYMENT_ENABLED=true ./scripts/demo.sh success   # ElectroCo -> Completed
PAYLINK_DEMO_PAYMENT_ENABLED=true ./scripts/demo.sh refund    # AquaCo refusal -> Refunded
```

`.env.example` contains local-demo-only defaults for PostgreSQL, RabbitMQ, the
mock billers and the login JWT signing key, so the first start works without
extra configuration.
extra configuration. The demo asserts payment status and wallet balances
(success: `Completed` with 147.50 available; refund: `Refunded` with 500.00
restored). Set `PAYLINK_DEMO_PAYMENT_ENABLED=false` to run only the
register/login/top-up half. Note: SMS/push receipt assertions are not part of
the demo yet — no production `PaymentOutcome` publisher exists (Z2 follow-up).

To customize the database credentials or application port, edit `.env`
(`POSTGRES_*`, `SERVER_PORT`). The application datasource follows the
database settings automatically unless you explicitly override `SPRING_DATASOURCE_*`.
Use the selected port instead of `8080` in the URLs above.
Replace credentials and the JWT signing key before any shared or real deployment.

Changing `POSTGRES_*` does not update credentials in an existing PostgreSQL volume.
Keep the original settings or migrate them deliberately; do not delete a volume
containing data you need just to change a password.

## Run the tests

```bash
./mvnw verify        # Linux / macOS
mvnw.cmd verify      # Windows
```

This builds, lints (Spotless), runs all tests (JUnit 5 + Testcontainers),
and generates a JaCoCo coverage report in `target/site/jacoco/`.

> **Note:** Tests require Docker running locally (Testcontainers spins up
> a PostgreSQL container automatically). If Docker is missing or incompatible,
> verification fails instead of silently skipping the startup tests.

The startup tests check PostgreSQL connectivity, the baseline Flyway migration,
the health endpoint and the OpenAPI document.

## Phase 1 CI

GitHub Actions runs on every branch push, tag push and pull request into `main`.
It builds, lints, runs the tests, uploads coverage, builds the Docker image and
smoke-tests the application plus PostgreSQL with Compose on the hosted runner.
The temporary CI stack is removed afterwards; this is not Phase 2 deployment.

The [Phase 1 baseline](https://github.com/NOT-Kimo/PayLink_Project/tree/phase-1)
is tagged `phase-1` at commit `8c5d1d3`. It includes the requirements and design
packs. Creating or publishing a tag with an AI agent requires explicit approval.

## Project structure

See [AGENTS.md](AGENTS.md) for the full module map, architecture rules,
and pointers to context and workflow files.

Browse the [design pack](docs/design/README.md) for application diagrams and the
database design.

## Contributing / pushing changes

For a local code review in OpenCode, ask: **Use the reviewer subagent to review
my current changes.** The [PayLink reviewer](.opencode/agents/reviewer.md) can
also review a named file or user story. It cites the applicable requirements,
reports defects with file and line references, and flags missing test evidence.

`main` is protected. Work on a short-lived task branch, sync with `origin/main`,
and open a pull request; do not push directly to `main`. Follow the
[Git and PR workflow](docs/workflows/git-and-pull-requests.md) for new tasks,
existing edits, review fixes, conflict resolution and cleanup. Merge PRs with a
merge commit to preserve the [TDD commits](docs/workflows/new-feature.md).
