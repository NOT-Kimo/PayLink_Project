# Workflow: Log a Prompt

After every significant AI interaction, append one row to `docs/prompt-log.md`.

## Steps

1. Open `docs/prompt-log.md`.
2. Append a new row to the table with these columns:

   | Column              | What to write                                                    |
   |---------------------|------------------------------------------------------------------|
   | Date                | Today's date (`YYYY-MM-DD`)                                     |
   | Author              | Your name or handle                                              |
   | Stage               | e.g. Requirements, Design, Code, Test, Refactor, DevOps         |
   | Tool and model      | e.g. Antigravity / Claude Opus 4, Copilot / GPT-4.1             |
   | Prompt              | Paste your full prompt (or a summary if very long)               |
   | Summary of answer   | 2–3 lines summarising the AI's response                          |
   | Verdict and why     | `Accepted`, `Fixed`, or `Rejected` — with a one-line reason      |

3. Leave the **Verdict** column blank if you haven't decided yet;
   a human fills it in after reviewing.
4. Save the entry locally. If it needs a standalone commit, suggest
   `docs: add prompt-log entry for <topic>` (include the AI tool when required)
   and wait for the user's explicit approval of the scope and exact message.
   Otherwise include the row in the task's proposed commit scope. Logging a
   prompt does not authorize a commit or push; follow the separate approval
   gates in [git-and-pull-requests.md](git-and-pull-requests.md).
