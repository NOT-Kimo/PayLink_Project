# Deployment options compared (Z6)

One-page comparison for the PayLink final demo/submission: the team's Docker
laptop (current approach) vs a cloud VM vs managed container hosting.
Cost figures are rough 2026 student-project assumptions, not quotes — the
point is the trade-off shape, not the exact price.

## Comparison

| Dimension | Local Docker host (team laptop) | Cloud VM (e.g. small VPS) | Managed containers (e.g. app/hosting platform) |
|---|---|---|---|
| Direct cost | $0 — existing laptop, Docker Desktop/Engine | ~$5–20/month for a 1–2 vCPU / 2–4 GB instance always on | Free tiers cover demos; paid usage scales with CPU/memory/time and can surprise |
| Scaling | One machine; concurrency = what the laptop handles; sleep/close lid = down | Vertical only: resize instance (restart), manual | Horizontal/autoscaling built in; scales to zero on some tiers (cold starts) |
| Operations burden | Highest manual care: OS patching, Docker updates, runner upkeep — but zero new accounts | Middle: OS patching, firewall, Docker, TLS/ingress yourself | Lowest: platform patches host/runtime; you ship images and set env/secrets |
| Reproducibility for grading | Compose file is the same artifact everywhere; TA can clone and run identically | Same Compose, but host setup steps (user, ports, firewall) drift | Build config hidden in platform settings unless kept as code — hardest for a reviewer to reproduce exactly |
| Data safety | Postgres volume on laptop disk — loss if disk dies; backup = your `pg_dump` discipline | Volume/snapshot tooling available, still your responsibility | Managed Postgres options with automated backups (extra cost/complexity) |
| Networking/demo access | LAN/localhost only unless you expose ports (tunnel/VPN) — fine for a recorded demo and lab discussion | Public IP + DNS + TLS needed for a live link | Public HTTPS URL out of the box — easiest live demo link |
| Secrets handling | Local ignored `.env` on the host (current runbook) | Same files, but on a public host — leak impact is real | Platform secret store; still must never commit values |
| Failure modes | Laptop sleeps, Wi-Fi drops, Docker Desktop stops — demos must be recorded locally anyway | Provider outage, expired card stops billing/instance | Platform outage/limits, cold starts, free-tier eviction |

## Recommendation for this project

Stay on the **local Docker host** for the assessed demo: it is free,
reviewers can reproduce it from `docker compose up --build --wait` on any
machine, and the whole stack (Postgres, app, 3 mock billers, RabbitMQ) runs
identically on a laptop. The costs we accept are the ones the Z5 runbook
controls explicitly: a registered `self-hosted` runner, a persistent host
`.env`, recorded manifests/rollback, and no volume deletion — i.e. we trade
operational convenience for reproducibility and zero cost, which is the
right trade for a graded course submission. A VM would only be preferable if
the demo had to be reachable at a public URL during the lab; managed
containers would trade away the exact reproducibility the graders rely on.
