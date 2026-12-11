# Deploying the Flash Enterprise Hub on any server

This is the **operator's guide** for standing the hub up on a server you own: a VPS, a
machine in the office, a home server, or a container host. It is written to be followed
without reading the source.

Two companions:

- `docs/plans/HUB-DEMO-RUNBOOK.md` — the *local demo* hub on the developer PC, and the
  concrete **test deployment on `myserver`** (its shell scripts live in
  `tools/hub-test-server/`).
- `docs/security.md` — the threat model this guide refers to (SEC-04, SEC-06, SEC-16,
  REV-10, REV-12, REV-16).

The `2.3.0-beta.1` Hub candidate will use the separate tag `server-v2.3.0-beta.1`. Use disposable
data for the operator beta. The production profile describes the hardening required for
a future rollout. See the [readiness plan](../plans/HUB-READINESS-REMEDIATION.md) for open gates.

---

## 1. What you are deploying

One JVM process — `com.transfer.flash.server.MainKt serve` — that offers, on **one**
public port:

| What | Path | Notes |
|---|---|---|
| Relay (device-to-device chat, files, presence, calls signalling) | `/flash-relay` | WebSocket |
| Client REST API (enrol, directory, announcements, groups) | `/api/v1/...` | bearer token after authentication |
| Invite landing pages | `/invite/enroll`, `/invite/group` | HTTPS links carry the invite in the URL fragment. `/enroll?token=…` serves legacy links. |
| Liveness | `/health` | public, status only |

and, on a **second** listener (loopback by default), the **admin console** at `/admin/`
with its session-authenticated API at `/admin/api/v1/...`.

State lives in one data directory: a SQLite database, the hub's delegate key, a
sealing/key-encryption key (`data.key`), the group join-link key (`join-links.key` and
optional `join-links.prev.key`), the delegation certificate, and the one-time
setup token.

There is no external database, no message queue and no other service to run. A single
small VM is enough for an organisation; the hub holds offline mail in its SQLite mailbox
for devices that are away.

### Scope: what the hub covers, and what it does not

Covered, by the code in this repository:

- Enrolment of devices by invite link, with a device certificate chain signed by the
  organisation root (or a delegated hub key).
- A relay for 1:1 chat, group chat, file/chunk transfer and call signalling between
  devices **of the same organisation**, including devices that are not on the same LAN.
- The directory: departments, departments' admins, groups, members, org-wide people list,
  and **online presence** (`PersonDto.online`, fed from live relay sessions).
- Organisation and department **announcements**, with pinning, search and retention.
- The admin console: devices, invites, departments, groups, join requests, announcements,
  audit, delegation, settings; scoped logins for **department heads**.
- Offline delivery: the mailbox holds messages for an absent device until it returns
  (default TTL 7 days) or the sender's delivery ACK retires them.
- Revocation lists, session expiry, rate limiting, an audit chain, and the management
  endpoints (`/health/detail`, `/metrics`).

Deliberately **out of scope** here:

- It is **not** a general file server, VPN, or chat bridge to other networks.
- It never holds the organisation **root** key in a production deployment (see §5). The
  *test* profile does, and says so loudly.
- The Hub can read Hub-linked group messages (FO-27). Announcements are stored in
  plain text by design (ADR-138). Sealed file payloads use a separate encryption path.
- Presence over the hub is served by REST (`PersonDto.online`, `online` on directory
  members). There is no separate presence push.

---

## 2. Pick your profile first

| | **Try it / test** | **Production** |
|---|---|---|
| Root key | on the server (`FLASH_DEV_EMBEDDED_ROOT=true`) | offline, on a machine you control (`keytool init-root`) |
| Delegation | minted by the hub on first start | `keytool issue-delegation` → `delegation.cert` |
| Root pin | not set | `FLASH_REQUIRE_ROOT_PIN=true` + `FLASH_ROOT_FINGERPRINT=<hex>` |
| TLS | a tunnel or proxy in front (`tlsMode=proxy`), or `none` for a LAN demo | `tlsMode=proxy` behind nginx/Caddy, or `tlsMode=self` with a certificate trusted by clients |
| `FLASH_ALLOW_INSECURE` | `true` | **unset** |
| Admin console | loopback + SSH tunnel | loopback + SSH tunnel (or an authenticated proxy) |

**A test hub must never hold anything real.** With `--dev-embedded-root` the server mints
its own root key: whoever reads that file can mint identities for the organisation.

The `myserver` deployment recorded in `tools/hub-test-server/` is the **test** column.

---

## 3. Requirements

- **A JRE 21** (the image uses `eclipse-temurin:21.0.5_11-jre-alpine`), or Docker.
- **A public HTTPS address.** Devices enrol against `FLASH_EXTERNAL_URL`, and every invite
  link and QR code carries it. It must be `https://` unless `FLASH_ALLOW_INSECURE=true`.
- **A TLS terminator**: a reverse proxy, a Cloudflare tunnel, or the hub itself with
  `tlsMode=self` and a keystore containing a trusted certificate and its chain.
- **Two reachable ports**: the public one (default `8443`) and the management one (default
  `8444`, loopback only).
- **PostgreSQL 14 or newer**, because the schema uses `CREATE OR REPLACE TRIGGER`. Only 18 is
  tested, by the test suite and the compose files. Since 2.4 the
  hub keeps its rows there, not in a SQLite file. See [Database](#database-postgresql) below.
- Disk: the database (devices, directory, mailbox, audit) is small. Count on a few hundred MB
  for a few hundred devices. `/data` still holds the keys and the sealed file chunks, so give
  it a real volume too.
- Outbound access from the server is not needed by the hub itself (no telemetry, no phone
  home).

### Database (PostgreSQL)

Since 2.4 (M1, ADR-394) the hub stores everything except keys and file chunks in PostgreSQL.
It refuses to start without one.

- **One database and one role for the hub.** For example:
  `CREATE ROLE flash LOGIN PASSWORD '...'; CREATE DATABASE flash OWNER flash ENCODING 'UTF8';`.
  The hub creates its tables on first start, so the role must own the database. It needs no
  superuser rights.
- **Point the hub at it** with `FLASH_DB_URL=jdbc:postgresql://<host>:5432/flash`,
  `FLASH_DB_USER=flash` and `FLASH_DB_PASSWORD_FILE=/path/to/password`. The log names only
  the host and the database, never the password or the URL's parameters.
- **The password is a file.** The hub makes it owner-only, and refuses to start if it cannot.
  `FLASH_DB_PASSWORD` also works but logs a warning, because environment variables leak into
  process listings and crash reports.
  - In Docker, give each container its own copy, owned by the user that reads it. That is uid
    `10001` for the hub image and uid `70` for `postgres:18-alpine`. See
    `server/docker-compose.example.yml`.
- **Keep PostgreSQL off the network.** Only the hub talks to it, so do not publish its port.
  If it runs on another machine, require TLS in the URL (`?sslmode=verify-full`).
- **Pool size.** `FLASH_DB_POOL_SIZE` defaults to 10 connections (at most 200). Writes are
  serialised by one advisory lock (MASTER-MULTITENANT-PLAN §5.3), so more connections only
  help readers.
- **One hub per database.** Two hubs on one database would each think they own every row.
- **Moving a 2.3.x hub over.** This is a one-time step:
  1. Start the 2.3.x hub once on its file so its schema is current, then stop it.
  2. Run
     `server migrate-from-sqlite --sqlite /data/flash-hub.db --db-url ... --db-user ... --db-password-file ...`
     against an **empty** database.
  3. Start the 2.4 hub.

  The import:
  - opens the file read-only and never changes it;
  - copies every table in one transaction, so it applies all or nothing;
  - refuses a file whose schema versions are not exactly the 2.3.x ones, and a database that
    already has tables;
  - prints a source/target row count per table.

  Keep the SQLite file until the new hub has been checked.

---

## 4. Build the artifact

Two supported ways.

**A. Distribution on a JRE host** (smallest footprint, no Docker; this is what the
`myserver` test hub does):

```text
tools\flash-gradle.cmd :server:installDist      (Windows, from the repo root; PowerShell: tools\flash-gradle.ps1)
./gradlew :server:installDist                   (Linux/macOS; on a shared PC use the repo's lock script, §36 of AGENTS.md)
```

Result: `server/build/install/server/` — a `bin/server` launcher plus `lib/*.jar` (~52 MB,
62 jars, measured 2026-12-08). Copy that directory to the server and run:

```bash
java -Xmx512m -XX:+ExitOnOutOfMemoryError -XX:+UseG1GC -cp '/opt/flash-hub/app/lib/*' com.transfer.flash.server.MainKt serve
```

**B. Container image** (builds in-image; needs the whole repository as build context):

```bash
docker build -f server/Dockerfile -t flash-hub:local .
docker run -d --name flash-hub \
  -p 127.0.0.1:8443:8443 -p 127.0.0.1:8444:8444 \
  -v flash-hub-data:/data \
  -e FLASH_EXTERNAL_URL=https://hub.example.com \
  -e FLASH_REQUIRE_ROOT_PIN=true \
  -e FLASH_ROOT_FINGERPRINT=<64 hex> \
  flash-hub:local
```

The image runs as an unprivileged user with `/app` read-only and `/data` its only writable
path, and it **sets `FLASH_REQUIRE_ROOT_PIN=true` by default** — so the image will refuse to
start a brand-new organisation until you pin the root fingerprint (that is the point).

> Both `server/build/install/server` and the image build require the **repository**, because
> the hub depends on the shared `:core:hub-protocol` module. They are not published to
> Maven Central.

> **Source layout (M2b, ADR-400).** `:server` (in `server/`) is the runtime: `Main`, `HubServices`, `KeyTool` and the
> engine. The rest of the hub is eight library modules in `server/<name>/`: `foundation`, `identity`, `directory`, `calls`,
> `messaging`, `announcements`, `files` and `admin`. `:server:installDist` builds them all, and `lib/` holds one
> `server-<module>-<version>.jar` each next to `server-<version>.jar`. The build command, the install directory, the
> main class and the image are unchanged. `:server:test` runs every module's tests; the console's Node tests are in
> `server/admin/admin-ui-tests/` (`node --test server/admin/admin-ui-tests/*.test.mjs`).

---

## 5. Create the organisation root key and the hub's delegation (production)

The root key **never goes on the server** (SEC-04). Do this on your own machine:

```bash
# 1. The root key pair. Keep the file and its pass-phrase offline.
server keytool init-root --out ./root  # prompts for a passphrase
# prints, among other things, the ROOT FINGERPRINT (SHA-256 hex) — write it down.

# 2. The hub's own key pair must exist first. Start the hub once (it creates
#    <dataDir>/server-identity.pk8 and server-identity.pub, owner-only), then
#    give `issue-delegation` that public key file.

# 3. Issue the hub a delegation.
server keytool issue-delegation \
  --root-key ./root/root-identity.pk8 \
  --server-pub /path/to/server-identity.pub \
  --scopes enrol:member,enrol:dept_admin,revoke:member \
  --max-devices 1000 --valid-days 365 \
  --out ./delegation.cert

# 4. Copy delegation.cert to the hub's data directory, or point FLASH_DELEGATION_FILE at it.
```

Then start the hub with:

```bash
FLASH_REQUIRE_ROOT_PIN=true
FLASH_ROOT_FINGERPRINT=<the 64 hex characters from step 1>
```

`FLASH_REQUIRE_ROOT_PIN=true` refuses the first delegation unless the fingerprint matches
(REV-16): no trust-on-first-use of whatever file happens to be in the data directory.
Without it, the first delegation that appears is adopted.

`keytool rotate` exists for rotating the delegate key; `keytool` refuses to run against a
newer schema (downgrade protection).

---

## 6. Configuration reference

Command-line values take precedence over environment variables and defaults. Use the spelling
shown for each setting. In particular, set the root-pin requirement to `true` and use `false`
to disable personal group linking. See [`ServerConfig`](../../server/foundation/src/main/kotlin/com/transfer/flash/server/config/ServerConfig.kt)
for supported values and validation.

| Env var | CLI | Default | Meaning |
|---|---|---|---|
| `FLASH_PORT` | `--port` | `8443` | Public listener: relay + REST + enrolment |
| `FLASH_HOST` | `--host` | `0.0.0.0` | Bind address of the public listener |
| `FLASH_ADMIN_PORT` | `--admin-port` | `8444` | Management listener (the admin console) |
| `FLASH_ADMIN_HOST` | `--admin-host` | `127.0.0.1` | Bind address of the management listener. **Keep it loopback** and reach it through an SSH tunnel |
| `FLASH_ADMIN_ON_PUBLIC_PORT` | `--admin-on-public-port` | `false` | Also serve `/admin` on the public port. Leave off |
| `FLASH_DATA_DIR` | `--data-dir` | `./data` | State directory (keys, delegation, setup token, sealed file chunks) |
| `FLASH_DB_URL` | `--db-url` | unset (**required**) | `jdbc:postgresql://<host>:5432/<db>`. See [Database](#database-postgresql) |
| `FLASH_DB_USER` | `--db-user` | unset (**required**) | The database role |
| `FLASH_DB_PASSWORD_FILE` | `--db-password-file` | unset | File with the role's password (made owner-only). Preferred over `FLASH_DB_PASSWORD` |
| `FLASH_DB_PASSWORD` | — | unset | The password itself; works, with a startup warning |
| `FLASH_DB_POOL_SIZE` | `--db-pool-size` | `10` | Connection pool size (1..200) |
| `FLASH_TLS_MODE` | `--tls-mode` | `proxy` | `proxy` (TLS ends in front of the hub), `self` (the hub terminates TLS), `none` (plain HTTP, development only, needs `FLASH_ALLOW_INSECURE`) |
| `FLASH_TRUSTED_PROXIES` | `--trusted-proxies` | empty | Comma-separated addresses/CIDRs of the proxies whose `X-Forwarded-Proto`/`For` headers are believed. **Required in practice for `tlsMode=proxy`** (see REV-10 below) |
| `FLASH_INVITE_ANDROID_FINGERPRINTS` | `--invite-android-fingerprints` | unset | Comma-separated public APK signing certificate fingerprints for verified App Links on this Hub's hostname. See [Invite links](INVITE-LINKS.md) |
| `FLASH_EXTERNAL_URL` | `--external-url` | guessed from host/port, else the detected LAN IPv4 | The public `https://` address devices enrol against. It is baked into invite links and QR codes. It must end with `FLASH_PUBLIC_BASE_PATH` |
| `FLASH_PUBLIC_BASE_PATH` | `--public-base-path` | empty | Since 2.4 (M2). The path the hub is published under when a proxy in front strips it, for example `/o/acme` on a master. Lowercase letters, digits and `-` in `/`-separated segments, no trailing `/`, no `flash-relay` segment. Routes stay at the root inside the hub; only the URLs it generates carry the path. A standalone hub leaves it empty |
| `FLASH_CONSOLE_BASE_PATH` | `--console-base-path` | `/admin` | Since 2.4 (M2). The path a browser opens the console under, when a proxy maps it onto the hub's `/admin` (a master uses `/o/<slug>/console`). Anything other than `/admin` gives the console a cookie and browser storage of its own (`__Secure-flash_admin_<slug>`, `Path=<base>/`), because all organisations on a master share one browser origin |
| `FLASH_ALLOW_INSECURE` | `--allow-insecure` | `false` | Permits `tlsMode=none`, an `http://` external URL and `--dev-embedded-root`. Development only |
| `FLASH_DEV_EMBEDDED_ROOT` | `--dev-embedded-root` | `false` | **Development only**: the hub mints its own root key and delegation. Needs `FLASH_ALLOW_INSECURE` |
| `FLASH_DELEGATION_FILE` | `--delegation-file` | `<dataDir>/delegation.cert` | The root-signed delegation |
| `FLASH_ROOT_FINGERPRINT` | `--root-fingerprint` | unset | 64 hex chars: pin the organisation root key |
| `FLASH_REQUIRE_ROOT_PIN` | `--require-root-pin` | `false` (image: `true`) | `true` requires a configured fingerprint that matches the first delegation. This setting recognises the literal `true` case-insensitively. |
| `FLASH_TLS_KEYSTORE` | `--tls-keystore` | unset | Keystore for `tlsMode=self` (else a self-signed certificate is generated in the data directory) |
| `FLASH_TLS_KEYSTORE_PASSWORD` | `--tls-keystore-password` | unset | Its password |
| `FLASH_SETUP_TOKEN` | `--setup-token` | unset | The one-time first-admin token (≥16 chars). Else the hub creates `<dataDir>/setup-token.txt`, owner-only, and never logs it |
| `FLASH_MANAGEMENT_TOKEN` | `--management-token` | unset | Bearer token (≥16 chars) for `/health/detail` and `/metrics`. Without it only a direct loopback caller (no proxy headers) may read them |
| `FLASH_HUB_NAME` | `--hub-name` | `Flash Hub` | The name devices show in Settings |
| `FLASH_DEVICE_QUOTA` | `--device-quota` | `1000` | Maximum enrolled devices |
| `FLASH_DEVICE_CERT_VALIDITY_DAYS` | `--device-cert-validity-days` | `30` | How long a device certificate lives (1..365). A device renews inside a window derived from it (3 days before / 3 days after for 30 days). The delegation (`keytool issue-delegation --valid-days`, default 90) must outlive lifetime + grace. The Hub logs a warning at startup when it does not. |
| `FLASH_RENEW_EARLY_DAYS`, `FLASH_RENEW_GRACE_DAYS` | `--renew-early-days`, `--renew-grace-days` | derived | Optional fixed renewal window before and after expiry (1..365 days) |
| `FLASH_MAILBOX_TTL_DAYS` | `--mailbox-ttl-days` | `7` | How long the hub holds mail for an absent device |
| `FLASH_CHALLENGE_TIMEOUT_MS` | `--challenge-timeout-ms` | `60000` | Auth challenge validity |
| `FLASH_STUN_URLS` | `--stun-urls` | empty | Comma-separated `stun:`/`stuns:` URLs served by `/api/v1/calls/ice-config` for off-LAN WebRTC calls (HR9) |
| `FLASH_TURN_URLS` | `--turn-urls` | empty | Comma-separated `turn:`/`turns:` relay URLs for symmetric-NAT fallback (`RELAY_ONLY` or fallback policy) |
| `FLASH_TURN_SECRET` | `--turn-secret` | empty | Shared HMAC-SHA1 secret matching coturn `use-auth-secret` / `static-auth-secret` to mint short-lived credentials (≥16 chars in production; keep in environment secret, never CLI) |
| `FLASH_CALL_ICE_TTL_SECONDS` | `--call-ice-ttl-seconds` | `3600` | Lifetime of minted ICE credentials (`60..86400` seconds) |
| `FLASH_CALL_MEDIA_POLICY` | `--call-media-policy` | `DIRECT_PREFERRED_RELAY_FALLBACK` | One of `DIRECT_ONLY`, `DIRECT_PREFERRED_RELAY_FALLBACK`, or `RELAY_ONLY` |
| `FLASH_TURN_PROVIDER` | — | unset | `coturn`, `cloudflare` or `none`; see "Cloudflare TURN" below |
| `FLASH_CF_TURN_KEY_ID_FILE`, `FLASH_CF_TURN_API_TOKEN_FILE` | — | unset | Files with the Cloudflare TURN key id and its API token (see "Cloudflare TURN") |
| `FLASH_ALLOW_PERSONAL_HUB_LINK` | `--allow-personal-hub-link` | `true` | Permits clients to link personal/local groups to this Hub (`false` blocks personal group linking) |
| `FLASH_GROUP_E2EE_MODE` | `--group-e2ee-mode` | `E2EE_REQUIRED` | Organisation group encryption mode: `E2EE_REQUIRED` or `HUB_INSPECTABLE` |

> **Do not pass the two tokens as command-line flags on a shared machine** (SEC-D18-01, audit 2026-10-22): arguments are visible to every local user in the process list. Use the environment variables (a systemd `EnvironmentFile`, a Docker secret or `env_file`) or let the hub create `setup-token.txt`. The `--setup-token` / `--management-token` flags exist for quick local tests only.

### Cloudflare TURN (Stream C, ADR-398; written 2026-12-11 without a build, not yet run on a server)

A standalone hub can take its TURN relays from Cloudflare Realtime TURN instead of coturn. A hub run by a master never reads
these settings: the master's Cloudflare page gives each organisation its own key.

1. In the Cloudflare dashboard (Realtime → TURN) create a TURN key. Keep its **key id** and **API token**; Cloudflare shows the
   token once.
2. On the server, outside the hub's backup tree:
   ```bash
   install -d -m 700 ~/flash-secrets/cloudflare
   install -m 600 /dev/null ~/flash-secrets/cloudflare/turn-key-id     # then paste the key id into it
   install -m 600 /dev/null ~/flash-secrets/cloudflare/turn-api-token  # then paste the token into it
   ```
   Mount them read-only into the container and set:
   ```text
   FLASH_TURN_PROVIDER=cloudflare
   FLASH_CF_TURN_KEY_ID_FILE=/run/secrets/cf-turn-key-id
   FLASH_CF_TURN_API_TOKEN_FILE=/run/secrets/cf-turn-api-token
   FLASH_CALL_ICE_TTL_SECONDS=7200
   FLASH_STUN_URLS=stun:stun.cloudflare.com:3478
   ```
3. Start the hub. It refuses to start when a file is missing or readable by others and names the variable. The log shows
   `Calls: TURN from Cloudflare, key abcdef…, ICE TTL 7200 s` (6 characters of the key id, never the token).
4. Check: an off-LAN call logs `cf.api op=turn status=201 ms=…` once per device per half-TTL (`docs/testing/PROBES.md`). A failing
   Cloudflare gives `fallback=stun`, or internet calls unavailable under `RELAY_ONLY`. LAN calls never ask.

Rollback: remove `FLASH_TURN_PROVIDER` (and the two files) and restart; with `FLASH_TURN_SECRET` and `FLASH_TURN_URLS` set the
hub uses coturn exactly as before.

Subcommands (run with no `serve` argument):

```text
server serve                       run the hub (default)
server healthcheck                 probe /health on loopback; exit 0 = healthy (the Docker HEALTHCHECK)
server keytool init-root|issue-delegation|revoke|rotate
server admin-recovery --username NAME   break-glass: new password + authenticator secret, shown once
server migrate-from-sqlite --sqlite FILE --db-url URL --db-user ROLE --db-password-file FILE
                                   one-time import of a 2.3.x flash-hub.db into an EMPTY PostgreSQL database
server help
```

---

## 7. Put TLS in front (recommended: `tlsMode=proxy`)

The hub then speaks plain HTTP inside your network and believes forwarded headers **only**
from `FLASH_TRUSTED_PROXIES`.

```nginx
server {
    listen 443 ssl http2;
    server_name hub.example.com;

    ssl_certificate     /etc/letsencrypt/live/hub.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/hub.example.com/privkey.pem;

    client_max_body_size 0;          # transfer chunks; do not cap

    location / {
        proxy_pass http://127.0.0.1:8443;
        proxy_http_version 1.1;
        proxy_set_header Upgrade    $http_upgrade;   # /flash-relay is a WebSocket
        proxy_set_header Connection "upgrade";
        proxy_set_header Host       $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-For   $remote_addr;
        proxy_read_timeout 3600s;                    # long-lived sockets
        proxy_send_timeout 3600s;
    }
    # /admin is NOT proxied: keep the console on the hub's loopback listener.
}
```

```bash
FLASH_TLS_MODE=proxy
FLASH_TRUSTED_PROXIES=127.0.0.1            # or the proxy's container subnet, e.g. 172.20.0.0/16
FLASH_EXTERNAL_URL=https://hub.example.com
```

**Why `FLASH_TRUSTED_PROXIES` matters (REV-10).** With `tlsMode=proxy` and no trusted
proxies, every request appears to come from the proxy's address: the per-address limits
(sign-in lockout, connection cap, enrolment) are then **shared by the whole organisation**,
so a few failed sign-ins from one device lock everybody out. The hub logs a configuration
warning at start-up when this is misconfigured.

**Supported scale behind one address (AUTH-01, ADR-222).** Up to about **200 devices behind one public IP** (a campus-sized building) recover within a couple of minutes after the hub restarts. Bearer tokens live in memory, so a restart makes every device sign in again; `POST /api/v1/auth/verify` is therefore limited **per device** (a burst of 5, then one every 5 s), with a generous per-address ceiling (a burst of 600, then 20 a second) so made-up device ids cannot be used to burn signature checks. `GET /api/v1/auth/challenge` and `GET /api/v1/hub` stay limited per address (a burst of 30, then one a second), and the client spreads its first sign-in after a refused token over 0 to 30 s and signs in once for all concurrent requests. **All of this assumes the hub sees each device's real address:** behind a reverse proxy set `FLASH_TRUSTED_PROXIES`, or every device collapses onto the proxy's address and the per-address buckets stop meaning anything.

Caddy (same idea, WebSockets are automatic):

```text
hub.example.com {
    reverse_proxy 127.0.0.1:8443
}
```

### The hub terminating TLS itself: `tlsMode=self`

```bash
FLASH_TLS_MODE=self
FLASH_TLS_KEYSTORE=/etc/flash/keystore.p12
FLASH_TLS_KEYSTORE_PASSWORD=...
FLASH_EXTERNAL_URL=https://hub.example.com:8443
```

Use a certificate whose hostname matches `FLASH_EXTERNAL_URL` and whose chain is trusted
by the shipped Android and desktop clients. The generated self-signed certificate is for
isolated testing with a client configured to trust it. Shipped clients use platform HTTPS
trust and have no option to import the printed TLS fingerprint. The invite pins the
organisation signing root, which is a separate key used to verify Hub credentials.
[Android HTTPS trust defaults, checked 2026-11-07](https://developer.android.com/privacy-and-security/security-config).

### Plain HTTP: `tlsMode=none`

Only with `FLASH_ALLOW_INSECURE=true`, for a LAN demo. The hub logs a warning on every
start.

---

## 8. No Docker: a systemd unit

```ini
# /etc/systemd/system/flash-hub.service
[Unit]
Description=Flash Enterprise Hub
After=network-online.target
Wants=network-online.target

[Service]
User=flash
Group=flash
WorkingDirectory=/opt/flash-hub
EnvironmentFile=/etc/flash-hub.env
ExecStart=/usr/bin/java -Xmx512m -XX:+ExitOnOutOfMemoryError -XX:+UseG1GC -cp /opt/flash-hub/app/lib/* com.transfer.flash.server.MainKt serve
Restart=on-failure
RestartSec=5

# Hardening: the hub needs its data directory and nothing else.
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/var/lib/flash-hub

[Install]
WantedBy=multi-user.target
```

`/etc/flash-hub.env` (owner-only permissions — it carries the setup/management tokens):

```text
FLASH_DATA_DIR=/var/lib/flash-hub
FLASH_TLS_MODE=proxy
FLASH_TRUSTED_PROXIES=127.0.0.1
FLASH_EXTERNAL_URL=https://hub.example.com
FLASH_REQUIRE_ROOT_PIN=true
FLASH_ROOT_FINGERPRINT=<64 hex>
```

---

## 9. First administrator, then invites

1. **Setup token.** Either set `FLASH_SETUP_TOKEN` yourself or read the generated one:
   `cat <dataDir>/setup-token.txt` (owner-only; the hub never logs it).
2. **Create the first admin.** With the console on a loopback port, open an SSH tunnel:
   ```bash
   ssh -N -L 8444:127.0.0.1:8444 user@your-server
   ```
   then `http://127.0.0.1:8444/admin/setup`, paste the token, create the administrator and
   **save the authenticator secret and recovery codes** (shown once). Setup closes after
   the first admin.
3. **Create an invite.** Console → **Invites** → **Create invite**. Choose the role
   (`member`, `dept_admin`) and, if you like, a **department** — the department is
   *optional* for an org admin, and the device can be moved later (§11).
4. **Enrol a device.** Copy the invite link
   (`flash://enroll?server=<url>&token=<token>&root=<fingerprint>`) and, in the app,
   **Settings → Enterprise & Organization → Enrol in Organization**, paste, **Confirm &
   Enrol**. The device then appears in Console → **Devices**.
5. **Invite links are bound to `FLASH_EXTERNAL_URL`.** If that address changes, existing
   links are wrong; create fresh invites.

**Never publish the admin console.** It is a separate listener on purpose: keep it on
loopback, reach it through an SSH tunnel, and never set `FLASH_ADMIN_ON_PUBLIC_PORT=true` on
a public host.

---

## 10. Backups

Everything of value is in the PostgreSQL database and under the data directory (`FLASH_DATA_DIR`):

| File | What it is | If lost |
|---|---|---|
| the PostgreSQL database (`pg_dump`) | devices, directory, groups, announcements, audit, mailbox, sealed-file index | organisation must be re-enrolled |
| `data.key` | seals authenticator seeds and queued mailbox payloads | Startup refuses a missing or mismatched key for a bound database. Restore the matching key. If every copy is lost, the sealed data is unrecoverable and the Hub must be provisioned with a fresh database. |
| `join-links.key` / `join-links.prev.key` | dedicated key (and optional previous-rotation fallback key) sealing v3 Hub group join-link tokens | Active unrevoked v3 join links stop resolving and must be re-issued (`data.key` rotation no longer breaks them when `join-links.key` is kept) |
| `files/` | the sealed file payloads, one directory per `fileId` (ADR-215) | the index survives and every download answers `503` until the sweeper removes those rows after retention |
| `server-identity.pk8` / `server-identity.pub` | the hub's own delegate key pair (owner-only) | issue a new delegation; devices re-enrol |
| `delegation.cert` | the root-signed delegation | re-issue from the root |
| `setup-token.txt` | first-admin bootstrap | regenerate (only matters before the first admin) |

- **Back up the database daily with `pg_dump -Fc`** (a cron job or systemd timer, e.g.
  `docker compose exec -T postgres pg_dump -Fc -U flash flash > flash-$(date +%F).dump`). It takes a consistent snapshot while the hub
  runs, so there is no downtime. Restore with `pg_restore` into an empty database owned by the
  hub's role.
- **Copy `files/` with the database, in the same operation.** The payloads carry no key (the hub
  cannot read them) but they are the half of a transfer that the index points at; a database-only
  restore is honest about it (downloads answer `503`, the sweeper eventually clears the rows) but
  the files the recipients had not fetched yet are then gone. Files are replaceable by re-sending;
  the organisation's trust state is not, so when space is tight back up the database and
  `data.key` first. Take the `pg_dump` and the `files/` copy one after the other. A file that
  arrived in between is not in the dump, and the sweeper removes its chunks.
- **Keep `data.key` in a different place from database backups.** It is the only thing that
  makes a stolen database copy useless on its own; storing them together throws that away.
- Test a restore on a spare machine. Restore the database and file blobs from the same snapshot, restore the matching `data.key` from its separate backup, then verify admin sign-in, mailbox delivery, file download and revocation. Use an isolated listener for the drill.
- `Data key validation failed` means the database has a verifier or older sealed data that the loaded key cannot authenticate. Stop and recover the matching database/key pair. `admin-recovery` also uses the bound key when resetting a lost authenticator.

---

## 11. Day-to-day operations

- **Health**: `GET /health` (public, status only). Because the hub probes itself, the Docker
  healthcheck is `server healthcheck`.
- **Detail and metrics.** `GET /health/detail` and `GET /metrics` require a direct loopback
  caller or `FLASH_MANAGEMENT_TOKEN`. Check `serverVersion` in `/health/detail`, the active
  Hub's `/api/v1/hub` response, or Console → **Settings → About** after deployment.

### Actionable Monitoring Thresholds & Operator Alerts (HR11)

Both `GET /health/detail` (fields `alerts[]`, `mailbox.quarantinedTotal`, `mailbox.oldestAgeSeconds`, `disk`, `delegationDaysRemaining`, `tlsDaysRemaining`) and Prometheus `GET /metrics` evaluate the following alert conditions (`0 = ok`, `1 = warn`, `2 = critical`):

| Alert ID | Prometheus Gauges | Warn Threshold | Critical Threshold | Meaning & Operator Response |
|---|---|---|---|---|
| `unreadable_queue` | `flash_mailbox_quarantined_total`, `flash_alert_unreadable_queue` | `>= 1` row | `>= 10` rows | Stored mailbox payloads failed `HubDataKey` AEAD decryption and were quarantined (`RLY-01`). **Action:** Inspect logs for quarantine entries. If rows multiplied after a restore, stop the Hub, verify `data.key` matches the database snapshot (`server` startup preflight prevents mismatched DB boot), or restore DB + matching `data.key` together. If isolated single-row disk corruption is confirmed, export diagnostic counts and purge stale expired rows once TTL elapses. |
| `oldest_queued_mail` | `flash_mailbox_oldest_age_seconds`, `flash_alert_oldest_mail` | `>= 259200` s (72 h) | `>= 518400` s (144 h) | Undelivered messages are sitting near the default 7-day mailbox TTL without recipient `FLASH_RECV_ACK`. **Action:** Check Console → **Devices** for offline/stalled clients, inspect WebSocket connectivity and `flash_mailbox_sweep_failures_total`, and verify device notifications/sync health before TTL eviction occurs. |
| `disk_pressure` | `flash_disk_usable_bytes`, `flash_disk_used_ratio`, `flash_alert_disk_pressure` | `(>= 80% used AND <= 4 GiB free) OR <= 512 MiB` free | `(>= 92% used AND <= 1 GiB free) OR <= 128 MiB` free | Hub data volume is filling with encrypted files, WAL pages, or audit history. **Action:** Inspect `/admin/api/v1/files/stats`, reduce `fileRetentionDays` / `globalStoredBytes` in Console → **Settings** if appropriate, check WAL checkpoint (`flash_db_wal_pages`), and expand disk storage before SQLite writes fail. |
| `delegation_expiring` | `flash_delegation_days_remaining`, `flash_alert_delegation_expiry` | `<= 14` days remaining | `<= 3` days remaining | The Hub's root-signed delegation certificate (`delegation.cert.json`) is approaching expiration; an expired delegation halts enrollment, renewal, and relay handshakes. **Action:** Run offline `keytool issue-delegation` with the organisation root key (a higher serial), deploy the replacement certificate to the Hub data directory, and confirm reload / revocation of superseded signer serials if rotating early. |
| `tls_cert_expiring` | `flash_tls_cert_days_remaining`, `flash_alert_tls_expiry` | `<= 14` days remaining | `<= 3` days remaining | Direct TLS leaf certificate (`tlsMode=self`) is approaching expiration. **Action:** Renew/rotate the certificate or check reverse-proxy ACME renewal immediately so clients do not encounter TLS failures. |

When any `critical` alert is active while the SQLite database still responds, `/health` and `/health/detail` report `"status": "degraded"` (`HTTP 200`, keeping admin recovery reachable) whereas database probe failure reports `"status": "down"` (`HTTP 503` on `/health`).
- **Audit**: Console → **Audit**. Entries are chained and signed with the delegate key.
- **Rate limits** (per device or per address, whichever the route uses): sign-in/verify,
  enrolment, admin login, directory sync, people listing, announcements, and sealed-file
  uploads/reads. A refused request answers `429` with `Retry-After`. Device checks that exceed
  them are a misconfiguration, not an outage.
- **Quota**: `FLASH_DEVICE_QUOTA` caps enrolled devices.
- **Sealed files** (ADR-215): Console → **Settings** carries `maxFileBytes` (default 50 MB),
  `fileRetentionDays` (7), `deviceStoredBytes` (500 MB) and `globalStoredBytes` (5 GB). A change
  applies to the next upload; uploads already started keep the size they declared. Disk use is
  `GET /admin/api/v1/files/stats`. The hub stores ciphertext it cannot read, so a file on disk
  is not a privacy problem but it is a disk-space problem: reaching `globalStoredBytes` refuses new
  uploads with `429 ERR_QUOTA_EXCEEDED`, while a physically full disk fails that one upload (the
  client can retry) until the sweeper frees expired files on its next pass.
- **Locked-out administrator**: `server admin-recovery --username <name>` on the server's
  own console prints a one-time password, a new authenticator secret and recovery codes, and
  ends that admin's sessions.
- **Logs**: to stdout/stderr, so `docker logs`, `journalctl -u flash-hub`, or the compose
  log. Log hygiene means no names, no tokens and no secrets in them.

### Departments and department heads

- A **department** is created in Console → **Organization → Departments**. Its editor manages
  the department's **admins**; it does not list its members.
- **Membership is changed from Devices**: Console → **Devices** → open the device → the
  **Department** field → Save. Several devices at once: tick them → **Move to department**.
- Only an **organisation administrator** may move a device between departments. Each move
  requires step-up confirmation, including bulk actions. Department heads see devices in their
  assigned departments and can approve join requests only for devices currently in their scope.
- The registry and directory change immediately. The hub invalidates the previous bearer and
  closes the device's relay session when its department changes. Reconnection picks up the
  new registry scope. The certificate's department field updates when it is renewed.

### Upgrades

Stop the hub and take a consistent pre-upgrade snapshot of its data directory. Keep the
matching `data.key` under separate access controls. Keep the old distribution with the
snapshot. Install the candidate, start it, verify its version and run the restore and
enrolment checks on the isolated test hub.

Since 2.4 the schema lives in PostgreSQL, and every component starts again at version 1
(ADR-394). A 2.3.x hub can not read it. To move a 2.3.x hub, follow "Moving a 2.3.x hub over"
in [Database](#database-postgresql). To roll back to 2.3.x, start the old distribution on the
SQLite file you kept. That loses every write made since the import.

On the 2.3.x line, the identity schema reached v3, and an older binary refused newer schema
state at startup. To roll back across that boundary, stop the new hub, preserve its
current data for investigation, and restore the **entire pre-upgrade data directory**
along with its matching key and old distribution. This restore rolls back all Hub writes
since the snapshot.

---

## 12. Security checklist (production)

- [ ] `FLASH_REQUIRE_ROOT_PIN=true` and a real `FLASH_ROOT_FINGERPRINT`.
- [ ] `FLASH_ALLOW_INSECURE` unset; `FLASH_DEV_EMBEDDED_ROOT` unset. The organisation root
      key lives offline, never on the hub.
- [ ] Public address is `https://` and matches `FLASH_EXTERNAL_URL`.
- [ ] `FLASH_TLS_MODE=proxy` with `FLASH_TRUSTED_PROXIES` listing the proxy, or
      `tlsMode=self` with a real certificate.
- [ ] The admin console is bound to loopback (`FLASH_ADMIN_HOST=127.0.0.1`, default) and is
      **not** reachable from the internet. No `FLASH_ADMIN_ON_PUBLIC_PORT`.
- [ ] `FLASH_SETUP_TOKEN` and `FLASH_MANAGEMENT_TOKEN` are long, random and secret; the env
      file is owner-only.
- [ ] The data directory is owner-only and is backed up with `data.key` stored separately.
- [ ] `/admin/api/v1/setup/status` shows `setupOpen:false` once the first admin exists.
- [ ] At least two administrators, so one lost authenticator is not an outage. No real data
      before these are true.

---

## 13. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| Startup: `externalUrl must be https://` | `FLASH_EXTERNAL_URL` is http | set the https address, or `FLASH_ALLOW_INSECURE=true` for development |
| Startup: `tlsMode 'none' ...` | `tlsMode=none` without the opt-in | `FLASH_ALLOW_INSECURE=true`, or use `proxy`/`self` |
| Startup: `--dev-embedded-root ...` refusal | embedded root without the opt-in | do not use it in production; for a test set `FLASH_ALLOW_INSECURE=true` |
| Startup warning about `FLASH_TRUSTED_PROXIES` | `tlsMode=proxy` with no trusted proxies | set it, or the whole organisation shares one rate-limit bucket |
| The hub refuses to adopt the delegation | `FLASH_REQUIRE_ROOT_PIN=true` with a wrong/absent fingerprint | set `FLASH_ROOT_FINGERPRINT` to the value `keytool init-root` printed |
| Devices enrol but cannot relay | `/flash-relay` Upgrade headers not forwarded | enable WebSocket proxying and a long `proxy_read_timeout` |
| Everything is `429` after a burst | shared per-address bucket (see above) | fix `FLASH_TRUSTED_PROXIES` |
| Console unreachable | it is on the management port, loopback | SSH tunnel `-L 8444:127.0.0.1:8444`, then `http://127.0.0.1:8444/admin/` |
| Devices show "hub out of date" | hub build predates a client route | update the hub; the client degrades gracefully |
| A file says "This hub cannot carry files yet" | the hub predates sealed files (no `maxFileBytes`, or it is 0) | update the hub to a build with hub files (ADR-215) |
| A file says "This file is X, and the hub accepts up to Y per file" | larger than `maxFileBytes` | raise it in Console → Settings, or send it on the same network (a direct transfer has no limit) |
| A file says "Files can only go through the hub when content sealing is on for <name>" | the recipient has not published a sealing key | the recipient opens the app once while signed in to the hub; sealing publishes itself |
| A file waits with "The hub cannot be reached…" for a long time | the device cannot reach the hub address | check the device's network and the hub's TLS/proxy; the transfer continues by itself when it is back |
| A recipient sees "This file is no longer on the hub" | it came online after `fileRetentionDays`, or the sender cancelled | ask the sender to send it again; raise retention if this is common |
| A group file reaches the members on the sender's network but not the others | the group is not linked to the hub (a group file uses the hub only for a hub-linked group), or the sender's device has no hub | only a group that came from the hub's roster (hub-linked) uses the hub; a group made only on phones keeps the direct path, so link it through the hub's group roster; check the sender is signed in to the hub |
| A group member sees "This file is no longer on the hub" at once | the sender deleted the message for everyone (that also deletes the file), or the member was removed from the group | ask the sender to send it again; a removed member cannot fetch |
| The Files card in Console → Settings refuses a number | it is outside the bound the message names | enter a whole number inside the shown range; the per-file limit cannot exceed the whole-hub amount |

---

## 14. The `myserver` test deployment (worked example)

`tools/hub-test-server/` is the checked-in copy of a real, live deployment:
`docker-compose.yml` (the hub + a Cloudflare quick tunnel, own compose project `flash-hub`,
own network, own data directory, **loopback-only** host ports `18443`/`18444`, nothing on
80/443), plus `up.sh` / `status.sh` / `down.sh`.

Why it is built the way it is, and what to copy from it into a production layout:

- The distribution is built on the developer PC and **mounted read-only** at `/app`, so the
  server needs no JDK and no Gradle — useful on a small or ARM host. The production
  equivalent is `scp`-ing `server/build/install/server/` to `/opt/flash-hub/app/` and
  starting it with a JRE.
- `FLASH_TRUSTED_PROXIES` is the compose subnet, because the tunnel (the "proxy") lives on
  that network.
- `FLASH_EXTERNAL_URL` is the tunnel's current URL; `up.sh` recreates the hub whenever it
  changes, and `status.sh` warns when the two disagree.
- It carries `FLASH_ALLOW_INSECURE=true` and `FLASH_DEV_EMBEDDED_ROOT=true` because it is a
  **test** hub. Production must use §5 and §12.

Its [deployment README](../../tools/hub-test-server/README.md) gives the build and swap
commands. Preserve any existing `data.bak` under a dated sibling directory before running
`deploy.ps1`, which replaces that slot. Verify the candidate version via the loopback
management endpoint before running HUBREADY-01–05.

---

## 15. Device checks this leaves owed

Deploying a hub is where the still-unverified hub features get their first real test. They
are listed, one by one, in `docs/testing/TEST-BACKLOG.md` — the `HUB-*`, `HUBR-*`,
`ANN-*`, `ORGT-*`, `DEPH-*`, `PRIV-*` and `HUBT-*` series — with the exact steps and pass
conditions. Record results there (§35 of `AGENTS.md`), not in this guide.

### Offline revocation support on clients

For a physical check, use HUBREADY-04 and compare the received list version with the Hub's published version. Look for `org.revocation.lan result=APPLIED` on the receiving client. A device that is offline from the Hub needs a reachable same-root client with a still-valid cached TLS binding and a newer verified list. If the version has not moved, check the clients' versions and leases and allow one ten-minute exchange window. Use device-ID revocation when the device must lose offline organisation access. A serial-only revocation remains enforced by the Hub.

An `org.revocation.storage operation=load` event indicates unavailable or invalid saved state. Restore the matching client state from a trusted copy or escalate for recovery, then check the current published version before permitting offline access. Preserve evidence of the prior revocation floor. For root-signed imports, carry forward existing delegation revocations in the new signed list.
