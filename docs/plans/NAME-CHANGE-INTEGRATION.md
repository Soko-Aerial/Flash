# Name-Change Integration Plan (device name -> Hub -> directory -> peers)

Status (corrected 2026-12-18, review finding X-02): **IMPLEMENTED in code (ADR-387 D1–D8), device checks open.** `PUT /api/v1/device/name` (`DeviceNameRoutes.kt`, `DeviceNameService.kt`), the admin name lock (`name_locked_by_admin`, `MeDto.nameLocked`), the renewal name (`RenewRequest.friendlyName`) and the client name sync are in. On 2026-12-18 the client also re-reads its hub record on every directory bump (review E3), so a lock, unlock or admin rename applies without a reconnect. Written 2026-12-01 read-only from four code reviews; the steps below are kept as the record of the plan.
Audience: an implementing agent that may be a **less capable model**. Follow this file literally. Do not
skip a step, do not "simplify", do not mark anything done without its evidence (section 9).

Owner problem statement: *"when the name of a device is changed it doesn't reflect in the Hub; the name must
reflect everywhere."*

---------------------------------------------------------------------------------------------------

## 0. Rules for the implementing agent (read first)

1. Read `AGENTS.md` sections 4, 6-10, 25, 28, 36 first. Every Gradle command goes through
   `tools\flash-gradle.cmd` (never `gradlew`). On this PC set `FLASH_JDK` first (see `logs/handoff.md`).
2. **Work phase by phase, in order.** One phase = one branch commit set. Do not start phase N+1 until phase N
   passes its acceptance criteria (section 8) and the triple check (section 7).
3. **Never weaken, delete or skip an existing test to get green.** If an existing test fails because of your
   change, decide whether the test is encoding old behaviour (then update it and say why in the commit
   message and `logs/errors.md`) or your change is wrong (fix your change).
4. **Never invent an API.** Every file and symbol named here was verified on 2026-12-01 but code moves: open
   the file and confirm before editing. If a name differs, find the real one and note it in your progress log.
5. Do not change wire formats other than the ones this plan names. Old clients must keep working against a new
   Hub and a new client against an old Hub (section 5.3).
6. Do not expand scope: no UI redesign, no alias/nickname feature beyond what section 4.4 specifies.
7. If you are stuck for more than two attempts on one problem, stop, write the problem in
   `logs/errors.md` as `Status: OPEN` with the exact error text, and report. Do not guess.
8. Record work per AGENTS.md: `logs/progress.md`, `logs/errors.md`, `docs/decisions.md` (ADR for the new
   route and the precedence rule), `docs/testing/TEST-BACKLOG.md` (device checks `NAME-*`), `logs/handoff.md`.
   Use fragment files if another agent is working (see `docs/plans/HUB-PARALLEL-AGENTS-PROTOCOL.md`).

---------------------------------------------------------------------------------------------------

## 1. Verified current behaviour (facts, with locations)

| # | Fact | Where |
|---|------|-------|
| F1 | The Hub stores a device name in `hub_devices.name`. It is written only at enrolment (`friendlyName?.trim()?.take(MAX_NAME)`) and by admin rename. | `server/.../identity/IdentityStore.kt` ~286, `rename()` ~408, `MAX_NAME = 128` ~724 |
| F2 | The directory keeps a **separate** copy: `dir_members.display_name`. It is written from an enrolment event (`applyToDirectory`) and by `OrganizationDirectory.registerMember`. | `server/.../HubServices.kt` ~540 and ~605-620; `server/.../directory/OrganizationDirectory.kt` ~880-915 |
| F3 | Admin rename (`PUT /admin/api/v1/devices/{id}` with `name`) calls `identities.rename(...)` **only**. It does not touch `dir_members`, so directory sync never sees the new name and no directory version is bumped. | `server/.../admin/AdminApi.kt` ~455-475 |
| F4 | Startup reconcile re-registers a device in the directory only when `getDepartmentMember(deviceId) == null` (`continue` otherwise). A name that has drifted is never repaired. | `server/.../HubServices.kt` ~609 |
| F5 | There is **no** route by which a device tells the Hub its new name. Existing device routes: `/device/unenroll`, `/device/sealing-key`. | `core/hub-protocol/.../HubContract.kt` ~59, 67 |
| F6 | The client sends its name at enrolment and in the relay `Hello` (`name = identity.friendlyName.take(MAX_NAME_LENGTH)`). `EnterpriseHub.friendlyName` is an immutable constructor `val`, fixed at boot. | `core/enterprise/.../EnterpriseHub.kt` ~83, 175-180, 437; `relay/KtorRelayTransport.kt` ~224; `relay/RelayIdentity.kt` |
| F7 | The relay router already sanitises the Hello name: filter `code >= 0x20 && != 0x7F`, trim, `take(MAX_NAME_LENGTH)`. Admin-user display names use a similar but separate filter. Enrolment and admin rename use **only** trim/take. Three different cleaners. | `server/.../relay/RelayFrameRouter.kt` ~1109; `admin/AdminAuthService.kt` ~985; `IdentityStore` ~286/409 |
| F8 | `OrgMemberStatement` (tag `flash-org-member-v1`) does **not** sign the display name. Peers receive the name in the directory sync DTO (`DirectoryMemberSyncDto`) unauthenticated by the statement. | `core/hub-protocol/.../certs/OrgMemberStatement.kt`; `core/enterprise/.../OrgDirectorySync.kt` ~383 |
| F9 | Android rename entry points: `MainActivity.kt` ~4501-4502 and ~4985-4986 call `...updateFriendlyName(...)` then `DiscoveryEngineHolder.updateFriendlyName(...)`. `DiscoveryEngineHolder.updateFriendlyName` updates NSD advert, pairing hello name, chat repo local display name, but **not the Hub**. | `app/.../MainActivity.kt`, `app/.../debug/DiscoveryEngineHolder.kt` 865-897 |
| F10 | Android refreshes a trusted peer's name when a session reports a different `peer.friendlyName` (`trustStore.trustPeer`, `updateDirectTitle`, `updateMemberDisplayName`). | `DiscoveryEngineHolder.kt` ~1962-1980 |
| F11 | Desktop has `effectiveFriendlyName()` (in-memory `nameOverride`, else identity store). I found **no** equivalent of F10 on desktop. | `desktop/src/jvmMain/.../DesktopEngine.kt` ~247-258, ~1849, ~2062, ~2149 |
| F12 | Name resolution order differs per surface. Android/desktop `peerNameResolver`: `trustStore` then `orgPeerResolver.displayName`; some call sites then fall back to the discovered NSD name. Others use only the conversation title. | `DiscoveryEngineHolder.kt` 1705, 2094; `DesktopEngine.kt` 1847, 2062, 2147 |

Re-verify each row before relying on it (rule 4).

---------------------------------------------------------------------------------------------------

## 2. Target behaviour (the contract)

Let **N** be the new name a user types on device D.

1. D's own UI, NSD advert, pairing hello and LAN WebSocket hello show N (already true on Android; verify on desktop).
2. If D is enrolled in a Hub, the Hub's `hub_devices.name` becomes **clean(N)** within seconds (online) or at the
   next successful Hub contact (offline), and **not** after an app restart.
3. In the same transaction the Hub updates `dir_members.display_name` to clean(N) (if D has a directory row) and
   bumps the directory version so every peer's next `directory/sync` returns the change.
4. The admin console shows clean(N) in Devices, People and audit.
5. Every peer that knows D (paired, org colleague, group member, notification, call screen, Transfers, Nearby)
   shows the **same** name, chosen by ONE precedence rule (section 4.4), within one sync interval or one LAN
   session start, whichever comes first.
6. Admin rename of D's name: Hub and directory update together; D learns the new name at its next Hub contact and
   displays it as its own name; D cannot silently overwrite an admin-locked name (section 4.5).
7. Hostile/odd input (control chars, bidi overrides, zero-width, empty, 1 MB string, emoji, RTL) is cleaned by
   ONE shared function on both sides; the result is never empty (reject instead).

Out of scope (do NOT build): per-user nicknames for other people (the existing local alias, if any, keeps
winning in the UI), signing names inside `OrgMemberStatement`, renaming departments/groups.

---------------------------------------------------------------------------------------------------

## 3. Design decisions (already made; do not re-litigate)

D1. **New route `PUT /api/v1/device/name`** (device bearer auth, same style as `PATH_DEVICE_SEALING_KEY`). Body
    `DeviceNameRequest(name: String)`. Response `OkResponse` plus the stored clean name:
    `DeviceNameResponse(name: String, locked: Boolean)`.
D2. **Also accept an optional `friendlyName` on certificate renewal** only if renewal DTO already exists and the
    field can be added as optional with a default (old clients omit it). If adding it would change signing
    bytes, skip it and rely on D1 plus the retry queue. Decide by reading `RestDtos.kt` (~79, ~109) and record
    the choice in the ADR.
D3. **One shared cleaner** `HubNames.clean(raw: String): String?` in `:core:hub-protocol` (commonMain,
    `explicitApi`-compatible `public`). Behaviour, in this order: NFC normalise; remove control chars
    (`< 0x20`, `0x7F`, `0x80-0x9F`); remove bidi overrides/isolates (`U+202A-202E`, `U+2066-2069`) and
    zero-width/format chars (`U+200B-200F`, `U+2060`, `U+FEFF`); collapse runs of whitespace to one space;
    trim; cut to `MAX_NAME_LENGTH` **by code points, not UTF-16 units** (never split a surrogate pair); return
    `null` if the result is empty. Server and both clients use it. Replace the three existing cleaners (F7)
    with it, keeping their old constants.
D4. **Single source of truth on the Hub is `hub_devices.name`.** `dir_members.display_name` is a projection.
    Introduce ONE server function, `DeviceNameService.setName(deviceId, rawName, actor, source)`, that does:
    clean -> reject if null -> update `hub_devices` -> update/insert `dir_members` via
    `OrganizationDirectory.registerMember` (this bumps the version) -> audit -> emit a relay `directory` change
    notice if such a mechanism exists. Device rename route AND admin rename both call it. No other code may write
    either column directly after this change (add a test that greps for this, section 8).
D5. **Admin lock.** Add column `name_locked_by_admin INTEGER NOT NULL DEFAULT 0` to `hub_devices` via the
    existing migration mechanism. Admin rename sets it to 1. The device route returns `409 ERR_CONFLICT` with
    `locked=true` when it is 1. Admin console gets an "Unlock name" action (clears the flag, no name change).
    **If the owner decides against locking, ask before removing it** (open question Q1).
D6. **Client name is a provider, not a value:** `EnterpriseHub(friendlyNameProvider: () -> String)`; keep a
    secondary constructor/shim so existing callers and tests compile. All reads of `friendlyName` inside
    `EnterpriseHub` call the provider.
D7. **Offline rename is queued.** `EnterpriseHub` keeps one pending-name value (the latest wins) persisted next
    to its other state; it retries after enrolment, after relay connect and after renew, with the existing
    backoff. It never blocks the UI.
D8. **Precedence rule (display name of a remote peer P), used everywhere through ONE function
    `PeerNameDirectory.nameOf(id)`:** 1) local alias set by this user for P (if the feature exists; today it
    does not, keep the hook empty); 2) Hub directory name (`orgPeerResolver.displayName`) when P is an ORG
    member and the lease is valid; 3) the trust-store name (kept fresh by LAN hellos); 4) the name P
    announced in the current session; 5) the NSD/discovered name; 6) the device id. Rationale: the Hub is the
    only name an administrator can correct; the LAN hello is self-reported.
    **Exception:** if Hub name and trust-store name differ, the UI shows rule 2 and the trust store is updated to
    it (so both agree). Never show two different names for the same device on two screens.

---------------------------------------------------------------------------------------------------

## 4. Phases

Each phase lists: Goal, Steps, Files, Edge cases the code MUST handle, Tests to write. Test names below are
required (suffix may be extended).

### Phase 1 - Shared name cleaner (`:core:hub-protocol`)

Goal: one function, fully tested, used by nothing yet.

Steps
1. Add `HubNames.kt` in `core/hub-protocol/src/commonMain/kotlin/com/transfer/flash/core/hubprotocol/`.
2. Implement D3. No platform APIs: NFC normalisation needs an expect/actual or an existing helper. Search for an
   existing NFC/`foldForSearch` helper in `:core:common` (AGENTS.md mentions `foldForSearch`) before writing
   one; hub-protocol must not depend on Android. If hub-protocol cannot see `:core:common`, add a small
   `expect/actual` (jvm + android use `java.text.Normalizer`).
3. Add `HubContract.MAX_NAME_LENGTH` use; do not add a second constant.

Edge cases: empty, blank, only control chars, only zero-width, only bidi overrides, surrogate pair at the cut
point, combining marks (`e` + U+0301 composes to `é`), 128 vs 129 code points, string of 1,000,000 chars (must
not be slow: cut early after a bounded prefix scan, e.g. look at no more than `MAX_NAME_LENGTH * 4` chars),
RTL names, ZWJ emoji sequences (U+200D is zero-width: decide and document; recommended: keep U+200D only
between emoji, otherwise strip; if too complex, strip all and record the limitation in the ADR).

Tests (`core/hub-protocol/src/commonTest`): `HubNamesTest` with at least one test per edge case above plus a
property-style loop of 1,000 random strings asserting: never throws, result never longer than 128 code points,
result never contains a banned code point, `clean(clean(x)) == clean(x)` (idempotent).

### Phase 2 - Hub server

Goal: device rename and admin rename change both tables atomically; drift heals; old clients unaffected.

Steps
1. Contract: add `PATH_DEVICE_NAME = "$PATH_API/device/name"` to `HubContract.kt`; add `DeviceNameRequest`,
   `DeviceNameResponse` to `rest/RestDtos.kt` (optional fields default-valued; same serializer style as
   `SealingKeyRequest`). Add the route to `docs/protocol-routes.txt` and `docs/protocol.md` (RouteTableContractTest
   verifies this).
2. Migration: add `name_locked_by_admin` (D5) using the existing `IdentityStore` migration pattern. Read the
   current migration list first; use the next version number; never edit an old migration.
3. `IdentityStore.rename(...)` keep signature, route it through `HubNames.clean`; add
   `setNameLocked(deviceId, locked)` and `isNameLocked(deviceId)`.
4. Add `DeviceNameService` (new file under `server/.../identity/`) implementing D4. It must run the two
   writes so a crash between them cannot leave drift: wrap in the DB's existing `immediate`/transaction helper if
   `registerMember` can share the connection; if it cannot (it has its own lock + `persist`), write the
   directory first then the registry, and rely on step 6 (heal) for the crash window. Document which you chose.
5. New route in a new file `server/.../identity/DeviceNameRoutes.kt` modelled on `SealingKeyRoutes.kt`
   (`requirePrincipal`, rate limiter, `receiveBoundedText`, `HubRestCodec.decodeOrNull`, active-device check).
   Add `deviceName` limiter to `HubRateLimits` (suggest 10 per minute per device; copy how `sealingKey` is
   declared). Register it in `HubServices.kt` next to `sealingKeyRoutes(...)`.
   Responses: 200 `DeviceNameResponse`; 400 bad request (undecodable, or `clean` returned null); 403 not active;
   409 locked; 429 rate limited. Audit `device.name.change` with `old=<8 chars of hash>`? **No**: audit lines
   carry device id (8 chars) and the new name length only, never the full name (match existing audit hygiene).
   Actually audit the new cleaned name is acceptable ONLY if other rename audits already do; check
   `d.audit.log(..., "device.update", ...)`: it logs field names, not values. Follow that: log `name` the field.
6. Admin rename (`AdminApi.kt` ~465): replace `d.identities.rename(id, b.name.trim())` with
   `deviceNames.setName(id, b.name, actor = admin, source = ADMIN)` and set the lock. Keep the existing
   `require(...)` -> now a `400` with a clear message when `clean` returns null. Keep scope checks unchanged.
7. Heal drift: in the startup reconcile (`HubServices.kt` ~609) when the member exists, compare
   `member.displayName` with `device.name`; if different and the device is ACTIVE, call
   `directory.registerMember(member.copy(displayName = device.name))` once. Count healed rows and log one line
   `directory.name.healed count=N`. Reconcile must stay idempotent: a second run heals 0.
8. Enrolment path: `applyToDirectory` already uses `device.name`; pass the name through `HubNames.clean` in
   `IdentityStore.enroll` (F1) so the first value is clean too.
9. Relay Hello name (`RelayFrameRouter.kt` ~1109): swap its inline filter for `HubNames.clean`; if `clean`
   returns null keep the stored name (do not blank it). A Hello must NOT overwrite an admin-locked name; and a
   Hello name that differs from the stored unlocked name should not silently rewrite it either, because the
   route in step 5 is now the only authorised writer (decision: Hello stays presence-only).

Edge cases the server MUST handle
- Device revoked/unenrolled/UNENROLLED status -> 403, no write.
- Two concurrent renames for the same device -> last write wins, both tables end identical (test with two
  threads, 200 iterations).
- Device exists in `hub_devices` but has no `dir_members` row (departmentless or never registered) -> rename
  still succeeds; directory step is skipped OR creates the row exactly as enrolment would (decide: skip, record).
- Name identical to the current one -> `200`, **no** directory version bump, no audit spam.
- Name that differs only by whitespace/normalisation from the current one after cleaning -> treated as identical.
- Body larger than the bounded-text limit -> 413/400 as other routes do.
- Admin in a department scope renaming a device outside their scope -> existing 404 behaviour unchanged.
- Directory pagination cursor `(updated_version, device_id)`: after rename, a client with an old cursor receives
  exactly the changed row once (test).
- `since=` beyond the new version returns empty (existing behaviour) - re-run existing sync tests.

Tests (`:server:test`)
- `DeviceNameRoutesTest`: 200 happy path; unauthenticated 401; not-active 403; locked 409; bad JSON 400; empty/
  control-only name 400; rate limit 429 after N; unchanged name no version bump; response carries cleaned name.
- `DeviceNameServiceTest`: both tables equal after setName; version bumps exactly once; admin source sets the
  lock; device source does not; 200-iteration concurrency test.
- `AdminDeviceRenameDirectoryTest`: admin rename now changes `dir_members` and directory sync returns it.
- `DirectoryReconcileHealsNamesTest`: seed drift, restart reconcile, assert healed once, second run heals 0.
- `E2eDeviceNameContractTest` (model on `E2eSealingKeyContractTest`): real Ktor host, enrol a device, rename via
  the route, read it via `/api/v1/directory/sync` as a colleague, read via admin API.
- Old-client compatibility test: a Hello/enrol without the new fields still works.
- `RouteTableContractTest` and the protocol-routes doc pass.
- Source-guard test `NameWritesGoThroughServiceTest`: no production code except `DeviceNameService` and the
  migration calls `UPDATE hub_devices SET name`/writes `display_name` of `dir_members` for renames
  (enrolment insert is the documented exception).

### Phase 3 - Device client (`:core:enterprise`, Android + desktop hosts)

Goal: renaming on a device reaches the Hub, survives offline, and works without restart.

Steps
1. `EnterpriseDirectoryClient` (or a new small `EnterpriseDeviceNameClient`, whichever matches how
   `PATH_DEVICE_SEALING_KEY` is called at ~607) adds `suspend fun putName(name): FlashResult<DeviceNameResponse>`
   mapping: 200 ok; 409 -> `Locked(name)`; 403 -> not-enrolled (stop retrying); 429 -> retry-after; network
   error -> retryable.
2. `EnterpriseHub`: change `friendlyName: String` to a provider (D6). Update `RelayIdentity.from(...)` call
   (~175) and the enrolment call (~437) to read the provider at call time. Add
   `fun onLocalNameChanged(newName: String)` which stores the pending name (D7), triggers an immediate attempt
   if enrolled and the Hub is reachable, otherwise leaves it queued. Retry hooks: after successful relay
   connect, after enrolment, after renew. Success clears the pending value; `Locked` clears it AND writes the
   Hub's name back as the local name (section 4.5).
3. Android: in `DiscoveryEngineHolder.updateFriendlyName` (865) after the existing updates, call the hub's
   `onLocalNameChanged(trimmed)`. The two `MainActivity` call sites already go through that function (verify;
   if one bypasses it, route it). **Use `HubNames.clean` for the local value too**, so the device shows exactly
   what the Hub will store; if `clean` returns null, reject in the UI with the existing validation style.
4. Desktop: in `DesktopEngine` find the rename path (it sets `nameOverride` / identity store; read around
   247-258 and where Settings calls it) and call the same `onLocalNameChanged`. Confirm desktop updates its LAN
   hello, discovery advert and pairing hello name live; if any is captured once (see the existing comment near
   933 "Was built inline at boot from a captured friendlyName"), make them read `effectiveFriendlyName()`.
5. Receiving an admin rename: when the client's directory/self record (the `friendlyName` it gets from
   `/api/v1/directory/me` or the equivalent, see `EnterpriseModels.kt` ~43/88) differs from the local name and
   the Hub says `locked`, adopt the Hub name locally (Android: `DiscoveryEngineHolder.updateFriendlyName` path;
   desktop: same on desktop) **without** re-sending it to the Hub (guard against ping-pong with a
   `source = HUB` flag).
6. Settings UI: where the name field lives, show a one-line status under it when relevant: "Name set by your
   organisation" (locked) and "Will update when connected to your hub" (queued). Strings go in the existing
   strings resources; no hard-coded text. Keep this minimal.

Edge cases
- Rename while not enrolled: nothing is queued, no error, no Hub call.
- Rename twice quickly: only the latest is sent; an in-flight older request finishing later must not overwrite
  the newer pending value.
- Rename back to the same value: no network call.
- App killed after rename before send: pending value persisted, sent at next start.
- Hub returns 409 locked: local name replaced, user sees the notice once, no retry loop.
- Hub unreachable for days: queue stays, no battery-draining retry (use existing backoff, cap at the same
  ceiling as sealing-key publish).
- Device was unenrolled/removed: pending name dropped.
- Clock changes, process death mid-request: request is idempotent (same name = 200, no bump).

Tests
- `core/enterprise` jvmTest: `EnterpriseHubNameTest` with the existing `FakeHub` harness (see
  `EnterpriseHubSealingLifecycleTest` for the pattern): sends on rename; latest wins; queued while offline then
  flushed after reconnect; 409 adopts Hub name and stops; 403 stops; 429 honours Retry-After; not-enrolled sends
  nothing; same name sends nothing; pending survives re-creating the hub object (persistence).
- `RelayIdentity` / hello uses the *current* name after a rename (regression for F6).
- Android-host/app test or source-guard: `DiscoveryEngineHolder.updateFriendlyName` calls the hub hook
  (follow existing wiring-test style, but prefer a behaviour test with a fake hub if one can be injected).
- Desktop test (`:desktop:jvmTest`): rename updates hello/advert names and calls the hub hook.

### Phase 4 - Peers: one source of truth and desktop parity

Goal: every screen shows the same name; desktop refreshes names like Android.

Steps
1. Add `PeerNameDirectory` (interface in `:core:messaging` or `:core:common`, whichever already holds the
   resolver types; **check module dependencies first**: `:core:messaging` already depends on enterprise
   resolvers through ports) with `fun nameOf(id: String): String?` implementing D8. Provide one implementation
   that composes `trustStore`, `orgPeerResolver`, session name and discovery name. Both hosts construct it once.
2. Replace the ad-hoc lambdas: `peerNameResolver` at `DiscoveryEngineHolder.kt` 1705 and 2094,
   `DesktopEngine.kt` 1847, 2062, 2147, and any other `peerNameResolver`/title fallback found by
   `git grep -n "getTrustedPeers()\[" -- '*.kt'` with `peerNames::nameOf`. Do NOT leave a second code path.
3. Desktop parity for F10: port the "session reports a different name -> update trust store, direct chat
   title, group member display name" behaviour into `DesktopEngine` (read the Android block at 1962-1980 and
   mirror it; reuse the repository calls, do not copy SQL). Better: move the shared logic into one function in
   `:core:messaging` taking the DAOs/ports, call it from both hosts.
4. Directory-driven refresh: when `OrgDirectorySync` applies a batch that changes a member's display name,
   update the trust-store name and direct chat title and group member rows for that id the same way
   (`OrgDirectorySync.kt` ~383 is where batches are applied; add an optional callback
   `onDisplayNameChanged(id, newName)` wired by both hosts). Apply D8 exception: Hub name wins.
5. Sanitise inbound names: names arriving from LAN hello, pairing hello and directory sync pass through
   `HubNames.clean` before being stored or shown (cap + strip). If `clean` returns null keep the old name.
6. Duplicate marker: in list models that show many people (People, Nearby, group members) if two *different*
   device ids have the same displayed name, append a short disambiguator using the last 4 characters of the
   device fingerprint, e.g. "Sam (a1f3)". Keep it in the presentation mapper, not in stored data.
7. Notifications and conversation shortcuts (ADR-369, `core:messaging` persisted reply API) must read the name
   at post time; a rename must update the existing conversation shortcut label (see the notif work
   `logs/streams/telegram-fix/notif.md` for the shortcut code) - verify and fix if stale.

Edge cases
- Peer renames while offline: name updates at next session or next directory sync, whichever first, no flicker
  between two names (both go through `nameOf`).
- Peer is both paired and ORG with different names: Hub name shown (D8), trust store follows.
- Peer is in 3 groups plus a direct chat: all four update.
- Peer name collides with the local user's name: allowed; no special handling.
- Name arrives as 10 KB of RTL/zero-width garbage: cleaned or ignored.
- Removed device (revoked): do not rename the removed row; keep the last known name.
- Stale session objects after a rename: a `Flow` of sessions emitting the same name must not trigger repeated DB
  writes (compare before writing, as the Android block already does).

Tests
- `PeerNameDirectoryTest`: every precedence level in isolation and combined (a table test with all six
  levels), Hub-vs-trust conflict updates trust.
- `NameRefreshOnSessionTest` (messaging): session with new name updates trust/title/group member once; same
  name triggers no write.
- `OrgDirectorySyncNameChangeTest` (enterprise): a sync batch containing a renamed member fires the callback
  once with the cleaned name; unchanged batch fires nothing.
- Desktop: `DesktopNameRefreshTest` mirroring the Android behaviour.
- Presenter test: duplicate names get the suffix; unique names do not.
- Notification/shortcut test: rename updates the shortcut label.

### Phase 5 - Documentation, backlog, release notes

1. `docs/protocol.md`: new route, request/response, status codes, lock semantics, name-cleaning rules.
2. `docs/decisions.md`: new ADR (next free number; check the file tail) covering D1-D8, including the rejected
   alternatives: signing the name in `OrgMemberStatement` (rejected: wire change, not needed because the name
   is display-only), name only via relay Hello (rejected: no authorisation story, admin lock impossible),
   syncing names over LAN only (rejected: Hub never learns).
3. `docs/security.md`: threat row: name spoofing (a device can claim any name; mitigated by Hub name winning
   for ORG peers, duplicate marker, and the fact that trust is by key not name).
4. `docs/testing/TEST-BACKLOG.md`: add `NAME-01..NAME-10` (section 10 below) with Status TODO.
5. `logs/progress.md`, `logs/errors.md` (one ERROR entry per bug you fix, root cause not just symptom),
   `logs/handoff.md`.
6. `CHANGELOG.md` Unreleased: "Renaming a device now updates your hub and your colleagues' view."

---------------------------------------------------------------------------------------------------

## 5. Cross-cutting requirements

### 5.1 Security
- The device route is device-bearer only; the principal's `deviceId` is the only device it may rename (never
  take an id from the body).
- Admin rename keeps its existing scope and step-up rules.
- Never log a full name at INFO in the Hub audit; follow `device.update` precedent.
- No new path writes the registry except `DeviceNameService` and enrolment.

### 5.2 Concurrency
- All Hub writes for a rename happen inside `DeviceNameService`; it is the only place that orders the two
  writes. Tests must include the two-thread race.
- Client: pending-name state uses a single mutex/atomic; document it in KDoc.

### 5.3 Compatibility matrix (must each have a test or a documented manual check)
| Hub | Client | Expected |
|-----|--------|----------|
| new | old  | old client never calls the route; its Hello name no longer rewrites the Hub name; admin rename now reaches peers. Document that old clients rename on the Hub only via admin. |
| old | new  | route returns 404/405: client treats as "unsupported", stops retrying until next app start, local rename still works, no user-visible error. |
| new | new  | full behaviour. |

### 5.4 Performance
- Rename route is O(1). Reconcile heal is one pass over devices, 500 per page as today. Name cleaning bounded
  as in Phase 1. No new polling anywhere.

### 5.5 Accessibility / strings
- New user-visible strings in resources, no hard-coded text, readable by a screen reader, no colour-only state.

---------------------------------------------------------------------------------------------------

## 6. Implementation order and commits

1. `feat(hub-protocol): HubNames.clean shared device-name cleaner` (Phase 1)
2. `feat(server): PUT /api/v1/device/name with admin lock and directory projection` (Phase 2 steps 1-5, 8-9)
3. `fix(server): admin rename updates directory and heals drift` (Phase 2 steps 6-7)
4. `feat(enterprise): live device name provider and queued hub rename` (Phase 3 core)
5. `feat(app,desktop): wire rename to hub, adopt admin-locked name` (Phase 3 hosts + UI strings)
6. `feat(messaging): PeerNameDirectory precedence and name refresh on both hosts` (Phase 4)
7. `docs: name-change ADR, protocol, backlog, handoff` (Phase 5)

Each commit builds and its own tests pass before the next.

---------------------------------------------------------------------------------------------------

## 7. TRIPLE CHECK protocol (mandatory before reporting any phase done)

Do all three passes and write the result of each pass in `logs/progress.md`.

**Pass 1 - Requirements trace.** For every numbered statement in section 2 and every acceptance criterion of
the phase, write the file:line or test name that proves it. A criterion with no proof is NOT done.

**Pass 2 - Adversarial edge-case pass.** For the phase, go through its "Edge cases" list line by line and, for
each, either point at the test that covers it or write one. Then add five edge cases of your own that this
document did not list (think: null/empty, concurrency, ordering, partial failure, old data, upgrade from the
previous app version, process death, offline, clock skew, huge input, unicode) and cover them. Specifically
try to break your own code: pass `""`, `"   "`, `"\u0000"`, a 200,000-char string, a name with a trailing
surrogate, the same name twice, a rename during a sync, a rename during enrolment.

**Pass 3 - Independent review.** Re-read your complete diff (`git diff <base>..HEAD`) as if reviewing a
stranger's change. Check: no duplicate cleaner left (`git grep -n "code >= 0x20"`), no direct writes bypassing
`DeviceNameService`, no ignored return values (`FlashResult`/`Boolean` from rename/put calls), no swallowed
exceptions (`runCatching` without logging), no `TODO`/stub left, no test weakened, every new public symbol has
KDoc, no new dependency, logs contain no full names or secrets. Then ask a second agent/model (if available) to
review the diff with only this document and the diff, and fix what they find. A reviewer's "looks fine" without
specific line references does not count.

Also required before "done": run the section 8 command set and paste real results (pass/fail counts) into
`logs/progress.md`. "Should pass" is not a result.

---------------------------------------------------------------------------------------------------

## 8. Acceptance criteria (a phase is done only when ALL of its items are true)

### Phase 1
- A1.1 `HubNames.clean` exists, is `public`, documented, and used by no code yet.
- A1.2 `HubNamesTest` passes on JVM and Android-host targets; includes every listed edge case and the 1,000-case
  property loop (never throws, <=128 code points, idempotent, no banned code points).
- A1.3 1,000,000-character input returns in well under 100 ms in the test (assert on a generous bound).
- A1.4 No new module dependency was added to `:core:hub-protocol` except if unavoidable and then documented.

### Phase 2
- A2.1 `PUT /api/v1/device/name` exists in `HubContract`, `docs/protocol-routes.txt`, `docs/protocol.md`, and
  `RouteTableContractTest` passes.
- A2.2 After a device rename: `hub_devices.name` and `dir_members.display_name` are equal AND the directory
  version increased by exactly one (test asserts both).
- A2.3 After an admin rename: same as A2.2, plus `name_locked_by_admin = 1`, plus the device route then returns
  409 `locked=true`.
- A2.4 Unchanged-name rename: HTTP 200, zero version bump, zero audit entries.
- A2.5 Reconcile heals a seeded drifted row exactly once and is idempotent; log line emitted.
- A2.6 Relay Hello no longer rewrites the stored name; presence still works; existing relay tests pass.
- A2.7 Rate limiting, auth, active-status, bounded body, locked and bad-input responses each have a test.
- A2.8 Two-thread race test passes 200 iterations with both tables equal at the end.
- A2.9 `:server:test` full run: 0 failures (record count). Any pre-existing flake is named, reproduced alone,
  and left unchanged.
- A2.10 Source-guard test proves no stray writers of the name columns.
- A2.11 Admin console Devices/People show the renamed value (Node console tests if a view changed; run
  `node --test` for the admin-ui if you touched JS; otherwise state "no JS changed").

### Phase 3
- A3.1 `EnterpriseHub` reads the name through a provider everywhere (`git grep -n "friendlyName" core/enterprise`
  shows no captured copy used after construction).
- A3.2 Renaming while online results in exactly one `PUT /device/name` with the cleaned name (FakeHub assertion).
- A3.3 Offline rename is persisted, survives re-creating `EnterpriseHub`, and flushes after reconnect.
- A3.4 Rapid double rename sends only the final value; an older in-flight response cannot overwrite it.
- A3.5 409 locked: local name becomes the Hub's, no retry loop, no echo back to the Hub (ping-pong test).
- A3.6 Old Hub (route missing): no error shown, no retry storm, local rename works.
- A3.7 Android and desktop both call the hook; both update LAN hello, advert and pairing-hello names without a
  restart (tests or, where impossible, `NAME-*` device checks recorded as TODO with exact steps).
- A3.8 Settings shows "Name set by your organisation" / "Will update when connected" strings from resources.
- A3.9 `:core:enterprise:jvmTest`, `:core:enterprise:testAndroidHostTest`, `:desktop:jvmTest`,
  `:app:testDebugUnitTest` pass; `:app:assembleDebug` and `:desktop:compileKotlinJvm` succeed.

### Phase 4
- A4.1 `git grep -n "getTrustedPeers()\["` in production code shows no remaining ad-hoc name lookups outside
  `PeerNameDirectory`.
- A4.2 `PeerNameDirectoryTest` table covers all six precedence levels and the Hub-vs-trust conflict.
- A4.3 Desktop refreshes trust/title/group-member names when a session reports a changed name (test), without a
  write when unchanged.
- A4.4 A directory sync batch with a renamed member updates trust store, direct title and group member rows once.
- A4.5 Inbound names (LAN hello, pairing hello, directory sync) are cleaned before storage and display.
- A4.6 Duplicate names get the 4-character suffix in People/Nearby/group member lists; unique names do not.
- A4.7 Notification and shortcut labels reflect a rename.
- A4.8 `:core:messaging:jvmTest`, `:core:messaging:testAndroidHostTest`, `:ui:chat:jvmTest`,
  `:ui:chat:testAndroidHostTest` pass.

### Phase 5
- A5.1 ADR added, protocol/security docs updated, backlog `NAME-01..10` added, progress/errors/handoff updated,
  CHANGELOG updated.
- A5.2 Final forced cross-module gate (same set as the Telegram branch: calling, messaging, transfer, theme,
  platform-shims, chat jvm + androidHost, desktop, app, enterprise, hub-protocol, server) passes, plus
  `:app:lintDebug` with 0 errors. Counts recorded.

### Global
- G1 No test deleted or weakened (list any updated test and why).
- G2 No TODO/FIXME/stub in new code.
- G3 Triple check (section 7) recorded for each phase.
- G4 Nothing pushed without the owner's instruction.

---------------------------------------------------------------------------------------------------

## 9. Evidence format (put in `logs/progress.md` per phase)

```
Phase N - <title> - <date>
Commits: <hashes>
Commands run: <exact gradle commands>
Results: <suites / tests / failures / skips per command>
Acceptance: A<N>.1 PASS (test X) ... (one line per criterion)
Triple check: pass1 <notes>; pass2 <5 extra edge cases + tests>; pass3 <reviewer + findings fixed>
Not verified: <anything not run, honestly>
```

---------------------------------------------------------------------------------------------------

## 10. Device / manual checks to add to `docs/testing/TEST-BACKLOG.md` (all `Status: TODO`)

| ID | Steps | Pass |
|----|-------|------|
| NAME-01 | Enrolled Android phone A: Settings -> rename to "Aurora". | Within 10 s Hub console Devices shows "Aurora"; People list shows "Aurora"; log has `PUT /device/name 200`. |
| NAME-02 | After NAME-01, on enrolled phone B (colleague, same Hub) open People and a chat/call screen with A. | B shows "Aurora" after at most one sync interval; no screen shows the old name. |
| NAME-03 | Desktop (enrolled): rename. | Hub, phone A, phone B show new name; desktop's own hello/Nearby entry on LAN shows it without restart. |
| NAME-04 | Put phone A in airplane mode, rename, reconnect. | Name reaches Hub after reconnect; no error toast; Hub audit shows one change. |
| NAME-05 | Admin renames A in the console. | Hub + directory + peers update; A shows "Name set by your organisation"; A's own rename attempt is refused with the notice; admin "Unlock name" lets A rename again. |
| NAME-06 | Paired-only (not ORG) peer renames on LAN. | Paired peer's chat title, group member rows, notification and call screen update at next session on BOTH Android and desktop. |
| NAME-07 | Rename to a hostile string (control chars, RTL override, 500 chars, emoji). | Stored/displayed name is cleaned and <=128 code points; never blank; no layout break. |
| NAME-08 | Two different devices named identically. | Lists show a 4-character disambiguator on both. |
| NAME-09 | Old Hub build (before this change) + new app. | Rename works locally; no error shown; no retry storm in log. |
| NAME-10 | Rename 5 times quickly. | Hub ends with the last name; peers converge; Hub log shows no more than a few PUTs. |

---------------------------------------------------------------------------------------------------

## 11. Open questions for the owner (ask before building the affected part)

- **Q1 Admin lock (D5).** Should an admin-set name be locked against self-rename? Plan assumes **yes**
  (with an "Unlock" action). If no, delete D5, A2.3's lock part, A3.5/A3.8's locked strings, NAME-05's lock part.
- **Q2 ZWJ emoji (D3).** Keep U+200D inside emoji sequences, or strip all zero-width chars? Plan assumes
  strip-all unless trivial to keep, recorded as a limitation.
- **Q3 Old clients.** Is it acceptable that pre-change clients can only be renamed on the Hub by an admin
  (section 5.3)? Plan assumes yes.

## 12. Known risks

- The two Hub writes (registry + directory) use different locks; a crash between them leaves drift until the
  next restart's heal pass (A2.5 covers it).
- `HubNames.clean` becoming stricter than historic names could alter an existing name on the next rename only
  (never retroactively), so existing data is untouched.
- Desktop engine file is ~3.2k lines and Android holder ~3.9k lines; make small, surgical edits and do not
  refactor them in this work (the structural clean-up is a separate roadmap item).
