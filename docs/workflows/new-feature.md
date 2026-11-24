# Workflow: New Feature (TDD)

Follow this workflow for every new feature. Each TDD step below is a
**separate commit**. Documentation/process-only tasks use appropriate validation
rather than artificial failing Java tests.

## Before coding

Follow [git-and-pull-requests.md](git-and-pull-requests.md): start from updated
`main` with a clean working tree and create one short-lived task branch. Check
for overlapping PRs and agree on the module/files in scope. Never commit directly
to protected `main`.

## Steps

1. **Write a failing test**
   - Create a test in the matching module's test package.
   - The test must compile and **fail** (red).
   - Commit message: `test: <module> — <what the test covers>`

2. **Write the minimal code to pass**
   - Add only enough production code to make the test green.
   - Do not add extras, optimisations, or unrelated changes.
   - Commit message: `feat: <module> — <what was implemented>`

3. **Refactor**
   - Clean up duplication, naming, formatting (run the Maven Wrapper's
     `spotless:apply` goal: `.\mvnw.cmd spotless:apply` on Windows or
     `./mvnw spotless:apply` on Linux/macOS).
   - All tests must still pass after refactoring.
   - Commit message: `refactor: <module> — <what was cleaned up>`
   - If no meaningful refactor is needed, note that in the PR; do not invent an
     empty commit or unrelated cleanup.

## Publish and finish

Sync with `origin/main`, validate the final green branch with the Maven Wrapper's
`verify -B`, push the task branch and open a PR into `main` using the Git workflow.
An unfinished/red-test-only PR stays a draft. Obtain green CI and the required
approval after the final push, then use **Create a merge commit** to retain the
TDD history. After merge, update local `main` and start the next task on a new
branch.

## Rules

- Never skip the failing-test step.
- Each commit must leave the build green (except the first, which is red on
  purpose on the task branch only). Never merge a failing PR into `main`.
- If AI wrote >50 % of the change, add the tool name to the commit message.
- Log the prompt in `docs/prompt-log.md` (see `docs/workflows/log-prompt.md`).
