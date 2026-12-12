# M0 inventory — master server (Stream M, Phase M0)

**Date:** 2026-12-07. **Branch:** `feature/master-server`, base `87451bca`. **Plan:** `docs/plans/MASTER-MULTITENANT-PLAN.md` §4.
**Method:**
- Every table was produced by reading the source, not from memory. Five read-only agents worked in parallel, and the import graph was built by `server-import-graph.py`.
- The plan author spot-checked at least four rows of every part against the source before the commit. The checked rows are listed in §0.3.
- No product code was changed. Nothing was built.

**Contents:**
- §0 the findings that change the plan;
- Part A–C, Table 1: the SQL inventory, one part per group of files;
- Part D: Table 2, process singletons, and Table 4, the relay handshake check;
- Part E: Table 3, URL builders;
- Part F: Table 5, the package import graph.

The plan's table numbering is kept.

## 0. Findings that change the plan

### 0.1 Totals (measured)

| | Part A (directory, join links, identity) | Part B (announcements, files, admin) | Part C (mailbox, audit, revocations, storage, data key) | Total |
|---|---|---|---|---|
| SQL statements | 170 | 146 | 122 | **438** |
| `INSERT OR IGNORE` / `INSERT OR REPLACE` | 6 / 1 | 3 / 1 | 3 / 3 | 12 / 5 |
| `rowid` statements | 5 | 5 (FTS link) | 1 | 11 |
| SQLite triggers | 2 | 3 (FTS, dropped) | 3 | 8 |
| `? IS NULL` sites needing a cast | 0 | 2 | 0 | 2 |
| `catch` that inspects SQLite error codes | 0 | 0 | 0 | 0 |
| `catch` around SQL **inside** a transaction | 0 | 1 (FTS probe in the announcements migration; deleted by the baseline) | 0 | 1 |

Transaction entry points:
- `immediate`: 29 call sites, and one of them (`OrganizationDirectory.persist`) has 31 callers;
- `withTransaction`: 12;
- `ioTransaction`: 6;
- `Migrator.applyStep`: its own `BEGIN IMMEDIATE`.

All of them run `BEGIN IMMEDIATE` on SQLite today (Part C §storage).

Migration components:
- `admin` 4, `audit` 2, `announcements` 2, `group_join_links` 2, `directory` 6, `files` 1, `identity` 5, `mailbox` 4;
- **`mailbox_group_authorization` 1**, which the plan did not list;
- the legacy tables `device_registry` and `audit_log` (`ServerDatabase.kt:219,232`).

### 0.2 Plan changes made in the same commit (each with the part that found it)

**M1 (Postgres):**
1. **Writes outside transactions also take the lock.** About 23 single-statement writes run through `withConnection` in autocommit. Examples: the `INSERT OR REPLACE` of `directory_state` in `OrganizationDirectory.load` (`:1778`), and writes in `AdminAuthService` (Part B S-X2, Part A S-A5). §5.3 now says: every write, in or out of a transaction, takes the advisory lock. `Migrator.applyStep` is a fourth entry point and takes it too (Part C).
2. **Lock timeout.** A nested write transaction on a second connection would wait forever on the advisory lock, where SQLite gave up after `busy_timeout=5000`. So every connection sets `lock_timeout = '5s'`, and a test proves a nested writer fails instead of hanging (Part C).
3. **The mailbox cursor depends on the global write lock.** `seq` order equals commit order only because writes are serialised. The ADR-394 lock must never be narrowed for enqueue without a new design (Part C, recorded in ADR-394).
4. **New §5.4 rows:**
   - SQLite triggers become plpgsql trigger functions, created with `CREATE OR REPLACE FUNCTION`, then `DROP TRIGGER IF EXISTS` + `CREATE TRIGGER`. Postgres has no `CREATE TRIGGER IF NOT EXISTS`. There are 5 kept triggers: 2 sealing-key triggers in identity, 3 in mailbox and group authorisation. The FTS triggers disappear.
   - `GLOB` (`HubDataKey.kt:37`) becomes a case-sensitive `LIKE` with escaping, never `ILIKE`.
   - `CAST(x AS INTEGER)` becomes `CAST(x AS BIGINT)` (`AnnouncementStore.kt:796`).
   - `INTEGER PRIMARY KEY` without `AUTOINCREMENT` becomes `BIGINT PRIMARY KEY` (3 sites, Part A S-A2).
   - `SUM(bigint)` returns `NUMERIC`: cast it back, `CAST(SUM(x) AS BIGINT)`.
   - A column probe by catching a failed query (`OrganizationDirectory.kt:1708,1712`) is deleted, because the Postgres baseline always has the column.
   - Text ordering used for paging gets `COLLATE "C"`, so the order stays byte order as in SQLite.
5. **Search:** a query that is empty after cleaning returns **an empty result**, as today (`AnnouncementStore.kt:593`), not the `ILIKE` fallback the §5.4 FTS row had said. M1 changes no behaviour. FTS5's accent folding and its operator words are a known difference; a test fixes the expected results for an accented query and for the words AND, OR and NOT.
6. **The importer:**
   - copies `rowid` into the new `row_seq` columns;
   - then calls `setval` on every identity sequence after copying explicit ids;
   - imports `mailbox_group_authorization`.
7. **`audit_log` and the writes to `device_registry` are dead in production.** Only `ServerDatabaseTest` writes them, while `MailboxStore.kt:98` still reads `device_registry`. They are ported unchanged in the `legacy` component, and not removed in M1 (a pure port). Removing them is a later clean-up with its own ADR.
8. `AdminAuthService` defaults to `ServerDatabase.inMemory()`, and `FlashServerEngine.kt:93` relies on that default. M1 removes the in-memory default, so every caller passes the hub's database (Part B S-B1).
9. `HubServices.kt:226` and `Main.kt:171` build the SQLite URL. Both switch in M1.

**M2 (base path):**
10. **The front door strips `/o/<slug>` before forwarding.** `HubApiGate.admit` only gates paths that start with `/api/v1` (`ApiGate.kt:51`), so an unstripped prefix would skip the gate. A test sends `/o/acme/api/v1/directory` without a bearer through the front door and expects 401. A second test proves a hub never receives a path that starts with `/o/` (Part D).
11. **The console's CSP contains `base-uri 'none'`** (`AdminConsoleWeb.kt:38`), so the planned `<base href>` cannot be used. Instead, `index.html` uses relative asset paths and gets `data-base` injected by a render step. The file is served today as a static asset with an ETag over its bytes, so the render step computes the ETag over the rendered output. The CSP stays as it is (Part E).
12. **Console redirects** (`/admin` → `/admin/`, `LEGACY_REDIRECTS`, `AdminConsoleWeb.kt:193-223`) and `setupUrlFor` (`HubServices.kt:80`) are built from the base path. The enrol landing page's `/enroll-assets/...` links (`EnrollLandingPage.kt:46,50`) become relative.
13. **Browser storage on the shared origin:** the step-up key IndexedDB database `flash-hub-console` (`stepup-key.js:8`) is prefixed by slug like the local storage key `flash.hub.theme`. In SIMPLE mode it is unused, but a FULL standalone console behind a proxy keeps working.
14. **Hub group invite links:** `RealFlashChatRepository.kt:2602-2604` wraps with `baseUrl(hubUrl)`, which keeps `/o/<slug>`, so `InviteAppLink.wrap` refuses it and the user silently gets a bare `flash://g/2/` link. The fix is to wrap with the authority host only, like enrol invites (§6.2).
    - A token is always resolved against the device's own hub, and a device belongs to one organisation (D-2), so another organisation's token fails as "not found" and never reaches the wrong organisation.
    - The friendlier "this invite belongs to a different Hub" check (`:2614-2622`) compares hosts, so it can't distinguish two organisations on one master; that message is lost there.
15. **Reserved slugs and relay URL parsing:** `HubUrlPolicy.baseUrl` cuts at the first `/flash-relay` (`HubUrlPolicy.kt:85`), and `normalizeRelayUrl` uses `endsWith` (`KtorRelayTransport.kt:385`). So only a **trailing** `/flash-relay` is stripped. The plan's reserved slug list gains `flash-relay`, `metrics` and `enroll-assets` (§2), with a test for each.

**M3 (tenant runtimes):**
16. **The only shared state that collides between hubs in one JVM:** the file-level `lookupMissLimiters` map (`directory/DirectoryRoutes.kt:632`, cleared at 20 000 entries across every hub). It becomes an instance built in `HubServices.build` and passed to `directoryRoutes`, with a two-tenant test (Part D).
17. **The front door sets `X-Forwarded-For`, and each tenant trusts loopback** (tenant config `trustedProxies = [127.0.0.1/32, ::1/128]`, already in §7.6). Without this, all devices of an organisation share one 100-socket cap and one per-IP limit (Part D).
18. **The plan's `allowInsecure = true` for tenants would also turn off `requireHttpsInvites`** (`HubServices.kt:363`). Instead, a separate `ServerConfig.requireHttpsInvites` is added (default `!allowInsecure`, so standalone is unchanged), and tenants set it to `true`: they serve plain HTTP on loopback, but their `externalUrl` is HTTPS. A test asserts that a tenant cannot create an `http://` invite.
19. **Tenants pass `printSetupTokenToConsole = false`** (`FlashServerEngine.kt:93`).
20. **Shared resources that are benign but must be measured in M8:**
    - all tenants use the JVM's `Dispatchers.IO`;
    - `/metrics` and `/health/detail` report JVM-wide heap and one disk, so `disk_pressure` fires in every tenant at once.

    The 50-organisation load test in M8 watches IO dispatcher queueing. If one tenant starves the others, M3 gets a per-tenant `limitedParallelism`.

**M2b (modules):**
21. **The import graph is one cycle across 13 packages, not only `auth`/`directory`/`relay`** (Part F). Eleven edges remain after the planned M2b-0 moves. §6b.2 now lists:
    - the extra foundation moves: `SecureFiles`, `TrustedProxies`, `ServerVersion`, `canonicalPath`, `BaselineHeaders`;
    - the move of `EnrollLandingPage` to `invites`;
    - four narrow interfaces: `DepartmentTransition`, `DeviceDirectory`, `SessionKicker` and `AnnouncementBroadcaster`.

**Relay (§4 item 4):** **no STOP.** The signed bytes are `serverId`, both nonces, the device id and the certificate serial (`HubAuth.authSigningBytes`, `core/hub-protocol/.../certs/HubAuth.kt:32-44`). Nothing is bound to the TLS session, Host, URL, scheme or Origin; the client IP is used only for caps and rate limits. `serverId` differs per organisation, so a signature cannot be replayed across organisations on one master. P-1 (the front door) stands.

### 0.3 Rows spot-checked by the plan author

- **Part A:** `IdentityStore.kt:824,830` (triggers), `OrganizationDirectory.kt:1708,1712` (probe catches), `:1778` (`INSERT OR REPLACE` in autocommit), `IdentityStore.kt:371` (`LIKE … ESCAPE`).
- **Part B:** `AnnouncementStore.kt:796` (`CAST AS INTEGER`), `:762` (`? IS NULL`), `:593` (empty query → empty result), `FlashServerEngine.kt:93` and `AdminAuthService.kt:116` (`inMemory` default).
- **Part C:** `HubDataKey.kt:37` (`GLOB`), `MailboxSchema.kt:87` (`mailbox_group_authorization`), `Migrations.kt:83` (`BEGIN IMMEDIATE` in `applyStep`), `ServerDatabase.kt:233,407` (`audit_log` written only by helpers no main code calls).
- **Part D:** `DirectoryRoutes.kt:632-636`, `HubServices.kt:363`, `ApiGate.kt:50-51`, `HubAuth.kt:32-44`.
- **Part E:** `AdminConsoleWeb.kt:36-38` (CSP `base-uri 'none'`), `HubUrlPolicy.kt:75-85`, `RealFlashChatRepository.kt:2596-2624`.
- **Part F:** every remaining edge was re-read at its `file:line` (`AuthRoutes.kt:53,69,89,111,196,208,330`, `AnnouncementRoutes.kt:47,226`, `DeviceNameService.kt:55,89,91`, `ServerConfig.kt:132,326`, `ServerDatabase.kt:169,175`, `AdminApi.kt:405,493`, `AdminConsoleWeb.kt:74,77`).

None of the checked rows was wrong.

---

## Part A — Table 1, SQL inventory: directory, join links, identity


Read in full on 2026-12-07 from the `master-server` worktree. Paths are relative to `server/src/main/kotlin/com/transfer/flash/server/`.
Rewrites follow `docs/plans/MASTER-MULTITENANT-PLAN.md` §5.4. Nothing was built or run.

Transaction legend:
- **immediate** is `storage/Tx.kt` `ServerDatabase.immediate`.
- **withConnection** means autocommit with no transaction.
- **Migrator** is `storage/Migrations.kt` `applyStep`. It wraps each migration step in its own `BEGIN IMMEDIATE`, and M1 replaces these steps with a squashed baseline.
- `OrganizationDirectory.persist` (line 1495) is `db?.immediate { … }`. **Each `persist` call is its own transaction.**

Nullable parameters: `SqlSupport.bind` sends `setNull(idx, Types.NULL)`, which pgjdbc sends as an unspecified type.
- In `INSERT … VALUES (?)` and `SET col = ?`, Postgres infers the type from the target column, so no cast is needed there. The typed `bindNull` of §5.4 is enough.
- The cast column below therefore names the cast only for completeness.
- None of these three files has a `? IS NULL` predicate. Every `IS NULL` is applied to a column (`revoked_at IS NULL`, `max_uses IS NULL`).

---

### 1. `identity/IdentityStore.kt` (870 lines)

#### 1.1 Statement table

| Line | Kind | Tables | SQLite-only constructs | Postgres rewrite (§5.4) | Tx wrapper (function) |
|---|---|---|---|---|---|
| 185 | INSERT | hub_invites | none. **Nullable params:** `department`, `note`, `created_by` | unchanged (type inferred from column; `CAST(? AS TEXT)` if wanted) | withConnection (`createInvite`) |
| 195 | SELECT | hub_invites | none | unchanged | withConnection (`inviteByToken`) |
| 199 | SELECT | hub_invites | none | unchanged | withConnection (`invite`) |
| 224 | SELECT … ORDER BY created_at DESC, invite_id LIMIT ? OFFSET ? | hub_invites | none. **Interpolated:** `$filter` built from `department IN (?,…)` (213) and `$INVITE_STATE_SQL = ?` (217, constant at 769) | unchanged | withConnection (`listInvites`) |
| 231 | SELECT CASE … AS invite_state, COUNT(*) … GROUP BY invite_state | hub_invites | none. **Interpolated:** `$INVITE_STATE_SQL`, `$filter` (229). It groups by an output alias whose CASE contains `?` | unchanged. Postgres accepts an output alias in GROUP BY. **Unsure** only because the grouped expression holds a parameter, so the M1 test must cover it | withConnection (`countInvitesByState`) |
| 238 | UPDATE | hub_invites | none | unchanged | withConnection (`revokeInvite`) |
| 257 | SELECT | hub_invites | none | unchanged | immediate (`enroll`) |
| 266 | SELECT | hub_devices | none | unchanged | immediate (`enroll`) |
| 281 | SELECT COUNT(*) | hub_devices | none | unchanged | immediate (`enroll`) |
| 287 | UPDATE uses = uses + 1 | hub_invites | none | unchanged | immediate (`enroll`) |
| 296 | INSERT … ON CONFLICT(device_id) DO UPDATE SET … = excluded.… | hub_devices | none: the SQLite upsert is already Postgres syntax. Literal `NULL` for last_seen_at. **Nullable param:** `cert.department` (`DeviceCert.department: String?`) | unchanged | immediate (`enroll`) |
| 306 | INSERT | hub_cert_history | none | unchanged | immediate (`enroll`) |
| 309 | SELECT | hub_devices | none | unchanged | immediate (`enroll`) |
| 325 | SELECT | hub_devices | none | unchanged | immediate (`renew`) |
| 330 | SELECT COUNT(*) | hub_cert_history | none | unchanged | immediate (`renew`) |
| 337 | UPDATE | hub_devices | none | unchanged | immediate (`renew`) |
| 341 | INSERT | hub_cert_history | none | unchanged | immediate (`renew`) |
| 350 | SELECT | hub_devices | none | unchanged | withConnection (`device`) |
| 371 / 375 | SELECT … WHERE (device_id LIKE ? ESCAPE '\' OR name LIKE ? ESCAPE '\') … LIMIT ? OFFSET ? | hub_devices | **LIKE ×2.** ESCAPE is present (Kotlin `"\\"` gives SQL `'\'`), and the input is escaped at 372. Case-insensitivity **matters**: this is the console's search by device id or name. **Interpolated:** WHERE list, `IN (?,…)` (367) | `… WHERE (device_id ILIKE ? ESCAPE '\' OR name ILIKE ? ESCAPE '\') …`. Needs `standard_conforming_strings = on`, which is the Postgres default | withConnection (`listDevices`) |
| 387 | SELECT | hub_devices | none | unchanged | withConnection (`activeDeviceIds`) |
| 390 | SELECT | hub_devices | none | unchanged | withConnection (`activeDeviceIds`) |
| 396 | SELECT status, COUNT(*) GROUP BY status | hub_devices | none | unchanged | withConnection (`countByStatus`) |
| 402 | SELECT COUNT(*) | hub_devices | none | unchanged | withConnection (`activeDeviceCount`) |
| 405 | SELECT | hub_cert_history | none | unchanged | withConnection (`serialsOf`) |
| 409 | SELECT | hub_cert_history | none | unchanged | withConnection (`deviceForSerial`) |
| 413 | UPDATE status | hub_devices | none. It **fires trigger** `trg_hub_sealing_on_status` (824) | unchanged (the trigger must be ported; see 824) | withConnection (`setStatus`) |
| 425 | UPDATE name | hub_devices | none | unchanged | withConnection (`rename`) |
| 432 | UPDATE name_locked_by_admin | hub_devices | none (a Boolean is bound as Int 0/1) | unchanged | withConnection (`setNameLocked`) |
| 440 | SELECT | hub_devices | none | unchanged | withConnection (`isNameLocked`) |
| 450 | UPDATE department | hub_devices | none. **Nullable param:** `department` | unchanged (`CAST(? AS TEXT)` optional) | withConnection (`setDepartment`) |
| 454 | UPDATE role | hub_devices | none | unchanged | withConnection (`setRole`) |
| 458 | UPDATE last_seen_at | hub_devices | none | unchanged | withConnection (`touchLastSeen`) |
| 464 | SELECT | hub_sealing_keys | none | unchanged | withConnection (`sealingKey`) |
| 473 | SELECT … IN (?,…) | hub_sealing_keys | none. **Interpolated:** placeholder list, chunked at 400 | unchanged | withConnection (`sealingKeys`) |
| 486 | SELECT status | hub_devices | none | unchanged | immediate (`putSealingKey`) |
| 488 | SELECT | hub_sealing_keys | none | unchanged | immediate (`putSealingKey`) |
| 491 | SELECT COUNT(*) | hub_sealing_retired | none | unchanged | immediate (`putSealingKey`) |
| 496 | INSERT OR IGNORE | hub_sealing_retired | **INSERT OR IGNORE**. Conflict target: PK `(device_id, key_fingerprint)` (820) | `INSERT INTO hub_sealing_retired(device_id, key_fingerprint, retired_at) VALUES(?,?,?) ON CONFLICT (device_id, key_fingerprint) DO NOTHING` | immediate (`putSealingKey`) |
| 502 | INSERT … ON CONFLICT(device_id) DO UPDATE | hub_sealing_keys | none | unchanged | immediate (`putSealingKey`) |
| 516 | DELETE | hub_sealing_keys | none | unchanged | withConnection (`deleteSealingKey`) |
| 522 | SELECT | hub_device_replacements | none | unchanged | withConnection (`getDeviceReplacement`) |
| 531 | SELECT … IN ($placeholders) | hub_device_replacements | none. **Interpolated:** placeholder list (528), **not chunked** (see surprise S-A9) | unchanged | withConnection (`listDeviceReplacements`) |
| 555 | SELECT | hub_device_replacements | none | unchanged | immediate (`beginDeviceReplacement`) |
| 570 | SELECT | hub_invites | none | unchanged | immediate (`beginDeviceReplacement`) |
| 583 | INSERT … ON CONFLICT(old_device_id) DO UPDATE | hub_device_replacements | none. **Nullable params:** `invite_id` (always the Kotlin `null` literal), `department`, `note`, `failure_reason` (always `null`) | unchanged (types inferred from the columns; or `CAST(? AS TEXT)` on those four) | immediate (`beginDeviceReplacement`) |
| 602 | UPDATE | hub_device_replacements | none | unchanged | withConnection (`recordReplacementInvite`) |
| 611 | UPDATE | hub_device_replacements | none | unchanged | withConnection (`completeDeviceReplacement`) |
| 621 | UPDATE | hub_device_replacements | none. **Nullable param:** `failure_reason` | unchanged (`CAST(? AS TEXT)` optional) | withConnection (`failDeviceReplacement`) |
| 631 | SELECT | hub_device_replacements | none | unchanged | immediate (`reconcileInterruptedReplacements`) |
| 648 | SELECT status | hub_devices | none | unchanged | immediate (`reclaimInProgressRow`, called from `beginDeviceReplacement` / `reconcileInterruptedReplacements`) |
| 653 | UPDATE | hub_device_replacements | none | unchanged | immediate (`reclaimInProgressRow`) |
| 660 | UPDATE revoked_at = COALESCE(revoked_at, ?) | hub_invites | none (the parameter is never null, and its type is inferred from `revoked_at`) | unchanged | immediate (`reclaimInProgressRow`) |
| 665 | UPDATE | hub_device_replacements | none | unchanged | immediate (`reclaimInProgressRow`) |
| 675 | SELECT | hub_meta | none | unchanged | withConnection (`meta`) |
| 680 | INSERT … ON CONFLICT(k) DO UPDATE | hub_meta | none | unchanged | withConnection (`putMeta`) |
| 686 | INSERT OR IGNORE | hub_meta | **INSERT OR IGNORE**. Conflict target: PK `k` (775) | `INSERT INTO hub_meta(k, v) VALUES(?, ?) ON CONFLICT (k) DO NOTHING` | immediate (`putMetaIfAbsent`) |
| 687 | SELECT | hub_meta | none | unchanged | immediate (`putMetaIfAbsent`) |
| 693 | UPDATE value = value + 1 | hub_counters | none | unchanged (it could become `UPDATE … RETURNING value` and drop 694, but that is optional) | immediate (`nextSerial`, called from `enroll` / `renew`) |
| 694 | SELECT | hub_counters | none | unchanged | immediate (`nextSerial`) |
| 775 | DDL CREATE TABLE | hub_meta | none | unchanged (baseline I below) | Migrator (identity #1) |
| 776 | DDL CREATE TABLE | hub_counters | INTEGER | baseline I | Migrator (identity #1) |
| 777 | INSERT OR IGNORE (seed) | hub_counters | **INSERT OR IGNORE**. Conflict target: PK `name`. **Interpolated:** `$FIRST_SERIAL` (constant 1000L) | `INSERT INTO hub_counters(name, value) VALUES('device_serial', 1000) ON CONFLICT (name) DO NOTHING` | Migrator (identity #1) |
| 779 | DDL CREATE TABLE | hub_invites | INTEGER | baseline I | Migrator (identity #1) |
| 786 | DDL CREATE TABLE | hub_devices | INTEGER | baseline I (folds in column `name_locked_by_admin` from 856) | Migrator (identity #1) |
| 792 | DDL CREATE INDEX | hub_devices | none | unchanged | Migrator (identity #1) |
| 794 | DDL CREATE TABLE | hub_cert_history | INTEGER; `serial INTEGER PRIMARY KEY` is a **rowid alias** (S-A2) | baseline I: `serial BIGINT PRIMARY KEY` with **no identity**, because every insert (306, 341) gives the serial explicitly | Migrator (identity #1) |
| 797 | DDL CREATE INDEX | hub_cert_history | none | unchanged | Migrator (identity #1) |
| 799 | DDL CREATE TABLE | hub_revocations | **INTEGER PRIMARY KEY AUTOINCREMENT**, INTEGER | baseline I: `id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY`. The insert-order reader is `auth/SqliteRevocationService.kt:153 ORDER BY id`, which is not in this part | Migrator (identity #1) |
| 805 | DDL CREATE TABLE | hub_revocation_lists | INTEGER; `version INTEGER PRIMARY KEY` is a **rowid alias** (S-A2) | baseline I: `version BIGINT PRIMARY KEY`, no identity. The inserts in `SqliteRevocationService.kt:251/337` give the version (`MAX(version)`+1) | Migrator (identity #1) |
| 813 | DDL CREATE TABLE | hub_sealing_keys | INTEGER | baseline I | Migrator (identity #2) |
| 818 | DDL CREATE TABLE | hub_sealing_retired | INTEGER | baseline I | Migrator (identity #2) |
| 824 | DDL CREATE TRIGGER IF NOT EXISTS … AFTER UPDATE OF status … WHEN NEW.status <> 'ACTIVE' BEGIN …; END | hub_devices → hub_sealing_keys, hub_sealing_retired | **SQLite trigger syntax** (S-A1) | baseline I (trigger block) | Migrator (identity #2) |
| 830 | DDL CREATE TRIGGER IF NOT EXISTS … AFTER DELETE | hub_devices → hub_sealing_keys, hub_sealing_retired | **SQLite trigger syntax** (S-A1) | baseline I (trigger block) | Migrator (identity #2) |
| 838 | DDL CREATE INDEX (department, enrolled_at DESC, device_id) | hub_devices | none | unchanged | Migrator (identity #3) |
| 839 | DDL CREATE INDEX (department, created_at DESC, invite_id) | hub_invites | none | unchanged | Migrator (identity #3) |
| 845 | DDL CREATE TABLE | hub_device_replacements | INTEGER | baseline I | Migrator (identity #4) |
| 856 | DDL ALTER TABLE ADD COLUMN | hub_devices | INTEGER | folded into the baseline `hub_devices` CREATE | Migrator (identity #5) |

**INSERT OR REPLACE / REPLACE INTO:** none in this file.

**rowid:** this file never uses `rowid` by name. The two rowid-alias primary keys are covered in S-A2.

#### 1.2 Baseline I: Postgres DDL for component `identity`, version 1

```sql
CREATE TABLE IF NOT EXISTS hub_meta(k TEXT PRIMARY KEY, v TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS hub_counters(name TEXT PRIMARY KEY, value BIGINT NOT NULL);
INSERT INTO hub_counters(name, value) VALUES('device_serial', 1000) ON CONFLICT (name) DO NOTHING;
CREATE TABLE IF NOT EXISTS hub_invites(
  invite_id TEXT PRIMARY KEY, token_hash TEXT NOT NULL UNIQUE, department TEXT, role TEXT NOT NULL,
  allowed_groups TEXT NOT NULL DEFAULT '', auto_join_groups TEXT NOT NULL DEFAULT '',
  created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL, max_uses BIGINT NOT NULL,
  uses BIGINT NOT NULL DEFAULT 0, revoked_at BIGINT, note TEXT, created_by TEXT);
CREATE TABLE IF NOT EXISTS hub_devices(
  device_id TEXT PRIMARY KEY, subject_public_key TEXT NOT NULL, serial BIGINT NOT NULL,
  name TEXT NOT NULL DEFAULT '', department TEXT, role TEXT NOT NULL, enrolled_at BIGINT NOT NULL,
  cert_expiry BIGINT NOT NULL, last_seen_at BIGINT, status TEXT NOT NULL,
  status_changed_at BIGINT NOT NULL, delegation_serial BIGINT NOT NULL DEFAULT 0, invite_id TEXT,
  name_locked_by_admin BIGINT NOT NULL DEFAULT 0);
CREATE INDEX IF NOT EXISTS idx_hub_devices_status ON hub_devices(status);
CREATE INDEX IF NOT EXISTS idx_hub_devices_department_order ON hub_devices(department, enrolled_at DESC, device_id);
CREATE TABLE IF NOT EXISTS hub_cert_history(
  serial BIGINT PRIMARY KEY, device_id TEXT NOT NULL, issued_at BIGINT NOT NULL, valid_to BIGINT NOT NULL);
CREATE INDEX IF NOT EXISTS idx_hub_cert_history_device ON hub_cert_history(device_id);
CREATE INDEX IF NOT EXISTS idx_hub_invites_department_order ON hub_invites(department, created_at DESC, invite_id);
CREATE TABLE IF NOT EXISTS hub_revocations(
  id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, kind TEXT NOT NULL, subject TEXT NOT NULL,
  reason TEXT NOT NULL DEFAULT '', revoked_at BIGINT NOT NULL, revoked_by TEXT NOT NULL DEFAULT '',
  UNIQUE(kind, subject));
CREATE TABLE IF NOT EXISTS hub_revocation_lists(
  version BIGINT PRIMARY KEY, body TEXT NOT NULL, signer TEXT NOT NULL, created_at BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS hub_sealing_keys(
  device_id TEXT PRIMARY KEY, sealing_public_key TEXT NOT NULL, sealing_signature TEXT NOT NULL,
  key_fingerprint TEXT NOT NULL, published_at BIGINT NOT NULL, version BIGINT NOT NULL DEFAULT 1);
CREATE TABLE IF NOT EXISTS hub_sealing_retired(
  device_id TEXT NOT NULL, key_fingerprint TEXT NOT NULL, retired_at BIGINT NOT NULL,
  PRIMARY KEY(device_id, key_fingerprint));
CREATE TABLE IF NOT EXISTS hub_device_replacements(
  old_device_id TEXT PRIMARY KEY, replacement_id TEXT NOT NULL, invite_id TEXT, department TEXT,
  role TEXT NOT NULL, allowed_groups TEXT NOT NULL DEFAULT '', auto_join_groups TEXT NOT NULL DEFAULT '',
  ttl_minutes BIGINT NOT NULL, note TEXT, reason TEXT NOT NULL, requested_by TEXT NOT NULL,
  state TEXT NOT NULL, failure_reason TEXT, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL);

-- Triggers 824/830 (S-A1). `CREATE TRIGGER IF NOT EXISTS` does not exist in Postgres.
CREATE OR REPLACE FUNCTION hub_sealing_cleanup() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE d TEXT;
BEGIN
  IF TG_OP = 'DELETE' THEN d := OLD.device_id; ELSE d := NEW.device_id; END IF;
  DELETE FROM hub_sealing_keys WHERE device_id = d;
  DELETE FROM hub_sealing_retired WHERE device_id = d;
  RETURN NULL;
END $$;
DROP TRIGGER IF EXISTS trg_hub_sealing_on_status ON hub_devices;
CREATE TRIGGER trg_hub_sealing_on_status AFTER UPDATE OF status ON hub_devices
  FOR EACH ROW WHEN (NEW.status <> 'ACTIVE') EXECUTE FUNCTION hub_sealing_cleanup();
DROP TRIGGER IF EXISTS trg_hub_sealing_on_delete ON hub_devices;
CREATE TRIGGER trg_hub_sealing_on_delete AFTER DELETE ON hub_devices
  FOR EACH ROW EXECUTE FUNCTION hub_sealing_cleanup();
```

(`CREATE OR REPLACE TRIGGER`, available from Postgres 14, can replace each DROP + CREATE pair.)

#### 1.3 Integer columns (26)

| Table.column | Class |
|---|---|
| hub_counters.value | id (serial counter) |
| hub_invites.created_at / expires_at / revoked_at (nullable) | ms timestamp ×3 |
| hub_invites.max_uses / uses | count ×2 |
| hub_devices.serial / delegation_serial | id ×2 (certificate serials) |
| hub_devices.enrolled_at / cert_expiry / last_seen_at (nullable) / status_changed_at | ms timestamp ×4 |
| hub_devices.name_locked_by_admin | boolean 0-1 |
| hub_cert_history.serial (PK) | id |
| hub_cert_history.issued_at / valid_to | ms timestamp ×2 |
| hub_revocations.id (PK, AUTOINCREMENT) | id |
| hub_revocations.revoked_at | ms timestamp |
| hub_revocation_lists.version (PK) | other (list version) |
| hub_revocation_lists.created_at | ms timestamp |
| hub_sealing_keys.published_at | ms timestamp |
| hub_sealing_keys.version | other (key rotation version) |
| hub_sealing_retired.retired_at | ms timestamp |
| hub_device_replacements.ttl_minutes | other (duration, minutes) |
| hub_device_replacements.created_at / updated_at | ms timestamp ×2 |

#### 1.4 Error handling

- No `catch` inspects SQLite codes or messages. There are no matches for `SQLITE_`, `SQLiteException`, `errorCode`, `resultCode`, `message.contains` or `UNIQUE constraint`.
- No `try/catch` surrounds a statement inside a transaction. Inside `immediate`, `enroll` (286) and `renew` (335) call the `issue(...)` lambda. If it throws, the whole transaction rolls back, and that behaves the same on Postgres.

---

### 2. `directory/HubGroupJoinLinks.kt` (468 lines)

#### 2.1 Statement table

| Line | Kind | Tables | SQLite-only constructs | Postgres rewrite (§5.4) | Tx wrapper (function) |
|---|---|---|---|---|---|
| 85 | SELECT … ORDER BY created_at DESC | dir_group_join_links | none | unchanged | withConnection (`listLinks`) |
| 102 | SELECT 1 … LIMIT 1 | dir_group_join_links | none | unchanged | withConnection (`belongsToGroup`) |
| 119 | UPDATE revoked_at, revoked_by | dir_group_join_links | none | unchanged | withConnection (`revokeLink`) |
| 145 | UPDATE revoked_at, revoked_by | dir_group_join_links | none | unchanged | withConnection (`revokeAllForGroup`) |
| 237 | INSERT (triple-quoted) | dir_group_join_links | none. **Nullable param:** `max_uses` (`Int?`) | unchanged (type inferred from column; `CAST(? AS BIGINT)` if wanted) | withConnection (`saveRecord`) |
| 291 | SELECT 1 … AND (max_uses IS NULL OR use_count < max_uses OR EXISTS (SELECT 1 FROM dir_group_join_link_uses …)) LIMIT 1 | dir_group_join_links, dir_group_join_link_uses | none. The SQL text is one of two literals chosen by `if`, so it is not interpolated | unchanged | withConnection (`isLinkActive`, requireAvailableUse = true) |
| 310 | SELECT 1 … LIMIT 1 | dir_group_join_links | none | unchanged | withConnection (`isLinkActive`, false) |
| 349 | SELECT max_uses, use_count … LIMIT 1 | dir_group_join_links | none. It reads `rs.getObject("max_uses") as Number`, which is Long on Postgres and works unchanged | unchanged | immediate (`consumeLink`) |
| 365 | SELECT 1 … LIMIT 1 | dir_group_join_link_uses | none | unchanged | immediate (`consumeLink`) |
| 375 | UPDATE use_count = use_count + 1 … AND (max_uses IS NULL OR use_count < max_uses) | dir_group_join_links | none | unchanged | immediate (`consumeLink`) |
| 389 | INSERT OR IGNORE | dir_group_join_link_uses | **INSERT OR IGNORE**. Conflict target: PK `(link_id, device_id)` (460) | `INSERT INTO dir_group_join_link_uses(link_id, device_id, used_at) VALUES (?, ?, ?) ON CONFLICT (link_id, device_id) DO NOTHING` | immediate (`consumeLink`) |
| 435 | DDL CREATE TABLE | dir_group_join_links | INTEGER | baseline J | Migrator (group_join_links #1) |
| 449 | DDL CREATE INDEX (group_id, revoked_at) | dir_group_join_links | none | unchanged | Migrator (group_join_links #1) |
| 456 | DDL CREATE TABLE | dir_group_join_link_uses | INTEGER | baseline J | Migrator (group_join_links #2) |

The file has no INSERT OR REPLACE, LIKE, rowid or interpolated SQL.

#### 2.2 Baseline J: Postgres DDL for component `group_join_links`, version 1

```sql
CREATE TABLE IF NOT EXISTS dir_group_join_links (
  link_id TEXT PRIMARY KEY, group_id TEXT NOT NULL, link_revision BIGINT NOT NULL,
  issuer_device_id TEXT NOT NULL DEFAULT '', created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL,
  max_uses BIGINT, use_count BIGINT NOT NULL DEFAULT 0, revoked_at BIGINT, revoked_by TEXT);
CREATE INDEX IF NOT EXISTS idx_dir_group_join_links_group ON dir_group_join_links(group_id, revoked_at);
CREATE TABLE IF NOT EXISTS dir_group_join_link_uses (
  link_id TEXT NOT NULL, device_id TEXT NOT NULL, used_at BIGINT NOT NULL, PRIMARY KEY (link_id, device_id));
```

#### 2.3 Integer columns (7)

| Table.column | Class |
|---|---|
| dir_group_join_links.link_revision | other (group join-link revision) |
| dir_group_join_links.created_at / expires_at / revoked_at (nullable) | ms timestamp ×3 |
| dir_group_join_links.max_uses (nullable) / use_count | count ×2 |
| dir_group_join_link_uses.used_at | ms timestamp |

#### 2.4 Error handling

- No SQLite-code catches.
- No try/catch inside a transaction. The `runCatching` calls at 201 and 211 wrap Base64 decoding and decryption, not SQL.

---

### 3. `directory/OrganizationDirectory.kt` (1965 lines)

#### 3.1 Statement table

Every mutation runs inside the in-memory `lock.write`, and each `persist { }` is a separate `immediate` transaction (S-A6). The Tx column names the enclosing function. For a private helper it names the helper and its callers.

| Line | Kind | Tables | SQLite-only constructs | Postgres rewrite (§5.4) | Tx wrapper (function) |
|---|---|---|---|---|---|
| 415 | UPDATE … WHERE id = 1 | directory_state | none | unchanged | immediate via persist (`bumpVersionLocked`) |
| 433 | INSERT … ON CONFLICT(entity_type, entity_id) DO UPDATE | directory_tombstone | none | unchanged | immediate via persist (`recordTombstoneLocked`) |
| 445 | DELETE | directory_tombstone | none | unchanged | immediate via persist (`clearTombstoneLocked`) |
| 483 | DELETE … entity_type <> ? AND deleted_at_ms < ? | directory_tombstone | none | unchanged | immediate via persist (`pruneTombstones`) |
| 494 | UPDATE epoch_id | directory_state | none | unchanged | immediate via persist (`resetEpoch`) |
| 529 | UPDATE version | dir_members | none | unchanged | immediate via persist (`ensureStatementsSigned`, the same tx as 1531) |
| 646 | UPDATE | dir_departments | none (a Boolean is bound as Int 0/1) | unchanged | immediate via persist (`updateDepartment`) |
| 683 | UPDATE | dir_departments | none | unchanged | immediate via persist (`setDepartmentExternalContact`) |
| 701 | UPDATE admin_ids | dir_departments | none | unchanged | immediate via persist (`removeFromAdmins`) |
| 733 | UPDATE admin_ids | dir_departments | none | unchanged | immediate via persist (`removeFromDepartmentScope`) |
| 738 | DELETE | dir_group_members | none | unchanged | immediate via persist (`removeFromDepartmentScope`) |
| 740 | UPDATE admin_ids | dir_groups | none | unchanged | immediate via persist (`removeFromDepartmentScope`) |
| 745 | DELETE | dir_preauth | none | unchanged | immediate via persist (`removeFromDepartmentScope`) |
| 748 | DELETE | dir_join_requests | none | unchanged | immediate via persist (`removeFromDepartmentScope`) |
| 781 | UPDATE admin_ids | dir_departments | none | unchanged | immediate via persist (`addDepartmentAdmin`) |
| 796 | DELETE | dir_departments | none | unchanged | immediate via persist (`deleteDepartment`) |
| 910 | UPDATE | dir_groups | none | unchanged | immediate via persist (`updateGroup`) |
| 927 | UPDATE | dir_groups | none | unchanged | immediate via persist (`rotateJoinLinkRevision`) |
| 942 | DELETE | dir_group_members | none | unchanged | immediate via persist (`deleteGroup`) |
| 943 | DELETE | dir_join_requests | none | unchanged | immediate via persist (`deleteGroup`) |
| 944 | DELETE | dir_preauth | none | unchanged | immediate via persist (`deleteGroup`) |
| 945 | DELETE | dir_groups | none | unchanged | immediate via persist (`deleteGroup`) |
| 969 | UPDATE admin_ids | dir_groups | none | unchanged | immediate via persist (`setGroupAdmins`) |
| 1091 | INSERT … ON CONFLICT(device_id) DO UPDATE | dir_members | none. **Nullable param:** `subject_public_key` | unchanged (`CAST(? AS TEXT)` optional). An upsert keeps the row, so the `row_seq` insertion order is kept the way SQLite keeps the rowid | immediate via persist (`registerMember`) |
| 1131 | DELETE | dir_members | none | unchanged | immediate via persist (`removeDepartmentMember`) |
| 1132 | DELETE | org_member_statement | none | unchanged | immediate via persist (`removeDepartmentMember`) |
| 1181 | DELETE | dir_members | none | unchanged | immediate via persist (`removeDevice`) |
| 1182 | DELETE | org_member_statement | none | unchanged | immediate via persist (`removeDevice`) |
| 1183 | DELETE | dir_group_members | none | unchanged | immediate via persist (`removeDevice`) |
| 1184 | DELETE … status = 'PENDING' | dir_join_requests | none | unchanged | immediate via persist (`removeDevice`) |
| 1185 | DELETE | dir_preauth | none | unchanged | immediate via persist (`removeDevice`) |
| 1187 | UPDATE admin_ids | dir_groups | none | unchanged | immediate via persist (`removeDevice`) |
| 1190 | UPDATE admin_ids | dir_departments | none | unchanged | immediate via persist (`removeDevice`) |
| 1238 | UPDATE version | dir_groups | none | unchanged | immediate via persist (`applyEnrollment`) |
| 1245 | INSERT OR IGNORE | dir_preauth | **INSERT OR IGNORE**. Conflict target: PK `(group_id, device_id)` (1864) | `INSERT INTO dir_preauth(group_id, device_id) VALUES(?,?) ON CONFLICT (group_id, device_id) DO NOTHING` | immediate via persist (`applyEnrollment`) |
| 1428 | DELETE | dir_group_members | none | unchanged | immediate via persist (`removeMemberFromGroup`) |
| 1429 | DELETE | dir_preauth | none | unchanged | immediate via persist (`removeMemberFromGroup`) |
| 1430 | UPDATE admin_ids | dir_groups | none | unchanged | immediate via persist (`removeMemberFromGroup`) |
| 1478 | UPDATE version | dir_groups | none | unchanged | immediate via persist (`addMemberLocked`, called from `requestJoinGroup` / `approveJoinRequest` / `addMemberToGroup`) |
| 1501 | INSERT | dir_departments | none | unchanged | immediate via persist (`insertDepartment`, called from both `createDepartment` overloads) |
| 1508 | INSERT | dir_groups | none | unchanged | immediate via persist (`insertGroup`, called from `createGroup`) |
| 1514 | INSERT OR IGNORE | dir_group_members | **INSERT OR IGNORE**. Conflict target: PK `(group_id, device_id)` (1852) | `INSERT INTO dir_group_members(group_id, device_id) VALUES(?,?) ON CONFLICT (group_id, device_id) DO NOTHING` | immediate via persist (`insertGroupMember`, called from `createGroup`, `setGroupAdmins`, `applyEnrollment`, `addMemberLocked`) |
| 1519 | INSERT | dir_join_requests | none. **Nullable params:** `department_id`, `message`, `decided_by`, `decided_at` (BIGINT) | unchanged (types inferred from the columns; or `CAST(? AS TEXT)` ×3 and `CAST(? AS BIGINT)` for `decided_at`) | immediate via persist (`insertJoinRequest`, called from `requestJoinGroup`) |
| 1526 | UPDATE status, decided_by, decided_at | dir_join_requests | none. **Nullable params:** `decided_by`, `decided_at` (non-null at every current call site, but typed nullable) | unchanged (`CAST(? AS TEXT)` / `CAST(? AS BIGINT)` optional) | immediate via persist (`updateJoinRequest`, called from `requestJoinGroup`, `approveJoinRequest`, `rejectJoinRequest`) |
| 1531 | INSERT … ON CONFLICT(device_id) DO UPDATE | org_member_statement | none. `statement_bytes` is bound with `setBytes`, which suits BYTEA | unchanged | immediate via persist (`insertMemberStatement`, called from `ensureStatementsSigned`, `registerMember`) |
| 1709 | SELECT hidden … LIMIT 1 (column probe) | dir_departments | **probe by catching an error** (S-A3) | delete it: the baseline always has the column | withConnection (`load`), inside `runCatching` |
| 1713 | SELECT external_contact … LIMIT 1 (column probe) | dir_departments | **probe by catching an error** (S-A3) | delete it, as at 1709 | withConnection (`load`), inside `runCatching` |
| 1716 | SELECT * … ORDER BY rowid | dir_departments | **rowid**. Relies on insertion order, which becomes the `departments` LinkedHashMap order and so `listDepartments()` / console order | `SELECT * FROM dir_departments ORDER BY row_seq` | withConnection (`load`) |
| 1726 | SELECT group_id, device_id … ORDER BY rowid | dir_group_members | **rowid**. Relies on the order members were added to a group, which becomes `GroupCharter.memberDeviceIds` order (API lists; the signed roster sorts again at 1684, so signatures do not depend on it) | `SELECT group_id, device_id FROM dir_group_members ORDER BY row_seq` | withConnection (`load`) |
| 1728 | SELECT * … ORDER BY created_at, rowid | dir_groups | **rowid** as the tie-break for equal `created_at` (insertion order) | `SELECT * FROM dir_groups ORDER BY created_at, row_seq` | withConnection (`load`) |
| 1742 | SELECT * … ORDER BY rowid | dir_members | **rowid**. Relies on first-insert order (the upsert at 1091 keeps it), which becomes `listAllMembers()` order | `SELECT * FROM dir_members ORDER BY row_seq` | withConnection (`load`) |
| 1752 | SELECT * … ORDER BY requested_at, rowid | dir_join_requests | **rowid** as the tie-break for equal `requested_at` | `SELECT * FROM dir_join_requests ORDER BY requested_at, row_seq` | withConnection (`load`) |
| 1765 | SELECT group_id, device_id | dir_preauth | none (it fills a HashSet, so order does not matter) | unchanged | withConnection (`load`) |
| 1768 | SELECT … WHERE id = 1 | directory_state | none | unchanged | withConnection (`load`) |
| 1778 | INSERT OR REPLACE | directory_state | **INSERT OR REPLACE**. Every column is supplied (id, current_version, epoch_id, last_bumped_at_ms). There is no FK, no cascade and no trigger, and it runs only when the row is missing. **It does not rely on delete-then-insert** | `INSERT INTO directory_state(id, current_version, epoch_id, last_bumped_at_ms) VALUES(1, ?, ?, ?) ON CONFLICT (id) DO UPDATE SET current_version = EXCLUDED.current_version, epoch_id = EXCLUDED.epoch_id, last_bumped_at_ms = EXCLUDED.last_bumped_at_ms` | **withConnection, no tx** (`load`; S-A5) |
| 1785 | SELECT | directory_tombstone | none. With no ORDER BY the order is arbitrary in both databases, and it is used only for map contents | unchanged | withConnection (`load`) |
| 1800 | SELECT | org_member_statement | none | unchanged | withConnection (`load`) |
| 1846 | DDL CREATE TABLE | dir_departments | none (folded in) | baseline D | Migrator (directory #1) |
| 1848 | DDL CREATE TABLE | dir_groups | INTEGER | baseline D | Migrator (directory #1) |
| 1852 | DDL CREATE TABLE | dir_group_members | none (needs `row_seq`) | baseline D | Migrator (directory #1) |
| 1854 | DDL CREATE INDEX | dir_group_members | none | unchanged | Migrator (directory #1) |
| 1856 | DDL CREATE TABLE | dir_members | none (folded in) | baseline D | Migrator (directory #1) |
| 1860 | DDL CREATE TABLE | dir_join_requests | INTEGER | baseline D | Migrator (directory #1) |
| 1863 | DDL CREATE INDEX | dir_join_requests | none | unchanged | Migrator (directory #1) |
| 1864 | DDL CREATE TABLE | dir_preauth | none | unchanged | Migrator (directory #1) |
| 1869 | DDL ALTER ADD COLUMN version | dir_departments | INTEGER | folded into baseline D | Migrator (directory #2) |
| 1870 | DDL ALTER ADD COLUMN version | dir_groups | INTEGER | folded into baseline D | Migrator (directory #2) |
| 1871 | DDL ALTER ADD COLUMN version | dir_members | INTEGER | folded into baseline D | Migrator (directory #2) |
| 1873 | DDL CREATE TABLE | org_member_statement | INTEGER, **BLOB** | baseline D (`statement_bytes BYTEA`) | Migrator (directory #2) |
| 1884 | DDL CREATE TABLE | directory_state | INTEGER; `id INTEGER PRIMARY KEY CHECK (id = 1)` is a **rowid alias** (S-A2) | baseline D: `id BIGINT PRIMARY KEY CHECK (id = 1)` | Migrator (directory #2) |
| 1892 | DDL CREATE TABLE | directory_tombstone | INTEGER | baseline D | Migrator (directory #2) |
| 1900 | DDL CREATE INDEX | directory_tombstone | none | unchanged | Migrator (directory #2) |
| 1905 | DDL ALTER ADD COLUMN hidden | dir_departments | INTEGER | folded into baseline D | Migrator (directory #3) |
| 1906 | DDL CREATE INDEX | dir_members | none | unchanged | Migrator (directory #3) |
| 1911 | DDL ALTER ADD COLUMN entity_dept | directory_tombstone | none | folded into baseline D | Migrator (directory #4) |
| 1912 | DDL ALTER ADD COLUMN entity_hidden | directory_tombstone | INTEGER | folded into baseline D | Migrator (directory #4) |
| 1917 | DDL ALTER ADD COLUMN join_link_revision | dir_groups | INTEGER | folded into baseline D | Migrator (directory #5) |
| 1918 | UPDATE join_link_revision = version | dir_groups | none | dropped from the baseline (a data fix-up; the importer copies the values) | Migrator (directory #5) |
| 1923 | DDL ALTER ADD COLUMN external_contact | dir_departments | INTEGER | folded into baseline D | Migrator (directory #6) |

#### 3.2 Baseline D: Postgres DDL for component `directory`, version 1

```sql
CREATE TABLE IF NOT EXISTS dir_departments(
  id TEXT PRIMARY KEY, name TEXT NOT NULL, admin_ids TEXT NOT NULL DEFAULT '',
  version BIGINT NOT NULL DEFAULT 0, hidden BIGINT NOT NULL DEFAULT 0, external_contact BIGINT NOT NULL DEFAULT 0,
  row_seq BIGINT GENERATED BY DEFAULT AS IDENTITY);
CREATE TABLE IF NOT EXISTS dir_groups(
  id TEXT PRIMARY KEY, name TEXT NOT NULL, department_id TEXT NOT NULL DEFAULT '',
  visibility TEXT NOT NULL, join_mode TEXT NOT NULL, admin_ids TEXT NOT NULL DEFAULT '', created_at BIGINT NOT NULL,
  version BIGINT NOT NULL DEFAULT 0, join_link_revision BIGINT NOT NULL DEFAULT 0,
  row_seq BIGINT GENERATED BY DEFAULT AS IDENTITY);
CREATE TABLE IF NOT EXISTS dir_group_members(
  group_id TEXT NOT NULL, device_id TEXT NOT NULL, row_seq BIGINT GENERATED BY DEFAULT AS IDENTITY,
  PRIMARY KEY(group_id, device_id));
CREATE INDEX IF NOT EXISTS idx_dir_group_members_device ON dir_group_members(device_id);
CREATE TABLE IF NOT EXISTS dir_members(
  device_id TEXT PRIMARY KEY, department_id TEXT NOT NULL DEFAULT '', display_name TEXT NOT NULL DEFAULT '',
  role TEXT NOT NULL, subject_public_key TEXT, version BIGINT NOT NULL DEFAULT 0,
  row_seq BIGINT GENERATED BY DEFAULT AS IDENTITY);
CREATE INDEX IF NOT EXISTS idx_dir_members_dept_name ON dir_members(department_id, display_name);
CREATE TABLE IF NOT EXISTS dir_join_requests(
  id TEXT PRIMARY KEY, group_id TEXT NOT NULL, device_id TEXT NOT NULL, department_id TEXT, status TEXT NOT NULL,
  requested_at BIGINT NOT NULL, message TEXT, decided_by TEXT, decided_at BIGINT,
  row_seq BIGINT GENERATED BY DEFAULT AS IDENTITY);
CREATE INDEX IF NOT EXISTS idx_dir_join_group ON dir_join_requests(group_id, status);
CREATE TABLE IF NOT EXISTS dir_preauth(group_id TEXT NOT NULL, device_id TEXT NOT NULL, PRIMARY KEY(group_id, device_id));
CREATE TABLE IF NOT EXISTS org_member_statement(
  device_id TEXT PRIMARY KEY, statement_serial BIGINT NOT NULL, issued_at_ms BIGINT NOT NULL, statement_bytes BYTEA,
  signature_bytes TEXT NOT NULL, delegation_serial BIGINT NOT NULL, version BIGINT NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS directory_state(
  id BIGINT PRIMARY KEY CHECK (id = 1), current_version BIGINT NOT NULL DEFAULT 0, epoch_id TEXT NOT NULL,
  last_bumped_at_ms BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS directory_tombstone(
  entity_type TEXT NOT NULL, entity_id TEXT NOT NULL, deleted_at_version BIGINT NOT NULL, deleted_at_ms BIGINT NOT NULL,
  entity_dept TEXT, entity_hidden BIGINT NOT NULL DEFAULT 0, PRIMARY KEY(entity_type, entity_id));
CREATE INDEX IF NOT EXISTS idx_directory_tombstone_ver ON directory_tombstone(deleted_at_version);
```

#### 3.3 Integer columns (19)

| Table.column | Class |
|---|---|
| dir_groups.created_at | ms timestamp |
| dir_groups.version / join_link_revision | other (directory version) ×2 |
| dir_departments.version | other (directory version) |
| dir_departments.hidden / external_contact | boolean 0-1 ×2 |
| dir_members.version | other (directory version) |
| dir_join_requests.requested_at / decided_at (nullable) | ms timestamp ×2 |
| org_member_statement.statement_serial / delegation_serial | id ×2 |
| org_member_statement.issued_at_ms | ms timestamp |
| org_member_statement.version | other (directory version) |
| directory_state.id (PK, always 1) | other (singleton key) |
| directory_state.current_version | other (directory version counter) |
| directory_state.last_bumped_at_ms | ms timestamp |
| directory_tombstone.deleted_at_version | other (directory version) |
| directory_tombstone.deleted_at_ms | ms timestamp |
| directory_tombstone.entity_hidden | boolean 0-1 |

#### 3.4 Error handling

- No `catch` inspects SQLite codes or messages.
- No `try/catch` surrounds a statement **inside** a transaction. Every `persist { }` body is plain `c.update(...)`.
- The only catches around SQL are **outside** any transaction, in `load` (withConnection, autocommit):

```kotlin
1708            val hasHidden = runCatching {
1709                c.query("SELECT hidden FROM dir_departments LIMIT 1") { rs -> rs.getInt(1) }
1710                true
1711            }.getOrDefault(false)
1712            val hasExternalContact = runCatching {
1713                c.query("SELECT external_contact FROM dir_departments LIMIT 1") { rs -> rs.getInt(1) }
```

  - Because they run in autocommit, a failure would not poison a transaction on Postgres.
  - **Fix:** delete both probes and the per-row `runCatching { rs.getInt(...) }` at 1722/1723. The baseline always has the columns. If a probe must stay, query `information_schema.columns` instead.
- The `runCatching` at 1587 parses the sync cursor and contains no SQL.

---

### 4. Counts

| | IdentityStore | HubGroupJoinLinks | OrganizationDirectory | **Total** |
|---|---|---|---|---|
| Statements | 77 (59 DML/query + 18 DDL/seed) | 14 (11 + 3) | 79 (57 + 22) | **170** |
| INSERT OR IGNORE | 3 (496, 686, 777) | 1 (389) | 2 (1245, 1514) | **6** |
| INSERT OR REPLACE / REPLACE INTO | 0 | 0 | 1 (1778) | **1** |
| LIKE (statements / predicates) | 1 / 2 (371) | 0 | 0 | **1 / 2** |
| rowid | 0 | 0 | 5 (1716, 1726, 1728, 1742, 1752) | **5** |
| INTEGER PRIMARY KEY AUTOINCREMENT | 1 (800) | 0 | 0 | **1** |
| INTEGER PRIMARY KEY rowid alias, no AUTOINCREMENT (S-A2) | 2 (795, 806) | 0 | 1 (1885) | **3** |
| INTEGER columns | 26 | 7 | 19 | **52** |
| BLOB | 0 | 0 | 1 (1877) | **1** |
| REAL | 0 | 0 | 0 | 0 |
| SQLite TRIGGER, non-FTS (S-A1) | 2 (824, 830) | 0 | 0 | **2** |
| PRAGMA / sqlite_master / pragma_table_info | 0 | 0 | 0 | 0 |
| last_insert_rowid / GROUP_CONCAT / 2-arg MAX,MIN / strftime,datetime / FTS5 | 0 | 0 | 0 | 0 |
| `? IS NULL` | 0 | 0 | 0 | 0 |
| Statements with nullable params | 5 (185, 296, 450, 583, 621) | 1 (237) | 3 (1091, 1519, 1526) | **9** |
| SQLite upsert `ON CONFLICT … DO UPDATE … excluded` (already valid Postgres) | 4 (296, 502, 583, 680) | 0 | 3 (433, 1091, 1531) | **7** |
| ALTER TABLE ADD COLUMN (folded into baseline) | 1 (856) | 0 | 7 | **8** |
| Interpolated SQL sites | 7 (213/224, 217, 229/231, 367/375, 473, 528/531, 777) | 0 | 0 | **7** |
| Catches inspecting SQLite errors | 0 | 0 | 0 | 0 |
| try/catch around SQL inside a transaction | 0 | 0 | 0 | **0** |
| Catches around SQL outside a transaction | 0 | 0 | 2 (1708, 1712) | **2** |

Every interpolated fragment is either a `?` placeholder list or a compile-time constant (`INVITE_STATE_SQL`, `FIRST_SERIAL`). None carries user input.

---

### 5. Surprises

- **S-A1:** not covered by §5.4: **SQLite triggers that are not FTS.**
  - IdentityStore 824 and 830, `trg_hub_sealing_on_status` and `trg_hub_sealing_on_delete`, use the SQLite `CREATE TRIGGER IF NOT EXISTS … BEGIN …; END` syntax.
  - Postgres needs a PL/pgSQL function plus `CREATE TRIGGER … FOR EACH ROW [WHEN (…)] EXECUTE FUNCTION`, and it has no `IF NOT EXISTS` for triggers. The exact rewrite is in baseline I.
  - Behaviour is the same, because `AFTER UPDATE OF status` fires whenever `status` is in the SET list, as in SQLite.
  - The trigger's real callers are 413 (`setStatus`) and the `DO UPDATE SET status = 'ACTIVE'` at 296, which never matches `WHEN`. Grep other files for UPDATEs and DELETEs on `hub_devices` that depend on it.
  - Proposed new §5.4 row: "SQLite `CREATE TRIGGER` → plpgsql function + `DROP TRIGGER IF EXISTS` / `CREATE TRIGGER … EXECUTE FUNCTION` (or `CREATE OR REPLACE TRIGGER`, PG ≥ 14)".
- **S-A2:** not covered by §5.4: **`INTEGER PRIMARY KEY` without AUTOINCREMENT.** In SQLite this is a rowid alias and auto-assigns values when the column is omitted.
  - The three sites are `hub_cert_history.serial`, `hub_revocation_lists.version` and `directory_state.id`. Every insert supplies the value explicitly, so they map to plain `BIGINT PRIMARY KEY` with no identity.
  - Proposed row: "`INTEGER PRIMARY KEY` (no AUTOINCREMENT): `BIGINT PRIMARY KEY`, plus identity only if some insert omits the column (check each site)".
  - For `hub_revocation_lists`, check the inserts at `auth/SqliteRevocationService.kt:251/337`. They supply the version but run `SELECT MAX(version)` first, so they belong to another part.
- **S-A3:** not covered by §5.4: **detecting a column by running a query that fails** (`load`, 1708–1715). §5.4 maps `PRAGMA table_info`, not this pattern. Fix: delete it, since the baseline has the columns, or use `information_schema.columns`. It is outside a transaction, so no abort hazard exists today.
- **S-A4:** not covered by §5.4: **the importer must keep the order the `rowid` gave.**
  - The new `row_seq` identity columns (§5.4 rowid row) must be filled by `migrate-from-sqlite` (§5.7) from SQLite's `rowid`.
  - The import should use `INSERT … OVERRIDING SYSTEM VALUE`, or explicit values that work with `GENERATED BY DEFAULT`.
  - It must then run `SELECT setval(pg_get_serial_sequence('<t>','row_seq'), max(row_seq))`.
  - Otherwise departments, members, group-member lists and same-timestamp groups or join requests come back in a different order, and later inserts collide with imported `row_seq` values.
  - The same applies to `hub_revocations.id`.
  - Tables affected: dir_departments, dir_group_members, dir_groups, dir_members, dir_join_requests.
- **S-A5:** not covered by §5.4: **a write outside any transaction.**
  - `load` runs the INSERT OR REPLACE into `directory_state` at 1778 on a plain `withConnection`.
  - §5.3 says every write transaction takes the advisory lock, but this autocommit write would not.
  - It runs only at startup and only when the row is missing, so the risk is small. The proposal is to wrap it in `immediate`, or accept it in the ADR-394 amendment.
- **S-A6:** an observation, not a mapping gap: **one directory mutation is several separate transactions.**
  - `bumpVersionLocked` (413), `recordTombstoneLocked` (431), `clearTombstoneLocked` (445), the main `persist` and the statement `persist` (1117) each call `db.immediate` separately, so each takes the M1 advisory lock separately.
  - A failure between them leaves the database partly written, for example with the version bumped but no row change. That already happens today on SQLite, so it is unchanged behaviour.
  - Calls never nest (no `persist` inside a `persist` block), so the 1-connection test pool cannot deadlock.
  - `persist` is called while holding the in-memory `ReentrantReadWriteLock` write lock, so in M1 that thread waits on the advisory lock while holding the JVM lock.
- **S-A7:** not covered by §5.4: **`ESCAPE '\'` (IdentityStore 371) relies on `standard_conforming_strings = on`.** That is the Postgres default since 9.1. With it off, `'\'` is a malformed literal. M1 should assert the setting at startup or in the test helper.
- **S-A8:** **`GROUP BY` on an output alias whose expression contains a bind parameter** (IdentityStore 231, `GROUP BY invite_state` over `CASE … WHEN expires_at < ? …`). Postgres allows output aliases in GROUP BY, so it is expected to work, but this is **unsure** until it runs on Postgres. A safe rewrite wraps it in a subquery: `SELECT invite_state, COUNT(*) FROM (SELECT CASE … END AS invite_state FROM hub_invites …) s GROUP BY invite_state`.
- **S-A9:** **an unchunked `IN (…)` list** (IdentityStore 531, `listDeviceReplacements`).
  - pgjdbc limits one statement to 32767 bind parameters in older drivers and 65535 by protocol.
  - SQLite's default limit is 32766, so behaviour is about the same. Callers are probably bounded but were not checked here.
  - Chunk it the way `sealingKeys` (473) chunks at 400.
- **S-A10:** Postgres returns `BIGINT` as `Long`, and every reader handles that. `getInt` on int8 converts, `getObject(…) as Number` works, and `COUNT(*)` read with `getInt` at IdentityStore 232 is fine. Integer parameters bound with `setInt` into BIGINT columns are widened implicitly. **No change needed**, and this is recorded only so nobody "fixes" it.


---

## Part B — Table 1, SQL inventory: announcements, files, admin


Files covered (paths relative to `server/src/main/kotlin/com/transfer/flash/server/`):

- `announcements/AnnouncementStore.kt` (1041 lines, read in full)
- `files/FileStore.kt` (862 lines, read in full)
- `admin/AdminAuthService.kt` (1078 lines, read in full)

Read for context only (not my files): `storage/SqlSupport.kt`, `storage/Tx.kt`, `storage/ServerDatabase.kt`, `storage/Migrations.kt`.

Wrapper legend:
- **withTransaction**: `ServerDatabase.withTransaction` (`BEGIN IMMEDIATE`).
- **immediate**: `Tx.kt` `immediate` (`BEGIN IMMEDIATE`).
- **Migrator tx**: `Migrator.applyStep` runs every `Migration.apply` inside its own `BEGIN IMMEDIATE` (`storage/Migrations.kt:83`), together with the version bump.
- **none**: `withConnection`, autocommit.

Method used: every line was read, then cross-checked with grep. The grep looked for `rowid|LIKE|OR IGNORE|OR REPLACE|sqlite_master|IS NULL|MATCH|fts5|PRAGMA|GROUP_CONCAT|strftime|datetime|last_insert|AUTOINCREMENT|BLOB|REAL|catch|SQLITE_|errorCode|message.contains|UNIQUE`.

---

### 1. `announcements/AnnouncementStore.kt`

#### 1.1 Statement table

| Line | Kind | Tables | SQLite-only constructs | Postgres rewrite per §5.4 | Transaction wrapper |
|---|---|---|---|---|---|
| 57 | INSERT | announcement_state | `INSERT OR IGNORE`; **interpolated value** `'${UUID.randomUUID()}'` (server-generated, not user input) | `INSERT INTO announcement_state(key, value) VALUES ('epoch', ?) ON CONFLICT (key) DO NOTHING` with the UUID bound as a parameter. Conflict target is the PK `announcement_state(key)`. | none (`initEpochAndSeqIfMissing`, `createStatement().execute`) |
| 60 | INSERT | announcement_state | `INSERT OR IGNORE` | `INSERT INTO announcement_state(key, value) VALUES ('seq', '0') ON CONFLICT (key) DO NOTHING`. Conflict target is the PK `key`. | none (`initEpochAndSeqIfMissing`) |
| 128 | INSERT | announcement | none | unchanged. Nullable binds: `setString(3, null)` and `setNull(13/14, Types.INTEGER)` are typed and in an assignment context, so no cast is needed. | withTransaction (`createAnnouncement`) |
| 157 | INSERT | announcement_request | `INSERT OR REPLACE` | `INSERT INTO announcement_request (client_request_id, author_kind, author_ref, scope, department_id, announcement_id, created_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (client_request_id, author_kind, author_ref, scope, department_id) DO UPDATE SET announcement_id = EXCLUDED.announcement_id, created_at = EXCLUDED.created_at`. **No reliance on delete-then-insert:** all 7 columns are supplied (no defaults are reset), the table has no FK, and no trigger is on it (the FTS triggers are on `announcement`). The conflict is reachable only when a request row exists whose announcement is gone (`getByIdInternal` returns null at 112–113). | withTransaction (`createAnnouncement`) |
| 241 | UPDATE | announcement | none | unchanged (`setNull(…, Types.INTEGER)` is typed) | withTransaction (`updateAnnouncement`) |
| 302 | UPDATE | announcement | none | unchanged | withTransaction (`deleteAnnouncement`) |
| 359 | UPDATE | announcement | none | unchanged | withTransaction (`setPinned`) |
| 434 | SELECT | announcement | none | unchanged (`SELECT *` will also return the new `search` column, which is harmless because `readItem` reads by name) | none (`getChangesFeed`) |
| 441 | SELECT | announcement | none | unchanged (`callerDeptId ?: ""` is never null) | none (`getChangesFeed`) |
| 477 | SELECT | announcement | none | unchanged | none (`getChangesFeed`) |
| 484 | SELECT | announcement | none | unchanged | none (`getChangesFeed`) |
| 598 | SELECT | announcement, announcement_fts | FTS5 `MATCH`; `rowid` join `a.rowid = fts.rowid`; **interpolated** `$pagePredicate` (literals and `?` only, see 541/577–579) | `SELECT a.* FROM announcement a WHERE a.search @@ to_tsquery('simple', ?) AND $pagePredicate`. The `?` is built in Kotlin: tokens of `[\p{L}\p{N}]+`, each turned into `token:*`, joined with ` & `. This replaces `escapeFts5Query` (893–899), which emits `"tok"* "tok2"*`. The join disappears, so **no `row_seq` is needed on `announcement`**: rowid was used only to link the FTS table. | none (`searchAnnouncements`) |
| 613 | SELECT | announcement | `LIKE` ×2, `ESCAPE '\'` present; **interpolated** `$pagePredicate` | `SELECT a.* FROM announcement a WHERE (a.title ILIKE ? ESCAPE '\' OR a.body ILIKE ? ESCAPE '\') AND $pagePredicate`. **Case-insensitivity matters** (user-facing search). SQLite folds ASCII only; ILIKE folds Unicode, which is broader and acceptable. `'\'` is valid with `standard_conforming_strings=on` (the PG default). | none (`searchAnnouncements`) |
| 623 | SELECT | announcement | **interpolated** `$pagePredicate` | unchanged. `(a.created_at, a.id) < (?, ?)` (line 569) is a row-value comparison that PG supports. | none (`searchAnnouncements`) |
| 677 | DELETE | announcement | none | unchanged. Today this fires FTS trigger `trg_announcement_ad`; in PG nothing fires. | withTransaction (`purgeExpiredAndOldTombstones`) |
| 685 | DELETE | announcement | none | unchanged | withTransaction (`purgeExpiredAndOldTombstones`) |
| 697 | SELECT | announcement | none | unchanged | withTransaction (`purgeExpiredAndOldTombstones`) |
| 705 | UPDATE | announcement | none | unchanged | withTransaction (`purgeExpiredAndOldTombstones`) |
| 759 | SELECT | announcement | `(? IS NULL OR id != ?)`. The param is `excludeId`, which is **null** from `createAnnouncement` (line 120). | `… AND (CAST(? AS TEXT) IS NULL OR id <> CAST(? AS TEXT))`. It is bound with `setString(null)`, which pgjdbc types as VARCHAR, but §5.4 requires the cast anyway. | withTransaction (`checkPinLimit`, called from `createAnnouncement`, `updateAnnouncement`, `setPinned`) |
| 766 | SELECT | announcement | `(? IS NULL OR id != ?)`, same as 759 | `… AND (CAST(? AS TEXT) IS NULL OR id <> CAST(? AS TEXT))` | withTransaction (`checkPinLimit`) |
| 796 | UPDATE | announcement_state | `CAST(value AS INTEGER)` (see Surprise S-A1) | `UPDATE announcement_state SET value = CAST(CAST(value AS BIGINT) + 1 AS TEXT) WHERE key = 'seq'`. Optionally add `RETURNING value` and drop the read at 802. | withTransaction (`nextSeq`, called from `createAnnouncement`, `updateAnnouncement`, `deleteAnnouncement`, `setPinned`, `purgeExpiredAndOldTombstones`) |
| 802 | SELECT | announcement_state | none | unchanged | `readState`. Inside withTransaction via `nextSeq`; none via `currentEpoch`, `currentSeq` and `getChangesFeed` |
| 819 | SELECT | announcement_request | none | unchanged | withTransaction (`findByClientRequestId` ← `createAnnouncement`) |
| 835 | DELETE | announcement_request | none | unchanged | withTransaction (`pruneOldRequests` ← `createAnnouncement`, `purgeExpiredAndOldTombstones`) |
| 842 | SELECT | announcement | none | unchanged | `getByIdInternal`. Inside withTransaction via create/update/delete/setPinned; none via `getAnnouncement` |
| 883 | SELECT | sqlite_master | `sqlite_master` | Per §5.4: `SELECT count(*) FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'announcement' AND column_name = 'search'`. **Recommended:** delete `hasFtsTable`, because the PG baseline always creates the column. | none (`hasFtsTable` ← `searchAnnouncements`) |
| 917 | DDL | announcement | `INTEGER` ×9 | See the baseline DDL in 1.1a | Migrator tx (migration 1) |
| 940 | DDL | announcement | none | unchanged (`CREATE INDEX IF NOT EXISTS idx_announcement_scope_seq …`) | Migrator tx (migration 1) |
| 941 | DDL | announcement | none | unchanged (a `DESC` index is supported) | Migrator tx (migration 1) |
| 944 | DDL | announcement_state | none | unchanged (`key`/`value` are non-reserved words in PG) | Migrator tx (migration 1) |
| 952 | DDL | announcement_request (v1) | `INTEGER` | Superseded by line 1010 in the squashed baseline | Migrator tx (migration 1) |
| 959 | DDL | announcement_request | none | Superseded (index recreated at 1031) | Migrator tx (migration 1) |
| 967 | DDL | announcement_fts | FTS5 `CREATE VIRTUAL TABLE … USING fts5(…, content='announcement', content_rowid='rowid')`; `rowid` | **Removed.** Replaced by the generated `search` column and its GIN index (1.1a). | Migrator tx (migration 1, inside try/catch, see §3) |
| 977 | DDL (trigger) | announcement → announcement_fts | FTS5 trigger; `new.rowid` | **Removed** (the generated column keeps itself current) | Migrator tx (migration 1, try/catch) |
| 984 | DDL (trigger) | announcement → announcement_fts | FTS5 `'delete'` command; `old.rowid` | **Removed** | Migrator tx (migration 1, try/catch) |
| 991 | DDL (trigger) | announcement → announcement_fts | FTS5 `'delete'` + insert; `old.rowid`/`new.rowid` | **Removed** | Migrator tx (migration 1, try/catch) |
| 1007 | DDL | announcement_request → _v1 | `ALTER TABLE … RENAME TO` | Not needed in the squashed baseline | Migrator tx (migration 2) |
| 1010 | DDL | announcement_request | `INTEGER` | Baseline (1.1a) | Migrator tx (migration 2) |
| 1024 | INSERT…SELECT | announcement_request, announcement_request_v1, announcement | positional `INSERT … SELECT` | Not needed in the squashed baseline (data move belongs to `migrate-from-sqlite`, §5.7) | Migrator tx (migration 2) |
| 1030 | DDL | announcement_request_v1 | none | Not needed | Migrator tx (migration 2) |
| 1031 | DDL | announcement_request | No `IF NOT EXISTS` | Baseline: `CREATE INDEX IF NOT EXISTS idx_announcement_req_created ON announcement_request(created_at)` | Migrator tx (migration 2) |

String-built SQL (all flagged; no table name is interpolated anywhere):
- Line 57 interpolates a UUID value.
- Line 541 builds `IN (?,?,…)` from the size of `consoleDepartments`, with placeholders only.
- Lines 565–570 and 577–579 splice `$cursorClause`, `$visibilityClause` and `$filterClause`, which hold literals and `?` only (SEC-D16-01 comment at 535).
- That predicate is spliced into the statements at 598, 613 and 623.

##### 1.1a Postgres baseline DDL, component `announcements` (version 1, replaces SQLite versions 1–2)

```sql
CREATE TABLE IF NOT EXISTS announcement (
    id TEXT PRIMARY KEY,
    scope TEXT NOT NULL,
    department_id TEXT,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    author_kind TEXT NOT NULL,
    author_ref TEXT NOT NULL,
    author_name TEXT NOT NULL,
    author_role TEXT NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    edited BIGINT NOT NULL DEFAULT 0,
    pinned BIGINT NOT NULL DEFAULT 0,
    pinned_at BIGINT,
    expires_at BIGINT,
    deleted_at BIGINT,
    seq BIGINT NOT NULL,
    kind TEXT NOT NULL DEFAULT 'text',
    flags BIGINT NOT NULL DEFAULT 0,
    search tsvector GENERATED ALWAYS AS (to_tsvector('simple', coalesce(title,'') || ' ' || coalesce(body,''))) STORED
);
CREATE INDEX IF NOT EXISTS idx_announcement_scope_seq ON announcement(scope, department_id, seq);
CREATE INDEX IF NOT EXISTS idx_announcement_created ON announcement(created_at DESC);
CREATE INDEX IF NOT EXISTS idx_announcement_search ON announcement USING GIN (search);
CREATE TABLE IF NOT EXISTS announcement_state (key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS announcement_request (
    client_request_id TEXT NOT NULL,
    author_kind TEXT NOT NULL,
    author_ref TEXT NOT NULL,
    scope TEXT NOT NULL,
    department_id TEXT NOT NULL,
    announcement_id TEXT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (client_request_id, author_kind, author_ref, scope, department_id)
);
CREATE INDEX IF NOT EXISTS idx_announcement_req_created ON announcement_request(created_at);
```

The real FTS column names are `title` and `body`, read from lines 968–969. `to_tsvector(regconfig, text)` is IMMUTABLE, so a generated column may use it. The SQLite import version for §5.7 is `announcements = 2`.

#### 1.2 Integer columns

| Table.column | Class |
|---|---|
| announcement.created_at | ms timestamp |
| announcement.updated_at | ms timestamp |
| announcement.edited | boolean 0/1 |
| announcement.pinned | boolean 0/1 |
| announcement.pinned_at | ms timestamp (nullable) |
| announcement.expires_at | ms timestamp (nullable) |
| announcement.deleted_at | ms timestamp (nullable; non-null means tombstone) |
| announcement.seq | id (monotonic change sequence) |
| announcement.flags | other (bit flags, always 0 today) |
| announcement_request.created_at | ms timestamp |

There are 10 columns in the final schema. Also note that `announcement_state.value` is TEXT but holds the integer `seq`; see S-A1.

#### 1.3 Error handling

- **SQLite code or message checks:** none.
- **try/catch inside a transaction, 963–1003, migration 1:** this catch is inside the Migrator tx (`Migrations.kt:83`).
  ```kotlin
  963  try {
  964      conn.createStatement().use { st ->
  967          CREATE VIRTUAL TABLE IF NOT EXISTS announcement_fts USING fts5(
  998  } catch (t: Throwable) {
  999      LoggerFactory.getLogger(AnnouncementStore::class.java).warn(
  ```
  On PG a failed statement here would abort the migration transaction. The swallowed error would then make the `schema_migrations` upsert fail with "current transaction is aborted".
  **Fix:** delete the block. The PG baseline creates `search` and its GIN index unconditionally, with no try/catch.
- **Catches outside a transaction (safe on PG, autocommit):**
  - **596–607** (`searchAnnouncements`, withConnection): an FTS query failure falls back to LIKE.
    ```kotlin
    596  try {
    603      items += conn.query(sql, ftsQuery, *boundPageParams, map = ::readItem)
    605  } catch (_: Exception) {
    606      searchedWithFts = false
    ```
    With tokens limited to `\p{L}\p{N}`, `to_tsquery` cannot raise a syntax error, so the catch can go. If kept, it must never run inside a transaction.
  - **882–890** (`hasFtsTable`, withConnection): the catch can be removed together with the function.

---

### 2. `files/FileStore.kt`

#### 2.1 Statement table

| Line | Kind | Tables | SQLite-only constructs | Postgres rewrite per §5.4 | Transaction wrapper |
|---|---|---|---|---|---|
| 137 | INSERT | file_blob | none | unchanged. Nullable `setString(3/4/10, null)` is typed VARCHAR and in an assignment context, so no cast is needed. | withTransaction (`create`) |
| 160 | INSERT (batch) | file_recipient | `INSERT OR IGNORE` | `INSERT INTO file_recipient(file_id, device_id) VALUES (?, ?) ON CONFLICT (file_id, device_id) DO NOTHING`. The conflict target is the PK `(file_id, device_id)` (line 814). It practically never fires: the recipients are distinct and the `file_id` is new. | withTransaction (`create`) |
| 265 | INSERT | file_chunk | none | unchanged | withTransaction (`putChunk`) |
| 274 | UPDATE | file_blob | none | unchanged | withTransaction (`putChunk`) |
| 326 | UPDATE | file_blob | none | unchanged | withTransaction (`complete`) |
| 414 | SELECT | file_blob | none | unchanged | none (`sweep`) |
| 469 | SELECT | file_blob | none | unchanged | none (`reconcile`) |
| 479 | SELECT | file_chunk | none | unchanged | withTransaction (`reconcile`) |
| 487 | DELETE (batch) | file_chunk | none | unchanged | withTransaction (`reconcile`) |
| 497 | UPDATE | file_blob | none | unchanged | withTransaction (`reconcile`) |
| 513 | SELECT | file_blob | none | unchanged | none (`reconcile`) |
| 539 | SELECT | file_blob | none | unchanged. `SUM(bigint)` returns NUMERIC in PG, and `getLong` converts it (S-F1). | none (`stats`) |
| 556 | SELECT | file_blob | none | unchanged (same SUM note) | none (`stats`) |
| 580 | SELECT | file_recipient | none | unchanged | none (`access` ← `status`, `readChunk`) |
| 614 | SELECT | file_recipient | none | unchanged. `ORDER BY device_id` depends on collation (S-X1). | `statusDto`. Inside withTransaction via `complete`; none via `status` |
| 666 | DELETE | file_chunk | none | unchanged | withTransaction (`deleteBlobRows` ← `cancel`, `sweep`) |
| 670 | DELETE | file_recipient | none | unchanged | withTransaction (`deleteBlobRows`) |
| 674 | DELETE | file_blob | none | unchanged | withTransaction (`deleteBlobRows`) |
| 681 | SELECT | file_blob | **interpolated** `$where`. The callers pass only the constants `"sender_device_id = ?"` (124) and `"1 = 1"` (128). | unchanged (SUM → NUMERIC, read by `getLong`) | withTransaction (`sumBytes` ← `create`) |
| 699 | SELECT | file_blob | none | unchanged | withTransaction (`countFiles` ← `create`) |
| 707 | SELECT | file_chunk | none | unchanged | withTransaction (`chunkTotals` ← `complete`) |
| 716 | SELECT | file_blob | none | unchanged | `selectBlob`. Inside withTransaction via `create`, `putChunk` (2nd), `complete` and `cancel`; none via `putChunk` (pre-check), `status` and `readChunk` |
| 742 | SELECT | file_chunk | none | unchanged | `selectChunk`. Inside withTransaction via `putChunk` (2nd); none via the `putChunk` pre-check and `readChunk` |
| 792 | DDL | file_blob | `INTEGER` ×9 | Baseline 2.1a | Migrator tx (migration 1) |
| 813 | DDL | file_recipient | none | unchanged | Migrator tx (migration 1) |
| 818 | DDL | file_chunk | `INTEGER` ×2 | Baseline 2.1a | Migrator tx (migration 1) |
| 827 | DDL | file_blob | none | unchanged | Migrator tx (migration 1) |
| 828 | DDL | file_blob | none | unchanged | Migrator tx (migration 1) |
| 829 | DDL | file_recipient | none | unchanged | Migrator tx (migration 1) |

String-built SQL: only line 681 (`$where`). No table name is interpolated.

##### 2.1a Postgres baseline DDL, component `files` (version 1; SQLite import version `files = 1`)

```sql
CREATE TABLE IF NOT EXISTS file_blob (
    file_id TEXT PRIMARY KEY,
    sender_device_id TEXT NOT NULL,
    group_id TEXT,
    target_device_id TEXT,
    state TEXT NOT NULL,
    total_bytes BIGINT NOT NULL,
    chunk_size BIGINT NOT NULL,
    chunk_count BIGINT NOT NULL,
    sha256 TEXT NOT NULL,
    name_hint TEXT,
    received_chunks BIGINT NOT NULL DEFAULT 0,
    received_bytes BIGINT NOT NULL DEFAULT 0,
    created_at BIGINT NOT NULL,
    upload_expires_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL DEFAULT 0,
    completed_at BIGINT
);
CREATE TABLE IF NOT EXISTS file_recipient (file_id TEXT NOT NULL, device_id TEXT NOT NULL, PRIMARY KEY(file_id, device_id));
CREATE TABLE IF NOT EXISTS file_chunk (file_id TEXT NOT NULL, idx BIGINT NOT NULL, bytes BIGINT NOT NULL, sha256 TEXT NOT NULL, PRIMARY KEY(file_id, idx));
CREATE INDEX IF NOT EXISTS file_blob_state ON file_blob(state, expires_at);
CREATE INDEX IF NOT EXISTS file_blob_sender ON file_blob(sender_device_id, state);
CREATE INDEX IF NOT EXISTS file_recipient_device ON file_recipient(device_id);
```

#### 2.2 Integer columns

| Table.column | Class |
|---|---|
| file_blob.total_bytes | count/size |
| file_blob.chunk_size | count/size |
| file_blob.chunk_count | count/size |
| file_blob.received_chunks | count/size |
| file_blob.received_bytes | count/size |
| file_blob.created_at | ms timestamp |
| file_blob.upload_expires_at | ms timestamp |
| file_blob.expires_at | ms timestamp (0 = not set yet, sentinel) |
| file_blob.completed_at | ms timestamp (nullable) |
| file_chunk.idx | id (chunk ordinal) |
| file_chunk.bytes | count/size |

There are 11 columns.

#### 2.3 Error handling

- **SQLite code or message checks:** none.
- **try/catch around a SQL statement inside a transaction:** none. The only catch inside a transaction lambda is `publishChunkFile` at 649–653: a `Files.move` ATOMIC_MOVE fallback, which runs no SQL and so does not affect PG.
  ```kotlin
  649  try {
  650      Files.move(staged.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
  651  } catch (_: Exception) {
  ```
- **Catches that wrap a whole `withTransaction`/`withConnection` from outside:** 170, 283 (rethrows), 292, 336, 353, 381, 401, 430, 445, 524, 569. They are safe because the transaction has already rolled back when they run.

---

### 3. `admin/AdminAuthService.kt`

#### 3.1 Statement table

All DML goes through `SqlSupport` (`query`/`queryOne`/`update`/`scalarLong`). A null parameter is bound with `setNull(idx, Types.NULL)`, which pgjdbc sends as UNSPECIFIED.

| Line | Kind | Tables | SQLite-only constructs | Postgres rewrite per §5.4 | Transaction wrapper |
|---|---|---|---|---|---|
| 160 | DDL | admin_users | `INTEGER` ×3 | Baseline 3.1a | Migrator tx (migration 1) |
| 165 | DDL | admin_sessions | `INTEGER` ×3 | Baseline 3.1a | Migrator tx (migration 1) |
| 168 | DDL | admin_sessions | none | unchanged | Migrator tx (migration 1) |
| 169 | DDL | admin_lockouts | `INTEGER` ×3 | Baseline 3.1a | Migrator tx (migration 1) |
| 170 | DDL | admin_recovery | `INTEGER` ×2 | Baseline 3.1a | Migrator tx (migration 1) |
| 171 | DDL | admin_recovery | none | unchanged | Migrator tx (migration 1) |
| 172 | DDL | admin_settings | `INTEGER` | Baseline 3.1a | Migrator tx (migration 1) |
| 178 | DDL | admin_console_keys | `INTEGER` | Baseline 3.1a | Migrator tx (migration 2) |
| 181 | DDL | admin_console_keys | none | unchanged | Migrator tx (migration 2) |
| 185 | DDL | admin_users | `ALTER TABLE ADD COLUMN` (portable) | Folded into the baseline | Migrator tx (migration 3) |
| 189 | DDL | admin_users | `ALTER … ADD COLUMN … NOT NULL DEFAULT ''` | Folded into the baseline | Migrator tx (migration 4) |
| 190 | DDL | admin_users | `ALTER … ADD COLUMN` | Folded into the baseline | Migrator tx (migration 4) |
| 192 | DDL | admin_user_departments | `INTEGER` | Baseline 3.1a | Migrator tx (migration 4) |
| 195 | DDL | admin_user_departments | none | unchanged | Migrator tx (migration 4) |
| 258 | SELECT | admin_users | none | unchanged | none (`hasAdmins`) |
| 342 | SELECT | admin_users | none | unchanged | immediate (`consumeSetupToken`) |
| 382 | DELETE | admin_lockouts | none | unchanged | none (`authenticate`; autocommit write, S-X2) |
| 384 | UPDATE | admin_users | none | unchanged | none (`authenticate`; S-X2) |
| 403 | UPDATE | admin_users | none | unchanged. The conditional `last_totp_step < ?` stays replay-safe under PG READ COMMITTED (the row lock is taken and the WHERE re-checked). | none (`consumeTotp`; S-X2) |
| 425 | UPDATE | admin_recovery | none | unchanged (`used_at IS NULL` is a column, not a param; same row-lock argument as 403) | none (`consumeRecoveryCode`; S-X2) |
| 437 | DELETE | admin_lockouts | none | unchanged | immediate (`reserve`) |
| 441 | SELECT | admin_lockouts | none | unchanged | immediate (`reserve`) |
| 455 | INSERT | admin_lockouts | `ON CONFLICT(key) DO UPDATE SET … = excluded.…`, which PG already accepts | unchanged | immediate (`reserve`) |
| 466 | DELETE | admin_lockouts | none | unchanged | none (`resetLockout`; S-X2) |
| 472 | SELECT | admin_lockouts | none | unchanged | none (`isLockedOut`) |
| 493 | DELETE | admin_sessions | none | unchanged | immediate (`createSession`) |
| 497 | DELETE | admin_sessions | none (`NOT IN (SELECT … ORDER BY … LIMIT ?)` is valid in PG) | unchanged | immediate (`createSession`) |
| 502 | INSERT | admin_sessions | none | unchanged | immediate (`createSession`) |
| 514 | SELECT | admin_sessions | none | unchanged | none (`validateSession`) |
| 523 | UPDATE | admin_sessions | none | unchanged | none (`validateSession`; S-X2) |
| 532 | DELETE | admin_sessions | none | unchanged | none (`invalidateSession`; S-X2) |
| 537 | DELETE | admin_sessions | none | unchanged | none (`sweepSessions`; S-X2) |
| 541 | SELECT | admin_sessions | **string-built**: an optional `" WHERE username = ?"` is concatenated (literal) | unchanged | none (`listSessions`) |
| 550 | DELETE | admin_sessions | none (`substr` exists in PG) | unchanged | none (`revokeSession`; S-X2) |
| 552 | DELETE | admin_sessions | none | unchanged | none (`revokeSession`; S-X2) |
| 557 | DELETE | admin_sessions | none | unchanged | none (`revokeAllSessions`; S-X2) |
| 564 | SELECT | admin_users | none | unchanged (`ORDER BY created_at, username` depends on collation, S-X1) | none (`listAdmins`) |
| 574 | SELECT | admin_users | none | unchanged | immediate (`createAdmin`) |
| 583 | UPDATE | admin_users | none | unchanged | none (`setPassword`; S-X2) |
| 613 | DELETE | admin_lockouts | none | unchanged | none (`changeOwnPasswordLimited`; S-X2) |
| 621 | SELECT | admin_users | none | unchanged | immediate (`setDisabled`) |
| 624 | UPDATE | admin_users | none | unchanged | immediate (`setDisabled`) |
| 632 | UPDATE | admin_users | none. **Nullable param:** `deviceId?.trim()?.ifBlank { null }` is bound as `Types.NULL`. | unchanged. Assignment context, so PG infers the type from the column; use typed `bindNull(VARCHAR)` per §5.4. | none (`bindDevice`; S-X2) |
| 638 | UPDATE | admin_users | none | unchanged | none (`bindApprover`; S-X2) |
| 644 | UPDATE | admin_users | none (literal NULL) | unchanged | none (`clearApprover`; S-X2) |
| 649 | UPDATE | admin_users | none | unchanged | none (`clearEnrolledDevice`; S-X2) |
| 654 | UPDATE | admin_users | none | unchanged | none (`clearLinkedDevice`; S-X2) |
| 668 | SELECT | admin_users | none | unchanged | immediate (`registerConsoleKey`) |
| 669 | DELETE | admin_console_keys | none | unchanged | immediate (`registerConsoleKey`) |
| 671 | INSERT | admin_console_keys | none. **Nullable param:** `label` (`Types.NULL`). | unchanged (assignment context); typed `bindNull(VARCHAR)` | immediate (`registerConsoleKey`) |
| 674 | UPDATE | admin_users | none | unchanged | immediate (`registerConsoleKey`) |
| 681 | SELECT | admin_console_keys | none | unchanged | none (`consoleKey`) |
| 691 | UPDATE | admin_users | none | unchanged | immediate (`resetTotp`) |
| 693 | DELETE | admin_sessions | none | unchanged | immediate (`resetTotp`) |
| 694 | DELETE | admin_lockouts | none | unchanged | immediate (`resetTotp`) |
| 707 | DELETE | admin_recovery | none | unchanged | immediate (`generateRecoveryCodes`) |
| 709 | INSERT | admin_recovery | none | unchanged | immediate (`generateRecoveryCodes`) |
| 716 | SELECT | admin_recovery | none | unchanged | none (`recoveryCodesRemaining`) |
| 736 | SELECT | admin_users | none | unchanged | immediate (`breakGlassReset`) |
| 739 | UPDATE | admin_users | none | unchanged | immediate (`breakGlassReset`) |
| 745 | DELETE | admin_sessions | none | unchanged | immediate (`breakGlassReset`) |
| 746 | DELETE | admin_lockouts | none | unchanged | immediate (`breakGlassReset`) |
| 753 | SELECT | admin_settings | none | unchanged | none (`getSetting`) |
| 758 | INSERT | admin_settings | `ON CONFLICT(key) DO UPDATE SET … = excluded.…`, which PG already accepts | unchanged | none (`putSetting`; S-X2) |
| 766 | SELECT | admin_settings | none | unchanged (`ORDER BY key` depends on collation, S-X1) | none (`allSettings`) |
| 897 | SELECT | admin_users | none | unchanged | immediate (`sealLegacySecrets`) |
| 901 | UPDATE | admin_users | none | unchanged | immediate (`sealLegacySecrets`) |
| 909 | SELECT | admin_users | none | unchanged | none (`loadAdmin`) |
| 928 | INSERT | admin_users | none. **Nullable params:** `enrolledDeviceId`, `createdBy`, `approverDeviceId`, `linkedDeviceId` (`Types.NULL`). | unchanged (assignment context); typed `bindNull(VARCHAR)` | `insertAdmin`. Inside immediate via `consumeSetupToken`, `createAdmin`, `breakGlassReset` and `createHead`; none via `addAdminDirectlyForTesting` |
| 937 | DELETE | admin_users | none | unchanged | none (`addAdminDirectlyForTesting`; DELETE + INSERT run as two autocommit statements, test only) |
| 946 | SELECT | admin_user_departments | none | unchanged | none (`headDepartments`) |
| 957 | SELECT | admin_users | none | unchanged | immediate (`setHeadDepartments`) |
| 958 | DELETE | admin_user_departments | none | unchanged | immediate (`setHeadDepartments`) |
| 961 | INSERT | admin_user_departments | none | unchanged | immediate (`setHeadDepartments`) |
| 968 | DELETE | admin_user_departments | none | unchanged | none (`removeDepartmentScopes`; S-B2) |
| 993 | SELECT | admin_users | none | unchanged | immediate (`createHead`) |

No `? IS NULL` site exists in this file.

##### 3.1a Postgres baseline DDL, component `admin` (version 1; SQLite import version `admin = 4`)

```sql
CREATE TABLE IF NOT EXISTS admin_users(
    username TEXT PRIMARY KEY,
    password_hash TEXT NOT NULL,
    totp_secret TEXT NOT NULL,
    role TEXT NOT NULL,
    enrolled_device_id TEXT,
    disabled BIGINT NOT NULL DEFAULT 0,
    last_totp_step BIGINT NOT NULL DEFAULT -1,
    created_at BIGINT NOT NULL,
    created_by TEXT,
    approver_device_id TEXT,
    display_name TEXT NOT NULL DEFAULT '',
    linked_device_id TEXT
);
CREATE TABLE IF NOT EXISTS admin_sessions(token_hash TEXT PRIMARY KEY, username TEXT NOT NULL, role TEXT NOT NULL, created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL, last_seen BIGINT NOT NULL, csrf_token TEXT NOT NULL, ip TEXT);
CREATE INDEX IF NOT EXISTS idx_admin_sessions_user ON admin_sessions(username);
CREATE TABLE IF NOT EXISTS admin_lockouts(key TEXT PRIMARY KEY, failures BIGINT NOT NULL, locked_until BIGINT NOT NULL, updated_at BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS admin_recovery(code_hash TEXT PRIMARY KEY, username TEXT NOT NULL, created_at BIGINT NOT NULL, used_at BIGINT);
CREATE INDEX IF NOT EXISTS idx_admin_recovery_user ON admin_recovery(username);
CREATE TABLE IF NOT EXISTS admin_settings(key TEXT PRIMARY KEY, value TEXT NOT NULL, updated_at BIGINT NOT NULL, updated_by TEXT);
CREATE TABLE IF NOT EXISTS admin_console_keys(key_id TEXT PRIMARY KEY, username TEXT NOT NULL, spki TEXT NOT NULL, label TEXT, created_at BIGINT NOT NULL);
CREATE INDEX IF NOT EXISTS idx_admin_console_keys_user ON admin_console_keys(username);
CREATE TABLE IF NOT EXISTS admin_user_departments(username TEXT NOT NULL, department_id TEXT NOT NULL, added_by TEXT NOT NULL, added_at BIGINT NOT NULL, PRIMARY KEY(username, department_id));
CREATE INDEX IF NOT EXISTS idx_admin_user_departments_dept ON admin_user_departments(department_id);
```

#### 3.2 Integer columns

| Table.column | Class |
|---|---|
| admin_users.disabled | boolean 0/1 |
| admin_users.last_totp_step | other (TOTP step = unix seconds / 30; -1 = never) |
| admin_users.created_at | ms timestamp |
| admin_sessions.created_at | ms timestamp |
| admin_sessions.expires_at | ms timestamp |
| admin_sessions.last_seen | ms timestamp |
| admin_lockouts.failures | count/size |
| admin_lockouts.locked_until | ms timestamp (0 = not locked) |
| admin_lockouts.updated_at | ms timestamp |
| admin_recovery.created_at | ms timestamp |
| admin_recovery.used_at | ms timestamp (nullable) |
| admin_settings.updated_at | ms timestamp |
| admin_console_keys.created_at | ms timestamp |
| admin_user_departments.added_at | ms timestamp |

There are 14 columns.

#### 3.3 Error handling

- **SQLite code or message checks:** none.
- **try/catch around a SQL statement inside a transaction:** none. Every `check(...)`/`throw` inside `immediate` deliberately rolls back.
- **Other catches (not SQL):**
  - 922–923 `runCatching { rs.getString("display_name") }`: this is a client-side column lookup in `adminRow`. It never touches the server or a transaction, and on PG the column always exists, so it becomes dead code.
  - 793 in `verifyPassword`: no SQL.

---

### 4. Counts

#### 4.1 Statements per file

| File | Statements | DDL | DML |
|---|---|---|---|
| announcements/AnnouncementStore.kt | 41 | 15 (incl. 3 triggers, 1 virtual table, 1 rename, 1 drop) | 26 (incl. the migration-2 `INSERT…SELECT`) |
| files/FileStore.kt | 29 | 6 | 23 |
| admin/AdminAuthService.kt | 76 | 14 | 62 |
| **Total** | **146** | 35 | 111 |

#### 4.2 SQLite-only constructs (summable)

| Construct | Announcement | File | Admin | Total |
|---|---|---|---|---|
| `INSERT OR IGNORE` | 2 (57, 60) | 1 (160) | 0 | 3 |
| `INSERT OR REPLACE` / `REPLACE INTO` | 1 (157) | 0 | 0 | 1 |
| `LIKE`: statements (operators) | 1 (2), with ESCAPE | 0 | 0 | 1 (2) |
| `rowid`: statements (text hits) | 5 (11): 598, 967, 977, 984, 991 | 0 | 0 | 5 (11) |
| FTS5: statements | 5 (1 virtual table, 3 triggers, 1 MATCH) | 0 | 0 | 5 |
| `sqlite_master` | 1 (883) | 0 | 0 | 1 |
| `? IS NULL` | 2 (759, 766) | 0 | 0 | 2 |
| Nullable param via `SqlSupport.bind` → `Types.NULL` (all in assignment context) | 0 | 0 | 6 params in 3 statements (632, 671, 928×4) | 6 / 3 |
| `INTEGER` columns (final schema) | 10 | 11 | 14 | 35 |
| `INTEGER PRIMARY KEY AUTOINCREMENT` | 0 | 0 | 0 | 0 |
| `last_insert_rowid()` | 0 | 0 | 0 | 0 |
| `BLOB` / `REAL` | 0 | 0 | 0 | 0 |
| `PRAGMA` / `pragma_table_info` | 0 | 0 | 0 | 0 |
| 2-arg `MAX`/`MIN`, `GROUP_CONCAT`, `strftime`/`datetime` | 0 | 0 | 0 | 0 |
| `CAST(… AS INTEGER)` (not in §5.4, S-A1) | 1 (796) | 0 | 0 | 1 |
| String-built SQL statements | 4 (57, 598, 613, 623) | 1 (681) | 1 (541) | 6 |
| SQLite error-code/message catches | 0 | 0 | 0 | 0 |
| try/catch around SQL inside a tx | 1 (963–1003) | 0 | 0 | 1 |
| `ON CONFLICT … DO UPDATE … excluded` (already PG-valid) | 0 | 0 | 2 (455, 758) | 2 |

---

### 5. Surprises

- **S-A1, not covered by §5.4: `CAST(value AS INTEGER)` inside DML** (`AnnouncementStore.kt:796`). In PG, `INTEGER` is int4, so the announcement `seq` would overflow at 2^31−1. The §5.4 `INTEGER` row only covers column types. Fix: `CAST(value AS BIGINT)`.
- **S-A2, not covered by §5.4: the "empty after cleaning" path differs from §5.4's description.** §5.4 says an empty cleaned query goes to "the existing LIKE fallback path". In the code, when the FTS table exists and `escapeFts5Query` returns blank, the search returns an **empty result** (lines 593–594). LIKE runs only when FTS is absent or the FTS query throws (605–607). Following §5.4 literally changes behaviour: a punctuation-only query such as `%%` would start matching through ILIKE. Owner or ADR decision needed.
- **S-A3, not covered by §5.4: FTS operator-word filtering.** `escapeFts5Query` drops `AND/OR/NOT/NEAR` unless every word is an operator (896–897). These are not operators in `to_tsquery`. Decide whether to keep the filter, which keeps results identical, or drop it.
- **S-A4, not covered by §5.4: tokenizer and diacritic differences.**
  - FTS5's default `unicode61` tokenizer removes diacritics ("café" matches "cafe"). PG's `'simple'` config does not; folding would need `unaccent`, plus an IMMUTABLE wrapper for the generated column.
  - The PG default parser keeps emails, URLs and hosts as single lexemes. A prefix query `example:*` would not match `user@example.com`, which FTS5 matches because it splits on `@` and `.`.
  - Search results can therefore differ. A test on the existing search fixtures is needed.
- **S-A5: §5.4's `rowid` rule does not apply to `announcement`.** Its only `rowid` use is the FTS link, which the FTS row removes. No `row_seq` column is needed on this table.
- **S-A6: `SELECT *` / `a.*` will return the new `search` column.** All reads go through `readItem`, which reads by name, so this is harmless. A `SELECT *` used for export or import would carry it, though.
- **S-F1, not covered by §5.4: `SUM(bigint)` returns `NUMERIC` in PG** (FileStore 539, 556, 681, 707). `rs.getLong` converts it in pgjdbc, so no code change is expected; unsure until the M1 tests run. `COUNT(*)` returns `bigint`, and the existing `getInt` reads it fine.
- **S-X1, not covered by §5.4: TEXT collation.** SQLite compares TEXT with BINARY. PG uses the database collation (often `en_US.UTF-8`, which ignores punctuation at the first level). Affected sites:
  - `ORDER BY … a.id DESC` plus the row-value cursor `(a.created_at, a.id) < (?, ?)` (Announcement 569/580). Pagination stays self-consistent but ordering differs.
  - `ORDER BY device_id` (File 614).
  - `ORDER BY created_at, username`, `ORDER BY key`, `ORDER BY department_id` (Admin 564/766/946).
  Recommendation: create the database or columns with `COLLATE "C"`, or record that the order may change.
- **S-X2, not covered by §5.3/§5.4: writes that run through `withConnection` (autocommit) rather than a write transaction.** §5.3 says `withConnection` takes no advisory lock, but these are writes:
  - Admin: 382, 384, 403, 425, 466, 523, 532, 537, 550, 552, 557, 583, 613, 632, 638, 644, 649, 654, 758, 937–938, 968.
  - Announcement: 57, 60.
  Each is a single atomic statement, except the test-only 937–938. The replay-sensitive conditional UPDATEs (403, 425) stay safe under PG row locking. Still, they will run concurrently with locked transactions, and this should be recorded in ADR-394.
- **S-B1, not covered by §5.3: `AdminAuthService(db: ServerDatabase = ServerDatabase.inMemory())` (line 116) has a SQLite in-memory default.** `core/FlashServerEngine.kt:93` relies on that default (`AdminAuthService(printSetupTokenToConsole = true)`). When `ServerDatabase` becomes Postgres-only, this default and its caller must change.
- **S-B2: the KDoc of `removeDepartmentScopes` (966) says "same transaction as the caller", but the code uses its own `withConnection`.** The caller `admin/AdminApiDirectory.kt:137–138` calls it after `directory.deleteDepartment(...)` has committed, so the two writes are not atomic. This was already true before the port; it is noted here, not caused by it.
- **S-M1: migration 1's FTS try/catch inside the Migrator transaction** (963–1003) is a §5.4 "catch inside a tx" site. It also hides a failure on purpose ("search will fall back to LIKE"). The PG baseline must not keep that silent degrade.


---

## Part C — Table 1, SQL inventory: mailbox, audit, revocations, storage, data key


Read-only inventory, written 2026-12-07 against worktree `master-server` (branch head `98232e97`). Every line number was read from the
file. Paths are relative to `server/src/main/kotlin/com/transfer/flash/server/`. The rewrites follow `MASTER-MULTITENANT-PLAN.md` §5.4.
Where §5.4 has no rule, the row says "not covered by §5.4".

Files: `storage/ServerDatabase.kt`, `storage/Tx.kt`, `storage/Migrations.kt`, `storage/SqlSupport.kt`, `HubDataKey.kt` (repo root
package, `server/.../HubDataKey.kt`), `mailbox/MailboxSchema.kt`, `mailbox/MailboxStore.kt`, `mailbox/MailboxQueue.kt`,
`admin/AuditLogger.kt`, `auth/SqliteRevocationService.kt`. `mailbox/MailboxModels.kt`, `SealedEnvelope.kt` and `TtlSweeper.kt` were
grepped and run no SQL.

---

### 1. storage/ (transactions, pool, migrator)

#### 1.1 What the transaction wrappers do

| Wrapper | Where | Behaviour |
|---|---|---|
| `ServerDatabase.withConnection` | `ServerDatabase.kt:252-254` | `dataSource.connection.use(block)`. Pool connection in autocommit mode. No transaction. |
| `ServerDatabase.io` | `ServerDatabase.kt:284` | `withContext(Dispatchers.IO) { withConnection(block) }`. No transaction. |
| `ServerDatabase.withTransaction` | `ServerDatabase.kt:261-281` | Saves `autoCommit` (263) and forces `autoCommit = true` (264). Executes the SQL text `BEGIN IMMEDIATE` (265), outside the `try`. Runs `block`, then executes `COMMIT` (268). On any `Throwable` it executes `ROLLBACK` (272), swallows a rollback error (273-275) and rethrows. `finally` restores `autoCommit` (278). |
| `ServerDatabase.ioTransaction` | `ServerDatabase.kt:287` | `withContext(Dispatchers.IO) { withTransaction(block) }`. This is exactly `withTransaction`, run on the IO dispatcher. |
| `ServerDatabase.immediate` (extension) | `Tx.kt:13-36` | `withConnection`. Saves `autoCommit` and forces it to `true` (14-15). Executes `BEGIN IMMEDIATE` (18) inside the `try` and sets an `open` flag (19). Runs `block`, then `COMMIT` (21). `ROLLBACK` (27) runs only if `open`. `finally` restores `autoCommit` (34). Same semantics as `withTransaction`. The only difference is that a failing `BEGIN` causes no rollback attempt. |
| `Migrator.applyStep` (a 4th entry point) | `Migrations.kt:78-117` | `autoCommit = true` (80). Executes `BEGIN IMMEDIATE` (83) and re-reads the version under the lock (86). If the step is already applied: `COMMIT` (87) and return. Otherwise runs `step.apply`, upserts `schema_migrations` (92-99), then `COMMIT` (100). On a throw: `ROLLBACK` (105) and wrap the error in `MigrationFailedException` (110-113). |

- **Lock semantics.** All write paths use SQLite `BEGIN IMMEDIATE`, which takes one database-wide write lock up front. Readers in WAL mode never block.
- **Stale KDoc.** The KDoc at `Tx.kt:6-8` says `withTransaction` uses a *deferred* `BEGIN`. That is stale: it also runs `BEGIN IMMEDIATE` (`ServerDatabase.kt:265`).
- **Nesting.** The KDoc at `Tx.kt:10-11` forbids opening a second connection from inside a block.

#### 1.2 Pool and PRAGMAs (`ServerDatabase.kt`)

**Pool (HikariCP, `init` 121-158):**
- `poolName = "FlashServerHikariPool"` (125).
- Driver from `resolveDriverClass()` (89-96): `io.github.willena.sqlite.JdbcDriver`, falling back to `org.sqlite.JDBC`.
- Pool size:
  - The plain `jdbc:sqlite::memory:` URL forces `maximumPoolSize = 1` and `minimumIdle = 1` (127-131).
  - Every other URL uses `maximumPoolSize = maxPoolSize` (constructor default 10) and `minimumIdle = min(2, max)` (133-134).
  - `inMemory(poolSize = 1)` (102-105) uses a named shared-cache memory URL.
- `connectionTestQuery = "SELECT 1"` (137) and `isAutoCommit = true` (138).
- No connection timeout, idle timeout or max lifetime is set, so Hikari's defaults apply.
- Production builds the database with the URL only, so the pool size is 10: `HubServices.kt:226` and `Main.kt:171` (`admin-recovery`).

**PRAGMAs, set as driver connection properties on every connection (140-146):**
- `busy_timeout=5000`
- `synchronous=NORMAL`
- `foreign_keys=true`
- `journal_mode=WAL`, file databases only

**Auto-vacuum:** `prepareFileForIncrementalVacuum` (190-213) runs on its own `DriverManager` connection. It reads `PRAGMA auto_vacuum` (196), sets `PRAGMA auto_vacuum=INCREMENTAL` (199), and runs `VACUUM` (203) when the existing file is at most 256 MiB (constant at line 81).

**Removed in M1 (§5.3), with every caller:**

| Member | Lines | Callers |
|---|---|---|
| `incrementalVacuum` | 323-330 | **Only** `core/FlashServerEngine.kt:185`: `TtlSweeper(onMaintenance = { database?.incrementalVacuum() })` |
| `checkpointTruncate` | 333-342 | Only `close()` (454) |
| `pragma(name)` | 290-292 | Tests only: `storage/ServerDatabaseTest.kt`. The grep for `incrementalVacuum`, `checkpointTruncate` and `.pragma(` found 7 hits, all in that file |
| `probe()` WAL part | 305-314 | `probe()` is called at `core/FlashServerEngine.kt:357`, `368` and `419` |

#### 1.3 Every call site of each wrapper (main sources)

**`immediate`: 29 call sites.**

| File | Count | Lines |
|---|---|---|
| `admin/AdminAuthService.kt` | 12 | 341, 435, 492, 573, 619, 667, 690, 706, 735, 896, 956, 992 |
| `admin/AuditLogger.kt` | 2 | 175, 200 |
| `auth/SqliteRevocationService.kt` | 6 | 171, 187, 207, 224, 247, 307 |
| `directory/HubGroupJoinLinks.kt` | 1 | 347 |
| `directory/OrganizationDirectory.kt` | 1 | 1496, the private `persist(block)` wrapper |
| `HubDataKey.kt` | 1 | 23 |
| `identity/IdentityStore.kt` | 6 | 256, 324, 485, 553, 629, 685 |

`OrganizationDirectory.persist` itself has **31** callers, at lines 413-1476 (`grep -n "persist {"`).

**`withTransaction`: 12 call sites.** The `return@withTransaction` labels and the KDoc at `AnnouncementStore.kt:793` are not counted.

| File | Count | Lines |
|---|---|---|
| `announcements/AnnouncementStore.kt` | 5 | 106, 208, 288, 340, 671 |
| `files/FileStore.kt` | 6 | 100, 241, 302, 390, 441, 478 |
| `mailbox/MailboxQueue.kt` | 1 | 72 |

Tests have 4 more: `mailbox/SealedMailboxPayloadTest.kt:111` and `storage/ServerDatabaseTest.kt:142`, `158`, `166`.

**`ioTransaction`: 6 call sites, all in `mailbox/MailboxQueue.kt`:** 124, 382, 398, 411, 465, 506. Tests: 0.

**`Migrator.migrate()`, each running `applyStep` in its own `BEGIN IMMEDIATE`: 9 call sites.**
- `admin/AdminAuthService.kt:214`
- `admin/AuditLogger.kt:139`
- `announcements/AnnouncementStore.kt:1037`
- `directory/HubGroupJoinLinks.kt:48`
- `directory/OrganizationDirectory.kt:1930`
- `files/FileStore.kt:844`
- `identity/IdentityStore.kt:863`
- `mailbox/MailboxSchema.kt:60` and `87`

**Other hand-written transactions:** none. A grep for `BEGIN`, `COMMIT`, `ROLLBACK`, `autoCommit` and `SAVEPOINT` outside `storage/` finds only comments and trigger bodies.

#### 1.4 Legacy tables and migration components

**Legacy tables, created outside the registry by `ServerDatabase.initializeSchema()`** (215-246, called from `init` at 156). Neither has a version.

| Table | Created at | Notes |
|---|---|---|
| `device_registry` | `ServerDatabase.kt:219-228` | Written only by `registerDevice` (346), whose only caller is a test (`ServerDatabaseTest.kt`). Read in production by `MailboxStore.kt:283`. |
| `audit_log` | `ServerDatabase.kt:232-243`, `id INTEGER PRIMARY KEY AUTOINCREMENT` | No production reader or writer. Only `insertAuditLog` and `getLatestAuditLog` use it, and they are called only from `ServerDatabaseTest.kt`. |

**Migration components (name: current version):**

| Component | Version | Defined at |
|---|---|---|
| `admin` | 4 | `AdminAuthService.kt:146`, steps 157/175/184/187 |
| `audit` | 2 | `AuditLogger.kt:94`, steps 97/112 |
| `announcements` | 2 | `AnnouncementStore.kt:908`, steps 913/1005 |
| `group_join_links` | 2 | `HubGroupJoinLinks.kt:422`, steps 431/452 |
| `directory` | 6 | `OrganizationDirectory.kt:1829`, steps 1844-1921 |
| `files` | 1 | `FileStore.kt:782`, `SCHEMA_VERSION = 1` at 785 |
| `identity` | 5 | `IdentityStore.kt:757`, steps 773-854 |
| `mailbox` | 4 | `MailboxSchema.kt:34`, steps 41-46 |
| **`mailbox_group_authorization`** | 1 | `MailboxSchema.kt:66-87`. Registered only when `MailboxQueue(enforceGroupMembership = true)`, which production does (`HubServices.kt:324`). **Not in the plan's list in §3 / §5.5.** |
| `schema_migrations` itself | — | `Migrations.kt:121` |

#### 1.5 Statement tables, storage/

**`storage/ServerDatabase.kt`: 20 statements**

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 137 | SELECT | none | none | unchanged. Hikari can leave this null on JDBC4 drivers. | pool test query |
| 142-145 | PRAGMA (driver props) | none | `busy_timeout`, `synchronous`, `foreign_keys`, `journal_mode` | remove (§5.3). PG checks FKs always. A `lock_timeout`/`statement_timeout` could replace `busy_timeout`: **not covered by §5.4** (see §7 S7). | none (`init`) |
| 196 | PRAGMA | none | `PRAGMA auto_vacuum` | remove (§5.3) | none (`prepareFileForIncrementalVacuum`, own DriverManager conn) |
| 199 | PRAGMA | none | `PRAGMA auto_vacuum=INCREMENTAL` | remove | same |
| 203 | other | none | `VACUUM` | remove (autovacuum) | same |
| 219-228 | DDL | device_registry | `INTEGER` ×3 | `CREATE TABLE IF NOT EXISTS device_registry (device_id TEXT PRIMARY KEY, friendly_name TEXT NOT NULL, role TEXT NOT NULL, department TEXT NOT NULL, cert_serial BIGINT NOT NULL, enrolled_at BIGINT NOT NULL, last_seen_at BIGINT NOT NULL)`. Moves to component `legacy` v1. | none (`initializeSchema`, withConnection) |
| 232-243 | DDL | audit_log | `INTEGER PRIMARY KEY AUTOINCREMENT`, `INTEGER` | `CREATE TABLE IF NOT EXISTS audit_log (id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, timestamp BIGINT NOT NULL, actor TEXT NOT NULL, action TEXT NOT NULL, target TEXT NOT NULL, details TEXT NOT NULL, prev_hash TEXT NOT NULL, entry_hash TEXT NOT NULL)`. Component `legacy` v1. | same |
| 265 / 268 / 272 | other (tx control) | none | `BEGIN IMMEDIATE` | Replace with `autoCommit=false` + `SELECT pg_advisory_xact_lock(?)` + `commit()`/`rollback()` (§5.3) | `withTransaction` itself |
| 291 | PRAGMA | none | `PRAGMA $name`, **interpolated** | remove (tests only) | none (`pragma`) |
| 302 | SELECT | none | none | unchanged (`SELECT 1`) | none (`probe`) |
| 307 | PRAGMA | none | `PRAGMA wal_checkpoint(PASSIVE)` | remove. `walPages`/`walCheckpointedPages` become `null` (§5.3). | none (`probe`) |
| 325 | PRAGMA | none | `PRAGMA incremental_vacuum($pages)`, **interpolated** Int | remove, together with the caller `FlashServerEngine.kt:185` | none (`incrementalVacuum`) |
| 336 | PRAGMA | none | `PRAGMA wal_checkpoint(TRUNCATE)` | remove | none (`checkpointTruncate`, from `close()` 454) |
| 349-351 | INSERT | device_registry | `INSERT OR REPLACE` | `INSERT INTO device_registry (device_id, friendly_name, role, department, cert_serial, enrolled_at, last_seen_at) VALUES (?,?,?,?,?,?,?) ON CONFLICT (device_id) DO UPDATE SET friendly_name=EXCLUDED.friendly_name, role=EXCLUDED.role, department=EXCLUDED.department, cert_serial=EXCLUDED.cert_serial, enrolled_at=EXCLUDED.enrolled_at, last_seen_at=EXCLUDED.last_seen_at`. **Delete-then-insert not relied on:** every column is supplied, there are no FKs to or from `device_registry`, and it has no triggers. | none (`registerDevice`, withConnection; test-only caller) |
| 368-370 | SELECT | device_registry | none | unchanged | none (`getDevice`, test-only) |
| 393 | UPDATE | device_registry | none | unchanged | none (`updateDeviceLastSeen`, no caller in main) |
| 406-410 | INSERT | audit_log | relies on `RETURN_GENERATED_KEYS` for the AUTOINCREMENT id (410, 419-421) | `INSERT INTO audit_log (timestamp, actor, action, target, details, prev_hash, entry_hash) VALUES (?,?,?,?,?,?,?) RETURNING id` (`executeQuery`). pgjdbc's `RETURN_GENERATED_KEYS` appends `RETURNING *`. `getLong(1)` happens to be `id` only because `id` is the first column, so use explicit `RETURNING id`. | none (`insertAuditLog`, test-only) |
| 428-430 | SELECT | audit_log | none | unchanged (`ORDER BY id DESC LIMIT 1`) | none (`getLatestAuditLog`, test-only) |

**`storage/Tx.kt`: 3 statements**

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 18 / 21 / 27 | other (tx control) | none | `BEGIN IMMEDIATE` | The shared advisory-lock function of §5.3 | `immediate` itself |

**`storage/Migrations.kt`: 7 statements**

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 83 / 87 / 100 / 105 | other (tx control) | none | `BEGIN IMMEDIATE` | `autoCommit=false` + the same advisory lock. **Not one of the three entry points named in §5.3** (see §7 S5). PG DDL is transactional, so step + version bump stay atomic. | `applyStep` itself |
| 92-99 | INSERT (upsert) | schema_migrations | none: `ON CONFLICT(component) DO UPDATE SET version = excluded.version` is already PG syntax | unchanged. `setInt` binds into a BIGINT column, which is fine. | `applyStep` (own BEGIN IMMEDIATE) |
| 121 | DDL | schema_migrations | `INTEGER` | `CREATE TABLE IF NOT EXISTS schema_migrations(component TEXT PRIMARY KEY, version BIGINT NOT NULL)` (§5.5) | none (`ensureTable`, withConnection) |
| 126 | SELECT | schema_migrations | none | unchanged (`rs.getInt` on BIGINT is fine) | `readVersion`: under `applyStep`'s tx at 86, and none from `currentVersion`/`migrate` (52-76) |

**`storage/SqlSupport.kt`: 0 statements.** Helpers only:
- `bind` (13-26): `null -> setNull(idx, Types.NULL)` (17) is the untyped NULL that §5.4 names. `Boolean -> setInt(0/1)` (21) works for BIGINT columns.
- `query` (29), `queryOne` (40), `update` (47), `scalarLong` (53). `scalarLong` returns `0L` for a missing row *and* for a NULL value (`getLong`).

---

### 2. HubDataKey.kt: 6 statements, all inside one `immediate` (`loadHubDataKey`, 22-66)

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 24 | SELECT | hub_meta | none | unchanged | immediate (`loadHubDataKey`) |
| 35 | SELECT | sqlite_schema | `sqlite_schema` (an alias of `sqlite_master`) | `SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = current_schema() AND table_name = 'admin_users'` | same |
| 37 | SELECT | admin_users | **`GLOB ?`** with param `"enc1:*"` (38). Case-sensitive prefix match, **not covered by §5.4.** | `SELECT username, totp_secret FROM admin_users WHERE totp_secret LIKE ? LIMIT ?` with param `"enc1:%"`. Keep **LIKE, not ILIKE**: GLOB is case-sensitive. `SecretBox.PREFIX = "enc1:"` (`auth/SecretBox.kt:85`) has no `%`/`_`, so no ESCAPE is needed. `starts_with(totp_secret, ?)` with `"enc1:"` is an alternative. | same |
| 41 | SELECT | pragma_table_info('mailbox_envelopes') | `pragma_table_info` | `SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'mailbox_envelopes' AND column_name = 'sealed'` | same |
| 43 | SELECT | mailbox_envelopes | none | unchanged | same |
| 59 | INSERT | hub_meta | none | unchanged | same |

Note: on Postgres the `mailbox` baseline always has `sealed`, so the probe at 41 is always true. The probe at 35 is true once `admin` has migrated. Both probes only matter for the SQLite importer (§5.7).

---

### 3. mailbox/

#### 3.1 `mailbox/MailboxSchema.kt`: 20 statements

All of these are migration steps. They run inside `Migrator.applyStep` (own `BEGIN IMMEDIATE`). Under §5.5 the v1-v4 steps are **replaced by one squashed PG baseline** (§3.4 below). The rewrite column therefore says what the baseline must keep.

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 44 | DDL (ALTER ADD) | mailbox_envelopes | `INTEGER` | folded into baseline: `sealed BIGINT NOT NULL DEFAULT 0` | applyStep (`mailbox` v3) |
| 48 | DDL (ALTER ADD) | mailbox_envelopes | none | folded into baseline: `undeliverable_reason TEXT` | applyStep (v4) |
| 49-51 | DDL (partial index) | mailbox_envelopes | none (PG supports partial indexes) | `CREATE INDEX IF NOT EXISTS idx_mailbox_target_deliverable ON mailbox_envelopes(target_device_id, seq) WHERE undeliverable_reason IS NULL` (add `IF NOT EXISTS`, §5.5) | applyStep (v4) |
| 68 | DDL (partial index) | mailbox_envelopes | none | unchanged | applyStep (`mailbox_group_authorization` v1, `migrateGroupAuthorization`) |
| 70-75 | DDL (trigger) | dir_group_members → mailbox_envelopes | `CREATE TRIGGER IF NOT EXISTS … BEGIN … END`; body **interpolates** `$retire` (65, a constant with the literal `'$GROUP_MEMBER_REMOVED'`) | **Not covered by §5.4** (only FTS triggers are). See §3.4 T3. | same |
| 77-84 | UPDATE | mailbox_envelopes, dir_group_members | **interpolated** `$retire` | unchanged SQL (correlated `NOT EXISTS` is portable). Only a one-off backfill: drop from the PG baseline, because a fresh DB has no rows and the importer copies already-retired rows. | same |
| 92-109 | DDL | mailbox_envelopes (v1) | `INTEGER` ×5, `BLOB` | not ported (historical v1 shape; superseded by the baseline) | applyStep (v1) |
| 115 | DDL | idx_mailbox_target_delivered_expires | none | not ported (v2 cleanup of v1) | applyStep (v2) |
| 116 | DDL | idx_mailbox_origin_msg | none | not ported | same |
| 117 | DDL (RENAME) | mailbox_envelopes → _v1 | none | not ported | same |
| 118-135 | DDL | mailbox_envelopes (v2) | `INTEGER PRIMARY KEY AUTOINCREMENT`, `INTEGER` ×4, `BLOB` | baseline (§3.4) | same |
| 139-148 | INSERT … SELECT | mailbox_envelopes, mailbox_envelopes_v1 | `INSERT OR IGNORE` (conflict target **`UNIQUE (origin_device_id, msg_id, target_device_id)`**, line 132); two-arg `MIN(MAX(created_at, 1), ?)` (144); **`rowid`** (147). The ORDER BY makes AUTOINCREMENT `seq` follow v1 order. | not ported (v1 never exists on PG). If it were: `… LEAST(GREATEST(created_at, 1), ?), ?, ? FROM mailbox_envelopes_v1 WHERE delivered = 0 ORDER BY created_at ASC, row_seq ASC ON CONFLICT (origin_device_id, msg_id, target_device_id) DO NOTHING`. `LENGTH(payload)` on BYTEA returns the byte count, so it is unchanged. | same |
| 156 | DDL (DROP TABLE) | mailbox_envelopes_v1 | none | not ported | same |
| 157 | DDL | mailbox_envelopes | none | `CREATE INDEX IF NOT EXISTS idx_mailbox_target_seq …` (baseline) | same |
| 158 | DDL | mailbox_envelopes | none | `CREATE INDEX IF NOT EXISTS idx_mailbox_expires …` | same |
| 159 | DDL | mailbox_envelopes | none | `CREATE INDEX IF NOT EXISTS idx_mailbox_origin …` | same |
| 161 | DDL | mailbox_totals | `INTEGER PRIMARY KEY` (rowid alias), `INTEGER` ×2 | `CREATE TABLE IF NOT EXISTS mailbox_totals (k BIGINT PRIMARY KEY CHECK (k = 1), rows BIGINT NOT NULL, bytes BIGINT NOT NULL)` | same |
| 164-167 | INSERT … SELECT | mailbox_totals, mailbox_envelopes | `INSERT OR REPLACE` | `INSERT INTO mailbox_totals(k, rows, bytes) SELECT 1, COUNT(*), COALESCE(SUM(payload_bytes), 0) FROM mailbox_envelopes ON CONFLICT (k) DO UPDATE SET rows = EXCLUDED.rows, bytes = EXCLUDED.bytes`. **Delete-then-insert not relied on:** all 3 columns are supplied, there is no FK, and the table has no trigger of its own. `SUM(BIGINT)` returns NUMERIC on PG; the assignment cast to BIGINT is implicit (§7 S8). | same |
| 170-174 | DDL (trigger) | mailbox_envelopes → mailbox_totals | SQLite trigger body `BEGIN … END` | **not covered by §5.4**, §3.4 T1 | same |
| 177-181 | DDL (trigger) | mailbox_envelopes → mailbox_totals | same | **not covered by §5.4**, §3.4 T2 | same |

#### 3.2 `mailbox/MailboxStore.kt`: 2 statements

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 276 | SELECT | hub_devices | none | unchanged | none: `io` (`DatabaseDeviceRegistry.isEnrolled`) |
| 283 | SELECT | device_registry | none | unchanged | same |

#### 3.3 `mailbox/MailboxQueue.kt`: 23 statements

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 74 | SELECT | mailbox_envelopes | none | unchanged | withTransaction (`sealLegacyPayloads`) |
| 82 | UPDATE (batch) | mailbox_envelopes | none | unchanged | same |
| 153 | SELECT | dir_group_members | none | unchanged | ioTransaction (`enqueue` → `insert`) |
| 162-163 | DELETE | mailbox_envelopes | none | unchanged | same |
| 205-211 | INSERT | mailbox_envelopes | none: `ON CONFLICT(origin_device_id, msg_id, target_device_id) DO NOTHING` is valid PG | Merge with 227: `INSERT INTO mailbox_envelopes (…, sealed) VALUES (?,…,?) ON CONFLICT (origin_device_id, msg_id, target_device_id) DO NOTHING RETURNING seq` (`executeQuery`; no row means duplicate → `existingSeq`). Nullable param 7 `group_id` is bound by `setString(7, null)`, which is typed varchar, so no change. Param 11 is `setInt` into BIGINT, which is fine. | same |
| 227 | SELECT | none | **`last_insert_rowid()`** | delete; use `RETURNING seq` above | same |
| 232-233 | SELECT | mailbox_envelopes | none | unchanged | same (`existingSeq`, called at 171 and 226) |
| 251-253 | SELECT (aggregate) | mailbox_envelopes | none. **Interpolated column name `$column`** (253): only the fixed literals `"target_device_id"` (174, 556) and `"origin_device_id"` (190). | unchanged SQL. `SUM(payload_bytes)` returns NUMERIC on PG and `getLong(2)` converts it; optional `CAST(COALESCE(SUM(payload_bytes),0) AS BIGINT)` (§7 S8). | ioTransaction (`insert`); `io` from `pendingCount` (556) |
| 261-263 | SELECT (aggregate) | mailbox_envelopes | none | as for 251 (NUMERIC SUM) | ioTransaction (`insert`) |
| 273 | SELECT | mailbox_totals | none (column named `rows`, see §7 S9) | unchanged | ioTransaction (`insert`); `withConnection` from `queuedCount`/`queuedBytes` (560/562) |
| 322-329 | SELECT | mailbox_envelopes | none | unchanged (`ORDER BY seq ASC LIMIT ?`). Ordering by `seq` relies on commit order, §7 S6. | none: `io` (`scanRows`) |
| 383 | UPDATE (batch) | mailbox_envelopes | none | unchanged | ioTransaction (`markQuarantined`) |
| 399 | DELETE | mailbox_envelopes | none | unchanged | ioTransaction (`dropForPolicy`) |
| 412-421 | SELECT | mailbox_envelopes | none | unchanged | ioTransaction (`retireReadableGroupRows`) |
| 435 | DELETE (batch) | mailbox_envelopes | none | unchanged | same |
| 457 | SELECT | mailbox_envelopes | none | unchanged | none: `io` (`mayReplay`) |
| 467-469 | SELECT | mailbox_envelopes | none. **Conditional fragment** `" AND origin_device_id = ?"` (469), a fixed literal. Param 3 is set before 2, which is fine. | unchanged | ioTransaction (`acknowledgeBatch`) |
| 483 | DELETE (batch) | mailbox_envelopes | none | unchanged | same |
| 509 | SELECT | mailbox_envelopes | none | unchanged | ioTransaction (`deleteExpired`) |
| 527 | DELETE (batch) | mailbox_envelopes | none | unchanged. Each delete fires trigger T2. | same |
| 567-568 | SELECT | mailbox_envelopes | none | unchanged | none: withConnection (`oldestAgeMs`) |
| 579-581 | SELECT (GROUP BY) | mailbox_envelopes | none | unchanged (`ORDER BY oldest` alias is valid PG) | none: withConnection (`oldestAgesMs`) |
| 605 | SELECT | mailbox_envelopes | none | unchanged | none: withConnection (`quarantinedOutstanding`) |

#### 3.4 Postgres baseline for `mailbox` v1 and `mailbox_group_authorization` v1 (the current v4 shape)

```sql
CREATE TABLE IF NOT EXISTS mailbox_envelopes (
    seq BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    origin_device_id TEXT NOT NULL, target_device_id TEXT NOT NULL, msg_id TEXT NOT NULL, kind TEXT NOT NULL,
    payload BYTEA NOT NULL, payload_bytes BIGINT NOT NULL, group_id TEXT,
    sent_at BIGINT NOT NULL, created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL,
    sealed BIGINT NOT NULL DEFAULT 0, undeliverable_reason TEXT,
    UNIQUE (origin_device_id, msg_id, target_device_id));
CREATE INDEX IF NOT EXISTS idx_mailbox_target_seq ON mailbox_envelopes(target_device_id, seq);
CREATE INDEX IF NOT EXISTS idx_mailbox_expires ON mailbox_envelopes(expires_at);
CREATE INDEX IF NOT EXISTS idx_mailbox_origin ON mailbox_envelopes(origin_device_id);
CREATE INDEX IF NOT EXISTS idx_mailbox_target_deliverable ON mailbox_envelopes(target_device_id, seq) WHERE undeliverable_reason IS NULL;
CREATE TABLE IF NOT EXISTS mailbox_totals (k BIGINT PRIMARY KEY CHECK (k = 1), rows BIGINT NOT NULL, bytes BIGINT NOT NULL);
INSERT INTO mailbox_totals(k, rows, bytes) SELECT 1, COUNT(*), COALESCE(SUM(payload_bytes), 0) FROM mailbox_envelopes
    ON CONFLICT (k) DO UPDATE SET rows = EXCLUDED.rows, bytes = EXCLUDED.bytes;
-- T1 (was MailboxSchema.kt:170-174)
CREATE OR REPLACE FUNCTION mailbox_totals_ai_fn() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN UPDATE mailbox_totals SET rows = rows + 1, bytes = bytes + NEW.payload_bytes WHERE k = 1; RETURN NULL; END $$;
DROP TRIGGER IF EXISTS mailbox_totals_ai ON mailbox_envelopes;
CREATE TRIGGER mailbox_totals_ai AFTER INSERT ON mailbox_envelopes FOR EACH ROW EXECUTE FUNCTION mailbox_totals_ai_fn();
-- T2 (was 177-181)
CREATE OR REPLACE FUNCTION mailbox_totals_ad_fn() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN UPDATE mailbox_totals SET rows = rows - 1, bytes = bytes - OLD.payload_bytes WHERE k = 1; RETURN NULL; END $$;
DROP TRIGGER IF EXISTS mailbox_totals_ad ON mailbox_envelopes;
CREATE TRIGGER mailbox_totals_ad AFTER DELETE ON mailbox_envelopes FOR EACH ROW EXECUTE FUNCTION mailbox_totals_ad_fn();

-- component mailbox_group_authorization v1 (needs directory's dir_group_members first; HubServices opens the directory at :277, before MailboxQueue at :317)
CREATE INDEX IF NOT EXISTS idx_mailbox_group_target ON mailbox_envelopes(group_id, target_device_id) WHERE group_id IS NOT NULL;
-- T3 (was 70-75)
CREATE OR REPLACE FUNCTION retire_group_mailbox_membership_fn() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  UPDATE mailbox_envelopes SET expires_at = 0, undeliverable_reason = 'group_member_removed'
   WHERE group_id = OLD.group_id AND target_device_id = OLD.device_id AND undeliverable_reason IS NULL;
  RETURN NULL;
END $$;
DROP TRIGGER IF EXISTS retire_group_mailbox_membership ON dir_group_members;
CREATE TRIGGER retire_group_mailbox_membership AFTER DELETE ON dir_group_members FOR EACH ROW EXECUTE FUNCTION retire_group_mailbox_membership_fn();
```

- **Per-row firing:** SQLite triggers are per row implicitly, so `FOR EACH ROW` is required on PG.
- **Rows skipped by `ON CONFLICT DO NOTHING`:** in both engines they fire no AFTER INSERT trigger.
- **`$$` quoting:** pgjdbc's `Statement.execute` parses `$$` dollar quoting.
- **PG 14 alternative:** `CREATE OR REPLACE TRIGGER` could replace the DROP/CREATE pairs.

---

### 4. admin/AuditLogger.kt: 21 statements

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 100-101 | DDL | admin_audit | `INTEGER PRIMARY KEY` (`idx`, a rowid alias but always given explicitly), `INTEGER` | baseline: `CREATE TABLE IF NOT EXISTS admin_audit(idx BIGINT PRIMARY KEY, ts BIGINT NOT NULL, actor TEXT NOT NULL, action TEXT NOT NULL, details TEXT NOT NULL, prev_hash TEXT NOT NULL, hash TEXT NOT NULL, sig TEXT, chain_ver BIGINT NOT NULL DEFAULT 1)`. Not IDENTITY: `idx` is computed in Kotlin (177). | applyStep (`audit` v1) |
| 103 | DDL | admin_audit | none | unchanged | same |
| 104 | DDL | admin_audit | none | unchanged | same |
| 106 | DDL | audit_anchors | `INTEGER PRIMARY KEY`, `INTEGER` | `CREATE TABLE IF NOT EXISTS audit_anchors(idx BIGINT PRIMARY KEY, head_hash TEXT NOT NULL, ts BIGINT NOT NULL, sig TEXT)` | same |
| 114 | DDL (ALTER ADD) | admin_audit | `INTEGER` | folded into the baseline (`chain_ver BIGINT NOT NULL DEFAULT 1`) | applyStep (v2) |
| 176 | SELECT | admin_audit | none | unchanged | immediate (`append`) |
| 185-188 | INSERT | admin_audit | none. **Nullable param `sig`** (184: null when no signer) goes through `bind` → `setNull(Types.NULL)` | SQL unchanged. PG infers the type from the INSERT target column, so no CAST is needed. Use the typed `bindNull(idx, Types.VARCHAR)` from §5.4. `CHAIN_VERSION` is Int → `setInt` → BIGINT, which is fine. | immediate (`append`) |
| 195 | INSERT | audit_anchors | `INSERT OR REPLACE` | `INSERT INTO audit_anchors(idx, head_hash, ts, sig) VALUES(?,?,?,?) ON CONFLICT (idx) DO UPDATE SET head_hash = EXCLUDED.head_hash, ts = EXCLUDED.ts, sig = EXCLUDED.sig`. **Delete-then-insert not relied on:** all 4 columns are given, and there is no FK and no trigger. **Nullable param `sig`** (194): same note as 185. | immediate (`writeAnchor`, called from `append` 189 and `anchor` 204) |
| 201 | SELECT | admin_audit | none | unchanged | immediate (`anchor`) |
| 211 | SELECT | admin_audit | none | unchanged | none (`head`, withConnection) |
| 215 | SELECT | audit_anchors | none | unchanged | none (`anchors`) |
| 230 | SELECT | admin_audit | none | unchanged | none (`verifyChain`, withConnection) |
| 253 | SELECT | audit_anchors | none | unchanged | same |
| 258 | SELECT | admin_audit | none | unchanged | same |
| 277 | SELECT | admin_audit | none (`SELECT *`) | unchanged | none (`getRecent`) |
| 281 | SELECT | admin_audit | none | unchanged | none (`getEntry`) |
| 284 | SELECT | admin_audit | none | unchanged | none (`size`) |
| 289-292 | SELECT | admin_audit | **Interpolated** `$where` (from `whereOf`, fixed fragments only) and `DESC`/`ASC`. **`LIKE`** ×2 via `whereOf`, see the next two rows. | the `whereOf` change below; otherwise unchanged | none (`query`, withConnection; also via `getEntries` 274, `exportCsv` 303, `AdminApiDirectory.kt:635`) |
| 297 | SELECT | admin_audit | **Interpolated** `$where`, LIKE as above | as above | none (`count`; also `AdminApiDirectory.kt:635`) |
| ↳ 324 | fragment | admin_audit.action | `action LIKE ? ESCAPE '\'`, a prefix match. **Case-insensitivity matters:** actions are mixed case (`ADMIN_BREAK_GLASS` from `Main.kt`, lower-case `device.…` elsewhere), and a console filter typed in the other case matches today. **ESCAPE present.** | `action ILIKE ? ESCAPE '\'` (the Kotlin literal `ESCAPE '\\'` stays) | — |
| ↳ 327 | fragment | admin_audit.details | `details LIKE ? ESCAPE '\'`, a free-text substring. **Case-insensitivity matters** (admin search box). **ESCAPE present.** | `details ILIKE ? ESCAPE '\'`. ILIKE also folds non-ASCII, a small widening over SQLite's ASCII-only folding. | — |
| 312 | UPDATE | admin_audit | none | unchanged | none (test hook) |
| 317 | DELETE | admin_audit | none | unchanged | none (test hook) |

There are no `? IS NULL` sites: `whereOf` (320-329) only adds a clause for a non-null filter field.

---

### 5. auth/SqliteRevocationService.kt: 20 statements

The tables are owned by `identity` (DDL in `identity/IdentityStore.kt`):
- `hub_revocations` (799-802): `id INTEGER PRIMARY KEY AUTOINCREMENT`, `UNIQUE(kind, subject)`.
- `hub_revocation_lists` (805-806): `version INTEGER PRIMARY KEY`.
- `hub_cert_history` (794-795).

| Line | Kind | Tables | SQLite-only | Postgres rewrite | Tx wrapper |
|---|---|---|---|---|---|
| 153 | SELECT | hub_revocations | none (`ORDER BY id`: the AUTOINCREMENT id becomes IDENTITY in the identity baseline) | unchanged | none (`entries`, withConnection) |
| 160 | SELECT | hub_revocation_lists | none | unchanged | none (`listAt`) |
| 172 | SELECT | hub_cert_history | none | unchanged | immediate (`revokeDevice`) |
| 175 | UPDATE | hub_devices | none | unchanged | same |
| 188 | SELECT | hub_cert_history | none | unchanged | immediate (`revokeSelf`) |
| 191-194 | UPDATE | hub_devices | none | unchanged | same |
| 208 | SELECT | hub_cert_history | none | unchanged | immediate (`revokeSerial`) |
| 225 | DELETE | hub_revocations | none | unchanged | immediate (`unrevokeDevice`) |
| 226-229 | UPDATE | hub_devices | none | unchanged | same |
| 248 | SELECT (aggregate) | hub_revocation_lists | none (`MAX(version)` with one argument is an aggregate. An empty table gives NULL, `getLong` returns 0, same on PG.) | unchanged | immediate (`installRootSigned`) |
| 250-253 | INSERT | hub_revocation_lists | none | unchanged | same |
| 257 | SELECT | hub_devices | none | unchanged | same |
| 271 | UPDATE | hub_devices | none | unchanged | same |
| 277-286 | INSERT … SELECT | hub_revocations, hub_devices, hub_cert_history | `INSERT OR IGNORE`, conflict target **`UNIQUE(kind, subject)`** (`IdentityStore.kt:802`). `CAST(hch.serial AS TEXT)` is valid PG. | `INSERT INTO hub_revocations(kind, subject, reason, revoked_at, revoked_by) SELECT 'SERIAL', CAST(hch.serial AS TEXT), ?, ?, 'root' FROM hub_devices hd JOIN hub_cert_history hch ON hd.device_id = hch.device_id WHERE hd.delegation_serial = ? ON CONFLICT (kind, subject) DO NOTHING`. `hch.serial` is the PK, so there are no duplicates within the statement. The params are typed (`setString`/`setLong`). | same |
| 287 | SELECT | hub_devices | none | unchanged | same |
| 324-327 | INSERT | hub_revocations | `INSERT OR IGNORE`, conflict target **`UNIQUE(kind, subject)`** | `INSERT INTO hub_revocations(kind, subject, reason, revoked_at, revoked_by) VALUES(?,?,?,?,?) ON CONFLICT (kind, subject) DO NOTHING`. `> 0` still means "inserted". | immediate (`insert`, called from 173/174/190/209/263/264/267/269) |
| 334 | SELECT (aggregate) | hub_revocation_lists | none | unchanged | immediate (`publish`, called from 176/195/210/230/307) |
| 336-339 | INSERT | hub_revocation_lists | none | unchanged | same |
| 350 | SELECT | hub_revocations | none | unchanged | immediate via `publish`; none via `load` → `reload` (withConnection, 318) |
| 366 | SELECT | hub_revocation_lists | none | unchanged | none (`load`, withConnection) |

There are no nullable params and no `? IS NULL`: every bound value is a non-null `String` or `Long`.

---

### 6. Integer columns in my DDL (all become BIGINT)

| Table.column | Defined at | Class |
|---|---|---|
| device_registry.cert_serial | ServerDatabase.kt:225 | id (certificate serial) |
| device_registry.enrolled_at | :226 | ms timestamp |
| device_registry.last_seen_at | :227 | ms timestamp |
| audit_log.id | :234 | id (AUTOINCREMENT → IDENTITY) |
| audit_log.timestamp | :235 | ms timestamp |
| schema_migrations.version | Migrations.kt:121 | other (schema version) |
| mailbox_envelopes(v1).hops | MailboxSchema.kt:100 | count (historical, dropped in v2) |
| mailbox_envelopes(v1).counter | :101 | count (historical) |
| mailbox_envelopes(v1).created_at | :104 | ms timestamp (historical) |
| mailbox_envelopes(v1).expires_at | :105 | ms timestamp (historical) |
| mailbox_envelopes(v1).delivered | :106 | boolean 0/1 (historical) |
| mailbox_envelopes.seq | :121 | id (AUTOINCREMENT → IDENTITY; also the delivery cursor) |
| mailbox_envelopes.payload_bytes | :127 | count/size (bytes) |
| mailbox_envelopes.sent_at | :129 | ms timestamp (sender clock, clamped) |
| mailbox_envelopes.created_at | :130 | ms timestamp |
| mailbox_envelopes.expires_at | :131 | ms timestamp (`0` = retired sentinel, line 65) |
| mailbox_envelopes.sealed | :44 | boolean 0/1 |
| mailbox_totals.k | :161 | other (singleton key, CHECK k = 1) |
| mailbox_totals.rows | :161 | count |
| mailbox_totals.bytes | :161 | count/size (bytes) |
| admin_audit.idx | AuditLogger.kt:100 | id (explicit sequence number of the chain) |
| admin_audit.ts | :100 | ms timestamp |
| admin_audit.chain_ver | :114 | other (hash-format version 1/2) |
| audit_anchors.idx | :106 | id (references admin_audit.idx, no FK) |
| audit_anchors.ts | :106 | ms timestamp |

The `hub_revocations`, `hub_revocation_lists`, `hub_cert_history`, `hub_devices` and `hub_meta` columns belong to `IdentityStore.kt` (another agent's part).

---

### 7. Error handling

**Catches that inspect SQLite error codes or messages:** **none** in these files. The grep for `SQLITE_`, `SQLiteException`, `errorCode`, `resultCode`, `message.contains` and `UNIQUE constraint` returned nothing.

**`try/catch` around a SQL statement INSIDE a transaction:** **none**. Every catch in these files, checked:

| Site | Lines | In a tx? | Verdict |
|---|---|---|---|
| `MailboxStore.kt` `isEnrolled` | 275-282: `val active = try { conn.prepareStatement("SELECT 1 FROM hub_devices …") … } catch (_: java.sql.SQLException) { false // the identity store has not created its table yet` | No (`io`, autocommit). PG aborts only that statement. | Safe on PG. It does swallow *every* SQLException, not only "no such table". Proposal: on PG the identity baseline always exists, so drop the catch, or narrow it to `sqlState == "42P01"` (undefined_table). |
| `MailboxQueue.kt` `scanRows` | 345-356: `try { secrets.openBytes(raw, …) } catch (e: RuntimeException) {` | No (`io`); the try holds no SQL | Safe. |
| `MailboxQueue.kt` `enqueue` | 111-117, 123-129 | Outside `ioTransaction` | Safe. |
| `HubDataKey.kt` `authenticates` | 68-74, used at 27, 50, 52-55, inside `immediate` | Yes, but it wraps only crypto (`box.open`), not SQL | Safe. |
| `ServerDatabase.kt` | 193-212 (auto_vacuum), 323-330 (`incrementalVacuum`), 335-341 (`checkpointTruncate`), 300-319 (`probe`) | No | Removed in M1, except `probe`, which keeps `SELECT 1`. |
| Rollback-on-throw in the wrappers | `ServerDatabase.kt:270-276`, `Tx.kt:24-32`, `Migrations.kt:212-223` | They end the tx | Correct for PG (rollback, rethrow). |
| `SqliteRevocationService.kt` `fire` | 395-399 | No; handler code, no SQL | Safe. |

---

### 8. Counts (for summing)

**Statements per file:**

| File | Statements |
|---|---|
| storage/ServerDatabase.kt | 20 |
| storage/Tx.kt | 3 |
| storage/Migrations.kt | 7 |
| storage/SqlSupport.kt | 0 |
| HubDataKey.kt | 6 |
| mailbox/MailboxSchema.kt | 20 |
| mailbox/MailboxStore.kt | 2 |
| mailbox/MailboxQueue.kt | 23 |
| admin/AuditLogger.kt | 21 |
| auth/SqliteRevocationService.kt | 20 |
| **Total** | **122** |

Counting rules:
- Transaction-control text (`BEGIN IMMEDIATE`/`COMMIT`/`ROLLBACK`) counts once per literal.
- The driver PRAGMA properties count as 1.
- A `LIKE` fragment is part of its statement.

**SQLite-only constructs:**

| Construct | Count | Sites |
|---|---|---|
| `INSERT OR REPLACE` | 3 | ServerDatabase 349, MailboxSchema 165, AuditLogger 195. None relies on delete-then-insert. |
| `INSERT OR IGNORE` | 3 | MailboxSchema 141, SqliteRevocationService 279, 325 |
| `INTEGER PRIMARY KEY AUTOINCREMENT` | 2 | ServerDatabase 234, MailboxSchema 121 |
| `INTEGER PRIMARY KEY` (rowid alias, not autoinc) | 3 | AuditLogger 100, 106; MailboxSchema 161 |
| `last_insert_rowid()` | 1 | MailboxQueue 227 |
| `RETURN_GENERATED_KEYS` (works on PG, but should become `RETURNING`) | 1 | ServerDatabase 410 |
| `rowid` | 1 | MailboxSchema 147 (`mailbox_envelopes_v1`, insertion order) |
| `BLOB` | 2 | MailboxSchema 102, 126 |
| `REAL` | 0 | |
| `LIKE` | 2 | AuditLogger 324, 327; both have ESCAPE, both need ILIKE |
| `GLOB` | 1 | HubDataKey 37 (**not in §5.4**) |
| Two-argument `MIN`/`MAX` | 2 | MailboxSchema 144 (one MIN, one MAX, nested) |
| `GROUP_CONCAT` | 0 | |
| `strftime`/`datetime` | 0 | |
| `PRAGMA` statements | 6 | ServerDatabase 196, 199, 291, 307, 325, 336 |
| PRAGMA driver properties | 4 | ServerDatabase 142-145 |
| `pragma_table_info` | 1 | HubDataKey 41 |
| `sqlite_schema`/`sqlite_master` | 1 | HubDataKey 35 |
| `VACUUM` | 1 | ServerDatabase 203 |
| `BEGIN IMMEDIATE` | 3 | ServerDatabase 265, Tx 18, Migrations 83 |
| SQLite trigger bodies (`BEGIN … END`) | 3 | MailboxSchema 71, 171, 178 (**not in §5.4**) |
| `CREATE TRIGGER IF NOT EXISTS` | 1 | MailboxSchema 71 |
| FTS5 | 0 | |
| Untyped-NULL params | 2 | AuditLogger 187 (`sig`), 195 (`sig`); INSERT targets, no CAST needed |
| `? IS NULL` | 0 | |
| SQL built by interpolation | 8 | ServerDatabase 291, 325; MailboxSchema 72, 79; MailboxQueue 253, 469; AuditLogger 290, 297. All fixed internal values, none from user input. |
| Catches on SQLite codes/messages | 0 | |
| Catches around SQL inside a tx | 0 | |

---

### 9. Surprises

- **S1. GLOB.** Not covered by §5.4: `GLOB` (`HubDataKey.kt:37`). Rewrite it as case-sensitive `LIKE 'enc1:%'` or `starts_with`, **never `ILIKE`**.
- **S2. Trigger bodies.** Not covered by §5.4: SQLite trigger bodies outside FTS. This means `mailbox_totals_ai`/`_ad` (`MailboxSchema.kt:170-181`) and `retire_group_mailbox_membership` (`70-75`). Each needs a plpgsql function plus `FOR EACH ROW EXECUTE FUNCTION`, and `CREATE TRIGGER IF NOT EXISTS` has no PG form (use `DROP TRIGGER IF EXISTS` + `CREATE`, or PG 14+ `CREATE OR REPLACE TRIGGER`). `IdentityStore.kt:825/830` has the same pattern (another agent's file). Proposed rule: add a §5.4 row.
- **S3. A ninth component.** Not covered by §5.4/§5.5: migration component **`mailbox_group_authorization`** (v1, `MailboxSchema.kt:87`). It is missing from the plan's component list. It crosses components: its trigger is on directory's `dir_group_members` and writes `mailbox_envelopes`. Its PG baseline step must run after both `directory` and `mailbox`.
- **S4. Identity sequences after import.** Not covered by §5.4: after the §5.7 importer copies rows with explicit ids into an IDENTITY column (`mailbox_envelopes.seq`, `audit_log.id`, and identity's `hub_revocations.id`), each sequence must be advanced with `SELECT setval(pg_get_serial_sequence('<t>','<col>'), <max>)`. Otherwise the next insert collides. Use `sqlite_sequence`'s value, not `MAX(col)`, to keep AUTOINCREMENT's no-reuse rule.
- **S5. A fourth transaction entry point.** Not covered by §5.3/§5.4: `Migrator.applyStep` (`Migrations.kt:83`) runs its own `BEGIN IMMEDIATE`. It must take the same advisory lock (or the shared private function), because two hubs that start on one database would otherwise race the version re-read at 86.
- **S6. Mailbox cursor and commit order.** Not covered by §5.4: the mailbox delivery cursor (`RelaySession.cursor`, `RelayFrameRouter.kt:681-706`, `seq > afterSeq` at `MailboxQueue.kt:326`) assumes rows become visible in `seq` order. PG IDENTITY values are allocated at insert time but become visible at commit. Only the global write lock of §5.3 keeps those orders equal. **Any later lock downgrade on `enqueue` would let a session skip a message**: record this against ADR-394's downgrade rule. Sequence gaps from rolled-back inserts are harmless (`>` comparison).
- **S7. Nested write transactions.** Not covered by §5.4: a nested write transaction on a second pooled connection. Today it fails after `busy_timeout=5000` with `SQLITE_BUSY`. Under `pg_advisory_xact_lock` it **waits forever**, because the advisory lock is never released while the outer transaction holds it. Proposal: set `lock_timeout` (for example 5 s) on the pool's connections so the failure mode stays bounded, and add a test that a nested `immediate` fails rather than hangs. None was found in these files. `AuditLogger.append` uses its own `immediate`, so a caller that logs from inside another store's `immediate` would hit this. Check it in the other parts.
- **S8. SUM type.** Not covered by §5.4: `SUM(BIGINT)` returns `NUMERIC` on PG (`MailboxQueue.kt:252, 262`; `MailboxSchema.kt:166`). pgjdbc `getLong` converts it and the assignment into BIGINT is implicit, so the code works. A `CAST(… AS BIGINT)` keeps the types exact.
- **S9. Column names that are keywords.** Not covered by §5.4: `mailbox_totals.rows` and `audit_log.timestamp`. From memory, PG lists both as non-reserved, so they should work unquoted. **Unsure:** verify against the PG keywords appendix in M1.
- **S10. Dead legacy tables.** `audit_log` has no production reader or writer, and `device_registry` has no production writer (only `ServerDatabaseTest`). Only `DatabaseDeviceRegistry` (`MailboxStore.kt:283`) still reads `device_registry`. The owner may want the `legacy` component to drop `audit_log` instead of porting it. This is a decision, not a mapping gap.
- **S11. OR IGNORE scope.** Not covered by §5.4: SQLite `INSERT OR IGNORE` also suppresses NOT NULL and CHECK violations, while PG `ON CONFLICT DO NOTHING` covers only unique/exclusion conflicts. For the 3 sites here every inserted value is non-null, so behaviour is the same.
- **S12. Stale KDoc.** `Tx.kt:6-8` says `withTransaction` uses a deferred `BEGIN`. It uses `BEGIN IMMEDIATE` (`ServerDatabase.kt:265`). Both wrappers are already equivalent, which supports §5.3's single shared function.

---

### 10. Files not in the plan's list

Whole-tree grep of `server/src/main/kotlin` for `prepareStatement`, `createStatement`, `.query(`, `.queryOne(`, `.update(` on a connection, `scalarLong`, `execute(`, `executeQuery`/`executeUpdate`, the transaction wrappers, `java.sql`, `DriverManager` and SQL keyword strings. Excluding this part's files and the six files covered by other agents, it finds **no other file that executes SQL**.

Files with hits that run no SQL:
- `admin/AdminApiDirectory.kt:635` calls `AuditLogger.count`/`query`, so it is covered through §4.
- `HubServices.kt:226` and `Main.kt:171` construct `ServerDatabase("jdbc:sqlite:…/flash-hub.db")`. These are the two places M1 must switch to the Postgres configuration of §5.2.
- `core/FlashServerEngine.kt:185, 357, 368, 419` call `incrementalVacuum` and `probe`.


---

## Part D — Table 2, process singletons, and Table 4, relay handshake check


Produced 2026-12-07 by grep plus reading, on worktree `master-server` (branch base `98232e97`). Read-only: no source file changed,
nothing built. Paths are relative to `server/src/main/kotlin/com/transfer/flash/server/` unless they start with `core/`.

Greps used: `object` / `companion object` declarations; top-level `val`/`var`; `@Volatile`, `Atomic*`, `ConcurrentHashMap`,
`by lazy`, `ThreadLocal`; `System.setProperty|getenv|getProperty`, `Security.addProvider|insertProvider`, `Runtime.getRuntime`,
`addShutdownHook`, `Executors.`, `Thread(`, `GlobalScope`, `CoroutineScope(`, `Dispatchers.`, `Class.forName`, `DriverManager`,
`poolName`, `MBean`, fixed `Paths.get("..")`/`File("..")`. Every hit was read in context.

Context: `HubServices.build` (`HubServices.kt:194-541`) already constructs almost every stateful service per call: the relay pool
(`:274`), metrics (`:275`), client-address resolver (`:276`), directory (`:277`), audit (`:280`), admin auth (`:281`), file store
(`:295`), mailbox (`:317`), cached mailbox stats (`:328`), bearer store (`:337`/`:348`), challenge auth (`:349`), enrolment (`:355`),
rate limits (default parameter `:199`), the housekeeping executor (default parameter `:200-202`), and one `FlashServerEngine`
(`:406`), which builds its own `RelayFrameRouter`, `TtlSweeper`, coroutine scope and Netty `embeddedServer`
(`core/FlashServerEngine.kt:150-197`). So the hub is mostly instance-scoped already; the table below lists what is not.

### Table 2 — Process singletons

| file:line | Symbol | What state it holds | Collides with two HubServices in one JVM? | M3 fix |
|---|---|---|---|---|
| `directory/DirectoryRoutes.kt:632` (used at `:222`, cleared at `:635`) | top-level `private val lookupMissLimiters = ConcurrentHashMap<String, DirectoryPrivacy.LookupMissLimiter>()` | One `LookupMissLimiter` (60 lookups/min, 10 misses/min, `directory/DirectoryPrivacy.kt:95-117`) per **device id**, for `GET /api/v1/directory/people/{id}`; the whole map is `clear()`ed when it reaches `MAX_LOOKUP_LIMITERS = 20_000` (`:639`). | **Yes.** Keyed by device id only, so the same device id in two orgs shares one budget, and the 20 000-entry `clear()` is counted across all tenants: 50 tenants of 400 devices reach it and keep resetting every tenant's miss limit (the anti-enumeration guard of A2 §3.3.2 weakens for everyone). | Pass an instance in: move the map into a per-hub object (e.g. a field of `HubRateLimits` or a `LookupMissLimiters` built in `HubServices.build` and passed to `directoryRoutes(...)`). Add the "two runtimes, no shared state" test. |
| `HubServices.kt:200-202` | default `scheduler = Executors.newSingleThreadScheduledExecutor { Thread(r, "flash-hub-housekeeping") }` | One daemon thread per `build` call (instance, not shared); fixed thread name. | **Benign.** A new executor per call, stopped by `stop()` (`:134-137`); only the thread name is the same for every tenant, so thread dumps and log lines (`[%thread]` in `logback.xml`) cannot tell tenants apart. | Leave the executor; name the thread `flash-hub-housekeeping-<slug>` (pass a name or the executor in from `TenantRuntimeManager`). |
| `storage/ServerDatabase.kt:124` | `poolName = "FlashServerHikariPool"` | Hikari pool name, same for every `ServerDatabase`. | **Benign.** No `registerMbeans` anywhere in `server/src/main` (grep), so no JMX name clash; Hikari log lines and its housekeeper thread names are ambiguous across tenants. | Pass a pool name in (`flash-<slug>`), together with the Postgres pool size the plan already passes (§7.6). |
| `storage/ServerDatabase.kt:89-96` | `Class.forName("io.github.willena.sqlite.JdbcDriver")` | Registers the JDBC driver in `java.sql.DriverManager`. | **Benign.** JVM-global by nature; registering twice is harmless. M1 replaces the data path with Postgres anyway. | Leave (JVM-global by nature). |
| `storage/ServerDatabase.kt:77` (constructor default `:72`) | `DEFAULT_JDBC_URL = "jdbc:sqlite:mailbox.db"` | A CWD-relative file path used when `ServerDatabase()` is built with no URL. | **Benign.** `HubServices.build` always passes a URL (`:226`) or the injected database; no production caller uses the default (grep `ServerDatabase()` finds none). Two tenants would collide only if a future caller relied on the default. | Leave; M1 should remove the default (make the URL required) so no tenant can silently share `./mailbox.db`. |
| `core/FlashServerEngine.kt:153`, `relay/RelayFrameRouter.kt:95`, `relay/RelaySession.kt:66`, `relay/RelayConnectionPool.kt:34`, `auth/SqliteRevocationService.kt:93`, `observability/CachedMailboxStats.kt:22`; `withContext(Dispatchers.IO)` in `files/FileRoutes.kt:67-158` | `CoroutineScope(SupervisorJob() + Dispatchers.IO / Dispatchers.Default)` | Each scope is per instance, but every one runs on the process-wide `Dispatchers.IO` (64 threads by default) or `Dispatchers.Default`. | **Benign (no shared state), but a noisy-neighbour risk.** All tenants' blocking JDBC and file I/O share one 64-thread IO pool; one tenant's slow database or a burst of file chunks can starve the others' mailbox drains and relay spills. | Leave for M3 (JVM-global by nature); M8 measures 50 tenants. If it shows starvation, give each tenant `Dispatchers.IO.limitedParallelism(n)` passed in through `HubServices`. |
| `core/FlashServerEngine.kt:376` and `:430`, `:471-472` | `Runtime.getRuntime()` in `/metrics` (`flash_jvm_memory_used_bytes`) and `/health/detail` (`memory.usedBytes/maxBytes`) | Reads the JVM-wide heap. | **Benign (no shared state).** Every tenant reports the whole master JVM's heap as its own. The front door does not proxy `/metrics` or `/health/detail` (plan §7.6), so only the master sees it. | Leave in the tenant; the master reports JVM memory once in its own health. |
| `observability/OperationalMonitor.kt:66` (`probeDirectory` `:74-83`), called from `core/FlashServerEngine.kt:144-146` | `public object OperationalMonitor` | Stateless object, but its disk probe reads the filesystem that holds `dataDir`. | **Benign (stateless).** All tenants on one volume report the same disk numbers, so one disk-pressure condition raises `disk_pressure` in every tenant at once. | Leave; the master aggregates. Optionally pass `diskUsageProvider = null` for tenants and alert once at master level. |
| `admin/AdminAuthService.kt:230-243` (enabled by `HubServices.kt:282`) | `println(...)` first-run banner on stdout | Writes to the process-wide `System.out`; the banner shows `setupUrlFor(config)` (`HubServices.kt:79-89`), which for a tenant is the loopback admin port (`http://127.0.0.1:<20001+2·id>/admin/setup`). | **Benign (no shared state), but misleading.** With N tenants in first-run state the operator sees N identical banners without an org name, each pointing at a loopback port the front door does not expose. The token file itself is per `dataDir` (`config/ServerConfig.kt:159`). | Pass `printSetupTokenToConsole = false` through `HubServices.build` for tenants (the master creates the first admin, §7.5 `ADMIN` step). |
| `Main.kt:98-106` | `Runtime.getRuntime().addShutdownHook(Thread(..., "flash-server-shutdown-hook"))` | One JVM shutdown hook that stops the single hub of `serve`. | **Benign.** Only `serve` registers it; a master does not call `serve`. | Leave; the master registers one hook that stops `TenantRuntimeManager` (all runtimes, at most N in parallel). |
| `Main.kt:118` | `System.getenv(ROOT_PASSPHRASE_ENV)` (`FLASH_ROOT_PASSPHRASE`) | Env read outside `ServerConfig`. | **Benign.** Used only by the `keytool` CLI path (`runKeyTool`, `:116-132`), never by `HubServices`. | Leave. The master's `DelegationRenewer` must call `KeyTool` with an explicit `PassphraseSource`, not this env var. |
| `config/ServerConfig.kt:197` | `fromEnvironment(env = System.getenv())` | The only env read for hub settings. | **Benign.** Tenants get a `ServerConfig` built by the master (§7.6), not from the environment. | Leave; never call `fromEnvironment` for a tenant. |
| `config/ServerConfig.kt:293-308` (`detectLanIpv4`), used by `:286-289` and `config/TlsSupport.kt:105` | `NetworkInterface.getNetworkInterfaces()` | Reads the host's network interfaces (process-wide fact). | **Benign.** Reached only when `externalUrl` is blank or `tlsMode = self`; tenants set both (`externalUrl` = master URL + `/o/<slug>`, `tlsMode = none`). | Leave. |
| `KeyTool.kt:117-118`, `:147`, `:208` | `SERIAL_FILE = "delegation-serial.txt"` resolved next to the root key file | The last delegation serial issued by one root key. | **Benign if each org's root key lives in its own directory**; if two orgs' root key files share a directory they share one serial file (wrong serials, and `issueDelegation` refuses "not higher than the last issued"). Not used by `HubServices`. | Master: keep each org's root key in a per-org directory (`master_org_secrets` / `data_dir`). |
| `KeyTool.kt:106`, `:194` | default `outFile = Paths.get("delegation.cert")` / `Paths.get("revocations.signed")` | CWD-relative default output paths of the CLI. | **Benign** for the CLI; would collide if the master's `DelegationRenewer` used the defaults. | Master always passes the tenant's `delegationPath` explicitly (atomic write, §7.5). |
| `HubServices.kt:196`, `auth/ChallengeResponseAuth.kt:96-196`, `auth/BearerTokenStore.kt:32-71`, `directory/DirectoryPrivacy.kt:98` | `clock = System::currentTimeMillis` defaults | No `Clock` singleton exists; components default to the system clock, and `HubServices.build` does not pass `clock` to `ChallengeResponseAuth` (`:349-354`) or `BearerTokenStore` (`:337`, `:348`). | **Benign.** All tenants read the same wall clock, which is correct; only matters for fake-clock tests of two runtimes. | Leave; pass `clock` through when the two-runtime test needs a fake clock. |
| `auth/RestSupport.kt:20` | top-level `private val correlationRandom = SecureRandom()` | A `SecureRandom` for correlation ids. | **Benign** (thread-safe RNG, no tenant data). | Leave. |
| `relay/RelayFrameRouter.kt:1187-1194` | `public object SecureNonce { private val random = SecureRandom() }` | RNG for relay challenge nonces (default `nonceSource`, `:94`). | **Benign** (thread-safe RNG; nonces are per connection). | Leave. |
| `auth/KeyFiles.kt:242-245` | `object RootKeyFile { private val random = SecureRandom() }` | RNG for root-key file encryption (keytool). | **Benign.** | Leave. |
| `auth/Spki.kt:15-19` | `object Spki { private val p256 by lazy { ... } }` | The P-256 curve parameters, computed once. | **Benign** (immutable after init). | Leave. |
| `ServerVersion.kt:3-7` | `internal object ServerVersion { val value = ... }` | Version string read once from a classpath resource. | **Benign** (immutable, same jar for every tenant). | Leave. |
| `admin/AdminConsoleWeb.kt:70` | top-level `val AdminConsoleHeaders = createApplicationPlugin(...)` | A Ktor plugin *definition* (no state); installed per `Application` at `core/FlashServerEngine.kt:209`. | **Benign.** Each tenant's Netty server has its own `Application`; the definition is immutable. | Leave. |
| `admin/AdminConsoleWeb.kt:101` (built by default parameter at `:192`, `invites/InviteWebRoutes.kt:13`) | `StaticAssets.cache = ConcurrentHashMap<String, Asset>()` | Cached classpath assets (admin UI, invite UI) with ETags and gzip copies. | **Benign.** One instance per route installation, so per tenant (duplicated memory, about the size of `admin-ui/`); contents are identical classpath bytes. | Leave; optionally share one immutable cache across tenants to save memory. |
| `auth/ApiGate.kt:29`, `core/RequestPathGuard.kt:21` | `HubPrincipalAttribute`, `CanonicalPathAttribute` (`AttributeKey`) | Immutable keys into per-call attributes. | **Benign.** | Leave. |
| `server/src/main/resources/logback.xml` (whole file) | Global logback configuration (`STDOUT`, `com.transfer.flash` at INFO) | Process-wide logger configuration; no code calls `LoggerContext`/`setLevel` (grep). | **Benign**, but log lines carry no tenant: every tenant logs through the same named loggers (`HubServices`, `RelayFrameRouter`, ...). | Leave the configuration; add the slug to each tenant's log lines (MDC set on the tenant's own threads, or a slug prefix passed through `HubServices`). |
| — (grep found none) | `Security.addProvider` / `insertProvider`, `System.setProperty`, `GlobalScope`, `ThreadLocal`, `SSLContext.setDefault`, `Locale/TimeZone.setDefault` | — | **No.** None exist in `server/src/main` or `core/hub-protocol`. `config/TlsSupport.kt:111-130` uses BouncyCastle's `JcaX509v3CertificateBuilder`/`JcaContentSignerBuilder` without registering a provider. | — |
| Instance-scoped, checked | `BearerTokenStore.entries` (`auth/BearerTokenStore.kt:29`), `ChallengeResponseAuth.activeChallenges` (`auth/ChallengeResponseAuth.kt:88`), `TokenBucketLimiter.buckets` (`auth/RateLimiter.kt:27`) inside `HubRateLimits`, `StepUpAuth.challenges` (`admin/StepUpAuth.kt:110`), `RelayConnectionPool.sessions` (`relay/RelayConnectionPool.kt:33`), `ConnectionLimiter` (`relay/RelayPolicy.kt:94-96`, built at `relay/RelayFrameRouter.kt:116`), `RelayFrameRouter.activeCalls` (`:117`), `RelayMetrics.series` (`observability/RelayMetrics.kt:19`), `HubGroupJoinLinks.memoryLinks` (`directory/HubGroupJoinLinks.kt:42`), `ContactPolicy.cachedSnapshot` (`directory/ContactPolicy.kt:34`), `OrganizationDirectory.mutationSeq` (`directory/OrganizationDirectory.kt:346`), `MailboxQueue` counters (`mailbox/MailboxQueue.kt:53-56`), `TtlSweeper` counters (`mailbox/TtlSweeper.kt:37-38`), `HubServices.lastDelegationMtime` (`HubServices.kt:126-127`), `DelegationManager` (`auth/DelegationManager.kt:62-66`), `AdminAuthService` setup state (`admin/AdminAuthService.kt:204-211`), `AuditLogger` chain (instance per `db`, `admin/AuditLogger.kt:81-87`), `SecretBox`/data key (per key file, `HubServices.kt:228-247`), `Migrator.components` (`storage/Migrations.kt:35`) | Class fields, one per object built in `HubServices.build`. | **No.** Each tenant's `build` call creates its own; nothing is static. | Leave. |

#### Stateless, no collision

Constants, pure functions or immutable shared sentinels only.

- `admin/AdminAuthService.kt:47`, `:132` (constants)
- `admin/AdminConsoleWeb.kt:34` `AdminSecurityHeaders`; `:169` `StaticAssets` companion; `:215` `LEGACY_REDIRECTS`
- `admin/AdminWeb.kt:24` `AdminListenerPolicy.Open`; `:36` `CsrfGuard`; `:160` cookie names
- `admin/AuditLogger.kt:89` (constants, `MIGRATIONS`)
- `admin/ConsoleKeys.kt:17`; `admin/ConsoleScope.kt:15`, `:58` `AdminRoutePolicies`; `admin/EnrollLandingPage.kt:9`; `admin/QrCodeGenerator.kt:14`
- `admin/StepUpAuth.kt:16` `StepUpActions`; `:99` (constants)
- `admin/AdminApi.kt:86-96`, `:825`, `:861-864`, `:1026-1027`; `admin/AdminApiDirectory.kt:34` `CONSOLE` (immutable data object)
- `announcements/AnnouncementStore.kt:907`; `announcements/AnnouncementText.kt:13`
- `auth/ApiGate.kt:23` `AuditSink.None`; `:71` `DEFAULT_PUBLIC_PATHS`
- `auth/BearerTokenStore.kt:77`; `auth/ChallengeResponseAuth.kt:287`; `auth/ClientAddress.kt:117` `RateKeys`
- `auth/DelegationManager.kt:28`, `:192`; `auth/EnrollmentService.kt:468`
- `auth/KeyFiles.kt:38` `SecureFiles`; `:180` `KeyFiles`
- `auth/RateLimiter.kt:77`, `:139` (`unlimited()` builds new instances)
- `auth/RevocationService.kt:32` `RevocationService.None` (no-op; also the wiring while awaiting delegation)
- `auth/SecretBox.kt:84` `SecretBox.None` = `SecretBox(null)` (immutable)
- `auth/ServerCerts.kt:21` `JvmEcdsaVerifier`; `auth/SqliteRevocationService.kt:404`
- `config/ServerConfig.kt:161`; `config/TlsSupport.kt:45` `TlsSupport` (logger + constants; `loadOrCreate` is per `config.dataDir`)
- `core/FlashServerEngine.kt:554`; `core/RequestPathGuard.kt:27` `CanonicalPath`, `:111` `BaselineHeaders`
- `directory/ContactPolicy.kt:75-77` `ContactPolicy.AllowAll` (its `AtomicReference` is never filled when `directory == null`, `:45-47`, `:66-67`)
- `directory/DirectoryPrivacy.kt:15`; `directory/DirectoryRoutes.kt:725` `SealingKeyLookup.None`; `directory/HubGroupJoinLinks.kt:421`
- `directory/OrganizationDirectory.kt:166` `DirectoryVisibility`, `:295` `DirectoryActor.CONSOLE`, `:1823` `NoPresence`, `:1828`
- `files/FileModels.kt:55`, `:67`; `files/FileSettings.kt:12`; `files/FileStore.kt:780`
- `identity/DeviceNameService.kt:28`, `:31`; `identity/HubIdentifiers.kt:6`; `identity/IdentityStore.kt:97`, `:100`, `:756`
- `KeyTool.kt:315`
- `mailbox/MailboxModels.kt:37`, `:77`, `:83`; `mailbox/MailboxQueue.kt:613`; `mailbox/MailboxSchema.kt:33`
- `mailbox/MailboxStore.kt:59` `MailboxStore.None`, `:76` `DeviceRegistry.AcceptAll`
- `mailbox/SealedEnvelope.kt:11`, `:50`; `mailbox/TtlSweeper.kt:30`
- `observability/CachedMailboxStats.kt:80`; `observability/LogSanitizer.kt:8`; `observability/MailboxStats.kt:39` `Empty`
- `observability/RelayMetrics.kt:96`, `:108` (metric names only; the registry is the instance field `:19`)
- `relay/CallConfigRoutes.kt:84`; `relay/GroupMembership.kt:13`; `relay/RelayAuth.kt:82`; `relay/RelayConnectionPool.kt:128`; `relay/RelayFrameRouter.kt:1164`
- `storage/ServerDatabase.kt:76` (constants, logger, `inMemory()` names each DB by `System.nanoTime()`)
- `Main.kt:24` (logger); `HubServices.kt:182-187` (constants, logger)
- `core/hub-protocol`: no object or top-level mutable state found (`grep @Volatile|Atomic|ConcurrentHashMap|by lazy|ThreadLocal` hits only local `var`s inside functions and the per-instance `AuthCanonicalWriter.total`, `certs/AuthCanonicalWriter.kt:16`).

### Table 4 — Relay handshake check

#### Server: the relay route, from upgrade to authenticated session

The route is mounted at the bare path, no prefix:

```kotlin
// relay/RelayFrameRouter.kt:727-731
public fun registerRoute(route: Route) {
    route.webSocket(HubContract.PATH_RELAY) {      // HubContract.kt:27  PATH_RELAY = "/flash-relay"
        handleSession(this, call)
    }
}
```

Admission uses the client address only for the connection cap:

```kotlin
// relay/RelayFrameRouter.kt:737-753
val remoteAddress = "${call.request.origin.remoteAddress}:${call.request.origin.remotePort}"
val ipKey = clientKey(call)
...
val refusal = limiter.tryAcquire(ipKey)
if (refusal != null) { ... refuse(session, RelayFrame.Error(HubErrorCodes.ERR_RATE_LIMIT, MESSAGE_TOO_MANY_CONNECTIONS), ...) ; return }
try { runSession(session, remoteAddress) } finally { limiter.release(ipKey) }

// relay/RelayFrameRouter.kt:1119-1120
private fun clientKey(call: ApplicationCall): String =
    com.transfer.flash.server.auth.RateKeys.normalise(clientAddressOf(call))
// core/FlashServerEngine.kt:169   clientAddressOf = clientAddresses::clientIp
```

Challenge, hello, authentication:

```kotlin
// relay/RelayFrameRouter.kt:770-772
val challenge = RelayFrame.Challenge(serverId = serverId, serverNonce = nonceSource(), issuedAt = clock())
session.send(Frame.Text(RelayFrameCodec.encode(challenge)))
// :775   val outcome = withTimeoutOrNull(handshakeTimeoutMs) { readHello(session) }
// :794   val principal = when (val result = auth.authenticate(challenge, hello, clock())) { ... }
// :807   if (isRevokedNow(principal.certSerial, principal.deviceId)) { ... refuse ... }

// core/FlashServerEngine.kt:161-162
authenticator = relayAuthenticator ?: challengeAuth?.let { CertChainRelayAuthenticator(it) },
serverId = challengeAuth?.serverId ?: enrollmentService?.serverId ?: "",
```

```kotlin
// relay/RelayAuth.kt:59-67  (CertChainRelayAuthenticator)
val result = auth.verifyIdentity(
    serverNonce = challenge.serverNonce,
    clientNonce = hello.clientNonce,
    deviceId = hello.deviceId,
    signature = hello.signature,
    deviceCert = hello.deviceCert,
    delegationCert = hello.delegationChain.firstOrNull(),
    currentTimeMs = nowMs,
)
```

```kotlin
// auth/ChallengeResponseAuth.kt:79   val serverId: String = FlashCrypto.sha256FingerprintHex(rootPublicKey),
// auth/ChallengeResponseAuth.kt:206-213  (chain check: cert -> delegation -> pinned root, revocation list, time windows)
val status = deviceCert.checkChain(delegation = delegationCert, rootPublicKey = rootPublicKey, verifier = verifier,
    timestamp = currentTimeMs, revocations = revocationListProvider(), clockSkewToleranceMs = clockSkewToleranceMs)
// auth/ChallengeResponseAuth.kt:228-245  (possession signature)
val signedBytes = HubAuth.authSigningBytes(
    serverId = serverId, serverNonce = serverNonce, clientNonce = clientNonce,
    deviceId = deviceId, certSerial = deviceCert.serial,
)
val signatureValid = verifier.verify(publicKeySpki = Base64.getDecoder().decode(deviceCert.subjectPublicKey),
    data = signedBytes, signature = Base64.getDecoder().decode(signature))
// :247-272  role/department from the registry row (identities.device(id)), status must be ACTIVE
```

The signed bytes (shared by both sides):

```kotlin
// core/hub-protocol/.../certs/HubAuth.kt:32-44
public fun authSigningBytes(serverId: String, serverNonce: String, clientNonce: String, deviceId: String, certSerial: Long): ByteArray =
    AuthCanonicalWriter(AUTH_TAG)          // AUTH_TAG = "flash-hub-auth-v1" (:18)
        .text(serverId).text(serverNonce).text(clientNonce).text(deviceId).long(certSerial)
        .build()
// core/hub-protocol/.../certs/AuthCanonicalWriter.kt:14-40: every field = 4-byte big-endian length + bytes; the tag is the first field;
// .long() is 8 bytes big-endian behind its own 4-byte length.
```

#### Client: the relay handshake

```kotlin
// core/enterprise/.../relay/KtorRelayTransport.kt:142   client.webSocket(urlString = url) { ... handshake(identity) ... }
// :373-391  normalizeRelayUrl: https->wss, http->ws, strips the query, appends PATH_RELAY to whatever path the hub URL has
//           ("https://m.example/o/acme" -> "wss://m.example/o/acme/flash-relay")
// :204-208
val pinned = identity.expectedServerId
if (pinned.isNotBlank() && !pinned.equals(challenge.serverId, ignoreCase = true)) {
    return@withTimeoutOrNull fail("serverId does not match the pinned realm", kind = RelayFailureKind.SERVER_MISMATCH)
}
// :210-221
val clientNonce = identity.nonceSource()
val signature = Base64.encode(identity.signer.sign(HubAuth.authSigningBytes(
    serverId = challenge.serverId, serverNonce = challenge.serverNonce, clientNonce = clientNonce,
    deviceId = identity.deviceId, certSerial = identity.deviceCert.serial)))
// :223-235  RelayFrame.Hello(deviceId, clientNonce, name, deviceCert, delegationChain, signature, features)
// :238-241  WELCOME must name the same deviceId
// :365-371  createDefaultHttpClient(): HttpClient(CIO) { install(WebSockets) { maxFrameSize = ... } }  (no Origin header set)
```

#### REST challenge / verify (same check)

```kotlin
// auth/AuthRoutes.kt:120-127   GET|POST /api/v1/auth/challenge -> newChallengeResponse(challengeAuth, clock()), limited by limits.auth per client key
// auth/AuthRoutes.kt:338-346   AuthChallengeResponse(serverId = challengeAuth.serverId, serverNonce, issuedAt, ttlSeconds)
// auth/AuthRoutes.kt:130-176   POST /api/v1/auth/verify: limits.verifyIp (per client key), then limits.verify (per device id),
//                              challengeAuth.verifyChallenge(...) -> bearerTokens.issue(principal)
// auth/ChallengeResponseAuth.kt:172-190  verifyChallenge: consume the REST nonce (single use, 60 s), then verifyIdentity (same bytes as above)
// core/enterprise/.../HubSession.kt:178-216  client: GET "$base${PATH_AUTH_CHALLENGE}", refuse unless challenge.serverId == creds.rootFingerprint
//                              (:236), sign the same authSigningBytes (:189-191 via HubClientAuth.signAuth), POST "$base${PATH_AUTH_VERIFY}"
```

#### Answers

| Question | Answer | Evidence |
|---|---|---|
| Bound to the TLS session (channel binding, `exportKeyingMaterial`, tls-unique, `SSLSession`, peer certificates)? | **No.** Nothing reads the TLS session on either side. The proof covers only `serverId`, the two nonces, the device id and the cert serial. | grep `sslSession\|SSLSession\|exportKeyingMaterial\|tls-unique\|channelBinding\|peerCertificates\|getPeerCertificates` over `server/src/main/kotlin`, `core/hub-protocol/src`, `core/enterprise/src/commonMain`: no hits. Signed bytes: `HubAuth.kt:32-44`. |
| Bound to the client IP? | **Not in the authentication decision.** The IP is used for admission and rate limits only: the relay per-IP connection cap (`RelayFrameRouter.kt:739`, `:746`; `RelayPolicy.kt:38` `maxConnectionsPerIp = 100`), REST per-IP buckets on challenge/verify (`AuthRoutes.kt:122`, `:126`, `:133`) and logging (`RelayFrameRouter.kt:737`). The address is the right-most untrusted `X-Forwarded-For` entry when the TCP peer is a trusted proxy, else the TCP peer (`auth/ClientAddress.kt:43-51`, `:92-96`); no Ktor `XForwardedHeaders` plugin is installed (grep), so `call.request.origin` is the raw peer. | quoted above |
| Bound to the Host header, URL, scheme or Origin? | **No, for relay and REST auth.** The challenge carries `serverId` = SHA-256 of the organisation **root** public key (`ChallengeResponseAuth.kt:79`), not a URL or host; the server checks no `Origin` on the WebSocket upgrade and no `Host`; the client compares `serverId` to its pinned root fingerprint (`KtorRelayTransport.kt:204-208`, `HubSession.kt:236`). Host/Origin are used only by the **admin console** CSRF check (`admin/AdminWeb.kt:50-85`, `:139-150`: Origin must equal the `Host` header or the `externalUrl` authority) and scheme only by the console cookie choice (`admin/AdminWeb.kt:101`, `:113-125`, via `X-Forwarded-Proto` from a trusted proxy, `auth/ClientAddress.kt:59-60`). | grep `HttpHeaders.Host\|headers["Host"]\|origin.scheme\|request.local.scheme\|X-Forwarded-Host\|X-Forwarded-Prefix` in `server/src/main/kotlin`: only `AdminWeb.kt:145` (`h["Host"]`) and `ServerConfig.kt:92` (config validation of `externalUrl`). |
| What does the signature cover? | `AuthCanonicalWriter("flash-hub-auth-v1")` over `serverId` (upper-case hex root fingerprint, text), `serverNonce` (Base64URL 32 random bytes, text), `clientNonce` (text), `deviceId` (text), `certSerial` (8-byte big-endian long); each field length-prefixed with 4 bytes big-endian. Identical on both sides (`HubAuth.kt:32-44`; server `ChallengeResponseAuth.kt:228-234`; client `KtorRelayTransport.kt:212-219`, REST client `HubSession.kt:189-191`). The relay nonce is per socket (`RelayFrameRouter.kt:771`, `SecureNonce` `:1187-1194`); the REST nonce is single-use in the hub's own store (`ChallengeResponseAuth.kt:172-179`). | quoted above |
| **Verdict:** does a plain reverse-proxy hop break authentication? | **No — no owner decision needed.** TLS ended at the front door, plain HTTP/WS on loopback to the tenant, `/o/<slug>` stripped: the device still proves possession of its certified key over a fresh hub nonce and the tenant's root fingerprint, and the chain is checked against that tenant's pinned root. Nothing depends on TLS, Host, URL or origin. Each tenant has its own root, so a device of org A that dials `/o/B` is refused **client-side** (`SERVER_MISMATCH`, `KtorRelayTransport.kt:205-207`) before it signs anything. | — |

#### Requirements on the front door that follow (not auth breakers)

1. **`X-Forwarded-For` must be set and the tenant must trust loopback** (plan §7.6 already says both). Without it every client is
   `127.0.0.1`: the relay per-IP cap (100 sockets, `RelayPolicy.kt:38`) becomes an org-wide cap and the REST per-IP buckets
   (`auth` burst 30, `verifyIp`, `enroll`, `unauthenticated`; `auth/RateLimiter.kt:86-136`) are shared by the whole organisation, so a
   hub restart's reconnect storm would be refused with 429 / `ERR_RATE_LIMIT`. This is availability, not authentication.
2. **`X-Forwarded-Proto` must be the real scheme** (plan §7.6). It only changes the console cookie (`__Host-` + `Path=/` over https,
   `admin/AdminWeb.kt:113-125`).
3. **Do not try to forward the browser's `Host`.** The console CSRF check passes through the `externalUrl` branch
   (`admin/AdminWeb.kt:79-83`) because the tenant's `externalUrl` authority is the master host; the `Host` the tenant sees will be the
   loopback upstream. (Recalled JDK fact, not re-checked today: `java.net.http.HttpClient` refuses to set `Host` unless the JVM-global
   system property `jdk.httpclient.allowRestrictedHeaders` is set. That property would be a new process-wide setting; avoid it.)
4. **WebSocket limits** must match the tenant's plugin: `pingPeriod`, `timeout` from `RelayPolicy`, `maxFrameSize =
   HubContract.MAX_FRAME_BYTES`, `masking = false` (`core/FlashServerEngine.kt:213-218`). The handshake deadline is
   `HubContract.HANDSHAKE_TIMEOUT_MS` (10 s, `core/FlashServerEngine.kt:102`); the proxy's upstream connect (5 s, plan) fits inside it.

#### What would break only if the `/o/<slug>` prefix is NOT stripped

- **Relay:** the tenant mounts `/flash-relay` only (`RelayFrameRouter.kt:729`); an upgrade on `/o/<slug>/flash-relay` matches no route
  → 404 → the client sees a transport failure. Fails closed.
- **REST:** routes are mounted at `HubContract.PATH_API` (`auth/AuthRoutes.kt:100`). The bearer gate decides by the canonical path
  prefix: `if (path != HubContract.PATH_API && !path.startsWith(HubContract.PATH_API + "/")) return true` (`auth/ApiGate.kt:51`).
  Today an unstripped `/o/<slug>/api/v1/...` passes the gate as "not API" and then 404s — fails closed. **Hazard for M3:** if routes are
  ever mounted under a `publicBasePath` while the gate still compares against the bare `/api/v1`, every protected route would skip the
  gate (handlers still call `requirePrincipal`, defence in depth per `ApiGate.kt:36-37`, but the per-principal / unauthenticated rate
  limits at `:56` and `:63` would be skipped). Keep stripping, or change the gate and the routes together and test it.
- **Console:** `AdminSecurityHeaders.covers` (`admin/AdminConsoleWeb.kt:61-63`) and the console routes and legacy redirects (`:192-212`, `:215-223`) assume
  `/admin`; the non-TLS cookie path is `/admin` (`admin/AdminWeb.kt:120`). All would miss with an unstripped prefix (the plan maps
  `/o/<slug>/console/...` → `/admin/...`, which strips).

#### Side findings for other M0 tables (not part of the relay verdict)

- **Console cookie collides across tenants in the browser.** Behind the front door the tenant sees `X-Forwarded-Proto: https` from a
  trusted proxy, so it sets `__Host-flash_admin_session` with `Path=/` (`admin/AdminWeb.kt:113-125`, name at `:161`). Every tenant
  console on the master host uses the same name and path, so signing in to org B's console replaces org A's cookie (and the browser
  sends A's token to B, which B rejects). The `__Host-` prefix forbids a narrower path. Belongs to table 3 (URL builders / cookie
  paths); needs a per-tenant cookie name or a per-tenant host.
- **Client `HubUrlPolicy.sameHub` ignores the path** (`core/enterprise/.../HubUrlPolicy.kt:92-96`: host and port only). With
  `/o/<slug>` tenants on one host, every org "is the same hub" to the host pin used by `EnterpriseDirectoryClient.kt:288`,
  `HubRestExecutor.kt:50` and `files/HubFileTransfers.kt:342`, `:358`. Authentication is still safe (the `serverId` root pin), but a
  bearer token of org A can be attached to a request for org B's URL. Belongs to table 3.
- **`allowInsecure = true` for tenants (plan §7.6) also turns off `requireHttpsInvites`** (`HubServices.kt:363`,
  `auth/EnrollmentService.kt:165`). Tenant `externalUrl` is `https://...` so minted invites stay https, but the guard is gone; and
  `Main.kt:93-95`'s warning does not fire because the master does not go through `serve`. Worth an explicit test in M3.
- `HubServices.build` does not pass `announcements` to `FlashServerEngine` (`HubServices.kt:406-534`), so the engine eagerly opens a
  second `AnnouncementStore` on the same database (`core/FlashServerEngine.kt:154`) that only the legacy route branch uses. Per tenant,
  not a collision; it doubles migration checks at start.


---

## Part E — Table 3, URL builders


Produced 2026-12-07 for `docs/plans/MASTER-MULTITENANT-PLAN.md` §4 item 3. It was built with grep and by reading each hit in the worktree `Flash.worktrees/master-server` at `98232e97`. No product code was changed.

**Scope.**
- `server/src/main/kotlin`.
- `server/src/main/resources/{admin-ui,enroll-ui,invite-ui}`.
- `core/hub-protocol`, `core/enterprise`, `core/common`, `core/messaging`.
- `app/src/main`, `desktop/src`, `ui/chat`.

Test sources are excluded.

**How to read the "Root-relative assumption?" column.** The M2 design (§6.1) has the proxy strip `/o/<slug>` for public routes and rewrite `/o/<slug>/console/...` to `/admin/...`. So route registrations and path matching inside the tenant are **path-safe**: the tenant still sees root paths. Only what the tenant *generates* for a browser or a client needs changing: URLs, redirects, cookie paths, asset links and storage keys. The client must keep the path everywhere it builds or compares a hub URL.

**The "Side" column.** The values are those the brief asked for. "server web" was added for the two small non-console static pages, `enroll-ui` and `invite-ui`, plus the HTML the server renders for them.

---

### A. Findings that change or add to the plan

1. **CSP blocks the planned `<base href>`.** `AdminSecurityHeaders.CSP` (`server/.../admin/AdminConsoleWeb.kt:35-37`) ends with `base-uri 'none'`. That forbids every `<base>` element, so §6.1a's "inject `<base href="<consoleBasePath>/">`" would be ignored by the browser. M2 must either:
   - change the directive to `base-uri 'self'`, which needs a security-doc note; or
   - drop `<base>` and make the 42 links in `index.html` relative to the shell URL `…/console/`.
2. **`index.html` is served as a cached static asset.** `StaticAssets.respond(call, listOf("index.html"), …)` (`AdminConsoleWeb.kt:198-200`) has no templating step. Its ETag is the SHA-256 of the file bytes, cached per process (`AdminConsoleWeb.kt:103-110`). Injecting `data-base` or `<base>` therefore needs a render step, and the ETag must be computed over the rendered bytes, or the `no-store` shell must skip the ETag.
3. **Hub group invites lose their HTTPS wrapper under a base path.** `RealFlashChatRepository.createHubGroupInvite` (`core/messaging/.../RealFlashChatRepository.kt:2602-2604`) passes `baseUrl(hubUrl).removePrefix("https://")` to `InviteAppLink.wrap`, giving `m.example/o/acme`. `wrap` rejects the `/` (`InviteAppLink.kt:94-97`), so the code silently falls back to the bare `flash://g/2/<token>`. The §6.2 test list does not cover this.
4. **Cross-tenant group-invite check is host-only.** `acceptHubGroupInvite` (`RealFlashChatRepository.kt:2614-2622`) compares only the link host with the enrolled host. On a master every tenant shares one host. Also, `flash://g/2/<token>` carries no hub identity. An org-B link opened by an org-A device is therefore sent to org A's `/groups/join-links/resolve`. The hub refuses it, but with the wrong message. This needs a decision: put the slug or hub path into the wrapper/fragment, or accept the behaviour and reword the error.
5. **A `flash-relay` slug would break the client.** `HubUrlPolicy.baseUrl` cuts at the *first* `"/flash-relay"` substring (`HubUrlPolicy.kt:85`), and `KtorRelayTransport.normalizeRelayUrl` tests `endsWith("/flash-relay")` (`KtorRelayTransport.kt:385`). Both are fine at the root. The plan's slug rule `^(/[a-z0-9-]+)*$` allows the slug `flash-relay` and slugs starting with it, such as `flash-relayco`:
   - `https://m/o/flash-relayco` becomes `https://m/o` (the wrong hub);
   - `https://m/o/flash-relay` is taken to be a relay URL already, so the client never appends the relay path.

   M2 should strip only a trailing `/flash-relay` segment and reserve `flash-relay` (and `console`, `invite`, `api`) as slugs.
6. **`HubUrlPolicy.baseUrl` keeps the path today, although its KDoc says "without a path".** `https://m/o/acme` gives `https://m/o/acme` (`HubUrlPolicy.kt:74-86`). So the REST builders in `core/enterprise` are already path-safe. The KDoc is wrong and should be corrected in M2.
7. **Console cookie on plain http.** The non-TLS cookie path is `"/admin"` (`AdminWeb.kt:123,138`). Behind the master proxy the browser sees `/o/<slug>/console/...`, so a `Path=/admin` cookie would never be sent back. In master mode the plain cookie needs `Path=<consoleBasePath>/` as well, not only the TLS one.
8. **IndexedDB is shared between tenants.** The console's step-up key database `flash-hub-console`, store `stepup-keys`, keyed by `username` (`admin-ui/js/stepup-key.js:8-9,20-21`), is per **origin**, so every tenant on a master shares it. The same admin username in two orgs would overwrite or reuse each other's key record. §6.1a names only `sessionStorage`/`localStorage`. Add IndexedDB to its prefix rule.
9. **Storage inventory.** The console uses exactly one `localStorage` key, `flash.hub.theme` (`js/theme.js:3`, `js/theme-boot.js:4`). It uses **no** `sessionStorage` and no `document.cookie`.
10. **The planned Node guard test needs the right pattern.** All 14 other `'/admin…'` literals in `admin-ui/js` are API-relative paths such as `'/admins/me/password'`, which are path-safe. The guard test must therefore match `"/admin/` or `'/admin/`, not `/admin`.

---

### Table 3 — URL builders

#### Server Kotlin

| file:line | Side | What it builds or matches (quote) | Root-relative assumption? | M2 change needed |
|---|---|---|---|---|
| `server/src/main/kotlin/com/transfer/flash/server/config/ServerConfig.kt:47` and `:228-229`, `:284-291` | server Kotlin | `externalUrl` default = `resolveDefaultExternalUrl(host, port, …)` → `"$scheme://$host:$port"` | yes (default has no path) | Add `publicBasePath`; startup refuses an `externalUrl` that does not end with it (default must append it). |
| `server/.../config/ServerConfig.kt:88-94` | server Kotlin | `URI(externalUrl)`; `require(origin.scheme == "https" && origin.host != null && origin.port in listOf(-1, 443))` for assetlinks | no (host/port only) | None; in master mode tenants should not set `FLASH_INVITE_ANDROID_FINGERPRINTS` (front door serves assetlinks). |
| `server/.../config/ServerConfig.kt:117-127` | server Kotlin | `URI(externalUrl).scheme` must be http(s) | no | Add the `externalUrl` ends-with-`publicBasePath` check and the regex check of both base paths here. |
| `server/.../config/TlsSupport.kt:102-108` | server Kotlin | `hostNamesFor`: `URI(config.externalUrl).host` into the self-signed SAN list | no (host only) | None. |
| `server/.../HubServices.kt:79-90` | server Kotlin | `setupUrlFor`: `"${config.externalUrl.trimEnd('/')}/admin/setup"` (public port) else `"$scheme://$host:${config.adminPort}/admin/setup"` | yes (`/admin/setup` appended to a URL that will carry `/o/<slug>`; console lives at `/o/<slug>/console`) | Build from `consoleBasePath`: `<origin><consoleBasePath>/#/setup` (token in fragment per §6.1a), never `<externalUrl>/admin/setup`. |
| `server/.../admin/AdminAuthService.kt:231` | server Kotlin | fallback `"https://<this hub>/admin/setup"` printed in the first-run banner | yes | Use the same `consoleBasePath`-derived text as `setupUrlFor`. |
| `server/.../auth/EnrollmentService.kt:173-200` (`createInvite`) | server Kotlin | `EnrollmentInvite.buildLink(serverUrl, token, serverId)`; then `URI(serverUrl)` → `authority = host[:port]` → `InviteAppLink.wrap(authority, legacyLink)` | no: wrapper uses only the authority (master root, `/invite/enroll`), full `serverUrl` with path travels inside the fragment | None (matches §6.2 "invite links stay at the master root"); add the §6.2 server test. Callers pass `d.config.externalUrl` at `admin/AdminApi.kt:618,657,857`. |
| `server/.../auth/AuthRoutes.kt:81-97` | server Kotlin | `/enroll` landing: `EnrollmentInvite.buildLink(serverExternalUrl, token, …)`, `hubUrl = serverExternalUrl` | no (uses full externalUrl) | None for the link; see EnrollLandingPage row for its assets. |
| `server/.../auth/AuthRoutes.kt:78` | server Kotlin | route `get("/enroll-assets/{path...}")` | no (route inside tenant) | None. |
| `server/.../admin/EnrollLandingPage.kt:46,50` | server web | `<link rel="stylesheet" href="/enroll-assets/landing.css">`, `<script type="module" src="/enroll-assets/landing.js">` | yes (page served at `/o/<slug>/enroll` would load assets from master root) | Make relative (`enroll-assets/landing.css`), which resolves to `/o/<slug>/enroll-assets/...`. |
| `server/.../admin/AdminConsoleWeb.kt:35-37` | server Kotlin | CSP `"… connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"` | no paths, but `base-uri 'none'` | Conflicts with §6.1a `<base href>`: change to `base-uri 'self'` or drop `<base>` (Finding A1). |
| `server/.../admin/AdminConsoleWeb.kt:61-63` | server Kotlin | `covers(path)`: `path == "/admin" \|\| path.startsWith("/admin/") \|\| path == "/enroll" \|\| path.startsWith("/enroll-assets/") \|\| path.startsWith("/invite/")` | no (matches tenant-internal paths after proxy rewrite) | None, provided the proxy rewrites `/console` → `/admin`; add a test that a rewritten console path still gets the console header set. |
| `server/.../admin/AdminConsoleWeb.kt:193-212` | server Kotlin | `route("/admin")`; `get { call.respondRedirect("/admin/", permanent = false) }`; `get("/")` serves `index.html`; `get("/ui/{path...}")` | yes for the redirect (`Location: /admin/` is master-root-absolute) | In master mode the `/admin` → `/admin/` redirect must emit `Location: <consoleBasePath>/`; routes themselves unchanged. |
| `server/.../admin/AdminConsoleWeb.kt:198-200`, `:103-110` | server Kotlin | `assets.respond(call, listOf("index.html"), CACHE_NO_STORE)`; ETag = SHA-256 of cached bytes | n/a | Needs a render step injecting `data-base` (and `<base>` if kept); ETag over rendered bytes (Finding A2). |
| `server/.../admin/AdminConsoleWeb.kt:205-223` | server Kotlin | `LEGACY_REDIRECTS`: `"/login" to "/admin/"`, `"/setup" to "/admin/#/setup"`, `"/dashboard" to "/admin/#/overview"`, `"/departments"`/`"/groups" to "/admin/#/organization"`, `"/invites" to "/admin/#/invites"`, `"/audit" to "/admin/#/audit"` | yes (root-absolute `Location`) | Build targets from `consoleBasePath` (§6.1a: never root-absolute in master mode); test that no `Location` under `/o/<slug>/console` lacks the prefix. |
| `server/.../admin/AdminWeb.kt:115-145` | server Kotlin | session cookie `path = if (https) "/" else "/admin"` in `setSessionCookie` and `clearSessionCookie` | yes (both values) | Master mode: name `__Secure-flash_admin_<slug>`, `Path=<consoleBasePath>/` for TLS **and** plain (Finding A7); FULL/standalone unchanged. |
| `server/.../admin/AdminWeb.kt:104,160-162` | server Kotlin | `cookieName(call)`: `SECURE_COOKIE = "__Host-flash_admin_session"` / `PLAIN_COOKIE = "flash_admin_session"` | yes (`__Host-` forces `Path=/`, so all tenants on one origin would overwrite one cookie) | Per-tenant name when `consoleBasePath != "/admin"`; `session()` (`:112-113`) reads only that name. |
| `server/.../admin/AdminWeb.kt:70-86` | server Kotlin | `originAllowed`: `URI(origin)` authority vs `Host` and vs `URI(externalUrl)` host[:port] | no (authority only; path ignored) | None in code; add the §6.1 test with a path-carrying `externalUrl` and the §6.1a cross-tenant CSRF test. |
| `server/.../HubServices.kt:309-315`, `core/FlashServerEngine.kt:286` | server Kotlin | `AdminWeb(…, externalUrl = config.externalUrl, policy = AdminListenerPolicy(config.port, config.adminPort, config.adminOnPublicPort))` | no | Pass `consoleBasePath` (and slug) into `AdminWeb` here. |
| `server/.../admin/AdminApi.kt:104` | server Kotlin | `route("/admin/api/v1")` | no (tenant-internal, proxy rewrites `/console/api/v1` → `/admin/api/v1`) | None. |
| `server/.../admin/AdminApi.kt:962`, `AdminApiDtos.kt:370` | server Kotlin | settings DTO `externalUrl = c.externalUrl` (shown in console Settings/Security) | no (display) | None; it will show the path-carrying URL. |
| `server/.../admin/ConsoleScope.kt:61-140` (`AdminRoutePolicies.ALL`, `policyFor` at `:142`) | server Kotlin | keys like `"GET /admin/api/v1/session"` matched against `routeTable()` templates | no (documentation table of tenant-internal templates) | None. |
| `server/.../auth/ApiGate.kt:50-51`, `:72-79` | server Kotlin | `path != HubContract.PATH_API && !path.startsWith(HubContract.PATH_API + "/")`; `DEFAULT_PUBLIC_PATHS = setOf(PATH_ENROLL, PATH_ENROLL_RENEW, PATH_AUTH_CHALLENGE, PATH_AUTH_VERIFY, PATH_HUB_INFO, PATH_REVOCATIONS)` | no (tenant-internal after strip) | None, provided the proxy strips; a request that reaches a tenant un-stripped would bypass the gate's `/api/v1` prefix test and 404 (fail-closed). |
| `server/.../core/RequestPathGuard.kt:24-25`, `:31-55`, `:93-107` | server Kotlin | `canonicalPath()` from `call.request.local.uri`; `CanonicalPath.of` requires leading `/` | no | None; it canonicalises the already-stripped path. |
| `server/.../core/RequestPathGuard.kt:111-117` | server Kotlin | baseline CSP `"default-src 'none'; frame-ancestors 'none'"` | no | None. |
| `server/.../core/FlashServerEngine.kt:237-262` | server Kotlin | `get("/")`, `get(HubContract.PATH_HEALTH)`, `get("${HubContract.PATH_HEALTH}/detail")`, `get("/metrics")` | no (tenant-internal) | None (front door decides whether `/o/<slug>/health` is exposed). |
| `server/.../core/FlashServerEngine.kt:272`, `invites/InviteWebRoutes.kt:12-33` | server Kotlin | `inviteWebRoutes(this, config.inviteSigningFingerprints)`: `get(InviteAppLink.GROUP_PATH)`, `get(InviteAppLink.ENROLL_PATH)`, `get("/invite/assets/invite.css")`, `get("/invite/assets/invite.js")`, `get("/.well-known/assetlinks.json")` | yes by design (must live at the origin root) | None in the function; the front door mounts it at master root (§6.2). Tenant copy at `/o/<slug>/invite/*` is harmless; optionally skip mounting in master mode. |
| `server/.../relay/RelayFrameRouter.kt:729` | server Kotlin | `route.webSocket(HubContract.PATH_RELAY)` | no (tenant-internal) | None (proxy strips `/o/<slug>`). |
| `server/.../admin/ApprovalRoutes.kt:41,54`, `identity/DeviceNameRoutes.kt:37`, `identity/SealingKeyRoutes.kt:50,97`, `relay/CallConfigRoutes.kt:104`; `route(HubContract.PATH_API)` at `announcements/AnnouncementRoutes.kt:53`, `auth/AuthRoutes.kt:101`, `directory/DirectoryRoutes.kt:81`, `files/FileRoutes.kt:55` | server Kotlin | route registration with `HubContract.PATH_*` | no | None. |

#### Server web (invite-ui / enroll-ui) and admin console JS/HTML

| file:line | Side | What it builds or matches (quote) | Root-relative assumption? | M2 change needed |
|---|---|---|---|---|
| `server/src/main/resources/admin-ui/index.html:10-51` (42 links) | admin-ui JS | `href="/admin/ui/favicon.svg"` (10); 5 × `<link rel="stylesheet" href="/admin/ui/css/….css">` (11-15); 34 × `<link rel="modulepreload" href="/admin/ui/js/….js">` (16-49); `<script src="/admin/ui/js/theme-boot.js">` (50); `<script type="module" src="/admin/ui/js/main.js">` (51) | yes (all 42 root-absolute `/admin/ui/...`) | Make all relative (`ui/css/tokens.css` etc.), resolving against the `…/console/` shell URL or an injected `<base>` (CSP permitting, Finding A1); add Node guard test for `"/admin/`. |
| `admin-ui/index.html:1-9` | admin-ui JS | no `<base>`, no `data-base`, no manifest, no service worker | n/a | Server injects `data-base="<consoleBasePath>"` on `<html>` (§6.1). |
| `admin-ui/js/api.js:47` | admin-ui JS | `createApi({ fetchImpl, base = '/admin/api/v1', … })`; `doFetch(base + path + buildQuery(query), { credentials: 'same-origin', redirect: 'error', … })` (`:70`) | yes | Default `base` from `document.documentElement.dataset.base + '/api/v1'`; add the §6.1 Node test with `data-base="/o/acme/console"`. |
| `admin-ui/js/app.js:25-37` | admin-ui JS | `export const api = createApi({ getCsrf, refreshCsrf, … })` (no `base` passed, so the default above applies) | yes (inherits default) | Pass the `data-base`-derived base here or rely on the new default. |
| `admin-ui/js/views/security.js:201,236,281,294,313,316,343,357,404,421,478,494`; `js/stepup.js:138,142`; plus every other `api.get/post/put/delete('/…')` in `js/views/*.js`, `js/main.js:299`, `js/views/setup.js:130,177` | admin-ui JS | API-relative paths such as `api.post('/admins/me/password', …)`, `api.get('/setup/status', …)` | no (appended to `base`) | None; note `'/admins…'` literals must not trip the `/admin/` guard test (Finding A10). |
| `admin-ui/js/stepup-key.js:8-9,20-21` | admin-ui JS | IndexedDB `DB = 'flash-hub-console'`, `STORE = 'stepup-keys'`, `indexedDB.open(DB, 1)`, `keyPath: 'username'` | yes (one per origin; all tenants on a master share it) | Prefix the DB name (or key) with the slug from `data-base` (Finding A8). |
| `admin-ui/js/theme.js:3,7,19-20`; `js/theme-boot.js:4` | admin-ui JS | `localStorage` key `'flash.hub.theme'` | yes (origin-wide) | Prefix with the slug per §6.1a (low risk: theme only). |
| `admin-ui/js/router.js:35-62` | admin-ui JS | `win.location.hash = next`; `win.history.replaceState(null, '', next)` where `next = '#' + path…` | no (fragment only) | None; if a `<base>` is injected, `replaceState('#…')` and `href="#/…"` resolve against the base, so the shell must be served at exactly `<consoleBasePath>/` (with trailing slash). |
| `admin-ui/js/ui/shell.js:53,174`; `js/views/overview.js:61,76,101,119-120,141-143,298-300`; `js/views/login.js:136`; `js/views/devices.js:212` | admin-ui JS | `href: '#/' + item.id`, `href: '#/devices'`, `href: '#/setup'` etc. | no (hash links) | None (same `<base>` caveat as router row). |
| `admin-ui/js/dom.js:14-19` | admin-ui JS | `isSafeHref`: allows `#…`, `'/'`-absolute same-origin paths, `blob:` | no builder, but permits root-absolute links | None today (no caller emits `/…` hrefs found); keep in mind that a root-absolute href would escape the tenant prefix. |
| `admin-ui/js/main.js:185,215,243,321` | admin-ui JS | `returnTo = globalThis.location.hash` | no | None. |
| `admin-ui/js/views/settings.js:70,305`; `js/views/security.js:723` | admin-ui JS | display `mono(s.externalUrl)`, `mono(globalThis.location.origin)` | no (display) | None. |
| `server/src/main/resources/invite-ui/index.html:8-9` | server web | `href="/invite/assets/invite.css"`, `src="/invite/assets/invite.js"` | yes, by design (served only at master root by the front door) | None. |
| `server/src/main/resources/invite-ui/invite.js:10,15` | server web | `location.pathname === "/invite/group"`; `location.pathname === path` | yes, by design (root) | None while invites stay at master root. |

#### Shared protocol (`core/hub-protocol`): `HubContract` path constants

All constants live in `core/hub-protocol/src/commonMain/kotlin/com/transfer/flash/core/hubprotocol/HubContract.kt`.

- **On the server** they are registered as routes inside the tenant, which sees root paths after the proxy strips the prefix.
- **On the client** they are concatenated onto `base`. That base comes from `HubUrlPolicy.baseUrl(hubUrl)`, which keeps the hub path.

So every one of them is path-safe as long as the client base keeps the path.

| file:line | Side | What it builds or matches (quote) | Root-relative assumption? | M2 change needed |
|---|---|---|---|---|
| `HubContract.kt:27` | client core | `PATH_RELAY = "/flash-relay"`; server `RelayFrameRouter.kt:729`; client appended at `KtorRelayTransport.kt:385-387`; duplicated as literal in `HubUrlPolicy.kt:85` | no | None to the constant; fix the substring match at its two users (Finding A5). |
| `HubContract.kt:29` | client core | `PATH_API = "/api/v1"`; server `route(PATH_API)` ×4, `ApiGate.kt:51` prefix | no | None. |
| `HubContract.kt:32` | client core | `PATH_ENROLL_LANDING = "/enroll"`; server `AuthRoutes.kt:81` | no | None (see EnrollLandingPage asset row). |
| `HubContract.kt:35` | client core | `PATH_HEALTH = "/health"`; server `FlashServerEngine.kt:245,252` | no | None. |
| `HubContract.kt:38` | client core | `PATH_HUB_INFO = "$PATH_API/hub"`; `ApiGate.kt:77`; client `EnterpriseDirectoryClient.kt:645`, `files/RealHubFilesApi.kt:144` | no | None. |
| `HubContract.kt:41` | client core | `PATH_AUTH_CHALLENGE = "$PATH_API/auth/challenge"`; `ApiGate.kt:75`; client `HubSession.kt:221` | no | None. |
| `HubContract.kt:44` | client core | `PATH_AUTH_VERIFY = "$PATH_API/auth/verify"`; `ApiGate.kt:76`; client `HubSession.kt:194` | no | None. |
| `HubContract.kt:47` | client core | `PATH_ENROLL = "$PATH_API/enroll"`; `ApiGate.kt:73`; client `EnterpriseEnrollmentClient.kt:96` | no | None. |
| `HubContract.kt:50` | client core | `PATH_ENROLL_RENEW = "$PATH_API/enroll/renew"`; `ApiGate.kt:74`; client `HubSession.kt:296` | no | None. |
| `HubContract.kt:53` | client core | `PATH_REVOCATIONS = "$PATH_API/revocations"`; `ApiGate.kt:78`; client `HubSession.kt:389` | no | None. |
| `HubContract.kt:59` | client core | `PATH_DEVICE_UNENROLL = "$PATH_API/device/unenroll"`; client `HubSession.kt:362` | no | None. |
| `HubContract.kt:67` | client core | `PATH_DEVICE_SEALING_KEY = "$PATH_API/device/sealing-key"`; server `SealingKeyRoutes.kt:50,97`; client `EnterpriseDirectoryClient.kt:730,753` | no | None. |
| `HubContract.kt:74` | client core | `PATH_DEVICE_NAME = "$PATH_API/device/name"`; server `DeviceNameRoutes.kt:37`; client `EnterpriseDirectoryClient.kt:536` | no | None. |
| `HubContract.kt:80` | client core | `PATH_APPROVALS = "$PATH_API/approvals"`; server `ApprovalRoutes.kt:41,54`; client `EnterpriseDirectoryClient.kt:382,393` | no | None. |
| `HubContract.kt:83` | client core | `PATH_DIRECTORY_DEPARTMENTS = "$PATH_API/directory/departments"`; client `EnterpriseDirectoryClient.kt:499` | no | None. |
| `HubContract.kt:86` | client core | `PATH_DIRECTORY_GROUPS = "$PATH_API/directory/groups"`; client `EnterpriseDirectoryClient.kt:396` | no | None. |
| `HubContract.kt:89` | client core | `PATH_DIRECTORY_MEMBERS = "$PATH_API/directory/members"`; client `EnterpriseDirectoryClient.kt:401,410,432` | no | None. |
| `HubContract.kt:92` | client core | `PATH_DIRECTORY_PEOPLE = "$PATH_API/directory/people"`; client `EnterpriseDirectoryClient.kt:458,484`, `DirectoryPrivacyClient.kt:92` | no | None. |
| `HubContract.kt:95` | client core | `PATH_DIRECTORY_SYNC = "$PATH_API/directory/sync"`; client `EnterpriseDirectoryClient.kt:670` | no | None. |
| `HubContract.kt:98` | client core | `PATH_GROUP_JOIN_REQUEST = "$PATH_API/groups/join-request"`; client `EnterpriseDirectoryClient.kt:504` | no | None. |
| `HubContract.kt:101` | client core | `PATH_GROUP_JOIN_REQUESTS = "$PATH_API/groups/join-requests"`; client `EnterpriseDirectoryClient.kt:509` | no | None. |
| `HubContract.kt:104` | client core | `PATH_GROUP_JOIN_DECISION = "$PATH_API/groups/join-requests/decision"`; client `EnterpriseDirectoryClient.kt:516` | no | None. |
| `HubContract.kt:107` | client core | `PATH_DIRECTORY_ME = "$PATH_API/directory/me"`; client `EnterpriseDirectoryClient.kt:521` | no | None. |
| `HubContract.kt:110` | client core | `PATH_CALL_ICE = "$PATH_API/calls/ice-config"`; server `CallConfigRoutes.kt:104`; client `HubSession.kt:412` | no | None. |
| `HubContract.kt:125` | client core | `PATH_DEPARTMENTS = "$PATH_API/departments"`; no main-code use found | no | None. |
| `HubContract.kt:128` | client core | `PATH_GROUPS = "$PATH_API/groups"`; client `EnterpriseDirectoryClient.kt:587` | no | None. |
| `HubContract.kt:129` | client core | `PATH_GROUP_CREATE_WITH_MEMBERS = "$PATH_GROUPS/create-with-members"`; client `EnterpriseDirectoryClient.kt:612` | no | None. |
| `HubContract.kt:130` | client core | `PATH_GROUP_JOIN_LINKS = "$PATH_GROUPS/join-links"`; client `EnterpriseDirectoryClient.kt:619` | no | None. |
| `HubContract.kt:131` | client core | `PATH_GROUP_JOIN_LINK_RESOLVE = "$PATH_GROUP_JOIN_LINKS/resolve"`; client `EnterpriseDirectoryClient.kt:625` | no | None. |
| `HubContract.kt:134` | client core | `PATH_GROUP_MEMBERS = "$PATH_API/groups/members"`; client `EnterpriseDirectoryClient.kt:637` | no | None. |
| `HubContract.kt:137` | client core | `PATH_ANNOUNCEMENTS = "$PATH_API/announcements"`; client `announcements/RealHubAnnouncementsApi.kt:114,156,193,220,253,281,302` | no | None. |
| `HubContract.kt:140` | client core | `PATH_ADMIN_ANNOUNCEMENTS = "/admin/api/v1/announcements"`; no main-code use found (server uses `route("/announcements")` under `route("/admin/api/v1")`) | yes (hard-coded console prefix) | None functionally (dead constant); delete or document as tenant-internal in M2. |
| `HubContract.kt:159` | client core | `PATH_FILES = "$PATH_API/files"`; client `files/RealHubFilesApi.kt:65,87,99,106,118,133` | no | None. |

#### Client core (`core/enterprise`, `core/common`, `core/messaging`)

`HubUrlPolicy` is in `core/enterprise/src/commonMain/kotlin/com/transfer/flash/core/enterprise/HubUrlPolicy.kt`. Its two key functions are quoted in full:

```kotlin
// HubUrlPolicy.kt:74-86
/** `scheme://host[:port]` without a path, with a trailing slash removed; the form REST clients append paths to. */
public fun baseUrl(url: String): String {
    val trimmed = url.trim().removeSuffix("/")
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return trimmed
    val scheme = trimmed.substring(0, schemeEnd).lowercase()
    val http = when (scheme) {
        "ws" -> "http"
        "wss" -> "https"
        else -> scheme
    }
    return http + trimmed.substring(schemeEnd).substringBefore("/flash-relay").removeSuffix("/")
}

// HubUrlPolicy.kt:88-96
/**
 * True when [a] and [b] name the same hub: same host and port, any of http/https/ws/wss. The credentials pin the
 * hub's host (CLI-01), so every REST and relay call is checked against it with this.
 */
public fun sameHub(a: String, b: String): Boolean {
    val pa = parse(a) ?: return false
    val pb = parse(b) ?: return false
    return pa.host == pb.host && effectivePort(pa) == effectivePort(pb)
}
```

**`sameHub` callers (main code only, 4):**
- `EnterpriseDirectoryClient.kt:288`
- `HubRestExecutor.kt:50`
- `files/HubFileTransfers.kt:342`
- `files/HubFileTransfers.kt:358`

**`baseUrl` callers (main code only, 6):**
- `EnterpriseDirectoryClient.kt:294`
- `EnterpriseEnrollmentClient.kt:96`
- `EnterpriseEnrollmentClient.kt:113`
- `HubRestExecutor.kt:52`
- `HubSession.kt:427`
- `core/messaging/.../RealFlashChatRepository.kt:2602`

`HubRestExecutor` is the path through which both `RealHubAnnouncementsApi` (`:56`) and `RealHubFilesApi` (`:54`) make their calls.

| file:line | Side | What it builds or matches (quote) | Root-relative assumption? | M2 change needed |
|---|---|---|---|---|
| `core/enterprise/.../HubUrlPolicy.kt:23-59` | client core | `Parsed(scheme, host, port)`; `authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }` (path discarded) | yes (no `path` field) | Add `path` (after authority to `?`/`#`, no trailing `/`, trailing `/flash-relay` segment removed) per §6.2. |
| `core/enterprise/.../HubUrlPolicy.kt:88-96` | client core | `sameHub`: `pa.host == pb.host && effectivePort(pa) == effectivePort(pb)` | yes (two tenants on one master compare equal; security property) | Also require equal `path` (case-sensitive); §6.2 tests. |
| `core/enterprise/.../HubUrlPolicy.kt:74-86` | client core | `baseUrl`: `… .substringBefore("/flash-relay").removeSuffix("/")` | no (keeps path) but substring cut | Strip only a trailing `/flash-relay` segment; fix KDoc "without a path" (Findings A5, A6). |
| `core/enterprise/.../HubRestExecutor.kt:49-52` | client core | `if (pinned != null && !HubUrlPolicy.sameHub(hubUrl, pinned)) return Outcome.NotThisHub`; `val base = HubUrlPolicy.baseUrl(hubUrl)` | yes via `sameHub` | Path-aware `sameHub`; test: `/o/beta` with `acme` credentials refused before any network call (covers announcements + files APIs). |
| `core/enterprise/.../EnterpriseDirectoryClient.kt:287-294`, `:336`, `:360` | client core | `if (pinned != null && !HubUrlPolicy.sameHub(hubUrl, pinned))`; `val base = HubUrlPolicy.baseUrl(hubUrl)`; `httpClient.get("$base$path")`, `httpClient.post("$base$path")` | yes via `sameHub` | Path-aware `sameHub`; per-call-site refusal test. |
| `core/enterprise/.../files/HubFileTransfers.kt:342`, `:358` | client core | `DownloadState.matches`: `HubUrlPolicy.sameHub(hubUrl, request.hubUrl)`; upload resume: `!HubUrlPolicy.sameHub(stored.hubUrl, request.hubUrl)` → `NotThisHub` | yes via `sameHub` (a half-transfer to org A could resume against org B on the same master) | Path-aware `sameHub`; tests per site. |
| `core/enterprise/.../EnterpriseEnrollmentClient.kt:80,96,113` | client core | `HubUrlPolicy.check(invite.serverUrl, …)`; `httpClient.post("${HubUrlPolicy.baseUrl(invite.serverUrl)}${HubContract.PATH_ENROLL}")`; stores `hubUrl = HubUrlPolicy.baseUrl(invite.serverUrl)` | no (path kept and stored in credentials) | None beyond Finding A5; add a test that `server=https://m.example/o/acme` enrolls at `/o/acme/api/v1/enroll`. |
| `core/enterprise/.../HubSession.kt:179,275,345,387,406,426-427` | client core | `baseUrlFor(creds)` = `HubUrlPolicy.baseUrl(creds.hubUrl)`; then `"$base${HubContract.PATH_…}"` at `:194,221,296,362,389,412` | no | None. |
| `core/enterprise/.../HubSession.kt:157,167`; `core/messaging/.../hub/HubFacade.kt:305` | client core | `stale.hubUrl == creds.hubUrl`, `current.hubUrl == creds.hubUrl`, `current.hubUrl == expected.hubUrl` | no (full-string equality includes path) | None. |
| `core/enterprise/.../relay/KtorRelayTransport.kt:373-391` (`normalizeRelayUrl`), called at `:130` from `FlashRelayClient.kt:385` | client core | `https://` → `wss://`; `if (!urlWithoutQuery.endsWith(HubContract.PATH_RELAY)) "${urlWithoutQuery.removeSuffix("/")}${HubContract.PATH_RELAY}"` | no (appends to full URL incl. path) | None beyond slug reservation (Finding A5); §6.2 test `https://m.example/o/acme` → `wss://m.example/o/acme/flash-relay`. |
| `core/enterprise/.../HubStatus.kt:109` | client core | `hubHost = HubUrlPolicy.parse(it.hubUrl)?.let { p -> if (p.port != null) "${p.host}:${p.port}" else p.host }` | yes (drops path; every tenant shows the same "Hub address") | Include the path in `hubHost` (or add `hubPath`) for display; see `orgHost` row in `ui`. |
| `core/common/.../protocol/InviteAppLink.kt:17,43-49,94-98` | client core | `webLink = Regex("""https://([A-Za-z0-9.-]+(?::[0-9]{1,5})?)(/invite/(?:group\|enroll))#([A-Za-z0-9_-]+)""")`; `wrap(host, invite)` → `"https://$normalizedHost$path#$payload"`; `validHost` rejects `/` | yes, by design (wrapper at master root) | None to the object (§6.2); but callers must pass an authority, not `baseUrl` (Finding A3). |
| `core/hub-protocol/.../certs/EnrollmentInvite.kt:28-29,31-63` | client core | `buildLink`: `"flash://enroll?server=${encodePercent(serverUrl)}&token=…&root=…"`; `parseOrNull`: `InviteAppLink.unwrap(input) ?: input`, `serverUrl = normalizedServer.removeSuffix("/")` | no (server URL with path round-trips) | None; add the §6.2 parse test (`server=https%3A%2F%2Fm.example%2Fo%2Facme`). |
| `core/messaging/.../RealFlashChatRepository.kt:2592-2607` (`createHubGroupInvite`) | client core | `val origin = HubUrlPolicy.baseUrl(enrolled.hubUrl)`; `InviteAppLink.wrap(it.removePrefix("https://"), invite)` | yes (passes `host/o/slug` as a host; `wrap` returns null → bare `flash://g/2/…`) | Pass the authority only (`host[:port]`) to `wrap` (Finding A3). |
| `core/messaging/.../RealFlashChatRepository.kt:2610-2624`, `:1005-1018` | client core | `acceptHubGroupInvite`: `extractAuthorityHost(enrolled.hubUrl)` vs `normalizeDefaultHttpsPort(originHost)`; `extractAuthorityHost` = `afterScheme.substringBefore('/')…removeSuffix(":443")` | yes (host-only tenant check) | Decide how a group link names its tenant (Finding A4); at minimum fix the error text. |
| `core/common/src/androidMain/.../logging/RotatingFileLogSink.kt:243` | client core | redaction regex `https://[A-Za-z0-9.:-]+/invite/(group\|enroll)#…` | no (invites stay at root) | None. |

#### App (Android)

| file:line | Side | What it builds or matches (quote) | Root-relative assumption? | M2 change needed |
|---|---|---|---|---|
| `app/src/main/AndroidManifest.xml:152-159` | app | `<data android:scheme="https" /> <data android:host="${flashInviteHost}" /> <data android:path="/invite/group" />` (autoVerify) | yes, by design (master root) | None (§6.2); master build sets `flashInviteLinkHost`. |
| `app/src/main/AndroidManifest.xml:160-167` | app | `<data android:host="${flashHubInviteHost}" /> <data android:path="/invite/enroll" />` (autoVerify) | yes, by design | None; master build sets `flashHubInviteLinkHost` to the master host. |
| `app/src/main/AndroidManifest.xml:138-150` | app | `<data android:scheme="flash" android:host="g" />`, `<data android:scheme="flash" android:host="enroll" />` | no | None. |
| `app/build.gradle.kts:12-25,41-45` | app | `flashInviteLinkHost` / `flashHubInviteLinkHost` validated by `Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9]…)+")` ("without a scheme, port or path"); `manifestPlaceholders[...]`, `buildConfigField("String", "HUB_INVITE_LINK_HOST", …)` | yes, by design (host only) | None. |
| `app/src/main/java/com/transfer/flash/MainActivity.kt:652-667` | app | `parseWebInvite(uri)` → `parseWebInviteUri(uri?.toString(), BuildConfig.INVITE_LINK_HOST, BuildConfig.HUB_INVITE_LINK_HOST)`; `when (invite?.host) { "g" -> …; "enroll" -> … }` | no (server URL inside fragment) | None; §6.2 test for `https://m.example/invite/enroll#…` → `serverUrl = https://m.example/o/acme`. |
| `app/src/main/java/com/transfer/flash/MainActivity.kt:6066-6080` | app | `parseWebInviteUri`: `raw.contains("${links.GROUP_PATH}#")` / `"${links.ENROLL_PATH}#"` → `links.unwrap(raw, expectedHost)` | yes, by design | None. |
| `app/src/main/java/com/transfer/flash/MainActivity.kt:1439-1450` | app | `EnrollmentInvite.parseOrNull(link)` → `hub.enroll(invite)` | no | None. |
| `app/src/main/java/com/transfer/flash/MainActivity.kt:2845-2847` | app | `InviteAppLink.wrap(BuildConfig.INVITE_LINK_HOST, invite) ?: invite` (LAN group invite) | no (fixed configured host) | None. |
| `app/src/main/java/com/transfer/flash/MainActivity.kt:3604-3645` | app | `FlashHubHost(… onOpenLink = { url -> startActivity(Intent(ACTION_VIEW, Uri.parse(url))) })`, `orgHost = hubStatus?.hubHost` | yes (via `hubHost` host-only) | See `HubStatus.kt:109` and `FlashHubMath.linkNeedsConfirmation` rows. |

#### Desktop

| file:line | Side | What it builds or matches (quote) | Root-relative assumption? | M2 change needed |
|---|---|---|---|---|
| `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/SingleInstanceController.kt:113-150` | desktop | `normalizeInviteLink`: `flash://g/1/`, `flash://g/2/`, `flash://enroll?`; `https://` → `InviteAppLink.unwrapWithOrigin(httpsNormalized)`; group rebuilt as `"https://${unwrapped.originHost}${InviteAppLink.GROUP_PATH}#$fragment"` | no (server URL inside fragment; group wrapper at root) | None; §6.2 single-instance handoff test. |
| `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt:1755`, `:4863` | desktop | `EnrollmentInvite.parseOrNull(link)` | no | None. |
| `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt:3636-3637` | desktop | `InviteAppLink.wrap(System.getProperty("flash.inviteLinkHost").orEmpty(), invite) ?: invite` | no (configured host) | None. |
| `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt:5164-5165` | desktop | `InviteAppLink.isGroupInvite(invite) \|\| InviteAppLink.unwrap(invite)?.let(…)` | no | None. |
| `desktop/build.gradle.kts:226-228` | desktop | `-Dflash.inviteLinkHost=$groupInviteHost` from `flashInviteLinkHost` | yes, by design (host only) | None. |
| `desktop/src/jvmMain/kotlin/com/transfer/flash/desktop/DesktopShell.kt:1193-1243` | desktop | `orgHost = hubStatus?.hubHost` into `FlashHubHost` | yes (via `hubHost`) | Same as app row. |

#### UI (`ui/chat`)

| file:line | Side | What it builds or matches (quote) | Root-relative assumption? | M2 change needed |
|---|---|---|---|---|
| `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/chat/FlashGroupInviteJoinMath.kt:13,19-27` | ui | `INVITE_URI_REGEX = Regex("""(?:flash://g/[12]/\|https://[A-Za-z0-9.-]+(?::[0-9]{1,5})?/invite/group#)[A-Za-z0-9_-]+""")`; `InviteAppLink.hubGroupJoinToken(raw.trim())` | yes, by design (root) | None (§6.2). |
| `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashEnrollMath.kt:17` | ui | `parseInvite(raw) = EnrollmentInvite.parseOrNull(raw)` | no | None; §6.2 test via `FlashEnrollDialog`. |
| `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashEnrollDialog.kt:155` | ui | `"Hub Server: ${parsed.serverUrl}"` | no (display of full URL) | None. |
| `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashHubStatusMath.kt:190` | ui | `FlashHubDetailLine("Hub address", status.hubHost)` | yes (shows host only) | Show the path too once `hubHost` carries it. |
| `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/hub/FlashHubMath.kt:620-653` | ui | `linkHost(url)`; `linkNeedsConfirmation(url, orgHost)`: `return host != org` | yes (host-only; on a master, links to any other tenant on the same host open without the "leaving Flash" question) | Low risk; decide whether same-host-other-path links should confirm (would need path in `orgHost`). Unsure whether worth changing: it only skips a confirmation dialog. |
| `ui/chat/src/commonMain/kotlin/com/transfer/flash/ui/settings/FlashSettingsScreen.kt:586-597,1587` | ui | `hubUrl` / `model.enterpriseHubUrl` passed for display and search | no | None. |

---

### Row counts

| Side | Rows |
|---|---|
| Server Kotlin | 28 |
| Server web (enroll-ui / invite-ui) | 3 |
| admin-ui JS/HTML | 12 |
| Client core: `HubContract` constants | 33 |
| Client core: other sites | 16 |
| App | 9 |
| Desktop | 6 |
| UI | 6 |


---

## Part F — Table 5, package import graph

### Table 5 — Package import graph (input to M2b, §6b)

**How it was measured (rerun this):** `python -I docs/plans/master/server-import-graph.py` from the repository root. The same script is copied at the end of this section. For each `.kt` file under `server/src/main/kotlin/com/transfer/flash/server/`, it takes the package from the folder and collects:
- every `import com.transfer.flash.server.…`;
- every fully-qualified `com.transfer.flash.server.<pkg>.<Class>` in code. Comments and KDoc are stripped first, so a `[link]` in a comment is not an edge.

Same-package uses are not edges. A trailing `*` marks a class used fully qualified rather than imported.

| Package | Files | Lines | Uses from (package: classes; `*` = fully-qualified in code, not imported) |
|---|---|---|---|
| `(root)` | 5 | 1382 | `admin`: AdminApiDeps, AdminAuthService, AdminListenerPolicy, AdminWeb, AuditLogger, AuditSigner, StepUpAuth, adminApiRoutes(), adminConsoleRoutes(), approvalRoutes(), effectiveAllowPersonalHubLink()*, effectiveGroupE2eeMode()*, totpSecretContext(); `announcements`: AnnouncementStore, announcementRoutes(); `auth`: BearerPrincipalResolver, BearerTokenStore, ChallengeResponseAuth, ClientAddressResolver, DelegationLoad, DelegationManager, EnrollmentEvent, EnrollmentService, HubApiGate, HubKeyStore, HubRateLimits, KeyFileException, KeyFiles, RevocationService*, RevocationSigner, RootKeyFile, SecretBox, SecretBox*, SecureFiles, Spki, SqliteRevocationService, TrustedProxies, authRoutes(), generateEcKeyPair(), issue(), sha256FingerprintHex(), toBase64Spki(); `config`: ServerConfig, TlsMaterial, TlsSupport; `core`: FlashServerEngine; `directory`: DepartmentMember, GroupRosterSigner, HubGroupJoinLinks*, MemberRole, OrgMemberStatementSigner, OrganizationDirectory, PublishedSealingKey, SealingKeyLookup, directoryRoutes(); `files`: FileSettings, FileStore, fileRoutes(); `identity`: DeviceNameService, DeviceStatus, IdentityStore, deviceNameRoutes(), sealingKeyRoutes(); `mailbox`: DatabaseDeviceRegistry, MailboxLimits, MailboxQueue, mailboxPayloadContext(); `observability`: CachedMailboxStats*, DefaultManagementGuard*, RelayMetrics; `relay`: CallIceService, RelayConnectionPool, RelayFrameRouter, callConfigRoutes(); `storage`: ServerDatabase, immediate(), query(), queryOne(), scalarLong(), update() |
| `admin` | 14 | 5368 | `(root)`: ServerVersion*, cleanupDepartmentTransition()*; `announcements`: AnnouncementConflictException, AnnouncementForbiddenException, AnnouncementNotFoundException, AnnouncementPinLimitException, AnnouncementStore, AnnouncementStore*, AnnouncementText; `auth`: AuditSink, BearerTokenStore, ClientAddressResolver, DelegationLoad, DelegationManager, DelegationStatus, EnrollmentService, HubRateLimits, InviteScope, JvmEcdsaVerifier, RevocationService, SecretBox, SecureFiles, Spki, SqliteRevocationService, receiveBoundedText(), requirePrincipal(), respondError(), respondJson(), tooManyRequests(); `config`: ServerConfig, ServerConfig*; `core`: BaselineHeaders, canonicalPath(); `directory`: Department, DirectoryActor, DirectoryConflictException, DirectoryConflictException*, DirectoryNotFoundException*, GroupCharter, GroupVisibility, HubGroupJoinLinks*, JoinMode, JoinRequest, OrganizationDirectory; `files`: FileLimits*, FileSettings*, FileStore*; `identity`: BeginReplacementOutcome, DeviceNameService, DeviceRecord, DeviceReplacementRecord, DeviceStatus, IdentityStore, InviteRecord, InviteState, NameChangeOutcome, NameChangeSource; `observability`: MailboxStats, RelayMetrics; `relay`: HubPrincipalResolver, RelayFrameRouter*; `storage`: Migration, Migrator, ServerDatabase, immediate(), longOrNull(), query(), queryOne(), scalarLong(), update() |
| `announcements` | 3 | 1751 | `auth`: AuditSink, HubRateLimits, receiveBoundedText(), requirePrincipal(), respondError(), respondJson(); `directory`: OrganizationDirectory*; `relay`: HubPrincipalResolver, RelayFrameRouter; `storage`: Migration, Migrator, ServerDatabase, query() |
| `auth` | 17 | 3227 | `(root)`: ServerVersion*, cleanupDepartmentTransition()*; `admin`: EnrollLandingPage*, StaticAssets*; `core`: canonicalPath(); `directory`: OrganizationDirectory; `identity`: DeviceNameService, DeviceRecord, DeviceStatus, EnrollOutcome, EnrollRefusal, HubIdentifiers, IdentityStore, InviteRecord, InviteState, NameChangeSource, RenewOutcome, RenewRefusal; `relay`: HubPrincipalResolver, RelayFrameRouter; `storage`: ServerDatabase, immediate(), query(), queryOne(), update() |
| `config` | 2 | 511 | `auth`: SecureFiles, TrustedProxies |
| `core` | 2 | 682 | `admin`: AdminAuthService, AdminConsoleHeaders, AdminWeb, AuditLogger, adminConsoleRoutes(), effectiveGroupE2eeMode()*; `announcements`: AnnouncementStore, announcementRoutes(); `auth`: BearerPrincipalResolver, BearerTokenStore, ChallengeResponseAuth, ClientAddressResolver*, EnrollmentService, HubApiGate, RevocationService, authRoutes(), installHubApiGate(), respondError(); `config`: ServerConfig, TlsMaterial, TlsSupport; `directory`: OrganizationDirectory, directoryRoutes(); `invites`: inviteWebRoutes()*; `mailbox`: MailboxStore, TtlSweeper; `observability`: AlertSeverity, CachedMailboxStats*, DefaultManagementGuard, DiskUsage, LogSanitizer, MailboxStats, ManagementGuard, OperationalAlert, OperationalMonitor, OperationalThresholds, RelayMetrics; `relay`: CallIceService, CertChainRelayAuthenticator, DirectoryGroupMembership, GroupMembershipView, RelayAuthenticator, RelayConnectionPool, RelayFrameRouter, RelayPolicy, callConfigRoutes(); `storage`: ServerDatabase |
| `directory` | 5 | 3528 | `auth`: AuditSink, HubRateLimits, SecretBox, receiveBoundedText(), requirePrincipal(), respondError(), respondJson(); `identity`: HubIdentifiers; `observability`: PresenceView; `relay`: HubPrincipalResolver; `storage`: Migration, Migrator, ServerDatabase, decodeList(), encodeList(), immediate(), longOrNull(), query(), update() |
| `files` | 4 | 1267 | `auth`: AuditSink, HubRateLimits, MESSAGE_RATE_LIMITED, TokenBucketLimiter, receiveBoundedBinary(), receiveBoundedText(), requirePrincipal(), respondError(), respondJson(), statusFor(); `relay`: HubPrincipalResolver; `storage`: Migration, Migrator, ServerDatabase |
| `identity` | 5 | 1201 | `auth`: AuditSink, HubRateLimits, JvmEcdsaVerifier, Spki, receiveBoundedText(), requirePrincipal(), respondError(), respondJson(), tooManyRequests(); `directory`: OrganizationDirectory; `relay`: HubPrincipalResolver; `storage`: Migration, Migrator, ServerDatabase, decodeSet(), encodeSet(), immediate(), longOrNull(), query(), queryOne(), scalarLong(), update() |
| `invites` | 1 | 31 | `admin`: StaticAssets |
| `mailbox` | 6 | 1299 | `auth`: SecretBox; `observability`: MailboxStats, RelayMetrics; `storage`: Migration, Migrator, ServerDatabase, scalarLong() |
| `observability` | 7 | 546 | — |
| `relay` | 7 | 1996 | `auth`: AuditSink*, AuthRejected, ChallengeResponseAuth, HubRateLimits, RateKeys*, RevocationService, requirePrincipal(), respondError(), respondJson(); `directory`: ContactPolicy, OrganizationDirectory; `mailbox`: EnqueueResult, ExpiredRow, MailboxMessage, MailboxStore, QuarantinedRow*; `observability`: LogSanitizer, PresenceView, RelayMetrics |
| `storage` | 4 | 699 | `auth`: SecureFiles |

Total: 82 files, 23488 lines. 54 fully-qualified references in code are counted as edges; 8 in comments/KDoc are not.

#### Cycles

All 13 packages except `observability` form **one** strongly connected group. Once comments are ignored, `observability` imports nothing from the server. So the cycle is not limited to `auth`/`directory`/`relay`, as §6b guessed. It runs through `config` and `storage` too, via `auth.SecureFiles` and `auth.TrustedProxies`.

#### Check against §6b.2, after the M2b-0 moves the plan already names

The script maps each package to its target module and checks every edge against the "May depend on" column. Before checking, it moves these classes to `foundation`: `HubPrincipalResolver`, `RevocationService`, `HubRateLimits`, `respondError`, `respondJson`, `SecretBox`, `StaticAssets`, `MailboxSchema` (through the component registry), `Migration`, `Migrator` and `ServerDatabase`. `CallIceService` and `callConfigRoutes` are counted in `calls`. Utilities that stay in `auth` (identity module) are allowed for every feature module, because they all may depend on `identity`: `requirePrincipal`, `receiveBoundedText`, `AuditSink` and `JvmEcdsaVerifier`.

These **11 edges** remain. Each one needs a written fix before code moves (§6b.2 "stop" rule):

| From package (module) | To package (module) | What is used (file:line) | Proposed fix for M2b-0 |
|---|---|---|---|
| `config` (foundation) | `auth` (identity) | `SecureFiles.writeOwnerOnly` (`config/ServerConfig.kt:326`, `config/TlsSupport.kt:96-97`), `TrustedProxies` (`config/ServerConfig.kt:132`) | Move `SecureFiles` and `TrustedProxies` to `foundation` (pure file-permission and CIDR helpers). |
| `storage` (foundation) | `auth` (identity) | `SecureFiles.restrictDirectory/restrictDataFile` (`storage/ServerDatabase.kt:169,175`) | Same move. |
| `auth` (identity) | `(root)` (runtime) | `ServerVersion.value` (`auth/AuthRoutes.kt:111`), `cleanupDepartmentTransition(…)` (`auth/AuthRoutes.kt:208`) | Move `ServerVersion` to `foundation`. Turn `cleanupDepartmentTransition` (`HubServices.kt:685`; it calls `directory.removeFromDepartmentScope`, `bearerTokens.revokeDevice`, `router.kick`) into an interface `DepartmentTransition` in `identity`, implemented in `runtime` and passed into `authRoutes`/`adminApiRoutes`. |
| `admin` (admin) | `(root)` (runtime) | `ServerVersion.value` (`admin/AdminApi.kt:405`), `cleanupDepartmentTransition(…)` (`admin/AdminApi.kt:493`) | Same two fixes. |
| `auth` (identity) | `core` (runtime) | `call.canonicalPath()` (`auth/ApiGate.kt:50`) | Move `canonicalPath` (and `BaselineHeaders`) from `core/RequestPathGuard.kt` to `foundation`. `RequestPathGuard` itself stays in `runtime`. |
| `admin` (admin) | `core` (runtime) | `canonicalPath()` (`admin/AdminConsoleWeb.kt:74`), `BaselineHeaders.apply` (`admin/AdminConsoleWeb.kt:77`) | Same move. |
| `auth` (identity) | `admin` (admin) | `EnrollLandingPage.render` (`auth/AuthRoutes.kt:89`) | Move `EnrollLandingPage` from `admin` to the `invites` package (identity module). It is the enrolment landing page, not console code. |
| `auth` (identity) | `directory` (directory) | `directory?.getDepartmentMember`, `directory?.removeDevice` (`auth/AuthRoutes.kt:53,196,330`) | Add an interface `DeviceDirectory { getDepartmentMember; removeDevice; registerMember }` in `identity`. `OrganizationDirectory` implements it, and `runtime` passes it in. |
| `identity` (identity) | `directory` (directory) | `DeviceNameService(directory)`: `getDepartmentMember`, `registerMember` (`identity/DeviceNameService.kt:55,89,91`) | Same `DeviceDirectory` interface. |
| `auth` (identity) | `relay` (messaging) | `router.kick` on re-enrolment (`auth/AuthRoutes.kt:69,214`) | Add an interface `SessionKicker { kick(deviceId, reason) }` in `identity`, implemented by `RelayFrameRouter`. |
| `announcements` (announcements) | `relay` (messaging) | `router?.broadcastAnnouncement` (`announcements/AnnouncementRoutes.kt:47,226,342,401,466,523`) | Add an interface `AnnouncementBroadcaster` in `announcements`. `runtime` adapts it to `RelayFrameRouter`, because `messaging` may not depend on `announcements`. |

**Visibility:** `ServerVersion` (`ServerVersion.kt:3`) and `cleanupDepartmentTransition` (`HubServices.kt:685`) are `internal`. After the split they cross a module boundary, which is one more reason to use the interfaces above instead of making them `public` (§6b.2 rule 4).

**Classes to add to the `foundation` row of §6b.2:** `SecureFiles`, `TrustedProxies`, `ServerVersion`, `canonicalPath`, `BaselineHeaders`. **Interfaces to add:** `DepartmentTransition`, `DeviceDirectory`, `SessionKicker` (identity) and `AnnouncementBroadcaster` (announcements). `EnrollLandingPage` moves to `invites`.

<details><summary>graph.py (the exact script)</summary>

```python
import pathlib, re, collections, sys
sys.stdout.reconfigure(encoding="utf-8")
root = pathlib.Path("server/src/main/kotlin/com/transfer/flash/server")
P = "com.transfer.flash.server"
def pkg_of(f):
    rel = f.parent.relative_to(root).as_posix()
    return "(root)" if rel == "." else rel.replace("/", ".")
def split(path):
    parts = path.split("."); pk=[]; cls=None
    for p in parts:
        if cls is None and p[:1].islower(): pk.append(p)
        else: cls = cls or p
    if cls is None: return (".".join(pk[:-1]) or "(root)"), pk[-1] + "()"
    return (".".join(pk) or "(root)"), cls
def strip_comments(s):
    s = re.sub(r"/\*.*?\*/", lambda m: "\n"*m.group(0).count("\n"), s, flags=re.S)
    return re.sub(r"//[^\n]*", "", s)
edges = collections.defaultdict(lambda: collections.defaultdict(set))
lines = collections.Counter(); files = collections.Counter(); ninline = 0; kdoc_only = 0
for f in sorted(root.rglob("*.kt")):
    raw = f.read_text(encoding="utf-8"); src = strip_comments(raw)
    me = pkg_of(f); lines[me] += raw.count("\n"); files[me] += 1
    for m in re.finditer(r"^import\s+" + re.escape(P) + r"\.([\w.]+)", src, re.M):
        t, c = split(m.group(1))
        if t != me: edges[me][t].add(c)
    for line in src.splitlines():
        if line.lstrip().startswith(("import ", "package ")): continue
        for m in re.finditer(re.escape(P) + r"\.((?:[a-z]\w*\.)*[A-Za-z]\w*)", line):
            t, c = split(m.group(1)); ninline += 1
            if t != me: edges[me][t].add(c + "*")
    kdoc_only += len(re.findall(re.escape(P) + r"\.", raw)) - len(re.findall(re.escape(P) + r"\.", src))
print("| Package | Files | Lines | Uses from (package: classes; `*` = fully-qualified in code, not imported) |"); print("|---|---|---|---|")
for me in sorted(lines):
    deps = "; ".join(f"`{t}`: {', '.join(sorted(c))}" for t, c in sorted(edges[me].items())) or "—"
    print(f"| `{me}` | {files[me]} | {lines[me]} | {deps} |")
print(f"\nTotal: {sum(files.values())} files, {sum(lines.values())} lines. {ninline} fully-qualified references in code are counted as edges; {kdoc_only} in comments/KDoc are not.")
g = {a: set(b) for a, b in edges.items()}
idx={}; low={}; st=[]; on=set(); sccs=[]; c=[0]
def sc(v):
    idx[v]=low[v]=c[0]; c[0]+=1; st.append(v); on.add(v)
    for w in sorted(g.get(v,())):
        if w not in idx: sc(w); low[v]=min(low[v],low[w])
        elif w in on: low[v]=min(low[v],idx[w])
    if low[v]==idx[v]:
        comp=[]
        while True:
            w=st.pop(); on.discard(w); comp.append(w)
            if w==v: break
        if len(comp)>1: sccs.append(sorted(comp))
for v in sorted(lines):
    if v not in idx: sc(v)
print("\nCycle groups (strongly connected packages):")
for s in sccs: print("- " + ", ".join(f"`{x}`" for x in s))
print("\nEdges that point 'down' to the HTTP/wiring layer from a store/domain package (candidates to cut in M2b):")
upper = {"(root)", "core", "admin"}
for a in sorted(g):
    for b in sorted(g[a]):
        if b in upper and a not in upper:
            print(f"- `{a}` → `{b}`: {', '.join(sorted(edges[a][b]))}")

# ---- check against the §6b.2 target table, after the M2b-0 moves named in the plan ----
module_of_pkg = {"config":"foundation","observability":"foundation","storage":"foundation",
  "identity":"identity","auth":"identity","invites":"identity","directory":"directory",
  "relay":"messaging","mailbox":"messaging","announcements":"announcements","files":"files",
  "admin":"admin","(root)":"runtime","core":"runtime"}
m2b0 = {"HubPrincipalResolver","RevocationService","HubRateLimits","respondError()","respondJson()","SecretBox",
        "StaticAssets","MailboxSchema","Migration","Migrator","ServerDatabase"}
calls_classes = {"CallIceService","callConfigRoutes()"}
allowed = {"foundation":set(),"identity":{"foundation"},"directory":{"foundation","identity"},
  "calls":{"foundation","identity"},"messaging":{"foundation","identity","directory","calls"},
  "announcements":{"foundation","identity","directory"},"files":{"foundation","identity","directory"},
  "admin":{"foundation","identity","directory","calls","messaging","announcements","files"},
  "runtime":{"foundation","identity","directory","calls","messaging","announcements","files","admin"}}
viol = collections.defaultdict(set)
for a, tg in edges.items():
    ma = module_of_pkg[a]
    for b, cs in tg.items():
        for c in cs:
            cn = c.rstrip("*")
            mb = "foundation" if cn in m2b0 else ("calls" if cn in calls_classes else module_of_pkg[b])
            if mb != ma and mb not in allowed[ma]:
                viol[(a, ma, b, mb)].add(c)
print("\nEdges NOT allowed by §6b.2 even after the M2b-0 moves the plan names:")
print("| From package (module) | To package (module) | Classes |"); print("|---|---|---|")
for (a, ma, b, mb), cs in sorted(viol.items()):
    print(f"| `{a}` ({ma}) | `{b}` ({mb}) | {', '.join(sorted(cs))} |")
```
</details>
