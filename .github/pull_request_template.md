## Summary

<!-- What changed and why? Link the task/issue if there is one. -->

## Scope

<!-- Module(s), main files, and anything intentionally left out. -->

## Validation

<!-- List commands and their results, including failures/skips.
     Windows: .\mvnw.cmd verify -B; Linux/macOS: ./mvnw verify -B.
     If Docker is absent, explicitly record the skipped context test.
     For design/docs, record source/link/render checks as applicable. -->

## Review checklist

- [ ] Base is `main`; branch contains one focused task and no unrelated edits.
- [ ] Synced with the latest `origin/main`; reviewed the final PR diff.
- [ ] Validation results above are accurate; CI is green before merge.
- [ ] For features: separate red/green/refactor commits (or refactor noted as unnecessary).
- [ ] No secrets, real personal data, or unrelated generated/build output.
- [ ] Context/ADR/prompt log updated where needed; AI tool/model recorded in the prompt log, not commit messages.
- [ ] User explicitly approved each AI-assisted commit's scope and exact message.
- [ ] User separately approved each AI-assisted push's target and included commits.
- [ ] Required approval obtained after the final push; review feedback resolved.

## Merge / risk notes

<!-- Breaking changes, schema/config changes, dependencies on other PRs, or none.
     Use "Create a merge commit" to preserve the project's TDD history.
     See docs/workflows/git-and-pull-requests.md. -->
