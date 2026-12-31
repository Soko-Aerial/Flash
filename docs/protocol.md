# Flash Transfer Protocol

## Version

Flash 2.3.2 uses LAN WebSocket protocol `2`. The Hub uses relay wire `2` and
REST API `1`. Group swarm frames use `FSW1` version `1`.

## Current LAN Session

The Android and Windows apps use the TLS WebSocket mesh. It prefers port `45822`
and advertises the bound port if it falls back to a dynamic port. After the
`GET /flash-ws` upgrade, both peers exchange `FLASH_WS_HELLO version=2` with
their `deviceId` and `name`. The current senders also include `ping` and `gv`,
and can advertise feature tokens in `caps`. The peer identity is bound to the
TLS pin. See [`WsFlashNetwork`](../core/network/src/androidMain/kotlin/com/transfer/flash/core/network/ws/WsFlashNetwork.kt)
and [`JvmWsFlashNetwork`](../core/network/src/jvmMain/kotlin/com/transfer/flash/core/network/ws/JvmWsFlashNetwork.kt).

## Historical TCP probe session (v1)

The initial LAN milestone does not yet transfer files. It implements a persistent TCP session after NSD discovery so two devices can verify that the advertised address and port are connectable and keep that connection alive.

The probe server prefers TCP port `45821`. If that port is unavailable on the device, it falls back to a dynamic port and advertises the selected port through NSD. The stable preferred port reduces failures from stale mDNS/NSD cache entries pointing at an old random port.

### Client hello

```text
FLASH_HELLO version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name>
```

### Server response

```text
FLASH_OK version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name>
```

### Disconnect notification

```text
FLASH_DISCONNECT version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name>
```

### Heartbeat

```text
FLASH_PING version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name>
FLASH_PONG version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name>
```

After a successful `FLASH_HELLO` / `FLASH_OK` exchange, both phones keep the TCP socket open. Each side sends periodic `FLASH_PING` messages and responds to received pings with `FLASH_PONG`. `FLASH_DISCONNECT` closes the live session and clears connected state on the peer.

**Dead-peer detection (C4.3, 2026-08-23):** ping cadence is driven by `HeartbeatPolicy` — default interval **10 s**, missed threshold **3**, so a silent peer is declared dead after ~30 s and the session is closed with reason `heartbeat timeout` (closing the socket from the tracker coroutine is what unblocks the peer-side blocked `readLine()`; see JDK `Socket.close()` contract). The legacy fixed 3 s cadence remains available via constructor parameter.

### Delivery ACK (C4.8, additive)

Acked frames use a two-line envelope:

```text
FLASH_DATA version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name> frameId=<sender-uuid>
<single-line UTF-8 payload>
```

The receiver immediately echoes an acknowledgment for the envelope's `frameId` (before/after processing the next-line payload) and delivers the payload line to its incoming-frame surface:

```text
FLASH_ACK version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name> frameId=<echoed-uuid>
```

Rules:
- Correlation is by sender-chosen UUID (`frameId`), echoed verbatim.
- Senders wait at most a bounded timeout per frame; on timeout the frame send fails (`ConnectionTimeout`) but the session stays open — liveness is owned solely by the heartbeat tracker.
- Semantics are per-call at-most-once: no automatic retransmission on this transport layer; durable outbox retry (C6) supplies at-least-once with dedup by `frameId`.
- Duplicate `FLASH_ACK` lines for one `frameId` are idempotent no-ops on the sender.
- Frames sent without the envelope (plain lines) keep the pre-C4.8 wire format byte-for-byte; peers that never send `FLASH_DATA` need no changes.

### Escaping
- `%` becomes `%25`
- space becomes `%20`
- `=` becomes `%3D`

## Experimental WebSocket Transfer Track (side track — not the main protocol)

Added 2026-08-20 at owner request (see ADR-007). Independent of the session above; uses minimal RFC 6455 WebSocket framing over TCP, cleartext `ws://` on trusted LAN only.

- Every device runs a WebSocket server (preferred port `45822`, dynamic fallback) and can open any number of client connections, so 3+ devices can fully mesh.
- Upgrade handshake: standard RFC 6455 (`GET /flash-ws`, `Sec-WebSocket-Key` / `Sec-WebSocket-Accept`, version 13); client frames are masked, server frames are not.
- Pairing: both sides send a text frame immediately after upgrade:

```text
FLASH_WS_HELLO version=1 deviceId=<escaped-device-id> name=<escaped-friendly-name>
```

> **Stale section, partly superseded (noted 2026-09-28):** the live stack runs protocol `version=2` over TLS
> (TOFU pin bound to the HELLO id, audit S1) with WebSocket PING/PONG keepalive (ADR-016, ERROR-025/031/033).
> The keepalive subsection below is current; the rest of this section describes the 2026-08-20 original.

#### Keepalive and the `ping` HELLO field (PC1, 2026-09-28)

```text
FLASH_WS_HELLO version=2 deviceId=<id> name=<name> ping=<ping-interval-ms>
```

- `ping` is the sender's idle keepalive interval in milliseconds (its hardware tier: 10000 / 12000 / 15000).
  **Optional**: receivers that predate it ignore unknown fields, and a HELLO without it means "this peer pings on
  its own schedule" — both sides then ping, which is the pre-PC1 behaviour. No version bump.
- **One pinger per pair.** From both HELLOs each side computes the same answer: the side with the **shorter**
  interval pings; on equal intervals the lexicographically smaller `deviceId` pings. The other side (the
  answerer) replies with PONG and sends a PING of its own only when it has heard nothing for half its liveness
  window, so two sides that disagree fall back to both pinging.
- **Traffic counts as proof.** A side skips a scheduled PING when frames went both ways within the last half
  interval. One direction is not enough: the peer's watchdog is fed by what this side sends.
- The watchdog rules (liveness timeout, stall forgiveness, ERROR-025/031) are unchanged; any inbound frame still
  proves the peer alive. Code: `WsKeepalive`, `WsKeepaliveTicker` (one aligned clock per network),
  `WsConnection.applyPeerPingInterval`.

- Peers are keyed by `deviceId`; if a pair holds one connection per direction, the outbound one is primary and the inbound one is fallback.
- File transfer (one active transfer per connection; messages are ordered):

```text
FLASH_FILE_START version=1 transferId=<id> name=<escaped-file-name> size=<bytes-or--1>
<binary frames: raw file bytes, 64 KiB each, in order>
FLASH_FILE_END version=1 transferId=<id> bytes=<bytes-sent>
FLASH_FILE_ACK version=1 transferId=<id> received=<bytes-received> ok=<true|false>
```

- Receiver saves to `filesDir/ws-received/` (deduplicated names) and verifies the byte count before `ok=true`.
- Escaping matches the session protocol (`%25`, `%20`, `%3D`).
- Known limits: no TLS, no trust/verification UX, no resume, no hash verification, no app-level heartbeat (relies on TCP failure surfacing).

## Calling (C7, 2026-09-02)

1:1 voice/video calls ride the WS mesh as text frames under the `FLASH_CALL` prefix,
encoded with the same `FlashTextFraming` field rules as chat/pairing frames. Media itself
travels over WebRTC (SRTP/DTLS, see ADR-025); these frames carry only signaling.

All frames share `callId=<uuid>` (caller-generated) and `from=<escaped-device-id>`.
Conversation identity is implicit: the WS session's peer device id *is* the conversation.

### Call control frames

```text
FLASH_CALL action=invite callId=<uuid> from=<id> video=<true|false> name=<escaped-name>
FLASH_CALL action=accept callId=<uuid> from=<id>
FLASH_CALL action=decline callId=<uuid> from=<id>
FLASH_CALL action=hangup callId=<uuid> from=<id>
```

- `invite`: caller -> callee. `video` declares audio-only vs video intent. Caller enters
  `dialing`; callee enters `ringing` and shows the incoming-call UI/notification.
- `accept`: callee -> caller after the user taps accept. Both sides proceed to SDP.
- `decline`: callee -> caller (user tapped decline or auto-declined a second concurrent
  call). Call ends on both sides.
- `hangup`: either side, any state. Call ends on both sides. Also sent on local teardown
  errors so the peer does not wait on a dead session.

### SDP frames

```text
FLASH_CALL action=offer callId=<uuid> from=<id> sdp=<escaped-sdp>
FLASH_CALL action=answer callId=<uuid> from=<id> sdp=<escaped-sdp>
```

- The caller sends `offer` immediately after `accept` arrives (caller is the offerer;
  glare is impossible because only the caller offers).
- SDP is the full session description string (type is implied by the action). As of
  ERROR-024/ADR-027 the `sdp` field is **base64-encoded** (RFC 4648, no whitespace, no
  `=`/`%`/space characters that collide with the text-framing escape rules), so the
  multi-line, whitespace-sensitive SDP survives the framing layer byte-for-byte.
  `CallFrameCodec.decodeSdp` tries base64 first and falls back to raw escaped text for
  legacy pre-hardening peers (a real SDP starts with `v=0`, which is not valid base64, so
  the fallback is unambiguous in practice). Offers are ~4-8 KB - within text-frame norms.

### ICE frames (trickle)

```text
FLASH_CALL action=ice callId=<uuid> from=<id> mid=<escaped-mid> index=<n> candidate=<escaped-candidate>
```

- Trickled as local candidates appear. Receivers buffer candidates until the remote
  description is set (signaling-state check), then apply - the webrtc-kmp sample pattern.
- `iceServers` is empty on both sides: Flash is LAN/hotspot-only, host candidates connect
  peer-to-peer on-link. No STUN/TURN.

### Ordering and failure rules

- Frames for one call are ordered by the single WS session (TCP); no reordering occurs.
- If the WS session dies mid-call, the call is **held, not failed** — the loss opens a recovery
  window of `FlashTransportProfile.callDisconnectGraceMs` (25 s at LOW; ERROR-033). The window is
  spent working rather than waiting: the caller loops ICE-restart offers until the transport
  underneath comes back, because the device that roamed lost signaling and media at the same
  instant. The host closes the window with `onSignalingRestored` (called whenever a session comes
  up, not only after a loss); if it expires with signaling still down the call ends `DISCONNECTED`
  locally **without** a wire frame (`notifyPeer = false`) — there is nobody left to tell. Ending the
  call the moment signaling drops was the pre-ERROR-033 behavior and made a two-second radio outage
  indistinguishable from a hang-up.
- The same budget governs a dead media path: `Disconnected`/`Failed` arm the ICE-recovery loop, and
  a return to `Connected` cancels it.
- Unknown `action` values are ignored (forward compatibility).
- A device supports at most one active call; a second incoming `invite` while busy is
  auto-declined with `reason` omitted (plain `decline`).

### Group call frames (N participants)

Group calls reuse the `FLASH_CALL` prefix, the same `callId`/`from` fields and the same two host
seams; the frame set is additive, so a peer that predates group calling simply ignores the new
actions (unknown actions decode to null). `groupId` is the conversation, while `callId` is the call
instance — one group can host a second call later under a new `callId`.

```text
FLASH_CALL action=ginvite   callId=<uuid> groupId=<uuid> from=<id> name=<escaped> video=<true|false> members=<id,id,…> [band=<b>] [vr=1] [sfu=1]
FLASH_CALL action=gaccept   callId=<uuid> groupId=<uuid> from=<id> [band=<b>] [vr=1] [sfu=1] [sg=<n>]
FLASH_CALL action=gdecline  callId=<uuid> groupId=<uuid> from=<id>
FLASH_CALL action=gfull     callId=<uuid> groupId=<uuid> from=<id> max=<n>
FLASH_CALL action=gjoin     callId=<uuid> groupId=<uuid> from=<id> name=<escaped> [band=<b>] [vr=1] [sfu=1] [sg=<n>]
FLASH_CALL action=ghangup   callId=<uuid> groupId=<uuid> from=<id>
FLASH_CALL action=gpresence callId=<uuid> groupId=<uuid> from=<id> name=<escaped> video=<true|false> count=<n> [band=<b>] [vr=1] [vfree=<n>] [sfu=1] [sg=<n>]
FLASH_CALL action=gquery    callId=<uuid> groupId=<uuid> from=<id>
```

- `sfu=1` and `sg=<n>` (Stream C Phase C3, ADR-398): optional additive tokens omitted for LAN/TURN mesh calls. `sfu=1` declares that the call uses the single-route Cloudflare Realtime SFU with mandatory C3-E2EE frame encryption (selected only when at least one peer is off-LAN or relay-only is enabled, the hub and every member advertise `sfu1`, and a `GROUP_SEALED_V1` epoch key is available; never splits a call). `sg=<n>` carries the sender's monotonically increasing SFU session generation (`>= 1`) so peers re-subscribe cleanly after a publisher reconnects.

- `ginvite`: initiator -> every invited member. `members` is the comma-separated id list the
  initiator is inviting (omitted when empty); receivers seed their known-member set from it, which
  is what lets a third device mesh with the others without having witnessed the original invite.
- `gaccept`: an invited member -> the initiator. The initiator then opens one leg to that member.
- `gdecline`: an invited member -> the initiator. No leg is opened.
- `gfull` (G7, 2026-09-29, ADR-050): a participant -> a device that just sent `gaccept`/`gjoin` (or was named in a
  relayed `gjoin`) while the call already held `max` people, this participant included (8 in a video call, 12 in a
  voice call). The participant opens no leg to it. The receiver, if the sender is one of its call's participants,
  sends `ghangup` to everyone and ends with reason FULL ("Call is full"). Only a device that is in the call (media
  up) sends it; a ringing device never does. A participant it already counts (a reconnect) is never turned away. An
  old client drops the unknown action and stays in CONNECTING toward the members that turned it away.
- `gjoin`: **broadcast** — a participating member announces that it joined an active call, so every
  other participant can open a leg to it. This is what makes the mesh converge without a central
  mixer. The name is the joiner's display name (defaulted to "Group Member" when absent).
- `ghangup`: a participant -> the others. Closes only that participant's legs; the call continues
  for everyone else.
- `gpresence`: announces a live call for the group. Re-announced every 4 s by every participant
  while the call is dialing/connecting/active, and sent once as the answer to a `gquery`. The `name`
  field carries the **group name** (not a person's), `video` the media intent, and `count` the
  participant count including the sender. Receivers store it under `groupId` and surface it as an
  "ongoing call / rejoin" banner; an entry not re-announced within 12 s — three missed
  announcements — is pruned locally, so a banner cannot outlive the call it points at.
- `gquery`: asks the group whether a call is running. Fans out to the group's trusted members; a
  member with a live session for that `groupId` answers with `gpresence`, everyone else stays
  silent. Used when presence was missed (a member that was offline when the call started, or a
  fresh join to an old group).
- The group call itself is a full mesh: each pair negotiates its own WebRTC leg (SDP `offer`/
  `answer` and trickled `ice` under the same `callId`), and offer glare is resolved by a
  deterministic election rather than by a fixed offerer — unlike the 1:1 case, where only the caller
  offers. A member that leaves closes only its own legs, and the last remaining participant gets a
  solo-grace window before the call ends.
- `band` (G2, 2026-09-28, optional): how the **sender** is attached to the network: `eth` (Ethernet), `6g`, `5g`,
  `2g` (Wi-Fi band) or `unk` (the sender cannot tell, e.g. a phone hosting the hotspot). Absent from an old client
  (decoded as null); a value this build does not know decodes as `unk`, so a future band does not break decoding.
  A receiver records it for that participant only when `from` is the authenticated peer, so a relayed `gjoin` cannot
  set another participant's band. The link's band is the slower of its two ends; an end that is `unk` or absent defers
  to the other end. Informational in G2 (shown in the call stats); G4 uses it for per-link video budgets.
- **Video by request (G3, 2026-09-28, ADR-049).** In a group *video* call a device sends its video on a leg only
  after that participant asks for it. Four frames, each sent only to the peer involved:

  ```text
  FLASH_CALL action=vreq   callId=<uuid> from=<id> seq=<n> q=<720|540|360> focus=<0|1>
  FLASH_CALL action=vgrant callId=<uuid> from=<id> seq=<n> q=<height>
  FLASH_CALL action=vdeny  callId=<uuid> from=<id> seq=<n> reason=<camera|busy|thermal>
  FLASH_CALL action=vrel   callId=<uuid> from=<id> seq=<n>
  ```

  - **Capability.** `ginvite`, `gaccept`, `gjoin` and `gpresence` carry `vr=1` from a client that speaks this
    protocol. The four frames are sent **only** to a peer whose own frame (never a relayed `gjoin`) said `vr=1`; an
    older client would decode them as an unknown action. A peer whose own frame lacked `vr=1` is an old client: its
    leg is sent video exactly as before G3. A peer that has not announced anything yet is sent no video until it does.
  - `gpresence` also carries `vfree=<n>` in a video call: how many more watchers the sender would take now (0 while
    its camera is off or it is at its send cap).
  - `vreq`: the receiver asks for the sender's video at up to `q` (picture height). `focus=1` marks a request the
    user pinned. Re-sent with a new `seq` when the pin or the height changes; a repeat is idempotent.
  - `vgrant`: the sender switched that leg's encoding on. `q` is the height it sends: the lower of the requested
    `q` and the sender's own level (G4, 2026-09-29). On 2.4 GHz a sender steps every copy down to 360 when its
    watchers no longer fit at 540 and back up after 5 s of fitting; it does not send a new `vgrant` for that change
    (the receiver sees it in the picture). A G3 build ignores `q` and is unaffected.
  - `vdeny`: `camera` (camera off), `busy` (at the send cap), `thermal` (the sender is hot, thermal SEVERE or
    worse; G6, 2026-09-29: it keeps its current watchers and turns new ones down, announcing `vfree=0`). Also sent, with the
    watcher's granted `seq`, when a talking sender drops that watcher to make room (owner decision Q5). An unknown
    reason decodes as `busy`. The receiver skips that sender until a `gpresence` from it says `vfree` > 0; a sender
    that gains room sends that `gpresence` straight away to the peers it turned down.
  - `vrel`: the receiver no longer wants the video; the sender switches that leg's encoding off.
  - **Sequence numbers.** A receiver's `seq` grows with every `vreq`/`vrel` it sends to anyone and is at least the
    wall clock in ms, so a rejoined session's numbers are higher than its previous session's. A sender ignores a
    `vreq`/`vrel` whose `seq` is not greater than the last one it accepted from that peer. A receiver ignores a
    `vgrant`/`vdeny` whose `seq` is not its current request's.
  - **Lifetime.** Grants survive a leg's peer connection being rebuilt; they end on `vrel`, `vdeny`, `ghangup`/
    `gdecline` or the 15 s signaling timeout. The switch is `RTCRtpEncodingParameters.active` on that leg's video
    sender, with no renegotiation.
  - All four are checked like every call frame: `from` must equal the transport peer, and the sender must be a
    participant of this call.
- **Call status (ADR-067, 2026-10-02).** One frame, in 1:1 and group calls, for what a participant's controls say:

  ```text
  FLASH_CALL action=status callId=<uuid> from=<id> [mic=<1|0>] [cam=<1|0>] [hand=<1|0>] [rv=<1|0>] [vu=1] [react=<like|love|wow> rseq=<n>]
  ```

  - Every field is optional and a missing field means "not stated / unchanged". Anything other than `1` or `0` in a flag reads as not stated.
    `mic=0` is muted; `cam=0` is camera off (omitted on an audio call); `hand=1` is a raised hand; `rv=0` means the sender wants no video
    from the receiver (data saver). An unknown `react` name is not a reaction.
  - **Compatibility.** An older client decodes the action as unknown and ignores the frame, so nothing breaks; it simply shows no badges.
    A peer that never sent a status reads as mic on, camera on, hand down, wanting video.
  - **Sent** on every change of a field, once when media connects (a mute pressed while connecting would otherwise be lost) and when signaling is
    restored. In a group, to every participant who accepted (not to ones only invited); not sent in a call that has ended.
  - **`rv` in 1:1:** the receiver of `rv=0` sets `encoding.active=false` on its video sender (no renegotiation, the camera track is untouched);
    `rv=1` switches it back, subject to the voice-priority governor. In a group `rv` is not sent: data saver is local (nobody is asked for video).
  - **`vu=1` (ADR-078, 2026-10-06):** "I added a camera to this 1:1 call, please offer." Sent by the CALLEE after it adds a camera to a
    connected call; the CALLER answers it with a normal `offer` (only the caller ever offers). A caller that adds its own camera just
    offers. Only sent to a peer whose HELLO `caps` contained `cv1`; an older client ignores the unknown field. Group calls never send it.
    A receiver that sees an `offer` with an `m=video` section on a call that had none treats the call as a video call with its own camera off.
  - **Reactions** are a one-shot: `rseq` is wall-clock based and strictly growing per sender; a receiver shows each number once and ignores an
    older or repeated one. A sender sends at most one per 400 ms and a receiver shows at most one per 400 ms per sender (a dropped one still
    spends its number). Reactions are never stored.
  - Checked like every call frame: `from` must equal the transport peer, and in a group the sender must be a participant with a live leg.
- `FLASH_CALL` frame handling is **fail-closed on the sender**: the frame's `from` must equal the
  authenticated transport peer. For group frames the participant is resolved from that `from` and
  never from the peer the frame arrived through, because a group frame can be relayed along a mesh
  leg that is not the sender's own.

### Call log rows: no wire frame

There is deliberately **no** call-log frame. When a call ends, each device already holds every
field a log row needs - call id, peer, direction, video flag, end reason, duration - so each
writes its own row into the chat thread locally. The row is stored as ordinary message text
under a `cmsg:` marker, which is a *storage* convention inside Flash's own database, not part of
this protocol: a third-party consumer receives the same information as a `FlashCallLogEntry`
callback and is free to persist it however it likes.

The cost is that a locally-derived row only knows what that device observed. `missed` is
therefore defined as "an incoming call that never carried media" rather than read off the wire,
because a callee that declines and a callee whose caller gave up both end the call as `NORMAL` -
`decline()` reports NORMAL locally, and an inbound `hangup` while RINGING does too. The
distinction exists on the caller's side (an inbound `decline` ends as DECLINED, a dial timeout as
NO_ANSWER) and is simply not recoverable on the callee's.

#### Group protocol level and the `gv` HELLO field (ADR-044 V1, 2026-09-30)

```text
FLASH_WS_HELLO version=2 deviceId=<id> name=<name> ping=<ms> gv=<group-protocol-level>
```

- `gv` is the group protocol level the sender speaks. This build sends `2` (`FlashProtocol.GROUP_PROTOCOL_LEVEL`): it
  understands **v2 groups** (owner-rooted signed membership and signed messages, see "v2 groups" under Groups).
- **Optional and additive.** A HELLO without `gv`, or with a value that is not a positive integer, means level `1`
  (`parseGroupProtocol`; values above 255 are clamped). `version=` is **not** bumped: it is an exact-match gate
  (`FlashProtocol.isCompatible`) and an old peer must keep connecting.
- Both the dialer and the acceptor learn the peer's level from the peer's HELLO; it is exposed as
  `FlashDevice.groupProtocol` on the session's `peer`. A v2 group is created or extended only with devices whose level
  is at least `2`.

#### Capability list and the `caps` HELLO field (ADR-070, SW-2, 2026-10-04)

```text
FLASH_WS_HELLO version=2 deviceId=<id> name=<name> ping=<ms> [gv=<level>] [caps=<token1,token2,...>]
```

- `caps` is a comma-separated list of ASCII feature tokens advertised by the sender, exposed as `FlashDevice.features: Set<String>`.
- **Formatting and parsing:** Tokens match `[a-z0-9]{1,16}` and are sorted alphabetically. At most 32 tokens are retained; malformed tokens or tokens exceeding 32 are dropped. Parsing never throws.
- **Omitted when empty:** To preserve exact byte equality for clients with no additional features, `caps` is completely omitted when the set is empty.
- **Reserved / defined tokens:**
  - `sw1`: Group swarm wire v1 support (`FSW1` binary frames).
  - `gs1`: Group secret / invite membership support.
  - `cv1`: can take a camera added to a 1:1 call mid-call (`Status` `vu`, an offer that adds an `m=video` section) (ADR-078).
  - `hwv1`: this device is eligible for hardware H.264 (ADR-390/403). A 1:1 or group call leg between two devices that both advertised it offers H.264 first (packetization-mode=1) and keeps VP8 as fallback; every other leg is VP8-only (ADR-390). Desktop requires a compatible GPU encoder with no software H.264 fallback. Stock webrtc-java 1.0.2 still withholds this token because its native encoder can switch to software.
  - `pr1`: pairing revocation notice (`FLASH_PAIR t=revoke`, ADR-351); older peers ignore the frame.
- **Session lifetime:** Features apply to new sessions. Connected sessions retain the features negotiated during handshake until reconnected. Unknown tokens are ignored.

## Groups (Phase 1, 2026-09-08)

Ad-hoc text groups ride the WS mesh as text frames under four new prefixes, encoded with the
same `FlashTextFraming` field rules. Every frame carries `groupId=<uuid>` and `from=<id>`;
receivers MUST verify `from` equals the transport session's peer device id, that the peer is
trusted (paired), and that the sender is an active member — otherwise the frame is dropped.
Unknown `action`/`op` values are ignored (forward compatibility). `keyEpoch=<n>` is reserved on
every message-family frame (always `0` in Phase 1) as the Phase 3 E2E hook.

Membership is an operation log, not a set union: each membership frame carries
`opId=<uuid>` + `version=<ms>`. A member row's state changes only when the candidate
`(version, opId)` compares strictly greater than the stored one — a leave is a tombstone that a
stale/replayed `add` cannot resurrect; only a strictly newer `add` reactivates it. Maximum
membership is **6 including the creator**; only trusted (paired) peers may be added.

### Membership frames

> These four frames are the **legacy** (v1) group membership protocol. A **v2** group uses the signed `bundle` frame instead;
> see "v2 groups" at the end of this section. Legacy frames for a `g2-` group id are dropped.

```text
FLASH_GROUP action=create groupId=<uuid> from=<id> opId=<uuid> version=<ms> name=<escaped> memberCount=<n> member0=<id> …
FLASH_GROUP action=add    groupId=<uuid> from=<id> opId=<uuid> version=<ms> memberCount=<n> member0=<id> …
FLASH_GROUP action=leave  groupId=<uuid> from=<id> opId=<uuid> version=<ms> memberId=<id>
```

- `create`: creator → every initial member. Recipients auto-join if the create passes the
  bound/trust checks (local device in `member*`, ≤ 6 members, all trusted). Roles: creator
  writes `owner` locally; everyone else `member` (Phase 3 activates admin).
- `add`: any active member → all known members. Same versioned merge rule.
- `leave`: a member → all active members. History is kept; the sender stops sending.
- `state` (reconcile and bootstrap): `FLASH_GROUP action=state groupId from opId version name creator memberCount=<n>`
  then, per entry `i`, `m<i>` device id, `n<i>` display name, `r<i>` role, `j<i>` joinedAt, `v<i>` membership version,
  `o<i>` opId, `a<i>` active flag. Sent to a newly added member and to every member on each session-up. `memberCount` is
  1..6 (a longer roster is dropped by the decoder).

**Receiver rules (ADR-044 V1a, 2026-09-29; no wire change).** These close forgery by a paired peer that knows a group id;
see `docs/group/v0-threat-review.md`, findings F-1, F-2, F-4, F-5.

- `create` for a group id the receiver already holds any record of is ignored. A group id is created once.
- `state` for a group the receiver holds a record of is accepted only from a member the receiver already has as active. With
  no record it bootstraps the group, as before. In every case the roster must list the receiver as **active**, list the
  sender as active, and name each device once. The receiver keeps its own recorded owner, and only that owner is stored with
  role `owner`; the frame's `creator` and per-entry `r<i>` do not re-own a group.
- A sender puts every active member in `state` plus the newest inactive rows (leave tombstones) that still fit under 6 rows
  in total. A full group carries no tombstones. Receivers apply an inactive entry by the usual `(version, opId)` merge.
- `FLASH_GSYNC op=push` is ingested only when its `syncId` is one the receiver sent in an `op=request` to that same peer for
  that same group within the last 10 minutes. Anything else is dropped without an ack. Note that the push carries no author
  (`from` is the pusher), so relayed messages are attributed to the pusher until a later version adds one (ERROR-082).

### Chat and receipt frames

> In a v2 group `FLASH_GMSG` also carries a `sig` field (see "v2 groups"). The frames below are shown without it.

```text
FLASH_GMSG  groupId=<uuid> msgId=<uuid> from=<id> name=<escaped> sentAt=<ms> text=<escaped> replyTo=<id> replyPreview=<escaped> keyEpoch=0
FLASH_GRCPT groupId=<uuid> msgId=<uuid> from=<id> deliveredAt=<ms> keyEpoch=0
FLASH_GREAD groupId=<uuid> from=<id> upTo=<msgId> readAt=<ms> keyEpoch=0
```

- A group message is delivered per member: the sender keeps ONE durable outbox row and one
  `group_deliveries` row per recipient. A socket write moves only that member to `SENT`; the
  recipient's `FLASH_GRCPT` moves that member to `DELIVERED`. The message's bubble reads
  DELIVERED only when every active recipient has acknowledged, at which point the outbox row
  retires (ERROR-031's acknowledgement commit rule, generalized).
- Resends/reconnects are idempotent: receivers dedup on `msgId` (IGNORE on conflict) and
  re-ack replays, exactly like 1:1 `FLASH_MSG`.

### Delete-for-everyone actions (F6.2, author-only v1)

```text
FLASH_DACT action=delete messageId=<uuid> conversationId=<peer-id> from=<author-id>
FLASH_GACT action=delete groupId=<uuid> msgId=<uuid> from=<author-id> keyEpoch=0
```

- These are control actions, deliberately distinct from `FLASH_DATA`, `FLASH_MSG`, and
  `FLASH_GMSG`. Both use the existing escaped `FlashTextFraming`; unknown actions are ignored.
- The sender must load the stored row and may emit a delete only when its `senderId` is the local
  device. It tombstones locally and drops the message's durable outbox row before network send.
- Direct receive requires authenticated transport peer == `from`, `conversationId` == that peer,
  and the stored row's conversation/sender to equal that peer/author.
- Group receive requires authenticated transport peer == `from`, trusted active membership in
  `groupId`, and a stored row whose conversation is `groupId` and sender is `from`.
- Accepted actions set the existing tombstone and delete any outbox row. Replays are idempotent.
- Group send fans out only to active trusted members excluding self. v1 grants no owner/admin
  override: only the original author can delete for everyone.

- Group media uses a separate `FLASH_GMEDIA` announcement. A whole-file push uses a
  separate `transferId` and `wireFileId` for each recipient, with the same `msgId` across
  the group. Swarm announcements identify the shared content by its signed manifest root.

### Offline catch-up (`FLASH_GSYNC`)

Clients send history requests, claims, pushes, acknowledgments and page markers. The frame
examples below show the initial field set. See [`GroupFrameCodec`](../core/messaging/src/commonMain/kotlin/com/transfer/flash/core/messaging/protocol/GroupFrameCodec.kt)
for the full current version and [v2 groups](#v2-groups-adr-044-v1-2026-09-30) for roster and signature rules.

```text
FLASH_GSYNC op=request groupId=<uuid> syncId=<uuid> from=<id> sinceAt=<ms> sinceId=<msgId> tier=<low|medium|high> maxPerSec=<n> maxTotal=<n> keyEpoch=0
FLASH_GSYNC op=claim   groupId=<uuid> syncId=<uuid> from=<id> msgCount=<n> msg0=<id> … keyEpoch=0
FLASH_GSYNC op=push    groupId=<uuid> syncId=<uuid> from=<id> msgId=<uuid> name=<escaped> sentAt=<ms> text=<escaped> replyTo=<id> replyPreview=<escaped> keyEpoch=0
FLASH_GSYNC op=ack     groupId=<uuid> syncId=<uuid> from=<id> hasMore=<0|1> msgCount=<n> msg0=<id> … keyEpoch=0
```

- Cursor is `(sinceAt, sinceId)` — never a bare timestamp, so equal-`sentAt` messages cannot be
  skipped. A request that starts at a time and not after a message writes `sinceId=!`, which sorts before every message id;
  a reader takes a blank `sinceId` the same way. Builds up to v2.4.0 write the blank and drop it when they read it
  (`ERROR-1184`). Holders claim only messages they actually store; deterministic rank over claimants
  is `(tierRank, hash(deviceId + msgId))`; rank 0 pushes paced to `maxPerSec`, rank 1 arms a
  2 s backup, others stand down; a broadcast batch `ack` cancels backups. Budgets: LOW
  returner 5/sec · 100/round; MEDIUM/HIGH 20/sec · 500/round; TTL 24 h; ≤ 2 copies/message.

#### History window, paging and the watermark (ADR-100, 2026-10-09; unit-tested, not device-verified)

All additions are optional keys or a new `op`, so an older build ignores them (a request it cannot parse is simply not answered).

```text
FLASH_GSYNC op=request ... [windowMs=<ms>] [files=<true|false>] [cont=true]
FLASH_GSYNC op=page    groupId=<uuid> syncId=<uuid> from=<id> count=<n> remaining=<n> more=<true|false> lastAt=<ms> lastId=<msgId> keyEpoch=<n>
```

- `windowMs` (omitted when the requester states none, i.e. an older build): how far back the requester wants messages. The holder serves
  `min(windowMs, ceiling)`; an omitted window means today's 24 h of text and 7 days of file offers, still inside the ceiling. `files=false`
  skips file offers; a stated window also limits file offers to inside it (never beyond 7 days, `SwarmConfig.retentionMs`).
- `cont=true`: the requester is continuing a chain after a `page` with `more=true`; the holder serves the next page from the cursor.
- `page` closes one round of pushes (sent after the pushes, only to a requester that sent `windowMs`): `count` rows were pushed, `remaining` more are
  held past this page (capped at 2 000, so a larger history reports "at least"), `more` says another page is available, `lastAt`/`lastId`
  is the last row served (a count-0 page with `more=true` carries the scan end). The requester advances its per-(group, holder)
  **contiguous watermark** to `(lastAt, lastId)` only when it has seen all `count` pushes of the page (even ones refused as
  duplicate or unsigned); a page that lost a frame leaves the watermark where it was and the next session resumes from it. A requester
  starts after the watermark of the asked holder, else after its newest local row (older holders), never earlier than the window allows.
- The ceiling is enforced by every holder, whatever the requester asks for: a window above it shrinks to it, `NONE` serves nothing (no
  messages, no files). A chain is at most 100 pages of 100 rows.
- Requester window: a newly joined member asks for the window it chose on the join card (default 30 days) plus the time since it chose;
  a returning member asks for `min(ceiling, max(7 days, time since last contact))`, never reaching further back than what it chose
  to see; a member that predates the feature is a returning member with files.
- Contact time is **per holder** (sweep G1, 2026-10-09): "time since last contact" is measured against the holder asked, from that
  holder's watermark `updatedAtMs`, not from the group as a whole, so a quiet holder is not asked for a window sized by a chatty one.
- One holder at a time (sweep G3, ADR-106): the requester serialises catch-up per group in a `CatchUpLane`. Holders are tried in order of
  watermark `updatedAtMs` ascending (the one it has heard from least recently first); a holder that sends nothing for 45 s is dropped and the next
  is asked; one episode lasts at most 3 minutes. Nothing changes on the wire.
- The `page` end marker is clamped (sweep G12): the requester never advances a watermark beyond the newest push it actually received, and
  a count-0 page whose end lies more than 5 minutes in the future is refused. A holder answers at most 30 `request` frames per 10 s per
  (group, requester) (sweep G11); further ones are dropped silently.

### v2 groups (ADR-044 V1, 2026-09-30)

Design and rationale: `docs/group/v1-signed-membership-plan.md` (D1–D9) and `docs/group/v0-threat-review.md`. A v2 group is
**owner-rooted**: the owner signs the group's charter and every membership fact; every member signs their own chat messages.
Nothing a member sends can forge another member's message, add or remove anybody, or take the group over. Legacy groups
(sections above) are unchanged and are never upgraded in place.

**Group id namespace.** A v2 id is

```text
groupId = "g2-" + lowercase-hex( SHA-256( "flash-gid-v1" ‖ len(ownerSpki) ‖ ownerSpki ‖ len(nonce) ‖ nonce ) )[0 .. 32)
```

(35 characters; `len` is the 4-byte big-endian field length below). An id therefore names exactly one possible owner. The
prefix `g2-` is reserved: a legacy `create`/`add`/`leave`/`state` frame for a `g2-` id is dropped and logged, a charter for
a non-`g2-` id is dropped, and a group never goes back to legacy.

**Canonical bytes (what is signed).** Every signed byte string is `tag ‖ field ‖ field …`. Each field is a 4-byte big-endian
length followed by its bytes; the tag is itself the first field. Text is UTF-8, a `long` is 8 bytes big-endian, a boolean is one
byte (`0x00`/`0x01`), an absent optional string is the empty string. The order is fixed; there are no optional fields.

| Signed thing | Tag | Fields in order |
|---|---|---|
| charter | `flash-gcharter-v1` | groupId, name, ownerId, ownerSpki, createdAt, nonce, proto |
| member cert | `flash-gcert-v1` | groupId, subjectId, subjectSpki, label, role, seq, opId, active, issuerId |
| group message | `flash-gmsg-v1` | groupId, msgId, from, sentAt, replyToId, replyPreview, text |
| group id | `flash-gid-v1` | ownerSpki, nonce (hash input only; not signed) |

Signatures are ECDSA P-256 / SHA-256 over these bytes with the signer's identity key (the same key whose SHA-256 fingerprint
the trust store pins). Key and signature bytes travel as standard base64; `nonce` is 16 random bytes.

Golden vectors (inputs: owner SPKI = bytes `00..0f`, subject SPKI = bytes `20..2f`, nonce = bytes `a0..af`; produced by an
independent Python reference and asserted in `GroupCanonicalTest`). Group id: `g2-6f01129f28cff84f8ef67cb9d1970499`.

```text
charter  (name "Café Crew", ownerId "owner-1", createdAt 1700000000000, proto 2)
  00000011666c6173682d67636861727465722d76310000002367322d36663031313239663238636666383466386566363763623964313937303439390000000a436166c3a92043726577000000076f776e65722d3100000010000102030405060708090a0b0c0d0e0f000000080000018bcfe5680000000010a0a1a2a3a4a5a6a7a8a9aaabacadaeaf000000080000000000000002

cert  (subject "dev-b", label "Béa", role member, seq 3, opId "op-7", active true, issuer "owner-1")
  0000000e666c6173682d67636572742d76310000002367322d3666303131323966323863666638346638656636376362396431393730343939000000056465762d6200000010202122232425262728292a2b2c2d2e2f0000000442c3a961000000066d656d626572000000080000000000000003000000046f702d370000000101000000076f776e65722d31

message  (msgId "m-1", from "dev-b", sentAt 1700000000123, no reply, text "héllo")
  0000000d666c6173682d676d73672d76310000002367322d3666303131323966323863666638346638656636376362396431393730343939000000036d2d31000000056465762d62000000080000018bcfe5687b00000000000000000000000668c3a96c6c6f
```

A change to any of these is a wire break and needs a new tag (`…-v2`).

**Charter and cert rules.** The charter is immutable: `{groupId, name, ownerId, ownerSpki, createdAt, nonce, proto=2}` signed by
the owner key; it is valid only if `groupId` equals the derivation above, the owner is paired with the receiver, and the owner's
pin fingerprint equals `SHA-256(ownerSpki)`. A member cert `{groupId, subjectId, subjectSpki, label, role, seq, opId, active,
issuerId}` is issued by the owner (add, remove) or by the subject about themselves (leave: `active=false`, `issuerId=subjectId`).
It is valid when: the signature verifies under the issuer's key; `role=owner` iff `subjectId` is the charter owner; `label` is 1–80
characters; `seq ≥ 1`; `opId` is non-blank; and the key is bound: for another device the receiver's pin store holds a pin whose
fingerprint equals `SHA-256(subjectSpki)`, for the receiver itself it is the receiver's own key, for the owner it is the charter's
key. An owner-issued tombstone needs no subject binding. Certs merge per subject by the same `(seq, opId)` rule as legacy
membership; a leave is a tombstone that only a strictly greater `(seq, opId)` from the owner can undo.

**Bundle frame** — the single v2 membership frame; it replaces `create`/`add`/`leave`/`state` for a v2 group:

```text
FLASH_GROUP action=bundle groupId=<g2-id> from=<id> opId=<uuid> version=0
            cName=<escaped> cOwner=<id> cOwnerKey=<b64> cCreated=<ms> cNonce=<b64> cProto=2 cSig=<b64>
            certCount=<n>
            c0s=<subject id> c0k=<b64 spki> c0l=<escaped label> c0r=<owner|member> c0q=<seq> c0o=<opId> c0a=<true|false> c0i=<issuer id> c0g=<b64 sig>
            c1s=… (one group of nine fields per cert, index 0 … certCount-1)
```

- `groupId`, `from`, `opId`, `version` keep the common header so a legacy decoder that reaches the action treats it as an unknown
  action and drops it. `opId` only tags the frame; `version` is unused (`0`).
- A bundle may carry any subset of certs: **create** = charter + every cert; **add/remove** = charter + the changed certs (the
  owner sends the full set to a newly added device); **leave** = charter + the leaver's own tombstone; **reconcile on
  session-up** = charter + every cert including tombstones. Because it is self-authenticating, any paired member may relay one.
- The decoder rejects a bundle with a missing required field, a non-boolean `c<i>a`, a `certCount` outside
  `0..MAX_BUNDLE_CERTS` (`MAX_MEMBERS_V2 + 64` = 84 since V2, was 70), or two certs for the same subject.

**Receiver rules (bundle).**

1. Common gate: `from` equals the transport session's peer and the peer is paired.
2. Unknown `g2-` group: accepted iff the charter is valid and **my own cert in the bundle is valid, active and for my key**.
   The sender may be any paired peer.
3. Known v2 group: the charter must equal the stored one (else ignored and logged); each cert is verified independently and
   merged per subject; a bad cert is dropped without stopping the rest. Only the owner adds, removes or relabels; a member can
   only tombstone themselves.
4. Verification budget: a cert whose `sig` equals the stored row's costs nothing; new certs cost one verification each; a peer
   over `BUNDLE_VERIFICATIONS_PER_WINDOW` (120 per 60 s) has further bundles dropped until the window rolls.
5. A device whose own stored row is **inactive** (it left, or the owner removed it) ignores every bundle that does not carry a valid
   *active* cert for itself (an invitation back), logs `local-not-member`, installs no vouch and re-installs none. When it verifies an
   inactive cert for itself it withdraws every vouch the group made. It also takes no other group frame for that group.

**Removal notice (sender behaviour, no wire change).** On session-up a member sends an *inactive* v2 peer a bundle of the charter plus
that peer's stored tombstone, and only when the tombstone is owner-issued (`issuerId` is the owner and not the subject); a self-issued
leave is never sent. The receiver checks the owner's signature itself, so any member can relay it; a device that already knows treats it
as a stale replay (no verification cost). Members never send a roster to an inactive peer.

**Signed group message.** `FLASH_GMSG` gains an optional `sig=<b64>`: the author's signature over the `flash-gmsg-v1` bytes. `from` is the
author. `sig` is **omitted for a legacy group's message**, so legacy frames are byte-identical to before. In a v2 group the
receiver requires: the author is an active member of the *verified* roster, is paired, and `sig` verifies under the roster key
for the author. The stored sender name is the roster `label`, never the frame's `name`. A missing or bad signature drops the
message and no receipt is sent.

**Signed relay (`FLASH_GSYNC op=push`).** A push gains `author=<id>` and `sig=<b64>`, written only when the pushed message is signed.
The pushed message's `from` is then `author`, not the pusher: the pusher is only a relay and the signature is what proves the
author (this fixes ERROR-082 / finding F-9 for v2). A push without `author` is decoded as before (the pusher stands in) and is
only valid for a legacy group. The V1a solicitation rule (a push is ingested only for a `syncId` this receiver sent in a request
to that same peer for that group in the last 10 minutes) still applies. A message row without a stored signature is never
relayed in a v2 group.

**Unchanged in v2:** `FLASH_GRCPT`, `FLASH_GREAD`, `FLASH_GACT delete`, `FLASH_GMEDIA` and the sync `request`/`claim`/`ack` are
authenticated by the TLS session (`from` equals the peer). Delete additionally needs the stored row's `senderId` to equal the
frame's `from`, which is correct in a v2 group because relayed messages keep their true author.

**Old clients (D9).** An old client is never admitted to a v2 group (create and add require `gv ≥ 2`). It ignores the bundle
action, ignores `sig`/`author`, and still chats 1:1 and in legacy groups.

**Vouched trust and groups of 20 (ADR-044 V2, 2026-09-30): no wire change.** `gv` stays `2`, no frame, field or action name is added
or changed, and the golden vectors are unchanged (no build that carried V1 without V2 was ever released, so there is no device to
keep compatible with). What changes is what a receiver does with frames it already understood:

- `MAX_MEMBERS_V2` is `20` (legacy `MAX_MEMBERS` stays `6`: every shipped codec rejects a longer legacy roster), so a v2 roster has
  at most 20 active certs and 64 tombstones.
- An owner-issued **active** cert for a subject the receiver is not paired with is accepted as an introduction (a *vouch*) unless
  the trust store says another group already vouches a different key for that id, or the receiver is paired with that id under a
  different key. The receiver still requires to be paired with the **owner** (one hop, no chains). A self-issued leave for an
  unpaired subject is still refused.
- The gate for group text, receipts, reads, deletes, typing, sync and bundles of a **known** v2 group, and for group-call invite,
  presence, query and join list, is "paired, or an active member of the stored verified roster whose live TLS identity key equals the
  cert key". A group media announcement and a group attachment stay paired-only, so a vouched member sends and receives no files.
- 1:1 chat, files, calls and push-to-talk are unchanged: a vouch grants nothing outside the group.

Rationale, the pin-store rules and the accepted limits: `docs/group/v2-vouched-trust-plan.md`, `docs/security.md` section 9.

## PTT ping (v1, 2026-09-09)

A hardware push-to-talk button press fans one ping out to every paired + online peer.
Rides the WS mesh as a text frame under a new prefix, encoded with the same
`FlashTextFraming` field rules as chat/pairing frames. Fire-and-forget: no outbox row,
no retry, no persistence — peers missing from `activeSessions` at press time are skipped.

```text
FLASH_PTT action=ping eventId=<uuid> from=<id> senderName=<escaped> sentAt=<ms>
```

- Receivers MUST verify `from` equals the transport session's peer device id AND that the
  peer is trusted (paired); otherwise the frame is dropped (fail-closed, same rule as
  §Groups above).
- Receivers deduplicate on `eventId` (replays are ignored) and surface a tone +
  notification. There is deliberately no chat-row write in v1.
- Unknown `action` values are ignored (forward compatibility).
- The sender listens to the OEM Zello hook `com.zello.ptt.down` ONLY (single-press v1;
  the up action is not observed). On tydtech firmware the same press also emits
  scanner/lowercase/uppercase variants — see `docs/android-platform-notes.md` — which are
  ignored so one press fans out exactly once.

## PTT voice session (ADR-032, Phases 0–3 implemented)

Strict half-duplex floor: one holder transmits, all others only receive. Control rides
the WS mesh as text frames under a new prefix with the same `FlashTextFraming` rules;
audio rides binary frames (Phase 1). Same scope as the ping: fan-out to all
paired+online peers, fire-and-forget session invites (a peer that misses `start` is not
a member; there is no late-join in v1).

```text
FLASH_PTSS action=start sessionId=<uuid> from=<id> name=<escaped> sentAt=<ms> rate=<8000|16000> pms=<20|40|60>
FLASH_PTSS action=stop sessionId=<uuid> from=<id> sentAt=<ms>
FLASH_PTSS action=leave sessionId=<uuid> from=<id> sentAt=<ms>
FLASH_PTSS action=hb sessionId=<uuid> from=<id> seq=<n> sentAt=<ms> rtt=<ms>
FLASH_PTSS action=hb-ack sessionId=<uuid> from=<id> seq=<n> sentAt=<ms>
```

- `start`: holder claims the floor (`rate`/`pms` describe the audio to follow).
- `stop`: ONLY the holder's own stop ends a session (toggle-press, burst cap, deny);
  anyone else's `stop` is ignored, so a forged/stale frame cannot kill a transmission.
- `leave`: receiver-side cancel hint, informational only, never tears anything down.
- `hb` (1 Hz while TALKING): liveness + broadcaster-measured RTT echo (`rtt` omitted
  until the first ack arrives). Receivers compute loss% locally from audio seq gaps.
- `hb-ack`: receiver echo answering `seq`; the holder timestamps these for RTT.
- Receivers MUST verify `from` equals the transport session's peer id AND trust, exactly
  like §Groups and the ping. Unknown `action` values ignored. `rate`/`pms` outside the
  allowlists are rejected (fail-closed: no agreed audio format, no session).
- Liveness: 5 s without a valid holder audio packet or holder heartbeat auto-closes
  orphaned receivers; 60 s max burst with 45 s warning; busy floor denies (no
  preemption in v1). If two trusted peers claim within the 1.5 s collision window, the
  lexicographically lower device id wins deterministically; late Start replays cannot
  preempt an established talk.
- Audio binary framing is implemented in Phase 1. Magic `PTT1` is disjoint from the
  transfer pipeline's `FLSH` magic, so audio is routed before transfer parsing.

### PTT audio binary frames (Phase 1)

One frame per capture packet, little-endian scalars (transfer-pipeline order):

```text
magic      4B  "PTT1" (checked before the transfer pipeline with a 4-byte pre-check)
version    u8  1
sessionLen u16 sessionId UTF-8 length (<= 128)
sessionId  N   session UUID
seq        u32 packet sequence in the session
captureTs  u64 sender capture clock, ms (scheduling + age stats, never a wall clock)
pcm        ..  LE int16 mono samples, even length, <= 4096 B
```

- Rate/duration are NOT repeated per packet: the `start` frame fixes them
  (8000 Hz × 60 ms on LOW or capture fallback, 16000 Hz × 20 ms otherwise).
- Receivers bind strictly: current LISTENING session + holder transport peer, exact PCM
  payload size negotiated by `rate`/`pms`, else drop. Gaps conceal locally (last-frame
  repeat); loss% derives from ready vs concealed counts.
- Senders put `start` on each live member's serialized WS stream before enabling capture
  packet delivery, so no `PTT1` frame can overtake the format/session claim on that leg;
  legs whose `start` write fails are removed before audio fan-out begins.
- Transport order (measured-first amendment, 2026-09-10): WS-binary on the live session
  first — zero setup, sub-ms on LAN for 640–960 B payloads. The TCP data channel stays
  an optimization iff benchmarks show WS framing/jitter cost dominating; do not build it
  on assumption.

## Presence sharing (PC4, ADR-046, 2026-09-28)

A device passes on who it can reach, so a contact it is connected to shows as **Online** (ring dot) on a
mutual contact's screen even when that contact cannot see the device itself. Plaintext over the TLS WebSocket,
like call and group frames. Code: `core/network/.../presence/` (`PresenceCodec`, `PresenceState`,
`PresenceExchange`); plan `docs/network/PRESENCE-CONNECTIONS-PLAN.md` §3.2.

```text
FLASH_PRES v=1 t=hello share=<1|0> [salt=<32 hex>] [r=<ms>]
FLASH_PRES v=1 t=want h=<16 hex>,<16 hex>,...
FLASH_PRES v=1 t=digest e=<entry>;<entry>;...
FLASH_PRES v=1 t=delta  e=<entry>;<entry>;...

entry = <deviceId>|<ageMs>|<c|s|x>|<hops>|[<host>:<port>]
```

- **hello**: sent when a session opens, every 30 s (STANDARD), and when Ghost mode flips. `share=0` is a Ghost
  device: nobody may report it, and it sends no salt because it reports nothing. `salt` is fresh random per session.
  `r` (PC5) is the sender's refresh interval: 60 000 in ECO, 30 000 in STANDARD, 10 000 in BOOST. A hello is sent
  again when it changes. A value outside 5 000..60 000 is treated as absent; a pre-PC5 client sends none.
- **want**: the asker's contacts (paired peers and fellow group members), each as
  `H = SHA-256("flash-pres-v1|" || salt bytes || UTF-8 id)` truncated to 8 bytes, under the **reporter's** salt.
  Replaces the previous want list. Sent again whenever the salt or the asker's contacts change. At most 512.
- **digest** replaces everything the sender reported; **delta** upserts, and state `x` withdraws an entry
  (deltas only). A digest goes out every 30 s and when a want arrives; deltas on change, at most one per
  second per peer. An empty digest is not sent unless it withdraws something. At most 128 entries.
- **entry**: `c` = the reporter has a live session with the device, `s` = the reporter's discovery sees it.
  `ageMs` is how old the information is (never a clock time; phone clocks disagree), 0..600 000. `hops` is 1 for
  the reporter's own observation and 2 for a relay; nothing with 2 hops is relayed again. The endpoint is a
  literal unicast IP and a port; host names, loopback, unspecified, multicast and broadcast are rejected. An IPv6
  scope id is escaped by the field framing (`%` becomes `%25`).
- **Versioning**: a frame with `v` other than 1, an unknown `t` or a malformed field is consumed and ignored. A
  malformed entry is dropped on its own. Old clients drop the whole prefix: all three inbound routers (app holder,
  `Flash.create`, desktop) match the first token exactly and log-and-drop unknown frames (verified before PC4).

**Who is told what.** Frames are sent only to, and accepted only from, a peer that is paired or a fellow member of
one of the device's active groups. A peer R hears about device S only when:
1. R and S share one of the reporter's groups, or R's want list contains `H(reporter salt for R, S)`;
2. S said `share=1` in its own hello to the reporter (for a hop-1 entry; default deny, so a pre-PC4 client is never
   reported), or S has not said `share=0` to the reporter (for a relay);
3. S is not R, not the reporter, and was not learned from R.

A Ghost device reports nothing. When it enters Ghost it sends an empty digest to withdraw what it reported.

**What a receiver does with it.** An entry is kept only when its subject is one of the receiver's contacts, and it
expires when `ageMs` plus the receiver's holding time passes its limit. The limit is the larger of the receiver's
own max age (ECO 90 s, STANDARD 45 s, BOOST 20 s) and 1.5 × the reporter's announced `r`, so a BOOST phone does not
drop an ECO reporter's entries between that reporter's refreshes. A relayed (hops 2) entry gets another 90 s
(1.5 × the longest refresh), because the relayer's copy can be up to one origin refresh old before it is replaced.
Frames are rate-limited per sender (burst 10, one more every 250 ms since PC5, so a BOOST sender's 250 ms deltas
fit). A report never changes trust. It shows the subject as Online (ring). A report with
an endpoint becomes a **dial tip** only when the subject has a pinned TLS key, has no session, and is not seen by the
receiver's own discovery. The tip is dialed with the subject's id named, so the TLS handshake checks that pin and a
forged tip fails before any frame. After 3 failed tips in a row, the sender is ignored until its session reopens.

## Link control (PC5, ADR-048, 2026-09-28)

Lets an ECO device close a session it dialed without the peer redialing, and only when the peer does not want the
session either. Plaintext over the TLS WebSocket. Code: `core/network/.../mode/` (`LinkCodec`,
`ConnectionModeController`); plan `docs/network/PRESENCE-CONNECTIONS-PLAN.md` §3.4.

```text
FLASH_LINK v=1 t=park       # "I dialed this session and would like to close it"
FLASH_LINK v=1 t=park-ok    # "I don't need it either; I have stopped redialing you"
FLASH_LINK v=1 t=keep       # "I want it; don't ask for 10 minutes"
```

- **park** is sent only by a device in ECO, only on a session **it dialed**, after 10 minutes without user traffic
  (anything except keepalive, `FLASH_PRES` and `FLASH_LINK` frames), and only when the peer is not one of its 3 ring
  neighbours, an active or busy peer, or an unpaired peer while its Nearby screen is open. At most once per 10 minutes
  per peer.
- The receiver answers **park-ok** only when it is in ECO, did not dial the session, and does not want it by the same
  rules. Before answering it drops the session from its redial targets (`releaseSession`), so the close that follows
  can never start a redial. Otherwise it answers **keep**.
- On **park-ok** the requester closes the session, but only if it asked and the session is still idle and unwanted
  (traffic may have resumed while the answer was in flight). An unsolicited park-ok is ignored.
- **Old clients** drop the unknown prefix and never answer, so the session stays. A device never closes a session the
  other side dialed, and never refuses an incoming one.
- **Versioning**: a frame with `v` other than 1 or an unknown `t` is consumed and ignored.

### Pairing revocation: `PAIR_REVOKE` (ADR-351, `pr1`)

A device that forgets a paired peer sends one best-effort line on the live session **before** removing its local trust:

```text
FLASH_PAIR t=revoke
```

- Sent only when the peer's HELLO advertised `pr1`. No retry: it is a notice, not a reliable transaction; the local
  Forget still happens when the send fails.
- The receiver authenticates the sender by the **session**, never by a field in the frame. It then removes the
  sender's `pin_`, `paired_` and `session_key_` entries, closes the session, drops the sender from trusted/online, and
  shows "<name> no longer trusts you. Pair again to reconnect." It must not send a revoke back.
- Idempotent: a repeated or late revoke from the same peer is a no-op after the first.
- **Negative acknowledgement.** A receiver that drops a `FLASH_SEC` because it has no session key resends
  `FLASH_PAIR t=revoke` at most once per 10 s. The sender applies it idempotently and fails its queued messages to that
  peer, so a lost initial revoke does not leave the outbox retrying until its wall-clock budget. The resend is sent only
  when the peer advertised `pr1`; a peer that did not is unchanged (budget path).
- A peer can only revoke **itself**; the frame carries no third-party id. A malicious peer therefore cannot make the
  receiver forget anyone but the malicious peer.
- Unknown `t` values, including `revoke` on a build that predates it, are consumed and ignored by the pairing codec.
  Those peers keep the old behaviour: local Forget removes the pin and closes the session, but the peer is not told.
  This is why the frame is safe to send before every peer supports it.

## Intended Full Protocol


The production transfer protocol will run over TLS and will include:

- `HELLO`
- `HELLO_ACK`
- `PAIR_REQUEST`
- `PAIR_ACCEPT`
- `TRANSFER_REQUEST`
- `TRANSFER_ACCEPT`
- `FILE_START`
- `CHUNK`
- `CHUNK_ACK`
- `FILE_COMPLETE`
- `TRANSFER_COMPLETE`
- `ERROR`
- `CANCEL`
- `DISCONNECT`
- `PAUSE`
- `RESUME`

The wire protocol must stay transport-independent so LAN and Wi-Fi Direct can use the same transfer engine.

## Transfer completion and integrity (ADR-068, 2026-10-02)

Chunk frames (`FLSH` framing v2) are documented in the KDoc of `core/transfer/.../chunked/ChunkFrame.kt`; this section records only the completion rule.

- `FILE_START` carries the whole-file SHA-256 (`fileSha256Hex`) and every `CHUNK` carries its own SHA-256, verified by the receiver before the chunk is written.
- When the receiver has every chunk it reads the assembled file back, hashes it and compares it with `fileSha256Hex`.
  - **Match, or nothing to compare against:** it answers `COMPLETE verified=true` (unchanged wire behaviour).
  - **Mismatch:** it deletes the file, forgets its confirmed chunks, drops the session and answers **`COMPLETE verified=false`**.
- A sender that receives `COMPLETE verified=false` treats the transfer as failed, clears its confirmed chunks and resends everything on retry.
  A sender that receives `verified=true` (every build before this change always did) completes as before.
- Compatibility: an older receiver never sends `verified=false`, so a new sender behaves as before with it; an older sender ignores the flag
  (it completes), so a damaged file between a new receiver and an old sender fails on the receiver only.

## Group swarm wire FSW1 v1 (ADR-071, implemented; device checks owed)

**Status (2026-11-03):** implemented, not a proposal. `:core:swarm`, the FSW1 codec and the host binding
are built (SW-0..SW-11); the Android/desktop device checks (SW-12 and `SWM-*`) are still owed. The
master switch is ON by default since 2026-10-19 (owner O-8), and an explicit opt-out is stored and
wins. Plan: `docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md` 5.3; behaviour rules in ADR-072.

### Golden vectors (SW-3)

Verified by `SwarmGoldenVectorsTest` in `:core:swarm`. All multi-byte integers are little-endian.

- **`HAVE_ALL` (`groupId="g1"`, `root="01"*32`):**
  `465357310105000024000000020067310101010101010101010101010101010101010101010101010101010101010101`
- **`PIECE` (`groupId="g1"`, `root="01"*32`, `index=7`, `bytes=0x0a,0x0b,0x0c`):**
  `46535731010700002f00000002006731010101010101010101010101010101010101010101010101010101010101010107000000030000000a0b0c`
- **`REQUEST` (`groupId="g1"`, `root="01"*32`, `pieces=[3, 8]`):**
  `46535731010600002d000000020067310101010101010101010101010101010101010101010101010101010101010101020300000008000000`
- **`HAVE` (`groupId="g1"`, `root="01"*32`, `ranges=[(0, 5), (10, 2)]`):**
  `465357310104000036000000020067310101010101010101010101010101010101010101010101010101010101010101020000000000050000000a00000002000000`
- **`REJECT` (`groupId="g1"`, `root="01"*32`, `reason=BUSY(1)`, `retryAfterMs=1500`, `scopeAll=false`, `pieces=[4]`):**
  `46535731010800002f00000002006731010101010101010101010101010101010101010101010101010101010101010101dc050000000104000000`
- **`CANCEL` (`groupId="g1"`, `root="01"*32`, `originId="devA"`, `messageId="msg1"`, `reason=USER(1)`, `cancelledAtMs=10000`, `sig=[0x30,0x06,0x02,0x01,0x01,0x02,0x01,0x02]`):**
  `46535731010900004300000002006731010101010101010101010101010101010101010101010101010101010101010104006465764104006d73673101102700000000000008003006020101020102`
- **`SOURCE_STATUS` (`groupId="g1"`, `root="01"*32`, `originId="devA"`, `messageId="msg1"`, `status=LOST(1)`, `reason=DELETED(1)`, `atMs=5000`, `sig=[0x01,0x02]`):**
  `46535731010b00003e00000002006731010101010101010101010101010101010101010101010101010101010101010104006465764104006d7367310101881300000000000002000102`
- **`SUMMARY` (`groupId="g1"`, `tombstones=[]`, `entries=[root="02"*32, state=PARTIAL(1), servingEnabled=true]`):**
  `46535731010100002a000000020067310000010002020202020202020202020202020202020202020202020202020202020202020101`
- **2-piece manifest canonical bytes (`version=1`, `pieceSize=65536`, `totalSize=100000`, `fileSha256="30"*32`, `pieces=["10"*32, "20"*32]`):**
  `4653574d0100000100a08601000000000030303030303030303030303030303030303030303030303030303030303030300200000010101010101010101010101010101010101010101010101010101010101010102020202020202020202020202020202020202020202020202020202020202020`

### Envelope

```text
magic       4B  "FSW1" (0x46 0x53 0x57 0x31); checked after FSEC decryption, by the engine's magic router (SW-2). Reserved: dropped with rate-limited warning if no handler is registered.
version     u8  1
type        u8  1..12 (table below)
flags       u16 0 in v1; receivers ignore unknown bits
bodyLength  u32 must equal the number of bytes left in the WebSocket binary message
body        ..  per type
```

- **Little-endian**, like framing v2 and `PTT1`. One FSW1 frame per WebSocket binary message; trailing bytes make it malformed.
- **Carriage:** the WebSocket session only, through `SecureBinaryFrameCodec` (an `FSEC` envelope when the peers share a pairing session key,
  plain otherwise, TLS in both cases). Never Android's TCP data channels: their frames are capped at 512 KiB
  (`DataChannelFraming.MAX_FRAME_BYTES`).
- **Who may receive one:** only a peer whose HELLO `caps` contained `sw1`. A build without the swarm attached drops FSW1 in the router; a
  build from before SW-2 never advertises `sw1`, so it is never sent one.
- **Field encodings:**

  | Name | Encoding | Limit |
  |---|---|---|
  | `str` | `u16` length + UTF-8 bytes | group id ≤ 64 bytes; device and message ids ≤ 128 bytes |
  | `root` | 32 raw bytes, the content id | in text frames: 64 lowercase hex characters |
  | `index` | `u32` piece index | `< pieceCount` |
  | `sig` | `u16` length + the ECDSA P-256 / SHA-256 signature bytes as the platform produces them (DER) | ≤ 128 bytes |

### Frame bodies

Every type except `SUMMARY` starts with `str groupId` and `root`, so the gate is always checked for one named group (INV-3, INV-8).

| Type | Name | Body after `groupId`, `root` | Limits and rules |
|---|---|---|---|
| 1 | `SUMMARY` | (no root) `str groupId`, `u16 tombCount`, tombCount × tombstone (the `CANCEL` body), `u16 entryCount`, entryCount × (`root`, `u8 state` 0 NONE / 1 PARTIAL / 2 ALL, `u8 entryFlags` bit 0 = serving enabled) | tombCount ≤ 64, entryCount ≤ 256; every tombstone names this frame's group. A device sends as many `SUMMARY` frames as it needs, **all tombstones before any entry** across them. Sent after a session comes up and after a membership change. |
| 2 | `MANIFEST_GET` | `u16 fragmentIndex` | `fragmentIndex < 9` |
| 3 | `MANIFEST_PART` | `u16 fragmentIndex`, `u16 fragmentCount`, `u32 length`, bytes | fragmentCount 1..9; length 1..65,536; every fragment but the last is exactly 65,536 bytes |
| 4 | `HAVE` | `u16 rangeCount`, rangeCount × (`u32 start`, `u32 count`) | 1..1,024 ranges, sorted, non-empty, not overlapping, inside `pieceCount`; at most one per second per peer per root |
| 5 | `HAVE_ALL` | (nothing) | also means "I finished and verified the whole file" |
| 6 | `REQUEST` | `u8 count`, count × `index` | count 1..64, indexes distinct |
| 7 | `PIECE` | `index`, `u32 length`, bytes | length = the manifest's length of that piece (`pieceSize`, the last may be shorter) |
| 8 | `REJECT` | `u8 reason`, `u32 retryAfterMs`, `u8 scope` (0 = the listed pieces, 1 = all), `u8 count`, count × `index` | count 0..64, and 0 when scope = 1 |
| 9 | `CANCEL` | (tombstone) `str originId`, `str messageId`, `u8 reason` (1 `USER`, 2 `DELETED`), `u64 cancelledAtMs`, `sig` | origin only (INV-6); cancels the announcement `(groupId, messageId)` |
| 10 | `CANCEL_ACK` | `str messageId` | stops re-forwarding that tombstone to that peer |
| 11 | `SOURCE_STATUS` | `str originId`, `str messageId`, `u8 status` (1 `LOST`, 2 `RESTORED`), `u8 reason` (0 none, 1 `DELETED`, 2 `CHANGED`, 3 `PERMISSION`), `u64 atMs`, `sig` | origin only; the newest `atMs` per announcement wins; not a cancel |
| 12 | `UNREQUEST` | `u8 count`, count × `index` | count 1..64 |

`CANCEL_ACK` and the tombstone name the message id because **a tombstone cancels one announcement, not the content** (ADR-072 rule 5): the
content `(groupId, root)` stops being requested and served only when every announcement of it in that group is tombstoned.

**Reject reasons** (an unknown value is treated as `BUSY`):

| Value | Reason | Meaning |
|---|---|---|
| 1 | `BUSY` | Slots or budget full; ask again after `retryAfterMs`. |
| 2 | `ELSEWHERE` | Origin only: another member holds the piece (origin offer policy, INV-7). |
| 3 | `UNKNOWN` | This device holds no announcement of this root **in this group**. Also the answer for content held only in another group (INV-8). |
| 4 | `GONE` | This device had it and can no longer read it. |
| 5 | `NOT_MEMBER` | The requester fails the group gate for this group (ADR-075). |
| 6 | `CANCELLED` | Every announcement of this content in this group is tombstoned. |
| 7 | `UNSUPPORTED` | The envelope version is unknown. Sent with an empty group id and an all-zero root, at most once per peer per 10 minutes. |

### Manifest and content id

```text
magic       4B  "FSWM"
version     u8  1
pieceSize   u32 a power of two, 65,536..1,048,576, and no larger than the largest binary frame the session carries (SW-3 records it)
totalSize   u64 > 0
fileSha256  32B whole-file SHA-256 (the ADR-068 hash)
pieceCount  u32 1..16,384, equal to ceil(totalSize / pieceSize)
pieceHash   pieceCount × 32B, the SHA-256 of each piece

root = SHA-256(every byte above)          at most 53 + 16,384 × 32 = 524,341 bytes, so at most 9 fragments
```

- Little-endian, like the frames. The fragments are consecutive slices of these bytes.
- A receiver uses a manifest only after recomputing the root, and checks `totalSize` and `pieceSize` against the announcement.
- On finalization, a receiver verifies the whole-file SHA-256 across exactly the authenticated `totalSize` before publishing. Excess partial-file bytes are discarded after verification. If the advertised range fails verification, its piece hashes identify bytes to request again. Retry can recheck a failed local partial within its retention period.
- **Not swarmed:** an empty file, and a file that needs more than 16,384 pieces at the largest allowed piece size (more than 16 GiB). Both use
  today's push.

### Signed statements

Built with the **v2 group canonical rules** (section "v2 groups": tag first, every field a 4-byte big-endian length plus bytes, a `long` as
8 bytes big-endian). They are big-endian although the frames are little-endian: a statement is a separate byte string, not a frame. Signed
with the origin's identity key (ECDSA P-256 / SHA-256), verified against the origin key stored with the announcement.

| Statement | Tag | Fields in order |
|---|---|---|
| announce | `flash-swarm-v1/announce` | groupId, messageId, originId, root (hex), sizeBytes, fileName, mimeType, sentAt |
| cancel | `flash-swarm-v1/cancel` | groupId, root (hex), originId, messageId, reason (`USER` / `DELETED`), cancelledAtMs |
| source | `flash-swarm-v1/source` | groupId, root (hex), originId, messageId, status (`LOST` / `RESTORED`), reason (`NONE` / `DELETED` / `CHANGED` / `PERMISSION`), atMs |

The tags differ from every group tag (`flash-gcharter-v1`, `flash-gcert-v1`, `flash-gmsg-v1`), so no signature verifies across kinds.

### The announcement: four optional `FLASH_GMEDIA` fields

```text
FLASH_GMEDIA groupId=… msgId=… transferId=… wireFileId=… from=… name=… fileName=… mime=… size=… sentAt=… sig=…
             root=<64 hex> pieceSize=<n> swarm=1 rootSig=<b64>
```

- The origin adds the four fields only for members whose HELLO had `sw1`. Every other member gets today's frame, unchanged, and today's push.
- `transferId` is the receiver's row id and is unique per recipient. A whole-file push uses a recipient-specific `wireFileId` in both the announcement and `FILE_START`, so route ownership binds it to that recipient. The swarm announcement can share a `wireFileId` because swarm uses the signed content root and no `FILE_START` follows.
- `sig` (today's v2 message signature) stays. `rootSig` signs the announce statement above.
- A receiver drops a `swarm=1` announcement, and creates no bubble, when `rootSig` does not verify against the origin's roster key, `root` is
  not 64 hex characters, `pieceSize` is outside the limits, or `size` is 0 or more than 16,384 × `pieceSize`.

On completion the built-in receivers hash the exact `totalSize` bytes authenticated by the
manifest. They remove any stale tail only after the declared bytes verify. A failed receive can
be retried before retention expiry when storage failed or the file was damaged. The receiver can
recheck a complete partial and request the missing or damaged pieces identified by the manifest.

### Version and compatibility

- An unknown `type` is ignored and not counted as malformed. An unknown envelope `version` gets `REJECT(UNSUPPORTED)`.
- Three malformed FSW1 frames from one peer within a minute: ignore that peer's FSW1 frames for 10 minutes. **Never drop the session for this.**
- **What an older build does with the new `FLASH_GMEDIA` fields (SW-0 task 4, [code] 2026-10-04).** `FlashTextFraming.parseFields` turns the
  frame into a key-to-value map, and `GroupFrameCodec.decode` reads only the keys it names, so an older build decodes the frame exactly as
  before and ignores `root`, `pieceSize`, `swarm` and `rootSig`. It would then park the frame and wait for a FILE_START that the swarm never
  sends; that is why the fields go only to `sw1` peers.

## Group membership v1 (ADR-073, ADR-074, ADR-075; implemented; device checks owed)

**Status (2026-11-03):** implemented, not a proposal. GM-1..GM-10 are built (secret, invite, proof,
join/approval, rotation/removal, discovery fallback, signed settings, membership UI); GM-11 is next.
The device checks (`GMB-*`, `GSET-*`) are still owed. Key derivation, commitment, mutual proof
primitives and the invite codec live in `:core:security`; golden vectors below. Plan:
`GROUP-SWARM-IMPLEMENTATION-PLAN.md` track GM (7B) and 5.7.

### Byte conventions

- Integers are **big-endian**, like the v2 canonical bytes. (FSW1 is little-endian; do not mix them.)
- `lp(x)` is a `u16` big-endian length followed by the bytes. Text is UTF-8.
- An ASCII tag at the start of a hashed or MACed string has no length prefix: it is fixed and comes first.
- Signed statements use the v2 canonical rules and ECDSA P-256 / SHA-256 with the signer's identity key.
- In text frames, binary values are standard base64 (as in the bundle); in the invite link, base64url without padding.

### Keys and commitment

```text
secret_e   = 32 bytes from the platform's secure random, one per epoch e (e >= 1). Never typed, never derived from text.
K_auth(e)  = HKDF-SHA256(ikm = secret_e, salt = empty, info = "flash-gsa-v1"     ‖ lp(groupId) ‖ u32 e, length 32)
K_beacon(e)= HKDF-SHA256(ikm = secret_e, salt = empty, info = "flash-gbeacon-v1" ‖ lp(groupId) ‖ u32 e, length 32)   GM-8b, optional
commit(e)  = SHA-256("flash-gs-commit-v1" ‖ lp(groupId) ‖ u32 e ‖ secret_e)
```

Golden vectors (inputs: `secret` = bytes `00..1f`, `groupId` = `"g2-6f01129f28cff84f8ef67cb9d1970499"`, `epoch` = 1; produced by independent reference and asserted in `GroupMembershipGoldenVectorTest`):

- `K_auth(1)` = `b0d2233864667368d2cb1403155bfc24d419fc76afe1622af35c260760ae05c6`
- `K_beacon(1)` = `273172fb813d6be217a75698449672e003cdea570e000bc07b7664d3890fafcd`
- `commit(1)` = `316155ba2ffa797afffc435dbba71497d1146322565fdc77e22bf66d9a9f728e`

### Invite

```text
flash://g/1/<base64url(payload), no padding>

payload:
version      u8   1 (the "1" in the link repeats it)
groupId      lp   ≤ 64 bytes, starts with "g2-"
epoch        u32  ≥ 1
secret       32B
groupName    lp   1..80 characters (GroupPolicy.MAX_GROUP_NAME_LENGTH), ≤ 320 bytes
inviterId    lp   ≤ 128 bytes
inviterFp    32B  SHA-256 of the inviter's identity public key (the fingerprint the trust store pins)
hintCount    u8   0..3
hints        hintCount × lp, each "host:port", ≤ 64 bytes
issuedAtMs   u64  display only
```

- About 250 bytes, about 340 characters as a link.
- Decoding never throws: an unknown version, an oversize field, a count over its limit or trailing bytes give no invite.
- Not signed: whoever can change an invite already holds the secret.
- The link is a secret. The app never puts it into a log, a notification or a chat on its own; the user may share it anywhere (GINV-1).

Golden vector (inputs: `secret` = bytes `00..1f`, `groupId` = `"g2-6f01129f28cff84f8ef67cb9d1970499"`, `epoch` = 1, `groupName` = `"Flash Core Team"`, `inviterId` = `"alpha-tester-device"`, `inviterFp` = bytes `20..3f`, `hints` = `["192.168.1.100:8765", "10.0.0.1:8765"]`, `issuedAtMs` = 1728123456789; asserted in `GroupMembershipGoldenVectorTest`):

- Binary payload (188 bytes):
  `01002367322d366630313132396632386366663834663865663637636239643139373034393900000001000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f000f466c61736820436f7265205465616d0013616c7068612d7465737465722d646576696365202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f0200123139322e3136382e312e3130303a38373635000d31302e302e302e313a38373635000001925c2f4d15`
- URI (263 characters):
  `flash://g/1/AQAjZzItNmYwMTEyOWYyOGNmZjg0ZjhlZjY3Y2I5ZDE5NzA0OTkAAAABAAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8AD0ZsYXNoIENvcmUgVGVhbQATYWxwaGEtdGVzdGVyLWRldmljZSAhIiMkJSYnKCkqKywtLi8wMTIzNDU2Nzg5Ojs8PT4_AgASMTkyLjE2OC4xLjEwMDo4NzY1AA0xMC4wLjAuMTo4NzY1AAABklwvTRU`

### Capability

`gs1` in the HELLO `caps` field (SW-2). No `FLASH_GMEM` frame is ever sent to a peer whose HELLO lacked it.

### Frames: prefix `FLASH_GMEM`

Text frames with the `FlashTextFraming` field rules. Every frame carries `op`, `groupId` and `from`, and `from` must equal the transport
peer, otherwise the frame is dropped. An unknown `op` is ignored. Every field has a limit; decoding never throws, and a frame over a limit is
dropped.

| `op` | Fields after `op`, `groupId`, `from` | Sent by | Phase |
|---|---|---|---|
| `hello` | `epoch`, `nonce` (16 bytes) | the initiator (a joiner) | GM-3 |
| `challenge` | `epoch`, `nonce` (16 bytes), `mac` (32 bytes) | the responder | GM-3 |
| `proof` | `epoch`, `mac` (32 bytes) | the initiator | GM-3 |
| `result` | `ok` (`true`/`false`), `reason` (`ok` / `failed` / `stale`) | the responder | GM-3 |
| `stale` | `epoch` (the responder's current), the rotation notice keys below | a responder with a newer epoch, **only to an active roster member's live key** | GM-6 |
| `secretRequest` | `epoch` | a member that lacks the secret of `epoch` | GM-6 |
| `secret` | `epoch`, `secret` (32 bytes) | a member that holds it (handover rules below) | GM-6 |
| `join` | `epoch`, `subjectId`, `subjectKey` (SPKI, ≤ 256 bytes), `label` (≤ 80 characters), `requestedAt`, `sig` | the joiner; members relay it unchanged except `from` | GM-4 |
| `decision` | `subjectId`, `subjectKey`, `decision` (`refused`), `reason` (`refused` / `full`), `decidedBy`, `decidedAt`, `sig` | an admin; relayed unchanged except `from` | GM-4 |
| `preview` | the charter keys of the bundle (`cName`, `cOwner`, `cOwnerKey`, `cCreated`, `cNonce`, `cProto`, `cSig`), `memberCount` (≤ 20), `n0`..`n19` (labels) | a member, to a joiner whose proof passed | GM-4 |

Approval has no frame of its own: it is the admin-signed member certificate in an ordinary `FLASH_GROUP action=bundle`.

### The proof

```text
T(role) = "flash-gsp-v1" ‖ role ‖ lp(fpI) ‖ lp(fpR) ‖ lp(groupId) ‖ u32 epoch ‖ nonceI(16) ‖ nonceR(16)
role    = 0x49 ('I') for the initiator's MAC, 0x52 ('R') for the responder's
fpI/fpR = SHA-256 of the identity public key each side presents in THIS live TLS session (each side computes both from the session)
```

Golden vectors (inputs: `fpI` = bytes `10..2f`, `fpR` = bytes `30..4f`, `nonceI` = bytes `a0..af`, `nonceR` = bytes `b0..bf`, asserted in `GroupMembershipGoldenVectorTest`):

- `T('R')` (154 bytes):
  `666c6173682d6773702d7631520020101112131415161718191a1b1c1d1e1f202122232425262728292a2b2c2d2e2f0020303132333435363738393a3b3c3d3e3f404142434445464748494a4b4c4d4e4f002367322d366630313132396632386366663834663865663637636239643139373034393900000001a0a1a2a3a4a5a6a7a8a9aaabacadaeafb0b1b2b3b4b5b6b7b8b9babbbcbdbebf`
- `challenge.mac` = `afa3ae3ad3da3a316785d560d96da2f137f3bf0ad635820c16723481a9f3431c`
- `T('I')` (154 bytes):
  `666c6173682d6773702d7631490020101112131415161718191a1b1c1d1e1f202122232425262728292a2b2c2d2e2f0020303132333435363738393a3b3c3d3e3f404142434445464748494a4b4c4d4e4f002367322d366630313132396632386366663834663865663637636239643139373034393900000001a0a1a2a3a4a5a6a7a8a9aaabacadaeafb0b1b2b3b4b5b6b7b8b9babbbcbdbebf`
- `proof.mac` = `1880e5348e5f0ef6135d0a4742f44fcc2442bbe390fc403a99744eefc236b367`


1. MACs are compared in constant time. A proof instance is one-shot and times out after 20 seconds per (peer, group).
2. At most 5 failed proofs per peer per 10 minutes; after that `hello` from that peer is ignored until the window passes. The session is never
   dropped for this.
3. **Responder privacy.** A responder that does not hold the group, or not the epoch named in `hello`, still answers `challenge` (random nonce,
   random MAC) and then `result ok=false reason=failed`, so a stranger who knows a group id cannot learn who is in it. It answers
   `reason=stale` only after a valid proof at an older epoch it still holds, and sends `stale` with the notice only to an active roster member.
4. **An epoch number is a claim.** No device changes any state because of the epoch in a `hello`; rotations are learned only from signed
   notices.
5. A passed proof is a fact of the live session, used only for `join` and `preview` (GINV-2). It grants no chat, call or file traffic and is
   never persisted.

### Join request and decision

| Statement | Tag | Fields in order |
|---|---|---|
| join request | `flash-gjoin-v1` | groupId, epoch, subjectId, subjectKey (bytes), label, requestedAt |
| refusal | `flash-gjdec-v1` | groupId, subjectId, subjectKey (bytes), decision, reason, decidedBy, decidedAt |

- The first member to receive a `join` checks: the proof passed on this session for this group; `subjectId` is the transport peer;
  `subjectKey` is the live TLS key; the signature verifies. A relay checks the signature only. Requests are kept per
  `(groupId, subjectId, subjectKey)` and expire after 7 days.
- A `decision` counts only when `decidedBy` is an admin in the stored roster (the admin lookup of `checkCert`, ADR-063).
- Policy `OPEN` never auto-approves a key this group has tombstoned (GINV-5). A full group (20) refuses with `reason=full`.

### Charter trust root (changes bundle receiver rules 1 and 2 in GM-4)

An unknown `g2-` group is accepted when the charter is valid, the device's own certificate in the bundle is valid, active and for its key,
**and** this device is paired with the owner **or** holds an accepted invite for exactly that group id (state not `REFUSED` / `ABANDONED`). With
an invite, the sender of the bundle need not be paired. A bundle for a group with neither root is refused (GINV-3), however valid its
signatures.

### Rotation notice

Carried as extra keys on `FLASH_GROUP action=bundle` (with the removal it belongs to) and on `op=stale`:

```text
rotNew=<epoch> rotPrev=<epoch> rotCommit=<64 hex> rotReason=<REMOVAL|MANUAL|UPGRADE> rotAdmin=<id> rotId=<32 hex>
rotRmCount=<0..64> rotRm0=<id> … rotSig=<b64>
```

- Statement `flash-grot-v1`: groupId, newEpoch, prevEpoch, commit (hex), reason, adminId, rotationId, removedCount, then each removed id as a
  field.
- Valid only when an admin signed it. `newEpoch > prevEpoch`; an upgrade of an existing group has `prevEpoch = 0`, `newEpoch = 1`.
- A device keeps the valid notice with the highest `newEpoch`; for the same `newEpoch`, the smaller `rotId` wins. An admin whose rotation lost
  rotates again with its removals.
- **The notice never contains the secret.**

### Secret handover (`op=secret`)

- Sent only inside a live TLS session, to a peer that passes `allows(CHAT)` at that moment and is not named in `rotRm` of any stored notice,
  and only for an epoch the sender holds.
- The receiver stores it only when it holds a valid notice for that epoch and `commit(epoch)` matches; otherwise it drops the frame and logs
  the group id and epoch only.

### Group settings (ADR-074)

Carried as extra keys on the bundle:

```text
setVer=<n> setPolicy=<APPROVE|OPEN> setSharers=<ALL|ADMINS> setMax=<2..20> setSwarm=<true|false> setMayAdd=<true|false>
setOpId=<uuid> setSigner=<admin id> setSig=<b64>
[setHist=<NONE|H24|D7|D30|ALL> setHistSig=<b64>]      (ADR-105; only when the ceiling is not D30)
```

- Statement `flash-gset-v1` (`setSig`): groupId, version, joinPolicy, inviteSharers, maxMembers, swarmServing, membersMayAdd, opId, signerId.
  **It never covers the history ceiling** (ADR-105), so every build, including one that predates ADR-100, verifies it.
- ADR-100 history ceiling, signed by ADR-105: `setHist=<NONE|H24|D7|D30|ALL>` and `setHistSig`, written **only when the ceiling is not
  the default `D30`**, so default settings stay byte-identical on the wire. `setHistSig` is the same admin's signature over the statement
  `flash-gsethc-v1`: groupId, version, opId, signerId, ceiling name (each length-prefixed like every canonical field). Binding the group,
  version, opId and signer stops a member splicing a genuine ceiling signature onto another settings object. A receiver that knows
  the ceiling requires a valid `setHistSig` by the same key as `setSig` for any non-default ceiling and refuses the whole object
  otherwise; a missing `setHist` means `D30`. A `setHist` name this build does not know (a later ceiling) reads as `D30` without
  discarding the other settings.
- Superseded: the first ADR-100 draft signed a non-default ceiling by swapping `setSig` to a `flash-gset-v2` statement. That made every
  build from before ADR-100 reject the entire object (the join policy, sharers, member cap and swarm switch with it) the moment an admin
  chose a ceiling. The `flash-gset-v2` tag was never released and no build verifies it.
- Mixed fleet (old build = before ADR-100 or ADR-105, new build = this one):

  | Sender | Receiver | Result |
  |---|---|---|
  | new, default ceiling | old | identical bytes to before; applies |
  | new, non-default ceiling | old | v1 `setSig` verifies; the other settings apply; `setHist`/`setHistSig` are ignored, so the old build keeps its old history window |
  | old | new | no `setHist`: the ceiling reads as `D30`; applies |
  | new, non-default ceiling | new | applies, ceiling enforced by the receiver, which also relays it |
  | new relays through an old build | new | the old build re-encodes the stored object without the ceiling; the same operation (equal version and opId) arriving complete wins over the stripped copy (`settingsWins`), so the ceiling is restored |
  | old admin edits after a new admin set a ceiling | all | the edit is version + 1 and carries no ceiling, so the group returns to `D30` until a new-build admin sets it again |
  | member splices a ceiling signature onto another object | new | refused: the ceiling statement binds version, opId and signer |

  The stored form (no schema change, Room stays at 13) is the existing `historyCeiling` column holding `D7~<b64 sig>`.
- Valid only when an admin signed it. The highest `setVer` wins; on a tie, the smaller `setOp`. Device-local preferences never appear on any
  wire.

### Compatibility with older builds ([code], read 2026-10-04)

- **Extra keys on a bundle** (`rot*`, `set*`): `parseFields` builds a map and `decodeBundle` reads only the keys it names (`certCount`, the
  charter keys and `c<i>…`), so an older build applies the bundle exactly as before and ignores the notice and the settings.
- **The `FLASH_GMEM` prefix:** `GroupFrameCodec.decode` returns null for an unknown prefix. On Android the dispatch then logs "Received
  unrecognized text frame (n chars)", the length only, never the text. On the desktop and in the library facade the frame falls through to the
  transfer text decoder; that it is dropped there without effect was not traced line by line, so GM-3 adds a test. None is sent to a peer
  without `gs1` anyway.
- An older member still trusts members who joined with the secret: their admin-signed certificates reach it as ordinary vouches (ADR-044 V2;
  test in GM-4, ripple 40).


## Hub relay wire v2 and hub REST contract v1 (ADR-107, ADR-109, ADR-110; 2026-10-12)

The enterprise hub (`:server`) and its clients share ONE definition of this contract: the Kotlin module `:core:hub-protocol`. This section
is the human-readable form; the code (`HubContract`, `HubErrorCodes`, `RelayFrame`, `RelayFrameCodec`, `rest/RestDtos.kt`, `certs/HubAuth.kt`)
and the golden vectors are authoritative if they ever disagree, and a disagreement is a bug to record in `logs/errors.md`.

`RELAY_WIRE_VERSION = 2`, `REST_API_VERSION = 1`. The v1 relay (identity in the query string, no handshake) is gone; a v1 client cannot connect.

### Canonical bytes (`AuthCanonicalWriter`)

Every signed statement is a sequence of fields, each written as a 4-byte big-endian length followed by the bytes. The first field is always the
domain tag (UTF-8). Text is UTF-8; `long` is 8 bytes big-endian; `int` is 4 bytes; `stringSet` / `longSet` are sorted, then a count field,
then the members. The signature is ECDSA P-256 / SHA-256, DER encoded, base64 on the wire. The signature field is never part of the bytes it signs.

| Statement | Tag | Fields in order | Signed by |
|---|---|---|---|
| Device certificate | `flash-device-cert-v1` | deviceId, subjectPublicKey, role, department, validFrom, validTo, serial, issuerPublicKey | the hub's delegated key |
| Delegation | `flash-delegation-v1` | rootPublicKey, delegatePublicKey, scopes (set), validFrom, validTo, maxDevices (int), serial | the organisation root key |
| Revocation list v3 (ADR-129) | `flash-revocation-v3` | version, audience, revokedSerials, revokedDeviceHashes, revokedDelegationSerials, issuerPublicKey | root, or a delegate with `revoke:member`; clients since 2026-10-14 read it |
| Revocation list | `flash-revocation-v2` | version, revokedSerials (set), revokedDeviceIds (set), revokedDelegationSerials (set), issuerPublicKey | root, or a delegate with `revoke:member` |
| Relay / REST authentication | `flash-hub-auth-v1` | serverId, serverNonce, clientNonce, deviceId, certSerial | the device key |
| Enrolment proof of possession | `flash-hub-enroll-v1` | token, deviceId, subjectPublicKey, serverId | the device key |
| Certificate renewal | `flash-hub-renew-v1` | serverId, serverNonce, clientNonce, deviceId, currentCertSerial, subjectPublicKey | the device key |
| Organisation member statement (Plan B) | `flash-org-member-v1` | deviceId, subjectPublicKey (raw bytes), departmentId, role, issuedAtMs (long), statementSerial (long) | delegate with `enrol:member` / `enrol:admin` scope, chained to root |

`serverId` is the realm: the upper-case hex SHA-256 of the organisation ROOT public key (the same value as the invite's `root=`). It is the
audience of every device signature, so a signature made for one organisation is useless at another. One real signed certificate is pinned as a
golden vector and verified by the shared module, the client verifier and the server verifier.

### Certificate rules (`DeviceCert.checkChain`)

Chain: `DeviceCert` (issued by the delegate key) + `DelegationCert` list (root to delegate). Checked in this order, first failure wins:
well-formed, role in the closed set `member` / `dept_admin` / `admin`, signatures, issuer equals the delegate key, delegation signed by the
pinned root, delegation scope allows the role being issued, leaf window inside the delegation window, revocation list, validity windows
(a clock-skew tolerance of 60 s applies at BOTH ends), then the expiry grace the caller passes. Scope rule (one wildcard rule): a scope
matches exactly, or is `*`, or `prefix:*`; `admin` is never granted by a wildcard and needs an explicit `enrol:admin`. A leaf is issued
with `validFrom = max(now - 10 s, delegation.validFrom)` and `validTo = min(now + L, delegation.validTo)`, where `L` is the hub's configured device certificate lifetime (`FLASH_DEVICE_CERT_VALIDITY_DAYS`, default 30 days, 1..365; ADR-222). The hub's renewal window is derived from the presented certificate's own lifetime: it opens `max(1 day, 10 %)` before `validTo` and closes `max(3 days, 5 %)` after (`RenewalPolicy.earlyWindowFor` / `graceFor`; 7 days gives today's 1 d / 3 d, 30 days gives 3 d / 3 d). `FLASH_RENEW_EARLY_DAYS` / `FLASH_RENEW_GRACE_DAYS` override both. A client keeps its fixed 24 h start (`HubContract.RENEW_EARLY_WINDOW_MS`), which is inside every derived window, so no client change is needed.

**Sign-in rate limits (AUTH-01, ADR-222).** `POST /auth/verify` is limited per `deviceId` (burst 5, refill 1 per 5 s; the id is cut to 128 characters for the key) after a per-address ceiling (burst 600, refill 20/s). A body that does not parse, or carries a blank device id, meets the strict per-address bucket instead (burst 30, refill 1/s), which is also what `GET /auth/challenge` and `GET /api/v1/hub` use. Over the limit the answer is `429 ERR_RATE_LIMIT` with `Retry-After`. Client rule: after the hub refuses a bearer that was still valid on the device's clock (the signature of a hub restart) the first re-authentication waits a random 0 to 30 s, and callers refused with the same token share one new sign-in.

**Principal from the registry (DEV-01, ADR-222).** The certificate authenticates the device (chain, revocation, possession of the key); the hub takes the principal's `role` and `departmentId` from the device registry row, not from the certificate, on both the relay handshake and `POST /api/v1/auth/verify`. `certSerial` stays the certificate's. A device with no registry row, or one that is revoked or has left the organisation, is refused (`ERR_AUTH` / `ERR_REVOKED`). A department move in the console therefore applies on the device's next handshake: the hub forgets the device's bearer tokens and sends `FLASH_KICK reason=department_changed`, and the client reconnects by itself. A move or a revocation that lands during a sign-in counts for that sign-in: the hub reads the registry again once the token or session exists.

Chain failures map to wire codes: revoked -> `ERR_REVOKED`; expired, not yet valid, delegation expired -> `ERR_EXPIRED`; everything else -> `ERR_AUTH`.

### Organization Member Statement (Plan B)

The offline organization trust architecture (Plan B, ADR-134/135) relies on signed member statements (`OrgMemberStatement`) distributed via directory synchronization (`GET /api/v1/directory/sync`) and cached in Room database schema 14 (`org_directory_member`).

#### Canonical Binary Serialization
Signed bytes are constructed strictly via `AuthCanonicalWriter(tag = "flash-org-member-v1")`. Every field is prefixed with a 4-byte big-endian integer denoting byte length:
1. `tag`: String `"flash-org-member-v1"` (UTF-8, length-prefixed)
2. `deviceId`: String (UTF-8, length-prefixed)
3. `subjectPublicKey`: raw SPKI byte array (length-prefixed)
4. `departmentId`: String (UTF-8, length-prefixed)
5. `role`: String (`member`, `dept_admin`, `admin`, length-prefixed)
6. `issuedAtMs`: 8-byte big-endian Long (epoch milliseconds)
7. `statementSerial`: 8-byte big-endian Long (monotonic per-device serial)

`issuerSignature` is an ECDSA P-256 / SHA-256 signature in DER format (Base64-encoded in REST JSON DTOs) generated by the hub's active delegate signing key over the above canonical bytes. It is not part of the bytes it signs.

#### Verification Rules (`OrgMemberStatement.verify` / `verifyWithDelegation`)
Evaluated in strict fail-closed order:
1. **Role Validity:** `role` must be a member of the closed set `HubRoles.ALL_ROLES` (`member`, `dept_admin`, `admin`).
2. **Malformed Check:** `deviceId`, `subjectPublicKey`, `rootPublicKey`, and `issuerSignature` must be non-blank.
3. **Future Timestamp Guard:** `issuedAtMs` must not exceed `nowMs + 5 * 60 * 1000L` (5-minute maximum server clock skew allowance); if exceeded, fails with `NOT_YET_VALID`.
4. **Delegation Chain Matching:** Scans `delegationChain` for a certificate whose `delegatePublicKey` verifies `issuerSignature` and whose `rootPublicKey` equals the locally pinned organisation root.
5. **Scope Authorization:** The matching delegation must carry scope `enrol:member` (or an explicit `enrol:admin` if `role == admin`).
6. **Issue-Time Validity (B0.5 Resolution):** The delegation must satisfy `delegation.isValidAt(issuedAtMs, clockSkewToleranceMs = 60_000L)`. The statement does not expire when the hub rotates or expires its delegation cert; offline freshness is governed separately by the client's local lease (`offlineGraceDays`, default 30 days).
7. **Revocation Check:** If a `RevocationList` is supplied, asserts that neither the `deviceId` nor the delegation `serial` is revoked.

### Relay handshake (`GET /flash-relay`, WebSocket, no query string)

```text
client                                   hub
  | ---- WebSocket upgrade (no identity) ---> |
  | <--- FLASH_HUB_CHALLENGE {v, serverId, serverNonce, issuedAt}
  | ---- FLASH_HUB_HELLO {v, deviceId, clientNonce, name, deviceCert, delegationChain, signature} (within 10 s)
  | <--- FLASH_HUB_WELCOME {v, principal, serverTime, limits, resumeToken}      (success)
  | <--- FLASH_ERROR {code, message} then close                                 (any failure)
```

- `signature` signs `flash-hub-auth-v1` over (serverId, serverNonce, clientNonce, deviceId, certSerial). The nonce is per socket and single use.
- A client that has a pinned realm refuses to answer a CHALLENGE whose `serverId` differs.
- Before WELCOME the hub accepts only a HELLO (16 KiB max); a silent client gets `ERR_HANDSHAKE_TIMEOUT` and a close at 10 s; a client that
  never completes the handshake can send no application frame. If no authenticator is configured the hub refuses every connection (fail closed).
- `HubPrincipal {deviceId, role, departmentId, certSerial}` in WELCOME is the identity the hub stamped on the session; `limits` carries
  `maxFrameBytes`, `maxPayloadBytes` and `mailboxTtlMs` (see "Message freshness" below).
- **Hello `name` is presence-only (ADR-387):** `FLASH_HUB_HELLO.name` is cleaned via `HubNames.clean` (falling back to the stored directory name or `principal.deviceId`) for live relay session metadata only. It never writes `hub_devices.name` or `dir_members.display_name` and cannot override an admin-locked name; device renames use `PUT /api/v1/device/name`.

### Relay frames after WELCOME

Frames are JSON text objects with a discriminator member `"t"` (the `FLASH_*` name). Unknown members are ignored; an unknown `t` is dropped,
not fatal. Limits: 256 KiB per frame, 64 KiB payload; larger frames are refused with `ERR_TOO_LARGE`.

| Frame (`t`) | Direction | Members | Meaning |
|---|---|---|---|
| `FLASH_RELAY` | client -> hub | `to`, `id`, `type`, `sentAt`, `payload`, `group` (optional) | Send. There is NO sender member: the hub stamps it. With `group` set, `to` is blank and ignored and the hub fans out to the members (ADR-112). |
| `FLASH_DELIVER` | hub -> client | `from`, `id`, `type`, `sentAt`, `payload`, `replay`, `group` (optional) | A message; `from` is the authenticated sender; `replay` marks a mailbox drain (a redelivery until the client acknowledges); `group` is set for a group message. |
| `FLASH_RECV_ACK` | client -> hub | `msgId`, `from` (optional), `ids` (optional) | The client durably stored the message(s) (only this may delete the mailbox row(s); `ids` enables batch acknowledgements, OPT-O16-04). |
| `FLASH_ACK` | hub -> sender | `id`, `to`, `status`, `ts`, `reason`, `delivered`, `queued`, `failed` | For a group send `to` is the group id and the three counts are filled (old hubs send none: default 0). `status` is `DELIVERED`, `QUEUED`, `OFFLINE_UNDELIVERABLE`, `DUPLICATE_QUEUED`, `QUOTA_EXCEEDED`, `REJECTED`, `ERROR`. |
| `FLASH_QUEUE_STATE` | hub -> sender | `id`, `to`, `state`, `ts` | Later state of a queued message: `DELIVERED`, `EXPIRED`, `DROPPED`, `UNKNOWN`. |
| `FLASH_META` | both | `action`, `conversationId`, `to`, `from`, `ts`, `pad` | Typing / read style signals with padding; the hub overwrites `from`. |
| `FLASH_PING` / `FLASH_PONG` | both | `ts` | Liveness. |
| `FLASH_REVOKED` | hub -> client | `reason`, `serial` | Terminal: this certificate is revoked; the client must not reconnect with it. |
| `FLASH_KICK` | hub -> client | `reason` | The hub is closing this session: `superseded` (the same device connected again), `server_shutdown`, `slow_consumer`, `mailbox_unavailable`, `revoked`, `re_enrolled` (existing `deviceId` re-enrolled via `POST /api/v1/enroll`), `department_changed` (admin moved device to another department). A `superseded` / `server_shutdown` kick is not an error: reconnect with back-off. |
| `FLASH_ERROR` | hub -> client | `code`, `message` | Error with a code from the table below and a fixed sentence. |

### Relay delivery semantics, limits and operations (ADR-112, 2026-10-12)

**Delivery is at-least-once, recipient driven.** A stored message leaves the hub only on the recipient's `FLASH_RECV_ACK`.

1. Recipient online and caught up: the hub hands `FLASH_DELIVER` (`replay=false`) to the session and keeps the message in the session's
   in-flight table; the sender gets `FLASH_ACK DELIVERED` ("handed to the recipient's connection", NOT "stored by the recipient"). On
   `FLASH_RECV_ACK` the hub tells the sender `FLASH_QUEUE_STATE DELIVERED`. If the session ends first, the in-flight messages go to the mailbox.
2. Recipient offline, draining or over its in-flight cap (256): the message is stored (`FLASH_ACK QUEUED`), a duplicate of a stored
   `(sender, recipient, id)` answers `DUPLICATE_QUEUED` and is not stored twice.
3. On connect the hub replays the mailbox in arrival order, 100 per page, `replay=true`, and keeps replaying until each row is acknowledged;
   a live message arriving meanwhile is queued behind the stored ones, so order is preserved.
4. A message not acknowledged within `mailboxTtlDays` (server clock) expires: the row is deleted and an online sender gets
   `FLASH_QUEUE_STATE EXPIRED`; a message dropped for another reason (storage failure after the ack) gets `DROPPED`.

**Client obligations:** deduplicate by the message `id` (the same id arrives again after a lost RECV_ACK or a reconnect), send
`FLASH_RECV_ACK` only after the message is durably stored, treat `DELIVERED` as a hint and `QUEUE_STATE DELIVERED` as the confirmation.

**ACK reasons.** `REJECTED` + `reason` `ERR_UNKNOWN_RECIPIENT` (recipient not enrolled), `ERR_NOT_MEMBER` (group send by a non-member, or a group that
does not exist: both answer identically), `ERR_PROTOCOL`; `QUOTA_EXCEEDED` + `reason` = which quota (recipient, sender, global, payload);
`OFFLINE_UNDELIVERABLE` when the hub has no mailbox. Group send: `status QUEUED` with `reason "partial"` when only some members were reached,
`delivered + queued + failed` = members other than the sender.

**Group send.** `FLASH_RELAY {group: "<id>", to: "", ...}`: the sender must be a member (the hub checks the directory); each member except the sender
gets `FLASH_DELIVER` with `group` set and `from` = the sender; there is ONE aggregate `FLASH_ACK` (`to` = group id). `FLASH_META` with a group
is relayed only for a member (`ERR_NOT_MEMBER` otherwise; missing group and non-member answer identically, no membership oracle).

**Frames a client must never send** (hub-originated): `FLASH_ACK`, `FLASH_DELIVER`, `FLASH_QUEUE_STATE`, `FLASH_KICK`, `FLASH_REVOKED`,
`FLASH_HUB_CHALLENGE`, `FLASH_HUB_WELCOME`: the hub answers `FLASH_ERROR ERR_PROTOCOL` ("Unexpected frame.") and does not forward them.

**Limits (defaults, `RelayPolicy`, `MailboxLimits`).**

| Limit | Default | Result when exceeded |
|---|---|---|
| Handshake | 10 s | `ERR_HANDSHAKE_TIMEOUT`, close |
| Frame / payload | 256 KiB / 64 KiB | `ERR_TOO_LARGE` (a WebSocket frame above the engine limit closes the connection) |
| Open connections, per IP | 5000 / 100 | `ERR_RATE_LIMIT`, close, before the handshake |
| Frames per session | 60/s, burst 120 | `ERR_RATE_LIMIT`; after 200 rejected frames the session is closed |
| Bytes a sender makes the hub emit (RLY-02) | 2 MiB/s, burst 8 MiB (payload length x copies: 1 for a 1:1 message, one per other member for a group message; a frame above the burst is capped at it) | `Ack REJECTED` with `ERR_RATE_LIMIT` for that message id; counts toward the 200 rejected frames; metric outcome `byte_limited` |
| Outbound queue per session | 256 frames, 10 s send timeout | the session is closed (`slow_consumer`), its messages go to the mailbox |
| Unacknowledged live messages per session | 256 | further messages go through the mailbox |
| Mailbox per recipient | 1000 rows / 50 MiB | `QUOTA_EXCEEDED` |
| Mailbox per sender | 5000 rows / 100 MiB | `QUOTA_EXCEEDED` |
| Mailbox global | 1,000,000 rows / 5 GiB | `QUOTA_EXCEEDED` |
| Mailbox TTL | 7 days (`ServerConfig.mailboxTtlDays`) | expiry + `QUEUE_STATE EXPIRED` |
| Client `sentAt` | clamped to +-5 min of the hub clock for storage | never used for expiry; it IS the field a recipient's freshness window reads |

**Message freshness (SEC-D15-02).** The relay has no counter, so replay protection rests on the recipient's `msgId` dedupe — which
only covers ids the recipient still stores. Once a chat is cleared, a rogue hub (or a recorded capture replayed by it) could deliver an old
envelope that would look new. Two members answer that:

- `FLASH_HUB_WELCOME.limits.mailboxTtlMs` — how long THIS hub keeps an undelivered message (`ServerConfig.mailboxTtlDays`). Optional:
  a hub that predates it sends nothing and a recipient then assumes `HubContract.DEFAULT_MAILBOX_TTL_MS` (7 days). An older client ignores it.
- the sender's `sentAt`, which is authenticated (inside the `SEALED_V1` AAD), so the hub cannot move it without the envelope failing to open.

A recipient refuses and acknowledges a delivery whose `sentAt` is older than the announced retention plus
`HubContract.MESSAGE_AGE_GRACE_MS` (5 min), counting it in `HubChatBridge.droppedStale`. Nothing the hub may still legitimately hold is that
old, so only a replay is refused. A `sentAt` of 0 (a very old peer) is not judged. A sender whose own clock differs from the hub's by more
than the grace stamps with the hub's time instead (the handshake measures the difference), so a badly set clock cannot get every message
refused. The rule bounds the past only: a fresh message from a sender whose clock runs ahead is accepted.

**Revocation of a live connection.** A device revoked by certificate serial OR by device id is refused at the handshake (`ERR_REVOKED`), is
checked again before every inbound frame, and is cut at once when an admin revokes it (`FLASH_REVOKED`, then close).

**One connection per device.** A second connection by the same device supersedes the first (`FLASH_KICK superseded` to the old one). The old
connection's cleanup never removes the new registration.

**Shutdown.** The hub stops accepting connections, sends `FLASH_KICK server_shutdown` to every session, moves unacknowledged live messages to the
mailbox, then closes. A client treats it like any disconnect.

**Operational endpoints.** `GET /health` is public and returns only `{"status":"ok"|"degraded"|"down"}` (HTTP 503 when the database does not
answer; `"degraded"` when any critical operational alert fires or database latency is slow while still reachable). `GET /health/detail` (JSON) and `GET /metrics` (Prometheus text) require the management bearer token or a loopback caller without
proxy headers; otherwise `403 ERR_FORBIDDEN`. Unhandled errors answer `500 ERR_INTERNAL` with a fixed sentence and a `correlationId`.
`/health/detail` returns `{status, serverVersion, uptimeSeconds, sessions, openConnections, mailbox: {queuedRows, queuedBytes, oldestAgeSeconds, deliveredTotal, expiredTotal, droppedTotal, quarantinedTotal, quarantinedOutstanding}, database?: {ok, latencyMs, walPages?}, disk?: {totalBytes, usableBytes, usedPercent}, delegationDaysRemaining?, tlsDaysRemaining?, alerts: [{id, severity, summary, action}], memory: {usedBytes, maxBytes}}`.

Since 2.4 (M1, ADR-394) the hub runs on PostgreSQL, which has no WAL file of its own to report. `database.walPages` is therefore never present, and `/metrics` no longer emits `flash_db_wal_pages`. Both were already optional, so a monitor that tolerated their absence needs no change. `ok` and `latencyMs` keep their meaning: one `SELECT 1` on a pooled connection.

### Hub REST contract (`/api/v1`)

JSON bodies, UTF-8, at most 64 KiB. Success bodies are the DTOs in `rest/RestDtos.kt`; every error body is
`{"code": "<ERR_*>", "message": "<fixed sentence>", "correlationId": "<id>"}` (`message` is never exception text, SEC-16), and the
`X-Correlation-Id` header is echoed. Bearer: `Authorization: Bearer <token>`.
A route the hub does not have answers `404` or `405` without a body; a client reads only the status there and takes the hub for an older one.

| Method and path | Auth | Request | Response | State |
|---|---|---|---|---|
| `GET /health` | none | none | `HealthLite` (status only) | served (Phase 2 SERVER-B) |
| `GET /health/detail`, `GET /metrics` | management guard | none | operational JSON / Prometheus text (see above) | served |
| `GET /enroll` | none (rate limited) | `token` query (a `server` query is ignored) | browser landing page; unknown, expired, used and revoked tokens answer identically (SEC-17) | served |
| `GET /invite/enroll`, `GET /invite/group`, `GET /invite/assets/invite.css`, `GET /invite/assets/invite.js` | none | invite page reads the URL fragment in the browser | HTTPS invite landing pages and their shared assets | served |
| `GET /.well-known/assetlinks.json` | none | none | Android Digital Asset Links for the configured APK fingerprints | registered when `FLASH_INVITE_ANDROID_FINGERPRINTS` is set |
| `GET /api/v1/hub` | none | none | `HubInfo` | served (Phase 2 SERVER-A) |
| `GET /api/v1/hub/logo` | bearer | none | the organisation's logo as `image/png` (its hash is `HubInfo.logoSha256`), `404` when there is none or on a standalone hub | served (M6, MASTER-MULTITENANT-PLAN §10.7) |
| `GET` or `POST /api/v1/auth/challenge` | none | none | `AuthChallengeResponse {serverId, serverNonce, issuedAt, ttlSeconds}` (TTL 60 s) | served |
| `POST /api/v1/auth/verify` | signature | `AuthVerifyRequest {serverNonce, clientNonce, deviceId, deviceCert, delegationChain, signature}` | `AuthVerifyResponse {status, token, expiresAt, ttlSeconds, principal}` (token TTL 15 min) | served |
| `POST /api/v1/enroll` | invite token + PoP | `EnrollRequest {token, deviceId, subjectPublicKey, friendlyName, proof}` | `EnrollResponse {status ENROLLED, serverId, rootFingerprint, rootPublicKey, deviceCert, delegationChain, hubName}`. Re-enrolling an existing `deviceId` bumps the member/directory version, clears old department admin/group/pre-auth/join-request scope (`cleanupDepartmentTransition`), revokes old bearer tokens, and kicks any live relay session (`FLASH_KICK reason="re_enrolled"`) | served (updated ADR-386) |
| `POST /api/v1/enroll/renew` | signature | `RenewRequest {serverNonce, clientNonce, deviceId, deviceCert, delegationChain, signature, friendlyName?}` (`friendlyName` optional, excluded from `HubAuth.renewProofBytes`) | `EnrollResponse {status RENEWED, ...}` with a NEW serial; if `friendlyName` is supplied, best-effort syncs unlocked name via `DeviceNameService` without failing renewal if locked or invalid | served (Phase 2 SERVER-A, updated ADR-387) |
| `GET /api/v1/revocations` | none (rate limited per client address) | none | signed `RevocationList` (`version` only grows; signed by the hub's delegate key, which the client checks against the delegation certificate in its stored chain); `ERR_NOT_FOUND` until the first revocation has been signed. PUBLIC since ADR-124: a revoked device has no bearer and must still be able to confirm its own revocation | served (Phase 2 SERVER-A, ADR-113; public ADR-124) |
| `GET /api/v1/calls/ice-config` | bearer | none | `HubIceConfigDto {offLanCallingSupported, mediaPolicy, ttlSeconds, iceServers: [HubIceServerDto], sfuSupported}` with short-lived RFC 5766 HMAC-SHA1 or Cloudflare TURN credentials (`ttlSeconds` clamped to `60..86400`, default `3600`); returns `429 ERR_RATE_LIMIT` under excessive polling (`HubRateLimits`) | served (HR9, C1, C3) |
| `POST /api/v1/calls/{callId}/sfu/session` | bearer + call membership | `SfuSessionCreateRequest {groupId?, generation, video}` | `SfuSessionCreateResponse {callId, cfSessionId, generation, publishedTracks}` (`403` non-member, `409` cap 8 video / 12 voice, `503` SFU disabled/unavailable) | served (C3, ADR-398) |
| `POST /api/v1/calls/{callId}/sfu/publish` | bearer + call membership | `SfuPublishRequest {generation, sessionDescription, tracks}` (SDP <= 64 KiB, <= 4 tracks) | `SfuPublishResponse {generation, sessionDescription?, requiresImmediateRenegotiation, tracks}` (hub assigns `<callId8>-<deviceId8>-<kind>-<gen>` track names; serialised per `cfSessionId`) | served (C3, ADR-398) |
| `POST /api/v1/calls/{callId}/sfu/subscribe` | bearer + call membership | `SfuSubscribeRequest {generation, tracks: [{publisherDeviceId, kind}]}` | `SfuSubscribeResponse {generation, sessionDescription?, requiresImmediateRenegotiation, tracks}` (resolves publisher session & track names only from server table; `403` forged/non-member publisher) | served (C3, ADR-398) |
| `PUT /api/v1/calls/{callId}/sfu/renegotiate` | bearer + call membership | `SfuRenegotiateRequest {generation, sessionDescription}` (SDP <= 64 KiB) | `SfuRenegotiateResponse {ok, generation}` | served (C3, ADR-398) |
| `POST /api/v1/calls/{callId}/sfu/unsubscribe` | bearer + call membership | `SfuUnsubscribeRequest {generation, mids, sessionDescription?, force}` | `SfuUnsubscribeResponse {generation, sessionDescription?, requiresImmediateRenegotiation, tracks}` | served (C3, ADR-398) |
| `POST /api/v1/calls/{callId}/sfu/leave` | bearer + call membership | `SfuLeaveRequest {generation}` | `SfuLeaveResponse {ok, closedTracks}` (closes published tracks and removes participant session state; expired sessions swept after 10 min) | served (C3, ADR-398) |
| `POST /api/v1/device/unenroll` | bearer | none | the device revokes its own certificates and frees its id | served (Phase 2 SERVER-A) |
| `GET /api/v1/directory/me` | bearer | none | the caller's own `MeDto` (`deviceId`, `role`, `departmentId`, `displayName`, `groupIds`, `adminOfDepartments`, `certSerial`, `certExpiresAt`, `nameLocked`) | served (updated ADR-387) |
| `GET /api/v1/directory/sync` | bearer | `since` (or `sinceVersion`), `epoch` (or `directoryEpoch`), `limit` (or `pageSize`), `cursor` optional | `DirectorySyncDto`: synchronisation stream of departments, members with signed `OrgMemberStatement`, tombstones, and active delegation chain for offline organization trust; rate-limited per device to a burst of 60 pages then 1 per second (`429 ERR_RATE_LIMIT`; one 20,000-member full sync is 40 pages) | served (Plan B Phase B1) |
| `GET /api/v1/directory/departments` | bearer | none | list of `DepartmentDto` | served |
| `GET /api/v1/directory/groups` | bearer | none (device and department come from the bearer's principal) | list of `GroupDto` | served |
| `GET /api/v1/directory/members` | bearer | `departmentId`, `groupId`, or `deviceId` query | list of `MemberDto`; with `groupId` the members of that group (`404` when caller may not see the group or its members; hidden-closed members sharing a hub group get redacted key-only rows per Q2b); with `deviceId` a single-target lookup (`404` on contact refusal unless sharing a hub group, returning 1 redacted key-only `MemberDto`) | served (updated ADR-386) |
| `POST /api/v1/groups/join-request` | bearer | `JoinRequestBody {groupId, message}` | `JoinResponse {status JOINED, PENDING or REJECTED, ...}`. A group that does not exist, is HIDDEN or is outside the caller's scope answers one constant sentence (`This group is not available to join.`), so the call is not an oracle for group ids (REV-06) | served |
| `GET /api/v1/groups/join-requests` | bearer (group admin) | `groupId` query | list of `JoinRequestDto` | served (Phase 2 SERVER-A) |
| `POST /api/v1/groups/join-requests/decision` | bearer (group admin) | `JoinDecisionBody {requestId, approve, reason}` | `JoinResponse {status JOINED on approve, REJECTED on refuse, groupId, name, requestId, reason}` (ADR-124; it used to be `OkResponse`) | served |
| `PUT /api/v1/device/sealing-key` | bearer (the device itself) | `SealingKeyRequest {sealingPublicKey, signature}`: Base64 P-256 SPKI and the Base64 DER ECDSA signature of the device identity key over `HubAuth.sealingKeyBindingBytes(deviceId, spkiBytes)` | `OkResponse`. `400 ERR_BAD_REQUEST` for a malformed or non-P-256 key or a signature that is not this device's; `403 ERR_FORBIDDEN` when the device is not ACTIVE; `409 ERR_CONFLICT` for a key this device already retired; `429 ERR_RATE_LIMIT` (burst 5, then 1 per 30 s per device); `413 ERR_TOO_LARGE` over 64 KiB. Unchanged republish is `200`; a different key rotates (audited) | served (ADR-124) |
| `DELETE /api/v1/device/sealing-key` | bearer (the device itself) | none | `OkResponse`; the key is also removed when the device is revoked, unenrolled or deleted | served (ADR-124) |
| `PUT /api/v1/device/name` | bearer (the device itself; target `deviceId` comes strictly from the authenticated principal) | `DeviceNameRequest {name}` | `200` `DeviceNameResponse {name, locked}` (cleaned stored name; identical cleaned name is a no-op with zero directory version bump and zero audit entry); `400 ERR_BAD_REQUEST` on undecodable body or empty-after-`HubNames.clean`; `403 ERR_FORBIDDEN` when device is not `ACTIVE`; `409` `DeviceNameResponse {name: currentName, locked: true}` when admin-locked (`name_locked_by_admin = 1`); `429 ERR_RATE_LIMIT` + `Retry-After` (burst 10, 10/min per device); `413 ERR_TOO_LARGE` over 64 KiB | served (ADR-387) |
| `POST /api/v1/departments` | bearer (organisation admin) | `CreateDepartmentBody {id, name, adminDeviceIds}` | `201` `DepartmentDto`; `400 ERR_BAD_REQUEST` for an invalid id; audited as `directory.department.create` | served (REV docs round) |
| `POST /api/v1/groups` | bearer (organisation or department admin) | `CreateGroupBody {id, name, departmentId, visibility, joinMode, adminDeviceIds}` | `201` `GroupDto`; `400` for an invalid id, visibility or join mode; `403` outside the caller's scope | served |
| `PUT /api/v1/groups/{id}` | bearer (group admin) | `UpdateGroupBody {name?, visibility?, joinMode?, revokeJoinLinks?, revokeLinkId?}` | `GroupDto`; a group the caller may not see answers `404` exactly like a missing one, and `revokeLinkId` must belong to `{id}` (otherwise `404` with no changes) | served |
| `DELETE /api/v1/groups/{id}` | bearer (group admin) | none | `OkResponse`; same `404` rule | served |
| `POST /api/v1/groups/create-with-members` | bearer (organisation or department admin) | `CreateGroupWithMembersBody {id, name, departmentId, memberDeviceIds}` | `201` with `GroupDto` after the full initial roster is persisted. An identical retry with the same id and creator returns the existing group. Invalid roster creation makes no group, and a conflicting retry returns `409`. | served |
| `POST /api/v1/groups/join-links` | bearer (group manager) | `CreateGroupJoinLinkBody {groupId, maxUses?}`; `maxUses`, if supplied, is positive | `201` with `GroupJoinLinkToken {token}` for a listed group that supports self-service joining. | served |
| `POST /api/v1/groups/join-links/resolve` | bearer | `GroupJoinLinkToken {token}` | `200` with `GroupJoinLinkTarget {groupId, name}` for a valid token and a visible group. Caller-specific group visibility is verified before consuming a limited use, so denied resolutions answer `404` and preserve the link's remaining uses. Joining still uses `/groups/join-request`. | served |
| `POST /api/v1/groups/members` | bearer (group admin) | `GroupMemberBody {groupId, deviceId, add}` (`add` false removes) | `GroupDto`; audited `directory.group.member.add` / `.remove` | served |

#### Directory privacy v1 (Plan A2, option C, ADR-137; owner D2 + D9)

Names, departments and online dots are org-visible by default; an admin can mark
a department **hidden**. Hidden hides listing only: directory lists, searches,
counts, cursors, group browse lists, member lists, keys and presence never reveal
a hidden department's rows to outsiders. Since `ADR-386` (Phase 4A, D7), hidden
departments are also default-closed to cross-department 1:1 Hub contact (`externalContact = false`):
outsiders can reach a hidden-department member through the Hub only once an org admin
or that department's head enables `externalContact`, except for shared Hub-linked groups
(Q2b) and direct paired LAN sessions (Q2a).
Devices on the same Wi-Fi still see each other's device names through local
discovery. The hub operator and org admins see everything.

| Method and path | Auth | Request | Response | State |
|---|---|---|---|---|
| `GET /api/v1/directory/people?cursor=&limit=&q=&departmentId=` | bearer | `q` max 64 chars (min 2 when non-empty), `limit` default 100 max 500 (clamped), `cursor` opaque Base64url | `PeoplePageDto {people: PersonDto[deviceId, displayName, departmentId, departmentName, role, online?], nextCursor?}` — NO keys; ordered by `(displayNameFolded, deviceId)`; rate limit 30/min/device (`429`); invalid cursor/limit/q is `400`; the cursor is applied before the page is cut (DIR-01, ADR-222), so following `nextCursor` visits every listable person once; a full page of 500 is about 75 KiB, so clients read it with the 2 MiB directory bound (`MAX_DIRECTORY_SYNC_BODY_BYTES`), not the 64 KiB ordinary REST bound | served (A2) |
| `GET /api/v1/directory/people/{deviceId}` | bearer | known id | `PersonDto`; enforces `ContactPolicy.mayContact` (D7): hidden-department members with `externalContact = false` return `404 ERR_NOT_FOUND` (identical to missing); when `externalContact = true` (or same department / org admin), resolves with blanked `departmentId`/`departmentName` for outsiders; miss bursts (≥10/min) are `429` + audit | served (A2, updated ADR-386) |
| `GET /api/v1/directory/departments` (changed) | bearer | none | every `DepartmentDto` the caller `canSeeDepartment` (org-wide for non-hidden); counts are `0` for hidden departments to outsiders (wire keeps non-null Ints so old clients work); `hidden` ships (old clients ignore it) | served (A2 changed) |
| `GET /api/v1/directory/members` (kept, superset) | bearer | `departmentId`, `groupId`, or `deviceId` | old scoping unchanged for old clients, plus any non-hidden `departmentId` is listable; `?deviceId=` single-target lookup answers `404` on `ContactPolicy` refusal unless caller and target share a hub-linked group (Q2b / `ERROR-1096`), in which case it returns a 1-element list with ONLY `deviceId`, `subjectPublicKey`, `sealingPublicKey`, `sealingSignature` (`departmentId=""`, `displayName=""`, `role="MEMBER"`, `online=false`); `?groupId=` applies the same key-only redaction to hidden-closed group mates; presence blanked (`false`) for hidden outsiders | served (A2, updated ADR-386) |
| `GET /api/v1/directory/groups` (changed) | bearer | none | `listVisibleGroups` AND the hidden-department filter (`canSeeGroup`) | served (A2 changed) |
| Plan B sync `/directory/sync` (changed) | bearer | unchanged | member rows use `canListMember` (hidden never delivered to outsiders); `DepartmentSyncDto.hidden` now carries the flag; every `hidden` change bumps `directoryEpoch` (full resync) | served (A2 changed) |

**Client presence (ADR-139).** An enrolled client polls the people listing
(`GET /api/v1/directory/people`, every 15 s, at most 4 pages of 500) and reads
`PersonDto.online` to learn which colleagues the hub currently holds a live
relay session for. This is the **only** presence source when two devices are not
on one LAN, so a colleague with a live relay session is shown as Online **with
the relay named as its transport** (`FlashNetworkTransport.Relay`; the Hub tab
shows `HUB`). A round that fails, or a hub too old for `/directory/people`
(`404`), means "learned nothing" — never "nobody is online" — and the client
keeps its previous answer. `online` is omitted or `false` for a
presence-hidden member, and the client then claims nothing for that person. The
server originates no presence meta, so nothing is announced by clients.

**Note.** `/api/v1/directory/members` requires a non-blank scope: a blank
`departmentId` with no `groupId` is `400 ERR_BAD_REQUEST`
(`MESSAGE_NEEDS_SCOPE`), so it can never stand in for the org-wide listing.

### Announcements API (Plan A3, ADR-138)

**Honesty Notice (ADR-138):**
Announcements are stored and broadcast in **plain text** on the hub. Hub administrators can read all announcements. Encryption is NEVER claimed in code, UI strings, or documentation.

**Scoping and Hidden Departments:**
- `scope`: `"org"` (organization-wide) or `"department"`.
- Org administrators can post organization-wide announcements or to any department.
- Department heads can post ONLY to their assigned department.
- Hidden departments (Plan A2): announcements belonging to a hidden department are NEVER delivered to outsiders in feeds, search queries, or direct ID lookups.

**Limits & Optimistic Concurrency:**
- Title: max 120 Unicode code points (sanitised via `AnnouncementText`).
- Body: max 4000 Unicode code points (sanitised via `AnnouncementText`).
- Pins: max 3 pinned announcements per scope. Exceeding 3 returns `409 ERR_PIN_LIMIT`.
- Concurrency: Updates specify `expectedSeq`. A mismatch returns `409 ERR_CONFLICT`.
- WebSocket push: When an announcement is created, updated, deleted, or pinned, the hub broadcasts an `AnnouncementEvent` frame to active relay sessions advertising the `ann1` feature (filtered by department scoping).

| Method and path | Auth | Request | Response | State |
|---|---|---|---|---|
| `GET /api/v1/announcements?since=&epoch=&q=&scope=&departmentId=&before=&limit=` | bearer | `since` seq for delta sync (tombstones returned) plus optional `epoch` so post-empty `since=0` checks receive delta instead of full resync, or `q` search query (max 64 chars), or filters | `AnnouncementFeedDto` (if `since`) or `AnnouncementSearchResponseDto` | served (A3) |
| `GET /api/v1/announcements/{id}` | bearer | announcement ID | `AnnouncementItemDto` (404 if deleted or caller lacks access) | served (A3) |
| `POST /api/v1/announcements` | bearer | `PostAnnouncementRequestDto` | `201 Created` with `AnnouncementItemDto` | served (A3) |
| `PUT /api/v1/announcements/{id}` | bearer | `UpdateAnnouncementRequestDto` (expiry is tri-state, see below) | `AnnouncementItemDto` (409 if `expectedSeq` mismatch; 400 if `expiresAtMs` and `clearExpiry` are both set) | served (A3) |
| `DELETE /api/v1/announcements/{id}` | bearer | announcement ID | `AnnouncementItemDto` tombstone (soft deleted, seq incremented) | served (A3) |
| `POST /api/v1/announcements/{id}/pin` | bearer | announcement ID | `AnnouncementItemDto` (409 `ERR_PIN_LIMIT` if already 3 pinned) | served (A3) |
| `POST /api/v1/announcements/{id}/unpin` | bearer | announcement ID | `AnnouncementItemDto` | served (A3) |

**Announcement expiry on edit (ANN-02, ADR-222).** `UpdateAnnouncementRequestDto` carries `expiresAtMs` and `clearExpiry` (default false). `expiresAtMs` set: the expiry becomes that value. `expiresAtMs` absent or null and `clearExpiry` false: the stored expiry is KEPT (an edit is a new text, not a new lifetime; the wire cannot tell absent from null because `explicitNulls = false`). `expiresAtMs` absent or null and `clearExpiry` true: the expiry is removed. Both set: `400`. Create (`PostAnnouncementRequestDto.expiresAtMs`) is unchanged. An older client that sends only `null` now keeps the expiry, which is the safe direction.

Keys (D9, `DIRECTORY_KEYS_ORG_WIDE=true`): identity + sealing keys are org-visible
for non-hidden departments and never for hidden ones to outsiders (delivered only
to members/admins of that department, through the lookup by known id, and in the
Plan B Layer 2 handshake). Compatibility: old client + new hub keeps working
(old routes answer as before for the own department; new `hidden` field ignored);
new client + old hub gets `404` on `/directory/people*` and shows "Your company
server is out of date. Some people may not be listed."

Since Phase 2 SERVER-A (SEC-03, ADR-111) EVERY `/api/v1` route except `enroll`, `enroll/renew`, `auth/challenge`, `auth/verify`, `hub` and `revocations` needs a
bearer (`HubApiGate`, installed first in the engine; `GET revocations` joined the public list in ADR-124); the principal is the bearer's device and department, a claimed `X-Device-Id` or
`department` is never read, and a missing or unresolvable bearer is `401 ERR_AUTH`. Bodies above 64 KiB are `413 ERR_TOO_LARGE`. The public
endpoints are rate limited per client address (`429 ERR_RATE_LIMIT`); forwarded headers are believed only from `FLASH_TRUSTED_PROXIES`.

Bearer token: 32 random bytes, base64url, opaque to the client; the hub stores only its SHA-256 and the principal; a token lives 15 minutes
and is not renewable (re-run challenge/verify). The token is re-checked against the revocation service on EVERY use, so it dies the moment its
device is revoked (ADR-113). Renewal window: from 24 h before `validTo` to 72 h after (`RenewalPolicy`); the new
certificate has a new serial, so the revocation of the old serial does not revoke the new one unless the device id is revoked.

### Error codes (`HubErrorCodes`)

| Code | Used for | Terminal for the client |
|---|---|---|
| `ERR_AUTH` | handshake or bearer failed (bad signature, wrong root, malformed chain, unknown token) | no, may retry after fixing |
| `ERR_REVOKED` | certificate or its delegation is revoked | yes |
| `ERR_EXPIRED` | certificate not yet valid or expired | no: renew, then retry |
| `ERR_RATE_LIMIT` | too many requests or rejected frames | no: back off |
| `ERR_TOO_LARGE` | frame, payload or body above the limit | no |
| `ERR_PROTOCOL` | malformed frame, frame out of order, unknown handshake state | no |
| `ERR_UNSUPPORTED_VERSION` | `v` is not 2 | yes |
| `ERR_HANDSHAKE_TIMEOUT` | no HELLO within 10 s | no |
| `ERR_NOT_MEMBER` | not a member of the group addressed | no |
| `ERR_UNKNOWN_RECIPIENT` | recipient id is not enrolled | no |
| `ERR_QUOTA_EXCEEDED` | mailbox or device quota full | no |
| `ERR_ROLE_NOT_ALLOWED` | enrolment: the hub's delegation lacks the `enrol:<role>` scope of the invite (HTTP 403, ERROR-400) | no |
| `ERR_FORBIDDEN` | authenticated but not allowed | no |
| `ERR_NOT_FOUND`, `ERR_CONFLICT`, `ERR_BAD_REQUEST` | REST resource or request problems | no |
| `ERR_INTERNAL` | hub fault; the message is a fixed sentence, details only in the hub's log | no |

Invite refusals on `POST /api/v1/enroll` (ADR-124, ERROR-330): an expired invite is `410 ERR_EXPIRED`, a used-up or revoked-after-use invite is `409 ERR_CONFLICT`, a full device quota is `429 ERR_QUOTA_EXCEEDED`, any other invalid request `400 ERR_BAD_REQUEST`, a forbidden one `403 ERR_FORBIDDEN`; the client maps them to `INVITE_EXPIRED`, `INVITE_USED`, `QUOTA_FULL`. A hub that cannot sign at all (its delegation is missing, revoked, expired or badly signed) answers `503 ERR_INTERNAL`, which the client maps to `HUB_ERROR`. Before ERROR-1136 it answered `409 ERR_CONFLICT`, so every fresh link read "already used". The same applies to `POST /api/v1/enroll/renew`.

HTTP mapping used by the hub (`statusFor`; `ERR_EXPIRED` is 410 on `POST /api/v1/enroll` and 401 elsewhere): `ERR_AUTH`/`ERR_EXPIRED` 401, `ERR_REVOKED`/`ERR_FORBIDDEN`/`ERR_NOT_MEMBER` 403,
`ERR_NOT_FOUND`/`ERR_UNKNOWN_RECIPIENT` 404, `ERR_CONFLICT` 409, `ERR_TOO_LARGE` 413, `ERR_RATE_LIMIT`/`ERR_QUOTA_EXCEEDED` 429,
`ERR_BAD_REQUEST`/`ERR_PROTOCOL`/`ERR_UNSUPPORTED_VERSION` 400, `ERR_INTERNAL` 500.

### Enrolment invite link

New Hub invites use `https://<issuing-hub>/invite/enroll#<base64url>`. Local group invites use
`https://<configured-flash-link-host>/invite/group#<base64url>`. The fragment is the unpadded base64url
encoding of the complete legacy invite as UTF-8. It is read by the app or the browser fallback and
never participates in the HTTP request. The fallback serves static content and passes the original invite
to the app after a user gesture. See [invite deployment and verification](deploy/INVITE-LINKS.md).

`flash://enroll?server=<percent-encoded URL>&token=<percent-encoded>&root=<percent-encoded upper-case hex SHA-256 of the root key>`.
There is one parser (`EnrollmentInvite.parseOrNull`) used by Android, desktop and the chat UI; it never throws. A client refuses an invite
whose `root` is blank (it would pin nothing), and, from Phase 3, an invite whose `server` is cleartext `http://` unless the user confirms.

### Hub administration: JSON admin API, CLI and configuration (ADR-111, ADR-113, ADR-114, ADR-115; Phase 2 SERVER-A, 2026-10-13)

The admin API is for the management listener (`FLASH_ADMIN_PORT`, default 8444, bound to `FLASH_ADMIN_HOST`, default `127.0.0.1`); `/admin` answers
404 on the public port unless `FLASH_ADMIN_ON_PUBLIC_PORT=true`. All paths are under `/admin/api/v1`. Authentication is the admin session cookie
(`__Host-flash_admin_session` over TLS, `flash_admin_session` Path=/admin only in insecure mode; Secure, HttpOnly, SameSite=Strict). Every POST, PUT and
DELETE needs the header `X-CSRF-Token` equal to the session's token (returned by `login` and `session`) and a same-origin `Origin` / `Sec-Fetch-Site`.
Errors are `{"code": "...", "message": "<fixed sentence>", "correlationId": "..."}` (codes: `ERR_AUTH`, `ERR_CSRF`, `ERR_STEP_UP` plus the shared `HubErrorCodes`: `ERR_FORBIDDEN`,
`ERR_NOT_FOUND`, `ERR_BAD_REQUEST`, `ERR_RATE_LIMIT`, `ERR_TOO_LARGE`, `ERR_INTERNAL`). Bodies are at most 64 KiB.

| Area | Paths (relative to `/admin/api/v1`) | Notes |
|---|---|---|
| Setup and session | `GET setup/status`, `POST setup/begin`, `POST setup/complete`, `POST login`, `POST logout`, `GET session` | setup needs the setup token (file `<data>/setup-token.txt`) and a confirmed TOTP code; login is username + password + TOTP or a recovery code; attempts are reserved before verification |
| Overview | `GET overview` | device counts and online devices, delegation status and days left, revocation version, mailbox figures |
| Devices | `GET devices`, `GET devices/{id}`, `PUT devices/{id}` (rename, move to a department), `POST devices/{id}/unlock-name`, `POST devices/{id}/replace`, `POST devices/{id}/revoke`, `POST devices/{id}/unrevoke` | `DeviceDto` includes `nameLocked: Boolean = false` (`name_locked_by_admin`); `PUT devices/{id}` renames via `DeviceNameService(..., ADMIN)` (updating `dir_members.display_name`, bumping directory version, updating `hub_devices.name`, and setting `nameLocked = true`, rejecting invalid names with `400`); `POST devices/{id}/unlock-name` (`OWN` department scope, audited `device.name.unlock`) clears `nameLocked` without changing the name; revoke and unrevoke need step-up; `replace` (`DeviceReplaceBody {department?, role?, allowedGroups, autoJoinGroups, reason?, ttlMinutes?, note?}` -> `DeviceReplaceResultDto {oldDevice, invite}`) requires step-up `device.replace`, checks quota `remainingQuotaAssumingRevoked`, enforces org/dept scope and org-admin-only rules for admin/approver/signer/linked devices, revokes the old binding/bearer/directory entry, clears admin bindings on the old device, and mints a one-use replacement invite; revoke also kills the bearer, removes the directory entry and kicks the socket |
| Invites | `GET invites`, `POST invites`, `POST invites/bulk`, `POST invites/{id}/revoke` | real `EnrollmentService` registry; state `ACTIVE`, `USED`, `EXPIRED`, `REVOKED`; a non-member role needs step-up; the response carries the share link and its QR as one SVG path |
| Revocations | `GET revocations`, `POST revocations/serial`, `POST revocations/install` | the signed list state and entries; revoking a bare serial needs step-up; `install` takes a root-signed list from `keytool revoke` (step-up `revocation.install`, REV-04) |
| Delegation | `GET delegation`, `POST delegation/reload`, `POST delegation` | install takes a delegation certificate, accepted only under the pinned root, for this hub's key, with a higher serial; both need step-up |
| Settings | `GET settings`, `PUT settings` | a change needs step-up |
| Step-up | `POST stepup/challenge`, `POST stepup/verify` | challenge bound to (admin, action, target); the admin's enrolled device signs `HubStepUp.proofBytes`; a verified challenge is used once as the header `X-Step-Up: <challengeId>` within 5 minutes |
| Directory | `GET/POST departments`, `PUT/DELETE departments/{id}`, `GET/POST groups`, `PUT/DELETE groups/{id}`, `POST groups/{id}/members`, `DELETE groups/{id}/members/{deviceId}`, `GET join-requests`, `POST join-requests/{id}/approve`, `POST join-requests/{id}/reject` | `DepartmentBody` and `AdminDepartmentDto` include `externalContact: Boolean = false` (Migration 6); `PUT departments/{id}` accepts `externalContact`-only updates from `DEPT_HEAD` of `{id}` (other heads, other fields, or `{}` get `403 ERR_FORBIDDEN`) and org admins, audited as `directory.department.external_contact` (`department`, `old`, `new`, `actor`); other department/group admin actions act only inside the caller's department |
| Admins | `GET/POST admins`, `POST admins/{name}/password`, `POST admins/{name}/disable`, `POST admins/{name}/enable`, `POST admins/me/password`, `POST admins/me/recovery-codes`, `POST admins/me/device` | create, reset and disable need step-up; `me/device` binds the admin to an enrolled device for step-up |
| Announcements | `GET/POST announcements`, `GET/PUT/DELETE announcements/{id}`, `POST announcements/{id}/pin`, `POST announcements/{id}/unpin`, `POST announcements/preview` | Plaintext broadcast messages (ADR-138). Org admins act org-wide or per-department; department heads act only inside their department. Preview calculates length and extracted links. |
| Sessions | `GET sessions`, `POST sessions/{id}/revoke` | |
| Audit | `GET audit`, `GET audit/head`, `GET audit/verify`, `GET audit/export` (CSV) | signed hash chain |

**Console additions (Phase 3 UI, ADR-125, 2026-10-13).** The static admin console (`docs/ui/hub-admin-console.md`) needed these, all under the rules above (cookie, CSRF, rate limits):

| Path | Notes |
|---|---|
| `POST admins/me/console-key` | body `{spki, proof, totp}`: registers THIS browser's WebCrypto ECDSA P-256 key as the administrator's step-up signer. `proof` is the signature over `flash-console-key-v1\n<username>\n<spki base64>`; a fresh authenticator code is required. The key id is `console-` + the first 16 hex digits of SHA-256 over the `spki` string. One key per administrator; an older one is dropped. Audited as `admin.consolekey.enrol` |
| `POST setup/complete` | takes an optional `consoleKey {spki, proof}`; a bad proof answers 400 without burning the setup token |
| `POST admins/{name}/totp-reset` | step-up `admin.create` with target `totp:<name>`; answers new secret, `qrSvg` and ten recovery codes, ends the target's sessions |
| `GET metrics` | the figures of `/metrics` for the console (session cookie instead of the management token) |
| `GET audit?order=desc` | newest first; filters `action` (prefix), `actor`, `text`, `from`, `to`, `limit`, `offset` |
| `POST join-requests/{id}/reject` | optional body `{"reason": "..."}`; kept in the audit trail only (the requester is not told the reason) |

Step-up signatures: `stepup/verify` accepts the signature as DER (devices) or as 64-byte `r||s` (browsers; WebCrypto produces this form); the hub converts it (`ConsoleKeys`) and verifies the same bytes. Response fields added: `SessionDto.sessionId` and `serverTimeMs`, `DelegationDto.hubPublicKey`, `qrSvg` (one path, drawn by the hub) on `SetupBeginDto` and `AdminCredentialsDto`.

Static routes (no cookie needed). Every response under `/admin`, `/enroll` and `/enroll-assets/` carries: CSP `default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, COOP and CORP `same-origin`, a restrictive Permissions-Policy and `X-Frame-Options: DENY`. `GET /admin/` is the shell (`no-store`); `GET /admin/ui/*` are assets (`no-cache` plus ETag, 304 honoured); `GET /enroll-assets/*` are the invite landing page's own script and style. The old `/admin/login`, `/admin/setup`, `/admin/dashboard`, `/admin/departments`, `/admin/groups`, `/admin/invites` and `/admin/audit` pages answer 302 to the matching console route. When the listener policy closes `/admin` (public port without `FLASH_ADMIN_ON_PUBLIC_PORT`), all console routes answer 404.

Step-up actions (the `action` of a challenge): `device.revoke`, `device.unrevoke`, `device.move`, `device.replace`, `delegation.install`, `delegation.reload`, `admin.create`,
`admin.disable`, `admin.signer.replace`, `approver.change`, `settings.change`, `revocation.install`, `recovery.regenerate`.

**Command line** (`server <command>`, the launcher of `:server:installDist` or `java -jar`): `serve` (default); `keytool init-root --out DIR
[--no-passphrase]`; `keytool issue-delegation --root-key FILE --server-pub FILE_OR_BASE64 --scopes enrol:member,enrol:dept_admin,revoke:member [--max-devices N]
[--valid-days N] [--serial N] [--out FILE]`; `keytool revoke --root-key FILE --delegation-serial N[,N] [--serial N,..] [--device-id a,..] [--base current.json] [--version N] [--out revocations.signed]`; `keytool rotate`; `healthcheck` (exit 0 only when the hub's own `/health` answers 200); `admin-recovery
--username NAME` (console only, prints a new password, authenticator secret and recovery codes once). Exit codes: 0 ok, 1 refused to start or
failed, 2 bad configuration or usage. `FLASH_ROOT_PASSPHRASE` supplies the keytool pass-phrase non-interactively.

**Configuration.** See the [operator configuration reference](deploy/HUB-SERVER-DEPLOYMENT.md#6-configuration-reference)
for environment variables, CLI flags and accepted values.

| Variable | Default | Meaning |
|---|---|---|
| `FLASH_PORT` / `FLASH_HOST` | 8443 / 0.0.0.0 | public listener (relay, REST, enrol, `/health`) |
| `FLASH_ADMIN_PORT` / `FLASH_ADMIN_HOST` | 8444 / 127.0.0.1 | management listener (admin console and API) |
| `FLASH_ADMIN_ON_PUBLIC_PORT` | false | also serve `/admin` on the public port (must be true when the two ports are equal) |
| `FLASH_DATA_DIR` | `./data` | database `flash-hub.db`, `data.key`, `join-links.key` / `join-links.prev.key`, `server-identity.pk8/.pub`, `delegation.cert`, `setup-token.txt`, `files/`, `tls/` |
| `FLASH_TLS_MODE` | proxy | `proxy` (plain HTTP behind a TLS proxy), `self` (the hub terminates TLS), `none` (needs `FLASH_ALLOW_INSECURE`) |
| `FLASH_TLS_KEYSTORE`, `FLASH_TLS_KEYSTORE_PASSWORD` | unset | supply a PKCS12 instead of the generated self-signed certificate |
| `FLASH_EXTERNAL_URL` | `https://<lan-ip>:<port>` | address placed in invites and QR codes; must be https unless insecure |
| `FLASH_INVITE_ANDROID_FINGERPRINTS` | empty | comma-separated SHA-256 APK signing certificate fingerprints served in `assetlinks.json` |
| `FLASH_ALLOW_INSECURE` | false | permit `tls none`, an `http://` external URL and `--dev-embedded-root`; loud in the log |
| `FLASH_DEV_EMBEDDED_ROOT` / `--dev-embedded-root` | false | DEVELOPMENT ONLY: the hub keeps its own root key |
| `FLASH_DELEGATION_FILE` | `<data>/delegation.cert` | the root-signed delegation |
| `FLASH_ROOT_FINGERPRINT` | adopted at the first delegation | 64 hex digits: pin the organisation root |
| `FLASH_REQUIRE_ROOT_PIN` | false (the Docker image sets true) | refuse the first delegation unless `FLASH_ROOT_FINGERPRINT` is set (no trust on first use) |
| `FLASH_TRUSTED_PROXIES` | none | comma-separated CIDRs or addresses whose `X-Forwarded-*` headers are believed |
| `FLASH_SETUP_TOKEN` | generated file | explicit one-time setup token (at least 16 characters) |
| `FLASH_MANAGEMENT_TOKEN` | none | bearer token for `/health/detail` and `/metrics` (otherwise only a direct loopback caller, no proxy headers) |
| `FLASH_HUB_NAME`, `FLASH_DEVICE_QUOTA` | `Flash Hub`, from the delegation | name shown to devices; device cap (never above the delegation's) |
| `FLASH_DEVICE_CERT_VALIDITY_DAYS`, `FLASH_RENEW_EARLY_DAYS`, `FLASH_RENEW_GRACE_DAYS` | 30, derived, derived | device certificate lifetime (1..365); optional fixed renewal window before expiry and grace after it |
| `FLASH_CHALLENGE_TIMEOUT_MS`, `FLASH_MAILBOX_TTL_DAYS` | 60000, 7 | challenge lifetime; mailbox TTL |
| `FLASH_STUN_URLS`, `FLASH_TURN_URLS` | empty | comma-separated `stun:`/`stuns:` and `turn:`/`turns:` URLs advertised by `/api/v1/calls/ice-config` |
| `FLASH_TURN_SECRET` | unset | shared HMAC-SHA1 secret (`coturn` `use-auth-secret`) for ephemeral TURN credentials |
| `FLASH_CALL_ICE_TTL_SECONDS` | `3600` | lifetime of minted ICE credentials (`60..86400` seconds); with Cloudflare the hub clamps it to `600..86400` and answers the remaining lifetime of a cached issue |
| `FLASH_TURN_PROVIDER` | unset (`coturn` when `FLASH_TURN_SECRET` is set, otherwise none) | `coturn`, `cloudflare` or `none` (Stream C, ADR-398; written 2026-12-11 without a build). A master ignores `cloudflare` and uses its account pool |
| `FLASH_CF_TURN_KEY_ID_FILE`, `FLASH_CF_TURN_API_TOKEN_FILE` | unset | files (owner-only permissions, `SecureFiles`) with the Cloudflare TURN key id and its API token; both required with `FLASH_TURN_PROVIDER=cloudflare`, startup refuses otherwise and names the variable |
| `FLASH_CALL_MEDIA_POLICY` | `DIRECT_PREFERRED_RELAY_FALLBACK` | `DIRECT_ONLY`, `DIRECT_PREFERRED_RELAY_FALLBACK`, or `RELAY_ONLY` |
| `FLASH_CF_SFU_APP_ID_FILE`, `FLASH_CF_SFU_APP_SECRET_FILE` | empty | secret files for Cloudflare Realtime SFU (both required together; enables `sfuSupported = true` on `HubInfo` and `HubIceConfigDto` and activates `/api/v1/calls/{callId}/sfu/*`) |
| `FLASH_ALLOW_PERSONAL_HUB_LINK` | `true` | whether clients may link personal/local groups to this Hub |
| `FLASH_GROUP_E2EE_MODE` | `E2EE_REQUIRED` | organisation group encryption mode: `E2EE_REQUIRED` or `HUB_INSPECTABLE` |

### Hub review round REV-01..REV-16 (2026-10-13): contract changes

The full list of routes the hub answers is `docs/protocol-routes.txt`; `RouteTableContractTest` fails when a route is added to the code and not to that file.

- **Client address.** Per-IP limits use the address the hub believes (`ClientAddressResolver`): the socket peer, or the rightmost untrusted `X-Forwarded-For` entry when the peer is in `FLASH_TRUSTED_PROXIES`. IPv6 addresses are limited by their /64 prefix. The relay's per-IP connection cap uses the same address, so a reverse proxy does not make all devices one client (REV-01, REV-02). A hub with `FLASH_TLS_MODE=proxy` and no trusted proxies logs a WARN at start.
- **Canonical paths.** A request path with no single reading (an encoded slash, backslash, `?`, `#`, `%` or NUL, a malformed escape, or a `..` segment) is refused with `400 ERR_BAD_REQUEST` before routing. Repeated slashes and `.` segments are folded, and every response carries the baseline security headers (REV-02).
- **`POST /admin/api/v1/setup/begin`** takes `{token}` (the setup token). `GET setup/status` answers only `{setupOpen}`. At most 16 setups are pending; more are refused with `409` instead of evicting an earlier one (REV-07).
- **Session expiry.** The relay closes a session whose device certificate expired, with `ERR_EXPIRED`, `sessionExpirySkewMs` (60 s) after `notAfter`; the device renews through `POST /api/v1/enroll/renew` and reconnects (REV-05).
- **Delegation revocation.** `keytool revoke` signs a revocation list that revokes delegation serials; `POST /admin/api/v1/revocations/install` (step-up `revocation.install`) installs it; a revoked delegation revokes every certificate it issued, and a hub whose own delegation is revoked refuses to serve (REV-04).
- **Delegation rollback and trust on first use.** The hub persists the highest delegation serial it ever accepted (`delegation.highest-serial`) and refuses an older one after a restart. With `FLASH_REQUIRE_ROOT_PIN=true` the first delegation is refused unless `FLASH_ROOT_FINGERPRINT` is set; otherwise the first delegation is trusted and the hub logs `TRUST ON FIRST USE`. `keytool issue-delegation` takes the highest serial found in its serial file and in `*.cert` files beside the root key, so a lost serial file does not restart the numbering at 1 (REV-16).
- **Mailbox acknowledgement.** `RecvAck {msgId, from?, ids?}`: `from` names the sender of the message being acknowledged. With it the hub deletes only that sender's row; without it only the OLDEST row with that id (two senders may reuse a message id). `ids` optionally specifies a batch of message IDs acknowledged together in a single transaction (OPT-O16-04). `from` and `ids` are additive; an old client keeps working (REV-08).
- **META frames.** A direct `Meta` to a device answers nothing whether the recipient is online, offline or unknown: the sender learns nothing about presence. META is not scoped to a department (the direct `Send` between enrolled devices is not either: a cross-department 1:1 chat must work); this is an owner decision recorded as PARTIAL in the audit (REV-09).
- **Step-up.** `settings.change` binds the new value (`<key>=<value>` is the challenge target). A signer (browser key or bound device) is installed with a fresh authenticator code only while the administrator has none; once one exists, replacing it needs one of the administrator's recovery codes in `code` (else `403 ERR_SIGNER_EXISTS`). New recovery codes (`POST admins/me/recovery-codes`) need step-up `recovery.regenerate` when a signer exists (REV-11, REV-14).
- **Own password.** `POST admins/me/password` is limited per administrator: after repeated wrong current passwords the answer is `429` with `Retry-After`, independent of the sign-in lock (REV-10).
- **Audit chain.** Records written from schema step 2 are hashed length-prefixed (`flash-audit-chain-v2`); older rows verify with the original `a|b|c` form (REV-15).

### Hub round 2026-10-14: hashed revocation list v3, phone approvals (ADR-129, ADR-130, ADR-131)

- **Revocation list v3.** `audience` = `HubClientAuth.rootFingerprintHex(rootPublicKey)` (uppercase hex). `deviceHash(audience, deviceId)` = lower-case hex SHA-256 over `AuthCanonicalWriter("flash-revoked-device-v1").text(audience).text(deviceId)`. Golden: `deviceHash("TEST-AUDIENCE","dev-1")` = `5889627c...68c0` (full value in `HashedRevocationListTest`). `GET /api/v1/revocations` serves v3; `keytool revoke` signs v3; the hub republishes its plain list as v3 at startup. A client that does not know v3 ignores the list.
- **Mailbox at rest.** Not a wire change: `mailbox_envelopes.payload` is sealed with AES-256-GCM (`sealed=1`), AAD `mailbox_envelopes.payload|<len>:origin|<len>:target|<len>:msgId`. See ADR-130.
- **Group membership removal (ADR-358).** The Hub retires that device's undelivered group mailbox rows atomically with directory membership deletion. The recipient cannot replay those rows after rejoining. A row already fetched is checked again before the relay authorises hand-off. The sweep reports `FLASH_QUEUE_STATE state=DROPPED` to an online sender for each retired recipient copy. A previously authorised hand-off can still complete. Direct mailbox rows are unaffected.
- **Admin announcement paging (HR4).** `GET /admin/api/v1/announcements` orders by descending creation timestamp and ID. Send `before=nextBefore` and `beforeId=<last item id>` together to continue across tied timestamps. Timestamp-only requests keep their legacy semantics. The scope and search filters must match the preceding page. The response shape is unchanged.
- **Unreadable mailbox rows (RLY-01, ADR-222).** A sealed row that cannot be opened (the data key was lost or replaced, or the row was moved) is **quarantined**: mailbox migration v4 adds `undeliverable_reason`, the page fetch skips such rows but still fills its `LIMIT` from the rows behind them, so the device's drain continues and delivers the readable rows in the same connection. The hub tells each sender `FLASH_QUEUE_STATE state=DROPPED` (a client shows the message as failed and may resend; a resend of the same id replaces the quarantined row), counts the rows (`flash_mailbox_events_total{event="quarantined"}`, console counter "Stored messages set aside (unreadable)") and logs the recipient by its first 8 characters only. The row is kept until the normal TTL sweep removes it. If the quarantine write itself fails, the session is cut as before and the device drains again on reconnect.
- **Approvals (device bearer).** `GET /api/v1/approvals` -> `[ApprovalDto{challengeId, action, admin, target, nonce, code, expiresAtMs}]` for the calling device (empty when it is nobody's approver). `POST /api/v1/approvals/{challengeId}` body `ApprovalSubmitBody{signature}` (Base64, DER or P1363, at most 256 chars) over `HubStepUp.approvalBytes(challengeId, action, admin, target, nonce)` (domain `flash-hub-approval-v1`) -> `{ok:true}` or 403 `ERR_FORBIDDEN` (expired, already answered, not this device's, not the bound approver). Six-digit code: `HubStepUp.approvalCode(challengeId, nonce)`; golden `("c-1","n0nce")` = `396796`, `("c-2","n0nce")` = `530814`.
- **Console API.** `POST /admin/api/v1/stepup/challenge` now also returns `approvalRequired`, `approvalCode`, `browserKeyRequired` (false for `admin.signer.replace`); `GET /admin/api/v1/stepup/{id}` -> `StepUpStatusDto{verified, approvalRequired, approved, expiresAtMs}` (404 when expired or another admin's); `POST /admin/api/v1/admins/me/approver` `{deviceId, code}` (first phone: fresh TOTP, plus browser step-up `approver.change` when a signer exists; replacing: step-up with the old phone's approval); `POST /admin/api/v1/admins/me/approver/remove` `{code}` (a recovery code). `SessionDto` and `AdminDto` gain `approverDeviceId`. New error codes in challenge creation: `ERR_APPROVER_UNAVAILABLE` (bound phone revoked or no longer an admin device; fail closed), `ERR_NO_APPROVER` (signer replacement needs a bound phone).
- **Actions needing the phone when one is bound:** `delegation.install`, `admin.create`, `admin.signer.replace` (phone only), `approver.change`. Admin schema migration 3 adds `admin_users.approver_device_id`; mailbox migration v3 adds `sealed`.
- The checked route list (`docs/protocol-routes.txt`) has the five new routes.

### Compatibility

Wire v2 is a breaking change from the query-string relay: there is no negotiation. A v2 hub answers a v1 client's upgrade with a CHALLENGE it
cannot answer and closes it on the handshake timeout; a v2 client against a v1 hub never receives a CHALLENGE and times out client-side.
Within v2, members are added but not removed or retyped; receivers ignore unknown members and unknown frame names.


### Hub client behaviour and sealed payloads (ADR-120..123; Phase 2 CLIENT, 2026-10-13)

What a phone or desktop does with the relay wire above. Unit-tested, not device-verified (`HUBC-*` in `docs/testing/TEST-BACKLOG.md`).

- **Enrolment.** The invite must carry the root pin (`rootFingerprint`); an invite without one is refused. A cleartext hub address is refused (a debug switch exists on desktop only: `-Dflash.allowCleartextHub=true`). The hub answers with a credential; the client accepts it only if the answered root's fingerprint equals the pin, the certificate subject is this device id and key, the chain verifies with the shared rules and the validity window holds. Then ONE atomic save of certificate, chain, root, hub URL and hub name.
- **Relay link.** One connection per device. A failure is typed (`RelayFailure`): `REVOKED`, `SERVER_MISMATCH` and `CERT_EXPIRED` are not retried; the others use jittered, capped exponential backoff that resets only after a connection that stayed up. Deliveries reach the collector through a bounded channel; overflow closes the connection and the hub replays unacknowledged deliveries. `FLASH_REVOKED` is believed only when the root-signed revocation list (`GET /api/v1/revocations`) names this certificate. The certificate is renewed through `POST /api/v1/enroll/renew` inside the renewal window.
- **Inbound.** Order is fixed: dedupe by delivery id (LRU 2048) -> sender trust (paired, or directory standing MEMBER; directory unreachable means retry later without acknowledging) -> decode -> the message author must equal the hub-stamped `from` -> durable store -> `RECV_ACK`. A rejected or untrusted delivery is acknowledged so the hub does not replay it for ever.
- **Outbound.** LAN first; the hub path starts after `HUB_FALLBACK_GRACE_MS` (2 s) or at once when LAN fails. The hub is used only for recipients whose directory standing is MEMBER. `FLASH_ACK` / `FLASH_QUEUE_STATE` drive the outbox: `DELIVERED` / `HELD` keep the message SENT (give-up 8 days, `HUB_GIVE_UP_AFTER_MS`; resend 15 min); `UNDELIVERABLE`, `QUOTA`, `REFUSED`, `EXPIRED`, `DROPPED` fail it.
- **Sealed envelope `SEALED_V1`** (ADR-121), used for `payloadJson` of a hub message: `SEALED_V1.<epk>.<nonce>.<ciphertext>.<signature>`, each part Base64. `epk` is a fresh P-256 public key; the key is `HKDF(ECDH(epk, recipient sealing key), info = canon(epk, recipient sealing key))`; the cipher is AES-GCM with AAD = canon(`RELAY_WIRE_VERSION`, sender device id, recipient device id, message id, sentAt). The signature is the sender's identity-key signature over canon(AAD, epk, nonce, ciphertext). A receiver opens it only after the signature verifies. Sealing public keys are published with a binding signature by the device identity key over (deviceId, sealing key). Enrolled Android and desktop hosts publish with `PUT /api/v1/device/sealing-key`. The hub verifies the binding before storing the key, and `GET /api/v1/directory/members` returns `sealingPublicKey` / `sealingSignature` on `MemberDto` to authenticated callers in scope. The client verifies the binding against the member's `subjectPublicKey`. Binding bytes: tag `flash-hub-sealkey-v1`, then the device id, then the raw SPKI bytes (golden vector `SEALING_BINDING_HEX` in `CertGoldenVectorTest`). A rotation publishes a new key. The hub rejects keys already retired for that device.
- **Direct chat key changes.** A verified change holds Hub sends to that peer until the user confirms the comparison code in the chat. Approval is bound to the full pending fingerprint shown by the prompt. The device retains the hold across restarts and makes that peer's held outbox rows due after successful approval.
- **Frame limits.** A WebSocket frame over 256 KiB is closed by the WebSocket layer (close code 1009) with no error frame; a frame under that whose payload is over 64 KiB gets `FLASH_ERROR ERR_TOO_LARGE` and then the close; more than the frame budget (burst 120, 60 per second) per session gets `FLASH_ERROR ERR_RATE_LIMIT` for the excess frames (ADR-124 contract tests).
- **Group encryption policy.** When the mode requires E2EE, the relay refuses readable group frames with `ERR_FORBIDDEN` before fanout or mailbox insertion. It also skips earlier readable group frames when replaying or spilling buffered messages under required mode. A group policy write broadcasts a server-only `FLASH_META` action `GROUP_POLICY_CHANGED`. Android and desktop invalidate the cached policy on receipt, refresh while connected and apply only responses bound to the current enrollment. Without a current policy, clients require encryption and pause Hub use for personal groups. Existing personal links resume if the organization allows them again.
- **Hub group links.** An authenticated manager can issue a 24-hour join link for a visible, self-service Hub group. New tokens are sealed with the Hub's dedicated `join-links.key` and bound to the group's join-link revision. Changing visibility or join mode or revoking all links invalidates that revision. Current tokens can also expire, be individually revoked or exhaust their optional use limit. The receiving app resolves the token against its enrolled Hub and runs that group's ordinary join or approval flow. The server can still read legacy tokens through its configured fallback keys.
- **Group join.** `POST /api/v1/groups/join-request` answers `JOINED`, `PENDING` or `REJECTED`; a repeated request answers `PENDING` until decided; after an admin REJECTED the request, the NEXT request from that device answers `REJECTED` once (status `REJECTED_SEEN` in the hub) and a request after that starts a new `PENDING` row (ADR-124, ERROR-332). Admins list with `GET /api/v1/groups/join-requests` and decide with `POST /api/v1/groups/join-requests/decision`. The client polls pending joins every 60 s.
- **Unenrol.** `POST /api/v1/device/unenroll` with the bearer (`404` counts as already done); when the hub cannot be reached the intention is stored and retried.
- **A hub under a base path (M2, 2026-12-08).** A hub may be published at `https://<master>/o/<slug>` behind a proxy that strips
  `/o/<slug>`. Its routes stay at the root inside the hub, and nothing changes on the wire.
  - The path is part of the hub's identity. `HubUrlPolicy.sameHub` requires the same host, effective port **and** path, compared
    case-sensitively after a trailing `/` and a trailing `/flash-relay` segment are removed. A credential for `/o/acme` is refused
    for `/o/beta` before any request: REST, announcements, files and the reuse of a half-done file transfer.
  - The REST base is the hub URL with its path (`https://m/o/acme` + `/api/v1/...`). The relay URL is `wss://m/o/acme/flash-relay`.
    Only a whole last `flash-relay` segment counts as already being a relay URL, so the server refuses a `flash-relay` segment in
    `FLASH_PUBLIC_BASE_PATH`.
  - Invite links stay at the master root: `https://<master>/invite/enroll#…` and `https://<master>/invite/group#…`. An enrol
    invite carries the full hub URL, slug included, inside the fragment's `server=`. A hub group link names no hub: the app
    resolves it against its own enrolled hub. A link from another organisation on the same master therefore fails as "not found".
  - The server side (console under `/o/<slug>/console`, cookies and redirects) is in `docs/deploy/HUB-SERVER-DEPLOYMENT.md`
    (`FLASH_PUBLIC_BASE_PATH`, `FLASH_CONSOLE_BASE_PATH`) and `docs/security.md` "One browser origin for every tenant console".

## The master front door and the master console (M3, ADR-401, 2026-12-08)

A master (MASTER-MULTITENANT-PLAN §7) runs many organisations' hubs in one process. Devices see nothing new on the wire: an
organisation is an ordinary hub under a base path (see "A hub under a base path" above), so its devices use the hub REST
contract and relay wire v2 unchanged. Built in M3 and host-tested; not deployed.

- **Front door** (the master's public listener; a TLS terminator sits in front of it):
  - `GET /health` answers `{"status":"ok"}` for the master itself. The invite and App Link routes stay at the root (§6.2).
  - `/o/<slug>/...` (slug `^[a-z0-9-]{3,32}$`) is forwarded to that organisation's hub with the prefix stripped:
    `/o/<slug>/console/...` to the hub's console at `/admin/...`, the relay WebSocket `/o/<slug>/flash-relay` joined to the
    hub's frame by frame, everything else to the hub's public port. The front door sets `X-Forwarded-For`, `-Proto`,
    `-Host` and `-Prefix` itself and drops any the client sent.
  - `GET /console` is the page "Sign in to your organisation console" with one email field (M6, §10.3); `POST /console`
    (`application/x-www-form-urlencoded`, `email=`) answers `303` with `Location: <public>/o/<slug>/console/#/login?email=<address>`
    for an address in the master's console-email index whose organisation is active or suspended, and otherwise the page again
    with "We don't have a console account for that email. Ask your Flash contact for a setup link." (or the `email_invalid`
    sentence). It takes 10 lookups a minute per client address (`429`, `Retry-After`), and a form whose `Origin` or
    `Sec-Fetch-Site` names another site answers `403`. Deviation from §10.3: the target is the console's hash route
    `#/login?email=`, because the console is a single page.
  - Under a prefix, `/admin...`, `/metrics` and `/health/detail` answer `404`, as does any path outside these.
  - An unknown or not yet active organisation answers `404`; a suspended one `403 ERR_FORBIDDEN` "This organisation is
    suspended."; one whose hub is not running `503 ERR_UNAVAILABLE` "This organisation is temporarily unavailable."
    `ERR_UNAVAILABLE` is new in `HubErrorCodes` with M3; older clients show it as a generic server error.
- **Master console** (its own loopback listener, never through the front door). Routes: `docs/master-routes.txt`, kept equal
  to the code by `MasterConsoleWebTest`. Under `/master/api/v1`, JSON through `HubRestCodec`:
  - `POST /session` `{username, password, code}` → `{username, csrf, expiresAtMs}` and the `__Host-flash_master` cookie; `GET /session`
    gives a new CSRF token (a reloaded page needs one, the stored token is a hash); `DELETE /session` signs out.
  - `GET /orgs` lists organisations with status, device count and listing state. `POST /orgs` `{displayName, slug, maxDevices,
    adminEmail}` (M6) answers `201 {org, firstAdmin: {email, link, expiresAtMs, mailSent}}`: the first administrator's 72-hour
    setup link, shown once and, with mail on, also sent as `admin_welcome`. `400 {code, field, message}` names a refused field
    (`name`, `slug`, `maxDevices`, `adminEmail`; an address another organisation's console uses is "That email already has a
    console account in Flash."), and `409 {code, org, step, message}` the step at which setting up stopped. A Retry that runs
    step `ADMIN` again issues a fresh link and voids the older one. `GET /orgs/{id}` is the detail with the delegation and the
    administrators (`email`, `lastLoginMs`, M6); `firstAdminNeeded` is true while a running active organisation has none.
  - Administrators (M6, §7.7), each `200 {link?: {email, link, expiresAtMs, mailSent}}`, `404` for an unknown username, `503`
    while the hub is not running, `400` for a malformed address and `409 {message}` for a refusal:
    - `POST /orgs/{id}/first-admin` `{email}`: only while the organisation is active and has no administrator ("{org} already
      has an administrator."); returns the setup link.
    - `POST /orgs/{id}/admins/{username}/reset`: a 60-minute reset link, mailed as `password_reset` and returned.
    - `POST /orgs/{id}/admins/{username}/email` `{email}`: moves the sign-in email and ends that administrator's sessions;
      `email_changed_old` and `email_changed_new` are mailed. The new address is held in the master's index first.
    - `POST /orgs/{id}/admins/{username}/remove-totp`: authenticator codes off; `totp_removed` is mailed.
  - `POST /orgs/{id}/retry|discard` (only while setting up), `suspend` `{reason}`, `resume`, `restart`; `PUT /orgs/{id}/listing`
    `{allowed}` and `/max-devices` `{maxDevices}`; `POST /orgs/{id}/admins/{username}/unlock` (`503` when the hub is not
    running).
  - `GET /audit?limit&offset` (50 by default, at most 200), with the hash chain's state.
  - Mail (M6): `GET /mail` answers `{configured, host?, port?, rows}`, the newest 100 outbox rows with the address masked and
    no parameters (`id, orgId?, to, template, status, attempts, lastError?, createdAtMs, nextAttemptAtMs, sentAtMs?`). `POST
    /mail/test` `{email}` queues `master_test` and answers `{message: "Test email sent to <address>."}`, `409` "Email isn't
    set up. Links are shown here instead." without SMTP. `POST /mail/{id}/retry` brings a queued row forward to now (`204`);
    a sent or failed row answers `409`.
  - Cloudflare (Stream C, ADR-398, written 2026-12-11 without a build): `GET /cloudflare` answers `MasterCfOverviewDto {month,
    accounts, totalEgressBytes, totalIngressBytes, warnings}` for the current UTC month; each account `{cfId, label,
    accountIdShort, active, includedGb, warnPercent, lastCheckAtMs?, lastCheckError?, egressBytes, ingressBytes, percentUsed?, warn,
    otherEgressBytes, orgs: [{orgId, slug, displayName, role, egressBytes, ingressBytes}]}`. No token or key secret is ever
    answered. `POST /cloudflare/accounts` `{label, accountId, apiToken, includedGb}` verifies the token (creates and deletes a
    `flash-verify-…` TURN key, runs one usage query) and answers the overview with `201`; `PUT /cloudflare/accounts/{cfId}`
    `{label?, includedGb?, warnPercent?, active?, apiToken?}` (a new token is verified; disabling a primary answers `409`).
    `GET /orgs/{id}/cloudflare` answers `MasterOrgCfDto {primaryCfId?, backupCfId?, accounts: [{cfId, label, active}], months}`
    (six `{month, egressBytes, ingressBytes}`, newest first); `PUT /orgs/{id}/cloudflare` `{primaryCfId?, backupCfId?}` creates
    the new `flash-org-<slug>` keys, stores and switches them in one transaction, then deletes the replaced keys. Refusals: `400`
    for a malformed field, `409` otherwise, `404` without a pool or for an unknown account; every change is in the master audit
    (`cf.account.add`, `cf.account.edit`, `org.cloudflare.assign`, `cf.usage.warn`, `cf.key.orphans_deleted`).
  - Monitoring (ADR-402, 2026-12-10): `GET /monitor` answers `MasterMonitorDto {generatedAtMs, host, database, mail, orgs}`:
    `host {uptimeMs, heapUsedBytes, heapMaxBytes, threads, processors, loadAverage?, processCpu?, diskFreeBytes?, diskTotalBytes?,
    version}`, `database {connections?, maxConnections?, masterBytes?}`, `mail {configured, queued, failed, sent}` and per
    organisation `{orgId, slug, displayName, status, runtime, runtimeError?, answers, probeMs?, maxDevices, activeDevices?,
    revokedDevices?, onlineDevices?, pendingInvites?, waitingToJoin?, departments?, groups?, queuedMessages?, queuedBytes?,
    consoleAdmins?, delegationValidToMs?, databaseBytes?, listed}`. The counts come from each tenant's own `TenantAdminPort.stats()`
    and are null when its hub is not running or does not answer within 3 s. Read only; it changes nothing and writes no audit.
  - Every write needs the session cookie, `X-CSRF-Token` and a same-origin request; a refused one answers `403 ERR_CSRF`.

## Master organisation list v1 (M4, MASTER-MULTITENANT-PLAN §8, 2026-12-09)

The master's front door answers three public routes; a standalone hub has none. The two list routes share one budget of 60
requests a minute per client address, the logo route has its own of 120 (`429` with `Retry-After` and the usual error body).

| Route | Answer |
|---|---|
| `GET /api/v1/orgs?q=&cursor=&limit=` | `OrgListingPageDto { entries, nextCursor }` |
| `GET /api/v1/orgs/{slug}` | one `OrgListingEntryDto`, or `404` |
| `GET /api/v1/orgs/{slug}/logo` | the logo as `image/png` (M6), or `404` |

**The logo route** (§10.7) serves the PNG whose SHA-256 is the entry's `logoSha256`, with `ETag: "<sha256>"`,
`Cache-Control: public, max-age=86400` and `X-Content-Type-Options: nosniff`; `If-None-Match` with that ETag answers `304`.
An organisation that is not listed, or has no logo, answers the same `404` as an unknown slug. The route is not signed: the
app hashes the bytes and shows them only when they equal the signed `logoSha256`.

**What is listed.** An organisation is listed only when all of these hold (D-6):
- it is `active`;
- it has its root key;
- the operator allows it (`listing_allowed_by_master`);
- the organisation itself lists it (`listed_by_org`).

Every other organisation, including a suspended one and one still being set up, answers exactly like an unknown slug:
`404 ERR_NOT_FOUND "Not found."`. The list skips it.

**Query parameters.**
- `q`: 0..64 characters after trimming, no control characters. It matches `display_name`, `slug` or `description`, ignoring
  case. The match is a literal substring: `%`, `_` and `\` are not wildcards.
- `limit`: 1..50, default 20.
- `cursor`: the previous page's `nextCursor`. `nextCursor` is null on the last page.
- Any bad parameter answers `400 ERR_BAD_REQUEST "The <name> parameter is not valid."`.

**Order and cursor.** The order is `lower(display_name), slug`. The cursor is the opaque keyset cursor the people list uses:
Base64url of `v1|<length>:<key>|<slug>`.

**Entry** (`core/hub-protocol` `rest/MasterDtos.kt`). The fields are:
- `slug` and `name`;
- `description`: one line, 0..280 code points;
- `hubUrl`: `<master public url>/o/<slug>`, `https` only;
- `rootFingerprint`: 64 upper-case hex, the organisation hub's `serverId`;
- `logoSha256`: 64 lower-case hex, or absent;
- `issuedAtMs` and `signature`.

The JSON leaves out a null `logoSha256`; read a missing field as null. An organisation has a logo only after its
administrator uploads one (M6, below).

**Signature.** `signature` is Base64 DER ECDSA P-256 / SHA-256, made with the master's listing key (`master-listing.pk8`) at
response time, so `issuedAtMs` is the moment of the answer. The signed bytes are `AuthCanonicalWriter("flash-org-listing-v1")`,
then these fields in order:
1. `slug`, `name`, `description`, `hubUrl`, `rootFingerprint`;
2. `bool(logoSha256 != null)`;
3. `logoSha256`, only when present;
4. `issuedAtMs` as a long.

Every field is a 4-byte big-endian length, then its bytes. A client checks the field limits (`invalidField()`) before
verifying, and trusts an entry only under the listing key built into it (§11.1, M7). The golden vectors are in
`OrgListingEntryTest` and `OrgListingSignatureJvmTest`.

**The organisation's side (tenant console).** An organisation administrator (organisation scope) has three routes on the
hub's admin API. A standalone hub answers `404` on all three, and its console hides the card (D-12).

| Route | Body | Answer |
|---|---|---|
| `GET /admin/api/v1/org/listing` | none | `OrgListingSettingsDto` |
| `PUT /admin/api/v1/org/listing` | `{"listed": true}` | `OrgListingSettingsDto` |
| `PUT /admin/api/v1/org/description` | `{"description": "..."}` | `OrgListingSettingsDto` |

- `OrgListingSettingsDto` has `allowedByMaster`, `listedByOrg`, `active`, `visible`, `description` and `maxDescriptionChars`
  (280).
- Each `PUT` needs the session's CSRF token and a step-up for action `settings.change`. The target is `org.listed=<bool>` or
  `org.description=<the text as sent>`.
- The hub cleans the description as the list does (`OrgDescription.clean`: NFC, invisible marks dropped, white space
  collapsed). A text longer than 280 code points after cleaning answers `400 ERR_BAD_REQUEST "The description is longer than
  280 characters."`.
- The change goes to the master through `MasterHooks`. It is audited twice: in the hub's audit log (`org.listing`,
  `org.description`) and in the master's (`org.listing.org`, `org.description`).
- The organisation's switch is kept while the operator's switch is off, but nothing is listed until both are on.

**The organisation's logo (M6, §10.7, D-18).** An organisation administrator of a SIMPLE hub its master runs has three more
routes. A FULL or standalone hub answers `404` on each, a department head `403`.

| Route | Body | Answer |
|---|---|---|
| `GET /admin/api/v1/org/logo` | none | the stored PNG (`Cache-Control: no-store`), or `404` |
| `PUT /admin/api/v1/org/logo` | `multipart/form-data`, one file part `logo` | `OrgLogoDto { sha256 }` |
| `DELETE /admin/api/v1/org/logo` | none | `OrgLogoDto { sha256: null }` |

- The upload needs the session's CSRF token, no step-up (SIMPLE). It must declare its length (`411` otherwise) and be a
  multipart form (`415` otherwise). A form without a `logo` file part answers `400 ERR_BAD_REQUEST "Send the logo as a
  multipart form with one file part named logo."`.
- The hub checks the upload in this order, each refusal a `400 ERR_BAD_REQUEST` whose message is the console's sentence:
  1. at most 1 MiB, checked against the declared length and again while reading the part (`logo_too_big`);
  2. PNG (`89 50 4E 47`) or JPEG (`FF D8 FF`) magic bytes; the part's `Content-Type` is ignored (`logo_bad_type`);
  3. width and height from the header alone, at most 4096 each, before any pixel is decoded (`logo_too_large_pixels`);
  4. the decode itself (`logo_unreadable`).
- It then crops the centred square, scales it bicubically to 256 × 256 onto a fresh ARGB image (no metadata, EXIF or colour
  profile survives) and encodes a PNG. At most two uploads are decoded at once in the process. The master stores the PNG and
  its SHA-256 (`master_org_logos`, master migration v2) after checking that the bytes are a PNG with that hash.
- Audited in the hub (`org.logo.set`, `org.logo.remove`) and in the master (`org.logo.set`, `org.logo.remove`).
- An EXIF orientation is not applied: a JPEG photo taken sideways stays sideways.

**An enrolled device** reads the logo from its own hub: `HubInfo.logoSha256` (64 lower-case hex, absent when there is none, and
always absent on a standalone hub) and `GET /api/v1/hub/logo`, which needs a device bearer, answers `image/png` with the same
ETag and `Cache-Control: private, max-age=86400`, or `404`.
- The display name stays master-only.

## Organisation join requests v1 (M5, MASTER-MULTITENANT-PLAN §9, 2026-12-09)

A device that is not a member of an organisation asks to join it. An organisation administrator accepts or rejects. The
device collects the answer by polling with a secret token, and on acceptance it enrols with an ordinary invite token that
only its own key can redeem.

**Where.** The applicant's three routes exist only on a hub a master runs, reached as `/o/<slug>/api/v1/...` through the front
door. On a standalone hub they are not registered: like any unknown `/api/v1` path, a call without a bearer answers `401`.
They are public: the gate lets `POST /api/v1/org-join-requests` and `GET|DELETE /api/v1/org-join-requests/{id}` through
without a device bearer, and nothing deeper (`/api/v1/org-join-requests/{id}/x` still needs one).

| Route | Request | Answer |
|---|---|---|
| `POST /api/v1/org-join-requests` | `OrgJoinRequestCreateDto` | `201 OrgJoinRequestCreatedDto` |
| `GET /api/v1/org-join-requests/{id}` | header `X-Flash-Poll-Token` | `200 OrgJoinRequestStatusDto` |
| `DELETE /api/v1/org-join-requests/{id}` | header `X-Flash-Poll-Token` | `204` (pending → cancelled) |

**DTOs** (`core/hub-protocol` `rest/OrgJoinDtos.kt`).
- `OrgJoinRequestCreateDto { deviceId, subjectPublicKey, displayName, note = "", createdAtMs, proof }`. `subjectPublicKey` is
  the Base64 X.509 SPKI of the device's P-256 identity key, as in `EnrollRequest`.
- `OrgJoinRequestCreatedDto { requestId, pollToken, status = "pending", expiresAtMs }`. The poll token is shown once.
- `OrgJoinRequestStatusDto { status, expiresAtMs, enrolToken?, rejectReason? }`. `enrolToken` is present only while the status
  is `accepted`, `rejectReason` only when it is `rejected`. Absent fields are null.
- `status` is one of `pending`, `accepted`, `rejected`, `cancelled`, `expired`, `enrolled` (`OrgJoinStatus`).

**Proof.** `proof` is Base64 DER ECDSA P-256 / SHA-256 by the device key over `HubAuth.orgJoinProofBytes`:
`AuthCanonicalWriter("flash-org-join-v1")`, then `deviceId`, `subjectPublicKey`, `serverId` (the hub's root fingerprint, 64
upper-case hex), `displayName`, `note` as length-prefixed UTF-8, and `createdAtMs` as an 8-byte big-endian long. The fields
are signed exactly as sent; the hub cleans `displayName` and `note` only after verifying. `HubClientAuth.signOrgJoinProof`
makes it; the golden vector is `CertGoldenVectorTest.orgJoinProofGoldenVector`.

**Creating.** The checks run in this order:
1. A call with an `Authorization` header: `400 ERR_BAD_REQUEST "Join requests do not take an Authorization header."` (on all
   three routes: a poll token is never a bearer, and a bearer never reaches these handlers).
2. 5 creates per hour per client address, then `429 ERR_RATE_LIMIT` with `Retry-After`.
3. The organisation is not listed now (`MasterHooks.listingState().visible`): `404 ERR_NOT_FOUND`. Only creation is gated;
   an applicant already waiting can still poll and withdraw after the organisation leaves the list.
4. 3 creates per day per `deviceId`, then `429`.
5. Validation, each `400 ERR_BAD_REQUEST "This field is not valid: <field>."`:
   - `deviceId` (the hub's device id rule);
   - `subjectPublicKey` (a P-256 SPKI);
   - `displayName` (`HubNames.clean`, 1..128 code points);
   - `note` (one line, 0..200 code points after cleaning);
   - `createdAtMs` (within 5 minutes of the hub clock, and later than every earlier create from this `deviceId`, so a
     captured request cannot be replayed);
   - `proof`.
6. An active member with this `deviceId`: `409 ERR_CONFLICT "This device is already a member."`.
7. A waiting request from this `deviceId`:
   - with the same key: `201` with the **same** `requestId` and a **new** `pollToken` (the old token stops working) and the
     same `expiresAtMs`;
   - with another key: `409 ERR_CONFLICT "A request from this device is already waiting."`.
8. 500 waiting requests already: `429 ERR_RATE_LIMIT "This organisation has too many waiting requests. Try again later."`.

A waiting request expires 14 days after it was made.

**Polling and withdrawing.** Both share one budget of 120 calls per hour per request id. An unknown id, a wrong token and a
missing token all answer `404 ERR_NOT_FOUND "There is no such request."` through the same code path (the token is compared in
constant time against a fixed hash when the id is unknown). `GET` sets `Cache-Control: no-store`. `DELETE` of a request that is
no longer waiting answers `409 ERR_CONFLICT "This request is no longer waiting."`.

**Accepting.** The administrator accepts into a department (or none) with role `member`. In one transaction the hub creates a
one-use member invite valid for 7 days and **bound to the key that asked** (`hub_invites.bound_spki_sha256`), keeps its
token sealed with the hub's data key, and marks the request `accepted` until the same 7 days end. The device's next poll
returns the token as `enrolToken`, and the device enrols with `POST /api/v1/enroll` as with any invite.

Enrolment refuses a bound invite to any other key with `403 ERR_FORBIDDEN "This invite belongs to another device."`, before
anything is consumed. A successful enrolment marks the request `enrolled` and drops the sealed token in the same
transaction. Accepted but not used in 7 days: the hub revokes the invite, drops the token and marks the request `expired`.

**Retention.** A finished request (rejected, cancelled, expired or enrolled) is deleted 30 days after its expiry, so the
device can still read a rejection for a while.

**The organisation's side (tenant console).** Organisation scope only; a department head gets `403`. A standalone hub, or a
hub that cannot enrol yet, answers `404`. No step-up: the minted invite is one-use, member-only and bound to one key.

| Route | Body | Answer |
|---|---|---|
| `GET /admin/api/v1/org-join-requests?status=pending&cursor=&limit=` | none | `OrgJoinRequestPageDto { items, nextCursor }` |
| `POST /admin/api/v1/org-join-requests/{id}/accept` | `{"departmentId": "...", "role": "member"\|"dept_admin"}` or `{}`; `role` defaults to `member`, any other value is `400`, `dept_admin` needs a department (`400` "Choose a department for a department head.") and the delegation scope `enrol:dept_admin` (ADR-402) | `OrgJoinRequestDto` |
| `POST /admin/api/v1/org-join-requests/{id}/reject` | `{"reason": "..."}` or `{}` | `OrgJoinRequestDto` |
| `POST /admin/api/v1/org-join-requests/reject-all` | `{"reason": "..."}` or `{}` | `OrgJoinBulkRejectDto { rejected }` |

- `OrgJoinRequestDto` has `id`, `deviceId`, `displayName`, `note`, `status`, `createdAtMs`, `expiresAtMs`, `decidedAtMs`,
  `decidedBy`, `departmentId` and `rejectReason`. The console shows the first 8 characters of `deviceId` in the list.
- `status` is one of the six statuses, default `pending`; `limit` is 1..100, default 50; the order is creation time. A
  request past its expiry is listed as `expired` before the minute's sweep has run.
- Accepting into a department that does not exist: `400 "That department no longer exists."`.
- A reason longer than 200 code points after cleaning: `400 "The reason is longer than 200 characters."`.
- Deciding a request that is no longer waiting: `409 "This request is no longer waiting."`; an unknown id: `404`.
- Audited as `orgjoin.accept` and `orgjoin.reject`. The applicant's routes audit `orgjoin.create` and `orgjoin.cancel`, and
  the sweep `orgjoin.sweep`.

**The app's side (M7, MASTER-MULTITENANT-PLAN §11, 2026-12-10).** `:core:enterprise` `orgs/`; nothing on the wire changed.
- The master is built in: `https://host[:port]` and the Base64 P-256 SPKI of its listing key (`FlashMasterConfig`: Android
  `BuildConfig.MASTER_URL` / `MASTER_LISTING_SPKI`, desktop resource `flash-master.properties`). A build with neither shows no
  list. A debuggable Android build may override both from Settings; a release build ignores a stored override.
- A list entry is shown only when its signature verifies under the built-in key, its `hubUrl` is exactly
  `<master>/o/<slug>`, and its `issuedAtMs` is within 24 h of the device clock. A logo is used only when its SHA-256 is the
  signed `logoSha256`. Dropped entries log `master.list.reject`.
- The applicant routes are called without a bearer, through the same cleartext refusal as every hub call. The poll token goes
  only in `X-Flash-Poll-Token`; it is kept sealed on the device (Android Keystore, desktop `IdentityKeyVault`) and the
  `enrolToken` is never stored.
- Polling: every 20 s while a screen shows the waiting request, 60 s otherwise while the app runs, and every 15 min in the
  Android background (WorkManager `org-join-poll`). A `429` pauses for `max(5 min, Retry-After)`, at most 1 h. A `404`, or the
  status `cancelled`, `expired` or `enrolled`, ends the request on the device.
- On `accepted` the app enrols with `EnrollmentInvite(<hubUrl>, enrolToken, rootFingerprint)` through the ordinary enrolment.

## SIMPLE console accounts and links (M6, MASTER-MULTITENANT-PLAN §10, 2026-12-09)

A hub a master runs uses the SIMPLE console profile (`FLASH_CONSOLE_PROFILE=simple`, §10.1). Its administrators sign in with
an email and a password; authenticator codes are optional. Every route below is `404` on a FULL hub, and the FULL-only routes
(step-up, delegation and revocation install, recovery codes, signer and approver) are `404` on a SIMPLE hub. All are under
`/admin/api/v1` on the admin port, which a master publishes as `/o/<slug>/console/api/v1`.

**Sign-in.** `POST /login` takes `EmailLoginBody {email, password, code=""}`. A wrong email or password answers `401 ERR_AUTH`
"Email or password is wrong."; an administrator with codes on and no code answers `401 ERR_TOTP_REQUIRED` "Enter the code from
your authenticator app.", a wrong code the same code with "That code is not right. …". Five failures lock the address for 15
minutes (`429`, `Retry-After`).

**Accounts.** An administrator is a row with an immutable `adm_` + 16 base32 username, a lower-case email (unique on the hub and,
through the master's index, across every organisation), no password (`!`) until a setup link sets one, and codes off.

| Route | Who | Request | Answer |
|---|---|---|---|
| `POST /account/password` | self | `{current, new}` | `200`; every session ends. `403` wrong current, `429` after 5 |
| `POST /account/totp/enable` | self | — | `200 {secret, otpAuthUri, qrSvg}`; `409` when already on |
| `POST /account/totp/confirm`, `/account/totp/disable` | self | `{code}` | `200`; `400 ERR_TOTP_REQUIRED` for a wrong code |
| `POST /account/email` | self | `{newEmail}` | `202 {message, email}`; mails `email_change_confirm` to the new address |
| `GET /admins` | org admin | — | list with `email`, `totpEnabled`, `lastLoginMs` |
| `POST /admins` | org admin | `{email, role=ORG_ADMIN\|DEPT_HEAD, departmentId?}` | `201 AdminInvitedDto {username, email, mailSent, message, link?}` |
| `DELETE /admins/{username}` | org admin | — | `200`; `403` for yourself, `409` for the last org admin |

`POST /admins` mails `admin_invite`; with no mail server on the master it answers `mailSent=false`, the `mail_unavailable`
sentence and the setup `link` for the adding admin to pass on. An address another administrator here or in another
organisation has answers `409` "That email already has a console account in Flash.".

**Links.** A link is `<console>/#/<page>/<token>`: `setup` (72 hours), `reset` (60 minutes) or `confirm-email` (24 hours). The
token is 32 random bytes in base64url (43 characters) and sits in the fragment, so no server log or Referer sees it; the page
posts it in the body. The hub stores only its SHA-256, a new link of the same purpose voids the older unused ones, and using a
link marks it in the same statement that checks it is unused and unexpired. These routes need no session (listener and CSRF
checks still apply) and share the sign-in limit per address:

| Route | Request | Answer |
|---|---|---|
| `POST /setup/complete-link` | `{token, newPassword}` | `200 SetupLinkDoneDto` and a session cookie; `firstAdmin` is true for the link the master made |
| `POST /password/forgot` | `{email}` | always `202 {message: forgot_sent}`; `503 ERR_MAIL_UNAVAILABLE` with no mail server |
| `POST /password/reset` | `{token, newPassword}` | `200`; every session ends, `password_changed` is mailed; the authenticator is untouched |
| `POST /email/confirm` | `{token}` | `200 {message, email}`; every session ends, both addresses are told |

Before `POST /email/confirm` changes anything it holds the new address in the master's index again (the hourly reconcile may
have dropped the waiting reservation); if another organisation took it meanwhile it answers `409` "That email already has a
console account in Flash." and the link stays unused. A link that is unknown, used or expired answers `410 ERR_LINK` with the page's sentence; a password under 12 characters
answers `400` "At least 12 characters." and leaves the link unused. `POST /password/forgot` does the same hashing for an
address with no account, and is limited to 3 an hour per address and 10 an hour per caller; over either it still answers
`202` and sends nothing (log `mail.forgot limited`).

## Hub group rosters on the LAN (Plan B Phase B4, ADR-135 section 10)

**Signed roster statement** (`GroupRosterStatement`, domain tag `flash-hub-roster-v1`): fields `groupId`, `groupName`, `departmentId`,
`version`, `memberDeviceIds` (sorted, unique), `adminDeviceIds` (sorted, unique), `issuedAtMs`, `validUntilMs`; signed by a delegate holding
scope `enrol:member`, chained to the root. Verification result `RosterStatus`: OK, MALFORMED, TOO_LARGE (more than 200 members or more than
16 KiB canonical), NOT_YET_VALID, EXPIRED, DELEGATION_INVALID, DELEGATION_EXPIRED, SCOPE_DENIED, REVOKED. The window is the organisation's
`offlineGraceDays`; an expired roster accepts nobody.

**Sync.** `GET /api/v1/directory/sync` carries `groupRosters` (`GroupRosterDto`) on the LAST page only: the caller's full current set of groups
(at most `HubContract.MAX_DIRECTORY_SYNC_ROSTERS` = 64 per sync). When the list is NOT the full set (more than 64 groups, a group above 200 members that
cannot be signed, a signing failure, or no roster signer) the last page says `rostersTruncated: true` and a client keeps the stored roster of any group
it still has that is missing from the answer until that roster's own `validUntilMs` (DIR-05); absent means false, so an older hub reads as complete.
Groups above 200 members are skipped and counted (`rostersSkippedTooLarge`): "not supported offline".

**Removals in a sync (DIR-02, DIR-03, ADR-222).** `removedDeviceIds` and `removedDepartmentIds` follow the same visibility as the rows they retire: a removal is told to an organisation admin, to the removed device itself, to a member of the entity's department, to an administrator of that department, to anyone when the entity had no department, and otherwise only when its department was not hidden. The hub stores the department and its hidden flag with each tombstone (directory migration 4), so the answer holds after the member row or the whole department is gone. Old tombstones (no department recorded) stay visible to all, as before. A tombstone is dropped when its entity returns (a device registered again, a department created again), and a sync never reports a removal for an id whose current row is newer than the tombstone. A client applies a page's removals first and its listed members after, so an id that is both removed and listed is present.

**Sync page size (DIR-04, ADR-222).** A device asks for `limit = 200` members (`HubContract.DIRECTORY_SYNC_PAGE_LIMIT`; a signed member row is about
600 bytes, so a page is about 115 KB). The hub ends a page at `limit` rows OR when the encoded members reach
`DIRECTORY_SYNC_MEMBER_BUDGET_BYTES` (1 MiB), whichever comes first, and always takes at least one row so the cursor advances. The client decodes this
one response with `MAX_DIRECTORY_SYNC_BODY_BYTES` (2 MiB); every other REST body keeps the 64 KiB `MAX_REST_BODY_BYTES`. The rest of a page (departments,
removals, up to 64 rosters of 200 members, the delegation chain) fits in the remaining 1 MiB. Deviation from
the plan: the server group `version` is the directory version at the group's last change, so it increases but not strictly by 1. A client
stores a roster only if it verifies, and a lower version never replaces a higher one; the set is replaced in the same transaction as the
member batch (Room schema 16, table `hub_group_roster`).

**Gossip.** Feature token `hrs1`. Frame `FLASH_GHUBR` (`GroupWireFrame.HubRosterOffer`: `groupId`, `from`, base64 `st` statement JSON, base64
`chain` delegation chain JSON; caps 14 KiB and 2 KiB). The receiver accepts it only from an ORG peer whose `from` equals the transport peer,
verifies it itself, requires sender and local device to be members, adopts it only if newer, at most one offer per peer and group per 60 s,
and passes it on to at most 24 `hrs1` members. Offers are also sent when a peer session comes up.

**Gate.** `isGroupPeerTrusted(groupId, peer)` additionally accepts a peer of a hub-linked group when the roster is current, both local device
and peer are members, and the peer is ORG. Legacy and `g2-` groups use their own gates, unchanged. ORG-only members never get PTT, group
creation or administration. "Add member" is disabled for hub groups. Roster rows are written with `operationId = "hub-roster-v<version>"`.

## Hub files API (ADR-215)

**What it is.** A file crosses the hub as a **client-sealed blob** in numbered chunks. The hub stores opaque bytes and never
receives a key. Contract constants and DTOs live in `:core:hub-protocol` (`HubContract.PATH_FILES`, `MAX_CHUNK_BYTES`,
`DEFAULT_MAX_FILE_BYTES`, `rest/HubFileDtos.kt`); the design is `docs/plans/HUB-FILES-PLAN.md`.

**How a client learns it is available.** `GET /api/v1/hub` returns `HubInfo.maxFileBytes`: the largest single file this hub
accepts, counted in **plaintext** bytes (the number an administrator types and a user sees). The hub accepts a sealed upload
up to `maxFileBytes + chunkCount × SEALED_CHUNK_OVERHEAD_BYTES` (16, the AES-GCM tag of each chunk), so a file of exactly
the limit fits; before P2 the comparison was on ciphertext and an exact 50 MB file was refused by 816 bytes. `0` (also what an older hub answers, since the field is absent) means "this hub carries no files" and the
client shows its existing not-available path. There is deliberately **no `fil1` relay capability token**: the REST field is
the single advertisement, so no relay `HELLO` token has to be negotiated and no wire shape changed. This is a recorded
deviation from the first draft of the plan (P1 explain-back, `docs/plans/HUB-FILES-PLAN.md` section 9).

**Identifiers.** `fileId` is minted by the client: exactly 32 lowercase hex characters, and it is the idempotency key of the
whole upload. It is also the only value used to build a storage path, so anything that is not 32 hex characters is
`ERR_BAD_REQUEST` before any filesystem call.

**Endpoints** (bearer, same gate and rate limits as the rest of `/api/v1`):

| Method | Path | Body | Answers |
|---|---|---|---|
| `POST` | `/api/v1/files` | `CreateFileRequestDto` | `201 FileTicketDto`; `409 ERR_CONFLICT` if the id exists with different metadata; `400` bad sizes or two/zero recipients; `404 ERR_UNKNOWN_RECIPIENT` unknown device or group; `413 ERR_TOO_LARGE` over `maxFileBytes` or over `MAX_CHUNK_BYTES`; `429 ERR_QUOTA_EXCEEDED` device/global bytes or file count; `429 ERR_RATE_LIMIT` |
| `PUT` | `/api/v1/files/{fileId}/chunks/{index}` | raw bytes, `content-type: application/octet-stream` | `204`; `404` unknown file or index out of range; `403` not the sender; `409` wrong state or different bytes for an index already stored; `400` a body that is not the declared size or does not match `X-Flash-Chunk-Sha256`; `413` a body larger than the declared `chunkSize` or than `MAX_CHUNK_BYTES` |
| `POST` | `/api/v1/files/{fileId}/complete` | empty | `200 FileStatusDto`; `403` not the sender; `409` a chunk is missing; `503` a stored chunk's bytes are gone |
| `GET` | `/api/v1/files/{fileId}` | — | `200 FileStatusDto` (sender at any state; recipient only when `READY`); `403` not the sender and not a recipient; `404` unknown, cancelled or expired; `409` a recipient asked while the file is still `UPLOADING` (retry later, FL-01) |
| `GET` | `/api/v1/files/{fileId}/chunks/{index}` | — | `200 application/octet-stream`; `403` not a recipient; `404` unknown index, cancelled or expired; `409` the file is not `READY` (for a recipient: still uploading, retry later; FL-01); `503` the chunk row exists but its file is gone (a restore without `data/files`) |
| `DELETE` | `/api/v1/files/{fileId}` | — | `204`; `403` not the sender |

`PUT` also accepts an optional `X-Flash-Chunk-Sha256` header (`HubContract.HEADER_CHUNK_SHA256`; the P2 client always sends it) (64 lowercase hex): when present the hub compares it with the
SHA-256 of the body it received and answers `400` on a mismatch. The hub stores that hash per chunk, so a byte-identical
retry is recognised without the header too.

**Rules.** `chunkSize` is 1..`MAX_CHUNK_BYTES` (1 MiB) and identical for every `PUT` of one file; `chunkCount` must equal
`ceil(totalBytes / chunkSize)` and may not exceed `MAX_FILE_CHUNKS` (4096); the last chunk may be shorter. `PUT` is
idempotent per index: the same bytes answer `204` and do not change any counter, different bytes answer `409` and never
overwrite. Chunks may arrive in any order. A file becomes `READY` only when every index 0..chunkCount-1 is present and the
stored byte sum equals `totalBytes`; before that a recipient's `GET` answers `404` (the file is not listed to them yet) while
the sender sees `UPLOADING`. `sha256` in the request is the hash of the whole **ciphertext** and is what the recipient checks
before it decrypts; the hub only stores the value and returns it.

**Recipients.** Exactly one of `toDeviceId` (a 1:1 send) or `groupId` is present. For a group the hub resolves the roster
**at create time** and stores the device ids; `GET` and chunk reads re-check every caller against the **live** roster, so a
member removed after the send can no longer download, while a member added after it never could. `FileStatusDto.recipients`
lists the stored ids. A group that resolves to nobody but the sender is refused (`ERR_BAD_REQUEST`).

**Retention, quotas and sweeper.** `expiresAtMs` is `now + fileRetentionDays` at completion, and an upload that is never
completed is deleted after 24 hours. The hub enforces `maxFileBytes`, `deviceStoredBytes` (sender's uploads plus ready files),
`globalStoredBytes` and `maxFilesPerDevice` (50) inside the same `BEGIN IMMEDIATE` transaction that inserts the row, so two
senders can never jointly overshoot a cap; an in-flight upload counts against the byte caps from `create`. A sender cancels
with `DELETE`, which removes the rows and the bytes. A housekeeping pass deletes expired and abandoned files (bytes first,
then rows) and reconciles the index at startup: a chunk row whose file vanished on an unfinished upload is dropped so the
sender can send it again, while a `READY` file whose bytes are missing keeps its row and answers `503` instead of pretending
to be empty.

**Storage.** Metadata is in the hub database, PostgreSQL since 2.4 (migration component `files`, version 1: `file_blob`, `file_recipient`, `file_chunk`); the
bytes are `<dataDir>/files/<fileId>/<index>.chunk`, written to a `.part` file and atomically moved. A backup that copies the
database but not `data/files` therefore keeps the index and loses the payloads, which is exactly the `503` case above.

**What the hub can see.** Size, chunk timing, sender, recipients, and the ciphertext hash. Not the content, not the name
(only an operator log hint), not the key. Group keys travel in sealed direct messages, never in a group frame (ADR-215 D7).

**Audit.** `file.create`, `file.chunk`, `file.complete`, `file.read`, `file.cancel` (device actor) and `file.sweep` (`system`)
carry only the first 8 characters of the file id, the chunk index and byte counts. No name, no recipient list, no content.

**Administrator view and limits.** `GET /admin/api/v1/files/stats` (org admin) returns `FileStatsDto`: uploading and ready
counts and bytes plus the five largest sending devices. The four adjustable settings (read by `GET /admin/api/v1/settings`,
written with `PUT` `{"key","value"}`) are:

| key | default | accepted |
|---|---|---|
| `maxFileBytes` | `52428800` (50 MB) | 1 MiB .. 2 GiB |
| `fileRetentionDays` | `7` | 1 .. 365 |
| `deviceStoredBytes` | `524288000` (500 MB) | 1 MiB .. 1 TiB, clamped to `globalStoredBytes` |
| `globalStoredBytes` | `5368709120` (5 GB) | 1 MiB .. 100 TiB |

A change applies to the next `POST /api/v1/files` without a restart. A value that is not a number, or is out of bounds, is
refused with `400 ERR_BAD_REQUEST` and a sentence naming the bound.

**Sealing (client, P2: `:core:security` `enterprise/HubFileSealing.kt`).** Each file has its own random 40-byte key
material: a 32-byte AES-256 key and an 8-byte nonce prefix, carried as `hfk1.<Base64>` inside the sealed chat message (P3),
never to the hub. Plaintext is cut into chunks of `cipherChunkBytes − 16` bytes (1 048 560 for the 1 MiB default); chunk
`i` is `AES-256-GCM(key, nonce = prefix(8) ‖ i(4, big-endian), aad, plaintext_i)`, ciphertext plus 16-byte tag, with
`aad = "flash-hub-file-v1" ‖ 0x00 ‖ fileId (32 ASCII) ‖ i(4) ‖ chunkCount(4) ‖ plainBytes(8)` (all big-endian). A chunk
moved to another index, another file, or a file whose length was changed does not open. The nonce is derived from the
index on purpose: a resumed upload re-seals a chunk to the same bytes, which the hub's idempotent `PUT` requires. The
request's `sha256` is SHA-256 over the concatenated ciphertext chunks. Golden vectors from an independent implementation
(Python `cryptography`) are pinned in `HubFileSealingTest`.

**Client transfer behaviour (P2: `:core:enterprise` `files/HubFileTransfers.kt`).** One engine for upload and download,
with a small record per file on disk (`<root>/up/<fileId>.state`, `<root>/down/<fileId>.state`, plaintext assembled in
`<root>/down/<fileId>.part`). The record holds the chunk bitmap and, for an upload, the file key, written before the first
byte leaves. Rules a server implementer can rely on:

- every request has a timeout (60 s) that counts as offline; transient answers (no network, `429 ERR_RATE_LIMIT` with
  `Retry-After` honoured up to 120 s, `503`, other `5xx`, `409` on a read) are retried with jittered exponential backoff
  (1 s doubling to 30 s, six tries per request), then the run stops with the record kept; the next run continues it;
- a resumed upload asks `GET /api/v1/files/{id}` first, sends only the chunks it has not recorded, re-sends everything
  when the hub reports fewer chunks than recorded, and creates the file again under the same id when the hub answers `404`
  (swept after the 24 h window); it re-hashes its source first and withdraws the upload (`DELETE`) when the bytes changed;
- a download checks `GET` against the sender's ticket (id, ciphertext hash, sizes, chunk count, and the sender when the
  message names it) before reading any chunk, writes and syncs each opened chunk before its bit is saved, and finally
  re-seals the assembled file and compares the ciphertext hash (and the plaintext hash when the message carries one). A
  chunk that does not open is fetched once more, then the download fails; a whole-file mismatch earns one full re-download;
- `404` on a download is final ("no longer on the hub"), `403` is final ("not on the recipient list").

Nothing in this behaviour depends on the network path: the record belongs to the file id and the hub address, so a run
cut on Wi-Fi continues on mobile data, through another access point or after the hub restarted.

**Compatibility.** The feature is additive: no relay frame changed, no existing endpoint changed, and a client that does not
send files needs none of it. A hub with `maxFileBytes == 0`, or an older hub that does not answer the field at all, makes the
client show its existing "not available over the hub" path rather than a new failure.

### Hub file message (P3, ADR-216)

The ticket that hands a recipient a sealed hub file is a 1:1 hub chat message with inner type `HUB_FILE`. It is accepted
**only inside a sealed envelope** (`HubSealing`): a readable `HUB_FILE` is rejected, and the readable-content opt-in never
applies to it. Body: `FLASH_HUBFILE` text frame (`FlashTextFraming`), version `v=1`, fields `localId`, `senderId`,
`senderName`, `sentAt`, `fileId` (32 hex), `key` (`hfk1.<Base64>`), `sha256` (ciphertext, 64 hex), `size` (plaintext,
> 0), `chunkBytes` (≥ 64 KiB), `chunks` (must equal the layout of `size`/`chunkBytes`), `expiresAt` (ms, 0 = unknown),
`name` (no `/`, `\`, control characters, `.` or `..`; ≤ 255), `mime` (≤ 127), `meta` (voice-note metadata, ≤ 4096).
Two optional fields carry a group ticket (P4, below): `groupId` and `groupSig`. Unknown extra keys are ignored. Receiver rules: author must equal the relay
sender; a known `fileId` with another sender or key, or a reused message id, is refused (rejected and acknowledged);
a replay is stored once and receipted every time; the recipient fetches from its own enrolled hub. The sender sends the
ticket only after the upload is complete (hub only, never over the LAN, deviation D17) and retires it on the recipient's
`DeliveryReceipt`.

### Hub file ticket for a group (P4, ADR-217)

A file for a group is uploaded **once**, with `groupId` on `POST /api/v1/files` (the hub checks the group's roster on every
read, so only a group linked to the hub works), and each member the direct pipeline could not reach is sent the same
`FLASH_HUBFILE v=1` ticket in a message of their own, sealed to that member exactly like a 1:1 ticket. The key never rides in
a group frame. The frame adds two fields, written only when present:

- `groupId`: the group the file belongs to; non-blank, ≤ 128 characters, no control characters, else `Invalid("groupId")`.
- `groupSig`: the author's group-message signature over `(groupId, author, messageId, sentAt, no reply, no reaction,
  empty text)`, the same signature the group's bare message carries; requires `groupId`, ≤ 1024 characters, no control
  characters, else `Invalid("groupSig")`. It does not bind the file (the sealed envelope does, by its author), the same
  as a group attachment's signature today.

A build that predates P4 rejects such a frame by field name (`groupId`) and the ticket stays unacknowledged, which is the
safe direction. Receiver rules, in addition to the 1:1 rules: the group must be linked to the hub, the author an active
member of it (`isActiveGroupMember`), this device not removed; in a signed (v2) group the signature must verify as a group
attachment's does, and the verified label replaces the sender name. The ticket is stored as an attachment message in the
**group** conversation. If the author's bare group message reached this device first, the ticket fills in that row only when
it has the same author and group, is not deleted and carries no attachment; a message id in use by anything else is
refused. The receiver answers with a `GroupWireFrame.Receipt`, never a one-to-one `DeliveryReceipt`. The sender keeps one
outbox row for the group message; each receipt records one member's delivery, and the row is retired when none is pending.


## Transfer control `FLASH_XFER` and receiver refusals (ADR-221, 2026-10-21)

A 1:1 transfer is steered by text frames `FLASH_XFER` with fields `action` (`pause`, `resume`, `cancel`), `transferId`
and, since ADR-221, an optional `reason`. Fields the receiver does not know are ignored, so the extension is compatible
both ways.

On `action=cancel` sent **by the receiving side**, these `reason` values say the receiver could not take the
file, rather than the person changing their mind:

| `reason` | Sent when | Sender shows |
|---|---|---|
| `session_full` | the receiver already holds its maximum of open incoming transfers | "The other device is receiving too many files right now. Try again in a moment." |
| `invalid_file_start` | the offer failed the receiver's checks (hash, size, chunk maths) | "The other device could not accept this file." |
| `write_failed` | the receiver could not write a verified chunk (full disk, revoked folder) | "The other device could not save this file." |

A sender that sees one of these tokens marks the row **Failed** (retryable) with that sentence. A `cancel` without a
`reason`, or with a token it does not know, is a plain cancel (**Cancelled**, final). A re-declared session
(`SESSION_CONFLICT`) is deliberately never refused this way, because that would end a healthy running transfer. An older
sender ignores `reason` and shows "Cancelled by the other device", the behaviour before ADR-221.

A sender whose attempt fails without an explicit cancellation can send `pause` with
`reason=sender_interrupted`. An updated receiver marks an accepted transfer as **Failed** and
retryable, preserving saved chunks. An unaccepted offer remains **Offered**. Older receivers treat
the frame as an ordinary pause. An explicit cancellation still uses `cancel`.

On an identical `FILE_START` re-offer, the receiver can re-announce its verified saved chunk indexes
with existing `ACK_BATCH` frames. Updated senders skip those indexes once the ACKs arrive; chunks
already sent before then may be duplicated. The receiver suppresses duplicate announcements within
an attempt and resets that suppression on interruption or resume. Different file facts are still
a session conflict; the receiver still checks the final whole-file digest.

## Offline Hub revocations on the LAN (ADR-359)

An Android app, Android SDK host or desktop with the revocation handler advertises `rvg1` in its LAN HELLO.
Only a live TLS session whose peer certificate key matches a cached, same-root directory statement can exchange
updates. The directory lease still bounds that binding. A revocation can cross a known cutoff over that binding
without granting chat, transfer or group rights.

| `FLASH_RVG` fields | When sent |
|---|---|
| `op=offer root=<root fingerprint> v=<version>` | An eligible peer has a verified positive version. |
| `op=request root=<root fingerprint> v=<version>` | The offered version is newer than the receiver's verified version. |
| `op=list root=<root fingerprint> v=<version> body=<Base64 UTF-8 RevocationList JSON>` | The same live session requested the offered version and it is still available. The JSON limit is 64 KiB before encoding. |

The root fingerprint uses the existing upper-case hexadecimal Hub fingerprint. Fields use normal Flash text escaping.
One exchange per peer and organisation is allowed in each ten-minute monotonic window, including reconnects within
the process. A negotiated connection can send a new offer while it stays open. Peers without `rvg1` exchange no
revocation frames. This does not add a relay or REST route.

The receiver rejects unsolicited bodies, cross-root updates, equal and lower versions, and unauthorised signatures.
Delegate-signed lists use the matching certificate already trusted at enrolment. A later list must retain known
delegation cutoffs. The signed list is saved atomically before it changes trust. Restoring it does not extend the
directory lease. The LAN directory carries statement serials rather than the remote device's current certificate
serial. Device-ID and delegation revocations apply remotely and certificate-serial revocations apply to the local
enrolment credential. No manual pairing pin is changed.

## Cross-Route LAN ↔ Hub File Transfer Continuity (HR8)

- **Logical identity (`LogicalTransferIdentity`):** Binds `(logicalTransferId, senderDeviceId, recipientDeviceId, plainBytes, fileSha256Hex)`. New 1:1 LAN sends generate 32-lowercase-hex `wireFileId` values (`RealFlashTransferRepository.newWireFileId`), preserving the exact `transferId` and `wireFileId` across LAN and Hub routes (`RealFlashTransferRepository` / `HubFileBinding`).
- **Route ownership & restart durability (`TransferRouteCoordinator` / `FileContinuityCheckpointStore` / `EngineTransferRouteContinuityPort`):** Serializes active route transitions (`RouteOwner.NONE | LAN | HUB`) under a monotonic `routeEpoch` persisted atomically to `<noBackupFilesDir>/transfer-continuity/*.chk` (Android) / `<stateDir>/transfer-continuity/*.chk` (Desktop) including verified spans, `lanPartialPath`, `senderSourceFingerprint`, and terminal cancel/complete fences. Restart normalization clears stale `activeRoute` ownership while bumping `routeEpoch` and preserving verified spans and terminal fences (`isTerminalElsewhere`).
- **Bidirectional user handover & verified byte continuity (`TransferRouteFallback` / `HubFileBinding` / `TransferByteAlignment`):** When a direct `sendFile` fails or resumes offline, `RealFlashTransferRepository.resumeTransfer` invokes `TransferRouteFallback` (`HubFileBinding.tryHandoverFromLan`) to transition `LAN -> HUB` using the same `transferId`, `wireFileId`, and `senderSourceFingerprint`; conversely, resuming an incomplete `HUB` upload while the peer is directly reachable (`HubFileBinding.tryHandoverOutToLan`) stops/retires the `hub_file` row cleanly and resumes on LAN via `resumeHubSendOnLan`. Exports only cryptographically verified byte spans (`[offset, length)` from Hub `.part` + `HubChunkBitmap` or LAN `ReceivePipeline`) and marks a target chunk completed only when the verified span completely covers `[chunkStart, chunkEndExclusive)`. On completion or corruption, tampered partial bytes, oversized Hub limits, or source digest/fingerprint mismatches fail closed (`cancelled` / `FILE_CHANGED` / `INCOMPATIBLE`) without publishing or falling back silently.

## Off-LAN Voice and Video Calling (HR9)

- **Capability advertising:** `GET /api/v1/hub` (`HubInfo`) exposes `offLanCallingSupported: Boolean` (`true` only when the Hub has STUN or TURN URLs configured and is ready to mint ICE config). Clients show off-LAN call controls only when `offLanCallingSupported` is true, ICE servers are available, and the relay WebSocket is connected; LAN call controls continue to rely on direct LAN session availability.
- **Short-lived ICE config:** `GET /api/v1/calls/ice-config` (device bearer, revocation-enforced, rate-limited) returns `HubIceConfigDto {offLanCallingSupported, mediaPolicy, ttlSeconds, iceServers: [HubIceServerDto], sfuSupported}` (`HubIceServerDto {urls, username, credential}`, default `ttlSeconds = 3600`, coerced to `60..86400`). When `FLASH_TURN_SECRET` is configured, each `turn:`/`turns:` entry receives RFC 5766 HMAC-SHA1 time-limited credentials (`username = "<expiryEpochSec>:<deviceId>"`, `credential = Base64(HMAC-SHA1(secret, username))`). **Stream C (ADR-398):** with `FLASH_TURN_PROVIDER=cloudflare` (or a master's per-organisation Cloudflare account) the TURN entries are Cloudflare's own `generate-ice-servers` answer; the wire shape is unchanged. The hub caches an issue per device and answers its **remaining** lifetime as `ttlSeconds`; when the provider fails it answers STUN only, or `offLanCallingSupported = false` under `RELAY_ONLY`, which also removes every non-`turn:`/`turns:` URL. The route has its own `callIce` limit (30 burst, one every 2 s per device). LAN calls never request this route.
- **Cloudflare Realtime SFU control plane & mandatory C3-E2EE (Stream C Phase C3, ADR-398, OD-2):**
  - Capability negotiation (status 2026-12-18: the hub side is implemented; no client host advertises `sfu1` yet, because neither host wires an `SfuSignalingClient` or `GroupMediaKeyProvider` into `CallCoordinator`, so every group call uses LAN or TURN mesh — review finding CALL-02/X-03): clients and hubs advertise `FEATURE_CALL_SFU = "sfu1"` (plus `sfuSupported: Boolean` on `HubInfo` and `HubIceConfigDto`). A group call selects SFU only when at least one member is off-LAN (or user relay-only is enabled), the hub and every member support `sfu1`, and a `GROUP_SEALED_V1` epoch key is held; otherwise it uses LAN mesh (all LAN, relay-only off) or TURN mesh (mixed builds / no SFU / no key). One call never splits across routes.
  - Control-plane routes: `POST /api/v1/calls/{callId}/sfu/{session,publish,subscribe,unsubscribe,leave}` and `PUT /api/v1/calls/{callId}/sfu/renegotiate` (rate-limited via `HubRateLimits.callSfu`, per-`cfSessionId` mutex preventing SDP glare, 64 KiB SDP limit, 4 published tracks/member max, cap 8 video / 12 voice, 10-min expiry, server-owned track name table rejecting forged/non-member publishers with `403`).
  - Mandatory E2EE media frame format (C3-E2EE): keyed from `GROUP_SEALED_V1` `(groupId, epoch, keyBytes)` via `callMaterial = HMAC-SHA256(keyBytes, "flash-sfu-e2ee-v1|groupId|epoch|callId")`, slot `keyIndex = floorMod(epoch, 16)`, `ratchetSalt = "FlashSfuE2eeSaltV1"`, PBKDF2-HMAC-SHA256 (100,000 iterations → 16-byte AES-128-GCM key). Frame layout matches libwebrtc m125 `FrameCryptor` byte-for-byte on Android (`org.webrtc.FrameCryptor`) and Desktop (`RTCEncodedFrameTransformer`): `unencryptedHeader[U] || ciphertext || gcmTag[16] || iv[12] || 0x0C || keyIndex` (`AAD = unencryptedHeader`, `iv = be32(ssrc) || be32(ts) || be32(ts - (sendCount % 0xFFFF))`; `U`: Opus `1`, VP8 `10` key / `3` delta, H.264 `first(IDR|Slice).payloadStartOffset + 2` with `H264::WriteRbsp`/`ParseRbsp` emulation-prevention escaping, AV1 `0`). Fail-closed: frames without a valid key or failing GCM auth are dropped (never forwarded in cleartext).
- **Ephemeral relay frame `FLASH_CALL_SIGNAL` (`RelayFrame.CallSignal`):**
  Fields: `to`, `from` (stamped by Hub from the authenticated device ID, never caller-trusted), `callId`, `signalId`, `seq` (monotonic per sender per call), `issuedAt` (Unix ms), `ttlMs` (`1..60_000`), `payload` (existing `FLASH_CALL` SDP/ICE/state frame), `capabilities` (optional set).
  **Routing & security rules:**
  1. Never stored in the offline mailbox. If the recipient has no live authenticated relay connection, the Hub answers immediately with `ERR_NOT_FOUND` (offline undeliverable).
  2. Revoked senders or recipients, expired TTLs (`now - issuedAt > ttlMs`), and >30 s future skew are rejected (`ERR_REVOKED`, `ERR_EXPIRED`, `ERR_BAD_REQUEST`).
  3. Receivers enforce `OffLanCallSignalGuard`: per-call `signalId` replay rejection, per-sender monotonic `seq`, terminal call locking (`hangup`/`decline`/`ended`), and immediate teardown (`terminateCallsForRevokedPeer`) on peer revocation.
  4. Background / platform note: because off-LAN call signals are strictly ephemeral live WebSocket frames (no APNs/FCM push wake-up bridge yet), receiving an incoming off-LAN call requires the Flash foreground/background service or desktop app to hold an active relay session. Externally managed push wake-up remains a separate owner decision.

## Hub-relayed Group End-to-End Encryption (HR10)

- **Capability advertising:** Clients advertise `HubContract.FEATURE_GROUP_E2EE` (`"hge1"`) in relay `HELLO`. Pairwise identity and sealing keys come from the signed Organisation Directory (`EnterpriseDirectoryMember.sealingPublicKey` + `sealingSignature` + `subjectPublicKey` identity PIN).
- **Group envelope (`GROUP_SEALED_V1`, `HubContract.GROUP_SEALED_ENVELOPE_TYPE`):**
  `1.<b64url(groupId)>.<epoch>.<b64url(keyId)>.<b64url(senderId)>.<b64url(innerType)>.<b64url(nonce)>.<b64url(ciphertext)>.<b64url(signature)>`
  - **AEAD:** 256-bit AES-GCM per `(groupId, epoch, keyId)`, fresh 96-bit CSPRNG nonce.
  - **AAD (`flash-group-e2ee-v1`):** length-prefixed binary encoding of `(groupId, epoch, keyId, senderId, msgId, sentAt, innerType)`.
  - **Author signature:** ECDSA P-256 (`crypto.sign(aad || nonce || ciphertext)`), verified against the directory-pinned identity public key of `senderId` so neither the Hub nor another group member can forge authorship.
- **Pairwise epoch key distribution (`GROUP_KEY_DIST_V1` inside `SEALED_V1`):**
  - `1|<groupId>|<epoch>|<keyId>|<b64url(keyBytes)>|<rosterVersion>|<sortedMemberCsv>|<creatorDeviceId>|<createdAtMs>`
  - Distributed exclusively via `HubSealing.seal` (`SEALED_V1`) to active group members with valid sealing keys; never sent plaintext on the Hub or in `GROUP_SEALED_V1`.
  - Only the key creator (`creatorDeviceId == localDeviceId`) distributes a `GROUP_KEY_DIST_V1` payload; receivers verify `dist.creatorDeviceId == fromDeviceId`.
- **Epoch rotation & compatibility rules:**
  - Any membership change (`add`, `remove`, `leave`, `rejoin`, or roster sync change) calls `onMembershipChanged`, marking prior epoch keys decrypt-only (`canSend = false`) and minting a fresh epoch key on the next send.
  - Simultaneous creations at the same `rosterVersion` break ties deterministically by `(rosterVersion, epoch, keyId)`.
  - Fail-closed policy: if any active member lacks a valid sealing key (`LEGACY_MEMBERS_PRESENT`), has an unconfirmed key change (`BLOCKED_KEY_CHANGED`), or fails identity pin verification (`BLOCKED_IDENTITY_MISMATCH`), sending fails closed (`HubChatBridge` refuses plaintext fallback) and surfaces an honest compatibility disclosure (`FlashHubNoticeKind.GROUP_E2EE_BLOCKED` / `GROUP_ENCRYPTED` in `FlashGroupSettingsSheet`). Unsealed inbound `GROUP_FRAME` / `LEGACY_GROUP` frames are rejected when group E2EE is active.

## Cross-department re-enrolment & hidden-department contactability (ADR-386, Phase 1 & Phase 4A)

- **Re-enrolment on existing `deviceId` (Phase 1):** `POST /api/v1/enroll` preserves `deviceId`, bumps `member.version` and `directory.currentVersion`, re-signs `OrgMemberStatement` with the new department, strips old department admin/group/pre-auth/join-request scope (`OrganizationDirectory.removeFromDepartmentScope` / `cleanupDepartmentTransition`), revokes prior bearer tokens, and closes any open relay session with `FLASH_KICK reason="re_enrolled"`. Startup `reconcileDirectory` repairs any mismatched `department_id` while preserving `displayName`.
- **Hidden-department `externalContact` switch (Phase 4A, D7):** `DepartmentBody` and `AdminDepartmentDto` add `externalContact: Boolean = false` (Migration 6). `PUT /admin/api/v1/departments/{id}` accepts `externalContact`-only updates from that department's `DEPT_HEAD` (other heads, other fields, or `{}` answer `403 ERR_FORBIDDEN`) or full updates from org admins, auditing `directory.department.external_contact` (`department`, `old`, `new`, `actor`). No new URL path was added (`docs/protocol-routes.txt` is unchanged).
- **Server enforcement (`ContactPolicy.mayContact`):** Symmetric predicate over cached device-to-department and department flags (invalidated on every directory write). Returns `false` iff sender and recipient are in different departments, at least one is in a hidden department, and that hidden department has `externalContact = false`. Refusals match "not found" without leaking membership:
  - `GET /api/v1/directory/people/{deviceId}` → `404 ERR_NOT_FOUND`.
  - `GET /api/v1/directory/members?deviceId=<id>` → `404 ERR_NOT_FOUND` unless caller and target share a hub-linked group (Q2b / `ERROR-1096`), in which case it returns a 1-element list with a redacted key-only `MemberDto` (`deviceId`, `subjectPublicKey`, `sealingPublicKey`, `sealingSignature` only; `departmentId = ""`, `displayName = ""`, `role = "MEMBER"`, `online = false`). `?groupId=<gid>` applies the same redaction to hidden-closed group mates.
  - 1:1 `FLASH_RELAY` (chat and hub-file tickets): `FLASH_ACK` with `status = REJECTED`, `reason = ERR_UNKNOWN_RECIPIENT` (mapped by clients to terminal `HubAckKind.REFUSED`, no retry storm).
  - `FLASH_CALL_SIGNAL` (new `action=invite` or non-active `callId`): `FLASH_ERROR` with `code = ERR_NOT_FOUND`, `message = "Peer is offline"`; active calls already started while contact was open continue through `answer`/`ice`/`hangup`.
  - 1:1 `FLASH_META` (`to` non-blank): dropped silently.
  - `MailboxQueue.enqueue` and 1:1 `FileStore` (`POST /api/v1/files` → `ERR_UNKNOWN_RECIPIENT`; `GET /api/v1/files/{id}` / `chunks/{index}` → `404 ERR_NOT_FOUND`): refused for 1:1 transfers while previously deposited mailbox items remain deliverable.
  - Hub-linked group traffic (`FLASH_RELAY` with `group`, `FLASH_META` with `conversationId`, group file routes) and announcements are exempt (Q2b).

## Device & admin display-name synchronisation (ADR-387)

- **Authoritative writer (`DeviceNameService`):** `hub_devices.name` is the single source of truth; `dir_members.display_name` is its directory projection. `DeviceNameService.setName` (per-device 64-stripe lock) cleans input via `HubNames.clean`, updates `dir_members.display_name` first via `OrganizationDirectory.registerMember` (bumping directory version by 1 and broadcasting `RelayFrameRouter.broadcastDirectorySync`, skipped cleanly when the device has no directory row), and updates `hub_devices.name` (and `name_locked_by_admin = 1` for `ADMIN` renames). Audits record `device.name.change` (`device=<8 chars> source=device|admin field=name`) without logging full names. Startup `reconcileDirectory` heals any drifted `dir_members.display_name` to `HubNames.clean(device.name)` once (`directory.name.healed count=N`).
- **Device rename (`PUT /api/v1/device/name`) & renewal (`RenewRequest.friendlyName`):** Authenticated strictly by device bearer (`principal.deviceId`; never accepts an ID from the request body). Returns `200` `DeviceNameResponse(name, locked)` (no-op on identical cleaned name with zero version bump/audit), `400 ERR_BAD_REQUEST` on undecodable JSON or empty-after-clean, `403 ERR_FORBIDDEN` if not `ACTIVE`, `409` `DeviceNameResponse(currentName, locked = true)` when admin-locked, `413 ERR_TOO_LARGE` over 64 KiB, and `429 ERR_RATE_LIMIT` with `Retry-After` (burst 10, 10/min per device). `RenewRequest.friendlyName` (`String? = null`) is excluded from `HubAuth.renewProofBytes` (`flash-hub-renew-v1`) and triggers a best-effort `DEVICE` rename on renewal without blocking certificate renewal if locked or invalid.
- **Admin lock & unlock:** `PUT /admin/api/v1/devices/{id}` calls `DeviceNameService(..., ADMIN)`, setting `name_locked_by_admin = 1` (`DeviceDto.nameLocked = true`, `MeDto.nameLocked = true`). `POST /admin/api/v1/devices/{id}/unlock-name` (`OWN` department scope) clears `name_locked_by_admin` (`device.name.unlock`) without altering the stored name.
- **Relay `FLASH_HUB_HELLO` presence-only rule:** `Hello.name` is cleaned via `HubNames.clean` (falling back to stored directory name or `principal.deviceId`) for session presence only; it never writes `hub_devices` or `dir_members` and never overrides an admin lock.
- **`HubNames.clean` rules (D3, Q2):** Shared cleaner in `:core:hub-protocol` applied by server and clients:
  1. Bounded prefix scan (`MAX_NAME_LENGTH * 4 = 512` code points) strips control characters (`< 0x20`, `0x7F`, `0x80..0x9F`), bidi overrides/isolates (`U+202A..202E`, `U+2066..2069`), zero-width/format chars (`U+200B`, `U+200E`, `U+200F`, `U+2060`, `U+FEFF`), and unpaired UTF-16 surrogates while collapsing whitespace runs to a single ASCII `' '`. `U+200C` (ZWNJ) is kept only between two letters or marks of the Arabic-script and Indic blocks, where it is part of the spelling, and removed everywhere else (SCH-05, ADR-407); a hub that predates this strips it, so such a name can differ until the hub is updated.
  2. Applies Unicode NFC normalisation (`Normalizer.Form.NFC`).
  3. Retains `U+200D` (ZWJ) **only** when immediately joining two emoji code points (`0x2300..0x23FF`, `0x2600..0x27BF`, `0x2B00..0x2BFF`, `0x1F000..0x1FAFF`, allowing trailing `U+FE0F` on the left emoji); strips `U+200D` everywhere else (limitation: non-emoji ZWJ scripts such as Indic/Arabic joining are stripped).
  4. Truncates to `HubContract.MAX_NAME_LENGTH` (`128`) Unicode code points without splitting surrogate pairs, strips any trailing `' '` or `U+200D` so `clean(clean(x)) == clean(x)`, and returns `null` if empty.
- **Backward compatibility (§5.3):**
  - *New Hub + old client:* old client omits `friendlyName` on renew and never calls `PUT /device/name`; its `Hello` name no longer mutates Hub state (old clients rename on the Hub only via Admin Console).
  - *Old Hub + new client:* `404`/`405` on `PUT /device/name` pauses Hub name sync until next app start without surfacing an error; local rename continues normally.

## ADR-405 · Direct look suggestion (lk1)

The Android and desktop chat hosts advertise `lk1` in HELLO caps. Only a current direct session advertising this feature may carry the frame. Apply normal direct-family encryption and downgrade rejection. Author and destination come from the authenticated session. There is no hub, group, radio or legacy text fallback.

`FLASH_LOOK 1|lk1-<48 lowercase hex>|<preset>|<custom>|<accent>`

ASCII, maximum 128 bytes. The first payload byte is version 0x31. The suggestion ID contains a 16-digit hexadecimal ordering prefix (monotonic within this sender process, seeded by sender milliseconds) and 32 random UUID hex digits. The preset is 1–24 lowercase ASCII letters or digits. Each colour is a dash or six uppercase RGB hex digits. Only custom requires and permits a custom colour. Gradient presets use built-in stops. No photo, path, device field, free text, extra field or unknown version. Unknown well-formed preset keys get Keep mine only.

Both sides check maySuggestLook (paired or allowed organisation peer) and an existing direct conversation. An offline offer waits in the durable outbox for a negotiated session. The receiver stores the greatest ID for the conversation and acknowledges even a duplicate with the existing direct delivery receipt. It also acknowledges, without storing, an offer it can never apply (no direct conversation with the sender, or a group), so the sender's outbox settles; an offer refused only because the session is not live gets no receipt and is retried (review 2026-12-17, MSG-02). A host that does not handle looks does not advertise `lk1` and does not offer to send one (ENG-03). Answer state and any per-chat settings change commit together. No answer is sent. Deleting a chat discards its local offer. No automatic change, including after reconnect.
