# Flash master — deployment (TEST server first, D-16)

The master (MASTER-MULTITENANT-PLAN §7, ADR-401) runs many organisations in one JVM, each as a full hub behind one front
door at `/o/<slug>`. This document covers the **test** deployment on `myserver` (§12). A production deployment (M9) is
blocked on OD-3 and on the owner's M8 sign-off. Backups and the restore drill (§12 item 5, M8) are under "Backups".

## What runs

| Part | Where | Notes |
|---|---|---|
| `flash-master-master-1` | host network, `127.0.0.1:28443` front door, `127.0.0.1:28444` console | `serve-master`; each organisation's hub binds `127.0.0.1:20000+2·id` and `+1` |
| `flash-master-postgres-1` | own network, published on `127.0.0.1:25432` | role `flash_master` (`LOGIN CREATEDB CREATEROLE`, not a superuser), database `flash_master`, one `flash_org_<id>` database and role per organisation |
| `flash-master-tunnel-1` | host network | Cloudflare quick tunnel to `http://127.0.0.1:28443`; its URL is `FLASH_MASTER_PUBLIC_URL` |

All of it lives in `~/flash-master` with compose project name `flash-master`. It shares nothing with the test hub
(`~/flash-hub`, project `flash-hub`, ports 18443/18444) and publishes nothing on 80/443. The files are in
`tools/master-test-server/`.

Why host networking: the master binds loopback only and speaks plain HTTP (ADR-401 decision 5). In a bridge network the
tunnel could not reach it; on the host's network the tunnel reaches `127.0.0.1:28443` and the console is reached over an
SSH tunnel, as on a real server.

## Secrets (created on the server, never copied off it)

| File | What |
|---|---|
| `data/master.kek` | The master key (`master-init`). It seals every organisation's root key and database password. **Without it no organisation can be opened.** |
| `data/master-listing.pk8` | The organisation list signing key (M4 uses it). |
| `secrets/postgres.password` | PostgreSQL superuser (uid 70 owns its copy). |
| `secrets/master-db.password`, `.pg` | The `flash_master` role's password: the master's copy (root) and PostgreSQL's (uid 70). |
| `secrets/master-admin-<name>.password`, `.otpauth` | A master administrator made by `admin-add.sh`. Import the `.otpauth` line into an authenticator app, or replace it with `master-admin-add --reset-totp`. |
| `secrets/org-<slug>.setup` | The setup address and one-time code of an organisation made by `smoke.py`. |

## First deployment

From the repository root on the PC:

```text
tools\flash-gradle.cmd :server:installDist --no-daemon --no-configuration-cache
tar -C server/build/install -czf %TEMP%\flash-master-app.tgz server
ssh myserver "mkdir -p ~/flash-master"
scp tools/master-test-server/{docker-compose.yml,init-master-db.sh,up.sh,status.sh,down.sh,admin-add.sh,admin_add.py,smoke.py,backup.sh,restore-drill.sh,checks.py,join_checks.py,README.md} myserver:~/flash-master/
scp %TEMP%\flash-master-app.tgz myserver:~/flash-master/
```

On the server:

```text
cd ~/flash-master && sed -i 's/\r$//' *.sh *.py *.yml && chmod +x *.sh
mkdir -p app && tar -xzf flash-master-app.tgz -C app --strip-components=1 && rm flash-master-app.tgz
docker compose config -q
./up.sh                              # secrets, postgres, tunnel, master-init once, master
./admin-add.sh <name>                # first master administrator
python3 smoke.py <name> <slug> <slug2>
```

Before and after, record `docker ps` and `curl -s http://127.0.0.1:18443/health` to show the test hub was not disturbed.

## Database isolation (ERROR-1139)

PostgreSQL lets every role connect to a new database. `init-master-db.sh` therefore revokes `CONNECT, TEMPORARY` from
PUBLIC on `flash_master` and `postgres`, and the master closes each organisation's database itself. On a database made
any other way, run as its owner:

```text
REVOKE CONNECT, TEMPORARY ON DATABASE flash_master FROM PUBLIC;
```

`serve-master` logs a WARN naming the database while it is still open to every role.

## Expected log lines

- `HubKeyStore - Generated a NEW delegate key ... It has no authority until the offline root ...` once per new organisation:
  the master installs that organisation's delegation in the next step (`step=DELEGATION result=done`). It is a warning only
  for a standalone hub.

## Test deployment record (M3-7, 2026-12-09)

- Build `89f1f1ac` (`:server:installDist`). `~/flash-master` did not exist; nothing outside it was changed. The before-state
  (containers, test hub `/health`, SHA-256 of `~/flash-hub/docker-compose.yml` and `.env`) is in
  `~/flash-master/deployments/preflight-20261209T011757Z.txt`.
- `up.sh`: PostgreSQL healthy, tunnel URL published, `master-init` once, master healthy. One master administrator was made
  with `admin-add.sh`; its password and authenticator are in `secrets/` on the server.
- `smoke.py operator alpha-test beta-test`: 24 checks, 0 failures. They cover:
  - console sign-in and the cookie flags;
  - creating two organisations, both answering through the tunnel;
  - the management and console paths answering 404 through it;
  - suspending one with 403 and the sentence while the other keeps working, then Resume;
  - the audit chain.
- Recreating the master brought both organisations back. The test hub stayed `healthy` throughout.
- Memory after start: master 151 MiB, PostgreSQL 92 MiB.

## Test deployment record (M4, 2026-12-09)

- Build `f95abf3d` (the signed organisation list and the tenant console's listing card). No schema change in the master
  or tenant databases.
- Before: the state of every stack is in `~/flash-master/deployments/preflight-m4-20261209T025225Z.txt`.
  `pg_dump -Fc flash_master` is in `deployments/flash_master-before-m4-20261209T025225Z.dump`, and the previous build is
  in `app.prev`. Tarball SHA-256 `1ada9773…df9e`, the same on the PC and on the server.
- Upgrade as above, `master` only. Healthy within seconds; both organisations `running`. No ERROR-1139 warning: the
  `REVOKE` on `flash_master` that was applied by hand in M3-7 is in place.
- `smoke.py operator alpha-test beta-test` (with the M4 checks): 0 failures. The organisation list answers through the
  tunnel. Each bad parameter answers 400. A `%` query is literal. `beta-test` answers 404 with the operator's switch on
  and with it off, while its own switch is off. The operator's switch was put back off.
- **Both switches on, checked live:** no tenant administrator exists on the test server yet (MTEN-06). For this one check,
  `beta-test`'s own switch was set directly with `UPDATE master_orgs SET listed_by_org = 1`, test-only and outside the
  tenant console and its audit. With the operator's switch on, `GET /api/v1/orgs/beta-test` answered 200 through the tunnel,
  and its signature verified with `openssl` under `master-listing.pub`. With the operator's switch off it answered 404.
  The column was set back to 0 at once, and both organisations are unlisted again.
- Rollback for this step: `rm -rf app && mv app.prev app`, recreate `master`. The dump is only needed if a later step
  changes the master schema.

## Test deployment record (M5, 2026-12-09)

- Build `ddfea65e` (join requests). **The tenant schema changes:** `identity` goes to v2 (`hub_invites.bound_spki_sha256`)
  and a new component `orgjoin` v1 creates `org_join_requests`. The master schema does not change.
- Before: `deployments/preflight-m5-20261209T044242Z.txt`. One `pg_dump -Fc` each of `flash_master`, `flash_org_1` and
  `flash_org_2` in `deployments/<db>-before-m5-20261209T044242Z.dump` (mode 600; `pg_restore -l` lists 8, 41 and 41 tables
  of data). The previous build is in `app.prev`. Tarball SHA-256 `708f7402…8fba`, the same on the PC and on the server.
- Upgrade as above, `master` only. Healthy within a minute, both organisations `running`, and both tenant databases read
  `identity|2` and `orgjoin|1` with the new column present. After: `deployments/postflight-m5-20261209T044242Z.txt`; every
  other stack unchanged and the test hub's `/health` `ok`.
- `smoke.py operator alpha-test beta-test` (with the M5 checks): 0 failures. On `beta-test` through the tunnel an unknown
  request answers 404 (not 401), an `Authorization` header 400, a deeper path 401, and a create 404 while unlisted.
- **Listed, checked live:** as in M4, `beta-test`'s own switch was set with `UPDATE master_orgs SET listed_by_org = 1` for
  this one run (no tenant administrator yet, MTEN-06). `smoke.py` then created a signed request, polled it `pending`,
  withdrew it and read it `cancelled`; the column was set back to 0 at once. One `cancelled` row stays in `flash_org_2`
  and is purged by the 30-day retention.
- A first attempt of that run failed only at the console sign-in: the authenticator code had been used by the previous
  run in the same 30-second step, and codes are single use. Rerun in the next step: 0 failures.
- Rollback for this step: `rm -rf app && mv app.prev app`, recreate `master`. The older build ignores the new table and
  column, so the dumps are only needed to undo data, not to run the older build.

## Test deployment record (M6, 2026-12-09/10)

- Build `9bcd84dd`, then the ERROR-1142 fix. **Schemas change:** tenant `admin` goes to v3 (SIMPLE identity and links);
  the master gets `master` v2 (`master_org_logos`) and `mail` v1 (`master_mail_outbox`). No SMTP is set (OD-6), so mail is
  off and every link is shown to the operator.
- Before: `deployments/preflight-m6-20261209T235112Z.txt`. One `pg_dump -Fc` each of `flash_master`, `flash_org_1` and
  `flash_org_2` in `deployments/<db>-before-m6-20261209T235112Z.dump` (mode 600; `pg_restore -l` lists 8, 42 and 42 tables of
  data). `app.prev` is still the M5 build `ddfea65e`; the first M6 build was replaced in place, not kept.
- Upgrade as above, `master` only; healthy in 8 s, both organisations `running`. `smoke.py` then failed 3 checks:
  the console page redirected to itself and the logo upload got 411 (ERROR-1142). Fixed, rebuilt (tarball SHA-256
  `63cfb332…21d4`, the same on both ends), recreated `master` again: `smoke.py operator alpha-test beta-test` 0 failures.
- New with M6: `beta-test` has its first administrator, `smoke-beta-test@example.com`, made by the master and set up through
  the setup link. The password is only in `secrets/org-beta-test-admin.password` (owner-only). The smoke also uploads and
  removes a logo, checks the SIMPLE 404s and `waitingToJoin`, makes a reset link and reads the Mail page.
- After: `deployments/postflight-m6-20261209T235112Z.txt`; every other stack unchanged, test hub `/health` `ok`.
- Rollback: `rm -rf app && mv app.prev app`, recreate `master`. The M5 build has not been tried against `admin` v3 and
  `master` v2; to go back safely, stop the master and restore the three dumps first (`pg_restore --clean -d <db>`).

## Backups (M8)

**The master key is the single most important secret.** `data/master.kek` seals every organisation's root key, database
password, and the encrypted `data.tar.gz.enc` archive (which holds `master-listing.pk8`, every hub's delegate key
`server-identity.pk8`, `data.key`, `join-links.key`, and logos). So `backup.sh` never copies `master.kek` itself. Keep one
copy of `master.kek` apart from the backups, offline, made once after `master-init` (it never changes). Without `master.kek`,
no private key, organisation root key, tenant database password, mailbox payload or admin TOTP seed in the backup can be
opened; non-sealed metadata (organisation slugs, device ids/names, audit rows) and role password hashes still reside in the
`.dump` files and `globals.sql`, so backups must stay private and owner-only.

```text
cd ~/flash-master && ./backup.sh        # prints backups/<UTC>/
```

| File | What |
|---|---|
| `globals.sql` | `pg_dumpall --globals-only`: `flash_master` and every `flash_org_<id>` role with its password hash |
| `<db>.dump` | `pg_dump -Fc` of `flash_master` and every `flash_org_<id>` |
| `orgs.txt` | slug, status and database of every organisation |
| `data.tar.gz.enc` | the data directory without `master.kek` (hub directories, `master-listing.pk8`, `server-identity.pk8`, `data.key`, `join-links.key`, logos), encrypted under `master.kek` (AES-256-CBC, PBKDF2 600k) |
| `kek.txt` | where the master key is and its SHA-256, so a restore can check it has the right key |
| `SHA256SUMS` | a checksum of each file above |

Everything is owner-only (umask 077). `globals.sql` and `<db>.dump` hold password hashes and organisation metadata, so a
backup must stay on the server or on storage as private as it. The databases are dumped while the master runs; each `pg_dump` is one
consistent snapshot of its database, and the data directory is read after them. A file an organisation writes between the two
(an upload in progress) can be in the tar and not in the database, or the reverse; the hub's own startup reconcile drops
both kinds. For a backup with nothing in flight, stop the master first (`docker compose stop master`) and start it after.

Daily, from the server's crontab (`crontab -e`), keeping 14 days:

```text
17 3 * * * cd ~/flash-master && ./backup.sh >> backups/backup.log 2>&1 && find backups -mindepth 1 -maxdepth 1 -type d -mtime +14 -exec rm -rf {} +
```

### Restore drill

```text
cd ~/flash-master && ./restore-drill.sh backups/<UTC>
```

It restores the backup into a separate compose project, `flash-master-drill` in `~/flash-master-drill`, with its own
PostgreSQL and volume, the same build (`app/`, read-only), no tunnel and nothing published. Its master runs on a bridge
network, so the organisation ports on its loopback never meet the live master's. It reads the live `master.kek` and the master
role's password file, read-only. It passes when:

1. every checksum matches and `master.kek` has the SHA-256 the backup recorded;
2. the restored `flash_master` lists the same organisations as `orgs.txt`;
3. the drill master refuses to start without `master.kek` (its error names the missing key), then becomes healthy with it;
4. every active organisation answers `GET /o/<slug>/api/v1/hub`, which needs its root key and database password unsealed
   by the master key.

Then it removes itself (`docker compose down -v` and the directory). `--keep` leaves it running and prints the line that
removes it.

### Restoring for real

On a new server: install the deployment as under "First deployment" but **before `./up.sh`** put the backup and the offline
copy of `master.kek` in place, then:

0. Create the password files and directories before starting PostgreSQL (otherwise Docker creates root-owned directories on
   the bind mounts):
   ```text
   umask 077
   mkdir -p secrets data pgdata && chmod 700 secrets data && chmod 755 pgdata
   head -c 32 /dev/urandom | base64 | tr -d '\n=/+' > secrets/postgres.password
   head -c 32 /dev/urandom | base64 | tr -d '\n=/+' > secrets/master-db.password
   cp secrets/master-db.password secrets/master-db.password.pg
   sudo chown 70:70 secrets/postgres.password secrets/master-db.password.pg
   ```
1. `./up.sh` would run `master-init` and make a new key: instead start only PostgreSQL (`docker compose up -d postgres`),
   copy `master.kek` to `data/` (owner root, mode 600) and decrypt `data.tar.gz.enc` into `data/`:
   ```text
   sudo bash -c 'openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -pass fd:3 -in "$1" 3< <(base64 "$2" | tr -d "\n") | tar -C data -xzf -' _ backups/<UTC>/data.tar.gz.enc data/master.kek
   ```
2. Restore the roles and databases: `psql -U postgres -f globals.sql` (expected errors: `role "postgres" already exists` and
   `role "flash_master" already exists`, because `init-master-db.sh` created `flash_master`). Restore `flash_master` into the
   database `init-master-db.sh` already created (`pg_restore -U postgres --clean --if-exists -d flash_master flash_master.dump`,
   no `-C`), then restore each organisation database with `pg_restore -U postgres -C -d postgres flash_org_<id>.dump`.
3. Update the `flash_master` role's password to match `secrets/master-db.password` created in step 0 (since `globals.sql`
   restores the old hash): `ALTER ROLE flash_master PASSWORD '<new password from secrets/master-db.password>';`.
4. Start the tunnel and the master (`./up.sh`; it skips `master-init` because `master.kek` exists) and check every organisation
   as the drill does.

The organisations' own database passwords are sealed in `flash_master` with the master key, so they come back with it.

## Test deployment record (M8, 2026-12-10)

- Build `c645359f`, made with `-PflashServerDebugCommands=true` (the jar's `flash-server-build.properties` says
  `debugCommands=true`); tarball SHA-256 `a3dfee60…a70b`, the same on both ends. No schema changes.
- Before: `deployments/preflight-m8-20261210T055156Z.txt`. The first `./backup.sh` made `backups/20261210T055233Z/`
  (3 dumps with 10, 43 and 43 tables of data, `data.tar.gz` of 20 entries without `master.kek`, checksums verified). It found
  that `sudo tar` ignored the umask (the archive was 644): fixed in `backup.sh`, and that archive set to 600.
- Restore drill on that backup, against the build it was made with: the first try stopped because the drill's `pgdata` was
  700 and PostgreSQL (uid 70) could not enter it; fixed (755, as the live one) and removed. The second: checksums and key
  match, 2 organisations as in `orgs.txt`, the master **refused to start without `master.kek`** (`/data/master.kek is
  missing`, exit 1), then started and both `alpha-test` and `beta-test` answered. Drill removed; no drill container or
  directory left. The drill ran on `myserver`, not on a fresh machine (the only one available).
- Upgrade as below, `master` only; healthy in about 9 s, both organisations `running`. `smoke.py operator alpha-test beta-test`:
  0 failures, before and after the renewal.
- `docker compose run --rm --no-deps -T master master-debug-renew --data /data --org alpha-test`: `Renewed 'alpha-test':
  serial 2, valid to 2027-03-10T05:56:07Z`, exit 0; audit row `debug-cli org.delegation.renew org:1`. The running hub logged
  `Hub delegation #2 REPLACED` and `Delegation reloaded (serial 2 …)` 36 s later, without a restart.
- After: `deployments/postflight-m8-20261210T055156Z.txt`; every other stack unchanged, test hub `/health` `ok`.
- `python3 checks.py operator alpha-test beta-test` (server-only M8 checks, `tools/master-test-server/checks.py`): 20 PASS,
  0 failures. LOGO-02 (a JPEG with EXIF GPS stored as a clean 256 px PNG), LOGO-03 (GIF, over 1 MB, 8000 px each refused with
  its sentence), MTEN-08 (`flash_org_1` at `NOLOGIN`: Restart 409, `alpha-test` 503 with the sentence, `beta-test` unaffected;
  `LOGIN` back and Restart recovered it). The script gives the role its login back whatever happens.
- MTEN-12, server half: `docker compose restart master` -> healthy; both organisations running and answering; `alpha-test`
  still on delegation serial 2.
- `python3 join_checks.py operator beta-test` (`tools/master-test-server/join_checks.py`): 24 PASS, 0 failures, about 26 s.
  OJR-02/05/07 pass, the server halves of OJR-03/04/08. It turns both listing switches on for the run and puts them back, and
  withdrew all 500 requests it left waiting. One accepted request's member invite (bound to a key the script threw away)
  stays until it expires after 7 days. Smoke afterwards: 0 failures, audit chain intact.
- OJR-06 on a copy: a waiting and an accepted request on `beta-test`, then `./backup.sh` (`backups/20261210T061245Z`) and
  `./restore-drill.sh <it> --keep` (passed again). Only in the drill's `flash_org_2` the two rows' `expires_at_ms` were set to
  the past: both polled `expired` at once, and the sweep wrote `orgjoin.sweep pendingExpired=1 acceptedExpired=1` to
  `admin_audit` and revoked the accepted one's invite. The drill was removed, the live waiting request withdrawn, and the file
  with their poll tokens deleted.
- Rollback: `rm -rf app && mv app.prev app` (the M6 build), recreate `master`. No schema changed, so no dump is needed.

## Test deployment record (ADR-402, 2026-12-12)

- Build `03a406fe` (HEAD `8d87ab2f`, `-PflashServerDebugCommands=true`, `debugCommands=true`); tarball SHA-256
  `adcd9303…2104`, matching on both ends. Full 11-module server suite (138 suites, 1,149/1,149 passed) and Node UI suites
  (146/146 admin, 25/25 master) passed on Linux before deploy. No schema changes.
- Before: `deployments/preflight-adr402-20261212T093306Z.txt` and `./backup.sh` (`backups/20261212T093324Z`, 4 databases /
  3 organisations, 1.4 MiB). `app.prev` holds the M8 build `c645359f`.
- Upgrade: `master` only; healthy in 6 s, all 3 organisations (`alpha-test`, `beta-test`, `soko`) `running`.
- Tunnel URL sync: the host had rebooted ~26 h earlier, rotating `flash-master-tunnel-1` to
  `https://rna-illinois-subsidiaries-peripheral.trycloudflare.com`; `.env` was synced to that live URL and `master` recreated
  (healthy).
- Live verification: `smoke.py operator alpha-test beta-test` -> **54 PASS, 0 failures**; authenticated
  `GET /master/api/v1/monitor` -> **200 OK** (3 orgs running & answering in 3–6 ms, `pg_conns: 16/100`).
- After: `deployments/postflight-adr402-20261212T093306Z.txt`; `flash-hub` compose/env SHA-256 unchanged.
- Encrypted backup drill (audit P0 `J1`, 2026-12-12): updated `backup.sh`, `restore-drill.sh` and `init-master-db.sh` deployed
  to `~/flash-master/`. `./backup.sh` created `backups/20261212T095102Z` with `data.tar.gz.enc` (mode 600, no plaintext
  `*.pk8`/`data.key`); `./restore-drill.sh backups/20261212T095102Z` verified key sealing, refused without `master.kek`,
  restored all 3 active organisations (`alpha-test`, `beta-test`, `soko`), and cleaned itself up (`DRILL PASSED`).
- Rollback: `rm -rf app && mv app.prev app`, recreate `master`.

## Test deployment record (Multi-tenant audit fixes P0+P1+P2, 2026-12-12)

- Build `8c8e8f4d` (`-PflashServerDebugCommands=true`, `debugCommands=true`); tarball SHA-256 `a4a7f1d2…04f` matching on both
  ends, plus updated `admin_add.py` (J9 `select` timeout). Full 13-module host suite passed before deploy (320 suites,
  2,693/2,693 passed; Node UI 149/149 admin, 26/26 master). No schema changes.
- Before: `deployments/preflight-auditfixes-20261212T111817Z.txt` and encrypted `./backup.sh`
  (`backups/20261212T111818Z`, 4 databases / 3 organisations, 1.4 MiB). `app.prev` holds `03a406fe`.
- Upgrade: `master` only; healthy in 6 s, all 3 organisations (`alpha-test`, `beta-test`, `soko`) `running`.
- Live verification: `smoke.py operator alpha-test beta-test` -> **54 PASS, 0 failures**; `./status.sh` loopback & tunnel
  `{"status":"ok"}` at `https://rna-illinois-subsidiaries-peripheral.trycloudflare.com`.
- After: `deployments/postflight-auditfixes-20261212T111817Z.txt`; `flash-hub` compose/env SHA-256 unchanged.
- Rollback: `rm -rf app && mv app.prev app`, recreate `master`.

## Upgrading the master

```text
# PC: build and copy the tarball as above. Server:
cd ~/flash-master && rm -rf app.prev && mv app app.prev && mkdir app && tar -xzf flash-master-app.tgz -C app --strip-components=1
docker compose up -d --no-deps --force-recreate master
```

Always name the service: a recreated tunnel gets a new public URL, which breaks every invite and setup address already
issued (run `./up.sh` again to publish the new one).

## Rollback

- Stop it: `./down.sh`. The test hub is not affected.
- Previous build: `rm -rf app && mv app.prev app`, then recreate `master` as above.
- Remove the test deployment entirely: `docker compose down`, then copy `data/`, `pgdata/` and `secrets/` aside (the KEK is
  in `data/`) before deleting `~/flash-master`.

## Cloudflare accounts (Stream C, ADR-398; written 2026-12-11 without a build, not yet run on the test server)

The master keeps a pool of Cloudflare accounts on its console page **Cloudflare** (open it through the SSH tunnel below). Each
organisation gets its own TURN key (`flash-org-<slug>`) in a primary account, and optionally in a backup used only when the primary
fails. The master reads each account's TURN usage hourly from Cloudflare's GraphQL analytics.

- **API token:** create an *account* API token (never the Global API Key) with **Calls Write** and **Account Analytics Read**
  (names as reported by Cloudflare's API reference; confirm them in the dashboard). "Add account" checks both rights at once by
  creating and deleting a `flash-verify-…` key and running one usage query, and refuses a token that lacks either.
- **Where it is kept:** sealed in the master database with `data/master.kek`; it is typed once in the console and never shown or
  logged again. Nothing goes into `secrets/` or the environment.
- **Warnings:** an account past its "Warn at" percent this month shows a banner on Organisations, writes `cf.usage.warn` to the
  audit and, when SMTP is set up, emails `FLASH_MASTER_ALERT_EMAILS` (comma-separated addresses; master administrators have no email
  of their own). Once per account per month. Usage only warns; nothing is cut off (OD-4).
- **`FLASH_TURN_PROVIDER=cloudflare` is ignored on a master** (a warning is printed). An organisation with no primary account uses the
  master's coturn settings (`FLASH_TURN_URLS`, `FLASH_TURN_SECRET`) as before.
- **Housekeeping:** once a day the master deletes `flash-org-*` and `flash-verify-*` keys older than an hour that no organisation
  uses (left by a crash between steps); keys with other names are never touched.

## Console

```text
ssh -N -L 28444:127.0.0.1:28444 myserver
```

then open `http://127.0.0.1:28444/master/` (MTEN-16). The console is never served through the public URL (MTEN-17).
