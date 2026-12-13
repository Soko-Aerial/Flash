# Future Optimization — parked work

**Created 2026-09-29 (owner decision, ADR-056).** This file is the single list of work the owner has *deliberately
postponed*. Nothing here is forgotten and nothing here is cancelled; it is simply not next.

**2026-11-15 implementation check:** Group file sending and swarm (FO-04), new-member history controls
(FO-10), and Hub-relayed group message encryption (FO-27) are wired on `dev`. Managed file batches and
sealed announcements remain open. See the [feature implementation inventory](audit/2026-11-15-feature-implementation-inventory.md)
for current code evidence and the remaining scope.

**Rules**

1. An item is added here in the same session the owner postpones it, with the reason and what would bring it back.
2. Never delete an item (AGENTS.md §27). When work starts, set its Status to `STARTED` and link the plan/ADR that took it;
   when it ships, `DONE`; when it stops making sense, `OBSOLETE` with the reason.
3. A parked item is **not** a hole in the current work. Each entry states what the rest of the project assumes in its
   absence, so nobody builds on a guess.
4. Device tests/measurements owed for parked work stay in `docs/testing/TEST-BACKLOG.md` (marked `POSTPONED`), so the
   test list stays complete.

| ID | Item | Parked since | Status |
|---|---|---|---|
| FO-01 | QR first contact (DR4) | 2026-09-29 | POSTPONED |
| FO-02 | Bluetooth (BLE) discovery (DR6) | 2026-09-29 | POSTPONED |
| FO-03 | Wi-Fi Direct transport (DR7) | 2026-09-29 | POSTPONED |
| FO-04 | Group file sending: fan-out cost and a revamp of file sending | 2026-09-29 | DONE for group swarm (ADR-071/072). Managed file and folder batches remain open (FA-5). |
| FO-05 | Scale and battery measurement, PC6 / MEAS-02 (and the choice of 32) | 2026-09-29 | POSTPONED |
| FO-06 | Hotspot client isolation (joined phones cannot reach each other) | 2026-10-02 | IDEA (not prioritised) |
| FO-07 | Group invite link lifetime: expiry or single use | 2026-10-06 | OPEN DECISION (owner) |
| FO-08 | Joining by invite: pending-join row, saved address hints, approval timeout | 2026-10-06 | OPEN DECISION (owner) |
| FO-09 | Organisation realms (private protocol identity, enrolment, revocation) | 2026-10-07 | PLANNED, design only: `docs/ENTERPRISE-HYBRID-PLAN.md` (merged with the hybrid server draft, stages E0-E5) |
| FO-10 | New-member history: ask before syncing, admin rule | 2026-10-07 | DONE in Android and desktop (ADR-100). See the [group history plan](group/GROUP-SYNC-REVAMP-PLAN.md) and GSY device checks. |
| FO-11 | Linux desktop as a committed target | 2026-10-07 | OPEN DECISION (owner, D-L1): `docs/LINUX-PORT-PLAN.md`; only Phase L0 (unbreak build/CI, audit `TASK-CORE-SEC-1`) is justified before it is answered |
| FO-12 | Bluetooth direct transport and VHF/UHF radio (KISS TNC) bridge | 2026-10-07 | POSTPONED until the owner confirms it and hardware spike `BT-00` passes: `docs/network/BLUETOOTH-AND-RADIO-TNC-PLAN.md`. Overlaps FO-02 (BLE discovery) and FO-03 (ADR-056 postponements) |
| FO-13 | Hub revocation list served as hashed device ids (`SHA-256(serverId \| deviceId)`) | 2026-10-13 | BUILT 2026-10-14 (ADR-129), unit-tested, not device-verified (owner asked for it; was POSTPONED by ADR-127 P-1) |
| FO-14 | Phone as co-signer for the most dangerous admin actions (delegation install, admin creation, signer replacement) | 2026-10-13 | BUILT 2026-10-14 (ADR-131), unit-tested, not device-verified; no QR transport yet (was POSTPONED by ADR-127 P-2) |
| FO-15 | Hub database encryption (mailbox payload column, or the whole file) | 2026-10-13 | FO-15a (payload column) BUILT 2026-10-14 (ADR-130); FO-15b (whole file) still POSTPONED (ADR-127 P-4) |
| FO-16 | Several devices per member on the hub | 2026-10-13 | POSTPONED (owner: one device per member, ADR-127 P-5) |
| FO-17 | Hub-only members receive a group's roster and secret through sealed hub messages | 2026-10-13 | DECIDED DIRECTION 2026-10-13; **2026-10-14: the offline/LAN need is met by a hub-signed roster statement instead (ADR-135, ACCEPTED by the owner 2026-10-14, `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md` section 10)**; the secret-through-sealed-messages idea is replaced by FO-27 (group message encryption) |
| FO-18 | Multi-organisation: one user in two organisations, with an organisation switcher | 2026-10-14 | POSTPONED (owner D6; FO-16 one device per member still stands) |
| FO-19 | Acknowledge-required announcements ("read and understood" with a report) | 2026-10-14 | IDEA (not decided; hooks: `announcement.kind`, `flags`) |
| FO-20 | Scheduled announcements | 2026-10-14 | IDEA |
| FO-21 | Announcement attachments (over the hub transfer path) | 2026-10-14 | IDEA |
| FO-22 | Reactions / comments on announcements | 2026-10-14 | IDEA |
| FO-23 | Organisation chart / reporting lines | 2026-10-14 | IDEA (the hub models departments only) |
| FO-24 | Sealed (end-to-end) announcements for a department | 2026-10-14 | IDEA (needs group sealing; owner chose plaintext for v1, ADR-138) |
| FO-25 | Remote wipe of a lost company phone; presence "out of office" status; file drop to a department over the hub | 2026-10-14 | IDEA |
| FO-26 | Per-department audit view for department heads; heads revoke leavers in their department | 2026-10-14 | IDEA (roadmap questions 7/8, ADR-136) |
| FO-27 | Group message encryption (a per-group message key, end to end, also on the hub relay path); announcements and hub groups could then be sealed | 2026-10-14 | DONE for Hub-relayed group chat under [HR10](plans/HUB-READINESS-REMEDIATION.md). Sealed announcements remain open under FO-24. |
| FO-29 | Refuse plaintext binary frames once the session holds a key (SEC-D07-05; `FlashTransfer.isEncrypted` is set but not enforced) | 2026-10-23 | POSTPONED (owner decision, ADR-226 addendum) |
| FO-30 | Linux key vault: passphrase-derived master key instead of the fallback `vault.key` file next to the encrypted data (SEC-D01-01) | 2026-10-23 | POSTPONED (owner decision, ADR-226 addendum) |
| FO-31 | Clipboard parity: text and image clipboard between phone and PC, optional encrypted history, sensitive-content exclusion | 2026-11-03 | POSTPONED (owner decision; companion track after the current optimization programme) |
| FO-32 | Notification mirroring: phone notifications on the PC, inline replies, actions, dismiss-on-one-side, per-app filters, OTP handling | 2026-11-03 | POSTPONED (owner decision; companion track) |
| FO-33 | Message companion: SMS/MMS read and reply on the PC; chat-app replies through notification RemoteInput, no history import | 2026-11-03 | POSTPONED (owner decision; the default-SMS-app question is unresolved) |
| FO-34 | Call companion: incoming-call alert, caller identity, answer/decline/hang up, call log, dial from the PC | 2026-11-03 | POSTPONED (owner decision; full control needs the default-dialer role, which is a product decision) |
| FO-35 | Continuity extras: link/map/video handoff, now-playing control, phone as webcam/speaker, photo browser, phone storage in Explorer, PC Deck | 2026-11-03 | PARKED behind FO-31..FO-34 (each is a separate product surface) |

---

## FO-01 — QR first contact (DR4)

**What.** A device shows a QR code carrying `flash://<ip>:<port>/<deviceId>/<full identity fingerprint>` plus a one-time
pairing nonce. Scanning it dials that address and pairs with the fingerprint pinned out of band, which is stronger than
the 6-digit code and needs no discovery at all.

**Why parked.** Owner priority (2026-09-29): finish DR2, DR3, DR5 first. The QR path also brings new dependencies
(CameraX and a decoder on Android, QR encoding on desktop) and a new UI component that must be researched first (§34).

**What the project assumes meanwhile.** First contact needs either discovery (mDNS, beacon, and once built the broadcast
beacon and the subnet sweep) or **Connect by IP**. DR5's "No devices found" hint therefore offers *Scan network* and
*Connect by IP* only; the *Show QR* action in the plan's wording is left out until this ships.

**Bring it back when.** Field reports show people who cannot pair because no discovery source reaches the peer, or the
owner wants camera-based pairing for its own sake.

**Read first.** `docs/network/DISCOVERY-RESILIENCE-PLAN.md` §3.3 D and §4 DR4; ADR-047 (needs an amendment for the
dependencies before any is added); ADR-042 (pairing v2: the QR supplies the pin, the commit and reveal still run);
ADR-043 (third-party notices). Owner decision D3 recommends ZXing + CameraX (Apache-2.0, no Play services), not ML Kit.
A UI component doc under `docs/ui/` must reach DESIGNED before implementation.

---

## FO-02 — Bluetooth (BLE) discovery (DR6)

**What.** Advertise a short rotating id and the IP:port over BLE; a scanner that recognises a paired peer hands the
address to the connection planner as a dial hint.

**Why parked.** It was always conditional on DR0's failure matrix (MEAS-07), which is itself an owed device measurement,
and it costs a steady scan/advertise drain plus new permissions. Owner priority (2026-09-29).

**What the project assumes meanwhile.** A network that passes unicast but blocks both multicast and broadcast is covered by
DR3 (the subnet sweep, manual and automatic), not by a radio. A device pair with no shared IP network at all is not
discovered (that is FO-03).

**Bring it back when.** MEAS-07 or field reports find networks where the sweep is unacceptable (larger than /24, client
isolation that still allows unicast to known addresses) and multicast and broadcast both fail.

**Read first.** Plan §3.3 G. Android only (JVM BLE would need WinRT through JNA). `BLUETOOTH_SCAN`/`BLUETOOTH_ADVERTISE`
on API 31+, location below 31: check current Android docs (AGENTS.md §13). Needs its own ADR. Rotating ids tie in with
audit S9. `CompositeDiscovery.PRIORITY_ORDER` already reserves the `BLE` rank.

---

## FO-03 — Wi-Fi Direct transport (DR7)

**What.** The project's original second path (AGENTS.md §2, §15): `WifiP2pManager` discovery and group formation, then IP
connectivity handed to the same `ConnectionManager` and transfer engine. Wi-Fi Aware only after that.

**Why parked.** Owner priority (2026-09-29). It is a transport, not a discovery source, so it needs its own plan
(`docs/network/WIFI-DIRECT-PLAN.md`, **not yet written**) and physical-device testing across group-owner behaviour.

**What the project assumes meanwhile.** Both peers must share an IP network (Wi-Fi, hotspot or Ethernet). `WifiP2pManager`
has no references in the code (verified 2026-09-24). Owner decision D5 ("does Wi-Fi Direct come right after DR?") is
answered: **no, it is parked**.

**Bring it back when.** The owner wants transfers between phones with no shared network as a headline feature.

**Read first.** AGENTS.md §15; plan §3.3 H; ADR-054 (WebRTC on Android already sees local-only links such as a hotspot
and a Wi-Fi Direct group, so calls should follow once the link exists). Do not assume the same device becomes group owner
or the same IP behaviour across devices.

---

## FO-04 — Group file sending: fan-out cost and a revamp of file sending

**Current status (2026-11-15).** Group swarm is wired in production under [ADR-071 and FSW1](protocol.md#group-swarm-wire-fsw1-v1-adr-071-implemented-device-checks-owed). The original proposal below records the earlier sender-direct model. The unified file and folder batch design in FA-5 remains open.

**What.** Today a group attachment is sent by the sender to each member separately: `sendGroupAttachment` creates one
`GroupDeliveryEntity` per recipient, and each recipient re-requests the bytes sender-direct (no chunk relay; see
`docs/group/phase-3-hardening-and-scale.md` §3). At N members the sender uploads the file N−1 times. The owner also wants
the **sending of files itself revamped** later, not only its group case.

**Why parked.** Owner decision (2026-09-29): the trust model and the session cap come first; the fan-out cost and the
send-path revamp are a later optimization.

**What the project assumes meanwhile.** Group attachments keep the per-recipient model. That is fine at 6 and gets
expensive at 20 (a 100 MB file is about 1.9 GB of upload from one phone). **Consequence for the trust-model work:**
ADR-044 already says to revisit "if attachments in groups land" because of this; that revisit is what this item is. Raising
groups to 20 (ADR-044 V2) does not wait for it, but the cost is known and accepted.

**Ideas on the table (none chosen).**
- A relay design: members that already have the file serve the chunks (swarm-style), with the sender as the seed.
- A designated forwarder (`phase-3-hardening-and-scale.md` §5 sketches this for voice).
- Per-member resume state on the sender, capped concurrent uploads, and queuing by tier and battery.
- A broader revamp of the send path: resume, chunking and per-peer scheduling as one design, not a group patch.

**Owner's swarm idea (2026-10-02, recorded, not chosen, no code).** The owner described the relay design above more
concretely: the sender hands the file to **only two members**; those two pass pieces on to others, and so on, like a torrent.
Requirements as stated:
- A member can **receive different pieces from several members at once**.
- If a source drops, **another member holding that piece takes its place**; the transfer does not restart.
- The **sender may go offline** after sending only part of the file (for example half to one member): that member shares what it
  has with the next member, who shares with the next.
- Shown as a diagram on slide 9 of `Flash Progress Update (12 slides).pptx` (a presentation, outside the repo).

What already exists and would be reused: numbered chunks, SHA-256 verified per chunk before it is written, resume from the
persisted done-set (`TransferEntity`), multi-stream dispatch, groups of up to 20 with vouched members, session ceiling 24.
What would be new: (1) a per-member map of which chunks it holds; (2) a **sender-signed list of chunk hashes** so a relay cannot
substitute a chunk (a member that never talked to the sender has no other way to trust a piece; vouched members exist only since
ADR-044 V2); (3) choosing which member serves which chunk and re-assigning when a source drops; (4) member-to-member links, which a
group does not guarantee (ERROR-088 / ERROR-095 show a member may not reach every other member); (5) persistence of "pieces I hold
and may serve" for a member that is not the receiver of record.
Honest limit: a file can only complete while **every piece is held by someone who is online**. If half the file left the sender and
the one holder of that half goes offline too, the rest of the group is stuck until a holder returns. Also a trust question: a member
that serves pieces learns the file, so serving needs the same group membership gate as receiving (a removed member must stop serving).
FO-04 stays POSTPONED (ADR-056); nothing here starts it. It needs its own ADR first.

**Research and plan (2026-10-03):** `docs/transfer/TRANSFER-V2-SWARM-AND-MULTIFILE-PLAN.md` (libraries rejected as transport, the swarm's honest limits, the shared manifest + pull-wire foundation, FA-5 and the transport upgrade, phased with measurement gates). Plan only; this item stays POSTPONED until the owner decides.

**Bring it back when.** Groups above 6 exist in practice (after ADR-044 V2), or a user reports slow/failed group file
sends, or the owner opens the send-path revamp. It needs its own ADR before code.

**Read first.** ADR-044 "Revisit when" and Consequences; `RealFlashChatRepository.sendGroupAttachment` (~line 1165) and
`beginGroupAttachment` (~1642); `docs/group/phase-3-hardening-and-scale.md` §3 and §5; AGENTS.md §18 (large files, resume).

---

## FO-05 — Scale and battery measurement: PC6 / MEAS-02, and the choice of 32

**What.** 20 peers (the peer farm plus phones) in each discovery mode: battery per hour, the reconnect storm after a Wi-Fi
blip, delivery latency to a screen-off ECO phone. This is PC6 of `docs/network/PRESENCE-CONNECTIONS-PLAN.md` and ADR-044
phase V3, and TEST-BACKLOG **MEAS-02**. It is the measurement that would replace the plan's *(measure)* estimates and
decide PC7's final tuning, the default mode, and whether groups may exceed 20.

**Why parked.** Owner decision (2026-09-29): measurement is future optimization, so the rest of the presence and
connections plan is unblocked for immediate implementation.

**What the project assumes meanwhile (decided here, not measured).**
- Every number tagged *(measure)* in the plans stays an **estimate** and is documented as one. Nobody may cite it as data.
- The group size target for the trust-model work is **20** (ADR-044 V2). **32 stays parked**: ADR-044 makes it depend on V3,
  which is this measurement. Nothing implements or advertises 32 until FO-05 is done.
- The session cap (`SessionHardeningPolicy`, 24 since ADR-057; it was 8) is designed from the group size and the mode by reasoning, with the cost per
  session unmeasured; the values chosen are labelled estimates and revisited here.
- ECO's "about 1 minute" delivery bound is a design target, not a verified result.
- MEAS-01 (PC0, the baseline) is **not** parked by this decision. It stays in the measure-last list (owner decision P8).

**Bring it back when.** The owner wants to tune battery, raise the group size above 20, or trust ECO's bound. The rig
exists: [`docs/network/PC0-RUNBOOK.md`](network/PC0-RUNBOOK.md) (`:core:engine:peerFarm`, `tools/pc0/phone-baseline.ps1`).
Expect to handle ERROR-074 (Transsion freezes Flash at screen-off) first.

**Read first.** PC plan §4 PC6, PC7 and decision P8; ADR-044 phase V3; ADR-048 ("session cap stays a uniform 8 until PC6");
TEST-BACKLOG §5.


---

## FO-06 — Hotspot client isolation: phones joined to a phone's hotspot cannot reach each other

**What.** Owner report (2026-10-02): a mobile hotspot isolates the phones connected to it, so they cannot discover or connect to
each other. The repository already holds the same symptom: on an Infinix Hot 50 hotspot devices could not discover or connect to
each other (ERROR entry of 2026-09-30, which names the hotspot's client isolation as the likely cause; **not isolated by a
controlled test**). Earlier hotspot work (memory `nsd-hotspot-discovery`) found that a joined phone can open a connection to the
hotspot phone but the hotspot phone cannot open one to a joined phone. Android's hotspot documentation
(source.android.com, "Wi-Fi hotspot (Soft AP)", checked 2026-10-02) does not mention client isolation, so this looks like
phone-maker behaviour; which makers and models do it is **unknown** (MEAS-07 / HOT-01 measure it).

**Why it is not fixed by discovery.** mDNS, the DR2 beacon and the DR3 subnet sweep all need phone-to-phone packets; isolation
drops them. DR3 and Connect by IP cover networks that block multicast but allow unicast, not this.

**Options that need no server (none chosen, nothing built, owner has not prioritised).**
1. **Relay through the hotspot phone.** Every joined phone can reach it, so it forwards frames between joined phones. End-to-end
   encryption between the two phones exists (ECDH, HKDF, AES-GCM in v2.0.0-beta), so the relay sees ciphertext. Needs a routing
   frame in the protocol and an ADR; cheap for chat and files, heavy for calls (the host would carry every media stream; see the
   3-to-4 video limit).
2. **Wi-Fi Aware** (NAN). Official API from Android 8 (API 26), connects phones with no access point; needs hardware support
   (`FEATURE_WIFI_AWARE`, `WifiAwareManager.isAvailable()`) and may not work while a hotspot or Wi-Fi Direct is in use (official
   doc, checked 2026-10-02). `CompositeDiscovery.PRIORITY_ORDER` already reserves `WIFI_AWARE`; no code exists.
3. **Wi-Fi Direct** is FO-03.
4. **App-made local-only hotspot** (`WifiManager.startLocalOnlyHotspot`). The Android doc says it exists so that applications on
   devices connected to the hotspot can communicate with each other; no internet. Whether Transsion applies isolation to it is
   unknown; joining needs the network name and password and, for a client app, a `WifiNetworkSpecifier` request.
5. **Host the hotspot elsewhere** (a router, a laptop, another make of phone). Today's workaround; which hosts isolate is unchecked.

Always useful whichever is chosen: detect "same subnet, unreachable" and tell the user why instead of failing silently.

**Bring it back when.** The owner wants the hotspot case to work for phones that join each other, or HOT-01 shows which phones isolate.

**Read first.** `docs/network/DISCOVERY-RESILIENCE-PLAN.md` (DR0 matrix); ADR-056; ERROR entry of 2026-09-30; ERROR-079
(the hotspot host and WebRTC); `docs/testing/TEST-BACKLOG.md` HOT-01...HOT-03.

---

## FO-07 — Group invite link lifetime: expiry or single use

**What.** An invite link (`flash://g/1/...`) carries the group's secret in the clear, so whoever holds it can start a join request. It has **no expiry, no single-use rule and no binding to a person**. The only way to kill an old link is a group-code change (`changeGroupCode`, or removing a member), which rotates the secret; since 2026-10-06 (ERROR-115, ADR-083) the joiner is then told "This invite was replaced". With the join policy set to OPEN, anyone holding the link joins automatically; with APPROVE (the default) an admin still decides.

**Options (none chosen, nothing built).**
1. **Expiry** (for example 7 days): the link's `issuedAtMs` is already in the payload but is display-only today (`GroupInviteCodec`). Making it binding changes the wire meaning, so it needs an ADR and a golden-vector update; old builds ignore it.
2. **Single use**: the issuer remembers which links it handed out and refuses a second proof for the same link. Needs a link id in the payload and state on the issuer; breaks "share one link with a whole class".
3. **Per-person links**: an admin makes one link per invitee and the issuer binds it to the first device that proves. Heaviest; best for sensitive groups.
4. **Do nothing**: APPROVE is the default and rotation already revokes everything.

**What the project assumes meanwhile.** The link is a bearer credential; the UI should not call it private. Logs redact it (`flash://g/<redacted>`).

**Bring it back when.** The owner wants links that stop working by themselves, or a group is used where an open link is a problem.

**Read first.** ADR-073, ADR-082, ADR-083; `docs/security.md` section 10; `GroupInviteCodec.kt`; `RealFlashChatRepository.inviteFor` / `acceptInvite`.

---

## FO-08 — Joining by invite: pending-join row, saved address hints, approval timeout

**What.** Three loose ends of the join flow found on 2026-10-06 (investigation of what happens when a user takes an invite link):
1. **No persistent "pending join" row.** After Join the joiner sees a message once (toast / snackbar) and the group is not in the chat list until it is approved. Nothing shows "waiting for admin" afterwards (ERROR-114 known limit).
2. **Address hints are not saved.** `pendingInviteHints` is in memory: after a restart the hint dial is not repeated. The invite row is saved and the proof still starts when the inviter connects through discovery, so joining still works; only the dial-by-hint is lost. Hints are the inviter's LAN IPv4 addresses at link time, so they only help on the same network.
3. **`PENDING_APPROVAL` never expires.** A request nobody answers stays for ever on both sides; `cancelPendingInvite` exists but no screen offers it unless the join dialog is reopened.

**Why parked.** The owner has not chosen (2026-10-06); (1) is UI work, (2) is low value, (3) needs a policy (how long, and what the admin sees).

**What the project assumes meanwhile.** The status sentence (`inviteStatusSentence`) is the only place the state is shown.

**Bring it back when.** A joiner reports "I pressed Join and lost track of it", or the owner picks a timeout.

**Read first.** ERROR-113, ERROR-114, ERROR-115; `docs/testing/TEST-BACKLOG.md` section 4zf; `FlashJoinGroupDialog` (`pendingStatusSentence`, `onCancelPendingJoin`).

---

## FO-09 — Organisation realms: a private protocol identity so only an organisation's devices find and talk to each other

**What.** An organisation would set its own "realm" so that only devices holding the same realm discover and talk to each other (discussion 2026-10-07, nothing built, no ADR yet). Today every Flash install shares one network identity: the mDNS service type `_flash-transfer._tcp` (`JmdnsTransport.DEFAULT_SERVICE_TYPE`, a constructor parameter), the UDP multicast group `224.0.0.168`, the TXT record keys (`TxtCodec`) and `PROTOCOL_VERSION = 1` in the HELLO.

**Three meanings of "change the protocol" (the discussion's conclusion).**
1. **Partition discovery only**: a different service type / multicast group / port per organisation. Cheap, stops accidental mixing, but it is obscurity: anyone with the APK can read the constants. Not a security boundary.
2. **Realm secret (recommended shape)**: an organisation secret set at runtime (managed app config, Windows policy, QR or join code). Discovery advertises only a hashed, rotating realm tag. Before pairing or any chat frame both sides prove they hold the secret, reusing the group-secret proof machinery (`GroupSecret`, `GroupProof`, bound to the TLS session). A strict-mode device refuses everyone else, including inbound dials. A `rm1` feature token in the HELLO lets old builds be refused cleanly.
3. **True wire fork** (different framing or magic bytes): rejected. It adds no isolation beyond option 2, breaks interop with future Windows/Linux/Rust clients and doubles maintenance.

**Staging idea.** R0 make the discovery identifiers configurable. R1 handshake gate with the realm proof plus `rm1`. R2 admin-signed device enrolment and revocation (a shared secret cannot revoke one lost phone; a realm admin key signing device certs, like `MemberCert`, can). R3 scale beyond 24 sessions and across subnets (mDNS does not cross VLANs; needs unicast hints or a directory), which conflicts with ADR-056 / FO-05.

**Open questions that change the design.** Is the threat accidental mixing or a hostile device on the LAN (hostile makes R2 mandatory)? How many devices and are they on one subnet? Must one lost device be removable without rotating everything? Are realm members auto-trusted or do they still pair (auto-trust is a trust-model change needing an ADR)? Who administers a realm (admin phone, desktop tool, MDM)? Can a device be in a realm and also pair personally?

**Update 2026-10-07 (same day, later):** the staged design now lives in `docs/ENTERPRISE-HYBRID-PLAN.md` (E0 = R0, E1 = R1, E2 = R2, E3 = R3), merged with the hybrid server draft, which makes the hub an *optional* stage (E4) and adds bridges (E5). Owner context stated that day: the target is the **Ghana military** (closed administered fleet, possibly no internet). The open questions below are carried as decisions D-E1...D-E7 there. Still nothing built and no ADR accepted.

**Why parked.** The owner asked for it to be recorded here (2026-10-07), not built.

**What the project assumes meanwhile.** One public Flash network; trust comes from pairing (ADR-042) and signed groups (ADR-044, ADR-073/074).

**Bring it back when.** An organisation wants private deployment, or the owner decides to target managed fleets.

**Read first.** ADR-042, ADR-044, ADR-056, ADR-057, ADR-073/074; `docs/security.md` section 10; `JmdnsTransport.kt`, `TxtCodec.kt`, `MulticastTransport.kt`, `WsTransferMessages.kt`; `docs/developer-guide/scenarios/scenario-2-custom-extensions.md` (`FlashCrypto`).


## FO-10 — New-member history: ask before syncing, and an admin rule for how much history a new member gets

**Current status (2026-11-15).** Android and desktop show the join-history choice, apply the signed ceiling and page through catch-up (ADR-100). The original behavior and proposal below are historical. Device acceptance is tracked under GSY.

**Owner idea 2026-10-07:** when a member is added, offer to sync past messages and the files of the last seven days.

**What exists.** A new member automatically receives what the others still hold: text of the last 24 h (up to 100 rows per request) and swarm file offers of the last 7 days (ERROR-120/121). There is no prompt and no admin rule; the new member cannot decline and the group cannot restrict it.

**Idea.** A signed group setting "history for new members: none / 24 h / 7 days" (the GM-9 signed settings carry it) and, on the new member's side, a one-time card "Catch up on recent messages and files?" with the window. Files still need Accept; text could be hidden until chosen. Privacy gain: an admin can keep older content from newcomers.

**Why not now.** Needs a decision on what "none" means for files already fetchable, and a wire-compatible setting. Built only when the owner asks.

**Read first.** ADR-074 (signed group settings), ADR-090, ADR-091, `RealFlashChatRepository.handleSyncRequest`, `GroupPolicy.SYNC_TTL_MS`.


---

## FO-13 — Hub revocation list as hashed device ids

**What.** `GET /api/v1/revocations` is public (rate limited per address) so a revoked device, which has no login, can still confirm its own revocation. It therefore lists every revoked device id in the clear. Option B of ADR-127 P-1: serve `SHA-256(serverId | deviceId)` per entry; a device hashes its own id and looks for it; outsiders learn nothing readable. The root signature still covers the whole list.

**Update 2026-10-14: BUILT (ADR-129).** List v3 carries `revokedDeviceHashes`; see `docs/protocol.md` "Hub round 2026-10-14". Hub and clients must be updated together (an older client ignores a v3 list). The text below is the original parking note, kept as history.

**Why parked.** Owner decision 2026-10-13: leave it. Revoked ids are not secrets by themselves and the endpoint is rate limited.

**What the project assumes meanwhile.** The list holds plain ids (`docs/protocol.md` "Hub REST contract", `docs/security.md` "Public information"). Do not publish the hub address where "which device ids were removed" matters.

**Bring it back when.** Before a general release, or when a customer asks that revoked ids stay private. It changes the list format (a version bump of `RevocationList`), `SqliteRevocationService`, the client check in `HubCredentialVerifier`/`HubSession`, and the golden vectors in `:core:hub-protocol`.

**Read first.** ADR-127 P-1, ERROR-335, ERROR-336, `core/hub-protocol/.../RevocationList.kt`.

---

## FO-14 — Phone as co-signer for the most dangerous admin actions

**What.** Today a step-up confirmation (revoke a device, install a delegation, create an admin, replace the signer) is signed by a key in the administrator's browser. Option C of ADR-127 P-2: keep that for everyday actions, but require the administrator's enrolled phone (hardware-backed key, approval by QR or push) for `delegation.install`, `admin.create` and signer replacement.

**Update 2026-10-14: BUILT (ADR-131)** except the QR transport: server, console card "Approver phone", hub client (`fetchApprovals`, `submitApproval`) and a Settings dialog "Approve admin requests" on Android and desktop. Device checks `APPR-01`...`APPR-08`. The text below is the original parking note, kept as history.

**Why parked.** Owner decision 2026-10-13: browser key only for now.

**What the project assumes meanwhile.** A stolen browser key plus a stolen session can take over the hub. The recovery-code rule of REV-11 limits only signer replacement. Run the console only on a trusted workstation, over a tunnel or an authenticated proxy.

**Bring it back when.** The hub holds a real organisation, or before general release. Needs an approval transport (QR first, no push dependency), a phone-side screen in the app, and a loss path (the recovery code).

**Read first.** ADR-127 P-2, ERROR-390, `StepUpAuth.kt`, `docs/ui/hub-admin-console.md`.

---

## FO-15 — Hub database encryption

**Update 2026-10-14:** FO-15a (mailbox payload column sealed with `data.key`) is BUILT (ADR-130). FO-15b (whole database file) stays postponed. The text below is the original parking note, kept as history.

**What.** Mailbox payloads and the directory sit readable in `flash-hub.db`; only TOTP seeds are sealed (`enc1:`, REV-03). Options: encrypt just the mailbox payload column (small), or the whole file with sqlite-jdbc-crypt (the willena driver is already preferred in `resolveDriverClass`; needs a native driver per target, key hand-over and migration).

**Why parked.** Owner decision 2026-10-13: if it takes long, leave it; the owner wants to test first. Not started.

**What the project assumes meanwhile.** The operator uses full-disk encryption and owner-only file permissions (REV-03). Sealed 1:1 messages (ADR-126) are ciphertext inside the row anyway; groups are not sealed yet.

**Bring it back when.** A customer asks, or group sealing is still missing at release.

**Read first.** ADR-127 P-4, `docs/security.md` "Hub review round", `SecretBox.kt`.

---

## FO-16 — Several devices per member

**What.** The hub treats every enrolled device as its own member; a person with a phone and a desktop appears twice and has two sealing keys. A real account model touches the directory, group membership, mailbox fan-out, revocation and sealing.

**Why parked.** Owner decision 2026-10-13: one device per member.

**What the project assumes meanwhile.** One device per member everywhere (directory rows, group rosters, sealing pins). A second device must be enrolled as a second member.

**Bring it back when.** A pilot needs a phone and a desktop for one person. Write a design first (ADR) before touching `:core:enterprise` classes.

**Read first.** ADR-127 P-5, ADR-124, ADR-126, `docs/plans/CORE-ENTERPRISE-EXTRACTION-PLAN.md` (extraction done 2026-10-13, ADR-128).

---

## FO-17 — Group roster and secret for hub-only members

**What.** Group membership frames (roster, group secret, join proofs) travel over the LAN mesh. A colleague reachable only through the hub never receives them (CLI-16, ADR-123). Decided direction (owner 2026-10-13, option A): members hand the roster and secret to a hub-only member as sealed hub messages (the hub cannot read them), built after group sealing exists. Until then hub-linked groups stay directory groups without the secret layer (option C).

**Why parked.** It depends on group sealing, which has no design yet (ADR-126 "not built").

**What the project assumes meanwhile.** A hub-only member sees the directory group and can chat in it only in the readable, opt-in form, and the app says the hub can read it.

**Bring it back when.** Group sealing is designed.

**Read first.** ADR-123, ADR-126, ADR-127 P-7, ERROR-266, ERROR-362.

**Update 2026-10-14:** the owner asked for offline (LAN) operation of hub-joined groups and accepted ADR-135 (the hub-signed roster statement; no group secret on the hub, no group sealing needed). This item is therefore `ABSORBED` for the offline/LAN need by `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md` section 10; the part about confidentiality of group messages continues as **FO-27**. The text above stays as history. Do not delete this item.

---

## FO-18 — Multi-organisation

**What.** One person belongs to two organisations (for example a contractor) and switches between them. Today the app stores one `EnrollmentCredentials`, one directory snapshot (Plan B binds it to a single root fingerprint and deletes it on re-enrol) and one hub session.

**Why parked.** Owner decision D6, 2026-10-14. It touches enrolment storage, the trust tier (ORG is "member of *the* organisation"), the directory/announcement caches, notifications and the Hub tab (an organisation switcher).

**What the project assumes meanwhile.** One organisation per device. Enrolling into another hub requires leaving the first (the snapshot, announcements and hub groups are deleted). The plans store an `orgRootFingerprint` next to every cache so a later multi-organisation change can key them by it.

**Bring it back when.** A real user needs two organisations at once. Write an ADR first; reread ADR-120, ADR-134 and FO-16.

**Read first.** `docs/plans/FLASH-HUB-INTEGRATION-ROADMAP.md`, ADR-120, ADR-134, FO-16.

---

## FO-27 — Group message encryption

**Current status (2026-11-15).** [HR10](plans/HUB-READINESS-REMEDIATION.md) implemented epoch-key encryption for Hub-relayed group messages. Device acceptance is HR10-DEV-01. The earlier sender-key proposal below is historical. Sealed announcements remain FO-24.

**What.** Today a group has **no message key**. The group secret of the GM track (`:core:security:group`) is only a membership proof (a MAC challenge), never used to encrypt. Group messages between phones on the LAN are protected hop by hop by TLS with pinned device identities, which is real encryption in transit and invisible to the hub. A group message that travels **through the hub** (opt-in, default off) is readable by the hub, and so are announcements (plaintext by owner decision D5). One-to-one hub messages are different: they are already sealed end to end to the recipient's sealing key (ADR-121/124/126).

**Idea (not a design).** Sender keys: every member generates a chain key per group and hands it to each other member through the already sealed one-to-one channel; group messages are encrypted with a key derived from the sender's chain (AES-GCM, ratcheted per message for forward secrecy); the hub relays ciphertext. On removal, every remaining member makes a new chain and sends it only to the remaining members; a joiner receives the current chains but not the history (history sync, ADR-100, would need its own rule). The GM secret stays a membership proof; the two jobs (who may join, who may read) stay separate.

**Why parked.** It is a protocol project of its own: key distribution and loss recovery (a member that missed a key message), ordering and out-of-order delivery, removal and rotation races, late joiners, one-device-per-member assumption (FO-16), the swarm file path (FSW1 content keys), history sync, announcements (FO-24) and a UI that tells the truth in both states. The owner chose to ship offline trust and the roster statement first.

**What the project assumes meanwhile.** LAN group messages: encrypted in transit, not seen by the hub. Hub-relayed group messages and announcements: readable by the hub, and the UI says exactly that (Plan B section 9 `org_group_unsealed`).

**Bring it back when.** The owner wants end-to-end confidentiality for groups on the hub path, or announcements that the hub operator must not read. Write an ADR first. Reread ADR-044, ADR-070..076 (group membership), ADR-121/124/126 (sealing), ADR-135, FO-17, FO-24 and `docs/security.md` "Hub sealing key and changed-key policy".

**Read first.** `core/security/.../enterprise/HubSealing.kt`, `core/messaging/.../hub/DirectoryHubSealing.kt`, `docs/security.md` sections 10 and the hub sealing section, `docs/protocol.md` "Group membership v1".

---

## FO-19..FO-26 — Hub feature ideas not decided

Listed in the table above. None is scheduled. Notes for whoever picks one up:
- **FO-19 acknowledge-required announcements:** the `announcement` table has `kind` and `flags` columns reserved for this; it needs a per-user read/ack table, a report in the console and a privacy statement (who sees who acknowledged).
- **FO-20 scheduled announcements:** server-side `publish_at` plus a worker; push at publish time; the console must show the schedule in the user's time zone.
- **FO-21 attachments:** reuse the transfer engine over the hub, size limits, virus-scan question for the operator.
- **FO-22 reactions/comments:** changes the one-way nature; moderation needed.
- **FO-23 org chart:** a reporting-line model and privacy rules; not in the directory today.
- **FO-24 sealed announcements:** needs group sealing (ADR-126 "not built"); loses server-side search and console preview for the sealed ones (owner D5 chose plaintext for that reason).
- **FO-25:** remote wipe needs a command channel and a cooperating client; out of office needs presence privacy rules; file drop needs department-scoped inbox rules.
- **FO-26:** audit view scoped to a department; revocation rights for heads need an ADR-136 amendment.

## FO-29 — No plaintext fallback for binary frames (SEC-D07-05)

**Status:** POSTPONED 2026-10-23 by owner decision (ADR-226 addendum). Audit: `docs/audit/security-2026-10-22/D07-inbound-routing-and-transfers.md`.

**The problem.** A binary frame on a session that holds a session key may still arrive as plaintext, and the router accepts it
(`FlashInboundRouter:360`). Two consequences: traffic can be forced back to plaintext by whoever sits on the path, and
`FlashTransfer.isEncrypted` (shown in the UI) is a property of the session, not a fact about this frame.

**What the fix needs first.** A survey of every binary sender: swarm (`:core:swarm`), PTT audio and `WsSession.send`. Only the
senders that always encrypt may take part in a "a key exists ⇒ plaintext binary is refused" rule without breaking anything; the
rest either start encrypting or are listed as exceptions with a reason.

**Revisit when:** the sender survey exists and there are two phones to check the swarm and PTT paths on a session with a key.

## FO-30 — Linux key vault passphrase (SEC-D01-01)

**Status:** POSTPONED 2026-10-23 by owner decision (ADR-226 addendum). Audit:
`docs/audit/security-2026-10-22/D01-key-storage.md`.

**The problem.** When D-Bus Secret Service is absent, `KeyFileVault` stores the master key in `vault.key` next to the encrypted
identity key and database. Anyone who copies the folder gets everything; the encryption only defeats a partial copy.

**Sketch of a fix.** On first start without a Secret Service, ask for a passphrase, derive the master key (Argon2id) and keep it
in memory for the session; a "remember on this machine" option may still write a file, clearly labelled. Needs a wrong-passphrase
path, a change/recover story and a decision on what happens when the vault is opened by an unattended service (PTT daemon).

**Revisit when:** the Linux target becomes real work (FO-11) — it currently only has `LNX-*` device checks and L0 done.

## FO-28 - Radio walkie-talkie voice bridge (old radio Modes 3 and 5)

> **2026-11-15 research.** If reopened, the proposed progression is vendor RFCOMM audio → receive-only Flash PTT → controlled talk-back → voice/data arbitration. See the [implementation plan](plans/RADIO-MODES-IMPLEMENTATION.md#mode-3--walkie-talkie-bridge) for the current evidence and hardware gates.

> **Partly SUPERSEDED 2026-10-23 (ADR-225):** hearing and talking through the radio's own audio channel is now built (`docs/network/RADIO-AUDIO.md`, device checks owed). The *bridge* (Flash chat/PTT <-> radio audio) described below is still not built and still needs an owner decision.

**Status:** PARKED. Dropped from Plan R by the owner on 2026-10-18 (ADR-210 ACCEPTED). Do not start unasked.

**The idea.** Cross-patch Flash push-to-talk voice to a conventional analog handheld (VR-N76 class) over Bluetooth Hands-Free audio, so Flash users could talk to ordinary walkie-talkies. Mode 5 combined it with chat and relay.

**Why it was dropped (spike BT-R10, stream R-audio, evidence in ADR-210, EXP-070, ERROR-730):**
- Bluetooth Hands-Free has no transmitter-key command; the only hands-free option is the radio's VOX (100-300 ms clipping, squelch tails, noise triggers).
- Bluetooth voice is 8 kHz narrowband; whether received radio audio reaches the phone or PC is unproven (RADAUD-03).
- Windows keeps the radio's hands-free endpoint "unplugged" (0x8) until an app opens a communications stream.
- Analog simplex has no floor control: the bridge can talk over other stations ("doubling"), and Flash voice would go out as clear analog audio, which defeats the encrypted Profile M.

**Revisit when:** a radio offers digital voice over Bluetooth SPP/BLE (DMR or P25 style packets), or exposes channel-busy / carrier-sense telemetry over its serial or Bluetooth API.

**Where to start if revisited:** ADR-211 (module seam, floor arbitration, unencrypted-badge rule, status NOT USED), ADR-212 (Windows Core Audio and Android SCO routing), the debug-only probes from R-audio (`:desktop:radioAudioProbe`, `RadioAudioActivity`), `logs/streams/R-audio/runbook-BT-R10.md` and the owed RADAUD-01..04 tests.

---

# Companion cluster (FO-31..FO-35) — clipboard, notifications, messages, calls

**Why parked (owner, 2026-11-03).** The current work is the optimization programme and the measurement
baseline. Clipboard parity and the NectarLink-style companion surface (notifications, messages, calls)
are a **second product surface**: each needs a platform gate, a per-device consent model, a desktop UI
and new tests. They are recorded here so they are not lost, not cancelled.

**The structural difference from NectarLink.** NectarLink reaches the privileged versions of these
features through its optional **Elevated** tier: its own code runs as the `shell` user via on-device
wireless-debugging pairing, which grants `MANAGE_ONGOING_CALLS` and background clipboard access.
Flash has **no ADB/Elevated tier by owner decision** (wireless-first, no cable). Therefore:

- Some features are fully reachable without privileges: notification listening and replies, call-state
  observation, SMS read/reply with runtime permissions.
- Some are reachable only in a reduced form: clipboard capture while Flash is in the foreground; call
  alerts rather than answer/decline.
- Some need a user-chosen system role (default SMS app, default dialer). That changes what Flash is as
  a product and must be an explicit owner decision, not a side effect of a feature.

**Shared prerequisites before any of them start.**

1. **A companion capability gate** in the existing `PeerTrustPolicy` style: one switch per feature per
   paired device, default **off**, nothing offered until both ends advertise it. Reuse the capability
   registry proposed in the 2026-11-03 review (`docs/audit/2026-11-03-nectarlink-comparative-review.md`);
   do not add a fifth ad-hoc HELLO token.
2. **A service decision**: reuse the existing `connectedDevice` foreground service where possible. Do
   not add a second always-on service for a feature that can ride the current session.
3. **One probe namespace** (`companion.*`) and one redaction rule: notification text, SMS bodies, phone
   numbers and clipboard content are **never** written to logs. Log counts, package names (hashed where
   practical) and timings only.
4. **Retention per feature**: clipboard history and notification history are off by default; when on,
   encrypted at rest, capped, and clearable from Settings.
5. **Hub path is text/sealed payload only.** Never send clipboard images, call audio or media through
   the hub.

## FO-31 — Clipboard parity

**What.** Copy on the phone, paste on the PC, and the reverse; text and images; an optional encrypted
recent-items history; a sensitive path that excludes password-manager and one-time-code content.

**Platform ceiling without an Elevated tier.** Android 10 (API 29) and higher: *"Unless your app is the
default input method editor (IME) or is the app that currently has focus, your app cannot access
clipboard data."* (verified 2026-11-03,
`https://developer.android.com/about/versions/10/privacy/changes#clipboard-data`). Flash is neither an
IME nor focused while in the background. Consequences:

- **Phone → PC automatic capture** is only possible while a Flash activity is in the foreground, or
  through a user-initiated action (share sheet, Quick Settings tile, widget, notification action).
  Background parity needs an IME/default-assistant role or a privileged helper; both are out of scope
  unless the owner chooses them.
- **PC → phone** is the easier direction: writing the clipboard is not under the same read restriction,
  but OEM background-write policy varies; measure on the target phones.
- A custom Flash keyboard (IME) would unlock background capture and is a much larger product decision;
  do not treat it as a clipboard detail.

**Design notes.** Set `ClipDescription.EXTRA_IS_SENSITIVE` on Android 13+ (and the legacy
`android.content.extra.IS_SENSITIVE` below 33) so sensitive clips never appear in the system preview;
skip clips whose description is sensitive; cap image bytes (for example 16 MiB) and downscale;
deduplicate by hash; never sync a clip that matches a password-manager package or an OTP pattern.
History is opt-in and encrypted; the pairwise TLS session carries the payload, so the hub is not
involved.

**Revisit when:** the owner wants the companion track and accepts either foreground-only automatic
capture or an explicit manual "send clipboard" action. Start with manual send; automatic capture only
after a device test proves the foreground rule on the target Android versions.

## FO-32 — Notification mirroring

**What.** Phone notifications on the PC: app, title, text, time, icon, conversation grouping; inline
reply and notification actions; dismiss on one side clears the other; per-app allow/block; a "Copy
code" affordance for one-time codes; a per-app quiet rule.

**Platform path.** `NotificationListenerService` with the user-granted "Notification access" setting;
no runtime permission. Replies use the notification's own `RemoteInput` and `PendingIntent`
(`Notification.Action`), so Flash can only reply where the source app offered a reply action.
Ongoing, media and foreground-service notifications are filtered by default. Sensitive/OTP content
depends on the OS version, the source app's flags and the installer; test on Android 12–16 and do not
promise OTP parity until measured.

**Security.** This is the most sensitive surface in the cluster. Per-app filters, no content in logs,
no hub relay, no history by default, and a visible "what the PC can see" screen. A notification the
system marks sensitive stays on the phone.

**Revisit when:** the companion track is greenlit and FO-31's consent/gate work exists. This is the
best first companion feature because it needs no system role and no default-app change.

## FO-33 — Message companion

**What.** SMS/MMS conversations on the PC; read, reply, send a picture; plus replies to chat apps
(WhatsApp, Telegram, Signal, RCS) **through their notifications**, not a unified history.

**Platform ceiling.** Reading SMS needs `READ_SMS`; sending needs `SEND_SMS` (both dangerous and
restricted; sideload grants are possible, but the Play policy is not the only constraint). Full
conversation sync and writing the SMS provider require the **default SMS app** role
(`Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT`; verified 2026-11-03,
`https://developer.android.com/guide/topics/permissions/default-handlers`). MMS adds carrier/APN and
size limits. Chat apps expose no public history API: only the notification-derived thread and
`RemoteInput` replies, no attachments and no history import. Do not promise RCS/WhatsApp "parity";
NectarLink's own inbox is notification-derived for those apps.

**Split the work.** M1: SMS read/reply with `READ_SMS` + `SEND_SMS`, no default role, send only through
the system SMS API. M2: full SMS app (default role) — a product decision, a new role, and a privacy
policy; do not start it as a feature. Chat-app replies are M1.5 and depend on FO-32.

**Revisit when:** the owner answers "may Flash become the default SMS app, or only a companion that
reads and replies with permissions?" Record the answer as an ADR before any code.

## FO-34 — Call companion

**What.** See an incoming call on the PC with caller identity; answer, decline or hang up; browse
recent calls; dial a number or contact from the PC.

**Platform ceiling (verified 2026-11-03).** `TelecomManager.acceptRingingCall()` and `endCall()` are
**deprecated since API 29**; the official reference says companion apps (wearables) should use
`InCallService` instead (`https://developer.android.com/reference/android/telecom/TelecomManager`).
Full in-call control requires the **default dialer** role (`RoleManager.ROLE_DIALER`) or a
privileged/companion path. Without ADB/Elevated, the realistic Flash scope is:

- observe call state (`READ_PHONE_STATE` / `TelephonyCallback`) and show an incoming-call alert with
  the number/contact;
- open the system dialer (`ACTION_DIAL`) or place a call the user confirms (`ACTION_CALL`);
- silence the ringer (`TelecomManager.silenceRinger()`);
- the call log needs `READ_CALL_LOG` (restricted).

Answering/declining from the PC is **not reliable** without the dialer role; do not design the UI
around it until a device test proves a supported path on the target Android versions.

**Security.** Caller ID and call metadata are sensitive; no call recording; no auto-answer; no hub
relay. If only alerts ship, the UI should say "Flash is not your dialer".

**Revisit when:** the owner decides between (a) alert-only companion, (b) default-dialer Flash, or
(c) no call feature. Option (b) is a product-level change and needs its own ADR, not a line in this
list.

## FO-35 — Continuity extras

**What.** Link/map/video handoff at the same timestamp; now-playing metadata and transport; phone as
webcam/speaker; photo browser; phone storage in Explorer; PC Deck from the phone.

**Why parked behind the four above.** Each is its own surface with its own platform gate
(CameraX/MediaCodec plus a Windows virtual-camera driver for webcam; MediaProjection for mirroring;
MediaSession for now-playing; SAF/MediaStore for photos and storage). NectarLink ships them, but on a
Windows-only Qt app and with an optional privileged tier. Adding them before the companion gate and
the measurement baseline exists would multiply untested surface area.

**Revisit when:** FO-31..FO-34 are decided and at least the first two are device-verified; then pick
one, not the set.

## FO-36 — Desktop hardware video encoding and H.264 (H3–H5 of the call hardware plan)

**2026-12-13 — H4/H5 approved and wired (ADR-403).** GPU-only send required. Stock webrtc-java 1.0.2
has a software fallback even when the GPU reports H.264. The desktop therefore sends VP8. The remaining
optimization needs a strict encoder API or a verified native variant without software H.264 encoding.
See `docs/plans/CALL-HARDWARE-VIDEO.md` §5 and CALLHW-07..12.

**Historical H3 update (2026-12-13).** Owner reopened H3 diagnostics. Linux synthetic H.264 decode passed and the observed
Cloudflare TURN chain verified against both new native jars (EXP-151, plan §4). CALLHW-07..09 remain.
At the end of H3 the two §3 answers were pending. The following hold and scope are superseded by ADR-403.

**Original status:** ON HOLD 2026-12-05 by owner decision. Plan: `docs/plans/CALL-HARDWARE-VIDEO.md` (H3, H4, H5 and its §3
questions). ADR-390 (phones prefer hardware H.264 between themselves; desktop legs stay VP8, 540p24, with the load governor) is
built and stays as it is.

**What is parked.**
- **H3**: a half-day runtime test of whether the current desktop (webrtc-java 0.19.0) can decode a phone's H.264.
- **H4**: upgrade the vendored webrtc-java from 0.19.0 to 1.0.2 for NVENC / Media Foundation H.264 on the graphics card, with
  `degradationPreference` and `VideoContentHint` (3–6 days plus devices; 1.0.2 drops 17 TLS roots, which must be checked against
  `turns:` relays).
- **H5**: the desktop advertises `hwv1` when the GPU factory reports hardware codecs.
- **The OpenH264 licence question.** The H.264 encoder statically linked into webrtc-java has no Cisco patent cover. The
  recommendation on file is to not negotiate software H.264 on the desktop and to take H.264 only from the GPU encoders after H4.

**Why on hold.** The owner put desktop video-call work aside for the Hub redesign. Desktop calls work today on software VP8 at
540p24 with the CPU and heat step-down. The remaining gain is CPU, not function.

**Revisit when:** desktop call CPU becomes the owner's priority again, or `CALLHW-03..06` show the desktop at sustained high CPU
on a normal call. Start with H3 and answer the two §3 questions before H4.
