# Cross-Department Relay Chat Fix Plan (re-enrolled device cannot be reached through the Hub)

Status (corrected 2026-12-18, review finding X-02): **PARTLY IMPLEMENTED.** In code: Phase 2 D2(a), a targeted single-peer refresh before reporting `KEY_CHANGED` (`DirectoryHubSealing.kt`), and Phase 3 D3, auto-accepting a sealing-key rotation bound to an anchored identity (commit `b0e66085`). Not confirmed: Phase 0 (the diagnosis has still not been checked against logs from the failing devices) and the remaining phases; check each against section 8 before calling it done. Written 2026-12-01 read-only from a code diagnosis.
The diagnosis has **not** been confirmed with logs from the failing devices, so Phase 0 confirms it before
anything else is built.
Audience: an implementing agent that may be a **less capable model**. Follow this file literally. Do not
skip a step, do not "simplify", do not mark anything done without its evidence (section 9).

Owner report (2026-12-01): *"On the relay I changed my phone to a different department by leaving the
organisation and accepting another invite. The desktop in the other department can't chat with me through
the relay."*

Related: `docs/plans/NAME-CHANGE-INTEGRATION.md` also fixes a stale view of a peer. If both plans are being
implemented, do this one first. It touches the same caches, and the name plan's Phase 4 should reuse the
refresh hook this plan adds (Phase 2 here).

---------------------------------------------------------------------------------------------------

## 0. Rules for the implementing agent (read first)

1. Read `AGENTS.md` sections 4, 6-10, 19 (security), 25 (bug-fix cycle), 28, 36. Every Gradle command goes
   through `tools\flash-gradle.cmd` (never `gradlew`). On this PC set `FLASH_JDK` first
   (`E:\AndroidDev\Gradle\jdks\jetbrains_s_r_o_-21-amd64-windows.2`).
2. **This is a security-sensitive area.** The sealing-key pin (`HubSealingPins`) and the "security key changed"
   confirmation (ERROR-1045/1046) exist to stop a hostile or compromised Hub from swapping a colleague's key.
   **You must not remove, bypass or weaken that protection.** Any change that would accept a new key without the
   user must meet the exact conditions in D3 (the owner said yes to Q1 on 2026-12-01).
3. **Work phase by phase, in order.** Phase 0 is mandatory and decides which later phases are needed. Do not
   start phase N+1 until phase N passes its acceptance criteria (section 8) and the triple check (section 7).
4. **Reproduce first, then fix (AGENTS.md §25).** Every fix phase starts with a test that fails on the current
   code for the reason this plan names. If you cannot make it fail, the diagnosis for that phase is wrong.
   Stop and record that; do not "fix" it anyway.
5. **Never weaken, delete or skip an existing test to get green.** If an existing test encodes behaviour this plan
   changes on purpose, update it, name it in the commit message, and say why in `logs/errors.md`.
6. **Never invent an API.** Every symbol named here was checked on 2026-12-01, but code moves. Open the file and
   confirm before editing. Note any difference in your progress log.
7. No wire-format change unless a phase names it. Old clients and old Hubs must keep working (section 5.3).
8. If you are stuck for more than two attempts on one problem, stop. Write it in `logs/errors.md` as
   `Status: OPEN` with the exact error text and what you tried, then report. Do not guess.
9. Record work per AGENTS.md: `logs/progress.md`, `logs/errors.md` (one ERROR-NNN for this bug, plus one per extra
   defect found), `docs/decisions.md` (ADR for D3 and D4), `docs/testing/TEST-BACKLOG.md` (`XDEPT-*`),
   `logs/handoff.md`.

---------------------------------------------------------------------------------------------------

## 1. Verified current behaviour (facts, with locations)

| # | Fact | Where |
|---|------|-------|
| F1 | Re-enrolment keeps the same `deviceId` and identity key (`crypto`). | `core/enterprise/.../EnterpriseHub.kt` `enroll()` ~434-451 |
| F2 | `unenrol()` always calls `sealingKeys?.forget(tellHub = false)` (~481). Leaving therefore deletes the phone's sealing key, and re-enrolling publishes a **new** one. `enroll()` itself forgets only when the root fingerprint differs (~440). | `EnterpriseHub.kt` ~458-487 |
| F3 | `enroll()` and `unenrol()` call `peers.invalidate()` on the **re-enrolling device only**. Nothing tells the other devices. | `EnterpriseHub.kt` ~446, ~484 |
| F4 | `HubPeerDirectory.lookup()` returns a cached member without refetching while the listing is younger than `DEFAULT_TTL_MS` = **10 minutes**. A cached row can hold the old sealing key and old department. | `core/enterprise/.../HubPeerDirectory.kt` ~50-60, ~120 |
| F5 | Refresh lists **only the desktop's own department** (`fetchDepartmentMembers(url, dept)`). Other departments are found only by `lookupByKnownIdLocked` -> `lookupPerson`. | `HubPeerDirectory.kt` ~76-117 |
| F6 | The first sealing key seen for a colleague is pinned. A different key gives `HubSealingStatus.KEY_CHANGED`, and an unconfirmed change keeps holding even when the directory returns nothing. | `core/messaging/.../hub/DirectoryHubSealing.kt` ~66-73 |
| F7 | `HubChatBridge.canCarry()` returns false and sets `HubWaitReason.KEY_CHANGED` for that status. The message stays queued until `confirmKeyChange()`. | `core/messaging/.../hub/HubChatBridge.kt` ~299-345 |
| F8 | `canSignal()` requires `standing == MEMBER`. If the directory cannot see the peer, standing is `UNKNOWN` and nothing is carried. | `HubChatBridge.kt` ~353-354 |
| F9 | Inbound: a sender that is neither paired nor a directory MEMBER is rejected with "sender is neither paired nor in the organisation directory". | `HubChatBridge.kt` ~579-584 |
| F10 | The server hides members of a hidden department (privacy option C) from people outside it. | `server/.../directory/OrganizationDirectory.kt` ~166-170 (`DirectoryVisibility.canSeeDepartment`), `DirectoryRoutes.kt` ~175, ~277-290 |
| F11 | The relay router has no department rule for chat frames. The only department check found is in announcement fan-out. | `server/.../relay/RelayFrameRouter.kt` ~1020 |
| F12 | `DirectoryHubSealing.seal()` seals to whatever key `lookup()` returns. With a stale row this is the old key, which the phone can no longer open (`open()` uses its own new key). | `DirectoryHubSealing.kt` ~95-108 |
| F13 | Not verified: whether the live relay session picks up the new department after re-enrolment, and whether `OrgDirectorySync` on the desktop keeps an old row or tombstone for the same device id. Phase 0 checks both. | `RelayFrameRouter.kt` `kick*` ~919-959; `core/enterprise/.../OrgDirectorySync.kt` |

Re-verify each row before relying on it (rule 6).

---------------------------------------------------------------------------------------------------

## 2. Target behaviour (the contract)

Device P (phone) leaves the organisation and re-enrols, landing in department B. Device D (desktop) is in
department A of the same Hub. Then:

1. **Reachability.** Within **60 seconds** of P's re-enrolment, D can send text to P through the relay and P
   can send to D, provided P's department is not hidden from D (rule 5 covers that case).
2. **No silent wait.** If a message from D to P cannot go, D's chat shows a specific reason. "Waiting" with no
   reason is a failure of this plan. The reasons are:
   - security key changed (confirm);
   - colleague not visible in the directory;
   - Hub unavailable;
   - recipient not enrolled.
3. **Key safety is kept.** A sealing key that changed is accepted without the user only under D3. In every other
   case the existing confirmation is required. A Hub can never make D seal to a key P did not sign with its pinned
   identity key.
4. **No sending to a dead key.** D never seals to a key P has discarded once fresh data is available. A seal that P
   cannot open triggers one refresh and a resend, not a permanent loss.
5. **Hidden departments (owner decision 2026-12-01).** A member of a hidden department cannot be contacted through
   the Hub from outside that department, unless that department's head has switched on "Members can be contacted
   from other departments" (D7). While contact is closed, D shows "This colleague can't be reached through the Hub.
   Their department may be hidden or closed to other departments." It never shows a silent wait. Once the head
   switches contact on, item 1 applies.
6. **Both directions** behave the same, and so do Android and desktop (both run `:core:messaging` /
   `:core:enterprise`).
7. Queued messages from before the re-enrolment are delivered once the path is open, exactly once, in order.

Out of scope (do NOT build): group sealed-key redistribution (`GROUP_KEY_DIST_V1`) beyond what Phase 4 checks,
a new transport, changes to directory privacy semantics beyond Q2's answer, UI redesign.

---------------------------------------------------------------------------------------------------

## 3. Design decisions

D1. **Targeted refresh, not a shorter TTL.** Do not lower `DEFAULT_TTL_MS` globally (cost and Hub load). Add a
    per-id refresh: `HubPeerDirectory.refresh(deviceId)` drops that id's cached row and does one `lookupPerson`
    (or a listing refresh for the same department). It obeys a **per-id** minimum interval (suggest 10 s) so a
    loop cannot hammer the Hub.
D2. **When to refresh one id** (all paths call D1):
    - (a) before returning `KEY_CHANGED`, refetch once and re-check the pin, so a stale row is never reported as
      a key change;
    - (b) when `open()` of a message from that sender fails, refresh the sender;
    - (c) when the recipient signals that it could not open our envelope (if such a negative acknowledgement exists
      on the hub path; check `hub.ack` kinds in `HubChatBridge`/`docs/protocol.md`; if none exists, D2(c) is skipped
      and recorded, **no new wire frame in this plan**);
    - (d) when a directory sync batch or relay presence shows the id with a changed key fingerprint, department or
      status;
    - (e) when a send has been queued with no reason change for more than 2 minutes (one refresh, then wait).
D3. **Auto-accept a changed sealing key only when ALL of these hold** (owner decision Q1, ANSWERED **yes** 2026-12-01):
    1. The identity key of P is **anchored outside the Hub's say-so**: either (i) D is paired with P and the
       identity fingerprint matches the pairing record (`pairedIdentityFingerprint`), or (ii) P's identity is
       covered by a verified `OrgMemberStatement` from the organisation root that D already trusts
       (`OrgPeerResolver` / org snapshot).
    2. The new sealing key's binding signature verifies against that **same, unchanged** identity key (the
       existing `verifiedSealingKey` check).
    3. The pin entry's old key and new key are both bound to that same identity key.
    If any condition fails, behaviour stays exactly as today (`KEY_CHANGED`, user confirms). When auto-accepted, D
    records the new fingerprint in the pin store, writes a probe `hub.sealing.rotated auto=true`, and shows a quiet,
    non-blocking system line in the chat: "<name>'s security key was updated." Rationale: a Hub that serves both
    identity and sealing key could swap both, so the identity must be anchored by pairing or by the org root, not by
    the Hub directory alone.
D4. **Leaving deletes the sealing key; re-enrolling makes a new one** (owner decision Q3, ANSWERED **no** on
    2026-12-01). Keep `unenrol()`'s `sealingKeys?.forget(tellHub = false)` exactly as it is. Do **not** build key
    reuse across re-enrolment: D3 makes the rotation painless, and "leaving deletes local keys" stays guaranteed. A
    test must prove that `unenrol()` still forgets the key (name it `unenrolStillForgetsSealingKey`).
D5. **Hub-side nudge.** When a device re-enrols with an existing `deviceId`, the server must bump the directory
    version for that member (so peers' delta sync sees the new key and department), and must kick any relay session
    still running under the old principal (reuse the existing `kick` path). Verify both in Phase 0; implement only
    the missing part.
D6. **Every wait reason is visible.** Add `HubWaitReason.NOT_VISIBLE` (peer standing `UNKNOWN` while the Hub is
    reachable), mapped to the sentence in section 2.5 through the existing waiting-reason-to-text path. Do not add a
    new UI component; reuse the chat banner/status line that shows `KEY_CHANGED` today.
D7. **Hidden departments are closed to outsiders unless their head opens them (owner decision 2026-12-01).** Each
    department gets the setting "Members can be contacted from other departments" (default **off**). It matters only
    while the department is hidden. Only organisation admins and that department's own heads can change it. The
    **Hub** enforces it on every Hub path: lookup, sealing-key lookup, relay chat, call signalling, file tickets and
    mailbox. A client-only check is not enough, because a client that cached the key could bypass it. A refusal looks
    exactly like "not found", so it never reveals that a hidden member exists. Hub-linked groups and LAN pairing are
    outside this rule (Q2a, Q2b).

---------------------------------------------------------------------------------------------------

## 4. Phases

### Phase 0 - Confirm the cause (mandatory, mostly reading and tests, no product change)

Goal: prove which of the candidate causes the owner hit, using tests that reproduce it, plus the owner's logs if
available.

Evidence already in hand (owner's desktop log, 2026-12-01; phone `adb2d87d` is paired with the desktop):
- While the LAN dials to the phone timed out, message `0c7760ed` logged `chat.path ... path=none` seven times.
  Over the same period `hub.online result=read count=3` showed the relay was up, and `radio.path ...
  result=not_reachable` ruled out radio. The Hub was never tried, so `HubChatBridge.canCarry` returned false. The
  log has **no line saying why**, so it cannot tell `KEY_CHANGED` from standing `UNKNOWN`.
- A file to the same phone logged `hubfile.send.claimed ... outcome=refused`, then `hubfile.ticket.dropped
  reason=failed` ten times.
- `org.snapshot.applied ... version=23 membersCount=0` with `fullResync=false` is a delta with no changes. On its
  own it proves nothing.
- As soon as the phone appeared on the LAN (`192.168.0.215`), the same message went `path=lan`.
- Conclusion: the Hub path refused the phone, and the reason is not logged. Step 1a adds the missing log line.

1a. Add **one** diagnostic probe. This is the only product edit allowed in Phase 0. Whenever `canCarry` returns
    false for a 1:1 peer, log `hub.carry peer=<8 chars> result=refused reason=<HubWaitReason | STANDING_UNKNOWN |
    STANDING_UNAVAILABLE | NOT_USABLE>`.
    - Log it at most once per peer per change of reason, so a retry loop does not repeat the line.
    - Include no message content.
    - Register it in `docs/testing/PROBES.md`.
    - Ask the owner to rerun the scenario with this build and paste the `hub.carry` lines from both devices.

Steps
1. Ask the owner for logs from one failing attempt (or read them if already attached). Probes to collect, from both
   devices, using `docs/testing/PROBES.md` names: `chat.path` (look for `none`, `hub`, `hub_mailbox`), `hub.ack`,
   `hub.online`, `org.snapshot.applied`, `org.pin.replaced`, `org.lease.expired`, any "sender is neither paired nor
   in the organisation directory" line, and the waiting reason in the desktop chat. If logs are unavailable, write
   that down and continue with tests. Do not block.
2. Write **reproduction tests** in `core/messaging` (jvmTest, using the existing hub fakes; find them with
   `git grep -n "class Fake.*Hub\|FakeHubDirectory\|FakeHubSealing" -- '*.kt'`) for each scenario. Each must fail on
   today's code **for the stated reason**:
   - R1 stale cache: D has cached P with key K1 less than 10 minutes ago, P re-enrols with K2, and D sends. Today D
     seals to K1, or reports `KEY_CHANGED` after the cache expires. Assert what happens and record it.
   - R2 key rotation: D has pinned K1 (not paired, ORG-verified identity), P's directory row now has K2 signed by
     the same identity. Today: `KEY_CHANGED`, message held.
   - R3 hidden department: P's department is hidden from D. Today: standing `UNKNOWN`, `canCarry` false, waiting
     reason null/old, no user-facing reason.
   - R4 inbound reject: P sends to D while D cannot see P. Today: rejected with the "neither paired" reason.
3. Server checks in `:server` tests (model on `E2eSealingKeyContractTest` and the enrolment e2e tests):
   - S1: re-enrolment with an existing device id bumps that member's directory version and updates
     `department_id` and the sealing key served.
   - S2: a relay session open under the old principal is kicked or refreshed on re-enrolment.
   - S3: `lookupPerson` for a device in a hidden department from another department: record exactly what it
     returns today.
4. Client `OrgDirectorySync` check C1: a re-enrolled same device id with a new department replaces the old row and
   leaves no stale tombstone that blocks it. Write the test; record the result.
5. Write the findings into `logs/progress.md` and `logs/errors.md` (ERROR-NNN, `Status: OPEN`) with a table:
   scenario -> reproduced yes/no -> evidence. **Only the reproduced causes get fixed in the later phases.**
   Tests for causes that did not reproduce stay in the suite as regression guards, named `...Guard`.

Acceptance: section 8, A0.*.

### Phase 1 - Server: make a re-enrolment visible to peers (only parts S1/S2 showed missing)

Steps
1. If S1 failed: in the enrolment path (`IdentityStore.enroll` -> `HubServices.applyToDirectory` -> 
   `OrganizationDirectory.applyEnrollment`), make sure a re-enrolment with an existing `deviceId` re-registers the
   member with the new department and bumps the version **even when the row already exists**. Look closely at the
   startup reconcile at `HubServices.kt` ~609 (`if (directory.getDepartmentMember(device.deviceId) != null) continue`)
   and at `applyEnrollment` for an early return on existing rows.
2. If the old department's admin list or group memberships still include the device, remove them the same way the
   admin "move device" path does (`AdminApi.kt` ~477-490: `removeFromAdmins`, `bearerTokens.revokeDevice`,
   `router.kick`). Reuse that code by extracting a shared function; do not copy it.
3. If S2 failed: kick the old relay session on re-enrolment (`router.kick(deviceId, "re_enrolled")`).
4. The served sealing key: confirm the old key is removed on unenrol (`SealingKeyRoutes` DELETE and the Hub-side
   drop on removal) and the new one is served after re-publish. Fix only if Phase 0 showed otherwise.

Edge cases: re-enrol into the **same** department (must still bump the version, because the key changed);
re-enrol twice quickly; re-enrol while the old relay session is mid-delivery (no lost or duplicated mailbox items);
invite with auto-join groups for the new department; the old department was the device's admin department; the Hub
restarts between unenrol and re-enrol.

Tests: `ReEnrolmentDirectoryTest` (version bump, department, key served, old admin/group rows gone), the relay kick
test, idempotency (second identical re-enrolment changes nothing visible except `version` once), existing
`OrganizationDirectorySyncTest` and `E2eSealingKeyContractTest` unchanged and green.

### Phase 2 - Client: targeted refresh (D1, D2)

Steps
1. `HubPeerDirectory`: add `suspend fun refresh(deviceId: String): EnterpriseDirectoryMember?` with the per-id
   minimum interval (a `Map<String, Long>` of last attempts guarded by the existing `lock`). It must replace or remove
   the cached row for that id, never the whole cache.
2. `DirectoryHubSealing.statusFor` / `sealingStatus`: before returning `KEY_CHANGED`, call `refresh(id)` once and
   re-evaluate (D2a). Make sure `seal()` uses the refreshed row.
3. `DirectoryHubSealing.open` failure path and `HubChatBridge.process` open-failure branch: refresh the sender
   (D2b). Do not spin: one refresh per sender per interval.
4. D2(d): wire `OrgDirectorySync` (or the hub presence feed, whichever reports member changes) to call
   `peers.refresh(id)` for changed ids. If the name-change plan's `onDisplayNameChanged` hook already exists, extend
   the same hook to "member changed" rather than adding a second one.
5. D2(e): in the bridge's retry/wait loop, one refresh after a message has waited 2 minutes with an unchanged reason.

Edge cases: refresh fails (network): keep the old row, standing stays as it was, no crash, retry next interval;
refresh returns null (peer removed): standing becomes `UNKNOWN`, the reason becomes `NOT_VISIBLE` or "not enrolled";
100 queued messages to the same peer cause **one** refresh, not 100; concurrent `lookup` and `refresh` (mutex, no
deadlock: `refresh` must not call `lookup` while holding the lock); clock jumps backwards (interval check uses the
injected clock; a negative delta means "allow").

Tests: R1 now passes; a refresh-storm test (100 sends -> 1 `lookupPerson` call); a failure-keeps-old-row test; a
removed-peer test; the deadlock test (run `lookup` and `refresh` from 50 coroutines, finish within a bound).

### Phase 3 - Client: safe automatic key rotation (D3; Q1 answered yes)

Steps
1. In `DirectoryHubSealing`, when the pin verdict is `CHANGED`, evaluate the D3 conditions in a **pure function**
   `HubSealingRotationPolicy.mayAutoAccept(...)` that takes plain values (identity key bytes, paired fingerprint or
   null, org-statement-verified flag, old and new binding verification results). Unit-test it as a truth table.
2. If it returns true, update the pin to the new fingerprint (`HubSealingPins` API; add `rotate(id, old, new)` if no
   suitable method exists), emit `hub.sealing.rotated auto=true`, and add the quiet system line to the conversation
   through the existing system-message path (find how `KEY_CHANGED` confirmation lines are produced; reuse it).
3. If false, behaviour is byte-for-byte today's.
4. Record the decision as an ADR and add a `docs/security.md` threat row: "Hub swaps a colleague's sealing key",
   with the mitigations (pin, identity anchoring by pairing or org root, user confirmation otherwise).

Edge cases (each one needs a test):
- the identity is anchored only by the Hub directory (no pairing, no org statement): **must not** auto-accept;
- the identity key itself changed: `IDENTITY_MISMATCH` path unchanged;
- the new key's signature is invalid: refused, message held, no pin change;
- the old pin was already in an unconfirmed `CHANGED` state from an earlier, unrelated change: decide and document;
  recommended: auto-accept only if the new key satisfies D3, and clear the pending state;
- two rotations in a row (K1 -> K2 -> K3);
- the org statement is expired (`org.lease.expired`) or the clock is wrong: treat as not anchored;
- the paired fingerprint exists but differs: `IDENTITY_MISMATCH`, never auto-accept.

Tests: `HubSealingRotationPolicyTest` (full truth table), R2 now passes for an anchored identity and still holds
for an unanchored one, the system line appears once, and the probe is emitted.

### Phase 4 - Visibility and reasons (D6, Q2)

Steps
1. Add `HubWaitReason.NOT_VISIBLE`. In `canSignal`/`canCarry`, when the Hub is usable but standing is `UNKNOWN`, set
   it. Map it to the user sentence in section 2.5 wherever waiting reasons become text (find the mapping by
   `git grep -n "HubWaitReason.KEY_CHANGED ->" -- '*.kt'`). Strings go in resources, on both hosts.
2. Contact with hidden departments is Phase 4A (D7). In this phase, make sure `NOT_VISIBLE` and its sentence cover
   both "the lookup found nothing" and "the Hub refused the frame". Phase 4A's refusal maps to the same reason.
3. Inbound (F9): when a message is rejected because the sender is unknown, emit a probe
   `hub.inbound.rejected reason=unknown_sender` (no content, 8-char id) so it is diagnosable. Behaviour unchanged.
4. Group check (fixes **ERROR-1096**, already confirmed in code by the 2026-12-01 log review):
   - **The defect.** `DirectoryHubSealing.statusFor` (~66-80) returns `NOT_PUBLISHED` when the directory lookup returns
     null, including for a member this device simply cannot see. `HubGroupE2eeCoordinator` (~147-176) then marks the
     whole group `LEGACY_MEMBERS_PRESENT`, and `HubChatBridge.sendGroup` (~414-443) blocks every hub group send. The
     user is wrongly told an older app is to blame. In the owner's log this repeated about 14 times for `data-group`.
   - **The fix.**
     - (a) Give "not visible" its own sealing status (`NOT_VISIBLE`), separate from `NOT_PUBLISHED`, with its own
       sentence.
     - (b) Groups are exempt from the hidden-department rule (Q2b). The Hub must therefore serve a member's sealing key
       to a requester who shares a hub-linked group with that member, even when the member is in a hidden, closed
       department (Phase 4A step 4 implements this exception).
     - (c) If a member is still not visible after one targeted refresh (Phase 2), skip only that member for hub
       delivery and show "<n> members can't be reached through the Hub". Do not block the whole group, and never
       label the member as "legacy".
     - (d) Check that the group `Blocked` branch's `setWaiting` does not overwrite a 1:1 waiting reason.
   - **The regression.** Hub-linked group traffic between P and D must still work after P's move, when both are in the
     group (`GROUP_SEALED_V1`). If it fails for a reason other than the one above, record ERROR-NNN and stop for a
     decision; do not redesign group keys here.

Tests:
- R3 shows the new reason.
- A strings test on both hosts.
- The probe test.
- One member's lookup returns null: the group status is `NOT_VISIBLE` (not LEGACY), the other members still receive,
  and the user sees the "can't be reached" sentence.
- A hidden, closed member who shares a hub-linked group still gets the sealed group message (with Phase 4A).
- `setWaiting` isolation between group and 1:1.
- The group regression test.

### Phase 4A - Department-head switch for contact with a hidden department (D7)

Goal: enforce the owner's rule on every Hub path, with one switch per hidden department.

Steps
1. Read before writing code, and record file:line for each in the progress log:
   - how hidden departments (privacy option C) are stored and checked: `DirectoryVisibility`,
     `OrganizationDirectory.kt` ~166-170, `DirectoryRoutes.kt`;
   - how department heads sign in and what they may change: ADR-133..138,
     `docs/plans/FLASH-HUB-INTEGRATION-ROADMAP.md`, and the console's department views;
   - how the relay router learns a frame's sender and recipient: `RelayFrameRouter.kt`;
   - how the mailbox and 1:1 hub files authorise a recipient.
2. Server data: add the department setting `externalContact` (boolean, default **false**) through a new directory
   migration; check which number is next free.
   - It only has an effect while the department is hidden. A visible department behaves as today, whatever the value.
   - Expose it in the department DTO the console uses.
3. Server permission: only organisation admins and that department's own heads may change the setting.
   - A head of another department gets 403.
   - Every change writes an audit line with the department id, the old value, the new value and the actor.
4. Server enforcement: write one shared predicate, `ContactPolicy.mayContact(senderDevice, recipientDevice): Boolean`.
   - It is pure, over a cached snapshot of device-to-department and the department flags, and that snapshot is
     invalidated on every directory change.
   - It returns false only when all three hold: the devices are in different departments, one of them is in a hidden
     department, and that department's `externalContact` is false. Otherwise it returns true.
   - Use it in `lookupPerson` and in the sealing-key lookup. On refusal, answer exactly as for "not found".
   - Use it in the relay router for 1:1 chat, call signalling and hub-file tickets. On refusal, return the code the
     router already uses for an unknown recipient. If none fits, add a code, but only after checking how old clients
     handle an unknown code; record what you found.
   - Use it for mailbox deposit, and for 1:1 hub-file upload and download authorisation.
   - Do not use it for hub-linked group traffic (Q2b) or for announcements.
   - Exception for the sealing-key lookup: if the requester and the target share a hub-linked group, return the
     target's sealing key even when contact is closed, so group sealing works (Q2b, ERROR-1096). Return only the
     key and the identity binding, never the department or other profile fields.
   - Mailbox items stored before the switch is turned off are still delivered, because they were allowed when sent.
5. Console: show a switch in the department's settings, visible only to admins and that department's heads, and only
   while the department is hidden.
   - Label: "Members can be contacted from other departments".
   - Help text: "Applies to messages, calls and files through the Hub. Paired devices on the same network can still
     talk directly."
   - Build the DOM with `textContent` only, put the strings in `strings/en.js`, and add a Node test in the style of
     `announcements.test.mjs`.
6. Client: map a refused lookup and a refused relay frame to `NOT_VISIBLE` (Phase 4) with the sentence in section
   2.5. When the switch turns on, the next targeted refresh (Phase 2) makes the peer reachable without a restart.
7. LAN: write a test that checks whether an outsider's org snapshot lets ORG-tier LAN chat reach a member of a
   hidden, closed department without pairing. If it does, record an ERROR-NNN and stop for the owner. Explicit
   pairing stays allowed (Q2a).

Edge cases (each needs a test):
- The department is made visible while the switch is off: contact opens, because the rule only applies to hidden
  departments.
- The department is hidden again: the stored switch value applies again.
- The device moves out of the hidden department: the rule follows the new department at once (Phase 1's version
  bump).
- Both devices are in the same hidden department: always allowed.
- A head toggles the switch twice quickly: the last write wins, and there are two audit lines.
- The sender still has a cached sealing key after the switch turns off: the router refusal still blocks it.
- A call is in progress when the switch turns off: let it finish, and record that choice.
- An old client gets a refusal: no new reason is shown, but there is no crash and no endless retry. Prove it with a
  test against the codec.

Tests:
- `ContactPolicyTest`: a truth table of same/different department x hidden/visible x switch on/off, in both
  directions.
- `DepartmentExternalContactRoutesTest`: an admin succeeds, the department's own head succeeds, another head gets
  403, and each change writes an audit line.
- Router refusal tests for chat, call and file-ticket frames.
- `lookupPerson` returns "not found" when contact is closed and returns the member when it is open.
- Mailbox deposit refusal.
- The migration test.
- The console Node test.
- The client maps both refusals to `NOT_VISIBLE`.

### Phase 5 - Documentation, backlog, release notes

`docs/protocol.md` (if Phase 1 or 4 changed Hub behaviour), `docs/decisions.md` ADR (D1-D6, with rejected
alternatives: shorter global TTL, removing the pin, keeping keys by default), `docs/security.md` threat row,
`docs/testing/PROBES.md` (new probes), `docs/testing/TEST-BACKLOG.md` (`XDEPT-01..10`), `logs/progress.md`,
`logs/errors.md` (close the ERROR as RESOLVED only after `XDEPT-01` passes on devices, otherwise leave OPEN with
"fixed in code"), `logs/handoff.md`, `CHANGELOG.md` Unreleased.

---------------------------------------------------------------------------------------------------

## 5. Cross-cutting requirements

### 5.1 Security (non-negotiable)
- No path may seal to a key that is not bound by a signature to P's identity key.
- Auto-accept only under D3. A test must prove an unanchored identity is never auto-accepted.
- No full names, keys or message content in logs or probes; ids truncated to 8 characters, fingerprints to 16.
- Refresh must not become a way to probe hidden departments (the per-id limit applies, and results follow the
  server's visibility rules).

### 5.2 Concurrency
- All cache mutation happens under `HubPeerDirectory.lock`. `refresh` never calls a function that takes the same lock.
- The pin update and the system line are written once even if two sends race on the same `KEY_CHANGED`.

### 5.3 Compatibility
| Hub | Client | Expected |
|-----|--------|----------|
| new | old | Old desktop still sees `KEY_CHANGED` and needs a manual confirm; directory version bump helps it after its TTL. |
| old | new | Refresh and auto-rotation work (client only); Phase 1 server fixes are absent, so a re-enrolled peer may take up to the old TTL to appear; no errors. |
| new | new | Full behaviour. |

### 5.4 Performance
- At most one `lookupPerson` per peer per 10 s, and one listing refresh per 30 s (existing `minRefreshMs`).
- No new polling loop. D2(e) piggybacks on the existing retry tick.

---------------------------------------------------------------------------------------------------

## 6. Implementation order and commits

1. `test(hub): reproduce cross-department re-enrolment failures` (Phase 0, tests only, failing ones marked with
   the expected-failure pattern the repo already uses, or committed together with their fix if the repo has none:
   check before choosing)
2. `fix(server): re-enrolment bumps directory version, moves department and kicks the old relay session` (Phase 1)
3. `fix(enterprise,messaging): targeted peer refresh before reporting a key change or failing to open` (Phase 2)
4. `feat(messaging): auto-accept a sealing-key rotation bound to an anchored identity` (Phase 3)
5. `feat(messaging): name the not-visible wait reason; diagnose unknown-sender rejects` (Phase 4)
6. `feat(server,admin,messaging): department heads can open a hidden department to other departments` (Phase 4A)
7. `docs: cross-department relay fix ADR, security, probes, backlog, handoff` (Phase 5)

Each commit builds and its tests pass before the next.

---------------------------------------------------------------------------------------------------

## 7. TRIPLE CHECK protocol (mandatory before reporting any phase done)

Write the result of each pass in `logs/progress.md`.

**Pass 1 - Requirements trace.** For every numbered statement in section 2, every decision D1-D6 the phase
touches, and every acceptance criterion of the phase, write the test name or file:line that proves it. No proof
means not done.

**Pass 2 - Adversarial pass.** Go through the phase's edge-case list line by line: point at the covering test or
write one. Then add **five more** of your own and cover them. Think about:
- hostile Hub (serves a different key, serves a different identity, drops the row, replays an old row);
- ordering (re-enrol while a message is in flight; directory update arrives before the relay reconnects);
- partial failure (refresh times out half-way; the server crashes between the registry and directory writes);
- old data (a pin from two re-enrolments ago; a queued message from before the move);
- scale (200 peers all rotating at once after a Hub restore);
- clock skew and process death between pin update and system line.

**Pass 3 - Independent review.** Re-read the complete diff (`git diff <base>..HEAD`) as a stranger's change.
Check:
- every new `refresh`/`lookup` call is rate-limited;
- no `runCatching` swallows an error without a probe or log;
- no return value ignored (`Boolean`/`FlashResult` from `confirm`, `rotate`, `refresh`);
- no TODO, FIXME or stubs;
- every new public symbol has KDoc;
- no test weakened;
- `HubSealingPins` is never bypassed.

Then ask a second agent or model to review the diff with only this document and the diff, and fix what it finds.
A reviewer's "looks fine" without line references does not count.

Before "done": run the section 8 command set and paste real pass/fail counts into `logs/progress.md`. "Should
pass" is not a result.

---------------------------------------------------------------------------------------------------

## 8. Acceptance criteria (a phase is done only when ALL of its items are true)

### Phase 0
- A0.1 R1-R4, S1-S3 and C1 exist as tests. Each one's outcome on the unmodified code is recorded (reproduced or not)
  with evidence.
- A0.2 An ERROR-NNN entry lists the confirmed cause(s) and the not-reproduced ones.
- A0.3 Owner logs were analysed, or their absence was recorded.
- A0.4 No product behaviour changed in Phase 0. The only product edit is the `hub.carry` probe; a test proves it
  logs once per reason change and carries no content.

### Phase 1
- A1.1 A re-enrolment with an existing device id bumps that member's directory version exactly once and serves the
  new department and the new sealing key (test).
- A1.2 The old relay session is closed or refreshed (test).
- A1.3 The old department's admin/group rows no longer include the device, via the shared move function (test).
- A1.4 The startup reconcile handles an existing row correctly (test).
- A1.5 `:server:test` passes with 0 failures (count recorded); any pre-existing flake is named and left unchanged.

### Phase 2
- A2.1 R1 passes: after a re-enrolment, D's next send seals to the new key within one refresh, without waiting for
  the 10-minute TTL.
- A2.2 100 queued sends cause at most 1 `lookupPerson` call in the interval (test counts calls).
- A2.3 A failing refresh keeps the old row and does not throw (test).
- A2.4 A concurrency test of `lookup` + `refresh` from 50 coroutines finishes within its bound (no deadlock).
- A2.5 An open failure from a sender triggers exactly one refresh of that sender (test).
- A2.6 `:core:enterprise:jvmTest`, `:core:enterprise:testAndroidHostTest`, `:core:messaging:jvmTest`,
  `:core:messaging:testAndroidHostTest` pass.

### Phase 3
- A3.1 The `HubSealingRotationPolicyTest` truth table covers every combination of: paired-match /
  paired-mismatch / no-pairing x org-verified / not x signature valid / invalid. Only the D3 rows return true.
- A3.2 An unanchored identity with a valid new signature is **not** auto-accepted (dedicated test, named
  `unanchoredIdentityNeverAutoAccepts`).
- A3.3 For an anchored identity the message goes out with no user action, the pin holds the new fingerprint, the
  system line appears once, and the probe is emitted.
- A3.4 ADR and the `docs/security.md` row exist.
- A3.5 `unenrolStillForgetsSealingKey` passes: leaving still deletes the local sealing key (D4).

### Phase 4
- A4.1 `NOT_VISIBLE` is set and shown with the agreed sentence on Android and desktop (tests).
- A4.2 `NOT_VISIBLE` covers both a lookup that finds nothing and a refusal by the Hub (test).
- A4.3 The unknown-sender probe exists and carries no content.
- A4.4 ERROR-1096 is fixed: an invisible member gives `NOT_VISIBLE`, not LEGACY; the rest of the group still
  receives; the regression test passes (tests). Close ERROR-1096 only after the device check XDEPT-07.

### Phase 4A
- A4A.1 `ContactPolicyTest` covers every combination, in both directions.
- A4A.2 Only admins and that department's own heads can change the switch, and every change is audited (test).
- A4A.3 With the switch off, outsiders are refused on every Hub path: lookup, sealing-key lookup, relay chat, call
  signalling, file tickets and mailbox deposit. The lookup answer cannot be told apart from "not found" (tests).
- A4A.4 With the switch on, D reaches P without either app restarting (test through Phase 2's refresh).
- A4A.5 Hub-linked group traffic is unaffected (Q2b) (test).
- A4A.6 The console switch appears only for hidden departments and only to permitted users (Node test).
- A4A.7 What an old client does on a refusal is recorded and tested: no crash and no retry storm.
- A4A.8 The ORG-tier LAN check in step 7 is done, and its result is recorded.

### Phase 5
- A5.1 ADR, security row, probes doc, backlog `XDEPT-01..10`, progress, errors, handoff and CHANGELOG are updated.
- A5.2 Final forced gate: `:server:test`, `:core:hub-protocol:allTests` (or its jvm/android test tasks),
  `:core:enterprise` and `:core:messaging` jvm + androidHost, `:desktop:jvmTest`, `:app:testDebugUnitTest`,
  `:app:assembleDebug`, `:desktop:compileKotlinJvm`, `:app:lintDebug` with 0 errors. Counts recorded.

### Global
- G1 No test deleted or weakened; any changed test is listed with the reason.
- G2 No TODO/FIXME/stub in new code.
- G3 The triple check is recorded for each phase.
- G4 `HubSealingPins` protections are intact (pass 3 confirms).
- G5 Nothing pushed without the owner's instruction.

---------------------------------------------------------------------------------------------------

## 9. Evidence format (in `logs/progress.md`, per phase)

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

## 10. Device checks for `docs/testing/TEST-BACKLOG.md` (all `Status: TODO`)

| ID | Steps | Pass |
|----|-------|------|
| XDEPT-01 | Phone P and desktop D enrolled in departments A and A; chat works. P leaves, re-enrols into B via invite. Within 60 s, D sends to P and P sends to D, LAN disconnected (relay only). | Both messages arrive. `chat.path path=hub` on the sender. No manual step needed if P and D are paired or ORG-anchored (D3). |
| XDEPT-02 | Same as 01, but P and D have never paired and D has no org statement for P. | D shows "security key changed, confirm". After confirming, the message goes. |
| XDEPT-03 | P's new department B is hidden, and B's head has NOT enabled outside contact. | D shows the "can't be reached through the Hub" sentence, not a silent wait. Nothing is delivered through the Hub in either direction. |
| XDEPT-04 | D sends 10 messages to P while P is re-enrolling. | All 10 arrive once, in order, after the move. |
| XDEPT-05 | P re-enrols back into A. | Same as 01; no stale "B" anywhere on D. |
| XDEPT-06 | Hub restart between P's unenrol and re-enrol. | Same as 01. |
| XDEPT-07 | Hub-linked group containing P and D, after P's move. | Group messages flow both ways. |
| XDEPT-08 | Check the Hub admin console after the move. | P is listed under B only, in Devices and People. |
| XDEPT-09 | B's head switches on "Members can be contacted from other departments" in the console. | Within 60 s, D and P chat both ways through the relay, with no restart. |
| XDEPT-10 | A head of department A tries to change B's switch. | Refused; B's setting is unchanged; the audit log shows no change. |

---------------------------------------------------------------------------------------------------

## 11. Owner questions (all answered 2026-12-01; do not re-ask)

- **Q1 (ANSWERED yes, 2026-12-01).** The app accepts a colleague's new security key without asking, but **only**
  when that colleague's identity is anchored by pairing or by the organisation's signed statement, and the new key is
  signed by that same identity (D3, Phase 3). In every other case the user still confirms.
- **Q2 (ANSWERED 2026-12-01).** A member of a hidden department must not be contactable from outside it unless that
  department's head enables it. This is D7 / Phase 4A. Two follow-ups use the default below unless the owner says
  otherwise:
  - **Q2a.** Devices that were explicitly paired on the same network can still talk directly; the Hub can neither see
    nor block that path. Default: allowed, and the console help text says so.
  - **Q2b.** Hub-linked groups that already include a hidden member keep working, because group membership is an
    explicit grant. Default: groups are exempt.
- **Q3 (ANSWERED no, 2026-12-01).** A device does not keep its sealing key when it leaves; re-joining makes a new
  one (D4).

## 12. Known risks

- The diagnosis is from code reading. Phase 0 may show a different or additional cause, for example the live relay
  session (F13). Follow the evidence, not this plan's guess.
- Auto-accepting keys is a security trade-off. D3's anchoring rule is the guard, and A3.2 must never be removed.
- `HubPeerDirectory` is shared by chat, calls and files through the hub. Refresh changes affect all three, so run
  the hub file and call tests too.
