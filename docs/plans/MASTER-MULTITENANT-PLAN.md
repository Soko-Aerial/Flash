# Master server, organisation list, request to join, simple tenant console (Stream M)

**Status (corrected 2026-12-18, review finding X-02):** M1 host-verified, NOT deployed (see §5.9); later phases per their own reports. Owner decisions D-1..D-6, D-9..D-14, D-16 and D-18 (2026-12-07) are in [`FLASH-MASTER-ROADMAP.md`](FLASH-MASTER-ROADMAP.md) §1. Do not re-ask them.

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

**Test IDs:** `PGSQL-01..04`, `MTEN-01..15`, `MDIR-01..05`, `OJR-01..16`, `CONS-01..14`, `MAIL-01..08`, `LOGO-01..04`, `SRVMOD-01` in `docs/testing/TEST-BACKLOG.md`.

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
| **Slug** | The organisation's URL name: `^[a-z0-9](?:[a-z0-9-]{1,30}[a-z0-9])$` (3–32 chars). Reserved: `admin api console master o health metrics well-known invite static assets www flash flash-relay enroll-assets`. (`flash-relay` added by M0: the client cuts a hub URL at `/flash-relay`.) |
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

### 3a. More facts, found by the independent plan review (2026-12-07; each was re-checked by the plan author)

| Fact | Where | Consequence for this plan |
|---|---|---|
| **Every** existing write transaction takes the SQLite write lock: `ServerDatabase.withTransaction` runs `BEGIN IMMEDIATE` ("so a check-then-insert can not interleave with another writer"). There are about 38 `withTransaction`, 36 `immediate` and 8 `ioTransaction` call sites. File quotas and announcement `seq`/pin limits rely on it. | `server/.../storage/ServerDatabase.kt:257-265` | §5.3: all three take the advisory lock |
| `ServerConfig` requires `port` and `adminPort` in `1..65535` and `adminPort != port` (unless `adminOnPublicPort`). `TlsSupport.connectors` adds the admin connector only when the ports differ. `AdminListenerPolicy.allows(localPort) = adminOnPublicPort \|\| adminPort == publicPort \|\| localPort == adminPort`. | `server/.../config/ServerConfig.kt:96-97,130`, `server/.../admin/AdminWeb.kt:22` | §7.6: ephemeral ports need explicit changes |
| The console session cookie is `__Host-flash_admin_session` (Path=/, no Domain) over TLS. A `__Host-` cookie must have Path=/, so all tenants on one origin would share it. | `server/.../admin/AdminWeb.kt:91,161` | §6.1a |
| The console router is hash-based (`admin-ui/js/router.js`). `admin-ui/index.html` holds about 30 absolute `/admin/ui/...` asset links. `AdminConsoleWeb` has legacy redirects `/admin/setup` → `/admin/#/setup` with root-absolute `Location`. | `server/src/main/resources/admin-ui/index.html`, `server/.../admin/AdminConsoleWeb.kt` | §6.1a |
| Invite web links: `IdentityStore.createInvite` wraps the `flash://enroll?server=<full url>` link as `https://<host of externalUrl>/invite/enroll#<b64>` (`InviteAppLink.wrap(host, …)`). `InviteAppLink`'s regex accepts only `/invite/(group\|enroll)` at the root. The landing page and `assetlinks.json` are served by `inviteWebRoutes` (`invites/InviteWebRoutes.kt`) from `FLASH_INVITE_ANDROID_FINGERPRINTS`. | `server/.../identity/IdentityStore.kt:173`, `core/common/.../protocol/InviteAppLink.kt:17,43`, `server/.../invites/InviteWebRoutes.kt` | §6.2: invite links stay at the master root (decision below) |
| `HubApiGate.DEFAULT_PUBLIC_PATHS` is an exact-match set (enroll, enroll renew, auth challenge/verify, hub info, revocations). Every other `/api/v1/*` path needs a device bearer. | `server/.../auth/ApiGate.kt:72` | §9.2 |
| `DefaultManagementGuard` allows a loopback caller only without `X-Forwarded-For`/`Forwarded`/`X-Real-IP`. | `server/.../observability/ManagementGuard.kt:24-29` | §7.6 |
| The server's main classpath has **no HTTP client** except the JDK's (`java.net.http`); the Ktor client is `testImplementation` only. | `server/build.gradle.kts` | §7.6, Stream C: use `java.net.http.HttpClient` and `java.net.http.WebSocket`; no new dependency |
| `IdentityStore.createInvite` opens its own `db.withConnection`; it cannot join a caller's transaction. | `server/.../identity/IdentityStore.kt` | §9.3 |
| `admin_users(username TEXT PRIMARY KEY, password_hash TEXT NOT NULL, totp_secret TEXT NOT NULL, …)`; the TOTP seal context is `"admin_users.totp_secret:$username"`; usernames match 3-64 chars of `[A-Za-z0-9._@-]`. | `server/.../admin/AdminAuthService.kt` | §10.1a |
| `SecretBox.sealBytes(plain, context)` / `openBytes` already do AES-256-GCM with `context` as AAD, format `nonce(12) ‖ ciphertext+tag`, no version byte. | `server/.../auth/SecretBox.kt:61-75` | §7.4: reuse it |
| `KeyTool.issueDelegation` signs with JDK `SHA256withECDSA` (random k) and sets `validFrom = now - 60 000`. A first delegation is only activated at start; later updates are hot-reloaded (`watchDelegationFile`). | `server/.../KeyTool.kt`, `HubServices.kt:166-180` | §7.5 |
| CLI subcommands: `serve`, `keytool`, `healthcheck`, `admin-recovery`, `help`. | `server/.../Main.kt` | §7.1 |
| SQLite driver is `io.github.willena:sqlite-jdbc` (the crypt fork), not xerial. Corrected counts: `PRAGMA` 7 hits in 2 files, FTS5 5. Also SQLite-only: `rowid` (13 hits in 4 files), `pragma_table_info('mailbox_envelopes')` in `HubDataKey.kt`. Files with SQL also include `auth/SqliteRevocationService.kt` and `HubDataKey.kt`. | grep 2026-12-07 | §5 |
| Migration components are `admin`, `audit`, `announcements`, `directory`, `files`, `identity`, `mailbox`, `group_join_links`. Legacy tables `device_registry` and `audit_log` (with `AUTOINCREMENT`) are created outside the component registry. | `server/.../storage/ServerDatabase.kt:~220-245` | §5.5 |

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

**Done 2026-12-07:** `docs/plans/master/M0-INVENTORY.md`, with 438 SQL statements in Part A–C. Its §0.2 lists the 21 plan changes M0 caused; each one is now in this plan. Relay check: no STOP (§0.2, last item).

---

## 5. Phase M1: server on PostgreSQL (standalone mode)

**Goal:** today's single-organisation hub runs on Postgres with no behaviour change, and every existing server test passes against Postgres. Owner decision D-3 and ADR-394.

### 5.1 Dependencies (pre-approved by D-3; versions checked on the day)

| Dependency | Use | Rule |
|---|---|---|
| `org.postgresql:postgresql` (JDBC driver) | runtime | Current stable from https://jdbc.postgresql.org |
| `io.zonky.test:embedded-postgres` + `io.zonky.test.postgres:embedded-postgres-binaries-bom` | `testImplementation` only | It runs real Postgres binaries without Docker, which the Windows dev box needs. Pin the binaries BOM to the same Postgres major as production (§5.6). |
| `io.github.willena:sqlite-jdbc` (the existing driver, a SQLite-crypt fork) | kept, but **only** for the `migrate-from-sqlite` command (§5.7) | Already present; move it out of the main data path |

Add each one to `gradle/libs.versions.toml` and `gradle/verification-metadata.xml` the way `hikaricp` was added (`git log -p -S hikaricp`).

### 5.2 Configuration (env and config-file names follow the existing `ServerConfig` pattern)

| Env | Config key | Default | Meaning |
|---|---|---|---|
| `FLASH_DB_URL` | `dbUrl` | (required) | `jdbc:postgresql://<host>:5432/<db>` |
| `FLASH_DB_USER` | `dbUser` | (required) | Role name |
| `FLASH_DB_PASSWORD_FILE` | `dbPasswordFile` | (required unless `FLASH_DB_PASSWORD`) | Path to a file holding the password (permissions checked like the other key files via `SecureFiles`) |
| `FLASH_DB_PASSWORD` | – | – | Allowed, but logged as a startup warning: "prefer FLASH_DB_PASSWORD_FILE" |
| `FLASH_DB_POOL_SIZE` | `dbPoolSize` | 10 (standalone) | Hikari maximum pool size. Hikari `minimumIdle = 2` standalone, `idleTimeout = 60 s`, `maxLifetime = 30 min` |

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
- **`withTransaction` and `ioTransaction` take the same lock.** Today `withTransaction` already runs `BEGIN IMMEDIATE` (§3a), and file quotas, announcement `seq` and pin limits are check-then-insert inside it. So **every** write transaction (`withTransaction`, `ioTransaction`, `immediate`) becomes: `autoCommit = false`, `SELECT pg_advisory_xact_lock(WRITE_LOCK_KEY)`, block, commit (rollback on throw). One shared private function implements it; the three entry points call it. The lock key is per database, so different tenants never wait for each other.
- **Read-only work** (`withConnection`, `io`) runs without the lock in autocommit mode, as today. **But about 23 single-statement writes run through `withConnection` today** (M0 §0.2 item 1, e.g. `OrganizationDirectory.kt:1778`, `AdminAuthService`). Each of them moves to `immediate` in M1, so that **every write takes the lock**, in a transaction or not. In tests, `PostgresTestDatabase` wraps the `DataSource` and fails the test when an `INSERT`, `UPDATE` or `DELETE` runs on a connection in autocommit mode, so a missed site shows up in the existing suite.
- **`Migrator.applyStep`** (`Migrations.kt:83`) has its own `BEGIN IMMEDIATE`; it becomes a call to the same shared write function.
- **Lock timeout:** every connection sets `SET lock_timeout = '5s'` (SQLite gave up after `busy_timeout=5000`). Without it, a nested write transaction on a second connection waits forever. A test opens a write transaction and, inside it, a second write on another connection, and expects an error within 6 s, not a hang.
- **The mailbox delivery cursor relies on this lock.** `seq` order equals commit order only because writes are serialised (M0 Part C). Narrowing the lock for enqueue later needs a new cursor design, not just an ADR line.
- **`AdminAuthService` loses its `ServerDatabase.inMemory()` default** (`AdminAuthService.kt:116`; `FlashServerEngine.kt:93` relies on it). Every caller passes the hub's database. The SQLite URL is built in `HubServices.kt:226` and `Main.kt:171`; both switch.
- **Downgrades are not allowed in M1.** A call site may skip the lock only after M1, with an ADR-394 amendment naming the call site and a concurrency test.
- **Test:** the existing two-thread file-quota race and a new two-thread announcement-seq race must both pass on Postgres (and fail when the lock is removed: mutation check).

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
| `rowid` (e.g. `ORDER BY rowid` in `OrganizationDirectory`, `MailboxSchema`, the FTS join) | An explicit `BIGINT GENERATED BY DEFAULT AS IDENTITY` column `row_seq` added to that table, and `ORDER BY row_seq`. Never rely on Postgres physical order |
| `pragma_table_info('x')` (in `HubDataKey.kt`) | `SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'x'` |
| Untyped `NULL` parameters (`SqlSupport.bind` uses `setNull(idx, Types.NULL)`; e.g. `(? IS NULL OR id != ?)` in `AnnouncementStore`) | pgjdbc cannot infer the type. `SqlSupport.bind` gets a typed overload (`bindNull(idx, Types.VARCHAR/BIGINT)`), and every `? IS NULL` site gets an explicit cast `CAST(? AS TEXT)` / `CAST(? AS BIGINT)`. M0 lists every such site |
| SQLite keeps a transaction usable after a failed statement | **Postgres aborts the whole transaction after any error**; every later statement fails until rollback. M0 lists every `try { … } catch` around a statement **inside** a transaction; each one either moves the statement out of the transaction, uses `SAVEPOINT`/`ROLLBACK TO SAVEPOINT`, or uses `ON CONFLICT` instead of catching |
| Constraint failure detection by message | SQLState `23505` (unique), `23503` (foreign key), `23514` (check) via `SQLException.sqlState` |
| FTS5 table + triggers (`announcement_fts`) | A generated column `search tsvector GENERATED ALWAYS AS (to_tsvector('simple', coalesce(<title>,'') || ' ' || coalesce(<body>,''))) STORED` + `CREATE INDEX ... USING GIN (search)`. Query: `search @@ to_tsquery('simple', ?)` with `?` built in Kotlin by splitting the user query into tokens of letters and digits only (`\p{L}\p{N}`), each turned into `token:*`, joined with ` & `. Empty after cleaning → **an empty result, as today** (`AnnouncementStore.kt:593`; corrected by M0, which found the fallback is not today's behaviour). Read the real column names from `AnnouncementStore`. Known differences from FTS5 (accent folding, the words AND/OR/NOT/NEAR, email and URL tokens) are pinned by tests with their expected results |
| SQLite trigger (`CREATE TRIGGER IF NOT EXISTS … BEGIN …; END`) | `CREATE OR REPLACE FUNCTION <name>_fn() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN …; RETURN NULL; END $$;` then `DROP TRIGGER IF EXISTS <name> ON <table>; CREATE TRIGGER <name> AFTER … FOR EACH ROW [WHEN (…)] EXECUTE FUNCTION <name>_fn();`. Five triggers are kept (`trg_hub_sealing_on_status`, `trg_hub_sealing_on_delete`, `retire_group_mailbox_membership`, `mailbox_totals_ai`, `mailbox_totals_ad`); the three FTS triggers are dropped |
| `GLOB ?` (`HubDataKey.kt:37`) | Case-sensitive `LIKE ? ESCAPE '\'` with the pattern translated (`*` → `%`, `?` → `_`, existing `%`/`_`/`\` escaped). Never `ILIKE` |
| `CAST(x AS INTEGER)` | `CAST(x AS BIGINT)` (`AnnouncementStore.kt:796`: a 32-bit cast would overflow) |
| `INTEGER PRIMARY KEY` without `AUTOINCREMENT` | `BIGINT PRIMARY KEY` (no identity; the code supplies the value) |
| `SUM(<bigint>)` | `CAST(SUM(x) AS BIGINT)` (Postgres returns `NUMERIC`) |
| Column-existence probe by catching a failed `SELECT` (`OrganizationDirectory.kt:1708,1712`) | Delete it: the Postgres baseline always has the column |
| `ORDER BY <text>` used for paging cursors | `ORDER BY <text> COLLATE "C"` so the order stays byte order, as in SQLite |
| `VACUUM` / `incrementalVacuum` | Removed; autovacuum (§5.3) |

### 5.5 Migrations

- **One squashed baseline step per component.** Each component (`identity`, `directory`, `admin`, `audit`, `mailbox`, `announcements`, `files`, `group_join_links`, and whatever M0 finds) plus `mailbox_group_authorization` (found by M0; its trigger spans the directory and mailbox tables, so it is created after both) **plus** a new component `legacy` holding the tables created outside the registry today (`device_registry`, `audit_log`; dead in production except the `device_registry` read at `MailboxStore.kt:98`, ported unchanged, removal is a later ADR) gets **one** new Postgres step at **version 1**, holding the full current schema in Postgres DDL. The old SQLite steps are deleted from the main code path, but their last versions are copied into `SqliteImportVersions.kt` (§5.7).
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
  - (c) announcement search: prefix match, a multi-word AND, punctuation-only query → empty result (today's behaviour, M0), accents and the words AND/OR/NOT pinned, a 5 000-row search under 200 ms;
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

### 5.9 M1 report (2026-12-07, branch `feature/master-server`)

**Status: host-verified, NOT deployed to the test server.** Per D-16 and IMPLEMENTER-EXPECTATIONS §6, M1 is not done until
the test-server steps in `tools/hub-test-server/README.md` "Moving to PostgreSQL" have run with the owner (PGSQL-01..04).

**Gate (measured).** `tools\flash-gradle.cmd :server:test --rerun --continue --no-daemon --max-workers=4` on the Windows dev
box: `BUILD SUCCESSFUL in 6m 56s`. The JUnit XML holds 91 suites and 800 tests, with 0 failures, 0 errors and 0 skipped.
The SQLite baseline was 783 tests in 162 s, so the suite is about 2.6 times slower on embedded Postgres. The added time is
fixture work (a schema, a pool and the migrations per test), not hub code.

**What changed (code):**
- `ServerDatabase` is Postgres-only, behind HikariCP.
  - Every write takes `pg_advisory_xact_lock(WRITE_LOCK_KEY)` through one function (`lockedTransaction`, `storage/Tx.kt`).
  - `lock_timeout = '5s'` is set on every pooled connection.
  - `probe()` returns null WAL fields; they are documented in `docs/protocol.md`.
- There are ten components, each with one Postgres baseline at version 1. `SqliteImportVersions` records the 2.3.x versions.
- §5.4 was applied site by site, including `RETURNING seq`, the `SUM` casts, `CAST(? AS TEXT)`, `information_schema`,
  `starts_with`, the plpgsql triggers and `row_seq` on 5 directory tables.
- 20 autocommit writes in `AdminAuthService`, plus the others M0 listed, now go through `immediate`.
- Configuration: `FLASH_DB_URL`, `FLASH_DB_USER`, `FLASH_DB_PASSWORD_FILE` (made owner-only) or `FLASH_DB_PASSWORD` (with a
  warning), and `FLASH_DB_POOL_SIZE` (1..200). The hub refuses to start without a `jdbc:postgresql:` URL, and the log names
  only the host and the database.
- `server migrate-from-sqlite` (`SqliteImport.kt`):
  - It opens the file read-only, and the source SHA-256 is unchanged in the test.
  - It refuses a file with the wrong versions, or a target that already has tables.
  - It creates the baselines and copies every table in one transaction, so it applies all or nothing.
  - It fixes the identity sequences, recomputes `mailbox_totals`, and prints source and target counts per table.
  - Exit codes are 0, 1 (refused or mismatch) and 2 (usage).

**Deviations from this plan (each with its reason):**
1. **One schema per test instead of one database per test (§5.6).** `CREATE DATABASE` copies about 300 files. On Windows
   that cost about 3.4 s per test even for a test that does nothing (measured from the per-test XML times of the first
   full run, 19 min 13 s). `CREATE SCHEMA` is a catalog insert, so `PostgresTestDatabase` now hands out `currentSchema=`
   URLs on one database per test JVM. The hub resolves every catalog lookup through `current_schema()`, so a schema is a
   whole hub. Side effect: all schemas share the database's one advisory lock, so tests of one JVM that write at the same
   moment serialise. That is slower, never wrong.
2. **Search folds accents and splits on punctuation (§5.4 FTS row).** 2.3.x used FTS5's `unicode61` tokenizer: "cafe" found
   "café", and "org" found "example.org". The `'simple'` config alone does neither, and M1 promises no behaviour change.
   - The generated column uses an IMMUTABLE SQL function `flash_search_fold`. It applies NFD, strips U+0300..U+036F and
     turns ASCII punctuation into spaces. `toPrefixTsQuery` folds the query the same way.
   - No extension was needed (`unaccent` was not used). `normalize()` requires a UTF8 database, which the deployment doc
     requires.
3. **The compose service is named `postgres`, and the password is a bind-mounted file, one owner-only copy per container**
   (uid 70 for `postgres:18-alpine`, 10001 for the hub image), rather than a compose `secrets:` entry. Both containers
   read the file as their own user, and the hub refuses a password file others can read.
4. **`COLLATE "C"` is applied at the 8 text sort sites M0 S-X1 listed** (announcement cursor and order, admin users,
   settings, departments, file recipients, invite and device listings). It is not set on the columns.

**Tests removed or rewritten (none weakened):**
- Seven tests checked SQLite-era step-by-step migrations (`migration3/4/5/6…`, identity v1→v2, the mailbox v1→v2 upgrade).
  The steps no longer exist. Six were rewritten to check the same guarantee against the baseline: a row written without
  the later column reads its default, and the cleanup triggers fire for pre-existing rows. The mailbox v1→v2 test was
  removed: a v1 file must first be upgraded by a 2.3.x hub, and the importer test covers the rest.
- Two `DataAtRestTest` cases checked the permissions of `flash-hub.db` and its `-wal`/`-shm` files, which no longer exist.
  They were replaced by two tests on the new secret: the password file is tightened to owner-only, and a missing or
  empty file refuses to start, with the environment variable as fallback.
- Tests that wrote raw SQL without the lock now use `withTransaction`. The test guard rejected them, which is the guard
  working. Two SQLite `RAISE(ABORT)` failure-injection triggers became plpgsql. The two "the plaintext is nowhere in the
  hub's files" scans now also scan every stored database value (`PostgresTestDatabase.storedValues`), because the rows
  left `<dataDir>`.

**New tests:**
- `AnnouncementSearchTest` (8 tests):
  - prefix, AND, punctuation split, accents both ways, operator words, punctuation-only query returns empty, edit
    reindexes;
  - 5,000 rows, with the rare-word search under 200 ms (asserted).
- `InviteStateCountTest`: the `GROUP BY` alias with a bound parameter, and byte-order device listing.
- `SqliteImportTest` (5 tests).
- `ServerDatabaseTest` was rewritten (15 tests):
  - lock serialisation;
  - a nested writer fails in under 6 s with `55P03`;
  - the guard refuses an unlocked write;
  - BIGINT round-trip;
  - `23505` rolls back the transaction;
  - only Postgres URLs are accepted.
- Downgrade refusal stays in `MigratorTest`.

**Mutation check (the lock).** I replaced `pg_advisory_xact_lock` with `pg_advisory_xact_lock_shared`. The lock is still
taken, so the test guard passes, but writers no longer exclude each other. Then I restored it.
- First run: 3 of 8 lock tests failed:
  - `writeTransactionsAreSerialisedByTheHubWriteLock`;
  - `concurrentPinsWithTwoAlreadyPinnedOnlyOneFits`;
  - `concurrentCreatesWithTheSameClientRequestIdMakeOneRow`.
- **Two quota race tests survived: a pre-existing weakness, now fixed.**
  - The file test raced two senders once on a cold pool. Each sender opened a new connection (tens of ms), which
    staggered them.
  - The mailbox test ran one round.
  - Both now run 8 rounds, and the file test warms the pool first with 6 senders.
- After the fix, both fail under the mutation. File: round 0, all 6 senders reserved. Mailbox:
  `concurrentSendersCanNotBothSqueezeIntoTheLastQuotaSlot`.
- With the real lock, the whole suite passes (gate above).
- `concurrentCreatesGetDistinctSeqNumbersWithNoGaps` and `concurrentUpdatesWithTheSameExpectedSeq…` pass even under the
  mutation. Their outcome is held by row locks on the state row and the conditional UPDATE, which is correct either way.

**Adversarial review (own findings, not yet seen by a second reviewer):**
1. All writes in one hub are serialised by design (ADR-394). Throughput is unmeasured; M8 measures it.
2. In tests, schemas share one advisory lock. A leaked hub from an earlier test (its housekeeping thread) can hold it
   briefly. Its pool is closed by then, and the warnings in the log ("HikariDataSource … has been closed") are that leak,
   not a failure.
3. The accent fold covers U+0300..U+036F only.
   - unicode61 also folds a few precomposed letters that NFD does not decompose (for example "ø" and "ł"). Those still
     differ.
   - CJK tokenisation also differs from FTS5 (PostgreSQL keeps a CJK run as one word).
   - Not tested.
4. `LIKE` became `ILIKE` for audit and device search. ILIKE folds non-ASCII case too, where SQLite folded ASCII only, so
   searches can match slightly more than before.
5. The embedded test binaries cover Windows, Linux amd64/alpine and macOS amd64, not arm64. A Linux arm64 CI runner
   would fail to start the tests.
6. The deployment doc says PostgreSQL 14 or newer (because of `CREATE OR REPLACE TRIGGER`), but only 18 was run.
7. If the password file's owner does not match the container user, `SecureFiles.restrictToOwner` fails on the read-only
   mount and the hub refuses to start. The message names the file, and the compose comment shows the `chown`.
8. `migrate-from-sqlite` copies everything in one transaction. A very large mailbox makes a long transaction and a large
   WAL on the target. It is fine for the test hub's size, and unmeasured above that.
9. `deploy.ps1` only swaps `app/`. Deploying a 2.4 build onto the old compose file makes the hub refuse to start. The
   README says so in a warning box, but the script does not check.
10. The `MainCommandsTest` healthcheck flake (the port taken between `freePort()` and bind) existed before M1. The test
    now retries on a new port up to 3 times; the flake's cause is unchanged.
11. `COLLATE "C"` is applied at the sites M0 listed. A new text `ORDER BY` added later needs it too, and nothing enforces
    that.
12. `FLASH_DB_PASSWORD` in the environment is still accepted, with a warning, as the plan allows.

**Not done (matches the handoff and the backlog):**
- Test-server deployment and PGSQL-01..04 with the owner (D-16).
- A second-reviewer adversarial pass.
- A measured `migrate-from-sqlite` run on a copy of the real test hub file (PGSQL-02).
- An arm64 test-binary decision.

---

## 6. Phase M2: a hub under a base path; the app path-aware

**Goal:** a hub can serve as `https://host/o/<slug>` behind a proxy that strips `/o/<slug>`. Standalone at `/` keeps working.

### 6.1 Server

- **New `ServerConfig` fields:**
  - `publicBasePath: String = ""` (env `FLASH_PUBLIC_BASE_PATH`; regex `^(/[a-z0-9-]+)*$`; no trailing slash);
  - `consoleBasePath: String = "/admin"` (env `FLASH_CONSOLE_BASE_PATH`, same regex).
- **`externalUrl`** must then end with `publicBasePath`. Startup refuses a mismatch. Add a test.
- **Routing stays at the root inside the tenant.** (M0: `HubApiGate.admit` gates only paths starting with `/api/v1`, `ApiGate.kt:51`, so an unstripped prefix would **skip the bearer check**. Two tests: `/o/acme/api/v1/directory` without a bearer through the front door → 401; a tenant handler asserts it never receives a path starting with `/o/`.) The **proxy strips** `/o/<slug>` for public routes and maps `/o/<slug>/console/...` → `/admin/...` (§7.6). The tenant **never** trusts `X-Forwarded-Prefix`; it uses its configured `publicBasePath` and `consoleBasePath` when it **generates** URLs. That covers:
  - invite links (`createInvite(externalUrl, ...)`, already including the path);
  - the setup URL (`setupUrlFor`);
  - cookie `Path` attributes;
  - `Location` headers;
  - the console HTML.
- **Console HTML/JS.** The server injects `<html data-base="<consoleBasePath>">` when serving `admin-ui/index.html`. `api.js` reads `document.documentElement.dataset.base` and uses `${base}/api/v1` instead of the hard-coded `/admin/api/v1`. Every `href` and `fetch` in `admin-ui/js` that starts with `/admin` is changed to use the base (fix them from the M0 URL inventory). The Node tests (`server/src/test/resources/admin-ui-tests` or wherever `announcements.test.mjs` lives) gain one test that renders with `data-base="/o/acme/console"` and asserts the API calls go to `/o/acme/console/api/v1/...`.
- **`AdminWeb.originAllowed`:** already compares against `externalUrl`. Add a test with a path-carrying `externalUrl`.
- **Generated route list:** `docs/protocol-routes.txt` is generated and sorted (it has no sections). Every phase that adds a route **regenerates** it with the existing generator and commits the result; `RouteTableContractTest` checks it.
- **Node tests** live in `server/admin/admin-ui-tests/` since M2b; run `node --test server/admin/admin-ui-tests/*.test.mjs`.

### 6.1a Console under a path prefix: cookies, links, assets (all tenants share one browser origin)

All tenant consoles on a master are served from **one origin** (`https://<master>`). Path does not isolate scripts in a browser. The rules below keep sessions apart; the residual risk is written into `docs/security.md` (§14).

- **Cookie.** In FULL/standalone nothing changes (`__Host-flash_admin_session`, Path=/). When `consoleBasePath != "/admin"` (master tenants), the cookie is `__Secure-flash_admin_<slug>` with `Path=<consoleBasePath>/`, `Secure`, `HttpOnly`, `SameSite=Strict`, no `Domain`. Each tenant reads only its own cookie name. Test: logging into org A then org B in one browser keeps both sessions (two cookies, no overwrite).
- **CSRF.** The Origin header carries no path, so it cannot tell tenants apart. CSRF protection for master tenants rests on the existing per-session CSRF token (header on every write) plus `SameSite=Strict`; `originAllowed` still checks the master origin. Test: a write with a valid cookie for org B but org A's CSRF token is refused.
- **Browser storage.** Every browser storage name the console uses is prefixed with the slug read from `data-base`. M0 found exactly two: the `localStorage` key `flash.hub.theme` and the IndexedDB database `flash-hub-console` (step-up key, `stepup-key.js:8`; unused in SIMPLE but kept correct). No `sessionStorage` is used.
- **Redirects and generated console URLs** (M0 Part E): the `/admin` → `/admin/` redirect and `LEGACY_REDIRECTS` (`AdminConsoleWeb.kt:193-223`), `setupUrlFor` (`HubServices.kt:80`) and the enrol landing page's `/enroll-assets/...` links (`EnrollLandingPage.kt:46,50`) are built from `consoleBasePath`/`publicBasePath` or made relative. One test per site.
- **Assets.** ~~`<base href>`~~ **Not possible:** the console CSP has `base-uri 'none'` (`AdminConsoleWeb.kt:38`, found by M0), and the CSP stays. Instead **every** absolute `/admin/...` asset and link in `index.html` (42 links, `index.html:10-51`) and `admin-ui/js` becomes **relative**, and the server injects `data-base="<consoleBasePath>"` in a render step. `index.html` is served today as a cached static asset with an ETag over its file bytes, so the render step computes the ETag over the rendered output (per tenant). M0 Part E lists every site. A test loads the console under `/o/acme/console/` in the Ktor test host and asserts that no response references `/admin/`.
- **Links into the console use the hash router**, never a redirect: setup `…/console/#/setup/<token>`, reset `…/console/#/reset/<token>`, email confirm `…/console/#/confirm-email/<token>`, login `…/console/#/login?email=<urlencoded>`. The token is in the fragment, so it never reaches a server log or a `Referer`. The legacy redirects in `AdminConsoleWeb` stay for FULL only; in master mode their `Location` is built from `consoleBasePath` (relative to the prefix, never root-absolute). Test: no response under `/o/<slug>/console` carries a `Location` that does not start with `/o/<slug>/`.

### 6.2 Client

**From M0 (Part E):**
- `HubUrlPolicy.baseUrl` cuts at the **first** `/flash-relay` (`HubUrlPolicy.kt:85`) and `normalizeRelayUrl` uses `endsWith` (`KtorRelayTransport.kt:385`). Change `baseUrl` to strip only a **trailing** `/flash-relay` segment. Test with `https://m/o/flash-relay-x/flash-relay`, which is not a reserved slug.
- **Hub group invites:** `RealFlashChatRepository.kt:2602-2604` passes `baseUrl(hubUrl)`, which keeps `/o/<slug>`, to `InviteAppLink.wrap`. `wrap` refuses it, so the user silently gets a bare `flash://g/2/` link. Wrap with the authority host only, as enrol invites do.
  - A token is resolved against the device's own hub (D-2: one organisation per device), so another organisation's token fails as "not found" and never reaches the wrong organisation.
  - The "belongs to a different Hub" message (`:2614-2622`) compares hosts, so it cannot fire between two organisations on one master. That is accepted: the generic "not found" sentence is shown instead.
  - Test: a group invite created on `https://m/o/acme` is `https://m/invite/group#…`.

- **`HubUrlPolicy.Parsed`** gains `path: String`: everything after the authority up to `?`/`#`, without a trailing `/`, and with a trailing `/flash-relay` removed.
- **`sameHub(a, b)`** requires an equal host, effective port **and path**.
- **Tests in `HubUrlPolicyTest`:**
  - `https://m.example/o/acme` vs `https://m.example/o/acme/` → same;
  - `.../o/acme` vs `.../o/acme/flash-relay` → same;
  - `.../o/acme` vs `.../o/beta` → different;
  - root vs `/o/acme` → different;
  - uppercase path → different (paths are case-sensitive).
- **Relay URL:** find where the relay URL is built from the hub URL (grep `PATH_RELAY` in `core/enterprise`). Assert with a test that `https://m.example/o/acme` gives `wss://m.example/o/acme/flash-relay`.
- **`sameHub` is a security property.** It decides whether a stored credential may be sent to a URL. Its four call sites (`HubRestExecutor:50`, `EnterpriseDirectoryClient:288`, `HubFileTransfers:342,358`) must all go through the path-aware version; a test per call site sends a request to `/o/beta` with org `acme`'s credentials and asserts it is refused **before** any network call.
- **Invite links stay at the master root (decision of the plan review, 2026-12-07).** `createInvite` already produces `https://<master>/invite/enroll#<b64(flash://enroll?server=https://<master>/o/<slug>&…)>`: the slug travels **inside** the fragment's `server=` URL. Therefore:
  - `InviteAppLink`, `FlashGroupInviteJoinMath.INVITE_URI_REGEX` and the manifest's exact `android:path` filters **do not change**. The master build sets `flashHubInviteLinkHost` (and `flashInviteLinkHost` for group links) to the master host.
  - The **front door** serves `/invite/enroll`, `/invite/group`, `/invite/assets/*` and `/.well-known/assetlinks.json` by mounting the existing `inviteWebRoutes(route, fingerprints)` with `FLASH_INVITE_ANDROID_FINGERPRINTS` from the master config (§7.2). No new landing page.
  - Test (client): `flash://enroll?server=https%3A%2F%2Fm.example%2Fo%2Facme&…` and its `https://m.example/invite/enroll#…` wrapper both parse to `serverUrl = https://m.example/o/acme`, on Android (`MainActivity`) and desktop (`DesktopShell` single-instance handoff, `FlashEnrollDialog`).
  - Test (server): a tenant's `createInvite` output, opened through the front door, returns the landing page (200) and its fragment decodes to the tenant URL with the slug.
  - No `pathPattern` or `flashMasterHost` property is added.

**Exit:** a standalone hub at `/` passes every test; a hub configured with `publicBasePath=/o/acme` behind a test proxy passes the M2 tests (including §6.1a); `MTEN-01..03` are written.

### 6.3 M2 report (2026-12-08, branch `feature/master-server`; explain-back in §15)

**Built.**
- **Server.**
  - `ServerConfig.publicBasePath` / `consoleBasePath` (`FLASH_PUBLIC_BASE_PATH`, `FLASH_CONSOLE_BASE_PATH`). Startup checks:
    - both paths must match the pattern;
    - `consoleBasePath` must not be empty;
    - `publicBasePath` may not contain a `flash-relay` segment;
    - `externalUrl` must end with `publicBasePath`, segment-aware.

    The default `externalUrl` appends `publicBasePath`.
  - `AdminWeb`: a per-tenant cookie, `__Secure-flash_admin_<slug>` (plain http: `flash_admin_<slug>`), with
    `Path=<consoleBasePath>/`. The standalone cookie names and paths are unchanged.
  - `adminConsoleRoutes` renders `index.html` with `<html data-base="…">`. `StaticAssets.Render` caches, compresses and tags the
    rendered bytes. The `/admin` redirect and the 7 legacy redirects are built from the base.
  - `setupUrlFor`: a tenant gets `<external origin><consoleBasePath>/#/setup`.
  - The enrolment landing page's two asset links are now relative.
- **Console.**
  - The 42 links in `index.html` are relative (`ui/...`), and `base-uri 'none'` stays.
  - New `js/tenant.js`: `consoleBase`, `apiBase`, `storageName`. `api.js` takes its default base from it, and `theme.js`,
    `theme-boot.js` (an inline copy of the rule) and `stepup-key.js` name their storage with it.
- **Client (§6.2).** All §6.2 items are done. `HubUrlPolicy` has `Parsed.path`, and `sameHub` compares the path. `baseUrl` and
  `KtorRelayTransport.normalizeRelayUrl` strip only a whole trailing `/flash-relay` segment. That also fixed two bugs the M0
  inventory missed: `…/flash-relay/` used to become `/flash-relay/flash-relay`, and a host named `flash-relay` was cut. The
  hub group invite is wrapped with the authority only.

**Tests.**
- **Server:**
  - `BasePathTest` (7): two real hubs behind an in-process front door that strips `/o/<slug>`. It covers the bearer gate through
    the door, the landing page's assets, an invite at the master root, the console shell and every asset through the prefix,
    every redirect, two console sessions in one cookie jar, and a cross-tenant CSRF refusal. It also asserts that no tenant ever
    receives a path starting with `/o/`.
  - `BasePathConfigTest` (10) and `AdminCookieScopeTest` (3).
  - `AdminConsoleWebTest`'s assertions on absolute links were changed to relative ones.
- **Node:** `tenant.test.mjs` (5), including a guard that fails on any `"/admin/` literal.
- **Client:**
  - `HubUrlPolicyTest`, `RelayUrlNormalizationTest`, and `HubBasePathTest`, which runs on both the JVM and the Android host.
  - A refusal test per `sameHub` call site: `HubRestExecutor` (through both announcements and files),
    `EnterpriseDirectoryClient`, and `HubFileTransfers` (upload resume and download reuse).
  - The group-invite link test, and the parse tests on hub-protocol, ui/chat, desktop and app.
- **Mutation checks:**
  - With the cookie path set to `/` and the redirect base set to `/admin`, 3 `BasePathTest` tests failed. Restored.
  - With `sameHub` back to host and port only, 6 of 59 tests failed, covering all four call sites. Restored.

**Gate (`--no-daemon --max-workers=2`):**
- `:server:test`: 820 tests in 94 suites, 0 failures, 0 skipped, 9 min 41 s.
- Node: 102 tests, 0 failures.
- Client modules:
  - `:core:enterprise:jvmTest`: 334 tests.
  - `:core:enterprise:testAndroidHostTest`: 203 tests.
  - `:core:hub-protocol:jvmTest`: 139 tests.
  - `:core:messaging:jvmTest`: 474 tests.
- Targeted:
  - `FlashEnrollMathTest`: 4.
  - `SingleInstanceControllerTest`: 13.
  - `AndroidEntryShellWiringTest`: 10.
- `:app:compileDebugKotlin` and `:desktop:compileKotlinJvm`.

All 0 failures. The first full server run was stopped by Claude Code because the PC ran low on memory. Its log showed one failure,
a pre-existing race in a test (ERROR-1138), which was fixed in the test.

**Not done, noted for M3 or M7:**
- `HubStatus.hubHost` drops the path, so every organisation on a master shows the same "Hub address".
- `FlashHubMath.linkNeedsConfirmation` compares hosts only.
- `acceptHubGroupInvite`'s "belongs to a different Hub" check compares hosts only. The plan accepts this.
- The dead constant `HubContract.PATH_ADMIN_ANNOUNCEMENTS` was left in place.
- Reserving slugs (`console`, `invite`, `api`) is M3's job.
- `MTEN-01..03` need a device and a real proxy, so they stay TODO.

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
| `admin` (Kotlin only; `resources/admin-ui` adds about 10 848 lines of JS/HTML/CSS) | 5 368 | `relay` | 1 996 |
| `directory` | 3 528 | `mailbox` | 1 299 |
| `auth` | 3 227 | `files` | 1 267 |
| `announcements` | 1 751 | `identity` | 1 201 |
| `storage` | 699 | `core` | 682 |
| `observability` | 546 | `config` | 511 |
| `invites` | 31 | root (`HubServices`, `Main`, `KeyTool`, `HubDataKey`, `ServerVersion`) | rest |

### 6b.2 Target modules

| Module | Contains | May depend on |
|---|---|---|
| `:server:foundation` | `config`, `observability`, `storage` (Postgres `ServerDatabase`, `Tx`, `Migrator`), `HubDataKey`, `SecretBox`, clock and limiter utilities (`HubRateLimits`), the error body (`respondError`/`respondJson`), **and the shared contracts extracted in step M2b-0**: `HubPrincipalResolver` (today in `relay`), the `RevocationService` interface, the migration component registry (so `storage` no longer imports `mailbox.MailboxSchema`), `StaticAssets`, and the `MasterHooks` interface with its no-op implementation (§7.8); **added by M0 (Part F):** `SecureFiles`, `TrustedProxies`, `ServerVersion`, `canonicalPath` and `BaselineHeaders` | `:core:hub-protocol`, `:core:common`, libraries |
| `:server:identity` | `identity`, `auth` (enrolment, certificates, revocation, bearer/principal), `invites` | `foundation` |
| `:server:directory` | `directory` | `foundation`, `identity` |
| `:server:messaging` | `relay` (except the call files below), `mailbox` | `foundation`, `identity`, `directory` (through the interfaces the code uses today; M0 lists them), `calls` (only the `CallSignalPolicy` interface) |
| `:server:calls` | Today: `relay/CallConfigRoutes.kt` (`CallIceService`, `callConfigRoutes`), and the active-call bookkeeping now inside `RelayFrameRouter` (`ActiveCallKey`, `isActiveCall`, `trackCallSignal`, `callSignalAction`, about 80 lines), extracted behind an interface `CallSignalPolicy { fun mayForward(callId, from, to, action, now): Boolean; fun onForwarded(callId, from, to, action, now) }`. Later: Stream C's `TurnCredentialProvider`, `CoturnProvider`, `CloudflareTurnProvider`, `CloudflareApi`, the account-pool use (C1), usage reading (C2) and the SFU control plane routes (C3) | `foundation`, `identity` |
| `:server:announcements` | `announcements` | `foundation`, `identity`, `directory` |
| `:server:files` | `files` | `foundation`, `identity`, `directory` |
| `:server:admin` | `admin` + `admin-ui` resources | every feature module above |
| `:server:runtime` | `HubServices`, `core` (`FlashServerEngine`), `Main`, `KeyTool`, `ServerVersion`: the wiring and the executable | all of the above |
| `:server:master` (built in M3) | the master | `runtime` (it builds `HubServices`), `foundation`; **added by Stream C (C1 §4.5, 2026-12-11):** `calls` (the Cloudflare account pool calls Cloudflare only through `CloudflareApi` and hands each organisation's keys to its hub as `TurnAccount`s) |
| `:server:mail` (built in M6) | Angus Mail, outbox | `foundation` |

**As built (M2b, 2026-12-08):** the runtime is `:server` itself in `server/` (not a `:server:runtime` project), so every deploy
path is unchanged; `HubDataKey` stays in the runtime (it opens admin and mailbox rows); `MasterHooks` is added by M3. The
"M2b report" in the implementation log lists the modules, every `internal` → `public` change and the deviations.

**Rules** (checked by a test, §6b.4):
1. Feature modules never depend on each other except as listed. `admin` and `runtime` are the only modules that see everything.
2. A feature module never depends on `runtime` or `admin`.
3. No cycles.
4. Everything a module does not export is `internal`. A cross-module call that needs a class to become `public` gets a narrow interface in the owning module instead. Widening a class to `public` only to compile is a banned shortcut (quality contract §5.7).
5. The `:server` path keeps working as a build alias: `:server:runtime` produces the same fat jar under the same name, and the Docker image and compose files change only their build path.

**The real import graph is cyclic today** (measured by the plan review, 2026-12-07, imports and fully-qualified names): config→auth; storage→auth, mailbox; auth→core, directory, identity, relay, storage (e.g. `ApiGate` imports `relay.HubPrincipalResolver`; `AuthRoutes` imports `directory.OrganizationDirectory` and `relay.RelayFrameRouter`); identity→auth, directory, relay, storage; directory→auth, identity, observability, relay, storage; relay→auth, directory, mailbox, observability; mailbox→auth, observability, storage; announcements/files→auth, relay, storage; observability→mailbox, relay; invites→admin (`StaticAssets`). So the split starts with **step M2b-0** (§6b.3): move the shared contracts into `foundation`, and break the remaining edges with narrow interfaces owned by the lower module (for example, `AuthRoutes` gets a `DirectoryLookup` interface implemented in `directory` and passed in by `runtime`), until every edge is allowed by this table.

**M0 measured it (Part F of `docs/plans/master/M0-INVENTORY.md`, rerun with `python -I docs/plans/master/server-import-graph.py`):**
- All 13 packages except `observability` form one cycle.
- After the foundation moves above, **11 edges** remain. They are fixed in M2b-0 with:
  - `EnrollLandingPage` moved from `admin` to `invites`;
  - four narrow interfaces, each implemented by its owner and wired in `runtime`:
    - `DepartmentTransition` (in `identity`): replaces the `internal` top-level `cleanupDepartmentTransition` in `HubServices.kt:685`, called from `AuthRoutes.kt:208` and `AdminApi.kt:493`;
    - `DeviceDirectory` (in `identity`): `getDepartmentMember`, `removeDevice` and `registerMember`, used by `AuthRoutes` and `DeviceNameService`, implemented by `OrganizationDirectory`;
    - `SessionKicker` (in `identity`): `kick`, used by `AuthRoutes.kt:214`, implemented by `RelayFrameRouter`;
    - `AnnouncementBroadcaster` (in `announcements`): used by `AnnouncementRoutes`, adapted to `RelayFrameRouter` in `runtime`.
- M2b-0 ends when the script prints no edge in its "NOT allowed" table.

**If M2b finds a further cycle the table above does not allow** (likely between `auth`, `directory` and `relay`): stop. Write the cycle and the proposed interface into the implementation log, amend this table in the same commit, and only then move code. Do not break a cycle by merging modules without writing it down.

### 6b.3 Steps

0. **M2b-0: extract contracts.** Move the shared contracts listed in the `foundation` row into `:server:foundation` while still inside the single `:server` module (package moves only, one commit), then re-run the import graph and paste it. Only when every remaining edge is allowed by §6b.2 or has a written interface plan does step 2 start.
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
| `server serve-master` | Runs the master (§7.2–§7.8) |
| existing `serve`, `keytool`, `healthcheck`, `help` | Unchanged |
| existing `admin-recovery` | Unchanged for standalone hubs. In master mode it is **not** offered for tenants (there is no per-tenant CLI): the master console's admin actions (§7.7) replace it. Master admins who lose their TOTP use `server master-admin-add --reset-totp --username <u>` (new flag, asks for the password, prints a new `otpauth://` URI, audited) |

### 7.2 Master configuration

| Env | Default | Meaning |
|---|---|---|
| `FLASH_MASTER_DATA_DIR` | (required) | Holds `master.kek`, the listing key and `orgs/<org_id>/` tenant data dirs |
| `FLASH_MASTER_PUBLIC_URL` | (required, https) | e.g. `https://flash.example` (OD-3; on the test server, the tunnel URL) |
| `FLASH_MASTER_BIND` | `127.0.0.1:8443` | Public front door. It speaks plain HTTP **only on loopback**, behind the TLS terminator (tunnel or Caddy). Binding a non-loopback address requires `FLASH_MASTER_TLS_CERT_FILE` + `FLASH_MASTER_TLS_KEY_FILE` (the front door then terminates TLS itself); startup refuses a non-loopback plain bind |
| `FLASH_MASTER_ADMIN_BIND` | `127.0.0.1:8444` | Master console (loopback by default, like today's admin port) |
| `FLASH_DB_URL` / `FLASH_DB_USER` / `FLASH_DB_PASSWORD_FILE` | (required) | Connection to `flash_master`. The role must have `CREATEDB` and `CREATEROLE` |
| `FLASH_DB_ADMIN_URL` | derived (`flash_master` → `postgres`) | Maintenance database used for `CREATE DATABASE` |
| `FLASH_TENANT_DB_HOST` | host of `FLASH_DB_URL` | Host tenants connect to |
| `FLASH_TENANT_POOL_SIZE` | 3 | Hikari **maximum** pool per tenant. `minimumIdle = 0`, `idleTimeout = 60 s`, `maxLifetime = 30 min`, so an idle tenant holds no connection. **Postgres `max_connections`** must be ≥ `orgs × FLASH_TENANT_POOL_SIZE + FLASH_DB_POOL_SIZE + 10`; the master logs the formula's value at start and warns when `SHOW max_connections` is lower. Above 30 organisations the runbook adds PgBouncer (transaction mode) and the plan's M8 load test decides |
| `FLASH_TRUSTED_PROXIES` | empty | As today: the proxies in front of the master (tunnel or Caddy) |
| `FLASH_INVITE_ANDROID_FINGERPRINTS` | unset → no `assetlinks.json` | Same variable and format as a standalone hub (`ServerConfig.inviteSigningFingerprints`): the release signing SHA-256 values. The front door mounts `inviteWebRoutes` with it (§6.2) |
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
  public_port                BIGINT NOT NULL UNIQUE,     -- 20000 + 2*org_id, loopback (§7.6)
  admin_port                 BIGINT NOT NULL UNIQUE,     -- 20001 + 2*org_id, loopback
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
  mail_uuid TEXT NOT NULL UNIQUE,                        -- random UUID generated before INSERT (the AAD needs it)
  params_sealed BYTEA NOT NULL,                          -- template parameters incl. the link; SecretBox(KEK).sealBytes, context "flash-master-mail-v1|" || mail_uuid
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
- **Reuse `SecretBox`** (`auth/SecretBox.kt`): `SecretBox.ofKey(kek).sealBytes(plain, context)` / `openBytes(sealed, context)`. It is AES-256-GCM with a 12-byte random nonce and `context` as AAD; the stored format is `nonce(12) ‖ ciphertext+tag` with **no version byte**. Every "AAD" in this plan is that `context` string. Do not write a second AES-GCM helper. Key rotation of the KEK (`kek_version`) means re-sealing every row with the new key in one transaction (a `server master-rotate-kek` command, M8 runbook, not built before M8).
- **Golden-vector test** with a fixed key and nonce. Tampered AAD, nonce or tag → failure.

### 7.5 Creating an organisation (master console → `OrgProvisioner`)

Input: display name (1–64 chars, cleaned with the existing `HubNames.clean`), slug (§2 regex, not reserved, unique), first admin email (RFC-lite: one `@`, ≤ 254 chars, lowercased, unique in `master_console_logins`), description (0–280, cleaned), `max_devices` (1..100 000).

Steps. Each step is idempotent and records `provisioning_step` when it completes; a failure leaves `status = 'provisioning'` and the console offers **Retry** or **Discard**.

| Step | Action |
|---|---|
| `ROW` | Insert `master_orgs` (status `provisioning`, `db_name`, `db_role` and `data_dir` from the new `org_id`) |
| `DIR` | Create `data_dir` (0700) |
| `ROLE_DB` | Generate a 32-byte random DB password. `CREATE ROLE flash_org_<id> LOGIN PASSWORD '<pw>'` (password passed as a literal through the driver's escaping; never logged). `GRANT flash_org_<id> TO <master role> WITH SET TRUE` (required since PostgreSQL 16 for `CREATE DATABASE … OWNER` by a non-superuser; on older majors use plain `GRANT`; the code reads `SHOW server_version_num` and picks). `CREATE DATABASE flash_org_<id> OWNER flash_org_<id>`. `REVOKE CONNECT ON DATABASE flash_org_<id> FROM PUBLIC`. Seal and store the password |
| `ROOT` | Generate a P-256 root key pair **in memory** with the JCA (`KeyPairGenerator.getInstance("EC")`, `secp256r1`), the same curve `KeyTool init-root` uses; **not** `HubKeyStore`, which makes delegate keys. Seal the private key into `master_org_secrets`; store the public SPKI and `root_fingerprint`. The private key **never** touches disk |
| `HUB_KEY` | Create the tenant's **delegate** (hub) key in `data_dir` with the same code the hub uses (`HubKeyStore.loadOrCreateDelegateKey`), **before** the runtime starts. Read back its public SPKI |
| `DELEGATION` | Issue the delegation with the root over the hub public key: scopes `enrol:member,enrol:dept_admin,revoke:member` (the deploy doc's default; add `enrol:admin` only if the tenant console's invite role list needs it, and record it), `maxDevices = max_devices`, valid 90 days, serial 1. **Refactor** KeyTool's `issue-delegation` body into `DelegationIssuer.issue(rootPrivate, serverPublicSpki, scopes, maxDevices, validDays, serial, nowMs): ByteArray` used by both KeyTool and the master. KeyTool's behaviour must not change. The test cannot compare signatures (ECDSA uses a random k and `validFrom = now - 60 000`), so it compares the **canonical to-be-signed bytes** with an injected clock, and verifies the signature with the root public key, for both KeyTool and the master. Write `data_dir/delegation.cert` atomically (temp file, fsync, rename) |
| `RUNTIME` | Build and start the tenant runtime (§7.6). This runs the tenant migrations on its Postgres database. The delegation file already exists, so the **first** delegation is active at this first start (a first delegation is not hot-loaded; only updates are) |
| `ADMIN` | In the tenant, create the first admin with email = input, role `ORG_ADMIN` and no password yet, plus a one-time **setup link** valid 72 h (§10.2). Insert `master_console_logins`. Queue the `admin_welcome` email (§10.6) to that address. The link is **also** shown once to the operator, because SMTP may be misconfigured or the email may land in spam |
| `ACTIVE` | `status = 'active'`, audit `org.create` |

**Changing `max_devices`** (master console) is not a plain field edit: the device limit is inside the signed delegation. Saving issues a new delegation (serial + 1, same validity end, new `maxDevices`), writes it atomically, and the tenant hot-reloads it. The value must be ≤ `KeyTool.MAX_DEVICES` (100 000). Test: lowering below the current device count is refused with "{org} already has {n} devices."

**Discard:** stop the runtime, then `DROP DATABASE`, `DROP ROLE`, delete `data_dir` and the rows. Allowed only while `status = 'provisioning'`.

**Delegation renewal:** a `DelegationRenewer` job runs at master start and daily. For every active org with `delegation_valid_to_ms - now < 30 days`, it issues serial + 1 (90 days) and writes the file atomically. The tenant's existing `watchDelegationFile` reloads it (`HubServices.kt:166-180`). It also updates `master_org_secrets` and logs to `master_audit` (`org.delegation.renew`). Test it with a fake clock: at 31 days left nothing happens; at 29 days left there is a renewal; it never decreases the serial; a write failure leaves the old file intact.

### 7.6 Tenant runtimes and the front door

**Shared state between tenants (M0 Part D):** everything stateful is already created per `HubServices.build`, except the file-level `lookupMissLimiters` map in `directory/DirectoryRoutes.kt:632` (keyed by device id only, cleared at 20 000 entries for the whole JVM). M3 makes it an instance built in `HubServices.build` and passed to `directoryRoutes`; a two-tenant test proves one tenant's misses do not use up or reset another's. Benign and shared: `Dispatchers.IO`, and JVM heap and disk in `/metrics` and `/health/detail` (one full disk raises `disk_pressure` in every tenant). M8's 50-organisation load watches IO queueing; if one tenant starves the others, add a per-tenant `limitedParallelism`.

**`TenantRuntimeManager`:**
- **Start:** at master start it builds a `ServerConfig` for each `active` org:
  - `dataDir = data_dir`, `host = "127.0.0.1"`, **two fixed loopback ports per tenant** allocated by the master: `port = 20000 + 2·org_id`, `adminPort = 20001 + 2·org_id` (stored in `master_orgs.public_port`/`admin_port`, added to §7.3; refuse to start an org whose port is taken and show it in the console). Ephemeral port 0 is **not** used: `ServerConfig` requires `1..65535`, `TlsSupport.connectors` drops the admin connector when the ports are equal, and `AdminListenerPolicy` would then serve `/admin` on the public listener (§3a). Test: `/admin/...` sent to a tenant's **public** port answers 404;
  - `tlsMode = none`, `allowInsecure = true` (loopback only; the front door terminates TLS). **But** `allowInsecure` today also sets `requireHttpsInvites = false` (`HubServices.kt:363`, M0). Add a separate `ServerConfig.requireHttpsInvites` (default `!allowInsecure`, so standalone is unchanged) and set it to `true` for tenants, whose `externalUrl` is HTTPS. Test: a tenant cannot create an `http://` invite;
  - `printSetupTokenToConsole = false` (`FlashServerEngine.kt:93`): a tenant's setup link goes through the master, never to stdout;
  - `externalUrl = "<FLASH_MASTER_PUBLIC_URL>/o/<slug>"`;
  - `publicBasePath = "/o/<slug>"`, `consoleBasePath = "/o/<slug>/console"`;
  - `hubName = display_name`;
  - `rootFingerprint = root_fingerprint`, `requireRootPin = true`;
  - `trustedProxies = ["127.0.0.1/32","::1/128"]` (M0: without it, every device of an organisation shares one 100-socket cap and one per-IP limit, because all traffic arrives from loopback);
  - TURN/STUN from the master config;
  - `consoleProfile = SIMPLE` and `masterHooks = <hooks>` (§8.3, §10).

  Then it calls `HubServices.build(config, database = ServerDatabase(tenant url, role, password, FLASH_TENANT_POOL_SIZE), masterHooks = hooksFor(orgId), turnProvider = …)` and `start(wait = false)`, at most 4 starting in parallel. `HubServices.build` gains the two optional parameters `masterHooks: MasterHooks = MasterHooks.None` (§7.8) and `turnProvider: TurnCredentialProvider? = null` (Stream C §4.1); standalone callers pass neither. Add `masterOrgId: Long?` to `ServerConfig` (null standalone).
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
- **Client:** the JDK `java.net.http.HttpClient` (HTTP/1.1, `Redirect.NEVER`), and `java.net.http.WebSocket` for the upstream WebSocket. The server's main classpath has no other HTTP client (§3a); **no new dependency**.
- **Method, body and headers:** copy the method, path remainder, query string and body. Stream the body with no buffering; the max request size is the tenant's largest accepted body (file chunk: read `HubContract` / `FileStore` limits).
- **Hop-by-hop headers:** remove `Connection`, `Keep-Alive`, `Proxy-Authenticate`, `Proxy-Authorization`, `TE`, `Trailer`, `Transfer-Encoding` and `Upgrade` in both directions.
- **Forwarded headers:**
  - `X-Forwarded-For`: the client address as resolved by the master's own trusted-proxy logic (reuse the hub's resolver from REV-01; grep `trustedProxies`), **replacing** any incoming value. Never append untrusted chains.
  - `X-Forwarded-Proto`: the **actual** inbound scheme as the front door sees it after its own trusted-proxy resolution (`https` behind the tunnel/Caddy, which send it; `https` when the front door terminates TLS). Never hard-coded.
  - `X-Forwarded-Host: <master host>`.
  - `X-Forwarded-Prefix: /o/<slug>` (informational; tenants must not trust it, §6.1).
- **Timeouts:** connect 5 s; request 60 s; file routes 10 min (match the tenant's own timeouts).
- **Management paths are not proxied.** `/o/{slug}/health/detail`, `/o/{slug}/metrics` and any route the tenant protects with `ManagementGuard` answer 404 at the front door (test each). The master's own `/health` checks tenants **in process** (`TenantRuntime.services.database.probe()` and the runtime state), never through HTTP; this also avoids `DefaultManagementGuard` refusing the front door's forwarded headers.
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

### 7.8 The `MasterHooks` contract (tenant ↔ master, in process)

Tenant runtimes run inside the master JVM, so the two sides talk through Kotlin interfaces, never HTTP. The interface lives in `:server:foundation` (M2b), the implementation in `:server:master`, and `MasterHooks.None` (every method refuses or returns empty) is what standalone hubs get. All calls are `suspend`, never hold a database transaction of the **other** side open, and are audited on the side that changes state.

```kotlin
interface MasterHooks {                     // tenant → master (implemented by :server:master)
    val orgId: Long?                        // null in standalone
    suspend fun listingState(): ListingState                 // (allowedByMaster, listedByOrg, active) for §8.3/§9.2 gating
    suspend fun setListedByOrg(listed: Boolean)
    suspend fun setDescription(text: String)                 // cleaned, 0..280
    suspend fun setLogo(png: ByteArray, sha256: String)      // §10.7
    suspend fun removeLogo()
    suspend fun logo(): LogoBlob?                            // for GET /api/v1/hub/logo
    suspend fun queueMail(to: String, template: String, params: Map<String, String>): Boolean   // false = mail disabled
    suspend fun reserveConsoleEmail(email: String): ReserveResult   // OK | TAKEN; inserts into master_console_logins
    suspend fun releaseConsoleEmail(email: String)
    companion object { val None: MasterHooks }
}
interface TenantAdminPort {                 // master → tenant (implemented by :server:admin, registered per runtime)
    suspend fun listAdmins(): List<AdminSummary>              // email, role, department, totpEnabled, lastLoginMs, locked
    suspend fun createFirstAdmin(email: String): SetupLink
    suspend fun createLink(email: String, purpose: LinkPurpose): SetupLink   // SETUP | RESET
    suspend fun changeEmail(oldEmail: String, newEmail: String)             // also ends that admin's sessions
    suspend fun removeTotp(email: String)
    suspend fun unlock(email: String)
}
```

**Source of truth for admin emails is the tenant database.** `master_console_logins` is an **index** used only by the `/console` page and for global uniqueness:
- Before a tenant adds an admin or changes an email, it calls `reserveConsoleEmail(new)`; `TAKEN` → the tenant refuses with `admins_email_taken`. After its own transaction commits, it calls `releaseConsoleEmail(old)` where an address went away. If the tenant transaction fails after a reservation, it releases the reservation in a `finally`.
- A master-initiated email change reserves first (master transaction, commit), then calls `TenantAdminPort.changeEmail`; on failure it releases the reservation and shows the error. There is **no** transaction spanning two databases.
- **Reconcile job** (master start, then hourly): for each active org, `listAdmins()` and rewrite that org's rows in `master_console_logins` to match. This repairs anything a crash left behind. Test: kill the process between the two steps of each flow, restart, run reconcile, assert the index matches the tenant.

**Module ownership after M2b:** org join requests → `:server:identity` (they mint invites); setup/reset/email-change links, admin management and logo upload routes → `:server:admin`; logo storage, listing, mail outbox → `:server:master`/`:server:mail`.

**Exit (M3):**
- master-init, admin-add and serve-master work;
- two organisations are created and active on a Postgres test server, each enrolling a test device through the proxy (an end-to-end test using the existing client classes in a JVM test, as `server` tests do today);
- one org is suspended while the other keeps working;
- the delegation renewal test is green;
- `MTEN-04..09` are written.

### 7.9 Monitoring, department heads at accept, department panel (added after M8, 2026-12-10, ADR-402)

- **Accept as head.** `POST /admin/api/v1/org-join-requests/{id}/accept` body `{ "departmentId": "<id>"|null, "role": "member"|"dept_admin" }`.
  `role` defaults to `member`; anything else is `400 ERR_BAD_REQUEST`; `dept_admin` without a department is `400` "Choose a department
  for a department head."; without the delegation scope `enrol:dept_admin` the accept is refused and the request stays waiting. The
  audit line is `orgjoin.accept request=<id8> department=<id> role=<role>`.
- **Department panel (SIMPLE and FULL).** People of the department, heads first; for organisation administrators: find and add a person
  (`PUT /devices/{id}` `{department, moveToDepartment: true}`), Make head / Remove as head (`PUT /departments/{id}` `adminDeviceIds`), Remove (department cleared and
  dropped from the admin list), and, in SIMPLE, "Invite to this department" (`#/invite?department=<id>`).
- **SIMPLE phone bar.** Home, Requests, People, Departments, More. Home: waiting to join, people, online now, departments, active invites,
  "Joined recently" (five newest active devices).
- **Monitoring.** `GET /master/api/v1/monitor` → `MasterMonitorDto { generatedAtMs, host, database, mail, orgs[] }` (`MasterConsoleDtos.kt`).
  Per organisation: `status`, `runtime`, `runtimeError`, `answers`, `probeMs`, `maxDevices`, the `TenantStats` counts (null when the hub is
  not running or does not answer within 3 s), `delegationValidToMs`, `databaseBytes`, `listed`. The page's thresholds are in
  `master-ui/js/model.js` `attentionItems` and tested in `master-ui-tests/model.test.mjs`.
- **Device checks.** TENUX-01..04, MMON-01..03 in `docs/testing/TEST-BACKLOG.md`.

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

- **Canonical bytes:** domain tag `"flash-org-listing-v1"`, then the fields **in the order above** (without `signature`). `AuthCanonicalWriter` has no nullable type, so the nullable `logoSha256` is written as `bool(present)` followed by `text(value)` only when present. Golden vectors cover both the null and the non-null case. Encode them with the **same length-prefixed canonical encoder that `OrgMemberStatement` uses** (`"flash-org-member-v1"`, `core/hub-protocol`, B1.1). Find it and reuse it. Do not invent a new encoding.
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
  spki_sha256         TEXT   NOT NULL,               -- FlashCrypto.sha256FingerprintHex(DER SPKI bytes): 64 upper hex, the same function as serverId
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

- **Master mode only:** in standalone the three routes do not exist (404 like an unknown route).
- **Listing gates creation only:** `POST` answers 404 when the org is not listed (both switches, `MasterHooks.listingState()`). `GET` and `DELETE` keep working for an existing request id even after the org is unlisted, so an applicant who was already accepted can still collect the result.
- **They are public routes:** add `PATH_ORG_JOIN_REQUESTS` and a prefix rule for `PATH_ORG_JOIN_REQUESTS/{id}` to `HubApiGate`'s public set (today an exact-match set, §3a); test that an un-enrolled caller reaches them and that every other `/api/v1/*` path still needs a device bearer.
- **The poll token is not a bearer.** It travels in the header `X-Flash-Poll-Token: <token>`, never in `Authorization` (which the gate parses as a device token). Requests carrying an `Authorization` header on these routes are refused with 400.

| Route | Request | Responses |
|---|---|---|
| `POST /api/v1/org-join-requests` | `OrgJoinRequestCreateDto(deviceId, subjectPublicKey, displayName, note, createdAtMs, proof)` | `201 OrgJoinRequestCreatedDto(requestId, pollToken, status="pending", expiresAtMs)`; `400 ERR_BAD_REQUEST` (validation, bad proof, \|now − createdAtMs\| > 5 min); `409 ERR_CONFLICT` "This device is already a member." (an active `hub_devices` row for `deviceId`); `429 ERR_RATE_LIMITED` |
| `GET /api/v1/org-join-requests/{id}` | header `X-Flash-Poll-Token` | `200 OrgJoinRequestStatusDto(status, expiresAtMs, enrolToken?, rejectReason?)`. `enrolToken` is present only while `status = accepted`. `404` for an unknown id **or** a wrong token (same body and the same timing path) |
| `DELETE /api/v1/org-join-requests/{id}` | header `X-Flash-Poll-Token` | `204` (pending → cancelled); `409` when not pending |

- **Proof:** `HubClientAuth.signOrgJoinProof(crypto, deviceId, spki, serverId, displayName, note, createdAtMs)` over `HubAuth.orgJoinProofBytes(...)`, with domain tag `"flash-org-join-v1"` and the same canonical encoder as §8.1. Mirror how `enrollProofBytes` and `signEnrollProof` are written, and put them beside them. Golden vector test.
- **Idempotency:** a second create from the same `deviceId` with the same `spki` while one is pending returns the **same** `requestId` with a **new** `pollToken` (the old one stops working). A different `spki` while pending → `409 ERR_CONFLICT` "A request from this device is already waiting.".
- **Limits** (new named token buckets in `HubRateLimits`: `orgJoinCreateIp`, `orgJoinCreateDevice`, `orgJoinPoll`; defaults below, test hooks as today):
  - create: 5 per hour per `client_ip_hash`, 3 per day per `deviceId`;
  - status polls: 120 per hour per request;
  - pending cap per org: 500, after which `429` "This organisation has too many waiting requests. Try again later.".
- **Expiry:** housekeeping (`HubServices.housekeeping`) marks pending → expired at `expires_at_ms`, and accepted-but-not-enrolled → expired, revoking the minted invite.

### 9.3 Admin API (tenant admin port; console `/o/<slug>/console/api/v1/...`)

| Route | Notes |
|---|---|
| `GET /admin/api/v1/org-join-requests?status=pending&cursor=&limit=` | `ORG_ADMIN` only (department heads: 403). Fields: id, display name, note, device id (first 8 chars in the list, full in detail), created, expires |
| `POST /admin/api/v1/org-join-requests/{id}/accept` | Body `{departmentId: String?}`. Role is always `member`. In one transaction: create an invite via a new overload `IdentityStore.createInvite(conn, …)` that runs on the caller's connection (the existing one opens its own connection and cannot join; keep it as a wrapper over the new overload) with `InviteScope(department, role = member, expiry = now + 7 days, maxUses = 1, boundSpkiSha256 = spki_sha256, note = "Join request <id8>", createdBy = admin)`; seal its token into `invite_token_sealed`; set the status to accepted. Audit `orgjoin.accept`. `409` if not pending |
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

### 10.1a Admin identity in SIMPLE (DDL and rules)

`admin_users.username` stays the primary key and the TOTP seal context (`"admin_users.totp_secret:$username"`), so it must never change. In SIMPLE:
- **username** = an immutable generated id `adm_` + 16 lower-case base32 characters (matches the existing username regex), created with the admin and shown nowhere.
- **email** = the login id, a new column (migration `admin` v next):
  ```sql
  ALTER TABLE admin_users ADD COLUMN IF NOT EXISTS email TEXT;            -- lower-case, ≤ 254
  CREATE UNIQUE INDEX IF NOT EXISTS admin_users_email ON admin_users(email) WHERE email IS NOT NULL;
  ALTER TABLE admin_users ALTER COLUMN totp_secret DROP NOT NULL;
  ALTER TABLE admin_users ADD COLUMN IF NOT EXISTS totp_enabled BIGINT NOT NULL DEFAULT 1;  -- FULL rows keep 1
  ```
  Email validation: one `@`, a non-empty local part, a domain with a dot, ≤ 254 characters, lower-cased, no whitespace or control characters. It is **not** the username regex.
- **Display name** (admins, organisation names): cleaned with the existing `HubNames.clean` first, then 1–64 characters after cleaning; otherwise `name_invalid`. The same rule on the master console and the tenant console.
- **No password yet** (an admin created by a setup link): `password_hash = '!'`, a value no hash ever equals; login with it always fails.
- **TOTP off:** `totp_secret = NULL`, `totp_enabled = 0`. `AdminUser.totpSecret` becomes nullable; FULL code asserts it is non-null and refuses to start if a FULL row has none.

**SIMPLE admin routes** (admin port; each gets an `AdminRoutePolicies` entry, or `ConsoleScopeTest.everyAdminRouteHasADeclaredPolicy` fails):

| Route | Who | Notes |
|---|---|---|
| `POST /admin/api/v1/password/forgot`, `/password/reset`, `/email/confirm` | public | §10.6.3 |
| `POST /admin/api/v1/setup/complete-link` | public (token) | sets the first password from a setup link |
| `GET /admin/api/v1/admins` | ORG_ADMIN | list |
| `POST /admin/api/v1/admins` | ORG_ADMIN | add: `{email, role, departmentId?}` → `admin_invite` |
| `DELETE /admin/api/v1/admins/{username}` | ORG_ADMIN | refuses the last ORG_ADMIN (`admins_last_owner`) and self-removal |
| `POST /admin/api/v1/account/password` | self | `{current, new}` |
| `POST /admin/api/v1/account/email` | self | `{newEmail}` → `email_change_confirm` |
| `POST /admin/api/v1/account/totp/enable`, `/totp/confirm`, `/totp/disable` | self | disable asks for a current code |
| `PUT /admin/api/v1/org/logo`, `DELETE /admin/api/v1/org/logo` | ORG_ADMIN | §10.7 |
| `PUT /admin/api/v1/org/listing`, `PUT /admin/api/v1/org/description` | ORG_ADMIN | §8.3, through `MasterHooks` |

**Per-route behaviour of today's step-up-guarded routes** (`StepUpActions`):

| Action | Route(s) today | FULL | SIMPLE |
|---|---|---|---|
| `device.revoke`, `device.unrevoke`, `device.move`, `device.replace` | `/devices/{id}/revoke`, `/unrevoke`, `PUT /devices/{id}`, `/devices/{id}/replace` | step-up | allowed with session + CSRF, audited |
| `admin.create` (invite with a non-member role) | `POST /invites` | step-up (+ approver) | allowed, audited |
| `admin.disable` | admin disable route | step-up | replaced by `DELETE /admins/{username}` |
| `settings.change` | `PUT /settings/{key}` | step-up | allowed, audited |
| `delegation.install`, `delegation.reload` | `/delegation/install`, `/delegation/reload` | step-up | **404** (the master manages delegations) |
| `revocation.install`, revoke by serial | `/revocations/install`, `/revocations/serial` | step-up | **404** (revoke by device instead) |
| `recovery.regenerate` | recovery routes | step-up | **404** |
| `admin.signer.replace`, `approver.change` | signer/approver routes, `/api/v1/approvals` | step-up / phone | **404** |
| step-up itself | `/admin/api/v1/stepup/*` | used | **404** |

Tests: for every row, one FULL test (unchanged behaviour) and one SIMPLE test (the SIMPLE column), plus a mutation check each way.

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
- **Email-change confirmation page:** "Confirm <new email>" → the login email changes, **every session of that admin is ended** (they sign in again with the new email), and `email_changed_old` goes to the old address.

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
| `console_login_code_needed` | Enter the code from your authenticator app. |
| `console_login_code_wrong` | That code is not right. Enter the newest code from your authenticator app. |
| `setup_title` | Set your password |
| `setup_password_rule` | At least 12 characters. |
| `setup_totp_offer` | Turn on authenticator codes (recommended) |
| `account_password_wrong` | The current password is not right. |
| `account_totp_already_on` | Authenticator codes are already on. |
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
| `settings_listing_description` | Description |
| `settings_listing_description_hint` | One line people see under {org} in the list. Up to {max} characters. |
| `settings_listing_description_count` | {n} of {max} |
| `settings_listing_description_too_long` | The description is longer than {max} characters. |
| `settings_listing_state_listed` | Listed |
| `settings_listing_state_hidden` | Not listed |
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
| `email_invalid` | Enter an email address like name@example.com. |
| `email_link_bad` | This link was already used or has expired. Change your email again in Settings. |
| `admins_remove_self` | You can't remove yourself. Ask another organisation admin to do it. |
| `admins_department_needed` | Choose a department for a department head. |

#### Added in M6-5

The hub console's own keys (`admin-ui/js/strings/en.js`) for sentences §10.5 does not name. A key carrying a §10.5 id in its `en.js`
comment is that row's text; every other SIMPLE key is listed here word for word. `admin-ui-tests/simple.test.mjs` checks both. A
plural is written `one / other`.

| Key | Text |
|---|---|
| `nav.home` | Home |
| `nav.joins` | Join requests |
| `nav.people` | People |
| `nav.invite` | Invite |
| `nav.groups` | Departments & groups |
| `nav.groupRequests` | Group join requests |
| `nav.short.home` | Home |
| `nav.short.joins` | Requests |
| `nav.short.people` | People |
| `nav.short.invite` | Invite |
| `nav.short.groups` | Departments |
| `nav.short.groupRequests` | Group requests |
| `nav.group.organisation` | Organisation |
| `simple.login.submit` | Sign in |
| `simple.login.emailRequired` | Enter your work email. |
| `simple.login.passwordRequired` | Enter your password. |
| `simple.backToLogin` | Back to sign in |
| `simple.password.new` | New password |
| `simple.password.repeat` | New password again |
| `simple.password.tooLong` | At most 128 characters. |
| `simple.password.mismatch` | The two passwords are not the same. |
| `simple.confirm.title` | Confirm your new email |
| `simple.confirm.body` | Confirm only if you asked to change your sign-in email. Afterwards you sign in with the new address. |
| `simple.confirm.submit` | Confirm |
| `simple.setup.step` | Step {n} of {total} |
| `simple.setup.skip` | Skip |
| `simple.setup.done` | You're set up |
| `simple.setup.doneText` | You can change the logo, your password and authenticator codes later in Settings. |
| `simple.setup.open` | Open the console |
| `logo.state.set` | A logo is set. |
| `logo.state.none` | No logo yet. |
| `logo.saved` | The logo was saved. |
| `logo.removed` | The logo was removed. |
| `logo.preview` | The organisation logo |
| `simple.totp.turnOn` | Turn on authenticator codes |
| `simple.totp.turnOff` | Turn off |
| `simple.totp.state.on` | Authenticator codes are on. |
| `simple.totp.state.off` | Authenticator codes are off. |
| `simple.totp.scan` | Scan this code with your authenticator app, then enter the code it shows. |
| `simple.totp.qr` | QR code for your authenticator app |
| `simple.totp.secret` | Or type this key into the app |
| `simple.totp.copy` | Copy key |
| `simple.totp.confirm` | Turn on |
| `simple.totp.offHint` | Enter a code from your authenticator app to turn codes off. |
| `simple.account.title` | Your account |
| `simple.account.passwordTitle` | Password |
| `simple.account.emailTitle` | Sign-in email |
| `simple.account.totpTitle` | Authenticator codes |
| `simple.account.currentPassword` | Current password |
| `simple.account.currentPassword.required` | Enter your current password. |
| `simple.account.changePassword` | Change password |
| `simple.account.email` | You sign in with |
| `simple.account.newEmail` | New email |
| `simple.account.changeEmail` | Change email |
| `simple.admins.role` | Role |
| `simple.admins.roleNeeded` | Choose a role. |
| `simple.admins.department` | Department |
| `simple.admins.chooseDepartment` | Choose a department |
| `simple.admins.col.email` | Email |
| `simple.admins.col.role` | Role |
| `simple.admins.col.department` | Department |
| `simple.admins.col.totp` | Authenticator |
| `simple.admins.col.lastLogin` | Last sign-in |
| `simple.admins.col.actions` | Actions |
| `simple.admins.totp.on` | On |
| `simple.admins.totp.off` | Off |
| `simple.admins.never` | Never |
| `simple.admins.you` | You |
| `simple.admins.remove` | Remove |
| `simple.admins.removed` | {email} was removed. |
| `simple.admins.linkNote` | Email isn't set up on this server, so no email was sent. Give this link to {email} yourself. It works for 72 hours. |
| `simple.admins.link` | Setup link |
| `simple.admins.copyLink` | Copy link |
| `simple.home.review` | Review requests |
| `simple.home.groupRequests` | {n} request to join a group is waiting. / {n} requests to join groups are waiting. |
| `simple.invite.sub` | Makes a link for one person to join as a member. It works once, for 7 days. |
| `simple.invite.uses.hint` | From 1 to 1000. |
| `simple.invite.expiry.hint` | From 1 hour to 30 days. |
| `simple.invite.result` | Invite link |
| `simple.joins.role` | They join as a member. |
| `simple.joins.accepted` | {name} can now join. |
| `simple.joins.rejected` | {name} was rejected. |
| `simple.joins.more` | Show more |
| `simple.home.online` | Online now |
| `simple.home.departments` | Departments |
| `simple.home.recent` | Joined recently |
| `simple.home.recent.none` | No one has joined yet. Invite someone to get started. |
| `simple.home.joined` | joined {time} |
| `simple.joins.device` | Device {id} |
| `simple.joins.headNeedsDepartment` | Choose a department for a department head. |
| `simple.joins.rejectAll` | Reject all waiting |
| `simple.joins.rejectAllTitle` | Reject all waiting requests? |
| `simple.joins.rejectedAll` | Rejected {n} request. / Rejected {n} requests. |
| `simple.role.label` | Joins as |
| `simple.role.member` | Member |
| `simple.role.head` | Department head |
| `simple.role.hint` | A department head manages the people of their department in the app. Choose a department first. |
| `simple.people.title` | People |
| `simple.people.lede` | {active} people, {online} online now. |
| `simple.org.title` | Departments & groups |

### 10.5a Master console strings (exact)

| Id | Text |
|---|---|
| `m_login_title` | Flash master console |
| `m_login_code` | Authenticator code (required) |
| `m_orgs_title` | Organisations |
| `m_orgs_new` | New organisation |
| `m_org_created` | {org} is ready. Send this link to its admin. It works once, for 72 hours: |
| `m_org_retry` | Setting up {org} stopped at "{step}". Retry or discard it. |
| `m_org_suspend_confirm` | Suspend {org}? Its people can't message through the hub until you resume it. |
| `m_org_listing` | Allow {org} in the organisation list |
| `m_org_degraded` | {org} isn't running: {error} |
| `m_admins_reset` | Send password reset email |
| `m_admins_change_email` | Change email |
| `m_admins_remove_totp` | Remove authenticator |
| `m_mail_off` | Email isn't set up. Links are shown here instead. |
| `m_mail_test_sent` | Test email sent to {email}. |
| `m_max_devices_low` | {org} already has {n} devices. |
| `admins_email_taken` | That email already has a console account in Flash. |
| `m_org_has_admin` | {org} already has an administrator. |

**Added in M3** (the M3 console and front door need them; `m_org_created_token` replaces `m_org_created` until M6 brings the
72-hour email link, §15 M3 explain-back decision 2):

| Id | Text |
|---|---|
| `m_login_username` | Username |
| `m_login_password` | Password |
| `m_login_submit` | Sign in |
| `m_login_failed` | Wrong username, password or code. |
| `m_login_locked` | Too many tries. Try again in {minutes} minutes. |
| `m_session_ended` | Your session ended. Sign in again. |
| `m_sign_out` | Sign out |
| `m_orgs_empty` | No organisations yet. Create the first one. |
| `m_org_name` | Name |
| `m_org_slug` | Address |
| `m_org_slug_help` | People reach it at {url}/o/{slug}. It can't be changed later. |
| `m_org_max_devices` | Device limit |
| `m_org_create` | Create organisation |
| `m_slug_format` | Use 3 to 32 lowercase letters, digits or hyphens, starting and ending with a letter or digit. |
| `m_slug_reserved` | That address is reserved. Choose another. |
| `m_slug_taken` | Another organisation already uses that address. |
| `m_name_required` | Enter the organisation's name. |
| `m_name_too_long` | Use 64 characters or fewer. |
| `m_max_devices_range` | Enter a number from 1 to 100000. |
| `m_org_created_token` | {org} is ready. Its first admin opens this address and enters the setup code. The code works once: |
| `m_org_setup_address` | Setup address |
| `m_org_setup_code` | Setup code |
| `m_copy` | Copy |
| `m_copied` | Copied |
| `m_org_retry_button` | Retry |
| `m_org_discard_button` | Discard |
| `m_org_discard_confirm` | Discard {org}? Its database, keys and files are deleted. |
| `m_status_provisioning` | Setting up |
| `m_status_active` | Active |
| `m_status_suspended` | Suspended |
| `m_status_degraded` | Not running |
| `m_org_suspend_button` | Suspend |
| `m_org_suspend_reason` | Reason (shown to the operators only) |
| `m_org_resume_button` | Resume |
| `m_org_restart_button` | Restart |
| `m_org_restarted` | {org} restarted. |
| `m_org_delegation` | Delegation valid until {date} (serial {serial}) |
| `m_org_max_devices_saved` | {org} can now enrol up to {n} devices. |
| `m_org_admins` | Administrators |
| `m_admins_none` | No administrator yet. Add the first one by email. |
| `m_admins_locked` | Locked |
| `m_admins_unlock` | Unlock |
| `m_admins_unlocked` | {admin} can sign in again. |
| `m_audit_title` | Audit log |
| `m_audit_chain_ok` | The log is intact. |
| `m_audit_chain_broken` | The log was changed after it was written (entry {n}). |
| `m_error_retry` | That didn't work: {error}. Try again. |
| `m_loading` | Loading… |
| `m_col_status` | Status |
| `m_col_devices` | Devices |
| `m_col_listed` | Listed |
| `m_col_created` | Created |
| `m_org_devices` | {n} of {max} |
| `m_yes` | Yes |
| `m_no` | No |
| `m_save` | Save |
| `m_cancel` | Cancel |
| `m_org_suspended_reason` | Suspended: {reason} |
| `m_org_listed_by_org_on` | The organisation's own listing switch is on. |
| `m_org_listed_by_org_off` | The organisation's own listing switch is off. |
| `m_org_not_found` | That organisation doesn't exist. |
| `m_admins_username` | Username |
| `m_admins_role` | Role |
| `m_admins_state` | State |
| `m_admins_can_sign_in` | Can sign in |
| `m_admins_disabled` | Disabled |
| `m_audit_time` | Time |
| `m_audit_actor` | Who |
| `m_audit_action` | Action |
| `m_audit_target` | What |
| `m_audit_newer` | Newer |
| `m_audit_older` | Older |
| `org_unavailable` | This organisation is temporarily unavailable. |
| `org_suspended` | This organisation is suspended. |

**Added in M6** (M6-3b: the create form names the first admin, whose setup link replaces M3's setup code; `m_org_created`
is used again, and `m_org_created_token`, `m_org_setup_address` and `m_org_setup_code` are no longer shown):

| Id | Text |
|---|---|
| `m_org_admin_email` | First admin's email |
| `m_org_admin_link` | Setup link |
| `m_admins_add_first` | Add the first admin |
| `m_admins_first_link` | Send this link to {email}. It works once, for 72 hours: |
| `m_admins_email` | Email |
| `email_invalid` | Enter an email address like name@example.com. |

**Added in M6-5** (the administrator actions and the Mail page of §7.7; `m_admins_reset`, `m_admins_change_email`,
`m_admins_remove_totp` and `m_mail_test_sent` above are used as they stand):

| Id | Text |
|---|---|
| `m_admins_totp` | Authenticator |
| `m_admins_last_login` | Last sign-in |
| `m_admins_never` | Never |
| `m_on` | On |
| `m_off` | Off |
| `m_close` | Close |
| `m_admins_reset_link` | Password reset link for {email}. It works once, for 60 minutes: |
| `m_admins_new_email` | New email |
| `m_admins_change_email_text` | {admin} signs in with the new email from now on. Both addresses get a notice, and {admin}'s open sessions end. |
| `m_admins_email_changed` | {admin} now signs in with {email}. |
| `m_admins_remove_totp_confirm` | Remove {admin}'s authenticator? They sign in with their password only until they turn codes on again. |
| `m_admins_totp_removed` | {admin} now signs in with a password only. |
| `m_mail_title` | Mail |
| `m_mail_configured` | Email is sent through {host}, port {port}. |
| `m_mail_test_to` | Send a test email to |
| `m_mail_test_button` | Send test email |
| `m_mail_outbox` | Outbox |
| `m_mail_empty` | No email in the last 30 days. |
| `m_mail_col_created` | Created |
| `m_mail_col_to` | To |
| `m_mail_col_template` | Email |
| `m_mail_col_attempts` | Attempts |
| `m_mail_col_error` | Last error |
| `m_mail_status_queued` | Waiting |
| `m_mail_status_retrying` | Will retry |
| `m_mail_status_sent` | Sent |
| `m_mail_status_failed` | Failed |
| `m_mail_retry` | Retry now |
| `m_mail_retried` | It will be sent again in a moment. |

**Added in M8 (Monitoring page, §7.9, 2026-12-10):**

| Key | English |
|---|---|
| `m_mon_title` | Monitoring |
| `m_mon_refresh` | Refresh |
| `m_mon_updated` | Updated {time}. It refreshes every 15 seconds. |
| `m_mon_attention` | Needs attention |
| `m_mon_all_good` | Everything is running. |
| `m_mon_master` | Master |
| `m_mon_uptime` | Running for {time} |
| `m_mon_version` | Version {version} |
| `m_mon_memory` | Memory |
| `m_mon_memory_value` | {used} of {max} |
| `m_mon_cpu` | CPU |
| `m_mon_load` | Load {load} on {cpus} CPUs |
| `m_mon_threads` | Threads |
| `m_mon_disk` | Disk |
| `m_mon_disk_value` | {free} free of {total} |
| `m_mon_database` | Database |
| `m_mon_db_connections_label` | Connections |
| `m_mon_db_connections` | {n} of {max} |
| `m_mon_db_size` | Master database |
| `m_mon_mail` | Email |
| `m_mon_mail_value` | {queued} waiting, {failed} failed, {sent} sent recently. |
| `m_mon_mail_off` | Email isn't set up. Links are shown in the console instead. |
| `m_mon_orgs` | Organisations |
| `m_mon_org_devices_label` | Devices |
| `m_mon_org_devices` | {active} of {max} |
| `m_mon_org_online` | {n} online now |
| `m_mon_org_waiting_label` | Waiting to join |
| `m_mon_org_invites_label` | Open invites |
| `m_mon_org_departments_label` | Departments |
| `m_mon_org_groups_label` | Groups |
| `m_mon_org_queue_label` | Queued messages |
| `m_mon_org_admins_label` | Admins |
| `m_mon_org_no_counts` | Its hub didn't send its numbers in time. |
| `m_mon_org_answer` | Answers in {ms} ms |
| `m_mon_org_no_answer` | Not answering |
| `m_mon_org_delegation` | Delegation ends in {days} days |
| `m_mon_org_db` | Database {size} |
| `m_mon_org_listed` | Listed |
| `m_att_provisioning` | {org} is still being set up. |
| `m_att_not_running` | {org} is not running. |
| `m_att_not_answering` | {org}'s hub is running but not answering. |
| `m_att_delegation` | {org}'s delegation ends in {days} days and did not renew. |
| `m_att_devices` | {org} uses {n} of its {max} devices. |
| `m_att_waiting` | {org} has {n} waiting to join. |
| `m_att_heap` | The master is using {percent}% of its memory. |
| `m_att_disk` | Only {percent}% of the disk is free. |
| `m_att_db` | The database is using {n} of {max} connections. |
| `m_att_mail_failed` | Emails that failed recently: {n}. See Email. |

**Added in C1/C2** (Cloudflare pool and usage, INTERNET-CALLS-CLOUDFLARE-PLAN §4.5 and §5.2, 2026-12-11; the master's refusals first, then the console's own words; the console repeats some refusals to place them on their field):

| Key | English |
|---|---|
| `m_cf_label_invalid` | Use 1 to 64 characters for the account's name. |
| `m_cf_label_taken` | Another account already has that name. |
| `m_cf_account_id_invalid` | A Cloudflare account ID is 32 characters, 0-9 and a-f. |
| `m_cf_account_taken` | That Cloudflare account is already in the pool. |
| `m_cf_token_invalid` | Paste the API token exactly as Cloudflare showed it. |
| `m_cf_included_invalid` | Enter a number of GB from 0 to 1000000. |
| `m_cf_warn_invalid` | Enter a percentage from 1 to 100. |
| `m_cf_token_no_turn` | This token can't create TURN keys (Cloudflare answered {code}). |
| `m_cf_token_no_analytics` | This token can't read analytics (Cloudflare answered {code}). |
| `m_cf_account_refused` | Cloudflare didn't accept this account ({code}). |
| `m_cf_move_first` | Move {n} organisations to another account first. |
| `m_cf_backup_same` | Choose a different account for the backup. |
| `m_cf_backup_needs_primary` | Choose a primary account before a backup. |
| `m_cf_account_inactive` | That account is disabled. Choose an active one. |
| `m_cf_key_failed` | Cloudflare didn't create the TURN key ({code}). Nothing was changed. |
| `m_cf_title` | Cloudflare |
| `m_cf_month` | Usage for {month} (UTC). Cloudflare's numbers are sampled; its invoice is the truth. |
| `m_cf_none` | No Cloudflare accounts yet. Internet calls use the master's own TURN settings. |
| `m_cf_add` | Add account |
| `m_cf_label` | Name |
| `m_cf_account_id` | Account ID |
| `m_cf_api_token` | API token |
| `m_cf_token_hint` | Needs Calls Write and Account Analytics Read. It is checked now and stored sealed. |
| `m_cf_included` | Included GB a month |
| `m_cf_warn_at` | Warn at (%) |
| `m_cf_active_switch` | Use this account |
| `m_cf_new_token` | New API token (leave empty to keep the current one) |
| `m_cf_added` | {label} was added. |
| `m_cf_saved` | {label} was saved. |
| `m_cf_edit` | Edit |
| `m_cf_disabled` | Disabled |
| `m_cf_used` | {used} GB of {included} GB sent ({percent}%) |
| `m_cf_used_plain` | {used} GB sent |
| `m_cf_estimate` | Estimated overage: {usd} USD (estimate: Cloudflare's invoice is the truth) |
| `m_cf_other` | Other keys in this account: {used} GB |
| `m_cf_check_failed` | The last usage check failed ({error}). The numbers are from the check before. |
| `m_cf_checked` | Checked {time} |
| `m_cf_role_primary` | Primary |
| `m_cf_role_backup` | Backup |
| `m_cf_no_orgs` | No organisation uses this account. |
| `m_cf_warning` | {label} has used {percent}% of its allowance this month. |
| `m_cf_tile` | Cloudflare this month: {used} GB sent. |
| `m_cf_org_title` | Internet calls |
| `m_cf_org_primary` | Primary Cloudflare account |
| `m_cf_org_backup` | Backup Cloudflare account |
| `m_cf_org_none` | None: the master's TURN settings |
| `m_cf_org_saved` | {org}'s Cloudflare accounts were saved. |
| `m_cf_org_month` | {month}: {used} GB sent |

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
- **Templates:** they live in `server/mail/src/main/resources/mail/<id>.txt` and `.html` (the `:server:mail` module, M6-2). A
  `.txt` file is a `Subject:` line, a blank line and the body. The exact text is below; `{…}` are parameters.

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
| `cf_usage_warning` | Cloudflare account {label} is at {percent}% of its allowance | Cloudflare account {label} has used {percent}% of its {included} GB this month ({used} GB). |

#### 10.6.3 Forgot password

- **Route:** `POST /admin/api/v1/password/forgot` (tenant admin port; it needs no session) with body `{email}`.
- **Response:** always `202` with the same body, and constant work on both paths. When the account exists, create a `reset` link and queue `password_reset`; when it does not, do the same hashing work on a dummy token.
- **Rate limits:** new buckets `consoleForgotEmail` (3 per hour per email, counted on the lower-cased address, also for unknown addresses) and `consoleForgotIp` (10 per hour per IP). Over the limit, still answer `202` but do not send, and log `mail.forgot limited`.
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
| `ojr_refused` | {org} couldn't accept this request. Check that this device's date and time are right, then try again. |
| `ojr_storage_failed` | Couldn't save your request on this device. Try again. |
| `ojr_enroll_failed` | {org} accepted you, but joining didn't finish. Flash will try again. |
| `ojr_enroll_lost` | You were let in, but this device did not finish joining. Ask your admin to remove this device and accept you again. |
| `ojr_cancel_failed` | Couldn't cancel your request. Check your connection and try again. |
| `ojr_sending` | Sending… |
| `ojr_dismiss` | Dismiss |
| `ojr_name_invalid` | Enter a name of 1 to 64 characters. |
| `ojr_note_counter` | {count}/200 |
| `ojr_note_counter_spoken` | {count} of 200 characters |
| `ojr_banner_open` | Show request |
| `orglist_loading` | Loading organisations… |
| `orglist_back` | Back |
| `orglist_clear` | Clear search |
| `orglist_row_spoken` | {name}, {description} |
| `settings_find_org` | Find an organisation |
| `settings_find_org_sub` | Search the organisation list and ask to join |
| `settings_master_server` | Organisation list server |
| `settings_master_builtin` | Built-in |
| `settings_master_url` | Server address |
| `settings_master_key` | Listing key (Base64) |
| `settings_master_save` | Save |
| `settings_master_reset` | Reset to built-in |
| `settings_master_invalid` | Enter an https address with no path, and a P-256 listing key. |
| `settings_master_note` | Debug builds only. Used the next time Flash starts. |
| `notif_channel_org` | Organisation |
| `notif_channel_org_desc` | Answers to your requests to join an organisation |

The rows after `ojr_keep_waiting` were added in M7 (explain-back decision 8): states and controls the table above did not name.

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
- the release app build with `flashMasterUrl` and `flashMasterListingSpki` (no host property: the invite link host comes from §6.2), and a server build **without** `-PflashServerDebugCommands`;
- `assetlinks.json` with the release signing fingerprint (read from the keystore by the owner, **never** committed or printed in logs);
- TLS via Caddy or the tunnel (the owner chooses);
- a firewall for 8444 (loopback only);
- a run of `MTEN-15`.

The Android App Links verification check is `adb shell pm get-app-links com.transfer.flash`, which must show `verified` for the master host.

## 14. Security notes to write into `docs/security.md` (the same phase that builds each item)

- **Custodial roots (P-2):** the master operator and anyone holding `master.kek` plus a database dump can act as any organisation. State it plainly. A self-hosted hub keeps the offline-root model.
- **Listing signatures (P-7):** they stop a compromised proxy or CDN from swapping an organisation's root during join. TLS alone would not.
- **Join request spam:** the limits in §9.2, and the request reveals only the device id, name and note to the organisation's admin.
- **One browser origin for every tenant console (§6.1a):** cookies are path-scoped and CSRF tokens are per session, but a script running on one tenant's console page (an XSS bug) could call another tenant's console API with that browser's cookie for it. Mitigations: the console's existing CSP and no `innerHTML`; residual risk recorded. If a future review needs hard isolation, move consoles to per-organisation subdomains (an ADR-395 amendment).
- **Console exposure:** tenant consoles are now internet-reachable (SIMPLE profile), and the owner removed the phone proof, the approver phone, mandatory TOTP and recovery codes for them (D-13). The mitigations left are lockout, optional TOTP, `SameSite=Strict`, CSRF, session timeouts and the rate limits on `/console` and forgot-password. **Residual risk, stated plainly:** anyone who learns an admin's password (or controls their mailbox, and the account has no TOTP) can invite admins, revoke devices and change settings with no second check. That is the owner's explicit trade-off (D-5, D-13). Self-hosted FULL hubs keep the strict console.
- **Email reset:** a reset link proves control of the mailbox only. It never removes TOTP. A changed password or email always notifies the old address.
- **Logo upload:** untrusted images are decoded on the server. Dimensions are checked before decoding, decodes are limited to 2 at a time, and the output is re-encoded with all metadata dropped.
- **Per-tenant database roles:** one tenant's runtime cannot read another tenant's database even if code has a bug (`REVOKE CONNECT ... FROM PUBLIC`). Test it: tenant A's role cannot connect to `flash_org_B`.

## 15. Implementation log

(Each phase writes its explain-back here before code and its report after.)

### M0 explain-back (2026-12-07, branch `feature/master-server`, base `87451bca`)

**Goal.** M0 changes no product code. It turns the plan's grep-level facts (§3, §3a) into an exact, line-numbered inventory, so M1 (Postgres), M2 (base path), M2b (modules) and M3 (many hubs in one JVM) start from what the code really does, not from memory. The inventory is the checklist M1–M3 must close row by row; an M1 change with no inventory row means the inventory was incomplete, and the row is added first.

**Files.** New: `docs/plans/master/M0-INVENTORY.md` (the five tables). Read, not changed: every file with SQL (`admin/AdminAuthService.kt`, `admin/AuditLogger.kt`, `announcements/AnnouncementStore.kt`, `auth/SqliteRevocationService.kt`, `directory/HubGroupJoinLinks.kt`, `directory/OrganizationDirectory.kt`, `files/FileStore.kt`, `identity/IdentityStore.kt`, `mailbox/MailboxQueue.kt`, `mailbox/MailboxSchema.kt`, `mailbox/MailboxStore.kt`, `storage/*`, `HubDataKey.kt`), `HubServices.kt`, the relay package, `admin-ui/js`, and the client URL code in `core/enterprise`, `app`, `desktop`, `ui/chat`. No new class, so the "three similar classes" rule does not apply. SQL goes through `storage/SqlSupport.kt` (`query`, `queryOne`, `update`, `scalarLong`), so statements are found through those calls and through raw `prepareStatement`/`createStatement`.

**Most likely ways M0 goes wrong.**
1. Missing statements written across several lines or with interpolated table names: search triple-quoted SQL blocks and `$` inside SQL, not only single-line calls.
2. Missing a `catch` inside a transaction (Postgres aborts the whole transaction): read every `withTransaction`/`immediate`/`ioTransaction` body, not only grep hits.
3. Calling a singleton harmless when it is not (a `companion object` cache, a static clock, a metrics registry, a file path under one data dir).
4. Missing a URL builder on the client (Kotlin templates with `"/api/v1"`, `PATH_*` concatenation, JS `fetch('/admin...')`).
5. Declaring the relay handshake proxy-safe from a grep instead of reading it (the plan requires quoting the code).

**Tests.** None (no code). Evidence instead: every row carries `file:line`; the §3a counts are re-measured with grep commands written into the inventory so anyone can rerun them; at least 10 rows of each delegated table are spot-checked against the source before the commit.

### M0 report (2026-12-07)

**Done:** `docs/plans/master/M0-INVENTORY.md` with all five tables; `docs/plans/master/server-import-graph.py`, which reproduces Table 5.
- **SQL:** 438 statements (170 + 146 + 122) across 15 files. No other file in `server/src/main` executes SQL.
- **Singletons:** one real collision (`lookupMissLimiters`).
- **URL builders:** 113 sites.
- **Import graph:** one 13-package cycle, 11 edges left after the planned moves.
- **Relay:** no STOP.

**How it was done:**
- Five read-only agents each read their files in full. The plan author built the import graph and re-measured the §3a grep counts.
- The author spot-checked 4–7 rows of every part against the source; §0.3 of the inventory lists them. No row checked was wrong.
- The §3a counts held, except `rowid` (11 statements, 13 grep hits) and the triggers, which grep had not listed (8).

**Plan changes it caused (21, listed in inventory §0.2, all applied above):**
- §5.3: lock on every write, `lock_timeout`, migrator, `inMemory` default;
- §5.4: 9 new rows, and the corrected empty-search behaviour;
- §5.5: the 9th component;
- §6.1/§6.1a/§6.2: prefix stripping test, no `<base href>`, storage names, redirects, relay URL parsing, group invite wrapping;
- §7.6: `requireHttpsInvites`, setup banner, the colliding limiter, shared IO;
- §6b.2: 5 more foundation classes and 4 interfaces;
- ADR-394/395 amendments.

**No owner question arose.** Two calls were the author's, and are recorded:
- `audit_log` is ported unchanged, because it is dead but removing it is not M1's job;
- the "different Hub" invite message is lost between organisations on one master.

**Owed tests:** none on devices (M0 changes no code).

**Next:** M1, Postgres in standalone mode. It starts with its own explain-back.

### M1 explain-back (2026-12-07, branch `feature/master-server`, base `8492a828`)

**Goal.** Today's single-organisation hub must run on Postgres with no visible change, so that M3 can give every organisation its own database and the master can use roles, backups and concurrent writers (D-3, ADR-394). "No visible change" is the hard part: the stores were written against SQLite's single writer, `INSERT OR …`, rowid order and FTS5. The plan keeps their logic untouched by keeping one writer at a time (the advisory lock) and rewriting only SQL, following the M0 inventory row by row.

**Files.**
- `storage/ServerDatabase.kt`, `storage/Tx.kt`, `storage/Migrations.kt`, `storage/SqlSupport.kt`: the Postgres pool, one locked write function, the migrator and typed nulls.
- Every store with SQL (inventory Parts A–C): `identity/IdentityStore.kt`, `directory/OrganizationDirectory.kt`, `directory/HubGroupJoinLinks.kt`, `announcements/AnnouncementStore.kt`, `files/FileStore.kt`, `admin/AdminAuthService.kt`, `admin/AuditLogger.kt`, `auth/SqliteRevocationService.kt`, `mailbox/MailboxSchema.kt`, `mailbox/MailboxQueue.kt`, `mailbox/MailboxStore.kt`, `HubDataKey.kt`.
- `config/ServerConfig.kt` (the `FLASH_DB_*` settings), `HubServices.kt`, `Main.kt`, `core/FlashServerEngine.kt`.
- New: `storage/SqliteImporter.kt` with `SqliteImportVersions.kt` (the `migrate-from-sqlite` command), and the test helper `testing/PostgresTestDatabase.kt`.
- 52 test files switch from SQLite to `PostgresTestDatabase`.
- Deployment: both compose files and `HUB-SERVER-DEPLOYMENT.md`.

**Similar existing classes read before writing new ones.**
- `PostgresTestDatabase`:
  - `testsupport/HubTestFixture.kt` (how tests share setup);
  - the `ServerDatabase.inMemory()` factory it replaces;
  - `E2eHarness` (lifecycle and cleanup).
- `SqliteImporter`:
  - `KeyTool` (a CLI subcommand with refusals and printed results);
  - `Main.kt`'s `admin-recovery` (a command that opens the database outside `serve`);
  - `HubDataKey.kt` (one-off data passes over existing rows).
- The locked write function replaces three copies of the same `BEGIN IMMEDIATE` code (`withTransaction`, `immediate`, `Migrator.applyStep`) with one.

**Most likely ways M1 goes wrong.**
1. **A write left outside the lock.** About 23 autocommit writes exist today. A test-only `DataSource` wrapper fails any `INSERT`/`UPDATE`/`DELETE` in autocommit mode, so the existing suite finds a missed site.
2. **A statement that is valid SQLite but quietly different on Postgres.** Examples:
   - `INSERT OR REPLACE` resetting columns;
   - `LIKE` case;
   - rowid order;
   - `GROUP BY` on an alias with a parameter;
   - text sort order;
   - `SUM` types;
   - a 32-bit cast.

   Each inventory row is applied as written. Where the inventory says "unsure", a focused test is written first.
3. **Postgres aborts a transaction after any error.** The inventory found no catch around SQL inside a transaction except the FTS probe, which is deleted. Any catch added while porting is a bug.
4. **Test infrastructure exhaustion.** Hundreds of test databases on one embedded server, each with a Hikari pool, can run out of connections or time. Test pools are small with `minimumIdle = 0`. `PostgresTestDatabase` closes the pools of earlier tests and drops their databases. The run time is measured against today's baseline.
5. **Platform:** embedded Postgres on the Windows dev box and on Linux CI. `lock_timeout` must really bound an advisory-lock wait. This is proven by a test, not assumed.

**Tests written first** (pure logic and every safety rule):
- the lock serialisation test, and a nested-writer-times-out test;
- the autocommit-write detector;
- BIGINT round-trip;
- downgrade protection;
- the announcement search cases: empty-after-cleaning returns empty, prefix, AND, accents and operator words pinned;
- the unique-violation mapping;
- the importer refusing a wrong-version or non-empty target, and a row-count round trip from `sqlite-2.3.x-schema.sql`.

The file-quota race and a new announcement-seq race must fail when the lock is removed (mutation check).

**Decisions taken now (recorded):**
- **Postgres 18 for production and tests** (embedded binaries 18.7.0, image `postgres:18-alpine`), not 19. Postgres 19.0 was released weeks ago and has no minor release yet; 18 is the current mature major with support into 2030. Revisit at 19.2.
- **Drivers:** pgjdbc 42.7.15 and zonky embedded-postgres 2.2.3, checked on Maven Central on 2026-12-07.
- **The SQLite fixture** `server/src/test/resources/sqlite-2.3.x-schema.sql` was produced from the pre-M1 code by a temporary test that built a hub and dumped `sqlite_master`; the test was deleted. It has 41 tables, 8 triggers and the 9 component versions.

### M2 explain-back (2026-12-08, branch `feature/master-server`, base `4490e466`)

**Goal.** One hub must work at `https://master/o/<slug>` behind a proxy that strips `/o/<slug>`, so that M3 can run many tenants
on one origin. A standalone hub at `/` must behave exactly as before. Inside the tenant nothing moves: the proxy strips the prefix.
What changes is everything the tenant **generates** for a browser or a client: console asset links, the API base in the console
JS, redirects, cookies, browser storage names, the setup URL, the enrolment landing page's assets, and the client's comparison of
hub URLs. That comparison decides where stored credentials may go, so it is a security property.

**Files.**
- Server:
  - `config/ServerConfig.kt`: `publicBasePath`, `consoleBasePath`, and the startup checks.
  - `admin/AdminWeb.kt`: the cookie name and path per console base.
  - `admin/AdminConsoleWeb.kt`: rendering `index.html` with `data-base` and an ETag over the rendered bytes, plus redirects built
    from the base.
  - `admin/EnrollLandingPage.kt`: relative asset links.
  - `HubServices.kt`: `setupUrlFor`, and the base passed into `AdminWeb`.
  - `core/FlashServerEngine.kt`: the legacy `AdminWeb` construction.
- Console:
  - `admin-ui/index.html`: 42 links made relative.
  - `js/api.js`: the API base comes from `data-base`.
  - `js/theme.js`, `js/theme-boot.js`, `js/stepup-key.js`: storage names prefixed per tenant.
  - New `js/tenant.js`.
- Tests:
  - `SetupUrlTest`, `AdminConsoleWebTest` (its absolute-link assertions become relative), `ServerConfigTest`, `CsrfGuard` origin
    tests.
  - A new `tenant/BasePathTest` with an in-process prefix-stripping test proxy.
  - A Node test for `data-base`.
- Client (§6.2): `HubUrlPolicy` (path, `sameHub`, `baseUrl`), `KtorRelayTransport.normalizeRelayUrl`, the group-invite wrap in
  `RealFlashChatRepository`, and their tests. A second agent does this half in parallel, outside `server/`. I review its diff
  before the commit.

**Similar existing code read first.**
- `StaticAssets` (the ETag and compression the rendered shell must keep).
- `AdminConsoleWebTest` (the header and inline-code assertions every console response must still pass).
- `AdminConsoleApiTest`'s sign-in helpers (the TOTP login used by the two-tenant cookie test).
- `E2eHarness` (why the proxy is in process and not on sockets: the test only needs what the tenant receives and returns).

**Most likely ways M2 goes wrong.**
1. **A tenant receives an unstripped path, and `ApiGate` skips the bearer check.** The test proxy asserts that no request
   reaching the tenant starts with `/o/`. `/o/acme/api/v1/directory` without a bearer, sent through the proxy, must answer 401.
2. **One tenant's cookie overwrites another's on the shared origin.** Today's `__Host-` cookie forces `Path=/`. The test signs in
   to two tenants with one cookie jar that honours `Path`, and both sessions must stay valid.
3. **A root-absolute URL escapes the prefix:**
   - an asset link;
   - a `Location` header;
   - the API base;
   - a CSS `url()`;
   - the landing page's assets.

   Tests: no response under `/o/acme/console/` mentions `/admin/`, and every `Location` there starts with `/o/acme/`.
4. **Standalone regresses.**
   - Default bases keep the cookie, the storage names, the redirects and the setup URL byte-identical.
   - The only standalone difference is relative links plus `data-base="/admin"` in the shell. The shell is served only at `/admin/`
     (`/admin` redirects there), so the relative links resolve to the same URLs as before.
5. **`sameHub` still compares host and port only.** Then credentials for `/o/acme` could be sent to `/o/beta`. Each of its four
   call sites gets a refusal test, and a mutation check removes the path comparison and expects those tests to fail.

**Decisions taken now (recorded).**
- **The `externalUrl` check is segment-aware "ends with", not equality.** A standalone hub whose `externalUrl` already has a path
  (behind its own proxy) keeps starting.
- **The cookie slug is the last segment of `publicBasePath`.** If `publicBasePath` is empty but the console base is not
  `/admin`, the console base's segments are joined with `_`. Plain http uses `flash_admin_<slug>` with the same path, because a
  `__Secure-` cookie is not accepted without TLS (M0 finding A7).
- **A `publicBasePath` segment named `flash-relay` is refused at startup** (M0 finding A5). Reserving slugs (`console`,
  `invite`, `api`) is M3's job, when slugs are created.
- **The test proxy runs in process:** one Ktor `TestApplication` per tenant, and a front-door test application forwarding
  `/o/<slug>/console/…` to `/admin/…` and `/o/<slug>/…` to `/…`. It does not rewrite `Set-Cookie` or `Location`, so the tenant
  must generate correct values itself.

### M2b explain-back (2026-12-08, branch `feature/master-server`, base `24aff966`)

**Goal.** Turn the one `:server` Gradle module into the modules of §6b.2 with no behaviour, wire, database or console change,
so that M3's master can use the hub modules through their public API, and each module's dependencies are checked by a test.

**Measured first (2026-12-08, after M1 and M2).**
- `server-import-graph.py`: 85 files and 23,725 lines. Every package except `observability` and `storage` is in one cycle.
  `storage` no longer imports `mailbox`, because M1 already moved the migration registry, so there is nothing left to extract for it.
- 10 edges are still not allowed after the moves the plan names. They are the same as M0 Part F's 11, minus `storage → mailbox`.
- A scratch scan of `internal` declarations: 108 in main code, and about 25 of them are really used from another module. The
  main ones are the SQL helpers (`query`, `update`, `scalarLong`, …), `respondJson`/`respondError`, the `MESSAGE_*`
  sentences, `ServerVersion`, `cleanupDepartmentTransition`, and the admin and messaging wiring entry points that
  `HubServices` calls.
- Tests: 120 files. 18 of them build `HubServices` or the engine, or use classes from several modules. Those go to the runtime
  module's tests.

**Files and order (one commit per step, `:server:test` green at each):**
- **M2b-0.** Still inside `:server`, package moves only:
  - New package `server.http`:
    - from `auth`: `RestSupport.kt`, `ClientAddress.kt` and `RateLimiter.kt`;
    - the helper half of `ApiGate.kt`: `AuditSink`, `HubPrincipalAttribute`, `requirePrincipal`, `tooManyRequests`,
      `withinLimit`, `withinKeyLimit`, `receiveBounded*` and `MESSAGE_*` (the `HubApiGate` class stays in `auth`);
    - `core/RequestPathGuard.kt`;
    - `StaticAssets` and `Render`, cut out of `admin/AdminConsoleWeb.kt`;
    - `HubPrincipalResolver`, cut out of `relay/RelayAuth.kt`.
  - New package `server.security`: `SecretBox.kt` and `KeyFiles.kt` from `auth`, and `HubDataKey.kt` from the root.
  - `ServerVersion` moves to `config`.
  - `EnrollLandingPage` moves to `invites`.
  - `cleanupDepartmentTransition` moves to `auth` and works through two interfaces owned by `identity`:
    - `DeviceDirectory` (`departmentOf`, `renameMember`, `removeDevice`, `removeFromDepartmentScope`), implemented by
      `OrganizationDirectory` and used by `AuthRoutes` and `DeviceNameService`;
    - `SessionKicker` (`kick`), implemented by `RelayFrameRouter`.
  - `AnnouncementBroadcaster` (`announcements`) is adapted from `RelayFrameRouter` in the runtime.
  - The script then prints an empty "NOT allowed" table.
- **M2b-1 to M2b-8.** One module per commit, bottom-up: `foundation`, `identity`, `directory`, `calls`, then `messaging`,
  `announcements` and `files`, then `admin`. Code moves from `server/src/main/kotlin` to `server/<module>/src/main/kotlin`
  with the same package names, and tests move with their code.
  - `calls` takes `relay/CallConfigRoutes.kt`, plus the active-call bookkeeping now in `RelayFrameRouter`, behind
    `CallSignalPolicy`. `CallSignalPolicyTest` is new; the router's call-signal tests stay unchanged.
- **The boundary test, and the docs** (`HUB-SERVER-DEPLOYMENT.md`, `AGENTS.md` §5, ADR-400).

**Similar existing code read first.**
- `server/build.gradle.kts`.
- `build-logic`: it has no JVM convention plugin, only the notices and SQLite tasks. The `:core:*` modules declare their
  plugins directly, so the new modules copy `server/build.gradle.kts`.
- The existing `deploy/ModuleBoundaryTest` (it reads `build.gradle.kts` files); the new boundary test extends it.
- `server/Dockerfile` and `tools/hub-test-server/deploy.ps1` (both use `:server:installDist` and
  `server/build/install/server/`).

**Most likely ways M2b goes wrong.**
1. **A class is widened to `public` only so that it compiles.** The rule:
   - a lower module's *exported* API is public (foundation's SQL and HTTP helpers, a feature module's routes and services
     that `runtime`/`admin` wire);
   - anything else that crosses modules gets a narrow interface in the owning module;
   - the report lists every `internal` → `public` change with its reason.
2. **A behaviour change hides in an "interface extraction".**
   - `renameMember` must do exactly what `DeviceNameService` did: read the member, then register a copy with the new name,
     and do nothing when there is no member.
   - `departmentOf` must return what `getDepartmentMember(id)?.departmentId` returned.
   - The kick and the token revocation keep their order.
   - The existing tests of these paths (`DeviceNameServiceTest`, `ReEnrolmentDirectoryTest`,
     `CrossDepartmentReEnrolmentReproTest`, `AdminDeviceRenameDirectoryTest`) must pass unchanged.
3. **Tests are lost in the move.** The total test count before the split (820) and after each step is pasted. A drop means a
   test was not moved or no longer runs.
4. **The jar or the Docker image changes.** `:server` stays the runtime project in `server/` (decision below), so
   `:server:installDist`, `server/build/install/server/`, the Dockerfile and `deploy.ps1` do not change.
   `SRVMOD-01` checks this on the test server.
5. **Resource lookup breaks.** `admin-ui/` and `enroll-ui/` are classpath resources read by `StaticAssets`. They move with
   their module and are still found through the class loader of the same fat classpath. The existing `AdminConsoleWebTest`
   and the landing-page tests prove it.
6. **A cycle the plan did not foresee.** Stop, write it here, and amend §6b.2 in the same commit (§6b.2).

**Decisions taken now (recorded).**
- **`:server` itself is the runtime module.** It stays in `server/` and keeps `HubServices`, `core`, `Main`, `KeyTool` and
  `SqliteImport`. The feature modules are `:server:<name>` in `server/<name>/`. This keeps every deploy path unchanged (rule 5)
  instead of renaming the jar. `:server:test` is made the aggregate by depending on every `:server:*:test`, so the suite stays
  one command.
- **Package names stay.** A module is a folder of whole packages. The import graph and the module table stay readable, and
  tests move with no edits.
- **No `DepartmentTransition` interface.** `cleanupDepartmentTransition` only needs `DeviceDirectory` and `SessionKicker`, so it
  moves into `identity` (package `auth`) unchanged. That needs two interfaces instead of three.
- **`MasterHooks` is not created in M2b.** It has no caller until M3, so creating it now would be unused code (expectations
  §3.13). M3 adds it to `foundation`.
- **`RevocationService` stays in `identity`** (package `auth`). Every module that uses it may depend on `identity`, so moving it
  to `foundation` gains nothing.
- **Shared test helpers:** `PostgresTestDatabase` and `FakeWebSocket` go into `:server:foundation`'s `testFixtures` source set
  (the `java-test-fixtures` plugin). `HubTestFixture` and `E2eHarness` use classes from every module, so they stay in the
  runtime tests. If `testFixtures` does not work with this Kotlin setup, a `:server:testing` module is used instead and written
  here.

### M2b report (2026-12-08, branch `feature/master-server`, `e5a14c05`..M2b-9)

**Result.** `:server` is split into eight library modules plus the runtime, as §6b.2 lists. No behaviour, wire, database or
console change: no test was edited to pass, and the count only grew by the new tests. `SRVMOD-01` (the installed jar on the
test server) is still owed, so ADR-400 stays "accepted in direction" until it passes.

| Module | Directory | Packages | Depends on (`:server:*`) | Tests |
|---|---|---|---|---|
| `:server:foundation` | `server/foundation` | `config`, `observability`, `storage`, `http`, `security` | — | 27 |
| `:server:identity` | `server/identity` | `auth`, `identity`, `invites` (+ `enroll-ui`, `invite-ui`) | foundation | 44 |
| `:server:directory` | `server/directory` | `directory` | foundation, identity | 82 |
| `:server:calls` | `server/calls` | `calls` | foundation, identity | 9 |
| `:server:messaging` | `server/messaging` | `relay`, `mailbox` | foundation, identity, directory, calls | 119 |
| `:server:announcements` | `server/announcements` | `announcements` | foundation, identity, directory | 55 |
| `:server:files` | `server/files` | `files` | foundation (main); identity in tests | 43 |
| `:server:admin` | `server/admin` | `admin` (+ `admin-ui`, `admin-ui-tests/`) | all of the above except calls (through messaging) | 161 |
| `:server` (runtime) | `server/` | root (`HubServices`, `Main`, `KeyTool`, `HubDataKey`, `SqliteImport`), `core` | all eight | 295 |

**Test count per step** (two filtered foreground runs that together cover every package; see "How the suite was run").

| Step | Commit | Tests | Note |
|---|---|---|---|
| before | `24aff966` | 820 | M2 |
| M2b-0 | `e5a14c05` | 820 | package moves and the three interfaces inside one module |
| M2b-1 foundation | `dd42f140` | 820 | 793 runtime + 27 |
| M2b-2 identity | `f90b0a2e` | 821 | + `noServerModuleMainCodeDependsOnTheHubClient` |
| M2b-3 directory | `747ae79b` | 821 | |
| M2b-4 calls | `4f62d8a0` | 830 | + `CallSignalPolicyTest` (9) |
| M2b-5 messaging | `535b62b0` | 830 | |
| M2b-6 announcements | `e6912d29` | 830 | |
| M2b-7 files | `32123f22` | 830 | |
| M2b-8 admin | `2fa6aa43` | 830 | Node admin-ui tests 102/102 |
| M2b-9 boundary test | `b489a2a7` | 835 | + `ServerModuleGraphTest` (5) |

**Every `internal` → `public` change, with its reason.** Each one is named in its KDoc ("Public since M2b").
- `foundation`, its exported API (M2b-1): the SQL helpers (`query`, `queryOne`, `update`, `scalarLong`, `longOrNull`,
  `encodeSet`/`decodeSet`, `encodeList`/`decodeList`, `lockedTransaction`), `respondJson`, `respondError`, `statusFor`,
  `tooManyRequests`, `withinLimit`, `withinKeyLimit`, the `MESSAGE_*` sentences and `ServerVersion`. Every feature module uses them.
- `identity`: `inviteWebRoutes` (the runtime installs it); `IdentityStore.IN_PROGRESS_LEASE_MS` (the runtime's
  `DeviceReplacementTest` waits it out, see deviation 5).
- `calls`: `callConfigRoutes` (the runtime installs it).
- `messaging`: `RelayFrameRouter.notifyRetired` (the runtime wires it into `TtlSweeper`), `broadcastGroupPolicyChanged` (the admin
  console calls it), `mailboxPayloadContext` (the runtime's `HubDataKey` check opens a sealed row), and
  `MailboxSchema.groupAuthorizationSteps` (`migrate-from-sqlite`).
- `admin`: `effectiveAllowPersonalHubLink` and `effectiveGroupE2eeMode` (the runtime wires them), `totpSecretContext` (the
  `HubDataKey` check).
- `directory`, `announcements` and `files`: none.

**New interfaces** (M2b-0 and M2b-4): `DeviceDirectory` (identity, implemented by `OrganizationDirectory`), `SessionKicker`
(identity, implemented by `RelayFrameRouter`), `AnnouncementBroadcaster` (announcements, adapted in the runtime) and
`CallSignalPolicy` (calls, the active-call table that was inside `RelayFrameRouter`; default `CallSignalPolicy.inMemory()`).

**Deviations from the explain-back.**
1. `HubDataKey` stays in the runtime, not `security`: its startup check opens admin TOTP seeds and mailbox rows, so it needs
   `admin` and `messaging`. `KeyFiles` stays in `auth` because it verifies signatures with `auth`'s verifier; `SecureFiles` was
   cut out of it into `security`, with `KeyFileException`.
2. `QrCodeGenerator` moved to `http`, because both `admin` and `invites` use it. `Render` needed no move.
3. `FakeWebSocket` (and `testGroupEnvelope`) went to **`:server:messaging`'s** test fixtures, not foundation's: it builds a
   `RelaySession`. `PostgresTestDatabase` is in foundation's fixtures as planned. `java-test-fixtures` works with this Kotlin
   setup, so no `:server:testing` module was made.
4. Tests that build `HubServices`, the engine, `KeyTool` or the e2e harness stayed in the runtime even where their package
   moved: `RevocationAndEnrolmentTest`, `HiddenDepartmentContactEnforcementTest`, `DeviceNameServiceTest`,
   `RelayDeliveryContractTest`, `RelayHandshakeContractTest`, `AdminConsoleWebTest`, `AdminDeviceRenameDirectoryTest` and
   `ConsoleScopeTest`.
5. **M2b-2 and M2b-3 do not compile their tests from a clean build.** `DeviceReplacementTest` (runtime) read the identity
   module's `internal IN_PROGRESS_LEASE_MS`; Kotlin's incremental compilation reused the old class files and hid it. M2b-4 fixed
   it, and from M2b-4 on every commit was compiled from scratch (the module `build/kotlin` and `build/classes` deleted first).
6. **M2b-7 broke one Node test.** `filelimits.test.mjs` reads `FileSettings.kt` by path; M2b-8 fixed the path when the Node tests
   moved to `server/admin/admin-ui-tests/` (they sit next to the `admin-ui` they read, so every other relative path stayed).
7. M2b-9 tidies the runtime build: it drops `ktor-server-auth` (no code used it), `hikaricp`, BouncyCastle and `core:common`
   (they come through foundation), the serialization compiler plugin (only `admin` has `@Serializable` DTOs) and the direct
   embedded-Postgres test dependencies (foundation's fixtures bring them). The installed `lib/` loses
   `ktor-server-auth-jvm-3.0.3.jar` and nothing else, and module jars are named `server-<module>-<version>.jar`.

**Checks.**
- `ServerModuleGraphTest` (runtime, `deploy`) reads every `server/*/build.gradle.kts` and fails on a module that is not in the
  §6b.2 table, a table module missing from `settings.gradle.kts`, an edge the table does not allow, a dependency on the runtime,
  any user of `admin` other than the runtime, or a cycle. Mutation check: adding `api(project(":server:messaging"))` to
  `announcements` failed with `edges not allowed …: [announcements -> messaging]`, and an extra directory `server/zzz` with a
  build file failed `everyServerModuleIsInTheTableAndIncludedInTheBuild`. Both were restored.
- `python -I docs/plans/master/server-import-graph.py` now reads every module's sources: 95 files, no edge outside §6b.2, and
  the only package cycle left, `auth` ↔ `identity`, is inside the identity module.
- `:server:installDist` builds; the installed `bin/server help` and `keytool init-root` run from the new `lib/`.

**How the suite was run.** The PC's memory reaper killed a full background `:server:test`, so every step ran it as two
foreground halves: A = `--tests` `e2e.*`, `relay.*` and `directory.*`; B = every other package plus the root test classes. The
module test tasks run in both halves (they are dependencies of `:server:test`), and the runtime counts of A and B are added.

### M3 explain-back (2026-12-08, branch `feature/master-server`, base `a5be863f`)

**Goal.** One JVM, the master, that holds many organisations. The operator creates an organisation in a master console. The
master then gives it its own Postgres database and role, its own root key (sealed under `master.kek`, never on disk), its own
hub key, and a delegation it signs and renews itself. It runs that organisation as a `HubServices` runtime on two loopback
ports and publishes it to the world as `/o/<slug>` through one front door, which proxies HTTP and the relay WebSocket. One
broken or suspended organisation must not affect another. A standalone hub must behave exactly as today. Everything after
this (list, join requests, SIMPLE console, app) assumes this phase.

**Scope decisions, written before any code (each one also goes into the M3 report):**
1. **Module cycle.** `:server:master` builds `HubServices`, which lives in the runtime, and the runtime's `Main` must dispatch
   `serve-master`. That is a cycle §6b.2 does not allow. Fix (revised before any code; the first idea was to move
   `HubServices` into a new `:server:hub` library, which would have moved about 300 runtime tests and widened four
   `internal` helpers): **dependency inversion**. `:server:master` declares a narrow `TenantRuntimeFactory`, which builds a
   `TenantRuntime` (start, stop, probe, its `TenantAdminPort`) from a `ServerConfig`, a `ServerDatabase` and `MasterHooks`.
   The runtime implements it over `HubServices.build` and hands it to the master when `serve-master` runs. So `master`
   depends on `foundation` and `identity` only, and the runtime depends on `master`. The §6b.2 table and
   `ServerModuleGraphTest` are amended in the same commit. The master's own tests use a fake factory. The exit test (real
   hubs, real `E2eDevice`s) lives in the runtime's tests next to `E2eHarness`.
2. **First admin (step `ADMIN`).** The email-based first admin with a 72 h link, `master_console_logins` and the welcome email
   need the SIMPLE identity (§10.1a) and `:server:mail`, which are M6. In M3 the step uses the hub's existing first-run setup
   token: the tenant does not print it (`printSetupTokenToConsole = false`). The master reads it from the tenant's data
   directory (0600) and shows the operator the setup address `<public>/o/<slug>/console/#/setup` and the token once. M6
   replaces this step.
3. **Master console in M3:** login (password + TOTP, lockout), Organisations, Create (with Retry / Discard), Detail (Suspend /
   Resume with reason, Restart, the listing switch, `max_devices`, delegation expiry, the Admins table read-only plus
   **Unlock**), and Audit. Reset email, Change email, Remove authenticator and the Mail page need email or the SIMPLE identity
   and arrive in M6. This is recorded in the backlog, not as placeholders: no button exists before it works.
4. **`MasterHooks` in M3** has only what M3 implements and M4 calls next: `orgId`, `listingState`, `setListedByOrg`.
   `setDescription` moves to M4 with the list that shows it, because no existing cleaner fits a 280-character paragraph:
   `HubNames.clean` cuts at 128 code points and `AnnouncementText` is for titles and bodies. The create form in M3 therefore
   has no description. The logo, mail and console-email methods are added with their callers in M6, so no method returns
   a fake answer. `TenantAdminPort` in M3: `listAdmins`, `unlock`.
5. **Master schema `master` v1** creates `master_orgs`, `master_org_secrets`, `master_admins`, `master_sessions`,
   `master_console_logins`, `master_audit` and `master_meta`. `master_mail_outbox` and `master_org_logos` come as `master` v2
   in M6 with the code that uses them. No empty tables are created now.

**Files, and for each new class the most similar existing classes read:**
- `foundation`: `master/MasterHooks.kt` (new; `RevocationService`, `AuditSink` and `DeviceDirectory` show the shape: an
  interface in the lower module plus a no-op). Also `ServerConfig.requireHttpsInvites`, `masterOrgId` and
  `printSetupTokenToConsole`, and the Netty thread sizes. `security/Totp.kt` and `security/PasswordHash.kt` are moved out of
  `AdminAuthService` (RFC 6238 and PBKDF2, which are instance methods today) so the master reuses them. `AdminAuthService`
  keeps its methods and delegates, with no behaviour change.
- `identity`: `auth/DelegationIssuer.kt`, cut out of `KeyTool.issueDelegation` (also read `DelegationCert.issue` and
  `HubKeyStore.devEmbeddedRootDelegation`). `KeyTool` calls it, and its behaviour and messages are unchanged.
- `directory`: `lookupMissLimiters` becomes a `LookupMissLimiters` instance made in `HubServices.build`. Read
  `DirectoryPrivacy.LookupMissLimiter` and `HubRateLimits` (an instance per hub, swept by housekeeping).
- `foundation`: the chain hash of `AuditLogger` (`computeHash`) moves to `security/AuditChain.kt` so the master's audit reuses
  it and does not copy it, and `TenantAdminPort` (interface) sits next to `MasterHooks`.
- `admin`: the `TenantAdminPort` implementation over `AdminAuthService` (`listAdmins` reads `admin_users` and
  `admin_lockouts`; `unlock` clears the lockout row).
- `master` (new module):
  - `MasterKek`, like `SecretBox.loadOrCreate`, `HubDataKey` and `KeyFiles`. Exactly 32 bytes, owner-only check by
    `SecureFiles`, and it is never created at serve time.
  - `MasterStore` (DDL and queries), like `AdminAuthService` (migrations), `IdentityStore` and `FileStore` (transactions
    through `Tx` and the write lock).
  - `MasterAuth` (admins, sessions, CSRF, lockout), like `AdminAuthService`, `AdminWeb` (cookies) and `StepUpAuth`.
  - `MasterAudit`, using `AuditLogger`'s hash.
  - `OrgProvisioner`, like `KeyTool.initRoot`, `HubKeyStore` and the `Migrator` steps, with crash-safe steps.
  - `DelegationRenewer` and `TenantRuntimeManager`, like `HubServices.start/stop/housekeeping`, `Main.serve` and the test
    `E2eHub`.
  - `MasterFrontDoor` and `TenantProxy` (HTTP and WebSocket), like `FlashServerEngine` routing and plugins, the M2 test proxy
    in `BasePathTest.frontDoor`, and `ClientAddressResolver`.
  - `MasterConsoleWeb` and `master-ui/`, like `AdminConsoleWeb`, `StaticAssets` and `admin-ui` (`shell.js`, `redesign.css`,
    `strings/en.js`; CSP-safe DOM, no `innerHTML`).
  - `MasterCommands` (`master-init`, `master-admin-add [--reset-totp]`, `serve-master`), like `Main.adminRecovery` and
    `KeyTool.run`.
  - `TenantRuntimeFactory` and `TenantRuntime` (interfaces), with the runtime's `HubTenantRuntimeFactory`.

**Five ways this goes wrong, and the guard for each:**
1. **A secret leaks.** The DB password in `CREATE ROLE` (DDL cannot bind it, so it is quoted with the driver's literal escaping
   and never logged or echoed in an exception), the root private key (in memory only, then sealed), `master.kek`, and the
   setup token. Guard: a log-capture test over a whole provisioning run greps for the password, the token and the key bytes.
2. **The proxy skips a gate.** An unstripped `/o/` prefix, `/admin` or management paths reached through the public port, a
   forged `X-Forwarded-For` chain, or a hop-by-hop header passed on. Guard: one test per rule in §7.6, including
   `/o/x/metrics` and `/o/x/health/detail` → 404, `/admin/...` on a tenant's public port → 404, and a client XFF that is
   replaced.
3. **Tenants share state or reach each other.** Ports, the miss limiter, the DB role's `CONNECT` on another tenant's database,
   one tenant's failure taking down the front door. Guard: the two-runtime test (separate enrolment and relay), the
   cross-database connect test (MTEN-09 on the host), and a tenant whose DB is gone answering 503 while the other works.
4. **A crash mid-provisioning leaves an orphan** (a role with no row, a database with no secret, a delegation for a key that
   was replaced). Guard: every step is idempotent and checks what exists (`pg_roles`, `pg_database`, files) before acting.
   The test injects a failure after each step, then Retry reaches `active`, and Discard leaves nothing (no role, database,
   directory or rows).
5. **WebSocket proxy correctness and scale:** frame order, close codes both ways, a client that disappears, Netty threads ×
   50 tenants, and `max_connections`. Guard: the §7.6 WebSocket tests (10 000 frames in order, close propagation, an upstream
   crash, a client abort), small explicit thread groups per tenant, and the startup `max_connections` warning with the
   formula. The 50-organisation load is M8.
Also: PostgreSQL 16+ needs `GRANT role TO master WITH SET TRUE` before `CREATE DATABASE … OWNER`. The code picks the form from
`server_version_num`. The test server and embedded tests run PostgreSQL 18, and the older-major branch is unit-tested on the
SQL it builds.

**Tests first:**
- KEK sealing golden vector and AAD, nonce and tag tamper tests.
- `DelegationIssuer`: KeyTool and the master produce identical to-be-signed bytes under an injected clock, and each signature
  verifies with the root.
- Slug, name, email and `max_devices` validation (0, 1, boundary and hostile).
- Provisioning failure injection after every step, plus Retry and Discard.
- Renewal with a fake clock: 31 days left → nothing; 29 days left → serial + 1; the serial never goes down; a failed write
  keeps the old file.
- Master login: TOTP mandatory, 5 failures → 15 min lock, CSRF, cookie flags.
- Proxy rules, the WebSocket suite, suspend → 403 with the plan's sentence, and degraded → 503.
- The exit test: two organisations on one master, each enrolling an `E2eDevice` through the front door and relaying a
  message, neither seeing the other's directory, then one suspended while the other keeps working.

**Order (one commit each, suite green at each):**
- **M3-1** foundation and hub prerequisites (config fields, miss limiter, Totp/PasswordHash/AuditChain extraction,
  `DelegationIssuer`, `MasterHooks`, `TenantAdminPort`).
- **M3-2** master store, KEK, audit, auth and the CLI commands.
- **M3-3** provisioner and renewer.
- **M3-4** runtime manager, front door and proxy.
- **M3-5** master console UI and its Node tests.
- **M3-6** the two-organisation exit test, docs, routes, security notes, backlog, ADR.
- **M3-7** deploy the master on the test server next to the existing test hub (D-16), without touching the hub's stack.

### M3 report (2026-12-09, branch `feature/master-server`, `181b197a`..M3-6)

**Result.** The master is built and host-tested: one JVM creates organisations, gives each its own PostgreSQL database and
role, root key (sealed under `master.kek`), hub key and delegation, runs each as a full hub on two loopback ports, and publishes
them through one front door as `/o/<slug>`. The exit test (`MasterTwoOrganisationsE2eTest`) runs two organisations with real
hubs: each first administrator uses the master's setup code, signs in and creates invites through `/o/<slug>/console`; devices
enrol and relay through `/o/<slug>`; neither organisation finds the other's people or reaches its devices, even with a shared
device id; one is suspended (403 with the plan's sentence, its devices drop) while the other keeps relaying, and after Resume
its devices reconnect by themselves. Nothing is deployed yet (M3-7, D-16). ADR-401 records the decisions.

| Step | Commit | What | Tests |
|---|---|---|---|
| M3-1 | `181b197a` | foundation/identity prerequisites: `Totp`, `PasswordHash`, `AuditChain`, `DelegationIssuer`, `MasterHooks`, `TenantAdminPort`, config fields, per-hub miss limiter | halves A+B green |
| M3-2 | `e4e8b013` | `:server:master`: `MasterKek`, schema v1, store, audit, sign-in, `master-init`, `master-admin-add [--reset-totp]` | + 41 master, + 3 runtime |
| M3-3 | `7a4c6b58` | provisioner (9 crash-safe steps, Retry, Discard), tenant databases, delegations and renewal, device limit | master 64 |
| M3-4 | `48a528b9` | runtime manager, front door, HTTP and WebSocket proxy, suspend/resume/restart, `serve-master` | halves A+B green |
| M3-5 | `67f38be3` | master console API and UI, `CsrfGuard`/headers to foundation | 866/0; Node 17 + 102 |
| M3-6 | `89f1f1ac` | exit test, `docs/master-routes.txt`, docs, ADR-401, backlog | halves A 775 + B 867 = 1 642; one A failure was ERROR-958, fixed here (13/13) |
| M3-7 | (this commit) | test-server deployment (`tools/master-test-server`, deploy guide), ERROR-1139 fix | smoke 24/0 on `myserver`; master 107/0 |

**Mutations** (each run, caught, restored): code replay guard and audit link check (M3-2); first delegation reissued, file
serial ignored, `REVOKE CONNECT` removed (M3-3); `X-Forwarded-For` appended, management block removed, suspension ignored
(M3-4); shared-file whitelist, CSRF token check, `Secure` cookie flag (M3-5); every slug sent to one organisation and the
suspended check removed, against the exit test (M3-6).

**Deviations from the explain-back.**
1. The setup code is read through `TenantAdminPort.setupCode()`, not from the tenant's data directory: the master never reads
   a tenant's files, and the hub owns the code's lifetime. `TenantAdminPort` also gained `activeDevices()` for the §7.5 rule
   that a device limit is never set below the devices enrolled.
2. The master console reuses the hub console's assets through a `StaticAssets("admin-ui")` the runtime passes in, served under
   `/master/ui/shared/` from a fixed list (`MasterConsoleWeb.SHARED`, checked by a Node test). `CsrfGuard` and the console's
   security headers moved to `foundation` so both consoles use one copy.
3. `HubErrorCodes.ERR_UNAVAILABLE` (503) is new, for an organisation whose hub is not running.
4. The master console's routes are checked in as `docs/master-routes.txt` (`MasterConsoleWebTest`); the route-walk helper
   moved to `foundation` (`Application.routeTable()`), and the hub's `RouteTableContractTest` uses it unchanged.
5. The master's test database role moved to `:server:master` test fixtures so the runtime's exit test can use it;
   `reserveOrgIdsWithFreePorts` picks organisation ids whose fixed hub ports are free, because test JVMs run in parallel.
   `E2eDevice` gained `enrolWith(invite)` for a hub the test does not own.
6. The exit test drives the real setup, sign-in and invite API through the front door instead of minting invites in process.
   This is stronger than planned and found nothing new.
7. The suite hit ERROR-958 again (relay ping/pong). Its root cause is a test-side subscription race on a no-replay flow,
   reproduced deterministically and fixed in the test (`CoroutineStart.UNDISPATCHED`); no product code changed.

**Open decisions for the owner** (ADR-401): suspended organisations keep being renewed; the front door reads the
organisation per request (no cache until M8 measures it); no direct TLS on the master (loopback binds only); the console's
`__Host-` cookie over an SSH tunnel needs a real-browser check (MTEN-16).

**Owed:** M3-7 (deploy next to the test hub, after a backup), then MTEN-04..09, MTEN-16 and MTEN-17 on the test server.

### M4 explain-back (2026-12-09, branch `feature/master-server`, after M3-7 `6c5840e3`)

**Goal.** The app can find an organisation without an invite. The master publishes a signed list of the organisations that
both the operator (switch 1, `listing_allowed_by_master`) and the organisation itself (switch 2, `listed_by_org`) allow, and
only while they are active. Each entry is signed with the master's listing key, so the app (M7) trusts an entry only under
the key built into it, whatever path delivered it. The organisation's administrator turns switch 2 on and writes the
description in the tenant console; a standalone hub never shows that row (D-12).

**Scope decisions, written before any code:**
1. **The logo route waits for M6.** `GET /api/v1/orgs/{slug}/logo` serves `master_org_logos`, which M6 creates with the
   upload. Until then every entry has `logoSha256 = null`; no route exists that always answers 404.
2. **The keyset cursor moves to `foundation`** (`KeysetCursor`, the F2 length-framed format with its legacy reader) and
   `DirectoryPrivacy` delegates to it unchanged, because `master` may not depend on `directory`. The people cursor's
   bytes stay identical (tested).
3. **The description cleaner is new** (`OrgDescription.clean` in `foundation`, next to `HubNames`): NFC, bidi controls,
   zero-width and other control characters removed, runs of whitespace (newlines included) folded to one space, trimmed,
   0..280 code points. `HubNames.clean` cuts at 128 and `AnnouncementText` keeps newlines; neither fits.
4. **The front door's routes join `docs/master-routes.txt`** as a second section, checked against the front door's routing
   tree by a new test, instead of a section inside `docs/protocol-routes.txt` (whose test compares the whole file with
   one hub's table).
5. **`MasterHooks` gains `setDescription`** and `listingState()` gains the description, so the tenant console reads and
   writes both through the hook. The display name stays master-only (§8.3).
6. **Signing at response time** (`issuedAtMs = now`) with the key loaded once at start from `master-listing.pk8`
   (owner-only check by `SecureFiles`); `serve-master` refuses to start without it.

**Files, and for each new class the most similar existing classes read:**
- `core/hub-protocol`: `rest/MasterDtos.kt` (`OrgListingEntryDto`, `OrgListingPageDto`) and `certs/OrgListingEntry`
  canonical bytes and verify, like `OrgMemberStatement` (same `AuthCanonicalWriter`), with field limits checked before
  verifying.
- `foundation`: `http/KeysetCursor.kt` (from `DirectoryPrivacy`), `text/OrgDescription.kt` (like `HubNames`,
  `AnnouncementText`), `MasterHooks.setDescription`.
- `master`: `ListingKey` (like `MasterKek`), `OrgListing` (query, keyset paging, `ILIKE` escaping, signing), the three
  front door routes with `TokenBucketLimiter` keyed by the resolved client address (60/min), `OrgHooks.setDescription`
  with an audit row.
- `admin`: `GET/PUT /admin/api/v1/org/listing` and `PUT /admin/api/v1/org/description` (ORG_ADMIN, master mode only,
  404 standalone), and the Settings card in `admin-ui` (`settings.js`) with the §10.5 strings.

**Five ways this goes wrong, and the guard for each:**
1. **An unlisted organisation leaks** (by slug, search, cursor or a suspended one). Guard: all four switch combinations,
   suspended, provisioning and discarded organisations are absent from the list, search and `GET /orgs/{slug}` (404 the
   same as an unknown slug).
2. **The signature covers less than the app shows.** Guard: golden vectors (null and non-null logo), every field mutated
   fails, over-long fields refused before verifying.
3. **Search injection or a wildcard leak.** Guard: `%`, `_` and `\` in `q` match literally; `q` over 64 chars is 400.
4. **Paging skips or repeats.** Guard: 5 000 organisations paged with every page size boundary, names that collide after
   lowercasing, names containing `|`.
5. **The tenant's switch bypasses the operator's.** Guard: switch 2 is stored but has no effect while switch 1 is off; the
   tenant console shows `listing_blocked_by_master`; a standalone hub answers 404 on the routes and hides the row.

**Order (one commit each, suite green at each):**
- **M4-1** wire DTOs, canonical bytes, golden vectors; `KeysetCursor` and `OrgDescription` in foundation.
- **M4-2** master: listing key, `OrgListing`, front door routes, rate limit, route list.
- **M4-3** tenant console: hook methods, admin routes, Settings card, Node tests.
- **M4-4** docs (protocol "Master organisation list v1", security, MDIR-01..04), M4 report, redeploy on the test server.

### M4 report (2026-12-09, branch `feature/master-server`, `5add48cd`..M4-4)

**Result.** The master publishes a signed organisation list on its front door. An organisation is listed only while it is
active, has its root key, the operator allows it and the organisation lists itself. Every other slug answers exactly like
an unknown one. Each entry is signed with the master's listing key at response time over `flash-org-listing-v1`, whose
golden vectors are pinned against an independent Python encoder and an openssl signature. An organisation administrator
turns the organisation's own switch on and writes its description in the tenant console's Settings, through the hub's
`MasterHooks`. A standalone hub has none of it. Deployed to the test server (build `f95abf3d`), where a live entry fetched
through the tunnel verified under `master-listing.pub`.

| Step | Commit | What | Tests |
|---|---|---|---|
| M4-1 | `5add48cd` | wire `OrgListingEntryDto` / `OrgListingPageDto` with canonical bytes, limits and verify; `KeysetCursor` and `OrgDescription` in foundation | golden vectors, every field mutated; people cursor bytes unchanged |
| M4-2 | `d2b96224` | `ListingKey`, `OrgListing` (escaped search, keyset paging, signing), `GET /api/v1/orgs[/{slug}]` with 60/min per address, `# [front-door]` routes | master 120/0, runtime master e2e 5/0 |
| M4-3 | `f95abf3d` | `MasterHooks.setDescription`, tenant admin routes, Settings card, ERROR-1140 fix, exit-test check of each console's card | half A 804/0, half B 201/0 + admin 168/0, master 123/0, master e2e 2/0, Node 110/0 |
| M4-4 | (this commit) | docs, MDIR results, test-server redeploy | `smoke.py` 0 failures; live both-switch check |

**Mutations** (each run, caught, restored):
- M4-1: the description dropped from the signed bytes.
- M4-2: the organisation's own switch dropped from the query; LIKE escaping removed; the slug tie-break removed.
- M4-3: the switch read through `.el` again; the disabled switch sent; the hooks wiring from `HubServices` to the admin API
  removed (the exit test's console read answers 404).

**Deviations from the explain-back.**
1. The canonical bytes and `verify` live on `OrgListingEntryDto` itself in `rest/MasterDtos.kt`, not in a separate
   `certs/OrgListingEntry`. One type carries the fields, so a field cannot be added to the JSON and forgotten in the
   signature.
2. The front door has two list routes, not three. The logo route waits for M6 (decision 1).
3. The tenant's three admin routes are registered on every hub and answer 404 when standalone, so
   `docs/protocol-routes.txt` lists them. The console hides the card on that 404 (D-12).
4. ERROR-1140 was found next to the new card: the console's Group policy switch never rendered and its Save threw. It is
   fixed here and guarded by a Node test that scans every view.
5. On the test server the organisation's own switch was set in the database for one check, because no tenant
   administrator exists there yet (MTEN-06). This is recorded in the deployment record, and the switch was put back.

**Owed:** MDIR-01 and MDIR-04 are PARTIAL (the app side is M7). MDIR-05 (the console card in a real browser, and the Group
policy fix) and MDIR-02/03 (the app, M7).

### M5 explain-back (2026-12-09, branch `feature/master-server`, after M4 `1d3d7e08`)

**Goal.** A person who found an organisation in the list (M4) can ask to join it from the app without an invite. The
organisation's administrator accepts or rejects each request in the console. An accepted request becomes a one-use invite
bound to the key of the device that asked, which only that device can redeem; the app collects it by polling. This phase
is the server side only; the app is M7.

**Scope decisions, written before any code:**
1. **Where it lives.** The store and service go in `:server:identity` (package `orgjoin`), because accepting mints an
   invite and enrolling marks the request inside the enrolment transaction. The admin routes go in `:server:admin`
   (`OrgJoinAdminRoutes.kt`, beside `OrgListingAdminRoutes.kt`). The wire (DTOs, `PATH_ORG_JOIN_REQUESTS`, the proof
   bytes and the client signer) goes in `core/hub-protocol` and `core/security`, beside the enrolment proof.
2. **The schema is its own migration component** (`orgjoin` v1). It runs on every hub, standalone included, so the
   enrolment transaction can always mark a request. `hub_invites.bound_spki_sha256` is identity migration 2 (`ADD COLUMN IF
   NOT EXISTS`, nullable).
3. **Master mode only, as an unknown route.** On a standalone hub the three public routes are not registered and the gate
   does not treat their paths as public. A caller therefore gets exactly what any unknown `/api/v1` path answers (401
   without a bearer). `docs/protocol-routes.txt` stays the standalone table; the routes a tenant adds over it go into a new
   `# [tenant]` section of `docs/master-routes.txt`, checked by a test that builds a hub with master hooks. The three admin
   routes exist on every hub and answer 404 standalone, like the M4 listing routes.
4. **The plan contradicts itself on unlisted organisations.** §9.2 says listing gates creation only, so an applicant who
   was already accepted can still collect the result. The exit list says "unlisted org → 404 on all three routes". §9.2 is
   the specific rule and the one that does not strand an accepted applicant, so: unlisted → `POST` 404; `GET` and `DELETE`
   keep working for an existing id; standalone → all three absent.
5. **Same 404 for an unknown id and a wrong token.** Both paths hash the presented token and compare in constant time
   against the stored hash, or against a fixed dummy hash when the id is unknown, then answer one body.
6. **Limits.** `HubRateLimits` gains `orgJoinCreateIp` (5/hour, keyed by the client-address hash), `orgJoinCreateDevice`
   (3/day per device id) and `orgJoinPoll` (120/hour per request id). The 500-pending cap is a `COUNT` inside the create
   transaction.
7. **The sealed invite token** uses the hub's data key (`SecretBox` from `data.key`, the same box that seals the mailbox).
   The context names the request id, so a sealed token cannot be moved to another row.
8. **Concurrency.** Accept, reject, cancel and expiry are each one `UPDATE … WHERE status = 'pending'` (accept and expiry
   on accepted: `'accepted'`) inside an immediate transaction. Exactly one wins, and the loser answers 409.
9. **Strings** come from the plan: "This invite belongs to another device.", "This device is already a member.", "A
   request from this device is already waiting.", "This organisation has too many waiting requests. Try again later."

**Five ways this goes wrong, and the guard for each:**
1. **Someone else redeems the accepted invite** (it leaks from the database or a log). Guard: the invite is bound to the
   SPKI hash and `enrollDevice` refuses another key (tested). The token is sealed at rest and never logged, and a
   log-capture test greps for it.
2. **A poll token works as a device bearer, or a bearer reaches these routes.** Guard: the token travels only in
   `X-Flash-Poll-Token`; any `Authorization` header on these routes answers 400; a gate test checks that every other
   `/api/v1` path still needs a bearer.
3. **The routes enumerate requests or members.** Guard: unknown id and wrong token give the same body through the same
   code path. The member conflict needs a valid proof for that device id's key.
4. **Spam fills the console.** Guard: the three limits at their boundaries (5 ok, 6th 429), the 500-pending cap, 14-day
   expiry and housekeeping.
5. **Accept races cancel or expiry and mints an orphan invite.** Guard: the status change and the invite insert share one
   transaction on one connection (`IdentityStore.createInvite(conn, …)`). A concurrent accept/cancel test asserts one
   winner and no invite row when cancel wins.

**Steps:** M5-1 wire (DTOs, proof bytes and signer, golden vector); M5-2 store, service, bound invites, housekeeping;
M5-3 public routes, gate prefix, limits, tenant route table; M5-4 admin routes, ConsoleScope rows, department-head 403;
M5-5 docs (protocol "Organisation join requests v1", security, OJR-01..08), M5 report, redeploy on the test server.

### M5 report (2026-12-09, branch `feature/master-server`, `6b2b8e5e`..M5-5)

**Result.** A device that found an organisation in the list can ask to join it without an invite. The request is signed
with the device key (`flash-org-join-v1`), polled and withdrawn with a poll token that is never a bearer, and decided in
the tenant console by an organisation administrator. Accepting mints a one-use invite bound to the requesting key, so a
leaked token cannot enrol anyone else. Pending requests expire after 14 days, accepted ones after 7 (their invite is
revoked), and finished ones are purged after 30. The routes exist only on a hub a master runs. Deployed to the test
server (build `ddfea65e`), where a signed request was created, polled and withdrawn through the tunnel.

| Step | Commit | What | Tests |
|---|---|---|---|
| M5-1 | `6b2b8e5e` | wire DTOs, `HubAuth.orgJoinProofBytes`, signer and verifier | golden vector; note dropped from the proof caught |
| M5-2 | `471fe381` | `OrgJoinSchema`, `OrgJoinRequests`, bound invites (`identity` v2), housekeeping sweep, `OneLineText` | `OrgJoinRequestsTest` 21; half A 826/0, half B 197/0 + import fix |
| M5-3 + M5-4 | `ddfea65e` | public routes, gate rule, three limits, daily address hash; console routes and scope; `# [tenant]` route section; smoke checks | `OrgJoinRoutesTest` 11, `AdminApiTest` +4; modules 721/0, `:server` 120/0 + 202/0 |
| M5-5 | (this commit) | docs, OJR rows, test-server redeploy | `smoke.py` 0 failures; live create/poll/withdraw |

M5-3 and M5-4 are one commit: they were verified as one tree, and the protocol and security text describes both.

**Mutations** (each run, caught, restored):
- M5-1: the note dropped from the signed bytes.
- M5-2: the bound-key check in `enroll` disabled; the poll ignoring its token.
- M5-3: the gate letting `<prefix>/<id>/<anything>` through; `GET` ignoring an `Authorization` header.

**Deviations from the explain-back.**
1. `org_join_requests` has one more column than §9.1, `proof_created_at_ms`. The replay check compares a new body with the
   stored one's signing time, so the same signed body cannot be sent twice to reset the token.
2. The one-line cleaning in `OrgDescription` moved to `foundation/text/OneLineText` and is shared with the reject reason,
   rather than copied.
3. `SqliteImport` learned `POSTGRES_ERA_COLUMNS`: a column that only Postgres-era schemas have (`bound_spki_sha256`) is
   not demanded from a 2.3 SQLite file. A 2.3 invite imports unbound, which is what it was.
4. The three applicant routes are not in `docs/protocol-routes.txt` (a standalone hub does not have them); they are a new
   `# [tenant]` section of `docs/master-routes.txt`, checked by `RouteTableContractTest`. For that,
   `MasterRouteList` moved to `:server:master`'s test fixtures.
5. The console list returns the full device id; the console view truncates it for display.
6. ERROR-959's relay flake hit the half A gate once (`shutdownKicksEverySession…`); per its procedure the class passed
   alone and both halves passed on the same tree. Recorded under ERROR-959.

**Owed:** OJR-01 and OJR-08 are PARTIAL (live through the tunnel; the rest needs a tenant administrator, MTEN-06, and the
app, M7). OJR-02..07 are host-tested only. OJR-09 needs the app (M7).

### M6 explain-back (2026-12-09, branch `feature/master-server`, after M5 `725bd9be`)

**Goal.** A hub that a master runs gets the SIMPLE console the owner asked for (D-5, D-13). Its administrators sign in with
an email and a password, and authenticator codes are optional. A lost password is fixed by an email link. A lost
authenticator is fixed by the master operator. Step-up, the approver phone, recovery codes and the key screens are gone,
and the routes enforce it, not only the menu. The organisation's first admin gets a setup link by email. Administrators
can add other admins, and can change their own email and password. The console gains Home, Join requests (the M5 API),
one-click Invite and a logo. The master sends all mail, through Angus Mail and a sealed outbox. A self-hosted FULL hub
does not change in any way.

**Scope decisions, written before any code:**
1. **The profile.** `ServerConfig.consoleProfile` (`FULL` | `SIMPLE`, env `FLASH_CONSOLE_PROFILE`, default `FULL`). A
   standalone configuration that asks for `SIMPLE` is refused when it is parsed ("SIMPLE needs a master"), and
   `HubTenantRuntimeFactory.configFor` always sets `SIMPLE`. Every branch is on this one value, at the route or the
   service, never only in the page.
2. **Routes in both profiles.** As with the M4 listing routes, the new SIMPLE routes are registered on every hub. On a
   FULL hub they answer 404, so `docs/protocol-routes.txt` stays the single table. The FULL-only routes in §10.1a answer
   404 in SIMPLE: step-up, approvals, recovery, delegation, revocation install and serial, console keys, signer and
   approver, the token setup, and `/admins/{u}/password|totp-reset|disable|enable`. `POST` and `GET /admins` exist in both
   profiles with a different body per profile. A FULL body sent to a SIMPLE hub is refused, and so is a SIMPLE body sent
   to a FULL hub. `stepUpOk` returns true in SIMPLE.
3. **Admin schema `admin` v2.** v2 adds the §10.1a DDL and two more things:
   - `last_login_at BIGINT`: §10.4 and §7.7 show "last login", and nothing records it today.
   - `admin_setup_links`, created with the §10.2 columns plus `username`. A link acts on the immutable username, and
     its email is used only to cancel older links.

   `AdminUser.totpSecret` becomes nullable; a FULL hub refuses to start if a row has none. SIMPLE passwords are 12–128
   characters; FULL keeps its 10.
4. **Links live in the hash, under one shell.** A link has the form `<public>/o/<slug>/console/#/setup/<token>`, or
   `#/reset/<token>` or `#/confirm-email/<token>`. The `/console` entry page redirects to
   `<public>/o/<slug>/console/#/login?email=<…>`. This keeps the token, and the address, out of every access log and
   Referer. That is what §10.2 wants from the fragment, without adding three shell paths with different asset depths
   (§6.1a). This deviates from the paths written in §10.2 and §10.3.
5. **The master ↔ tenant calls are keyed by the immutable username**, and by email only where the email is the input:
   - `createFirstAdmin(email)`;
   - `createLink(username, RESET)`;
   - `changeEmail(username, newEmail)`;
   - `removeTotp(username)`;
   - `unlock(username)`.

   The master reads usernames from `listAdmins`, so a concurrent email change cannot redirect an action. `AdminSummary`
   gains `email` and `lastLoginMs`. `MasterHooks` gains the §7.8 methods `queueMail`, `mailEnabled`,
   `reserveConsoleEmail`, `releaseConsoleEmail`, `setLogo`, `removeLogo` and `logo`; `None` refuses each of them.
6. **`:server:mail`** depends on `foundation` only, and uses Angus Mail **2.0.5** (Maven Central, 2025-09-23; the newest
   stable release, 2.1.0 is a milestone). It holds:
   - `MailConfig` (env, with the password file permission-checked);
   - `MailTemplates` (resources `mail/<id>.txt|.html`, HTML-escaped parameters);
   - `MailOutbox` with its own migration component `mail` v1 creating `master_mail_outbox`, so `mail` never depends on
     `master`. Only `master_org_logos` is `master` v2. This deviates from M3's "both as `master` v2";
   - a `MailTransport` seam with one real implementation over Angus. STARTTLS is required, the server identity is always
     checked, and the timeouts are 10 s and 20 s;
   - the worker (every 10 s, at most 5 sends a second, retries after 1/5/15/60/240 minutes, a 5xx fails at once, the
     parameters are wiped after sending, 30-day purge) and the `mail.send` probe.

   With no `FLASH_SMTP_HOST`, mail is off. Every flow that would email then shows `mail_unavailable` and the link,
   except a self-service email change, which needs the inbox and is refused.
7. **First admin.** The master's create form gains the first admin's email. Step `ADMIN` does the following, in order:
   - reserves the email in `master_console_logins`;
   - calls `createFirstAdmin`;
   - queues `admin_welcome`;
   - shows the link once (`m_org_created`).

   An active organisation that has no admin yet (both test organisations) gets the same action on its detail page.
   The M3 setup-code view is removed with the token flow in SIMPLE.
8. **Logos** are processed in `:server:admin` (`LogoImage`, the §10.7 order, two decodes at once, a 1 MiB cap applied
   while reading the multipart part). They are stored through `MasterHooks.setLogo` into `master_org_logos`. The listing
   entry's `logoSha256` is filled in and signed. `GET /api/v1/orgs/{slug}/logo` goes on the front door. `HubInfo` gains
   `logoSha256` and `GET /api/v1/hub/logo` (bearer), both in master mode only.
9. **New strings** that §10.5 and §10.5a lack are added to those tables in the same commit, never invented in code:
   - the create form's email field;
   - the "add the first admin" action;
   - the Mail page labels;
   - the nav labels;
   - the account and authenticator labels.

**Seven ways this goes wrong, and the guard for each:**
1. **SIMPLE leaks into FULL** (a FULL hub loses step-up). Guard: every row of §10.1 and every `StepUpActions` route is
   tested in both profiles, mutation-checked both ways. The FULL tests that exist today run unmodified.
2. **A removed FULL route stays reachable in SIMPLE.** Guard: one test calls every FULL-only route on a SIMPLE hub and
   expects 404.
3. **Forgot password reveals which addresses have accounts.** Guard: one code path does the same hashing for a known and
   an unknown address, and a test checks that both give the same status and body. The limits still answer 202.
4. **A reset link takes over an account.** Guard: one use only, 60 minutes, a constant-time hash comparison, TOTP
   untouched, every session ended, and `password_changed` sent. Each of these is a test.
5. **Mail loses or leaks a link.** Guard: the parameters are sealed (a context per `mail_uuid`) and wiped after sending.
   A log-capture test greps for the token. Retry and fail behaviour runs against a fake transport, and STARTTLS against a
   real Angus session to a test SMTP socket: one test sends, one refuses a server that offers no STARTTLS, one refuses a
   certificate for the wrong name.
6. **A logo is a decompression bomb or carries location data.** Guard: the dimensions are read before decoding (a
   20000×20000 PNG is refused), the 1 MiB cap is applied while reading, at most two decodes run at once, and the image is
   redrawn onto a fresh ARGB image. A JPEG with EXIF GPS is tested.
7. **The master's email index drifts from the tenants.** Guard: reserve, then commit, then release in a `finally`. The
   reconcile job runs at start and hourly, and its test kills the flow between the two steps.

**Steps:**
- **M6-1:** profile and `admin` v2. The SIMPLE identity, email login, optional TOTP, removal of the FULL-only routes, and
  the two-profile tests.
- **M6-2:** `:server:mail` (Angus, templates, outbox, worker, probe), with the `queueMail` and `mailEnabled` hooks.
- **M6-3:**
  - the links and their public routes (`forgot`, `reset`, `email/confirm`, `setup/complete-link`);
  - the admins and account routes;
  - the console-email hooks and `TenantAdminPort`;
  - step `ADMIN`;
  - the master admin actions and the Mail API;
  - the reconcile job;
  - the `/console` entry page.
- **M6-4:** logos, end to end on the server.
- **M6-5:** the SIMPLE console pages and the master console additions, with Node tests per profile and screenshots at
  1440, 768 and 390 px.
- **M6-6:** docs (protocol, routes, security, ADR-399 version, probes, `CONS`/`MAIL`/`LOGO` rows), the M6 report, and
  the test-server deployment.

### M6 report (2026-12-09, branch `feature/master-server`, `11a7672e`..M6-6)

**Result.** A hub that a master runs serves the SIMPLE console. Its administrators sign in with an email and a password,
and authenticator codes are optional. Setup, reset and email-change links are one-time and arrive by email from the
master's sealed outbox, or are shown once while mail is off. Step-up, the approver phone, recovery codes and the key screens
are gone, and the routes enforce it (404), not only the menu. The console has Home, Join requests (M5), one-click Invite, and
Settings with the listing, the logo, the admins and the person's own account. The master operator can add an
organisation's first admin, send a password reset, change an admin's email, remove an authenticator and unlock, and has a
Mail page. A self-hosted FULL hub is unchanged: the same navigation, pages and step-up, which the Node tests check.

| Step | Commit | What | Tests |
|---|---|---|---|
| M6-1 | `11a7672e` | profile FULL/SIMPLE, SIMPLE admin identity (`admin` v2), FULL-only routes 404 | two-profile `AdminApiTest` |
| M6-2 | `9e27f3ec` | `:server:mail`: Angus Mail, templates, sealed outbox, worker, `mail.send` | `MailOutboxTest`, `MailTemplatesTest`, `AngusMailTransportTest` |
| M6-3a | `4f7de3b2` | links, forgot password, SIMPLE admins and account routes, console-email hooks | `SimpleConsoleLinksTest`, `AdminApiTest` |
| M6-3b + M6-4 | `c477d74e` | master admin actions and Mail API, reconcile job, `/console` entry; logos end to end | `MasterConsoleWebTest`, `ConsoleEntryTest`, `LogoImageTest`; half A 1,085/0, half B 203/0 |
| M6-5 + M6-6 | (this commit) | SIMPLE console pages, master admin actions and Mail page, `waitingToJoin`; docs, backlog, redeploy | admin UI Node 141/141, master UI Node 23/23; half A 1,087/0, half B 203/0 |

**Mutations** (each run, caught, restored): M6-1..M6-4 are listed in `logs/progress.md`. M6-5: `guarded` bypass in FULL;
a department head opening Join requests; a static import of `security.js`; the password minimum; the invite default; a
plan sentence changed in `en.js`; the logo size limit; the department-head scope and the expiry filter of `waitingToJoin`;
Remove authenticator always offered; Retry now on failed rows; the logo 404 treated as an error; `src` allowed on any tag;
no blob read; `people` put back as a navigation id.

**Deviations:** ADR-399 "Built (M6-2)" to "Built (M6-5)". The ones a reader of §10 would trip over: `waitingToJoin` is new in
the overview; group join requests have no SIMPLE menu item (Home links to them); confirm-email waits for a click; the test
email goes to a typed address; `dom.js` takes `src` on an `<img>` with a `blob:` URL only.

**Found by rendering, before commit (ERROR-1141):** four defects that the unit tests passed. The consoles were rendered
in headless Chrome against a stub API at 1440, 768 and 390 px, light and dark
(`docs/testing/measurements/2026-12-09-cons/`, `tools/console-shots/`). That is a layout check, not a server check.

**Test server (2026-12-10):** deployed with backups (`docs/deploy/MASTER-SERVER-DEPLOYMENT.md` "M6"). The smoke found
ERROR-1142, two front-door defects present since M3: `/o/<slug>/console/` redirected to itself, and request bodies lost
their declared length. Both were fixed in the next commit, the build was redeployed, and `smoke.py` then gave 0 failures,
including a first admin set up by link, email sign-in and a logo round trip through the tunnel.

**Owed:** a real email for every §10.6.2 template (M8, needs OD-6's SMTP), and `CONS-01..14`, `MAIL-01..08` and
`LOGO-01..04` in a browser on the test server and with the app (M7).

### M7 explain-back (2026-12-10, branch `feature/master-server`, after M6 `a9d032b6`)

**Goal.** A device that belongs to no organisation can find one in the master's signed list and ask to join it. The
request waits, survives a restart and is polled. When the organisation's admin accepts, the device enrols through the
existing `EnterpriseHub.enroll`, with no second enrolment path. Invite links keep working, and a build without a master
shows no list at all. Android and desktop share one client (`:core:enterprise`) and one UI (`:ui:chat`).

**Scope decisions, written before any code:**
1. **Build configuration.** `build-logic` gains `FlashMasterConfig`, used by both apps, so the rule is written once:
   - the URL is empty or `https://host[:port]` with no path, query or trailing slash;
   - the key is empty or Base64 of a P-256 SPKI (parsed with `KeyFactory` and the curve's 256-bit field checked);
   - both are empty or both are set.

   Android gets `BuildConfig.MASTER_URL` / `MASTER_LISTING_SPKI` (pattern `app/build.gradle.kts:44-45`). Desktop gets a
   generated resource `flash-master.properties` (the `generateThirdPartyNotices` pattern), read once at start.
2. **Override, debug only (deviation).** There is no developer section in Settings. The override is a row
   "Organisation list server" in Enterprise & Organization, shown only when the Android build is debuggable. It is stored in
   DataStore, and `MasterEndpoint.resolve(builtIn, override, allowOverride)` is pure and tested: a release build ignores a
   stored override. Desktop has no debug build type, so it has no override; a test build sets `-PflashMasterUrl`.
3. **Client code** in `core/enterprise/.../orgs/`. All calls are unauthenticated and go through `HubRestExecutor` with no
   bearer and no pinned hub, so `HubUrlPolicy` still refuses cleartext:
   - `MasterDirectoryClient`: `search(q, cursor)`, `get(slug)`, `logo(entry)`. An entry is kept only when all of these hold,
     otherwise it is dropped with probe `master.list.reject reason=`:
     - `OrgListingEntryDto.verify` passes under the built-in key;
     - `hubUrl` equals `<MASTER_URL>/o/<slug>` exactly;
     - `|now − issuedAtMs| ≤ 24 h`.

     The logo is used only when its SHA-256 equals the signed `logoSha256`.
   - `OrgJoinRequestClient`: `create`, `status` and `cancel` (§9.2). The poll token goes in `X-Flash-Poll-Token`, never in
     `Authorization`.
   - `OrgLogoCache`: on disk, keyed by hash, at most 200 files, LRU through an access-order index.
   - `OrgOnboarding`: built by each host; holds the above, the flow and the poll loop.
4. **`PendingOrgJoinStore` is sealed (deviation, stronger than written).** §11.2 says "same protection as
   `EnterpriseTrustStore`", but that store is plain `SharedPreferences` / a plain properties file. The poll token is a
   secret, so the record is sealed the way the hub sealing key is:
   - Android: `KeystoreSecretSealer` with its own alias and its own preferences file, excluded from backup;
   - desktop: `IdentityKeyVault` (DPAPI on Windows) into an owner-only file.

   A record that cannot be opened is treated as none and removed (probe `org.join.store result=unreadable`).
5. **`OrgJoinFlow`** is a state machine with an injected clock, enrol function and stores. Its states are those of
   §11.2. Three details:
   - The enrol token is never stored. After a failed enrolment the next poll still answers `accepted` with the token, so
     the retry needs nothing else.
   - Server status `cancelled`, `expired` or `enrolled`, and a 404 (unknown id, or a request purged by expiry), all
     clear the record.
   - Network failures stay in Pending. A 429 waits for `max(5 min, Retry-After)`, capped at 1 h.

   Poll cadence:
   - 20 s while a screen shows the pending state, otherwise 60 s while the app runs (Android and desktop);
   - in the Android background, WorkManager `org-join-poll` (15 min, network required), enqueued while a record exists
     and cancelled when it is cleared. This is the app's first `cancelUniqueWork`.
6. **Notifications (addition).** §11.2 notifies only on acceptance. A rejection or an expiry that happens while the app is
   in the background would otherwise vanish without a word. Both are notified with the strings §11.4 already has
   (`ojr_rejected`, `ojr_expired`). The last outcome also stays on the Settings card until the user dismisses it.
7. **UI** (`ui/chat/.../orgs/`, UI-080, `docs/ui/org-onboarding.md` DESIGNED first):
   - `FlashOrgChooserScreen`, `FlashOrgListScreen`, `FlashOrgJoinSheet` and `FlashOrgPendingCard`, with a slim variant
     as the chat-list banner;
   - pure decisions in `FlashOrgJoinMath`;
   - the logo is a new 40 dp tile with 10 dp corners. `FlashAvatar` is always a circle, so the tile uses
     `flashAvatarColorsFor` for the initial-letter fallback.

   The chooser is a full-screen layer after the splash, using `splashSettled` on Android and the gate on desktop.
   `org_chooser_seen` lives in DataStore and in `DesktopSettings`.
8. **Strings.** `FlashOrgJoinCopy.BY_ID` holds the §11.4 table. A test reads §11.4 from this file (the `MasterStringsTest`
   pattern). Strings the table lacks are added to it in the same commit, for example the Settings row, the
   override row, the name check and the accessibility labels.
9. **One organisation at a time (D-2).** While credentials exist, the sheet's button is disabled and shows
   `ojr_already_in_org` and **Leave <org>**, which runs the existing unenrol confirmation. When an invite link arrives
   while a request is pending, `ojr_pending_vs_invite` is asked first. **Use invite link** cancels the request (DELETE)
   before enrolling, and **Keep waiting** drops the link.
10. **Tests.**
    - The clients run against `FakeHub`, which gains query, headers and binary bodies. The cases are those of the §11.4
      exit, plus a cleartext refusal and a poll token that never goes in `Authorization`.
    - The flow: every transition, restart in Pending, 429 backoff, the D-2 guard and the cadence.
    - The stores: a round trip, and an unreadable record.
    - Strings against the plan.
    - The math, and source-wiring tests for both hosts.
    - An opt-in desktop render test (the `FlashHubWorkspaceRenderTest` pattern).

    Mutation checks on the signature drop, the hubUrl equality, the freshness window and the D-2 guard.

**Out of scope:** device runs (OJR-09..16, M8), a real master in the release build (M9, OD-3).

### M7 report (2026-12-10, branch `feature/master-server`, after `a9d032b6`)

**Result.** A device in no organisation can find one in the master's signed list and ask to join, on Android and on the
desktop, through one client (`:core:enterprise` `orgs/`) and one UI (`:ui:chat` `orgs/`, UI-080). The request is kept sealed
across restarts and polled (20 s on screen, 60 s while the app runs, 15 min in the Android background). On acceptance the device
enrols through the existing `EnterpriseHub.enroll`. A rejection, an expiry and an acceptance are notified. An invite link that
arrives while a request waits asks first. A build with no master shows no list and no chooser. Nothing on the wire changed
except two shared constants (`OrgJoinDtos.CONFLICT_ALREADY_MEMBER` / `CONFLICT_ALREADY_WAITING`), which the server routes now use.

| Part | Files | Tests |
|---|---|---|
| Build config | `build-logic` `FlashMasterConfig` (+ `FlashMasterPropertiesTask`), `app/` and `desktop/build.gradle.kts` | OJR-18 (build-logic has no test source set; checked by hand, see below) |
| Client | `MasterEndpoint`, `OrgRest`, `MasterDirectoryClient`, `OrgJoinRequestClient`, `PendingOrgJoin`, `OrgJoinFlow`, `OrgLogoCache`, `OrgOnboarding`; `AndroidPendingOrgJoinStore`, `FilePendingOrgJoinStore` | `MasterDirectoryClientTest` 11, `OrgJoinRequestClientTest` 6, `OrgJoinFlowTest` 17, `OrgLogoCacheTest` 5, `MasterEndpointTest` 4, the two store tests 2 + 2 |
| UI | `FlashOrgJoinCopy` (generated from §11.4), `FlashOrgJoinMath`, `FlashOrgListController`, `FlashOrgOnboardingController`, the chooser, list, sheet, card, banner, invite dialog, override dialog and `FlashOrgOnboardingLayer`; Settings rows and the chat-list banner | `FlashOrgJoinCopyTest` 2, `FlashOrgJoinMathTest` 8, `FlashOrgListControllerTest` 4, a Settings search test |
| Android host | `MainActivity` (`FlashShell`), `DiscoveryEngineHolder`, `AppEngine`, `OrgJoinPollWorker`, `FlashNotificationManager` (channel "Organisation"), `FlashSettingsDataStore.orgChooserSeen` | `OrgJoinHostWiringTest` 4, `FlashSettingsDataStoreTest` +1 |
| Desktop host | `DesktopMasterConfig`, `DesktopEngine`, `DesktopShell`, `DesktopMain`, `DesktopNotificationManager`, `DesktopSettings.orgChooserSeen` | `DesktopOrgJoinWiringTest` 5, `DesktopSettingsStoreTest` +1 |

**Mutations** (each run, caught, restored): the signature check (3 `MasterDirectoryClientTest` failures), the `hubUrl`
equality, the freshness window (`abs` removed), the D-2 guard, the 429 backoff, the desktop property key name, and the Android
invite gate.

**Deviations from the explain-back:**
- Decision 2: the Android override is stored in the `flash_hub_settings` preferences beside the other hub settings, not in
  DataStore. It is read once at engine start, before any DataStore flow is collected, and `MasterEndpoint.resolve` still
  ignores it in a release build.
- `OrgOnboarding.logoFile(slug, sha)` returns the verified cached file's path instead of bytes, so the UI decodes from disk
  through the existing `rememberFlashImageDecoder` and nothing large sits in memory.
- The waiting card sits inside Settings → Enterprise & Organization, at the top; the banner sits under the chat list's top bar
  (hidden in Archived, search and selection) and opens Settings.
- The "invite while waiting" question lives in the shared `FlashOrgOnboardingController` (`admitInvite`), so both hosts ask it
  through one rule. On the desktop **Use invite link** reopens the invite dialog with the link, after the request is cancelled.
- The desktop's waiting card and banner live in their panes, not the shell root (ERROR-1143); "Sent X ago" ticks once a
  minute and only while a request waits.
- No unit test drives `FlashOrgOnboardingController` itself: `:ui:chat` tests have no HTTP mock, so its decisions live in the
  tested `FlashOrgJoinMath` and `OrgJoinFlow`, and the hosts are covered by the wiring tests.
- No desktop render test was added; the screens are checked on devices (OJR-16) instead.

**Gate** (one worker per run, memory): `:core:enterprise` jvm 379/0 and Android host 248/0 (45 org tests on each); `:core:hub-protocol`
149/0; `:core:persistence` Android host 67/0; `:ui:chat` jvm 1,147/0 and Android host 1,068/0; `:app:testDebugUnitTest`
243/0; `:app:assembleDebug`; `:app:lintDebug` 0 errors, 195 warnings, 1 hint; `:desktop:jvmTest` 390, 0 failures, 3
pre-existing skips; `:server:identity` 69/0, `:server:admin` 220/0, `:server` 325/0. OJR-18 by hand: an only-URL build, an
`http://` URL, a URL with a path and a key that is not an EC SPKI each fail naming the property; a valid pair writes
`url=`/`listingSpki=`, and no values writes both empty. The gate found ERROR-1143 (a `StateFlow.value` read in composition,
and three collectors plus a ticking clock in the desktop root), fixed before commit.

**Owed:** OJR-09..18 on the owner's devices against the test master (M8).

### M8 explain-back (2026-12-10, branch `feature/master-server`, after M7 `10010a03`)

**Goal.** Make the test master ready for the owner's device session and leave nothing that needs only a host undone: the
renewal command §12.3 names, the load harness of §12.4 and its first numbers, and the backup runbook and drill of §12.5. The
device session itself (§12.3's test list) needs the owner, the V760, the Infinix and the Windows desktop.

**Scope decisions, written before any code:**
1. **"Debug builds of the server only."** The server has no build types; one `installDist` is deployed everywhere. A Gradle
   property `-PflashServerDebugCommands=true` writes `flash-server-build.properties` (`debugCommands=true`) into the runtime's
   resources; without it the file says `false`. `master-debug-renew` reads it first and refuses with exit 2 and
   `master-debug-renew exists only in a debug build of the server` otherwise. The test server is built with the property; M9
   must not be (written into §13).
2. **`master-debug-renew --org <slug>`** renews that organisation's delegation now, as the daily renewer would if its
   delegation were within 30 days of its end: serial + 1, valid 90 days from now, same device limit, audited
   `org.delegation.renew` by actor `debug-cli`. The renewer gains `renew(org)`; `renewDue()` calls the same function, so there
   is one issue path. The running tenant hub picks the new file up by its modification time (`HubServices`), so devices see
   the new serial without a restart. Refused for an unknown slug (exit 1) and for an organisation that is neither active nor
   suspended (exit 1), with the reason printed.
3. **Load harness** `server/src/test/.../MasterLoadTest.kt`, JUnit tag `load`, excluded from `test` unless `-PincludeLoad`.
   It starts a real `MasterServer` on the test Postgres (the M3 exit test's setup), creates N organisations (system property
   `flash.load.tenants`, default 50), and reports one line per measure:
   - heap used and committed, non-heap committed and the process's resident size where the OS exposes it (Linux
     `/proc/self/status`; on Windows the JVM numbers only, said so in the result);
   - threads before and after (ThreadMXBean), and per organisation;
   - PostgreSQL connections (`pg_stat_activity`);
   - p50/p95/max of `GET /o/<slug>/api/v1/hub` across organisations at 20 requests/s for 30 s;
   - relay connect of 200 simulated devices (`E2eDevice`, enrolled with invites), time to all connected.

   It asserts only that every request and every connect succeeded: the numbers are measurements, recorded as an EXP entry,
   not pass marks. A PC run is labelled as such; the owner's server is the run that decides (§12.4).
4. **Backups** in `docs/deploy/MASTER-SERVER-DEPLOYMENT.md`: a `backup.sh` in `tools/master-test-server/` that writes
   `pg_dumpall --globals-only`, `pg_dump -Fc` of `flash_master` and every `flash_org_*`, and a tar of the data directory into
   `~/flash-master/backups/<UTC>/`, with a checksum list; `restore-drill.sh` restores one backup into a **separate** compose
   project (`flash-master-drill`, its own volume and port, no tunnel) and checks that the master starts and lists the same
   organisations. The drill runs once on `myserver` (the only machine available; the plan's "fresh machine" is recorded as not
   met) and is removed afterwards. Secrets stay on the server; the KEK's location is named, never copied.
5. **§13 correction.** §13 names a `flashMasterHost` property, which §6.2 decided not to add (M7 built none). §13 is corrected.

**Tests:** `MasterDebugRenewTest` (refused without the flag; renews with it; serial and validity; audit row; unknown slug;
setting-up organisation), the build property's two outputs by hand, and the harness run once.

**Out of scope:** the device session, real email (OD-6), production (M9, OD-3).

### M8 report (2026-12-10, branch `feature/master-server`, `1cb19679`..`c645359f` plus this record)

**Status: the host and test-server half of M8 is DONE; the device session (§12.3's list) is owed and needs the owner.**

**Built:**
- `1cb19679` `master-debug-renew --data <dir> --org <slug>` (decisions 1-2): `DelegationRenewer.renew(org, actor)` is the one
  issue path (`renewDue()` calls it); `MasterCommands.debugRenew` prints the outcome; `ServerBuildFlags` reads the
  `flash-server-build.properties` resource that `-PflashServerDebugCommands=true` writes (`true`/`false`; any other value
  fails the build naming the property).
- `46b7a59f` the load harness (decision 3): `MasterE2e` is the master + organisation-admin harness the two-organisation e2e
  test had inline; `MasterLoadTest` uses it; `-PincludeLoad` (with `-PloadTenants`, `-PloadDevices`, `-PloadXmx`, a 30-minute
  timeout). EXP-150 holds the PC numbers.
- `c645359f` (+ two fixes in this record) `backup.sh` and `restore-drill.sh` (decision 4) and the "Backups" section of
  `docs/deploy/MASTER-SERVER-DEPLOYMENT.md`.

**Tests:** `DelegationRenewerTest` +2 (renews now whatever the end date, one organisation only, audit actor; unknown, deleted
and provisioning refused, nothing issued), `MasterCliTest` +2 (refused without the flag before the database opens, `--org`
and `--data` required, no key exit 1; the packaged flag is `false`; an unknown organisation exits 1 with the sentence). Both
mutation-checked (the flag gate and the status gate, each caught by one test; sources restored). The build property by hand:
`true`, unset (`false`) and `yes` (build fails). `MasterTwoOrganisationsE2eTest` after the harness extraction: 2/2.

**Deviations from the explain-back:**
- No JUnit `load` tag: the server's tests are JUnit 4 (kotlin.test). The exclusion is `filter.excludeTestsMatching("*LoadTest")`
  unless `-PincludeLoad`, which gives the same switch.
- Decision 2 said a deleted organisation is refused because of its status; `orgBySlug` does not return a deleted organisation
  (its slug stays permanently reserved in `master_orgs` — ADR-395 amendment 2026-12-12 — because apps pin `hubUrl` + root
  fingerprint), so `master-debug-renew` refuses it as unknown. The test says so.
- The harness sends `X-Forwarded-For` through a trusted loopback proxy: from one address the hub-info route answers 429 after a
  burst of 30 (`HubRateLimits.auth`), which is the limit working, not load.
- Devices connect 16 at a time. 200 at once deadlocked the test JVM (all 64 IO threads blocked in Ktor's client
  `generateNonceBlocking`, whose producer needs an IO thread). Found by a thread dump after the first run hung for over an
  hour; a harness limit, not the master's (devices are separate processes).
- EXP-150, not EXP-148: EXP-148 and EXP-149 are already named by `ENCODE-ONCE-PLAN.md` (`SHENC-01`/`06`).
- `backup.sh` leaves `master.kek` out and records its SHA-256 instead (the explain-back said "named, never copied"); the drill
  mounts the live key read-only and also checks that the master refuses to start without it (MTEN-13's second half).

**Test server (2026-12-10):** deployed with a backup first (`docs/deploy/MASTER-SERVER-DEPLOYMENT.md` "M8"). The first
backup and the first drill each found one script defect (archive mode 644; drill `pgdata` not enterable by PostgreSQL), both
fixed and rerun: **drill PASSED**. The renewal ran live: serial 2, reloaded by the running hub in 36 s. Smoke 0 failures.

**Owed (device session with the owner):** MTEN-10, MTEN-11 (a device stays connected through a renewal), MTEN-12, MTEN-06,
OJR-09..18, CONS, MAIL, LOGO, MDIR, PGSQL-02/03 on a copy; MTEN-14 on the owner's server; MTEN-13 on a fresh machine.
M9 stays blocked on OD-3 and on the owner's M8 sign-off.

Owner answers 2026-12-10, after the host and test-server half of M8: the device session **later**; mail **stays off** (OD-6 open,
MAIL-01..08 owed); M9 **not yet** (OD-3 open, no M8 sign-off). Nothing is deployed outside the test server.

### Plan review 2026-12-07 (independent reviewer; fixed in this plan)
Blockers fixed: all write transactions take the advisory lock (§5.3); tenant ports are fixed loopback pairs, not port 0 (§7.6). Majors fixed: `MasterHooks`/`TenantAdminPort` contract and the cross-database rules (§7.8); path-scoped cookies, hash-router links, relative assets (§6.1a); invite links stay at the master root (§6.2); public join routes and `X-Flash-Poll-Token` (§9.2); M2b-0 contract extraction and the measured import graph (§6b); pool sizes, `max_connections`, PG16 `GRANT … WITH SET` (§7.2, §7.5); SIMPLE admin identity, routes and the per-route step-up table (§10.1a); delegation test by canonical bytes, `max_devices` reissue, first delegation (§7.5); `createInvite(conn, …)` (§9.3); listing gates only POST (§9.2); forwarded proto and management paths (§7.6); nullable canonical encoding, spki hash, mail UUID, `SecretBox` reuse (§7.3, §7.4, §8.1, §9.1); JDK HTTP client (§7.6). Minors fixed: SQL mapping additions, file list and counts, component names, driver name, CLI, rate-limit buckets, routes file regeneration, Node test path, master console strings, session revocation on email change.
