# Workflow: Update Context Files

When the project evolves (new module, changed rule, new decision), keep
`AGENTS.md` and `docs/context/` in sync.

## When to update

- A business rule changes or a new one is added.
- A module is added, renamed, or removed.
- An architecture decision is made (also create an ADR in `docs/adr/`).
- A workflow changes.

## Steps

1. Edit the relevant file in `docs/context/` (or create a new one).
2. Update the matching section in `AGENTS.md` (module map, context-file
   table, rules, etc.).
3. If you added a new context file, add it to the table in `AGENTS.md`.
4. Run a quick grep to make sure no other file references stale names.
5. [Explain the edits and get them approved](git-and-pull-requests.md#approve-the-edits).
   Then [ask separately to commit them](git-and-pull-requests.md#approve-the-commit).
   Suggested message: `docs: update context — <what changed>` (include the AI
   tool when required). [Request separate approval before any push](git-and-pull-requests.md#approve-the-push).
