# Flash Security Model

**Status:** Living document. Established 2026-08-22 during Phase P2 (`docs/core-upgrade-plan.md` §C2). Update whenever the security surface changes.

---

## JCA operation lifetime and public-key cache — Wave 4 review (2026-11-01, ADR-312/350)

- **Cache provider selection, not initialized keyed operations.** Android/JVM `PlatformCrypto` obtains a fresh
  `Cipher`/`Mac` from the selected `Provider` per keyed operation, and a fresh `KeyFactory` per parse. `Cipher.doFinal`
  restores the state established by `init`; `Mac.doFinal`/`reset` permits another MAC from the same initialized key.
  Those APIs do not promise key erasure, so a long-lived keyed ThreadLocal is not a provider cache (`ERROR-954`).
  Fresh operation objects also do **not** establish portable zeroization; ordinary application/provider/GC lifetime
  limits remain. The non-keyed SHA-256 ThreadLocal is reset; streaming hashers own independent digest instances.
- The synchronized public-key LRU has at most 1,024 entries. Its map key owns an immutable copied SPKI encoding, and
  parsing uses that exact snapshot (`ERROR-953`). Hashes select buckets; immutable byte equality decides identity.
  Cache membership never replaces signature verification, peer authorization, pairing or TLS pin checks.
- AES-256-GCM, key sizes, ECDSA/ECDH, nonce/AAD rules and wire formats are unchanged. Deterministic hub-file resealing
  applies only to the **same immutable chunk**, never changed plaintext with a reused key/nonce. No security suite
  is removed from every gate; common/security Android-host suites are explicit alongside JVM coverage (`ADR-314`).
- Raw log records can remain temporarily in bounded queues. Redaction before persistence is defence in depth, not
  permission to enqueue secrets; AGENTS.md §24's secret-logging prohibition still applies. Queue overflow, storage
  failure, forced termination and shutdown timeouts preclude a durable-log-delivery guarantee.

**Official contracts verified 2026-11-01:**
[Android Cipher](https://developer.android.com/reference/javax/crypto/Cipher),
[Android Mac](https://developer.android.com/reference/javax/crypto/Mac),
[JDK 21 Cipher](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Cipher.html),
[JDK 21 Mac](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Mac.html).
Initial Android WebFetch excerpts were truncated/navigation-only; full official-page extraction subsequently verified
those method contracts and Provider-object factory overloads. Host parity/concurrency tests verify behavior, not
zeroization. Physical Android providers remain `PERF-K05` TODO; performance figures remain NOT MEASURED.

## 1. Threat model (v1 scope)

| Asset | Threat | Mitigation | Where |
|---|---|---|---|
| Message content on disk | Device theft / forensic extraction | SQLCipher full-database encryption; key wrapped by AndroidKeyStore (wiring lands C7) | `:core:persistence` C1 |
| Message content on the wire (same LAN) | Passive sniffing / active MITM | TLS 1.3 with self-signed certs + TOFU fingerprint pinning (C4, planned) | `:core:network` C4 |
| Message content beyond a relayed/mesh hop (future, D5) | Malicious relay | Frame-level E2E over TLS (this phase, C2.7) — payload opaque to any intermediary | `:core:security/crypto/E2eFrameCodec` |
| Identity theft across reinstalls/backups | Cloned identity | Identity key non-exportable in AndroidKeyStore; excluded from Android backup (manifest flag at app layer) | `KeystoreFlashCrypto` |
| Evil-twin peer impersonation | MITM on first connection | Pairing v2 (ADR-042): commit-then-reveal nonces; the 6-digit code covers both TLS-pinned identity keys, both ephemeral keys and both nonces, so a MITM cannot force a match (≈10^-6). Each side refuses a pairing fingerprint that is not the key TLS pinned for that connection. Inbound TLS requires the client certificate (audit S1). Mismatch after pinning = hard fail + `PeerKeyChanged` | `PairingV2`, `PairingSessionStateMachine`, `TofuPinVerifier`, `WsFlashNetwork.inboundIdentityFailure` |
| Legacy trust flag abuse | Old "trusted" flag silently becoming a crypto pin | Legacy migration writes `LEGACY_UNBOUND_FINGERPRINT`; TOFU re-prompts on first contact instead of trusting blindly | `LegacyTrustMigration` |
| Group membership forgery / roster poisoning | Legacy groups (≤ 6, unchanged) have unsigned rows; V1a (2026-09-29) closed the cheap forgeries (F-1, F-2, F-4, F-5). **v2 groups (ADR-044 V1, built 2026-09-30, device check GT-02 owed):** an owner-signed charter, per-member owner-signed certs and per-message author signatures, so a paired member can no longer rewrite the roster, forge another member's message or take the group over. Vouched trust (groups of 20) is V2, not built | `docs/group/v0-threat-review.md`, `docs/group/v1-signed-membership-plan.md`, section 8 below |
| Group files between members that never paired; joining a group with its id + secret (**PROPOSED 2026-10-04, nothing built**) | Forged cancels and announcements, stolen or leaked invites, relayed proofs, removed members coming back | Signed swarm statements checked against the origin key; the group gate read per frame; a proof bound to both TLS keys; a rotation on every removal; an invite or pairing as the only charter roots. Full rows in section 10 | ADR-070 to ADR-075, section 10 below |
| Timing side channels on comparisons | Fingerprint/code oracle | All secret-material comparisons via `MessageDigest.isEqual` (constant-time) | `FlashFingerprint.constantTimeEquals`, `NumericComparisonCode.hashesEqual` |

Out of scope for v1: anonymity / metadata protection beyond the local network, forward secrecy across session-key compromise (see §4 Rekey), post-quantum.

## 2. Identity (C2.1–C2.3)

- **Identity key:** ECDSA P-256, alias `flash_identity`, generated in AndroidKeyStore. Purposes SIGN|VERIFY only, digest SHA-256 only. StrongBox-backed when available (API 28+, literal feature string `android.software.keystorestrongbox`), silent TEE fallback on `StrongBoxUnavailableException`/`ProviderException`. Biometric-enrollment invalidation disabled so identity survives fingerprint re-enrollment.
- **Certificate:** self-signed X.509 generated by the platform as part of keystore keypair creation (`setCertificateSubject/NotBefore/NotAfter`) and retrieved via `KeyStore.getCertificate(alias)` — zero extra dependencies (BouncyCastle rejected: multi-MB APK cost for capability we do not use, since trust comes from fingerprint pinning, not chain validation).
- **Fingerprint:** SHA-256 of the X.509-encoded identity public key (decision D3), displayed uppercase colon-grouped hex.

## 3. Pairing & TOFU (C2.5–C2.6; protocol v2 per ADR-042)

### 3.1 Current: pairing v2 (2026-09-23)

```text
I -> R : PAIR_REQUEST  v=2, fp_I, epk_I, commit_I = H(commit ‖ fp_I ‖ epk_I ‖ N_I)   (N_I hidden)
R -> I : PAIR_NONCE    fp_R, epk_R, N_R                                        (R reveals first)
I -> R : PAIR_REVEAL   N_I                   — R checks commit_I; only now does a code exist
code   = H(code ‖ fp_I ‖ fp_R ‖ epk_I ‖ epk_R ‖ N_I ‖ N_R) mod 10^6   (role-ordered, length-prefixed)
R -> I : PAIR_ACCEPT   — R's user compared both screens
I -> R : PAIR_CONFIRM  codeHashHex
R -> I : PAIRED        fp_R, epk_R — must equal what the code covered
```

- **Binding to the transport:** each side requires the peer's pairing fingerprint to equal the SPKI
  fingerprint TLS pinned for that peer on this connection (`FlashTrustStore.getPin`). Both are SHA-256
  of the same identity key's X.509 SPKI encoding (Android keystore alias / desktop `PersistedFlashCrypto`).
- **Session key:** ECDH over `epk_I`/`epk_R`, which the code covers, so a substituted ephemeral key
  shows up as two different codes.
- **v1 peers are refused** (`peer-update-required`); a v1 hello (no `v` field) makes the initiator tell
  the user to update the other device. Existing v1 pairings stay trusted but are shown **Not verified**
  (`FlashTrustStore.isVerified`) with a **Verify** action that runs v2.
- Failure reasons (all fail closed): `identity-mismatch`, `commit-mismatch`, `paired-material-mismatch`,
  `code-hash-mismatch`, `peer-update-required`, `invalid-fingerprint`.

### 3.2 SUPERSEDED: pairing v1 (kept for history — why it was replaced)

v1's code was derived from the two static fingerprints alone. With no nonce and no commitment, a MITM
could grind keys until both screens matched (~10^6 key generations). The code also covered neither the
ephemeral keys (the session key) nor the TLS-authenticated identity, so a relay needed no grinding at
all. Audit 2026-09-23, S2. The v1 flow was:

1. Initiator sends `PAIR_REQUEST{requestId, deviceId, name, model, fingerprintHex, ephemeralPubKey}`.
2. Responder consents → `PAIR_ACCEPT`. Both sides derive the **6-digit display code** identically: `SHA-256(lexicographicallySorted(fingerprintA, fingerprintB))`, first 5 bytes big-endian mod 10^6, `%06d` — symmetric by construction (Bluetooth SSP numeric-comparison precedent), so role order never changes the code.
3. Initiator proves it derived the same code with `PAIR_CONFIRM{codeHashHex}` (hash, not the code itself); responder verifies constant-time. Mismatch ⇒ session `Failed` (protocol violation), never `Expired`.
4. Responder completes with `PAIR_PAIRIED{fingerprintHex, ephemeralPubKey}`; both sides reach `Confirmed` and the peer is pinned in `RoomTrustedStore` with its fingerprint.
5. Timeouts are engine-owned (`PairingTimeouts`: request expiry 30 s default mirroring UI-032 countdown, per-side decision window configurable). Expiry is **neutral** (`Expired ≠ Failed`) per profile-ui.md semantics.

TOFU policy (`TofuPolicy.evaluate`): no record ⇒ `FirstConnect` (consent prompt); presented fingerprint matches pin ⇒ `Match`; anything else — including a *missing* presented fingerprint when a pin exists — fails **closed** (`Mismatch`). Revocation clears the pin; next contact re-prompts.

## 4. Frame-level E2E (C2.7, decision D4)

- **Key agreement:** ephemeral software ECDH P-256 keypairs exchanged during pairing (AndroidKeyStore `PURPOSE_AGREE_KEY` exists only since API 31 < our minSdk 24 — ephemeral keys are memory-only by design and need no hardware backing).
- **Derivation:** HKDF-SHA-256 (RFC 5869, extract-then-expand, info binds `"flash-e2e-v2"` context) over the shared secret → 32-byte AES-256 key.
- **Wire format:** `[12-byte random nonce | AES-GCM ciphertext+tag]`, AAD = protocol-version string, so frames cannot be replayed across protocol versions.
- **Nonce discipline:** 96-bit random nonces from `SecureRandom`; hard limit 2^32 encryptions per session key (NIST SP 800-38D random-nonce bound) — unreachable in practice at P2P message rates, enforced conceptually by per-pairing-session keys.
- **Rekey policy:** new ephemeral exchange on each pairing; automatic periodic rekey is **deferred to the mesh/relay workstream (D5, post-v1)** — direct TLS sessions already rotate keys at the transport level.
- Layering: E2E encrypts `FlashEnvelope.payloadJson` *inside* TLS. TLS protects the hop; E2E makes payloads opaque to any future relay.

## 5. Known gaps / debt

- Keystore path and E2E codec are JVM-tested via `SoftwareFlashCrypto`; **device verification of the Keystore impl is pending** (backlog item).
- `PAIR_DECLINE` has no wire frame yet — declining resets locally; peer sees expiry instead (documented in KDoc, wire encoding lands C4/C6).
- Backup-exclusion manifest flags belong to the app layer (C7 wiring).
- No forward secrecy across device compromise of a long-lived session key yet (accepted for v1 direct-P2P scope).

## 6. Binary Chunk End-to-End Encryption (`SecureBinaryFrameCodec` / `FSEC`)

File transfer chunk frames and receiver acknowledgements support binary-level payload encryption:

- **Envelope Header (22 bytes)**:
  - Magic (4 bytes): `FSEC` (`0x46, 0x53, 0x45, 0x43`)
  - Version (1 byte): `0x02` (Protocol Version 2)
  - Envelope Type (1 byte): `0x01` (`AES-256-GCM`)
  - Nonce (12 bytes): Cryptographically secure random nonce (`SecureRandom`)
  - Length (4 bytes, Little-Endian): Length of following ciphertext + 16-byte GCM authentication tag
- **Ciphertext**:
  - Algorithm: AES-256-GCM (128-bit authentication tag)
  - Key: 32-byte pairwise session key derived during pairing (HKDF-SHA256 over ECDH shared secret)
  - AAD: `"flash-chunk-v2"` (binds ciphertext to the binary chunk transport protocol version)
- **Opportunistic Execution**:
  - Outbound transfers (`StreamChannel` via WebSocket fallback and dedicated Data Channels): If `sessionKey != null` for the target peer, the entire binary frame is encapsulated in an `FSEC` envelope. If unpaired, plain `FLSH` binary frames are transmitted.
  - Inbound frames (`handleInboundBinary`): Frames starting with `FSEC` magic are checked for session key availability. Decryption fails closed if no key exists or if tag verification fails. Replies (ACK batches, Completion frames) are automatically encrypted with the same session key.
  - State reflection: `FlashTransfer.isEncrypted` truthfully surfaces whether file chunks are encrypted.

## 7. Wire-Level Transport Security (TLS 1.3 & TOFU Discovery Pinning)

Mesh WebSocket transport provides wire-level encryption (`wss://`) with Trust-On-First-Use (TOFU) pinning:

- **Certificate Generation**:
  - **JVM / Desktop**: `FlashCertMaker` generates self-signed X.509 certificates with EC P-256 keys using BouncyCastle PKIX, exporting in-memory PKCS12 key stores for `KeyManagerFactory`.
  - **Android**: `KeystoreFlashCrypto.selfSignedCertificate()` utilizes `AndroidKeyStore` with ECDSA P-256 to produce platform-native self-signed X.509 certificates.
- **TOFU Pinning (`TofuPinVerifier`)**:
  - During TLS handshake, peer certificates are extracted.
  - The SHA-256 fingerprint of the peer's public key is computed via `FlashFingerprint.fingerprint()`.
  - If no pin exists in `FlashTrustStore`, the fingerprint is recorded (TOFU).
  - If a pin exists, the incoming certificate's fingerprint is verified in constant time (`MessageDigest.isEqual`). Any mismatch fails closed immediately with an `SSLException`, preventing MITM attacks.
- **Manual-IP dial — deferred binding (ADR-040)**:
  - A dial that cannot name its peer ("Connect by IP" to a device discovery never saw) has no
    `expectedDeviceId`, so the handshake accepts the leaf and records its fingerprint instead of
    failing closed.
  - `connectManual` then runs the **same** `isPinned(peerDeviceId, leaf)` check once
    `FLASH_WS_HELLO` names the peer, and closes the connection before registration if it fails.
  - Opt-in per dial (`deferPinWhenDeviceIdUnknown`, default `false`): discovery-driven dials,
    redials and both server paths are unchanged.
  - Accepted exposure: our own HELLO (device id + friendly name — the same fields mDNS broadcasts)
    reaches the dialed address before binding. No message, file or key material does.
- **Engine Integration**:
  - Handled via `TlsOptions` across `WsFlashNetwork`, `JvmWsFlashNetwork`, `WsTransferClient`, `DesktopEngine`, `Flash.kt`, and `DiscoveryEngineHolder`.
- **Session resumption and where the pin is enforced (ADR-271, corrected 2026-10-31)**:
  - Since `ADR-271`, `FlashTlsContextFactory` caches one `SSLContext` per peer, with `sessionTimeout = 86400` and
    `sessionCacheSize = 256`, so a reconnect can **resume** the TLS session instead of running a full handshake.
  - **The trust manager is not re-invoked on a resumed TLS 1.3 session** — Java's session cache returns the established
    session before `X509TrustManager` runs. The pin is therefore enforced **at the point a session is created**, not on
    every connection of that session.
  - What keeps that honest: the resumed session is reachable only through the cached `SSLContext`, whose cache key
    includes `expectedDeviceId` and `pinVerifier`, and whose `KeyManagersRef` component is compared by **reference
    identity** (`managers === other.managers`) — never by `System.identityHashCode`, on which a collision would present
    the wrong certificate. Do not simplify that wrapper back to a hash.
  - The manual-IP/deferred-binding path above is unaffected: it is a *first* handshake, so the trust manager does run and
    `deferredPeerLeafFingerprintHex` carries the leaf to the `FLASH_WS_HELLO` check.
  - Do not describe this as "pinning is enforced on every connection" in a design doc or a review answer; that phrasing was
    wrong in the stream's original ADR and is corrected in `docs/decisions.md` ADR-271.

## 8. v2 groups: signed membership and signed messages (ADR-044 V1, 2026-09-30)

Wire and byte layouts: `docs/protocol.md` "v2 groups". Design: `docs/group/v1-signed-membership-plan.md`. Built and unit-tested
(`SignedGroupsTest`, `GroupSignatureRulesTest`, codec and migration tests); **not yet run between real devices (TEST-BACKLOG GT-02)**.

**What it guarantees, for a v2 group only:**
- The group id is derived from the owner's key (`g2-` + hash of key and nonce), so an id names exactly one possible owner. Nobody can
  pre-create or re-own an id.
- Only the owner adds a member; a member can only sign their own leave. A cert binds a device id to a key the *receiver's own pin*
  vouches for (or the receiver's own key, or the owner's), so the owner cannot slip a key of its choosing under another member's id.
- Every message carries its author's signature. A relay (catch-up) keeps the true author, so a member cannot plant text under someone
  else's name and delete authority follows the real author (ERROR-082 / F-9, fixed for v2).
- Legacy membership frames for a `g2-` id are dropped; a v2 group never goes back to legacy; old clients are never admitted.
- Receiver-side CPU is bounded: only a cert that would replace what is stored is verified, at most 120 verifications per peer per
  minute, bundles capped at 84 certs (20 active + 64 tombstones since V2; 70 before).

**Known limits (accepted for V1):**
- ~~Every v2 member must still be paired with every other member.~~ **Lifted by V2** (section 9): members need to be paired with the
  owner only, and a v2 group holds up to 20.
- The owner is the single point of trust and failure: no ownership transfer, no rename, no owner-side remove UI. A lost owner device
  freezes the roster.
- Creating a group with an invitee that has no live session yields a legacy group (its level is unknown). An invitee that advertises
  level 2 but whose session key is missing or does not match its pin makes create/add fail, **never** a silent legacy fallback.
- Sync does not re-deliver messages written by a former member (a relayed message must name an active author).
- A relay that never saw a newer tombstone can show an outdated active cert; bounded by the full-roster reconcile on every session-up.
- No forward secrecy or per-sender keys: a removed member keeps what they received.
- Signing cost on the target phones is unmeasured (StrongBox sign latency, ECDSA verify per message): owed as a measurement (TEST-BACKLOG).


## 9. Vouched trust: members who never paired with each other (ADR-044 V2, 2026-09-30)

Design and slices: `docs/group/v2-vouched-trust-plan.md` (E1 to E6). Built and unit-tested (`TrustStoreGroupVouching` tests for both
stores, `SignedGroupsTest`, `CallCoordinatorSecurityTest`, the dial-budget and presence/ECO tests); **not yet run between real devices
(TEST-BACKLOG GT-03; GT-02 for V1 is also still owed)**.

**What it changes, for a v2 group only.** Everyone pairs with the **owner**; the owner's signed cert for a member is the introduction.
A member the receiver never paired can then chat in that group and join its group calls. They cannot do anything else: no 1:1 chat,
no files (group attachments are paired-only in both directions), no 1:1 calls, no push-to-talk, no pairing rights.

**How the pieces fit:**
- **Pin sources.** Each trust store derives `PinSource` (PAIRED > VOUCHED > TOFU) and keeps one new thing, the set of group ids that
  vouch for a device (`vouch_<id>` on Android, `vouch.<id>` on desktop). `VouchRules` is the single copy of the rule; a vouch installs
  the pin **before** the peer connects, so TLS needs no change (`TofuX509TrustManager` still only asks "is this key pinned for that id?").
- **Precedence.** A vouch never overrides a paired pin (`CONFLICT_PAIRED`, cert refused). It replaces an unverified first-use pin, which
  is what defeats a device that connected first under a member's id. Two groups that vouch different keys for one id keep the first
  (`CONFLICT_VOUCHED`). Blank input is `INVALID`.
- **The group gate does not trust the pin store.** `isGroupPeerTrusted(groupId, peer)` = paired, **or** an active member of the stored
  verified roster **and** the peer's live TLS key equals the cert key. So a TOFU session an attacker opened before the vouch replaced
  its pin still is not trusted in the group, and knowing a member's id is not enough to speak as them.
- **Side effects are ordered.** Vouching is the first side effect of accepting a bundle, after every ignore check, so a bundle that is
  ignored leaves no pin behind. Leaving a v2 group, or an owner tombstone, revokes the vouch (deleting a chat without leaving does not, see the limits); a paired pin is never touched
  by a group operation, and unpairing a vouched member keeps the pin while a vouch record exists.
- **Owner remove.** `removeGroupMember` (owner only, next `seq`, signed tombstone) revokes the removed member's vouch on every device
  that had one. The members sheet offers it (a **Remove** action per row, never the owner's own, shown only when the repository
  says `canRemoveMembers`, i.e. this device owns a v2 group) behind a confirmation whose copy says a removed member keeps what they
  already received. Unit-tested; **not device-verified (TEST-BACKLOG GT-03 step 7)**.
- **What the other devices do (removal ripple, ERROR-083).** A member that hears of the removal drops the vouch and the row; a member that
  reconnects later to a removed device that was offline hands it the owner's tombstone (`removalNoticeFor`, verified by the removed
  device against the owner key in the charter). A device that is out (removed or left) ignores every bundle except an invitation back,
  withdraws the vouches when it verifies its own tombstone, refuses to send, store group traffic or place calls, and its screen shows a
  notice instead of the composer. Group calls use `isGroupCallPeer` (trusted in the group **and** an active roster row), not the plain
  gate, so a removed member that is still paired cannot ring or join. Re-adding is the ordinary owner Add members flow and lifts all of it.
- **Visible to the user.** A member the local device never paired shows "Added by <owner> · not verified" and a **Verify** action that
  runs ordinary pairing (`connectManual` + `beginPair`); pairing turns the member PAIRED and the label disappears.

**Accepted limits (V2):**
- The owner is still the single point of trust and failure. **A lying owner can vouch a key it controls** for a name it chooses; the
  "Added by" label and Verify mitigate this, they do not prevent it. Trust is one hop deep by design (a vouched member's vouches count
  for nothing).
- A removed member keeps what they already received (no per-sender keys, no forward secrecy). Removal is also **eventually consistent**:
  a member that has not heard of it yet keeps sending to the removed device, and a modified removed client could read that until the
  member converges from the owner or another member.
- ~~Vouched members get no files in either direction.~~ SUPERSEDED (owner decision O-5, ADR-070): every active v2 group member receives
  and serves group files, paired or not. The 2026-10-22 security audit's D08-01 asked to restore the old rule and was REFUTED (ADR-226).
- An already-established group **call** leg is not re-checked: a member removed mid-call stays connected until the call ends
  (pre-existing behaviour of call legs, unchanged by V2).
- Deleting a v2 chat **without leaving** keeps its member rows and vouches, and a stale-row rejoin after a delete is a latent V1
  issue that V2 inherits. Leaving is the clean path (it revokes everything).
- An attacker's already-open TOFU session under a vouched id stays a 1:1 peer (review finding F-8, adjacent debt); it is not group-trusted
  because its key differs from the cert's.
- A bundle carries at most 20 active certs and 64 tombstones (84). The 64 is V1's cap, unchanged; what happens to a group that has
  removed more members than that was not designed in V2.
- Unmeasured: a 20-member roster's verification cost and the mesh's session count on phones (MEAS-08, SC-01, SC-02).

## 10. Group swarm and membership by group secret (ADR-070 to ADR-075, PROPOSED 2026-10-04, nothing built)

Threat rows written in SW-0 of `docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md`, before any code. Each row names the invariant that answers
it: INV-x is in the plan's section 5.6, GINV-x in its section 5.7. Wire details: `docs/protocol.md` "Group swarm wire FSW1 v1" and "Group
membership v1". **None of this exists yet; section 9's limits stay true until GM-5 and SW-8 land.**

### 10.1 The swarm

| Threat | What an attacker tries | Mitigation | Invariant |
|---|---|---|---|
| Forged cancel | A member, or anyone with a session, sends `CANCEL` to stop a file for everyone | A tombstone counts only if it verifies against the origin key stored with the announcement, under its own tag `flash-swarm-v1/cancel` | INV-6 |
| Forged announcement | A member announces content under another member's name, or a root that does not match the file | `rootSig` by the origin's roster key over group, message, origin, root, size, name and type; a `swarm=1` announcement that fails is dropped with no bubble. Pieces are then checked against the manifest, and the manifest against the root | INV-6, INV-2 |
| Cross-group oracle | A member of group G asks for a root it learned in group H, to learn whether this device holds it | Content is served in G only if this device holds its announcement in G; otherwise `REJECT(UNKNOWN)`, the same answer as for content that does not exist | INV-8 |
| Request flood | A member asks for everything at once to exhaust upload, memory or battery | At most 64 pieces per `REQUEST`, a per-requester byte budget, serve slots by performance mode, `REJECT(BUSY)` | INV-12 |
| Corrupt piece | A faulty or hostile member serves wrong bytes; or this device's own disk or source changed | Every piece is hash-checked before it is written and re-hashed before it is served; the whole file is checked at the end (ADR-068); a source of bad pieces gets strikes and is dropped for that transfer | INV-2 |
| Removed member | A removed device keeps fetching or serving | The gate is read for every request; no cached answer outlives a membership change | INV-3, GINV-6 |
| Replayed tombstone | An old, valid tombstone is replayed to cancel a later re-send of the same file, or another member's announcement of the same bytes | A tombstone cancels only the announcement `(groupId, messageId)` it names, and verifies only against that announcement's origin key | INV-5, INV-6 |
| Hostile manifest sizes | A manifest claims a huge piece count, many fragments or oversize fragments | At most 16,384 pieces, 9 fragments of 64 KiB, piece size 64 KiB to 1 MiB; a manifest is used only after its root is recomputed and its size matches the announcement | INV-12 |
| Malformed-frame flood | A peer sends broken FSW1 frames to burn CPU or to get the session dropped | The decoder never throws; after 3 malformed frames in a minute that peer's FSW1 frames are ignored for 10 minutes; the session (chat, calls) is never dropped for it | INV-12 |
| Storage exhaustion | A member announces a very large file | Nothing is fetched before Accept unless auto-accept is on (and then only up to the device's size limit); the free-space gate of ADR-069 applies at Accept and before each start | ADR-069 |

### 10.2 Membership by group id + secret

| Threat | What an attacker tries | Mitigation | Invariant |
|---|---|---|---|
| Leaked invite | Someone outside the group obtains the link | Under `APPROVE` (the default) the secret alone puts no key into the roster: an admin sees the request and decides. Under `OPEN` the holder is admitted until a removal and the rotation that follows it. "Change group code" rotates on demand | GINV-5, GINV-4 |
| Relay during the proof | A man in the middle holds two TLS sessions and forwards the proof messages | The MACs cover both live TLS key fingerprints, which differ on the two relayed sessions | GINV-7 |
| Replayed or reflected proof | An old MAC is replayed, or the responder's MAC is sent back as the initiator's | Fresh 16-byte nonces from both sides, role bytes `I` / `R`, a one-shot state machine, constant-time comparison | GINV-7 |
| Offline guessing of a weak secret | An observer records a challenge MAC and guesses the secret offline | The app generates 256 random bits; there are no typed codes (D3) | GINV-1 |
| Membership oracle | A stranger who knows a group id asks devices to prove it, to learn who is in the group | A device that does not hold the group still answers with a random challenge and then a plain failure; it says "stale" only after a valid older proof or to an active roster member | GINV-7 |
| Stale epoch | A peer claims a newer or older epoch to make others change state | An epoch number is a claim: rotations are learned only from admin-signed notices. A member that missed a rotation keeps chatting (O-13) and asks for the secret | GINV-2, GINV-4 |
| Removed member rejoins | A removed device uses its old invite, or asks to join again | Every removal rotates the secret, so the old invite fails the proof; `OPEN` never auto-approves a tombstoned key; its tombstone keeps it out of the gate | GINV-4, GINV-5, GINV-6 |
| Secret handed to a removed device | A member that has not yet heard of a removal hands the new secret to the removed device | The new secret exists only alongside its notice, and the notice names the removed ids: no device hands a secret to an id named in any stored notice, and the handover checks the gate at that moment | GINV-1, GINV-4 |
| Forged or replayed rotation notice | A member forges a notice to lock others out, or replays an old one | A notice counts only if an admin signed it (tag `flash-grot-v1`); epochs only grow; for one epoch the smaller rotation id wins | GINV-4 |
| Handed secret that does not match | A peer hands a wrong secret to split the group | The receiver stores it only if it matches the commitment in a valid notice for that epoch | GINV-4 |
| Join-request flood | Someone floods admins with join requests | A request needs a passed proof (only invite holders can send one); failed proofs are rate-limited per peer; requests are kept once per subject key and expire after 7 days; admin notifications are collapsed per group | GINV-5 |
| Unknown group pushed onto a device | A peer sends a valid bundle for a group this device never asked for | A charter is trusted only through pairing with its owner or an invite this device accepted for exactly that group id | GINV-3 |
| Impostor at the inviter's id | A device answers the first dial under the inviter's id | The invite carries the inviter's key fingerprint, installed as a group-scoped vouch before the dial, so TLS refuses any other key and nothing is pinned on first use | GINV-3 |
| Secret leaked through logs or backups | The secret ends up in logcat, a crash report, a notification or a cloud backup | It is stored only in the encrypted database (desktop protection checked in GM-2), excluded from backups, and never logged: logs show the group id and epoch only | GINV-1 |
| Group-only peers without app-layer chunk encryption | A passive or active attacker on the LAN reads file chunks between members that never paired | TLS 1.3 to the certified key protects them. There is no pairing session key between such peers, so no `FSEC` envelope, and no group session key is planned. **Accepted limit**, the same as for vouched members today | GINV-2 (identity), accepted |
| 1:1 escalation | A peer that is only a group member tries 1:1 chat, a 1:1 call, push-to-talk or pairing rights | `isTrustedPeer` still gates every 1:1 feature; group membership grants nothing outside the group | GINV-8 |

**Accepted limits (in addition to section 9):** no forward secrecy; a removed member keeps what it received; removal is eventually
consistent; under `OPEN` a leaked invite admits its holder until the next rotation; a lying admin can approve a key it controls.

## Inbound transfer identity and completion (ADR-099, ERROR-125, 2026-10-08)

- A transfer id belongs to the peer that first offered it. Control frames (`pause`/`resume`/`cancel`), a repeated `FILE_START` and `CHUNK` frames for that id from any other peer are ignored and logged. Sender-side `ACK`/`COMPLETE` frames are **not** yet bound to a peer (needs a `:core:transfer` signature change; follow-up).
- Transfer ids that change under `FlashPathSanitizer.sanitize` (for example `..`, `.`, ids with `:` or path separators), or that differ only by case from a live id, are refused with a cancel, because the sink directory is derived from the sanitized id.
- If flushing or closing the received file fails, the transfer is accepted only when the whole-file SHA-256 from the sender matches; with no hash, or a mismatch, it fails and the partial file is deleted. A chunk-verified-only result never overrides a failed flush.
- Swarm announcements are validated before any model object is built: `root` must be 64 lowercase hex characters, the piece size a power of two inside the allowed range, and the total size within 1 byte to 16 GiB. An invalid announcement is dropped with a WARN that logs only lengths.
- File names are capped at 120 code points and 200 UTF-8 bytes on a code-point boundary with the extension kept; Windows device names (CON, PRN, AUX, NUL, CONIN$, CONOUT$, COM0-9, LPT0-9 and the superscript forms) are neutralised with or without an extension.
- A failure to unwrap the database passphrase never mints a new one unless the Keystore key is permanently gone; a transient error is retried once and then surfaced, so chat history is not quarantined by a flaky Keystore.


## Enterprise hub trust model (ADR-107, ADR-109, ADR-110; 2026-10-12)

Scope: the organisation hub (`:server`) and the clients that enrol with it. The wire and signing bytes are specified in
`docs/protocol.md` "Hub relay wire v2 and hub REST contract v1"; the findings behind this section are in
`docs/audit/2026-10-12-server-hub-audit.md`. Everything below is unit-tested, contract-tested and NOT yet device-verified (`HUB-*` in
`docs/testing/TEST-BACKLOG.md`).

### Trust anchors and who may sign what

- **Organisation root key**: signs delegations and (optionally) revocation lists. Clients pin its SHA-256 (`serverId`, from the invite's
  `root=`); the hub holds only the public key at runtime. A client that cannot pin a root (blank `root=`) refuses to enrol.
- **Hub delegated key**: certified by a root-signed `DelegationCert` with a scope set (`enrol:member`, `enrol:dept_admin`, `enrol:admin`,
  `revoke:member`), a validity window and a device cap. It signs device certificates. Scopes use one wildcard rule (exact, `*`, `prefix:*`);
  `admin` is never granted by a wildcard.
- **Device key**: generated on the device, never leaves it. Its public half is certified by the hub key. The device proves possession of it
  at enrolment, at every relay connect and at every REST login.

### What a connection must prove

1. The hub's CHALLENGE names a `serverId`; a client pinned to another realm refuses to answer (a rogue hub gets no signature).
2. The device signs (serverId, serverNonce, clientNonce, deviceId, certSerial) under a domain tag: bound to the audience (no cross-organisation
   replay), to a fresh single-use nonce from the hub (no replay), to the client's own nonce (a hostile hub cannot pre-compute), and
   to a certificate serial (a stolen signature cannot be paired with another certificate). Fields are length-prefixed (no `a|bc` ambiguity).
3. The chain verifies against the pinned root with a 60 s clock tolerance at both ends and the closed role set.
4. The sender of every relayed message is the authenticated principal; a client-supplied sender is not read (SEC-02).

### Enrolment

The invite token only authorises a request; it does not authorise a key. The device signs (token, deviceId, subjectPublicKey, serverId) and
the hub verifies that BEFORE it spends the token or a quota slot (a bad proof does not burn a good invite). The issued leaf is clamped to
the delegation window (`validFrom = max(now - 10 s, delegation.validFrom)`, `validTo = min(now + the configured lifetime, delegation.validTo)`; the lifetime defaults to 30 days, `FLASH_DEVICE_CERT_VALIDITY_DAYS`), so a
certificate never outlives or predates the authority that issued it (SEC-18). The client verifies the response chain against the pinned
root and the invite fingerprint before it stores anything.

### Revocation

Signed monotonic `RevocationList` (`flash-revocation-v2`): certificate serials, device ids and delegation serials. Only the root may revoke a
delegation; a delegate holding `revoke:member` may revoke devices. The check order puts revocation before expiry so a revoked, expired
certificate reports `ERR_REVOKED`. The chain verification (`checkChain`) and the handshake honour a list. **Since 2026-10-13 (ADR-113) the hub builds, root- or delegate-signs, persists and serves the
list** (`GET /api/v1/revocations`, bearer), revokes by serial and by device id, kills the device's bearer at once (`BearerTokenStore.resolve` re-checks every use),
removes it from the directory and kicks its relay socket (`onRevoked`). A revoked id cannot re-enrol until an administrator unrevokes it, and the old
serials stay revoked. The remaining gap is the CLIENT: it does not yet fetch or honour the list (HUBA-14).

### Errors and logging

A rejection on the wire or REST carries a fixed sentence and a code from `HubErrorCodes`, never exception text or a value from the request
(SEC-16 for the hub's own routes; the generic StatusPages handler still echoes `cause.message`, Phase 2). Logs carry device ids, serials and
codes; never a private key, token, nonce, signature or certificate body. Bearer tokens are 32 random bytes, valid 15 minutes; the hub keeps
only their SHA-256.

### Offline root, delegation and hub keys (ADR-111, 2026-10-13)

The organisation root key is created and used OFFLINE with `server keytool` (encrypted file, owner-only; the pass-phrase never touches the hub). The hub
holds only its delegate key and a root-signed, time-limited delegation with explicit scopes and a device cap. Consequences an operator must know:
a stolen hub can enrol devices only until the delegation expires or is revoked (revoke the delegation serial with a root-signed list); losing the root key
means re-enrolling the organisation; the hub refuses to start with a root key in its data directory (except the loud dev flag); a corrupt delegate key is
an error, never silently replaced; with no valid delegation the hub only serves its admin console (awaiting-delegation mode). The delegation expiry is
logged at 14 and 3 days left.

### Transport, listeners and the admin surface (ADR-114, ADR-115, 2026-10-13)

- TLS: `proxy` (hub behind a TLS terminating reverse proxy), `self` (self-signed P-256 certificate kept across restarts, fingerprint logged) or `none`
  (insecure opt-in). Invites and QR codes carry `https://` only; the hub refuses to create an `http://` invite unless insecure mode is on.
- The admin console and API live on the management listener (loopback by default); the public port serves no `/admin`. Reach it with an SSH tunnel
  or an authenticated proxy. Cookies are `__Host-` Secure, HttpOnly, SameSite=Strict.
- Admin sign-in: PBKDF2-HMAC-SHA256 600 000 iterations, TOTP with single-use steps, hashed recovery codes, persisted lockouts keyed by user and address,
  attempts reserved before verification, equal work for unknown users, sessions hashed at rest (30 min idle, 2 h absolute, 5 per admin).
- Dangerous admin actions need a step-up confirmation signed by the admin's own enrolled device and bound to the action and target; CSRF needs the
  session-bound header plus a same-origin check. Every admin and key event goes to a persisted, hash-chained, delegate-signed audit log
  (`audit/verify` recomputes it). Remaining limit: the chain is anchored only by the delegate key on the same host, so export the head off the box.
- Abuse limits: token buckets per client address on enrol, auth and the directory; forwarded addresses are believed only from `FLASH_TRUSTED_PROXIES`;
  bodies over 64 KiB are refused; no regex JSON in any security path; the setup token lives in an owner-only file and is not printed in production.
- Docker: non-root, `.dockerignore` keeps keys and keystores out of the build context, HEALTHCHECK through `server healthcheck`, only 8443 exposed
  (image not built by the author: `HUBA-10`).

### Known open items (do not claim the hub is hardened)

| Item | Status | Owner phase |
|---|---|---|
| Cleartext transport: the hub terminates TLS itself (`self`) or sits behind a proxy and refuses http invites (SEC-06); clients still accept `http://` hubs (CLI) | hub FIXED-IN-CODE 2026-10-13 (HUBA-08), client OPEN | 3 |
| Revocation built, signed, served and enforced live on the hub (SEC-05); the client does not fetch it yet | hub FIXED-IN-CODE 2026-10-13 (HUBA-07, HUBA-14) | 3 |
| Invite tokens, quota, serials, admins, audit persisted; limits per address (SEC-04, SEC-08, SEC-09) | FIXED-IN-CODE 2026-10-13 (HUBA-04, HUBA-05) | done |
| Group META membership and the directory principal (SEC-02, SEC-03) | FIXED-IN-CODE 2026-10-12 and 2026-10-13 | done |
| Mailbox row deleted on `FLASH_RECV_ACK` (REL-02) | FIXED-IN-CODE 2026-10-12 (ADR-112) | done |
| `/health` minimal; `/health/detail` and `/metrics` guarded (loopback or `FLASH_MANAGEMENT_TOKEN`) | FIXED-IN-CODE 2026-10-12/13 | done |
| Renewal route on the hub exists (`POST /api/v1/enroll/renew`); the client never renews or fetches revocations | hub FIXED-IN-CODE 2026-10-13, client OPEN | 3 |
| The HTML admin console (`AdminUiHtml`) still has the XSS findings of SEC-11 and is replaced by a later phase using the JSON admin API | OPEN | later |
| A first delegation needs a hub restart to activate enrolment (a replacement hot-reloads) | OPEN (documented) | |
| Admin step-up needs a client or admin UI that signs `HubStepUp.proofBytes` (HUBA-12) | OPEN | later |
| Channel binding of the handshake signature to the TLS session | not possible until TLS lands | revisit with SEC-06 |


### Hub client trust rules (Phase 2 CLIENT, 2026-10-13; ADR-120, ADR-121, ADR-122)

| Rule | Where | Test |
|---|---|---|
| The root pin of the invite is mandatory and compared with the answered root; the hub's own `serverId` claim is never the proof | `HubCredentialVerifier` | `EnrollmentTrustTest` (mutation-checked) |
| Credentials are saved in one atomic write (desktop: temp file + move; Android: one `commit()`); a failure leaves the device un-enrolled, never half-enrolled | `EnterpriseTrustStore` adapters | `JvmFileEnterpriseTrustStoreAtomicTest`, `EnrollmentTrustTest` |
| A revoke frame alone never clears credentials; the root-signed list must name this certificate | `EnterpriseHub` | `EnterpriseHubTest` |
| A hub message is stored before it is acknowledged; the author must equal the hub-stamped sender, who must be paired or a directory MEMBER | `HubChatBridge` | `HubChatBridgeTest`, repository HUBC tests (mutation-checked) |
| A sealed message is opened only after the sender's identity-key signature verifies; sender, recipient, message id and time are in the AAD; a sealing key counts only with a valid identity-key binding | `HubSealing`, `DirectoryHubSealing` | `HubSealingTest` (12), `HubSealingBridgeTest` (6), mutation-checked |
| Readable chat text goes through the hub only when the user opts in (default OFF, never reset by "Reset to defaults", disclosure first) | settings + repository | repository HUBC tests |
| Tokens, keys and invite links are never logged (tag `HUB` logs ids, states and counts) | all | review only |

Not solved (the first clause, "the hub cannot yet receive sealing keys (sealing is dormant in production)", is SUPERSEDED 2026-10-14: ADR-126 on 2026-10-13 added `PUT /api/v1/device/sealing-key` and wired sealing in both hosts, unit and e2e tested, not device-verified): members known only through the directory cannot read each other's group messages (CLI-16, ERROR-266, owner decision pending); `hubAccepted` (messages the hub has taken) is kept in memory only.

## Hub admin console (ADR-125, 2026-10-13)

The administrator's browser console (`docs/ui/hub-admin-console.md`) is static files served by the hub itself.

- **No injected markup.** Every page is built with `document.createElement` and `textContent`; there is no `innerHTML`, `eval`, inline script, inline handler or style attribute. A test scans every console file for forbidden patterns, and another asserts the CSP and the other headers on every asset and error response under `/admin`, `/enroll` and `/enroll-assets/` (`AdminConsoleWebTest`). The CSP allows only same-origin scripts, styles, images (plus `data:` and `blob:`), fonts and connections, and forbids framing, forms to other origins and a `<base>`. The server's TOTP QR arrives as an SVG string; the console parses it, keeps a viewBox and one path of numbers and path letters, and rebuilds the picture itself, so SVG markup from the network never reaches the page. Attributes pass an allow-list in `dom.js`; `src` is not on it, except on an `<img>` with a `blob:` URL the console made itself from bytes the hub served (the organisation logo preview, M6-5).
- **No third-party code.** No CDN, no package, no font or analytics request; the console is meant to work with no route to the internet (air-gapped load owed: `HUBU-*`).
- **Cookie and CSRF.** Session cookie `__Host-` prefixed over TLS, HttpOnly, SameSite=Strict; `X-CSRF-Token` on every state-changing call; the token is kept in memory only. Nothing secret is stored in `localStorage`; the stored items per browser are the step-up key (below) and display preferences.
- **Step-up key.** Dangerous actions need a signature from a key that never leaves the browser: WebCrypto ECDSA P-256, `extractable: false`, held as a `CryptoKey` in IndexedDB, registered with a proof of possession bound to the username and a fresh authenticator code. Honest limits: it protects against a stolen session cookie or a CSRF request (the thief has no key); it does NOT protect against script running on the console's own origin (XSS, which the CSP and the DOM rules above exist to prevent) or against someone using the unlocked browser. Clearing site data loses the key, which is a recovery path (register a new one with a TOTP code), not an incident. WebCrypto needs a secure context: https or `localhost`; over plain http the console says so.
- **Invite links** come from the hub's configured external URL, never from the browser's address bar, and are shown once in the dialog that created them.
- **Not covered:** a compromised administrator workstation, a malicious browser extension, side channels in the WebCrypto implementation.


## Hub sealing key and changed-key policy (ADR-126, 2026-10-13)

- **The key.** Each device has one software P-256 sealing key for hub chat content, separate from its identity key. It is bound to the device by a signature of the identity key over the device id and the public key (`HubAuth.sealingKeyBindingBytes`); the hub stores public material only, and a sender accepts a colleague's key only after verifying that binding against the identity key the organisation certified for that colleague.
- **At rest.** Android: the PKCS#8 bytes are wrapped by an AES-GCM key held in the Android Keystore (not exportable) and kept in app-private preferences that the backup and data-extraction rules exclude. Desktop: the same bytes under the identity key vault (DPAPI on Windows; Secret Service, then an owner-only key file, on Linux) at `<stateDir>/hub/sealing.key`, written atomically. The key is never backed up and never logged (only a 16 hex digit public fingerprint is).
- **Publication.** The key is stored before it is published; a key that cannot be stored is never published. A key the hub remembers as retired (409) is replaced by a new one; unenrol deletes the key at the hub and locally; a confirmed revocation wipes it locally.
- **Changed key.** The first verified key seen for a colleague is pinned (SHA-256 of the SPKI). A different verified key for the same device ID holds Hub sends to that colleague. The user opens **Verify key**, compares the code with the peer and selects **Trust new key**. Approval applies to the exact pending fingerprint. The pin and hold are persisted, including across an offline restart.
- **No silent downgrade.** A colleague without a published key receives a readable hub message only when the user turned the switch on; otherwise the message waits and the chat says why.
- **Incoming.** A sealed message is opened only when the sender's signature verifies against the sender's certified identity key; otherwise it is dropped, counted ("Messages not opened") and never stored or shown. A sender that cannot be looked up right now is retried, not dropped.
- **Scope.** This sealing-key policy applies to direct chats. Hub-linked groups can use separate epoch keys. Legacy readable group delivery depends on the applicable group policy. Peers verify short codes with one another, and Flash uses local pins for continuity.


## Hub review round: deployment and operations rules (ADR-127, 2026-10-13)

Facts an operator must know. All of it is unit/e2e tested; none of it is device-verified (`HUBR-01`..`HUBR-08`).

- **Back up `data.key` apart from the database.** TOTP seeds and queued mailbox payloads are AES-GCM sealed under `<data>/data.key`. Directory data and mailbox metadata remain readable in a database copy. On startup and admin recovery, an authenticated `hub_meta` verifier proves that the loaded key belongs to the database. An older database with sealed data must authenticate a stored sample before the verifier is written. The verifier proves the key binding and per-row tags still detect damaged data. File permissions are owner-only (POSIX modes, or an ACL on Windows) for the database, `data.key`, `server-identity.pk8`, `setup-token.txt`.
- **Behind a reverse proxy** set `FLASH_TRUSTED_PROXIES` to the proxy's address. Without it every device appears to come from the proxy and shares one per-address limit and one relay connection cap; with a wrong list a client could pick its own address through `X-Forwarded-For`. The hub logs a WARN at start when `FLASH_TLS_MODE=proxy` and the list is empty. Only the rightmost untrusted entry of `X-Forwarded-For` is believed. IPv6 clients are limited by their /64.
- **A compromised hub key** (the delegate key on the server): issue a new delegation (higher serial) for a new hub key FIRST, then `keytool revoke --delegation-serial <old>` with the offline root key (pass the list the hub serves today as `--base` so earlier entries are carried over), install it through the console (`revocation.install`, step-up) and on every other hub that serves the same devices. Devices stop trusting the old serial and everything it issued. Rotate the administrators' passwords. A compromised `data.key` calls for a coordinated re-encryption procedure that also replaces the verifier.
- **Root pin.** The hub trusts the root that signs its first delegation unless `FLASH_ROOT_FINGERPRINT` is set; it logs `TRUST ON FIRST USE` when it had to adopt one. Production: set the fingerprint `keytool init-root` printed and `FLASH_REQUIRE_ROOT_PIN=true`. The Docker image sets `FLASH_REQUIRE_ROOT_PIN=true` by default (owner decision 2026-10-13), so a container whose `FLASH_ROOT_FINGERPRINT` is missing refuses the first delegation and enrolment stays closed; a bare `installDist` or `:server:run` start keeps the default `false`; for a local container trial pass `-e FLASH_REQUIRE_ROOT_PIN=false`. The hub also remembers the highest delegation serial it ever accepted and refuses an older certificate, even after a restart.
- **Keytool serials.** `keytool issue-delegation` never reuses a serial: it takes the highest of `delegation-serial.txt` and every `*.cert` beside the root key or at the output path. Keep the serial file with the root key backup; a missing file is warned about, not trusted.
- **Replacing an administrator's step-up signer** (lost browser key or phone): sign in, then enter one of the administrator's recovery codes (not an authenticator code) when registering the new key. Generating new recovery codes itself needs a step-up confirmation once a signer exists.
- **Setup.** `GET /admin/api/v1/setup/status` reveals only whether setup is open. `setup/begin` needs the setup token (`<data>/setup-token.txt`) and shares its lockout; at most 16 setups can be pending.
- **Public information.** `GET /api/v1/revocations` is public (rate limited per address) so a revoked device can confirm its own revocation; it lists revoked device ids. The owner decided on 2026-10-13 to leave it public (ADR-127 addendum; hashed ids are FO-13), so do not publish the hub address where a list of revoked device ids is sensitive.
- **Docker.** `.dockerignore` keeps keys, `keystore.properties`, `data.key`, setup tokens and tool-state directories out of the build context (checked by `DockerIgnoreTest`); `server/docker-compose.example.yml` binds the hub to loopback behind a proxy, read-only root, no capabilities. Pin the base image by digest for releases (the Dockerfile header says how).
- **Logs.** The log never contains setup tokens, TOTP seeds, passwords, session or CSRF tokens or recovery codes (`LogHygieneTest`). Level INFO by default; `logback.xml` quiets Netty, Ktor, Jetty and SQLite.
- **Audit.** New audit rows use a length-prefixed hash (`flash-audit-chain-v2`); `GET audit/verify` still verifies the older rows.


## Hub: hashed revocations, sealed mailbox, approver phone; desktop chat key (ADR-129..132, 2026-10-14)

- **Revoked ids.** The public revocation list (v3) holds `SHA-256(audience | deviceId)` per revoked device, not the ids. It stops casual reading; anyone holding a candidate id can still test it, so do not treat the list as secret.
- **Mailbox at rest.** Payloads of queued messages are sealed with `data.key` (AES-256-GCM, AAD binds origin, target and message id). A copied database without `data.key` shows no payload. Metadata is still readable. Losing `data.key` loses the queue: back it up apart from the database.
- **Approver phone.** With a phone bound, a stolen browser key plus a stolen session can no longer install a delegation, create or reset an administrator, or replace the signer: the phone must sign the same challenge and the person must compare six digits. If the phone is revoked the hub **refuses** (fail closed) until the account's recovery code removes the phone. Binding the first phone needs a fresh authenticator code, so a session cookie alone cannot name the attacker's phone. Residual risk: a person talked into approving a request they did not start.
- **Desktop chat key.** The chat database passphrase file is wrapped with Windows DPAPI (same vault as the hub sealing key). It protects a copied profile, another Windows user and backups; it does not protect against malware running as the same user. A failed unprotect never overwrites the file.

## Offline Organization Trust Threat Model (Plan B / ADR-134..135)

| Threat | Attack Scenario | Mitigation | Residual Risk |
|---|---|---|---|
| **Revoked but offline** | An employee whose device is revoked or whose employment ended remains offline from the hub, continuing to communicate with colleagues on LAN or direct Wi-Fi. | Time-bounded member statements and offline grace periods (`offlineGraceDays`, default 30 days; admin configurable). Once the lease expires, `OrgTrustGate` denies inbound and outbound frames (`org.lease.expired`, `org.gate.deny`). Offline peers can also receive revocation gossip (Phase B5) from colleagues who have synced with the hub. | A revoked device can continue to communicate with offline colleagues on LAN until its statement lease expires or an updated directory snapshot / revocation gossip reaches those colleagues. |
| **Stolen unlocked phone** | An attacker acquires a physical employee handset that is unlocked or possesses the PIN, accessing enterprise chats or sending spoofed messages under the employee's org identity. | Remote revocation from hub console (`revocations.install`), device wipe commands via MDM, hardware-backed Keystore (`StrongBox` / TEE) prevents key export to another device, and the approver phone flow stops hub admin elevation. | Until the revocation list is published by the hub and synced by colleagues, local messages on the physical handset are readable, and LAN peers within the valid lease window will accept messages from the device. |
| **Hub operator abuse** | A malicious or compromised hub operator attempts to forge organization member statements, eavesdrop on LAN communications, or impersonate employees. | Offline root key architecture (`keytool init-root`) kept offline; hub operates under a bounded delegation certificate (`issue-delegation`) that cannot alter root parameters. Direct LAN communication uses TLS and pairwise E2E/sealing keys that the hub operator never sees. Revocations can only be signed by the offline root or authorized delegate. | A rogue operator possessing a valid delegation key could sign synthetic directory statements for unauthorized device IDs until the delegation certificate expires or the offline root revokes the delegation serial. |
| **Key regenerated** | An employee handset undergoes Android Keystore key regeneration (e.g. after daemon restart, keystore corruption, or `IdentityKeyAction.REGENERATE` triggered by parameter mismatch), changing the private/public key pair. | Strict binding between presented TLS certificate and verified enrolment SPKI public key. Keystore key change immediately causes presented TLS leaf public key to differ from the hub-issued member statement, causing `OrgTrustGate` to fail-closed with `IDENTITY_MISMATCH` (`org.gate.deny reason=identity_mismatch`). The app transitions to degraded identity state and requires explicit re-enrolment. | Device loses access to enterprise groups and peer direct chats until re-enrolled; previous encrypted local chat history remains protected under local DB key. |
| **TOFU spoof** | An attacker on the local LAN attempts a Trust-On-First-Use (TOFU) man-in-the-middle or spoofing attack against an unpaired colleague's device. | Authoritative organization directory pinning. An incoming connection from an org member verifies against the cryptographically signed organization directory snapshot / member statement. The verified organization statement authoritatively overwrites or precedes unverified TOFU pins (`org.pin.replaced`), preventing unauthenticated peers from claiming an org colleague's device identity. | In a non-enrolled personal context or before the initial directory snapshot is synced, standard TOFU rules apply (mitigated by Pairing v2 6-digit numeric comparison). |
| **Gossip flooding** | A LAN peer floods the mesh with fake revocations or large frames. | `rvg1` requires a live TLS key bound to a cached same-root directory statement. The receiver caps the frame, parses at most one requested 64 KiB JSON body per peer and root per ten-minute window, and verifies it before saving. `org.revocation.lan` records requested-list outcomes. | Authenticated peers can still consume bandwidth and spend one exchange window on an invalid list. |
| **Statement replay** | An attacker replays an older directory snapshot, member statement or signed revocation list. | Directory epoch, version and issue-time checks protect statements. The per-root signed revocation list persists across restart, replaces only on a strictly higher verified version, and keeps known delegation cutoffs. An unreadable saved list suspends offline organisation trust. | An offline device needs an eligible peer that has learned the change. Older builds and remote serial-only revocations without a device-ID or delegation cutoff still depend on Hub enforcement and directory refresh. A local rollback of all app data is outside this protection. |

## Organisation Tier (ADR-134)

Flash establishes a three-tier trust model for peer communication:
1. **Stranger (Tier 1):** Discovered via mDNS/NSD, Wi-Fi Direct, or transport beacon, but neither paired nor attested by an organisation snapshot. All application payload processing is blocked (`isTrustedPeer == false`).
2. **Colleague / Organisation (Tier 2):** Attested by a signed `OrgMemberStatement` chained to an enrolled root certificate, within a valid time-bounded lease (`now <= lastSuccessfulSync + offlineGraceDays`), whose live TLS leaf certificate public key strictly matches the statement SPKI fingerprint (`sha256(statement.subjectPublicKey) == liveTlsLeafSpkiSha256`).
   - Capabilities granted: 1:1 chat messages, deliveries, reactions (`mayReact`), read receipts, typing status, voice/video incoming calls/ringing (`mayRing` — auto-answer strictly forbidden).
   - Capabilities denied: Push-to-talk audio (`mayPushToTalk` requires Tier 3 Paired), group creation/joining (`mayCreateGroupWith`, `mayAddGroupMember`), group administration (`mayAdministerGroup`), vouching (`mayVouch`), and swarm serving (`mayServeSwarm`).
3. **Paired (Tier 3):** Explicitly authenticated via out-of-band numeric SAS comparison (Pairing v2). All capabilities enabled.

### Rule 3.2 TOFU Pin Replacement
When a connection is received from a peer claiming to be an enrolled colleague:
- If a stored pin exists and matches the statement fingerprint, binding succeeds.
- If a stored pin exists from a prior TOFU (Trust-On-First-Use) discovery and differs from the authoritative statement fingerprint:
  - The resolver replaces the TOFU pin in the `trustStore` with the statement fingerprint, logging `org.pin.replaced`.
  - The live session that presented the mismatch fails closed (`bindingOk = false`). The subsequent handshake with the legitimate colleague presenting the correct key succeeds.
  - A stored pin whose source is `PAIRED` or `VOUCHED` is **never** replaced by an organisation statement.

### Clock Skew and Lease Expiration
- Device clock is continuously validated against the snapshot sync timestamp. If `now < lastSyncSuccessMs - 5 min`, clock rollback is flagged (`OrgLease.Expired(reason = CLOCK)`).
- If `now > lastSyncSuccessMs + offlineGraceDays`, the lease expires (`OrgLease.Expired(reason = TIME)`).
- In both expired states, `resolve(deviceId)` returns `null`, immediate offline colleague chat fails closed, and UI renders honest reconnect notices matching Plan B Section 9 strings.


<!-- folded 2026-10-15 from logs/streams/S2-server/security-additions.md; ADR numbers kept as written there -->
## Folded from stream S2-server (security-additions)

# S2-server security additions (fragment; integrator folds into `docs/security.md`)

## Threat rows — directory privacy (Plan A2)

| Threat | Mitigation (built) | Residual risk |
|---|---|---|
| Directory enumeration by an enrolled device | Single lookup is rate-limited (60/min, 10/min misses); ids are 128-bit random; miss bursts audited; lists/cursors/counts/groups/presence reveal nothing about hidden rows (leak matrix tested). | An insider of a hidden department can still copy what they see (no DRM). |
| Hidden-department membership oracle via error codes | Missing, hidden and unlisted ids share one 404 body (status+code; only per-request correlation id differs). | Response timing is not padded (plan: not a goal). |
| Hub operator / compromised hub reads everything | No mitigation by design: the hub stores plaintext names/departments; hidden is listing-only. | Console help text and protocol doc state this literally; UI must not promise more. |
| Local-network name leakage (NSD device names) | None (out of scope). | Documented in console help + protocol: hidden does not hide LAN names. |
| Stale directory after a hide/unhide | Every `hidden` change bumps `directoryEpoch`; clients fully resync. | A client that never refreshes keeps stale rows until it does (existing conversations intentionally stay). |

## What hidden means (normative, mirrors console help)
"People in other departments will not see this department, its people or its
groups in the directory. They can still message each other if they already know
each other. Devices on the same Wi-Fi may still see each other's device names.
Administrators and the department's own members still see it."
"Applies to everyone's directory at their next update."

## Threat rows — Announcements (Plan A3, ADR-138, 2026-10-15)

| Threat | Attack Scenario | Mitigation (built) | Residual Risk |
|---|---|---|---|
| **Eavesdropping by hub operator or database extraction** | Hub administrator or attacker with disk access reads announcement content. | Plaintext on hub by design (ADR-138). No claim of encryption anywhere in code, strings, or docs. Console composer and app show explicit honesty notice: `Announcements are stored as plain text on your company's server. Administrators can read them.` | Anyone with read access to `flash-hub.db` or server memory can read announcements. Not end-to-end encrypted. |
| **Impersonation of poster** | Malicious device claims to post on behalf of an executive, department head, or other colleague. | Server strictly derives poster device ID, department, and display name from the authenticated bearer token (`HubApiGate`), not request body fields. Any client-supplied poster fields in JSON are ignored. | Compromised device identity private key allows posting as that device until revoked. |
| **Department head scope spoofing** | Department head attempts to broadcast company-wide (`scope=org`) or to another department. | Server validates caller's role and department. Non-org admins posting with `scope=org` or `departmentId != caller.departmentId` are rejected with `403 ERR_FORBIDDEN` (`org_ann_not_allowed`). | None; role and department membership are enforced authoritatively by the server. |
| **Hidden department announcement leakage** | Outsider in Department A attempts to discover announcements of hidden Department B. | Search (`AnnouncementStore.search`) and changes feed (`AnnouncementStore.getChangesFeed`) apply SQL predicate: `scope = 'org' OR (scope = 'department' AND department_id = ?)`. Outsiders receive zero results for other departments' announcements. | None; filtered authoritatively at SQL query execution. |
| **Notification leakage via OS or push** | Lock-screen notification or push preview reveals sensitive body text. | Server and client push payloads omit announcement body entirely; notifications contain only the title. | Title text may still appear on device lock screens if the user enabled lock screen notifications. |
| **XSS / HTML injection in console or app** | Attacker embeds `<script>` or HTML tags in announcement title or body. | `AnnouncementText.clean` normalizes Unicode, strips bidi overrides (`\u202E`, etc.), zero-width chars, and control chars. Admin console builds DOM strictly via `textContent` and `createElement`, never `innerHTML`. | None; raw HTML/tags are treated as pure literal text. |


## Threat rows — Sealed files through the hub (ADR-215, P1 server and P2 client transport built 2026-10-20)

The hub stores **ciphertext only** and never receives a file key. The first rows describe what the server enforces (P1);
the rows marked *client* describe the P2 transport (`HubFileSealing`, `HubFileTransfers`). Nothing calls the client yet
(P3 wires it into chat), nothing is deployed and nothing is device-verified.
*Update 2026-10-20 (P3):* chat now calls the client for 1:1 files; the rows marked *P3* cover the ticket message. Still
nothing is deployed or device-verified.

| Threat | Attack Scenario | Mitigation (built) | Residual Risk |
|---|---|---|---|
| **Hub operator or database extraction reads a file** | The operator, or anyone who copies `data/flash-hub.db` and `data/files/`, tries to read a transferred file. | The body is client-sealed (AES-256-GCM, ADR-215 D1/D2) before it leaves the sender; the hub stores and returns opaque bytes and one whole-blob SHA-256. No key, no name, no plaintext-derived field is ever sent to the hub. | The hub learns size, timing, sender and recipient ids. Metadata is deliberately not hidden. |
| **Crafted `fileId` used as a path** | A sender posts `fileId` values such as `../data.key` or `..%2f..%2fflash-hub.db` to read or overwrite another file. | `fileId` must be exactly 32 lowercase hex characters (`FileStore.isFileId`) before any filesystem call; the storage path is `files/<fileId>/<index>.chunk` where `<index>` is an integer range-checked against `chunkCount`. No other request value reaches a path. | None known. |
| **A non-recipient downloads the file** | An enrolled device that is not on the recipient list calls `GET /api/v1/files/{id}/chunks/{i}`. | The recipient set is stored at create time and checked on every status/chunk read (`FileStore.access`); a group file is **also** re-checked against the live group roster, so a removed member loses access and a new member never gains it. | A recipient can always forward the key (unavoidable for any E2E file). |
| **Replayed or conflicting chunk overwrites stored bytes** | A device replays a `PUT` with different content for an index already stored, or retries the same chunk. | The per-index SHA-256 is stored with the row: an identical retry answers `204` and changes no counter, a different body answers `409 ERR_CONFLICT` and never overwrites. `create` is idempotent per `fileId` only when every metadata field matches, otherwise `409`. | None known. |
| **Storage exhaustion** | One device (or the whole organisation) fills the hub's disk with uploads. | `maxFileBytes`, `deviceStoredBytes`, `globalStoredBytes` and `maxFilesPerDevice` are checked **inside** the same `BEGIN IMMEDIATE` transaction that inserts the row, so two racing senders cannot jointly overshoot; an unfinished upload counts against the cap from `create`. The sweeper deletes abandoned uploads after 24 h and ready files after `fileRetentionDays`. | An organisation insider can always fill its own allowance. The operator's disk is protected only up to `globalStoredBytes`. |
| **A cancelled or expired file lingers on disk** | After a cancel, an expiry or a crash, the ciphertext stays readable on the server disk. | `DELETE` removes the rows and then the directory; the sweeper deletes expired/abandoned files and their rows; the startup consistency pass removes orphan directories and drops chunk rows whose bytes vanished. | A crash between the database commit and the file delete is repaired by the next pass, not instantly. |
| **Secrets in logs or audit** | Content, keys, file names or whole ids appear in the audit chain or the log. | Audit actions (`file.create`, `file.chunk`, `file.complete`, `file.read`, `file.cancel`, `file.sweep`) carry the first 8 characters of the id, the chunk index and byte counts only. `nameHint` is stored but never returned, never shown and never audited. | An operator can read the per-file hint it typed itself. |
| **A restore without `files/` pretends a file is intact** | The database is restored from a backup that did not include `data/files`. | A chunk row whose file is missing answers `503` (never an empty body), and the sweeper removes the row after retention; `complete` refuses to mark such a file ready. | The recipient must ask the sender to send again. |
| **A hostile or broken hub serves other bytes** *(client)* | The hub (or anything between it and the device) returns a chunk from another file, another index, a truncated or a flipped chunk, or claims different sizes. | Every chunk is AES-256-GCM with the chunk index, file id, chunk count and plaintext length in the AAD and the index in the nonce: a moved, swapped, truncated or altered chunk does not open. The download first checks the hub's status against the sender's ticket (id, ciphertext hash, sizes, count, sender) and fetches nothing on a mismatch; a chunk body longer than expected is never read past `expected + 1` bytes; the assembled file is re-sealed and its hash compared with the sender's before it is handed over. | A hub can refuse service (withhold or delete a file); that is visible as a failed download, not as wrong content. |
| **A file key stolen from the device** *(client)* | Malware or a backup extraction reads the upload record under `<root>/up/<fileId>.state`, which holds the file key until the upload is released. | The record lives in app-private storage next to the plaintext it protects (the key gives nothing the source file does not already give); P3 calls `releaseUpload` once the message is stored, which deletes the record. No key is logged, `HubFileKey.toString()` is redacted, probes carry 8-character ids. | A device whose private storage is read loses its files anyway. Android Auto Backup / desktop backup rules for the record folder are P3 work. |
| **Nonce reuse by a resumed upload** *(client)* | A resumed upload seals a *different* plaintext under the key and index of a chunk that already left, which with GCM leaks the XOR of the two plaintexts and the authentication key. | The key and the ciphertext hash are saved before the first byte leaves; a resumed run re-hashes its source and, when anything changed, withdraws the upload (`DELETE`) and ends with `SourceChanged` instead of sealing new bytes. A record whose key does not decode is withdrawn the same way. Sizes and layout in a record must agree with each other or the record is refused. | A source that changes and changes back between two reads of the same chunk inside one run is not detected; the recipient's whole-file check then fails. |
| **A state record edited on disk** *(client)* | Something writes the state file to point at another hub, another file id or an inconsistent layout. | The record carries a SHA-256 check line, every field is shape-checked (id 32 lowercase hex, sizes in range, layout consistent, bitmap without stray bits), and a record for another hub is never resumed (`NotThisHub`). A record that fails any check starts the transfer over instead of trusting it. | The check line is an integrity check against torn writes, not a MAC: a process that can write app-private storage can forge it (it could also replace the source file). |
| **The file key travels readable** *(P3)* | A device with readable hub content switched on (`contentViaHub`) sends the ticket as a readable hub frame, so the hub operator reads the key and then the file. | `HubChatBridge.sendHubFile` seals or sends nothing (no readable fallback), and an inbound `HUB_FILE` that did not arrive in a sealed envelope is rejected even when readable content is allowed (HUBFILE-U16/U18; mutation-checked). A peer without a published sealing key gets a Failed row with `HUB_FILE_NEEDS_SEALING` before any byte is uploaded. The ticket never goes over the LAN either (D17). | None known for the key; the hub still sees the ticket's size and timing as with any sealed message. |
| **A forged or replayed ticket** *(P3)* | A colleague sends a ticket naming another person as the author, or reuses a known file id with another key or sender to swap the file under an existing message. | The ticket's author must equal the sealed envelope's sender (mutation-checked). A file id already stored from another sender or with another key is refused and logged with 8-character ids; a byte-identical replay is a duplicate that only earns its receipt. Every field is bounded by `HubFileFrameCodec` (chunk size, count matching the layout, a safe name, no group id). | A colleague who is a real recipient can always send a file it chose; it cannot pass it off as someone else's. |
| **A file name that escapes the received folder** *(P3)* | A ticket names the file `../../evil` or an absolute path. | The name is sanitised when the sender claims the send and again when the receiver places the file; the file goes to `<received>/<transferId>/<name>` with the transfer id built from the 32-hex file id (HUBFILE-U34). | None known. |
| **A file from a stranger downloads by itself** *(P3)* | An organisation colleague the person never paired with sends a large or unwanted file, and the per-type auto-download setting fetches it. | Automatic download needs a paired sender **and** the per-type setting (AGENTS.md section 19, D18 refined); a file from an unpaired colleague waits with Accept and Decline. | A paired peer can still fill the auto-download allowance the person chose. |
| **A forged or unauthorised group ticket** *(P4)* | A colleague who is not a member of the group, a member who was removed, or a device the group does not know sends a ticket for the group's chat, or a removed device keeps receiving. | A group ticket is stored only when the group is linked to the hub, the author is an active member this device trusts (`isActiveGroupMember`: paired, vouched, or on the hub's signed roster), and this device has not itself been removed; a signed group also needs the author's message signature. A refusal is acknowledged to the hub (no redelivery) and earns no receipt (HUBFILE-P4-U52; mutation-checked for the member and the linked checks). The hub re-checks the live roster on every read, so a member removed after the send cannot fetch. | A member removed after fetching keeps the bytes it fetched (the group has no per-sender keys, FO-27). |
| **The group file key travels in a group frame** *(P4)* | A key placed in a group frame would be readable by the relay and by every recipient of that frame. | The key exists only in the sealed per-member ticket (`HubChatBridge.sendHubFile`); the group's own frames carry no file fields, and the drain never falls back to the bare group message for a ticket row (HUBFILE-P4-U50; mutation-checked). | Every ticket recipient holds the same key, as any shared file does. |
| **A receipt retires the other members' tickets** *(P4)* | A one-to-one receipt for a group message id deletes the whole outbox row, so one acknowledgement (or a guessed id) ends delivery to everyone else. | A group ticket is acknowledged with a group receipt; it is recorded per member and only for an active member, and the row is retired when no member is pending (HUBFILE-P4-U51; mutation-checked). | None known. |
| **A ticket swaps a file under someone else's message** *(P4)* | A ticket reuses the message id of another author's, or of a deleted message, to put a file into an existing bubble. | A ticket may fill in only a bare group message of the **same author and group** that is not deleted and has no attachment (`attachHubFileToBare`, HUBFILE-P4-U03/U53; mutation-checked); any other reuse is refused. | None known. |
| **File keys at rest on the device** *(P3)* | A backup or a copy of app storage reads the keys of received and sent hub files. | The keys are in the `hub_file` table of the chat database, which carries the same protection as the messages themselves; the engine's upload record (which holds a key until the upload is released) is under `noBackupFilesDir/hub-files` on Android (never in Auto Backup) and `<stateDir>/hub-files` on desktop, and is released once the ticket is stored. | Someone who can read the chat database can read the files anyway. The desktop state folder has no backup exclusion because the app runs no backup. |

## Hub-relayed Group End-to-End Encryption (`GROUP_SEALED_V1` / `hge1`, HR10, 2026-11-13)

| Threat | Attack Scenario | Mitigation (built) | Residual Risk |
|---|---|---|---|
| **Hub operator or database dump reads group chat messages** | Hub relay RAM, logs, or `flash-hub.db` (`mailbox_envelopes`) are inspected or compromised. | `GroupRelaySealing` seals `GROUP_FRAME` inside AES-256-GCM (`GROUP_SEALED_V1`) under a 256-bit epoch key known only to group members; `GROUP_KEY_DIST_V1` travels pairwise inside `SEALED_V1`. `GroupE2eeRelayOpacityTest` and `HubGroupE2eeTest` prove the Hub sees and persists only opaque ciphertext. | Metadata (group id in header, epoch, sender id, timestamp, size) remains visible for relay routing; Announcements remain plaintext on Hub by design (ADR-138). |
| **Removed member reads post-removal messages** | A removed or leaving member keeps old epoch keys and intercepts new envelopes. | Membership changes rotate to a new epoch (`canSend = false` on obsolete keys) with a fresh 256-bit key distributed only to remaining active members; `openSealedGroup` rejects non-member senders/recipients fail-closed. | A removed member retains epochs held before removal (same forward-until-removal bound as Signal/MLS without per-message ratcheting). |
| **New or rejoined member reads pre-join or gap history** | Newly added or rejoined member requests old keys to read past epochs or the window while removed. | Only the current canonical epoch key is distributed on join/rejoin; no historical key push exists, so pre-join/gap ciphertext cannot decrypt. | Sender-side retroactive re-encryption is intentionally absent; offline-queued epochs may arrive slightly delayed via mailbox drain. |
| **Downgrade to readable plaintext group relay** | A malicious Hub or misconfigured older client injects unsealed `GROUP_FRAME` / `LEGACY_GROUP`, or sender toggles `contentViaHub`. | When `HubGroupE2eeCoordinator` is wired (`groupE2ee != null`), `HubChatBridge` never falls back to readable `GROUP_FRAME` (verified by mutation test), rejecting unsealed inbound frames (`_droppedPlain`) and pausing sends (`LEGACY_MEMBERS_PRESENT` / `BLOCKED_KEY_CHANGED` / `BLOCKED_IDENTITY_MISMATCH`) with honest UX disclosure. | Older un-updated clients without `hge1` cannot exchange messages in E2EE-enforced groups until updated; explicit fail-closed UI explains why. |
| **Epoch spoofing / author forgery / key substitution** | Insider or rogue Hub alters group id, epoch, key id, sender id, msg id, or timestamp on a ciphertext. | Length-prefixed binary AAD binds all 7 fields into AES-256-GCM and ECDSA-P256 author signature (`crypto.sign`), with epochs bounded to `0..MAX_VALID_EPOCH` (`1_000_000_000L`) and creator identity pinned via directory Identity PINs (`DirectoryHubSealing.identityPublicKeyEncoded`). Deterministic `(rosterVersion, epoch, keyId)` tie-breaking prevents divergent canonical epoch selection. | Compromised device identity key can send in active epochs until device revocation/replacement (HR6 + HR5). |
| **Key extraction from device backup or local disk** | Android Auto Backup or desktop user process reads stored epoch keys. | Desktop stores keys in `FileHubGroupEpochKeyStore` (`IdentityKeyVault` DPAPI/owner-only vault, atomic `0600`); Android uses `AndroidHubGroupEpochKeyStore` (`KeystoreSecretSealer` AES-256-GCM in SharedPreferences excluded in `backup_rules.xml` & `data_extraction_rules.xml`). | A process with same OS user credentials/root on an unlocked device can invoke the vault/Keystore. |

## Hub Readiness Threats: HR6, HR7, HR8, HR9, and HR11 (2026-11-14)

| Phase / Area | Threat & Attack Scenario | Mitigation (built) | Residual Risk |
|---|---|---|---|
| **HR6 — Device Replacement** | Lost/stolen old device keeps authenticating over Hub REST/relay or LAN; department head escalates scope or replaces admin/approver/linked device; replacement link replayed/retried concurrently or exceeds fleet quota; interrupted enrollment or server crash leaves half-revoked/locked state without recovery path. | `POST /admin/api/v1/devices/{id}/replace` requires `stepUpOk(REPLACE_DEVICE)`, acquires per-device lock in `AdminApi.kt` (`replaceLocks`) + durable SQLite state via `IdentityStore.beginDeviceReplacement` (`hub_device_replacements`, Migration 4), enforces `ConsoleScope` + org-admin-only checks (`isOldAdmin`, `targetRole == ADMIN`, `approverDeviceId`, `enrolledDeviceId`, `linkedDeviceId`), validates target department/group membership & `remainingQuotaAssumingRevoked` before mutating, atomically revokes old identity/bearers/directory/admin bindings + updates monotonic `RevocationList` (persisted across restart & HR5 LAN gossip), and issues a one-use expiring PoP-enforced enrollment invite. Pending replacements return `409 Conflict` with `replacementInviteId` exposed on `GET /admin/api/v1/devices/{id}` for operator revoke+reissue, while `reconcileInterruptedReplacements` + `IN_PROGRESS_LEASE_MS` recover orphaned crash states safely. | If an old device and LAN peer are both isolated offline without exchanging HR5 revocation gossip or renewing expired leases, cached org membership remains bounded by `offlineGraceDays`. |
| **HR7 — Announcement Notifications** | Lock-screen notification leaks confidential announcement body text; initial sync/reconnect/epoch-reset floods notifications; outsider receives hidden/foreign-department announcement; user muted alerts still blocked from reading news. | System notifications display **title-only** copy (`NotificationDecision`, `FlashNotificationManager`, `DesktopNotificationManager`) and suppress initial sync, `fullResync` (including Hub epoch mismatch resets detected via `expectedEpoch` on `GET /api/v1/announcements/changes`), non-matching `departmentId`, local author (`isAuthor`), and duplicates via bounded LRU; in-app feed remains usable when OS permission or app toggle is off; Announcements remain server-readable plaintext per ADR-138 and linked groups display an explicit confidentiality notice while unsealed. | An observer with physical sight of an unlocked or locked screen can still read the announcement title if OS lock-screen previews are enabled. |
| **HR8 — Cross-Route Transfer Continuity** | Route switch between LAN and Hub corrupts misaligned chunks (`64 KiB` vs `1 MiB`), adopts tampered partial bytes or swapped source files, loses partial state across restart, or commits duplicate completion rows / files. | `TransferRouteCoordinator` (persisted atomically via `FileContinuityCheckpointStore` in `noBackupFilesDir/transfer-continuity` / `stateDir/transfer-continuity`) & `EngineTransferRouteContinuityPort` bind `(logicalTransferId, senderDeviceId, recipientDeviceId, plainBytes, fileSha256Hex, senderSourceFingerprint)`, serialize active route ownership with monotonic `routeEpoch`, wire normal `sendFile` / `resumeTransfer` `LAN <-> Hub` handover (`TransferRouteFallback` / `HubFileBinding`), convert spans via strict interval containment (`TransferByteAlignment.intersectChunksCoveredBySpans`), verify plaintext chunk integrity & source fingerprint before resume, require whole-file SHA-256 (`WholeFileVerifier` / `IncrementalSha256`) before publication, and drop stale-epoch/duplicate/cancelled completions. | Physical multi-hundred-MB phone <-> Desktop handover awaits real hardware testing (`HR8-DEV-01`). |
| **HR9 — Off-LAN Voice & Video Calling** | Spoofed `from` in relay signaling, replayed/expired calls queued in offline mailbox, static TURN secret exposed to clients, ICE credentials expiring during long standby, spoofed inner `callId`/`senderDeviceId` exhausting replay caches, or revoked peers staying connected in 1:1 / group calls. | `RelayFrameRouter.handleInboundCallSignal` stamps authenticated `from = origin.deviceId`, enforces `ttlMs <= 60_000` and live-only routing (never persisted to mailbox), checks sender & target revocation; `GET /api/v1/calls/ice-config` mints HMAC-SHA1 time-limited credentials (`<expiry>:<deviceId>`) without returning `FLASH_TURN_SECRET` while clients proactively renew before expiry (`EnterpriseHub.ensureFreshCallIceConfig`); `OffLanCallSignalGuard` validates inner frame `callId`/sender/terminal state and `seq` monotonicity before recording `signalId` replay IDs; `CallCoordinator.terminateCallsForRevokedPeer` tears down 1:1 and `FlashGroupCallSession` legs on revocation. | Without OS push wake-up (FCM/UnifiedPush), incoming off-LAN call signals require an active Hub WebSocket connection (`HR9-DEV-01`, `HR9-DEV-02` queued). |
| **HR11 — Operational Monitoring & Restore** | Unreadable/quarantined mailbox rows go unnoticed, `data.key` mismatch silently corrupts restore, or `/health/detail` & `/metrics` leak operational internals. | `OperationalMonitor` evaluates `unreadable_queue` (combining failed decrypt/quarantine counters with durable `quarantinedOutstanding` SQLite count), `oldest_queued_mail`, bounded `disk_pressure`, `delegation_expiring`, and `tls_cert_expiring` with threshold warnings/critical states; `/health` exposes only minimal status (`ok` / `degraded` / `down`) while `/health/detail` & `/metrics` enforce `ManagementGuard` (loopback without proxy headers or `FLASH_MANAGEMENT_TOKEN`) and omit keys/plaintext; `HubServices.build` fails closed on missing/wrong `data.key`. | Live VPS + Chrome console + TLS + production-profile fleet soak remain open in `HR11-ENV-01` and `HR11-ENV-02`. |

## Cross-Department Relay & Hidden-Department Contactability (ADR-386, 2026-12-03)

| Threat | Attack Scenario | Mitigation (built) | Residual Risk |
|---|---|---|---|
| **Hub swaps a colleague's sealing key** | A compromised or malicious Hub serves a replacement sealing key (or a forged identity + sealing key) for a colleague, attempting to redirect E2E Hub messages to an attacker-controlled key without user confirmation. | `HubSealingPins` pins the first verified sealing key fingerprint seen per `deviceId`. On change, `HubSealingRotationPolicy.mayAutoAccept` permits automatic rotation (`HubSealingPins.rotate`) **only** when the peer's identity key is anchored outside the Hub directory (either via direct pairing `pairedIdentityFingerprint` or a verified, non-expired, non-revoked `OrgMemberStatement` under the pinned org root), the new sealing key's binding signature verifies against that same identity key, and the pinned old key was bound to that same unchanged identity key. The identity the old key was bound to is stored with the pin (`HubSealingPin.identity`, ERROR-1105), so the check holds across a restart; a pin with no recorded identity (one written before that fix, or just confirmed by the user) is treated as unverified, and the change is shown to the user. Any unanchored identity holds with `HubSealingStatus.KEY_CHANGED` for explicit user confirmation, and any identity mismatch fails closed with `IDENTITY_MISMATCH`. Hidden-department cross-department contact is separately enforced on the Hub via `externalContact` (`ContactPolicy.mayContact`) with non-leaking `404` / `ERR_UNKNOWN_RECIPIENT` / `ERR_NOT_FOUND` answers so unpermitted lookups and probes reveal neither existence nor keys. | For an anchored peer, a rogue Hub cannot substitute a key without compromising the peer's identity key or the offline org root/delegation chain (same trust bound as ADR-111/134); unanchored peers require out-of-band code verification. |
| **Hidden-department contact bypass or existence probe** | An outsider in another department queries `GET /api/v1/directory/people/{deviceId}`, `GET /api/v1/directory/members`, or sends 1:1 relay/call/mailbox/file frames to probe or message a member of a hidden department whose `externalContact` switch is off. | Server-side `ContactPolicy.mayContact` enforces default-closed `externalContact` (`false`) symmetrically across `DirectoryRoutes` (`404 ERR_NOT_FOUND`), `RelayFrameRouter` (1:1 `FLASH_RELAY` → `ERR_UNKNOWN_RECIPIENT`, `FLASH_CALL_SIGNAL` → `ERR_NOT_FOUND`, 1:1 `FLASH_META` dropped), `MailboxQueue`, and 1:1 `FileStore` routes—returning identical "not found" responses to missing devices. Only org admins or the hidden department's own `DEPT_HEAD` may toggle `externalContact` (`PUT /admin/api/v1/departments/{id}`, audited). Shared hub-linked groups (`?groupId=` / `?deviceId=`) return redacted key-only `MemberDto` rows (Q2b / `ERROR-1096`), and explicit LAN pairing remains unaffected (Q2a). | Response timing is not padded; direct LAN discovery/pairing between devices on the same network remains visible by design (Q2a). |

## Device Display-Name Integrity & Spoofing (ADR-387, 2026-12-03)

| Threat | Attack Scenario | Mitigation (built) | Residual Risk |
|---|---|---|---|
| **Name spoofing / impersonation** | A peer announces a colleague's name (or an arbitrary / hostile string with bidi overrides, control characters, zero-width spoofs, or excessive length) over LAN `Hello`, pairing `Hello`, or `PUT /api/v1/device/name`, or attempts to overwrite an administrator-assigned device name or rename another device. | Trust and routing decisions are bound strictly to cryptographic keys (`subjectPublicKey`, pairing pin, and signed `OrgMemberStatement`), never display names. For ORG colleagues under a valid lease, `PeerNameDirectory` (D8) forces the Hub directory name to win over self-reported LAN/trust names and reconciles trust-store and chat rows (`reconcilePeerNameFromDirectory`). `PeerNameDisambiguator` appends a 4-character device fingerprint suffix (e.g. `"Sam (a1f3)"`) in peer, nearby, and group-member lists whenever distinct device IDs share the same displayed name. `PUT /api/v1/device/name` enforces device-bearer-only identity (`principal.deviceId`, ignoring any body ID), per-device rate limiting (`HubRateLimits.deviceName`: burst 10, 10/min), `HubNames.clean` sanitisation (stripping control/bidi/zero-width chars, NFC normalising, capping to 128 code points; ZWNJ survives only between Arabic-script or Indic letters, where it changes the rendered text, never in Latin names — SCH-05), and `409 Conflict` when `name_locked_by_admin = 1`. Relay `FLASH_HUB_HELLO` is presence-only and cannot write `hub_devices` or `dir_members`. | Unpaired personal LAN peers remain self-named over TOFU/pairing when not governed by an organisation directory; two distinct devices whose fingerprints happen to share the same last 4 hex characters would share the disambiguator suffix (full safety-number / fingerprint verification remains authoritative). |

## One browser origin for every tenant console (M2, MASTER-MULTITENANT-PLAN §6.1a, 2026-12-08)

On a master, every organisation's console is served from the same origin (`https://<master>/o/<slug>/console/`). A path does
not isolate scripts in a browser, so the console keeps the tenants apart in these ways (built in M2, tested by `BasePathTest`,
`AdminCookieScopeTest` and `admin-ui-tests/tenant.test.mjs`):

| Threat | Mitigation (built) | Residual risk |
|---|---|---|
| One tenant's session cookie overwrites or is read by another's | A console under a base other than `/admin` uses its own cookie name, `__Secure-flash_admin_<slug>` (plain http: `flash_admin_<slug>`), with `Path=<consoleBasePath>/`, `HttpOnly`, `SameSite=Strict` and no `Domain`. Each tenant reads only its own name. A standalone hub keeps `__Host-flash_admin_session`. | None known for cookies themselves. |
| A cross-tenant write (CSRF) | The `Origin` header has no path, so it cannot tell tenants apart. Every write still needs the per-session CSRF token. A write carrying tenant B's cookie with tenant A's token is refused (tested). | See the XSS row. |
| One tenant's browser storage is used by another (theme, step-up key) | Every storage name of a prefixed console is suffixed with its base: the `localStorage` theme key and the IndexedDB `flash-hub-console`. | None known. |
| A console link or redirect escapes the tenant prefix | Asset links are relative to the shell. The API base, every redirect `Location` and the setup link are built from `consoleBasePath`. No `<base>` element is used (the CSP keeps `base-uri 'none'`). | A future root-absolute link would escape: guarded by the Node test "no console file names a root-absolute /admin/ URL". |
| **A script running on one tenant's console page (an XSS bug) calls another tenant's console API** | The console's CSP (`script-src 'self'`, no inline code) and the ban on `innerHTML`-style sinks make XSS unlikely. | **Accepted.** A cookie's path limits which URLs the cookie is sent to, not which page's script sends the request. So a script on tenant A's page can request tenant B's console API, and the browser attaches B's cookie if that browser is signed in to B. It can also read B's answers, including the session's CSRF token, because the origin is the same. This only matters for a person signed in to two organisations in one browser. If a review needs hard isolation, move consoles to per-organisation subdomains (an ADR-395 amendment). |

## The master service (M3, ADR-401, MASTER-MULTITENANT-PLAN §7, 2026-12-08)

One JVM, the master, runs many organisations. Each one is a full hub (`HubServices`) on its own pair of loopback ports, with its
own PostgreSQL database and role, its own root key and its own delegation. One front door publishes them as `/o/<slug>`. Built
in M3 and host-tested (`:server:master:test`, `MasterTwoOrganisationsE2eTest`, `master-ui-tests/`); nothing is deployed yet.

| Threat | Mitigation (built) | Residual risk |
|---|---|---|
| A master secret is read at rest | `master.kek` (exactly 32 bytes, owner-only, never created by `serve-master`) seals each organisation's root private key and database password (AES-256-GCM, the AAD names the organisation and the field). The root key exists in memory only while a delegation is signed. A log-capture test runs a whole provisioning and greps for the password, the setup code and the key bytes. | Whoever reads `master.kek` and the master database together holds every organisation's root. Back it up offline; it is not in the repository, logs or chat. |
| One organisation reaches another's data | One database and one role per organisation; `CONNECT` and `TEMPORARY` are revoked from `PUBLIC` on each database, so a tenant role cannot open another tenant's database (MTEN-09 checks this on the real server). The master's own role is `CREATEROLE CREATEDB`, not a superuser. Each hub keeps its own miss limiter and rate limits. | A PostgreSQL privilege bug would cross the line; the master role itself can reach every database. |
| The front door skips a hub gate | The front door strips `/o/<slug>`, refuses `/admin`, `/metrics` and `/health/detail` under a prefix (404), replaces the client's `X-Forwarded-For` with the address it saw, drops hop-by-hop headers, and joins the relay WebSocket frame by frame. A tenant hub binds loopback only and believes forwarded headers only from loopback. One test per rule (`FrontDoorTest`). | A proxy bug is shared by every organisation; the hubs' own gates still apply behind it. |
| One organisation takes the others down | Each hub starts and stops on its own; one that fails to start is `Degraded` and answers 503 while the others serve. Small fixed Netty thread groups per hub; a `max_connections` warning at start names the formula. | 50 organisations under load is measured in M8. |
| A suspended organisation keeps working | Suspend stops the hub and the front door answers 403 "This organisation is suspended." The delegation keeps being renewed so Resume needs no new keys (decision recorded in ADR-401). | Devices keep their certificates while suspended; they cannot reach the hub. |
| The master console is attacked | It listens on its own loopback bind (reached over an SSH tunnel), never through the front door (404). Password (12–128 characters, PBKDF2) plus a mandatory TOTP code; 5 failures lock the account for 15 minutes. Session cookie `__Host-flash_master` (`Secure`, `HttpOnly`, `SameSite=Strict`, `Path=/`), 30 min idle and 12 h absolute. Every write needs the session's CSRF token, which is stored hashed and replaced when the console reloads, plus a same-origin `Origin`/`Sec-Fetch-Site`. CSP `script-src 'self'`, no inline code, no `innerHTML`, and the shared hub-console files it reuses are served from a fixed list. Every change is in the hash-chained master audit log. | A `__Host-` cookie needs a secure context: `http://127.0.0.1` through the tunnel is one in current browsers, checked by MTEN-16. |
| A crash mid-provisioning leaves an orphan | Every step checks what exists (role, database, files) before acting and records the step it finished; Retry continues, Discard removes the role, database, directory and rows. Failure injection after every step is tested. | A step that half-finishes inside PostgreSQL DDL is retried as a whole. |

## The organisation list (M4, MASTER-MULTITENANT-PLAN §8, 2026-12-09)

The master answers `GET /api/v1/orgs` and `GET /api/v1/orgs/{slug}` publicly on its front door, so the app can offer "Find my
organisation". Each entry is signed with the master's listing key (`master-listing.pk8`, P-256), which is separate from every
organisation's root key. Built and host-tested in M4 (`OrgListingTest`, `FrontDoorTest`, `OrgListingEntryTest`,
`OrgListingSignatureJvmTest`, `AdminApiTest`, `admin-ui-tests/listing.test.mjs`).

| Threat | Mitigation (built) | Residual risk |
|---|---|---|
| A proxy or network attacker changes an entry, for example to point a hub URL or root fingerprint at their own server | Every entry is signed at response time over a canonical encoding of every field (`flash-org-listing-v1`, golden vectors pinned against an independent encoder and openssl). The app trusts an entry only under the listing key built into it, and checks the field limits before verifying (M7). | A stolen `master-listing.pk8` signs anything until the apps carry a new key. It sits next to `master.kek` with owner-only permissions; `serve-master` refuses one that others can read. |
| An old signed entry is replayed after the organisation is delisted or moved | `issuedAtMs` is the moment of the answer, so the app can refuse an entry older than its freshness window (M7). The entry also binds `rootFingerprint`, and enrolment still pins that root, so a replayed entry can only lead to the real organisation's hub. | The freshness window is a client decision in M7. |
| The list reveals organisations that do not want to be found | An organisation is listed only when it is active, has its root key, the operator allows it, and the organisation itself lists it (D-6). Any other slug, including suspended and still-provisioning ones, answers exactly like an unknown one (`404 "Not found."`, same body apart from the correlation id). Both switches default off. | Whoever guesses a slug can still try `/o/<slug>/api/v1/hub`, which answers for every active organisation, listed or not. The list is a directory, not access control. |
| The list is scraped or used to load the database | One budget of 60 requests a minute per client address for both routes; `limit` is 1..50; `q` is at most 64 characters with no control characters; the search is a literal substring (`%`, `_` and `\` are escaped), so a query cannot become an expensive pattern. Keyset paging, never `OFFSET`. | A distributed scraper gets the public list, which is public by design. |
| A tenant administrator lists another organisation or changes its text | The tenant console's routes act only through that hub's `MasterHooks`, which is bound to one organisation id when the master starts it; the hub has no way to name another. Each change needs an organisation-scope session, the CSRF token and a step-up naming the exact value. It is audited in the hub's log and in the master's hash-chained log. | A department-scope administrator cannot reach the routes (403). |
| A description carries hidden text (bidi overrides, zero-width marks) to mislead people | `OrgDescription.clean` normalises to NFC, drops bidi and zero-width marks and unpaired surrogates, and collapses white space before the master stores it. The display name stays master-only. | Look-alike characters in a description are still possible; the signed `name` and `rootFingerprint` are what identify the organisation. |

## Organisation join requests (M5, MASTER-MULTITENANT-PLAN §9, 2026-12-09)

A device that is not a member can ask a listed organisation to let it in, and an organisation administrator answers in the
console. The applicant's three routes are public on a hub its master runs, so a device with no certificate can reach them.
Built and host-tested in M5 (`OrgJoinRequestsTest`, `OrgJoinRoutesTest`, `AdminApiTest`, `CertGoldenVectorTest`).

| Threat | Mitigation (built) | Residual risk |
|---|---|---|
| Someone asks in another device's name, or with a key they do not hold | The request is signed by the device key over every field it carries and the hub's root fingerprint (`flash-org-join-v1`, golden vector). The hub verifies before storing anything. | Anyone can ask in a name they choose; the administrator decides who is let in. The console shows the device id and the note, nothing more. |
| A captured request is replayed | `createdAtMs` must be within 5 minutes of the hub clock and later than every earlier create from that device id, so the same signed body works once. | None within the window beyond what the original request already did. |
| The invite an acceptance mints is stolen (leaked log, shoulder-surfing, a second device) and used | The invite is one-use, member-only, valid 7 days and bound to the SHA-256 of the key that asked; enrolment refuses any other key with `403 "This invite belongs to another device."` before anything is consumed, so a thief cannot spend it or burn it. | The device that asked can enrol only once; a lost phone must ask again. |
| The invite token is read from the database or a backup | It is sealed with the hub's data key (`data.key`, AES-GCM, a context naming the request id), and dropped when the device enrols or the acceptance expires. The hub refuses to run join requests without the data key. | Whoever holds both the database and `data.key` can read a waiting token, but it is still bound to the applicant's key. |
| A poll token is guessed, or a request id probed | The poll token is 256 random bits, stored only as a SHA-256. An unknown id, a wrong token and a missing token all answer the same `404` through one code path, comparing against a fixed hash when the id is unknown. 120 polls per hour per request id. | None known. |
| A poll token is confused with a device bearer, or a bearer with a poll token | The token travels only in `X-Flash-Poll-Token`. A call that carries `Authorization` is refused with `400` before anything else, and the gate opens only these three exact routes (`/api/v1/org-join-requests` and one `/{id}` segment), nothing deeper. | None known. |
| The routes are used to flood an organisation or the database | 5 creates per hour per address and 3 per day per device id; at most 500 waiting requests per organisation (`429` with its sentence), counted in the write transaction; one waiting request per device (a unique index). Waiting requests expire after 14 days and finished ones are deleted 30 days after expiry. | A distributed flood can fill the 500 waiting places for 14 days, which blocks new requests (not members). The administrator can reject them; a bulk reject is M6 console work. |
| An organisation that does not want requests receives them | Creating needs the organisation to be listed now (both D-6 switches on, organisation active); otherwise `404`. A standalone hub has no such routes at all. | An applicant already waiting can still poll and withdraw after the organisation leaves the list, by design. |
| A request is accepted and withdrawn at once, or accepted twice | Every decision is one update conditioned on the request still waiting, under the hub's write lock; the invite and the status change commit together, so a lost accept leaves no invite (tested with racing threads). | None known. |
| A department head lets someone in | The console routes are organisation scope only (403 for a head), and each decision is audited (`orgjoin.accept`, `orgjoin.reject`). | None known. |
| The stored client address identifies a person | `client_ip_hash` is an HMAC of the address under a random key that lives only in memory and changes every UTC day. | None known. |

## The SIMPLE console and email (M6, MASTER-MULTITENANT-PLAN §10, ADR-399, 2026-12-09)

A hub a master runs uses the SIMPLE console (§10.1). The trade-offs are deliberate:

| Threat | What stops it | What remains |
|---|---|---|
| A stolen console session acts without a second factor | SIMPLE has no step-up: a session plus the CSRF token may revoke devices, create invites and change settings. Every such action is audited, and the dangerous installs (delegation, revocation list, recovery codes, signer, approver) do not exist on a SIMPLE hub (`404`); the master manages them. | A session is as strong as the browser that holds it. Sessions end on a password or email change and after the idle limit. |
| Password guessing | Five failures lock the address for 15 minutes; the admin port is limited per caller. | An administrator who keeps codes off is protected by the password alone. The console recommends codes at setup. |
| A mailbox compromise used to take a console account | A reset link sets only the password; it never removes the authenticator. Only the master operator removes one, and the owner is told by email. Every reset ends every session and mails `password_changed`. | An account without codes falls to whoever reads its mailbox. |
| A link read from a database dump or a log | The hub stores only the SHA-256 of a link's 32 random bytes; the token sits in the URL fragment, which browsers send to no server and no Referer; links, tokens and full addresses are never logged (addresses are masked `j***@example.com`). | Whoever holds the email holds the link until it is used or expires (setup 72 h, reset 60 min, email change 24 h). |
| A link used twice, or two requests racing on one link | Using a link marks it in the same `UPDATE … WHERE used_at_ms IS NULL AND expires_at_ms > now` that finds it; a newer link of the same purpose voids the older ones. | — |
| Finding out which addresses have accounts through "Forgot password" | The answer is the same `202` for every address, with the same hashing work; 3 requests an hour per address and 10 per caller, past which it still answers `202` and sends nothing. With no mail server the route answers `503` for every address, which says only that mail is off. | Response timing differs by the database write and the mail queueing of a real reset. |
| An email change that hijacks the account | The new address must open a link sent to it; the old address keeps working until then and is told afterwards. The change ends every session. | Someone who already holds a session can move the account to their own address. |
| Mail sent in clear or to an impostor | The master requires STARTTLS (or TLS on 465), checks the server's name and certificate, and never falls back to plain SMTP. Queued parameters (which carry links) are sealed with the master key and wiped once sent or failed. | The mail provider and the recipient's mailbox see the link in clear. |
| One organisation claiming another's admin address | Every console email is reserved in the master's index before a hub writes it (an organisation's first admin in the same transaction as its row); an address another organisation has is refused, and an email-change confirmation reserves again before it commits. | The index is a cache of the tenants' own records; a crash between the two writes is repaired by the master's reconcile job (start and hourly), which never moves an address another organisation holds. |
| Finding out which addresses have console accounts through the master's `/console` page | Accepted by ADR-397: the page must find an administrator's organisation from the email alone. It is limited to 10 lookups a minute per client address, names no organisation for an unknown address, escapes what it echoes, and refuses a form posted from another site. | Someone who asks slowly learns, address by address, that a console account exists, and from the redirect which organisation it belongs to. |
| The master operator acting on an organisation's admins | "Add the first admin", reset, change email and remove authenticator go through the organisation's own hub, are audited in both the master's log and the hub's (actor `master`) with masked addresses, and email the administrator. The link the operator sees is the one in the email. | The operator can take over any console account: the master is trusted with every organisation by design (§7). |
| A logo upload that exhausts memory, or carries the uploader's location | The hub refuses more than 1 MiB before reading it, accepts only PNG and JPEG by their first bytes, reads the width and height from the header and refuses more than 4096 either way before decoding (a 20000 × 20000 PNG of a few kilobytes is refused), and decodes at most two uploads at once. It redraws the centred square at 256 × 256 on a fresh ARGB image, so EXIF (including GPS), text chunks and colour profiles are gone. The master stores only a PNG whose hash it checks. | A crafted image within those limits that crashes or slows the JDK's own PNG or JPEG decoder; the decoders are not sandboxed. |

### ADR-405 · Look suggestions

Require an existing direct thread, trusted sender and negotiated lk1 on the authenticated session. Never derive identity from the payload. Check the actual sending session again on retry. Reject malformed and oversized frames, use ordinary direct encryption policy, and exclude all relay paths. RGB and built-in keys are the only appearance data allowed. A suggestion never edits preferences without the user's explicit Apply. Keep the answer local.
