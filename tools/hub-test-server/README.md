# Flash Hub - TEST deployment on `myserver`

An **insecure test hub** for the Flash apps, running on its own.

This directory is the **record of what runs on `myserver`** (`~/flash-hub/`); that host's copy is
the live one. Refresh it after editing here:

```text
scp tools/hub-test-server/{docker-compose.yml,up.sh,status.sh,down.sh,README.md} myserver:~/flash-hub/
ssh myserver 'cd ~/flash-hub && sed -i "s/\r$//" *.sh *.yml && chmod +x *.sh'
```

(`sed` because a copy that came through a shell pipe can arrive with CRLF line endings, which
`bash` refuses. `scp` never does this; a pipe can.)

- `./up.sh` — start (or refresh) and print the temporary public URL.
- `./up.sh --fresh` — wipe this hub's data first (fresh organisation).
- `./status.sh` — state, URL, health, console instructions.
- `./down.sh` — stop it (data is kept).

## Deploy a new build (one script)

From the repo root, in PowerShell 5.1 (the owner's prompt) or any shell:

```text
powershell -File tools\hub-test-server\deploy.ps1              # build + pack + upload + swap + wait for healthy
powershell -File tools\hub-test-server\deploy.ps1 -SkipBuild   # reuse server\build\install\server
powershell -File tools\hub-test-server\deploy.ps1 -Rollback -RestoreData  # restore the matching app and pre-upgrade data
```

It packs the build as one `.tgz` (a recursive `scp` of 57 jars is slow), keeps the previous code in `app.prev` and a copy of
`data/` in `data.bak` (`data/` is root-owned, so the copy uses `sudo`; the step runs with `ssh -t` so a password prompt works),
and fails unless the container reports `healthy`. The hub is only down for the swap. Before the
deploy, preserve any existing `data.bak` and matching `app.prev` outside those rotating paths.
Check `serverVersion` in `/api/v1/hub` after the swap. A binary-only rollback requires compatible
schemas. Across identity schema v3, restore the matching pre-upgrade data and key with the old
app. See the [operator guide](../../docs/deploy/HUB-SERVER-DEPLOYMENT.md#upgrades).

For Android App Links, add the test APK's public SHA-256 signing certificate fingerprint to
`FLASH_INVITE_ANDROID_FINGERPRINTS` in the server's `.env`. The Hub service passes this setting to
the app and publishes `/.well-known/assetlinks.json`. Build the APK with the current tunnel
hostname as `-PflashInviteLinkHost=<hostname>` for both invite routes. Recreate only the Hub service
to keep the tunnel hostname. See [Flash invite links](../../docs/deploy/INVITE-LINKS.md).

## Moving to PostgreSQL (2.4, M1, ADR-394) — one time

> **`deploy.ps1` does not do this.** It only swaps `app/`. A 2.4 build started with the old compose file refuses to start
> (`FLASH_DB_URL is not set`), and `deploy.ps1` then reports the hub unhealthy. Do the steps below once, by hand, before
> the first 2.4 deploy. Done on `myserver` on 2026-12-07 (see `logs/handoff.md` for the backup path and the result).
>
> Name the service in every `docker compose up`. A bare `docker compose up -d` may recreate the tunnel, and a recreated
> quick tunnel gets a **new public URL**, which strands every enrolled device.

1. Build on the PC (`tools\flash-gradle.cmd :server:installDist`), pack `server/build/install/server` into a tarball,
   copy it to the box and unpack it into `~/flash-hub/app.new`.
2. Stop the hub **before** copying `data/`, so the SQLite file is quiet and its WAL is folded in:

   ```text
   B=deployments/pre-m1-$(date -u +%Y%m%dT%H%M%SZ); mkdir -p $B
   cp -a docker-compose.yml up.sh .env $B/ && sudo cp -a app $B/app
   docker compose stop hub && sudo cp -a data $B/data
   sudo sha256sum data/flash-hub.db $B/data/flash-hub.db    # must match
   ```

3. Copy the new `docker-compose.yml` and `up.sh` from the repo and check them with `docker compose config -q`. Create the
   password files (the first block of `up.sh`). `postgres:18-alpine` runs as uid 70, so its copy needs
   `sudo chown 70:70`, after the `chmod 600`. Then run `docker compose up -d postgres` and wait for `healthy`.
4. Import with the new build, from a one-off container on the compose network:

   ```text
   docker compose run --rm --no-deps -v "$PWD/app.new:/app:ro" --entrypoint java hub \
     -cp '/app/lib/*' com.transfer.flash.server.MainKt migrate-from-sqlite \
     --sqlite /data/flash-hub.db --db-url jdbc:postgresql://postgres:5432/flash \
     --db-user flash --db-password-file /run/flash/db.password
   ```

   It prints one line per table (source rows, target rows) and exits 0 only when every count matches. It never
   writes to `flash-hub.db`. On `myserver` it took 9 s for 39 tables and 141,966 rows (140,174 of them audit rows).
5. Run `mv app app.pre-m1 && mv app.new app`, then `docker compose up -d --no-deps --force-recreate hub`. Check that
   `/health` answers and that the startup log says `Database: PostgreSQL postgres:5432/flash`. Check that
   `/api/v1/hub` still returns the old `serverId`. Then sign in to the console and check that an enrolled phone
   reconnects without re-enrolling (PGSQL-01/02).

   `/health` reports `degraded` whenever an alert is critical. Before you suspect the database, read
   `docker compose exec -T hub wget -qO- http://127.0.0.1:8443/health/detail`. On 2026-12-07 the only alert was
   old queued mail that came across from SQLite.

**Rollback:** run `docker compose stop hub`. Restore `docker-compose.yml` from the backup folder, then
`mv app app.m1 && mv app.pre-m1 app`, then `docker compose up -d --no-deps --force-recreate hub`. The SQLite file in
`data/` is unchanged, so the hub comes back as it was before the move. Anything written after the move exists only in
Postgres and is lost. The `postgres` service can then be stopped with `docker compose stop postgres`.

## What lives where

| Path | What |
|---|---|
| `docker-compose.yml` | the hub + the Cloudflare quick tunnel, own project `flash-hub` |
| `app/` | the hub distribution (`:server:installDist`), built on the developer PC |
| `data/` | hub keys: delegate key, `data.key`, delegation, sealed file chunks (and, before 2.4, the SQLite database `flash-hub.db`) |
| `pgdata/` | since 2.4: the PostgreSQL data directory of the `postgres` service |
| `secrets/` | since 2.4: the database password, one owner-only copy per container (created by `up.sh`) |
| `.env` | setup token, hub name, the live tunnel URL |

## Isolation from the other apps on this host

Own compose project name, own docker network (`172.31.250.0/24`), own data
directory, and only two **loopback** host ports: `18443` (hub) and `18444`
(admin console). Nothing is published on 80/443, and no other container, unit or
file on this host is touched.

## This is a test hub — read before using it with anything real

It runs with `FLASH_ALLOW_INSECURE=true` and `FLASH_DEV_EMBEDDED_ROOT=true`
(see `docs/plans/HUB-DEMO-RUNBOOK.md`, `docs/security.md` SEC-04): the
organisation **root key is kept on the server** and the hub mints its own
delegation. A production hub keeps the root offline (`keytool init-root` /
`issue-delegation`) and sets `FLASH_REQUIRE_ROOT_PIN=true`.

Also: the public URL is a **Cloudflare quick tunnel**, so it is only as private
as its unguessable hostname, and it **changes whenever the tunnel container is
recreated**. Run `./status.sh` to read the current one.
