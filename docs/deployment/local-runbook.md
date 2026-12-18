# Local deployment runbook (Z5)

How a green push to `main` reaches the team Docker host, and how to roll it
back without losing data. The automated path is the `deploy` job in
[`.github/workflows/ci.yml`](../../.github/workflows/ci.yml); this runbook is
the operator procedure behind it and the manual rehearsal checklist.

> **Status (2026-12-18):** job, override and procedure are implemented and
> have now executed for real. A self-hosted Linux runner `paylink-local-wsl`
> (runner 2.339.1, labels `self-hosted` and `paylink-local`, systemd service
> `actions.runner.NOT-Kimo-PayLink_Project.paylink-local-wsl.service`) runs on
> the Ubuntu WSL2 Docker Desktop host, and the persistent host env exists at
> `/home/loq/paylink-local-deployment/.env`. The first real deployment ran
> green on `main` `61dc73b` (run
> [50313104454](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50313104454))
> and the rollback drill passed on the same `paylink-local` project and
> volume. Later main pushes auto-deployed `39ead82` (run 50328439706) and
> `b77ea93` (run
> [50337132652](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50337132652)).
> The `d8ede56` deploy (run 50352763523) failed on a legacy RabbitMQ
> anonymous volume over tmpfs; the `--renew-anon-volumes` fix was then
> verified by the green `def405d` (PR #78 merge) main push run
> [50361309436](https://github.com/NOT-Kimo/PayLink_Project/actions/runs/50361309436),
> whose `build` and `Deploy to local host` jobs both succeeded. See
> `docs/phase-2/evidence.md` (Z5) for the recorded evidence, completed by
> Mariam Azzam; keep the runner host online for future `main` pushes.

## How deployment works

1. **Hosted `build` job** (every push/PR/tag) runs lint, all tests, the
   JaCoCo domain gate, the OpenAPI count, and a Compose smoke. Nothing
   deploys from a branch, PR, or tag.
2. **Only on a push to `main`** (`github.event_name == 'push' &&
   github.ref == 'refs/heads/main'`), the build job also packages the exact
   tested images by commit SHA using
   [`docker-compose.deploy.yml`](../../docker-compose.deploy.yml)
   (`paylink-app:<sha>`, `paylink-electroco:<sha>`, `paylink-aquaco:<sha>`,
   `paylink-topupnet:<sha>`), saves them to a job artifact
   (`deploy-images-<sha>.tar`, 7-day retention), and records their image IDs.
3. **The `deploy` job** (`needs: build`, same push-to-main condition — a
   failed build therefore never deploys) runs on the designated self-hosted
   runner (`[self-hosted, paylink-local]`), serialized by a concurrency group
   with `cancel-in-progress: false` so an in-flight deployment is never
   interrupted. It:
   - snapshots the previous release manifest (previous SHA, running stack,
     image IDs) into `$HOME/paylink-local-deployment/previous-manifest.txt`;
   - loads the SHA-tagged images (`docker load`, **no rebuild**);
   - brings the candidate up as Compose project `paylink-local` with the
     base + deploy files and `--wait`;
   - probes `/actuator/health` (must be `UP`) and `/v3/api-docs` (OpenAPI 3.x);
   - probes one real ElectroCo v2 payment end to end (see below);
   - records the new manifest (SHA, run URL, image IDs) in
     `$HOME/paylink-local-deployment/manifest.txt`.
4. The ElectroCo v2 payment probe registers a synthetic customer, tops up
   `500.00` EGP, pays the ElectroCo fixture bill (`350.00` + `2.50` fee via the
   signed v2 adapter/mock), polls until `Completed` (a live payment can sit in
   `Unknown` until the first +1m status retry, so the probe allows ~150s), and
   asserts the wallet ends at `147.50` available / `0.00` held. It needs a
   working `PAYLINK_LOGIN_JWT_SIGNING_KEY` in the host `.env` (login is part
   of the flow) and never prints tokens. Any failure fails the deploy job
   before the new manifest is recorded. `./scripts/demo.sh success` exercises
   the identical flow manually.

PostgreSQL and RabbitMQ are pulled by their pinned tags in
`docker-compose.yml` on the host; their resolved image IDs are visible in
`docker compose ps`/inspect output captured in the manifest.

## Prerequisites on the Docker host (one-time)

- Docker Engine + Compose v2, and room for the images (app + 3 mocks).
- A GitHub **self-hosted Linux runner** registered with labels
  `self-hosted` and `paylink-local` (Settings → Actions → Runners on the
  repository or organization). Until this exists, `deploy` jobs queue — by
  design, they never fall back to a hosted runner.
- `$HOME/paylink-local-deployment/.env` — the persistent host environment
  (copy from `.env.example` and set real local values: Postgres credentials,
  `PAYLINK_LOGIN_JWT_SIGNING_KEY`, synthetic provisioning accounts if wanted).
  It lives **outside** the runner workspace so checkouts never overwrite it.
  Never print it into logs or manifests. Its credentials must match the
  existing `paylink-local` Postgres volume; changing `POSTGRES_PASSWORD`
  later does not change the volume's password.
- Ports free: app `8080` (or `SERVER_PORT`), mocks `8081–8083`, AMQP `5672`,
  management `15672`, Postgres `5432`.

## Manual rehearsal (same commands the job runs)

From a checkout of the candidate SHA on the host:

```sh
state_dir="$HOME/paylink-local-deployment"
printf 'PAYLINK_IMAGE_TAG=%s\n' "<candidate-sha>" > .release.env

# Load the exact tested images (skip only when rehearsing locally built ones):
# docker load -i deploy-images-<candidate-sha>.tar

docker compose --project-name paylink-local \
  --env-file "$state_dir/.env" --env-file .release.env \
  -f docker-compose.yml -f docker-compose.deploy.yml \
  up -d --no-build --wait --wait-timeout 300 --renew-anon-volumes

curl --fail http://localhost:8080/actuator/health
curl --fail http://localhost:8080/v3/api-docs | head -c 200
docker compose --project-name paylink-local \
  --env-file "$state_dir/.env" --env-file .release.env \
  -f docker-compose.yml -f docker-compose.deploy.yml ps
```

(`SERVER_PORT` may differ — read it from
`docker compose ... config --format json` exactly as the job does.)

Then run the deploy job's **Probe ElectroCo v2 payment** step against this
stack (or the identical manual flow, `./scripts/demo.sh success`) and confirm
the payment reaches `Completed` with wallet `147.50`/`0.00`.

## Rollback drill

Rehearse on the dedicated `paylink-local` project with synthetic data before
relying on it for a real release. The drill was executed on 2026-12-18 on
`paylink-local` against previous main `9c3abd6`, then rolled forward to
`61dc73b`; see `docs/phase-2/evidence.md` (Z5) for the recorded checks.

1. Record the current manifest and data checksums **before** deploying the
   candidate, e.g. wallet/ledger counts for the synthetic accounts:
   `SELECT count(*) FROM ledger_transactions;` and `ledger_entries` (via
   `docker compose exec db psql`) plus a `GET /wallet/transactions` for a
   funded synthetic customer.
2. Deploy the candidate (above) and re-run the health/OpenAPI probes.
3. Roll back by selecting the **previous** SHA's images — the job stores them
   in `$HOME/paylink-local-deployment/previous-manifest.txt`:

   ```sh
   printf 'PAYLINK_IMAGE_TAG=%s\n' "<previous-sha>" > .release.env
   docker compose --project-name paylink-local \
     --env-file "$state_dir/.env" --env-file .release.env \
     -f docker-compose.yml -f docker-compose.deploy.yml \
     up -d --no-build --wait --wait-timeout 300 --renew-anon-volumes
   ```

4. Repeat the probes and the data checks from step 1; counts and the
   synthetic wallet history must be unchanged by the rollback itself.
5. **Never** `docker compose down -v`, remove the `paylink-local` volumes, or
   prune volumes during deploy/rollback — that deletes the ledger. Tearing
   down with `-v` is only for disposable CI/local smoke projects.
6. If the previous images were pruned from the host, reload them from the
   retained job artifact (7 days) or, as a last resort, check out the previous
   SHA and rebuild with the deploy override — and record that you did.

### Migration compatibility rule

Deployments must only carry **backward-compatible** migrations (the previous
release must still run correctly against the migrated schema), because
rollback redeploys old code against the new schema. A breaking migration
requires an explicit, separately approved backup/restore step first, e.g.
`pg_dump` from the `db` container into the state directory before deploying,
with the restore rehearsed on test data — never improvised during an incident.

## Evidence to capture per real deployment

Append to `docs/phase-2/evidence.md` (Z5 section) and keep the job URL:

- run URL, deployed SHA, previous SHA, image IDs (from the manifest),
- probe results (health/OpenAPI; v2 payment probe: payment reference, final
  status, and the `147.50`/`0.00` wallet assertion),
- rollback-drill date, participants, and before/after data-check results.

## Host status and follow-ups (2026-12-18)

1. **Runner registration - done:** `paylink-local-wsl` is registered with
   labels `self-hosted` and `paylink-local` on the Ubuntu WSL2 Docker Desktop
   host; the systemd service
   `actions.runner.NOT-Kimo-PayLink_Project.paylink-local-wsl.service` is
   enabled and active under user `loq`.
2. **Host `.env` - done:** `/home/loq/paylink-local-deployment/.env` exists
   (mode `600`) with freshly generated local-only database/RabbitMQ
   passwords and a valid 32-byte Base64 `PAYLINK_LOGIN_JWT_SIGNING_KEY`;
   values are not committed or printed.
3. **Rollback drill - complete (2026-12-18):** executed on `paylink-local`
   against previous main `9c3abd6`, then rolled forward to `61dc73b` with the
   same volumes and identical data counts (`1/1/3/7/1/1/5/3/3`), completed by
   Mariam Azzam. The previous release artifact is kept at
   `/home/loq/paylink-local-deployment/rollback/deploy-images-9c3abd63837490e059f0311a31946f30bdf53511.tar`.
4. **Follow-up:** keep the WSL distro, Docker Desktop and the runner service
   running so future `main` pushes deploy automatically, and never remove the
   `paylink-local` volumes during deploy/rollback.
5. **Recent main deployments:** after the first deployment, `39ead82` (run
   50328439706) and `b77ea93` (run 50337132652) deployed automatically on
   `paylink-local-wsl`. The manifest before the deploy-fix verification was
   `b77ea93` with V12/Stage B broker flags enabled by Compose. The `d8ede56`
   deploy run 50352763523 failed at "Deploy candidate images" because Compose
   preserved the old RabbitMQ anonymous volume over the new tmpfs mount, so
   RabbitMQ could not read `.erlang.cookie` (`eacces`). The deploy/runbook
   commands now pass `--renew-anon-volumes` to drop that legacy ephemeral
   volume (the PostgreSQL named volume `pgdata` is untouched); main push run
   50361309436 on `def405d` (PR #78 merge) then passed `build` and
   `Deploy to local host` on `paylink-local-wsl`, confirming the fix. If a
   manual stack is already in that failed state, run the same
   `up -d --no-build --wait --wait-timeout 300 --renew-anon-volumes` command.
6. **A4 settlement input:** base Compose mounts the named volume
   `settlement-files` at `/app/settlement-files` and sets
   `PAYLINK_SETTLEMENT_DIR=/app/settlement-files`; the scan cron is
   `PAYLINK_RECONCILIATION_CRON` (default nightly `0 0 1 * * *`, Africa/Cairo).
   Copy a settlement CSV into the running app container with
   `docker compose --project-name paylink-local ... cp <file> app:/app/settlement-files/`;
   the named volume keeps the input across app-only redeploys and rollback.
   See `docs/release/demo.md` for the optional A4 demo.
