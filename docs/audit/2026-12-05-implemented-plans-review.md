# Implemented-plans review — 2026-12-05

Independent code-level correctness review of the plans implemented 2026-12-01..04 on
`feature/telegram-audit-p1w2-p2` (HEAD `81cbf4dd`). Read-only: no product code edited, no Gradle run, nothing
committed. Plan/log completion claims were not trusted; findings are tied to code. Line numbers are at HEAD.

Coverage: plans 1 (name change) and 2 (cross-department relay) were reviewed in depth by the main reviewer. Plans 3–6
were reviewed by two delegated read-only reviewers; their findings are reproduced here, and the one P1 among them
(B-F1) was re-traced by the main reviewer. All other plan 3–6 items carry the certainty the sub-reviewer gave.

Severity: P0 security/data loss, P1 real bug, P2 minor/robustness, P3 nit. Certainty: **certain** = traced in code;
**plausible** = needs a test or device to confirm.

## Summary

| Plan | P0 | P1 | P2 | P3 |
|---|---|---|---|---|
| 1 Name change (ADR-387) | 0 | 1 | 8 | 5 |
| 2 Cross-department relay (ADR-386) | 0 | 1 | 1 | 4 |
| 3 Chat bubbles B1–B7 (ADR-388) | 0 | 1 | 5 | 7 |
| 4 Overflow menu M1 (ADR-389) | 0 | 0 | 1 | 1 |
| 5 Customization C1/C2 + solid bars (`4cd28d71`) | 0 | 0 | 1 | 3 |
| 6 Call video CPU (ADR-390) | 0 | 0 | 3 | 3 |
| **Total** | **0** | **3** | **19** | **23** |

Top three (P1):
1. **N1** — re-enrolment silently overwrites an admin-locked device name (`IdentityStore.kt:288-298`).
2. **X1** — D3 "old sealing key bound to same identity" check is in memory only, so after any app restart a Hub
   that re-signs a colleague's identity statement and sealing key is auto-accepted without the user
   (`DirectoryHubSealing.kt:71,118-120`).
3. **B-F1** — link confirmation dialog shows the wrong host for `https://evil.com\@google.com`
   (`FlashLinkConfirmMath.kt:87-105`).

---

## 1. Name change integration (ADR-387, `b9ac975f..f2398366`)

### N1 — P1, certain — Re-enrolment bypasses the admin name lock
- **Where:** `server/.../identity/IdentityStore.kt:288` (`val name = HubNames.clean(friendlyName ?: "") ?: existing?.name`)
  and the upsert at `:289-298` (`ON CONFLICT ... DO UPDATE SET ... name = excluded.name`). `name_locked_by_admin`
  is not consulted. Client side: `EnterpriseHub.unenrol()` clears the local lock (`trustStore.setDeviceNameLocked(false)`,
  `EnterpriseHub.kt` in `unenrol`), and `enroll()` sends `clean(friendlyNameProvider())`.
- **Scenario:** admin renames phone A to "Reception" (lock = 1). User on A leaves the organisation (local lock cleared,
  rename now allowed in Settings), renames to "CEO", accepts a new invite. `enroll()` → existing row `UNENROLLED` → upsert
  writes `name = "CEO"` while `name_locked_by_admin` stays 1; `applyToDirectory` projects "CEO" to `dir_members`, all
  peers see "CEO". The same works for an ACTIVE device re-enrolling with its own key (`reissue = true`).
  The lock (D5, A2.3) is defeated without any hostile client; the state is also inconsistent (locked flag on a
  device-chosen name). The source-guard test cannot catch it because `IdentityStore.kt` is allow-listed.
- **Fix direction:** in `enroll`, keep `existing.name` when `existing.nameLockedByAdmin` (or clear the lock explicitly
  and document that re-enrolment resets it).

### N2 — P2, certain — Admin "rename" to the current name does not lock it
- `server/.../identity/DeviceNameService.kt:83-85` returns `Unchanged` before `setNameLocked` at `:94-96`.
- Scenario: device self-renamed to "Aurora"; admin opens the rename form and saves "Aurora" to pin it → 200, no lock;
  the device can rename again. Plan D5/A2.3: "Admin rename sets it to 1."

### N3 — P2, certain — A connected device does not learn an admin rename or lock until the relay reconnects
- `core/enterprise/.../EnterpriseHub.kt:427-437`: `syncDeviceNameFromHub()` runs only on a `relay.state.canSend`
  transition; it is the only caller (`grep` shows no other). The directory-sync callback for the device's own row is
  not used for self-adoption.
- Scenario: phone online for hours; admin renames it. Peers see the new name after their next sync, but the phone's
  own Settings, NSD advert, pairing hello and LAN hello keep the old name and it shows no "set by your organisation"
  notice until the WebSocket drops. Contract item 6 ("at its next Hub contact") is only met for reconnects.

### N4 — P2, certain — Rename against an old Hub is discarded, and pre-upgrade drift is never pushed
- `EnterpriseHub.kt:932-940` (`Unsupported` → `nameUnsupportedUntilRestart = true` **and**
  `trustStore.setPendingDeviceName(null)`); `:259-260` initialises `lastHubConfirmedName` to the local name whenever no
  pending name exists.
- Scenario A: Hub not yet upgraded; user renames → 404 → pending cleared. Hub upgraded, app restarted → nothing pending,
  `lastHubConfirmedName = local` → never sent (only a later certificate renewal pushes it, ~monthly).
  ADR-387 D7 says "pauses Hub sync until next app start"; the code drops the intent.
- Scenario B (the owner's original complaint): a device renamed under the old client has Hub ≠ local; after upgrade the
  client assumes the Hub already has the local name and `syncDeviceNameFromHub` only records the Hub's name
  (`:812-815`), so the drift persists until renewal.

### N5 — P2, plausible (chain traced, needs a test) — Hub directory name overrides a paired peer's name even when the directory key contradicts the pin
- `core/messaging/.../PeerNameDirectory.kt:81-86` and `PeerNameRefresher.kt:162-179` use
  `OrgPeerResolver.isKnownColleague` / `displayName` (`RealOrgPeerResolver.kt:238-267`), which do not compare the
  directory key with the stored pin; only `resolve()` (`:304-336`) computes `bindingOk`. The refresher then rewrites
  the PAIRED trust-store name (`trustStore.trustPeer(deviceId, targetName)`).
- Enabler: `IdentityStore.enroll` accepts an `UNENROLLED` device id with a **different** key (`:277`, `UNENROLLED -> Unit`).
- Scenario: B was paired with A (id X, key K1); A unenrols. Mallory, holding any invite, enrols as id X with key K2 and
  name "IT Support". Every colleague who paired with the real A now sees A's chat, notifications and trust entry renamed
  "IT Support" (Hub wins, D8), while messages over LAN still come from the real A. Display-only, but it is exactly the
  impersonation surface ADR-387's threat row claims is closed. Fix: in D8 level 2 require `resolve(id)?.bindingOk != false`
  for a PAIRED pin.

### N6 — P2, certain — Nearby unpaired rows are neither cleaned nor (on Android) disambiguated
- Android `app/.../MainActivity.kt:3032-3034` and `:4840-4842` use raw `ep.friendlyName`; Android untrusted rows never
  pass through `PeerNameDisambiguator` (only `PairingCoordinator.loadTrusted`, `:616`).
- Desktop `DesktopShell.kt:2169-2188` uses raw `ep.friendlyName`, and disambiguates trusted and untrusted lists
  **separately** (`:2182`, `:2203`).
- Scenario: an unpaired LAN device advertises exactly the name of a paired contact (or `"Sam‮..."`): both rows show
  identical names with no suffix; bidi controls reach the Nearby list. A4.5/A4.6 are partial.

### N7 — P2, certain — The duplicate marker is not a security control, but docs say it is
- `PeerNameDisambiguator.kt:21-38`: suffix = last 4 hex of the fingerprint (16 bits; a key with a chosen suffix costs
  ~65k key generations) or, without a fingerprint, the last 4 characters of the **self-chosen** device id. Collision test
  is exact case-insensitive equality (`:57-59`), so `Аlice` (Cyrillic А) vs `Alice` is not flagged.
- `docs/security.md` ADR-387 row lists the marker as a mitigation and names only accidental fingerprint collisions as
  residual risk. Treat it as a UX aid and say so.

### N8 — P2, certain — `HubNames.clean` lets invisible and format characters through
- `core/hub-protocol/.../HubNames.kt:217-229` strips only the listed ranges. Not stripped: U+061C (Arabic letter mark —
  a bidi mark like the LRM/RLM it does strip), U+00AD, U+180E, U+2061–2064, U+206A–206F, U+FFF9–FFFB, tag characters
  U+E0000–E007F, and blank-rendering letters U+115F, U+1160, U+3164, U+FFA0, U+2800.
- Scenario: name `"ㅤ"` or `"Samㅤ"` passes ("never blank" fails visually; `"Sam"` vs `"Samㅤ"` defeats the
  duplicate marker); tag characters smuggle invisible text.

### N9 — P2, plausible — `DeviceNameService` read-modify-write can undo a concurrent department move
- `DeviceNameService.kt:89-92` reads the member row and writes the whole row (`registerMember(member.copy(displayName))`,
  including `departmentId`) under its own striped lock only. Admin move (`AdminApi.kt:488-489`) and re-enrolment
  (`AuthRoutes.kt` + `HubServices.applyToDirectory`) write the same row without that lock.
- Scenario: device PUTs a name while an admin moves it A→B: the rename writes back department A after the move. Until the
  next Hub restart reconcile, `dir_members` (and therefore `ContactPolicy`, which reads `dir_members`, and directory sync)
  places the device in the wrong department — a possible hidden-department visibility error.

### N10 — P3, certain — Departmentless devices never adopt an admin rename on reconnect
`DirectoryRoutes.kt:131` returns `displayName = member?.displayName.orEmpty()`; with no `dir_members` row it is `""`, so
`syncDeviceNameFromHub` sets the lock but has no name to adopt (only the next 409 carries it).

### N11 — P3, certain — Renewal rename swallows errors and skips the rename limiter
`AuthRoutes.kt:266-275`: `runCatching { setName(...) }` with no log (plan §7 pass 3: "no swallowed exceptions"); the
`deviceName` limiter is not applied on this path.

### N12 — P3, certain — 400 from the rename route retries forever
`EnterpriseDirectoryClient.kt:572` maps every unlisted status (including 400) to `RetryableFailure`, so a rejected name is
retried with backoff indefinitely (unlikely while both sides share `HubNames.clean`, but no terminal state exists).

### N13 — P3, certain — Admin can no longer rename a revoked/unenrolled device
`AdminApi.kt` maps `NotActive` to 403; previously any device could be renamed. Undocumented behaviour change.

### N14 — P3, certain — Revoked peer's name falls through to self-reported names
`PeerNameDirectory.kt:88-99`: a revoked trust-store entry returns null, so `nameOf` uses the live session / NSD name the
device advertises, instead of "keep the last known name" (plan Phase 4 edge case).

---

## 2. Cross-department relay fix (ADR-386, `a25518f1..1a73dcb9`)

### X1 — P1, certain — D3 condition 3 is lost on restart; Hub-driven identity+sealing swap auto-accepted
- `core/messaging/.../hub/DirectoryHubSealing.kt:71` — `pinnedIdentityFingerprints` is an in-memory `SyncMap`;
  `:118-120` — `oldBindingVerified = recordedOldIdentityFp == null || ...`. `HubSealingPins` persists only the
  sealing-key fingerprint (`HubSealingPin(pinned, pending)`), so after any process restart the old-identity record is empty
  and condition 3 is vacuously true.
- Anchoring for unpaired colleagues is `orgStatementIdentityFingerprint = orgPeerResolver.resolve(id)?.keyFingerprint`
  (`DiscoveryEngineHolder.kt:1586`, `DesktopEngine.kt:1735`), i.e. the statement the Hub itself signs with its
  delegation; `identityMismatch` only protects verified-paired peers (`DiscoveryEngineHolder.kt:1583-1585`).
- Scenario: compromised Hub serves colleague P with new identity key I2 (new signed org statement) and a sealing key
  bound to I2. Without a restart: identity fp ≠ recorded → no auto-accept → KEY_CHANGED prompt (correct). After the
  victim app restarts (before it has seen P's old key once): `recordedOldIdentityFp == null` → auto-accept, pin rotated,
  only a quiet "security key was updated" line; messages are sealed to the Hub's key. The plan (§0 rule 2, D3.3) forbids
  this weakening. Fix: persist the identity fingerprint next to the sealing pin (or treat a missing record as
  "not verified").

### X2 — P2, plausible — Group sealing can use a discarded key for up to 10 minutes
- `core/enterprise/.../HubPeerDirectory.kt:173-186` caches group-member rows in `groupMembers` for `ttlMs` (10 min);
  `EnterpriseHub.onDirectoryMemberChanged` → `peers.refresh(id)` (`EnterpriseHub.kt` ~975) refreshes only the 1:1
  `members` cache, and hidden-department members never appear in an outsider's sync at all.
- `DirectoryHubSealing.resolveGroupMemberStatusAndKey` (`:213-228`) refreshes only when the cached key differs from the
  pin; a stale cached key equals the old pin → `AVAILABLE`.
- Scenario: P (hidden dept, shares a hub group with D) leaves and re-enrols (new sealing key). D's group sends seal to P's
  old key until the cache expires; P cannot open them (no NACK exists, D2(c) skipped). Contract item 4.

### X3 — P3, plausible — `ContactPolicy` ignores group admins that are not listed members
`OrganizationDirectory.kt:378-382` builds `deviceGroups` from `memberDeviceIds` only, while `/directory/me`
(`DirectoryRoutes.kt:125`) counts `memberDeviceIds || adminDeviceIds`. If an admin-only group member exists, the Q2b
sealing-key exception (`DirectoryRoutes.kt:282-292`) refuses them. Needs a test of whether admins are always members.

### X4 — P3, certain — 1:1 hub file sent before contact was closed cannot be downloaded
`server/.../files/FileStore.kt:588` re-checks `mayContact` on download, while the plan keeps already-queued mailbox items
deliverable. The ticket arrives, the bytes are refused.

### X5 — P3, certain — A policy-refused message is marked failed for good
`HubChatBridge.kt:737-743` marks the note `failed = true`; `onAckAndCheckRetry` retries only if the immediate refresh
already shows the peer as MEMBER. If the head opens contact later, that message is not re-sent (contract item 7 only
covers messages that never left).

### X6 — P3, plausible — No wait reason for "Hub unavailable" / "recipient not enrolled"
`HubWaitReason` (`HubChatBridge.kt:170-185`) has no such values and `carrySignalRefusalReason` returns `NOT_USABLE`
without `setWaiting`. Contract item 2 lists four reasons; only key-changed and not-visible are per-chat reasons
(other banners may cover the Hub-offline case — check on device).

---

## 3. Chat bubbles B1–B7 (ADR-388) — delegated review

- **B-F1 — P1, certain (re-traced).** `ui/chat/.../FlashLinkConfirmMath.kt:87-105` takes the host as the text after the
  last `@` up to `/ ? #`; `FlashLinkify.kt:52` allows `\` in URLs. Browsers treat `\` as `/` for http(s). Message
  `https://evil.com\@google.com` → dialog "Host: google.com"; Android `uriHandler.openUri` (`FlashConversationScreen.kt:2144`)
  opens **evil.com**; the punycode check also runs on the wrong host. Message text is not bidi-stripped, which makes
  `\@<RLO>moc.elgoog` variants worse. Desktop `java.net.URI` rejects it ("No app can open").
- **B-F2 — P2, certain.** `FlashLinkConfirmPlatform.{android,jvm}.kt` return the original host when `IDN.toASCII` throws
  (label > 63, bidi rule, prohibited chars), so `isPunycodeDifferent` (`FlashLinkConfirmMath.kt:49-54`) is false and a
  non-ASCII host gets no warning. `mailto:`/bare e-mail skip the IDN check; `xn--` hosts never show Unicode.
- **B-F3 — P2, certain.** Shared-content Links tab opens without confirmation: `FlashConversationScreen.kt:2229-2235`
  (`onOpenUrl` → `openUri`), from `FlashSharedContentSheet.kt:436-440`. Contradicts D7 "every link tap asks first".
- **B-F4 — P2, certain.** B7 "dock when it doesn't fit" is unreachable: `FlashMessageBubble.kt:280-292` decides by count;
  the reaction row is measured with `maxWidth = availableWidth` (`:1196-1203`) so `safeReactW > safeLimit`
  (`FlashInlineMetaMath.kt:215`) never holds; the `DOCKED` fallback (`:1265-1276`) still draws inside. Narrow panes clip
  chips. ADR-388 D8 not met.
- **B-F6 — P2, certain.** Reply-bar colour for a quoted message outside the loaded page falls back to a name hash
  (`FlashMessageList.kt:207-217`, `FlashMessageBubble.kt:234`) and disagrees with the header/avatar colour seeded by
  `senderId` (`:1360`); changes when paging loads it. `perSenderReply` also requires `!message.isMine` (`:232`).
- **B-F7 — P2, plausible.** Double-tap 👍 is gated only by `selfMembership == Active` (`FlashConversationScreen.kt:1530`,
  `FlashQuickReaction.kt:26-34`); outgoing `RealFlashChatRepository.toggleReaction` (`:7839-7875`) has no `mayReact`
  check (inbound only, `:7228`). 1:1 with an untrusted/expired ORG peer shows a local 👍 the peer drops. ADR-388 D6 claims
  the `mayReact` guard. Pre-existing for the picker.
- **P3:** B-F8 inline time sits mid-bubble when a radio/call/retry line widens the bubble (`FlashMessageBubble.kt:1019-1023`);
  B-F9 inline-meta uses UI `layoutDirection`, not paragraph direction as ADR-388 D3 says (`:1207`, `:1223-1227`);
  B-F10 linkify gaps (most ccTLDs/IDN TLDs missing in `KNOWN_TLDS` `FlashLinkify.kt:37-43`, `"be"` twice; `ref:2024-01-15`
  and `Note:12345678` become links via the phone alternative at `:52`; CJK trailing punctuation and NBSP/U+3000 not
  handled); B-F11 "Copy link" copies only the first link (`FlashConversationScreen.kt:1671-1675`); B-F12 album rows get no
  double-tap and keep `bubbleGrouped` (`FlashMessageAlbum.kt:157`), in-bubble chips toggle in selection mode, compact chips
  24×32 dp < 48 dp; B-F13 emoji-only misses `©️`/`®️`, rejects minimally-qualified ZWJ sequences, and counts non-emoji
  blocks in `0x1F300..0x1FAFF` (`FlashEmojiOnly.kt:181-210`); B-F15 every `*WiringTest` is a source-text scan — nothing
  tests that a link tap opens the dialog, that emoji-only skips the fill, or the required `mailto:`/`tel:`/invite cases;
  `FlashBubbleCorners.radii()` is test-only.

## 4. Overflow menu M1 (ADR-389) — delegated review

- **M-F5 — P2, certain (effect plausible).** `FlashPopupMenu.kt:248`: items stay `clickable` during the 150 ms close
  animation (popup kept until `keepPopup = false`, `:444`); keyboard Enter has the same gap. A double tap fires
  `onItemSelected` twice; for `CONTINUE_IN_NEW_GROUP` (`MainActivity.kt:2651`) that may create two groups. The focusable
  popup also swallows outside taps until the animation ends.
- **M-F14 — P3, certain.** ADR-389 D-OVF-03 says max height `windowHeight - 32.dp`; code uses `- 2×8dp`
  (`FlashPopupMenu.kt:489`). D9 says reduced motion fades; code snaps (`progress.snapTo(1f)`, `:393`).

## 5. Customization C1/C2 + solid chat bars (`4cd28d71`) — delegated review

- **C-A1 — P2, plausible.** `desktop/.../DesktopShell.kt:2463-2465` (modifier check `:1467`): zoom shortcuts fire on
  `isCtrlPressed || isMetaPressed` without excluding Alt; AWT reports AltGr as Ctrl+Alt. German `}` (AltGr+0) becomes
  "reset size", `~` becomes "larger", and the character is eaten. Plan C1 says the shortcut must not eat text input.
- **P3:** C-A2 `osReduceMotion` missing from the `remember` keys of the desktop `FlashSettingsModel` (`DesktopShell.kt:4777`)
  → stale Animations subtitle; C-A3 `CustomizationHostWiringTest` and several `DesktopCustomizationTest` /
  `DesktopCompositionOwnershipTest` cases are source-text checks where behaviour is claimed; C-A4 a stored `ui_scale` of
  1.04 counts as "at defaults" (`FlashInterfaceScale.nearestStep`), so Reset leaves 104 %.

## 6. Call video CPU (ADR-390, `97944e9b`) — delegated review

- **V-B1 — P2, certain.** `core/calling/.../FlashCallSession.kt:885` (`closeShareLocked`), `:1066` (`restartCamera`),
  `:1586` (`startMedia`) call `tuneVideoSender` (`:1693`) at full scale/fps, ignoring `loadStep` and the network
  concession; `CallLoadGovernor.onSample` only reports rung changes. After a screen share or camera restart under HEAVY
  load the camera returns to full quality and the governor never re-applies HEAVY.
- **V-B2 — P2, plausible.** `hwv1` is advertised as a constant on Android (`DiscoveryEngineHolder.kt:2224`) without probing
  `MediaCodecList`. If the bundled `io.github.webrtc-sdk:android` keeps stock `HardwareVideoEncoderFactory` (H.264 only
  for Qualcomm/Exynos), MediaTek/Unisoc phones (the owner's Infinix) stay on VP8 and the ADR/protocol.md wording is wrong.
  Negotiation stays safe (VP8 kept).
- **V-B3 — P2, plausible.** Group mesh on phones opens one H.264 encoder+decoder per leg; a failed hardware decoder has no
  software H.264 fallback on stock Android builds → black tile for that leg. CALLHW-01..06 do not cover large groups.
- **P3:** V-B4 governor thresholds are a share of all cores (35 % of 8–16 threads), include remote decode it cannot relieve,
  and the heat floor has no hysteresis (`CallLoadGovernor.kt`, `FlashCallSession.kt` ~2203-2222); V-B5 `DesktopEngine.kt:2230`
  comment compares against 720p30 (default replaced was 1080p30), and the CPU audit marks item 1 "built" though
  `DesktopDeviceProfile` is not; V-B6 camera flip bypasses `CaptureSizeChoice`, and no-16:9 cameras now open 640×480.

---

## Plan vs code gaps

| Plan item (claimed done) | Reality |
|---|---|
| Name D5 / A2.3 admin lock | Bypassed by re-enrolment (N1); admin save of same name does not lock (N2). |
| Name contract 2 / §5.3 old Hub row | Pending name dropped on 404/405, not resumed at next start (N4); ADR-387 D7 text contradicts code. |
| Name contract 6 (device learns admin rename at next Hub contact) | Only on relay reconnect (N3); departmentless devices not at all (N10). |
| Name A4.5 inbound names cleaned | Nearby discovered rows raw on both hosts (N6). |
| Name A4.6 duplicate marker in Nearby | Android untrusted list not disambiguated; desktop lists disambiguated separately (N6). |
| Name §7 pass 3 "no swallowed exceptions" | Renewal rename `runCatching` without log (N11). |
| Name Phase 4 edge "revoked: keep last known name" | Falls through to self-reported names (N14). |
| `docs/security.md` ADR-387 threat row | Overstates the disambiguator; misses confusables, grindable suffix, device-id fallback (N7). |
| Relay D3.3 "old key bound to same identity" | In memory only; void after restart (X1). |
| Relay contract 4 "never seal to a discarded key once fresh data exists" | Group-member cache not refreshed on change (X2). |
| Relay contract 2 four visible reasons | Two of four have no per-chat reason (X6). |
| Bubbles D7 "every link tap asks first" | Shared-content Links tab opens directly (B-F3). |
| Bubbles B6 "show both forms for any non-ASCII host" | Silent when IDN conversion fails; mailto skipped (B-F2). |
| Bubbles D8 "only when measured widths fit … never both" | Dock path unreachable (B-F4). |
| Bubbles D6 `mayReact` guard | Not present on outgoing path (B-F7). |
| Bubbles D3 paragraph direction; D5 "never disagree" | UI direction used (B-F9); fallback colour disagrees (B-F6). |
| M1 D9 reduced-motion fade, D-OVF-03 max height | Snap; 16 dp margin (M-F14). |
| C1 "must not eat text input" | AltGr layouts affected (C-A1). |
| ADR-390 H2 governor | Undone by share/camera restart (V-B1); `hwv1` meaning in protocol.md not probed (V-B2). |

## Verified OK (coverage notes)

**Name change**
- `PUT /api/v1/device/name`: device id comes only from the principal; bounded body; per-device limiter; 400/403/409/429
  mapping; route registered next to `sealingKeyRoutes` (`HubServices.kt`), and in `protocol-routes.txt`.
- `DeviceNameService`: striped per-device lock; Unchanged path writes nothing and audits nothing; audit lines carry the
  8-char device id and field name only.
- Renewal `friendlyName` is optional, outside `renewProofBytes`, and `verifyRenewal` binds `request.deviceId` to the
  presented certificate (`ChallengeResponseAuth.kt:136-160`), so renewal cannot rename another device.
- Relay `Hello` name is presence-only: `RelaySession.friendlyName` has no reader in `server/src/main`.
- Startup reconcile heals name drift once, idempotent, only for ACTIVE non-revoked devices.
- Unlock route: scope check identical to the other device routes; listed in `AdminRoutePolicies`; console JS builds DOM
  without `innerHTML`.
- Client pending-name state: single lock, monotonic `nameSeq`, stale in-flight responses cannot clear a newer pending
  value; pending/lock persisted on Android (`AndroidPreferencesEnterpriseTrustStore.kt:48-76`) and JVM; cleared on
  unenrol, revocation and org change.
- No ping-pong: `onAdminLockedName` paths call `updateFriendlyName(fromHub = true)` / `applyHubLockedName`, which skip
  `onLocalNameChanged` on both hosts.
- `refreshPeerNameIfChanged` compares before writing; signed v2 group rows are never rewritten
  (`GroupMemberDao.updateMemberDisplayName ... AND certSig IS NULL`).
- `getTrustedPeers()[` ad-hoc name lookups are gone from production code (only inside `PeerNameDirectory` / refresher).
- Pairing request names are cleaned before reaching the UI and protocol.

**Cross-department relay**
- `ContactPolicy.mayContact` is symmetric, same-department always allowed, rebuilt on every directory mutation
  (`mutationSequence`), and enforced in: `/people/{id}` lookup, `/members?deviceId=` sealing lookup (with the shared-group
  redacted exception returning only keys), member lists, relay 1:1 send (`routeOne`, group sends exempt only after the
  sender's membership is verified), direct `FLASH_META`, call signalling (with active-call continuity, invite never
  exempt), mailbox enqueue, and 1:1 file create/upload/complete/download.
- Refusals answer exactly like "not found" (404 / `ERR_UNKNOWN_RECIPIENT`).
- Re-enrolment: old department scope stripped, bearer revoked, relay session kicked (`cleanupDepartmentTransition`).
- D4 kept: `unenrol()` still forgets the sealing key.
- `HubSealingRotationPolicy` truth table is correct: a paired fingerprint mismatch is never overridden by an org
  statement; org anchoring requires a valid lease (`activePeer` → `OrgLease.Valid`).
- Targeted refresh is per-id rate-limited, never holds the cache lock across I/O, and removes only the refreshed id.
- ERROR-1096: a not-visible group member yields `NOT_VISIBLE`, not `LEGACY_MEMBERS_PRESENT`; only that member is skipped.
- Phase 4A step 7 (LAN): hidden-department rows are absent from outsiders' org snapshots, so ORG-tier LAN chat cannot
  reach them without pairing (recorded in `logs/progress.md`).

**Plans 3–6 (delegated):** B1 shape caching/RTL mirroring; B2 single-pass `Layout`; B3 flags/keycaps/skin tones; B4
palette shared with `FlashAvatar`; B5 disabled in selection mode and for pending/failed; B6 blocks `javascript:`,
`data:`, `vbscript:`, `about:`, `blob:`, styles but does not open `intent:`/`file:`/`ftp:`; M1 placement/flip/clamp, key
navigation, focus restore; customization keys/defaults identical on both hosts, density applied once; call SDP munging
keeps VP8 and RTX, policy passed in all four `CallCoordinator` constructions, governor state per session.
