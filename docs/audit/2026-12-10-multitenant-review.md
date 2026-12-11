# Multi-tenant master server review — 2026-12-10

- **Scope:** branch `feature/master-server`, tip `03a406fe`.
- **Method:** read-only. No build, no tests run, no product code changed.
- **Reviewed:**
  - `server/master/`, including the master UI;
  - the tenancy parts of `server/` (`HubTenantRuntimeFactory`, `MasterCli`, `HubServices` stats and housekeeping);
  - `server/identity/.../orgjoin/`, plus `ApiGate`, `IdentityStore.enroll` and `ClientAddress`;
  - `server/admin/`: the join, listing, logo and SIMPLE console routes, `AdminTenantPort` and `ConsoleAccounts`;
  - `server/mail/`;
  - `core/enterprise/.../orgs/`;
  - the console JS and `tools/master-test-server/` (see §4).
- **Not re-reported:** ERROR-1139..1143 (all resolved).

Each finding gives the place, a concrete scenario, the priority (P0 = security or data loss, P1 = wrong state or wrong
message, P2 = minor), the confidence, the smallest fix, and the test that would catch it. "Covered" says whether an existing test
already exercises the case.

## Summary

| # | P | Finding | Where |
|---|---|---|---|
| 1 | P1 | Join-request poll and cancel have no per-address limit, and every call takes the tenant's global write lock | `OrgJoinRoutes.kt:122-127`, `OrgJoinRequests.kt:160,172`, `ApiGate.kt:51` |
| 2 | P1 | A malicious organisation admin can make the master run out of memory with two logo uploads, which stops every organisation | `LogoImage.kt:24-27,64-76`, `docker-compose.yml:24-25` |
| 3 | P1 | Restoring an older `flash_master` (or re-initialising it on a kept cluster) gives the next new organisation an old organisation's database and data directory | `TenantDatabases.kt:53-61`, `OrgProvisioner.kt:186-201,161`, `MasterStore.kt:217` |
| 4 | P1 | The operator's "Change email" deletes another admin's console-email reservation in the same organisation | `OrgAdmins.kt:78-87` |
| 5 | P1 | The daily renewal can re-issue a delegation with the old device limit after an operator changed it | `DelegationRenewer.kt:25,49`, `OrgDelegations.kt:107-110` |
| 6 | P1 | The Monitoring page's 3 s per-organisation time limit does not work: one stuck hub holds up the whole page | `MasterMonitor.kt:191-193`, `AdminTenantPort.kt:28`, `HubTenantRuntimeFactory.kt:82` |
| 7 | P1 | One malformed address stops the whole mail outbox (latent while mail is off) | `MailTransport.kt:71-83`, `MailWorker.kt:32-41` |
| 8 | P1 | An enrolment the hub completed, but whose answer the app lost, is shown as "expired" and cannot be retried | `OrgJoinFlow.kt:319-323` |
| 9 | P2 | Join create tells anyone whether a known device id is a member, and lets them hold that device id's slot | `OrgJoinRequests.kt:117-132` |
| 10 | P2 | A revoked device can ask to join, and an accepted invite can enrol its key under a new device id | `OrgJoinRequests.kt:117`, `IdentityStore.kt:295-310` |
| 11 | P2 | The 500-request cap can be filled from 100 IPv4 addresses in an hour, and the console has no bulk reject | `OrgJoinRequests.kt:141-144`, `RateLimiter.kt:138` |
| 12 | P2 | Suspend, resume and restart can race and leave the hub in the wrong runtime state | `OrgOperations.kt:216-244` |
| 13 | P2 | A master login answer shows whether a username exists | `MasterAuth.kt:221-226` |
| 14 | P2 | The department check on accept is outside the transaction | `OrgJoinAdminRoutes.kt:81` |
| 15 | P2 | The audit chain is re-hashed in full on every audit page view | `MasterConsoleWeb.kt:302` |
| 16 | P2 | The M8 record says a deleted organisation's slug is free again; the code keeps it reserved | `MasterStore.kt:223`, `MasterSchema.kt:271`, plan line 2862 |
| 17–22 | P2 | Client and mail details: stale pending record, enrol retry loop, poll cadence above the server budget, unbound `to_address`, addresses in `last_error`, double send | §3 |
| J1 | **P0** | Backups hold the listing private key, every hub's delegate key and `data.key` in plaintext; the guide calls them inert without `master.kek` | `backup.sh:16-18,43`, deploy guide :154-156 |
| J2 | P1 | "Restoring for real", step 1, fails on a new server (no secrets, `-C` collides with the init script) | deploy guide :205-213 |
| J3 | P1 | The phone bottom bar shows Requests to SIMPLE department heads | `admin-ui/js/ui/shell.js:151` |
| J4 | P1 | Department panel "Remove" sends a redundant PUT built from an old list (lost update or false error) | `views/organization.js:289-314` |
| J5–J12 | P2 | Console and script details | §4 |

**Totals: P0 1, P1 11, P2 22.**

---

## 1. P1 findings

### 1. Join-request poll and cancel: no per-address limit, global write lock per call (P1, high confidence)

- **Where:**
  - `OrgJoinRoutes.kt:122-127`: `requestIdWithinPollLimit` limits by the **request id from the path** only.
  - `ApiGate.kt:51`: public paths return before the `unauthenticated` per-address limiter, and `HubServices.kt:477-480` adds
    `PATH_ORG_JOIN_REQUESTS/{id}` to the public paths.
  - `OrgJoinRequests.poll` (line 160) and `cancel` (line 172) run in `db.immediate`. That takes `pg_advisory_xact_lock(WRITE_LOCK_KEY)`,
    the one lock that serialises every write of the organisation's hub (`Tx.kt:14-31`). `poll` only reads.
- **Scenario:**
  1. Without signing in, an attacker sends `GET /o/<slug>/api/v1/org-join-requests/<random>` in a loop, with a new random id each
     time.
  2. Each id is a fresh 120-token bucket (`RateLimiter.kt:142`). Up to 10,000 keys exist before the map overflows, which allows
     about 1.2 M requests an hour, and each one takes the tenant's write lock.
  3. The hub's real writes (mailbox delivery, enrolment, presence) queue behind the lock. Under load they reach `lock_timeout = 5s`
     (`ServerDatabase.kt:86`) and fail.
  4. Once the map is full, new ids share the `overflow` bucket (`RateLimiter.kt:64-66`), which the attacker keeps empty. A real
     applicant whose request is new to the map then gets 429 on every poll and on Cancel.
  5. The front door adds no limit on `/o/<slug>/...`.
- **Fix:**
  - Add a per-address bucket to GET and DELETE (`call.withinLimit(limits.orgJoinPollIp, addresses)`, for example 600 an hour)
    before the per-id bucket.
  - Run `poll` with `db.withConnection` instead of `immediate`. It writes nothing.
- **Test:** an e2e test that sends more than N polls with distinct random ids from one address expects 429 after N. A unit
  test should check that `poll` does not take the advisory lock (hold the lock on another connection; `poll` must still answer).
- **Covered:** no. `pollingIsLimitedTo120PerRequestPerHour` reuses one id.

### 2. Logo upload can make the shared master JVM run out of memory (P1, medium confidence: measure it)

- **Where:**
  - `LogoImage.kt:24-27,64-76` refuses only above 4096 × 4096 px, then `reader.read(0)` decodes at full size. Two decodes may run at
    once in the whole process (`MAX_CONCURRENT_DECODES = 2`).
  - The test master runs every tenant in one JVM with `-Xmx768m -XX:+ExitOnOutOfMemoryError` (`docker-compose.yml:24-25`).
- **Scenario:**
  1. An organisation admin of any tenant uploads a 4096 × 4096 16-bit RGBA PNG of one colour. It compresses well below the 1 MiB
     limit.
  2. The PNG reader allocates a 16-bit raster of 4096 × 4096 × 4 channels × 2 bytes = 128 MiB. `drawImage` with bicubic scaling
     from a custom raster may also allocate a converted copy.
  3. Two uploads at once (two browser tabs) need about 256–400 MiB on a 768 MiB heap that already holds every tenant's hub.
  4. The JVM runs out of memory, and `ExitOnOutOfMemoryError` stops the master, so **every** organisation goes down. The upload can be
     repeated after each restart.
- **Fix:**
  - Cap total pixels as well as sides, for example `width × height ≤ 4,194,304`.
  - Decode with `ImageReadParam.setSourceSubsampling` so the decoded image is at most about 1024 px on its longest side. Only
    256 px is kept anyway.
  - Optionally allow one decode at a time.
- **Test:** a `LogoImageTest` case that builds a 4096² 16-bit RGBA PNG and normalises it twice in parallel in a forked JVM with
  `-Xmx256m`. Also assert the subsampled decode size.
- **Covered:** no. The existing tests check the header refusal at more than 4096 px, not memory below it.

### 3. Restoring an older `flash_master` gives a new organisation an old organisation's database (P1, medium confidence)

- **Where:**
  - `TenantDatabases.ensure` (`TenantDatabases.kt:53-61`): when role `flash_org_N` exists it runs `ALTER ROLE ... PASSWORD`, and when
    database `flash_org_N` exists it skips `CREATE DATABASE`. Both are kept for crash-retry.
  - Step `DIR` (`OrgProvisioner.kt:186-190`) accepts an existing directory.
  - Step `HUB_KEY` (`OrgProvisioner.kt:161`) runs `loadOrCreateDelegateKey`, which reuses the hub key it finds there.
  - Ids come from the identity sequence (`MasterStore.kt:217`), and the sequence is restored with the dump.
- **Scenario:**
  1. Organisation 7 ("acme") is created at 10:00.
  2. The master database is restored from last night's dump. This can happen with a `restore-drill.sh` habit carried into
     production, or with a re-run of `master-init` plus a new `flash_master` on the same PostgreSQL cluster and data directory.
  3. `flash_org_7` and `<orgs>/7` still exist, but the sequence is back at 6.
  4. The operator creates "globex". It gets id 7. `ensure` takes over `flash_org_7` with all of acme's devices, admins, mailbox and
     files, and the hub keeps acme's hub key.
  5. Globex's first admin then sees acme's organisation data: cross-tenant exposure.
- **Fix:** in `roleAndDatabase`, a run that had to **create** the secrets row now (`store.secrets(orgId) == null` on entry) must
  refuse when the role or the database already exists: "flash_org_7 already exists; it belongs to an organisation this master
  does not know". Step `DIR` must refuse a non-empty directory under the same condition. The crash-retry case is unchanged,
  because the secrets row is written before `CREATE ROLE`.
- **Test:** an `OrgProvisionerTest` case that pre-creates database `flash_org_<next id>` (or a non-empty `<orgs>/<id>`) and checks
  that `create` stops at `ROLE_DB` (or `DIR`) with that message and touches nothing.
- **Covered:** no. The crash-at-every-step tests only crash this master's own runs.

### 4. The operator's "Change email" deletes another admin's reservation in the same organisation (P1, high confidence)

- **Where:** `OrgAdmins.changeEmail`, `OrgAdmins.kt:78-87`:

```kotlin
if (!hooks.reserveConsoleEmail(address)) return AdminAction.Refused(MasterStrings.EMAIL_TAKEN)
...
} finally {
    if (result !is AdminEmailChange.Changed) hooks.releaseConsoleEmail(address)
}
```

  `reserveConsoleLogin` answers true when the address is **already this organisation's** (`MasterStore.kt:283-293`).
  `AdminEmailChange.Taken` means "another administrator of this organisation has the address"
  (`TenantAdminPort.kt`).
- **Scenario:**
  1. Organisation 3 has admins A (`a@x.com`) and B (`b@x.com`).
  2. The operator changes A's email to `b@x.com`. Reserve answers true (the address is already org 3's), and the hub answers `Taken`.
  3. The `finally` deletes the index row `b@x.com → 3`.
  4. Until the hourly reconcile, `/console` answers `console_email_unknown` for B.
  5. If another organisation's console reserves `b@x.com` in that window (an add-admin with that address), the reconcile leaves it
     with the other organisation for good ("left with the one that holds it", `ConsoleLoginReconciler.kt:172-173`). From then on
     `/console` sends B to the wrong organisation's sign-in page.
- **Fix:** before reserving, refuse when `port.listAdmins()` already has an admin with `address`. The tenant side already does this
  with `loadAdminByEmail` at `SimpleConsoleLinks.kt:216,274`. Alternatively, release only an address that this call newly
  reserved, by making `reserveConsoleEmail` report "new" or "already mine".
- **Same window on the tenant side, P2:** two concurrent `simpleAddAdmin` calls with the same address both pass
  `loadAdminByEmail` and both reserve. The one that loses `createAdmin` releases the winner's row (`SimpleConsoleLinks.kt:274-282`).
- **Test:** in `MasterConsoleWebTest`, add a second admin `b@...` to org 1, then POST `/admins/<a>/email` `{"email":"b@..."}`. Expect
  409 and `store.consoleLoginOrg("b@...") == orgId`.
- **Covered:** no. The existing "taken" case uses another organisation's address (`MasterConsoleWebTest.kt:448-450`).

### 5. The daily renewal can re-issue a delegation with the old device limit (P1, low likelihood, high confidence in the path)

- **Where:**
  - `DelegationRenewer.renewDue` takes `store.orgs()` once (line 25) and renews each organisation with **that snapshot's**
    `org.maxDevices` (line 49).
  - `OrgDelegations.issue` reads the serial *outside* the write lock (lines 107-110). The guard in `setDelegation` (`serial >
    stored`) only stops equal serials. It does not stop a newer serial that carries an old limit.
- **Scenario:**
  1. The renewer reads org 4 with `max_devices = 50`.
  2. The operator changes the limit to 100. `changeMaxDevices` commits serial S+1 (100) and the file.
  3. The renewer reaches org 4, reads serial S+1 and issues S+2 with 50.
  4. The hub accepts S+2 because it is strictly higher. It now enforces 50, while `master_orgs.max_devices` and the console show
     100.
  5. Enrolment refuses at 50 with `QUOTA` until the next change. `master-debug-renew` running in another process can hit the same
     path.
- **Fix:** issue a renewal from the row as it is inside the lock. Pass a lambda, or re-read `max_devices` and the serial with
  `secrets(conn, …)` / `org(conn, …)` inside `store.db.immediate` in `issue`, and sign there. Signing is fast.
- **Test:** a `DelegationRenewerTest` case with a store wrapper that commits a `changeMaxDevices` between `orgs()` and `issue`. The
  installed cert's `maxDevices` must be the new value.
- **Covered:** no.

### 6. The Monitoring page's per-organisation time limit does not work for a hub that hangs (P1, medium-high confidence)

- **Where:**
  - `MasterMonitor.kt:191,193` wraps `r.probe()` and `r.admins.stats()` in `withTimeoutOrNull(3 s)`.
  - Both are blocking JDBC inside `withContext(Dispatchers.IO)` (`HubTenantRuntimeFactory.kt:82`, `AdminTenantPort.kt:28`).
  - Cancellation cannot interrupt a blocking JDBC call, and `withContext` does not return before its block does, so the timeout
    fires only when the call ends.
  - Hikari's `connectionTimeout` is left at the 30 s default (`ServerDatabase.kt:134-146`), the tenant pool has 3 connections, and
    there is no `statement_timeout`.
  - `tenantStats()` (`HubServices.kt:153-168`) runs about 9 queries in a row.
  - `snapshot()` waits for every row with `awaitAll` (line 171).
- **Scenario:** one organisation's pool is exhausted, for example by finding 1, a slow mailbox or a stuck lock. `probe` waits 30 s,
  and each stats query waits up to 30 s more. The Monitoring request then takes minutes, and the page shows nothing for any
  organisation exactly when the operator needs it. The KDoc promises the opposite ("one hub that hangs shows as not answering
  instead of holding up the page").
- **Fix:**
  - Run each blocking call as `async(Dispatchers.IO)` in a scope that is not awaited after the timeout:
    `withTimeoutOrNull(3_000) { deferred.await() }`.
  - Or use `runInterruptible(Dispatchers.IO)`, which interrupts the thread.
  - Also set a short `statement_timeout`, or a connection timeout below 3 s, on the connection the probe uses.
- **Test:** a `MasterConsoleWebTest` monitor case with a `FakeRuntimes` whose `stats()` does `withContext(IO) { Thread.sleep(10_000) }`.
  `GET /monitor` must answer in under about 4 s with that organisation `answers=false`.
- **Covered:** no. The fake runtimes answer at once.

### 7. One malformed address stops the whole mail outbox (P1 when mail is turned on; latent now, OD-6) (from the client/mail sub-review, verified)

- **Where:**
  - `MailTransport.kt:74` runs `InternetAddress(mail.to, true)`, and the rest of the `MimeMessage` is built **before** the `try`
    (lines 71-83).
  - `MailWorker.send` and `sendDue` (`MailWorker.kt:32-41`) catch nothing.
  - `ConsoleEmail.normalize` accepts `a,b@x.com`, `a(b)@x.com` and `"a"@x.com`, which strict `InternetAddress` refuses.
- **Scenario:**
  1. The operator types `a,b@example.com` as an admin email, and the row is queued.
  2. Each worker pass throws on that row before it reaches `markFailed` or `markRetry`. `attempts` never increases.
  3. The row stays first in `ORDER BY next_attempt_at_ms`, so no later mail is ever sent until the 30-day purge. That includes
     password resets.
- **Same failure, other cause:** `MailOutbox.due()` calls `error("unknown mail template")` (around line 94).
- **Fix:**
  - Check with `InternetAddress(address, true)` in `MailOutbox.queue`, and make `ConsoleEmail` refuse `,;()"<>[]\`.
  - Wrap each send in `try/catch (Exception) → markFailed`.
  - Turn an unknown template into a failed row.
- **Test:** queue `a;b@example.com` and then a valid address, and run `sendDue` with the real `AngusMailTransport` against
  `TestSmtpServer`. The valid mail must arrive and the bad row must be `failed`.
- **Covered:** no. `MailOutboxTest` uses a scripted transport.

### 8. An enrolment the hub completed but whose answer the app lost is shown as "expired" (P1) (from the client sub-review, verified)

- **Where:** `OrgJoinFlow.kt:319-323`. The poll answers `ENROLLED`, there are no credentials here, and the flow finishes as
  `Expired` with an Expired notification.
- **Scenario:**
  1. The poll answers `accepted`, and `enroll()` POSTs. The hub commits, which marks the request `enrolled`
     (`IdentityStore.kt:344`).
  2. The answer is lost (a network drop), or `saveCredentials` throws.
  3. The next poll gets `enrolled`, and the person is told the request "expired".
  4. The device is ACTIVE on the hub, so a new request answers 409 `AlreadyMember`. The one-use invite is spent, so the device
     cannot enrol again without an admin, and nothing tells the person that.
- **Fix:** map `ENROLLED` without credentials to a separate failure ("You were let in, but this device did not finish joining. Ask
  your admin to remove this device and accept you again"), with no Expired event.
- **Test:** `OrgJoinFlowTest.kt:217` currently asserts the wrong outcome. Add a case where enrolment fails with `UNREACHABLE` and
  the next poll answers `enrolled`.

---

## 2. P2 findings (server)

### 9. Join create shows whether a device id is a member, and lets anyone hold that device id's slot (P2, high confidence)

- **Where:** `OrgJoinRequests.create`, lines 104-132. `deviceId` is free-form (`HubIdentifiers.kt:8`) and is not bound to the key.
  The proof only shows that the sender holds *some* key. The member check (line 117) runs before anything ties the id to an
  existing key.
- **Scenario:**
  - **Membership disclosure:** an attacker who learned a colleague's device id (for example from the LAN) signs a request with
    their own key for each listed organisation. A 409 `already_member` shows which organisations that device belongs to. The limit
    is 3 creates per device id per day per organisation and 5 per address per hour.
  - **Holding the slot:** the attacker's pending request for the victim's id makes the victim's own request answer
    `AlreadyWaiting` (line 132) for 14 days, renewable. An admin can reject it, but the console does not show that two keys
    competed for the id.
- **Fix:** answer a member exactly like a fresh create (201 with a request that will only ever expire), or require the proof key
  to equal the member's stored key before saying "already member". For the second scenario, show a request whose device id is
  already used by another pending key, or whose key differs from the member's.
- **Test:** sign with key K2 for the device id of an active member enrolled with K1, and expect no 409 `already_member`.
- **Covered:** no. `anActiveMemberCannotAsk` asserts the disclosure.

### 10. A revoked device can ask to join, and the accepted invite enrols its key under a new device id (P2, medium confidence)

- **Where:**
  - `create` checks `status = 'ACTIVE'` only (line 117), so a REVOKED device id may ask.
  - The console row has no flag that shows the id was revoked (`OrgJoinAdminRoutes.kt:127-129`).
  - If accepted, `IdentityStore.enroll` refuses that device id (`DEVICE_REVOKED`, line 304). The invite is bound only to the SPKI
    (line 295), so the same key can enrol under **any other** device id.
- **Scenario:** a device revoked for cause asks again with a friendly name. The admin accepts without noticing, and the revoked
  key is back under a fresh id.
- **Fix:** in `create`, refuse with a clear sentence a device id or SPKI that is REVOKED, or at least add `previouslyRevoked: true`
  to the console row. Check the plan's §9 intent first.
- **Test:** revoke a device, create a request with its id and key, and assert the refusal or the flag.
- **Covered:** no.

### 11. The 500-request cap can be filled quickly, and the console has no bulk reject (P2, high confidence)

- **Where:** the 500 cap (`OrgJoinRequests.kt:141-144`). Create is limited to 5 per address per hour (`RateLimiter.kt:138`) and
  3 per device id per day, and device ids are free (finding 9). IPv6 is grouped by /64.
- **Scenario:** 100 IPv4 addresses, or about 100 /64s from one cloud /48, fill 500 pending slots in an hour. Every real applicant
  then gets 429 "too many waiting requests" for 14 days, unless an admin rejects 500 rows one at a time.
- **Fix:** add "reject all waiting" (or a multi-select reject) to the console, and an operator-visible counter. Consider a lower
  per-organisation cap per /24 or /48.
- **Test:** a console test for bulk reject. The cap itself is covered (`theFiveHundredAndFirstWaitingRequestIsRefusedUntilOneLeaves`).

### 12. Suspend, resume and restart can race and leave the hub in the wrong runtime state (P2, medium confidence)

- **Where:** `OrgOperations.kt:216-244`. The status is checked outside any lock, and the runtime is changed afterwards.
  `TenantRuntimeManager` only serialises each start and stop on its own (`TenantRuntimeManager.kt:89-112`).
- **Scenario:**
  - **Restart during suspend:** restart reads ACTIVE and stops the hub. Suspend commits SUSPENDED and stops (a no-op). Restart then
    starts the hub, so a suspended organisation's hub runs. The front door still answers 403, but housekeeping and renewal run, and
    Monitoring says "running".
  - **Resume during suspend's stop:** resume's `start` returns the old runtime, then suspend's `stop` stops it. The organisation is
    ACTIVE with no hub and no failure recorded, so `/health` says "ok" while the front door answers 503.
- **Fix:** take a per-organisation mutex (the one in the provisioner, or a new one) around status change and runtime action. After
  a `start`, check that the status is still ACTIVE.
- **Test:** run suspend and restart concurrently with a `FakeRuntimes` whose `start` suspends on a latch, and assert the final
  `running(org) == null`.
- **Covered:** no.

### 13. A master login answer shows whether a username exists (P2, high confidence; low exposure because the console is loopback-only)

- **Where:** `MasterAuth.kt:221-226`. An unknown username always answers `Failed`, and a real one answers `Locked` after 5 failures.
- **Scenario:** someone who can reach the admin bind sends 6 wrong logins per candidate username. A 429 confirms the account exists
  (and locks the real admin out for 15 minutes).
- **Fix:** count failures for unknown names in memory, keyed by name, and answer `Locked` the same way.
- **Test:** 6 bad logins for a name that does not exist must answer 429 like a real one.

### 14. The department check on accept is outside the transaction (P2, low likelihood)

- **Where:** `OrgJoinAdminRoutes.kt:81` checks `getDepartment`, and the invite is minted later in `OrgJoinRequests.accept`'s
  transaction.
- **Scenario:** a department deleted between the two steps leaves an invite, and later a department head device, for a department
  that does not exist.
- **Fix:** re-check the department row inside `accept`'s `db.immediate`, on the same connection.
- **Test:** a store-level test that deletes the department between the route check and the accept.

### 15. The audit chain is re-hashed in full on every audit page view (P2, high confidence)

- **Where:** `MasterConsoleWeb.kt:302` calls `audit.verify()`, which re-hashes every `master_audit` row, for every `GET /audit`.
- **Scenario:** the audit log grows with every join, logo change, reconcile and mail queue, so each page view gets slower without
  limit.
- **Fix:** verify on demand (a button or a separate route), or cache the result by the highest id checked.
- **Test:** none needed beyond a route test for the new endpoint.

### 16. The M8 record says a deleted organisation's slug is free again; the code keeps it reserved (P2, documentation)

- **Where:**
  - The plan, line 2862: "its slug is free again".
  - `master_orgs.slug` is `UNIQUE` across every status (`MasterSchema.kt:271`), and `insertProvisioning` checks every row
    (`MasterStore.kt:223`).
  - Nothing sets `DELETED` yet.
- **Why it matters:** keeping the slug is the safer rule. Apps pin `hubUrl = <master>/o/<slug>` together with a root fingerprint,
  and a reused slug with a new root would break or confuse them. The record should say so before deletion is built.
- **Fix:** correct the record. Decide in an ADR that slugs are never reused.

---

## 3. P2 findings (client and mail, from the sub-review; spot-checked)

- **17. A stale pending record is never cleared.** `OrgJoinFlow.kt:210-227,267-272` never reads `expiresAtMs`, and treats 403 and
  503 as Offline. When an organisation stays suspended, or the master is retired, the record polls every 60 s (and every 15 min
  from WorkManager) for ever.
  - **Fix:** store `expiresAtMs` from each status reply, and finish as `Expired` after expiry plus a grace period.
- **18. Failed enrolments retry for ever, and the accept branch has no one-organisation check.** `OrgJoinFlow.kt:299-310`
  re-POSTs `/enroll` on every poll for up to 7 days, including failures that can never succeed (a bound-key mismatch after an
  identity reset, a root mismatch). It never checks `currentOrgName()` before `enroll()`. That check is a second line of defence:
  hosts route invites through `admitInvite`.
  - **Fix:** stop retrying on reasons that cannot recover, and refuse with `ALREADY_IN_ORG`.
- **19. The app polls faster than the server allows.** With the card open the app polls every 20 s (180 an hour), while the server
  allows a burst of 120 plus 120 an hour per request (`RateLimiter.kt:142`). Cancel shares that budget. After about 2 hours with
  the card visible (easy on desktop), polls and Cancel get 429, and the person sees "could not cancel".
  - **Fix:** poll at 30 s or slower, and give DELETE its own budget. Finding 1's per-address bucket must also allow this cadence.
- **20. A database writer can redirect an outbox row.** The seal context of a mail row is only `prefix|mail_uuid`
  (`MailOutbox.kt:69,180`). Someone who can write to the database without the key can change `to_address` on a queued
  `password_reset` row and receive the reset link.
  - **Fix:** add `to_address` and `template` to the context.
- **21. Full addresses reach `last_error`.** `MailWorker.kt:59,65` stores the SMTP detail, which often repeats `<rcpt@domain>`.
  `recent()` returns `lastError` unmasked on the master Mail page, while `to` is masked.
  - **Fix:** mask anything shaped like an email address before storing it.
- **22. Two master processes can send the same mail twice.** `MailOutbox.due()` (lines 86-98) reads without claiming rows, so two
  processes running at once (a restart overlap) both send.
  - **Fix:** `FOR UPDATE SKIP LOCKED` with a `sending` state, or an advisory lock around `sendDue`.

**The sub-review checked these and found them clean:**
- Listing signature verification: build key only, canonical bytes, `hubUrl == <master>/o/<slug>`, ±24 h, bad entries dropped.
- Enrol-after-accept pinning.
- Poll token storage: desktop 0600 sealed; Android Keystore and backup-excluded.
- Logo cache bounds.
- Mail header and template injection.
- STARTTLS required.

---

## 4. Console JS and ops scripts (from the JS/ops sub-review; the P0 and P1 items were spot-checked)

**Clean, checked end to end:**
- Neither console uses `innerHTML`, `insertAdjacentHTML`, `outerHTML`, `document.write`, `eval` or `new Function`.
- Every server string goes through `dom.js` `h()` into text nodes, and `on*`/`style` attributes are refused. `href` is limited to an
  allow-list, and `src` is allowed only as a `blob:` URL on an `<img>`.
- `renderQr` rebuilds the SVG from `viewBox` and the path only.
- Both consoles send `script-src 'self'; style-src 'self'` and have no inline script or style.
- The CSRF token is kept only in memory.
- Only the theme is stored in `localStorage`.
- Master tables scroll on phones.

### J1 — P0: backups are not inert without `master.kek`, but the script and the guide say they are (high confidence)

- **Where:** `tools/master-test-server/backup.sh:16-18,43` and `docs/deploy/MASTER-SERVER-DEPLOYMENT.md:154-156`.
- **What the archive holds:** `data.tar.gz` packs the whole data directory except `master.kek`:
  - the **listing private key** (`master-listing.pk8`);
  - each organisation's **hub delegate private key** (`orgs/<id>/server-identity.pk8`) and its `delegation.cert`;
  - each hub's `data.key` and `join-links.key`.
  The same backup also holds every `flash_org_*.dump`.
- **Scenario:** someone gets a backup copy (offsite storage, a laptop) but not the key. They can then:
  - unseal the mailbox payloads and admin TOTP seeds in the dumps with `data.key`;
  - run a hub that devices trust until its delegation expires, with the delegate key and its delegation;
  - sign organisation-list entries that every app accepts, with the listing key. The client fixes `hubUrl` to the master, so the
    damage is limited to names, descriptions and root fingerprints, but those are what the app trusts.
- **What is wrong in the text:** "without it no organisation in any backup can be opened" is false. Only the root keys and the
  tenant database passwords need the KEK.
- **Fix:**
  - Correct the comment and the guide, naming these files.
  - Encrypt `data.tar.gz` and the dumps to an offline public key (for example `age -r`), or seal the hub key files under the KEK.
- **Test:** a drill step that fails when `*.pk8` or `data.key` appears in plaintext in the archive.

### J2 — P1: "Restoring for real", step 1, fails on a new server (medium-high confidence)

- **Where:** `MASTER-SERVER-DEPLOYMENT.md:205-213`.
- **What goes wrong:**
  - Step 1 runs `docker compose up -d postgres` before `up.sh` has created `secrets/`. Docker then creates the missing bind sources
    as root-owned directories, and Postgres fails to read `POSTGRES_PASSWORD_FILE`.
  - A later `./up.sh` fails with "Is a directory".
  - `init-master-db.sh` also creates `flash_master`, so `pg_restore -C` collides with it.
  - The drill never runs this path, because it writes its own compose file.
- **Fix:**
  - Add a step 0 that creates `secrets/` as `up.sh:93-100` does.
  - Restore `flash_master` with `pg_restore -d` (no `-C`), or skip the init script.

### J3 — P1: the phone bottom bar shows "Requests" to a SIMPLE department head (high confidence)

- **Where:** `admin-ui/js/ui/shell.js:151` builds the bar from `BOTTOM` without the `canOpenConsoleRoute` filter that the sidebar
  and the More sheet use. `profile.js:345` puts `joins` in the bar, and `:383` makes it org-admin only.
- **Scenario:** a head taps it and is silently sent back to Home. The badge also counts `waitingToJoin`.
- **History:** the defect predates `03a406fe`.
- **Fix:** `BOTTOM.filter(canOpenConsoleRoute)`.
- **Test:** check `canOpenRoute(SIMPLE, 'DEPT_HEAD', id)` for every id in `navLayout(SIMPLE).bottom`.

### J4 — P1: "Remove from department" sends a redundant PUT built from an old list (high confidence for the wrong message)

- **Where:** `views/organization.js:289-307`.
- **What goes wrong:** the server's move already takes the device out of `adminDeviceIds` (`OrganizationDirectory.kt:713-737`).
  The panel then sends `PUT /departments/{id}` with the list it loaded when it opened.
- **Scenario:**
  - The PUT can overwrite another admin's head change made in the meantime.
  - If the PUT fails after the move succeeded, the user sees an error, and the person still shows in the list.
- **Related:** `setHead` (`:309-314`) replaces the whole list from the same old copy.
- **Fix:** drop the PUT and re-read the department. In `setHead`, read the department again first.

### P2 items

- **J5.** `views/simpleinvite.js:26-32` offers "Head of department" to department heads, and the server refuses it with 403
  (`AdminApi.kt:800`).
  - **Fix:** show the role field only to org admins.
- **J6.** `master-ui/js/views/monitor.js:231-233`: Monitoring stops refreshing for good when the tab is hidden at a tick or a
  fetch fails.
  - **Fix:** always re-arm the timer, and refresh on `visibilitychange`.
- **J7.** `views/orgs.js:446-453`: after a 409 "setup stopped" the create form says "Retry or discard it" but offers neither.
  Submitting again answers "slug taken".
  - **Fix:** open the organisation's page. Keep `org` on `ApiError`.
- **J8.** `init-master-db.sh:6-7`: `psql -v pw="$pw"` puts the `flash_master` password in the process list on the host.
  - **Fix:** read it with `\set pw \`cat …\`` inside the heredoc.
- **J9.** `admin_add.py:123-127`: a blocking `os.read` means the 180 s deadline is never checked if output stops.
  - **Fix:** call `select` with the remaining time.
- **J10.** `backup.sh:26-52`: a failed `pg_dump` leaves a dated directory, without `SHA256SUMS`, that looks like the newest
  backup. The drill would catch it.
  - **Fix:** write to `$OUT.partial` and rename at the end, or delete the directory on error with a `trap`.
- **J11.** `restore-drill.sh:25`: a failed drill leaves its master running with the live `master.kek` mounted and extracted keys
  on disk. There is no cleanup hint, and the next run refuses to start.
  - **Fix:** clean up with a `trap` unless `--keep`.
- **J12.** `MASTER-SERVER-DEPLOYMENT.md:42`: the `scp` list omits `backup.sh`, `restore-drill.sh`, `checks.py` and
  `join_checks.py`.

---

## 5. Checked and not reported

**Front door and proxy:**
- Forwarding headers are replaced, not appended (`TenantProxy.kt:268-275`).
- Hop-by-hop headers are stripped.
- Management paths and `/admin` are refused on the public port.
- `PROVISIONING` answers 404 and `SUSPENDED` answers 403, including the relay.
- Tenants trust `X-Forwarded-For` from loopback only, and only the front door talks to them.
- `TrustedProxies` takes the right-most untrusted entry, so a client-sent `X-Forwarded-For` cannot spoof through Cloudflare's
  appended chain.

**Cookies:**
- A tenant console cookie is `__Secure-flash_admin_<slug>` with `Path=/o/<slug>/console/` (`AdminWeb.kt:33-67`).
- Slugs are never reused (finding 16), so one organisation's cookie is never sent to another's hub.
- **Note, no concrete path found:** all organisations share one browser origin. A single XSS in either console would reach every
  organisation's console. Keep CSP strict (see §4).

**Master operator authentication:**
- `__Host-` cookie, `SameSite=Strict`.
- The session token and the CSRF token are stored only as hashes.
- Idle and absolute timeouts.
- A TOTP code is used once (`last_totp_step`).
- Failed logins are counted under the write lock.
- Both listeners refuse non-loopback binds (`MasterConfig.kt:228-239`).

**Join requests:**
- The proof covers every field as sent and `serverId`, so it cannot be replayed to another organisation.
- `createdAtMs` must keep increasing.
- Poll token: 256 bits, stored as a hash, same answer and same timing path for an unknown id and a wrong token.
- Accept, reject, cancel and expiry are status-conditioned updates under the lock.
- The invite is bound to the SPKI.
- The sweep revokes unused invites.
- Accept as department head cannot mint an administrator (`ACCEPT_ROLES`). It needs a department (route and store), and it needs
  `enrol:dept_admin` in the delegation (`validateInviteScope`). It is limited to organisation scope.
- On SIMPLE hubs, the absence of step-up is ADR D-13, so it is not a bypass.

**Listing:**
- `LIKE` wildcards are escaped with `ESCAPE '!'`.
- The keyset cursor is bound as parameters.
- Visibility needs all four conditions.
- Description and notes go through `OneLineText`, which drops bidi controls and zero-width characters.

**SQL:**
- No SQL is built from user input.
- DDL names are regex-checked (`flash_org_[1-9][0-9]{0,8}`).
- The role password goes through the driver's `escapeLiteral`.

**Provisioning crash-retry:**
- Ordering: the secrets row is written before `CREATE ROLE`.
- Delegation serials are monotonic: equal serials are refused by `setDelegation` before the file is written.
- Discard removes the console-login, logo, secrets and organisation rows.

**`master.kek`:** missing, wrong size or readable by others → the master refuses to start (`MasterKek.kt:277-297`).
`serve-master` never creates the key.

**Monitoring:** no names or secrets are leaked (counts only). There is no division in the server. Negative values are not
possible from `nanoTime` deltas.

**`logs/handoff.md` and `logs/progress.md` in `03a406fe`:** the huge diff is only a CRLF → LF change. With
`--ignore-cr-at-eol` it is +11/+48 lines, and nothing was lost.

**Could not check:**
- Runtime behaviour: nothing was built or run.
- The exact memory peak of finding 2. Measure it.
- Whether Cloudflare's tunnel always appends `X-Forwarded-For` for every client.
- Device behaviour.
