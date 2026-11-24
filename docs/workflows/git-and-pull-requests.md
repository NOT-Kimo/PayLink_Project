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

## Mandatory user approval gates for AI-assisted work

**Do not commit or push automatically.** A request to implement, fix, document,
or prepare a PR does not authorize either action. Git commands below describe
the workflow, not standing permission for an AI agent to execute them.

Before **each commit**, including a merge commit or amendment:

1. Show the branch, exact files/change scope and validation results, including
   known failures or skips.
2. **Suggest** a complete commit message without AI tool names or attribution
   footers; record the tool/model in `docs/prompt-log.md` instead.
   The user approves that exact wording or supplies a replacement; the agent
   must not finalize it independently.
3. Ask explicitly: "May I commit these changes with this message?" and **wait**.
   A message edit without permission to commit is not authorization.
4. Commit only the approved scope with the approved exact message. If the scope
   or message changes, ask again. Each later TDD/review-fix/merge commit needs
   its own approval; do not infer it from approval of the previous commit.

Before **each push**, show the remote, target branch and exact commits that would
be published. Ask explicitly: "May I push these commits to this branch?" and
**wait for separate approval**. Approval to commit does not authorize a push;
approval for one push does not authorize later pushes. Do not use an API, IDE,
script or background job to bypass either gate. An AI agent must also request
explicit permission before merging a PR, which publishes a commit to `main`.

While waiting, leave edits/commits local and report their status. Never treat
silence, a general "continue", or an approved implementation plan as approval
to commit or push.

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
```

Those paths are examples for the implementation step; use your actual changed
files. Append the prompt-log row for this task and update context only when
necessary before presenting the proposed commit scope.

Suggested implementation-step message: `feat: wallet top-up`. Use `test:`,
`feat:`, `refactor:`, `fix:` or `docs:` as appropriate. Keep AI attribution in
`docs/prompt-log.md`, not commit messages. **Wait for explicit commit
and message approval**, then run `git commit -m` using the user's approved exact
message, not the example automatically. Do not push at this step.

## 3. Push and open a PR

After the user approves the task commit and it is created, ensure the working
tree is clean. Synchronize with `main` before the first push and again before
requesting final review, without automatically creating a merge commit:

```sh
git fetch origin
git merge --no-commit origin/main
```

`--no-commit` pauses a true merge before its commit; an up-to-date or fast-forward
result creates no new commit. If a merge is staged, review `git diff --cached`,
run `git diff --cached --check` and relevant validation, then propose its scope
and merge message and wait for explicit commit approval before completing it
with `git commit -m` and the approved exact message. Never substitute
`git merge --no-edit`, which can create a commit without the approval pause.

If there are conflicts, use the conflict procedure below. After any approved
merge commit, validate the resulting branch, including the merge resolutions:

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

Present the exact commits and target `origin/feat/wallet-top-up` to the user.
**Wait for explicit push approval**, separately from commit approval, before:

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

For review fixes on the same branch, propose each focused commit and its message
and wait for approval. Sync and revalidate using step 3; separately request
approval for the next normal `git push`. Neither the previous commit approval
nor the previous push approval covers these new actions. Do not open another PR
for the same task.
On another computer, fetch and track the existing branch instead of creating a
second branch with the same purpose. If somebody else pushed to your task branch,
start clean and run `git pull --ff-only`; if it diverged, stop and coordinate a
normal merge rather than force-pushing.

Before merge:

1. Confirm the PR has only the intended task, no conflicts, and green CI.
2. Sync with the latest `origin/main` if it advanced; obtain approval for any
   merge commit/message, rerun validation and separately obtain push approval.
3. Request/renew the required approval **after the final push**. Stale approvals
   are dismissed even for a conflict-resolution or synchronization commit.
4. Resolve review feedback. The maintainer chooses **Create a merge commit** in
   GitHub and controls its message. If an AI agent is asked to perform the merge,
   it must first present the PR/commit scope and suggested merge message and wait
   for explicit approval of both the commit and its publication to `main`.
   Never bypass protection, merge a red-test-only PR, or push directly to `main`.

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

Review/stage the intended files there, propose the commit scope/message and wait
for explicit approval before committing. Then use step 3 to fetch, prepare any
merge with `origin/main`, validate and request separate push approval before
publishing/opening the PR. This also preserves any accidental local commits on
`main`. If local `main` has unique commits or has diverged, do not reset it; ask
for a safe cleanup plan. A clean new task can be branched directly from freshly
fetched `origin/main` while that cleanup is pending.

### A merge reports conflicts

1. Run `git status` to identify conflicts; inspect both changes and their intent.
2. Edit each conflicting file, preserve both required changes, and remove the
   conflict markers. Ask the other task owner when business meaning is unclear.
   Never accept all of "ours"/"theirs" indiscriminately.
3. Stage the resolved files explicitly: `git add -- <resolved-paths>` (replace the
   placeholder). Review `git diff --cached` and run `git diff --cached --check`.
4. Run the relevant tests/validation. Present the resolution scope and suggested
   merge message, then wait for explicit commit approval. Complete the merge
   with `git commit -m` and the approved exact message; do not let
   `git merge --continue` choose a message/create a commit without this gate.
5. Rerun the full validation in step 3, request separate push approval and only
   then push normally; obtain renewed reviewer approval afterward.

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
