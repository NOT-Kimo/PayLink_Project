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

## Run the tests

```bash
./mvnw verify        # Linux / macOS
mvnw.cmd verify      # Windows
```

This builds, lints (Spotless), runs all tests (JUnit 5 + Testcontainers),
and generates a JaCoCo coverage report in `target/site/jacoco/`.

> **Note:** Tests require Docker running locally (Testcontainers spins up
> a PostgreSQL container automatically).

## Project structure

See [AGENTS.md](AGENTS.md) for the full module map, architecture rules,
and pointers to context and workflow files.
