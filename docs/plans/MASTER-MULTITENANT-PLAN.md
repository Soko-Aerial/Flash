# Master server, organisation list, request to join, simple tenant console (Stream M)

**Status:** PLANNED, not built. Owner decisions D-1..D-6, D-9..D-14, D-16 and D-18 (2026-12-07) are in [`FLASH-MASTER-ROADMAP.md`](FLASH-MASTER-ROADMAP.md) §1. Do not re-ask them.

**Second round of owner answers (2026-12-07), already built into this plan:**
- **Console:** master organisations get a simplified console with no phone proof, no approver phone, optional TOTP, and no recovery codes or key screens. Self-hosted servers keep today's strict console (D-13, §10.1).
- **Email:** password reset and email change work by email, and the master can send a reset or change an admin's email (D-14, §10.6).
- **Logos:** organisations upload a logo during onboarding (D-18, §10.7).
- **Test deployment:** everything is deployed and tested on the test server before any formal deployment (D-16, §12).

**Required reading:** [`IMPLEMENTER-EXPECTATIONS.md`](IMPLEMENTER-EXPECTATIONS.md), before any code.

**ADRs:**
- ADR-394 (Postgres)
- ADR-395 (master and tenant runtimes, custodial roots, path URLs)
- ADR-396 (organisation list and join requests)
- ADR-397 (simple tenant console auth)

**Quality contract:** [`HUB-QUALITY-CONTRACT.md`](HUB-QUALITY-CONTRACT.md) applies to every phase.

**Test IDs:** `PGSQL-01..04`, `MTEN-01..15`, `MDIR-01..04`, `OJR-01..16`, `CONS-01..10`, `MAIL-01..08`, `LOGO-01..04` in `docs/testing/TEST-BACKLOG.md`.

---

## 1. What the owner asked for, in one picture

```text
                          https://<master>            (domain decided later: OD-3)
                                   │
          ┌────────────────────────┼───────────────────────────────────────────┐
          │ Master front door (public port)                                     │
          │  /api/v1/orgs ............ signed organisation list (app first run) │
          │  /console ................ "enter your email" → your org's console  │
          │  /.well-known/assetlinks.json  one App Links file for every org     │
          │  /o/<slug>/... ─────────► tenant runtime <slug> (loopback port)      │
          │  /o/<slug>/console/... ─► tenant runtime <slug> admin (loopback)     │
          └────────────────────────┬───────────────────────────────────────────┘
          Master console (loopback 8444, TOTP required): create/suspend orgs, listing switch
                                   │
        ┌──────────────────────────┼──────────────────────────┐
   tenant runtime "acme"     tenant runtime "kumasi-tech"   ...   (today's HubServices, one per org)
   DB flash_org_1            DB flash_org_2
   data dir orgs/1/          data dir orgs/2/
        └──────────── PostgreSQL server: flash_master + flash_org_<id> ... ──┘

Self-hosted hub (D-12): the same server program in "standalone" mode: one org, Postgres, invite links only, never listed.
```

## 2. Glossary (use these words in code, docs and UI)

| Term | Meaning |
|---|---|
| **Master** | The server that lists organisations and hosts tenant runtimes. It is **not** an organisation (D-1). |
| **Organisation / tenant / org** | One customer organisation. In code: `Org` for master records and `TenantRuntime` for the running hub. |
| **Slug** | The organisation's URL name: `^[a-z0-9](?:[a-z0-9-]{1,30}[a-z0-9])$` (3–32 chars). Reserved: `admin api console master o health well-known invite static assets www flash`. |
| **Tenant runtime** | One `HubServices` instance for one organisation, inside the master JVM |
| **Standalone** | Today's single-organisation hub (self-hosted), now on Postgres |
| **Listing** | The organisation list the app shows. An entry is visible when `listing_allowed_by_master AND listed_by_org AND status = 'active'` (D-6). |
| **Join request** | A device's request to join a listed organisation. An org admin accepts or rejects it (D-11). |

## 3. Facts about the current server and app (checked 2026-12-07)

| Fact | Where |
|---|---|
| One hub = one organisation = one root key. `serverId = sha256(rootPublicKey)`. | `server/src/main/kotlin/com/transfer/flash/server/auth/EnrollmentService.kt:114` |
| The org name is the env var `FLASH_HUB_NAME`. There is no org table. | `server/src/main/kotlin/com/transfer/flash/server/config/ServerConfig.kt:56,170,253` |
| One database file `flash-hub.db`, raw JDBC over HikariCP (`hikaricp 5.1.0`), SQLite driver. | `server/src/main/kotlin/com/transfer/flash/server/storage/ServerDatabase.kt`, `HubServices.kt:226`, `Main.kt:171` |
| Writers serialise with `BEGIN IMMEDIATE` (`ServerDatabase.immediate`). Component migrations sit in `schema_migrations(component, version)`. | `server/src/main/kotlin/com/transfer/flash/server/storage/Tx.kt`, `server/src/main/kotlin/com/transfer/flash/server/storage/Migrations.kt` |
| Files with SQL: `admin/AdminAuthService.kt`, `admin/AuditLogger.kt`, `announcements/AnnouncementStore.kt`, `directory/HubGroupJoinLinks.kt`, `directory/OrganizationDirectory.kt`, `files/FileStore.kt`, `identity/IdentityStore.kt`, `mailbox/MailboxQueue.kt`, `mailbox/MailboxSchema.kt`, `mailbox/MailboxStore.kt`, `storage/*`. SQLite-only constructs: `INSERT OR` (17 hits in 9 files), `BEGIN IMMEDIATE` (12/9), `PRAGMA` (14/3), `AUTOINCREMENT` (4/3), `last_insert_rowid` (1), FTS5 (7, `AnnouncementStore`), `sqlite_master` (1). | `grep` on 2026-12-07; M0 redoes it exactly |
| `HubServices.build(config, clock, database?, limits, scheduler)` builds the whole hub. `FlashServerEngine` owns a Ktor Netty `embeddedServer` with a public connector (default 8443) and an admin connector (default 8444, loopback). | `server/src/main/kotlin/com/transfer/flash/server/HubServices.kt:100-200`, `server/src/main/kotlin/com/transfer/flash/server/core/FlashServerEngine.kt:87-235` |
| The CLI subcommands are `serve` and `keytool` (`init-root`, `issue-delegation`, `revoke`, `rotate`). Root keys are **P-256**. A root key found in the data dir refuses startup. | `server/src/main/kotlin/com/transfer/flash/server/Main.kt:41-50`, `server/src/main/kotlin/com/transfer/flash/server/KeyTool.kt:60-366`, `HubServices.kt:208-217` |
| Invites: `EnrollmentService.createInvite(config.externalUrl, InviteScope(...))`. `InviteScope(department, allowedGroups, role, expiry, maxUses, autoJoinGroups, note, createdBy)`. Tokens are stored hashed in `hub_invites`. | `server/src/main/kotlin/com/transfer/flash/server/auth/EnrollmentService.kt:31-40,173`, `server/src/main/kotlin/com/transfer/flash/server/identity/IdentityStore.kt:169-199`, `server/src/main/kotlin/com/transfer/flash/server/admin/AdminApi.kt:618,657,857` |
| Enrolment: `POST /api/v1/enroll`, with proof of possession over `HubAuth.enrollProofBytes(token, deviceId, spki, serverId)`. The client uses the device **identity key** (`crypto.identityPublicKeyEncoded`, P-256). | `server/src/main/kotlin/com/transfer/flash/server/auth/EnrollmentService.kt:245-338`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/EnterpriseEnrollmentClient.kt:70-114` |
| Admin auth: password (PBKDF2) plus **required** TOTP (`admin_users.totp_secret TEXT NOT NULL`), a setup-token wizard, a browser step-up key and an optional approver phone. Roles `ORG_ADMIN` and `DEPT_HEAD`. | `server/src/main/kotlin/com/transfer/flash/server/admin/AdminAuthService.kt:157-198,271-411,568`, `server/src/main/kotlin/com/transfer/flash/server/admin/StepUpAuth.kt:16-44`, `server/src/main/kotlin/com/transfer/flash/server/admin/ConsoleScope.kt` |
| The console JS uses absolute paths: `createApi({ base = '/admin/api/v1' ... })`. | `server/src/main/resources/admin-ui/js/api.js:47` |
| Client URL handling: `HubUrlPolicy.baseUrl` keeps any path (it strips only `/flash-relay` and a trailing `/`). **`HubUrlPolicy.sameHub` compares host and port only**, so two organisations on one master would look like "the same hub". | `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicy.kt:75-95` |
| The client holds one org: `EnterpriseTrustStore.credentials: StateFlow<EnrollmentCredentials?>`. Also `EnterpriseHub.enroll` and `EnterpriseHub.unenrol`. This already matches D-2. | `core/security/.../enterprise/EnterpriseTrustStore.kt:29-40`, `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/EnterpriseHub.kt:561-650` |
| There is no first-run organisation step. Enrolment starts only from Settings ("Organization hub", `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashSettingsScreen.kt:1662-1668`) or from a deep link (`ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashEnrollDialog.kt`, `app/src/main/java/com/transfer/flash/MainActivity.kt:1440-1482`, `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt:1747-1770`). | |
| App Links: exact `android:path="/invite/enroll"` and `/invite/group` on hosts from the Gradle properties `flashInviteLinkHost` and `flashHubInviteLinkHost`. | `app/src/main/AndroidManifest.xml:151-167`, `app/build.gradle.kts:12-45` |
| Relay: WebSocket at `HubContract.PATH_RELAY = "/flash-relay"`. No TLS channel binding was found in `server/src/main`, `core/hub-protocol` or `core/enterprise` (grep for `exportKeyingMaterial`, `tls-exporter`, `SSLSession` on 2026-12-07), so a proxy hop does not break authentication. **M0 re-verifies this by reading the relay handshake.** | `core/hub-protocol/src/commonMain/kotlin/com/transfer/flash/core/hubprotocol/HubContract.kt:27` |

---

## 4. Phase M0: inventories (no product code)

Write `docs/plans/master/M0-INVENTORY.md` with these four tables, each produced by grep plus reading, never from memory.

1. **SQL inventory.** For each file in §3 row 4:
   - every SQL statement, with its line number;
   - the SQLite constructs it uses;
   - the exact Postgres rewrite, following the §5.4 mapping table;
   - every column that holds a millisecond timestamp or a count. These become `BIGINT`, because SQLite `INTEGER` is 64-bit and Postgres `INTEGER` is 32-bit.

   Also list every `catch` that looks at SQLite error codes or messages: grep `SQLITE_`, `SQLiteException`, `errorCode`, `message.contains`.
2. **Process singletons.** Every `object`, companion `val` with state, static cache or file path that `HubServices` assumes is "the only hub in this process": logger names are fine; caches and metrics registries are not. For each one, say whether two `HubServices` in one JVM would collide, and how M3 fixes it (pass an instance in, or key by tenant).
3. **URL builders.** Every place that builds an absolute URL or cookie path from `externalUrl`, `"/admin"`, `"/api/v1"`, `"/invite"` or `PATH_*`, on the server (Kotlin and admin-ui JS) and in the client (`core/enterprise`, `app`, `desktop`, `ui/chat`).
5. **Package import graph** (input to M2b, §6b): for each package under `server/src/main/kotlin/com/transfer/flash/server/`, the other server packages it imports, and the classes it uses from each.
4. **Relay handshake check.** Quote the relay handshake code and say whether anything is bound to the TLS session, the client IP or the Host header. If anything is, **stop and tell the owner**: the front-door design (P-1) would need changing.

**Exit:** the inventory is committed, and ADR-394/395 are amended with any surprise found.

---

## 5. Phase M1: server on PostgreSQL (standalone mode)

**Goal:** today's single-organisation hub runs on Postgres with no behaviour change, and every existing server test passes against Postgres. Owner decision D-3 and ADR-394.

### 5.1 Dependencies (pre-approved by D-3; versions checked on the day)

| Dependency | Use | Rule |
|---|---|---|
| `org.postgresql:postgresql` (JDBC driver) | runtime | Current stable from https://jdbc.postgresql.org |
| `io.zonky.test:embedded-postgres` + `io.zonky.test.postgres:embedded-postgres-binaries-bom` | `testImplementation` only | It runs real Postgres binaries without Docker, which the Windows dev box needs. Pin the binaries BOM to the same Postgres major as production (§5.6). |
| `org.xerial:sqlite-jdbc` | kept, but **only** for the `migrate-from-sqlite` command (§5.7) | Already present; move it out of the main data path |

Add each one to `gradle/libs.versions.toml` and `gradle/verification-metadata.xml` the way `hikaricp` was added (`git log -p -S hikaricp`).

### 5.2 Configuration (env and config-file names follow the existing `ServerConfig` pattern)

| Env | Config key | Default | Meaning |
|---|---|---|---|
| `FLASH_DB_URL` | `dbUrl` | (required) | `jdbc:postgresql://<host>:5432/<db>` |
| `FLASH_DB_USER` | `dbUser` | (required) | Role name |
| `FLASH_DB_PASSWORD_FILE` | `dbPasswordFile` | (required unless `FLASH_DB_PASSWORD`) | Path to a file holding the password (permissions checked like the other key files via `SecureFiles`) |
| `FLASH_DB_PASSWORD` | – | – | Allowed, but logged as a startup warning: "prefer FLASH_DB_PASSWORD_FILE" |
| `FLASH_DB_POOL_SIZE` | `dbPoolSize` | 10 (standalone) | Hikari maximum pool size |

Startup refuses, with the existing `HubStartupException` style, when `FLASH_DB_URL` is missing or is not `jdbc:postgresql:`. The startup log prints the host and database name, **never** the password or full URL parameters.

### 5.3 `ServerDatabase` changes

- **Constructor:** `ServerDatabase(jdbcUrl, user, password, maxPoolSize)`. Remove the SQLite pragmas, WAL handling, `auto_vacuum` and `incrementalVacuum`. Every caller of `incrementalVacuum` is updated; Postgres autovacuum replaces it. Record the removal in the inventory.
- **Probe:** `probe()` runs `SELECT 1` and measures latency. `DatabaseProbe.walPages` and `walCheckpointedPages` become always `null`; keep the fields so `/health/detail` stays compatible, and document it in `docs/protocol.md`.
- **`immediate(block)`** (Tx.kt) becomes:

  ```kotlin
  conn.autoCommit = false
  conn.prepareStatement("SELECT pg_advisory_xact_lock(?)").use { it.setLong(1, WRITE_LOCK_KEY); it.execute() }
  val r = block(conn); conn.commit(); r   // rollback on throw, restore autoCommit in finally
  ```

  `WRITE_LOCK_KEY = 0x464C_4153_4855_4231L` ("FLASHUB1"). This keeps SQLite's exact semantics (one writer at a time per database), so no store's read-then-write logic changes. Optimising lock granularity is out of scope; record it as a future item.
- **`withTransaction`:** a plain transaction at `READ COMMITTED`.
- **`withConnection`, `io` and `ioTransaction`:** unchanged.

### 5.4 SQL mapping rules (apply exactly; anything not covered → stop and add a row here)

| SQLite | Postgres |
|---|---|
| `INTEGER` column | `BIGINT` (all of them: timestamps, counters, booleans stored as 0/1; keep the 0/1 values so Kotlin code is unchanged) |
| `INTEGER PRIMARY KEY AUTOINCREMENT` | `BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY` |
| `last_insert_rowid()` | `INSERT ... RETURNING <id>` |
| `BLOB` | `BYTEA` |
| `REAL` | `DOUBLE PRECISION` |
| `TEXT` | `TEXT` |
| `INSERT OR IGNORE` | `INSERT ... ON CONFLICT DO NOTHING` |
| `INSERT OR REPLACE` / `REPLACE INTO` | `INSERT ... ON CONFLICT (<pk cols>) DO UPDATE SET <every non-pk col> = EXCLUDED.<col>`. **Check each site:** SQLite REPLACE deletes then inserts, so it resets omitted columns to defaults and fires delete cascades. Write in the inventory whether the site relied on that |
| `LIKE` (case-insensitive for ASCII in SQLite) | `ILIKE` with `ESCAPE '\'`, unless the site needs case sensitivity (state which) |
| two-argument `MAX(a,b)` / `MIN(a,b)` | `GREATEST(a,b)` / `LEAST(a,b)` |
| `GROUP_CONCAT(x, sep)` | `string_agg(x, sep)` |
| `PRAGMA table_info(t)` / `sqlite_master` | `information_schema.columns` / `information_schema.tables` (`table_schema = current_schema()`) |
| `strftime(...)` / `datetime(...)` | Compute in Kotlin; pass epoch milliseconds as parameters |
| Constraint failure detection by message | SQLState `23505` (unique), `23503` (foreign key), `23514` (check) via `SQLException.sqlState` |
| FTS5 table + triggers (`announcement_fts`) | A generated column `search tsvector GENERATED ALWAYS AS (to_tsvector('simple', coalesce(<title>,'') || ' ' || coalesce(<body>,''))) STORED` + `CREATE INDEX ... USING GIN (search)`. Query: `search @@ to_tsquery('simple', ?)` with `?` built in Kotlin by splitting the user query into tokens of letters and digits only (`\p{L}\p{N}`), each turned into `token:*`, joined with ` & `. Empty after cleaning → the existing `LIKE` fallback path, as `ILIKE`. Read the real column names from `AnnouncementStore` |

### 5.5 Migrations

- **One squashed baseline step per component.** Each component (`identity`, `directory`, `admin`, `audit`, `mailbox`, `announcements`, `files`, `joinlinks`, and whatever M0 finds) gets **one** new Postgres step at **version 1**, holding the full current schema in Postgres DDL. The old SQLite steps are deleted from the main code path, but their last versions are copied into `SqliteImportVersions.kt` (§5.7).
- **Migrator:** keeps downgrade protection. `schema_migrations` becomes `(component TEXT PRIMARY KEY, version BIGINT NOT NULL)`.
- **Idempotent DDL:** keep `CREATE TABLE IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS`, as the Migrator KDoc asks.

### 5.6 Tests

- **Test database helper:** `server/src/test/kotlin/com/transfer/flash/server/testing/PostgresTestDatabase.kt`.
  - One embedded Postgres per test JVM, started lazily in a `companion object`, stopped by a JVM shutdown hook.
  - `fun fresh(): ServerDatabase` creates `CREATE DATABASE t_<16 hex random>` and returns a `ServerDatabase` on it.
  - `close()` drops the database.
- **Replace every test use** of `ServerDatabase.IN_MEMORY_JDBC_URL` or a temp SQLite file with `PostgresTestDatabase.fresh()`. List them in the inventory.
- **New tests:**
  - (a) advisory-lock serialisation: two threads in `immediate` never interleave (a counter with a sleep inside);
  - (b) BIGINT round-trip of `Long.MAX_VALUE - 1` in a timestamp column;
  - (c) announcement search: prefix match, a multi-word AND, punctuation-only query → fallback, a 5 000-row search under 200 ms;
  - (d) the unique-violation mapping for each store that relied on SQLite messages;
  - (e) downgrade protection still refuses.
- **Gate:** `:server:test` is fully green on Postgres, with no test skipped or weakened (quality contract §5.2). The run time goes in the phase report.

### 5.7 `migrate-from-sqlite` command

`server migrate-from-sqlite --sqlite <path to flash-hub.db> --db-url <jdbc:postgresql:...> --db-user <u> --db-password-file <f>`

1. Open the SQLite file **read-only**.
2. Refuse unless every `schema_migrations` row equals the versions in `SqliteImportVersions.kt` (the last SQLite release's versions). The message names the mismatch and says "start the 2.3.x hub once on this file to bring it up to date, then retry".
3. Refuse unless the target database is empty (no Flash tables).
4. Run the Postgres migrations on the target.
5. Copy every table in foreign-key order inside one Postgres transaction, in batches of 1 000 rows. Map BLOB → BYTEA. Then fix identity sequences: `SELECT setval(pg_get_serial_sequence(t, id), max(id))`.
6. Print the row counts per table, source vs target. The command exits non-zero on any mismatch.
7. **Never** modify the source file.

Test it with a SQLite fixture built by the **old** schema code: keep a copy of the old SQLite DDL in the test resources (`server/src/test/resources/sqlite-2.3.x-schema.sql`, produced in M0 from the code before M1 changes it).

### 5.8 Deployment files

- **`server/docker-compose.example.yml`:**
  - Add a `postgres:<major>-alpine` service (use the current major version from postgresql.org; record it), with:
    - a named volume;
    - `POSTGRES_PASSWORD_FILE` from a Docker secret;
    - healthcheck `pg_isready`.
  - The `hub` service gets `depends_on: postgres: condition: service_healthy`.
- **`tools/hub-test-server/docker-compose.yml`:** the same change.
- **`docs/deploy/HUB-SERVER-DEPLOYMENT.md`:** a new "Database" section covering:
  - the variables;
  - backups (`pg_dump -Fc` daily + restore test);
  - the upgrade path from 2.3.x via `migrate-from-sqlite`.

**Exit:** the §5.6 gate is green; `PGSQL-01..04` are written; ADR-394 is ACCEPTED, with the measured `:server:test` duration; progress and handoff are updated.

---

## 6. Phase M2: a hub under a base path; the app path-aware

**Goal:** a hub can serve as `https://host/o/<slug>` behind a proxy that strips `/o/<slug>`. Standalone at `/` keeps working.

### 6.1 Server

- **New `ServerConfig` fields:**
  - `publicBasePath: String = ""` (env `FLASH_PUBLIC_BASE_PATH`; regex `^(/[a-z0-9-]+)*$`; no trailing slash);
  - `consoleBasePath: String = "/admin"` (env `FLASH_CONSOLE_BASE_PATH`, same regex).
- **`externalUrl`** must then end with `publicBasePath`. Startup refuses a mismatch. Add a test.
- **Routing stays at the root inside the tenant.** The **proxy strips** `/o/<slug>` for public routes and maps `/o/<slug>/console/...` → `/admin/...` (§7.6). The tenant **never** trusts `X-Forwarded-Prefix`; it uses its configured `publicBasePath` and `consoleBasePath` when it **generates** URLs. That covers:
  - invite links (`createInvite(externalUrl, ...)`, already including the path);
  - the setup URL (`setupUrlFor`);
  - cookie `Path` attributes;
  - `Location` headers;
  - the console HTML.
- **Console HTML/JS.** The server injects `<html data-base="<consoleBasePath>">` when serving `admin-ui/index.html`. `api.js` reads `document.documentElement.dataset.base` and uses `${base}/api/v1` instead of the hard-coded `/admin/api/v1`. Every `href` and `fetch` in `admin-ui/js` that starts with `/admin` is changed to use the base (fix them from the M0 URL inventory). The Node tests (`server/src/test/resources/admin-ui-tests` or wherever `announcements.test.mjs` lives) gain one test that renders with `data-base="/o/acme/console"` and asserts the API calls go to `/o/acme/console/api/v1/...`.
- **`AdminWeb.originAllowed`:** already compares against `externalUrl`. Add a test with a path-carrying `externalUrl`.

### 6.2 Client

- **`HubUrlPolicy.Parsed`** gains `path: String`: everything after the authority up to `?`/`#`, without a trailing `/`, and with a trailing `/flash-relay` removed.
- **`sameHub(a, b)`** requires an equal host, effective port **and path**.
- **Tests in `HubUrlPolicyTest`:**
  - `https://m.example/o/acme` vs `https://m.example/o/acme/` → same;
  - `.../o/acme` vs `.../o/acme/flash-relay` → same;
  - `.../o/acme` vs `.../o/beta` → different;
  - root vs `/o/acme` → different;
  - uppercase path → different (paths are case-sensitive).
- **Relay URL:** find where the relay URL is built from the hub URL (grep `PATH_RELAY` in `core/enterprise`). Assert with a test that `https://m.example/o/acme` gives `wss://m.example/o/acme/flash-relay`.
- **Invite parsing:** `flash://enroll?server=https%3A%2F%2Fm.example%2Fo%2Facme&...` and `https://m.example/o/acme/invite/enroll#<b64>` must both parse with the path intact. Find the parsers (Android `MainActivity`, desktop `DesktopShell` single-instance handoff, `ui/chat` enroll dialog) and add a test each.
- **App Links (`AndroidManifest.xml`):** add one more intent filter, keeping the existing exact-path filters for self-hosted hubs:

  ```xml
  <intent-filter android:autoVerify="true">
      <action android:name="android.intent.action.VIEW" />
      <category android:name="android.intent.category.DEFAULT" />
      <category android:name="android.intent.category.BROWSABLE" />
      <data android:scheme="https" />
      <data android:host="${flashMasterHost}" />
      <data android:pathPattern="/o/..*/invite/enroll" />
      <data android:pathPattern="/o/..*/invite/group" />
  </intent-filter>
  ```

  Add `flashMasterHost` to `app/build.gradle.kts` next to `flashHubInviteLinkHost`, with the same host regex, from Gradle property `flashMasterHost`. The default is the existing `flashHubInviteLinkHost`, so builds without a master stay valid. Check `pathPattern` behaviour against the current Android docs for `<data>` and record the URL and date in `docs/android-platform-notes.md` (owner rule §13).

**Exit:** a standalone hub at `/` passes every test; a hub configured with `publicBasePath=/o/acme` behind a test proxy passes the M2 tests; `MTEN-01..03` are written.

---

## 6b. Phase M2b: split the server into Gradle modules (owner, D-19)

**The owner (2026-12-07):** *"we should decide the server into modules after m2 ... can we import the modules or libraries later to build like our own backend"*.

**Count:** 9 modules in M2b (`foundation`, `identity`, `directory`, `messaging`, `calls`, `announcements`, `files`, `admin`, `runtime`), plus `master` (M3) and `mail` (M6) later, for 11 in total. `calls` was added on the owner's question "why isn't there calls in the module" (2026-12-07): it is small today (about 200 lines) but is where all of Stream C's server code goes.

**Goal:** turn the single `:server` Gradle module into separate modules with written dependency rules, so that:
- (a) M3's master is a module that **uses** the hub modules instead of reaching into them;
- (b) the modules can later be published and imported to build another backend, ours or a customer's.

**This is a pure refactor.** No behaviour, wire, database or console change. Every test passes before and after, unmodified except for package moves.

### 6b.1 Today (measured 2026-12-07, lines of Kotlin per package in `server/src/main/kotlin/com/transfer/flash/server/`)

| Package | Lines | Package | Lines |
|---|---|---|---|
| `admin` (+ `resources/admin-ui`) | 5 368 | `relay` | 1 996 |
| `directory` | 3 528 | `mailbox` | 1 299 |
| `auth` | 3 227 | `files` | 1 267 |
| `announcements` | 1 751 | `identity` | 1 201 |
| `storage` | 699 | `core` | 682 |
| `observability` | 546 | `config` | 511 |
| `invites` | 31 | root (`HubServices`, `Main`, `KeyTool`, `HubDataKey`, `ServerVersion`) | rest |

### 6b.2 Target modules

| Module | Contains | May depend on |
|---|---|---|
| `:server:foundation` | `config`, `observability`, `storage` (Postgres `ServerDatabase`, `Tx`, `Migrator`), `HubDataKey`, clock and limiter utilities, the error body (`respondError`/`respondJson`) | `:core:hub-protocol`, `:core:common`, libraries |
| `:server:identity` | `identity`, `auth` (enrolment, certificates, revocation, bearer/principal), `invites` | `foundation` |
| `:server:directory` | `directory` | `foundation`, `identity` |
| `:server:messaging` | `relay` (except the call files below), `mailbox` | `foundation`, `identity`, `directory` (through the interfaces the code uses today; M0 lists them), `calls` (only the `CallSignalPolicy` interface) |
| `:server:calls` | Today: `relay/CallConfigRoutes.kt` (`CallIceService`, `callConfigRoutes`), and the active-call bookkeeping now inside `RelayFrameRouter` (`ActiveCallKey`, `isActiveCall`, `trackCallSignal`, `callSignalAction`, about 80 lines), extracted behind an interface `CallSignalPolicy { fun mayForward(callId, from, to, action, now): Boolean; fun onForwarded(callId, from, to, action, now) }`. Later: Stream C's `TurnCredentialProvider`, `CoturnProvider`, `CloudflareTurnProvider`, `CloudflareApi`, the account-pool use (C1), usage reading (C2) and the SFU control plane routes (C3) | `foundation`, `identity` |
| `:server:announcements` | `announcements` | `foundation`, `identity`, `directory` |
| `:server:files` | `files` | `foundation`, `identity`, `directory` |
| `:server:admin` | `admin` + `admin-ui` resources | every feature module above |
| `:server:runtime` | `HubServices`, `core` (`FlashServerEngine`), `Main`, `KeyTool`, `ServerVersion`: the wiring and the executable | all of the above |
| `:server:master` (built in M3) | the master | `runtime` (it builds `HubServices`), `foundation` |
| `:server:mail` (built in M6) | Angus Mail, outbox | `foundation` |

**Rules** (checked by a test, §6b.4):
1. Feature modules never depend on each other except as listed. `admin` and `runtime` are the only modules that see everything.
2. A feature module never depends on `runtime` or `admin`.
3. No cycles.
4. Everything a module does not export is `internal`. A cross-module call that needs a class to become `public` gets a narrow interface in the owning module instead. Widening a class to `public` only to compile is a banned shortcut (quality contract §5.7).
5. The `:server` path keeps working as a build alias: `:server:runtime` produces the same fat jar under the same name, and the Docker image and compose files change only their build path.

**If M0's package import graph shows a cycle the table above does not allow** (likely between `auth`, `directory` and `relay`): stop. Write the cycle and the proposed interface into the implementation log, amend this table in the same commit, and only then move code. Do not break a cycle by merging modules without writing it down.

### 6b.3 Steps

1. M0 adds a fifth inventory: **the package import graph** (`grep -h "^import com.transfer.flash.server" ` per package, deduplicated), drawn as a table "package → packages it imports". This is the input to the table above.
2. Create the modules with the existing convention plugins from `build-logic` (read how `:core:*` modules are declared; copy that pattern, do not invent a new one).
3. Move packages one module at a time, bottom-up: foundation → identity → directory → calls → messaging/announcements/files → admin → runtime. For `calls`, the call-signal forwarding itself (frame decode, offline/revoked checks, queueing) **stays** in `messaging`'s `RelayFrameRouter`, because it rides the same socket as every other frame. Only the policy and bookkeeping move behind `CallSignalPolicy`. `RelayFrameRouterTest`'s call-signal tests must pass unchanged, and a new `CallSignalPolicyTest` covers the extracted logic (TTL of the active-call entry, hangup/reject/busy ending it, invite needing contact policy). **Commit after each module**, with `:server` tests green at every commit.
4. Tests move with their code. Shared test helpers (`PostgresTestDatabase`, the fake clock, the Ktor test host setup) go into a `testFixtures` source set of `:server:foundation`. If the build-logic setup cannot use test fixtures, use a `:server:testing` module; record which.
5. Update the Docker build, `tools/hub-test-server`, `docs/deploy/HUB-SERVER-DEPLOYMENT.md`, CI scripts and `AGENTS.md` §5 for the new paths.
6. **Publishing is not part of M2b.** The modules are only made publishable: group `com.transfer.flash.server`, Maven coordinates written down, no publication. Publishing them for outside use (JitPack, like the client SDK) is a separate owner decision (OD-7), taken when someone actually wants to build on them.

### 6b.4 Tests

- **Module boundary test:** a test in `:server:runtime` (or a Gradle check task) reads every module's declared dependencies and fails on any edge not in §6b.2. Mutation-check it: add a forbidden dependency and watch it fail.
- **The whole suite:** `:server:test`, run as the aggregate of all module test tasks. Same test count as before the split (paste both counts), 0 failures. Admin UI Node tests are unchanged.
- **The jar:** the fat jar starts, `/health` answers, and a test device enrols. This is a smoke test on the test server (D-16), backlog `SRVMOD-01`.

**Exit:**
- all steps done;
- the module table is accurate;
- the boundary test is green and mutation-checked;
- `SRVMOD-01` run on the test server;
- ADR-400 ACCEPTED.

## 7. Phase M3: the master service

### 7.1 Commands (added to `Main.kt`'s dispatcher)

| Command | What it does |
|---|---|
| `server master-init --data <dir>` | Creates `<dir>` (0700). Writes `master.kek` (32 random bytes, 0600), `master-listing.pk8` + `master-listing.pub` (P-256, the listing signing key). Prints the listing key's Base64 SPKI and SHA-256 fingerprint (for the app build, §11.1). Refuses if any of the files exist. |
| `server master-admin-add --data <dir> --username <u>` | Interactive: asks for a password twice (min 12, max 128 chars). Creates a TOTP secret, prints the `otpauth://` URI and asks for one code to confirm. Stores the admin in `flash_master`. TOTP is **mandatory** (D-5). |
| `server serve-master` | Runs the master (§7.2–§7.7) |

### 7.2 Master configuration

| Env | Default | Meaning |
|---|---|---|
| `FLASH_MASTER_DATA_DIR` | (required) | Holds `master.kek`, the listing key and `orgs/<org_id>/` tenant data dirs |
| `FLASH_MASTER_PUBLIC_URL` | (required, https) | e.g. `https://flash.example` (OD-3; on the test server, the tunnel URL) |
| `FLASH_MASTER_BIND` | `0.0.0.0:8443` | Public front door |
| `FLASH_MASTER_ADMIN_BIND` | `127.0.0.1:8444` | Master console (loopback by default, like today's admin port) |
| `FLASH_DB_URL` / `FLASH_DB_USER` / `FLASH_DB_PASSWORD_FILE` | (required) | Connection to `flash_master`. The role must have `CREATEDB` and `CREATEROLE` |
| `FLASH_DB_ADMIN_URL` | derived (`flash_master` → `postgres`) | Maintenance database used for `CREATE DATABASE` |
| `FLASH_TENANT_DB_HOST` | host of `FLASH_DB_URL` | Host tenants connect to |
| `FLASH_TENANT_POOL_SIZE` | 3 | Hikari pool per tenant |
| `FLASH_TRUSTED_PROXIES` | empty | As today: the proxies in front of the master (tunnel or Caddy) |
| `FLASH_MASTER_ASSETLINKS_FILE` | unset → 404 | A prepared `assetlinks.json` (release signing SHA-256; **never** commit it) |
| STUN/TURN variables (existing names) | – | Applied to every tenant (stream C adds the Cloudflare ones) |

### 7.3 Master database `flash_master` (Postgres DDL, migration component `master` v1)

```sql
CREATE TABLE IF NOT EXISTS master_orgs (
  org_id                     BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
  slug                       TEXT   NOT NULL UNIQUE,
  display_name               TEXT   NOT NULL,
  description                TEXT   NOT NULL DEFAULT '',
  status                     TEXT   NOT NULL CHECK (status IN ('provisioning','active','suspended','deleted')),
  provisioning_step          TEXT,                       -- last completed step while status='provisioning'
  db_name                    TEXT   NOT NULL UNIQUE,     -- flash_org_<org_id>
  db_role                    TEXT   NOT NULL UNIQUE,     -- flash_org_<org_id>
  data_dir                   TEXT   NOT NULL UNIQUE,     -- <FLASH_MASTER_DATA_DIR>/orgs/<org_id>
  root_fingerprint           TEXT   UNIQUE,              -- 64 upper-hex, null until step ROOT
  listing_allowed_by_master  BIGINT NOT NULL DEFAULT 0,  -- D-6 switch 1 (owner)
  listed_by_org              BIGINT NOT NULL DEFAULT 0,  -- D-6 switch 2 (tenant admin)
  max_devices                BIGINT NOT NULL DEFAULT 1000,
  created_at_ms              BIGINT NOT NULL,
  updated_at_ms              BIGINT NOT NULL,
  suspended_reason           TEXT,
  deleted_at_ms              BIGINT
);
CREATE TABLE IF NOT EXISTS master_org_secrets (
  org_id                  BIGINT PRIMARY KEY REFERENCES master_orgs(org_id),
  root_private_sealed     BYTEA  NOT NULL,   -- AES-256-GCM(KEK), AAD = "flash-master-root-v1|" || org_id
  root_public_spki        TEXT   NOT NULL,   -- Base64 SPKI (P-256)
  db_password_sealed      BYTEA  NOT NULL,   -- AAD = "flash-master-dbpw-v1|" || org_id
  kek_version             BIGINT NOT NULL,
  delegation_serial       BIGINT NOT NULL,
  delegation_valid_to_ms  BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS master_admins (
  username          TEXT PRIMARY KEY,
  password_hash     TEXT NOT NULL,
  totp_secret_sealed BYTEA NOT NULL,      -- mandatory (D-5)
  last_totp_step    BIGINT NOT NULL DEFAULT -1,
  failed_count      BIGINT NOT NULL DEFAULT 0,
  locked_until_ms   BIGINT NOT NULL DEFAULT 0,
  created_at_ms     BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS master_sessions (
  session_hash TEXT PRIMARY KEY, username TEXT NOT NULL REFERENCES master_admins(username),
  csrf_hash TEXT NOT NULL, created_at_ms BIGINT NOT NULL, expires_at_ms BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS master_console_logins (      -- P-6: email → org, for the /console page
  email_lower TEXT PRIMARY KEY, org_id BIGINT NOT NULL REFERENCES master_orgs(org_id), created_at_ms BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS master_audit (
  id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, at_ms BIGINT NOT NULL, actor TEXT NOT NULL,
  action TEXT NOT NULL, target TEXT NOT NULL, details TEXT NOT NULL, prev_hash TEXT NOT NULL, entry_hash TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS master_meta (k TEXT PRIMARY KEY, v TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS master_mail_outbox (          -- §10.6: no email is lost to a temporary SMTP failure
  id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
  org_id BIGINT REFERENCES master_orgs(org_id),          -- null for master-admin mail
  to_address TEXT NOT NULL, template TEXT NOT NULL,      -- template id from §10.6.4
  params_sealed BYTEA NOT NULL,                          -- template parameters incl. the link; AES-GCM(KEK), AAD "flash-master-mail-v1|" || id
  status TEXT NOT NULL CHECK (status IN ('queued','sent','failed')),
  attempts BIGINT NOT NULL DEFAULT 0, next_attempt_at_ms BIGINT NOT NULL,
  last_error TEXT,                                       -- SMTP reply code + first 120 chars, never the body
  created_at_ms BIGINT NOT NULL, sent_at_ms BIGINT
);
CREATE INDEX IF NOT EXISTS master_mail_due ON master_mail_outbox(status, next_attempt_at_ms);
CREATE TABLE IF NOT EXISTS master_org_logos (            -- §10.7
  org_id BIGINT PRIMARY KEY REFERENCES master_orgs(org_id),
  png BYTEA NOT NULL,                                    -- normalised 256×256 PNG, no metadata
  sha256 TEXT NOT NULL,                                  -- 64 lower-hex of png
  updated_at_ms BIGINT NOT NULL
);
```

The Cloudflare account tables (`master_cf_accounts`, `master_org_cloudflare`) belong to Stream C and are defined in [`INTERNET-CALLS-CLOUDFLARE-PLAN.md`](INTERNET-CALLS-CLOUDFLARE-PLAN.md) §4.5. They are created as migration component `master_cf` when C1 is built, not in M3.

The audit chain reuses the hashing of `AuditLogger`: read it and reuse the function, do not copy it.

### 7.4 Sealing

- **`MasterKek`** loads `master.kek` (exactly 32 bytes, or startup refuses; permissions checked with `SecureFiles`).
- **`seal(plain, aad)` / `open(sealed, aad)`:** AES-256-GCM with a 12-byte random nonce. Format: `version(1)=0x01 | nonce(12) | ciphertext+tag`. Reuse the existing AES-GCM helper if `HubDataKey` or `FO-15a` already has one (grep `AES/GCM` in `server/`). Do not write a second one.
- **Golden-vector test** with a fixed key and nonce. Tampered AAD, nonce or tag → failure.

### 7.5 Creating an organisation (master console → `OrgProvisioner`)

Input: display name (1–64 chars, cleaned with the existing `HubNames.clean`), slug (§2 regex, not reserved, unique), first admin email (RFC-lite: one `@`, ≤ 254 chars, lowercased, unique in `master_console_logins`), description (0–280, cleaned), `max_devices` (1..100 000).

Steps. Each step is idempotent and records `provisioning_step` when it completes; a failure leaves `status = 'provisioning'` and the console offers **Retry** or **Discard**.

| Step | Action |
|---|---|
| `ROW` | Insert `master_orgs` (status `provisioning`, `db_name`, `db_role` and `data_dir` from the new `org_id`) |
| `DIR` | Create `data_dir` (0700) |
| `ROLE_DB` | Generate a 32-byte random DB password. `CREATE ROLE flash_org_<id> LOGIN PASSWORD '<pw>'` (password passed as a literal through the driver's escaping; never logged). `CREATE DATABASE flash_org_<id> OWNER flash_org_<id>`. `REVOKE CONNECT ON DATABASE flash_org_<id> FROM PUBLIC`. Seal and store the password |
| `ROOT` | Generate a P-256 root key pair **in memory**. Seal the private key into `master_org_secrets`; store the public SPKI and `root_fingerprint`. The private key **never** touches disk |
| `HUB_KEY` | Create the tenant's delegate key in `data_dir` with the same code the hub uses (`HubKeyStore.loadOrCreateDelegateKey`). Read back its public SPKI |
| `DELEGATION` | Issue the delegation with the root over the hub public key: scopes `enrol:member,enrol:dept_admin,revoke:member` (the deploy doc's default; add `enrol:admin` only if the tenant console's invite role list needs it, and record it), `maxDevices = max_devices`, valid 90 days, serial 1. **Refactor** KeyTool's `issue-delegation` body into `DelegationIssuer.issue(rootPrivate, serverPublicSpki, scopes, maxDevices, validDays, serial, nowMs): ByteArray` used by both KeyTool and the master. KeyTool's output must stay byte-identical (golden test). Write `data_dir/delegation.cert` atomically (temp file, fsync, rename) |
| `RUNTIME` | Build and start the tenant runtime (§7.6). This runs the tenant migrations on its Postgres database |
| `ADMIN` | In the tenant, create the first admin with email = input, role `ORG_ADMIN` and no password yet, plus a one-time **setup link** valid 72 h (§10.2). Insert `master_console_logins`. Queue the `admin_welcome` email (§10.6) to that address. The link is **also** shown once to the operator, because SMTP may be misconfigured or the email may land in spam |
| `ACTIVE` | `status = 'active'`, audit `org.create` |

**Discard:** stop the runtime, then `DROP DATABASE`, `DROP ROLE`, delete `data_dir` and the rows. Allowed only while `status = 'provisioning'`.

**Delegation renewal:** a `DelegationRenewer` job runs at master start and daily. For every active org with `delegation_valid_to_ms - now < 30 days`, it issues serial + 1 (90 days) and writes the file atomically. The tenant's existing `watchDelegationFile` reloads it (`HubServices.kt:166-180`). It also updates `master_org_secrets` and logs to `master_audit` (`org.delegation.renew`). Test it with a fake clock: at 31 days left nothing happens; at 29 days left there is a renewal; it never decreases the serial; a write failure leaves the old file intact.

### 7.6 Tenant runtimes and the front door

**`TenantRuntimeManager`:**
- **Start:** at master start it builds a `ServerConfig` for each `active` org:
  - `dataDir = data_dir`, `host = "127.0.0.1"`, `port = 0`, `adminPort = 0` (ephemeral);
  - `tlsMode = none`, `allowInsecure = true` (loopback only; the front door terminates TLS);
  - `externalUrl = "<FLASH_MASTER_PUBLIC_URL>/o/<slug>"`;
  - `publicBasePath = "/o/<slug>"`, `consoleBasePath = "/o/<slug>/console"`;
  - `hubName = display_name`;
  - `rootFingerprint = root_fingerprint`, `requireRootPin = true`;
  - `trustedProxies = ["127.0.0.1/32","::1/128"]`;
  - TURN/STUN from the master config;
  - `consoleProfile = SIMPLE` and `masterHooks = <hooks>` (§8.3, §10).

  Then it calls `HubServices.build(config, database = ServerDatabase(tenant url, role, password, FLASH_TENANT_POOL_SIZE))` and `start(wait = false)`, at most 4 starting in parallel. **If `port = 0` is not supported** by `FlashServerEngine`/`TlsSupport.connectors`, add it and expose `boundPort(): Int` and `boundAdminPort(): Int` from the engine's resolved connectors (Ktor `engine.resolvedConnectors()`), with a test.
- **Failure isolation:** a runtime that fails to start marks that org `degraded` in memory only. The front door answers `503 ERR_UNAVAILABLE` "This organisation is temporarily unavailable." for its slug; other orgs are unaffected. The master console shows the error and a **Restart** button.
- **Suspend:** stop the runtime; the front door answers `403 ERR_FORBIDDEN` "This organisation is suspended." **Resume:** start it.
- **Netty threads per tenant:** set small explicit sizes on the tenant's embedded server (connection group 1, worker group 2, call group 4). M8 measures 50 tenants.
- **Collisions:** fix every collision from the M0 singleton inventory before this step completes (test: two runtimes in one JVM, each with its own enrolment and relay, no state shared).

**Front door (`MasterFrontDoor`, Ktor Netty on `FLASH_MASTER_BIND`):**

| Route | Behaviour |
|---|---|
| `GET /health` | `{"status":"ok"}`, or `degraded` when any tenant is degraded (no names) |
| `GET /.well-known/assetlinks.json` | The file from `FLASH_MASTER_ASSETLINKS_FILE`, or 404 |
| `GET /api/v1/orgs`, `GET /api/v1/orgs/{slug}` | §8 |
| `GET /console`, `POST /console` | §10.3 |
| `* /o/{slug}/console/{...}` | Proxy to the tenant **admin** port at `/admin/{...}` |
| `WS /o/{slug}/flash-relay` | WebSocket proxy to the tenant public port at `/flash-relay` |
| `* /o/{slug}/{...}` | Proxy to the tenant **public** port at `/{...}` |
| anything else | 404 with the standard error body |

**Proxy rules (`TenantProxy`):**
- **Client:** a Ktor client (CIO engine, already a dependency if the server uses `ktor-client`; otherwise the JDK `HttpClient`, with no new dependency).
- **Method, body and headers:** copy the method, path remainder, query string and body. Stream the body with no buffering; the max request size is the tenant's largest accepted body (file chunk: read `HubContract` / `FileStore` limits).
- **Hop-by-hop headers:** remove `Connection`, `Keep-Alive`, `Proxy-Authenticate`, `Proxy-Authorization`, `TE`, `Trailer`, `Transfer-Encoding` and `Upgrade` in both directions.
- **Forwarded headers:**
  - `X-Forwarded-For`: the client address as resolved by the master's own trusted-proxy logic (reuse the hub's resolver from REV-01; grep `trustedProxies`), **replacing** any incoming value. Never append untrusted chains.
  - `X-Forwarded-Proto: https`.
  - `X-Forwarded-Host: <master host>`.
  - `X-Forwarded-Prefix: /o/<slug>` (informational; tenants must not trust it, §6.1).
- **Timeouts:** connect 5 s; request 60 s; file routes 10 min (match the tenant's own timeouts).
- **Upstream failure:** `502 ERR_UNAVAILABLE` with the standard error body. Log the slug and correlation id, never the body.

**WebSocket proxy:**
- Accept the client socket with the same `pingPeriod`, `timeout` and `maxFrameSize` as the hub's WebSockets plugin (`FlashServerEngine.kt:213-218`). Open the upstream socket with the forwarded headers.
- Run two coroutines that pump `Frame.Text` and `Frame.Binary` both ways.
- On a close from either side, close the other with the same code and reason. On error, close both with 1011.
- Each hop handles its own ping/pong.
- Tests: echo, ordering of 10 000 frames, close propagation both ways, a max-size frame, an upstream crash, client abort.

### 7.7 Master console (admin port; HTML + JS in `server/src/main/resources/master-ui/`)

- **Login:** username + password + TOTP (mandatory). Lockout after 5 failures for 15 min. Session cookie `HttpOnly; Secure; SameSite=Strict; Path=/`, idle 30 min, absolute 12 h. CSRF token on every POST.
- **Pages:**
  - **Organisations:** a list with name, slug, status, devices, listing switches and created date.
  - **Create organisation:** the §7.5 form, plus the result view showing the setup link **once**, with a Copy button and "Send this link to the organisation's admin. It works once, for 72 hours."
  - **Organisation detail:**
    - status and Suspend / Resume (reason text);
    - the listing switch (`listing_allowed_by_master`);
    - `max_devices`;
    - delegation expiry;
    - Restart runtime;
    - the Cloudflare assignment (Stream C §4.5);
    - **Admins**, a table read from the tenant through `MasterHooks.listAdmins(orgId)` (email, role, TOTP on/off, last login, locked). Each row has the actions below.

    | Action | Behaviour |
    |---|---|
    | **Send password reset email** | Tenant creates a `reset` link (60 min). The `password_reset` email is queued. The link is also shown once to the operator. Audit `master.admin.reset` |
    | **Change email** | Dialog with the new email (same validation as §7.5, unique in `master_console_logins`). In one master transaction, update `master_console_logins`; through the hook, update `admin_users.email`. Queue `email_changed_old` to the old address and `email_changed_new` to the new one. The admin's open sessions are ended. Audit `master.admin.email` with both addresses masked |
    | **Remove authenticator** | Clears that admin's TOTP. Queues `totp_removed`. Audit. This is the only way to remove a lost authenticator: an email reset never removes it (§10.6) |
    | **Unlock** | Clears the lockout counter |
  - **Mail:**
    - the SMTP status, configured or not, with host and port only;
    - a **Send test email** button that sends to the operator's own address;
    - the outbox: last 100 rows with masked address, template, status, attempts and last error;
    - a **Retry now** button on failed rows.
  - **Cloudflare:** accounts, assignment and monthly usage. Defined in Stream C §4.5 and §5; the page appears when C1 is built.
  - **Audit:** a paged view of `master_audit`.
- **Hardening:** all master console routes live on the admin bind only. Nothing of the master console is reachable through the front door (test: `GET <public>/master/...` → 404).

**Exit (M3):**
- master-init, admin-add and serve-master work;
- two organisations are created and active on a Postgres test server, each enrolling a test device through the proxy (an end-to-end test using the existing client classes in a JVM test, as `server` tests do today);
- one org is suspended while the other keeps working;
- the delegation renewal test is green;
- `MTEN-04..09` are written.

---

## 8. Phase M4: the signed organisation list

### 8.1 Wire (add to `core/hub-protocol`, `rest/MasterDtos.kt`)

```kotlin
@Serializable data class OrgListingEntryDto(
    val slug: String, val name: String, val description: String,
    val hubUrl: String,            // "<master public url>/o/<slug>"
    val rootFingerprint: String,   // 64 upper-hex = the tenant's serverId
    val logoSha256: String?,       // 64 lower-hex of the normalised PNG (§10.7), or null when no logo
    val issuedAtMs: Long,
    val signature: String,         // Base64 DER ECDSA-P256-SHA256 over canonical bytes
)
@Serializable data class OrgListingPageDto(val entries: List<OrgListingEntryDto>, val nextCursor: String?)
```

- **Canonical bytes:** domain tag `"flash-org-listing-v1"`, then the fields **in the order above** (without `signature`). Encode them with the **same length-prefixed canonical encoder that `OrgMemberStatement` uses** (`"flash-org-member-v1"`, `core/hub-protocol`, B1.1). Find it and reuse it. Do not invent a new encoding.
- **Tests:**
  - a golden vector (fixed key, fixed entry → fixed bytes and a verifying signature);
  - every field mutated → the signature fails;
  - an over-long field → rejected before verifying.

### 8.2 Routes (public front door)

- **`GET /api/v1/orgs?q=&cursor=&limit=`**
  - `q`: 0–64 chars after trim. It matches `display_name`, `slug` or `description` with `ILIKE '%' || escaped || '%'`.
  - `limit`: 1..50, default 20.
  - **Order:** `lower(display_name), slug`.
  - **Cursor:** opaque Base64url of `(lower(display_name), slug)`, the same keyset idea as the people cursor (F2 length-framed; reuse it).
  - **Rows returned:** only `status = 'active' AND listing_allowed_by_master = 1 AND listed_by_org = 1`.
  - **Signing:** each entry is signed at response time (`issuedAtMs = now`).
  - **Rate limit:** 60/min per client IP; 429 uses the existing error body.
- **`GET /api/v1/orgs/{slug}`:** the same single entry, or 404 when the org is not listed. A non-listed org is indistinguishable from a missing one.
- **`GET /api/v1/orgs/{slug}/logo`:**
  - **Response:** the PNG from `master_org_logos`, with `Content-Type: image/png`, `ETag: "<sha256>"`, `Cache-Control: public, max-age=86400` and `X-Content-Type-Options: nosniff`.
  - **Not available:** 404 when the org is not listed or has no logo.
  - **Rate limit:** 120/min per IP.
  - **Client check:** the app hashes the bytes and uses them only when they equal the signed `logoSha256`. So the logo route needs no signature of its own.
- **Docs:** add both routes to `docs/protocol-routes.txt`, under a new "master" section; add a `RouteTableContractTest` variant for the master front door. `docs/protocol.md` gets a "Master organisation list v1" section.

### 8.3 The two switches (D-6)

- **Master console:** org detail → "Allow listing" (switch 1), audited.
- **Tenant console:** Settings → "Show <org> in the Flash organisation list" (switch 2). The tenant runtime calls `MasterHooks.setListedByOrg(orgId, Boolean)`. `MasterHooks` is an interface passed into `HubServices.build` in master mode and null in standalone. In standalone mode **the row is hidden** (D-12).
- **When switch 1 is off,** the tenant row is shown disabled with text `listing_blocked_by_master` (string table §10.5).
- **Tenant profile:** the tenant can also edit its description (0–280) through `MasterHooks.setDescription`. The display name stays master-only, because a name change would invalidate pinned expectations in the app.

**Exit:** the list API, signatures and switches are tested, including: switch on/off combinations (4 cases), suspended org hidden, deleted org hidden, cursor paging over 5 000 orgs, and q escaping (`%`, `_`, `\`). `MDIR-01..04` are written.

---

## 9. Phase M5: request to join (server side)

### 9.1 Tenant database (migration component `orgjoin` v1, tenant DB)

```sql
CREATE TABLE IF NOT EXISTS org_join_requests (
  request_id          TEXT   PRIMARY KEY,            -- 128-bit random, base64url, never reused
  device_id           TEXT   NOT NULL,
  subject_public_key  TEXT   NOT NULL,               -- Base64 SPKI (P-256), as EnrollRequest.subjectPublicKey
  spki_sha256         TEXT   NOT NULL,               -- upper hex
  display_name        TEXT   NOT NULL,               -- HubNames.clean, 1..HubContract.MAX_NAME_LENGTH
  note                TEXT   NOT NULL DEFAULT '',    -- cleaned, 0..200 chars
  status              TEXT   NOT NULL CHECK (status IN ('pending','accepted','rejected','cancelled','expired','enrolled')),
  poll_token_hash     TEXT   NOT NULL,               -- SHA-256 of the 256-bit poll token
  created_at_ms       BIGINT NOT NULL,
  expires_at_ms       BIGINT NOT NULL,               -- pending: created + 14 days; accepted: decided + 7 days
  decided_at_ms       BIGINT,
  decided_by          TEXT,                          -- console admin username
  reject_reason       TEXT,                          -- cleaned, 0..200
  department_id       TEXT,
  invite_id           TEXT,                          -- hub_invites row minted on accept
  invite_token_sealed BYTEA,                         -- sealed with data.key; nulled when enrolled/expired
  client_ip_hash      TEXT   NOT NULL                -- SHA-256(ip || daily salt), for rate limiting only
);
CREATE UNIQUE INDEX IF NOT EXISTS org_join_one_pending ON org_join_requests(device_id) WHERE status = 'pending';
CREATE INDEX IF NOT EXISTS org_join_status ON org_join_requests(status, created_at_ms);
```

`hub_invites` gains `bound_spki_sha256 TEXT` (nullable). `InviteScope` gains `boundSpkiSha256: String? = null`. `EnrollmentService.enrollDevice` refuses a bound invite whose `sha256(subjectPublicKey)` differs, with `403 ERR_FORBIDDEN` "This invite belongs to another device.". It also marks the join request `enrolled` in the same transaction when `invite_id` matches.

### 9.2 Routes (tenant public port; reached as `/o/<slug>/api/v1/...`)

All routes **exist only when** the runtime runs in master mode **and** the org is listed (both switches). Otherwise they answer 404 exactly like an unknown route.

| Route | Request | Responses |
|---|---|---|
| `POST /api/v1/org-join-requests` | `OrgJoinRequestCreateDto(deviceId, subjectPublicKey, displayName, note, createdAtMs, proof)` | `201 OrgJoinRequestCreatedDto(requestId, pollToken, status="pending", expiresAtMs)`; `400 ERR_BAD_REQUEST` (validation, bad proof, \|now − createdAtMs\| > 5 min); `409 ERR_CONFLICT` "This device is already a member." (an active `hub_devices` row for `deviceId`); `429 ERR_RATE_LIMITED` |
| `GET /api/v1/org-join-requests/{id}` | `Authorization: Bearer <pollToken>` | `200 OrgJoinRequestStatusDto(status, expiresAtMs, enrolToken?, rejectReason?)`. `enrolToken` is present only while `status = accepted`. `404` for an unknown id **or** a wrong token (same body and the same timing path) |
| `DELETE /api/v1/org-join-requests/{id}` | `Authorization: Bearer <pollToken>` | `204` (pending → cancelled); `409` when not pending |

- **Proof:** `HubClientAuth.signOrgJoinProof(crypto, deviceId, spki, serverId, displayName, note, createdAtMs)` over `HubAuth.orgJoinProofBytes(...)`, with domain tag `"flash-org-join-v1"` and the same canonical encoder as §8.1. Mirror how `enrollProofBytes` and `signEnrollProof` are written, and put them beside them. Golden vector test.
- **Idempotency:** a second create from the same `deviceId` with the same `spki` while one is pending returns the **same** `requestId` with a **new** `pollToken` (the old one stops working). A different `spki` while pending → `409 ERR_CONFLICT` "A request from this device is already waiting.".
- **Limits** (add to `HubRateLimits`, defaults below, test hooks as today):
  - create: 5 per hour per `client_ip_hash`, 3 per day per `deviceId`;
  - status polls: 120 per hour per request;
  - pending cap per org: 500, after which `429` "This organisation has too many waiting requests. Try again later.".
- **Expiry:** housekeeping (`HubServices.housekeeping`) marks pending → expired at `expires_at_ms`, and accepted-but-not-enrolled → expired, revoking the minted invite.

### 9.3 Admin API (tenant admin port; console `/o/<slug>/console/api/v1/...`)

| Route | Notes |
|---|---|
| `GET /admin/api/v1/org-join-requests?status=pending&cursor=&limit=` | `ORG_ADMIN` only (department heads: 403). Fields: id, display name, note, device id (first 8 chars in the list, full in detail), created, expires |
| `POST /admin/api/v1/org-join-requests/{id}/accept` | Body `{departmentId: String?}`. Role is always `member`. In one transaction: create an invite via `EnrollmentService.createInvite` with `InviteScope(department, role = member, expiry = now + 7 days, maxUses = 1, boundSpkiSha256 = spki_sha256, note = "Join request <id8>", createdBy = admin)`; seal its token into `invite_token_sealed`; set the status to accepted. Audit `orgjoin.accept`. `409` if not pending |
| `POST /admin/api/v1/org-join-requests/{id}/reject` | Body `{reason: String?}` (0–200, cleaned). Audit `orgjoin.reject` |

- **ConsoleScope:** add the policy rows (`ConsoleScope.kt:59-140`) and a test that `DEPT_HEAD` gets 403 on all three.
- **Docs:** add every route to `docs/protocol-routes.txt` and `docs/protocol.md` ("Organisation join requests v1").

**Exit:** the server tests cover:
- proof failure, replayed `createdAtMs`, wrong poll token;
- idempotent create, conflict on a different key;
- accept → enrol succeeds with the device's key and fails with another key;
- enrolled marks the request;
- expiry of both states; reject reason delivered;
- rate limits at the boundary (5 ok, 6th 429);
- the 500 pending cap;
- unlisted org → 404 on all three routes;
- concurrent accept and cancel → exactly one wins.

`OJR-01..08` are written.

---

## 10. Phase M6: simple tenant console (D-5, ADR-397)

### 10.1 Profile switch

`ServerConfig.consoleProfile: FULL | SIMPLE` (env `FLASH_CONSOLE_PROFILE`; standalone default `FULL`, master tenants always `SIMPLE`, and a standalone server **refuses to start** with `SIMPLE`, because it has no master to send email or reset authenticators).

**FULL is today's console, unchanged, and stays the console of every self-hosted server (owner, D-13).** Nothing below may change FULL behaviour. Every FULL test must still pass unmodified.

The owner chose the four removals (D-13, 2026-12-07: "remove ... the extra verification when inviting an admin and some other security features"). SIMPLE changes the following only:

| Area | FULL (today, self-hosted) | SIMPLE (master tenants) |
|---|---|---|
| Login id | username | **email** (`admin_users.email`, new nullable column, lower-case; a unique index where not null). The username is kept as the display name |
| Second factor | TOTP required | TOTP **optional** per admin (`admin_users.totp_secret` becomes nullable; `totp_enabled BIGINT NOT NULL DEFAULT 0`). Offered at setup and in Settings, never forced |
| First admin | setup token from `setup-token.txt` | setup link from the master, emailed and shown to the operator (§10.2, §10.6) |
| **Phone proof (step-up) before big actions** | inviting an admin, revoking, moving or replacing a device, settings, delegation and revocation installs all need a signature from the admin's enrolled device (`StepUpAuth`, `stepUpOk`) | **Removed.** `stepUpOk` returns true in SIMPLE without a challenge, and the `/stepup/*` routes answer 404. A valid session plus CSRF is enough. **Not** replaced by a password prompt (the owner asked for less verification) |
| **Approver phone (FO-14, ADR-131)** | optional second phone co-signs admin creation, delegation install, signer replacement | **Removed.** `ApprovalRoutes` and the approver bind routes answer 404. The approver columns are ignored |
| **Recovery codes** | shown at setup; one logs in when TOTP is lost | **Removed.** Not generated, not shown, and the login form has no recovery-code field. A lost password is solved by an email reset (§10.6); a lost authenticator by the master operator (§7.7) |
| **Key screens** | delegation panel, revocation-list install, keytool text, browser key (`ConsoleKeys`) | **Removed** from SIMPLE: the master renews delegations (§7.5), and revocation is by device in the People page. The routes answer 404 in SIMPLE |
| Password forgotten | recovery code or file-system reset | "Forgot password?" on the login page, email link (§10.6) |
| Adding another admin | invite with step-up and approver | Settings → Admins → **Add admin**: email + role (`ORG_ADMIN` or `DEPT_HEAD` + department). An email with a setup link is sent (§10.6). The current admin's session and CSRF only |
| Navigation | Overview, Devices, Invites, Organization, Requests (groups), Announcements, Audit, Security, Settings | **Home, Join requests, People, Invite, Departments & groups, Announcements, Settings**; Audit under **Advanced** |

**What SIMPLE keeps (the implementer may not remove these; the owner asked for simpler verification, not for an open console):**
- password hashing (PBKDF2, existing parameters) and the 5-failure / 15-minute lockout;
- session cookies `HttpOnly; Secure; SameSite=Strict`, CSRF on every write, and idle and absolute session timeouts;
- the audit log and its hash chain;
- role scopes (`ConsoleScope`: a department head stays limited to their department);
- the rate limits;
- TLS, the root pin and device certificates;
- every check on the device and relay side.

**SIMPLE is enforced server-side** (the routes refuse), never only by hiding UI. There is one test per table row, plus a test that every route `StepUpActions.ALL` guards works in SIMPLE with no step-up, **and** still demands step-up in FULL (mutation-checked both ways).

**How removal is done:** branch on `config.consoleProfile` at the route and service level. Do not delete `StepUpAuth`, `ApprovalRoutes` or `ConsoleKeys`, because FULL still uses them. In SIMPLE the console JS must not load or reference their views: the server tells the page its profile in `<html data-profile="simple">`, next to `data-base`. A Node test renders each view list per profile.

### 10.2 Setup and reset links

- **Creation:** the tenant creates an `admin_setup_links` row through `MasterHooks` (for the first admin and for resets) or its own Settings (for an added admin, or a self-service reset). Columns:
  - `token_hash` (SHA-256 of 32 random bytes);
  - `email`;
  - `purpose`: `setup`, `reset` or `email_change`;
  - `new_email` (only for `email_change`);
  - `expires_at_ms`: setup 72 h, reset 60 min, email change 24 h;
  - `used_at_ms`;
  - `created_by`.

  Creating a new link of the same purpose for the same email invalidates the older unused ones.
- **Link:** `<master>/o/<slug>/console/setup#<token>` (or `/reset#`, `/confirm-email#`). The token sits in the fragment, so it never appears in server logs or a Referer. The page posts it in the body.
- **Setup page** (onboarding, the first admin):
  1. Set your password (twice, 12–128 chars).
  2. Organisation logo, optional (§10.7).
  3. Authenticator codes, optional (QR + one code to confirm, "Skip" allowed).
  4. Done.

  Steps 2–3 can be done later in Settings. An added admin sees steps 1, 3 and 4 only. Using the link consumes it at step 1. Steps 2–3 need the session that step 1 created.
- **Reset page:** new password (twice). It **never** removes TOTP: an attacker who reads the email inbox must not also get past the authenticator. Only the master operator removes an authenticator (§7.7). On success, every session of that admin is ended and a `password_changed` email is sent.
- **Email-change confirmation page:** "Confirm <new email>" → the login email changes and `email_changed_old` goes to the old address.

### 10.3 Master `/console` entry page (front door)

1. Page "Sign in to your organisation console": one email field.
2. `POST /console` looks up `master_console_logins`. Found → `303` to `<master>/o/<slug>/console/login?email=<urlencoded>`. Not found → the same page with the error `console_email_unknown`.
3. Rate limit: 10/min per IP. Write this enumeration trade-off (an address reveals that it has a console account) into ADR-397 and `docs/security.md`.

### 10.4 Pages new in SIMPLE

- **Home:** the counts "Waiting to join", "People" and "Invites active", plus the buttons **Review requests** and **Invite someone**.
- **Join requests** (§9.3 API):
  - a list, newest first;
  - each row: name, note, "Requested <relative time>", and **Accept** / **Reject**;
  - **Accept** opens a dialog with a department dropdown ("No department" + existing departments) and the role fixed to Member;
  - **Reject** opens a dialog with an optional reason.
- **Invite someone:** one button that creates an invite with the defaults:
  - role Member, department none;
  - uses 1, expiry 7 days.

  The result dialog shows the link and a QR (reuse the existing invite result dialog). An "Options" disclosure gives department, uses (1–1000) and expiry (1 h–30 days).
- **Settings:**
  - the listing switch (§8.3);
  - description;
  - the organisation logo: upload, replace or remove (§10.7);
  - **Admins**, `ORG_ADMIN` only:
    - a list showing email, role, department, authenticator on/off and last login;
    - **Add admin** (email, role, department) sends `admin_invite`;
    - **Remove** ends that admin's sessions and deletes the row, with a confirm dialog. The last `ORG_ADMIN` cannot be removed; refuse with `admins_last_owner`;
  - "Your account": change password (current + new twice), change email (sends an `email_change` link to the new address; the old one stays active until confirmed), turn authenticator codes on or off.
- **Login page:** the **Forgot password?** link opens one email field. It always answers `forgot_sent`, whether or not the account exists (§10.6.3).

### 10.5 Console strings (exact)

| Id | Text |
|---|---|
| `console_entry_title` | Sign in to your organisation console |
| `console_entry_email` | Work email |
| `console_entry_next` | Continue |
| `console_email_unknown` | We don't have a console account for that email. Ask your Flash contact for a setup link. |
| `console_login_password` | Password |
| `console_login_code` | Authenticator code |
| `console_login_failed` | Email or password is wrong. |
| `console_locked` | Too many attempts. Try again in 15 minutes. |
| `setup_title` | Set your password |
| `setup_password_rule` | At least 12 characters. |
| `setup_totp_offer` | Turn on authenticator codes (recommended) |
| `setup_link_used` | This link was already used or has expired. Ask your Flash contact for a new one. |
| `home_waiting` | Waiting to join |
| `home_people` | People |
| `home_invites` | Active invites |
| `requests_title` | Join requests |
| `requests_empty` | No one is waiting. |
| `requests_row_time` | Requested {time} |
| `requests_accept` | Accept |
| `requests_reject` | Reject |
| `requests_accept_title` | Add {name} to {org} |
| `requests_accept_department` | Department |
| `requests_no_department` | No department |
| `requests_reject_title` | Reject {name}? |
| `requests_reject_reason` | Reason (optional — they will see it) |
| `invite_button` | Invite someone |
| `invite_options` | Options |
| `settings_listing_label` | Show {org} in the Flash organisation list |
| `settings_listing_help` | People can find {org} in the Flash app and ask to join. You accept or reject each request. |
| `listing_blocked_by_master` | Listing is turned off for {org} by the Flash operator. |
| `stepup_title` | Confirm it's you |
| `stepup_body` | Enter your password to continue. |
| `advanced_menu` | Advanced |
| `login_forgot` | Forgot password? |
| `forgot_title` | Reset your password |
| `forgot_body` | Enter your work email. If it has a console account, we'll send a link to reset your password. |
| `forgot_send` | Send link |
| `forgot_sent` | If that email has a console account, we sent a reset link. It works for 60 minutes. Check your spam folder too. |
| `reset_title` | Choose a new password |
| `reset_done` | Your password was changed. Sign in with the new one. |
| `reset_link_bad` | This reset link was already used or has expired. Ask for a new one. |
| `email_change_sent` | We sent a confirmation link to {email}. Your sign-in email changes when you open it. |
| `email_change_done` | Your sign-in email is now {email}. |
| `admins_title` | Admins |
| `admins_add` | Add admin |
| `admins_added` | We emailed {email} a link to set up their account. |
| `admins_last_owner` | An organisation needs at least one organisation admin. Add another one first. |
| `admins_remove_confirm` | Remove {email}? They will be signed out and can no longer open this console. |
| `logo_label` | Organisation logo |
| `logo_help` | PNG or JPEG, up to 1 MB. It's shown as a square in the Flash organisation list. |
| `logo_upload` | Upload logo |
| `logo_remove` | Remove logo |
| `logo_bad_type` | Use a PNG or JPEG image. |
| `logo_too_big` | This image is larger than 1 MB. |
| `logo_too_large_pixels` | This image is larger than 4096 × 4096 pixels. |
| `logo_unreadable` | We couldn't read this image. Try saving it again as PNG. |
| `mail_unavailable` | Email isn't set up on this server. Ask your Flash contact for a link. |

### 10.6 Email (password reset, admin invites, email change) — D-14

The owner: *"when an organization forget password i should be able to send forgot password request to their email or even change their email too"*.

#### 10.6.1 Sending

- **Library:** **Eclipse Angus Mail** (`org.eclipse.angus:angus-mail`, the Jakarta Mail implementation). This dependency is approved by D-14, because sending email is the feature. Use the current stable version from https://eclipse-ee4j.github.io/angus-mail/ and record the version and date in ADR-399. Add it to `libs.versions.toml` and `verification-metadata.xml`. **Do not** write an SMTP client by hand.
- **Placement:** only the **master** sends mail. Tenants request it through `MasterHooks.queueMail(orgId, to, template, params)`. Self-hosted FULL hubs send no mail (unchanged).
- **Configuration** on the master:

  | Env | Default | Meaning |
  |---|---|---|
  | `FLASH_SMTP_HOST` | unset → mail disabled | e.g. `smtp.example.com` |
  | `FLASH_SMTP_PORT` | 587 | |
  | `FLASH_SMTP_SECURITY` | `starttls` | `starttls` (required, never falls back to plain) or `tls` (port 465) |
  | `FLASH_SMTP_USER` | unset | |
  | `FLASH_SMTP_PASSWORD_FILE` | unset | Permission-checked like the other secret files |
  | `FLASH_SMTP_FROM` | (required with host) | e.g. `Flash <no-reply@example.com>` |
  | `FLASH_SMTP_REPLY_TO` | unset | Optional |

  Certificate checking is always on: Angus `mail.smtp.ssl.checkserveridentity=true`, with no trust-all. Connection timeout 10 s, read timeout 20 s.
- **Mail disabled** (no host): every screen that would email shows `mail_unavailable` and the operator-visible link. Nothing fails silently.
- **Outbox worker:** polls `master_mail_outbox` every 10 s. It sends due rows one at a time (at most 5 a second in total).
  - A temporary SMTP failure (4xx or a network error) retries after 1, 5, 15, 60 and 240 minutes, then sets `failed`.
  - A permanent failure (5xx) sets `failed` at once.
  - When a row is sent, its `params_sealed` is overwritten with an empty sealed value, so the link no longer exists at rest.
  - Rows older than 30 days are deleted daily.
- **Logs:** addresses are masked (`j***@example.com`). Links and tokens are never logged. Probe `mail.send template=<id> status=sent|retry|failed code=<smtp>`, registered in PROBES.md.

#### 10.6.2 Templates

- **Format:** each email is a short plain-text part plus a simple HTML part, with no images and no tracking. All parameters are escaped in the HTML.
- **Subjects:** each subject contains the organisation's display name.
- **Templates:** they live in `server/src/main/resources/mail/<id>.txt` and `.html`. The exact text is below; `{…}` are parameters.

| Id | Subject | Body (plain text; HTML says the same) |
|---|---|---|
| `admin_welcome` | Set up the {org} console in Flash | You've been made an admin of {org} on Flash. Set your password here (the link works once, for 72 hours): {link} |
| `admin_invite` | You're invited to manage {org} in Flash | {inviter} added you as an admin of {org}. Set your password here (the link works once, for 72 hours): {link} |
| `password_reset` | Reset your {org} console password | Someone asked to reset the password for {email}. If it was you, open this link within 60 minutes: {link} — If it wasn't you, ignore this email; your password stays the same. |
| `password_changed` | Your {org} console password was changed | The password for {email} was changed on {time} (UTC). If this wasn't you, contact your Flash contact now. |
| `email_change_confirm` | Confirm your new {org} console email | Open this link within 24 hours to make {new_email} your sign-in email: {link} |
| `email_changed_old` | Your {org} console email was changed | The sign-in email for your {org} console account was changed from this address to {new_email_masked} on {time} (UTC). If this wasn't you, contact your Flash contact now. |
| `email_changed_new` | Your {org} console email is now {new_email} | You now sign in to the {org} console with this address. |
| `totp_removed` | Authenticator codes turned off for {org} console | The Flash operator turned off authenticator codes for {email}. You can turn them on again in Settings. |
| `master_test` | Flash test email | This is a test email from your Flash master server, sent {time} (UTC). |

#### 10.6.3 Forgot password

- **Route:** `POST /admin/api/v1/password/forgot` (tenant admin port; it needs no session) with body `{email}`.
- **Response:** always `202` with the same body, and constant work on both paths. When the account exists, create a `reset` link and queue `password_reset`; when it does not, do the same hashing work on a dummy token.
- **Rate limits:** 3 per hour per email (counted on the lower-cased address, also for unknown addresses) and 10 per hour per IP. Over the limit, still answer `202` but do not send, and log `mail.forgot limited`.
- **Routes:** `POST /admin/api/v1/password/reset` `{token, newPassword}` and `POST /admin/api/v1/email/confirm` `{token}`. Both are one-time and constant-time on token comparison.
- **Docs:** add every new route to `docs/protocol-routes.txt` (admin section) and `docs/security.md` (email-based reset: a mailbox compromise gives the password but not the authenticator; residual risk is accounts without TOTP).

### 10.7 Organisation logo (onboarding and Settings) — D-18

- **Upload:** `PUT /admin/api/v1/org/logo` (`ORG_ADMIN`, SIMPLE only), body `multipart/form-data` with one part `logo`. `DELETE` removes it.
- **Server processing**, in this order; any failure answers `400` with the matching string id:
  1. The size must be ≤ 1 MiB, refused while reading so the server never buffers more (`logo_too_big`).
  2. Magic bytes must be PNG (`89 50 4E 47`) or JPEG (`FF D8 FF`), otherwise `logo_bad_type`. The client's `Content-Type` is not trusted.
  3. Read the **dimensions only** with `ImageIO.getImageReaders(...).setInput(...)` plus `getWidth(0)`/`getHeight(0)`. Over 4096 in either dimension → `logo_too_large_pixels`. This happens **before** decoding, to stop decompression bombs.
  4. Decode. Failure → `logo_unreadable`.
  5. Centre-crop to a square. Scale to 256×256 with `RenderingHints.VALUE_INTERPOLATION_BICUBIC`. Draw onto a fresh `TYPE_INT_ARGB` image, which drops all metadata, EXIF and colour profiles.
  6. Encode to PNG, compute the SHA-256, and store it through `MasterHooks.setLogo(orgId, png, sha256)` into `master_org_logos`. Audit `org.logo.set` / `org.logo.remove`.
- **Decoder limit:** at most 2 decodes run at once (a semaphore), so ten uploads cannot exhaust memory.
- **Tests:**
  - PNG, JPEG and transparent PNG all accepted;
  - a 1 MiB + 1 byte upload rejected without reading it all;
  - a 4097×1 PNG rejected before decode;
  - a PNG decompression bomb (a small file, 20000×20000) rejected at step 3;
  - GIF, WebP and SVG rejected;
  - EXIF GPS in a JPEG absent from the output;
  - the output is always 256×256 and a valid PNG;
  - the hash matches;
  - `DEPT_HEAD` gets 403.
- **Where the logo is shown:**
  - **App:** the org list row, the join sheet, and the Hub membership card after joining.
  - **Join and list:** from the listing (§8.2).
  - **After joining:** the tenant's `GET /api/v1/hub` info gains `logoSha256: String?` (master mode only; null in FULL), and `GET /api/v1/hub/logo` serves the same PNG through the hook, with bearer auth. The app checks the hash before showing anything.
  - **Fallback:** without a logo, the coloured initial avatar.
  - **Self-hosted FULL hubs** have no logo in this plan.

**Exit:** console Node tests for every new view (the same style as `announcements.test.mjs`); server tests for each §10.1 row; one browser run of every page at 1440, 768 and 390 px with screenshots in `docs/testing/measurements/<date>-cons/`; a real email received for every template in §10.6.2 from the test server's SMTP (owner's mailbox, M8); `CONS-01..10`, `MAIL-01..08` and `LOGO-01..04` written.

---

## 11. Phase M7: the app (Android + desktop, shared UI in `:ui:chat`)

### 11.1 Build configuration

- **Android:** Gradle properties `flashMasterUrl` (default `""`) and `flashMasterListingSpki` (default `""`) become `BuildConfig.MASTER_URL` and `BuildConfig.MASTER_LISTING_SPKI` (pattern: `app/build.gradle.kts:44-45`). Validate them in Gradle: an empty string, or an https URL without a path, plus Base64 that parses as a P-256 SPKI.
- **Desktop:** the same values written into a generated resource `flash-master.properties` by the desktop Gradle build; read at startup.
- **Debug builds only:** Settings → developer section → "Organisation list server" (URL + listing key, with "Reset to built-in"). Release builds ignore any stored override (test).
- **Empty `MASTER_URL`:** every organisation-list entry point is hidden; invite links still work.

### 11.2 Client code (`:core:enterprise`, commonMain)

| Class | Purpose |
|---|---|
| `MasterDirectoryClient` | `suspend fun search(q, cursor): OrgListResult` and `suspend fun get(slug)`. It calls `<MASTER_URL>/api/v1/orgs`. **Verifies each entry:** signature valid under the built-in listing key; `hubUrl` equal to `<MASTER_URL>/o/<slug>` exactly; `rootFingerprint` 64 upper-hex; `|now - issuedAtMs| ≤ 24 h`. An invalid entry is **dropped** and logged (`master.list.reject reason=`). |
| `OrgJoinRequestClient` | `create`, `status` and `cancel` against `<hubUrl>/api/v1/org-join-requests` (§9.2), using `HubUrlPolicy` checks like every other call |
| `PendingOrgJoinStore` | A port with `get(): PendingOrgJoin?`, `put`, `clear`. `PendingOrgJoin(masterUrl, slug, orgName, hubUrl, rootFingerprint, requestId, pollToken, createdAtMs, expiresAtMs)`. The poll token is a secret, so the implementation lives where `EnterpriseTrustStore` stores credentials on each host (find both: Android and desktop DPAPI). Same protection, separate key. |
| `OrgJoinFlow` | A pure state machine (fake clock, unit tested) |

**`OrgJoinFlow` states:**

```text
Idle → Submitting → Pending(requestId) ─┬─► Accepted(token) → Enrolling → Enrolled
                                         ├─► Rejected(reason?)
                                         ├─► Expired
                                         ├─► Cancelled
                                         └─► Failed(reason)   (network failures stay in Pending and retry)
```

- **Enrolling** calls the **existing** `EnterpriseHub.enroll(EnrollmentInvite(serverUrl = hubUrl, token = enrolToken, rootFingerprint = rootFingerprint))`. No second enrolment code path.
- **On success:** the pending record is cleared, then a notification `ojr_accepted`.
- **On `EnrollmentOutcome.Failed`:** a `Failed` with the mapped reason; the pending record is kept so a retry is possible until expiry.

**Polling:**
- foreground: every 20 s while a screen shows the pending state, otherwise every 60 s while the app runs;
- Android background: a WorkManager periodic job `org-join-poll` (15 min, network required) while a pending record exists, cancelled when it is cleared;
- desktop: every 60 s while running;
- every poll respects `429` with a 5-minute backoff.

**One organisation at a time (D-2):**
- "Request to join" is disabled while `credentials != null`, showing `ojr_already_in_org` and a **Leave <org>** button that runs the existing unenrol confirmation.
- Opening an invite link while a request is pending asks `ojr_pending_vs_invite`. "Use invite link" cancels the request (DELETE) first.

### 11.3 UI (`:ui:chat`, Compose, FlashTheme tokens; follow §34 and write `docs/ui/org-onboarding.md` to DESIGNED **before** coding)

1. **First-run chooser** (`FlashOrgChooserScreen`):
   - shown once, after the launch splash, when there are no credentials, no pending request, and `MASTER_URL` is not empty;
   - persisted flag `org_chooser_seen` (Android DataStore / desktop settings), set when the user picks any option;
   - buttons: **Find my organisation** → list; **I have an invite link** → the existing `FlashEnrollDialog`; **Not now** → the chat list.
2. **Organisation list** (`FlashOrgListScreen`): a search field (300 ms debounce), a paged list (rows: the organisation logo, 40 dp with 10 dp corners, loaded from `GET /api/v1/orgs/{slug}/logo` and shown only when its SHA-256 equals the signed `logoSha256`. Cache it by hash on disk (at most 200 files, LRU). Without a logo, or while it loads, show the initial-letter avatar coloured by the existing avatar hash. Then the name and a one-line description), and loading, empty and error states.
3. **Organisation sheet** (`FlashOrgJoinSheet`): name, description, "Your name" (pre-filled with the device name, 1–64), "Note for the admin (optional)" (0–200, with a counter), the **Request to join** button, and a footer line.
4. **Pending card:** in Settings → Enterprise & Organization, and as a slim banner on the chat list while pending. Text `ojr_pending_title` / `ojr_pending_since` and the **Cancel request** button.
5. **Settings entry:** "Find an organisation" row in Enterprise & Organization (searchable terms: "organisation", "organization", "join", "find").
6. **Accessibility:** every control has a content description, the screen reader reads list rows as "<name>, <description>", and touch targets are 48 dp minimum.

### 11.4 App strings (exact)

| Id | Text |
|---|---|
| `orgchooser_title` | Do you belong to an organisation? |
| `orgchooser_body` | Join it to message and call colleagues over the internet. You can still use Flash nearby without one. |
| `orgchooser_find` | Find my organisation |
| `orgchooser_invite` | I have an invite link |
| `orgchooser_later` | Not now |
| `orglist_title` | Find your organisation |
| `orglist_search` | Search organisations |
| `orglist_empty` | No organisations match "{query}". |
| `orglist_none` | No organisations are listed yet. |
| `orglist_offline` | Can't reach the organisation list. Check your internet connection. |
| `orglist_retry` | Try again |
| `ojr_name_label` | Your name |
| `ojr_note_label` | Note for the admin (optional) |
| `ojr_request` | Request to join |
| `ojr_footer` | {org}'s admin will see your name and this device. You join when they accept. |
| `ojr_pending_title` | Waiting for {org} to accept you |
| `ojr_pending_since` | Sent {time} |
| `ojr_cancel` | Cancel request |
| `ojr_accepted` | You're in {org} |
| `ojr_accepted_body` | Your request was accepted. |
| `ojr_rejected` | {org} didn't accept your request. |
| `ojr_rejected_reason` | Reason: {reason} |
| `ojr_expired` | Your request to join {org} expired. You can send a new one. |
| `ojr_already_member` | This device is already in {org}. |
| `ojr_already_waiting` | A request from this device is already waiting. |
| `ojr_not_listed` | {org} is no longer taking requests. |
| `ojr_too_many` | Too many requests. Try again in a few minutes. |
| `ojr_send_failed` | Couldn't send your request. Check your connection and try again. |
| `ojr_already_in_org` | You're in {current}. To join another organisation, leave {current} first. |
| `ojr_leave` | Leave {current} |
| `ojr_pending_vs_invite` | You have a request waiting at {org}. Using this invite link cancels it. |
| `ojr_use_invite` | Use invite link |
| `ojr_keep_waiting` | Keep waiting |

**Exit:**
- unit tests: `MasterDirectoryClient` (signature valid, invalid, wrong hubUrl, stale `issuedAtMs`, 0/1/50 entries, cursor) and `OrgJoinFlow` (every transition, process restart in Pending, 429 backoff, D-2 guard);
- Compose UI tests where the module already has them (otherwise JVM screenshot tests like the hub v4 render check);
- `:app:assembleDebug`, `:desktop:compileKotlinJvm` and lint green;
- `OJR-09..16` written.

---

## 12. Phase M8: deploy on the test server and test everything (mandatory gate before any formal deployment, D-16)

**The owner (2026-12-07):** *"if u do the master org etc we have to deploy on our test server and test right before doing a formal deployment"*.

**Gate:** M9, the formal deployment, may not start until every item below is done on the **test server** and the owner has signed off in `docs/testing/TEST-BACKLOG.md`. This applies to every later change too: a server change reaches production only after it has run on the test server (see `IMPLEMENTER-EXPECTATIONS.md` §6).

The test server is the existing one, `myserver`, where the test Hub runs. Read `logs/handoff.md` for its access and current state. **Do not disturb the existing test Hub** (`~/flash-hub`, its tunnel, its data): enrolled devices use it.

1. **Deploy the master next to the test Hub, not over it.**
   - Directory `~/flash-master`, with its own compose project name `flash-master` and its own Docker network and volumes.
   - Host ports other than the test Hub's: read `docker ps` and pick free ones, recording them in the handoff.
   - The compose file in the repo is `tools/master-test-server/docker-compose.yml`: Postgres + master + its own `cloudflared` quick tunnel, as the hub test server does.
   - `FLASH_MASTER_PUBLIC_URL` is that tunnel URL. **The tunnel URL changes on restart** (known issue). Invite and setup links issued before a restart break, so this setup is for testing only.
   - Write the deploy steps and a rollback (stop the project; the test Hub is unaffected) into `docs/deploy/MASTER-SERVER-DEPLOYMENT.md` **before** running them. Follow them exactly, and fix the doc wherever reality differed.
   - **Secrets:** create them on the server only: KEK, listing key, DB password, SMTP password, Cloudflare tokens. Never commit or print them; the handoff names only their paths.
   - **SMTP for testing:** the owner provides an SMTP account (any provider). Until then, mail stays disabled and the operator-shown links are used. MAIL-* tests need real mail.
2. **Debug app build:** use the debug "Organisation list server" override, pointing at the tunnel URL and listing key.
3. **Run every device and console test of Stream M with the owner** (V760, Infinix, Windows desktop): `MTEN-10..14`, `MDIR-01..04`, `OJR-09..16`, `CONS-01..10`, `MAIL-01..08`, `LOGO-01..04`, and `PGSQL-01..04` on a **copy** of the test Hub's database (never the live file). Record each result with date, commit and devices. A FAIL gets an ERROR entry, a fix, a redeploy to the test server, and a rerun of that test **and** of every test of the same area. At minimum:
   - create two organisations, list both, request, accept, message, call;
   - suspend one;
   - renew a delegation with a fake-clock admin command (`server master-debug-renew --org <slug>`, **debug builds of the server only**; refuse otherwise).
4. **Load:** a JVM test harness (`server/src/test/.../MasterLoadTest.kt`, tagged `load` and excluded from the default `test` task; run with `-PincludeLoad`). It creates 50 tenants and measures:
   - master RSS after start;
   - per-tenant thread count;
   - Postgres connection count;
   - p95 latency of `GET /o/<slug>/api/v1/hub` across tenants at 20 req/s total;
   - relay connect for 200 simulated devices.

   Record the result as an EXP entry. If the numbers say the one-JVM design does not fit the owner's server, write it down and propose lazy start/stop of idle tenants as an ADR-395 amendment; do not build it unasked.
5. **Backups runbook:** `docs/deploy/MASTER-SERVER-DEPLOYMENT.md` covers:
   - `pg_dumpall --globals-only` + `pg_dump -Fc` for every `flash_org_*` and `flash_master`;
   - tar of `FLASH_MASTER_DATA_DIR`;
   - a restore drill on a fresh machine (done once, recorded);
   - **the KEK file is the single most important secret:** without it no organisation's root key can be opened.

## 13. Phase M9: production (blocked on OD-3 and on the owner's M8 sign-off)

When the owner picks the domain and server:
- the real `FLASH_MASTER_PUBLIC_URL`;
- the release app build with `flashMasterUrl`, `flashMasterHost` and `flashMasterListingSpki`;
- `assetlinks.json` with the release signing fingerprint (read from the keystore by the owner, **never** committed or printed in logs);
- TLS via Caddy or the tunnel (the owner chooses);
- a firewall for 8444 (loopback only);
- a run of `MTEN-15`.

The Android App Links verification check is `adb shell pm get-app-links com.transfer.flash`, which must show `verified` for the master host.

## 14. Security notes to write into `docs/security.md` (the same phase that builds each item)

- **Custodial roots (P-2):** the master operator and anyone holding `master.kek` plus a database dump can act as any organisation. State it plainly. A self-hosted hub keeps the offline-root model.
- **Listing signatures (P-7):** they stop a compromised proxy or CDN from swapping an organisation's root during join. TLS alone would not.
- **Join request spam:** the limits in §9.2, and the request reveals only the device id, name and note to the organisation's admin.
- **Console exposure:** tenant consoles are now internet-reachable (SIMPLE profile), and the owner removed the phone proof, the approver phone, mandatory TOTP and recovery codes for them (D-13). The mitigations left are lockout, optional TOTP, `SameSite=Strict`, CSRF, session timeouts and the rate limits on `/console` and forgot-password. **Residual risk, stated plainly:** anyone who learns an admin's password (or controls their mailbox, and the account has no TOTP) can invite admins, revoke devices and change settings with no second check. That is the owner's explicit trade-off (D-5, D-13). Self-hosted FULL hubs keep the strict console.
- **Email reset:** a reset link proves control of the mailbox only. It never removes TOTP. A changed password or email always notifies the old address.
- **Logo upload:** untrusted images are decoded on the server. Dimensions are checked before decoding, decodes are limited to 2 at a time, and the output is re-encoded with all metadata dropped.
- **Per-tenant database roles:** one tenant's runtime cannot read another tenant's database even if code has a bug (`REVOKE CONNECT ... FROM PUBLIC`). Test it: tenant A's role cannot connect to `flash_org_B`.

## 15. Implementation log

(Empty. Each phase writes its explain-back here before code and its report after.)
