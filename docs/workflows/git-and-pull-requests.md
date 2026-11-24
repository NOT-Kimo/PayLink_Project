# Workflow: Task Branches and Pull Requests

## Policy

Use **short-lived task branches -> pull request -> protected `main`**. Do not
introduce a long-lived `develop` branch for this modular monolith: it adds another
integration point without preventing conflicts.

- Never commit new work on `main` or push directly to it, even with admin access.
- One focused task per branch/PR. Prefer days, not weeks, of branch lifetime.
- Name branches `feat/<topic>`, `fix/<topic>`, `docs/<topic>` or `chore/<topic>`.
- Use **Create a merge commit** when merging PRs. This preserves the separate
  red/green/refactor commits required by our TDD workflow. Do not squash TDD PRs.
- Merge `origin/main` into published/shared branches; do not rebase or force-push
  them. Predictable history is more valuable here than a perfectly linear graph.
- Keep `main` green. A red-test-only commit may exist on a task branch/draft PR,
  but the final PR head and its integration with `main` must pass checks.

## Protection settings

Verified on **2026-11-24** (recheck GitHub settings if these change):

| Setting | Current state / team action |
|---|---|
| PR before merging | Required; never use an admin bypass for routine work. |
| Approval | One approval required. The PR author cannot approve their own PR. |
| Dismiss stale approvals | Enabled; new pushes require renewed review. |
| Force-push / deletion of `main` | Blocked. |
| Allowed PR merge methods | Merge, squash and rebase; use merge commits by team convention. |
| Required CI checks | **No check is selected** in the active ruleset, despite strict/up-to-date checks being enabled. CI runs, but is not currently a required merge gate. |
| Auto-delete merged task branches | Off; delete them after merge, or enable the repository setting. |

**Recommended maintainer follow-up:** select the `build` status check produced by
`.github/workflows/ci.yml` (shown under CI in GitHub) as required, keep the branch
up-to-date requirement enabled, and require resolved review conversations. Check
the exact check name in a completed PR before selecting it. These recommendations
do not change repository settings by themselves. Until configured, manually
confirm CI passed before merging. Do not skip checks for documentation-only PRs:
the existing CI intentionally runs for them too.

## 1. Start a new task

Agree on the task/module and the files likely to change. Check for open PRs that
touch them. Finish/commit existing work on its own branch before switching tasks;
do not carry unrelated edits into a new branch.

The examples use `feat/wallet-top-up`; replace that name with your task branch.
Git commands work in PowerShell and Bash. Start with a clean working tree:

```sh
git status --short --branch
git fetch origin
git switch main
git pull --ff-only origin main
git switch -c feat/wallet-top-up
```

If the working tree is dirty, or `pull --ff-only` fails, **stop**. Use the recovery
section below; do not solve this with a reset, an automatic stash, or a forced
push. Read `AGENTS.md` and the relevant context/workflow files before editing.

For simultaneous tasks on one computer, use a separate checkout/worktree per
task rather than switching one working directory underneath another session:

```sh
git fetch origin
git worktree add -b feat/payment-inquiry ../PayLink-payment-inquiry origin/main
```

Each worktree needs a distinct task branch. Worktrees isolate local edits, not
overlapping designs: coordinate ownership of shared files anyway.

## 2. Develop and commit

- Follow [new-feature.md](new-feature.md) for production features: failing test,
  minimal implementation, then meaningful refactoring as separate commits.
- Documentation/process-only tasks do not need invented failing Java tests;
  validate their links, examples and sources instead.
- Stage **explicit task paths**, not a blind `git add .`. Review what will be
  committed and keep secrets, generated diagrams and unrelated changes out.

```sh
git diff
git add -- src/main/java/com/paylink/wallet src/test/java/com/paylink/wallet
git diff --cached --check
git diff --cached
git commit -m "feat: wallet top-up (OpenCode)"
```

Those paths and the commit message are examples for the implementation step;
use your actual changed files and `test:`, `feat:`, `refactor:`, `fix:` or `docs:`
as appropriate. Name the AI tool when it authored more than 50% of the change.
Append the prompt-log row for this task, and update context only when necessary.

## 3. Push and open a PR

Commit the task's changes first; ensure the working tree is clean. Synchronize
with `main` before the first push and again before requesting final review:

```sh
git fetch origin
git merge --no-edit origin/main
```

If there are conflicts, use the conflict procedure below. Validate the resulting
branch, including any merge resolutions:

```sh
git diff --check origin/main...HEAD
git diff --stat origin/main...HEAD
```

Run the Maven Wrapper, **without skipping tests or Spotless**:

```powershell
.\mvnw.cmd verify -B
```

On Linux/macOS use `./mvnw verify -B`. Record failures and skipped tests accurately.
The current application-context test skips itself when Docker is unavailable;
a successful build with that skip is not full PostgreSQL integration validation.
CI also builds the Docker image and must pass before merge.

```sh
git push -u origin feat/wallet-top-up
```

Open a PR with **base `main`**, **compare your task branch**, and complete the
[PR template](../../.github/pull_request_template.md). Open it as a **draft** if
work is unfinished or it only contains the red test. For finished work, open a
ready-for-review PR. Push the final green branch head, not a red-test-only state,
when asking for approval.

Use GitHub's **Pull requests -> New pull request** page. Optionally, if GitHub CLI
is installed and authenticated, an unfinished task can be published with:

```sh
gh pr create --draft --base main --head feat/wallet-top-up
```

For a finished task, omit `--draft`. Do not put tokens in commands or repository
files. Review the PR's **Files changed** tab for unintended changes.

## 4. Continue the same task and merge

For review fixes on the same branch, make focused commits, sync and revalidate
using step 3, then use normal `git push`. Do not open another PR for the same task.
On another computer, fetch and track the existing branch instead of creating a
second branch with the same purpose. If somebody else pushed to your task branch,
start clean and run `git pull --ff-only`; if it diverged, stop and coordinate a
normal merge rather than force-pushing.

Before merge:

1. Confirm the PR has only the intended task, no conflicts, and green CI.
2. Sync with the latest `origin/main` if it advanced; rerun validation and push.
3. Request/renew the required approval **after the final push**. Stale approvals
   are dismissed even for a conflict-resolution or synchronization commit.
4. Resolve review feedback. The maintainer chooses **Create a merge commit** in
   GitHub. Never bypass protection, merge a red-test-only PR, or push to `main`.

If you are the only contributor, arrange an eligible second reviewer rather
than trying to self-approve. Changing the approval policy is a separate explicit
maintainer decision, not part of the normal push workflow.

## 5. After merge / next task

Confirm GitHub shows the PR as **Merged**, and keep the working tree clean:

```sh
git switch main
git pull --ff-only origin main
git branch -d feat/wallet-top-up
```

Delete the remote task branch using GitHub's **Delete branch** button after merge.
Never reuse a merged branch for a new task; repeat step 1 from fresh `main`.
If safe `branch -d` refuses (for example, someone squash-merged), leave it intact
and investigate; do not blindly force-delete. For worktrees, switch to the main
checkout and remove the task worktree only after confirming it has no unique or
uncommitted work, then perform the same safe branch cleanup.

## Recovery and conflict handling

### Already edited files on `main`

Do **not** discard or stash them automatically. While still on `main`, create a
task branch; Git retains the working files:

```sh
git switch -c docs/my-existing-changes
```

Review/stage/commit the intended files there, then use step 3 to fetch, merge
`origin/main`, validate, push and open the PR. This also preserves any accidental
local commits on `main`. If local `main` has unique commits or has diverged, do
not reset it; ask for a safe cleanup plan. A clean new task can be branched
directly from freshly fetched `origin/main` while that cleanup is pending.

### A merge reports conflicts

1. Run `git status` to identify conflicts; inspect both changes and their intent.
2. Edit each conflicting file, preserve both required changes, and remove the
   conflict markers. Ask the other task owner when business meaning is unclear.
   Never accept all of "ours"/"theirs" indiscriminately.
3. Stage the resolved files explicitly: `git add -- <resolved-paths>` (replace the
   placeholder). Review `git diff --cached` and run `git diff --cached --check`.
4. Run the relevant tests/validation, then `git merge --continue`. Rerun the full
   validation in step 3 and push normally; obtain renewed review afterward.

If the merge started with a clean tree and you want to cancel just that merge,
use `git merge --abort`. Never use a hard reset as a conflict-resolution method.

### Habits that reduce conflicts

- Merge prerequisite PRs first, then start dependent tasks from updated `main`.
  Avoid stacked PRs unless their ordering is explicitly coordinated.
- Sync at the start of a work session and before review, after committing local
  edits. Small branches and early integration reduce divergence.
- Coordinate shared hotspots: `pom.xml`, `AGENTS.md`, CI, context files,
  `docs/prompt-log.md`, shared ER includes and Flyway migrations. Append prompt
  rows without reformatting old rows; preserve both branches' entries on conflict.
- Do not include repository-wide formatting, line-ending normalization, file
  moves or generated SVG/PNG output in an unrelated task. Respect `.gitattributes`.
- Coordinate migration version numbers before parallel schema work; never edit
  a migration already merged/applied to a shared environment.
- Review semantic compatibility, not just Git's conflict result: independent
  edits can still disagree on interfaces, business rules or migration ordering.
