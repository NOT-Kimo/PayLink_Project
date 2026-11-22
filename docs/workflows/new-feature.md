# Workflow: New Feature (TDD)

Follow this workflow for every new feature. Each numbered step is a **separate commit**.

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
   - Clean up duplication, naming, formatting (run `mvn spotless:apply`).
   - All tests must still pass after refactoring.
   - Commit message: `refactor: <module> — <what was cleaned up>`

## Rules

- Never skip the failing-test step.
- Each commit must leave the build green (except the first, which is red on purpose).
- If AI wrote >50 % of the change, add the tool name to the commit message.
- Log the prompt in `docs/prompt-log.md` (see `docs/workflows/log-prompt.md`).
