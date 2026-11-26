# PayLink

Bill-payment and wallet backend — Phase 1 scaffold.

## Prerequisites

- Java 21 (or newer)
- Docker and Docker Compose

> Maven 3.9 is included via the Maven Wrapper (`mvnw` / `mvnw.cmd`).
> No global Maven installation needed.

## Run the system

```bash
docker compose up --build
```

The app starts at `http://localhost:8080`.
Health check: `http://localhost:8080/actuator/health`.
OpenAPI: `http://localhost:8080/v3/api-docs`.

Compose works without an `.env` file using local-development defaults. To
customize the database credentials or application port, copy `.env.example` to
`.env` and edit `POSTGRES_*` and `SERVER_PORT`. The application datasource follows
the database settings automatically unless you explicitly override `SPRING_DATASOURCE_*`.
Use the selected port instead of `8080` in the URLs above.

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

Once all team contributions and the requirements pack are merged, prepare the
`phase-1` submission tag and confirm that its CI run passes. Do not tag an
unfinished snapshot. Tag creation/publication still requires explicit approval
when performed by an AI agent.

## Project structure

See [AGENTS.md](AGENTS.md) for the full module map, architecture rules,
and pointers to context and workflow files.

Browse the [design pack](docs/design/README.md) for application diagrams and the
database design.

## Contributing / pushing changes

`main` is protected. Work on a short-lived task branch, sync with `origin/main`,
and open a pull request; do not push directly to `main`. Follow the
[Git and PR workflow](docs/workflows/git-and-pull-requests.md) for new tasks,
existing edits, review fixes, conflict resolution and cleanup. Merge PRs with a
merge commit to preserve the [TDD commits](docs/workflows/new-feature.md).
