# Changelog

All notable changes to Flash are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Flash is a beta: the library API (`core-*`, `ui-*`) may still change between beta tags.

Installed-device results and outstanding checks are recorded in the [test backlog](docs/testing/TEST-BACKLOG.md).

## Unreleased

- Settings is a short list of pages with search, on Android and desktop. Notifications have their own page with a switch for each kind.

- Muting a chat now silences its messages and files. Calls and requests to join a group still alert.

- Hiding the device and showing it again keeps the chosen search effort, from Settings, the Android tile and the desktop tray.

- Desktop: choosing files, photos and folders opens the system's own window on Windows and Linux.

- Fixed: a file dropped into an open chat on desktop was sent, but its message did not appear in that chat. A file dropped into a group reached nobody.

- Desktop: "Search less to save battery" reads announcements less often, and "Automatic" performance looks at the computer's memory and processor.

- Fixed: a transfer could keep showing an old state when two updates arrived together.

- Fixed: a message with several lines showed `%0A` between the lines on the other device, and a signed group dropped it.

- Fixed: a new group member did not get the group's older messages.

- Fixed: somebody who asked to join a group of more than five people by link did not get the group's preview.

- Fixed: any member of a group could cancel a file somebody else had shared. Now only the person who shared it can cancel it for everyone.

- Fixed: a group file that was cancelled or failed can be shared again.

- Fixed: a device that turned Flash off just as another one connected could still look online on that other device.

- Fixed: when both people accepted a pairing at the same moment, one tap could be lost and the prompt stayed open.

- Fixed (hub): a device the hub dropped was not always told, and waited up to 15 seconds before it connected again.

- Fixed: a radio message sent in the moment the radio link ended could stay on "sending", and in rare cases data that arrived just as a wait ended was lost.

- Fixed: a paused file failed a few seconds after Resume when the connection had been lost and made again during the pause.

- Fixed: after a restart, a group file that was still on its way could be missing from Transfers and not continue, and waiting messages could go out five seconds late.

- Fixed: a device that hung up while it was connecting could be shown as online, and could push out a working connection.

- Fixed: after a very short reconnect attempt, Flash could stop reconnecting to that device by itself.

- Hub: moving or removing a device at the moment it signs in now takes effect at once.

- Fixed: turning the company hub connection off and on quickly could close the new connection, or leave the app looking connected but unable to send.

- Hub: the admin console answers a fourth pinned announcement with 409, as the protocol says, and still explains the limit of three.

- Hub: a web address with an encoded `?` or `#` in its path is refused.

- Reduce visual effects with the system battery saver or below 15%.

- Suggest a chat look to a trusted direct peer and choose whether to apply it.

- Choose folder icons on both hosts and a desktop side rail.

- Use a private photo as the wallpaper for one chat or all chats.

- Create a theme from a colour and preview light and dark modes.

- Choose Compact or Comfortable previews in Settings → Chats.

- Choose a wallpaper for one chat or all chats.

- **Live backdrop blur behind the chat header and composer (`ADR-403`, host-verified; device sign-off `BLUR-01..10` / `BLUR-SIGNOFF` owed):** On capable HIGH-tier hosts (Android 12 / API 31+ and GPU-accelerated desktop) with "Translucent chat bars" enabled, messages and wallpaper softly frost behind the chat header and composer using Compose `GraphicsLayer` + downsampled `BlurEffect` (`16 dp`, `1/4` scale, zero external dependencies, zero idle re-records). Older Android APIs (`< 31`) and desktop software renderers fall back cleanly to the crisp `Tint`, while Windows "Transparency effects" off, reduced motion, and lower tiers keep opaque bars. Settings → Appearance now reports whether this device blurs, tints, or keeps bars solid.

- Chat timestamps and delivery ticks stay beside short messages in narrow chats. In standard text bubbles and captions, tap the time for message options or the delivery badge for Message Info when available.

- Settings → Chats offers five message sizes from 85% to 150% and shows an incoming bubble and an outgoing reply at your chosen size. Body text, links, captions, quotes and standalone emoji scale. The OS and chat size settings combine up to 2.5×.

- Settings → Chats now lets you pick and reorder six quick reactions or turn off double-tap 👍. These choices stay on this device.

- Settings → Chats lets you choose whether Enter sends or adds a line. Android and desktop keep their existing keyboard shortcuts by default.

- **Conversation overflow menu parity (`M1`, `UI-079`, `ADR-389` — built, parity unproven):** Replaced Material 3 `DropdownMenu` in `FlashConversationMenu` with Flash-owned `FlashPopupMenu` (`FlashPopupMenuMath` + `FlashPopupMenuTokens`), featuring single-clock decelerated vertical clip-reveal, per-item top-down/bottom-up cascade stagger, zero per-frame recompositions, immediate click dispatch, RTL & bottom-flip placement, Desktop hover/keyboard navigation + Esc focus restore, and a `:benchmark` 20-cycle overflow journey; Phase 10 (`M2`) remains held until physical device captures (`PARITY-OVF-*`) pass `PARITY-OVF-SIGNOFF`.
- **Chat bubbles upgrade (`B1–B7`, `ADR-388`):** Grouped consecutive same-sender bubble corners (`6.dp` inner abutting corners, single tail per run, cached outlines), single-pass inline timestamp and delivery status when trailing line space fits, unframed jumbo emoji (`1–3` pure emoji with translucent timestamp pill), shared-seed group sender header and quoted-reply colors (with per-chat accent precedence per `ADR-375`), double-tap quick reaction (`👍`) preserving multi-reactions and zero-delay selection mode, confirmed link detection (`FlashLinkify`, IDN Punycode warning modal, contextual `Copy link`, and inert links in selection mode/quoted replies), and contrast-verified in-bubble reaction chips when they fit cleanly.
- Renaming a device now updates your hub and your colleagues' view.
- **Device & admin name sync, lock/unlock, and unified peer names (`ADR-387`, `ERROR-1101`):** Added `PUT /api/v1/device/name` (with persistent offline queueing, optional `RenewRequest.friendlyName`, and shared `HubNames.clean` normalisation/sanitisation), admin rename propagation into the organisation directory with `name_locked_by_admin` lock and `"Unlock name"` console control (`POST /admin/api/v1/devices/{id}/unlock-name`), and a single 6-level `PeerNameDirectory` precedence rule with 4-character fingerprint disambiguation for duplicate names across peer lists.
- **Cross-department Hub relay reachability & targeted peer refresh (`ADR-386`, `ERROR-1100`, `ERROR-1096`):** Active re-enrolment (`POST /api/v1/enroll`) with an existing device ID now bumps the directory version, clears prior department admin/group scope, revokes old bearer tokens, and kicks live relay sessions (`re_enrolled`). Clients perform rate-limited per-ID directory refreshes (`HubPeerDirectory.refresh`) before reporting `KEY_CHANGED`, on envelope open failure, on directory/presence updates, and after >2 min unchanged wait, recovering cross-department relay delivery within 60 s without lowering the global directory TTL.
- **Anchored sealing-key auto-rotation (`ADR-386`):** `HubSealingRotationPolicy` automatically rotates a colleague's pinned Hub sealing key (`HubSealingPins.rotate`) only when their identity key is anchored by direct pairing or a verified `OrgMemberStatement` under the pinned organisation root and both old and new sealing keys bind to that unchanged identity; unanchored keys still require explicit user confirmation.
- **Hidden-department contactability switch (`externalContact`, D7):** Hidden departments are default-closed (`externalContact = false`) to outsiders across Hub directory lookups, 1:1 relay chat, call signalling, mailbox deposit, and 1:1 Hub files (returning non-leaking "not found" / `ERR_UNKNOWN_RECIPIENT` / `ERR_NOT_FOUND` answers), while organisation admins and a hidden department's own head can open cross-department contact from the Admin Console (`PUT /admin/api/v1/departments/{id}`). Shared Hub-linked groups (redacted key-only `/api/v1/directory/members?deviceId=` / `?groupId=`) and explicit LAN pairing remain exempt.

## [2.4.0] - 2026-12-02

Library-only release from 2.3.2 for host apps. Every new hook is off by default; an app that sets nothing behaves as on 2.3.2, apart from the two fixes.

- **PTT recipients:** `FlashEngine.setPttTargets` limits who hears a transmission (for example one team). Trusted, connected peers only; no wire change (ADR-381).
- **Host trust policy:** `FlashConfig.trustPolicy` trusts a peer without the pairing code when the host approves the key it proved in TLS. A user's revoke, a manual pairing or a changed key always wins; `reevaluateTrust()` takes back only the trust the policy gave (ADR-382).
- **App data:** `FlashConfig.enableAppData` and `FlashEngine.appData` carry small host messages to trusted peers, sealed when a pairing key exists. Peers advertise `ad1`; older peers are skipped (ADR-383).
- **Identity namespaces:** `FlashConfig.identityNamespace` keeps one identity per signed-in user; `Flash.deleteIdentity` / `FlashDesktop.deleteIdentity` remove one (ADR-384).
- **Fix:** TLS offers only Flash's identity key, never another key in the app's keystore (ERROR-1156).
- **Fix:** the library engine frees the PTT floor when a talking peer's session drops (ERROR-1157).

## [2.3.2] - 2026-11-24

- **Hub chat** shows a security-key banner beside the composer. When outgoing messages are waiting, it prompts you to verify the new key. Compare the code with your contact before trusting it. Your own code appears in Hub connection details.
- Hub approval applies to the exact key shown in the prompt. Queued messages stay eligible for relay delivery across an offline restart and become due when the key is approved.
- Nearby lists the available LAN addresses and port on Android and Windows so peers can connect using the address for their network.
- Group voice notes and other whole-file group attachments use a separate transfer identity per recipient so each recipient can receive the file.
- Swarm receives verify the announced file length. **Retry** can recheck a failed receive after damage or a storage failure while its record is retained and fetch damaged pieces again.
- Fixed Hub policy decoding and two Android release startup crashes involving the conversation screen and foreground-service startup.
- Android uses version code 7. The Windows 2.3.2 MSI and EXE use the existing upgrade family and target earlier Flash installations, including prior 2.3.2 candidates.
- Linux x86-64 is available as an `amd64` Debian package and a portable archive with a bundled Java runtime. [Linux installation guide](docs/install-linux.md)

The signed arm64 APK upgraded the Android 13 V760 in place and passed startup. All eight binaries match their checksum manifests. Windows installer upgrade detection and Linux package inspection passed. The installed Windows upgrade, group voice playback for both recipients and swarm Retry are tracked under WIN-UPGRADE-02, GROUP-VOICE-01 and SWM-RETRY-01.

## [2.3.0] - 2026-11-21 (app candidate, superseded by 2.3.2)

### Flash for Android and Desktop 2.3.0

- **Desktop direct-transfer restart recovery (ADR-362):** Desktop restores interrupted direct transfers from its encrypted Room store (`RoomTransferStore` + validated LAN continuity checkpoints) and offers Retry without automatic sends at startup. Retries reuse the verified byte ranges the receiving peer confirms.
- **Non-destructive desktop DB & checkpoint recovery (ADR-367):** `ChatDbKeyStore` and `openEncryptedFlashDatabaseWithRecovery` preserve unreadable keys and existing stores on disk, attempt WAL-only integrity salvage before quarantining unrecoverable files, and `FileContinuityCheckpointStore` writes via `.bak` recovery moves before mutating memory.
- **Inline video viewer on Android and Windows (ADR-363, ADR-364):** Android plays videos in the shared Compose media viewer via Media3 ExoPlayer with translucent controls, an integrated timeline, and ten-second double-tap skip; Windows plays video inline via Media Foundation (`IMFMediaEngine` frame server) with shared playback controls, rotation/state preservation (`rememberSaveable`), and mute toggle.
- **Desktop voice playback speed:** `JvmAudioPlayer` adds WSOLA pitch-preserving 1x / 1.5x / 2x playback speed alongside seek/pause race fixes.
- **Compact UI, navigation & accessibility polish:** Transfers and chat use compact rows, updated timestamps, and single-bubble incoming image/voice attachments; Hub loads sections independently, keeps cached content visible during refresh, and opens beside the active chat on Windows. Added RTL layout support, WCAG AA light-mode contrast updates (`textSuccess`, `statusTransfer`), 48 dp touch targets, `ANIMATOR_DURATION_SCALE` observation, and Android/Desktop host safety fixes.
- **Mixed-route group call ICE & TURN renewal (ADR-367):** `CallCoordinator` and `FlashGroupCallSession` resolve ICE per remote peer leg (`CallRouteCapabilities.resolveCallIce`), allowing LAN and off-LAN Hub legs in one group call, and renew TURN credentials at 75% TTL with `iceRestart` offers.
- **PTT disconnect & radio recovery:** `FlashPtt.onPeerDisconnected` releases listening floors and fan-out legs on session loss; capture/playout workers synchronize teardown; `RadioGatewayManager` recovers automatically after transient disconnects via background probes and `RadioChatBridge` preserves attachment refusal during transient disconnects.

### Upgrading the apps

- **Android:** Use the signed 2.3.2 APK. The superseded 2.3.0 candidate used version code 6. An in-place upgrade requires the same release signing key and an APK compatible with the device. Existing `v2.0.0-beta` debug-signed installs still require uninstall first (deleting local data).
- **Windows:** Use the 2.3.2 installers above. The rebuilt 2.3.0 packages failed a same-version update.
- **Linux:** `.deb` and `.tar.gz` desktop packages are built and released separately from the permanent `linux` branch (`origin/linux`). See [Install Flash on Linux](docs/install-linux.md).

### KMP library 2.3.0-beta.1

- Target JitPack coordinate `com.github.Soko-Aerial.Flash:<module>:v2.3.0-beta.1` (Android + JVM KMP artifacts, plus vendored `webrtc-kmp`).
- Updated `FlashConfig.enableResume` across Android and Desktop (`DesktopEngine`), added `FlashPtt.onPeerDisconnected`, `FlashDevice` fields (`groupProtocol`, `identityKey`, `features`), `FlashPerformanceMode.ULTRA_LOW`, `FlashTransportType.BLUETOOTH`, `FlashPeerPresence.Reachable`/`RadioOnly`, and `FlashError.Domain` in the public API reference.

### Hub server 2.3.0-beta.1

- Target Hub distribution tag `server-v2.3.0-beta.1`.
- **Group creation, E2EE policy & offline row retirement (ADR-365, ADR-366, ADR-367):** Atomic group creation with initial members (`POST /api/v1/groups/create-with-members`); relay enforcement of `FLASH_GROUP_E2EE_MODE` (`E2EE_REQUIRED` vs `HUB_INSPECTABLE`) including immediate retirement of undelivered readable mailbox rows on startup or policy switch (`retireReadableGroupRows`); enrollment-scoped policy refresh (`FLASH_ALLOW_PERSONAL_HUB_LINK`).
- **Hub directory group join links & key lifecycle (ADR-361, ADR-365, ADR-366, ADR-367):** HTTPS fragment invite links (`/invite/enroll`, `/invite/group`) and `flash://g/2/…` Hub group join links sealed with dedicated `join-links.key` (plus `join-links.prev.key` fallback), optional `maxUses` consumption limits (`CreateGroupJoinLinkBody`), per-link and group-wide revocation (`UpdateGroupBody.revokeJoinLinks` / `revokeLinkId`), and policy-revision invalidation.
- **Hardening & operations:** Scoped announcement create-retry idempotency, 64-stripe device replacement locks, uncapped `/metrics` `onlineDevices`, and `GET /api/v1/calls/ice-config` support.

### Verification status

- Host automated verification on `dev` (`9e2123ba`) passed **9,409 automated tests (9,404 passed, 0 failed, 5 pre-existing/opt-in skips)**: 9,320 Gradle tests across 1,056 suites + 89 Admin UI Node tests, plus `:app:assembleDebug` and `:app:lintDebug` (0 errors).
- The test Hub runs `2.3.0-beta.1` with relay wire v2 and REST API v1. See the [test backlog](docs/testing/TEST-BACKLOG.md) for remaining live and installed-device checks, including `MODREV-01..07`, `DESK-RESUME-01`, `MEDIA-PLAY-01..04`, `IFREV-01..06`, and `INVITE-LINK-01..02`.

## SDK 2.2.0-beta.3 - 2026-11-08

- Added verified Linux AAPT2 and Compose Desktop metadata checksums for JitPack. The stable
  app and Hub beta are unchanged.

## SDK 2.2.0-beta.2 - 2026-11-08

- Added verified Maven Central checksums for four JUnit BOM Gradle metadata files used by
  JitPack's cold build. Beta.2 is available as a [Maven repository ZIP](https://github.com/Soko-Aerial/Flash/releases/tag/v2.2.0-beta.2);
  JitPack stopped on a separate Linux dependency check. The Android and Windows app and Hub
  release tags stay the same.

## 2.2.0 - 2026-11-08

### Flash for Android and Windows 2.2.0

- Redesigned conversations with a new header, composer, message layout, icons and an app-wide
  wallpaper and appearance sheet. Nearby uses compact paired-device tiles, and Transfers has
  tighter rows and clearer state summaries. The Hub workspace shows the organisation, role and status.
- New completed receives use file-type folders under the configured receive root on both
  platforms. Direct, Hub and swarm downloads share the placement rules. Submitted voice
  notes survive a restart and are excluded from Android cloud backup and device transfer.
- Safer pairing revocation and delivery. A peer that misses the first revoke can receive
  it again, and affected queued messages fail visibly. Paired LAN peers can exchange verified
  Hub revocation lists while the Hub is unreachable.
- Pairing approval appears on Nearby without changing tabs, and manual re-pairing after a
  revoke checks the identity from the current TLS connection. A file offer waiting for consent
  no longer shows Resume, and revoke no longer marks completed LAN transfers as failed.
- The Windows About screen reports 2.2.0 and the empty Transfers page shows its heading.
- Resume checks that the source still matches the original file. A changed source cancels
  the attempt so old and new chunks cannot be mixed. Retrying a restored empty transfer
  no longer crashes Android.
- Discovery, transfer, startup, messaging, calls and desktop received performance and
  reliability work. Release builds produce a universal Android APK and per-ABI APKs.
- Push-to-talk keeps the first microphone packet when capture starts before the sender.
- The LAN TLS trust manager checks the pinned leaf certificate on Android and JVM. This
  closes a critical impersonation issue in peer certificate-chain handling (ERROR-815).

### Upgrading the apps

- Android uses version code `5`. Install over a release-signed 2.1.0 using the same APK
  variant and signing key. The older debug-signed 2.0.0 beta requires a separate reinstall,
  which removes local app data. The 2.1.0 signing instructions below identify that build.
- Android and Windows migrate the encrypted database from Room schema 19 through 23.
  Preserve the existing application data and keys during the upgrade. The release test
  matrix covers chats, pairings, groups, and an interrupted transfer on real installs.
- Existing received files stay where their transfer records point. New files use categories
  under the same selected receive root. Restarted transfers validate the source before resuming.

### Release verification

- The release-wide host and console suites passed after reruns of two timing-sensitive tests.
  Pairing passed on two Android phones with the debug build and between Android and Windows.
- Signed Android clean-install and in-place upgrade checks, Windows MSI/EXE install and upgrade,
  and the full Android–Windows file-transfer check were not completed. Keep a backup before an
  upgrade you rely on. The Windows installers are not Authenticode-signed.

### KMP library 2.2.0-beta.1

- The Android facade exposes UI-free pairing via `FlashEngine.pairing`, including the
  comparison-code flow, persisted trust and revocation. The JVM readiness seam is
  `FlashReadiness` / `awaitReady()`. See the [developer guide](docs/developer-guide/README.md).
- `core-messaging` exports the enterprise module used by its directory and join return types.
  The WebRTC bindings fork is published with the same library version.
- The release coordinate uses `com.github.Soko-Aerial.Flash`. Android and Windows application
  builds use the independent `v2.2.0` tag.

### Hub server 2.2.0-beta.1

- The admin console has a redesigned overview and a join-request inbox. Department paging,
  join approvals and announcement editing enforce the current scope. Department reassignment
  requires step-up confirmation.
- Hub rollout remediation HR1–HR5 adds scoped directory and console queries, database and
  key validation, group mailbox retirement, console workflows and signed LAN revocation
  propagation. A root-signed revocation imported at startup removes affected memberships
  before the Hub serves requests.
- The standalone distribution reports its version in Hub info, management health and
  Console Settings → About. See the [operator guide](docs/deploy/HUB-SERVER-DEPLOYMENT.md)
  for trusted TLS, backups and data restores when rolling back across identity schema v3.

### Experimental

- The Hub and admin console are a pilot for isolated test deployments. Real-host checks and
  HR6–HR11 remain open. Hub-linked group chat is readable by the Hub. Sealed file payloads
  use a separate encryption path.
- The Android screen presenter and radio gateway data and voice paths need physical-device
  validation. LAN remains the supported discovery and transfer path. Wi-Fi Direct is planned.
- The KMP library remains a beta. Android and JVM consumption are checked separately from
  the applications.

## Library `2.1.0-beta.3` - 2026-10-23 (JitPack tag `v2.1.0-beta.3`, not an app release)

- **Added: `FlashEngine.pairing`.** `Flash.create()` now builds a pairing coordinator and routes `FLASH_PAIR` frames to it, so a host
  built on the published library can pair without patching `core-engine` (reported by a Wear OS watch app). The UI-free `FlashPairing`
  interface offers `beginPair`, `pairing`, `acceptLocal`, `declineLocal`, `trustedPeers`, `messages` and `revoke`.
- `FlashPairingCoordinator` moved from `core:security` `jvmMain` to `commonMain` (same package); its pending-pair intent is now kept
  per peer instead of one slot. Unit-tested; **not device-verified** (`PAIRLIB-01` in `docs/testing/TEST-BACKLOG.md`).

## [2.1.0] - 2026-10-20

First official release since `v2.0.0-beta`. Android `versionName 2.1.0` / `versionCode 4`, Windows installers `Flash-2.1.0.msi` and
`Flash-2.1.0.exe`. Source: 337 commits on `dev` since `v2.0.0-beta`.

**This release covers the apps.** The library (`core-*`, `ui-*`) is published separately to JitPack as the beta tag `v2.1.0-beta.3`; the Flash Hub server and the
radio gateway are **not** part of this release and stay experimental; see "Experimental" below.

### Upgrading from v2.0.0-beta

- **Android: uninstall v2.0.0-beta first.** That APK was signed with Android Studio's debug key; 2.1.0 is signed with a real release
  key (`CN=Flash, OU=Release`, certificate SHA-256 `b695f4d6f36117037113a9cab6c1de3a3ab64d63e487c9cc913aa7bc611e89af`). Android
  refuses an update signed with a different key ("App not installed"), so the old install must be removed, which **deletes its chats,
  pairings and device identity**. Every later update will install in place. Back up the release key
  (`~/.flash-signing/flash-release.jks` and its password): without it nobody can update.
- Windows: install the new MSI or EXE over the old one. The installers are not Authenticode-signed, so SmartScreen shows "unknown
  publisher" (More info, Run anyway). The existing chat database is migrated in place by the same migration chain as Android
  (unit-tested; the device check `MIG-02` is still owed).
- Pairings made with v1 builds keep working (device-verified 2026-09-23). The database schema moves from 4 to 19 through migrations
  that are tested in unit tests (`FlashMigrationsChainTest`, `FlashJvmMigrationsTest`); an upgrade over a real old install (`MIG-01`)
  is still owed on a device.

### Added

- **Group swarm file transfer** (`core-swarm`, ADR-070..075, **on by default** since owner decision O-8, 2026-10-19; Settings turns
  it off and an explicit off is kept): a group file is fetched in pieces from every
  member that holds it, verified against the whole-file SHA-256, with cancel-everywhere (signed tombstones), delete-for-everyone,
  Android 15 foreground-service timeout handling and availability UI. Unit-tested; device checks `SWM-07`..`SWM-29` owed.
- **Group membership by group id + secret** (Track GM, ADR-074, ADR-076): invite links (`flash://g/1/...`), mutual group proofs,
  join requests with approval, member removal with secret rotation, "Change group code", signed group settings, and the
  membership UI. Unit-tested; device checks `GMB-*`, `GSET-*` owed.
- **Signed groups and vouched trust** (ADR-044 V1/V2, ADR-063): groups of up to 20 where members need only be paired with the owner,
  co-owners and successor-on-leave, owner "Remove", and a removal ripple that tells an offline removed device.
- **Windows desktop app and Linux groundwork**: shared engine and UI with Android, push-to-talk on desktop (ADR-058), Secret Service
  keyring vault and XDG paths on Linux (ADR-092, plan L0+L1; laptop checks `LNX-*` owed).
- **Voice and video calls**: group calls that reach unpaired members, late joiners, a group video audit (ADR-064..066), typed media
  failures with an audio-only fallback and camera banner, and 1:1 voice-to-video upgrade (ADR-078/079), 540p group video (ADR-098).
- **Group history sync** (ADR-100, UI-057): a signed history limit (default 30 days), a join card, "Load older
  messages", paged catch-up with a progress banner, Room schema 13. Unit-tested; `GSY-01`..`GSY-12` owed.
- **Screen share in calls** (ADR-102): a desktop device can share a screen or window in 1:1 and group video calls;
  every receiver can watch. The Android presenter is **not built**. Unit-tested; `SHARE-01`..`SHARE-14` and `EXP-024` owed.
- **Search** (UI-023/024, ADR-218): global and in-chat search now finds file names and captions as well as text, with scopes (All,
  Chats, Messages, Files, Media, Links), recent searches, structured results (chat, sender, snippet, time) and a tap that opens the
  chat and highlights the message. Unit-tested; `SEARCH-01`..`12` owed.
- **Android keep-alive on Transsion phones** (HIB-12..17): tiered, session-aware keep-alive, a set-up guide, an optional home-screen
  widget and notification overhaul. Live-checked on one Infinix handset; background delivery is still **not** claimed as supported.
- **Ink launch splash** (UI-056): the pen writes "Flash" on a cold start; Settings turns it off. `SPLASH-01`..`08` owed.
- **UI polish roadmap** (phases 0..3): redesigned detail panes, transfers screen, settings screen, message forwarding sheet,
  attachment staging tray, shared-content viewer, pinned-messages banner, motion polish. `UIP-01`..`UIP-10` owed.
- **Diagnostics**: persistent Android file log with export (ADR-077), evidence probes and a session header in every exported log
  (ADR-087).
- **Discovery resilience** (ADR-047, ADR-057): unicast subnet sweep, directed-broadcast beacon, adapter filtering, a session ceiling
  of 24 for every connection mode.
- Chat: Message Info sheet (UI-051), catch-up banner (UI-052), group read ticks, desktop device rename that propagates.

### Changed

- **Library publishing (ADR-103)**: the `webrtc-kmp` fork that `core-calling` and `ui-callui` depend on is now published under
  Flash's own coordinates (`com.transfer.flash:webrtc-kmp`, `-android`, `-jvm`, same version as the library) by the same JitPack
  build. Before this, the published POMs pointed at `com.shepeliev:webrtc-kmp-android:0.125.11-flash-1`, which exists nowhere, so a
  consumer of the calling modules could not resolve it. Local development is unchanged (included-build substitution).
- `FlashConfig` moved to common code and now holds `receivedFilesPath: String?`; Android keeps a source-compatible overload and
  accessor taking a `File` (ERROR-125).
- Group video sizes: HIGH 540p, MEDIUM and LOW 360p (ADR-098).
- Android manifest: `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` (scan flagged `neverForLocation`), `SYSTEM_ALERT_WINDOW` and a
  `mediaPlayback` foreground-service type are declared again. They serve the Transsion keep-alive tiers and the experimental radio
  link; the keep-alive overlay is only used after the user grants "display over other apps".
- Android `FileProvider` roots are limited to the directories Flash shares from; the whole-filesystem `root-path` and the entire
  private `files` tree are no longer exposed (R-15).
- `README.md`: minSdk 24 is Android 7.0 (it said 8.0), new version and installer names, the fork and desktop WebRTC native note.

### Fixed

- Moving to another Wi-Fi no longer leaves two paired devices "online, not connected": the redial loop used to keep dialing the old network's address and blocked the new one; it now follows the address discovery reports.
- A group image no longer sticks at "accepted" when the sender's first connection was replaced by one that supports the group swarm.
- Starting Flash a second time on Windows no longer wipes the running instance's `desktop.log`.
- **Security**: a dial to a named peer is refused when the HELLO device id differs from the dialed id (R-02, both network twins);
  the exported share target refuses `file:` URIs and Flash's own content providers (R-05).
- **WebSocket**: a ping or pong between the fragments of a message no longer drops the message (R-11, RFC 6455 section 5.4).
- **Desktop**: a hung `netsh` can no longer block the network-band refresh forever; "save image" never overwrites an earlier save
  and logs a failure (R-20).
- Calls: a group call can always be ended (ERROR-086), group calls from unpaired callers, late joiners and video fixes
  (ERROR-088, 095..097), a native crash when a call ended on Linux (ERROR-123).
- Chat: a chat no longer showed unread after being opened (ERROR-087); group sync, read ticks, outbox deadlines, edge cases
  (ERROR-084, 089..094).
- Groups: invite proofs racing, members-may-add certificates, stale invite links, unpaired requesters marked (ERROR-112..115).
- Swarm: offers reach vouched members and are kept for catch-up, signed relays verify, a lost source is reported (ERROR-107..111,
  117).
- Discovery: an mDNS resolve storm on the app's own service name and an out-of-memory after a network change (ERROR-122); one live
  NSD registration across reconnects.
- Transfers: a received file is checked as a whole and a mismatch fails the transfer on both ends; a receive that cannot fit is
  refused by name; failures are worded for people (ADR-068/069).
- Messaging: the 1:1 reaction trust gate was disabled by a leftover `if (false)` and is restored.

### Experimental (not part of this release's promise)

These are in the apps but unfinished and not device-verified. Do not rely on them.

- **Flash Hub** (organisation server, enrolment via `flash://enroll`, directory, announcements, hub-carried chat and sealed files up
  to 50 MB). The server is in beta and is **not released or deployed with 2.1.0**. Settings shows an "Enterprise & Organization"
  section; leave it alone unless you run a hub.
- **Radio gateway (beta)** (Settings, Network): Bluetooth/serial link to a packet radio. Radios have not been tested end to end;
  radio audio is not built.
- **Library publishing** (JitPack `core-*` / `ui-*` modules): published as the beta tag `v2.1.0-beta.3` (`v2.1.0-beta.1` predates the hub, swarm and search work).

### Known issues and not verified

- **Most of the work above is unit-tested only.** The owner has device-verified pairing, chat, 1:1 calls, file transfers and a v1-pairing
  upgrade (2026-09-23) plus the Transsion keep-alive on one handset. Everything else, including groups, the swarm, group history, group
  calls, screen share, search and the UI polish, still has its device checks owed in `docs/testing/TEST-BACKLOG.md`.
- Background transfer is not claimed as supported: liveness differs by handset (Transsion devices freeze Flash at screen off and
  destroy its sockets; EXP-002, HIB-10).
- Wi-Fi Direct is not implemented (ADR-056). The Android screen-share presenter is not built (an Android device can watch a share,
  not start one).
- The Windows installers are unsigned (SmartScreen warning). The Linux desktop port has code but no release build.
- ERROR-168: on Linux, a member who leaves and rejoins a group call can sit on "Connecting" for about 40 s.

## [2.0.0-beta]

First tagged beta of the Kotlin Multiplatform library set and the Windows desktop app (JitPack tag `v2.0.0-beta`). The earlier tags
are `v1.0.0` and `v1.1.0`. Its published POMs for `core-calling` and `ui-callui` referenced an unpublished WebRTC artifact (fixed in
2.1.0-beta).
