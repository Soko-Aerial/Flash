# Decisions

## ADR-367 — Independent join-link keys, per-leg call ICE resolution, and non-destructive desktop DB recovery

**2026-11-19.** Extends ADR-366 across Hub join links, off-LAN/mixed-route group calling, and desktop/continuity recovery:

1. **Independent join-link key lifecycle and durable tracking:** `HubGroupJoinLinks` seals v3 tokens with a dedicated `join-links.key` (retaining `join-links.prev.key` and `dataSecrets` as `fallbackSecrets`) so rotating `data.key` no longer breaks active v3 join links. Link IDs, optional `maxUses` consumption counters, and per-link/group revocations are persisted in `dir_group_join_links` (preserving reusable 24-hour `OPEN_IN_SCOPE` links when `maxUses` is omitted).
2. **Per-leg group call ICE resolution and credential renewal:** `CallCoordinator` and `FlashGroupCallSession` resolve `CallIceResolution` (`CallRouteCapabilities.resolveCallIce`) per remote `peerId` rather than passing `groupId`, allowing LAN legs (`IceTransportPolicy.All`) and off-LAN Hub legs (TURN + `mediaPolicy`) to coexist in one group call and refusing invalid off-LAN routes explicitly. `FlashCallSession` and `FlashGroupCallSession` proactively renew TURN credentials at 75% of `ttlSeconds` and issue `iceRestart` offers when configuration changes.
3. **Non-destructive desktop DB recovery and crash-safe checkpoints:** `ChatDbKeyStore.loadOrMintDeferred()` refuses to overwrite an existing unreadable `db-key.bin`, and `openEncryptedFlashDatabaseWithRecovery` preserves existing files on non-corruption errors, takes a forensic copy and probes a WAL-less copy with `PRAGMA integrity_check` to salvage intact history on WAL-only corruption, and quarantines unrecoverable stores to `.unrecoverable-<stamp>`. `FileContinuityCheckpointStore` persists before memory updates, uses recoverable `.bak` moves instead of pre-deleting targets, and prunes terminal/inactive checkpoints after 30 days or 1,000 entries while protecting active/referenced transfers.

## ADR-366 — Separate join-link validity from roster updates and scope announcement retries

**2026-11-19.** The directory stores a join-link revision when a group is created. A visibility or join-policy change replaces that revision and invalidates outstanding v2 tokens, even if an operator later restores the previous policy. Routine roster changes preserve the revision. The token remains sealed by the Hub, expires in 24 hours, and resolves for enrolled principals subject to current visibility and join policy. Existing v1 tokens retain the old roster-version check until they expire. Per-link revocation and consumption limits remain separate capabilities.

Announcement create retries are keyed by request ID, author kind and identity, and audience. The migration reconstructs recent mappings from their existing announcement rows. This preserves retries after upgrade and prevents one audience or publisher from receiving the result of another's submission.

The relay validates a group envelope's structure and binds its visible sender and destination to routing metadata. The receiving device authenticates the message and decrypts it with the group key. When the active policy prevents a queued row from being replayed, the Hub retires that copy and emits the existing dropped event to online senders.


## ADR-365 — Enforce Hub group policy before delivery and create the initial roster atomically

2026-11-18. The Hub rejects readable group relay sends under required encryption and excludes old readable copies from replay and spill while the policy is active. Server policy updates invalidate Android and desktop state. Clients bind policy to the current enrollment and restore required encryption and disabled personal links during a failed refresh.

Hub group creation submits the full initial roster in one request. Client retries reuse the draft's group ID. The Hub returns an existing result only for a matching creator and unchanged request. It validates every member before writing the group and roster. The existing Hub group route remains for older callers.

Shareable Hub directory group links use a separate `flash://g/2` credential, sealed by the issuing Hub and wrapped in the existing HTTPS group landing URL. The recipient must be enrolled in that Hub and its regular join policy still applies. Token expiry and group version prevent an old link from resolving indefinitely. Device and deployed-Hub acceptance are IFREV-01..06.

## ADR-362 — Recover desktop direct transfers with the existing encrypted store

2026-11-15. Desktop uses the shared Room adapter and existing encrypted database to restore transfer identity, retry state and retention. `FlashConfig.enableResume` controls the store in SDK hosts. Open the database before constructing the transfer repository and index durable rows before binding inbound sessions. With a database open failure, transfers continue in memory.

The receiver flushes new acknowledged data before recording coverage. Desktop uses the existing LAN continuity checkpoint's byte ranges to map saved progress onto the incoming chunk layout. It checks the destination and re-offer identity before reusing progress. A fresh desktop sender dispatcher waits for the receiver's replayed coverage before skipping bytes. The existing source identity checks and final SHA-256 verification still apply. Interrupted rows return as Retry, with no automatic sends at startup. Existing desktop versions did not persist these rows, so only transfers recorded by the new build can restore their UI state. No schema or wire version change. Device acceptance is DESK-RESUME-01.

## ADR-363 — Keep video playback inside the shared media viewer

2026-11-15. A single Compose viewer owns page navigation, playback state, system-player fallback, and attribution/actions. Android uses Media3 ExoPlayer with its TextureView binding for first-frame notification and composition beneath the viewer controls. The viewer keeps the local poster during prepare, releases the player when paging or dismissing, and pauses on host stop. Playback uses local file and content URIs. UI-018 records the design and the desktop backend comparison. ADR-364 adds Windows inline playback. Android acceptance is MEDIA-PLAY-01 and MEDIA-PLAY-02.

## ADR-364 — Windows Media Foundation inside the shared viewer

2026-11-15. Windows uses `IMFMediaEngine` in frame-server mode and the existing JNA runtime to open local files and control playback. A dedicated thread owns the Media Foundation and D3D11 resources for the active video. The bridge reads back BGRA frames with a 1280-pixel long edge for Compose to render with the same fit and controls as Android. Frame readback adds a copy. Keep the output bound and measure dropped frames, GPU and CPU usage on older hardware before raising it.

Windows supplies the codecs. The measured x64 Release bridge is 121,344 bytes and does not require a bundled decoder or Visual C++ runtime. UI-018 records the existing JCodec and bundled libmpv/libVLC alternatives. Retain the system-player action for unavailable Windows media components, unsupported files and other desktop operating systems. The [Media Foundation frame-server API](https://learn.microsoft.com/en-us/windows/win32/api/mfmediaengine/nf-mfmediaengine-imfmediaengine-transfervideoframe) was verified against Microsoft documentation on 2026-11-15. Runtime acceptance is MEDIA-PLAY-03.

## ADR-361 — Invite links carry the credential in the HTTPS fragment

Hub enrollment invitations use the issuing Hub's public HTTPS origin. Local group invitations use the Flash link origin configured into the app build. Both carry the original invite in an unpadded base64url fragment so the public landing server serves a static page without receiving an invitation credential. The clients reuse the existing parsers, trust checks and confirmation screens. Android can verify the configured hostnames, and other Hub origins use the browser's explicit Open in Flash action. Existing custom-scheme links remain supported. See [invite deployment](deploy/INVITE-LINKS.md).

## ADR-022 - Transfer profile tiering: FlashTransferProfile in FlashPerformanceMode, bounded buffer queues, and single-stream low mode

### Decision
1. **Extend `FlashPerformanceMode` with `FlashTransferProfile`:** Governs file-transfer concurrency (`streamCount`), base chunk sizes (`chunkSizeBytes`), per-worker queue depths (`feedBufferFrames`), shared redistribution queue depths (`sharedBufferFrames`), adaptive ceiling (`maxAdaptiveChunkSizeBytes`), video thumbnail permission (`allowVideoThumbnails`), image preview dimension cap (`maxImagePreviewDimension`), and target SQLite memory cache (`sqliteCacheSizeKb`).
2. **Low & Ultra-Low Mode Constraints:** On `LOW` hardware (RAM < 512MB, single/dual-core, 2.4 GHz radio, IoT/POS/wearables):
   - `streamCount = 1`: Eliminates multi-socket overhead and context switching.
   - `feedBufferFrames = 2`, `sharedBufferFrames = 4`: Caps in-flight queue memory to <250 KB heap.
   - `chunkSizeBytes = 32 KB` (or 64 KB baseline).
   - `allowVideoThumbnails = false`: Skips heavy JCodec video keyframe demuxing/decoding.
   - `sqliteCacheSizeKb = 1024`: Constrains SQLite cache to 1MB.
3. **High Mode Throughput:**
   - `streamCount = 4`, `feedBufferFrames = 16`, `sharedBufferFrames = 64`, `maxAdaptiveChunkSizeBytes = 1 MB`, saturating multi-gigabit and 5GHz LAN connections.
4. **Configurable Constructor Invariants:** `MultiStreamDispatcher` accepts `feedBufferFrames` and `sharedBufferFrames` as constructor parameters with fallback defaults, and `RealFlashTransferRepository` passes `performanceMode().transfer` into dispatcher construction.

### Context
User requested extensive documentation and multi-mode performance optimization, specifically addressing extreme resource-constrained devices below the baseline phone tiers.

---

## ADR-021 - Pause lifecycle rules: intent outlives the dispatcher, paused transfers are never failed, resume always un-gates

Amends ADR-018 §2 (cooperative dispatcher pause). ADR-018 stays valid; these are the invariants it was
missing, all found by auditing the reported "the transferring device cannot pause" defect (ERROR-018).

### Decision
1. **Pause is an INTENT, not a dispatcher call.** `RealFlashTransferRepository` records `pauseIntents`
   (a `ConcurrentHashMap.newKeySet()`) BEFORE it looks up `runningDispatchers`, and `executeSend` applies any
   pending intent when it registers its dispatcher (`applyPendingPauseOrStart`: check intent, else write
   `Transferring`, then re-check). `sendFile` returns before the dispatcher exists, so any design that
   requires a live dispatcher to accept a pause has a lossy window by construction.
2. **A paused transfer is never failed by a timeout.** A paused receiver deliberately stops ACKing, so the
   ACK-drain grace is not armed while paused and is DISARMED if a pause begins after it was armed; resume
   starts a fresh window. Pause duration is therefore unbounded, which is what users expect.
3. **A terminal outcome always wins over a pause.** `awaitUnpause()` returns as soon as the session's
   terminal deferred completes, and workers that observe a resolved transfer keep draining their feeds to
   closure without touching the wire. `send()` must be able to return while still paused.
4. **Resume un-gates unconditionally; remote pause does not gate.** The receive-side intake gate is
   session-wide, so gating on a *remote* pause would stall unrelated transfers' ACKs on the same socket while
   the peer has already stopped sending. Un-gating can never block anything, so RESUME always emits
   `IncomingControl(RESUME)` (idempotent). The gate itself is a SET of paused transfer ids, not a boolean.
5. **Resume trusts the wire, not the tracked state.** A live dispatcher that is `isPaused` (or still carries a
   pause intent) is resumable regardless of the `FlashTransferState` the UI shows.
6. **Paused telemetry is a hard zero.** While paused, published rate is `0.0` and ETA is `-1`; the rolling
   rate meter is `reset()` on resume so no window straddles the paused gap. Negative rates never leave the
   repository (`coerceAtLeast(0.0)`).

### Context
Pause was implemented as "flip the dispatcher flag if one exists". Because `sendFile` returns before
registration, the common Dev-Console/UI sequence (send, then pause) hit the window where no dispatcher
existed: the state flipped to Paused, `executeSend` overwrote it with Transferring, no wire frame was sent,
and bytes kept flowing - the reported symptom. Fixing only that exposed the rest: the drain grace killing
long pauses, `send()` parking forever when COMPLETE landed during a pause, and a receiver that stayed
intake-gated after resume (0 B/s with both UIs claiming Transferring). Full defect list in ERROR-018.

### Alternatives considered
- **Block `sendFile` until the dispatcher is registered** (so pause always finds one): rejected - it turns a
  fire-and-forget call into one that waits on a DAO query and a whole-file hash, and the race returns as soon
  as anything else is added before registration.
- **Cancel the job on pause and re-plan on resume:** rejected again here for the ADR-018 reason (loses
  receiver-authoritative ACK state) and because it makes "paused" indistinguishable from "failed" in the DAO.
- **Gate receive intake on remote pause too (symmetry):** rejected - the gate is session-wide, so it would
  stall ACKs for unrelated transfers sharing the socket. Asymmetry here is deliberate and documented.
- **Suspend the ACK-drain deadline by *extending* it instead of disarming:** rejected - any finite extension
  is a guess about how long a human pauses.

### Revisit when
The intake gate becomes per-transfer at the transport layer (then remote pause CAN gate symmetrically), or
pause must survive process death / a session reconnect (which needs the intent persisted in the DAO, not just
in memory - today a paused sender that is killed resumes as Queued and re-plans from the persisted done-set).

## ADR-019 - Multi-stream sender workers: one merged select loop over bounded queues

### Decision
`MultiStreamDispatcher` worker coroutines consume their own feed channel and the shared redistribution queue in a
SINGLE loop via `select { ownFeed.onReceiveCatching; shared.onReceiveCatching }`, instead of two sequential phases
(drain own feed, then drain shared). Queues stay bounded (`FEED_BUFFER_FRAMES = 8`, `SHARED_BUFFER_FRAMES = 32`).
Handing work back to `shared` is non-blocking (`trySend` + 5 ms poll) and gives up when the transfer resolved,
`shared` closed, or every channel is dead. All exit bookkeeping (`ownFeedsOpen`, `aliveWorkers`) lives in `finally`
behind idempotent release closures. Dead workers drain their own feed but never consume `shared`.

### Context
Bounding the queues (to cap memory on large files) deadlocked the dispatcher: with phase-separated consumers, a
worker blocked in `shared.send()` stops draining its own feed, so the materializer blocks on that feed, so survivors
never reach the phase that drains `shared`. Early `return` paths also skipped the `ownFeedsOpen`/`aliveWorkers`
decrements, so `shared` never closed and the terminal-resolution check never armed (ERROR-016 - the unit suite hung
forever; on device this would have stalled any transfer with a mid-flight channel death).

### Alternatives considered
- Revert to `Channel.UNLIMITED` (the pre-existing behavior): rejected - it only hides the deadlock and serializes an
  entire file into memory when the wire is slower than the disk.
- Keep phases but have dying workers drain their feed into `shared` before exiting: still deadlocks, since `shared`
  can be full while its only consumers are the workers still stuck in phase 1.
- Unbounded `shared` with bounded feeds: bounds the common case but leaves redistribution memory unbounded exactly
  in the failure scenario where frames pile up.

### Revisit when
Retransmit of sent-but-unACKed chunks is added (a dead worker would then requeue by index rather than by frame), or
profiling shows the 5 ms redistribution poll is material versus a dedicated redistribution consumer.

## ADR-018 - Transfer control plane on the wire: FLASH_XFER text frames + cooperative dispatcher pause

### Decision
1. Pause/resume/cancel are peer-visible: `RealFlashTransferRepository` emits `outgoingControl` intents that the host
   encodes as `FLASH_XFER` text frames (`FlashTextFraming.encodeFields` with `action` + `transferId`) on the peer's
   session; the receiving side maps them back through `onRemoteTransferControl(transferId, action)` and applies them
   to its own local transfer. `incomingControl` stays the LOCAL intake gate (receive-side backpressure).
2. Sender pause is COOPERATIVE, not job cancellation: `MultiStreamDispatcher.setPaused()` flips a `@Volatile` flag
   and `awaitUnpause()` (polled every `PAUSE_POLL_MS = 25`) is checked by the materializer per chunk and by each
   worker per frame. A paused transfer keeps its dispatcher, sockets, plan, and ACK bookkeeping alive.

### Context
Pausing only throttled the local side: the counterpart kept streaming (or kept waiting) with no idea the transfer
had been paused or cancelled, and cancelling a sender by cancelling its coroutine tore down channel state that
resume then had to rebuild from scratch, losing in-flight ACK accounting.

### Alternatives considered
- Binary control opcodes on the chunk channel: rejected - control must survive a saturated/paused data path, and the
  text channel is already the session's out-of-band lane (chat MSG/RCPT).
- Job cancel + full re-plan on resume: rejected - resume then re-sends confirmed chunks and cannot preserve the
  receiver-authoritative completion state.

### Revisit when
Control frames need acknowledgement/retry (currently fire-and-forget over a live session; a peer that reconnects
mid-pause is re-synced by the next progress/ACK exchange rather than by a replayed control frame).

## ADR-017 - Per-transfer random-access receive sinks + peer-routed stream channels (WS mesh hardening)

### Decision
1. `ReceivePipeline` accepts an optional `sinkFactory: (FileStart) -> ChunkSink` resolved once per accepted FILE_START; hosts bind each transferId to its own destination handle (`FileRandomAccessSinkHandle` via `RandomAccessChunkSink`, offset `index * chunkSize`). A new opt-in `ReceiveEvent.SessionStarted` surfaces session opens. Default behavior (single shared sequential sink, no event) is unchanged.
2. Inbound WS frames are delivered through bounded channels with **blocking sends on the read-loop thread** (TCP backpressure) instead of lossy `DROP_OLDEST` SharedFlows — dropped CHUNKs are un-ACKable and permanently stall multi-stream dispatch.
3. `StreamChannelFactory.open(channelId, peerDeviceId)` carries the intended recipient so every channel of a send routes to the correct peer; fallback to any live session only when peer is unknown.
4. WsConnection keepalive = 15 s application PINGs + 45 s SO_TIMEOUT: any 45 s inbound-silence window (half-open NAT) closes the connection.

### Context
First physical two-phone run of the ADR-016 swap produced unusable received files: the Dev Console sink appended chunks in arrival order while ADR-015 arrival is out-of-order by design (ERROR-015). The existing C5.9 policy types already provided offset-correct handles — they simply were not wired. Simultaneously, SharedFlow frame drops and the missing keepalive could hang transfers and mask dead peers.

### Alternatives considered
- Extending `ChunkSink.write(index, data)` with transferId/chunkSize: rejected — breaks every existing sink/test for information the pipeline already scopes per-session via a factory.
- Unbounded frame buffers: rejected — unbounded memory under sustained disk-behind-network load; backpressure belongs at TCP.
- Retransmit/NACK for lost chunks: unnecessary once drops are impossible at delivery level (loss now equals connection death).

### Revisit when
Multi-peer concurrent transfers need per-peer fairness across shared WebSockets, or EXP benchmarks show single-socket multiplexing bottlenecks (then: real N-socket streams per session).

## ADR-016 - Unified WebSocket Mesh Transport over Router and Hotspot (WsFlashNetwork + WsSession)

### Decision
1. Adopt full-duplex RFC 6455 WebSockets (`WsSession` / `WsConnection`) as the unified mesh transport for both instant chat messaging (UTF-8 text wire frames) and high-speed chunked file transfers (binary `ChunkFrame` payloads).
2. Operate symmetrically across both standard Wi-Fi Routers (via mDNS discovery on `_flash._tcp`) and Mobile Hotspots (via gateway/probe on `192.168.43.1`).
3. Wire inbound ACK and COMPLETE frames directly to active `MultiStreamDispatcher` instances, and inbound chunk data directly to `ReceivePipeline` with auto-flush to disk sink.
4. Provide structured diagnostic logging (`TAG_WS`, `TAG_TRANSFER`, `TAG_CHAT`, `TAG_DISCOVERY`, `TAG_DEV`) for real-time visibility in Android Studio and `adb logcat`.

### Context
Ad-hoc raw TCP sockets were prone to socket timeouts and single-direction bottlenecks. RFC 6455 WebSockets provide standardized framing, built-in keepalive ping/pong, immediate disconnect notifications (FIN/RST), and simultaneous multiplexing of text and binary channels without head-of-line blocking.

### Alternatives considered
- Raw TCP socket probes: rejected - separate sockets for discovery, chat, and files increased connection overhead and dropped on idle timeouts.
- HTTP REST + multipart upload: rejected - high overhead, no full-duplex signaling for real-time chat.
- WebRTC Data Channels: deferred - requires STUN/turn/signaling setup; WebSockets over LAN/Hotspot IP provide zero-dependency simplicity.

### Revisit when
Physical device multi-phone benchmarks on Wi-Fi Direct (P2P Group Owner) are compared against Hotspot/Router WebSocket mesh.

## ADR-015 - Multi-stream dispatch: dynamic claim loop (MPSCP-style), first-free end-game tail, one shared ACK mirror answered per arrival channel (C5.7)

### Decision
1. **Work distribution = dynamic on-demand claiming**, not static range/round-robin partitioning: each idle channel worker claims the next unsent chunk from a shared cursor (+ retry pool of chunks returned by dead channels). End-game: when remaining work <= K=8 chunks, the FIRST free alive channel becomes sole owner and drains the tail one chunk at a time; others park and take over only if the owner dies.
2. **One shared sender-side confirmed mirror** (`ResumeBitVector`, monotonic-union) guarded by a single state lock - never per-channel vectors, because receiver ACK batches may arrive on ANY of the N channels. Dedup: already-marked indexes are never re-counted; duplicate/overlapping batches idempotent.
3. **Receiver replies (ACK_BATCH/COMPLETE) travel down the ARRIVING channel** (liveness symmetry, per-path congestion honesty, no routing table). Terminal COMPLETE coordination frame is emitted EXACTLY ONCE by whichever thread first observes full coverage (CAS).
4. Stream count configurable 1..4, default 2 (plan C5.7); defaults stay provisional until EXP benchmarks on physical devices.

### Context
LocalSend v2 parallelizes only across FILES (`POST /upload` per fileId, called in parallel - https://github.com/localsend/protocol §4.2); within-one-file striping needs GridFTP/PFTP/MPSCP prior art (https://www.osti.gov/servlets/purl/1143126): PFTP's static round-robin lets a slow stream head-of-line block its whole share, while MPSCP's "next block to the first available stream" naturally load-balances. BitTorrent keeps end-game request depth minimal so the tail cannot strand behind slow peers (https://blog.libtorrent.org/2011/11/writing-a-fast-piece-picker/). Aggregate throughput is computed as ONE rolling 2 s window over TOTAL confirmed bytes (never summed per-stream rates).

### Alternatives considered
- Static range partitioning per stream: rejected - head-of-line blocking on slow streams, measured worse in PDT studies above.
- Round-robin pre-assignment: rejected - same slow-stream pathology without death-reclaim flexibility.
- Per-channel confirmed vectors merged later: rejected - fragmented truth; late/duplicate ACKs across channels become ambiguous.
- Broadcasting every ACK batch to all N channels: rejected - wasted writes and double-count risk; arrival-channel reply + any-channel ingestion is sufficient.
- Spreading the last K chunks across all channels (BitTorrent duplicate-request style): rejected for SENDER-side dispatch - duplicates waste upload bytes; single-owner tail gives deterministic drain with owner-failover.

### Revisit when
EXP-0XX device benchmarks (1 vs 2 vs 4 streams) land; K=8 and default streamCount may be retuned. Pause/cancel and stall timeouts are engine-layer concerns around `MultiStreamDispatcher.send`.

## ADR-014 - Chunked transfer framing v2: self-contained binary frames, per-chunk SHA-256 verify-before-write, monotonic-union resume vectors (C5.3-C5.6)

### Decision
1. Framing v2 is a **self-contained binary format** (FLSH magic + version byte 2 + type byte + u32 LE payload length; LE scalars; u16-length-prefixed UTF-8 strings), documented in full in ChunkFrame.kt KDoc and traveling as FlashEnvelope payloads. Types: FILE_START{transferId,fileId,fileName,totalBytes,totalChunks,chunkSize,fileSha256Hex} / CHUNK{transferId,fileId,index,data,chunkSha256raw32} / ACK_BATCH{transferId,fileId,indexes asc} / COMPLETE{transferId,fileId,verified}.
2. Per-chunk SHA-256 carried **raw 32 B** (not hex); receiver verifies BEFORE sink write (C5.5). Mismatch = Rejected(HASH_MISMATCH), never written/marked/ACKed - absence from ACK batches is the implicit NACK driving targeted single-chunk repair.
3. Resume state is a BitSet-packed bit vector (ResumeBitVector: wordCount LE + LE words) with **monotonic-union** 
econcile merge rule on both receiver and sender mirrors.
4. ACK batching fixed at every 32 distinct verified chunks (ReceivePipeline.DEFAULT_ACK_EVERY); COMPLETE emitted only when the vector completes, optionally gated by an injected whole-file digest re-check.

### Context
LocalSend v2 supplies file-level sha256 at prepare-upload and answers 422 on mismatch; BitTorrent pins piece-level independent hashes so corruption localizes to one re-requestable unit and resume state is a grow-only bitfield. Binary framing chosen because CHUNK carries up to 256 KB opaque bytes - JSON/base64 would inflate wire volume ~33%+ per chunk.

### Alternatives considered
- Single running whole-file digest only: rejected - cannot localize corruption or validate partial resume state without a second pass.
- Hex-encoded per-chunk hashes: rejected - doubles hash overhead (64 B vs 32 B) per chunk.
- Sequence-number-only ACKs (cumulative): rejected - cannot express holes for out-of-order/multi-stream arrival (C5.7).
- Sender-side random-access seek on resume: deferred - linear read-and-discard skip kept for v1 (flash read >> LAN throughput); SeekableSource reserved.

### Revisit when
Rust/desktop client implements the layout (compat test vectors then mandatory), or C5.7 multi-stream needs windowed/selective ACK semantics beyond the batch set.

## ADR-012 - CompositeDiscovery cross-radio dedup priority + presence grace window (P3/C3.9)

### Decision
1. Cross-transport endpoint dedup keeps the highest-priority radio's endpoint, fixed order LAN > WIFI_DIRECT > WIFI_AWARE > BLE (unknown names last). Loss of the top sighting falls back to the lower radio with an Updated event; Lost is emitted only when the LAST sighting disappears (hysteresis).
2. Presence sweeper default grace window = 30 s (`CompositeDiscovery.DEFAULT_GRACE_MS`), boundary `now - lastSeenAt >= grace` (exactly-at-window expires).

### Context
Same peer is visible on multiple radios simultaneously (e.g., LAN + BLE presence). UI needs ONE endpoint reporting the richest connectable path. Radios routinely miss mDNS goodbyes: RFC 6762 sec 10.1 goodbyes are TTL=0 records often not sent on crash/kill; record TTLs are 120 s (SRV/A/AAAA) to 75 min (PTR/TXT) per sec 10 - far too slow for chat-style presence.

### Alternatives considered
- Most-recent-sighting-wins dedup (recency over priority): rejected - would flap between paths as radios re-announce at different cadences.
- Grace = 120 s (mDNS SRV TTL): rejected - departure convergence up to 2 min unacceptable for presence UI.
- Emit Lost immediately on high-priority loss while lower radio alive: rejected - factually wrong (peer reachable) and causes Lost/Found flapping in UI.

### Why selected
Priority order mirrors transport-bandwidth reality and Android's own ranked-transport model (AOSP NetworkRanker policy flags, NetworkCapabilities transports, Nearby Connections Strategy tradeoffs). 30 s matches plan C3.5 example, rides out single missed announcements without long stale-presence windows.

### Revisit when
Real-device benchmarks (C3.11) show 30 s grace causing stale rows on networks with aggressive multicast filtering, or LAN/WFD throughput ranking flips on measured hardware.


## ADR-011 - D1 = Hilt; D6 = opt-in subtle sounds (default off); Phase P0 executed

### Decision
Owner approved (2026-08-22):
- **D1:** Hilt (2.60.1, KSP 2.3.11) as the DI framework. Graph lives in `:app` (`:core:*` modules stay DI-agnostic, constructor-injected), per plan C0.5.
- **D6:** Sound feedback = subtle synthesized procedural tones, **opt-in with default OFF** (settings toggle persists via DataStore in C1.5). Unblocks UI-040.
- Phase P0 executed same session: `FlashProtocol`/`FlashEnvelope`, `FlashLogger` ring buffer, `FlashTimeSource`/`FlashIdGenerator` (:core:common), Hilt graph skeleton + `FlashApplication`, GitHub Actions CI (C0.6), UI-040 sound system (`FlashSounds`) implemented in :ui:theme.

### Context
Hilt chosen over Koin (compile-time safety, standard tooling) and manual DI (brittle at scale); verified compatible with AGP 9.3.1/Kotlin 2.2.10 via research (Dagger ≥2.59 requires AGP ≥9 — satisfied). Sounds chosen opt-in/off to match reduce-motion philosophy (motion/a11y-first app) until owner opts in.

### Alternatives considered
Koin (runtime-only error detection), manual AppContainer (fine now, brittle later); asset-based sounds (ships binaries for what synthesis covers), default-on tones (rejected by a11y philosophy).

### Revisit when
Capability-flag version negotiation if a second protocol consumer appears (Windows/Linux client); sound call-site wiring when real messaging engine lands (C6).

## ADR-010 - Core upgrade decisions D2/D3/D4/D5 approved; plan v2 adopted

### Decision
Owner approved (2026-08-22) during the core-plan iteration session:
- **D2:** SQLCipher full-database at-rest encryption, key wrapped in AndroidKeyStore.
- **D3:** SHA-256 (java.security, zero deps) for chunk/message hashes and fingerprints.
- **D4:** Frame-level E2E implemented in C2 — ECDH P-256 → HKDF → AES-GCM per paired peer, layered on TLS.
- **D5:** Mesh relay is post-v1; v1 = direct P2P only (hop-count seams reserved).
- Plan `docs/core-upgrade-plan.md` rewritten to **v2**: fine-grained research-first steps, UI-dependency inventory, continuous identity-aware discovery, resilient network upgrades, multi-stream transfer, exhaustive messaging API surface.

### Context
UI roadmap complete on sample data; the finished screens define exact required inputs (`isVerified`, presence, typing names, transfer telemetry, pairing events). Core must be a reusable library (no app/UI deps) and every implementation step must begin with cited web research.

### Alternatives considered
Keystore-wrapped field encryption only (rejected — weaker than owner-approved full-database option); BLAKE3 (deferred — zero-dep SHA-256 sufficient until benchmarks say otherwise); mesh relay in v1 (rejected — scope).

### Revisit when
D1 (Hilt vs Koin vs manual) still needs explicit sign-off before C0.5; D6 (sound feedback) blocks UI-040. Benchmarks may revisit hash choice after EXP entries exist.

## ADR-009 - FlashText primitive: chat text renders through the design system, not material3.Text

### Decision
All Flash chat UI text renders through the new com.transfer.flash.ui.theme.FlashText composable, built on foundation-level androidx.compose.foundation.text.BasicText (the same non-Material tier as the composer's BasicTextField) and styled exclusively through FlashTypography tokens. Components implemented from UI-018 onward use FlashText; bare material3.Text must not appear in new chat UI code.

### Context
AGENTS.md 34 requires M3 as infrastructure only and every visible identity element Flash-owned. An audit of UI-018-022 + UI-025/026/027 found all icons, buttons, chrome, gestures, and shapes custom, but text was rendered via material3.Text (styled with Flash tokens). Text is user-visible identity, so it belongs behind a design-system primitive like color/shape/motion already are.

### Alternatives considered
- Keep material3.Text with tokenized styles - rejected for new code: leaves visible identity on an M3 component.
- Custom Canvas text rendering - rejected: unjustifiable cost; BasicText already provides non-Material text layout.
- Big-bang migration of existing components - deferred: accepted components (UI-003-016) migrate opportunistically when next touched.

### Consequences
- ui:theme gains FlashText.kt (no new dependencies).
- Pre-existing Material usages flagged for later cleanup: material3.IconButton in FlashReplyDock, CircularProgressIndicator in FlashFileIconBadge (both predate this ADR), HorizontalDivider, Scaffold.


## ADR-008 — Modular Multi-Library Architecture & Standalone Component Hosting

### Decision
Transition the Flash codebase from a single `:app` monolithic module into a suite of decoupled, standalone Android/Kotlin library modules (`:core:common`, `:core:discovery`, `:core:network`, `:core:transfer`, `:ui:theme`, `:ui:chat`, `:ui:transfer`) with `:app` serving as the runnable showcase application. Each library module will be independently buildable, testable, and publishable to Maven repositories via the Gradle `maven-publish` plugin under the group `com.transfer.flash`.

### Context
The owner requested that Flash's components be usable individually by third-party developers:
- Core networking & transfer libraries (headless discovery, socket sessions, WebSocket mesh, SAF file streaming) can be consumed without any Jetpack Compose or UI dependencies.
- UI components (Flash Pulse design system tokens, custom icons, message bubbles, chat list, composer) can be consumed independently with pluggable backend repositories.

### Alternatives considered
- Single-module architecture with package-level separation — rejected (cannot publish individual artifacts; risks accidental coupling between UI and low-level networking).
- Monolithic single SDK library (`flash-sdk`) — rejected (forces UI consumers to pull in networking/sockets, and forces headless users to pull in Compose runtime).
- Fine-grained multi-module library suite (`:core:*`, `:ui:*`, `:app`) — selected.

### Why this was selected
- **Independent Consumption**: Developers can pull `com.transfer.flash:core-transfer` for headless file transfer or `com.transfer.flash:ui-chat` for custom messaging UI.
- **Strict Layer Isolation**: Compile-time enforcement prevents UI components from referencing socket connections directly.
- **Hosting & Publishing Ready**: Standardized `maven-publish` configuration across all library modules enables automated releases to MavenCentral, JitPack, or GitHub Packages.
- **Scalability**: Allows future multiplatform targets (e.g. Kotlin Multiplatform / Desktop / CLI) for `:core:common` and `:core:network`.

### Revisit when
When preparing the first public Maven release or when extracting pure JVM/KMP modules for non-Android targets (Desktop/CLI).

---

## ADR-007 — Experimental WebSocket transfer side track (hand-rolled RFC 6455, multi-peer)

### Decision
An experimental WebSocket-based transfer path lives in `wstransfer/` (`WebSocketCodec`, `WsConnection`, `WsTransferServer`, `WsTransferClient`, `WsTransferManager`) plus `ui/transfer/WsTransferScreen.kt`. It is a **side track at the owner's request** and does NOT replace the main LAN/TCP+TLS protocol plan. The RFC 6455 codec (upgrade handshake, masking, frame parse/serialize, fragmentation reassembly) is hand-rolled in pure Kotlin; no new Gradle dependency was added.

### Context
The owner asked for WebSocket-based transfer that lets 3+ devices pair and connect to each other with simple file transfer, explicitly "not part of our main design". OkHttp 4.12.0 exists in the Gradle cache only as a leftover of the reverted Stream SDK experiment, and OkHttp's WebSocket is client-only — every Flash device must be both server and client, so OkHttp alone could not satisfy the requirement.

### Alternatives considered
- OkHttp WebSocket client + separate WS server library — rejected (two dependencies, client/server split, and OkHttp has no server).
- `org.java_websocket` (TooTallNate) — rejected for now (new dependency; keep zero-dep until this track proves useful).
- Extend line-based `LanSession` — rejected (owner explicitly requested WebSocket framing).

### Why this was selected
- Zero new dependencies (AGENTS.md dependency rule); codec is pure JVM and unit-tested (RFC 6455 reference accept-key vector, masked/unmasked round trips, 16/64-bit lengths, fragmentation, close/ping).
- Server (port 45822 preferred) + client on every device → any device can pair with any number of peers; peers keyed by device ID with outbound-preferred primary connection and inbound fallback, so a 3-device full mesh works.
- File bytes ride ordered binary frames between `FLASH_FILE_START` / `FLASH_FILE_END` text frames; receiver writes to `filesDir/ws-received/` and answers `FLASH_FILE_ACK` with byte-count verification.

### Revisit when
If this track graduates to the main design: add TLS (wss://), real pairing/trust UX, resume, hash verification, and reconcile with ADR-001's TCP session path. Also revisit the hand-rolled codec if extension support (compression) is ever needed.

---

## ADR-006 — Custom `FlashBubbleShape` concave tail geometry (UI-005)

### Decision
Message bubbles use a Flash-owned `Shape` (`FlashBubbleShape` in `ui/theme/FlashShapes.kt`) producing `Outline.Generic(Path)`: three circular corners plus one concave cubic-Bézier "pulse scoop" (8dp) on the sender-facing bottom corner, mirrored in RTL via `LayoutDirection`. Grouped messages (`TOP`/`MIDDLE`) are fully rounded 20dp. No third-party bubble library.

### Context
The master plan forbids generic `RoundedCornerShape` rectangles as final bubbles, and the provisional zero-radius-corner tail read as a broken rectangle. UI-005 required real grouped geometry with a distinct silhouette.

### Alternatives considered
- Zero-radius corner tail (provisional) — rejected (accidental look).
- SmartToolFactory/Compose-Bubble library — rejected (dependency for one path, canvas-shadow style conflicts with Flash no-shadow policy).
- `graphics-shapes` morphing — rejected for now; revisit only if UI-006 research justifies it.

### Why this was selected
Zero new dependencies; clips/borders follow the path; RTL-correct; one path per measure; gives Flash a silhouette detail not used by reference apps.

### Revisit when
UI-006 insertion animation research or UI-045 quality gate suggests morphing shapes.

---

## ADR-005 — Flash Pulse visual identity (UI-001)

### Decision
Flash premium chat UI uses the **Flash Pulse** design system: teal pulse accent (`#0D9488` light / `#1FB8A6` dark), graphite neutrals, spark amber for transfer/status only, layered dark surfaces (void + surface0–3). Tokens live in `ui/theme/`. Chat UI must not use `MaterialTheme.colorScheme` for visible styling.

### Context
UI-001 research compared Material You-as-primary, Stream-look scaffold (ADR-003 era), and an original palette. Owner requires distinct identity per ADR-004.

### Alternatives considered
- Material dynamic color as primary — rejected (brand loss).
- Retain Stream-look `#005FFF` blue — rejected (clone risk, wrong P2P story).
- Flash Pulse teal + graphite — selected.

### Why this was selected
Distinct from major messaging apps; supports local/P2P semantics; documented light + dark palettes; optional `dynamicAccent` tints accent only (UI-036 foundation).

### Revisit when
UI-045 quality gate or owner requests rebrand; UI-036 adds user-facing dynamic accent toggle.

---

## ADR-004 — Premium chat UI: research-first, custom Flash design system

### Decision
Flash premium messaging UI will be built component-by-component using a **research-first** workflow documented in `docs/ui/`. Material 3 is infrastructure only; the visible chat experience must use Flash-owned design, motion, icons, and interactions. No proprietary chat SDK/source (Stream etc.).

### Context
The product requires Telegram/Signal/WhatsApp-level polish with Flash's own visual identity and P2P-aware UX. Prior exploratory conversation UI exists but is provisional and must not bypass per-component research.

### Alternatives considered
- Continue Stream-look clean-room scaffold as final UI — rejected (does not meet originality/premium component bar).
- Copy Telegram/Stream visuals — rejected (legal and product identity).
- Single-pass Material 3 chat screen — rejected (generic, not premium).
- Research-first custom system with documented UI-001–UI-045 sequence — selected.

### Why this was selected
- Matches owner requirement for documented research per component.
- Keeps networking independent of UI.
- Enables continuity across AI sessions via `docs/ui/` and AGENTS.md §34.

### Revisit when
UI-045 quality gate passes and owner accepts premium chat UI for release; or if a licensed third-party UI kit is explicitly approved in writing.

## ADR-003 — Clean-room Stream visual parity; no Stream SDK or source incorporation

### Decision
Flash chat UI will match Stream Chat Android's premium conversation appearance through a Flash-owned design system and clean-room Compose components. Flash will **not** copy Stream source code, vendor Stream modules, or depend on Stream Maven artifacts.

### Context
The reference repo at `E:\Flash-reference-repos\stream-chat-android` is publicly visible but licensed under Stream.io's proprietary **Stream License**, not Apache/MIT. That license requires a Stream customer relationship, forbids sublicensing or distributing Stream source, and explicitly prohibits using Stream software to develop products that compete with Stream Chat (Section 6). Flash is a P2P LAN/Wi‑Fi Direct chat product and therefore falls under the competitive-use restriction.

### Alternatives considered
- Copy `stream-chat-android-compose` sources into Flash and adapt models — rejected (license + competitive-use).
- Add `io.getstream:stream-chat-android-compose` as a Gradle dependency — rejected (same license on published artifacts).
- Use Stream SDK with a Flash network adapter — rejected unless Stream grants a written competitive carve-out.
- Generic Material 3 dynamic theming — rejected (does not match Stream's fixed brand/chrome design system).
- Clean-room UI with side-by-side visual verification against the compose sample — selected.

### Why this was selected
- Keeps Flash legally independent while still targeting Stream-level visual polish.
- Separates presentation (`FlashChatTheme`, chat composables) from transport (`FlashChatRepository`, LAN protocol).
- Aligns with the project rule that the transfer/chat engine must not depend on third-party chat backends.

### Revisit when
- Stream provides explicit written permission for competitive incorporation, or
- Flash pivots to being a Stream customer app that uses Stream's hosted backend (unlikely for P2P goals).

## ADR-002 - Target SDK 36 for LAN MVP while local-network permission flow is unfinished

### Decision
Target SDK 36 for the current LAN MVP and remove `ACCESS_LOCAL_NETWORK` from the manifest.

### Context
Pixel 7 testing showed repeated `AppOps` errors for `ACCESS_LOCAL_NETWORK` and a system local-network device prompt while the app targeted SDK 37. Android documentation says `ACCESS_LOCAL_NETWORK` is required for target SDK 37+, while target SDK 36 and lower receive local-network access through `INTERNET` and should not declare the new permission.

### Alternatives considered
- Keep target SDK 37 and implement the runtime local-network permission immediately.
- Keep target SDK 37 and rely on the system-mediated local-network picker.
- Lower target SDK for the LAN MVP and revisit SDK 37 after the LAN path is stable.

### Why this was selected
- The current milestone is still validating LAN discovery and TCP reachability, not final platform permission UX.
- Removing the SDK 37 local-network permission path eliminates the Pixel 7 prompt/confusion during MVP testing.
- It keeps the app testable on current devices while preserving a documented revisit point.

### Revisit when
Before release or when bumping target SDK back to 37, implement and test the official local-network permission flow or system-mediated picker flow on Android 17+ devices.

## ADR-001 - Start LAN with NSD plus a TCP reachability probe

### Decision
Use Android NSD for LAN service advertisement/discovery and a small TCP probe before implementing full file transfer.

### Context
The project needs a reliable LAN baseline before Wi-Fi Direct. NSD proves that devices can find each other, while the TCP probe proves the advertised endpoint is connectable.

### Alternatives considered
- Implement full file transfer immediately.
- Add Wi-Fi Direct before LAN is stable.
- Use manual IP entry for the first milestone.

### Why this was selected
- It follows the project plan's LAN-first sequence.
- It creates a testable discovery and connection foundation without mixing in file I/O, TLS, pairing, or resume state too early.
- It keeps the transfer engine free from NSD-specific types by converting discoveries to `DiscoveredDevice`.

### Revisit when
After two physical devices repeatedly discover and probe each other on the same LAN, implement TLS handshake and one-file transfer.
## ADR-013 - Discovery mode wiring: interface default setMode, policy-scaled BOOST backoff, caps as informational TXT (P3.5-A/B)

### Date
2026-08-23

### Decision
1. FlashRadioTransport.setMode(DiscoveryModePolicy) added to the seam with a **no-op default body**; NsdTransport overrides it. CompositeDiscovery fans out blindly, so future radios (C3.6-C3.8) compile unchanged until they implement modes.
2. BOOST lowers the restart-backoff base by **scaling the injected delay provider** (provider(attempt) * policy.restartBackoffBaseMs / DEFAULT_BACKOFF_BASE_MS) rather than replacing it: injected test/production provider shape is preserved and the cap/maxAttempts stay untouched.
3. ECO duty cycle lives INSIDE the transport's own browse loop (scan burst -> stopBrowse -> idle -> repeat), knobs re-read per iteration; a conflated channel wakes an in-flight idle gap immediately on setMode. A maxDutyCycles constructor bound (default unbounded) exists purely for JVM-test determinism (module has no coroutines-test).
4. TXT caps is **informational only**: mDNS/DNS-SD is unauthenticated (RFC 6762), so advertised capability flags are never an access decision; enforcement is deferred to connect time (C3.10 seam). Inbound rule stays VERSION-only pre-directory.
5. GHOST advertise suppression returns Success(Unit) from startAdvertising as a documented no-op; the composite's isAdvertising consults the policy so state never claims visibility in GHOST.

### Context
Plan P3.5 workstream A (identity hardening) + B2/B3 (mode wiring); contracts FlashDiscoveryMode/DiscoveryModePolicy already existed.

### Consequences
- NsdTxtCodec encode now delegates to core TxtCodec (partial TODO(unify) closure; decode stays tolerant/local).
- statusMessage gains a [MODE] prefix (additive; suffix consumers unaffected).

### Revisit when
Multiple transports implement modes (fan-out semantics may need per-transport acks), or when pairing lands (fp8 becomes a pinning cross-check at C3.10, not just a hint).


## ADR-020 - Phase 8 app shell: dependency-free tab state, custom bottom nav, demo-state substitution contract

### Decision
1. Tab selection is SHELL state implemented as a stack reset: `FlashNavigationState.selectTab(destination)`
   replaces the whole UI-033 stack with one root entry. Tabs never push; Conversation remains the only
   pushed screen. No androidx.navigation adoption change (UI-033 deferral stands; revisit triggers unchanged).
2. Bottom chrome is `FlashBottomNav` (UI-046) � fully custom docked bar (spring indicator pill, icon pop,
   pulse-ring reselect, haptics via choke point). Material NavigationBar is permanently rejected for the
   final UI per AGENTS.md 34; glassmorphism/shader variants documented as rejected in bottom-nav.md
   (dependency cost / API 33+ only).
3. Pages consume DEMO STATE OBJECTS (`TransfersUiState`, `NearbyUiState`, `FlashSettingsModel`) whose shapes
   are declared FINAL now: engine wiring (C5/C3/C2/C1.4) must substitute data sources without changing page
   APIs. This inverts the usual order (engine first) deliberately so Phase-8 UI lands reviewable and the
   engine team gets frozen targets.

### Context
ui-page-plan PART 2 (owner-approved) ordered: shell -> pages -> engine substitution -> device verification.
Subagent outage forced direct implementation; research was still completed per-component before code
(bottom-nav/transfers/nearby/settings docs).

### Alternatives considered
- androidx.navigation + NavigationBar: rejected (34 prohibition on generic M3 chrome; dependency rule).
- Engine-flow-first wiring before any UI: rejected � blocks all UI verification on two-phone availability.

### Consequences
- Back from Conversation always lands on its tab root (predictable); cross-tab conversation continuity is
  intentionally lost until multi-root stacks are proven necessary.
- Demo states may drift if C5/C3 models change shape � changes then REQUIRE updating page-plan P3/P4/P5
  model declarations in the same commit.

### Revisit when
Two-pane expanded layout (UI-034 pass), deep links (notification -> conversation), or >6 destinations.


## ADR-022 - Publishing baseline: Apache-2.0 license + core compileSdk 35 (widest consumer reach)

### Decision
1. **License = Apache-2.0**, copyright "The Flash Project" (`LICENSE` + `NOTICE` at repo root). Resolves the
   Phase 1.1 owner decision.
2. **The published `core:*` modules compile at `compileSdk = 35`** (was 37). The app module and
   `targetSdk = 36` are unchanged; `minSdk = 24` (Android 7.0) is unchanged and already covers the owner's
   "down to Android 8 / API 26" goal. Resolves the Phase 1.3 owner decision.
3. **`net.zetetic:sqlcipher-android` pinned to 4.17.0** (from 4.18.0). 4.18.0 raised its AAR
   `minCompileSdk` to 37; 4.9.0-4.17.0 declare `minCompileSdk=1`. This is the only dependency that blocked 35.
4. **`NsdTransport` `onServiceLost` forward-compat pattern**: keep the API-34 no-arg `override`, demote the
   API-37 `onServiceLost(NsdServiceInfo)` to a non-`override` method so it compiles at 35 yet still binds the
   Android-17 framework method at runtime by JVM signature.

### Context
Owner wants the LAN-transfer engine published as a free, reusable library (GitHub -> JitPack -> Gradle) that
any developer can consume. compileSdk 37 (Android 17) + AGP 9.3.1 forced consumers onto bleeding-edge build
tooling; lowering the library's compileSdk to 35 widens the consumable toolchain to the AGP 8.7 era without
touching runtime behavior (compileSdk is a compile-time API ceiling, not a runtime floor). "Free" was the
owner's explicit goal - Apache-2.0 gives unrestricted commercial/derivative use plus a patent grant, unlike
the copyleft (GPL/LGPL/MPL) options that would deter embedding the library.

### Alternatives considered
- **MIT license**: equally permissive and shorter, but no patent grant and not the plan's assumed standard -
  rejected in favor of Apache-2.0's patent protection and ecosystem alignment.
- **GPL/LGPL/MPL**: copyleft obligations kill library adoption - rejected outright.
- **Keep compileSdk 37**: narrowest reach (AGP 9.3+/Gradle 9.5/Kotlin 2.2 required of every consumer) -
  rejected; the whole point of publishing is external consumption.
- **compileSdk 36**: viable fallback if a 35-incompatible dep had appeared. Only sqlcipher blocked 35 and a
  one-patch downgrade cleared it, so 35 (wider reach) stands. 36 is the fallback if a future dep floors at 36.
- **Lower minSdk/targetSdk too**: unnecessary - minSdk 24 already exceeds the Android-8 goal, and lowering
  targetSdk weakens the app's behavior contract for no consumer benefit.

### Consequences
- SQLCipher stays a patch behind latest; revisit if 4.18+ ships a needed fix. core:persistence only.
- compileSdk 35 means new Android-16/17 compile-time APIs are unavailable to core modules until a consumer
  base justifies raising it; none are currently used (highest runtime gates are API 33/34 with legacy paths).
- The NsdTransport method is intentionally not marked `override` - a future compileSdk bump to 37 should
  restore `override` and delete the no-arg variant only after confirming API 34-36 consumers are dropped.

### Revisit when
Phase 4 decides the final published module set (persistence may leave the transfer path entirely, removing
the SQLCipher constraint), or a consumer needs an Android 16/17 compile-time API, or the AGP/Gradle floor is
raised deliberately.

## ADR-023 - Published-ABI enforcement is `explicitApi()` (strict), not binary-compatibility-validator

### Decision
The kotlinx **binary-compatibility-validator** (BCV) plugin is **removed** from the build. The published
`core:*` ABI is instead enforced at the compiler by Kotlin **`explicitApi()` in strict mode**, enabled in
every `core/*` module. Phase 3 Task 3.1 (a checked-in `.api` dump per module) is therefore **withdrawn**;
Tasks 3.2/3.3 (explicit-visibility classification) fully deliver the phase goal on their own.

### Context
Task 3.1 planned to apply BCV at the root and commit `core/*/api/*.api` dumps as the reviewable source of
truth for the public ABI (feeding Phase 2.2 leak-detection). On execution the plugin (v0.18.1) applied
without error but registered **no tasks**: `./gradlew apiDump` and `apiCheck` both fail with "Task not
found". BCV wires its per-project tasks off the classic `org.jetbrains.kotlin.{jvm,multiplatform}` /
`kotlin-android` plugin's source sets. This project uses **AGP 9.3.1 with built-in Kotlin** and no classic
Kotlin Gradle plugin, so BCV finds no source sets to snapshot on the Android library variants and stays
inert. Its Android support has never targeted AGP's built-in-Kotlin variant model.

The phase's actual goal — "stop shipping the entire implementation as public API" — is achieved by
`explicitApi()` strict, which the compiler enforces on every declaration: no symbol reaches the ABI without
a deliberate `public` / `internal` / `@FlashInternalApi` decision, or the module fails to compile. That is a
stronger, always-on guarantee than a dump that can drift until someone reruns `apiCheck`.

### Alternatives considered
- **Keep BCV applied but inert**: dead plugin + `apiValidation {}` block implying ABI tracking that does not
  exist — misleading. Rejected; removed alias, `apiValidation` block, and the `libs.versions.toml` entry.
- **Add the classic `kotlin-android` plugin alongside AGP built-in Kotlin just to feed BCV**: two Kotlin
  toolchains in one build is fragile and risks version skew against AGP 9.3.1. Not worth a text dump.
- **Hand-maintain `.api` files**: no tooling to diff them against reality — worse than nothing.

### Consequences
- No committed `.api` baseline and no `apiCheck` gate. ABI regressions are caught at compile time
  (explicitApi errors) and in review, not by a mechanical diff. Acceptable for a single-owner library.
- Phase 3 acceptance is restated: **`explicitApi()` strict active and green in all 8 `core/*` modules**
  (common, messaging, engine, discovery, persistence, security, transfer, network — all verified green).
  The `apiDump`/`apiCheck` acceptance lines in PHASE-03 are superseded by this ADR.
- Phase 2.2 leak-detection loses its automated dump input; leaks are instead surfaced by explicitApi's
  "public-exposes-internal" (`EXPOSED_*`) compile errors, which force the promote-to-`api`-dep decision at
  the point of the leak.

### Revisit when
The build migrates to a classic Kotlin Gradle plugin (JVM/MPP/kotlin-android) — BCV would then register its
tasks and a committed `.api` baseline becomes worthwhile — or a maintainer team larger than one makes a
mechanical ABI-diff gate worth the tooling.

## ADR-024 - Persistence decoupling: transfer & security own storage ports; Room adapters live in core:engine

### Decision
`core:transfer` and `core:security` **no longer depend on `core:persistence`** (and therefore no longer
drag Room / SQLCipher onto their classpaths). Storage is inverted behind ports:
- `core:transfer` owns `TransferStore` (a plain `suspend` interface, zero Room types). `core:engine`'s new
  `RoomTransferStore` adapts `TransferDao`/`TransferChunkDao` to it. The repository takes a nullable
  `store: TransferStore?` — `null` means "run without persistence" (resume-across-restart disabled), the
  pre-existing DB-less behavior.
- `core:security` dropped persistence entirely by **deleting the unused `RoomTrustedStore`** adapter. It was
  `internal`, had no construction site anywhere, and was superseded by the SharedPreferences-backed
  `AndroidPreferencesTrustStore` that the app actually wires. The pin-decision logic (`TofuPolicy`) and the
  legacy-migration logic (`LegacyTrustMigration`, with `FlashTrustedPeer` relocated beside it) stay in
  security — they are pure, Room-free, and still tested.

### Context
The publishing goal is a lightweight `core-transfer` a LAN-only consumer can adopt without shipping four
SQLCipher native ABIs. Transfer's *direct* `implementation(project(":core:persistence"))` was the obvious
coupling, but removing it alone was insufficient: `./gradlew :core:transfer:dependencies` still showed
`androidx.room` + `net.zetetic:sqlcipher-android` because **`core:transfer → core:security → core:persistence`**.
Security's only persistence use was the dead `RoomTrustedStore`, so deleting it (plus security's direct
`libs.androidx.room.runtime`) severed the last edge.

Placing `RoomTransferStore` in `core:persistence` was impossible: `security → persistence` and
`transfer → security` mean a persistence-side adapter that touches transfer would form the cycle
`persistence → transfer → security → persistence`. `core:engine` already `api`s both transfer and
persistence and nothing depends back on it, so it is the correct home for both Room adapters.

### Consequences
- `./gradlew :core:transfer:dependencies` shows **no room / sqlcipher** on any configuration
  (releaseCompileClasspath and debugRuntimeClasspath both verified clean). Transfer's `.api` exposes only
  `TransferStore`, not DAO types.
- Removing persistence from security also removed the transitively-provided `kotlinx-coroutines`. Security
  now declares `libs.androidx.lifecycle.runtime.ktx` directly (same source the other core modules use for
  `Flow`/`StateFlow`) — no behavior change, just an explicit edge that was previously leaking in via Room.
- The app wires `store = RoomTransferStore(db.transferDao(), db.transferChunkDao())` in
  `DiscoveryEngineHolder`; the trust store there was already `AndroidPreferencesTrustStore`, so the sample
  app's behavior is unchanged (assembleDebug green).
- The C2.4 Room-pinning store is gone from the tree but recoverable from git history if that feature is
  ever wired; the reusable pieces (`TofuPolicy`, `LegacyTrustMigration`) were kept.

### Revisit when
A future feature genuinely needs a Room-backed trust store: reintroduce it as an adapter in `core:engine`
(implementing a security-owned port), never by re-adding `persistence` to `core:security`.



## ADR-025 - Voice/video calling: WebRTC media via shepeliev/webrtc-kmp, signaling over the WS mesh

### Decision
1. Add 1:1 voice/video calling as two new modules: `:core:calling` (headless call engine,
   `explicitApi()`, compileSdk 35 per ADR-022) and `:ui:callui` (Compose call screen,
   UI-050, see `docs/ui/calling-ui.md`). Both publish, as `core-calling` and `ui-callui`. The
   surface is two interfaces - `FlashCalling` (control plus the two signaling seams) and
   `FlashCallMedia` (read-only tracks and live quality metrics) - enumerated in
   `docs/architecture/public-api.md` SS7 and SS13.
2. `:core:calling` sits **outside** the `:core:engine` facade: `FlashEngine` has no `calls`
   property and `:core:engine` has no dependency on calling. A call needs a signaling channel
   the host already owns, runtime mic/camera grants, and a `microphone|camera` foreground
   service only an app's own manifest can declare - none of which `Flash.create` can supply.
   It also keeps ~30 MB of native WebRTC per ABI out of every app that never calls.
   **SUPERSEDED IN PART by ADR-033 (2026-09-11):** `FlashEngine` now has `calls` and `:core:engine`
   now depends on `:core:calling` — as `compileOnly`, so the "outside the facade" outcome this point
   was protecting (the host owns the engine, permissions and foreground service; WebRTC stays out of
   the umbrella's published metadata) is preserved without keeping calling unreachable.
3. Media transport: WebRTC via `com.shepeliev:webrtc-kmp:0.125.11` (M125, MIT; wraps
   `io.github.webrtc-sdk:android:125.6422.06.1`, BSD-3). Audio + video tracks over a
   `PeerConnection` with **empty `iceServers`** - Flash is LAN/hotspot-only, so host
   candidates suffice; no STUN/TURN is deployed or required.
4. Signaling: SDP offers/answers and ICE candidates ride the existing WebSocket mesh as
   text frames under a new `FLASH_CALL` prefix (see `docs/protocol.md` Calling section),
   encoded with `FlashTextFraming` exactly like chat/pairing frames, with the SDP body
   **base64-encoded** (RFC 4648) so no escaping or trimming artifact can corrupt it
   (ERROR-024); decode accepts raw text too, for builds that predate the change. ICE
   candidates are trickled with buffering until the remote description is set (webrtc-kmp
   sample pattern).
5. Call lifecycle: `CallCoordinator`, in `:core:calling`, is the `FlashCalling`
   implementation - process-level, mirroring the `DiscoveryEngineHolder` holder pattern - and
   owns one `FlashCallSession` at a time. States are DIALING -> RINGING -> CONNECTING ->
   ACTIVE -> ENDED, where a failure is an `endReason` on ENDED rather than a separate state,
   so the UI has one terminal branch to render. A second invite arriving while a call is live
   is auto-declined "busy" rather than queued, so the other caller's UI never hangs on DIALING.
6. Android compliance: the call runs inside a dedicated foreground service with
   `microphone|camera` types, started **while the app is foreground** (user taps call /
   answers from the incoming-call notification) - the only legal way to start a
   microphone/camera FGS under the while-in-use restrictions. `Notification.CallStyle`
   (API 31+) styles incoming/ongoing call notifications; pre-31 falls back to a standard
   FGS notification. CAMERA + RECORD_AUDIO runtime permissions are requested at call time
   (webrtc-kmp throws `CameraPermissionException`/`RecordAudioPermissionException` from
   `getUserMedia` if missing).
7. Audio routing is the app's job, not the module's (webrtc-kmp ships no `AudioManager`
   policy), and it is load-bearing rather than cosmetic: `FlashCallAudioRouter` in `:app`
   takes voice-communication focus, then sets `MODE_IN_COMMUNICATION`. Without the mode the
   platform treats the call as media playback - no hardware AEC on capture, a long playout
   buffer, and the earpiece is not even a routing candidate. Focus is requested *before* the
   mode because from Android 12 an app owning neither focus nor a telecom call may not set it.
   Routing priority with the speaker off is Bluetooth SCO -> BLE headset -> hearing aid -> USB
   -> wired -> earpiece, re-applied from an `AudioDeviceCallback` so a mid-call hot-plug moves
   the audio. Bluetooth is version-split: API 31+ uses `setCommunicationDevice` (which brings
   SCO up as a side effect), below 31 SCO is started by hand and `setBluetoothScoOn(true)` is
   deferred until the headset broadcasts CONNECTED - setting it early is the classic silent-
   Bluetooth bug. The router is attached for every state except RINGING (exclusive focus would
   silence the incoming-call ringtone) and ENDED, and every platform call is best-effort:
   `MODIFY_AUDIO_SETTINGS` is required and OEM HALs refuse mode changes in undocumented states,
   so a call with mediocre routing must still beat a crash.
8. Latency and quality knobs, all of them chosen because the wrapper exposes no API for them:
   the low-latency audio device module is configured once before any `PeerConnectionFactory`
   exists (after that the default ADM is permanent for the process); SDP is rewritten
   symmetrically on local *and* remote descriptions for Opus `ptime=10` + `minptime=10`, pinned
   inband FEC and DTX off, plus `x-google-start/min/max-bitrate` at 2500/600/8000 kbps; capture
   is requested at 1920x1080@30 with `DegradationPreference.MAINTAIN_FRAMERATE` and an explicit
   sender bitrate window, so a constrained link sheds *resolution* (1080p -> 720p -> 540p) and
   keeps 30 fps; `getStats()` is sampled once a second and published through
   `FlashCallMedia.stats` for the in-call quality badge.
9. Call log rows: when a session terminates the coordinator emits a `FlashCallLogEntry` through
   an `onCallLog` callback and the host writes the chat row itself. Both devices already hold
   every field when a call ends, so each derives its own row - no new wire frame, and no
   `core:calling` -> `core:messaging` dependency (the ADR-024 inversion).

### Context
Flash's chat and file transfer already run over the WS mesh (ADR-016). Calling is the
last major real-time feature. WebRTC is the only practical way to get Opus audio + VP8/H264
video with jitter buffers, echo cancellation, and hardware codecs on Android without
writing a media stack. ADR-016 deferred "WebRTC Data Channels" for *file transfer* because
WS already covers it - that deferral stands; this ADR is about *media*, a different use
case where WebRTC is the right tool and WS is only the signaling channel.

### Alternatives considered
- Raw audio over WS (PCM/G.711 chunks): rejected - no echo cancellation, no jitter
  buffer, no video path, 10x the bitrate of Opus; would need a media engine anyway.
- `webrtc-sdk:android` (prebuilt Google artifacts) directly: rejected - Java API only,
  verbose SDP/callback plumbing; webrtc-kmp wraps the same native stack with suspend +
  Flow APIs and multiplatform surface, MIT-licensed, actively maintained (M125, 2025-09).
- `stream-io`/proprietary calling SDKs: rejected - ADR-003 clean-room rule; cloud
  dependency contradicts Flash's serverless P2P premise.
- SIP/RTP stacks (e.g. pjsip): rejected - far heavier, telephony-oriented, no video
  story as clean as WebRTC's.

### Consequences
- New dependency `com.shepeliev:webrtc-kmp:0.125.11` (+ transitive
  `io.github.webrtc-sdk:android:125.6422.06.1`, ~30 MB native ABIs). App-only consumers
  of `:core:calling` pay this cost; the other core modules stay WebRTC-free.
- webrtc-kmp auto-initializes via androidx.startup (`WebRtcInitializer`); no manual init
  call needed. `WebRtc.rootEglBase` backs the video renderers.
- Known dexing hazard with the WebRTC AAR (Egl14 `NoSuchMethodError`, Google issue
  265195801): if `:app` dexing fails, add `android.useFullClasspathForDexingTransform=true`
  to `gradle.properties`.
- SDP offers are ~4-8 KB text frames - fits the WS text frame path fine (chat already
  sends multi-KB messages), and base64 grows them by a third with no protocol change.
- Only `:app` routes `FLASH_CALL` frames: `DiscoveryEngineHolder.handleInboundText` tries
  `CallFrameCodec.decode` first (calling is the most latency-sensitive frame class) and hands
  the text to `CallCoordinator.onInboundText`. `:core:engine`'s own `handleInboundText` has
  **no** call branch and cannot have one - it does not depend on calling - so a library consumer
  wiring calling on top of `Flash.create` must chain `onInboundText` itself, which is exactly
  what that method's boolean return is for.
- `FlashCallMedia` exposes webrtc-kmp's `VideoTrack` directly. This is the one place Flash
  lets a third-party type through a published boundary: a renderer has to be handed the real
  track, and any wrapper would have to expose it again to be useful. `:core:calling` therefore
  `api()`s webrtc-kmp and `:ui:callui` `api()`s `:core:calling`, so both the type and
  `SurfaceViewRenderer` resolve for a downstream consumer.
- **Not implemented: the trust gate.** This ADR originally required calls only to
  paired/trusted peers. Nothing in the shipped path checks trust - the call buttons live in the
  conversation header, and inbound `FLASH_CALL` frames are routed for any peer with a live WS
  session. The practical bound today is "reachable on the LAN and connected", not "paired".
  Adding it means gating `startCall` and the inbound invite on `FlashTrustStore`, which
  `:core:calling` cannot reach without a new port; until then the gap is real and stated here
  rather than implied to be closed.

### Revisit when
- Wi-Fi Direct transport lands: verify host-candidate ICE still connects over the P2P
  group interface (expected yes; both peers are on-link).
- The trust gate is closed: decide whether `:core:calling` takes a trust port (a
  `(peerId) -> Boolean` predicate consulted by `startCall` and the inbound invite) or whether
  gating stays the host's job. A port keeps the policy testable on the JVM; leaving it to the
  host keeps the module free of a security dependency.
- Remote-relay or internet calling is ever considered: STUN/TURN and a rendezvous server
  become mandatory; this ADR's LAN-only ICE assumption breaks.
- Group calls: multi-peer topology (mesh vs SFU) needs its own ADR.

## ADR-026 - Duplicate-session tiebreaker: deterministic originator-id comparison resolves connect glare

### Decision
When `WsFlashNetwork.registerSession` finds a duplicate session for the same peer with
**equal** transport rank, the incumbent is no longer chosen by arbitrary arrival order (a
coin flip from the two phones' perspective). Instead both ends of the same TCP pair apply
the same deterministic rule:

> Keep the session whose *originator device id* is lexicographically smaller. Originator is
> `localDeviceId` for outbound sessions, `peerDeviceId` for inbound sessions.

`WsSession` carries a new `isOutbound: Boolean = false` flag so the session manager knows
which side originated the socket. Because A's outbound *is* B's inbound (same TCP pair),
both phones observe the same two ids and compute the same winner, so the surviving socket
stays live on both sides.

The auto-connect sweep additionally skips peers with an in-flight reconnect
(`isReconnectInFlight`) so the two dial engines (gated 5s sweep and the #18 reconnect
engine) never race the same peer in the first place.

### Context
After a session drop, both the gated 5s auto-connect sweep and the ungated #18 reconnect
engine dial the same peer; both phones dial each other → connect glare. Each
`registerSession` runs under its own per-process `registryLock` (no cross-device
coordination), so each admits its own outbound dial first; the peer's inbound dial hits
`SessionHardeningPolicy.resolveDuplicate` with equal LAN rank (0=0) → `KeepExisting` → the
inbound socket is closed. The tie was a coin flip: ~50% of the time A keeps its outbound
(TCP pair #1) while B keeps its outbound (pair #2) — but pair #1 is B's inbound (B closed
it) and pair #2 is A's inbound (A closed it). Both surviving "sessions" sat on dead sockets
→ both scheduled reconnect → glare again → infinite ~2s storm ("WS connecting" storms,
"cannot reach" errors, online/offline flicker). Full root cause in ERROR-023.

### Alternatives considered
- **Keep the coin flip (status quo):** rejected — it is the bug. No data existed to break
  the tie deterministically.
- **Prefer the inbound (newer) session unconditionally:** rejected — both devices would
  then keep their *inbound* sockets (each device's inbound is the other's outbound, which
  the other device closed) → the mirror-image dead-socket storm.
- **Prefer the outbound unconditionally:** rejected — symmetric deadlock for the same
  reason in reverse.
- **Compare transport-level tiebreakers (port numbers, connection timestamps):** rejected —
  not shared/consistent across both devices; only device ids are common to both endpoints
  of a TCP pair.
- **Coordinate glare across devices (e.g. a lock frame):** rejected — adds a round trip to
  every connect and a failure mode (lock lost); the pure-deterministic rule needs no
  coordination.

### Why originator-id comparison was selected
Device ids are the only datum both endpoints of a TCP pair share and agree on, and the
comparison is stable across reconnects. Both ends compute the same winner with no extra
wire traffic and no timing dependence. `SessionHardeningPolicy.resolveDuplicate` keeps its
`KeepExisting` on equal-rank behavior (stability wins when there is no glare); the glare
tiebreaker is layered on top for equal-rank duplicates specifically.

### Consequences
- `WsSession` gained `isOutbound`; `registerSession` applies `resolveGlareTie` for
  equal-rank duplicates. `SessionHardeningPolicy` KDoc documents the layered rule.
- The sweep dedup (`isReconnectInFlight` skip) reduces the number of simultaneous dials, so
  glare becomes rarer even before the tiebreaker engages.
- A glare regression test (`testConnectGlareConvergesOnSingleLivePair`) asserts exactly one
  live session per side, A holds outbound (smaller id), B holds inbound, message
  round-trips, no reconnect storm.

### Revisit when
Cross-device session coordination (e.g. a connection-ownership frame) is ever built, or if
a multi-link transport makes "same TCP pair" no longer the unit of comparison.

## ADR-027 — Base64-encode SDP in call frames to harden the text-framing transport

### Decision
`CallFrameCodec` (the `FLASH_CALL` wire codec) base64-encodes the `sdp` field of
Offer/Answer frames on encode and base64-decodes on decode. Encoding uses a new
pure-Kotlin RFC 4648 codec in `core/common` (`Base64.kt`); decode tries base64 first and
falls back to raw text for legacy pre-hardening peers. `FlashCallSession` additionally
wraps every set-SDP flow in try/catch so a native failure ends the call cleanly instead
of crashing the process.

### Context
Both phones crashed with `java.lang.RuntimeException: Setting SDP failed:
SessionDescription is NULL.` the moment a call was accepted. Disassembly of webrtc-kmp
0.125.11 (`PeerConnection$setSdpObserver$1.onSetFailure`) proved the message is
libwebrtc's native JNI error, emitted when the `org.webrtc.SessionDescription`'s
`description` is null/empty at JNI-call time or fails native SDP parse. Our API usage was
correct (verified against the same bytecode). The SDP rides the WS mesh as a
`FLASH_CALL` text frame through `FlashTextFraming`, which escapes only `%`/space/`=`
and does `text.trim().split(' ')` — whitespace/multi-line SDP is precisely the payload
that framing can corrupt (ERROR-024).

### Alternatives considered
- **Fix the framing layer (escape CR/LF, no global trim):** rejected as the primary fix —
  `FlashTextFraming` is shared by chat/pairing frames and its quirks are load-bearing for
  those; changing it risks regressing discovery/chat. Base64 isolates the fix to calling
  with zero framing changes.
- **`android.util.Base64` / `java.util.Base64`:** rejected — `core/common` is pure JVM
  with `minSdk 24` + `explicitApi()`; Android's codec breaks JVM unit tests and
  `java.util.Base64` requires API 26+. Pure-Kotlin base64 is the only option that keeps
  `CallFrameCodec` tests running on the JVM.
- **XML/JSON envelope for SDP:** rejected — far heavier for a LAN-only 4-8 KB payload;
  base64 is whitespace-free by construction and trivially reversible.

### Consequences
- `CallFrameCodec` Offer/Answer frames carry base64 SDP; `decodeSdp` handles both base64
  and legacy raw payloads (real SDP starts with `v=0`, not valid base64, so the fallback
  is unambiguous in practice).
- `FlashCallSession` SDP flows are exception-hardened: `CancellationException` rethrown,
  everything else logged + `end(ERROR, notifyPeer=true)`.
- Round-trip tests assert SDP survives encode→decode **byte-for-byte**.
- Wire format is no longer backward-compatible for Offer/Answer SDP content, but legacy
  peers still decode (raw fallback) — no coordination required to upgrade.

### Revisit when
A native set-SDP failure is reproduced on device with diagnostics and the real
corruptor (if any framing edge case remains) is identified; or if the transfer protocol
ever moves to binary frames (ADR-014-style) where SDP can ride as opaque bytes directly.

## ADR-028 — Three device performance tiers, auto-detected each boot, delivered to every consumer as a lambda

### Decision
`:core:common/perf` owns a single `FlashPerformanceMode` enum — `LOW`, `MEDIUM`, `HIGH` — and each
constant carries the whole envelope for that tier: a `FlashVoiceProfile` (Opus `ptimeMs`, DTX), a
`FlashVideoProfile` (capture size, fps, bitrate seeds), a `FlashTransportProfile` (eight keepalive /
recovery timings) and two UI verdicts, `reduceMotion` and `minimalChrome` (both `this != HIGH`).
`HIGH`'s numbers are the pre-tiering constants verbatim, so that tier is provably a no-op.

Four rules govern how the tier is obtained and consumed:

1. **Auto-detected, never persisted.** `FlashPerformanceClassifier` reads a platform-free
   `FlashDeviceProfile` (RAM, API level, screen pixels, CPU cores, codec support) once per process. Any
   one **hard gate** is conclusive for `LOW`; the weaker signals only demote to `MEDIUM` once **two**
   agree; unknown values never demote. An **unset** preference *is* auto — there is no first-run flag.
2. **The user can pin a tier, and null means auto.** `FlashPerformanceMode?` in DataStore;
   `fromKey` maps `"auto"` and any unrecognised token to null.
3. **Consumers read a lambda, never a stored value.** `() -> FlashPerformanceMode`, defaulted to
   `{ HIGH }`.
4. **For the UI, the tier is a floor, not a vote.** `FlashMotionPolicy.resolveReduceMotion` is
   `mode.reduceMotion || (overrideForcesReduce ?: systemReduceMotion)`.

### Context
Field testing on a BelFone SCP810 (2 GB, API 27, 480x640, 2.4 GHz-only, no 802.11k/v/r) on a mesh
Wi-Fi produced lag, lost connections and large latencies, while a Pixel 7 and an Infinix X6882B on the
same network were fine at long distances (EXP-006, ERROR-033). Voice-only calls still lagged at
25 kbit/s of speech, which rules out bandwidth: the constraint is the **packet rate** against 802.11's
largely fixed per-frame airtime cost. Meanwhile video capture was `1920x1080@30` on every device,
unconditionally — ≈62 Mpixel/s of CPU work on a handset whose own display is 480x640, spent upstream
of the encoder and therefore invisible to both existing adaptive mechanisms. The app had exactly one
performance profile and it was written for the phones in the developer's hand. The owner asked for
three modes that "detect automatically on first run", with animations off and "extreme minimalist" UI
for the lower two, and video capped at "540p and below".

### Alternatives considered
- **Keep one profile and lean harder on the existing adaptive mechanisms.** Rejected: WebRTC's
  `MAINTAIN_FRAMERATE` degradation and Flash's own `CallQualityGovernor` (ERROR-031) both act on the
  **encoder**. The capture-side megapixels and the per-packet header tax are upstream of it and are
  paid whether or not the encoder sends a byte. Reactive control cannot recover a cost already spent.
- **Lower the Opus bitrate again.** Rejected on arithmetic: at 25 kbit/s of speech the RTP+UDP+IP+SRTP
  headers alone were ~40 kbit/s at 100 packets/s. Halving the payload barely moves the airtime bill,
  because the bill is per frame. `ptimeMs` is the knob; bitrate is not.
- **Persist the detected tier on first run behind a first-run flag.** Rejected as a mechanism that must
  be maintained and can go stale. An unset preference already *is* auto and auto is re-resolved every
  boot, so a device that gains a capability — or an OEM update that fixes an under-reported
  `totalMem` — is simply re-read. A persisted verdict would also survive a build whose classifier
  thresholds changed, which is the worst case: silently wrong and invisible.
- **A `FlashPerformanceMode` value injected at construction instead of a lambda.** Rejected: a tier
  change (auto-detect resolving, or the user pinning a mode) must reach the *next* call without
  re-wiring anything, and `:core:calling`/`:core:network` must keep knowing nothing about DataStore
  (ADR-024). A lambda satisfies both; a value satisfies neither.
- **Treating the tier as one more input to the reduce-motion decision.** Rejected: on hardware that
  earns `LOW`, the animation **is** the jank, so the tier must win over both the platform's animator
  setting and the user's own preference. Hence a floor rather than a vote. The inverse — letting a user
  *force* motion on at `LOW` — was considered and dropped: it exists only to let someone make their own
  device worse.
- **A symmetric ratio, e.g. "scale everything by 0.5 on weak devices".** Rejected: the three costs move
  independently. `LOW` drops to 360p **15** fps (pixels/s is the binding constraint where there is no
  usable hardware encoder) while its Opus frame goes *up* to 60 ms (packets/s is the binding constraint
  on the radio). One scalar cannot express that.
- **Demoting to `MEDIUM` on a single weak signal.** Rejected: `MEDIUM` disables animation everywhere,
  and one under-reported figure should not cost every user their UI. Hence the asymmetry — hard gates
  are conclusive alone, weak signals need two.

### Consequences
- `:core:calling` reads the tier for capture size (`getUserMedia`), Opus packetization, stats cadence
  and the ICE-restart floor; `:core:network` reads it for keepalive cadence, the link-change probe
  window and the reconnect ceiling (8 s at `LOW`, down from 30). `:core:persistence` gains a
  `performance_mode` key. None of them gains a dependency.
- The UI half is one change at one place: `MainActivity` resolves the boolean and passes it to the app's
  single `FlashTheme(...)`, which reaches all ~26 existing `FlashTheme.motion` call sites at once.
  `FlashTheme` also gained `minimalChrome`, deliberately **distinct** from reduce-motion because a
  drop-shadow costs the same on a still frame as on a moving one. A `minimalChrome` call site must draw
  the flat equivalent, never nothing: it is a budget for ornament, not for information.
- `:ui:theme` depends on `:core:common` with `implementation`, not `api`, and `FlashMotion`'s
  constructor is `internal`. So the tier cannot cross that seam as a type — only as a resolved
  `Boolean`, through the new `rememberFlashMotion(reduceMotion)` overload. This is why the policy lives
  in `:core:common` as a pure function, which also makes it testable.
- Settings gains a PERFORMANCE section with **four** segments, because "Auto" is not a fourth tier but
  the absence of a pin and has to be reachable again after pinning. Its subtitle is derived from the
  profile values, so the user-facing description of what a tier costs cannot drift from what it does.
- Classification happens on real hardware and can be wrong. `FlashPerformanceVerdict.reason` carries the
  deciding evidence and is logged at boot, and the pin exists as the escape hatch — including for the
  case auto-detect structurally cannot see, which is the **link** rather than the handset.

### Revisit when
A device below `LOW` is actually in hand — the owner named "devices lower than the Belfone, and
possibly an Android watch", and a watch tier would be voice-only by construction rather than a fourth
set of numbers. Also revisit if the classifier is ever observed misclassifying a real device (the
thresholds are the guessable part and should move with evidence, not with taste), or if a runtime signal
worth trusting appears — sustained thermal throttling, or a measured encoder throughput — at which point
the tier could become dynamic rather than boot-time. Do **not** revisit by adding a fourth enum constant
for a device nobody has measured.

## ADR-029 — Per-endpoint SDP asymmetry: `tuneLocal` asserts our tier, `tuneRemote` reconciles the peer's

### Decision
`CallSdp.tune()` is replaced by two functions with different jobs:

- **`tuneLocal(sdp, mode)`** writes *our* tier into the description we are about to send: `a=ptime:`,
  and `minptime`/`usedtx` merged in place into the existing Opus `a=fmtp:` line, plus the tier's
  `x-google-{start,min,max}-bitrate` on each video codec.
- **`tuneRemote(sdp, mode)`** reads the peer's description as a *declaration* and reconciles it against
  ours by taking the **longer** Opus frame and the **smaller** bitrate ceiling of the two.

Non-Opus payload types and the `red`, `rtx` and `ulpfec` lines are left alone by both.

### Context
The pre-tiering `tune()` was applied symmetrically to the local and the remote description, and that
was correct while every device ran identical numbers: wire content then could not depend on which end
had a switch flipped (ERROR-031, rejected item 8). ADR-028 breaks that premise — a `LOW` handset and a
`HIGH` phone now legitimately want different packetization, and asserting our own tier onto the peer's
description would mean each end believed something different about the session.

### Alternatives considered
- **Keep `tune()` symmetric and let each end assert its own numbers.** Rejected: the two endpoints
  would disagree about `ptime`, which is exactly the parameter that decides the packet rate the weaker
  radio cannot afford.
- **Negotiate a tier explicitly in the `FLASH_CALL` protocol.** Rejected as unnecessary: SDP already
  carries `ptime`/`minptime`/`usedtx` and bitrate hints, so the declaration is on the wire already.
  Adding a tier field would be a second source of truth and a wire-format change (R8).
- **Take the *stronger* side's parameters.** Rejected: the constraint is the weaker link, and a call is
  only as good as the endpoint that cannot keep up. Longer frame, smaller ceiling — always.
- **Let the tiers differ and simply accept it.** Rejected: WebRTC would apply whatever each side set,
  and the resulting asymmetry is the hard kind to debug — audio flows, sounds wrong on exactly one
  device, and the SDP looks valid at both ends.

### Consequences
- Both endpoints converge on byte-identical Opus parameters whichever of them offered, and a test pins
  that (`CallSdpTest`, 16 → 24 tests).
- Keepalive cadence is deliberately **not** reconciled: it stays per endpoint. A `LOW` device pings every
  15 s and forgives 40 s of silence while its `HIGH` peer pings every 10 s and forgives 25 s. Each end is
  describing its own tolerance for its own radio, and each end's pings feed the *other* end's watchdog,
  so the asymmetry is correct there — the distinction is that keepalive is local policy while `ptime` is
  shared session state.
- A future debugging session must read `a=ptime` in the **answer**, not the offer: a peer that re-offers
  10 ms framing undoes the packet-rate fix invisibly, and the symptom is indistinguishable from the
  original bug.

### Revisit when
A third endpoint enters a session (any form of conferencing), where pairwise reconciliation stops being
well-defined and the rule has to become "the weakest participant" across a set; or if Flash ever needs
to negotiate something that is genuinely asymmetric by design, such as simulcast layers, in which case
"take the smaller of the two" is no longer the right primitive.

## ADR-026 - Voice-call quiet: ECO discovery, slowed transfer telemetry, isolated stats sampler, tiered playout buffer, coalesced call-screen ticks

### Date
2026-09-07

### Decision
During an ACTIVE call the stack yields the radio and the scheduler to voice:
1. Discovery drops to ECO (advertising continues; browse duty-cycles; auto-connect sweep skipped) and
   is restored to STANDARD on the leaving-ACTIVE edge (`DiscoveryEngineHolder.setCallActive`).
2. Live transfer dispatchers slow their progress watcher 10 ms → 250 ms
   (`MultiStreamDispatcher.quietWatcherHint`, driven by public
   `RealFlashTransferRepository.voiceCallActive`). Telemetry only — ACK ingestion and transmission
   are untouched.
3. The `getStats()` sampler runs on a dedicated single daemon thread owned by the call session
   (created on first arm, closed in `releaseMedia`) instead of the shared `Dispatchers.Default` pool.
4. LOW-tier devices skip the low-latency ADM (`FlashWebRtcEngine.configureOnce(..., lowLatencyPlayout)`);
   the default ADM's stable buffering replaces underrun-driven NetEQ stretches.
5. The call-screen clock ticks on wall-clock second boundaries and the status live-region announces
   transitions only (no per-second accessibility event while ACTIVE). No pixel or tier change.

### Context
Field report: unstable, fluctuating voice latency between two low-end devices. Logcat showed a
`LowLatencyAudioBufferManager` underrun with buffer growth — playout starvation, not network loss.
Audit found five compounding in-app sources (radio airtime from discovery/dials, 100 Hz transfer
telemetry, shared-pool stats sampling, forced small playout buffer, uncoalesced 1 Hz tickers).

### Alternatives considered
- **Pause transfers during calls**: rejected — user data must keep moving; slowing telemetry buys
  nearly all of the scheduler relief with none of the UX cost.
- **Keep stats on the shared pool and just sample slower**: rejected — preemption works both ways;
  the sampler both steals quanta and is itself jittered, corrupting the governor's inputs.
- **Drop to GHOST instead of ECO**: rejected — the device must stay visible to its mesh while on
  a call; ECO keeps advertising.
- **Coroutines-only stats isolation (`Dispatchers.IO.limitedParallelism(1)`)**: rejected — still
  shares pool threads with Room/SQLCipher; a single owned thread is the actual isolation.

### Consequences
- First production thread pool in the tree (previously coroutines-only); exactly one thread, one
  job, daemon, closed per call. The held-open-resources inventory in `logs/handoff.md` now lists it.
- `RealFlashTransferRepository` gains one public `var` (non-breaking addition); `configureOnce`
  gains one defaulted param (source-compatible).

### Revisit when
On-device measurements (EXP-007) show which of the five dominates; the 250 ms quiet cadence and
the ECO-during-call policy are the first knobs to retune against that data.

## ADR-030 — Ad-hoc trusted groups: versioned membership log, per-member quorum delivery, holder-coordinated catch-up

### Date
2026-09-08

### Decision
Group chat (Phase 1) lands as an operation-log projection over four new text-frame prefixes
(`FLASH_GROUP`/`FLASH_GMSG`/`FLASH_GRCPT`/`FLASH_GREAD`, plus wire-reserved `FLASH_GSYNC`):
1. **Membership is versioned, not union-merged.** Every membership frame carries
   `(opId, version)`; a row changes only when the candidate compares strictly greater. A leave
   is a tombstone that stale/replayed adds cannot resurrect — resolving the draft plan's
   "set-union vs leave" contradiction in favor of leave-wins-until-re-add (owner-confirmed).
2. **Trust is fail-closed.** Creation and every inbound group frame require the transport peer
   to be paired (`FlashTrustStore`) AND, for chat/sync, an active member. `from` must equal the
   WS session's peer id — a forged sender id cannot borrow a member's identity. The 1:1 call
   trust gap closes in the same change (`CallCoordinator.isTrustedPeer`).
3. **Delivery is per-member quorum.** One message row + one `group_deliveries` row per
   recipient; a socket write flips only that member; the bubble reads DELIVERED only when every
   active recipient acknowledged, which is also the only thing that retires the outbox row
   (ERROR-031's commit rule, generalized from pairwise to quorum).
4. **Catch-up (Phase 1B) is holder-coordinated** with cursor `(sentAt, messageId)`,
   deterministic claim election `(tierRank, hash(deviceId+msgId))`, rank-0 push / rank-1 backup,
   broadcast batch ack, LOW budget 5 msg/s (owner-locked: max 6 members, text-first, 1A live
   path before 1B sync).
5. **Storage moves v3 → v4** with an explicit non-destructive migration (new `group_members`,
   `group_deliveries` tables; `groupCreatedBy`/`groupCreatedAt` provenance columns); existing
   `receipts`/`read_cursors` keep their meanings — no destructive fallback, per invariant 5 of
   the group plan.

### Alternatives considered
- **Pure set-union membership (draft plan):** rejected — any replayed `add` resurrects a member
  who left; the tombstone rule is strictly safer and costs one version comparison.
- **One outbox row per recipient:** rejected — it would fork the durable-outbox invariants
  (ERROR-031, EXP-015) the drain loop already enforces; per-member state lives in
  `group_deliveries` instead and the outbox stays one row per message.
- **Overloading `receipts` for group state:** rejected — its first-state-wins insert is
  idempotency-shaped, not mutable-delivery-state shaped.
- **Trust-gating 1:1 text:** deliberately NOT done in this change; only calls gain the gate
  now (group-join requires it), and direct-chat behavior is preserved byte-for-byte.

### Consequences
- `RealFlashChatRepository` gains an additive group API (`createGroup`/`addGroupMembers`/
  `leaveGroup`/`groupMembers`) and a dedicated `GroupTransportSink`; the direct-message ABI and
  wire bytes are unchanged.
- Both hosts (app holder and `Flash.create`) construct the same repository with the new DAOs,
  the trust predicate, and `GroupFrameCodec` — one codec, two call sites, no third copy.
- Phase 1B (holder sync) ships after the 3-device live path is verified; its wire frames are
  documented and codec-reserved from day one so no format break follows.

### Revisit when
Group size demand exceeds 6, attachments land (Phase 3 lifts the rejection), or E2E
(`keyEpoch` > 0) arrives — at which point per-sender keys replace inherited transport trust.

## ADR-031 — Hardware PTT button fans a fire-and-forget ping to all paired+online peers

### Date
2026-09-09

### Decision
1. Press detection = dynamic `BroadcastReceiver` for `com.zello.ptt.down` ONLY, registered
   for the engine's lifetime in `DiscoveryEngineHolder` (mirroring `registerScreenReceiver`),
   `RECEIVER_NOT_EXPORTED`. No manifest entry, no Activity-owned receiver.
2. Wire frame = standalone `FLASH_PTT action=ping` (`PttPingFrame` + `PttFrameCodec` in
   `:core:messaging` protocol), deliberately NOT a `MessageWireFrame` subtype so both
   hosts' exhaustive `when` expressions over `MessageWireFrame` keep compiling untouched.
3. Fan-out = snapshot `activeSessions` keys ∩ `pairing.trustedPeers` ids, parallel
   `sendTextAsync` (main-safe, same non-blocking path as pairing/call frames). No outbox,
   no retry; offline peers are skipped silently. 800 ms press debounce; one press = one
   event (the up action is not observed in v1).
4. Receiver = fail-closed trust + transport-peer binding (`from` must equal the WS
   session peer, peer must be trusted), `eventId` dedup (capped set), `pttPings` flow +
   system notification (suppressed while the app is foregrounded); no Room write in v1.
   The `core:engine` `Flash` host decodes with the same checks and logs (it has no
   notification path; UI hosts surface the ping).

### Context
Tydtech-firmware clip mics broadcast four intents per press (scanner reuse, two generic
PTT conventions, one Zello hook); the Zello hook is the public one. Owner-locked v1
scope: single-press ping/alert to all paired+online peers, working backgrounded.

### Alternatives considered
- **Manifest-declared receiver:** rejected — Android 8+ blocks implicit broadcasts to
  static receivers.
- **Activity-registered receiver:** rejected — dies with the UI; PTT must work with the
  app backgrounded (the whole point of engine-lifetime ownership).
- **Listening to all four press intents:** rejected — would fan out 4x per click.
- **MessageWireFrame subtype:** rejected — breaks both hosts' exhaustive `when`
  (transportSink encoders) for zero benefit.
- **Durable outbox + retry:** rejected for v1 — a ping is ephemeral; an offline peer
  simply misses it.
- **Chat-row write per ping:** deferred — needs a schema/storage decision; the flow +
  notification carry v1.

### Revisit when
PTT voice streaming (needs mic path + jitter/buffer design, not a notification),
chat-thread logging of pings, or group-scoped PTT targeting.

## ADR-032 — PTT voice session: half-duplex PCM floor, all-paired scope

### Date
2026-09-10

### Status
Owner-locked design. Phases 0–3 landed 2026-09-10 (codec + floor machine, live audio
engine, session foreground service, session UI + press-to-foreground). Remaining: the
physical-device gate. Supersedes the ping-only interaction (ADR-031 ping kept as
transmit fallback).

### Decision
1. **Floor model = strict half-duplex.** One floor holder transmits; all others receive.
   Transmitter never plays, receivers never capture — so no AEC/echo/mixing. Busy floor
   denies new press with toast (no preemption in v1). Simultaneous claims inside a 1.5 s
   collision window resolve by the group-call total order: lexicographically lower device id
   keeps the floor; established talks ignore late/replayed Start frames.
2. **Audio = raw PCM bursts, WS-binary first.** The existing live WS session avoids
   opening a second transport before the first audio packet. This is a provisional
   implementation choice, not a performance conclusion: physical-device benchmarks must
   measure first-packet latency and jitter for 640–960 B payloads before a dedicated TCP
   data-channel optimization is considered. 16 kHz/16-bit/mono @20 ms on MEDIUM/HIGH,
   8 kHz @60 ms on LOW. No Opus/AAC in v1 (OEM variance and added dependencies).
   Distinct `PTT1` magic + first-branch routing before the transfer pipeline.
3. **Scope = all paired+online** (snapshot `activeSessions ∩ trustedPeers`, group-invite
   fan-out pattern). New `FLASH_PTSS` text family: `start/stop/leave/heartbeat/hb-ack`;
   1 Hz heartbeat doubles as latency source (broadcaster echoes measured RTT; receivers
   compute loss% from audio seq gaps). 5 s audio+heartbeat timeout auto-closes orphaned
   receivers. 60 s max burst, warning at 45 s, 2nd press stops early; session ids retired.
4. **Background press surfaces the app** (incoming-call-style) because API 34+ throws on
   background `microphone` FGS creation and background `AudioRecord` yields silence.
   Foreground-only transmit; backgrounded press without surfacing degrades to ADR-031 ping.
5. **Service = new `PttSessionService`** (not `FlashCallService`; CallStyle semantics are
   wrong). Broadcaster claims `microphone`; receivers claim `mediaPlayback` (manifest
   addition required). Ongoing notification: chronometer seconds + `RTT · loss%` +
   Stop/Leave actions. Receiver playout = `AudioTrack` STREAM, media path (loudspeaker
   by default) + speaker/headset handling, 60–200 ms adaptive jitter buffer,
   repeat-last concealment.
6. **Animation on MEDIUM/HIGH only** (LOW = static receiving UI), driven by real
   per-packet RMS, draw-phase reads per EXP-013, reduce-motion respected.
7. **Mutual exclusion with calls and voice-note recording** (mic exclusivity + ADR-026):
   refuse + toast + log both directions.

### Alternatives considered
- **Reuse `FlashGroupCallSession` WebRTC legs:** rejected — 30–45 s telephony timeouts,
  SDP/ICE setup delay hostile to sub-second presses, busy auto-decline wrong for floor
  semantics, single-active-call guard conflicts, CallStyle UX mismatch.
- **Opus via MediaCodec:** rejected — OEM encoder variance (see HAL notes), new failure
  modes; revisit if WAN/interop or bandwidth measurements demand it.
- **Group-scoped sessions:** rejected — owner locked all-paired scope.
- **Unlimited bursts:** rejected — stuck-transmitter risk; 60 s cap + 45 s warning.

### Revisit when
WAN/interop needs (Opus + WebRTC), preemption/floor-priority policy, late-join past
`start`, or chat-thread session logging (schema decision).

---

## ADR-033 — Calling is a `compileOnly` seam on `FlashEngine`: facade routing without WebRTC in the umbrella

### Date
2026-09-11

### Status
Implemented. Supersedes the `:core:engine` half of ADR-025's "calling is not part of the facade"
position (the module's own design — WebRTC media, WS-mesh signaling, host-owned permissions/FGS —
is unchanged). The §4 code constraint ("nothing on an always-executed path names a `:core:calling`
type") now has runtime evidence on a consumer classpath that genuinely lacks the module —
`UmbrellaFacadeContractTest` in `:sample:consumer`, §7 below. It has **never** been exercised on a
device: ART behaviour is still unverified, and the dispatcher itself (`Wiring.handleInboundText`) is
not executed by that test (private class, requires an `android.content.Context`).

### Context
Calling worked only for a host that wires `CallCoordinator` by hand: `:core:engine` had no
dependency on `:core:calling`, `FlashEngine` exposed no `calls`, and the app host therefore
duplicated the facade's inbound routing (`CallFrameCodec.decode` + `onInboundText`) and its
signaling-loss/restore bookkeeping. PTT had just been given the opposite treatment (ADR-032 seam:
`ptt` + `attachPtt` + facade routing) as an `api` dependency, so the two optional subsystems read
as inconsistent for no stated reason.

The obstacle is the dependency itself: `:core:calling` re-exports `libs.webrtc.kmp` with `api`
(≈30 MB per ABI), and the README promises `core-engine` does not drag WebRTC into an app that never
places a call. Declaring it `api` would break that promise for every umbrella consumer; declaring
nothing keeps calling unreachable.

### Decision
1. **`compileOnly(project(":core:calling"))` on `androidMain`** — not `api`, not `implementation`.
   `FlashCalling` is therefore in the public seam (`calls`, `attachCalling`, `onInboundCallText`) and
   on `:core:engine`'s compile classpath, while the published metadata declares neither
   `core-calling` nor `webrtc-kmp`: a consumer adds `core-calling` itself when it places a call.
   `androidMain` (not commonMain) because the module is a plain AGP Android library with no JVM
   variant, exactly like `:core:ptt` (ERROR-049).
2. **The seam is attach-only: `calls` / `attachCalling(engine)` / `detachCalling()`.** No
   `callsFactory` and no lambda overload — a `CallCoordinator` is built from the host's `sendFrame`
   transport, scope and audio policy, and the mic/camera grants, audio route and
   `microphone|camera` foreground service are the host's. The facade cannot construct one, so it
   does not pretend to. Attaching twice keeps the first engine (mirrors `attachPtt`); `close()`
   detaches. Detaching is **not** hang-up: `FlashCalling` exposes no shutdown and the call's media
   and FGS are the host's, so ending a live call stays with the host's `hangUp()`.
3. **The facade routes and drives the recovery window; the host does not.**
   `FlashEngine.onInboundCallText` / `onCallSignalingLost` / `onCallSignalingRestored` are the
   entry points, and `Flash.create` calls them from the inbound-text dispatcher and from the
   `activeSessions` collector it already runs. A recognized `FLASH_CALL` frame is consumed or
   dropped — never handed to the PTT/group/chat/transfer parsers, because `onInboundText`
   legitimately answers false for frames that still belong to calling (stale call id, `gquery` with
   no live call).
4. **Nothing on an always-executed path names a `:core:calling` type.** This is the constraint
   `compileOnly` imposes on the *code*, not the build file: a consumer that never attaches calling
   has no such class at runtime, so resolving one would be a `NoClassDefFoundError`.
   Consequences: (a) call-frame recognition is a plain `FLASH_CALL` prefix test in `Flash.kt`
   (`isCallFrameText`), not `CallFrameCodec.decode`; (b) the three routing methods are typed without
   `FlashCalling` and answer "nothing attached" (`false` / no-op) instead of throwing; (c) those
   methods reach the attached engine through the function-typed fields captured at attach time, not
   by reading the `FlashCalling`-typed field, so `calls` / `attachCalling` / `detachCalling` are the
   only members that mention the type — and the only ones that can throw when a host calls them
   without the dependency.
5. **`compileOnly` for production, `implementation` for the host test only.** The stub `FlashCalling`
   that pins the routing semantics lives in `:core:engine`'s `androidHostTest`, which declares
   `implementation(project(":core:calling"))`. Test classpaths are not published, so the artifact
   shape is unchanged; the alternative was to leave the consumed/dropped contract untested or to
   fake coverage by asserting the prefix helper alone.
6. **The hand-wired app host keeps its own `onSignalingLost`/`onSignalingRestored` calls, and that is
   a deliberate decision — do not "clean them up".** `:app` never calls `Flash.create`
   (`grep -rn "FlashEngine" app/src` returns nothing): the app's wiring is `DiscoveryEngineHolder`
   surfaced through the Hilt `AppEngine`, so the facade's session collector does not run in the app
   at all, and only a wiring that owns a facade can be driven by it. The holder's two calls are
   therefore the app's **only** driver of the ERROR-033 mid-call recovery window — those calls are
   not redundant leftovers — and deleting them as "duplication" would silently regress roaming
   mid-call: a Wi-Fi roam would kill the signaling session and the call would end instead of
   renegotiating. The facade drives the same two edges for `Flash.create` consumers; the two drivers
   exist because there are two wiring paths, not because one of them is a leftover.
   The duplication that WAS removed is a different thing, and a future reader must be able to tell
   them apart: the app's inbound path used to run `CallFrameCodec.decode(text) != null` as a
   pre-check and then hand the same text to `onInboundText`, which decoded it a second time. That
   pre-check is gone — recognition is the shared prefix test (`CALL_PREFIX` +
   `FlashTextFraming.parseFields`) now. So: a `CallFrameCodec.decode` near the app's inbound path is
   the deleted duplicate; an `onSignalingLost`/`onSignalingRestored` pair in
   `DiscoveryEngineHolder`'s session observer is the kept driver.
7. **`:sample:consumer` is the facade's contract test for this seam, and its calling-free classpath
   IS the contract — not an oversight.** `UmbrellaFacadeContractTest` asserts the precondition
   (`FlashCalling` not loadable and not present as a resource), that the classes an inbound frame
   runs (`FlashKt`, `Wiring`, `Flash`) resolve every declared member type and reference no calling
   type in their bytes, that exactly `FlashEngine`, `DefaultFlashEngine` and
   `DefaultFlashEngine$attachCalling$1$1` do, and that the three routing entry points answer
   `false`/no-op on a hand-assembled engine — `Error` included, not just `Exception`.
   **Do not "fix" the sample by adding `core-calling` to it:** that would delete the only
   calling-free consumer classpath in this repository, and every assertion above would stop proving
   anything. The test fails loudly when the dependency appears (the precondition asserts absence) and
   when a new engine class starts referencing the package (the byte scan asserts the exact referrer
   set). The seam is guarded only for as long as that test runs, with `core-calling` still off that
   classpath; the guard is a test, not a build rule.

### Alternatives considered
- **`api(project(":core:calling"))`** (the PTT treatment): rejected — puts ~30 MB/ABI of native
  WebRTC on every `core-engine` consumer's runtime classpath, for a feature most apps never use.
- **No facade integration at all** (status quo): rejected — call frames are a protocol family like
  PTT, and leaving them unrouted means every host re-implements decode recognition, recovery-window
  bookkeeping and ordering, which is exactly what the app host had duplicated.
- **A `callsFactory` lambda like `pttFactory`**: rejected — the factory would need the host's
  transport and media policy anyway, so it would either duplicate `CallCoordinator`'s constructor
  or fabricate a call engine the host cannot make audible. Absence is the honest API.
- **Typed dispatch (`facade?.calls?.onInboundText(...)`)**: rejected — it reads a `FlashCalling`
  getter on the path every inbound text frame takes, which throws `NoClassDefFoundError` on a
  consumer that never added `core-calling`.
- **Reflection / optional-class probing instead of a typed seam**: rejected — the seam exists to be
  compiled against; reflective dispatch would make the API untyped for everyone to serve one case.

### Revisit when
A desktop/JVM calling target exists (the type would have to move to commonMain with a JVM variant),
or the published-metadata contract is reworked so `core-engine` may pull a WebRTC-bearing module —
at which point `api` becomes a one-line change and the routing methods could be simplified to read
`calls` directly.

## ADR-034 — Desktop calling via the vendored webrtc-kmp fork (composite build), backend bumped to webrtc-java 0.17.0

**Date:** 2026-09-13 · **Decides:** D12 (the Phase 25 calling-stack execution shape) · **Status:** Accepted

### Context
`com.shepeliev:webrtc-kmp:0.125.11` publishes no JVM target (F1, measured) — `:core:calling`
cannot declare `jvm()` against Maven Central. The research report's Option B ("adopt a
plain-JVM artifact") needed a concrete artifact. Community fork `aschulz90/webrtc-kmp` adds the
`jvm()` target over `dev.onvoid.webrtc:webrtc-java`, same `com.shepeliev.webrtckmp` API, but:
published nowhere (author's own Sonatype credentials, `version ?: "0.0.0"`), unmaintained
(last push 2024-11-15, 0 stars), pins webrtc-java 0.8.0 (2023) while webrtc-java is now 0.17.0
(Chrome M152), no JVM screenshare in the wrapper, and its README's "tested Windows ↔ Android"
claim is unverifiable.

### Decision
Vendor the fork into `third_party/webrtc-kmp/` as a plain source copy (Apache-2.0, attribution
preserved), trim its iOS/JS/wasmJs targets (keeping Android + `jvm()`), and expose it via
`includeBuild` in `settings.gradle.kts` — Gradle dependency substitution redirects the existing
`com.shepeliev:webrtc-kmp` edges with no version-catalog or publication change. The ONE
authorized version movement (R10 exception): the fork's `webrtc-java-sdk` 0.8.0 → 0.17.0. The
fork's Android/iOS SDK pins (125.6422.05, = today's Android resolution) do not move.
Stability gate after the bump: more-than-mechanical wrapper churn triggers the fallback — a
thin own JVM layer over webrtc-java directly — with the Stage-1 `org.webrtc` abstraction work
carrying over untouched. Desktop screen sharing is a recorded future feature: webrtc-java's
native capture layer exists (`DesktopCapturer`, Wayland/PipeWire since 0.16.0); the KMP wrapper
never exposed it; it needs its own phase file when scheduled, and this conversion keeps its
track seams wide enough.

### Alternatives considered
- **JitPack (`com.github.…`)**: rejected — the fork is unpublished AND a multi-target KMP build
  on JitPack's Linux runners is fragile; we would not control the artifact.
- **Own thin layer over webrtc-java (no wrapper)**: kept as the fallback, not the first move —
  it rewrites the fork's 27 JVM wrapper files that otherwise come free.
- **Wait for upstream** (`shepeliev/webrtc-kmp` added nothing JVM through 2026-09): rejected —
  D11=B commits to desktop calling now, and the wrapper is small enough to own.
- **Vendoring as a git submodule**: rejected — atomic commits in this repo beat a second
  remote to manage on this host.

### Revisit when
Upstream webrtc-kmp ships an official JVM target (then evaluate rebasing and de-vendoring), or
webrtc-java makes a breaking release we choose not to follow.

## ADR-035 — Desktop identity: persisted software keypair, DPAPI-protected at rest (the P2 pick)

**Date:** 2026-09-13 · **Decides:** the desktop pairing gap's P pick (P2 over P1/P3) · **Status:** Accepted

### Context
The pairing math is commonMain and target-free; the ONE blocker for G2/G6 (pairing gates) and
phone→desktop transfers is the desktop `FlashCrypto` identity: `SoftwareFlashCrypto` is
in-memory by design (its KDoc forbids production identity storage), so every desktop restart
mints a fresh identity and TOFU trust cannot survive. The scoped options were P1 (publicize the
software path — identity still lost on restart), P2 (persist a keypair under `~/.flash/`),
P3 (defer to the 09B-2 review).

### Decision
P2, with the at-rest question answered: **Windows DPAPI via JNA**
(`com.sun.jna.platform.win32.Crypt32Util`, no custom JNI) protects the PKCS#8 identity key
stored at `~/.flash/identity/id-key.bin` behind a 1-byte format-version header. A new
`IdentityKeyVault` seam (`protect`/`unprotect`) carries the OS-specific edge — jvmMain actual =
DPAPI, test actual = pass-through, future actuals = macOS Keychain / Linux keyring. A new
`PersistedFlashCrypto` reuses the existing ephemeral-ECDH + HKDF path verbatim and differs from
`SoftwareFlashCrypto` only in identity-key handling; it degrades to an in-memory identity ONLY
on vault-read failure, logged loudly. JNA (5.x, JVM-variant-only scope) is the new dependency
this decision authorizes. Security tier stated plainly: DPAPI-persisted software identity is
strictly better than restart-amnesia, strictly weaker than Android's non-exportable hardware
key — same-user malware can unprotect the blob. `SoftwareFlashCrypto`/`KeystoreFlashCrypto`
are untouched (R8).

### Alternatives considered
- **P1 (publicize the in-memory path)**: rejected — solves nothing; the identity still dies
  with the process, so pairing can never outlive a session.
- **P3 (defer to 09B-2)**: rejected by the human — G2/G6 are the remaining Phase 16 gates and
  the phone→desktop transfer direction is unreachable without trust.
- **Plaintext PKCS#8 with restrictive ACLs**: rejected — same-user malware reads it outright;
  this is the tier P2 exists to improve on.
- **App-local wrapping key beside the file**: rejected — obfuscation, not protection.
- **Passphrase-derived key**: rejected for now — needs a passphrase UX decision that is not
  this phase's call; the vault seam accommodates it later if product changes its mind.
- **BouncyCastle or another crypto provider**: rejected — JCA + the existing `PlatformCrypto`
  jvmMain actuals cover P-256 sign/ECDH/HKDF; a new provider is a new ADR with its own review.

### Revisit when
macOS/Linux desktop targets become real (new vault actuals), 09B-2 revisits the security-tier
model (a hardware-backed desktop option may then exist), or a passphrase UX is productized.

## ADR-036 — RealFlashChatRepository moves androidMain → commonMain for desktop chat

### Date
2026-09-15

### Decision
Move `RealFlashChatRepository` (+ its `PresenceHold` helper) from `:core:messaging`
`androidMain` to `commonMain`, and run it on desktop over the slice-1 encrypted JVM
database. Constructor is unchanged (all new seams defaulted); Android call sites were
not touched.

### Context
Desktop chat showed an empty conversation because `DesktopEngine.chats` bound
`EmptyFlashChatRepository`: the real repository was Room-backed `androidMain`, and the
`FLASH_MSG` codec lived inline in the two Android hosts. Slices 1–3 removed the
blockers one by one (JVM open seam, shared MIME table, shared text codec); this ADR
records the move itself and the substitutions it required.

### Substitutions (behavior-preserving by test)
- `UUID.randomUUID()` → `:core:common` `UuidIdGenerator.newId()` (same canonical v4 form).
- `System.currentTimeMillis()` → injected `FlashTimeSource` (default `SystemTimeSource`).
- `ConcurrentHashMap`/`newKeySet()` → promoted `SyncMap`/`SyncSet` (new
  `:core:common` `concurrent` types, `@FlashInternalApi`; `:core:calling`'s internal copy
  deleted, its one consumer re-imported).
- `SimpleDateFormat`/`Date` labels → `internal expect` time-format functions with
  Android/JVM actuals (same patterns, same default locale).
- `uppercase(Locale.getDefault())` → locale-independent `uppercase()` (also fixes the
  Turkish-I hazard `Flash.kt` documents; initials only).
- `transportPeerId` routing, drop-vs-fallthrough decode rules, receipt/read/react
  semantics: untouched — proven by the unmodified 47-test Android suite.

### Alternatives considered
- **Duplicate the repository for desktop**: rejected — two copies of 2800 lines of chat
  logic is how the pairing codecs drifted apart before.
- **Move the 2600-line test suite to commonTest too**: deferred — `androidHostTest`
  already runs on the JVM host and passes unmodified; moving it buys nothing for the
  desktop and risks the live path.
- **DPAPI/vault-wrapped chat DB key**: deferred — the chat key is a random file beside
  the database (same trust model as the identity/trust stores); a vault seam can adopt
  it later without changing the repository.

### Desktop key note
`<stateDir>/chat/db-key.bin` holds a random 64-hex-char passphrase, generated once.
Losing it orphans the history by design (wrong-key reads fail loudly — never an empty
chat list). No SQLCipher parity (D5 = C, recorded).

### Revisit when
A desktop key-vault UX exists (adopt `db-key.bin`), or Linux/macOS targets need new
time-format actuals.

## ADR-038 — No desktop counterpart to FlashWebRtcEngine (33a bring-up verdict)

### Date
2026-09-15

### Decision
Desktop calling wires `CallCoordinator` directly with no bring-up object. There is no
desktop `FlashWebRtcEngine`, deliberately — not as deferred work.

### Context
`FlashWebRtcEngine.configureOnce` exists for two Android-only reasons: installing a
low-latency `JavaAudioDeviceModule` before libwebrtc's lazy factory init, and probing
OEM-HAL capture breakage (ERROR-032). webrtc-java has no such module class (its own ADM
instead), and the HAL failure mode is an Android audio-stack bug. `DesktopMediaStackSmokeTest`
constructs a working `PeerConnection` with zero configuration, which is the positive
evidence that nothing is needed.

### Revisit when
Desktop capture misbehaves live — but suspect the `preferIPv4Stack` flag's effect on ICE
first (it gates interface binding on this host), not a missing shim. If a desktop-only
audio quirk ever needs one-time setup, that object is where it goes.

## ADR-037 — Desktop scale policy (AD-D1): OS scale baseline + desktop-only UI scale, Android look preserved

### Date
2026-09-15

### Decides
D13 (`docs/migration/DECISIONS.md`); answers AD-D1 in `docs/migration/ADAPTIVE-UI-PLAN.md` §5.

### Decision
Implement option B. The desktop honours the OS display scale as its baseline **and** offers a
**desktop-only** user UI-scale control (0.75–1.5, default **1.00**), applied as a density *multiplier*
at the desktop window root. **`fontScale` is never overridden.** Option C (force `Density(1f)`) is
rejected. Android's look is preserved by default; any Android-facing change must be a listed,
owner-approved improvement.

### Context
`ADAPTIVE-UI-PLAN.md` §1 audit: the desktop window opens at a hard-coded 1200×800 dp with no minimum
size or persistence (`DesktopMain.kt`), no `LocalDensity` provider anywhere in `desktop/src`, `app/src`
or `ui/`, and only phone-shaped metrics (`FlashDimensions`: 48dp touch targets, 72dp chat rows, 320dp
bubble cap). The official Compose Multiplatform window-management guide (checked 2026-09-15,
plan §1.7) documents no density/DPI control, so the cause of "everything looks big" is to be established
by measurement (AD-1 sub-step 1), not assumed. Meanwhile the chat list/conversation two-pane is wired
backwards (`DesktopShell.kt` `listPaneContent` / `detailPaneContent`) and Android has no adaptive layout
at all — those are separate defects (AD-3, AD-6), not consequences of this decision.

### Structural enforcement (not a promise)
- One shared metric type (`FlashMetrics`, `:ui:theme` `commonMain`); its default is the touch set, pinned
  field-by-field to today's `FlashDimensions` values by a regression test.
- The density multiplier, the UI-scale setting, the pointer metric set and the window geometry are wired
  **only** at `:desktop`'s window root — unreachable from `commonMain` and `:app` (plan §2.2 rule 9).
- Any desktop fix that would move an Android pixel must be listed in the phase's "Android-affecting
  changes" section and approved, or it is a defect (plan §2.2 rule 4).

### Alternatives considered
- **(A) metric set only, no UI-scale**: rejected as the full answer — correct and accessible but gives a
  150%-scaled display no relief; it is only the fallback if AD-1's probe shows `density` is already 1.0
  on the owner's machine (recorded in AD-1's log entry, not here).
- **(C) force `Density(1f)`**: rejected — defeats OS low-vision scaling and recouples the app to every
  OS change.
- **Platform-detection seam (`expect`/`actual`)**: rejected — the host already knows which host it is,
  so detection adds R6 risk for nothing.
- **Second desktop typography scale**: out of scope — AD-D1 scales density only; smaller desktop type is
  a future decision with its own record, never a side effect (plan AD-5 Do-NOT).

### Consequences
AD-5's content measure and AD-2's pane math inherit the multiplier for free (both are host-dp geometry).
AD-6 (Android tablet) must **not** consume the UI-scale switch. UI-045's evidence set gains the
Android-before/after screenshot pair and the metric-pin test output as mandatory items.

### Revisit when
A desktop type scale is wanted independently of density, an encrypted cross-platform settings ABI
(09B-3) makes the UI-scale a shared preference, or OS-scaling behaviour changes on Compose Desktop.



## ADR-039 — Desktop voice notes decode AAC via JCodec; desktop video stays external

### Date
2026-09-16 (owner decision, ERROR-063)

### Context
Android records voice as AAC in MP4 (`.m4a`). The desktop JVM's `javax.sound.sampled` opens
WAV/AU/AIFF only, so every voice note failed with `UnsupportedAudioFileException` (live log).
Desktop video has no in-app surface at all (JVM stub). Both gaps reported together by the owner.

### Decision
- Voice: `org.jcodec:jcodec:0.2.5` in `:ui:platform-shims` jvmMain only. MP4 demux + AAC→PCM
  decode feeds the same `Clip`, so play/pause/seek semantics are identical on both tiers.
  Android keeps MediaPlayer (hardware path, untouched).
- Video: NO new player. Badge plays in-app only on Android (the double-player overlay is
  fixed); the desktop stub reports to the error banner, whose button opens the system player
  through the already-wired `onOpenAttachment`. Real desktop video needs JavaFX/VLC/ffmpeg —
  deferred, explicitly.

### Alternatives considered
- JAAD standalone: GPL — incompatible with this repo's Apache-2.0 LICENSE. (JCodec vendors a
  JAAD-derived AAC core inside its FreeBSD-licensed artifact per its published POM; the POM
  license is the operative declaration.)
- JavaCPP-ffmpeg: Apache-2.0 but per-platform natives for a voice-note job — disproportionate.
- JavaFX media: same weight class, module setup, still no test story headless.
- WAV voice notes: zero deps and plays everywhere, but ~10x file size and changes the
  Android product (recorder, MIME, transfer sizes). Rejected for now; revisit if AAC ever
  misbehaves live.

### Verification
- License: `FreeBSD` in the published POM (checked in Gradle cache 2026-09-16). Zero runtime
  transitives; Java 6-era bytecode (no stdlib/metadata risk vs frozen Kotlin 2.2.10).
- API verified against the jar with javap before coding (demux/track/esds/decode calls).
- `:ui:platform-shims:jvmTest` 8/8 incl. fail-closed AAC-garbage test + synthesized-WAV feed
  test. Positive AAC decode of a real `.m4a` is live-only (no fixture, no headless mixer) —
  owner hardware run owed; success prints a decode line in the desktop log.

### Revisit when
Desktop video goes in-app (that decision re-opens the player question wholesale), or a live
voice note decodes wrong (format/endianness/channel edge the fixture-less suite cannot pin).

## ADR-040 — Manual-IP dial defers TOFU pin evaluation to the post-HELLO identity binding

### Decision
When a dial cannot name the peer it expects — "Connect by IP" to a device that was never
discovered, so `peerDeviceId == null` — the TLS handshake no longer fails closed. The trust manager
accepts the presented leaf, reports its SPKI fingerprint, and `connectManual` runs the **same**
`FlashPinVerifier.isPinned(peerDeviceId, leafFingerprint)` check the handshake would have run, the
moment `FLASH_WS_HELLO` names the peer. A failed binding closes the connection before the session is
registered and before any frame is delivered.

Opt-in per dial: `TofuX509TrustManager(deferPinWhenDeviceIdUnknown = …)` defaults to `false`, so
every discovery-driven dial, every redial and both server paths keep failing closed exactly as
before.

### Context
`TofuX509TrustManager.verify` required an `expectedDeviceId` to evaluate a pin against and threw
"no expected device id — pin evaluation impossible" without one. `WsFlashNetwork.connectManual`
resolves that id from `knownEndpoints`, which only holds peers discovery has already seen. A user
typing an IP for a peer that was never discovered therefore could not connect at all: the failure
happened in TLS, before the handshake that would have revealed the peer's identity. The desktop and
Android share sheets both expose "Connect by IP", so the feature was unusable in exactly the case it
exists for (mDNS blocked, AP isolation, a peer on another subnet).

The existing `TofuPinVerifier` is already trust-on-first-use: it records the pin when a device has
none and compares constant-time when it does. Nothing about that policy changes here — only *when*
it runs.

### Alternatives considered
- **Keep failing closed, improve the error.** Honest but leaves the feature broken; the user has no
  way to reach a peer that discovery cannot see.
- **Accept any certificate on manual dial.** Rejected: a peer we have already pinned must still fail
  closed when a different key answers for it, which is precisely the MITM case.
- **Ask the user to confirm the fingerprint in the dialog.** The 6-digit pairing PIN already exists
  for human verification; adding a second hex comparison in the connect dialog duplicates it.

### Security consequences (accepted)
1. The TLS handshake completes with an unverified peer, and our `FLASH_WS_HELLO` (device id +
   friendly name) is sent before the binding check. An attacker on the typed IP therefore learns
   those two fields. Accepted: the user deliberately dialed that address, the fields are the same
   ones broadcast in mDNS on the LAN, and no message, file or key material crosses before binding.
2. First contact over a manual dial pins whatever key answers, exactly as first contact over
   discovery does. The 6-digit pairing PIN remains the human check before any trust is granted.
3. A peer with an existing pin is *not* weakened: a different key answering its id is rejected after
   HELLO, the connection is closed, and the user sees "security key does not match".

### Verification
- `TofuX509TrustManagerTest`: deferral off by default still fails closed; deferral on reports the
  leaf and never consults the verifier; a known device id ignores the deferral and fails closed.
- `SecureWsTransferLoopbackTest`: a real TLS loopback dial with `peerDeviceId = null` completes and
  surfaces the server's leaf fingerprint; a dial that names the peer still fails closed on a bad pin.
- NOT device-verified: the end-to-end "Connect by IP to an undiscovered phone" flow needs two
  devices.

### Revisit when
Pairing moves to a channel that authenticates the peer before the WS handshake (e.g. QR-carried
SPKI), which would let a manual dial name its expected key up front and remove the deferral.

## ADR-041 — A 15-minute WorkManager wake-up flushes the outbox after the process is killed, then stops the engine again

### Decision
Add `androidx.work:work-runtime-ktx` and a periodic `FlashKeepaliveWorker` (unique work
`flash-keepalive`, 15-minute period, constraints: network connected + battery not low), scheduled
from `FlashApplication.onCreate` with `ExistingPeriodicWorkPolicy.KEEP`.

The worker is a **flush-and-announce** job, not a residency mechanism:
1. If the engine is already running (service alive, UI open) it returns immediately and touches
   nothing.
2. Otherwise it starts the engine, waits up to 45 s for a session to come up (the engine's own
   `notifyPeerSessionUp` drains the outbox the moment one does), plus a 10 s drain grace.
3. In a `finally`, it stops the engine again — **unless** `FlashBackgroundService.isActive()` or the
   process is foreground by then, i.e. the user or the service adopted it while the worker ran.

### Context
`FlashBackgroundService` is `START_STICKY`, which covers a process the *system* killed. It does not
cover the user swiping the app away, and on Xiaomi/HyperOS, Transsion and Huawei the OEM killer ends
the process outright. Nothing then wakes Flash: messages already durable in the outbox sit there
until their 30-minute give-up budget (`OUTBOX_GIVE_UP_AFTER_MS`) expires and they go FAILED, and the
peer sees the device offline. JobScheduler, which WorkManager drives, is the one mechanism that
still gets a slot in a Doze maintenance window.

### Why stop the engine again
`DiscoveryEngineHolder` acquires the partial wake lock and the Wi-Fi lock for the engine's lifetime
(the ERROR-025/026 fix — see ADR history and `logs/errors.md`). A worker that started the engine and
walked away would leave those locks held for good, every 15 minutes, on a device whose app the user
has closed. That is precisely the "stuck partial wake lock" battery profile the hardening pass was
worried about — and unlike the reverted §1.3 B change, stopping here costs nothing, because there is
no live session to protect.

### Alternatives considered
- **Shorter interval / expedited work.** 15 minutes is WorkManager's floor for periodic work;
  expedited quota is meant for user-visible work and would be spent immediately.
- **Start the foreground service from the worker.** Refused by Android 12+ background FGS-start
  restrictions in exactly the case that matters.
- **AlarmManager exact alarms.** Needs `SCHEDULE_EXACT_ALARM`, which Play restricts to alarms/clocks
  and which Doze defers anyway.
- **Do nothing (the pre-existing state).** Rejected: silently losing already-composed messages after
  a swipe-away is the worst failure mode a messenger has.

### Honest limits (do not over-trust this)
- Not a delivery-latency mechanism: worst case a message waits ~15 minutes for the wake-up.
- On the OEMs that motivate it, jobs are *also* restricted until the user grants autostart — the
  `OemBatteryOptimizationHelper` deep links added alongside are the other half of the fix. After a
  user-initiated "force stop", nothing runs until the app is launched again, by design.
- A short connect-and-flush is all it does; it is not a mesh resume.

### Verification
- `:app:compileDebugKotlin` + `:app:testDebugUnitTest` green; merged manifest carries
  `androidx.startup.InitializationProvider` and WorkManager's `RescheduleReceiver`.
- NOT unit-tested: `:app` has no Robolectric harness, and `TestListenableWorkerBuilder` needs an
  Android context. Device verification owed:
  `adb shell cmd jobscheduler run -f com.transfer.flash <jobId>` after swiping the app away with a
  message queued, then confirming delivery and that the engine stopped afterwards
  (`FlashKeepalive` log lines).

### Revisit when
Device evidence shows either that the wake-up never fires on the target handsets (then the OEM
autostart prompt is the only lever left), or that the outbox is emptied by other means before it
fires (then this is dead weight and should be removed).

## ADR-042 — Pairing protocol v2: commit-then-reveal code bound to the TLS identities and ephemeral keys

### Decision
Replace the v1 numeric comparison with a Bluetooth-style commitment protocol (shape in
`docs/security.md` §3.1, primitives in `core/security/.../pairing/PairingV2.kt`):
- The initiator commits to a fresh 16-byte nonce in `PAIR_REQUEST`; the responder reveals its nonce in
  a new `PAIR_NONCE` frame; the initiator opens its commitment in a new `PAIR_REVEAL` frame.
- The 6-digit code is `H(fp_I ‖ fp_R ‖ epk_I ‖ epk_R ‖ N_I ‖ N_R) mod 10^6`: role-ordered,
  length-prefixed, domain-separated.
- Each side refuses a pairing fingerprint that is not the key TLS pinned for that peer (new required
  `DefaultFlashPairingProtocol(peerIdentityPin = …)`).
- `PAIRED` must repeat exactly the fingerprint and ephemeral key the code covered.
- One shared `PairingWireCodec` replaces the app's and the desktop's private codecs.

Owner decisions (2026-09-23): existing v1 pairings are **kept but marked unverified** with a
"Verify" action; pairing with a v1 peer is **refused** with "update Flash on the other device".

### Context
Audit S2 found v1's code derived from the two static fingerprints only (grindable in seconds).
Implementing the fix exposed two worse gaps: the code covered neither the ephemeral keys that become
the E2E session key nor the key TLS authenticated, so a man-in-the-middle could relay the real
fingerprints (codes match, users approve) while holding both TLS sessions and the session key.

### Alternatives considered
- **Longer code only** (8–10 digits). Raises the grinding cost but fixes neither the ephemeral-key
  substitution nor the TLS-binding gap.
- **QR code carrying the SPKI.** Stronger (no human comparison) and still the right future option,
  but needs a camera flow on both platforms; not a drop-in fix.
- **Keep v1 for mixed fleets with a warning.** Rejected by the owner: it keeps creating forceable pairings.

### Consequences
- **Wire-protocol break for pairing only:** v2 cannot pair with 2.0.0-beta devices; chat, calls and
  transfers with already-paired v1 peers keep working (their pins are enforced by audit S1).
- `DefaultFlashPairingProtocol` gained a required constructor parameter (public API change).
- `PairingPhase` gained `AwaitingPeerNonce` and `AwaitingPeerReveal`; exhaustive `when`s in hosts updated.
- `FlashTrustStore` gained `markVerified`/`isVerified` (default no-op/false; implemented in both stores).
- The interop fixtures (`DesktopInteropHarness`, `HarnessTestSupport`) now run real TLS, the only way a
  v2 pairing can succeed, which makes `DesktopPairingLoopbackTest` an end-to-end test of S1 + S3 + v2.

### Verification
`PairingV2Test` (7) and `PairingWireCodecTest` (5) on host + JVM; `DefaultFlashPairingProtocolTest` (14,
including v1 refused, identity mismatch on both sides, forged reveal, substituted ephemeral key making
the codes differ, tampered PAIRED); `PairingSessionStateMachineTest` (33); `FlashPairingCoordinatorTest`
(6, including v1 peer refused and a non-TLS-pinned claimant never shown a code);
`DesktopPairingLoopbackTest` over real TLS sockets. **Not device-verified.**

### Revisit when
A QR/NFC out-of-band channel exists; then the SPKI can be authenticated directly and the human comparison
becomes a fallback.

## ADR-043 — Third-party notices are generated at build time, offline, with a missing-text gate

### Decision
`:app` and `:desktop` apply the AboutLibraries Gradle plugin 15.2.0 (Apache-2.0, **build-time only**, no
runtime library). A `ThirdPartyNoticesTask` in `buildSrc` turns its output into
`THIRD_PARTY_NOTICES.txt`, which ships as:
- an Android asset (generated from the release runtime classpath for every variant);
- a desktop classpath resource;
- a file in the installer's app resources (`appResourcesRootDir/common`).

The plugin runs with `offlineMode = true`. Every licence text is checked in under `config/aboutlibraries/`
and refreshed by `tools/licenses/fetch_license_texts.py`. The build **fails** when a component has no
licence text.

### Context
Audit C1–C3 (2026-09-23): the APK and the installers redistributed BSD/Apache code without any notice.

### Why this shape
- **Offline, checked-in texts.** Online, the plugin downloads texts during the build and silently drops
  them on failure, so the notice would depend on the build machine's network.
- **Native code.** libwebrtc (both platforms), Skia inside skiko (desktop), SQLCipher with SQLite and
  LibTomCrypt (Android) and SQLite3MultipleCiphers (desktop) ship no licence metadata. Their texts are
  attached, via regex overrides, to the artifact that carries them, so a desktop-only payload never
  appears in the Android list. libwebrtc's per-component list comes from webrtc-sdk's generated
  `WEBRTC.md` (m92) plus the six components M125 added. Listing extra components is harmless;
  omitting one is not.
- **The vendored `webrtc-kmp` fork** is invisible to the plugin (composite substitution), so it is added
  as a config-only entry.
- **NOTICE files (Apache §4(d)).** A scan of every shipped jar and aar found exactly one
  (`jakarta.inject-api` 2.0.1); webrtc-java's NOTICE lives in its repository. Both are included. A
  build-time jar scan was judged not worth its cost at 1 hit in about 200 artifacts. Re-scan when
  dependencies change.
- **`buildSrc`**: a task class declared in a `.kts` script compiles as an inner class, which Gradle
  can't instantiate and the configuration cache (enabled) can't store.

### Alternatives considered
- Google `oss-licenses-plugin`: Android-only, and it produces no text for native code.
- A hand-written notices file: goes stale on the first dependency bump, and nothing catches it.

### Not done (owner decision, 2026-09-23)
No in-app "Open-source licences" screen. The file ships inside the APK and the installers.

### Revisit when
A new native payload is added, or a POM changes its licence (the gate fails and names it).

## ADR-044 — Groups of up to 20 through vouched introductions (supersedes ADR-030's 6-member limit once implemented)

### Date
2026-09-24

### Status
**ACCEPTED by the owner, PARTLY IMPLEMENTED. V0 (threat review) COMPLETE 2026-09-29; V1a (hardening of today's groups) BUILT
2026-09-29 (`3f33c61`, device check GT-01 owed); V1 (signed membership and messages) BUILT 2026-09-30 (S1 `e8e6d08`, S2 `029ec26`,
S3 `1e3ad36`, S4 and docs below; device check GT-02 owed); V2 (vouched trust, groups of 20) BUILT 2026-09-30 (S1 `bc4e687`, S2
`e4cc004`, S3 `6684120`, S4 `b67923f`, S5 `9674ab0`; device check GT-03 owed, see "V2 built" at the end of this ADR).** Legacy
groups keep `GroupPolicy.MAX_MEMBERS` = 6 and ADR-030's rules; v2 groups take up to 20 (`MAX_MEMBERS_V2`). The V0 findings and the V1/V2
design are in `docs/group/v0-threat-review.md`; see "V0 findings (2026-09-29)" at the end of this ADR.

**Update 2026-09-29 (ADR-056):** the target is **20**. V3 (= PC6 / MEAS-02) is postponed to `docs/FUTURE-OPTIMIZATION.md`
FO-05, so **32 is parked** until it is measured. The trust model (V0 to V2) and the per-mode session cap are the next
work after DR2/DR3/DR5. Group attachment fan-out (N-1 uploads) is parked as FO-04.

### Context
The owner wants chat groups of 20 or more, video calls of 8 and voice calls of 12 (`docs/calling/GROUP-VIDEO-PLAN.md`
§5). Bandwidth isn't the blocker; ADR-030's trust rule is. Verified in code on 2026-09-24:
- Every inbound group frame requires the transport peer to be paired (`FlashTrustStore`) and an active member.
- `RealFlashChatRepository` drops an inbound `GroupWireFrame.Add` if **any** added member isn't already trusted by
  the receiver. So today a member can only be added if every existing member has paired with them.
- Call legs are gated by `CallCoordinator.isTrustedPeer`, which has the same pairwise requirement.
- Membership frames are **not signed**. They're authenticated only by the TLS session they arrive on. The only
  role is `owner` (the creator); any active trusted member may send an `Add`.

Pairwise pairing costs N(N−1)/2 code checks: 15 for 6 members, 190 for 20, 496 for 32. Above about 8 that doesn't
happen in practice, so the caps would exist only on paper.

### Decision
1. **Vouching.** When a member adds someone, the `Add` carries the new member's identity: their TLS certificate
   fingerprint, as pinned by the adder through their own pairing. Other members accept a connection from that
   device **only if** its TLS certificate matches the vouched fingerprint. The channel stays encrypted and
   authenticated; what changes is *who vouched for the key*, the adder instead of the receiver's own code check.
2. **Signed membership operations.** A vouch must survive relay (catch-up, members who were offline), so `Add`,
   `Leave` and `Remove` gain a signature by the author's identity key over (groupId, opId, version, members and
   fingerprints). A receiver checks the signature against the author's *own* trusted or vouched key. An unsigned
   or wrongly signed operation is dropped, fail-closed as before.
3. **Who may vouch.** Initially, only the group `owner` (the creator) may add members. This keeps the chain of trust
   one hop deep: a member trusts a vouched key because they paired with the owner, never through a chain. Whether
   other members may add is left to V0.
4. **Scope of vouched trust.** A vouched identity is trusted **only** for (a) group frames of the group that vouched
   for it and (b) group-call legs of that group. It never grants direct 1:1 chat, file transfer or 1:1 calls.
   Those still need real pairing. Leaving or being removed from the group revokes it.
5. **The UI is honest.** Vouched members show "Added by [owner]" and a one-tap "Verify" that runs normal pairing
   and upgrades them to paired. A key change on a vouched member is treated like a TOFU mismatch: blocked, and
   the user is told.
6. **Limits.** `MAX_MEMBERS` becomes 20 when V2 lands. 32 requires V3's reconnect-storm and keepalive-battery
   measurements on the Belfone.

### Alternatives considered
- **Raise to 20 and keep pairwise pairing:** rejected by the owner. 190 pairings means large groups never form.
- **Stay at 6 until per-sender E2E keys exist:** rejected by the owner. Too long a wait; it also leaves the 8/12
  call caps unreachable.
- **Transitive trust (anyone vouches, chains allowed):** rejected. One compromised or careless member could admit
  anyone, and revocation becomes a graph problem.
- **Group-wide shared secret / pre-shared key:** rejected. It authenticates "someone in the group", not a device,
  so a removed member keeps access until the secret rotates.

### Consequences
- The wire format changes (signed membership operations with fingerprints). A codec version bump is needed; old
  clients must reject, not misread, the new frames.
- A trust predicate with scope (paired, or vouched-for-group-X) replaces the boolean `isTrustedPeer` at the group and
  group-call gates only. The 1:1 paths keep the boolean.
- The TLS layer must accept a vouched fingerprint as a pin for a peer the user never paired with, scoped to group
  sessions. This touches `TofuX509TrustManager` and must be designed in V0, not patched in.
- Weaker than pairing, by design: members trust the owner's judgment and the owner's own pairing. The owner's
  device is a single point of trust for the group.
- **Found 2026-09-28:** every host caps live sessions at 8 (`SessionHardeningPolicy`). A mesh group above 9
  members cannot connect fully until that cap is raised; the per-mode cap is decided in presence phase PC2 and
  must land before V2 sets `MAX_MEMBERS = 20`. **Done 2026-09-29: ADR-057 (ceiling 24, dial budget 20).**

### Phases
- **V0 Threat review:** a malicious owner; a compromised member device; a replayed or forged `Add`; a key change; a
  removed member reconnecting; downgrade to unsigned frames; the TLS pinning path for vouched keys. Output: this ADR
  amended with the findings. **No code before V0.**
- **V1 Signed membership:** identity-key signatures on membership operations; the codec version bump; tests for
  forgery, replay and downgrade.
- **V2 Vouched trust:** the scoped trust predicate, vouched TLS pins, call legs within the group, the UI labels and
  "Verify", `MAX_MEMBERS = 20`. Owner device check with at least 4 devices, where 2 have never paired.
- **V3 Scale measurement** (executed as PC6 of `docs/network/PRESENCE-CONNECTIONS-PLAN.md`, 2026-09-24): 20 sessions per device: keepalive battery over 1 hour, a reconnect storm after a Wi-Fi
  blip, mDNS load. Logged in `logs/experiments.md`. Decides 32.

### Revisit when
Per-sender E2E keys arrive (`keyEpoch` > 0): these can then replace vouched transport trust. Also revisit if
attachments in groups land, since N−1 uploads from the sender need a relay design at 20.

### V0 findings (2026-09-29)

Full detail: `docs/group/v0-threat-review.md`. Read in code, not exercised on a device. No code changed by V0.

**Bugs in today's groups, exploitable by a paired peer that knows a group id** (cheap to fix without signatures, and they
would grow from 6 to 20 members if vouching were built on top of them, so they are fixed first as V1a):
- **F-1** `Create` overwrites an existing group (no known-id check, `@Upsert`).
- **F-2** `State` is accepted from any paired peer, not only members; the "ids unique" check compares a list with itself.
- **F-3** membership versions are sender-chosen wall-clock ms compared with `>`: one huge value poisons a row for good.
- **F-4** `handleSyncPush` ingests any push (this device recorded no request): an active member can plant history under
  its own id with a chosen display name. *Corrected the same day: the first wording said a member could forge another
  member's authorship; the wire cannot carry that, see F-9.*
- **F-9** (found while fixing F-4) a relayed message loses its author on the wire: the codec drops the pushed message's
  `from` and decodes it as the pusher, so synced history is stored as sent by the relayer and delete-for-everyone authority
  follows the relayer. ERROR-082, OPEN, fixed in V1 by a signed `author` field.
- **F-5** `State` carries only active members, so leave/removal tombstones never converge by reconcile.
- **F-6** names come from the sender; **F-7** any active member may Add; **F-8** unpaired connected peers already reach 1:1
  paths (adjacent debt, unchanged by this ADR).

**Design decisions taken by V0 (they refine, and where noted replace, the Decision section above):**
1. **Per-subject signed `MemberCert`s plus an owner-signed `GroupCharter`**, not one signature per `Add` operation
   (replaces the "signed Add/Leave/Remove operation" wording in Decision 2). A cert is verifiable alone, merges per roster row and
   relays without extra context. The cert carries the subject's **SPKI**, not only its fingerprint, because the trust store keeps
   fingerprints and a relay-only verifier could otherwise not check a signature.
2. **`seq` counters replace wall-clock `membershipVersion`** in v2 groups (closes F-3). Order is `(seq, opId)`, strictly
   greater wins, so `membershipUpdateWins` is reused.
3. **Only the owner adds, removes and renames** in v2 groups; a member may sign their own leave (Decision 3 confirmed; the
   "no admins" 2026-09-07 rule is superseded for v2 groups).
4. **Group messages are signed by their author** (closes F-4 and F-6 for v2 groups). *Owner confirmation requested; see
   below.*
5. **The TLS layer does not change.** `TofuX509TrustManager` only asks `FlashPinVerifier.isPinned`; the vouch lands in the
   trust store as a pin with a **source** (`PAIRED` > `VOUCHED(groupIds)` > `TOFU`). A vouch installs its pin before the peer
   connects, replaces an unverified `TOFU` pin (this defeats a device that connected first as the target id), never overrides
   a `PAIRED` pin (mismatch is shown, member not trusted until re-verified), and is deleted when the last vouching group is gone.
   This corrects the "must touch `TofuX509TrustManager`" line in Consequences.
6. **The predicate `isGroupTrusted(groupId, peer)`** (paired, or an active verified cert for that group) replaces the boolean
   at the group frame handler and the three group frames in `CallCoordinator` only. 1:1 chat/files/calls and push-to-talk keep
   `isTrusted`. Group attachments go only to paired members. Presence and endpoint tips keep their existing "paired or fellow
   group member" eligibility, fed from the verified roster; a vouched pin counts as pinned for tip dialing (this is what lets a
   mesh of 20 form).
7. **Old clients:** v2 frames use new action names (unknown actions are ignored, invariant 1); HELLO gets an additive `gv`
   field; `PROTOCOL_VERSION` does **not** change (a mismatch fails the whole handshake). Legacy groups stay legacy (at most 6)
   and are not upgraded in place; the owner may add to a v2 group only devices that advertised `gv >= 2`.
8. **Downgrade rules:** a known group id is never re-created, a charter replaces a legacy record of the same id, a v2 group
   never accepts unsigned membership frames again.
9. **Resource caps:** at most `MAX_MEMBERS` active certs plus 64 tombstones per bundle, verified certs cached by hash, one
   bundle per group per peer per 30 s.

**Accepted limits:** the owner is a single point of trust and of failure (lost owner device = frozen roster, no ownership
transfer); vouched trust is weaker than pairing and the UI says so; no forward secrecy or per-sender keys, so a removed member keeps
what they received.

**Revised phases (replace the V1/V2 sketch above; V3 unchanged and parked, FO-05):**
- **V1a** hardening of today's groups, no wire change, no signatures: F-1, F-2 (+ duplicate-id rejection), F-4, F-5, each with a
  test that fails on the old code. **BUILT 2026-09-29** (ERROR-081, `docs/protocol.md` "Receiver rules"). Notes: F-4 is
  "solicited pushes only" (`OutgoingSyncRequest`: syncId + asked peer + group, 10 minutes, 256 entries); `State` carries
  tombstones only up to 6 rows in total because every shipped codec rejects a longer roster; a member this device has not
  yet learned about cannot teach it the roster until the owner's next `State`. F-3, F-6, F-9 remain for V1.
- **V1** signed membership and messages for v2 groups, HELLO `gv`, `docs/protocol.md`, golden vectors, persistence migration.
- **V2** vouched trust, pin sources in both trust stores, planner dialing of vouched members (read `ConnectionPlanner` first;
  V0 did not trace it), `MAX_MEMBERS = 20`. **Prerequisite done 2026-09-29 (ADR-057):** the session ceiling is 24 and the dial budget 20; V2 adds a test that
  `MAX_MEMBERS - 1` fits the budget, because `core:network` cannot see `GroupPolicy`.

**Owner decisions (answered 2026-09-29, chat; both the recommended default):** (1) **sign group messages, not only membership:
YES**; (2) **legacy groups are not upgraded in place: YES**, they stay legacy (up to 6, V1a rules). V1 is unblocked.

### V1 built (2026-09-30)

Plan and rationale: `docs/group/v1-signed-membership-plan.md` (D1 to D10). Wire: `docs/protocol.md` "v2 groups". Security
summary: `docs/security.md` section 8. Slices: S1 protocol layer, S2 wire and HELLO `gv`, S3 schema v6, S4 repository and hosts.

**Amendment to the V0 review's rule 4 (D1).** The review proposed "a charter replaces a legacy record of the same id". V1 does not
need that rule: a v2 group id is `g2-` plus a hash of the owner's key and a nonce, so an id names exactly one possible owner and
nobody can pre-create it. The prefix is reserved; a legacy frame for a `g2-` id is dropped, and there is no replace-legacy path.
Legacy groups keep their ids and rules.

**Decision D10, taken while building S4: the owner takes an invitee's key from the live TLS session.** A cert carries the subject's
SPKI, and nothing stored had it (the trust store keeps only the pin, a hash). `WsConnection.peerPublicKeyEncoded` reads the leaf
key after the handshake and it is exposed as `FlashDevice.identityKey`; the TLS certificate key is the identity key, so
`SHA-256(key)` is the pin, and the owner refuses to sign a cert for a key the pin does not vouch for (`keyMatchesPin`). A device that
advertises `gv >= 2` but has no key or a mismatching one fails create/add (`V2_KEY_UNAVAILABLE`); it never silently becomes a legacy
group. Alternatives rejected: a new key-exchange frame (a second channel to keep consistent with TLS, more wire) and storing the
SPKI in the trust store at pairing (schema and both trust stores change, and existing pairings would have no key).

**Also decided while building (recorded so a later reader does not re-derive them):**
- Only a cert that would replace what the receiver holds is verified and counted against the per-peer budget; a stale bundle is free.
- A known group's bundle must come from an active member of the stored roster, or carry a verified active cert for the sender.
  An unknown group's bundle may come from any paired peer but must carry a valid, active cert for the receiver.
- A v2 group never exceeds `MAX_MEMBERS_V2` (6, equal to `MAX_MEMBERS` until V2) active members after a merge.
- The stored label is the owner's signed label; `updateMemberDisplayName` skips rows with a `certSig`, so a peer rename cannot
  change what a v2 roster shows.
- A message row without an author signature is never relayed in a v2 group; a direct message or relayed push needs an *active*
  author, so **sync does not re-deliver a former member's messages** (accepted limit, `docs/security.md` section 8).
- Messages are not budgeted, only bundles.

**Still open before V2:** the device check GT-02, the sign/verify cost measurement MEAS-08, and the V2 prerequisites already
listed above (vouched pins, planner dialing of vouched members, the `MAX_MEMBERS - 1 <= DIAL_BUDGET` test).
*(Update 2026-09-30: the V2 prerequisites are built, see "V2 built" below; GT-02 and MEAS-08 are still owed.)*

### V2 built (2026-09-30)

Plan and rationale: `docs/group/v2-vouched-trust-plan.md` (E1 to E6). Security summary: `docs/security.md` section 9. Wire:
`docs/protocol.md` (no change; the V2 paragraph states it). Slices: S1 trust stores (`bc4e687`), S2 messaging rules, owner remove and
groups of 20 (`e4cc004`), S3 group calls and host wiring (`6684120`), S4 dial-budget/presence/ECO tests (`b67923f`), S5 UI labels and
Verify (`9674ab0`).

**Decisions taken while building (recorded so a later reader does not re-derive them):**
- **`gv` stays 2, no wire change.** V1 and V2 were never released apart, so no field device has V1 without V2. A wire bump would have
  broken nothing but also bought nothing.
- **Vouching goes through the pin store, not the TLS layer.** `FlashTrustStore` gained four abstract methods (`pinSource`,
  `vouchVerdict`, `applyVouch`, `revokeVouch`) with no default body, so the compiler finds every implementer; a default no-op would
  have turned vouching off silently on a host. `PinSource` is derived from existing state plus one new per-device set of vouching
  group ids. Rejected: a second trust list read by `TofuX509TrustManager` (a TLS change with two sources of truth for one decision).
- **The group gate never reads the pin store.** A vouch is honoured when the peer's *live* TLS key equals the cert key, so a first-use
  pin an attacker planted, or a session opened before the vouch replaced the pin, cannot speak as a member. Rejected: gating on
  `PinSource == VOUCHED` (correct only if the pin store and the roster never drift).
- **The port is `GroupVouching`, the adapter is `TrustStoreGroupVouching` in `core:engine`.** `core:messaging` stays free of a
  `core:security` type at its edge; the adapter is wired identically in `DiscoveryEngineHolder`, `Flash.create` and `DesktopEngine`
  (the same shape as `FlashGroupCrypto`).
- **Trust is one hop deep.** The receiver must be paired with the owner; only the owner's cert vouches; a vouched member's certs are
  never a source of trust. Files, 1:1 and push-to-talk are not opened by a vouch (group attachments are paired-only both ways).
- **Vouching is the first side effect of `onBundle`, after every ignore check, and `ensureVouches` self-heals** a trust store that was
  cleared. `leave()` revokes every vouch of the group.
- **Limits:** `MAX_MEMBERS_V2` = 20, `MAX_BUNDLE_CERTS` = 84. `core:engine` holds the test `MAX_MEMBERS_V2 - 1 <= ConnectionModePolicy.DIAL_BUDGET`
  (the only module that sees both); a member of a full group holds 19 sessions, so the ceiling of 24 (ADR-057) leaves 5 for anything else.
- **Owner remove is built without a UI** (an API and tests: `removeGroupMember`, signed tombstone, revokes the vouch on receivers).
  Reason: the member sheet has no destructive per-row action design yet (UI-029 addendum); revisit when the owner asks for it.
  **Superseded 2026-09-30 (`39d8905`): the owner asked, and the UI is built.** UI-029 addendum 2 (DESIGNED first, three approaches):
  a trailing **Remove** action on every row but the owner's own, then `FlashRemoveMemberDialog` (copy says a removed member keeps
  what they already received). Ownership is decided by the repository (`FlashConversationUiState.canRemoveMembers` = v2 group and
  this device is `groupCreatedBy`), never derived in the UI; `removeGroupMember` moved onto the `FlashChatRepository` interface with a
  declining default. Rejected: a long-press menu (no visible affordance, custom accessibility actions, no desktop habit) and a
  per-member detail sheet (a new surface for one action; the likely home if promote/demote ever arrive).
  **Found while building:** the conversation state read the roster inside its combine but never re-ran when the member table
  changed, so a removed member would have stayed in an open sheet (the same staleness applied to a leave or an add made on another
  device). The outer combine now includes `groupMemberDao.observeMembers` for a group conversation, which also refreshes the header
  member count. Unit tests: `SignedGroupsTest` (canRemoveMembers for the owner only, and the roster drops the removed member; both
  fail if the change is reverted), `FlashGroupMembersLogicTest` (who is removable, dialog copy).
- **Removal ripple (2026-09-30, ERROR-083).** Reviewing what removal does to the *other* devices found four gaps, all fixed without a wire
  change: (1) a member removed while offline was never told (reconcile skips inactive peers, members ignore the removed device's own
  roster), so a member now sends an inactive v2 peer the owner's tombstone alone (`removalNoticeFor`); (2) a removed or left device could
  keep sending (rows stayed `PENDING` for good), so sends refuse and `FlashConversationUiState.selfMembership` swaps the composer for a
  notice (UI-029 addendum 3, three approaches: disabled composer, delete the chat, notice bar; the notice bar chosen); (3) a device that
  is out ignores every bundle but an invitation back, withdraws the vouches when it verifies its own tombstone and takes no group
  traffic; (4) the call gate ignored roster activity for a paired peer, so hosts now use `isGroupCallPeer` (active row and local device
  still a member) while `isGroupPeerTrusted` stays as it was. Rejected: sending the removed device the full roster; relying on the
  removed device to forward its own tombstone. **Known limit:** removal is eventually consistent, and a member that has not converged
  still sends to the removed device; only per-sender keys would close that.
- **UI (UI-029 addendum, DESIGNED first):** a third line "Added by <owner> · not verified" and a trailing **Verify** action; Verify
  reuses ordinary pairing and adds no trust logic to the UI. Alternatives considered in `docs/ui/group-ui.md`.

**Accepted limits:** those of `docs/security.md` section 9, chiefly: a lying owner can vouch a key it controls (mitigated by the
label and Verify); a removed member keeps what they received; vouched members get no files; an established call leg is not
re-checked; deleting a chat without leaving keeps its rows and vouches.

**Not verified on a device.** GT-03 (four or more devices, two of them never paired with each other) is owed, as are GT-02, SC-01,
SC-02, MEAS-08. Do not describe groups of 20 as tested until they are.

**Revisit when:** ~~the owner wants remove in the UI~~ (built 2026-09-30); what the removed member sees on their own device is
undesigned; per-sender keys or ownership transfer are requested; a group needs more than 64
tombstones; MEAS-02 / PC6 (FO-05) is run and 32 is reconsidered.

**Superseded in part by ADR-073 (2026-10-04):** the owner reversed the rejection of a group-wide shared secret ("Alternatives considered" above) on 2026-10-03/04 (decision D1). Under ADR-073 the secret is used only to join, to rotate and for an optional discovery beacon; the device key stays the identity and the signed roster stays. Everything else in this ADR stands. ADR-073 is PROPOSED until the owner accepts its text.

## ADR-045 — One connection planner decides who dials; modes will own the connection policy

### Date
2026-09-28

### Status
**IMPLEMENTED (PC2), device check pending** (P8: testing after PC1–PC5 and group calling). Plan:
`docs/network/PRESENCE-CONNECTIONS-PLAN.md` §3.5–3.6. The ECO/BOOST rules of §3.4 are PC5 and extend this ADR.

### Context
The auto-connect decision existed three times, and the copies had drifted:
- the app holder's sweep with `app/.../net/AutoConnectGate`, plus the hotspot gateway probe and call-quiet;
- `core:engine`'s `Flash.create` sweep with a ported gate (`core/engine/.../internal/AutoConnectGate`, `PlatformLock`),
  without the `isReconnectInFlight` check;
- the desktop's `dialIfNeeded`, with no suppression window (an unreachable peer was redialed every 5 s) and a
  registry-presence session check where the phones had used the freshness check since ERROR-031.

Both sides of every pair also dialed at the same moment on first sighting. That is the ERROR-023 glare case, where
the losing dial hangs for the full 6 s handshake timeout. `DesktopEngineAutoDialTest` had recorded such a run.

### Decision
1. **`ConnectionPlanner`** (`core/network/.../planner/`, commonMain, no platform types) is the only copy of the
   rules. It keeps the old gate unchanged: skip yourself, a live session clears the peer, never dial while the
   reconnect engine is redialing, one attempt per 15 s, never two at once.
2. **`AutoConnector`** is the shared driver. It sweeps every 5 s, on each discovery edge, on `sweepNow()` (screen-on,
   manual retry) and when a deferred dial falls due. The app holder, `Flash.create` and `DesktopEngine` all use it,
   and the three hand-written loops and both `AutoConnectGate` copies are deleted.
3. **Deterministic first dialer:** in a new no-session episode the lower device id dials at once, and the higher id
   waits 1.5 s and dials only if no session has landed. The plan said "the backup-loop floor" (4 s). The wait is
   shorter because pairing gives up after 3 s without the peer's HELLO, and when discovery is one-sided (a hotspot
   drops mDNS) the higher id is the only side that can dial.
4. **Staggered storms:** after at least 4 unexpected drops within 3 s, the first attempt of every reconnect loop for
   the next 30 s is delayed by `hash(local|peer) mod 2 s`. This includes the Wi-Fi-rejoin "immediate" redial. It is
   in both `WsFlashNetwork` and `JvmWsFlashNetwork` (`ReconnectStagger`). A single drop is never delayed.
5. **Lock-free state:** the planner's state is immutable and replaced by compare-and-set on a `MutableStateFlow`.
   `core:network` deliberately declares no expect/actual classes, so it gets no `PlatformLock` copy.
6. **Modes own the connection policy (PC5).** The planner takes the mode later. Today it implements STANDARD for
   every mode. The **session cap per mode** (`SessionHardeningPolicy`, 8 today) is decided in PC5, not here.

### Alternatives considered
- **Move the gate to core:network and keep three loops:** leaves the drift that produced the desktop gaps.
- **A `PlatformLock` copy in core:network:** needs `-Xexpect-actual-classes`, which the module deliberately avoids.
  Compare-and-set is enough for a state this small.
- **Per-device stagger (`hash(deviceId)`), as the plan wrote it:** it spreads phones but not one phone's own loops.
  A per-pair hash does both and is still deterministic.

### Consequences
- The desktop now has a 15 s suppression window and the ERROR-031 freshness check. `Flash.create` now skips peers the
  reconnect engine is redialing, and logs its dials.
- The higher-id side's first dial comes up to 1.5 s later. If the lower id cannot reach it (ERROR-073's refused
  port), first contact is 1.5 s slower.
- `core:engine`'s `PlatformLock` has no users left. It is kept for now.
- Log text is unchanged (`Auto-connect dialing peer=`, `Auto-connect result peer=… success=`,
  `Auto-connect dialing gateway`), so `tools/pc0/phone-baseline.ps1` still counts dials.

### Revisit when
PC5 adds modes; PC6 measures reconnect storms; or discovery resilience (ADR-047) feeds new sources into the planner.

## ADR-046 — Presence sharing: mutual contacts only, Ghost never shared, tips dialed only against a pin

### Date
2026-09-28

### Status
**IMPLEMENTED (PC4), device check pending** (P8: testing after PC5 and group calling). Plan:
`docs/network/PRESENCE-CONNECTIONS-PLAN.md` §3.2. Wire format: `docs/protocol.md` "Presence sharing".

### Context
The owner's idea (plan §3.2): a phone passes on what it knows ("I'm connected to user 2, at 192.168.1.20"), so user 3
sees user 2 as Online through user 1 even when user 3's own discovery misses user 2 (hotspots drop mDNS, OEM
freezers stop advertising). The owner decided: mutual contacts only, Ghost devices never shared, at most 2 hops.

### Decision
1. **One implementation for all hosts.** `PresenceCodec` (wire), `PresenceState` (all rules; deterministic, with
   injected time and view) and `PresenceExchange` (one coroutine; bounded input channel that drops the oldest;
   publishes `reachablePeerIds` and `tips`) live in `core:network` commonMain. The app holder, `Flash.create` and
   `DesktopEngine` only plumb frames, a `PresenceLocalView` snapshot and a send function.
2. **Mutual contacts through salted hashes.** The reporter sends a random salt per session. The asker sends
   `SHA-256(tag || salt || id)` truncated to 8 bytes for each of its contacts, and the reporter answers only for
   matches it knows itself. Group fellows need no hash, because rosters are already shared. SHA-256 is injected
   (`FlashFingerprint.fingerprint`), because `core:network`'s common code has no crypto dependency.
3. **Ghost travels in a presence hello, not in `FLASH_WS_HELLO`.** No change to the session handshake or the
   network classes. Safety comes from **default deny**: a directly observed device is reported only after its own
   hello said `share=1`, so a Ghost device, a pre-PC4 client or a hello still in flight is never reported.
4. **Tips are dialed only for pinned subjects, and with the subject named.** A named dial to an *unpinned* id makes
   `TofuPinVerifier` record whatever key answers (trust on first use), so a forged tip could plant a pin. Restricting
   tips to pinned subjects makes "a forged tip costs one failed dial" strictly true.
5. **Only paired peers and group fellows** send or receive presence. Received entries about non-contacts are dropped.
6. STANDARD numbers: refresh 30 s, max age 45 s, delta gap 1 s, rate burst 10 at 1/s, 3 failed tips before a sender
   is ignored. PC5 adds the ECO and BOOST rows (`PresenceConfig`).

### Alternatives considered
- **`noshare` in `FLASH_WS_HELLO`:** also changes both network classes and the handshake parser, and a default-deny
  rule is still needed for old clients, so it adds nothing.
- **Share on every session:** rejected by the owner ("mutual contacts only").
- **Unsalted hashes:** a third party could precompute hashes of known ids and link want lists across sessions.
- **Tips for any contact:** allows pin planting through trust on first use (point 4).

### Consequences
- A reporter learns which of **its own** contacts are also the asker's contacts. This is inherent in the matching,
  and within the owner's "mutual contacts" rule.
- A device is reported only after it has exchanged hellos with the reporter in the current process, even when the
  reporter's discovery sees it.
- Group headers still count only live sessions. Presence sharing feeds direct chats (the ring) and dialing.
- A device that switches to Ghost sends `share=0` on its open sessions at once, and each reporter withdraws it in its
  next delta (at most about 1 s later). Its hops-2 copies at third devices are replaced by that withdrawal or expire
  within the 45 s max age.

### Revisit when
PC5 (modes); PC6 measurements; or the 3-device check (user 3 sees user 2 through user 1) fails.

## ADR-047 — Discovery resilience: extra sources are dial hints that feed the connection planner

### Date
2026-09-24

### Status
**PROPOSED. DR1, DR2, DR3 and DR5 IMPLEMENTED 2026-09-29 (device checks DR-01 to DR-04 pending); DR4, DR6, DR7
postponed (ADR-056); DR0 is a measure-last task.** Owner order: after group calling (2026-09-24). Plan: `docs/network/DISCOVERY-RESILIENCE-PLAN.md` (DR0–DR7). ADR-045 and ADR-046 are
reserved by the presence plan.

### Context
Discovery today depends on multicast: mDNS (NSD / JmDNS) and the `224.0.0.168:45823` beacon. The hotspot
gateway probe and manual Connect by IP are the only fallbacks. Peer routes are held in memory only and deleted as
soon as discovery stops advertising a peer, so a network that filters multicast makes even a just-connected peer
unreachable after a restart.

### Decision
1. New discovery sources produce **candidate addresses only**. Identity stays with the TLS pin and HELLO binding
   (S1, ADR-040, ADR-042). A wrong address costs one failed dial.
2. Sources feed the PC2 connection planner. No new auto-connect sweep copy is added.
3. Order: remembered endpoints for paired peers (DR1) → directed-broadcast beacon (DR2) → subnet sweep limited to
   /24 or smaller (DR3) → QR first contact through pairing v2 (DR4) → hardening (DR5). BLE (DR6) only if the DR0
   failure matrix justifies it. Wi-Fi Direct (DR7) gets its own plan.
4. Persisted routes live in the encrypted DB, paired peers only (pending owner D1), and are deleted on a pin
   mismatch.

### Alternatives considered
- **Wait for Wi-Fi Direct:** it solves "no shared network", not "shared network that blocks multicast", which is
  the common case.
- **BLE first:** Android only, new permissions, steady scan cost. Deferred to DR0's evidence.
- **mDNS reflector requirement on routers:** not something users can be asked to configure.

### Consequences
- A new Room table and migration (DR1) behind a persistence port (ADR-024).
- New dependencies for DR4 (CameraX, ZXing), to be recorded here before they are added.
- `forgetEndpoint` semantics change: it removes the discovery route only.

### Revisit when
DR0 results are in; the PC2 planner's shape changes; or rotating discovery ids (audit S9) land.

### DR1 implementation notes (2026-09-29)
What was built, and where it departs from the plan's wording:
1. **Separate policy class, not a transport.** `RememberedRoutes` (`core:network` commonMain) keeps the routes and
   feeds the PC2 planner as sightings, appended after discovery's and PC4's tips. The plan's `REMEMBERED`
   `FlashRadioTransport` was **not** built: transports emit into `discoveredEndpoints`, which drives PC3's Online ring,
   so it would have shown every paired peer as Online. A remembered peer with no session stays Offline in the UI until
   a dial succeeds.
2. **`forgetEndpoint` is unchanged.** The consequence "forgetEndpoint semantics change" is met by keeping routes in a
   separate store: `knownEndpoints` is still the discovery route table and still shrinks when discovery drops a peer.
3. **Written only by the dial path.** `WsFlashNetwork` / `JvmWsFlashNetwork` call `RouteObserver.onAuthenticated`
   after TLS and HELLO proved the pinned key (and only when TLS is on, and HELLO agrees with the id the dial named);
   they call `onIdentityMismatch` when a named dial's TLS check rejects the answering key or the post-HELLO pin check
   fails. **An inbound session records nothing**: its socket has the peer's ephemeral source port and HELLO carries no
   listen port. The side that dialed (the lower device id first, PC2) therefore holds the route. Adding the listen port
   to HELLO would let both sides record; it is a wire change and needs its own ADR.
4. **Paired only** (owner decision D1, the plan's recommendation, **assumed and awaiting confirmation**): `isPaired` is
   asked on every write and read; rows of a peer that is no longer paired are deleted at load.
5. **Rules.** At most 4 routes per peer (newest first); a pin mismatch deletes that one route; a route expires only
   after 5 failed dials **and** 7 days since its first failure (the first failure time is persisted, the count is
   not); failed routes back off 30 s doubling to 10 min and the next route is offered meanwhile; `resetBackoff` runs on
   the app's re-arm and the desktop's manual retry. A dial that only lost a glare race (the peer already has a live
   session) is not a failure.
6. **Storage.** Room table `remembered_endpoints` (schema v5, `FlashSchemaSteps.STEP_4_5`, ADR-055), a
   `RememberedEndpointStore` port owned by `core:network`, and two small Room adapters because `core:engine` has no
   persistence dependency on the JVM target: `RoomRememberedEndpointStore` (engine, androidMain) and
   `DesktopRememberedEndpointStore` (desktop). A storage failure costs persistence only, never a dial.
7. **Behaviour changes to know about.** (a) Dial on demand (PC3) can now dial a remembered peer that discovery does
   not list, so a send to it costs one urgent dial (1 s budget, 5 s floor, skipped while it backs off) instead of
   waiting in the outbox. (b) `FlashNetwork.connect(device)` still resolves through the discovery table only.
   (c) ECO has no extra "remembered routes only on a network change" rule yet: it follows the planner's normal cadence
   and the backoff above.
8. **Tests.** `RememberedRoutesTest` (19, including the plan's exit criteria through the real planner),
   `JvmRouteObserverTest` (6) and its Android twin `RouteObserverTest` (5) over real TLS,
   `FlashJvmMigrationsTest` (v4→v5 validated by Room). Device check: `TEST-BACKLOG.md` DR-01.

### DR2 implementation notes (2026-09-29)
1. **Same packet, second destination.** `MulticastTransport.announceNow` sends the announcement to the group and then,
   per interface, to that interface's directed-broadcast address on the announce port (45823). Same bytes, no protocol
   change, so old clients already receive and parse it. It covers the start-up burst and the reply to a new peer too.
2. **Address from the interface, not from `255.255.255.255`.** `DirectedBroadcast.forIpv4` (pure, `commonMain`) derives it
   from each IPv4 address and prefix length and refuses /31, /32, a prefix wider than /8, point-to-point interfaces and
   unset, loopback, multicast or class E addresses. The platform's own `InterfaceAddress.broadcast` is used only when the
   reported prefix length is impossible (a documented bad-Android-release case); **that fallback is untested on a device**.
3. **Receiving needed nothing.** Both factories bind the wildcard address with `SO_REUSEADDR`, so their sockets already
   accept broadcast on the announce port. Checked in code and by a real-socket test on the Windows desktop
   (`JvmDirectedBroadcastSocketTest`). Android is unverified until DR-02.
4. **Send failures are quiet and never fatal.** `sendBroadcast` returns false for "no address" (normal, not logged), and a
   real send error is logged once per binding. The multicast send always comes first. GHOST sends neither.
5. **`broadcastEnabled` (default true) is a constructor parameter, not a user setting.** It doubles the group-addressed
   frames per announcement (one multicast, one broadcast per interface, every ~20 s); at that size it is not worth a
   setting. Revisit if DR0 shows a network where broadcast harms (some APs rate-limit it).
6. **Not distinguishable on receipt.** A `DatagramPacket` does not say whether it arrived by group or broadcast, so the
   transport cannot log which one delivered. DR-02 therefore proves it by elimination (desktop multicast blocked by a
   firewall rule, the phone still finds it) and the bind line names each interface's target.
7. **A test-JVM finding worth keeping:** on Windows a JVM without `-Djava.net.preferIPv4Stack=true` cannot bind a
   multicast socket to an adapter that has no IPv6 address (`SocketException: Invalid argument: setsockopt` in
   `setNetworkInterface`). The app already sets the flag; `:core:discovery:jvmTest` now does too, so a test measures the
   environment the product runs in.
8. **Risk accepted:** a router that forwards directed broadcasts would carry the announcement off the subnet. Modern
   routers do not (it is off by default), the payload is the same one already multicast, and it carries no secret.

### DR3 implementation notes (2026-09-29)
1. **A hit is a dial hint, never an identity.** `SweepController.hostsToDial()` lists the hosts whose port 45822 accepted a
   TCP connection. The planner (new rule 9) dials each one unnamed (`connectManual(host, 0)`, port 0 meaning
   `PREFERRED_PORT`), exactly like a gateway probe (rule 6): TLS and the HELLO binding decide who answered (ADR-040), and the
   pin is bound after HELLO. The key is `sweep:<host>`, the hit is skipped when `Links.hasSessionAtHost(host)`, is never
   deferred, and ignores the ECO dial filter (a hit exists only because the user asked, or because nothing else was
   reachable and the mode allowed a sweep).
2. **Limits (`SubnetSweepPlan`).** RFC 1918 addresses only; a /24 or smaller; own address, network and broadcast addresses
   excluded (kept when they are real hosts of a wider subnet); /31 and /32 refused; nearest hosts first; at most 4 subnets;
   32 probes in flight, 300 ms timeout; one sweep at a time.
3. **Wider than a /24: the two triggers differ.** A manual scan of a /16 or /8 sweeps only this device's own /24 block and
   says so ("Only this device's part of a large network was checked"); the automatic trigger refuses it. 254 probes are a
   scan the user asked for; 65 534 are not.
4. **Automatic trigger (D2), stricter than the plan's wording.** The plan said "paired peers and nothing discovered for
   60 s". Built: paired peers > 0, **no live session at all**, nothing discovered for 60 s, mode not ECO, no call in
   progress, at most once per network per 10 min (a refused network counts as tried). The extra conditions keep a healthy
   phone from probing its home network and keep a call's radio quiet. Manual: 5 s cooldown between scans.
5. **Hits are one-shot.** A host is offered for 60 s and forgotten after one dial (`hitDialed`, reported by the connector's
   finally block), so a host that opens 45822 but is not Flash costs one TLS attempt per sweep, not one per planner pass.
6. **The probe leaves by the same route as the dial (Android).** ERROR-035 (hotspot `ap0`, on-link `Network` binding) means
   an unbound probe could report a host reachable that the dial then cannot reach, or the reverse. `LanRouteChooser` is
   the route logic that lived in `WsTransferClient`, moved out unchanged; both the client and `TcpHostProbe` call it.
   **The move is untested on a device** (the client's behaviour must not change; DR-03 and any ordinary LAN/hotspot
   connect exercise it). Desktop: `JvmLocalSubnets` lists non-loopback IPv4 interfaces that are up and not virtual.
7. **`Links.hasSessionAtHost`** is now implemented by `WsFlashNetwork.hasSessionAtHost` and
   `JvmWsFlashNetwork.hasSessionAtHost` (matches a session's remote address, or the endpoint discovery bound to its peer),
   and used by the app holder, the desktop engine and `Flash.create`. Before this, the desktop and `Flash.create` planners
   used the default `false`, so a gateway probe there was not deduplicated against an existing session either.
8. **`VirtualAdapters`** (Hyper-V, VPN, VirtualBox/VMware host-only, WSL, Docker name/description heuristics, 4 unit tests)
   lives in `core:discovery` jvmMain, not in `core:network`, because DR5 uses it for JmDNS and the beacon as well;
   `core:network` already depends on `core:discovery`.
9. **`Flash.create` (library facade) has no sweep.** It has no Nearby screen, so a manual scan has no home, and building
   the automatic fallback there would add public API for a host that does not exist yet. It gained only
   `hasSessionAtHost`. Revisit if a third host needs discovery-blind networks.
10. **Copy/display rule lives twice on purpose.** `ui:chat` depends on `core:common` and `core:messaging` only, so it cannot
    see `SweepState`; each host maps `SweepState` to `NearbyNetworkScan` (`MainActivity` and `DesktopShell`, `toNearbyScan`,
    identical). An automatic sweep shows while it runs and never shows a result. The desktop mapper is unit-tested.
11. **Known limits.** Misses a peer whose server fell back to an ephemeral port (DR1 covers that peer after one contact). A
    sweep is 254 SYNs on the local link: fine at home, may trip an IDS on a managed network, which is why the automatic
    trigger is conditional and the manual one is a button. Not verified on any device: DR-03.

### DR5 implementation notes (2026-09-29)
1. **Adapter filtering is one rule for three consumers.** `VirtualAdapters.selectInterfaces(candidates, includeVirtual, tag)`
   (`core:discovery` jvmMain) decides which interfaces JmDNS binds, the multicast beacon joins and sends on, and the sweep
   probes (`JvmLocalSubnets`). Before this, JmDNS and the beacon used every up, multicast-capable interface, so a Hyper-V
   `vEthernet`, a VPN tunnel or a VM host-only adapter advertised an address a peer on the real LAN cannot route to.
   Detection is by adapter name and description (Hyper-V, VPN and TAP/TUN, VirtualBox/VMware host-only, WSL, Docker). It is a
   heuristic, so the next two rules exist.
2. **Never empty.** If every candidate looks virtual (a Hyper-V guest whose only NIC is a virtual adapter is a real case),
   the selection falls back to all candidates and logs that it did. Skipping everything would leave the desktop silent, which
   is worse than advertising one unreachable address among the reachable ones.
3. **The Windows hotspot adapter is real.** "Microsoft Wi-Fi Direct Virtual Adapter" is what Mobile Hotspot exposes; a PC
   sharing its connection is a LAN for its clients. It is listed under `REAL_MARKERS`, checked before the virtual markers.
   A first version of the list had it as virtual, which would have hidden the PC's own hotspot network; caught in review,
   pinned by a unit test.
4. **Include setting, no UI row.** `include_virtual_adapters=true` in `~/.flash/settings.properties`
   (`DesktopSettings.includeVirtualAdapters`, default false) turns the filter off. It is read at every bind and rebind, so it
   applies to the next network change; the desktop needs a restart to be sure. There is no settings row on purpose: it is a
   workaround for a misclassified adapter, not a preference, and a row would invite users to switch it on "to fix
   discovery". Android is not affected: it has no adapter list of this kind.
5. **The selection is logged.** Each bind writes one line: `Network adapters: using <names>; skipped virtual/tunnel <names>`
   (tag `MulticastTransport` or `JmDNS`), plus a fell-back note when rule 2 applied. A field report about an unreachable
   desktop therefore names which adapters were used.
6. **Per-source report (plan §3.3 E item 4).** `CompositeDiscovery.sourceReport()` renders one line:
   `Discovery sources: jmdns=['Flash Camel' at 192.168.1.20 4s], multicast=none`, every source listed, silent ones as `none`,
   each sighting with its age in seconds. It is written to the log (tag `WS` in the app and the desktop, the facade's own tag in `Flash.create`) when the set of
   `deviceId@host` any source holds changes, and every 5 min (`DEFAULT_SOURCE_LOG_HEARTBEAT_MS`) otherwise, from the
   existing sweeper tick. No new timer, no per-tick logging. It is a log line, not a debug screen: the plan asked for a
   debug-screen line, and this project has no debug screen for it; a logcat / desktop log line answers the same field question.
7. **Quiet-network hint.** `NearbyUiState.discoveryQuiet` is computed by the hosts with the shared
   `FlashNearbyMath.discoveryQuiet(pairedPeers, discoveredPeers, liveSessions, isDiscovering)`: true only when discovery is
   running, paired peers exist, **nothing is discovered and no session is live**. The live-session term matters: a peer
   connected through a remembered route (DR1) or an inbound dial is reachable even if discovery cannot see it, and telling
   that user "this network may be hiding devices" would be false. The page shows the card after the flag has held for 30 s
   on screen (`QUIET_HINT_DELAY_MS`); leaving the tab restarts the count. Actions: *Scan network* (DR3) and *Connect by IP*.
   No *Show QR* while DR4 is postponed (ADR-056). UI design: `docs/ui/nearby-page.md` addendum.
8. **IPv6 link-local mDNS (plan item 3) is not built.** The plan made it conditional on DR0 finding a network that passes
   IPv6 multicast but not IPv4; DR0 is measure-last (P8) and has not run, so there is no evidence to build against.
   Revisit when MEAS-07 says so.
9. **Known limits.** The name heuristics will misjudge an unusual adapter name in either direction; rule 2 and the include
   setting are the escape hatches. Not verified on any device: DR-04.

## ADR-048 — Connection modes: re-time live sessions, ECO parks only by agreement

### Date
2026-09-28

### Status
**IMPLEMENTED (PC5), device check pending** (P8: testing after group calling). Plan:
`docs/network/PRESENCE-CONNECTIONS-PLAN.md` §3.4. Wire format: `docs/protocol.md` "Link control" and the presence
hello's `r=`.

### Context
ADR-045 item 6 moved the per-mode connection policy to PC5. The discovery mode (ECO / STANDARD / BOOST, plus GHOST
and RECEIVE_KIOSK) already existed but changed only discovery; keepalive, redial pacing, presence timing and which
sessions to hold came from the hardware tier alone. Phones in different modes share one mesh, so every rule must be
safe for mixed pairs, and switching mode must not drop anyone.

### Decision
1. **One policy object.** `ConnectionModePolicy.of(mode, tier)` (commonMain) returns the transport profile, the
   presence config and whether sessions are limited. GHOST and RECEIVE_KIOSK use STANDARD. **STANDARD returns the tier's
   profile unchanged**, so today's behaviour is kept exactly.

   | Knob | ECO | STANDARD | BOOST |
   |---|---|---|---|
   | Ping | 30 s | tier | 5 s |
   | Liveness | max(75 s, tier) | tier | 15 s (LOW keeps its floor) |
   | Reconnect base / cap | 2 s / 30 s | 1 s / tier | 250 ms / min(5 s, tier) |
   | Presence refresh / max age | 60 s / 90 s | 30 s / 45 s | 10 s / 20 s, delta gap 250 ms |

   All values are estimates until PC6. `FlashTransportProfile.reconnectBaseMs` is new (default 1 s, the old constant).
2. **A switch re-times live sessions instead of reconnecting.** `WsConnection.retime` sets the new cadence, re-resolves
   which side pings (PC1: the shorter interval pings), rebases the tick clock, and credits the connection with
   half the new liveness window (`lastInboundAtMs = max(last, now − liveness/2)`). Without that credit a switch from
   ECO (30 s of legitimate silence) to BOOST (15 s window) closed healthy sessions at once; the simulation test found
   this. A dead peer is still reaped within the new window. `WsKeepaliveTicker.reschedule()` wakes the shared ticker.
3. **Mixed modes: the side that wants a session keeps it.** ECO keeps ≤ 3 ring neighbours among its contacts (sorted
   ids; +1, −1, +2… so the group stays connected), active peers (user traffic within 10 min), the call peer, and
   unpaired peers while Nearby is open. Its planner dials only those (`ConnectionPlanner.plan(allowed)`; dial on demand
   and gateway probes are unaffected). It closes an unwanted idle session **it dialed** only after the peer agrees
   (`FLASH_LINK park` / `park-ok`), and the peer stops redialing before agreeing. STANDARD, BOOST and old clients never
   agree, so they never see churn.
4. **Presence across modes.** The hello carries the sender's refresh (`r=`); receivers hold each reporter's entries for
   max(own max age, 1.5 × its refresh), plus 90 s for relays. Per-sender rate refill is 250 ms (was 1 s) so BOOST fits.
   This also removes a hop-2 flicker that existed in pure STANDARD (a relayed entry could expire before the relayer's
   next digest).
5. **Staleness is relative.** `hasLiveSession` treats a session as stale after max(45 s, liveness + 5 s), so an ECO
   session (up to ~75 s quiet) is not redialed as dead. STANDARD stays at 45 s.
6. **Session cap stays a uniform 8** until PC6 measures the cost per session.
   *(Update 2026-09-29, ADR-056: PC6 is postponed, FO-05. The per-mode cap will be set by reasoning, from group size and
   mode, with its numbers labelled estimates. It is no longer waiting for a measurement.)*
   *(Update 2026-09-29, ADR-057: done. The ceiling is 24 for every mode; the modes differ in what they dial.)*

### Alternatives considered
- **Reconnect on a mode change:** simple, but drops calls and transfers and causes a handshake storm.
- **ECO closes unwanted sessions unilaterally:** a BOOST or STANDARD peer redials within seconds, and both churn.
- **Refuse inbound sessions in ECO:** breaks delivery to an ECO phone, which must stay reachable (plan §3.4).
- **Per-mode session caps now:** no data yet on what a session costs; PC6 decides.

### Consequences
- A drop that was not a park (Wi-Fi loss, peer crash) still redials through the network's reconnect loop even when
  ECO does not want that peer; the next park cycle (10 min idle) closes it again by agreement. Accepted.
- Hosts wire three extra things: `transportProfile`/presence `config` lambdas, a `ConnectionModeController`, and the
  `FLASH_LINK` route. `Flash.create` has no tier setting and uses HIGH, as before.
- The busy peer comes from calls only; an active transfer counts through its user traffic (active window).

### Revisit when
PC6 measurements; if ECO's ~1 min delivery bound fails; or when groups grow past 20.

## ADR-049 — Group video by request: per-leg encodings switched by request, old clients unchanged

### Date
2026-09-28

### Status
**IMPLEMENTED (G3), device check pending** (P8). Plan: `docs/calling/GROUP-VIDEO-PLAN.md` §4.1–§4.4, §8 G3. Wire
format: `docs/protocol.md` "Group call frames", video by request.

### Context
Before G3 every leg of a group video call sent and decoded video, so a device encoded up to 5 copies of its camera
and decoded up to 5 videos whatever it showed. The owner's R1 is that a device sends video to a peer only after
that peer asks. The mesh has no server, so the rule has to be a protocol between each pair.

### Decision
1. **Four frames** (`vreq`, `vgrant`, `vdeny`, `vrel`) and a capability flag `vr=1` on the join and presence
   frames. Each leg still negotiates a video track; the sender switches that leg's encoding on or off
   (`RTCRtpEncodingParameters.active`), so a request never renegotiates.
2. **Old clients keep today's behaviour.** A peer whose own frame lacks `vr=1` is sent video as before and is never
   sent a new frame. Mixed calls work in both directions.
3. **One pure state machine** (`GroupVideoRouter`) holds both sides for a device; the session only carries out its
   effects, under one lock, in order. It is tested with three and four devices through the real codec.
4. **Wall-clock-based sequence numbers** make stale requests harmless without per-session reset rules.
5. **A rebuilt peer connection is not a release.** The two ends notice a reconnect at different times; releasing on
   it would race the re-request. Grants end only on release, deny, hang-up or the signaling timeout.
6. **Receivers fill up to their receive limit** (pinned, then the followed speaker, then everyone else in device-id
   order). The plan's grid (§4.4) is read this way so that HIGH devices keep seeing everyone, as they did in G1; LOW
   and MEDIUM devices now receive 1 and 2 videos.
7. **Limits in G3 are counts:** receive LOW 1 / MEDIUM 2 / HIGH 5 (3 on 2.4 GHz); send LOW 1 / MEDIUM 2 / HIGH 5 on
   5 GHz, 6 GHz or Ethernet, 3 on 2.4 GHz, 4 when unknown. G4 replaces the 2.4 GHz send count with the 540p/360p
   budget and applies the requested heights.

### Alternatives considered
- **Renegotiate (add/remove the video transceiver) per request:** rejected; an offer/answer round per tap is slower
  and a glare risk in a mesh.
- **`replaceTrack(null)` instead of `active=false`:** kept as the fallback if the desktop's webrtc-java ignores
  `active` (device check).
- **Request only the pinned participant and the speaker:** rejected for now; a HIGH device would lose the full grid
  it has had since G1. Revisit with the G5 layout.
- **Release on reconnect:** rejected (item 5).

### Consequences
- A newly joined participant shows an avatar for a moment until its grant arrives (one signaling round trip).
- A participant turned down is retried when the sender announces room, within 4 s (the presence period), or at once
  when the sender gains room.
- The talker-first rule depends on the local microphone level from the `media-source` stats entry, which is not yet
  verified on either backend. Without it the sender simply denies at its cap.

### Revisit when
G0 measures the keyframe delay after `active` turns on, and the desktop check shows whether `active` is honoured.

## ADR-050 — Group call size caps are enforced by the participants, not the initiator

### Date
2026-09-29

### Status
**IMPLEMENTED (G7), device check pending** (P8). Plan: `docs/calling/GROUP-VIDEO-PLAN.md` §5, §8 G7. Wire:
`docs/protocol.md` `gfull`.

### Context
Owner decision Q6: a video call holds 8 people, a voice call 12 (15 only after measurement). Group calls are a
full mesh with no server, so there's no single place that knows the head count. The initiator rings everyone in
the group; people accept at different moments; others join later from the ongoing-call banner.

### Decision
1. **Everyone rings; the first to arrive get in.** The initiator does not trim the invite list. Refusing to start a
   call for a 20-member group (or picking who gets rung) would be worse than letting the first 7 or 11 in.
2. **Each participant that is in the call checks each newcomer.** When a `gaccept`/`gjoin` arrives from a device it
   doesn't already count, and the call already holds the cap (itself included), it opens no leg and answers `gfull`.
   The newcomer leaves with reason FULL ("Call is full"). One `gfull` from any participant is enough.
3. **A known participant is never turned away**, so a reconnect or a relayed duplicate of its own join is safe.
4. **Caps live in `FlashGroupCallLimits`** (core-calling model), so hosts can show them.

### Consequences
- Two newcomers arriving at the same moment at cap − 1 can each be counted first by different participants, and
  then both are turned away. That's the conservative outcome; a retry gets one of them in. A server-less exact count
  would need a consensus round per join, which isn't worth it at these sizes.
- An old client ignores `gfull` and waits in CONNECTING toward the participants that refused it (they never open a
  leg); the call works for everyone else.
- Today the chat-group cap is 6 (ADR-030), so neither call cap can be reached until vouched groups (ADR-044) land.

### Revisit when
G0 measures 12-person voice on the BelFone (then 15), or a relay peer changes the mesh assumption.

## ADR-051 — No vlcj/libVLC for call video; desktop video cost is fixed in Flash's renderer

### Date
2026-09-29

### Status
**DECIDED** (owner asked "can we add vlcj so the desktop can decode"; answered no, with the reason below).

### Context
A desktop group video call used all RAM and maxed the CPU until hang-up (ERROR-075). The owner suggested vlcj.

### Decision
Don't add vlcj. Fix the renderer and camera capture instead (ERROR-075).

### Why
- vlcj wraps libVLC, a media player. Call video reaches Flash only as decoded frames from libwebrtc (the RTP/SRTP
  stream is encrypted with keys from the DTLS handshake inside WebRTC); there is no stream VLC could open.
- Decoding was not the measured cost: the renderer's two uncollected native copies per frame and full-size
  conversions were, plus a camera opened at its largest mode.
- It would add ~100 MB of native libraries per desktop platform and a second media stack to maintain.

### Revisit when
A desktop hardware *decoder* is wanted: that belongs inside libwebrtc (a webrtc-java build with a hardware decoder
factory), not in a player library. Decide from `CALL_DIAG … dec=` and decode-time numbers first.

## ADR-052 — Hardware video on the desktop: what it would take (assessment)

### Date
2026-09-29

### Status
**PROPOSED** — assessment for the owner ("can we add hardware decoding rather than CPU"); nothing built.

### Context
Desktop calls use webrtc-java 0.17.0, whose libwebrtc has only software codecs: libvpx VP8 (Flash negotiates
VP8 only, `CallSdp.enforceVp8Only`, because the bundled library advertises H.264/VP9/AV1 it cannot decode).
The 2026-09-29 four-person call (ERROR-078) spent 44–63% of 8 cores; the largest share is **encoding** the camera
three times at 720p30 (one encoder per mesh connection), not decoding three 640x360 streams.

### Findings
- webrtc-java has **no API to install a video encoder/decoder factory**. `PeerConnectionFactory` takes only audio
  modules (0.17.0 bytecode); 0.18.0 added field trials; 0.19.0 (2026-09-27) added a native extension API and an
  FFmpeg module, but for *sources* (playing a file into a call), not codecs.
- Windows hardware decode is universal for **H.264** (Media Foundation / DXVA); VP8 hardware decode is rare, VP9
  and AV1 depend on the GPU. Android phones encode and decode H.264 in hardware everywhere. Hardware only pays off
  with a switch to H.264 (VP8 kept as fallback), which also removes the reason for `enforceVp8Only`.
- Even with a hardware decoder, each frame is copied to I420 in system memory by webrtc-java's sink, then
  converted to BGRA and uploaded by Flash; a GPU-texture path would need its own renderer.

### Options
1. **Fork webrtc-java** and give its `PeerConnectionFactory` hardware codec factories: an H.264 decoder and
   encoder on Media Foundation (or FFmpeg with `d3d11va`/`qsv`/`nvenc`/`amf`), with software fallback. Needs a
   Windows libwebrtc build (depot_tools, ~20+ GB checkout, hours per build), C++ codec work, per-GPU testing
   (Intel/AMD/NVIDIA), and a rebuild on every webrtc-java update; macOS (VideoToolbox) and Linux (VA-API) are
   separate work. Weeks, not days.
2. **Upstream it**: propose codec-factory hooks to webrtc-java (the 0.19.0 extension table was designed for "a
   hardware encoder" too), then implement the codec as an extension. Less to maintain; depends on the maintainer.
3. **Cut the work instead** (no native code): cap the send height when sending to several participants (e.g. 540p
   for two, 360p for three or more), which cuts the dominant encode cost roughly in proportion to pixels, and
   upgrade to webrtc-java 0.18.0+ for its native leak fixes.

### Recommendation
Do 3 first and measure with the now-working `CALL_DIAG` encode/decode times (ERROR-078). Take on 1 or 2 only if
the numbers still show codec CPU as the limit.

### Update 2026-09-29 (webrtc-java 0.19.0 source, issue #185)
- The send-height half of option 3 is **ADR-053** (opt-in).
- 0.19.0 (latest, 2026-09-27) still builds its Windows/Linux video factories from a fixed template: libvpx VP8/VP9,
  **OpenH264 (software)**, libaom AV1 encode / dav1d decode. No hardware codec and no hook to add one. On **macOS** it
  uses the platform's default factories (VideoToolbox), so a Mac already has hardware H.264 — once Flash stops
  forcing VP8.
- 0.19.0's `VideoTrackSink::OnFrame` still copies each frame and takes a reference for Java, so ERROR-078's
  `frame.release()` stays correct after an upgrade (no double release). 0.18.0 removed the double
  `DeleteLocalRef` there.
- Issue #185 ("H265 support", open) is **not** the hardware-decoding path Flash needs: it asks for H.265 to talk to
  MediaMTX. The maintainer's answer (2026-09-13, m152) is that open-source WebRTC has no H.265 encoder or decoder and
  it would mean writing one against Media Foundation / VideoToolbox / VA-API — i.e. option 1's work, for a codec
  most Android phones cannot use in WebRTC. It is useful as a signal that the maintainer sees hardware codecs as
  platform work, which makes option 2 (a codec-factory hook) the thing to ask upstream for.

## ADR-053 — Optional "Send smaller video in groups" (send-height cap by watcher count)

### Date
2026-09-29

### Status
**ACCEPTED** — implemented (code; device check pending).

### Context
ERROR-078's call showed a desktop spending most of its CPU encoding its camera at 720p once per watcher (a mesh has
one encoder per connection). ADR-052 option 3 proposed capping the send height when sending to several people. The
owner asked for it **as an option**, offered where the CPU warning appears and kept in Settings.

### Decision
- A user setting, **"Send smaller video in groups"**, default **off**, on Android (DataStore
  `smaller_video_for_many`) and desktop (`~/.flash/settings.properties` `smaller_video_for_many`).
- When on, `GroupVideoRouter.level()` also caps every copy by how many watchers there are
  (`GroupVideoLimits.heightForCopies`): 1 → unchanged (720p), 2 → 540p, 3 or more → 360p. It combines with the
  existing caps (band, split budget, each watcher's own ask) by taking the lowest; the bitrate follows the height
  (`maxBitrateKbps`). The step is immediate both ways: it changes only when a watcher arrives or leaves.
- The CPU health banner (UI-050d) offers **Send smaller** while the setting is off; tapping it turns the setting on
  and saves it (so it shows in Settings), rather than a per-call switch. With two actions the banner takes two lines.
- Plumbing follows "Prioritise voice quality": the host owns the preference and passes a reader lambda
  (`CallCoordinator(smallerVideoForMany = { … })` → `FlashGroupCallSession`), read on every stats tick, so a mid-call
  change applies within 1–2 s and `core:calling` stays persistence-free (ADR-024).

### Alternatives considered
- Always on: rejected by the owner's "make it optional"; also changes the picture everyone else sees.
- A per-call toggle only (like "Show fewer"): would need finding again every call; the owner wanted it in Settings.
- Offering it on the WARM warning too: it would help heat as well, but the owner asked for the CPU warning; revisit
  after measuring.
- Hardware codecs: ADR-052 (large native work).

### Consequences
Watchers of a device with the setting on see its video at 540p/360p in larger calls. The camera still captures at
its profile size; only the encoded copies shrink (WebRTC scales before encoding).

### Revisit when
The next `CALL_DIAG vout … enc=` numbers show whether the cap is enough, or whether it should default on for LOW/MEDIUM
devices.

## ADR-054 — WebRTC on Android sees local-only links (hotspot, Wi-Fi Direct); webrtc-java 0.19.0

### Date
2026-09-29

### Status
**ACCEPTED** — implemented (code; device check pending).

### Context
ERROR-079: the phone hosting the Wi-Fi hotspot could chat with everyone but connect no call leg. libwebrtc's
Android network monitor only knows `ConnectivityManager` networks; a SoftAP interface is not one, so libwebrtc
ignores it and cannot bind to it (source walk-through in ERROR-079). Hosting the hotspot is a normal way to use
Flash with no router. The same applies to a Wi-Fi Direct group (the planned transport), which libwebrtc only covers
with a delegate that is off by default.

Separately, the owner asked for webrtc-java 0.19.0 (desktop). 0.18.0 fixed a native PeerConnection leak on
every `close()` and JNI memory-safety bugs (#283), and made RTP senders/receivers/transceivers hold their own
native references (disposable); 0.19.0 added `AudioTrackSource.dispose()` (#287), encoded transforms and a native
extension API.

### Decision
1. **Report the local-only interface ourselves.** A `NetworkChangeDetector` that delegates to the stock
   `NetworkMonitorAutoDetect` and adds one local-only interface with network handle 0 (the value libwebrtc treats as
   "bind without a network", the way its Wi-Fi Direct delegate does). Installed once through the public
   `NetworkMonitor.setNetworkChangeDetectorFactory`, in Flash code, not in the vendored library.
2. **webrtc-java 0.17.0 → 0.19.0**, all three version sites (`third_party/webrtc-kmp/gradle/libs.versions.toml`
   and the per-OS native artifacts in `core/calling` and `desktop`). The jvm webrtc-kmp layer now disposes every
   sender/receiver/transceiver instance a connection obtained when it closes (`PeerConnection.own`), and the local
   audio track disposes its source on stop. `DesktopVideoSink` keeps `frame.release()` (0.19.0 still hands Java a
   reference per frame).

### Alternatives considered
- `Options.disableNetworkMonitor = true`: simpler, and fixes the hotspot, but every socket becomes unbound. When
  Android's default network is cellular (Wi-Fi without internet), Wi-Fi-sourced packets can be routed via the
  cellular table. Changes behaviour for every call to fix one case.
- Field trial `WebRTC-AndroidNetworkMonitor-IsAdapterAvailable/Disabled/`: makes the interface "available" but the
  bind still fails (`ADDRESS_NOT_FOUND`).
- Disabling the monitor only while hosting: the factory is built once per process, before a hotspot may be turned
  on, so this would need a process restart.
- Staying on 0.17.0: keeps the per-close native leak and the JNI bugs 0.18.0 fixed.

### Consequences
- Only one local-only interface can be reported at a time (native maps are keyed by handle); a hotspot wins over a
  Wi-Fi Direct group.
- A 2 s interface poll runs while WebRTC is monitoring (during calls), on a daemon thread.
- Phones that are not hosting anything are unaffected: the stock detector's output is passed through unchanged.
- Desktop RTP wrappers used after their connection closed throw `NullPointerException` instead of touching a
  freed object; Flash's tuning calls already catch.

### Revisit when
A libwebrtc upgrade on Android adds tethering support to `NetworkMonitorAutoDetect`, or Flash needs two local-only
links at once (then give each a real `Network` via `ConnectivityManager` where the platform allows).

---

## ADR-055 — Schema migration SQL is written once in commonMain; each platform only wraps it

### Date
2026-09-29

### Status
**ACCEPTED** — implemented and unit-tested (desktop upgrade tests run a real encrypted file; no device check applies
to desktop, see ERROR-080).

### Context
`FlashMigrations` (v1→v2→v3→v4) lived only in `androidMain` as `SupportSQLiteDatabase` migrations. The desktop JVM
opener (`openFlashDatabase`) registered none, and there was no destructive fallback (C1.7), so any desktop file older
than the current schema would throw `A migration from X to Y was required but not found` — and `DesktopEngine`
swallows a database failure and degrades to an empty chat repository. No such desktop file exists today (desktop first
opened its database on 2026-09-16, at v4 already), so the gap was latent: the **next** schema bump would have hit it,
and nothing forced anyone to remember it. Neither platform had a test that executed a migration.

### Decision
1. The SQL of every step lives once, in `commonMain` (`FlashSchemaSteps`, an internal list of `FlashSchemaStep`).
2. Android's public `FlashMigrations` (same names, same types, same `ALL`) is built from that list with
   `SupportSQLiteDatabase.execSQL`. Its behaviour is unchanged.
3. The JVM has an internal `FlashJvmMigrations` built from the same list with `SQLiteConnection.execSQL`, registered by
   `openFlashDatabase`, so every JVM open path upgrades an old file.
4. Tests make a forgotten step a build failure: a chain check on both platforms (`FlashSchemaStepsTest`,
   `FlashMigrationsChainTest`) and a JVM suite (`FlashJvmMigrationsTest`) that uses Room's KMP `MigrationTestHelper` to
   build v1 and v3 files from the exported `schemas/<n>.json`, upgrade them with the encrypted production driver, and let
   Room validate the result against the current schema. One test goes through `openEncryptedFlashDatabase`, which is
   what `:desktop` calls; removing the `addMigrations` line makes it fail with Room's original error (checked).

### Alternatives considered
- **One `Migration` written against `SQLiteConnection` in commonMain, deleting the Android file.** Room 2.8.4 supports
  it and it would remove the wrappers, but it changes the SQLCipher production path on Android, which has no automated
  migration test and could not be device-checked in this session. Revisit once an Android migration test exists.
- **Copy the SQL into `jvmMain`.** The exact drift this ADR removes.
- **Room `@AutoMigration`.** Would need the exported schemas to be complete (there is no `2.json`) and changes the
  established explicit-migration policy.

### Consequences
- Adding a schema version = bump `DATABASE_VERSION`, append one `FlashSchemaStep`; both platforms pick it up.
- `room-testing` is a new **jvmTest-only** dependency (already in the catalog for Android host tests; Apache-2.0).
- The Android SQL is now proven correct at the schema level only through the shared list; the wrapper itself is
  covered by a chain check and by earlier on-device upgrades. Test MIG-01 in `docs/testing/TEST-BACKLOG.md` covers it.

### Revisit when
An Android migration test exists (then collapse to a single commonMain `Migration`), or Room drops
`SupportSQLiteDatabase` migrations.

## ADR-056 — Postpone QR, BLE, Wi-Fi Direct, group-attachment fan-out and the scale measurement to FUTURE-OPTIMIZATION.md

### Date
2026-09-29

### Status
**ACCEPTED by the owner** (chat, 2026-09-29). A scope and ordering decision; no architecture changes by itself.

### Context
The discovery resilience plan (ADR-047) had eight phases and the presence plan's PC6 measurement (ADR-044 V3) gated
PC7's tuning, the per-mode session cap and any group size above 20. The owner wants immediate development, not
a queue behind device measurements (see decision P8, "measure last").

### Decision
1. **Postponed** to [`docs/FUTURE-OPTIMIZATION.md`](FUTURE-OPTIMIZATION.md): DR4 QR first contact (FO-01), DR6 BLE
   discovery (FO-02), DR7 Wi-Fi Direct (FO-03), group file sending fan-out **and a later revamp of file sending** (FO-04),
   and PC6 / MEAS-02 (FO-05).
2. **Continue** with DR2 (broadcast beacon), DR3 (subnet sweep) and DR5 (hardening), in that order. DR0 / MEAS-07 stays a
   measure-last device task; DR2 and DR3 do not wait for it.
3. **Then** the group trust model (ADR-044 V0 to V2) and the per-mode session cap, aiming at groups of **20**.
4. Postponed items are marked, never deleted: plan rows say POSTPONED, TEST-BACKLOG MEAS-02 says POSTPONED, and
   `FUTURE-OPTIMIZATION.md` says what the rest of the project assumes in their absence and what brings each back.

### Consequences (derived from the decision; flagged so they are not mistaken for extra owner choices)
- **32 members stays parked.** ADR-044 makes it depend on V3, which is FO-05. `MAX_MEMBERS` targets 20.
- Every PC number tagged *(measure)* stays an estimate; the per-mode session cap is designed by reasoning and labelled as
  such. PC7 is no longer blocked.
- While DR4 is postponed, DR5's "No devices found" hint offers *Scan network* and *Connect by IP*, not *Show QR*.
- Group attachments keep the per-recipient model (N-1 uploads). Acceptable at 6, expensive at 20; ADR-044's "revisit if
  attachments in groups land" is now FO-04.
- DR7 has no plan file yet (`docs/network/WIFI-DIRECT-PLAN.md` is unwritten).

### Alternatives considered
- **Keep the phases in the plans as TODO.** Rejected: they would read as next work and a future AI would start them.
- **Delete them.** Rejected (AGENTS.md §27) and contrary to the owner's wish that nothing be forgotten.

### Revisit when
The owner reprioritises; each item's own "Bring it back when" in `FUTURE-OPTIMIZATION.md`.


## ADR-057 — Session ceiling 24 for every mode; STANDARD and BOOST limit their own dials in a crowd

### Date
2026-09-29

### Status
**IMPLEMENTED, device check pending (SC-01, SC-02).** Every number here is a reasoned estimate, not a measurement (FO-05,
ADR-056). It completes the "per-mode session cap" item the owner ordered after the group trust model's V1a (ADR-056 item 3).

### Context
`SessionHardeningPolicy` allowed 8 live sessions on every host. A 9th peer was refused ("session cap reached") and both sides
retried every 5 s, so a group above 9 members could not form a full mesh. ADR-044 V2 raises groups to 20 members, which needs
19 sessions per phone. The plan (PC2, ADR-045 item 6, ADR-048 item 6) had left "the cap per mode" open, waiting for PC6, which
ADR-056 postponed.

Facts from the code that shape the answer:
- Admission is enforced in one place per host (`WsFlashNetwork.registerSession`, `JvmWsFlashNetwork`), first-come, and a
  replacement of an existing peer's session bypasses the cap.
- **ECO never refuses an incoming session** and only parks sessions it dialed (ADR-048, controller doc item 4). So an ECO
  phone in a group of STANDARD phones holds every inbound session; a lower ECO ceiling would break that invariant.
- What differs between modes is how many sessions a device *asks for*: ECO dials ring neighbours plus active and call peers
  (`EcoLinkSelector`); STANDARD and BOOST dial every discovered device (`ConnectionPlanner`, which has no pairing rule).
- Each live session pins one `Dispatchers.IO` read thread (blocking socket read with a timeout). The pool is max(64, cores)
  and shared with the whole app.

### Decision
1. **One admission ceiling, 24, for every mode and hardware tier.** 19 group peers, plus one call or transfer peer outside
   the group, one pairing peer, and slack for a duplicate being replaced and a reconnect in flight (19 + 1 + 1 + 3 = 24).
   24 pinned read threads leave 40 of 64 for everything else.
2. **`DIAL_HEADROOM = 4`, `DIAL_BUDGET = 20`.** STANDARD and BOOST dial everyone while the devices around fit the budget, so
   a normal room behaves exactly as before. Above it, `DialBudget` returns the set the planner may dial: sessions already
   held, busy (in-call) peers, then contacts (paired peers and group members), then strangers, ranked by device id inside each
   class so the answer is stable. While the Nearby screen is open the limit is the full ceiling (the user is looking for
   someone to pair with). ECO is unchanged. Nothing is closed: the budget only stops new dials, and dial on demand, gateway
   probes and sweep hits ignore it (as they do for ECO).
3. **No per-mode or per-tier admission ceiling.** A mode changes what a device asks for, not what it admits.

### Alternatives considered
- **A different ceiling per mode (for example ECO 8, STANDARD 24).** Rejected: an ECO phone would refuse inbound sessions,
  the STANDARD peers would redial every 5 s, and a group of 20 would never settle. It contradicts ADR-048.
- **A lower ceiling on LOW-tier phones.** Rejected: it would sit below the group's need and produce the same refuse-and-retry
  churn, which costs more radio than holding the sessions. The LOW tier already gets longer keepalive floors.
- **Raise the ceiling and stop there.** Rejected: STANDARD dials strangers too, so in a crowd a phone would fill 24 slots
  with them and refuse the peers that matter. The dial budget is the small rule that prevents it.
- **A much higher ceiling (32 or more).** Rejected until measured: it is the same estimate with less headroom against the
  thread pool, and groups above 20 are parked (FO-05).

### Consequences
- A 20-member group can form a full mesh on every host (device check SC-01).
- **Known gap, kept on purpose:** strangers that dial *in* are admitted first-come up to the ceiling. With 24 or more
  strangers dialing one phone the ceiling can still fill, and a paired peer that arrives afterwards is refused. The headroom
  only protects against this device's own dials. Closing it means priority admission (contacts displace strangers), which
  needs the network layer to know contacts (a lambda from each host) and a rule for which session to evict. Not built;
  revisit if a crowded-room device check shows it.
- ECO with the Nearby screen open can still want every stranger (its own rule); admission bounds it.
- Handshake cost: a Wi-Fi rejoin now re-handshakes up to 19 peers per phone instead of 7. `ReconnectStagger` (ADR-045)
  spreads a storm; PC0/PC6 would measure it (FO-05).
- V2 must assert `GroupPolicy.MAX_MEMBERS - 1 <= ConnectionModePolicy.DIAL_BUDGET` where both are visible.
- PC0 numbers taken before this change were measured at a ceiling of 8 (runbook note).

### Revisit when
A device check shows refusals with contacts present (build priority admission), FO-05 measures the cost of a session (tune
24, 4 and 20), or groups are raised above 20.

## ADR-058 — `:core:ptt` becomes Kotlin Multiplatform behind an audio-device seam; the desktop app joins push-to-talk

### Date
2026-09-30

### Status
**IMPLEMENTED, device check pending (PTTD-01...PTTD-07).** The desktop <-> phone path has been exercised only by two real
`DesktopEngine`s with fake microphones and speakers (`DesktopEnginePttTest`); no sound has crossed a wire between machines.

### Context
Push-to-talk (ADR-031, ADR-032) lived in `:core:ptt`, a plain AGP Android library: `AudioRecord`, `AudioTrack`,
`SystemClock` and `android.util.Log` inside the engine itself. A plain AGP module has no JVM variant, so the desktop app
could not depend on it (ERROR-049) and a Windows user could not take part in a PTT session even though the floor machine
(`PttFloorMachine`) and the wire codecs were already platform-free in `:core:messaging`.

The owner's goals at the time of the decision: desktop PTT now, and **iOS and Linux support later**. A refactor that does not
move toward those two is cost without benefit.

### Decision
1. **`:core:ptt` is a KMP module with an Android and a `jvm()` target** (same plugin pair as the other converted modules,
   `explicitApi()`, `-Xexpect-actual-classes`). The engine, `PttPlayoutCore` (drop-oldest inbox plus `PttJitterBuffer`) and the
   public types are **commonMain**: `PttSessionEngine` uses only `FlashLog`, `UuidIdGenerator`, `SystemTimeSource`, coroutines
   and the codecs/floor machine from `:core:messaging`.
2. **One seam for the hardware: `PttAudioPlatform`** with `PttCaptureDevice` and `PttPlayoutDevice` (commonMain interfaces).
   The engine receives it as a constructor argument (default `platformPttAudio()`), as it does `elapsedRealtimeMs`. The Android
   actual wraps `AudioRecord`/`AudioTrack` unchanged in behaviour; the JVM actual uses `javax.sound.sampled` through a small
   `PttPcmLines` abstraction so the loops are unit-testable without hardware. Three other `expect`s: `pttElapsedRealtimeMs()`
   (public: a session card must read the clock `PttFloorState.startedAtMs` came from), `PttLock` and `platformPttAudio()`.
3. **Decision D1 = Option B stands.** `commonMain` stays strict; the JDK-bound bodies are duplicated per target, **not** shared
   through a `jvmAndAndroidMain` intermediate source set. The two JDK-flavoured helpers (`PttLock`, the nanoTime clock) are
   eight lines each.
4. **The session card is shared.** `PttSessionOverlayContent` (role, elapsed, stats, level meter, Stop/Leave) moved from the
   Android app to `:ui:callui` commonMain, which now `api`s `:core:ptt`. Android keeps the deferred hardware press, the
   `RECORD_AUDIO` prompt and the notification mirror in its wrapper; the desktop shell adds a mic button (rail footer or floating),
   `Ctrl+Shift+T` (in-window only) and the snackbar. Design: UI-051 Addendum A.
5. **`DesktopEngine` wiring:** it builds the same `PttSessionEngine` over its WS sessions. Members are the active sessions that are
   paired; PTT text and `PTT1` binary frames are routed to it before the pairing/chat/transfer parsers; `stop()` shuts it down;
   a call becoming active calls `onCallStarted()`. The audio pair is a constructor parameter so tests never open a microphone.
6. **No global hotkey on desktop**, no notification actions, no mic-permission step (Windows' privacy switch is the gate and may
   silently deliver zeros: PTTD-03).
7. **`:core:engine` is unchanged:** it still names `:core:ptt` in `androidMain` only. Moving it to commonMain is now *possible*
   (the variant-selection failure of ERROR-049 no longer applies to `:core:ptt`), but it is a public-API and publication change
   with no current consumer, so it waits for the engine refactor (ENG-1) if that is ever approved.

### What this does and does not buy (iOS and Linux)
- **Linux:** the JVM actual runs on Linux as written (`javax.sound.sampled` exists there). The remaining Linux items are outside
  this module (identity vault actual, webrtc-java natives, packaging); PTT itself needs only a device check (PTTD-02).
- **iOS:** the engine and the floor machine are now commonMain, so an iOS target only has to supply a `PttAudioPlatform` actual
  (AVAudioEngine) and the three small `expect`s. That is a **real step**, not the whole job: iOS also needs the transport and TLS
  off the JDK, Bonjour discovery, a WebRTC iOS stack, a Mac build host, and an iOS app. Nothing in this ADR starts any of it.
- **Rejected alongside it:** the audit's NET-1 proposal of a `jvmAndAndroidMain` source set. It would share JDK code between
  Android and desktop, gives nothing to iOS or Linux-as-a-target-of-its-own, and contradicts D1 = Option B. Rejected for now; if
  duplication between the two JDK targets becomes a maintenance cost, a drift-guard test is the alternative to try first.
  ENG-1, MSG-2 and APP-2 remain **deferred** (maintainability only; the owner has not approved them).

### Alternatives considered
- **Desktop-only PTT engine in `:desktop`.** Rejected: a second copy of the floor driver, which has already had correctness bugs
  (ERROR-046, -048, -050). The one engine is what makes desktop <-> phone interoperable by construction.
- **`jvmAndAndroidMain` for the shared JDK code.** See above; rejected under D1 = B.
- **Opus instead of raw PCM on the wire.** Out of scope: the wire format is ADR-032's and is unchanged, so old and new builds
  interoperate.
- **A global (system-wide) hotkey.** Needs a native key hook the project does not have and would fire while typing in other apps.
  Revisit on an owner request.

### Consequences
- `ERROR-049`'s constraint ("`:core:ptt` has no JVM variant") is gone; the entry stays as history with an update.
- `:ui:callui`'s POM gains `core-ptt` as an `api` dependency (published, and already in `jitpack.yml`).
- `PttCapture`/`PttPlayout` are now `internal` Android classes; their nested `StartResult`/`Snapshot` types are top-level
  `PttCaptureStart`/`PttPlayoutSnapshot`.
- Android behaviour was re-shaped (engine moved, devices behind an interface): **the Android PTT path must be re-verified on a
  phone (PTTD-05)**, on top of the standing fact that Android PTT never passed its own device gate (ADR-032).
- Known desktop limits: cold capture open took about 1 s the first time and about 0.23 s later on this machine (EXP-018), so the
  first words of a session can be clipped; a pre-warm is the obvious fix and is **not built** (PTTD-04). Windows' microphone
  privacy switch can produce silent capture that the engine cannot detect (PTTD-03).

### Revisit when
A device check shows clipped starts (pre-warm), an iOS target is approved (write its `PttAudioPlatform` actual and revisit the
engine's `api(project(":core:ptt"))` placement), or duplication between the two JDK targets starts to hurt (drift guard first).


---

## ADR-059 — Message Info is a pure Kotlin mapping over three flows, and the catch-up banner is indeterminate

### Date
2026-09-30

### Status
**IMPLEMENTED, device checks pending (CGS-06, CGS-07).**

### Context
The chat/group sync audit (`docs/audit/2026-09-28-chat-group-sync-audit-and-plan.md`) proposed (a) a SQL join across
`group_deliveries`, `group_members` and `read_cursors` for a "Message Info" screen and (b) a determinate progress bar while a member
catches up on group history.

### Decision
1. **Message Info** (`observeMessageInfo`, `MessageInfoBuilder`): `GroupDeliveryDao.observeForMessage` (one scoped query) is combined in
   Kotlin with the roster and the read cursors. First match wins per member: read cursor `upToSentAt >= sentAt` (the predicate of
   `MessageDao.markReadUpTo`) -> Read; delivery state `DELIVERED` -> Delivered with its time; otherwise Waiting (LeftGroup when the roster
   row is inactive). Only members with a delivery row are listed. A direct message gets a single recipient taken from its status; a
   message that is not ours, deleted, or a call row gets none. The sheet is a `Flash*` component (UI-051), opened from the context menu
   and the ticks.
2. **Catch-up banner** (UI-052): indeterminate strip with an arrival count. It starts on the first row newly inserted by a `SyncPush`
   (a duplicate does not count) and clears `GroupPolicy.SYNC_QUIET_MS` (3 s, above the slowest 200 ms pacing gap and the 2 s backup
   delay) after the last arrival; a generation counter stops a stale timer from closing a newer banner.

### Alternatives considered
- SQL join: rejected, it would duplicate the read predicate in SQL and need a Room schema-independent test path; the flows are small
  (at most 20 members).
- Determinate bar: rejected, the requester receives no total and cannot derive an end; a wrong percentage is worse than none.

### Revisit when
Device checks show the 3 s quiet period is too long or too short for real pacing, or a protocol change lets a holder announce a total
(then a determinate bar becomes honest).


## ADR-060 — A group call reaches ENDED before any native work, prunes legs that never answer, and protects its participants, not its group id

### Date
2026-09-30

### Status
**IMPLEMENTED (unit-tested, mutation-checked), device checks pending (GCALL-01…GCALL-07).** Fixes ERROR-086.

### Context
A group call left alone for 30 s could not be closed (ERROR-086): the solo grace timer's `endSession` cancelled its own coroutine,
the native teardown aborted, and because ENDED and `onEnded` came only after that teardown, the call never ended, hang-up did nothing
and the coordinator refused every later call. The audit found ten related weaknesses in the same code (rings that never stop, legs
for members who never joined, no recovery of a failed leg, no joiner timeout, a mode-controller `busy` set holding the group id).

### Decision
1. **Order of ending.** `endSession` claims the end atomically (`endClaim`), cancels the other timers (never the coroutine it runs
   in), publishes ENDED, calls `onEnded`, and only then releases the native resources, under `NonCancellable`. This is the order
   the 1:1 `FlashCallSession.end()` already had. ENDED is terminal: every other UI write goes through `updateUi`, a compare-and-set
   that refuses to leave ENDED. Native work that was queued before the end checks `isEnded` inside the media thread and lifecycle lock.
2. **The coordinator trusts nothing about a finished session.** One `onGroupSessionEnded` (was copied three times), and every call
   entry point plus `hangUp()` first drops a live-call slot held by a session that `isSessionEnded`.
3. **Who is in the call is learned, not assumed.** A joiner still builds a leg for every member (it has no roster of the call), but
   a leg whose peer sent nothing for 15 s after its connection was built is closed and shown as INVITED; a presence or a join frame
   from that peer brings it back; a peer that left is never brought back. A leg that fails is rebuilt by the offerer only, at most
   3 times. A joiner or accepter that connects to nobody in 45 s ends with ERROR. The solo grace and the connect deadline wait
   (10 s at a time, for attempts younger than 40 s) for a leg whose peer is answering.
4. **Ringing ends.** An incoming group call rings at most 45 s and stops when the caller hangs up (unless another member is in it); an
   outgoing one ends after 30 s with nobody, sends GroupHangup to the invitees, and ends at once when everyone declines.
5. **One rule for "who does this call need".** `FlashCallUiState.busyPeerIds` (1:1: the peer; group: connecting / connected /
   disconnected participants, plus invited ones while dialing or ringing; ended: none) feeds `LinkView.busy` on Android, in the
   `Flash.kt` facade and on the desktop.

### Alternatives considered
- **Only stop the timer cancelling itself.** Rejected as the whole fix: any other throw or hang in the teardown would again leave a
  call that cannot be closed, which is the failure the owner cannot recover from without a force-stop.
- **Create legs only for members who sent a join (the audit's first idea for phantom legs).** Rejected: the offerer of a leg is the
  higher device id, so a joiner with the higher id would wait for an offer from a member that never knew it had joined, and a
  lower-id member would never offer. Pruning keeps the symmetric handshake and costs one idle PeerConnection for 15 s.
- **A UI "force close" that resets the coordinator.** Not built: hang-up now cannot be blocked before ENDED. Revisit if GCALL-01 still
  traps a call on a device.
- **Leave `busy` as the call's peerId.** Rejected: for a group call that is the group id, which is no device, so no session was
  protected.

### Consequences
- A member who is in the call but whose first frames were lost may be shown as INVITED for up to ~4 s until its next presence frame.
- Up to 3 rebuilds per failed leg means up to ~9 s of extra recovery delay before a leg is given up; the call itself continues.
- Not done: group call log rows (ERROR-086 (g)); the 1:1 session is unchanged.

### Revisit when
GCALL-01…07 show a timer value (15 s, 30 s, 45 s) is wrong on real networks, or a leg that is pruned wrongly is reported.

## ADR-061 — A group call is offered to its roster members and dials them; the live-key check stays on every announcement

### Decision
1. **Two questions, two predicates.** "Who is in this group's call" is `isGroupCallMember`: an active roster member, this device not
   removed or left, and the member is paired or its owner-signed certificate names a key (`SignedGroups.hasVouchedRosterKey`). It needs
   no session. "May this frame go to, or come from, this connection" stays `isGroupCallPeer` (ADR-044 V2: a vouched member needs a live
   session whose TLS key is the certified one). `CallCoordinator` takes both (`isGroupMember`, `isGroupTrustedPeer`); a host that
   supplies only the second keeps the old, strict behaviour.
2. **Membership is decided from the roster, the key is checked when a frame is sent.** A call's member list is built with the first
   predicate (start, join, query). Every announcement (`GroupInvite`, `GroupPresence`, `GroupAccept`, `GroupJoin`, `GroupQuery`) goes
   through `CallCoordinator.sendGroupFrame`: membership, then `reachPeer`, then the strict gate, then send. Offers, answers,
   candidates, declines and hangups are never dialed.
3. **Dial on demand.** `reachPeer` is `AutoConnector.ensureSession(peer, 3 s)` on both hosts, allowed in ECO (an ECO device parks
   sessions to save battery; a call is the reason to wake one).
4. **Invites are re-offered, presence reaches everyone offered.** An undelivered invite is offered again by the 4 s presence tick while the
   invitee would still ring (45 s). The invite's member list is kept by every receiver as announce-only targets of its own presence
   tick (no leg, no connection), so a member the caller cannot reach still learns of the call from any participant that can.
5. **The caller is told.** `FlashCallParticipantUi.reachable`; the tile reads "Not reachable yet". Every refusal logs under `GROUP_CALL`
   (once a minute per peer, frame and cause, since the presence tick would repeat it every 4 s).

### Context
ERROR-088: a member of a v2 group who is not paired with the caller (vouched by the owner) never saw the call. The strict gate was applied
once, at the tap, to build the member list, so a member with no live session at that moment never got a leg, an invite or a presence;
nothing dialed it; nobody was told. Pairing every member with every other member (what the owner's report implies) is exactly what
ADR-044 V2 exists to avoid.

### Alternatives considered
- **Relax the strict gate for calls** (accept a vouched member without a live key). Rejected: the live-key match is what stops a device
  that answers on a member's address from receiving the invite and the presence of a call; the roster says who is a member, not who is
  on the other end of this socket.
- **Dial from the UI before starting the call.** Rejected: it would block the tap on the slowest member and still not help a member who
  connects later; per-announcement dialing covers both.
- **Build a connection for every invited member from the start.** Rejected: a leg is a native PeerConnection; an unreachable or absent
  member would cost one per call and count against the size cap. Announce-only entries cost a text frame every 4 s.
- **Query the group on every presence tick (`queryGroupCall`).** Not wired: presence from participants already reaches every member.

### Consequences
- A member nobody can reach still sees nothing; the call needs at least one participant with a path to it.
- A 3 s dial budget is a guess (unmeasured); a longer dial is retried on the next 4 s tick.
- The hosts still ignore the Boolean from `startGroupCall` / `joinGroupCall`; a refusal is only logged.
- `FlashGroupCallSession.armPresenceAnnouncement` and `CallCoordinator.sendGroupFrame` are `internal` so the host tests can drive them.
- Not device-verified: `GCALL-08`, `GCALL-09`, `GCALL-10`.

### Revisit when
GCALL-08..10 show the dial budget, the retry window or the announce-only relay behaving differently on a real network, or when a
screen for "who cannot be reached" is designed.

## ADR-062 — The read cursor is never overwritten by a row refresh, a close flushes the acknowledgement, and a new message unarchives

### Decision
1. **Refresh the stored row, never replace it.** A direct chat's inbound text and outbound send, and a legacy group's `Create` / `State`
   frame, read the stored `ConversationEntity` and write a `copy` of it (`upsertDirectConversation`, `upsertLegacyGroupConversation`),
   inside the **same write transaction as the message insert**. `lastReadCursor`, `pinned`, `muted` and a legacy group's position and
   provenance therefore survive; `touchConversation` already worked this way.
2. **A new message unarchives the chat** (`archived = false`), as `touchConversation` already did for group messages and attachments.
   Pin and mute are kept.
3. **Leaving a chat finishes its acknowledgement.** The open chat records what its screen showed (`OpenConversationReadState`);
   `acknowledgeShown` is idempotent; `closeConversation()` and opening another chat call `endOpenConversation()`, which writes any
   cursor and sends any Read receipt that the collector had published but not yet written.
4. **System back closes the chat** on Android (`MainActivity.kt`: the nav entry leaving `Conversation` calls `closeConversation()`).

### Context
ERROR-087: `ConversationDao.upsert` is Room `@Upsert`, a full-row replace, and a freshly built `ConversationEntity` has a NULL cursor, which
`observeUnreadCounts` reads as "no message was ever read". Every inbound direct text reset the cursor, so the badge counted the whole
history; and the open chat's "publish to the screen, then write the cursor" could lose the second step to a close or to `collectLatest`.

### Alternatives considered
- **`@Insert(IGNORE)` plus targeted `UPDATE`s** (so the full-row replace can never wipe a field again). Better in principle, left for a
  later schema/DAO pass: it changes every writer of the table; the copy-in-a-transaction is the smallest fix with a real-Room proof.
- **Re-assert the cursor on every emission** instead of flushing on leave. The collector already acknowledges on every emission; the gap
  was the cancelled write, which a flush on leave closes.
- **Keep an incoming message from unarchiving.** Rejected: an archived chat that receives a message and stays hidden loses the message
  for the owner, and the group paths already behaved this way.

### Consequences
- Still open: `onStop` with a chat open on Android (UNREAD-05), the sender's clock in `sortOrder` and the cursor comparison (root cause C),
  and the fake `InMemoryMessageDao.observeUnreadCounts` ignoring the cursor.
- Not device-verified: `UNREAD-01`...`UNREAD-05`.

### Revisit when
UNREAD-01..05 show the badge wrong on a phone, or the DAO is reworked to targeted updates.

## ADR-063 — Group Admins (`ROLE_ADMIN`) and Successor on Leave: Delegated Group Authority and Two-Hop Vouching for Resilient Groups

### Date
2026-10-01

### Context
In v2 groups (ADR-044), the group identity and root of trust are established by the founding charter (`GroupCharter`), derived deterministically from `(founderKey, nonce)`. In ADR-044 V1/V2, only `charter.ownerId` was permitted to issue membership certificates (add/remove members).

The edge-case audit (`docs/audit/2026-10-01-chat-edge-case-audit.md` §1) identified that owner loss is common rather than rare (app reinstallation, data clear, or new phone generates a new identity, severing the owner permanently). When the creator is gone, the group roster freezes permanently: no new members can be added, dead members cannot be removed, and the owner row remains active indefinitely.

Option D ("Continue in a new group") was implemented to rescue already-orphaned groups without wire or trust changes. Option A ("Co-owners / Admins & Successor on Leave") provides the long-term solution for active groups by allowing delegated administration and orderly ownership transfer.

### Decisions

1. **Three Distinct Membership Roles:**
   - `ROLE_OWNER` ("owner"): Primary authority of the group. Initiated by the charter founder, or designated via an owner-signed successor certificate. Can promote/demote admins, add/remove members, designate a successor owner, or self-leave.
   - `ROLE_ADMIN` ("admin"): Delegated administrator appointed by an active owner. Can add regular members and remove regular members. Cannot remove or demote an owner or another admin. Cannot promote anyone to admin or owner.
   - `ROLE_MEMBER` ("member"): Standard participant. Can send messages, react, vote, and self-leave.

2. **Certificate Rules and Cryptographic Verification (`GroupSignatureRules`):**
   - Supported roles: `MemberCert.ROLE_OWNER` ("owner"), `MemberCert.ROLE_ADMIN` ("admin"), `MemberCert.ROLE_MEMBER` ("member").
   - Issuer authorization:
     - The charter owner (`charter.ownerId`) or an active certified owner (`ROLE_OWNER`) can issue any cert (`ROLE_MEMBER`, `ROLE_ADMIN`, `ROLE_OWNER`, and tombstones `active = false`).
     - An active certified admin (`ROLE_ADMIN`) can issue `ROLE_MEMBER` (`active = true`) and tombstones (`active = false`) for regular members (`ROLE_MEMBER`). An admin cannot issue `ROLE_ADMIN` or `ROLE_OWNER`, and cannot remove an owner or admin.
     - Any member can issue their own leave tombstone (`active = false`, `issuerId == subjectId`).
   - Signature verification:
     - If `issuerId == charter.ownerId`: verified against `charter.ownerKey`.
     - If `issuerId != charter.ownerId`: verified against the certified public key of the issuer (`issuer.subjectKey`), which must be an active owner or admin in the group.

3. **Two-Hop Trust Delegation (Amending ADR-044 Decision 3):**
   - ADR-044 Decision 3 assumed one-hop vouching strictly rooted in the charter owner.
   - Under ADR-063, trust delegation is extended to two hops: `Owner -> Admin -> Member`.
   - When an owner-promoted admin introduces a new member, the member cert is signed by the admin's certified key. Receivers verify the admin's active status and accept the vouch into the trust store (`port.vouch`).

4. **Successor on Owner Leave:**
   - When an owner initiates "Leave group" in a group that has other active members:
     - The Leave flow requires the owner to choose an active member (an existing admin or member) as their successor.
     - The owner issues a `ROLE_OWNER` certificate for the successor (`seq + 1`, signed by the owner).
     - The owner then issues their own leave tombstone (`active = false`, `seq + 1`, signed by the owner).
     - Both certificates are broadcast in the leave bundle. The successor assumes full `ROLE_OWNER` authority.

5. **Wire & Persistence Compatibility:**
   - `GroupCanonical.certBytes` already writes `cert.role` as a UTF-8 string field (`.text(cert.role)`). The canonical byte format and tag (`flash-gcert-v1`) remain unchanged.
   - Room `GroupMemberEntity` already stores `role: String = "member"`. No database schema bump is required.
   - Existing UI models (`FlashMemberRole.Admin`, `FlashGroupMembersMath.roleBadgeLabel`, `FlashGroupMembersMath.roleRank`) already accommodate admins.

### Alternatives considered and rejected
- **Symmetric co-owners (multi-owner peer mesh with no hierarchy):** Rejected. Any owner could remove any other owner, creating race conditions and coup surfaces during concurrent split-brain operations. The hierarchical Owner -> Admin model maintains deterministic authority.
- **Succession by majority voting (Option C):** Rejected as excessive complexity for local network mesh. High latency, split-vote deadlocks, and attack surfaces under dynamic connectivity.

### Consequences
- Groups with appointed admins survive owner loss (such as uninstallation or phone destruction) without roster freeze.
- When an owner leaves gracefully, leadership is explicitly transferred to a successor.
- Two-hop vouching allows admins to onboard new members without requiring the founder to be present.


## ADR-064 — A legacy group never gets a member it cannot trust into a call; a group is not silently made legacy; the caller is told who was left out

### Decision (2026-10-01, ERROR-095)
1. **Trust is not weakened.** A member of a **legacy** group (UUID id, unsigned roster) that the caller is not paired with is not called.
   No TOFU on the roster, no "paired with anyone in the call" shortcut. The only way such a member joins a call is a signed v2 group
   (ADR-044 V2: owner-vouched key, live-key match, ADR-061).
2. **Creation never silently produces a legacy group.** When this device can sign, `createGroupLocked` creates a legacy group only for
   an invitee that was **seen** on a live session reporting the old level. An invitee with no live session is of unknown level
   (`peerGroupProtocol` answers 1 for it) and creation fails, naming it: "Wait until X show as online, then try again." A capable
   invitee with no verified key keeps the existing `V2_KEY_UNAVAILABLE` failure. A device that cannot sign (`signedGroups == null`)
   is unchanged.
3. **The caller is told.** `CallCoordinator.callMembers` returns the callable members and the left-out ones with a reason; the session
   shows the left-out as tiles ("Not paired with you", `FlashCallParticipantUi.note`), which are not legs and receive no frame.
   Android toasts when `startGroupCall` returns false (desktop already did).
4. **A finished group session never answers "busy".** `onInboundText` clears an ended group session first (as the start paths do), and the
   busy declines log the reason.

### Context
The owner reported that a group call started by a device not paired with every member "doesn't work". The desktop log showed a legacy
group, a member left out with one log line, and an instant decline from a called member. Legacy groups are forgeable by design (ERROR-082,
accepted by the owner), so the call gate cannot rely on the roster for them. The group was most likely legacy because it was created while
some members were offline.

### Alternatives considered
- **Trust a legacy roster member for calls.** Rejected: anyone who can forge the roster gets the call's presence and media.
- **Put all roster members in the invite's member list so a callee paired with the missing member relays the announcement.** Not built:
  the missing member could then see and join the call through the callee, but the caller and that member still have no trust path, so
  the caller-to-member media leg (a full mesh needs it) cannot be built; the partial call would look connected and be broken. Revisit
  only with a partial-mesh design.
- **A reason on `GroupDecline`.** Not built (no wire change in this fix); the callee's log now says why.
- **Allow creating a legacy group with an offline invitee after a confirmation.** Not built: it is the failure mode being removed.
  Reconsider if owners need to create groups while members are offline; the clean answer is then v2 with a member added later
  (`addV2MembersLocked` needs the key too, so the same wait applies).

### Consequences
- Creating a group while any member is offline now fails with a message; the owner waits or creates a smaller group.
- An existing legacy group keeps its limit; "Continue in a new group" or a new group from a device paired with all members fixes it.
- A call can show a tile that stays "Not paired with you" for its whole length.
- Not device-verified: `GCALL-11`…`GCALL-14`.

### Revisit when
GCALL-11..14 are run, or when owners report the offline-member creation failure as a blocker.


---

## ADR-065 — Every member that joins a group call tells every other invited member directly, a presence adopts a missing leg, and a silent answerer nudges its offerer

### Decision (2026-10-01, ERROR-096)
1. **The inviter is no longer the only route.** A device that accepts a ringing group call sends `GroupAccept` to the inviter and then, once, to
   every other member the call was offered to. The inviter's relayed `GroupJoin` stays as a second route.
2. **A presence is proof the member is in the call.** A `GroupPresence` from a member this device has no leg for, received once this device is
   itself in the call (media acquired; ACTIVE, CONNECTING or DIALING), adds a leg and starts connecting it. Not while ringing, not when
   relayed, not when the call is full (the member is turned away as before).
3. **An answerer that is never offered to speaks up.** An answerer leg (this device id is lower) still CONNECTING 8 s after its connection was
   built, with no remote description, sends `GroupAccept` straight to the peer, at most 3 times, 8 s apart.
4. **No wire change, no trust change.** The live-key gate of ADR-061 still runs on every announcement frame.

### Context
The owner's call log (call `2e1ebc6e`) showed a late joiner (desktop, higher id) with no leg to an earlier joiner (Android, lower id): the
Android waited 27 s for an offer. The mesh was bootstrapped by one relay through the inviter; one lost or missing relay left a pair of
devices permanently unconnected while presence kept both looking healthy.

### Alternatives considered
- **A `GroupRoster` frame from the inviter listing who is in the call.** Not built: a new wire frame (compatibility with older builds) and it
  still depends on the inviter being alive and reachable by everyone.
- **Re-relay joins on every presence.** Not built: the echo-storm risk the existing "only the direct recipient fans out" rule exists to
  prevent.
- **Let the offerer be whoever sees the other first (drop the glare rule).** Not built: it brings back double offers.
- **Prune the unanswered leg sooner.** Not enough on its own: presence keeps the leg looking alive, and pruning only moves the leg back to INVITED.

### Consequences
- A late joiner reaches every other member within a presence tick (4 s) or a nudge (8 s) instead of never, when the member is reachable.
- More `GroupAccept` frames per accept (one per other member); each goes through the existing trust gate and dials the member if needed,
  so a crowd of offline members costs dial attempts (already the case for presence).
- A device may receive `GroupAccept` from a member it has no leg for and build one; a full call still turns it away.

### Revisit when
`GCALL-15`…`GCALL-17` are run, or a call of more than 8 shows the extra accepts as load. If the unproven Android no-presence behaviour turns
out to be a trust refusal, the gate rather than this fan-out is the thing to change.


---

## ADR-066 — Group video: a leg's own voice priority, a floor that fits the copy, a request that is asked again, a surface only for a picture, and a rebuild after Disconnected

### Decision (2026-10-01, ERROR-097)
1. **Voice priority is per leg.** Each `GroupLeg` owns a `CallQualityGovernor` and the `VideoConcession` rung it last chose
   (FULL → REDUCED_BITRATE → REDUCED_RESOLUTION → PAUSED). The stats tick feeds it that leg's RTT, audio jitter and **per-interval** loss; a
   new rung is applied to that leg's video sender only. The "Prioritise voice quality" setting (default on, `prioritiseVoice`) switches it off
   for every leg and returns reduced legs to full. The call's `videoLimitReason` shows the worst rung.
2. **The encoder numbers come from one pure function** (`groupVideoTuning`): the copy's ceiling is the profile's, capped for the copy's height
   (1.8 Mbps / 0.9 / 0.45), the **floor is at most half the copy's ceiling** (so congestion control can still move the encoder) and is dropped on
   every concession rung (a floor is a promise to keep spending). The profile's floor is not removed.
3. **A request nobody answered is asked again** after 5 s, under a new sequence number; a granted request is never repeated. Peers that
   announce the protocol only, so a legacy peer is never asked.
4. **A tile composes a native video surface only while it has a picture** (granted, or an older client that always sends). Keyed on the grant,
   not the track, so renegotiation still re-binds the same renderer.
5. **A leg that stays `Disconnected` for 10 s is rebuilt by its offerer** (the `Failed` path of ERROR-086, now also reached from
   `Disconnected`), unless signaling to that peer is down (`onSignalingRestored` owns that case).
6. **Protocol corrections:** a camera that goes off stops every current watcher at once; a request from a departed peer is ignored; with room
   for one video a denied pin asks nobody else; a muted microphone is never a talker.

### Context
Another AI's audit of group video was checked claim by claim (ERROR-097). Nine claims were real; the group session had reused the 1:1
call's encoder numbers without its voice protection, and the request protocol was not robust to a lost frame, a camera switched off mid-call
or a peer leaving mid-request.

### Alternatives considered
- **Remove the encoder floor entirely** (the audit's P2). Not built: nothing measured says a floor should go; a floor at full height still
  stops a healthy link from dribbling bitrate away. Revisit with `MEAS-09`.
- **One governor for the whole call.** Not built: every leg is its own connection with its own bandwidth estimate; one bad link must not take
  video from the others.
- **A mesh-wide congestion governor / a single-core CPU metric of 120 %.** Not built: WebRTC already estimates bandwidth per connection, and
  120 % of one core would trigger on a healthy desktop. The CPU threshold needs the G0 measurement first (`MEAS-05`).
- **Make the receiver re-request on every reconnect** (the audit's "reconnect hang"). Not built: grants surviving a rebuilt leg is the
  documented design and the sender re-tunes on Connected; the real gap was a lost request, which item 3 covers.
- **Conditional surface keyed on the track.** Rejected: a renegotiation that briefly drops the track would discard and re-create the renderer
  (the renderer-lifetime rule).

### Consequences
- A weak link now costs its leg video (quality, then resolution, then pause) before it costs everyone audio; a recovered link takes about
  5 s of clean samples to restore each rung. The user can switch it off.
- 360p copies on a HIGH device are no longer held at a constant 450 kbps; they may go lower under congestion (down to the floor, 225 kbps).
  *(measure)*
- A leg's video can now restart after a Wi-Fi roam instead of waiting on a connection that never heals; the rebuild costs one offer/answer.
- Requests are repeated every 5 s for a peer that never answers: a few bytes, only for peers known to speak the protocol.
- The numbers 5 s (retry), 10 s (Disconnected rebuild) and the floor ratio (half the ceiling) are provisional, not measured.

### Revisit when
`GVID-01`…`GVID-07` are run, and after `MEAS-09`, `MEAS-05` and `MEAS-03` (floor value, CPU threshold, LOW-tier encoder instances).

## ADR-067 — In-call extras: one additive `status` frame, a host-owned audio-output list, data saver, reactions and raise-hand

### Decision (2026-10-02, UI-050f)
1. **One new signaling frame, `FLASH_CALL action=status`**, carries what a participant's controls say: `mic`, `cam`, `hand`, `rv` (the sender
   wants the other side's video) as optional `1`/`0` flags, and a one-shot reaction (`react` + `rseq`). A missing field means "not stated",
   so an old client's silence and a new client's partial update read the same, and **an old client ignores the whole frame** (unknown actions
   decode to null). Sent on every change and once when media connects; resent when signaling is restored. See `docs/protocol.md`.
2. **State is kept in `CallStatusBook`**, one immutable value swapped by compare-and-set (no lock). A peer that never spoke reads as mic on,
   camera on, hand down, wanting video: the call as it looked before this frame existed.
3. **Reactions** (like / love / wow) are shown once per sequence number per sender and a sender is held to one per 400 ms on **both** ends
   (the sender's limit stops a held button, the receiver's stops a client that ignores it). The list is capped at 8 and entries leave after 3.5 s.
4. **Data saver.** 1:1: the user's device sends `rv=0`; the peer then sets `encoding.active=false` on its video sender (the same switch the
   voice-priority governor uses, folded into `applyVideoConcession`), so nothing is received or decoded and audio is untouched. Group: purely
   local; `CallHealthMonitor.dataSaver` makes the receive cap 0 and no frame is sent (the peers simply stop being asked).
5. **Audio output list.** The host owns routing (ADR-025). `FlashCallAudioRoute` (earpiece, speaker, Bluetooth, wired) and the pure rule
   `FlashCallAudioRouting.resolve` live in `core:calling` and are unit-tested; the Android `FlashCallAudioRouter` reports `routes` and takes an
   explicit `setRoute`. A pick is honoured while the device exists and is forgotten when it goes (a call is never left silent on an unplugged
   headset). The earpiece is pinned **only** on an explicit pick. The desktop reports no routes and keeps its speaker toggle.
6. **Host features that need no wire change:** Android picture-in-picture (manifest `supportsPictureInPicture` + `configChanges`; auto-enter
   from API 31, the More panel row from API 26), keep-screen-on during a live video call, and the proximity wake lock for a live voice call on
   the earpiece (`FlashCallAudioRouting.screenOffAgainstEar`).
7. **The shield claims only the pairing check** ("Verified": the device is in the paired list). It does not say "end-to-end".
8. **A latent race fixed on the way:** `FlashCallSession` wrote its UI state with plain read-copy-write from the media thread in several places
   (`applyVideoConcession`, connect, mute, camera, speaker); a concurrent status update could be lost (a test lost the peer's data-saver flag).
   All now go through `updateState`/`_state.update`.

### Context
The owner asked for the call features that messaging apps have, in three groups (small UI, medium, Flash-specific). Items that need a native
capability the project does not expose, or a device to be meaningful, are not built (below).

### Alternatives considered
- **One frame per feature** (`mute`, `hand`, `react`...). Rejected: four frames to version, order and test; the combined frame is idempotent.
- **Reactions as chat messages.** Rejected: they are ephemeral, belong to the call, and must not enter history or the outbox.
- **Data saver as a media-level `receive=false` on the receiver.** Not built: the webrtc-kmp surface exposes no receiver-side stop; stopping the
  sender saves the bandwidth, which is the point.
- **A stock Material bottom sheet for the panels.** Rejected by AGENTS section 34; the panels are custom (`FlashCallPanel`).
- **Show an "end-to-end verified" shield.** Rejected: what is verified is the pairing; the wording stays at that.

### Not built in this step (honest list)
Torch and tap-to-zoom (no camera-control API in `webrtc-kmp`), noise-suppression toggle and background blur (need a native audio / video
processing hook), promoting a 1:1 call to a group (a roster and signaling change, needs its own ADR), screen sharing (a capture source per
platform, mainly desktop), sending a file or message from inside the call (a navigation decision: the call overlay covers the chat), the mirror
toggle for **group** self tiles, and an LAN-versus-hotspot label (the app has no such datum; the chip says "Local network").

### Consequences
- A wire addition that older builds ignore; a build that does not know `status` shows no badges and receives no hand / reaction.
- Everything is unit-tested and none of it is device-verified: `CALLX-01`...`CALLX-12` in `docs/testing/TEST-BACKLOG.md` (section 4r).
- The link-quality thresholds (60 / 200 ms, 2 / 8 % loss) are a first guess for a LAN and are not measured.
- Changing the activity's `configChanges` means the Activity is no longer recreated on a size change; Compose handles the new size itself.

### Revisit when
`CALLX-*` are run; a measurement of RTT and loss on LAN and hotspot (to set the link grades); when `webrtc-kmp` exposes camera controls or audio
processing.

## ADR-068 - One whole-file integrity check for every host; a failed check fails the transfer on both ends

### Decision (2026-10-02, ERROR-098, audit finding FA-1)
1. **One implementation.** `WholeFileVerifier.check(path, expectedSha256Hex)` in `core:transfer` (common code) streams the assembled file through
   SHA-256 and returns `MATCH`, `MISMATCH` or `UNVERIFIABLE` (no path, no valid offered digest, unreadable file). The Android holder and the library
   facade had private copies; the Windows desktop had none.
2. **One completion path.** `RealFlashTransferRepository.onIncomingFileAssembled(transferId, path, expectedHex, chunksVerified)` is what every host calls
   when the last chunk is in. `MATCH`: Completed. `UNVERIFIABLE`: Completed and flagged, exactly as before (an absent digest must not fail a
   good file). `MISMATCH`: the file is deleted, the confirmed-chunk set is forgotten (memory and `TransferStore.clearDoneChunks`), and the transfer is
   **Failed** with a plain-language message.
3. **Why Failed, not "Completed, unverified".** Both UIs derive the "Verified" label from `state == Completed`, so a Completed transfer that failed its
   check would have been displayed as verified. The check was invisible to the user on Android as well.
4. **The sender is told.** On `MISMATCH` the host cancels its `ReceivePipeline` session and replies `COMPLETE verified=false`. A sender that receives
   `verified=false` marks its transfer Failed ("The other device reports the file arrived damaged...") and clears its confirmed chunks, so a retry
   resends the whole file. `verified=true`, or no flag, behaves as before, so older peers are unaffected (they always send `true`).
5. **Schema:** none. `TransferChunkDao.deleteChunks` is a new query on the existing table; `TransferStore.clearDoneChunks` has a no-op default so an
   existing adapter still compiles.

### Alternatives considered
- **Turn on `ReceivePipeline.recheckWholeFileDigest`.** Rejected: it needs a digest provider per transfer and only sets the `verified` flag, which both
  UIs ignore (point 3); the host still had to act on it.
- **Keep Completed + an `errorMessage`.** Rejected (point 3).
- **Keep the corrupt file for inspection.** Rejected: a retry would otherwise find a full-size file and a full done-set and finish "instantly".

### Consequences
- Hashing is blocking on the calling thread (as Android already did): a multi-GB file holds the receive-event collector for seconds. Not changed here;
  moving it to a worker is a follow-up if `FA-01` / measurement shows a stall.
- A mismatch on a retry loop is possible if the source file itself keeps changing; each attempt fails visibly instead of "verifying".
- The desktop has `store = null` (no resume across restart), so there the done-set lives in memory only and is cleared in memory.
- Not device-verified: `FA-01`.

### Revisit when
`FA-01` is run; or when FA-4 (persisting transfer identity) is done, which changes what a retry after a mismatch can do across a restart.

## ADR-069 - Refuse a receive that cannot fit, word failures for people, and refuse an empty file visibly

### Decision (2026-10-03, ERROR-099, audit findings FA-2, FA-3, FA-6)
1. **Free-space gate (FA-2).** `RealFlashTransferRepository` takes an optional `freeSpaceBytes: () -> Long?` (the host passes
   `File.usableSpace` of the receive directory, or null when the directory does not exist). `admitIncoming(transferId)` needs
   `bytesTotal - bytesDone` free (a resumed transfer already holds the part it wrote). When it does not fit, the row becomes **Failed** with
   "Not enough free space to receive this file. It needs X and only Y is available...", the host's pending session is dropped (local `ACTION_DECLINE`) and
   the sender's parked send is cancelled (`ACTION_CANCEL`). Android, desktop and the library facade call it as the first line of their `acceptOffer`, which
   both the user's Accept and auto-accept reach. A null or throwing probe admits: an unknown amount is never a reason to refuse.
2. **Typed wording (FA-3).** `TransferFailureText.friendly(rawReason, transferId)` maps the reasons the engine can produce (`source length mismatch`,
   `source read failed`, `all channels failed`, `data channel closed`, `peer disconnected`, `ack drain timeout`, `cancelled by peer`) to one sentence each; anything
   else becomes "The transfer stopped unexpectedly. Try again." The raw reason is logged under `TRANSFER` and never shown. Applied at the three
   failure sites (dispatcher result, caught exception, `onIncomingFailed`). No new field on `FlashTransfer`: the sentence is the `errorMessage`.
3. **Empty and unknown-size files (FA-6).** A size of 0 (or negative) from a picker can mean "empty" or "the provider did not say". `sendFile` now measures it by
   streaming the source once. Measured > 0: the send goes ahead with that size. Measured 0: a **Failed** row "This file is empty (0 bytes)...". Unreadable: a Failed row
   "The file could not be read...". The call still returns `FlashResult.Success`: callers (`MainActivity`, `DesktopShell`) read `getOrNull()` and ignore a Failure, so
   the visible row (Transfers list, chat bubble) is the message. Before this the chunker's `require(totalBytes > 0)` threw inside the send job and the row stayed Queued.
4. **Wire:** no change. `CANCEL` and `RESUME` already exist; the refusing receiver uses `CANCEL`.

### Alternatives considered
- **Refuse at offer time, before the user is asked.** Rejected: the user may free space and accept; refusing earlier would cancel the sender for them. The check is
  repeated at the moment of accept, which is when the space is needed.
- **A typed `FlashTransferFailure` enum on the model.** Deferred: no UI branches on the kind yet (a Retry button is not built). Adding it later is additive.
- **Return `FlashResult.Failure` for an empty file.** Rejected: every caller drops it silently, so the user would see nothing.
- **Pre-allocate the file to fail early.** Rejected here: different behaviour per filesystem and it hides the problem on resume.

### Consequences
- The sender of a refused offer sees its transfer cancelled by the other device, not the reason (the wire has no reason field). Adding one is a protocol
  change and was not done.
- `File.usableSpace` is an estimate: another app can fill the disk after the check, in which case the write still fails and now reads as a generic failure.
  Not checked against the official Android storage documentation or on a device (`FA-02`).
- Measuring an unknown-size file reads it once more: only when the picker gave no size, so the normal path is unchanged.
- A desktop receive directory the user has just changed is re-read on every accept (the provider is a lambda), so the check follows the setting.
- Not device-verified: `FA-02`, `FA-03`, `FA-06`.

### Revisit when
`FA-02`/`FA-03`/`FA-06` are run; when a Retry action or a failure-reason field on the wire is built (then promote the sentence to a typed reason).

## ADR-070 - The group swarm is an optional module, `:core:swarm`, that a host attaches

### Status
**PROPOSED 2026-10-04 (SW-0), awaiting the owner's acceptance of this text.** The owner chose a separate module on 2026-10-04 (plan O-6,
"it should be a different module"). Plan: `docs/transfer/GROUP-SWARM-IMPLEMENTATION-PLAN.md` (section 2, phases SW-1 to SW-3
and SW-8).

**Implementation note (2026-10-19):** SW-0 to SW-11 are **built** and unit-tested (adopted in code despite this ADR's text still reading
PROPOSED), and the owner answered **O-8 on 2026-10-19: the swarm is on by default** (see Decision 7, below) — overriding this ADR's
"switched off until SW-12" gate. Not device-verified.

### Decision (2026-10-04, plan sections 2 and 5.1)
1. **A new Kotlin Multiplatform module `:core:swarm`** (Android + JVM, `explicitApi()`, package `com.transfer.flash.core.swarm`), published as
   its own artifact `core-swarm`. It holds the sans-IO engine, the FSW1 codec (ADR-071), the manifest, the driver and four ports
   (`SwarmTransport`, `SwarmGroupContext`, `PieceStorage`, `SwarmStateStore`; plan 5.2).
2. **Dependency rules (plan 2.5, enforced by a `LayeringTest` in SW-3):**
   - `:core:swarm` may depend on `:core:common`, `:core:transfer` (the `FlashTransfer` model and `Sha256`) and kotlinx-coroutines (driver only).
   - It must not depend on `:core:network`, `:core:messaging`, `:core:persistence`, `:core:engine`, `:core:calling`, `:core:ptt`, any `ui:*`
     module, or any platform API in `commonMain`.
   - No lower module (`common`, `network`, `transfer`, `messaging`, `persistence`, `discovery`, `security`) imports it.
3. **`:core:engine` depends on it with `api` and wires it in one place**, `SwarmHostBinding`, the way it carries `:core:ptt` (ADR-058). Nothing
   runs until the host calls `attachSwarm(config)`. `Flash.create` does not attach.
4. **The lower layers get two generic seams that never name the swarm (SW-2):**
   - a `caps` field in the WebSocket HELLO, exposed as `FlashDevice.features: Set<String>`. With an empty set the HELLO bytes are unchanged
     (golden test);
   - a `MagicFrameRouter` in `:core:engine` that routes binary frames by their 4-byte magic after decryption. `FSW1` is always recognised, and
     dropped when no handler is attached, so a stray frame never reaches the transfer pipeline.
5. **Wire gate.** A device puts `sw1` into `caps` only while the swarm is attached. No device sends an FSW1 frame to a peer whose HELLO lacked
   `sw1`.
6. **Fallback.** The shared group sender (`GroupFileSender`, SW-1) uses today's per-member push for every member without `sw1`, for everyone
   when the swarm is not attached, for legacy `g-` groups (O-4), for empty files (FA-6) and for files above the piece limit (ADR-071).
7. **Default.** ~~The Flash app keeps the swarm switched off until SW-12 shows `SWM-09`..`SWM-15` PASS on at least three devices,
   one of them Windows (O-8).~~ **CHANGED by the owner (2026-10-19):** the swarm is **on by default** in the Flash app now, before
   the O-8 device gate was met. The master switch — Android `FlashSettingsDataStore.groupSwarmEnabled`, desktop
   `~/.flash/settings.properties` `group_swarm_enabled`, the settings row "Group file sharing (swarm, experimental)", and the
   `FlashSettingsModel.swarmEnabled` UI default — is **true**. An explicit opt-out is stored and wins over the default, so a user
   who turns it off keeps it off; turning it off restores today's per-member push (plan R9). The device checks the gate asked for
   are still owed, and `SWM-46`/`SWM-47` now cover the default itself.

### Alternatives considered
- **Inside the transport (`:core:network`):** rejected. Membership lives in `:core:messaging`, which depends on the network, so this creates
  a cycle. It would also put a new, complex policy inside the device-verified transport that carries chat and calls, and a transport that
  owns sockets and real time cannot be simulated on a virtual clock (plan 2.1).
- **A package inside `:core:transfer`:** rejected. It would ship to every transfer consumer, it needs group context the 1:1 engine does not
  have, and it invites shortcuts into the device-verified 1:1 path (plan 2.2).
- **`compileOnly`, like calling (ADR-033):** not chosen. Calling needs it for WebRTC native libraries and permissions; the swarm is pure Kotlin
  with neither. `compileOnly` throws `NoClassDefFoundError` on any path that names a swarm type when the jar is missing, and R8 already strips an
  unused swarm from an app. It stays available if the owner wants consumers not to download the jar at all.
- **One HELLO field per capability** (as `ping` and `gv` are today): rejected for new modules. Every optional module would touch the transport
  again.
- **A third-party torrent engine:** anitorrent is GPL-3 and rejected; Ketch (Apache-2.0) is a reference only (design section 11, D13).

### Consequences
- 15 published modules instead of 14. `jitpack.yml` and the README change in SW-8, and the release dry-run is repeated.
- The HELLO gains one optional field, once. Later optional modules add tokens, not fields.
- A swarm bug can break only group files. Switching the swarm off restores today's behaviour (plan R9).
- **Since 2026-10-19 the swarm is on by default (owner decision O-8), so a swarm defect now reaches group file sharing on a fresh
  install.** The master switch remains the escape hatch; the default-on device checks are `SWM-46`/`SWM-47`.
- Not device-verified: nothing exists yet.

### Revisit when
The owner wants `compileOnly`; a Rust or other non-Kotlin core is decided (D7); a second consumer of the magic router or of `caps` appears.

## ADR-071 - Swarm wire FSW1, the content id and the signed announcement

### Status
**PROPOSED 2026-10-04 (SW-0), awaiting the owner's acceptance.** The byte layout is in `docs/protocol.md` "Group swarm wire FSW1 v1". The golden
vectors are written in SW-3, by hand, before the codec.

### Decision (2026-10-04, plan 5.3)
1. **Envelope:** magic `"FSW1"`, `u8 version = 1`, `u8 type`, `u16 flags` (0 in v1; receivers ignore unknown bits), `u32 bodyLength`, then the
   body. Little-endian, like framing v2. One FSW1 frame per WebSocket binary message, and `bodyLength` must match the rest of the message
   exactly.
2. **Carriage:** binary WebSocket frames through the same `SecureBinaryFrameCodec` layer as transfer chunks. The magic is checked after
   decryption. Between peers without a pairing session key the frames are protected by TLS only (as transfer chunks to vouched members are
   today; ADR-073 lists it as a limit). FSW1 v1 rides the WebSocket session only, never Android's TCP data channels, whose frames are capped
   at 512 KiB (`DataChannelFraming.MAX_FRAME_BYTES` [code, 2026-10-04]) and could not carry a 1 MiB piece.
3. **Twelve frame types:** `SUMMARY`, `MANIFEST_GET`, `MANIFEST_PART`, `HAVE`, `HAVE_ALL`, `REQUEST`, `PIECE`, `REJECT`, `CANCEL`, `CANCEL_ACK`,
   `SOURCE_STATUS`, `UNREQUEST`. **Every frame except `SUMMARY` names both its group id and its root**, so the gate is checked per group and a
   cross-group answer is never ambiguous (INV-3, INV-8). `SUMMARY` names its group once.
4. **Version rule:** an unknown `type` is ignored and not counted as malformed. An unknown envelope `version` is answered with
   `REJECT(UNSUPPORTED)` at most once per peer per 10 minutes.
5. **Limits** (anything over a limit is dropped and counted as malformed):
   - piece size: a power of two from 64 KiB to 1 MiB, and not larger than the largest binary frame the session carries (SW-3 reads it);
   - at most 16,384 pieces, so a file of at most 16 GiB is swarmed, and the manifest is at most 524,341 bytes in at most 9 fragments of 64 KiB;
   - at most 64 indexes in a `REQUEST`, `REJECT` or `UNREQUEST`;
   - at most one `HAVE` per second per peer per root;
   - group id at most 64 bytes, device and message ids at most 128 bytes, a signature at most 128 bytes;
   - three malformed FSW1 frames from one peer within a minute: ignore that peer's FSW1 frames for 10 minutes. **Never drop the session for
     this**, because it also carries chat and calls.
6. **The content id:** `root = SHA-256(manifest bytes)`, and the manifest bytes are `"FSWM" ‖ u8 version ‖ u32 pieceSize ‖ u64 totalSize ‖
   whole-file SHA-256 ‖ u32 pieceCount ‖ pieceCount × piece SHA-256`. The file name is not part of the root; the same bytes under another name
   are the same content. The origin picks the piece size with `PieceMath.choosePieceSize` (SW-3), the smallest allowed size that needs at most
   16,384 pieces.
7. **Not swarmed:** empty files (FA-6 keeps its visible Failed row through the push path) and files that would need more than 16,384 pieces.
8. **The announcement** is today's `FLASH_GMEDIA` frame with four optional fields: `root`, `pieceSize`, `swarm=1` and `rootSig`. `rootSig` is the
   origin's ECDSA P-256 / SHA-256 signature over the statement `flash-swarm-v1/announce` (group id, message id, origin id, root, size, file
   name, MIME type, sent-at), encoded with the v2 group canonical rules. The origin sends these fields only to members whose HELLO had `sw1`;
   every other member gets today's frame, unchanged, followed by today's push.
9. **Domain separation.** Every swarm statement has its own tag (`flash-swarm-v1/announce`, `/cancel`, `/source`), so no chat, charter or cert
   signature can verify as a swarm statement, nor the reverse (tested in SW-8).
10. **Old decoders (SW-0 task 4, answered from the code 2026-10-04).** `FlashTextFraming.parseFields` builds a key-to-value map and
    `GroupFrameCodec.decode` reads only the keys it names, so an older build ignores the four new fields. It would then wait for a FILE_START
    that the swarm never sends, which is why rule 8 sends the fields only to `sw1` peers.

### Alternatives considered
- **New types inside the `FLSH` chunk framing:** rejected. `ChunkFrame` is the device-verified 1:1 pipeline, and the plan forbids changing it.
- **Text frames for the control messages:** rejected. Pieces are binary anyway; one binary codec with one table of limits is simpler to fuzz.
- **kotlinx-serialization or protobuf:** rejected. A new dependency, and the project writes its binary codecs by hand (`ChunkFrame`, `PTT1`).
- **The file name inside the root:** rejected. It would make the same bytes under another name different content (design section 3).
- **A Merkle tree over the pieces** (as BitTorrent v2 uses): not chosen. A flat list is at most 512 KiB at the limit and simpler. A tree pays
  off for much larger files, where the list itself becomes a burden.
- **Root-only frames (no group id):** rejected. With two shared groups the gate would have to guess which group a request belongs to.
- **An unsigned announcement trusted through TLS:** rejected. Catch-up (ADR-059) relays announcements, and a cancel must verify against the
  origin even after it has left.

### Consequences
- One new binary magic, distinct from `FLSH`, `PTT1` and `FSEC`.
- The root depends on the piece size, so the same file announced by two origins is one content only when both chose the same piece size.
  `choosePieceSize` is deterministic, so this holds while both use the same `maxPiece`.
- Files above 16 GiB keep today's push.

### Revisit when
SW-3 finds the largest binary frame below 64 KiB (the floor changes); files above 16 GiB need the swarm; a second FSW version is needed.

## ADR-072 - Swarm reliability: the origin offer policy, wait reasons, cancel everywhere and retention

### Status
**PROPOSED 2026-10-04 (SW-0), awaiting the owner's acceptance.** The owner set the goal on 2026-10-04: "I want the swarm because I don't want
sending a file to fail", a half-sent file must finish among the members and continue when the sender returns, and the sender's cancel must
stop it everywhere. O-1 to O-4, O-7 to O-10 and D9 to D12 were accepted as recommended the same day.

### Decision (2026-10-04, plan sections 3, 4, 5.6 and 8.1)
1. **The contract is R1 to R9** (plan section 3) and the invariants INV-1 to INV-12 (plan 5.6). Each has a test.
2. **Rule A, every receiver:** pull the rarest pieces first with a random tie-break, and ask the origin only for pieces no other connected
   member holds.
3. **Rule B, the origin offer policy (mandatory, INV-7):** the origin serves pieces that no member holds and nobody is fetching before anything
   else, and answers a request for an already-copied piece `REJECT(ELSEWHERE)` while such work waits. Every byte the origin uploads is a byte
   the group did not have.
4. **Waiting is never failing.** Seven wait reasons (`WAITING_FOR_SENDER`, `_HOLDERS`, `_NETWORK`, `_SPACE`, `_STORAGE`, `_SYSTEM`, `_SESSION`),
   each moved on by named events, not by timers (INV-9). The row shows `Queued` plus a new additive field `FlashTransfer.waitReason`; no new
   `FlashTransferState` value.
5. **Cancel everywhere.** Only the origin's Cancel, or its Delete for everyone, creates a tombstone: group id, root, origin id, message id,
   reason (`USER` / `DELETED`), time, signed with `flash-swarm-v1/cancel`. A member applies it only if it verifies against the origin key
   stored with the announcement (INV-6). It is forwarded until `CANCEL_ACK`, carried in every `SUMMARY`, and applied before any request
   (INV-5).
   - **A tombstone cancels one announcement,** the one whose `(groupId, messageId)` it names. The content (group, root) stops being requested
     and served only when every announcement of it in that group is tombstoned. So a replayed old tombstone cannot cancel a later re-send of
     the same file, and one origin's cancel never touches another member's announcement of the same bytes. (This sharpens INV-5 and plan 5.4's
     tombstone key; the plan carries the note.)
   - A receiver's own Cancel is local.
   - **A system stop is never a cancel** (INV-10): Android's foreground-service timeout, battery saver and process death pause the row with
     `WAITING_FOR_SYSTEM`. SW-2 splits the user stop from the system stop, because `FlashBackgroundService.onTimeout` cancels transfers today.
6. **Finished copies after a cancel** stay with their receiver but are no longer served for that announcement (O-2).
7. **The origin loses its file:** a signed `SOURCE_STATUS(LOST)`; not a cancel. Members keep exchanging what exists. If the sender picks the
   same bytes again, the root matches and `RESTORED` resumes it (O-3). No staging copy is made.
8. **Retention (O-1):** an unfinished download waits up to 7 days for missing pieces, and a finished copy stays available to others for 7 days;
   tombstones are kept 14 days.
9. **The only terminal ends** are: complete; cancelled; retention expired; the source lost with no holder left (E-19); the device removed from
   the group (E-34); a whole-file mismatch that survives one re-fetch round (E-14, ADR-068 wording). There is no attempt cap.
10. **Membership.** Every request is checked against the group gate at that moment (ADR-075, INV-3). An origin that left or was removed no
    longer serves, but its cancel still counts (O-9).
11. **Shared resources.** In ECO a device downloads but does not serve (D9). During a call the swarm drops to one serve slot and halves its
    request windows. Downloading rows, and an origin that is the only holder of a needed piece, keep the foreground service; serving a finished
    file does not, unless the device setting "keep available" is on.

### Alternatives considered
- **Holders keep serving after the origin cancels** (design 4.8): rejected by the owner (D10 answered: cancel everywhere).
- **Deterministic striping** of pieces over receivers: rejected (design 4.4). It needs a global assignment and breaks under churn.
- **Rarest-first without the origin offer policy:** rejected. In the half-sent case the members would hold the same pieces twice (R3).
- **Timed retries with a cap:** rejected. They turn "the sender is offline" into a failure (R2).
- **Deleting finished copies on cancel:** rejected (O-2). A delivered file is the receiver's; Delete for everyone stays the way to remove the
  message.
- **A staging copy of the source:** rejected (O-3). It doubles storage.
- **Tombstones keyed by content alone:** rejected (rule 5). A replay would cancel later re-sends and other members' announcements.

### Consequences
- `FlashTransfer` gains one appended parameter: source-compatible, but already-compiled consumers must be rebuilt (minor version bump).
- Honest limits the UI must state: pieces that exist nowhere, frozen devices (Transsion), the Android 15+ six-hour `dataSync` limit
  ([developer.android.com/develop/background-work/services/fg-service-timeout](https://developer.android.com/develop/background-work/services/fg-service-timeout)),
  retention, hotspot client isolation, and that members who join later do not get earlier files.
- Whether 1:1 transfers should also pause on the service limit (O-7) is a separate, later change with its own ADR line.
- Not device-verified: `SWM-09`..`SWM-29` are owed.

### Revisit when
`SWM-*` device results arrive; the retention defaults prove wrong in use; O-7 is built.

## ADR-073 - Group membership by group id + secret (reverses ADR-044's rejection of a group-wide secret)

### Status
**PROPOSED 2026-10-04 (SW-0), awaiting the owner's acceptance of this text.** The owner reversed the rejection on 2026-10-03 and confirmed it on
2026-10-04 (D1 accepted, D2 admin approves, "anyone in the group should receive regardless of paired state"). Track GM of the plan delivers it.
No code before acceptance, and no ownership-transfer code at all (ERROR-089 is the owner's decision).

### Context
ADR-044 rejected a group-wide shared secret because it "authenticates someone in the group, not a device, so a removed member keeps access
until the secret rotates". The objection is correct. So the secret never becomes the identity: it is the key to the door, and the device
key stays the thing that is authenticated, listed and removed.

### Decision (2026-10-04, design 1.2 to 1.7 as changed by plan 1.3, 2.6, 5.7 and O-11 to O-15)
1. **The secret.** Each v2 group has a secret per epoch: 32 bytes from the platform's secure random, made by the app, never typed (D3). Epochs
   start at 1 and grow by one per rotation.
2. **It is used for three things only (O-13):** asking to join; rotation, which locks out a removed member and old invites; and the optional
   beacon (GM-8b, not built unless the owner asks).
3. **The device key is the identity (GINV-2).** The roster stays a set of admin-signed member certificates (ADR-044 V1/V2; admins are the owner
   and co-owners, ADR-063). Traffic between roster members needs no proof of the secret: the gate (ADR-075) compares the live TLS key with the
   key the certificate names. This replaces design 1.5 condition 1.
4. **The invite is a trust root (GINV-3).** `flash://g/1/<base64url>` carries the group id, epoch, secret, group name, the inviter's device id
   and key fingerprint, at most three address hints and the issue time (`docs/protocol.md` "Group membership v1"). Because the group id
   already commits to the owner key (`deriveGroupId`), `checkCharter` gets a second accepted root: an invite this device accepted for exactly
   that group id. Pairing with the owner stays a root. A bundle alone never makes a device accept a group it did not ask for.
5. **Joining:**
   1. The joiner accepts the invite and pre-installs the inviter's key as a vouch **scoped to that group**, so the first dial pins nothing by
      trust-on-first-use (ripple 37).
   2. The two devices run a three-message proof bound to both live TLS key fingerprints (HMAC-SHA-256 with
      `K_auth = HKDF-SHA256(secret, "flash-gsa-v1" ‖ group id ‖ epoch)`; GINV-7).
   3. The joiner sends a signed join request, which members forward to the admins.
   4. An admin decides. Approval is an ordinary admin-signed member certificate, which existing vouching (ADR-044 V2) introduces to every
      member, old builds included.
6. **Join policy** (a signed group setting, ADR-074): `APPROVE` by default (D2), or `OPEN`. `OPEN` never auto-approves a key the group has
   tombstoned (GINV-5). A full group (20) refuses.
7. **Who may share an invite:** every member by default (O-12); a setting can restrict it to admins. It is advisory: whoever holds the link can
   pass it on.
8. **Rotation on every removal, without sealing.** The admin that signs a removal signs a rotation notice in the same transaction (GINV-4):
   group id, new and previous epoch, a commitment `SHA-256("flash-gs-commit-v1" ‖ group id ‖ epoch ‖ secret)`, the removed ids, the reason, the
   admin and a random rotation id. The notice holds no secret. The new secret moves only as a `GsSecret` frame inside a live TLS session, from
   any member that holds it to a peer that passes `allows(CHAT)` at that moment and is not named as removed in any stored notice; the receiver
   checks it against the commitment. Two concurrent rotations: the smaller rotation id wins, and the admin whose rotation lost rotates again. A
   leave does not rotate by default; "Change group code" rotates on demand.
   - **Why not sealing (design 1.6):** every member holds the secret anyway, so sealing only hides it from members that already have it. Sealing
     to each member's identity key needs key agreement, and the Android identity key is `SIGN|VERIFY` only (`docs/security.md` section 2);
     whether a Keystore key can agree keys below API 31 was not verified (`PURPOSE_AGREE_KEY` is API 31+, Flash's minSdk is 24). Sealing would
     need a second, per-device agreement key.
9. **Existing v2 groups** get a secret when an admin device on the new build opens them (O-11, GM-7). Legacy `g-` groups never do (D5).
10. **History:** a new member gets the catch-up of today (O-15, ADR-059).
11. **At rest:** the secret is stored per group and epoch in the chat database, which on Android is SQLCipher with an AndroidKeyStore-wrapped
    key (`docs/security.md` section 1). The desktop's protection is checked in GM-2; if its database is not encrypted, the secret is wrapped with
    the key that protects the desktop identity. It is excluded from backups and never logged (GINV-1).
12. **The 1:1 world is untouched (GINV-8, D4):** a peer that is only a group member never becomes a 1:1 contact, a pairing, a push-to-talk
    recipient or a 1:1 caller.
13. **GINV-1 to GINV-8** (plan 5.7) are part of this decision.
14. **Membership privacy (refinement made in SW-0).** A device that is asked to prove a group it does not hold, or an epoch it cannot verify,
    answers with a random challenge and then a plain failure, so a stranger who knows a group id cannot learn who is in it. It says "stale" only
    after a valid proof at an older epoch it still holds, or to an active roster member. No device acts on an epoch number it was not shown a
    signed notice for.

### What it does not provide (say so in the UI and docs)
- No forward secrecy. A removed member keeps what it received, and a member that has not yet heard of a removal still sends to the removed
  device (ADR-044's limit stands).
- A leaked invite admits nobody on its own under `APPROVE`; under `OPEN` it admits whoever holds it until a removal and rotation.
- File chunks and FSW1 pieces between peers that are not paired travel under TLS only: there is no pairing session key, so no `FSEC`
  envelope, and no group session key is planned.
- A lying admin can approve a key it controls, as a lying owner can vouch one under ADR-044.

### Alternatives considered
- **Keep pairing with the owner as the only root (ADR-044):** rejected by the owner.
- **The secret as the identity** (anyone who proves it is a member): rejected. It is ADR-044's objection: no roster, no removal.
- **A per-session proof for all group traffic (design 1.5):** rejected (O-13). It stops no attacker that the roster check misses, and it adds a
  way for working chat and calls to go silent.
- **A sealed `RekeyBundle` per member (design 1.6):** rejected, rule 8.
- **TLS 1.3 external PSK:** not chosen. Support in JSSE on Android and the desktop JVM was not found.
- **A short typed code with a PAKE:** rejected (D3).
- **MLS (RFC 9420) or sender keys:** out of scope; far larger work.
- **A new `GROUP` pin source (design 1.2):** not chosen. The group-scoped vouch reuses `VouchRules` and its conflict rules with no network
  change (GM-4).

### Consequences
- `checkCharter` has two roots; the refusal test "no invite and an unpaired owner" is mandatory (GM-4).
- One schema step adds `group_secret`, `group_invite` and `group_join_request` (shared with SW-6 and FA-4).
- A new text-frame prefix `FLASH_GMEM` and the `gs1` token in `caps`. Old builds ignore both.
- `PinSource.VOUCHED` is documented as "or named by an invite this device accepted for that group".
- Not device-verified: `GSEC-*`, `GSET-*` and `GMB-01`..`GMB-14` are owed.

### Revisit when
The owner decides what happens when an owner is gone (ERROR-089, "D then A"); typed codes are wanted (then a PAKE); per-sender keys or forward
secrecy are wanted; the device checks fail.

## ADR-074 - Group settings: signed settings shared by the group, and preferences that never leave the device

### Status
**PROPOSED 2026-10-04 (SW-0), awaiting the owner's acceptance.** Design section 2.1; built in GM-9.

### Decision (2026-10-04)
1. **Two scopes, never mixed.**
2. **Signed settings** (`GroupSettings`):
   - fields: group id, `version` (grows by one per change), `joinPolicy` (`APPROVE` / `OPEN`), `inviteSharers` (`ALL` / `ADMINS`), `maxMembers`
     (at most 20), `swarmServing` (on / off), `membersMayAdd` (on / off), `opId`, signer and signature over `flash-gset-v1` (v2 group canonical
     rules);
   - only an admin (owner or co-owner, ADR-063) signs them;
   - the highest valid `version` wins; on a tie, the smaller `opId`;
   - they travel as extra keys in the roster bundle, which old builds ignore (ADR-071 rule 10).
3. **Defaults when a group has no settings object:** `APPROVE`, `ALL`, 20, serving on, `membersMayAdd` off. Until GM-9, the members sheet hides
   "Add members" from devices that are not admins (it fails silently for them today).
4. **The group name is not a setting in v1.** It is part of the owner-signed charter, and a known group's charter must equal the stored one
   (bundle rule 3 in `docs/protocol.md`), so renaming needs its own decision.
5. **Device-local preferences:** serve files to this group; serve only on Wi-Fi; a battery threshold; how long to keep a finished file
   available; auto-accept size; mute. They never appear in any frame.
6. **Who reads what:** the join flow reads `joinPolicy` and `inviteSharers`; the gate reads `swarmServing` and the local serve preference
   (ADR-075 rule 4); `addMembers` reads `membersMayAdd`.
7. **A setting only ever restricts.** No setting grants what the gate refuses.

### Alternatives considered
- **Local preferences only:** rejected. A join policy that each device holds differently cannot be enforced.
- **Last writer wins by timestamp:** rejected. Clocks differ between devices; `(version, opId)` is the membership log's rule already.
- **The settings inside the charter:** rejected. The charter cannot change (rule 4).
- **One signature per field:** rejected. More bytes and no gain.

### Consequences
- One more signed object per group. A forged or older update is dropped, and two admins who change settings at once converge.
- Not device-verified: `GSET-01`..`GSET-03` are owed.

### Revisit when
The owner wants more settings (history for new members after O-15, renaming, a member limit above 20 after FO-05).

## ADR-075 - The group gate: one predicate for all v2 group traffic, read for every frame

### Status
**PROPOSED 2026-10-04 (SW-0), awaiting the owner's acceptance.** Built in GM-5, the first code phase; SW-8 depends on it.

### Decision (2026-10-04, plan 5.7)
1. **`GroupGate`** in `:core:messaging` (package `com.transfer.flash.core.messaging.group`) with `allows(groupId, peerId, kind)`,
   `isMember(groupId, deviceId)` and `changes: Flow<String>`. The kinds are `ROSTER`, `CHAT`, `CALL`, `FILE_SEND`, `FILE_RECEIVE` and
   `FILE_SERVE`.
2. **The rule for a v2 group (`g2-`).** `allows` is true only when:
   1. this device's own roster row is active;
   2. the peer's roster row is active;
   3. the peer is paired with this device, **or** the key of the peer's live TLS session equals the key its roster certificate names. How the
      certificate came to exist does not matter: the owner after pairing, an admin after a join with the secret, or a vouch;
   4. for `FILE_SERVE` only: the group's `swarmServing` and the device's "serve files to this group" are both on (both default to on).
3. **`isMember`** is rules 1 and 2, plus "the roster names a key for the peer, or it is paired" (today's `isGroupCallMember`). It needs no live
   session, and decides whom to dial and invite.
4. **Legacy groups (`g-`)** keep today's rule: paired and active (D5).
5. **What the four predicates of today become:**

   | Today | Becomes | Behaviour change |
   |---|---|---|
   | `isActiveGroupMember` (text, receipts, reads, deletes, typing, sync) | `allows(CHAT)` | None |
   | `isGroupCallPeer` | `allows(CALL)` | None |
   | `isGroupCallMember` | `isMember` | None |
   | `isActiveTrustedMember` on a v2 group (`GroupMedia` receive, `beginGroupAttachment`) | `allows(FILE_RECEIVE)` / `allows(FILE_SEND)` | **Members not paired with the sender now receive and send files** |
   | the recipient filter in `sendGroupAttachment` | `isMember` | Same as above |
   | `onBundle` | not gated by `allows` | None: a bundle is believed for its signatures, not for who relayed it |
   | the swarm's `isPeerAllowed` (SW-8) | `allows(FILE_SERVE)` to serve, `allows(FILE_RECEIVE)` to fetch | New |

6. **Per frame, never per session (GINV-6).** `allows` is read for every inbound frame and request and for every send. No cached answer outlives
   a `changes` event. On `changes`, the call layer re-checks `allows(CALL)` for each live leg of that group and drops the legs that fail, which
   closes the "a call leg already established is not re-checked after a removal" limit (ripple 46).
7. **The 1:1 world is unchanged (GINV-8):** `isTrustedPeer` keeps gating 1:1 chat, 1:1 calls, push-to-talk and pairing.

### Alternatives considered
- **Keep four predicates:** rejected. They have already drifted, and one of them requires pairing.
- **A gate in the network layer:** rejected. The network does not know groups.
- **Decide once per session:** rejected. A removal must take effect on the next frame; ERROR-088 showed what a check made at session start
  misses.
- **A separate swarm gate:** rejected. Two sources of truth for one question.

### Consequences
- Chat and calls behave as before; GM-5 first pins today's behaviour in a table test over the four predicates.
- Files change: members that are not paired with the sender send and receive them through today's push, under TLS only (ADR-073). This
  lifts `docs/security.md` section 9's "vouched members get no files" when GM-5 lands.
- Call legs are now dropped when a member is removed mid-call (new behaviour, device check `GSEC-08`).
- Not device-verified: `GMB-*` and `GSEC-08` are owed.

### Revisit when
The owner decides on ownership loss (ERROR-089); a group kind other than `g-` and `g2-` appears; device checks fail.

## ADR-076 - Group secret rotation on member removal, manual code change, and voluntary leave behavior

### Status
**DECIDED 2026-10-05 (GM-6).** Built and verified in `:core:messaging`.

### Decision
1. **Removal = tombstone + rotation in one transaction (GINV-4):**
   - When an owner or admin removes a member, it creates an authorized tombstone certificate and generates a rotation notice (`GroupRotation`) with `reason = REMOVAL` and `removedIds` containing the removed member ID in a single atomic database operation.
   - The rotation notice is signed by the admin/owner over `"flash-grot-v1"` and carries SHA-256 commitment `GroupSecretCommit.ofHex(groupId, newEpoch, newSecret)`, `adminId`, and a random 16-byte hex `rotationId`.
   - On startup, `SignedGroups.recoverUnrotatedTombstones()` checks if any tombstone authored by the local device lacks a corresponding rotation notice signed by the local device; if so, it issues a rotation covering the unrotated removals.
2. **Secret Handover (GINV-1, GINV-4, SW-0):**
   - Group secrets NEVER leave the device unencrypted, and NEVER appear in bundles, notices, tombstones, or logs.
   - A member holding a rotation notice for `newEpoch` whose current secret epoch is older sends `GsSecretRequest(groupId, localDeviceId, newEpoch)`.
   - A responder validates `groupGate.allows(groupId, peerId, GroupTraffic.CHAT)` **at that exact moment**, and verifies the requesting peer is NOT in `removedIds` of any rotation notice it holds.
   - The responder replies with `GsSecret`. The receiver verifies `GroupSecretCommit.matchesHex(commit, groupId, epoch, secret)` before storing with `source = HANDOVER`.
3. **Concurrent Admin Rotations:**
   - If two admins rotate concurrently at the same `newEpoch`, the rotation notice with the smaller `rotationId` (lexicographically) wins.
   - The losing admin re-rotates at `newEpoch + 1`, listing its removals in `removedIds`, and broadcasts the new rotation notice via `GsStale` to active group members so all admins and members converge without any removals lost.
4. **"Change group code":**
   - An explicit admin/owner action with `reason = MANUAL` that rotates the secret and advances the epoch without listing any removed IDs.
   - Prior group invite codes and join links (bound to older epochs) are immediately invalidated, while existing roster members exchange the new secret via handover without interruption.
5. **Voluntary leave behavior (Plan §7B task 7, row 42):**
   - Voluntary leave does NOT rotate group secrets by default.
   - Rationale: Voluntary departure is not an adversarial expulsion; avoiding automatic secret rotation on every ordinary leave prevents cascade broadcast storms, minimizes mobile radio and battery wake-ups, and prevents unnecessary churn in active groups.
   - If an administrator desires forward secrecy after a member's departure or suspects compromise, the administrator can trigger "Change group code" or remove the member.

### Consequences
- Removed members cannot receive new group secrets or decrypt future group swarm transfers or join via old invites.
- Prospective joiners holding expired/stale invites receive `GroupProofResult.STALE` and no rotation notice (`GsStale` is never sent to non-members).
- All 7 test cases in `GroupRotationTest` are verified green.


## ADR-077 - Persistent on-device log, manual export, restart prompt for the swarm switch (no log server)

### Decision
Android keeps Flash's own log in rotating files (`files/logs/flash-0..4.log`, 1 MB each, bounded 5 MB) through
`RotatingFileLogSink`, installed first thing in `FlashApplication.onCreate` and forwarding to logcat as before. An uncaught
exception is written to the file before the previous handler runs. Settings > Diagnostics > "Export logs" shares the files as
one text file through the existing FileProvider. Changing the swarm switch offers "Restart now" (relaunch + process end).
Lines are redacted for secret assignments, invite links and 64+ character key-like runs before they are queued.

### Context
Owner request 2026-10-06: logs must survive without an `adb logcat` capture (logcat's buffer holds minutes), and the swarm
switch is read once at engine start so it needs a restart. Only `FlashLog` lines are captured: 14 app files still call
`android.util.Log` directly and stay logcat-only until moved to `FlashLog`.

### Alternatives considered
- Log server / automatic upload: rejected for now. It sends device ids, peer ids and timing off the LAN, needs consent UI, a
  server, retention and a threat model, in an app whose promise is "no cloud". Manual export (share to the owner's own desktop)
  covers the need. Revisit if the owner runs a fleet of testers.
- Passive "test evidence" lines mapped to TEST-BACKLOG ids: not built; the file log makes them cheap to add later
  (`TESTEVIDENCE id=SWM-.. result=..`), but each needs a defined pass condition first.
- Desktop: already writes `~/.flash/desktop.log` (overwritten per launch); not changed.

### Why
Bounded size, no caller ever blocks on storage (bounded queue, newest line dropped and counted), no new dependency.

### Revisit when
A tester cannot reproduce with an export, or a crash happens in a native library (an uncaught-handler line is not written for
native crashes).


## ADR-078 - Mid-call video upgrade for 1:1 calls, by renegotiation, offered only to peers that advertise `cv1`

### Decision
A live 1:1 call that has no camera of ours on it (a voice call, or a video call joined without a camera) can add one. The
host asks for CAMERA first; `upgradeToVideo()` opens a video-only capture, adds the track to the existing connection and
the video section is negotiated again by the CALLER: the caller offers directly, the callee sends `Status` with `vu=1`
(`videoUpgrade`) and the caller offers. A call turns into a video call on the side that did not add the camera when it
sees `vu=1` (caller) or an offer with an `m=video` section on a call that had none (callee); that side starts with its own
camera off and nothing is sent until the user turns it on. Offered only to a peer whose HELLO advertised `cv1`
(`FEATURE_VIDEO_UPGRADE`), read by `CallCoordinator.peerFeatures`. The button is `FlashCallUiState.canUpgradeToVideo`.
Group calls are not upgraded.

### Context
ERROR-105 item E. Before this, `video` was fixed at invite time, the only renegotiation was an ICE restart, and webrtc-kmp
has `addTrack` and `replaceTrack` but no `addTransceiver`.

### Alternatives considered
- Always send a receive-only video section in voice calls: changes what new builds send to old peers on every call and
  there is no `addTransceiver` to do it cleanly. Rejected.
- Either side offers: two offerers on one connection is glare; the call already avoids it for setup and ICE restart (ADR-025).
  Rejected; the callee asks instead.
- No capability token, offer to everyone: an older build would be sent a video section it never answers. Rejected.
- Group voice-to-video upgrade: ADR-049 rejected per-request renegotiation, the offerer tie-break (`localDeviceId > peerId`)
  forbids a lower-id member from upgrading, and the 8-participant cap multiplies the cost. Deferred; needs its own design.

### Consequences
- Android foreground service type: `camera` is claimed only while `state.video && !state.cameraOff`. A peer turning our voice
  call into a video call arrives with our camera off, so a background flip cannot request the camera type (which throws from
  the background on Android 14+ and would drop the microphone type with it). A local tap happens in the foreground.
- Speaker routing is kept as it is: a voice call that becomes video stays on the earpiece until the user changes it.
- Known risks, measured only partly: the m-line is added after DTLS under MaxBundle through `CallSdp.tuneLocal` /
  `tuneRemote` / `enforceVp8Only`. A native two-peer test on the desktop `webrtc-java` stack passes in both directions
  (`DesktopMediaStackSmokeTest`); the Android libwebrtc stack is untested (`VUP-01`). A `vu` arriving during an ICE restart
  is serialised by `signalMutex`; if its offer could not be delivered the caller keeps it owed and retries on `Connected` and on
  signaling restored, the callee repeats `vu=1` until it has answered an offer with a video section, and the caller ignores a
  repeated `vu` while its offer awaits an answer (`VUP-04`). A failed upgrade offer is logged and the call carries on.

### Revisit when
`VUP-01`..`04` are run, or a group upgrade is asked for.

## ADR-079 - Media failures: specific end reasons, an audio-only retry, and notices instead of silent degradation

### Decision
`startMedia` / `acquireMedia` return a reason, not a Boolean. `MIC_DENIED` and `MIC_UNAVAILABLE` join the end reasons
(`ERROR` stays for SDP and transport failures). A video call whose capture fails is retried once with the microphone only
(`acquireWithCameraFallback`): success joins audio-only with `cameraOff = true` and a `FlashCallNotice`
(`CAMERA_DENIED_AUDIO_ONLY` when the host asked for audio-only after a refused grant, `CAMERA_UNAVAILABLE_AUDIO_ONLY` when
the camera would not open); failure means the microphone is the problem. `accept(audioOnly)` carries the host's choice. A camera that stops or cannot flip
is `FlashCallUiState.cameraProblem` (`FAILED`, `SWITCH_FAILED`, `UPGRADE_FAILED`), shown as a call-screen banner (owner choice:
banner driven by a state field, not a toast). Tiles under data saver or Show fewer say so (`videoOffLabel`); no router change.

### Context
ERROR-105 items A to D. Owner decisions 2026-10-06: a refused camera answers audio-only automatically (not a prompt);
camera errors are a banner.

### Alternatives considered
- Map the exception from the first failure: a missing camera and a missing microphone fail in the same `getUserMedia` call,
  so the first exception cannot say which. The retry can. Kept.
- Ask the user "join without camera?": adds a tap to a ringing call and the answer is nearly always yes. Rejected by the owner.
- Toast for camera errors: gone before it is read and invisible on the desktop. Rejected by the owner.
- Change the third_party capturer to report errors: a fork change for an event libwebrtc only reports as a stop. Rejected;
  the track's end is the signal.

### Consequences
- A JVM unit test sees either `ERROR` or `MIC_UNAVAILABLE` for the same failed `getUserMedia` depending on class-loading
  order, so tests assert "ended with a media failure" (`assertMediaCouldNotStart`).
- Desktop cannot observe a capturer stop (no hook): only toggle and flip failures show there.

### Revisit when
`CALLMEDIA-01`..`05` are run.

## ADR-080 - Ink launch splash: handwritten name, cold start only, plays to the end, can be turned off

### Decision
The launch splash on Android and on the Windows desktop app is the "Ink" design (UI-056, `docs/ui/launch-splash.md`):
- **What it shows:** the pen writes "Flash" in Hershey Script 1-stroke with a slight wobble, then draws the bolt above
  it, fills it and sends out one ripple. It follows light/dark and the dynamic accent.
- **Drawing:** done in Compose in `:ui:theme`, from letter data compiled into the module. No new dependency and no asset.
- **When it plays:**
  - Only on a **cold start**, meaning the first time this process (Android) or this application (desktop) shows a
    window. `FlashLaunchSplashGate` decides once, and the first decision wins.
  - A warm return, a recreated Activity, a window reopened from the tray, or reopening the app while the foreground
    service kept the process alive never replays it.
- **How it ends:**
  - It always **plays to the end** (about 3.45 s), and taps cannot skip it.
  - After the intro it leaves as soon as the engine is ready or has failed to start, and no later than 6 s
    (ERROR-034 ceiling).
  - Under reduced motion the finished frame shows still for 0.8 s.
- **Turning it off:** Settings → "Launch animation" (default on; DataStore / `settings.properties` key
  `launch_animation`).
- **Skipped:** for launches that must not wait (answering a call, a PTT press), and on Android when the setting read
  takes longer than 1 s.
- **Android handoff:**
  - The `core-splashscreen` system splash is held while the gate is Pending.
  - When the splash plays, the system splash fades out over 200 ms into the identical Ink ground. Otherwise it is
    removed when the engine is ready, as before.
  - `flash_splash_bg` is white by default and dark under `values-night`.

### Context
- Owner requests of 2026-10-06:
  - First, a redesign: round 1 geometric demos were rejected.
  - Then "the font of spark in ink", used as the splash, working on desktop too, "only play on a cold start", "play to
    end", and "a setting to disable it".
- The old splash (`FlashSplashScreen` over `FlashBrandAnimation`) vanished the moment the engine was ready. On a fast
  phone that would cut a 2 s writing animation off mid-word.

### Alternatives considered
- **Leave as soon as the engine is ready:** the owner ruled it out ("play to end").
- **Tap to skip:** contradicts play-to-end, and a tap could reach the app hidden underneath. Rejected; input is
  swallowed. The setting is the way out.
- **Persist "already shown" across process deaths** (once per install or per day): "cold start" is a new process.
  Showing it once per process keeps that meaning simple and testable. Rejected.
- **Lottie / AnimatedVectorDrawable / video:** a dependency or a per-platform asset that cannot follow the dynamic
  accent and does not run on desktop Compose. Rejected.
- **An outline script font with a reveal mask:** single-line fonts already are the pen path. Rejected.
- **Make the system splash follow Flash's own theme setting:** Android draws it from resources before app code runs,
  so only the system night mode can choose it. Accepted as a limitation.

### Consequences
- Every cold start with the setting on takes at least about 3.5 s to reach the app.
- On a slow device the splash already covers boot (it was up to 6 s before too).
- Call-answer and PTT launches are not delayed.
- The Hershey font licence requires an acknowledgement to ship with the letter data. It is in `NOTICE`, the glyph
  file and the generated third-party notices (`config/aboutlibraries`). Conversion to the NTIS "xxx yyy:" format is
  forbidden; we do not use it.
- `FlashBrandAnimation` is no longer the splash; it stays for the transfers loading state.

### Revisit when
`SPLASH-01`..`08` are run (in particular `SPLASH-06` on the Belfone), or the owner asks for a skip gesture.


## ADR-081 - A catch-up message can carry the swarm offer of a file; the offer is stored on the chat row (schema v11)

### Decision
A signed (v2) group file message that was announced to the swarm keeps `swarmRoot`, `swarmPieceSize` and `swarmRootSig` on its `messages` row (schema v10 -> v11, nullable). A catch-up `SyncPush` carries them, with the file name, type and size, as `GroupWireFrame.SwarmOffer`. The receiver verifies the author's announcement signature before it trusts any field, stores the file row (keyed by the message id) and announces to the swarm. The chat layer signs the announcement with the message's own `sentAt`; the origin's registration signature is only a fallback.

### Context
Any member that holds a message may relay it in catch-up, so the offer cannot live only on the author. The signature has to cover the same `sentAt` the receiver sees.

### Alternatives considered
- Keep the offer in `swarm_content`: needs the signature added there and the swarm record would then depend on chat; the swarm content row can also be cleaned up while the message stays.
- Re-announce from the author when a member reconnects: fails when the author is offline, which is the case the swarm exists for.
- Unsigned offer: lets a relaying member swap the file under the author's name.

### Why
Smallest change that works with the existing relay model; old builds ignore the new keys and behave as before (an empty bubble).

### Revisit when
The 7-day swarm retention and the catch-up TTL disagree in practice, or a second kind of attachment needs the same relay.

## ADR-082 - Group join steps: proof single-flight, verified-settings-only for members-may-add

### Decision
1. One mutual proof per (peer, group) at a time, claimed under a lock before any suspending call; later callers wait for the one in flight. The invite flow retries a failed or timed-out proof 3 times (3, 6, 9 s) while the inviter is connected.
2. In `SignedGroups.onBundle`, `membersMayAdd` is taken only from settings that verify against the owner or a known admin, and member-issued certs are verified together with the issuer's own cert in the same bundle.
3. After Join the UI shows the invite status sentence; the chat opens only when the group is already joined.

### Context
ERROR-112 / 113 / 114. The proof race broke the "one in flight per peer/group" rule (ADR-070..075 plan, GM-3) and the unsigned-settings read let a member self-authorise adding other devices.

### Alternatives considered
- Retry only on reconnect: leaves the owner waiting until the next link flap.
- Add the issuer's cert to the stored roster before verifying it: stores unverified data.
- Keep opening the chat after Join: the row does not exist until the roster bundle arrives.

### Why
Smallest change that keeps the wire format unchanged (old builds interoperate) and closes the hole.

### Revisit when
A persistent pending-join row is built, or `pendingInviteHints` is persisted across restarts.

## ADR-083 - An invite that cannot complete is a visible state; the admin is told who is unpaired

### Decision
1. A proof answered `stale` marks the invite `STALE` (M-06, secret and vouch dropped, not retried); one rejected after the retries marks it `INVALID` (M-05, retried when the peer reconnects); a timeout changes nothing. The column stays a free string, no migration.
2. The join dialog says who invited when this device knows the inviter's name; it says nothing for a stranger.
3. A join request from a device the approver is not paired with is marked as such in the members sheet, and its self-chosen name is shown as that; a paired requester is shown under the approver's own name for it.

### Context
ERROR-115. Reading the path showed an out-of-date link failing silently, and an admin approving on a name the requester picks (anyone can call itself "Mom").

### Alternatives considered
- Treat `INVALID` as final: a transient send failure would then kill a good invite.
- Show a key fingerprint to the admin: the joiner has no screen to compare it against, so it would be noise.
- Put an expiry in the link now: changes the meaning of `issuedAtMs` and is the owner's call (kept as an open decision in the handoff).

### Revisit when
An expiry or single-use rule is chosen, or a place exists where a device shows its own key code.

## ADR-084 - Pinned messages are stored on the device, several per chat, and are never sent to anyone

### Decision
A pin is a row of table `message_pins (conversationId, messageId, pinnedAt)` (Room schema v12, migration `STEP_11_12`, a new table only). It is device-local: nothing is sent to the peer or the group, the banner shows the pins of this device, and the toast says "Pinned on this device". A chat may hold several pins, newest first; a tap on the banner walks them. Deleting a conversation deletes its pins. `RealFlashChatRepository` takes the DAO as an optional constructor parameter (null means pins are not stored), so the 36 test construction sites did not change.

### Context
The first implementation was a `remember` state in the conversation screen: lost on leaving the chat, one pin only (UI roadmap 3.4, ERROR-116).

### Alternatives considered
- Pins shared with the group (a wire frame, per-member state, conflict rules): a protocol decision the owner has not made; a local pin is useful on its own and can later be promoted.
- A column on `conversations`: the full-row conversation upsert once reset the read cursor, pin and mute (ERROR-087), so a column there is the riskier place.
- Keeping the pin in memory only: honest, but it is what the review rejected.

### Why this one
Smallest persistent design with no protocol change and no risk to existing rows.

### Revisit when
The owner wants pins visible to other members (then a signed group frame and a conflict rule are needed), or a pinned message must survive its own deletion.

## ADR-085 - A file caption is not built: it needs a field in the file offer

### Decision
Staged files and the composer text are sent as separate messages (files first, then the text). The composer hint says so. No caption field is added to the transfer offer or the swarm offer until the owner decides.

### Context
UI roadmap 3.2 said captions existed; they did not (ERROR-116). An attachment row is local-only; the peer's row is built from the transfer offer, so a caption has to travel in the offer (and in the group-media and swarm-offer frames).

### Alternatives considered
- Add an optional `caption` to the offer frames (forward compatible, older peers ignore it): the likely design, but it changes `docs/protocol.md` and three frame families.
- Send the text as a message and visually attach it to the file bubble: needs a link between two messages, which is also a schema change.

### Revisit when
The owner chooses a caption design.

## ADR-086 - A swarm offer needs no pairing between sender and receiver; a whole-file push still does

### Decision
In a v2 group the chat layer treats a swarm file offer like group text: any active member the device trusts in the group (paired, or vouched with a live session key that matches its certificate) may be announced to and may announce. A whole-file push stays paired-only (ADR-044 E3). The sender keeps the swarm offer on its own row even when nobody could be announced to as a swarm, so catch-up offers the file to members that connect later. A signed message keeps its signed `sentAt` when it is within 5 minutes of the receiver's clock.

### Context
ADR-075 already lets the swarm gate admit vouched members; the chat layer's paired-only check (ADR-044) contradicted it, so in a star topology only the owner's paired peers got files (ERROR-117).

### Alternatives considered
- Allow vouched members for every group file: the transfer layer refuses an unpaired sender's bytes, so the message would sit PENDING; rejected.
- Store the signed `sentAt` in a new column and keep the clamp for display: correct for every skew, but a schema step for a rare case; revisit if skew beyond 5 minutes shows up.

### Revisit when
FO-04 (group attachment fan-out to vouched members) is taken up, or a device log shows a signed message dated more than 5 minutes ahead.

## ADR-087 - Evidence probes and an export header make every log a test record

### Decision
Flash writes a small fixed vocabulary of structured `PROBE` lines (`FlashProbe`, `core:common`) at state changes in the session and group flows, and every Android log export starts with a `session.header` and a live `snapshot.*` block (build, device, clock offset, switches, each connected peer's features and paired state, each group's roles and member trust). The vocabulary is `docs/testing/PROBES.md`. A probe carries ids (shortened), counts, enums and reason codes only, never keys, secrets, invite links, file names or message text.

### Context
The owner tests late and by usage, and wants the logs to say which backlog tests passed. ERROR-117 could not be settled from four real logs: they lacked the peers' `sw1` features, who was paired with whom, the clock offset and the type of the dropped message.

### Alternatives considered
- Log more free text: not machine-readable, and it drifts per author.
- A separate evidence database in Room: stronger retention but a schema step and a new privacy surface; deferred, the rotating log (5 x 1 MB) is enough for the first reading.
- Probe on every frame/chunk: cost on the transfer path, and the volume would evict the lines that matter from the 5 MB log. Rejected: probes are state-change only.
- Auto-writing test results from the log: a probe proves an event happened, not that the behaviour was right; the analyzer (not built) may only propose results.

### Revisit when
A real device log has been read against the vocabulary (gaps will show), or the rotating log evicts probes before the owner exports it (then give probes their own longer-lived stream).

## ADR-088 - Group creation allows up to 20 devices; a host with no share sheet gets no Share button

### Decision
1. The create-group sheet lets the user choose up to 19 peers (20 devices with this one), `GroupPolicy.MAX_MEMBERS_V2`, instead of 5 (6 devices).
2. `FlashConversationScreen.onShareText` is nullable. A null value hides the invite sheet's Share button (desktop has no system share sheet); Copy link stays.

### Context
ADR-044 V2 raised signed groups to 20, but the creation sheet still used the legacy 6, forcing a small group followed by "Add members". The repository already decides: a group above 6 is created only when every invitee reports signed-group support on a live session, otherwise it fails with "Groups of more than 6 need every member on the latest Flash version" (or names the offline invitees, ERROR-095). A default `{}` for the share callback made desktop show a button that did nothing.

### Alternatives considered
- Keep 6 in the sheet and rely on "Add members": rejected, it is the workaround the review complained about and the repository already protects the legacy path.
- Query each peer's group protocol in the sheet to cap at 6 when one is old: rejected for now, the host would have to pass per-peer protocol levels; the failure message is specific. Revisit if owners report confusion.
- Implement a desktop share (clipboard toast): rejected, Copy link already does that.

### Revisit when
A device test (`GSUI-04`) shows the refusal message is not visible enough on Android or desktop when an old-build peer is selected, or when group size 32 (ADR-056, postponed) is taken up.

## ADR-089 - Swarm rows carry the file path and the sender's per-member view; an offer prepares itself while it waits for a person

### Decision
1. A swarm `FlashTransfer` row carries `localPath` (the finished file on a receiver, the source on the sender) and `sourceUri` (sender).
2. The origin reports, per member, how much of the file that member holds, how fast that is growing and whether it has all of it (`FlashTransfer.recipients`); the file bubble shows "N of M have it" and an expandable list.
3. An OFFERED receiver fetches the manifest and sends its Summary as soon as the offer arrives; nothing that moves file data happens before Accept.

### Context
Owner report 2026-10-07 (ERROR-119): received files would not open, the sender could not tell who had the file, and the start was slow. The engine already knew each member's holding from HAVE frames; the rows did not carry it.

### Alternatives considered
- Per-member rate from what the origin itself serves: rejected, it misses pieces a member gets from other members, which is the point of the swarm.
- Auto-accept in groups: rejected, consent stays (default off).
- Pushing pieces to the first member before it asks: rejected, the pull protocol already serves a first requester at once; the delay was the pre-request handshake.
- A new wire frame for progress reports: rejected, HAVE frames already say it.

### Why
No wire change and no consent bypass (the manifest holds hashes, no file data; the Summary says "I hold nothing"). The sender's view comes from the members' own announcements, so it is true whichever device the pieces came from. Granularity is bounded by HAVE batching (about 1 s or 4 pieces).

### Revisit when
Device logs (`swarm.first_byte`, `swarm.member.*`) show the start delay is still dominated by the app and not the person's tap, or the HAVE batching makes the sender's rate too coarse on a slow link.


## ADR-090 - A signed swarm offer is kept when swarm is off here, and a catch-up carries file offers for 7 days

### Decision
1. A verified swarm offer arriving by catch-up becomes a visible file row even if this device has swarm switched off; the row says file sharing is off and nothing is fetched.
2. Catch-up rows that carry a swarm offer live `GroupPolicy.SWARM_OFFER_SYNC_TTL_MS` (7 days, equal to the swarm retention); text keeps 24 h.

### Context
Owner question 2026-10-07 (ERROR-120): swarm-off members got a blank message; members offline over a day never heard of a file still fetchable.

### Alternatives considered
- Drop the offer silently when swarm is off: rejected, a blank or missing message hides that a file exists.
- Push the whole file to swarm-off members: only works for paired peers and is already what `GroupFileSender` does for them live; not extended to catch-up.
- Raise the TTL for all messages: rejected, more catch-up traffic and storage for text with no benefit.

### Why
No wire change; the offer is signed over the row's `sentAt`, so a longer window gives no replay beyond the swarm's own 7-day expiry.

### Revisit when
Device logs show catch-up cost from the longer window, or the owner wants "adopt a kept offer when swarm is turned on".


## ADR-091 - A holder answers the first Summary listing of a root, and a catch-up reads inside its window

### Decision
1. A device that holds pieces of a root sends its Summary back the first time a peer lists that root in a Summary during a session (tracked per peer in `summaryListedRoots`), instead of when no per-peer state exists.
2. A catch-up request reads history from the start of the widest window (7 days, or the cursor if newer), in pages, and applies each row's own window while reading.

### Context
ERROR-121: late offers waited up to 98 s for a reconnect, and a new member of a group with more than 100 older messages received no catch-up.

### Alternatives considered
- Receiver-side periodic re-sending of its Summary: rejected, does not help when the holder withholds its answer, and adds traffic.
- Assume the origin holds every piece from the offer: rejected for now, it changes who the engine trusts before any frame says so; revisit if device logs still show a wait.
- Raise the 100-row limit in the DAO: rejected, the limit protects slow phones; paging with a bound keeps it.

### Why
No wire change. The reply is one frame per root per session; ordering between the swarm channel and the chat channel is not controllable, so the receiver cannot be required to announce before a peer's Summary arrives.

### Revisit when
Device logs show `swarm.first_byte sinceAcceptMs` still above a few seconds on a stable LAN, or catch-up cost on very large groups.



## ADR-095 - An organisation's server holds a delegated, scoped, expiring key; the root key stays offline

### Status
ACCEPTED as a direction by the owner on 2026-10-08 (D-E8). Nothing is built. The open items below must be answered before code. Numbers 092 to 094 are reserved for the Linux port ADRs proposed in `docs/LINUX-PORT-PLAN.md`.

### Decision
1. An organisation has one **root key** (ECDSA P-256, offline, custody per D-E2). It signs **delegation certificates** and nothing else in daily use.
2. A delegation binds `(delegate public key, scope, validFrom/To, maxDevices, serial)`. Scopes are inclusive and narrowing only (for example `enrol:member@dept=X`, `revoke:member`, `admit:group=G`, `admin:group=G`). A delegate can never grant more than it holds and can never sign a delegation unless its scope says so.
3. The organisation's **server holds a delegation, never the root**. It may enrol and revoke members and sign group membership certs inside its scope. It may **not** create or revoke an admin, sign a delegation, or change the root. Every node checks the chain root -> delegation -> device cert and refuses a cert whose scope was exceeded.
4. Adding or revoking an **admin**, issuing a delegation, or rotating the root needs the root key, or **2 of N admin signatures** (threshold). Device certs are short lived (D-E9) and renew from the server or from any node holding a fresh renewal; a revoked device fails to renew.
5. Enrolment is by a **link or QR** `flash://enroll?server=<url>&token=<single-use>&root=<root fingerprint>`; the phone pins the root fingerprint from the link and proves possession of its own identity key. **Flash ships no default server, key, token or trust anchor** (the repository is public).
6. The server never gates local chat: devices keep working on the LAN from cached certs and roster when the server is down.

### Context
An offline root key alone makes the admin a single point of failure: nobody can join or be removed while the key holder is away, the same weakness as the v2 group owner (`docs/audit/2026-10-01-chat-edge-case-audit.md`). An organisation must remove a user at any hour. The owner chose option (a) of three on 2026-10-08. This **amends H7** of `docs/ENTERPRISE-HYBRID-PLAN.md`: the hub may issue limited trust, never admin-level trust.

### Alternatives considered
- Server holds nothing and only forwards: keeps the old plan, leaves the admin-offline problem.
- Server holds the root key: simplest, but a compromised server owns the whole fleet; rejected for a military deployment.
- Shared realm secret only (E1): cannot revoke one device.

### Why
A compromise of the server is bounded by the delegation's scope, quota and expiry, and the root revokes the delegation. Public source is acceptable because authority comes from certificates, not from secrecy of the code or the app (anyone can build a client).

### Consequences
- A stolen device that never meets another node stays usable locally until it does; short cert life bounds this at the cost of locking out a unit that is out of contact longer than the lifetime.
- Needs an independent cryptographic review of the certificate chain format before code, and a threat review of the enrolment endpoint (the only unauthenticated one: token, rate limit).
- Amends ADR-044 decision 4 only if D-E1 (`REALM` trust) is accepted separately.

### Revisit when
D-E9 (cert lifetime) is answered, or the first deployment shows the lock-out window is unacceptable.


## ADR-096 - The organisation directory, departments and a web-login dashboard live on the server

### Status
ACCEPTED as a direction by the owner on 2026-10-08 (D-E10..D-E13). Nothing is built.

### Decision
1. The server stores the organisation graph: **Organisation -> Departments -> Groups**, employees, and each group's admins. Roles (org admin, department admin, group admin, member) are scopes inside delegation certificates (ADR-095).
2. **Visibility is enforced by the server on every directory query.** A group is `listed` or `hidden`; join mode is `open within scope`, `request (a group admin approves)`, or `admin adds only`. A **hidden group is admin-add only and never listed** to anyone outside it (D-E11).
3. An invite sets the employee's **scope** (departments and groups they may see, optional auto-join groups, expiry). The link carries only the server address, a single-use token and the root fingerprint; **the group list is never in the link**.
4. The organisation admin creates departments; **department admins create groups inside theirs** (D-E13).
5. Joining a group yields a **membership cert signed by a group admin or by the server's scoped key** (`admit:group=G`). The **group secret is not stored on the server**; whether org-managed groups drop the secret in favour of the signed chain is for the group-membership ADR that follows this one.
6. The **dashboard has a web login** (D-E12): password (Argon2id) plus a required second factor (TOTP), HttpOnly SameSite session cookies, rate limit with lock-out, a separate listener that is LAN/VPN only by default, **no default credentials** (a one-time setup token printed on the server console creates the first admin, then dies). **Step-up:** creating or revoking an admin, issuing a delegation or changing the root requires a signature from the admin's own enrolled device; a stolen web session cannot do these. All admin actions go to a signed, append-only audit log.
7. Devices cache a signed roster slice and keep working when the server is down (E3).

### Context
The owner wants employees to discover groups and colleagues through the server, with the organisation deciding who sees what, and a dashboard to run it. The first draft used device-key sign-in only; the owner asked for a normal web login as part of the server plan.

### Alternatives considered
- Group list inside the invite link: leaks structure to anyone holding the link; rejected.
- Open directory to every enrolled device: leaks hidden groups and the organisation graph; rejected.
- Dashboard sign-in by device challenge only: strongest, but not what the owner asked for; kept as an optional QR convenience.
- Passwords without a second factor or step-up: a phished password would let an attacker mint admins; rejected.

### Why
The server operator is the organisation, so it may know the graph; message confidentiality is separate (sealed envelopes, E4). Server-side filtering plus short-lived, scoped certs bound the damage of a stolen account; step-up keeps admin creation off the web path.

### Consequences
- A compromised server leaks the directory and can enrol within its quota; it cannot create admins or read sealed messages.
- A large new surface (web app, sessions, MFA, audit log) needs its own threat review and dependency list (AGENTS.md section 3: every dependency documented with a reason).
- The dashboard is code in the public repository; its security cannot depend on source secrecy.

### Revisit when
Hidden-group lookups or the dashboard need delegation to non-technical admins, or a single sign-on provider is wanted.


## ADR-097 - A signed history ceiling bounds what a new member can catch up, and the new member chooses inside it

### Status
ACCEPTED as a direction by the owner on 2026-10-08 (`docs/group/GROUP-SYNC-REVAMP-PLAN.md`). Nothing is built; open items O1 to O4 of that plan remain.

### Decision
1. A signed group setting `historyCeiling` (GM-9 / ADR-074 mechanism) takes `NONE | H24 | D7 | D30 | ALL`, default **D30**, changeable by **any admin** (owner decision 2026-10-08). `NONE` means no earlier messages **and no files** (history includes files).
2. A new member sees a one-time card choosing how much to catch up, clamped to the ceiling: messages (none, 24 h, 7 days, 30 days, everything allowed) and files (none or the last 7 days, each file still needs Accept).
3. `SyncRequest` carries the chosen window; **the holder serves the smaller of the request and the ceiling** and applies its own retention. Holders enforce; a member who already holds data can always leak it, and `docs/security.md` must say so.
4. A **returning** member is guaranteed the full **7 days** it missed (instead of the fixed 24 h), up to the ceiling; whether to fill the whole gap up to the ceiling is O2.
5. Catch-up uses a **contiguous watermark** instead of the newest-row cursor, and is **paged and resumable** with progress.

### Context
Today a new member silently receives text of the last 24 h and swarm file offers of the last 7 days, with no choice and no admin limit (ADR-090, ADR-091, FO-10). Suspected defects S1 (the cursor can skip older missed rows), S2 (24 h text versus 7 day offers) and S3 (one round of at most 500 rows) are to be proven by unit tests before they are fixed.

### Alternatives considered
- Keep automatic sync, no prompt: rejected by the owner (FO-10).
- Per-member-only choice with no ceiling: rejected, an admin must be able to keep older content from newcomers.
- Raise the 24 h TTL for everyone: rejected earlier (ADR-090), more traffic for no benefit.

### Why
The ceiling gives the group a privacy rule, the card gives the person control, and the holder-side clamp keeps the rule in one place. The setting is an additive signed field, so an older build ignores it and behaves as today; a mixed fleet is safe but not equal.

### Consequences
- "Any admin" needs co-admins in plain groups (owner-loss path A, undecided); inside an organisation the admin comes from ADR-095/096.
- Files only reach back as far as the swarm retention (7 days) unless that is raised (O1).
- Holders must keep 30 days of text rows (O4); cleanup must not prune earlier than the ceiling.

### Revisit when
O1 to O4 are answered, or device logs show the paged catch-up cost on large groups.


## ADR-092 - Desktop identity vault: DPAPI on Windows, a key-file vault elsewhere until a keyring provider exists

### Status
ACCEPTED for the fallback tier (Linux plan phase L0, built and unit-tested 2026-10-08, not run on a Linux host). The Secret Service provider and the passphrase option remain PROPOSED in `docs/LINUX-PORT-PLAN.md` (L1, D-L2: which D-Bus library).

### Decision
1. `IdentityKeyVault.defaultForCurrentOs(stateDir)` returns Windows DPAPI on Windows and `IdentityKeyVault.forKeyFile(<stateDir>/identity/vault.key)` on every other OS. DPAPI is never touched off Windows.
2. The key-file vault seals with AES-256-GCM under a random 256-bit master key stored in its own file, created owner-only (`0600`) on a POSIX file system, written complete to a temp file and moved into place. Tampered or foreign blobs throw; a missing key file throws and is never recreated by `unprotect`.
3. The tier is stated plainly: **same-user code can read both files**, so this is stronger than a lone copy of the blob and weaker than a keyring or a passphrase. It is not described as secure storage anywhere.
4. `jdk.crypto.mscapi` is added to the jpackage runtime modules only when the build host is Windows.

### Context
First run on Linux crashed: `PersistedFlashCrypto.persist` called `vault.protect` and `Crypt32Util` could not load (Linux plan C4, audit `TASK-CORE-SEC-1`). Owner made Linux a committed target on 2026-10-08 (D-L1). `PassThrough` would have fixed the crash by writing the key unprotected, which AGENTS.md section 19 forbids as a default.

### Alternatives considered
- `PassThrough` off Windows: rejected, plaintext key at rest.
- Master key derived from `/etc/machine-id`: rejected (world-readable, Linux plan C7).
- Wait for the Secret Service: rejected, the app would stay unusable on Linux until L1.

### Why
It removes the crash with no new dependency (JCE only) and keeps the vault seam, so the Secret Service and a passphrase vault replace it later without a format change (`PersistedFlashCrypto` version byte unchanged).

### Revisit when
L1 lands the Secret Service or passphrase vault; then the key-file vault becomes the last-resort tier and a migration reads the old blob once.


### Update 2026-10-08 (Linux plan L1): the keyring tier is built; D-L2 answered (dbus-java)

**Status of this update:** ACCEPTED for the code, unit-tested on Windows with a fake Secret Service, not run on a Linux host (`LNX-02`).

1. `IdentityKeyVault.defaultForCurrentOs` is unchanged for callers. The desktop builds the Linux vault itself (`DesktopVaults.forCurrentOs`) because the D-Bus client lives in `:desktop`, not in `:core:security`: Windows gets DPAPI, Linux gets `IdentityKeyVault.withKeyring(<Secret Service>, <stateDir>/identity/vault.key)`, anything else gets the key file.
2. **Master key sources are tiered and tagged.** Every sealed blob is `tag(1) || nonce(12) || AES-256-GCM(ciphertext+tag)`. Tag `0x01` = owner-only key file, `0x02` = Secret Service keyring. `protect` uses the first source that works; `unprotect` opens the blob from the source its tag names, and never creates a key. So a machine that gains or loses a keyring still opens what it sealed, and a blob sealed for an absent source fails with a clear message instead of a bad-key error.
3. **Library (D-L2): dbus-java 5.2.2** (`com.github.hypfvieh:dbus-java-core` + `dbus-java-transport-native-unixsocket`), MIT, needs JDK 17+ (the app runs on 21), brings `slf4j-api` (already in the build). Alternatives: JNA to libsecret (the C library may be absent, and JNA cannot do the D-Bus protocol itself), `secret-tool` child process (it needs the tool installed and puts the secret on a pipe), a hand-written D-Bus client (too much to own). Its licence text is in `config/aboutlibraries/` so `generateThirdPartyNotices` stays green (ADR-043). It is used on Linux only and is not loaded on Windows.
4. **The session algorithm is `plain`.** The 32 key bytes cross the per-user session bus unencrypted. That bus is private to the login session, and anything that can read it can also ask the keyring directly, so the encrypted `dh-ietf1024-sha256-aes128-cbc-pkcs7` mode would add code, not protection against the same-user threat. Revisit if a threat review asks for it.
5. **Every keyring failure throws** (no session bus, no service, locked and the prompt dismissed or timed out after 60 s, wrong shape). The throw moves the vault to the key file, so a headless or minimal desktop still starts. The write is read back, so a keyring that silently keeps an old value cannot make the next start unable to find the key.
6. **Security tier, stated plainly:** the keyring keeps the key out of the data folder; code running as the same user in the same login session can still ask for it. The key file is obfuscation plus `0600`. Neither is described as hardware-backed storage. A passphrase (Argon2id) vault was not built (new dependency and a UI prompt) and stays an option.
7. **Paths:** `DesktopPaths` (Linux plan C8/L1) puts the state folder at `$XDG_DATA_HOME/flash` (default `~/.local/share/flash`) on Linux only, keeps a non-empty `~/.flash` when the XDG folder is empty, and sends received files to the XDG download folder + `/Flash`. Windows and macOS keep `~/.flash` and `~/FlashReceived`. Single folder; the config/data/cache split is deferred.

**Revisit when:** `LNX-02` shows the real Secret Service flow differs (GNOME Keyring, KDE/KWallet, KeePassXC), or a threat review wants the encrypted session or a passphrase tier.


## ADR-098 - Group-call video is sent at 540p (High) or 360p (Medium, Low); "Send smaller" is always 360p

### Date
2026-10-08

### Status
ACCEPTED by the owner's instruction 2026-10-08 ("move High to 540p, Medium and Low to 360p, the option that shows when the phone is struggling should change to 360p"). Built and unit-tested; not device-verified.

### Context
The owner's Windows laptop (i5-8350U, 4 cores / 8 threads, 15 W) used 240-365 % of one core in a group call with one person connected (`logs/experiments.md` EXP-021). Flash uses software VP8 on desktop (ADR-052). Until now every tier could send up to 720p (`GroupVideoLimits.of`: `tall = 720` unless on 2.4 GHz), the camera was opened at the tier's profile capped at 720p, and "Send smaller video in groups" (ADR-053) did nothing for a single watcher (1 watcher kept 720p; 2 gave 540p; 3 or more 360p).

### Decision
- `GroupVideoLimits.sendHeightFor(tier)`: HIGH 540p, MEDIUM 360p, LOW 360p. `GroupVideoLimits.of` uses it for both `quality` (what the device asks senders for) and `maxSendHeight`. 720p is no longer the default on any tier or band.
- The camera is opened at the tier's send height (`groupCaptureProfile`), so no larger picture is captured, converted and scaled for nothing. Frame rate and bitrate ceilings are unchanged (the per-copy ceiling already follows the height: 540p 900 kbps, 360p 450 kbps).
- A struggling device (hot or CPU-bound, `CallHealthMonitor`) asks every sender for 360p on every tier (was LOW only).
- "Send smaller video in groups" (and the CPU banner action, now labelled **Send 360p**) caps every copy at 360p whatever the number of watchers (`GroupVideoLimits.SMALLER_HEIGHT`). `heightForCopies` is removed.

### Not changed (on purpose)
- **1:1 calls** (`FlashCallSession`) still use the tier's `FlashVideoProfile` (HIGH = 1080p30, MEDIUM = 540p24, LOW = 360p15). The owner measured a *group* call; whether 1:1 should follow is an open question for the owner.
- Codecs (VP8 stays, ADR-052), the CPU threshold, and the LOW-tier capacities.

### Consequences
- Pictures from High devices are 540p, visibly softer than the old 720p on a large desktop window. That is the trade the owner chose.
- Expected CPU saving is an **estimate**: encode cost scales with pixels (540p is 56 % of 720p), but encode was only about 0.5-1 of 2.4 cores; the rest (capture, preview conversion, decode, audio, rendering) does not shrink. EXP-021 owes the after-measurement (`VID540-01`).
- Mixed calls: a MEDIUM device receiving from a HIGH one asks for 360p, so the HIGH sender sends it 360p (the lowest of ask and level).

### Revisit when
`VID540-01` shows the real saving; or hardware H.264 exists on desktop (ADR-052); or the owner wants 1:1 calls to follow.


## ADR-099 - The shared inbound router reaches host behaviour only through hooks; an inbound transfer id belongs to the peer that started it

### Decision
`FlashInboundRouter` (commonMain) owns frame routing and the `ReceivePipeline` event loop for both hosts, but every behaviour that differed between the two old host copies is a **hook the host supplies**, not a copy of one host:
- `onSessionStarted(frame, peer)` runs first for every `SessionStarted` (before the already-completed and resumable-retry branches); Android registers `incomingByPeer` there.
- `onResumableRetry(frame, peer)`: desktop passes `acceptOffer` (storage admission, progress seeding, RESUME); Android runs `admitIncoming`, then `onIncomingStarted` and RESUME (a small behaviour change: Android's old inline retry skipped the storage admission, now it is refused like a fresh offer); the router default is `admitIncoming` then `acceptSession`, and RESUME is sent only when `acceptSession` returned true.
- `onTransferUntracked(transferId)` runs in a `finally` on completion, cancel and refusal.
- `incomingOwners` (transferId to peer id): control frames, re-offers and chunks from a peer that does not own the id are ignored with a WARN; ids that change under `FlashPathSanitizer.sanitize`, or that differ only by case from a live id, are refused with a cancel.
- A flush or close failure on the received file is trusted only if the whole-file SHA-256 matches; otherwise the transfer fails and the file is deleted.
- The router wraps each routed frame and each `ReceiveEvent` in `try/catch(Throwable)` (cancellation rethrown) so one throwing hook cannot end a session's receive loops.
- `autoAcceptIncoming` applies to paired peers only (AGENTS.md section 19). `FlashConfig.displayName` is an in-memory override on desktop and is never persisted. `DefaultFlashEngine.detachSwarm()` closes an attached swarm that is `AutoCloseable`; Android returns a closeable view of the `SwarmHostBinding`.

### Context
The C7.0 refactor moved ~600 lines of inbound handling out of `Flash.kt` and `DesktopEngine.kt`. The audit (ERROR-125) found that moving it had silently picked one host's variant for each branch (desktop lost its FA-2 disk-space refusal on resumed receives; Android lost tracking of resumed transfers), and that nothing tested the event branches.

### Alternatives considered
- Keep two host copies of the event loop: rejected, it is how the copies drifted.
- Make the router call host methods through a large interface: rejected for now; lambdas keep the commonMain router free of Android and desktop types, and the unit tests use plain fakes.
- Bind sender-side ACK/COMPLETE frames to the peer as well: not done, it needs a signature change in `:core:transfer` (`onInboundFrame(bytes)`); tracked as a follow-up.

### Why this choice
Behaviour that must differ per host is now visible at the construction site, and `FlashInboundRouterTest` pins each branch with a real `ReceivePipeline`.

### Revisit when
A third host appears (iOS/Linux native), or when sender-side frames get peer binding, or when the lambdas grow past about a dozen and a typed host interface becomes clearer.

## ADR-102 - Screen share in calls: replace the camera track, one presenter, a share-specific ladder

### Decision
A desktop participant shares a screen or a window by replacing the video track on every video RtpSender (no renegotiation). Presenting is stated
as Status `ss=1` + `sst=<start value: max(now, highest seen + 1)>`; the presenter also states `cam=1` so older builds show the picture. One presenter at a time: the highest
(sst, id) wins and the loser stops itself; a deliberate take-over asks first. The share has its own ladder (1080/10, 720/8, 720/5, 540/5) and a
watcher cap by performance tier (HIGH 4, MEDIUM 3, LOW 2; 2.4 GHz split 2), because the mesh costs one software encode per watcher (ADR-052).
Receivers render fit-contain and make the presenter the router's main tile. Android watches only.

### Context
The owner lifted the deferral of ADR-056's list for screen share; the investigation (docs/calling/SCREEN-SHARE-INVESTIGATION.md) recommended
replace-not-add and a bounded watcher count.

### Alternatives considered
A second video track per leg (renegotiation, old builds); wall-clock take-over ordering (clock skew); first-presenter-wins (no take-over);
reuse of ADR-098's 540p/360p (text unreadable); a periodic silence watchdog (a static screen sends no frames); a seventh dock button.

### Why
Smallest wire change that old builds survive; cost control where the cost is (encodes, not bandwidth); the same code path for 1:1 and group.

### Revisit when
EXP-024 / SHARE-04 measure CPU and legibility (replace the ladder); the first Android presenter is built; a pending MediaProjection / Wayland result
differs from the assumptions in SCREEN-SHARE-DESIGN.md; the closed-window behaviour (SHARE-10) is known.

### Amendment 2026-10-24 - the Android presenter, and a magnifier for the receivers (built, unit-tested, not device-verified)

The owner asked for the last two missing pieces: presenting from an Android phone, and reading a shared screen on a small display.
Neither changes the wire, so both are additions to this ADR rather than new ones.

1. **Android presents through the vendored fork, not through `ScreenCaptureProvider`'s own capturer.** `WebRtc.peerConnectionFactory`,
   `rootEglBase` and `applicationContext` are `internal` to `:webrtc-kmp`, so a new `AndroidScreenCapture.open(...)` lives in the fork's
   `androidMain` beside the existing `DesktopScreenCapture`, and `AndroidScreenCaptureProvider` in `:core:calling` androidMain adapts it to
   the same `ScreenCaptureProvider` the desktop implements. Reason: one seam, one ladder, one session code path; the alternative (making the
   fork's internals public) would widen its API for every consumer.
2. **The app supplies what only an app can, through a host seam.** `AndroidScreenCaptureHost` (consent via an Activity result, and the
   `mediaProjection` foreground service) is installed by `MainActivity`; `supported` is true exactly when a host is installed, so an Android
   host that never installed one (a test, a future library consumer) reports "cannot present" instead of failing at the tap. Cannot be done in
   `:core:calling` because both halves are Activity/Service work.
3. **A revoked projection is `SourceLost`, not a frozen picture.** The `MediaProjection.Callback` the fork registers is the app's, so
   `AndroidCaptureHandle.revoked` becomes `ScreenShareRun.Check.SOURCE_LOST` in the existing watchdog and the session calls
   `stopShare(ShareStopReason.SOURCE_LOST)`. Without this, a status-bar-chip stop or a locked screen is invisible once the first frame has
   arrived (the no-frame watchdog only fires before it), and the share would keep "running" with a dead track. The notice sentence became
   "The shared screen or window went away, so sharing stopped", because it no longer describes only a closed window.
4. **Zoom is a receiver-side magnifier (UI-050h), and only for a presentation.** `FlashVideoZoomMath` (pure, unit-tested) holds a scale of
   1x-5x and a pan of -1..1 per axis; `FlashCallVideoSurface` multiplies the picture it already fitted and offsets it inside the clipped box, so
   nothing is renegotiated, the presenter never learns about it, and a device that does not zoom sees what it saw before. A camera picture is
   never zoomable. Pan is a fraction rather than pixels because only the surface knows how much of the box the picture really covers (a
   letterboxed axis has none). One zoom per call screen, reset when the presentation starts, changes presenter or ends.
5. **The desktop conversion follows the zoom.** `DesktopVideoSink.outputSize` multiplies its target by the zoom (up to the frame's own size),
   because otherwise magnifying would only enlarge a tile-sized Skia image.

Consequences: `AndroidScreenCapture` is a fork modification (MODIFICATIONS.md); `:app` gained `FlashScreenCaptureService` and the
`FOREGROUND_SERVICE_MEDIA_PROJECTION` permission; a phone can now be a presenter, so `SHARE-18` is unblocked. Android still cannot present from
a **voice** call, cannot pick a single **window** (the system dialog offers the whole screen or one app), and does not track
`onCapturedContentResize` (the shipped capturer has none), so a single-app share is letterboxed inside the full-screen virtual display. All of
it is device-unverified: `SHARE-MOB-01`...`08`, `SHARE-ZOOM-01`...`06`.

## ADR-101 - Bluetooth/radio link: layers, seam and session-layer recommendation (2026-10-09) - PROPOSED

### Decision
1. The radio path is `ByteLink` (serial COM port or RFCOMM) -> `KissTncDriver` -> AX.25 UI (PID F0) -> Flash radio frame (Profile M). It is a separate stack in `:core:network` (`...network.kiss`, `...network.radio`) that does not touch `PeerTransport`-style engine code (no such type exists) or `FlashTransportType`.
2. The radio frame has its own compact AEAD (12-byte header, counter nonce, per-direction HKDF keys from the pairing session key, 64-wide replay window, per-segment AEAD), not FSEC, because FSEC's random nonce and 22-byte header leave too little of a 220-byte information field.
3. For a future Flash-to-Flash session over Bluetooth RFCOMM (phone to phone, no radio): reuse the pairing-derived FSEC-style AEAD over a minimal length-prefixed framer (`StreamFramer`, u16 length), authenticated by the pinned Flash identity. Bluetooth OS pairing alone is NOT Flash trust: it is a link-layer convenience and an unknown peer must still pass Flash's own pairing/TOFU rules.
4. Android: paired devices only (no discovery), permissions BLUETOOTH_CONNECT (+ BLUETOOTH_SCAN neverForLocation for cancelDiscovery), SPP UUID for serial radios, a Flash-specific UUID (`5f1a5c3e-9b24-4d7e-8a61-0c2f4e7b9a13`) for Flash-to-Flash.
5. The test tool uses a public test key and is launched from Gradle only.

### Context
Owner reports the VR-N76 / UV-Pro class radio carries bytes over a Bluetooth virtual COM port. The plan `docs/network/BLUETOOTH-AND-RADIO-TNC-PLAN.md` had known errors (E1, E2, E3, E7, E9, E11) now corrected in `docs/network/RADIO-WIRE-FORMAT.md`.

### Alternatives considered
- Reuse FSEC for the radio frame (rejected: budget). Reuse `core:security` internals (rejected: internal visibility, shared module).
- TLS over RFCOMM for Flash-to-Flash (rejected for now: handshake cost and two security layers; the existing AEAD session design already authenticates by identity).
- A raw stream with no framing (rejected: RFCOMM has no message boundaries).
- Add `FlashTransportType.BLUETOOTH` immediately (deferred: touches shared files; do it with the planner hook once BT-03 has a measured need).
- Discovery-based pairing in-app / Companion Device Manager (deferred).

### Consequences
Radio frames and LAN sessions are separate trust paths until an adapter derives radio keys from the real pairing key. All radio numbers (airtime, goodput, RTT) are estimates until EXP-023.

### Revisit when
BT-00 shows the radio does not behave as assumed (BLE-only, no KISS, frame limit < 236 B); or when Flash-to-Flash Bluetooth is scheduled.

## ADR-100 - Group history is bounded by a signed ceiling; catch-up is paged and resumes from a contiguous watermark

### Decision
1. A v2 group has a signed setting `historyCeiling` (NONE, H24, D7, D30, ALL; default D30) changed by any admin (owner or an `admin` certificate; one seam, `GroupAdminPolicy`). Every holder enforces it whatever a requester asks.
2. A new member chooses its window on a join card (default 30 days, never above the ceiling; "no history" means no files). A returning member asks for `min(ceiling, max(7 days, time away))`. Files are offered for 7 days.
3. Catch-up requests carry an optional window and file flag; a holder answers in 100-row pages and closes each with a `page` marker. The requester keeps a contiguous watermark per (group, holder), advanced only when a whole page was seen, and resumes from it.
4. Wire is additive: optional request keys, a new `op=page`, `setHist` only when not D30. Non-default settings sign under `flash-gset-v2`; D30 keeps the v1 bytes.

### Context
Two defects: the request cursor was the newest local row (an older missed row was never asked for again), and every holder served a fixed 24 hours (a longer absence lost its middle).

### Alternatives considered
Raise swarm retention to 30 days for files (storage cost); always sign v2 (invalidates stored signatures); per-row watermark (reintroduces the gap on a lost frame); a modal dialog or silent default for the join card.

### Consequences
Old builds ignore non-default ceilings and the new request keys (mixed-fleet limit); the ceiling is a sharing rule enforced by honest holders, not a confidentiality control; schema 13.

### Revisit when
A co-admin or enterprise delegation model is designed (change `GroupAdminPolicy`), or device tests show the 100-row page or 3-attempt fallback needs tuning.

## ADR-105 - History ceiling signed separately; setSig stays v1 (PROPOSED)
Decision: `setSig` always covers `flash-gset-v1`. A non-default ceiling adds `setHist` and `setHistSig` (statement `flash-gsethc-v1` over group,
version, opId, signer, ceiling). Stored as `D7~<sig>` in the existing column. Tie: the copy with a non-default ceiling beats a stripped copy.
Alternatives: a `flash-gset-v2` signature (rejected: blinds every older build, never released); an unsigned ceiling (rejected: any member could lower it).
Revisit when: a settings v2 with a version negotiation exists. Limitation: an old-build admin edit resets the ceiling to D30.

## ADR-106 - One holder at a time for group catch-up (PROPOSED)
Decision: `CatchUpLane` per group; holders ordered by watermark `updatedAtMs` ascending; stall 45 s; episode 3 min; per-holder contact time.
Alternatives: ask all holders (rejected: N-fold duplicate pushes); split the window across holders (rejected: needs a wire key, G8 follow-up).
Revisit when: device numbers (HARD-03) show the stall or episode values are wrong.

## ADR-103 - Publish the vendored webrtc-kmp fork under Flash's own coordinates

### Date
2026-10-09

### Decision
`third_party/webrtc-kmp` (the included build of ADR-034) is published by the same JitPack build as the other fifteen modules,
as `com.transfer.flash:webrtc-kmp`, `webrtc-kmp-android` and `webrtc-kmp-jvm`, with the library version (`flashLibraryVersion`
in `gradle.properties`). Its publish task `:webrtc-kmp:webrtc-kmp:publishToMavenLocal` is the first task of the `jitpack.yml`
install line. The catalog entry `webrtc-kmp` is declared in `settings.gradle.kts` so it carries that version.

### Context
`core-calling` and `ui-callui` `api`-depend on the fork. Their published POMs named `com.shepeliev:webrtc-kmp-android:
0.125.11-flash-1`, a coordinate that exists in no repository (the included build is substituted only inside this repository), so
no consumer of the calling modules could resolve them.

### Alternatives considered
- Publish under Flash's own coordinates [chosen]: one build, one version, JitPack rewrites the group like every other module,
  local includeBuild substitution keeps working.
- Depend on upstream `com.shepeliev:webrtc-kmp`: it has no `jvm()` target, so desktop calling would be lost (ADR-034).
- Shade the fork into `core-calling`: bloats the artifact, breaks included-build substitution, hides the licence.
- Drop the calling modules from publication: removes a shipped feature.

### Consequences
Apache-2.0 requires the licence and a notice of changes: `LICENSE` is packed into the jar/AAR and `MODIFICATIONS.md` lists the
changes. The desktop native classifier stays the consumer's choice (documented in the README). The fork version moves with the
library version; bumping `flashLibraryVersion` bumps both.

### Revisit when
Upstream gains a jvm target (drop the fork) or the fork is split into its own repository.


## ADR-107 - `:core:hub-protocol`: the one definition of the enterprise-hub wire contract

### Date
2026-10-12

### Decision
A new Kotlin Multiplatform library `:core:hub-protocol` (package root `com.transfer.flash.core.hubprotocol`, Android + JVM, explicit API,
`@FlashInternalApi`) holds everything both ends of the hub link must agree on:

- `HubContract` (paths, headers, versions, timing, size limits) and `HubErrorCodes`;
- `certs/`: `DeviceCert`, `DelegationCert`, `RevocationList` (tag `flash-revocation-v2`), `AuthCanonicalWriter`, `HubAuth` (the three signing
  tags), `HubRoles` / `HubScopes` (closed role set, one wildcard rule), `RenewalPolicy`, `EnrollmentInvite`, and the `EcdsaVerifier` seam;
- `relay/`: the `RelayFrame` sealed model and `RelayFrameCodec` ("Hub relay wire v2", ADR-109);
- `rest/`: every REST DTO (`ErrorBody`, `AuthChallengeResponse`, `AuthVerifyRequest/Response`, `EnrollRequest/Response`, `RenewRequest`, the
  directory DTOs, `HubInfo`, `StoredEnrollment`) and `HubRestCodec`;
- `HubJson`: the two `Json` configurations (frames, REST).

It depends on `:core:common` and `kotlinx-serialization-json` only: no Ktor, no coroutines, no Room, and NOT `:core:security`. Signature
checks go through the `EcdsaVerifier` fun interface, which the server implements with `java.security` (`JvmEcdsaVerifier`) and the clients
with `FlashCrypto` (`FlashCryptoEcdsaVerifier`). `:server`, `:core:security`, `:core:network` and (through them) the hosts depend on it;
`:server` never depends on a client module at runtime (the contract test uses `:core:network` as `testImplementation` only).

The old copies are deleted, not wrapped: `server/.../auth/{DeviceCert,DelegationCert,RevocationList}.kt` and `AuthCanonicalWriter` in
`CryptoSupport.kt`; `core/security/.../enterprise/{AuthCanonicalWriter,DeviceCert,DelegationCert}.kt`;
`core/network/.../relay/{RelayFrame,RelayFrameCodec}.kt` and `enterprise/EnterpriseJsonHelper.kt`; the `:ui:chat` invite parser now calls
`EnrollmentInvite.parseOrNull`.

### Context
`docs/audit/2026-10-12-server-hub-audit.md` found the server and the clients each carried their own certificate types, canonical bytes,
frame parsers and JSON readers, and that they disagreed (CLI-03 field names, CLI-02 delegation slicing, SEC-18 scope wildcard and time rules,
SEC-14 payload, CLI-17 duplicated invite parser). Two implementations of a security contract drift; the audit's own review recommended one module.

### Alternatives considered
- Put the contract in `:core:network` (rejected): `:server` would depend on a client networking module that pulls discovery, TLS and sockets,
  and the server is a standalone JVM app that must stay headless.
- Put it in `:core:engine` or `:core:messaging` (rejected): the NET-1 / ENG-1 / MSG-2 refactors were already rejected (AGENTS.md section 29);
  the engine is the wrong direction for a server to depend on.
- Make `:core:security` own it (rejected): `:core:security` carries platform keystore code and an Android target; the server would inherit it,
  and the audit review asked that the contract not depend on it. Direction used: `:core:security` depends on `:core:hub-protocol` (it must,
  because `EnterpriseTrustStore` / `EnrollmentCredentials` hold `DeviceCert`), never the reverse.
- A separate `:core:enterprise` client module (recommended by the audit review) is NOT part of this ADR; it is later client work and does
  not change this module's shape.

### Consequences
`publishToMavenLocal` for `:core:hub-protocol` is the first library publish in `jitpack.yml` (before `:core:security`). Golden vectors pin the
canonical bytes (`CertGoldenVectorTest`), and one REAL P-256 signature is verified by three independent verifiers (shared module JVM test,
client `FlashCrypto` in `:core:security` `HubSignedVectorTest`, server `java.security` in `:server` `HubSignedVectorServerTest`).

### Revisit when
A non-JVM client (iOS, Rust) needs the contract: the module is already Kotlin Multiplatform common code; add a target, or generate the
schema from `docs/protocol.md`.

## ADR-108 - `kotlinx-serialization-json` 1.9.0 as the JSON implementation for the hub contract

### Date
2026-10-12

### Decision
`:core:hub-protocol` uses the Kotlin serialization compiler plugin and `org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0`
(Apache-2.0, JetBrains). It is declared in `gradle/libs.versions.toml` (`kotlinxSerialization = "1.9.0"`) and is an `api` dependency of the
module only where a public signature exposes it. Every frame and DTO is `@Serializable` and is read or written only through `HubJson` /
`RelayFrameCodec` / `HubRestCodec`. `ignoreUnknownKeys = true` (forward compatibility), `encodeDefaults = true`, `explicitNulls = false`,
`isLenient = false`; relay frames use `coerceInputValues = true` so a newer server's unknown enum value does not drop a frame.

### Context
SEC-15 and REL-12: regex "JSON" in `AuthRoutes`, `RelayFrameRouter.parseRelayMessage`, `DirectoryRoutes` and `EnterpriseJsonHelper` took the
first match anywhere in the text (field confusion, payloads cut at the first escaped quote, certificate blocks cut at the first `}`).

### Alternatives considered
- Keep hand-rolled parsers (rejected: this is exactly SEC-15).
- Moshi or Gson (rejected: JVM-only, reflection or codegen per platform; the contract is common code).
- `ktor-serialization-kotlinx-json` (rejected for the shared module: it pulls Ktor into a module that must not have it; it still wraps this same library).
- Hand-written minimal strict parser in `:core:common` (rejected: more code to audit than adopting a maintained library; the project rule is
  "every dependency has a reason", and this one is the reason for deleting four regex parsers).

### Consequences
One new runtime dependency (about 600 KB on Android, no reflection, R8-safe through the generated serializers; `proguard-rules.pro` /
`consumer-rules.pro` are provided). The licence is in `NOTICE` and flows into `THIRD_PARTY_NOTICES.txt` from the shipped dependency graph.

### Revisit when
A schema-first approach (generated from a protobuf or JSON-schema file) is wanted for non-Kotlin clients.

## ADR-109 - "Hub relay wire v2": authenticated relay handshake, REST bearer, certificate renewal, enrolment proof of possession

### Date
2026-10-12

### Decision
1. **Relay handshake (replaces the unauthenticated query-string wire; SEC-01, SEC-02, SEC-14, CLI-10).** On accept the hub sends
   `FLASH_HUB_CHALLENGE {serverId, serverNonce, issuedAt}` (realm = upper-case hex SHA-256 of the organisation root key; nonce 32 random bytes,
   single use because it belongs to one socket). The client answers within 10 s with `FLASH_HUB_HELLO {deviceId, clientNonce, name, deviceCert,
   delegationChain, signature}`, where `signature` is ECDSA over `HubAuth.authSigningBytes(serverId, serverNonce, clientNonce, deviceId,
   certSerial)` (length-prefixed, domain tag `flash-hub-auth-v1`). The hub verifies the chain against the pinned root, revocation, the closed
   role set, the validity windows (skew at both ends) and the signature, then sends `FLASH_HUB_WELCOME {principal, serverTime, limits}`;
   otherwise `FLASH_ERROR {code, message}` with a fixed sentence and a close. Both sides time out after `HANDSHAKE_TIMEOUT_MS` = 10 s. The
   client refuses to answer a challenge whose `serverId` is not its pinned realm. No identity travels in the URL.
2. **Sender stamping.** `FLASH_RELAY` has no sender field; the hub stamps `FLASH_DELIVER.from` and `FLASH_META.from` from the authenticated
   principal. A `from` or `sender` member in a client frame is not read.
3. **Receipts.** `FLASH_RECV_ACK {msgId}` is the client's statement that it durably stored a message; it is the only thing that may delete a
   mailbox row (REL-02). `FLASH_ACK` carries `AckStatus` (`DELIVERED`, `QUEUED`, `OFFLINE_UNDELIVERABLE`, `DUPLICATE_QUEUED`, `QUOTA_EXCEEDED`,
   `REJECTED`, `ERROR`) with `to` = the recipient the send was addressed to. `FLASH_QUEUE_STATE` reports a later state of a queued message.
   `FLASH_REVOKED` and `FLASH_KICK` end a connection with a reason.
4. **REST bearer.** `GET|POST /api/v1/auth/challenge` returns `{serverId, serverNonce, issuedAt, ttlSeconds}`; `POST /api/v1/auth/verify` takes the
   same signed form as HELLO and returns a 15 minute opaque bearer token (32 random bytes, only its SHA-256 is kept by the hub) with the
   principal. Directory routes resolve the caller from `Authorization: Bearer`; the REST nonce store is separate from the relay's.
5. **Renewal.** `POST /api/v1/enroll/renew` (`RenewRequest`, tag `flash-hub-renew-v1`) is open from 24 h before `validTo` to 72 h after, and
   issues a certificate with a NEW serial and a window clamped to the delegation (SEC-18). The contract (path, DTO, signing bytes,
   `RenewalPolicy`) exists in `:core:hub-protocol`; the hub route and the client caller are later phases.
6. **Enrolment proof of possession (SEC-07 part).** `EnrollRequest.proof` is the device's signature over
   `HubAuth.enrollProofBytes(token, deviceId, subjectPublicKey, serverId)` (tag `flash-hub-enroll-v1`). The hub verifies it before consuming the
   token or a quota slot, so a token holder cannot certify a key it does not hold.
7. **Errors and limits.** Every REST error is `ErrorBody {code, message, correlationId}`; `code` is from the closed `HubErrorCodes` set and
   `message` a fixed sentence (never exception text, SEC-16). Relay frames are limited to 256 KiB (16 KiB before WELCOME), payloads to 64 KiB,
   REST bodies to 64 KiB.

### Context
The audit (SEC-01, SEC-02, SEC-14, SEC-15, CLI-10) found `/flash-relay` accepted any `deviceId` from the query string, signed bytes had no
domain tag, no audience and no length prefix, and `/auth/verify` returned a status but no credential.

### Alternatives considered
- mTLS between device and hub (rejected for now: TLS termination is not implemented on the hub, SEC-06, and the device keys are signing keys
  of a pinned certificate model, not TLS leaf keys; a challenge in the application layer works behind any proxy).
- A signed JWT bearer (rejected: needs a verification key distribution and clock trust; an opaque server-side token can be revoked by deleting it).
- Keep identity in the URL and sign the URL (rejected: replayable and logged by proxies).
- Authenticate only after the first frame (rejected: the first frame must already be bounded; the explicit challenge fixes the audience and the nonce).

### Consequences
v1 clients cannot connect to a v2 hub and vice versa: this is a breaking wire change. The hub is not yet deployed to the field, so no
compatibility shim was written. `docs/protocol.md` "Hub relay wire v2" is the specification; `RelayHandshakeContractTest` runs the real client
transport against the real server handshake.

### Revisit when
TLS termination (SEC-06) lands and channel binding of the signature to the TLS session becomes possible, or when the `resumeToken` field of
WELCOME is used for fast resume.

## ADR-110 - Revocation model: signed monotonic list with certificate, device and delegation entries

### Date
2026-10-12

### Decision
`RevocationList` (tag `flash-revocation-v2`) is signed and monotonic (`version` strictly increases). It lists revoked device-certificate
serials, revoked device ids (revokes every certificate that id ever held) and, new in v2, revoked delegation serials
(`revokedDelegationSerials`). A delegation serial on the list invalidates every device certificate issued under it, which is how a
compromised hub signing key is cut off without re-enrolling the organisation root. Rules:

- `DeviceCert.checkChain` consults the list after the signature/issuer/scope checks and before the time checks, so a revoked certificate
  reports `REVOKED` even when it is also expired.
- A list is acceptable only through `RevocationList.verifyTrusted`: signed by the ROOT (may carry anything), or by a delegate that holds the
  `revoke:member` scope and whose own delegation is valid (such a list may revoke devices but never delegations: a server may not revoke the
  authority above itself).
- `ChallengeResponseAuth` takes an ALREADY trusted list from a provider; installing, signing and persisting the list is the hub's job.
- `RelayFrameRouter` accepts a `revocationListProvider`: a connected device on the list gets `FLASH_REVOKED` and is closed on its NEXT frame (built and unit-tested). Nothing builds, signs or supplies a list in the running hub yet, and there is no active kick without a frame (Phase 2, SEC-05).

The v1 tag (`flash-revocation-v1`, no delegation set) was never produced by any shipped hub (SEC-05: the hub had no list at all), so no v1
list exists in the field and v1 is not verified.

### Context
SEC-05: revocation was never enforced (no list built, signed, stored or served; the relay compared a hard-coded serial of -1; no model for
revoking the server key itself). SEC-18 asked for one consistent time/role/scope rule on both sides.

### Alternatives considered
- Online revocation only (a database flag the hub checks): rejected, an offline organisation root and the clients' need to verify peers
  without the hub argue for a signed artifact that can be distributed over any channel.
- Certificate short lifetimes only (7 days, renewal required): kept as a complement (D-E9), not a replacement: a stolen device must be
  cut off within minutes, not days.
- Revoking a delegation by letting it expire: rejected, a compromised hub key must stop working immediately.

### Consequences
Phase 2 owns the hub side: build, root-sign, persist and serve the list (`GET /api/v1/revocations`), active kick of connected sessions,
and a revoke action in the admin UI (SEC-05, CLI-07). The client side (fetch, verify with `verifyTrusted`, honour on peer checks) is a client
phase.

### Revisit when
The list grows large enough that a delta format is needed (it is a set of numbers and ids; fine to a few thousand entries).


## ADR-112 - Hub relay: acknowledgement-driven at-least-once delivery, a bounded mailbox, server-side group fan-out, observability (2026-10-12)

Status: ACCEPTED in code 2026-10-12 (phase 2 of the hub fix effort, SERVER-B), not device-verified (`HUBB-01`..`HUBB-12`,
`docs/testing/TEST-BACKLOG.md`). Audit rows: `docs/audit/2026-10-12-server-hub-audit.md` REL-01..REL-15, SEC-02, SEC-16.
(ADR-111 is the schema migrator and identity store of the same phase, written by SERVER-A.)

### Decision
1. **Delivery is at-least-once and driven by the recipient.** A message leaves the hub only when the recipient sends `FLASH_RECV_ACK`
   after it has stored the message. Writing to a socket proves nothing (half-open sockets, Transsion/Hiber freezes), so:
   - a message handed to a live session is entered in that session's **in-flight table**; if the session ends before the RECV_ACK, the entries
     are spilled into the mailbox (REL-02);
   - a message for an offline or draining device is stored in the mailbox and **stays there until acknowledged**; on every connect the whole
     mailbox is replayed (`replay=true`), in arrival order (`seq`), in pages of `RelayPolicy.drainPageSize` (100), with a per-connection cursor;
   - the sender hears `FLASH_ACK` (`DELIVERED` = handed to the recipient's bounded queue, `QUEUED`, `DUPLICATE_QUEUED`, `QUOTA_EXCEEDED`,
     `REJECTED`, `OFFLINE_UNDELIVERABLE`) and later `FLASH_QUEUE_STATE` (`DELIVERED` on the recipient's RECV_ACK, `EXPIRED`, `DROPPED`).
   **Clients must deduplicate by `msgId` and send RECV_ACK only after a durable store.** Exactly-once is not claimed.
2. **Ordering.** A session is `draining` from connect until its mailbox is empty. While it drains, live frames go through the mailbox. The
   check "caught up?" and the live hand-off are one atomic step (`RelaySession.handOffLive` / `finishDrain`), so a live frame cannot overtake
   a stored row and a message arriving during the last page cannot be lost (no lost wake-up).
3. **The mailbox is a table with limits, not a queue object** (`mailbox_envelopes`, schema component `mailbox` v2, REL-03/08/09): `seq` =
   arrival order, `UNIQUE(origin, target, msg_id)` with `ON CONFLICT DO NOTHING` (concurrent duplicates become `DUPLICATE_QUEUED`), quotas checked
   and the row inserted in one `BEGIN IMMEDIATE` transaction (per recipient rows and bytes, per sender rows and bytes, global rows and bytes,
   payload cap, `maxMessages`), the recipient must exist in the `DeviceRegistry` (else `ERR_UNKNOWN_RECIPIENT`), the **server** clock stamps
   `created_at`/`expires_at` (client `sentAt` is clamped to +-`maxClockSkewMs` and never decides expiry), TTL from `ServerConfig.mailboxTtlDays`,
   `idx_mailbox_expires` for the sweeper, `auto_vacuum=INCREMENTAL`, JDBC on `Dispatchers.IO`. Payloads are opaque UTF-8 text, stored as BLOB.
   `SealedEnvelope.counter` / `authTagOrSignature` are RESERVED: the hub neither stores nor checks them (replay defence is the recipient's msgId
   dedupe; the AEAD tag lives inside the opaque payload).
4. **The relay is hardened per connection and per frame** (REL-04/05/06, SEC-02): handshake deadline, frame and payload caps, a global and a
   per-IP connection cap (counted before the handshake), a token bucket per session, a bounded outbound queue with one writer coroutine per
   session (a slow consumer is closed, never waited for), an in-flight cap, heartbeat (`ping`/pong timeout), identity-safe unregister (the old
   connection's cleanup can no longer remove its replacement, REL-01), the sender is **always the authenticated device** (client-sent
   ACK/DELIVER/QUEUE_STATE/KICK/REVOKED are `ERR_PROTOCOL`), revocation is checked at the handshake (serial AND deviceId) and on every frame, and
   `kick(deviceId, reason)` closes a live connection when `RevocationService.onRevoked` fires.
5. **Group messages fan out on the server** (REL-14): `FLASH_RELAY.group` + `to` blank; the hub resolves members through `GroupMembershipView`
   (directory), sends to every member except the sender, answers one aggregate `FLASH_ACK` (`to` = group id, `delivered/queued/failed`). A
   non-member and a nonexistent group get the same `REJECTED / ERR_NOT_MEMBER` answer (no group-existence oracle).
6. **Operations:** `/health` is public and minimal (`{"status":"ok|degraded|down"}`, 503 when the database probe fails); `/health/detail` and
   `/metrics` (Prometheus text) sit behind `ManagementGuard` (bearer token, or loopback without proxy headers). Errors answer a fixed sentence plus
   a correlation id; the real cause goes to the log only. Shutdown is graceful and idempotent: new connections refused, every session gets
   `FLASH_KICK server_shutdown`, in-flight messages spill to the mailbox, the sweeper stops, the database is checkpointed and closed; a failed
   bind cleans up. The TTL sweeper counts and logs failures, vacuums incrementally and tells an online sender `QUEUE_STATE EXPIRED`.

### Alternatives considered
- **Mark delivered when the frame is written** (the old behaviour): loses a message whenever the socket was already dead. Rejected.
- **Exactly-once with a server-side per-recipient cursor acknowledged by sequence number:** needs per-device state clients do not have and a new
  wire field; the msgId dedupe the clients already need for retries is enough. Revisit if clients cannot dedupe cheaply.
- **Group fan-out on the client** (sender sends N relay frames): N times the uplink, and the hub cannot enforce membership. Rejected.
- **Redis/Kafka-style queue:** an extra moving part for a single-node hub; SQLite WAL on one file is enough at the target scale (hundreds of
  devices). Revisit with the measurements `HUBB-01`..`HUBB-04`.
- **Hub-side per-message encryption / AEAD verification:** the hub is meant to be blind to content; the tag stays inside the payload.

### Consequences
- Wire additions are backward compatible by defaults (`group` null, `Ack` counts 0): see `docs/protocol.md` "Hub relay delivery semantics".
- A reconnecting device sees redeliveries (`replay=true`) until it acknowledges; clients that do not dedupe will show duplicates.
- `DeviceRegistry.AcceptAll` is a test default: production wiring MUST pass a registry (`DatabaseDeviceRegistry` or the enrolment registry).
- Residual risk, OPEN: Ktor accumulates fragmented WebSocket messages before `maxFrameSize` applies; a malicious client can still make the hub
  buffer one oversized fragmented message (bounded by the engine's limit, to be measured). Behind a reverse proxy the per-IP cap sees the proxy
  address unless `RelayPolicy.trustForwardedFor` is set and the proxy is trusted.

### Revisit when
Measured queue depth, drain latency or database contention (`HUBB-01`..`HUBB-05`) show SQLite as the bottleneck, or clients need exactly-once.


## ADR-120 - The device trusts the hub only through the pinned organisation key: enrolment, session, status and renewal (2026-10-13)

Status: ACCEPTED in code 2026-10-13 (phase 2 of the hub fix effort, CLIENT agent), not device-verified (`HUBC-01`..`HUBC-08`,
`docs/testing/TEST-BACKLOG.md`). Audit rows: `docs/audit/2026-10-12-server-hub-audit.md` CLI-01, CLI-07, CLI-08, CLI-09, CLI-12, CLI-13.
Wire contract: ADR-107 / ADR-109 / ADR-110 (shared with the server).

### Decision
1. **Trust is decided before anything is stored (CLI-01).** `EnterpriseEnrollmentClient.enroll` refuses an invite without a root pin
   (`INVITE_NOT_PINNED`), refuses plain `http`/`ws` unless the host passes the debug-only cleartext switch (`HubUrlPolicy`), and refuses a response whose
   root key does not match the invite's pin (`WRONG_ORGANISATION`), whose certificate is for another device or key (`WRONG_DEVICE`), or whose chain does
   not verify with the shared rules of `:core:hub-protocol` (`CERTIFICATE_INVALID`). Credentials are written in **one atomic save**
   (`EnterpriseTrustStore.saveCredentials`: a single properties file replaced by move on the desktop, one `commit()` on Android). A failed save stores
   nothing (`STORAGE_FAILED`). The old "trust on first use of whoever answered" path is gone.
2. **One object owns the hub on a device: `EnterpriseHub`** (`:core:network`). It holds one shared HTTP client (closed in `shutdown`, CLI-12; the former
   per-tap client leaked a connection pool each time), the `HubSession` (bearer from the challenge/verify exchange, renewed before it ends; a 401 refreshes
   once), the directory client, the `HubPeerDirectory` standing cache, the relay client and the live `HubStatus`. Hosts create it once, call `start()` and
   `shutdown()`, and use `enroll`, `unenrol`, `retryNow`, `dismissRevokedNotice`, `relinkPreviousGroups`.
3. **The relay is connected through the session, not through a stored string (CLI-08).** `RelayTransport` surfaces a typed `RelayFailure`
   (`NETWORK`, `HANDSHAKE_TIMEOUT`, `KEEPALIVE_TIMEOUT`, `AUTH_REJECTED`, `REVOKED`, `SERVER_MISMATCH`, `CERT_EXPIRED`, `KICKED`, `UNSUPPORTED_VERSION`, ...).
   Retries use a jittered, capped backoff (so a hub restart does not receive every phone in the same second); `REVOKED`, `SERVER_MISMATCH` and `CERT_EXPIRED`
   **stop** retrying. A slow collector never blocks ping/pong: inbound deliveries are buffered in a bounded channel in front of the collector, and a full
   channel is a visible overflow (the connection restarts and the hub replays what was not acknowledged), never silent loss.
4. **Revocation is confirmed, never taken from one frame (CLI-07).** A `FLASH_REVOKED` frame only triggers `confirmRevocation()`: the root-signed
   `GET /api/v1/revocations` list must contain this device's serial or id. Only then are the credentials cleared, the linked groups remembered
   (`previousHubLinks`, same organisation only) and `HubStatus.state = REVOKED` kept until the user dismisses it or enrols again. An unconfirmed revoke keeps
   the credentials and waits for "Retry now" (a hub that lies about revocation cannot sign a device out).
5. **Renewal (CLI-13).** `renewIfDue` runs from `maintenanceOnce` when the certificate is inside its renewal window (`EnrollmentCredentials.needsRenewalAt`),
   through `POST /api/v1/enroll/renew`; the answer must carry the same root key and device key and a later `validTo`. A failing renewal shows
   `CERT_EXPIRING`, then `CERT_EXPIRED` (not retried silently for ever).
6. **Leaving is explicit and atomic (CLI-09).** `unenrol()` tells the hub (`POST /api/v1/device/unenroll`; 404 counts as already removed), keeps a
   `pendingUnenrol` notice if the hub is unreachable (retried by maintenance), and clears credentials, session and join state in one write. The groups that
   were linked are remembered for "Restore N groups" after enrolling again with the same organisation.
7. **The live state is one value (`HubStatus`, derived by `HubStatusMath`).** Precedence: revoked notice, server mismatch, expired, then relay state.
   `FlashHubStatusMath` (`:ui:chat`) turns it into the dot, one line, the banner, the detail sheet and the plain-language enrolment failures; nothing
   protocol-shaped reaches the normal UI (AGENTS.md section 22).

### Alternatives considered
- Keep trust-on-first-use and show a fingerprint to compare by eye: users do not compare. Rejected (CLI-01 is P0).
- Treat `FLASH_REVOKED` as authoritative: the hub (or a MITM that got past TLS) could sign any device out. Rejected; the root-signed list costs one GET.
- A status string stored by the relay client: not testable and mixes four causes. Rejected for the typed failure + pure derivation.

### Consequences
- `EnterpriseTrustStore` gained `previousHubLinks`, `pendingUnenrol`, `pendingJoins`, `storageError` and atomic multi-field saves; both stores and the
  in-memory test store implement them. Existing installs read their old properties unchanged (no migration).
- Hosts no longer build `EnterpriseEnrollmentClient`, `EnterpriseDirectoryClient` or `FlashRelayClient` themselves.
- Extraction note for a future `:core:enterprise` module: `EnterpriseTrustStore`/`EnrollmentCredentials` live in `:core:security`, `HubSealing` uses that
  module's internal crypto seams, and `:ui:chat` now depends on `:core:network` for `HubStatus`. See `logs/handoff.md` (CLIENT section).

### Revisit when
A device test shows the confirmation GET is blocked by the same network problem that cuts the relay (`HUBC-03`), or the owner wants the hub URL changeable
without re-enrolling.

## ADR-121 - End-to-end sealing of hub content exists, but readable content through the hub is an explicit opt-in until the hub publishes sealing keys (CLI-05) (2026-10-13)

Status: ACCEPTED in code 2026-10-13, **gated: sealing is implemented and tested, but no hub serves sealing keys yet, so in practice the opt-in path is the
one that runs.** Not device-verified (`HUBC-05`, `HUBC-06`). Audit row CLI-05 stays **PARTIAL** (see below).

### Context
Chat frames sent through the hub were plaintext to the hub and to anyone with the mailbox database. The documented design is a blind hub.

### Decision
1. **Format** (`HubSealing` in `:core:security`): envelope type `SEALED_V1`. Per message an ephemeral P-256 key, ECDH with the recipient's *sealing public
   key*, HKDF-SHA256, AES-256-GCM. The associated data binds sender id, recipient id, message id and the envelope type, so a ciphertext cannot be re-sent
   under another sender, to another recipient or under another message id (tests: tampered, other sender, other recipient).
2. **The sealing key is a separate software P-256 key per device**, bound to the device identity by an identity-key signature over
   `(deviceId, sealingPublicKey)`. Sealing to the certificate key was rejected: the Android Keystore identity key is SIGN/VERIFY only (key agreement needs
   API 31, minSdk is 24), and the desktop key would have to leave its keystore to be used for agreement. The recipient's key is accepted only if
   `HubSealingKeyPair.verifyBinding` verifies against the recipient's **certified** device key from the directory (`DirectoryHubSealing`); a hub that swaps in
   its own key cannot forge the binding (test: forged sealing key never used).
3. **Policy in `HubChatBridge.canCarry`:** the hub carries chat content for a recipient only if the relay is usable, the recipient is a directory MEMBER, and
   either a verified sealing key exists or the user turned on **"Messages through the hub"** (default OFF, stored per device, never reset by "Reset to
   defaults", disclosure dialog before it turns on: "the hub can read these messages"). With the setting OFF and no sealing key the hub path is simply not
   used and the message waits for the LAN, which is what happened before the hub existed. Inbound: a sealed envelope is always opened (sender-bound);
   inbound plaintext through the hub is stored only when the opt-in is ON, else it is dropped, acknowledged and counted (`droppedPlain`).
4. **Metadata-only traffic needs no content opt-in:** typing indicators relayed by the hub carry no text.

### What is open (for the server owner, and why CLI-05 is not FIXED)
The hub does not publish sealing keys. For sealing to be the default path the server must (a) accept `PUT /api/v1/device/sealing-key`
(bearer; body = sealing public key + identity signature), and (b) return `sealingPublicKey` and `sealingSignature` on every `MemberDto` (the optional fields
already exist in `core/hub-protocol`, see `clientAdditionsToTheContractDecodeAndStayOptional`). Until then every device has `hubSealing = null`.
The client side of (a) (publishing the key at enrolment) is not written either, on purpose: it needs the route first.

### Alternatives considered
- Plaintext by default, document it: contradicts the product promise. Rejected.
- Seal to the certificate key: not possible on the Android Keystore at minSdk 24 (above).
- Group sealing with a per-group key: needs member key distribution and removal rekeying; out of scope (see ADR-123 / CLI-16).

### Revisit when
The server publishes sealing keys: then flip the default (content opt-in becomes "also allow readable fallback") and run `HUBC-05` on two phones.

Addendum (2026-10-13, after the mutation check): the sealed payload also carries the SENDER's identity-key signature over (AAD, epk, nonce, ciphertext), format `SEALED_V1.<epk>.<nonce>.<ciphertext>.<signature>`; a receiver opens it only after the signature verifies, so a message cannot be re-sent under another sender. See `docs/protocol.md` "Hub client behaviour and sealed payloads".

## ADR-122 - Hub delivery is acknowledged, LAN is tried first, and a hub-held message is not a failed message (CLI-06, CLI-14, CLI-15) (2026-10-13)

Status: ACCEPTED in code 2026-10-13, not device-verified (`HUBC-04`, `HUBC-07`, `HUBC-08`). Mirrors ADR-112 on the receiving side.

### Decision
1. **Receive path.** `HubChatBridge.handleInbound`: duplicate (LRU of 2048 message ids) -> sender trust (a paired peer or a directory MEMBER; directory
   unavailable -> `RETRY_LATER`, no acknowledgement so the hub replays it; unknown sender -> rejected and acknowledged) -> unseal, or plaintext only under the
   opt-in -> decode (`CHAT_FRAME`, legacy `MSG_TEXT`, `GROUP_FRAME`; the legacy `GROUP_MSG` fallback that stored a group message under the envelope id is
   removed, CLI-15) -> the frame's author must equal the hub-stamped `Deliver.from` (no impersonation by a member) -> the repository **stores it durably**
   -> only then `FLASH_RECV_ACK`. `RealFlashChatRepository` is the only place that decides "stored"; the bridge never acknowledges earlier.
2. **No loss before a collector exists.** Deliveries are buffered in the relay client until the repository collects; a slow collector cannot stall the
   socket (ADR-120 item 3).
3. **Send path (LAN first, hub as fallback).** The old `raceTransports` sent on LAN and hub at once. It is replaced: a LAN attempt first; if it succeeds and
   the recipient's receipt arrives, the hub is never used; if LAN fails, the hub is used immediately; if LAN reports success but no receipt arrives within
   `HUB_FALLBACK_GRACE_MS` (2 s), the hub also receives it (the recipient dedupes by message id). Receipts, reactions, reads, deletes and typing fall back the
   same way. Group chat-level frames go through the hub only for hub-linked groups.
4. **Outbox semantics.** `FLASH_ACK` kinds: `DELIVERED` and `HELD` (queued) keep the message `SENT`; `UNDELIVERABLE`, `QUOTA`, `REFUSED`, `EXPIRED`, `DROPPED`
   fail it with a friendly sentence (`HubDeliveryText`, shown through `hubDeliveryNotes`). A message the hub accepted is **not** failed by the old 30 minute
   timer: the give-up budget is 8 days (`HUB_GIVE_UP_AFTER_MS`, just above the hub's default TTL) and the resend spacing 15 minutes (`HUB_RESEND_MS`).
5. **Sender must be a known colleague to send through the hub (`standing = MEMBER`).** Otherwise a hub failure would wrongly fail a message that a
   LAN-only peer would have received.

### Known limitations
- `hubAccepted` is in memory: after a process restart a resend gets `DUPLICATE_QUEUED` from the hub, which counts as accepted.
- Presence is not surfaced through the hub (a colleague reachable only through the hub shows no online dot).
- Group messages from a hub-only (unpaired) member are rejected by the repository's own group gate: see ADR-123.

### Revisit when
`HUBC-04` shows the 2 s grace is too long or too short on a real Wi-Fi.

## ADR-123 - Joining a department group asks the hub and says what happened; group crypto is not changed (CLI-04, CLI-16) (2026-10-13)

Status: join flow ACCEPTED in code 2026-10-13 (not device-verified, `HUBC-09`..`HUBC-11`); the CLI-16 design note is **PROPOSED** and nothing in it is built.

### Decision (CLI-04)
`joinEnterpriseGroup` calls `POST /api/v1/groups/join-request` and acts on the answer: `JOINED` creates the conversation and links it to the hub;
`PENDING` records "waiting for approval" in the trust store (`pendingJoins`) and shows a row at the top of the chat list; `REJECTED` clears it with the hub's
sentence. A pending request is polled every 60 s (`PENDING_JOIN_POLL_MS`) with the same call (the hub answers `PENDING` until decided, then `JOINED` or
`REJECTED`). Admins review requests from the group row ("N requests waiting" -> Approve / Decline, `GET /api/v1/groups/join-requests`,
`POST /api/v1/groups/join-requests/decision`). Rows show member count, "Needs approval" and a foreign department badge.

### Design note (CLI-16, PROPOSED, not built)
Members who are in a hub group but not paired with each other cannot read each other's group frames: Flash group frames are authenticated by the pairwise
session, and the group roster/vouching model (ADR-044) is pairing-based. The client therefore states the limitation in the UI
(`FlashHubStatusMath.GROUP_LIMITATION_TEXT`) instead of silently dropping. Possible fixes, none chosen: (a) vouched introductions through the hub directory
(a member's certified device key lets two members pin each other without a pairing code), (b) a per-group sender key distributed through sealed hub
messages, (c) accept hub-certified identity as sufficient for group frames. (a) fits ADR-044's vouching with the least new cryptography. **The owner decides;
write no group crypto before that** (same rule as the owner-loss audit).

### Consequences
`FlashChatRepository.joinEnterpriseGroup` now returns `FlashResult<EnterpriseJoinResult>`; the interface exposes `pendingEnterpriseJoins`,
`fetchEnterpriseJoinRequests`, `decideEnterpriseJoinRequest`.

### Revisit when
The owner picks a CLI-16 option, or a device test shows members cannot read each other in a hub-linked group (`HUBC-11`).


## ADR-111 - The organisation root key is OFFLINE: keytool, delegation lifecycle, awaiting-delegation mode, and persisted hub state (2026-10-13)

Status: ACCEPTED in code 2026-10-13 (phase 2 of the hub fix effort, SERVER-A), unit-tested, not device-verified (`HUBA-01`..`HUBA-06`, `docs/testing/TEST-BACKLOG.md`).
Audit rows: `docs/audit/2026-10-12-server-hub-audit.md` SEC-04, SEC-07, SEC-08, SEC-18 (hub part), REL-10. (Numbering: ADR-112 was written by SERVER-B first; ADR-111 was reserved for this decision.)

### Decision
1. **The organisation root private key never lives on the hub.** `server keytool init-root --out DIR` (run on an OFFLINE machine) writes `root-identity.pk8`
   (encrypted: PBKDF2-HMAC-SHA256 + AES-GCM, pass-phrase from the console or `FLASH_ROOT_PASSPHRASE`; `--no-passphrase` is explicit and loud), `root-identity.pub` and prints the
   root fingerprint (never the private key), all owner-only (0600 / owner ACL). It refuses to overwrite and never prints the private key. `keytool issue-delegation` signs a
   delegation certificate (`DelegationCert`) for the hub's PUBLIC delegate key with explicit scopes (`enrol:member`, `revoke:member`, ...), a device limit
   and a validity window (default 90 days), with a monotonic `--serial`. `keytool rotate` prints the rotation procedure (new delegation, same root); the serial is remembered next to the root key (`delegation-serial.txt`).
2. **The hub owns only a delegate key** (`<data>/server-identity.pk8` + `.pub`, owner-only), created once. A file that exists but does not parse, a public/private
   mismatch or a half-written pair is a startup error: the key is NEVER regenerated silently (that was the SEC-04 failure, it breaks every client pin).
3. **Delegation lifecycle.** `DelegationManager` loads `data/delegation.cert` (or `FLASH_DELEGATION_FILE`), verifies it against the pinned root
   (`FLASH_ROOT_FINGERPRINT`, else the fingerprint adopted at the first installation and stored in `meta`), requires it to be for THIS hub's delegate key,
   and accepts a replacement only with a strictly higher serial. A file change is picked up by the 60 s housekeeping (hot reload) or
   `POST /admin/api/v1/delegation/reload` (step-up gated); an admin may also upload one (`.../delegation/install`, step-up gated). Expiry warnings are logged and shown in
   the console at 14 and at 3 days; an expired delegation stops enrolment and renewal (never silently re-issued).
4. **Awaiting-delegation mode.** With no valid delegation the hub still starts: `/health` and the admin console work, enrolment and auth routes are not mounted (404), the relay
   refuses, and the log prints the delegate PUBLIC key plus the exact `keytool issue-delegation` command. (A first delegation
   needs a restart to activate the enrolment services; a replacement hot-reloads.)
5. **A root key found in the hub's data directory refuses the start** (`misplacedRootKey`), because an operator who copied it there defeats the model.
   `--dev-embedded-root` (needs `--allow-insecure`) keeps the old embedded root for development only and logs an error line at startup; it is the only path
   where a root key exists on the hub.
6. **State is persisted and migrated.** `storage/Migrations.kt`: per-component versioned steps in `schema_migrations(component, version)`, each step in one
   transaction, a failing step stops the hub (fail closed). Persisted: invites (secrets stored as SHA-256 only), the device-serial counter (monotonic
   across restarts), enrolled devices/identities (`IdentityStore`), the enrolment quota, the directory (`OrganizationDirectory` on SQLite, REL-10), admins,
   sessions, lockouts, TOTP replay step, revocations and the audit chain. `/admin/setup` stays closed after a restart once an admin exists.
7. **Enrolment is validated and atomic** (SEC-07): proof of possession and P-256 SPKI parse before anything is spent; deviceId format; duplicate or revoked
   id refused without burning the invite; token use, quota and serial are consumed in one transaction (an 8-thread race on a single-use token yields exactly
   one device); a renewal endpoint re-issues a certificate inside the delegation window for a device that is not revoked.

### Alternatives considered
- Keep an encrypted root on the server unlocked by an env pass-phrase: rejected, the pass-phrase sits next to the ciphertext, and the hub is the most attackable host.
- Hardware token / HSM only: not rejected, but too heavy for the first release; `keytool` keeps the file format simple so a later HSM signer can replace it.
- Auto-generating a fresh root when none exists: rejected (breaks pins, silent trust reset).

### Consequences
An operator needs a second, offline step to bring a hub into service (`HUBA-01`). The hub cannot mint a delegation for itself; losing the root key means
re-enrolling the organisation (documented in `docs/security.md`).

### Revisit when
An HSM / smart-card signer is wanted, or `keytool` is asked to produce QR delegation hand-over for hubs without file access.

## ADR-113 - Revocation is a persisted, signed, monotonic list served at `GET /api/v1/revocations`; revoking a device kills its bearer, kicks its socket and removes it from the directory (2026-10-13)

Status: ACCEPTED in code 2026-10-13, unit-tested, not device-verified (`HUBA-07`, `HUBA-14`). Audit rows: SEC-05, SEC-08 (part). Builds on ADR-110 (the list format).

### Decision
1. `RevocationService` (interface in `auth/`): `isRevoked(serial?, deviceId)`, `current()` (the latest signed list), `onRevoked(listener)`.
   `SqliteRevocationService` implements it and adds `revokeDevice`, `revokeSerial`, `unrevokeDevice`, `revokeSelf`, `installRootSigned`, `listAt`, `status`,
   `entries`. Every change is one transaction that updates the tables, bumps `version` strictly, signs the new list with the delegate key
   (`RevocationSigner`, needs the `revoke:member` scope) and stores it; `isRevoked` is two hash lookups, so the relay (SERVER-B), the bearer store and the
   directory call it on every request.
2. **By serial AND by device id.** Revoking a device revokes the id (every certificate it ever held) and the serials issued so far. An id that is revoked
   cannot re-enrol (the invite is not burned). `unrevoke` returns the device to UNENROLLED and the OLD serials stay revoked, so a stolen old certificate stays dead
   while the owner can enrol again with a fresh invite. `unenroll` (device-initiated leave) frees the id and the quota slot.
3. **A hub that cannot sign still protects.** Without the signing right the hub stores the entry and answers `isRevoked` correctly, but
   `/api/v1/revocations` reports `needsSignedList`; a root-signed list can be installed with `installRootSigned` (version must exceed the current one).
4. **Effect is immediate**, not at the next token expiry: `BearerTokenStore.resolve` re-checks `isRevoked` on every use (test
   `aBearerTokenDiesTheMomentItsDeviceIsRevokedEvenWithoutAKick`, mutation-checked), the admin route and `HubServices` call `bearerTokens.revokeDevice`,
   `directory.removeDevice` and the engine's relay `kick` through `onRevoked`.
5. `GET /api/v1/revocations` needs a bearer (any enrolled device); the list is signed so it is also verifiable by a client that got it through a peer.
6. Revoke / unrevoke from the console need a step-up confirmation (ADR-115) and are audited with actor, target, reason and published version.

### Alternatives considered
- A database flag only: rejected, clients must verify peers offline (ADR-110).
- Revoking by serial only: rejected, a device could re-enrol under the same id and the operator would chase serials.

### Revisit when
The list grows to thousands of entries (delta format), or the client needs push of the list over the relay.

## ADR-114 - TLS modes, listeners, trusted proxies and strict configuration (2026-10-13)

Status: ACCEPTED in code 2026-10-13, unit-tested (`AbuseControlsTest`, `ServerConfigTest`, `HubServicesTest`, `MainCommandsTest`); Docker image not built in this session (`HUBA-10`). Audit rows: SEC-06, SEC-09 (part), SEC-10 (part), SEC-16 (part).

### Decision
1. `FLASH_TLS_MODE` is one of `proxy` (default; the hub speaks plain HTTP behind a TLS-terminating reverse proxy on a private network), `self` (the hub terminates TLS itself,
   self-signed P-256 certificate created once under `data/tls/`, owner-only, 365 days, renewed within 30 days of expiry, SAN from the external URL; its SHA-256
   fingerprint is logged and shown in the console so clients can pin it; or a supplied PKCS12 via `FLASH_TLS_KEYSTORE` + `_PASSWORD`) or `none` (plain HTTP,
   only with `--allow-insecure`).
2. **The external URL (invite and QR links) must be `https://`** unless `FLASH_ALLOW_INSECURE=true`; the enrolment service additionally refuses to create
   a plain-http invite (`requireHttpsInvites`). The default external URL is `https://<lan-ip>:<port>`.
3. **Two listeners.** Public (`FLASH_PORT`, 8443): enrol, auth, `/api/v1`, relay, `/health`. Management (`FLASH_ADMIN_PORT`, 8444, bound to `FLASH_ADMIN_HOST`,
   default `127.0.0.1`): the admin console and API. `AdminListenerPolicy` makes `/admin` answer 404 on the public listener unless
   `FLASH_ADMIN_ON_PUBLIC_PORT=true` (single-port setups). The Dockerfile `EXPOSE`s only 8443; inside a container the management listener binds all interfaces so publish it to host loopback only (`-p 127.0.0.1:8444:8444`).
4. **Cookies.** Admin session cookie is `__Host-flash_admin_session` (Secure, HttpOnly, SameSite=Strict, Path=/, no Domain) over https and `flash_admin_session`
   (HttpOnly, SameSite=Strict, Path=/admin) only when the hub is explicitly insecure.
5. **Client address.** `X-Forwarded-For` / `-Proto` are believed only from `FLASH_TRUSTED_PROXIES` (CIDR list; malformed entries refuse the start); the
   rightmost untrusted entry wins, so a prepended forged address does nothing.
6. **Strict config.** A malformed or out-of-range number, an unknown mode, a short setup token or a root fingerprint that is not 64 hex digits is an error
   that names the variable (exit code 2), never a silent default. Dev switches (`--allow-insecure`, `--dev-embedded-root`) log loudly at startup.
7. **Setup token.** Generated into `data/setup-token.txt` (0600), reused until used, never printed to the console in production (only the path); printed only
   with `--dev-embedded-root` or when `FLASH_SETUP_TOKEN` is supplied by the operator.
8. **Docker.** Base images pinned to a release tag (digest pinning documented in the Dockerfile), non-root user (uid 10001), `HEALTHCHECK` through `server healthcheck`, `.dockerignore` excluding keys,
   keystores, `tools/.tavily_api_key`, `.git`, build output; no `EXPOSE 8444`.
9. **Abuse limits** (`RateLimiter`, `HubRateLimits`): token buckets per client address for enrol, auth challenge/verify, directory, admin login, with a
   bounded key map; bodies over 64 KiB answer 413; no regex JSON anywhere in these paths (SEC-15).

### Alternatives considered
- Always terminate TLS in the hub: rejected, most deployments already have a proxy and certificate automation.
- Admin console on the public port by default: rejected, a management surface must not be internet-reachable by accident.

### Revisit when
ACME in the hub is wanted, or `HUBA-10` shows the Docker HEALTHCHECK is unreliable on a slow disk.

## ADR-115 - Admin authentication, step-up confirmation, CSRF, audit chain and the JSON admin API (2026-10-13)

Status: ACCEPTED in code 2026-10-13, unit-tested (`AdminApiTest` 30 cases, `AbuseControlsTest`, `AdminAuthServiceTest`, `StepUpAuthTest`, `AuditLoggerTest`), mutation-checked on CSRF and step-up; the HTML console is replaced in a later phase. Not device-verified (`HUBA-11`..`HUBA-13`). Audit rows: SEC-09, SEC-10, SEC-12, SEC-13, SEC-17, REL-16.

### Decision
1. **Login.** Username + password (PBKDF2-HMAC-SHA256, 600 000 iterations, per-user salt; older 100k hashes are upgraded on login) + TOTP. The attempt counter is
   RESERVED before the password is verified (atomic, so a parallel burst cannot exceed the budget), unknown users take the same time as known ones
   (dummy hash), lockouts are persisted and keyed by user and by client address, TOTP steps are single-use (`last_totp_step`, replay refused), recovery codes
   (hashed, single-use) replace a lost authenticator, `admin-recovery --username` (console only) resets an admin and ends its sessions.
2. **Setup.** First admin is created only with the setup token (constant-time compare, one-shot, persisted so it stays closed after a restart); the server
   generates the TOTP secret, the client must confirm a code before the admin is activated.
3. **Sessions** are random 256-bit tokens, stored hashed, idle timeout 30 min / absolute 2 h, swept by housekeeping, at most 5 per admin, revocable from `/sessions`.
4. **CSRF.** Every state-changing admin API call needs the header `X-CSRF-Token` equal to the session's token AND a same-origin `Origin` / `Sec-Fetch-Site`
   (`CsrfGuard`, also checked on the legacy HTML forms with origin + SameSite).
5. **Step-up.** Dangerous actions (device revoke / unrevoke, revoke by serial, delegation install / reload, create or reset an admin, disable an admin, change a
   setting, invite for a non-member role) require a fresh confirmation signed by the ADMIN'S OWN enrolled device key: `POST /stepup/challenge` returns a
   challenge bound to (admin, action, target), the device signs `HubStepUp.proofBytes(...)` (shared in `core/hub-protocol`), `POST /stepup/verify` checks it
   against the key stored for THAT admin on the server (never one supplied by the caller), the call carries `X-Step-Up: <challengeId>`. A challenge is single-use,
   expires in 5 minutes and is refused when the device was revoked.
6. **Audit.** `AuditLogger`: hash chain, each entry signed by the delegate key and persisted; `/audit/verify` recomputes the chain; `/audit/head` and
   `/audit/export` (CSV) support off-box anchoring; failed logins, setup attempts, enrolments, revocations, key loads and delegation changes are logged.
7. **Invites** use the real `EnrollmentService` registry (the dashboard-only map and the SHA-256("") fingerprint fallback were removed, REL-16): create, bulk
   create, revoke, list with state (`ACTIVE|USED|EXPIRED|REVOKED`), `/enroll` landing page no longer reveals more than validity.
8. **JSON admin API** (`/admin/api/v1`, session cookie + CSRF, errors `{code,message,correlationId}`): setup (`status|begin|complete`), `login`, `logout`,
   `session`, `overview`, `devices` (+revoke/unrevoke), `invites` (+bulk, revoke), `revocations` (+serial), `delegation` (reload/install), `settings`,
   `stepup/challenge|verify`, `departments`, `groups` (+members), `join-requests` (+approve/reject), `admins` (+password, disable/enable, `me/password`,
   `me/recovery-codes`, `me/device`), `sessions`, `audit` (+head, verify, export). The HTML console is a thin layer to be replaced by a later phase; it is not
   hardened here on purpose (SEC-11 stays OPEN until that phase).

### Alternatives considered
- WebAuthn for step-up: attractive, deferred; the enrolled Flash device key already exists and signs the same bytes on desktop and phone.
- JWT sessions: rejected, revocation and idle timeout are simpler with server-side sessions.

### Revisit when
The new admin UI is built (it must use this API and keep CSRF), or an organisation needs more than one admin role.


## ADR-124 - The hub publishes sealing keys after verifying their binding, and client and server are tested against each other (2026-10-13)

### Decision
1. **Sealing keys on the hub.** `PUT /api/v1/device/sealing-key` (bearer, body `SealingKeyRequest {sealingPublicKey, signature}`) stores the PUBLIC half of a device's end-to-end sealing key (ADR-121). `DELETE` on the same path removes it. The hub verifies, before it stores anything: the caller is the authenticated principal (the device id is the principal's, never the body's); the key is a canonical NIST P-256 SPKI (other curves, RSA, trailing bytes, off-curve points refused: `Spki.parseP256`); the signature is the device identity key's ECDSA signature over `HubAuth.sealingKeyBindingBytes(deviceId, spkiBytes)` (tag `flash-hub-sealkey-v1`, golden vector `SEALING_BINDING_HEX` in `CertGoldenVectorTest`, asserted by the client, the hub-protocol and the server tests); the device key used is the one in the registry (certified at enrolment), never a key the request carries; the key is not one this device retired earlier (a captured old binding cannot be put back: 409 `ERR_CONFLICT`).
2. **Served** as `MemberDto.sealingPublicKey` + `sealingSignature`, only to authenticated callers in scope of the member (the same rule as `subjectPublicKey`). The client MUST verify the binding against the member's `subjectPublicKey` again; the hub's check is defence in depth, not the trust root.
3. **Stored** in the identity store (`hub_sealing_keys`, `hub_sealing_retired`, identity schema step 2, migration tested from step 1). Public material only: no private key can reach the hub (the endpoint has no field for it; a test scans the hub's files for the PKCS#8 bytes). Revoking, unenrolling or deleting a device removes the key through triggers (so every code path is covered). Publish, rotate, refuse and remove are audited with a fingerprint prefix, never the key. Rate limit 5 burst then 1 per 30 s per device; bodies over 64 KiB are refused with 413.
4. **Contract tests.** `:server` tests drive the REAL client classes (`EnterpriseHub`, `FlashRelayClient`, `KtorRelayTransport`, `HubSealing`) against the REAL `HubServices` on a temp database (`server/src/test/kotlin/com/transfer/flash/server/e2e/`). `:core:network` and `:core:security` are `testImplementation` only: no runtime dependency from the server on client modules. Test seams in production code, both documented: `HubServices.build(limits = ...)` (default unchanged) and the injected `clock` that the challenge nonce now honours (ERROR-337).
5. **Mismatches fixed** (each with the side that was wrong in `logs/errors.md`): expired invite 410 `ERR_EXPIRED` and used invite 409 `ERR_CONFLICT` (ERROR-330, server); the join decision answers `JoinResponse` (ERROR-331, server); a rejected join is shown once to the requester (ERROR-332, server); concurrent `FlashRelayClient.start()` made two sockets that kicked each other (ERROR-333, client); the mailbox answered `ERR_UNKNOWN_RECIPIENT` for every enrolled offline device (ERROR-334, server); `GET /revocations` needed a bearer a revoked device cannot have, so a revoked phone never cleared itself (ERROR-335, server: now public and rate limited); the client rejected every list the hub signs because it did not offer the delegation (ERROR-336, client).

### Alternatives considered
- Trust the hub to say which sealing key belongs to whom: rejected (ADR-121); the identity-key binding makes a swapped key detectable by the client.
- Put the sealing key in the enrolment certificate: rejected, it would force a re-enrolment to rotate a key and change the certificate wire format (ADR-109).
- Keep `GET /revocations` behind a bearer and let the client accept `FLASH_REVOKED` plus a failed login: rejected, that is exactly the "a hub that merely says revoked can sign a device out" weakness the signed list exists to close.
- Mock the hub in client tests / mock the client in server tests: rejected as the only coverage; both mocks were wrong in the same direction six times (see the errors above).

### Consequences and open points
- Revoked device ids (and serials) are readable by anyone who can reach the hub, at the unauthenticated rate limit. Owner may prefer a narrower list (serials only); the list format is signed, so a change needs a protocol revision.
- The hosts (Android, Desktop) do not yet construct a `HubSealingPort`, store a sealing key pair or call `publishSealingKey`; until they do, `hubSealing = null` and the default stays "readable content through the hub is opt-in" (ADR-121). The server half and the contract are ready and tested. **UPDATE 2026-10-13 (ADR-126): the hosts now do all of this in code (key store, publication, `DirectoryHubSealing`); not device-verified. The sentence above is kept as the state when ADR-124 was written.**
- Group messages are not sealed by this mechanism (one recipient key per message); group sealing is a separate design.

### Revisit when
The hosts publish keys (HUBE tests), or an organisation needs per-department narrowing of who may see a member's sealing key.


## ADR-125 - The hub admin console is static, dependency-free files served by the hub, and its step-up key lives in the browser (2026-10-13)

(Numbered 125 because ADR-124 was taken by the contract work the same day.)

### Decision
1. **Static console, no build step.** The console is plain ES modules, CSS and one HTML shell under `server/src/main/resources/admin-ui/` (about 45 files, 462 KB), served by `AdminConsoleWeb.kt` from the jar, talking to the existing `/admin/api/v1` JSON API. No framework, no bundler, no node at build time, no CDN, no web font, no analytics: it must work on a hub with no internet and nothing in it can change under a deployment. The old server-rendered `AdminUiHtml.kt` / `AdminDashboardRoutes.kt` are deleted (closes SEC-11).
2. **Safe by construction.** One DOM helper (`dom.js`) creates elements with `textContent`, an attribute allow-list and `addEventListener`; `style`, `on*`, `srcdoc` and unsafe `href` values throw. A strict CSP (no `unsafe-inline`) and the other headers are set on every response under `/admin`, `/enroll` and `/enroll-assets/`, errors included. Tests scan every console file for forbidden patterns, so the rule survives later edits.
3. **Step-up in the browser.** Dangerous actions are confirmed by a WebCrypto ECDSA P-256 key, `extractable: false`, kept in IndexedDB. The administrator registers it (`POST admins/me/console-key`, or during setup) with a proof over `flash-console-key-v1\n<username>\n<spki>` and a fresh authenticator code. The hub's step-up verifier accepts the signature as DER (phones) and as 64-byte P1363 `r||s` (browsers) by converting P1363 to DER (`ConsoleKeys`); the signed bytes are unchanged.
4. **TOTP QR** is drawn by the hub as one SVG path (`QrCodeGenerator.generateSvg`); the console re-draws it from an allow-listed viewBox and path instead of inserting the string, so no network markup reaches the DOM.
5. **Console additions to the API** are listed in `docs/protocol.md` "Hub administration" (console key, TOTP reset, metrics, audit order, reject reason, hub public key and session ids in DTOs, the landing page's own assets).

### Alternatives considered
- **Keep and patch the server-rendered HTML** (escape everything, add a CSP with nonces): rejected by the owner (the design is not professional) and every page would keep mixing markup, data and script in Kotlin strings.
- **SPA framework with a build step (React, Vue, Svelte, Vite):** rejected: a toolchain and hundreds of transitive packages in a security product, a build artefact to keep in step with the jar, and no need for it at this size.
- **Compose for Web / Wasm (shared with the apps):** rejected for now: multi-megabyte runtime, canvas rendering that breaks browser accessibility, text selection and zoom, and an administrator console needs those more than it needs code sharing.
- **A CDN library (htmx, Alpine, chart or table libraries):** rejected: external request (breaks air-gapped installs and the CSP), supply-chain exposure; the needed pieces (windowed table, dialogs, sparkline, QR redraw) are small.
- **Enrol the browser as an admin-role device through an invite:** rejected: it would mint a device certificate with the admin role for a browser profile, turn every browser into a directory member and mix two trust anchors; a console-only key bound to one administrator is narrower.
- **Password-only re-authentication for dangerous actions:** rejected: it protects nothing against a session thief who already typed or captured the password path; a non-extractable key does protect against a stolen cookie.
- **WebAuthn:** still attractive (see ADR-115); deferred because it needs relying-party configuration per hub address, and the non-extractable key gives the same cookie-theft protection today.

### Consequences and open points
- Step-up needs a secure context (https or localhost); plain-http hubs show this plainly.
- A cleared browser profile loses the key; re-registration needs a TOTP code.
- The console has English strings only (all text goes through `t()` and `strings/en.js`, ready for more).
- The real-browser matrix (Chrome, Firefox, Safari), screen-reader and zoom checks are owed (`HUBU-*`).

### Revisit when
An organisation asks for WebAuthn or SSO, a second language is needed, or the console grows beyond what plain modules keep readable.


## ADR-126 - Hosts own a software sealing key, publish it, pin colleagues' keys, and hold (never downgrade) on a changed key (2026-10-13)

### Decision
1. **A per-device software P-256 sealing key**, separate from the identity key, made on the first enrolment and used by `HubSealing` (ADR-121). Port: `HubSealingKeyStore` (`:core:security`, `load()` / `save()` / `clear()`); stored format `HubSealingKeyCodec` (version byte, public SPKI, private PKCS#8).
2. **Key at rest, per platform.**
   - Android: `AndroidHubSealingKeyStore`. An AES-GCM key that lives in the Android Keystore (`KeystoreSecretSealer`, alias `flash_hub_seal_wrap_v1`, not exportable) wraps the PKCS#8 bytes; the wrapped bytes are in app-private SharedPreferences `flash_hub_sealing`, written with `commit()`. The backup and data-extraction rules already exclude all shared preferences, so the key never reaches a cloud backup or a device transfer. A key that cannot be unwrapped (Keystore wiped, restored to another phone) reads as "no key" and a new one is made.
   - Desktop: `FileHubSealingKeyStore` over `<stateDir>/hub/sealing.key`, protected by the same `IdentityKeyVault` as the identity key (DPAPI on Windows, Secret Service then an owner-only 0600 key file on Linux), written atomically (temp file and move).
   - Why a software key wrapped by a hardware-backed one, not a Keystore EC key: sealing needs an ECDH agreement with an ephemeral key and a signature on the envelope with the identity key; the same code (`HubSealing`) must run on desktop where no Keystore exists. Wrapping keeps one format and one code path. (Whether the Android Keystore can do ECDH on every supported API level was not checked for this ADR; if it is later verified, an in-Keystore key may replace the wrapper without changing the wire format. Test `HUBH-04` checks the wrapper on a real device.)
3. **Lifecycle** (`HubSealingKeyManager`, driven by `EnterpriseHub`): the key is stored BEFORE it is published, and a key that cannot be stored is never published. It is published (PUT, with the binding signature over the device id and the key made by the identity key) after enrolment and after every renewal or re-enrolment (idempotent on the hub). `409` (the hub remembers this key as retired) makes a NEW key; `429` waits 35 s; offline or a 5xx backs off from 15 s to 15 min; `404/405` (a hub that predates ADR-124) and a refusal retry every 30 min. Unenrol asks the hub to forget the key (DELETE, 5 s limit, best effort) and always deletes the local key; a confirmed revocation wipes the local key without calling the hub; enrolling into a different organisation forgets the old key. Only the short public fingerprint is ever logged.
4. **Sealing in the bridge** (`HubChatBridge` + `DirectoryHubSealing`): a 1:1 message to a colleague with a verified published key is ALWAYS sealed, whatever the "Messages through the hub" switch says. A colleague without a published key gets a readable message only when the switch is ON; otherwise the message is held and the chat says "Waiting for <name> to update the app" (or, when this device cannot seal either, that the hub switch is off). There is no silent plaintext fallback.
5. **Group frames are not sealed here** (the group design is open, ADR-123). They follow the same opt-in readable rule, and a hub-linked group says so in its own words ("the hub can read this group's messages" / "group messages through the hub are off").
6. **Key-change detection** (`HubSealingPins`, pure rules in `HubSealingPinMath`): the fingerprint (SHA-256 of the SPKI) of a colleague's sealing key is pinned on first use. A different verified key for the same device id is `CHANGED`: nothing is sealed or sent to that colleague through the hub, sealed OR readable and even with the switch ON, until the user taps **Continue** in the chat (the calm inline notice also offers **Verify**, which opens the peer details). The pin and the pending change are persisted (`AndroidHubSealingPinStore`, `FileHubSealingPinStore`); a pending change keeps holding while the directory cannot be read; a failed pin write still protects the run. A message waiting for that decision is kept (`wouldHold`), not failed after the short budget.
7. **Incoming sealed messages** are opened only when the sender's signature verifies against the identity key the hub certified for that sender. A failure is dropped, counted (`droppedUnverified`, shown as "Messages not opened" in the connection details, with "Messages not accepted" for readable messages refused while the switch is off) and never shown as message content. A sender the directory cannot be asked about right now is not treated as a forgery: the delivery is kept for later (`RETRY_LATER`).

### Alternatives considered
- **Seal to the identity key.** Rejected: the identity key is also the TLS and pairing identity; using it for static-ephemeral ECDH would couple two jobs, and a sealing key can be rotated (409, unenrol) without touching pairings.
- **Auto-trust a changed key and show a banner afterwards.** Rejected: that is the exact moment a hub that swaps a key would win. The binding signature stops a hub minting a key for a device, but a device that really reinstalled and a stolen-then-re-enrolled device look the same to the sender; one explicit tap is cheap.
- **Fall back to a readable message when the key changed (opt-in ON).** Rejected: a changed key is a reason to stop, not to downgrade.
- **Block on key change with no way forward (strict TOFU).** Rejected: every reinstall would lock the chat for good; Continue is the escape hatch, Verify the careful path.
- **Seal groups with the per-member keys now.** Rejected for this phase: group membership changes, ordering and per-recipient cost are an open design (ADR-123); doing it half-way would look secure and not be.
- **Keep one wrapper-less file on Android.** Rejected: no hardware-backed protection, for no gain over the Keystore wrapper that already exists (`KeystoreSecretSealer`).
- **Back the key up.** Rejected: a backed-up private key is a copied private key. A restored phone gets a new key and every colleague sees one key-change notice.

### Consequences and open points
- A reinstall or a new phone is always a key change for every colleague who had pinned the old key (one notice each, one tap). Two phones of one person have two keys; nothing synchronises them.
- **Verify** opens the existing peer details; the notice itself shows the new and the old short codes so the two people can compare them out loud. A dedicated "compare sealing codes" screen is not built.
- Pins are local to a device and are not part of any backup. Removing a colleague from the directory does not remove the pin.
- The hub notice of a conversation is computed whenever the conversation state emits; a hub-linked group's notice can therefore be stale until the next emission after the "Messages through the hub" switch is flipped (accepted for now).
- Key approval compares the prompt's full fingerprint under the pin lock. Sealing checks and uses one directory snapshot. The relay retry budget honors the persisted pending pin when the relay is unavailable, and confirmation makes that peer's unacknowledged rows due under the drain lock (2026-11-23).
- Not built: group sealing, sealing keys for the Desktop `Rejected` handlers, a key-transparency log. The hub-delivery notes (`hubDeliveryNotes`) are still not rendered anywhere in the chat UI (pre-existing gap, now partly covered by the inline notice).
- Not device-verified: all of it. Tests `HUBH-01`..`HUBH-08`, `HUBC-05`, `HUBC-06`, `HUBE-05` in `docs/testing/TEST-BACKLOG.md`.

### Revisit when
Group sealing is designed (ADR-123), the Android Keystore is verified to do ECDH on every supported API level, a security review asks for a sealing-code comparison screen, or the owner wants the key to follow a person across devices.



## ADR-127 - Second-pass hub review: what was fixed, what is decided, and what is left to the owner (REV-01..REV-16, 2026-10-13)

### Decision
An independent adversarial review of the Phase 2 server work (agent a45d6a47517265147) rated SEC-03, SEC-04, SEC-05, SEC-09, SEC-10, SEC-11, SEC-16, REL-04, REL-11 and REL-13 PARTIAL and found new problems (P1-1..3, P2-1..12). The coordinator fixed them in `:server` and `:core:hub-protocol` (IDs `REV-01`..`REV-16`, errors `ERROR-380`..`ERROR-395`). The choices that shape the system:

1. **One client address, everywhere** (REV-01, REV-02). `ClientAddressResolver.clientKey` is the only source of "who is calling": the socket peer, or the rightmost untrusted `X-Forwarded-For` entry for a peer in `FLASH_TRUSTED_PROXIES`; IPv6 is keyed by /64. The relay's per-IP connection cap and every REST limiter use it. The old `trustForwardedFor` switch is removed. A `proxy` TLS mode with no trusted proxies is logged as a WARN, because every device would then share one proxy address.
2. **Canonical request paths** (REV-02): `RequestPathGuard` rejects ambiguous paths with 400 before the API gate and routing, and adds baseline headers to every response.
3. **Data at rest** (REV-03): `SecureFiles` sets owner-only permissions (POSIX, and ACLs on Windows) on the database, key and token files; secrets stored in the database (TOTP seeds) are sealed with AES-GCM under `data.key` (`enc1:` prefix; legacy plaintext values are sealed on start). `data.key` must be backed up **apart from** the database. Whole-database encryption is NOT done (see Proposed).
4. **Delegation can be revoked** (REV-04): `keytool revoke` (root key, offline) signs a list naming delegation serials; `POST /admin/api/v1/revocations/install` (step-up `revocation.install`) installs it; the hub installs the dropped-in list at start; a revoked delegation revokes everything it issued, including the hub's own authority to serve.
5. **A session may not outlive its certificate** (REV-05): the relay closes it with `ERR_EXPIRED` 60 s (`sessionExpirySkewMs`) after expiry; the device renews and reconnects.
6. **Join requests are not an oracle** (REV-06): a missing, hidden or out-of-scope group answers one constant sentence.
7. **Setup is not enumerable and not evictable** (REV-07): `setup/status` says only whether setup is open; `setup/begin` needs the setup token (with the same lockout) and refuses a 17th pending setup rather than evicting one.
8. **Mailbox acknowledgements name the sender** (REV-08): `RecvAck.from` (additive). Without it the OLDEST row with that message id is deleted, never all rows. A live hand-off never overwrites another origin's in-flight entry.
9. **META is silent and unscoped for direct recipients** (REV-09): the sender gets the same (no) answer whether the recipient is online, offline or unknown. Department scoping of direct META is NOT applied, because a direct `Send` between enrolled devices is not scoped either and a cross-department 1:1 chat has to work. Group META keeps its membership check. This closes P2-5 as PARTIAL by owner-visible decision, not as fixed.
10. **Password changes are rate limited** (REV-10): a separate key `pw:<user>`, reserved before the check; 429 with `Retry-After`.
11. **A signer cannot be silently replaced** (REV-11): the first signer needs a fresh authenticator code; replacing an existing one needs a recovery code (403 `ERR_SIGNER_EXISTS`); new recovery codes need step-up `recovery.regenerate`.
12. **Secrets stay out of the Docker context and the log** (REV-12, REV-13): `.dockerignore` uses `**/` patterns, a compose example binds to loopback, and a `logback.xml` plus `LogHygieneTest` keep setup tokens, TOTP seeds, passwords, session tokens and recovery codes out of the log.
13. **Step-up binds the value** (REV-14): `settings.change` signs `<key>=<value>`; a confirmation for another value is refused.
14. **Audit chain v2** (REV-15): length-prefixed canonical fields; rows written before are still verified in the old form (`chain_ver` column). Unauthenticated audit budget lowered to 20 per minute.
15. **Root trust and delegation order** (REV-16): the hub persists the highest delegation serial it ever accepted and refuses an older one after a restart; `FLASH_REQUIRE_ROOT_PIN=true` refuses the first delegation unless `FLASH_ROOT_FINGERPRINT` is set; adopting an unpinned root logs `TRUST ON FIRST USE`; `keytool issue-delegation` never reuses a serial even when its serial file is lost (it also reads the `*.cert` files next to the root key). The serial file is written BEFORE the certificate on purpose: a crash wastes a number, it never reuses one.
16. **The REST surface is checked** (docs round): `docs/protocol-routes.txt` is the list of every route the running server answers; `RouteTableContractTest` fails when code and list differ, so a new route cannot be undocumented again.

### Alternatives considered
- **Scope direct META by department.** Rejected: it would be inconsistent with unscoped direct Send and break cross-department 1:1 chat.
- **Trust `X-Forwarded-For` through a boolean.** Rejected (REV-01): a flag cannot say WHICH peer is a proxy; the allow-list can.
- **Encrypt only secrets in the database (done) vs the whole database now.** The whole-database option needs a native sqlite-jdbc-crypt driver on every deployment target; deferred, see Proposed.
- **Make the first delegation always require a pin.** Rejected as a default for now: it makes first-run provisioning harder; offered as `FLASH_REQUIRE_ROOT_PIN` and recommended for production.
- **Writing the serial file after the certificate.** Rejected: a crash between the two would reuse a serial, which is worse than skipping one.

### Proposed (awaiting the owner; nothing below is built)
- **P-1 Public `/api/v1/revocations`** exposes every revoked device id to anyone who can reach the hub (rate limited per address). Option: serve `SHA-256(serverId | deviceId)` and let a device compare its own hash. Wanted before GA; changes the client and the list format (`docs/protocol.md`).
- **P-2 The owner's phone as the step-up signer** for `delegation.install`, `admin.create`, `device.revoke` and signer replacement, so a stolen console session plus a stolen browser key is not enough.
- **P-3 Default of `FLASH_REQUIRE_ROOT_PIN`** (false today) and whether the first delegation should also need a TOTP confirmation in the console.
- **P-4 Whole-database encryption** through sqlite-jdbc-crypt (the willena driver is already preferred in `resolveDriverClass`): packaging, key hand-over and a migration of an existing database.
- **P-5 META scope** (decision 9) and **multi-device per user** remain as they are until the owner decides.
- **P-6 `core:messaging` callers** should pass `from` to `acknowledgeReceipt` (REV-08 is additive; today the client acknowledges without it, which is safe but deletes the oldest row, not the named one).

### Consequences
- Operators must back up `data.key` apart from the database, and set `FLASH_TRUSTED_PROXIES` when a proxy is used.
- An administrator who loses the console key and the authenticator device needs a recovery code to install a new key.
- Nothing here is device-verified; tests `HUBR-01`..`HUBR-08` in `docs/testing/TEST-BACKLOG.md` section 4zzzzzz.

### Revisit when
The owner answers P-1..P-6, a deployment behind a real proxy shows an address problem, or the audit chain needs a third hash version.


## ADR-127 addendum — owner answers to P-1..P-6 (2026-10-13)

Status of the "Proposed" list above. The owner answered on 2026-10-13; the answers are final until the owner reopens them.

| # | Question | Owner answer | Where it went |
|---|---|---|---|
| P-1 | Public `/api/v1/revocations` lists revoked device ids | **Leave as it is.** Hashed ids (option B) is a later improvement. | `docs/FUTURE-OPTIMIZATION.md` FO-13 |
| P-2 | Who may be the step-up signer | **Browser key only.** The phone as co-signer for delegation install, administrator creation and signer replacement (option C) is later. | FO-14 |
| P-3 | Default of `FLASH_REQUIRE_ROOT_PIN` | **Recommendation accepted:** `true` in the production Docker image (`server/Dockerfile`), `false` for a bare `installDist` / `:server:run` start. In the image, enrolment stays closed until `FLASH_ROOT_FINGERPRINT` is set; a local trial uses `-e FLASH_REQUIRE_ROOT_PIN=false`. The compose example carries a `FLASH_ROOT_FINGERPRINT` placeholder. | `server/Dockerfile`, `server/docker-compose.example.yml`, `docs/security.md` |
| P-4 | Whole-database encryption | **Not now** (implementation is long, and the owner wants to test). Sealed TOTP seeds stay. Small option (encrypt the mailbox payload column only) and the large one (sqlite-jdbc-crypt) are recorded. | FO-15 |
| P-5a | Scope direct META by department | **No: leave it unscoped.** The owner wants inter-department messaging. A department boundary on direct `Send` or `Meta` would break it, so none is added. | this ADR, protocol.md REV section |
| P-5b | Several devices per member | **Deferred.** One device per member stays. | FO-16 |
| P-6 | `core:messaging` passes `from` to the acknowledgement | **Done 2026-10-13.** `HubRelayPort.recvAck(id, from)`; `HubChatBridge` passes the sender of the message it confirms. Test `theAcknowledgementNamesTheSenderOfTheMessageItConfirms`. | `core/messaging/.../hub/` |
| (CLI-16) | Hub-only group roster and secret | **Direction A is chosen** (the hub is the only holder of a group's roster and secret; members fetch them sealed). **NOT built**: ADR-123 is still PROPOSED and A waits for group sealing; until then the current behaviour (option C) stays. | FO-17, ADR-123 |

### Known issue found while doing P-6 (NOT fixed)
`HubChatBridge` keeps a `seen` set keyed by message id only. A second sender that reuses an id already seen is treated as a duplicate and dropped (id squatting: an enrolled device that predicts or copies another device's message id can suppress that message at a receiver). The hub side already scopes acknowledgements by sender (REV-08); the client side has to key `seen` by `(from, id)`. Recorded as ERROR-396 and FIXED the same day: `seen` is keyed by `(from, id)`.

## ADR-128 — Extract the enterprise hub client into `:core:enterprise`

### Status
ACCEPTED by the owner on 2026-10-13 ("do be extract core enterprise"). The step-by-step plan for the implementer is `docs/plans/CORE-ENTERPRISE-EXTRACTION-PLAN.md`. Not started when this entry was written.

**IMPLEMENTED 2026-10-13** in the working tree by another agent following the plan; verified and committed by Claude Sonnet 5.5. Result: 35 files moved, 3 new lock files, `ModuleBoundaryTest` (3 tests). Test counts reconcile with the pre-move baseline: network jvm 443 + enterprise jvm 115 + network android 489 + enterprise android 41 = 1088 (was 1088 in `:core:network`); `:core:messaging:jvmTest` 215, `:ui:chat:jvmTest` 425 and `:server:test` 414 (411 + 3 new) pass, except `E2eRelayContractTest.aReconnectStormLeavesExactlyOneLiveSession`, which turned out to be a real race that existed before the move and is fixed in ERROR-397 (it failed 2 of 5 runs, now 5 of 5 pass; main code diff of the moved relay client is only the package line and the `withRadioLock` -> `withRelayLock` rename). `:server:installDist`, `:desktop:compileKotlinJvm`, `:app:compileDebugKotlin`, `:sample:consumer-granular:compileReleaseKotlin` compile; publish dry run produces `core-enterprise`, `-android`, `-jvm` and the jvm POM lists hub-protocol, security, common, not network. Server main has no `:core:enterprise` on its runtime classpath. `:core:network` has no own dependency on hub-protocol (it still reaches it transitively through `:core:security`, which exposes it). Not device-verified: `EXTR-01`.

### Context
The hub client (enrolment, directory, relay client, trust stores, sealing key manager, hub session) lives in `:core:network` under the packages `com.transfer.flash.core.network.enterprise` and `...network.relay`: about 3,000 of 10,000 common lines. Every consumer of the LAN mesh (and the `consumer-granular` sample, which depends on `:core:network` alone) therefore carries the enterprise client, `:core:hub-protocol` and Ktor client relay code even when it never talks to a hub. The two halves have no code dependency on each other: nothing else in `:core:network` references the enterprise or relay packages, and the moved code references `:core:network` in ONE place only (an internal `withRadioLock` helper used by `FlashRelayClient`).

### Decision
Create the KMP module `:core:enterprise` (artifact `core-enterprise`, same plugin set, `explicitApi()`, android + jvm targets as `:core:network`) and move into it the hub client code and its tests. Rename the packages to `com.transfer.flash.core.enterprise` (+ `.relay`) so one package belongs to exactly one module. `:core:network` keeps the LAN mesh, radio and discovery transports and no longer depends on `:core:hub-protocol`. `:server` main must not depend on `:core:enterprise` (only its tests do, as they drive a real client against a real hub).

### Alternatives considered
- **Keep one module** and only document the boundary. Rejected: the boundary is already clean, and a consumer who wants only LAN pays for the hub client.
- **Move only the relay client.** Rejected: enrolment and relay share the trust store, the credentials and the session state.
- **Keep the old package names.** Rejected: a split package across two modules makes `internal` and `explicitApi` rules per module harder to read and hides which module owns a class.

### Consequences
- A mechanical import rewrite in app, desktop, `core:messaging`, `ui:chat`, `core:engine` (api re-export) and server tests; a published artifact and a line in `jitpack.yml` / README.
- Do it BEFORE multi-device work (FO-16) so that work happens in the right module.
- Acceptance and verification commands are in the plan; nothing is device-verified by this move, which changes no behaviour.

### Revisit when
A second client (for example a Linux or iOS host) wants the hub client without `:core:security`, or the hub protocol gets a v3.


## ADR-129 — The hub's revocation list names devices by hash (FO-13; list v3)

### Status
ACCEPTED 2026-10-14 (the owner asked for FO-13 to be built). Unit-tested; not device-verified.

### Decision
`RevocationList` version 3 (signed tag `flash-revocation-v3`) carries `audience` (the organisation's root fingerprint, uppercase hex) and `revokedDeviceHashes` (a set of `deviceHash(audience, deviceId)` = lower-case hex of `SHA-256("flash-revoked-device-v1" | audience | deviceId)` in `AuthCanonicalWriter` form). Serials and delegation serials stay numbers. A device checks `revokesDevice(deviceId)` (it hashes its own id). The root signature still covers every field. SHA-256 is a pure-Kotlin implementation in `:core:hub-protocol` (`Sha256.kt`, tested against the JDK and the NIST vectors) because the module does no platform cryptography.

### Context
`GET /api/v1/revocations` is public so a revoked device, which cannot log in, can still see its own revocation. The v2 list printed every revoked device id. Option B of ADR-127 P-1 was parked; the owner brought it back on 2026-10-14.

### Alternatives considered
- Keep plain ids (ADR-127 P-1 as it was): rejected now that the owner asked for the privacy.
- Per-hub salted hash: rejected; the audience (root fingerprint) already separates organisations and the client knows it.
- A bloom filter or a keyed hash with a secret: rejected; the device would need the secret, or false positives would revoke strangers.

### Consequences
- Device ids are guessable (UUID-like but also operator-chosen names), so the hash hides the list from a casual reader, not from someone who already has a candidate id. Documented in `docs/security.md`.
- An **older client ignores a v3 list**: it neither crashes nor sees its own revocation by id (a serial entry still works). Hub and clients must be updated together; the hub republishes its plain list as v3 at startup (`republishPlainList()`) and `keytool revoke` writes v3.
- `RelayFrameRouter` and the REST bearer use `list.revokesDevice`; the old `revokedDeviceIds` is still read for lists a hub already holds.

### Revisit when
A client older than this change must keep working against a new hub; then the hub would have to serve both lists (a version query parameter).

---

## ADR-130 — Mailbox payloads are encrypted at rest with the hub's data key (FO-15a)

### Status
ACCEPTED 2026-10-14. Unit-tested (`SealedMailboxPayloadTest`, `MailboxQueueTest`; a mutation check killed three tests); not run against a real restart on a device or a long-lived database.

### Decision
`mailbox_envelopes.payload` is stored as `nonce(12) || ciphertext+tag` (AES-256-GCM) under the hub's existing `data.key` (`SecretBox`), with the additional authenticated data `mailbox_envelopes.payload|<len>:origin|<len>:target|<len>:msgId`. A row moved to another envelope or another database therefore does not open. Migration v3 adds `sealed INTEGER NOT NULL DEFAULT 0`; `payload_bytes` keeps the plain size so the byte quota is unchanged. At start `sealLegacyPayloads()` seals the old plain rows in batches of 200. A row that cannot be opened is logged, skipped and **not deleted**.

### Context
The payload column holds what hubs relay for offline devices (already sealed end to end for direct messages, ADR-121/126, but readable for group traffic until ADR-123 lands). A copied database file should not hand that over.

### Alternatives considered
- Whole-database encryption (SQLCipher or file-level, FO-15b): still deferred by the owner; a native dependency and a build change for every platform.
- A second key just for the mailbox: rejected; `data.key` already protects the TOTP seeds, one key to back up.
- Encrypt only on a flag: rejected; `SecretBox.None` exists for tests, a running hub always has a key.

### Consequences
- **Losing `data.key` loses the queued mailbox** (and the sealed TOTP seeds, as before). Back it up apart from the database.
- Metadata (origin, target, ids, times) stays readable in the database; only payload bytes are sealed.

### Revisit when
FO-15b (whole file), or when the mailbox must be searchable.

---

## ADR-131 — The administrator's phone co-signs the most dangerous console actions (FO-14)

### Status
ACCEPTED 2026-10-14. Server, console, hub client and phone/desktop settings dialog are built and unit-tested; the whole flow is NOT device-verified (tests `APPR-01`...`APPR-08`). No QR transport yet (the console shows six digits; the phone lists pending requests by polling).

### Decision
An administrator may bind **one approver phone** (an ACTIVE enrolled device with the admin role) to the account. Once bound, these console actions need that phone's signature as well as the browser key's: `delegation.install`, `admin.create` (also covers password and TOTP resets), `admin.signer.replace` and `approver.change`. `admin.signer.replace` is **phone only** (the browser key may be the one that was lost).

Flow: the console asks for a step-up challenge; the hub puts `approvalRequired` and a six-digit `approvalCode` (derived from challenge id and server nonce, `HubStepUp.approvalCode`) in the answer; the browser key signs as before; the console shows the digits and polls `GET /admin/api/v1/stepup/{id}`. The phone lists `GET /api/v1/approvals` (device bearer), shows the same digits, signs `HubStepUp.approvalBytes` (domain `flash-hub-approval-v1`, fields: challenge id, action, admin, target, nonce) with its device identity key and posts `POST /api/v1/approvals/{id}`. The hub verifies against the key in its registry and marks the challenge approved; `authorize` then consumes it. Binding the first phone needs a fresh authenticator code (plus the browser key's confirmation when the admin has one); replacing it needs the old phone; removing it needs a **recovery code** (the loss path).

### Context
ADR-127 P-2 option C. A stolen browser key plus a stolen session could take over the hub; REV-11 limited only signer replacement.

### Alternatives considered
- Push notification to the phone: rejected; no push dependency in the hub (FCM out of scope, FO list).
- QR only (console shows QR, phone scans): kept as a later transport; polling works on a LAN hub and with no camera.
- Two approvers or an M-of-N rule: rejected for now; one phone plus recovery codes covers loss.
- Fail open when the phone is unreachable: **rejected**. If the bound phone is revoked or no longer an admin device the hub answers `ERR_APPROVER_UNAVAILABLE` and the action does not happen; only the recovery-code removal unblocks it.

### Consequences
- The six digits protect against a request someone else raised: the person compares them before approving. They are not a secret.
- REV-11 interplay: with a phone bound and a signer present, `/me/console-key` and `/me/device` check the phone's approval FIRST, then the recovery code (a missing approval must not burn a code).
- A phone that approves a request it did not start is a social-engineering risk the UI wording warns about ("only approve a request you started yourself").
- The approval state lives in the in-memory challenge (5 minutes); a hub restart drops pending approvals, the console says "not answered in time".

### Revisit when
A QR transport, push, or a second approver is wanted; or the phone UI moves out of Settings.

---

## ADR-132 — The desktop chat database key is wrapped with the OS vault (Windows DPAPI)

### Status
ACCEPTED 2026-10-14. Unit-tested including real DPAPI on Windows (`ChatDbKeyStoreTest`, `DesktopEngineBootTest`); not tested on a profile with an existing chat history.

### Decision
`<stateDir>/chat/db-key.bin` is `0x01 || vault.protect(passphrase bytes)`, using the same vault the hub sealing key already uses (`hubSealingVault`: DPAPI on Windows, owner-only file elsewhere). A legacy plain 64-hex file is read once and rewritten protected; **the passphrase does not change**, so the database is untouched. If unprotect fails the engine throws and **never replaces the file** (a replaced key would make the history unreadable for ever); the existing `runCatching` around the database open degrades chat instead. A missing or empty file mints a new key.

### Context
The key sat in a plain file next to the database, so a copied profile or a backup opened the history.

### Consequences
- Protects against a stolen copy, another Windows user and backups. It does **not** protect against malware running as the same user (DPAPI by design).
- Moving the profile to another Windows account makes the history unreadable; it is not lost, it needs the original account.
- Linux and macOS use the vault's owner-only file path; unchanged strength there.

### Revisit when
A password or biometric unlock for desktop is wanted, or the Android key storage is audited the same way.

## ADR-133 — The Flash Hub tab replaces Transfers for enrolled devices; Transfers moves to the chat-list top bar (UI-058)

### Status
ACCEPTED as a direction by the owner 2026-10-14 (decision D1). Design DESIGNED (`docs/ui/flash-hub-tab.md`). **Nothing is built.** Plan: `docs/plans/HUB-TAB-IMPLEMENTATION-PLAN.md`.

### Decision
- The bottom bar / rail / desktop sidebar is a function of enrolment: enrolled = Chats · **Hub** · Nearby · Settings; not enrolled = Chats · Transfers · Nearby · Settings (unchanged).
- When enrolled, Transfers is a **pushed** destination opened from an icon button in the chat-list top bar (with an active-transfer indicator). The "Browse department groups" top-bar action moves into the Hub screen (Groups segment).
- The Hub screen has four segments: News (announcements), People, Departments, Groups.

### Context
The owner wants the organisation to be a first-class place (colleagues, announcements, departments) once a device joins one, without adding a fifth tab. Today the organisation lives only in Settings → Hub and a Browse sheet; `fetchEnterpriseDirectoryMembers` has no UI caller.

### Alternatives considered
Five tabs; hiding Transfers visually while keeping `TabOrder` static; a separate Announcements tab; swipeable nested tabs. All rejected (`HUB-TAB-IMPLEMENTATION-PLAN.md` §8).

### Consequences
`FlashNavigationMath` gains enrolment-aware tab functions and a stack normaliser; every `Transfers` navigation site needs review; saved navigation state must survive enrolment changes; new icons are required (UI-002).

### Revisit when
The owner wants multi-organisation (FO-18) or more tabs.

## ADR-134 — An organisation trust tier (ORG) lets enrolled colleagues chat on the LAN without the hub

### Status
ACCEPTED by the owner 2026-10-14 (D8 goal, D10 revocation gossip between phones, D11 "all recommended": the mechanism, the 30-day default lease, Layer 2 later). **Nothing is built.** Plan: `docs/plans/HUB-OFFLINE-ORG-TRUST-PLAN.md`.

### Decision (proposed)
- A new predicate `isOrgPeer(deviceId)` is true when a persisted, root-verified **member statement** (`OrgMemberStatement`, signed by the hub's delegate key, delivered by `GET /api/v1/directory/sync`) names the same identity-key fingerprint the live session was accepted under, and the **lease** (`lastSuccessfulSync + offlineGraceDays`, default 30, admin-set 1–365) is valid.
- `isTrustedPeer` keeps its meaning (paired). Every call site is classified in a policy table; PTT, admin, vouching, group creation and v2-group owner trust stay paired-only. An organisation peer may chat, send receipts/typing/reactions, offer files (the receiver still accepts) and ring (never auto-answered).
- No TLS change: the TLS layer already accepts first-use peers and records a pin (verified by reading `TofuPinVerifier` and `Flash.kt:277`), so the gate is the application. A TOFU pin that disagrees with the statement is replaced by the statement's fingerprint; a PAIRED or VOUCHED pin is never replaced.
- Layer 2 (membership proof in the handshake) and revocation gossip are later, optional phases.

### Context
Owner (2026-10-14): a user who paired or joined online must still be able to chat with a colleague on the work Wi-Fi when the server or internet is down. Today only previously paired colleagues work offline; hub groups are silent on the LAN (CLI-16).

### Alternatives considered
Widen `isTrustedPeer`; write ORG pins into the trust store; custom TLS certificate extension; sync per-member `DeviceCert` chains (7-day expiry makes offline use impossible); dial every colleague. See plan section 8.

### Consequences
A revoked employee stays trusted by an offline phone until its next sync, the lease ending, or gossip; this is documented in `docs/security.md` and in the UI. The hub operator can already vouch for any device (ADR-120); this adds no new operator power. A colleague in a hidden department is not in outsiders' snapshots (Layer 2 covers it later).

### Revisit when
Device tests show the mechanism is too weak or too strong, or the owner changes the lease default.

## ADR-135 — Hub groups work on the LAN through a hub-signed roster statement (replaces the FO-17 secret-escrow proposal)

### Status
ACCEPTED by the owner 2026-10-14 ("all recommended": the hub-signed roster statement, option A; the FO-17 secret escrow is dropped). The review gate demanded by ADR-123 is cleared. Nothing is built.

### Decision (proposed)
The hub signs `GroupRosterStatement(groupId, name, departmentId, version, members, admins, issuedAt, validUntil)` (tag `flash-hub-roster-v1`, delegate key + chain). Devices persist it and, for hub-linked groups only, accept group frames from a sender who is an ORG peer and a member in the latest valid statement. Statements are portable and self-verifying, so peers may forward a higher version (`HubRosterOffer`, cap `hrs1`). Group messages are not end-to-end sealed on the hub relay path (as today): sent directly between phones on the LAN they are encrypted in transit by the existing TLS channel with pinned identities and never reach the hub; through the hub they are readable by it, and the UI says so only for that path. Offline group chat is supported up to 200 members.

### Context
Option (a) of ADR-123 (vouched introductions) and FO-17 (roster/secret through sealed hub messages, which needs group sealing that does not exist). A statement needs no secret, no new key distribution and no admin identity key (console-created groups have none).

### Alternatives considered
Secret escrow on the hub (the hub holds secrets; GM bundle issuance needs an admin identity key); per-group sender keys through sealed messages (needs group sealing); accepting every hub-certified identity for any group (no membership at all).

### Consequences
Removal reaches offline phones at their next sync or by gossip; until then a removed member's frames are accepted by phones that have not seen the newer version (bounded by `validUntil`; documented residual risk). FO-17 is marked absorbed by this decision if accepted.

### Revisit when
Group sealing is designed (then sealed groups may replace the unsealed hub group path).

## ADR-136 — Department heads: scoped console logins, scoped admin API and invite roles

### Status
ACCEPTED as direction by the owner 2026-10-14 (D3, D5, D7); details accepted 2026-10-14 (D11: a head cannot create another head, rename a department or revoke a leaver in v1). **Nothing is built.** Plan: `docs/plans/HUB-DEPARTMENT-HEADS-AND-INVITES-PLAN.md`.

### Decision
- A new console role `DEPT_HEAD` bound to one or more departments (`admin_user_departments`), alongside `ORG_ADMIN`. A department may have several heads (device heads already can: `adminDeviceIds`).
- The scope is re-read from the database on every request; every `/admin/api/v1/*` route has a declared policy (default deny, enforced by a test); objects outside the scope answer 404.
- Invite roles in the console: **Employee** (`member`) and **Department head** (`dept_admin`, org admin only); creating a department offers "invite its first head". A head invites only employees to their own department.
- Heads cannot create logins, departments, revocations, settings, and cannot see the audit log in v1.

### Context
Today every console login is `ORG_ADMIN` (the `role` column exists but is never compared) and no admin endpoint filters by department.

### Alternatives considered
Per-department logins implemented only in the client; a generic permission matrix (too large for the need).

### Consequences
Every admin route needs a policy; console navigation adapts; the Hub tab shows the "Department head" badge from the device certificate.

### Revisit when
Heads need audit views, revocation rights or department renaming.

## ADR-137 — Directory privacy option C: an organisation-wide directory with hidden departments

### Status
ACCEPTED as direction by the owner 2026-10-14 (D2). The keys point was **answered by the owner on 2026-10-14 (D9): public keys (identity and sealing) of non-hidden departments are org-visible; hidden departments' keys only to their members, by known-id lookup and in the Layer 2 handshake.** Questions 9 and 11 answered 2026-10-14 (D11): no Layer 2 lookup of hidden members by name for outsiders, no per-department presence switch in v1. **Nothing is built.** Plan: `docs/plans/HUB-DIRECTORY-PRIVACY-PLAN.md`.

### Decision
- Names, departments and online dots are visible org-wide, except departments an org admin marked **hidden** (not listed, not searchable, counts withheld, groups hidden; visible to their own members and admins).
- Hidden means directory listing only: direct messaging by known id stays unscoped (ADR-127 addendum), local-network device names may still be seen, administrators and the hub operator see everything. The docs and console say this.
- One server function `DirectoryVisibility` decides every directory read and the offline-trust sync. New routes `GET /directory/people` (paged, searchable, no keys) and `GET /directory/people/{deviceId}` (known-id lookup).

### Context
Today a member sees only their own department; the client directory cache therefore cannot recognise a colleague from another department.

### Alternatives considered
A: everyone sees everyone; B: own department only (today).

### Consequences
`HubPeerDirectory` standing improves for cross-department senders (still to be proven, Plan B step B0.6). A per-department presence switch is optional (roadmap question 11).

### Revisit when
The owner answers questions 10 and 11, or a department-level privacy need beyond "hidden" appears.

## ADR-138 — Announcements are plain text stored on the hub, posted by admins and department heads

### Status
ACCEPTED as direction by the owner 2026-10-14 (D5: plaintext, server-side search, console previews; posters = org admins and department heads for their department). Details accepted 2026-10-14 (D11: title 120 / body 4,000 characters, no retention by default with an optional expiry per announcement, notifications on for company-wide and own-department announcements, title only). **Nothing is built.** Plan: `docs/plans/HUB-ANNOUNCEMENTS-PLAN.md`.

### Decision
Table `announcement` (+ FTS5 search) on the hub; device REST under `/api/v1/announcements*` authorised from the verified certificate role and department; console routes scoped by `ConsoleScope`; a changes feed (`since=seq`) is the source of truth and a content-free relay frame `AnnouncementEvent` (capability `ann1`) is a best-effort nudge. The app caches announcements in Room and notifies with the title only. Plain text only (no markdown or HTML). Not queued when offline.

### Context
There is no announcement feature anywhere. The owner chose plaintext so that the server can search and the console can preview.

### Alternatives considered
Sealed (end-to-end) announcements (parked FO-24); sending the text inside the relay frame; FCM push (rejected earlier).

### Consequences
The hub operator and administrators can read all announcements; the UI says so. Background notification delivery is only as reliable as the hub connection (no FCM).

### Revisit when
Sealed announcements, acknowledgements or attachments are wanted (FO-19..FO-26).

## ADR-139 — Hub presence is read from the hub's own people listing, and the relay is a named transport

### Status
BUILT 2026-10-19 (unit-tested, NOT device-verified). Closes the dormant "hub presence not surfaced" item in `logs/handoff.md`.

### Decision
1. **Presence source.** A client enrolled in a hub learns which colleagues the hub currently has a live relay session for by polling the existing org-wide people listing (`GET /api/v1/directory/people`) and reading `PersonDto.online`. No new route, no server change, no wire change. The poll runs every 15 s (`HubPresenceDefaults.POLL_MS`) and is bounded to 4 pages × 500 people. The listing's limiter (`HubRateLimits.directoryPeople`: burst 30 then 1 per 2 s per device) leaves a 15 s poll ample headroom.
2. **"Learned nothing" is not "nobody is online".** A round that fails, or a hub too old to serve the listing, yields `null` and the previous set is kept, so a transient hub error never flips the whole organisation to Offline. An enhanced privacy response with no visible presence also yields nothing rather than a false offline.
3. **The relay is a transport, not a fallback.** A peer whose only live path is the hub is `Online` with `FlashNetworkTransport.Relay` (the banner reads "Relayed"), and its typing indicator is admitted. Precedence in the header is: typing (only while reachable) > live LAN session > hub session > reconnect grace > discovery sighting > offline. The hub-online peer is removed from the "seen by discovery, no link" set, because we do hold a link to it.
4. **The Hub tab uses the same set.** `HubTabSources.hubPresence` (already designed for this, previously unwired in both hosts) is fed the same flow, so a person is `HubReachability.HUB` when the hub reports them online, `OFFLINE` when the listing names them and the hub does not (or when presence is hidden), and `UNKNOWN` when the hub could not be read.
5. **Client-announced presence is rejected.** `FlashRelayClient.sendPresence` stays uncalled: the server never originates ONLINE/OFFLINE, it only forwards client-sent metas, and the directory's own privacy model says the hub reports presence. Adding a client announcement would have been a new wire surface with no reader.

### Context
The owner deployed a test hub, enrolled two devices (invites with **no department**) and chatted 1:1 over the hub from different networks (ERROR-741). The messages arrived, but the colleague read Offline and their typing indicator never showed. Presence in every host came only from live LAN sessions (`network.activeSessions`), and the hub's own presence — already served as `PersonDto.online` from the live relay pool — was never read. The typing gate then discarded the (already-collected) typing indicator because the peer was not "online".

### Alternatives considered
- **Client-announced presence over the relay** (`FlashRelayClient.sendPresence`, a `Presence` meta): rejected — the server never originates presence and the documented privacy model has the hub reporting it; it is also a new wire surface.
- **Reusing `HubPeerDirectory`'s cached member rows** (they carry `online`): rejected — a 10-minute TTL with a 30 s minimum refresh is far too stale for presence (and its bulk listing has a separate defect, recorded below).
- **A dedicated presence push frame**: rejected — a wire-shape change needing an ADR of its own and a server change, for information the REST listing already carries.
- **Presence from the relay connection pool on each device**: not possible — a device holds a session with the hub, not with its colleagues.

### Consequences
- The chat header, the chat list and the Hub tab agree on a hub-only colleague: Online, relayed, typing shown.
- A colleague the hub reports offline is Offline, not "seen by discovery" — the honest answer while the hub is the only path.
- Group-chat member presence and the call screens remain LAN-only; the hub set is not yet applied there (recorded as a follow-up, not a defect).
- A 15 s poll is one extra HTTP request per enrolled device every 15 s; negligible against the hub's limiter and the existing directory sync.
- **Recorded, not fixed (needs an owner decision):** `HubPeerDirectory.refreshLocked()` calls `fetchDepartmentMembers(url, "")`, and the server treats a blank `departmentId` as missing scope (`400 MESSAGE_NEEDS_SCOPE`), so the bulk member listing always fails and standing falls back to per-id lookups. Fixing it is a small change (skip the blank fetch, or list by the device's own department) but it touches Plan B Layer 2, so it is left for the owner.

### Revisit when
Group-chat and call presence want the hub set too, or the hub offers presence in the relay handshake (which would remove the poll).


<!-- folded 2026-10-15 from logs/streams/S2-server/decisions-additions.md; ADR numbers kept as written there -->
## Folded from stream S2-server (decisions-additions)

# S2-server decisions additions (fragment; integrator folds into `docs/decisions.md`)

## ADR-137 — Directory privacy option C (status: direction ACCEPTED, keys point D9 ACCEPTED 2026-10-14; now BUILT by S2/A2, needs verifier ACCEPT)

### Decision
Org-wide names/departments/online dots; per-department `hidden` flag for
listing-only secrecy. Identity + sealing keys org-visible for non-hidden
departments (`DIRECTORY_KEYS_ORG_WIDE=true`, D9 2026-10-14), insiders-only for
hidden ones (via membership, known-id lookup, Plan B Layer 2 handshake).

### Built (A2, 2026-10-14, branch `agent/S2-server`)
- `Department.hidden` persisted (directory migration 3), admin API + console
  toggle with the plan's exact help text, audit `directory.department.hidden`,
  epoch bump on every change (full resync).
- `DirectoryVisibility` is the single decider (all reads route through it;
  architecture test proves it).
- New routes `GET /directory/people`, `GET /directory/people/{id}`; widened
  `departments`/`members`/`groups`/sync; `docs/protocol.md` "Directory privacy
  v1"; `docs/protocol-routes.txt` regenerated.
- Client `fetchPeople`/`lookupPerson`, standing rules, hub-too-old fallback
  sentence (exact).
- Owner answer recorded: §3.5 presence switch NOT built in v1 (D11).

### Deviations from the plan text (with reasons)
- `DepartmentDto` counts stay non-null Ints; hidden outsiders get `0` (plan said
  null) — null would break old clients' non-null decode. Hidden rows are
  filtered before counts anyway.
- `/members?departmentId=<missing>` changed 403→404 (same body as hidden) to
  remove the existence oracle.

### Revisit when
Owner flips `DIRECTORY_KEYS_ORG_WIDE` (one const); per-department presence
switch if asked.


<!-- folded 2026-10-15 from logs/streams/S3-hubtab/decisions-additions.md; ADR numbers kept as written there -->
## Folded from stream S3-hubtab (decisions-additions)

# S3 decisions (numbers from the reserved range 159-168)

## ADR-159 — Enrolment lives in the navigation state and is saved with it
**Decision.** `FlashNavigationState` holds `hubEnrolled`, saved as a marker entry `@hubEnrolled|0/1` in the existing list saver; `normalised(entries, hubEnrolled)` rewrites any stack for the current tab set. Hosts call `updateHubEnrolled` only once the engine is `ready`.
**Why.** Enrolment is unknown until the engine boots; restoring a Hub position on process death must not be lost or crash. Alternatives: host-held flag passed into every call (rejected: nine call sites, easy to forget); persisting in settings (rejected: a second source of truth).
**Revisit when** a cold start of an enrolled device must show Hub on the first frame (limitation: it shows the old tab set until ready).

## ADR-160 — ACCEPTED (owner, 2026-10-16, changed): what counts as an "active" transfer in the top-bar indicator
Offered, Queued, Transferring, Verifying **and Paused** count; Completed, Failed, Cancelled do not. The owner chose to count Paused (a paused big file is unfinished work). The original proposal excluded Paused; superseded. One shared rule, `FlashChatListTopBarMath.countsAsActive`, used by both hosts (test `FlashChatListTopBarMathTest`). Device check HUBT-37.

## ADR-161 — Transfers entry points go through `openTransfers()`
Every host path that opens Transfers (notification, shortcut, tray, Ctrl+2, top-bar icon) calls `FlashNavigationState.openTransfers()`: selects the tab when unenrolled, pushes when enrolled. No host calls `selectTab(Transfers)` any more.

## ADR-162 — Hub group rosters on the LAN: statement, gossip and projection (Plan B B4)

### Decision
The hub signs one roster statement per group (`flash-hub-roster-v1`). Clients verify it independently, store it (Room schema 16), exchange it
over the LAN (`hrs1`, `FLASH_GHUBR`) and project it into `GroupMemberEntity` rows marked by `operationId = "hub-roster-v<version>"`, so no
column was added to the member table. The delegation chain is stored with the statement so a gossiped roster verifies offline.

### Consequences
- Removal reaches offline phones by gossip or sync; an expired window closes the group.
- Server group version is not strictly +1 (directory version at last change).
- More than 200 members: not supported offline. Library engine `Flash.kt` is not wired.

### Revisit when
A second source column is needed, or group size 32 / end-to-end group encryption (FO-27) is built.

## ADR-163 — Announcement feed paging, pin-limit status and roster version after a full resync

### Decision
1. A full announcement feed page continues from its last item (`nextCursor`); the hub's highest seq is only used when there is no next page.
2. Pin limit is HTTP 409 with `ERR_PIN_LIMIT` (a state conflict), mapped to PinLimit by the client.
3. A directory full resync (epoch reset, restored hub database) makes the hub's roster versions authoritative; otherwise a lower roster version never replaces a higher one (ADR-162).
4. Department heads are the device role `dept_admin` (`HubRoles.DEPT_ADMIN`); `dept_head` was never issued.

### Revisit when
Roster versions get an explicit epoch field, or announcements move to a signed form.

## ADR-164 - One-tap pairing from the company directory (Plan B follow-up)

### Decision
A person may pair with an organisation colleague without a code. `FlashChatRepository.pairColleagueFromDirectory(deviceId)` records the same local
trust as a code pairing (`trustPeer` + `markVerified`, no session key) but only while the colleague is connected right now and its live TLS key
matches its hub-signed statement (`effectiveIsOrgPeer`). Otherwise it fails with an honest sentence.

### Why
The statement already authenticates the key as strongly as the commit-then-reveal code (ADR-042), so a code adds nothing for a colleague. Pairing unlocks PTT and groups.

### Consequences
- Pairing stays local per side: the colleague must pair back for PTT or group powers.
- Stays paired until the user unpairs, even if the colleague leaves the organisation.
- No end-to-end session key until a code pairing is done; frames stay plain inside TLS.
- ORG-only members still get no PTT or group powers without pairing (ADR-134 gates unchanged).

### Revisit when
FO-27 (end-to-end encryption of hub messages) is built, or if the owner wants pairing to follow org membership.

## ADR-165 - A directly paired colleague's identity key outranks the hub directory for sealing (ADR-164b)

### Decision
`DirectoryHubSealing` takes `pairedIdentityFingerprint(deviceId)`: the fingerprint saved when this device paired with the colleague (trusted AND verified). If the hub directory serves an identity key whose SHA-256 differs, the status is `IDENTITY_MISMATCH`: nothing is sealed, sent or opened for that colleague, the bridge never falls back to readable text, and the user cannot confirm it away (unlike `KEY_CHANGED`). The notice says to meet and pair again or ask the administrator.

### Why
Sealing trusted the chain hub directory -> identity key -> sealing key. A hub that is dishonest from the first sight could pin its own keys for a colleague (TOFU). A direct pairing is an independent source of the real identity key.

### Limits (be honest in the UI and in sales talk)
- Only protects colleagues the user paired with; unpaired colleagues stay trust-on-first-use against the hub.
- A pairing made with `pairColleagueFromDirectory` (ADR-164) is anchored on the live TLS key plus the hub statement, so it adds no check against a hub that colludes with a LAN attacker; a code pairing in person does.
- Groups remain unsealed (FO-27).

### Revisit when
FO-27, or when a QR/in-person verification step is added for unpaired colleagues.

## ADR-166 - Plan B small gaps closed: revocations in the roster path, chat for admin-added hub groups, stricter roster statement

### Decision
- `HubRevocationCache` (`:core:enterprise`) holds the last verified hub revocation list in memory (never replaced by an older version; a failed fetch keeps the old one). Both hosts refresh it before each directory sync and pass `current()` to `OrgDirectorySync` and `HubGroupRosters` as `revocationsProvider`; it is cleared when the organisation snapshot is cleared.
- `projectHubRosters` creates the group chat and links it to the hub when a verified current roster names this device and no conversation exists (an administrator added the device). A removed device is not named, so nothing comes back for it. Deleting the chat while still a member brings it back on the next sync.
- `GroupRosterStatement.verify` returns MALFORMED when an administrator is not also a member (the server already folds admins into members); roster JSON nested deeper than 16 levels is refused before decoding (`jsonTooDeep`).

### Not done on purpose
Library engine `Flash.kt` (no hub sync there); the `org_group_unsealed` header (chat UI, after the Hub tab branch lands); A3 minors 7 and 10.

## ADR-170 - Hub tab memory lives in the hosts, not in Room (ACCEPTED by the owner, 2026-10-16)

### Decision
The last Hub segment, the one-time "Transfers moved" tip and unsent announcement drafts are stored by each host behind two small interfaces in
`ui/chat` (`FlashHubUiPrefs`, `FlashHubDraftStore`): SharedPreferences `flash_hub_ui` on Android (`HubUiPrefs`), `hub-ui.properties` in the state
directory on the PC (`DesktopHubUiPrefs`). Drafts are removed once enrolment is known to have ended. A host that passes nothing gets an in-memory store.

### Context
Plan A4 H9 names `hubLastSegment` "in settings". The settings store is in `core/persistence`, which this stream may not edit, and a Room schema
change for three scalar values and some draft text is out of proportion.

### Alternatives considered
- Add columns to the settings entity (Room schema step 18): rejected for this stream (ownership), also needs a migration test for three scalars.
- Keep it in memory only: rejected, a failed post's draft must survive a restart (Plan A3) and the segment must be remembered.

### Revisit when
The integrator prefers one settings home; moving it means implementing the two interfaces over the settings DAO, nothing else changes.

## ADR-171 - Hub routes enter through an explicit intent extra / launch argument (PROPOSED)

### Decision
`hub/announcement/<id>` and `hub/person/<deviceId>` reach the Hub through the intent extra `com.transfer.flash.extra.HUB_ROUTE` (Android) and
`--hub-route=<route>` (PC), parsed and validated by `FlashHubMath.routeFromArgs/parseRoute/routeDecision`. No new manifest intent filter and no
`flash://` deep link are added. A route waits until enrolment is known; when the device is not enrolled the app lands on Chats with
"This device is not part of an organisation." and the route is forgotten.

### Context
A public deep link into organisation content would be an attack surface (any app or web page could steer the UI) and Plan A4 only requires
notification and cold-start routes. The notification side (Plan A3 push) will set the extra from inside the app's own PendingIntent.

### Alternatives considered
- `flash://hub/...` filter: rejected for now, exported and spoofable; revisit if links must be shared between people.

### Revisit when
Announcement notifications ship (the sender of the PendingIntent must use the same extra), or links to people/announcements must be shareable.

### Clarification (2026-10-16, asked by the owner)
The intent extra is not a closed channel: `MainActivity` is the launcher activity and therefore exported, so any app on the phone can start it with
that extra. What keeps this safe is not the channel but the validation: `FlashHubMath.parseRoute` accepts only the two known shapes with bounded
ids, the screen opens only if the device is enrolled and shows only data already on the phone, and an unknown or hostile value is forgotten.
The difference from a `flash://` link is exposure from outside the phone: a link on a web page, in a chat or in an e-mail can be tapped by a
person who does not know what it does. If shareable links are wanted later, add them the way `flash://g/` group invites work: parse, show a
confirmation naming what will open, require enrolment in the same organisation, and never act on the tap alone. Status stays PROPOSED until the
owner answers.

## ADR-172 - The Hub tab owns its two-pane layout (ACCEPTED by the owner, 2026-10-16)

### Decision
At 840 dp and above the Hub shows list and detail side by side with its own splitter-less layout (`FlashHubBody`); below that the detail is a
sheet or a full-screen reader. It does not use the shell's shared detail pane.

### Context
The shell's detail pane is selection-driven by chat and transfer items. Reusing it would have touched both host shells in many places. The Hub
selection (person, department, announcement) is local to the Hub and is saved with the route state.

### Revisit when
The integrator wants one detail-pane abstraction for the whole shell (ADAPTIVE-UI-PLAN AD-7).

## ADR-173 — Optional Multi-Mode Hardware Radio TNC Gateway (`:core:radio`)

### Decision
1. **Dedicated Module (`:core:radio`):** All radio hardware protocols (KISS framing, AX.25 Level 2.2, serial communications via `jSerialComm` on Desktop and Android RFCOMM sockets, CSMA backoff pacing) are encapsulated in a new Gradle module: `:core:radio`. Core networking, transfer engines, and Room schemas remain completely untouched.
2. **100% Optional & Feature-Gated:** Radio functionality is strictly opt-in behind a setting in **Settings $\rightarrow$ Radio Gateway** (default = OFF). When disabled, zero background services, serial ports, or audio redirects run.
3. **Dual-Channel Radio Architecture:**
   - **Digital Data Channel (Bluetooth SPP / COM port):** AX.25 packets at 1200-baud Bell 202 AFSK for chat, cryptographic delivery ACKs and GPS beacons. (Store-and-forward voice notes were removed by the owner on 2026-10-16, see Amendment.)
   - **Analog Voice Channel (Bluetooth HFP Audio):** Streams real-time audio over the Hands-Free Profile (`VR-N76 Hands-Free HF`), keying the RF transmitter for analog FM walkie-talkie cross-patching.
4. **Five Operational Modes:**
   - **Mode 1: Field Companion** (Individual Operator - Chat & Voice Notes over RF)
   - **Mode 2: Base Station Relay** (Wi-Fi $\leftrightarrow$ Radio Mesh Bridge)
   - **Mode 3: Walkie-Talkie Voice Bridge** (Analog FM PTT Cross-Patch)
   - **Mode 4: Tactical GPS Radar** (Offline Presence & Tracking)
   - **Mode 5: All-in-One Dual Mode** (Simultaneous Data + Voice)
5. **Security Profiles:** Profile M (Tactical / Military - Encrypted, silent, rotating IDs, replay protection) by default; Profile A (Civilian Amateur - Plaintext, callsign, APRS) as selectable mode.

### Context
Physical hardware spike `BT-00` (`EXP-023`) with the Vero Telecom VGC VR-N76 confirmed that Bluetooth Classic SPP (`COM16`), KISS modulation, transmitter keying, and Bluetooth HFP audio operate reliably. 9600 baud was disproven (fixed at 1200 baud). Making the feature optional and modular in its own module keeps Flash lightweight for civilian consumers while enabling military and off-grid emergency capabilities.

### Alternatives considered
- Embedding radio code directly into `:core:network`: Rejected to prevent bloating core networking with serial dependencies (`jSerialComm`) and amateur radio/KISS protocols.
- Forcing all users to run radio discovery: Rejected; standard users don't have radios and should not suffer battery drain or Bluetooth permission prompts.

### Revisit when
Phase R0-R6 execution begins in accordance with `docs/plans/RADIO-GATEWAY-PLAN.md`.

### Amendment (2026-10-16, revision 2 of `docs/plans/RADIO-GATEWAY-PLAN.md`, still PROPOSED)
1. **The existing radio code is moved, not rewritten.** The KISS/AX.25 codecs, `ByteLink` and the serial/Bluetooth catalogues, `KissTncDriver` and pacing, the Flash radio frame and crypto, the simulator and the BT-00 diagnostics (all built 2026-10-09 in `:core:network`, ADR-101) move with their tests into `:core:radio` (package `com.transfer.flash.core.radio`), and jSerialComm leaves `:core:network`. Item 1 above ("encapsulated in a new module") therefore means a move, in one behaviour-free commit (phase R0). ADR-101's session-layer recommendation stands.
2. **Voice notes are out of scope** (owner): no recorded clips, no Codec2/Opus, no audio-note codec. Real-time digital voice stays impossible at 1200 baud. The analog walkie-talkie bridge (Modes 3 and 5) stays but only after a spike (`BT-R10`) shows the Bluetooth audio path works.
3. **Find, pair and connect** is specified (plan section 6, revision 3, owner 2026-10-16): Flash detects an already-paired radio by itself (confirmation once, then automatic reconnect) and shows a live list of nearby devices with in-app pairing, so the user does not have to open Bluetooth settings. The radio is identified by its Bluetooth address, OS pairing is not Flash trust, nothing transmits as a probe. This reverses the 2026-10-09 code decision "paired devices only, no scanning" on Android (needs `BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`, `createBond`). On Windows the candidate is the Win32 Bluetooth API through JNA (already shipped); unverified until spike `BT-R11`.
4. **Item 5 stays: encryption is required** (owner, military use). Profile M remains the default. Because the same radio can sit on an amateur band, where encrypted traffic is usually forbidden, the first enable asks the user once to confirm they are authorised to use encrypted traffic on the frequency; without it only Profile A is selectable. Local law was not researched.

### Owner decision (2026-10-16)
ADR-173 **as amended is APPROVED** by the owner (plan O-5 answered yes). The plan `docs/plans/RADIO-GATEWAY-PLAN.md` moves from "design only" to approved: the code phases R1..R6 are authorised, built by the streams of `docs/plans/RADIO-PROMPTS-2.md`. The owner also answered O-4 **yes** (R3 may add `FlashTransportType.BLUETOOTH`, one planner hook, one outbox port and small host hooks; nothing else in engine files) and adopted ADR-182 and ADR-183 (O-6, O-7). Hardware status: the radios are at the owner's workplace and available only later (O-2), so every test that needs a radio stays TODO until then. The regulatory caution stands: the encrypted profile is selectable only after the recorded authorisation confirmation, and the test radio's frequency (144.625 MHz) is an amateur band, so Profile M is not to be tested there.

### Amendment (2026-12-11): voice messages allowed for LoRa mesh radios only (owner)
Item 2 of the 2026-10-16 amendment ("voice notes are out of scope: no recorded clips, no Codec2/Opus") is **narrowed, not removed**:
- It **still applies** to the KISS/AFSK handheld path (1200 baud), where nothing changes.
- For **LoRa mesh radios** (Meshtastic, ADR-408, `docs/plans/MESHTASTIC-LORA-PLAN.md` section 9), short **recorded** voice messages are allowed:
  - encoded with Codec2 (700C by default) on the host;
  - segmented into the radio's packets, and played when complete;
  - 6 s by default and 10 s at most;
  - team channels only by default;
  - refused while the channel is busy;
  - never ahead of an SOS.
- **Live** digital voice over the radio stays out of scope. Live PTT stays on Flash LAN PTT and internet calling, and the host's PTT button chooses the path.
- Codec2 (LGPL-2.1, native) becomes a new dependency only when phase L5 starts, with its verification-metadata entry and licence check recorded then.

Owner direction (SigTrack session, 2026-12-11): "the PTT should be built into SigTrack since SigTrack will connect through the Bluetooth", and, after being told this reverses item 2 for LoRa radios, "create the plans and the ADR change". The owner was told the delay (about 5-40 s, depending on preset and hops) and the airtime cost. The claim that it is not live comes from LoRa bandwidth (Meshtastic's own audio module docs: sub-GHz is too narrow for continuous audio).

## ADR-174 - A colleague chat becomes a pairing once both sides have written (ACCEPTED by the owner, 2026-10-16)

### Decision
Tapping a person in the Hub opens a chat without pairing (the ORG tier, ADR-134). When a 1:1 conversation with a verified organisation colleague
has messages in BOTH directions (you started and they answered, or the reverse), both devices pair automatically, with no code and no button, so
the conversation keeps working with the hub off. `RealFlashChatRepository.maybeAutoPairColleague` runs after a stored inbound text and after an
outbound text, and calls `pairColleagueFromDirectory`, which still requires the live TLS key to match the hub-signed statement and a valid lease.
A failed attempt (the colleague is reachable only through the hub right now) is retried after 60 s at most, never in a loop. Groups never trigger it.
The **Pair** button of ADR-164 stays for people who want to pair before writing.

### Context
Owner: "a user just clicks a person, it opens a chat, he sends a message, and when the receiver replies they pair and can communicate offline".
Replying is the receiver's consent; starting the chat is the sender's. Both are inside the organisation, identity verified by the hub.

### Consequence the owner should know
PAIRED is more than chatting: push-to-talk, creating groups with you, vouching and swarm serving are paired-only (PeerTrustPolicy). After one exchange a
colleague gets those too. This was accepted; a Settings switch "Pair with colleagues after a conversation" is NOT built and would be the answer if
it turns out to be too eager. Pair state is local to each device; a user can still revoke a pairing from the contact.

### Alternatives considered
- Pair on the first message from either side: rejected, one unsolicited message would pair a stranger-in-the-org.
- Keep the manual Pair button only: rejected by the owner, it adds a step to the simplest flow.

### Revisit when
A device test shows pairing fails when the first reply arrives over the hub (the pairing needs a live LAN key), or colleagues report unexpected contacts.

## ADR-175 - Keep the A1 self-disable guard (ACCEPTED by the owner, 2026-10-16)

### Decision
`POST /admins/{u}/disable` answers 403 when an administrator disables their own account. Plan A1 did not ask for it; the implementing stream added it and
the last-administrator rule is asserted at the service. The owner decided to keep it. `AdminApiTest` already reflects it.

## ADR-176 - The desktop chat list / conversation divider is draggable (ACCEPTED by the owner, 2026-10-16; answers AD-D3 for the splitter)

### Decision
On the PC at Expanded width the divider between the chat list and the conversation can be dragged (12 dp strip, 1 dp visible line, east-resize cursor),
reset to the automatic width by a double click, and moved with Left / Right arrows when focused or with the screen-reader actions "Wider chat list" /
"Narrower chat list" (24 dp steps). Limits (pure math in `FlashAdaptiveMath`, tested): list 280 to 720 dp, and the conversation keeps at least 360 dp when the
window allows it. The chosen width is remembered in `layout.properties` in the desktop state directory (`DesktopPaneLayoutPrefs`); an unreadable value means
the automatic width. Android gets no splitter (touch panes do not have one).

### Not done
The 24 dp hit area of the plan is 12 dp here (a wider strip would need a layout overlay); the side rail does not collapse below 1100 dp (AD-D3 rest);
the Hub tab's own two-pane layout does not use this divider yet.

<!-- folded 2026-10-16 from logs/streams/R-move/decisions-additions.md (integration of agent/R-move); the fragment stays as the full record -->

# Architectural Decision Additions — Stream R-move

Reserved ADR range: ADR-177 through ADR-181.

---

## ADR-177 — Separation of Hardware Radio Codecs and Transports into `:core:radio`

### Context
Plan R (Revision 3, `docs/plans/RADIO-GATEWAY-PLAN.md`) and ADR-173 mandate decoupling amateur / hardware radio framing, drivers, and platform serial/Bluetooth implementations from `:core:network`. Previously, AX.25 and KISS codecs, RFCOMM socket handlers, jSerialComm, and TNC drivers resided inside `com.transfer.flash.core.network`. This caused unnecessary coupling where `:core:network` pulled in desktop serial libraries and hardware-specific framing, violating the principle of distinct network versus peripheral radio boundaries.

Furthermore, `ReconnectPolicy.kt` was co-located in `core/network/src/commonMain/kotlin/com/transfer/flash/core/network/resilience/`. Examination revealed `ReconnectPolicy` contains zero network-specific types; it is a general floored exponential backoff with full jitter.

### Decision
1. Create a dedicated Kotlin Multiplatform module `:core:radio` targeting JVM and Android host (`androidLibrary`), with Kotlin `explicitApi()` enabled and `-Xexpect-actual-classes` compiler argument.
2. Relocate all AX.25, KISS, TNC driver, pacing, link abstractions, and test harnesses from `:core:network` to `com.transfer.flash.core.radio` and subpackages (`kiss`, `link`, `driver`, `wire`, `sim`, `diag`, `connect`).
3. Move `jSerialComm` 2.11.4 dependency exclusively into `:core:radio` `jvmMain`.
4. Relocate `ReconnectPolicy` to `:core:common` under `com.transfer.flash.core.common.resilience`, enabling both `:core:network` and `:core:radio` to use resilient backoff without cross-module dependency.
5. Enforce strict unidirectional dependency: `:core:radio` depends only on `:core:common` and `:core:security`. `:core:network` does not depend on `:core:radio`, and `:core:radio` does not depend on `:core:network`. Verified by `RadioDependencyDirectionContractTest`.
6. Host apps (`:app` and `:desktop`) depend on `:core:radio`. `:core:engine` remains completely isolated from `:core:radio`.

### Status
ACCEPTED (2026-10-16)

---

## ADR-178 — Identity and State Model for Radio Connection and Rule 4 Prohibition

### Context
Plan R §6 and §8 define user experience, state flow, and security constraints for radio gateway connectivity. Unlike LAN or Wi-Fi Direct transports which authenticate ephemeral dynamic IP addresses, hardware radios are peripherals identified either via volatile OS port names (e.g. `COM16`, `/dev/rfcomm0`) or stable Bluetooth hardware addresses (MAC addresses). In addition, physical radios emit RF over amateur or commercial frequencies; sending arbitrary packets or ping frames causes physical transmission.

### Decision
1. **Radio Identity is Bluetooth Hardware Address**: Port names are volatile OS artifacts on Windows/Linux. The primary identifier of a remembered radio is strictly its hardware MAC address (`RememberedRadio.bluetoothAddress`). `lastKnownPortName` is preserved strictly as a Windows fallback hint.
2. **Rule 4 Liveness Transmit Prohibition**: The radio connection state machine (`RadioConnectStateMachine`) shall NEVER emit data frames as liveness probes. Transmit commands are strictly confined to user-initiated traffic or explicit diagnostic test frames (`UserRequestedTestMessage`), which requires explicit authorization at instantiation.
3. **Rule 3 Confirmation Gate**: When auto-detect finds an eligible radio candidate, the state machine enters `ConfirmCandidate` and NEVER opens serial/RFCOMM sockets or emits `OpenLink` before explicit user confirmation (`UserConfirmedCandidate`).
4. **Security Profile M Confirmation Gate**: Encrypted transmission (Profile M) requires explicit user confirmation with a strictly positive epoch timestamp (`confirmedAtEpochMs > 0`). In the absence of recorded confirmation, only Profile A (plaintext signed) is selectable.

### Status
ACCEPTED (2026-10-16)

<!-- folded 2026-10-16 from logs/streams/R-spike/decisions-additions.md (integration of agent/R-spike); the fragment stays as the full record -->

# Stream R-spike Decision Additions

These proposed Architecture Decision Records (ADRs) address questions O-6 and O-7 from `docs/plans/RADIO-GATEWAY-PLAN.md` §12. In compliance with stream rules, these are PROPOSED drafts for owner approval, using reserved numbers 182–186.

---

## ADR-182 (ACCEPTED 2026-10-16) — Windows Bluetooth Radio Discovery, Pairing, and COM Port Mapping Architecture (O-6)

### Status
ACCEPTED by the owner (2026-10-16: "adopt both, yes"). Validated by device evidence (Stream R-spike, 2026-10-16); owner runbook executed and passed.

### Context
`docs/plans/RADIO-GATEWAY-PLAN.md` §6 requires Flash desktop on Windows to discover nearby radios, pair with them without forcing the user to navigate through Windows Settings, enable the Bluetooth Serial Port Profile (SPP) service, and map the dynamically allocated virtual COM port (e.g. `COM16`) to the radio's canonical Bluetooth hardware address.

Question O-6 asks:
*How does the PC scan and pair in-app: Win32 Bluetooth API through JNA (already shipped), or a Windows Runtime (WinRT) helper?*

### Facts & Evidence Levels

1. **JNA 5.17.0 is already shipped in Flash desktop:**
   - *Status:* Verified from repo `gradle/libs.versions.toml:152` and `desktop/build.gradle.kts`.
   - Used for Windows DPAPI access (ADR-035). Requires zero new external dependencies.

2. **Win32 Bluetooth APIs exist in `bthprops.cpl`:**
   - *Status:* Verified from official Microsoft documentation (learn.microsoft.com/en-us/windows/win32/api/bluetoothapis/, checked 2026-10-16).
   - Functions:
     - `BluetoothFindFirstDevice` / `BluetoothFindNextDevice` / `BluetoothFindDeviceClose`: device enumeration and inquiry scan.
     - `BluetoothEnumerateInstalledServices`: enumerates enabled service GUIDs.
     - `BluetoothAuthenticateDevice` / `BluetoothAuthenticateDeviceEx`: performs authentication (Transparent mode with PIN, or Wizard mode).
     - `BluetoothSetServiceState`: installs/removes virtual COM port driver for SPP GUID `{00001101-0000-1000-8000-00805F9B34FB}`.

3. **Win32 API JNA Binding Verified on Windows 11:**
   - *Status:* Verified from physical execution on this machine (`:desktop:radioSpike`, 2026-10-16).
   - The native library `bthprops.cpl` loads cleanly via JNA; `BluetoothFindFirstDevice` runs without throwing errors or crashes.

4. **Deterministic COM Port to Bluetooth Address Mapping via Registry:**
   - *Status:* Verified from physical execution and inspection of Windows Registry on this PC (`HKLM\SYSTEM\CurrentControlSet\Enum\BTHENUM`, 2026-10-16).
   - Windows creates subkeys under `HKLM\SYSTEM\CurrentControlSet\Enum\BTHENUM\{00001101-0000-1000-8000-00805f9b34fb}*`.
   - Under `...\Device Parameters`, Windows stores `PortName` (`COM16`) and `Bluetooth_UniqueID` which directly contains the remote MAC address (`38D2000135B5`).
   - Incoming server listener ports are distinctly marked with `000000000000` (e.g. `COM7`, `COM15`), whereas outgoing device ports map to the physical radio MAC.
   - Reading this via JNA `Advapi32Util` succeeds without elevated administrator privileges.

5. **Physical Radio Inquiry & In-App Pairing Behavior on Windows:**
   - *Status:* VERIFIED BY DEVICE TEST (Stream R-spike, 2026-10-16).
   - Physical execution of active mode `:desktop:radioSpike -PradioArgs="--active --i-am-the-owner-and-the-radio-is-on"` confirmed:
     - Active Win32 inquiry scan discovered `VR-N76 [**:**:**:01:35:B5]` in 5.12 seconds, ranked at [0] as `Category: RADIO`.
     - `BluetoothAuthenticateDevice` with Wizard mode (null PIN) succeeded immediately without requiring fixed PIN entry.
     - `BluetoothSetServiceState` for SPP GUID returned `AlreadyInDesiredState`.
     - Windows assigned virtual COM ports `COM15` and `COM16`.


### Alternatives Considered

1. **Win32 Bluetooth API via JNA (Recommended):**
   - *Pros:* Zero new dependencies; uses existing JNA already licensed and packaged; provides direct access to `BluetoothSetServiceState` to explicitly install the SPP virtual COM port; registry mapping via `Advapi32Util` is verified 100% reliable on Windows 11.
   - *Cons:* Win32 Bluetooth APIs are C-based structs requiring strict memory alignment (solved in `WindowsBluetoothApi.kt`).

2. **Windows Runtime (WinRT / UWP) Device Information APIs (`Windows.Devices.Bluetooth`):**
   - *Pros:* Modern async API surface.
   - *Cons:* Requires adding a heavy Windows Runtime projection library (e.g. `windows-primitives` or C++/WinRT wrapper DLL); WinRT Bluetooth RFCOMM APIs do not automatically spawn standard virtual COM ports (`COMn`) needed by `jSerialComm` / `ByteLink`, but rather WinRT streams; violates AGENTS §3 and parallel stream rules forbidding new dependencies without approval.

### Recommendation
Adopt **Win32 Bluetooth API through JNA** as implemented in `:desktop:radiospike`. Use registry enumeration under `HKLM\SYSTEM\CurrentControlSet\Enum\BTHENUM` as the primary method to map virtual COM ports to remote Bluetooth addresses.

---

## ADR-183 (ACCEPTED 2026-10-16) — Android In-App Radio Discovery, Permissions, and Bonding Architecture (O-7)

### Status
ACCEPTED by the owner (2026-10-16: "adopt both, yes"). Validated by device evidence (Stream R-spike, 2026-10-16); owner runbook executed and passed.

### Context
`docs/plans/RADIO-GATEWAY-PLAN.md` §6 requires Flash Android to provide an in-app discovery list and pairing flow for the radio.

Question O-7 asks:
*Android scan/pair UI: Flash's own list (`BLUETOOTH_SCAN`, `createBond`) or the system Companion Device Manager chooser?*

### Facts & Evidence Levels

1. **Android Bluetooth Permissions on Android 12+ (API 31+):**
   - *Status:* Verified from official Android documentation (developer.android.com/develop/connectivity/bluetooth/bt-permissions, checked 2026-10-16).
   - `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` allows discovering Bluetooth devices without requesting runtime location permission (`ACCESS_FINE_LOCATION`).
   - `BLUETOOTH_CONNECT` is required to initiate `createBond()` and query `bondedDevices`.
   - Both permissions belong to the user-friendly "Nearby devices" permission group.

2. **Location Filtering Caveat of `neverForLocation`:**
   - *Status:* Verified from official Android documentation (developer.android.com/develop/connectivity/bluetooth/bt-permissions, checked 2026-10-16).
   - Official docs warn: *"If you use BLUETOOTH_SCAN with neverForLocation, some Bluetooth LE beacons might not be discovered."*
   - Classic Bluetooth discovery via `BluetoothAdapter.startDiscovery()` scans for BR/EDR devices. Empirical device testing (`BT-R11`) proves the VR-N76 is NOT dropped by `neverForLocation`.

3. **In-App Discovery and Bonding API (`BluetoothDevice.createBond`):**
   - *Status:* Verified from official Android documentation (developer.android.com/reference/android/bluetooth/BluetoothDevice, checked 2026-10-16).
   - `BluetoothAdapter.startDiscovery()` finds devices via `ACTION_FOUND` broadcast.
   - `BluetoothDevice.createBond()` initiates pairing asynchronously, notifying via `ACTION_BOND_STATE_CHANGED`.
   - The OS renders a standard PIN dialog overlay if required by the device, but the user never leaves the Flash app.

4. **Companion Device Manager (CDM) Capabilities and Constraints:**
   - *Status:* Verified from official Android documentation (developer.android.com/develop/connectivity/bluetooth/companion-device-pairing, checked 2026-10-16).
   - Introduced in Android 8.0 (API 26); requires `<uses-feature android:name="android.software.companion_device_setup" />`.
   - Dispatches a system-modal chooser dialog managed by Android; does not require runtime location permissions or `BLUETOOTH_SCAN`.
   - *Limitation:* The chooser is an uncustomizable system dialog that cannot use FlashTheme tokens, dark mode palette, pill buttons, or Flash radio ranking badges.
   - *Limitation:* `BluetoothDeviceFilter` requires matching name patterns or UUIDs. If the radio's advertising name varies across firmware releases, CDM will filter it out.

5. **Physical Handset Behavior with VR-N76:**
   - *Status:* VERIFIED BY DEVICE TEST (Stream R-spike, 2026-10-16).
   - Owner physical test on Android test phone with `RadioSpikeActivity` confirmed:
     - Discovered 9 devices without prompting for location permissions (`BLUETOOTH_SCAN` with `neverForLocation`).
     - Two physical VR-N76 radios discovered and classified as `Rank 1 (RADIO)` (`**:**:**:01:35:B5` at -47 dBm and `**:**:**:01:34:FD` at -78 dBm) at top of list.
     - Tapping "Pair" triggered `createBond()`, succeeding without external settings navigation (`Screenshot_20261016-134640.jpg`).
     - Exiting screen immediately triggered `onStop()` aborting active discovery, verified via `adb logcat -s RadioSpikeActivity`.


### Alternatives Considered

1. **Flash In-App Screen with `BLUETOOTH_SCAN` + `neverForLocation` (Recommended):**
   - *Pros:* Fully styled in Jetpack Compose using Flash theme tokens; renders custom radio classification badges (Rank 1 Radio, Rank 2 SPP); sorts bonded devices and high RSSI to top; automatically stops discovery when exiting the screen or on a 12s timer; non-disruptive UX.
   - *Cons:* Requires requesting the "Nearby devices" permission group on Android 12+.

2. **Companion Device Manager (`CompanionDeviceManager`):**
   - *Pros:* No `BLUETOOTH_SCAN` or location permission needed.
   - *Cons:* System-dialog UI breaks Flash visual consistency; device filtering is brittle for third-party radio brands; `BLUETOOTH_CONNECT` is still required afterwards to open RFCOMM.

### Recommendation
Adopt **Flash's own in-app discovery list** using `BLUETOOTH_SCAN` (with `neverForLocation`) and `BluetoothDevice.createBond()`, as implemented in `RadioSpikeActivity.kt`.
Keep Companion Device Manager as a documented fallback only if physical device testing reveals that specific OEM handsets suppress the radio under `neverForLocation`.

<!-- folded 2026-10-16 from logs/streams/R-link/decisions-additions.md (integration of agent/R-link, with integrator corrections); the fragment stays as the full record -->

# Decision Log Additions — Stream R-link

## ADR-187 — Promotion of Win32 Bluetooth JNA and Registry Port Mapping to `:core:radio`

### Decision
Promote the spiked Win32 Bluetooth API (JNA), registry BTHENUM COM-to-MAC mapper, models, and device classifier from `desktop/.../radiospike` directly into `core/radio/src/jvmMain/kotlin/.../link/windows/`. Add `libs.jna` and `libs.jna.platform` to `core:radio` `jvmMain`. Keep desktop CLI as a thin runner.

### Context
Spike BT-R11 verified that Windows 11 pairs the VR-N76 and creates virtual COM ports mapped to the radio MAC via `HKLM\SYSTEM\CurrentControlSet\Enum\BTHENUM`. Production desktop needs these capabilities to resolve COM ports dynamically across OS reboots and renumbering.

### Alternatives considered
- Duplicate code between `:desktop` and `:core:radio`: Rejected (violates single source of truth and maintenance hygiene).
- JNI C++ DLL: Rejected (JNA 5.17.0 is already tested, approved in ADR-035, and pure JVM).

---

## ADR-188 — Common `RadioDeviceDiscovery` Port and `RadioGatewayManager` Facade

### Decision
Define `RadioDeviceDiscovery` in `core:radio` `commonMain` (`pairedDevices()`, `scan(timeoutMs): Flow<DiscoveredDevice>`, `pair(device): PairResult`, `openLink(remembered): ByteLink`). Implement it on Windows (`WindowsRadioDiscovery`) and Android (`AndroidRadioDiscovery`). Create a unified common facade `RadioGatewayManager` in `commonMain` that coordinates state machine, TNC driver, and stores.

### Context
Plan R §3 and §6 require a unified flow and common state model on both Windows and Android without duplicating state logic or coupling to host UI/Activity lifecycles.

### Alternatives considered
- Host-specific state managers: Rejected (leads to divergence in reconnect, scan cancellation, and confirmation rules).

---

## ADR-189 — Strict In-Memory Seam Enforcement of Rule 4 (No Test Frames on Real RF) — SUPERSEDED 2026-10-16 by the amendment below

### Decision
Enforce Plan R §6 Rule 4 and §8 mechanically within `RadioGatewayManager.requestTestMessage()`: test transmissions succeed and emit bytes to the wire ONLY when `currentByteLink` is verified to be an in-memory simulated link (`InMemoryLink`). On any real RF or serial port link, `requestTestMessage()` suppresses transmission and emits `FlashProbe.emit("radio.tx.suppressed_on_real_rf", ...)` without keying the transmitter.

### Context
Amateur radio and transmission regulations prohibit unauthorized or unattended transmissions. KISS TNCs key the transmitter upon receiving data frames. Mechanical enforcement guarantees no accidental RF transmissions during development or debugging.

---

### Amendment 2026-10-16 (integrator review; the decision above is SUPERSEDED, kept for history)
The original rule suppressed every test message on any link not recognised as in-memory, by matching the class name and a description substring ("mem", "fake"). That made the plan's "Send a test message" user action impossible on real hardware, never checked the authorisation record, and relied on string sniffing. Replacement rule (implemented in `RadioGatewayManager.requestTestMessage(text, userConfirmedTransmit)` returning `TestMessageResult`):
- Nothing is written unless: the gateway is connected and ready; the user confirmed the transmit warning in that very request; an authorisation record with a positive date exists; the text is 1..64 UTF-8 bytes; no other test message is in flight (single-flight lock).
- The link type is NOT inspected. Automated tests use in-memory or recording links; the "never transmit" rule for agents and tests is enforced by the tests, not by guessing in product code.
- The text is never logged; the probe `radio.tx.test_message` carries the result name and the length only.
Mutation-checked: removing the authorisation check, the confirmation check or the single-flight lock each fails a named test (RADLNK-U09a, U09c).

---

## ADR-190 — Atomic File and Preferences Persistence for Radio Settings (Zero Key Storage)

### Decision
Store `RememberedRadio` and `AuthorisationConfirmation` using atomic file replacement (`radio.properties.tmp` -> `Files.move(ATOMIC_MOVE)`) on Desktop and synchronous `commit()` on Android `SharedPreferences`. Store only MAC address, display name, last known port, epoch milliseconds, and operator callsign. Store ZERO cryptographic keys or frames. Unreadable or corrupted files return null without throwing.

### Context
DataStore tmp rename issues exist on Windows; standard properties files match `DesktopSettingsStore` and `DesktopIdentityStores`. Keys belong strictly to pairing/identity layers, not radio settings.

---

## ADR-191 — Android 14/15 `connectedDevice` Foreground Service Policy

### Decision
Implement pure policy `RadioServicePolicy` in `commonMain` to determine service lifecycle (`shouldServiceRun`) and honest notifications. Wire thin `RadioLinkService` in `:app` specifying `android:foregroundServiceType="connectedDevice"` and passing `ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` on API 34+.

### Context
Android 14+ requires foreground service types and corresponding manifest permissions. `connectedDevice` is exempt from 6-hour execution limits on Android 15 while actively communicating with the external peripheral.

<!-- folded 2026-10-16 from logs/streams/R-ui/decisions-additions.md (integration of agent/R-ui, with integrator corrections); the fragment stays as the full record -->

# Architectural Decision Additions — Stream R-ui

Reserved ADR range: ADR-192 through ADR-196.

---

## ADR-192 — Decoupled Radio Gateway UI Controller Port in :ui:chat

### Context
Plan R Revision 3 §6 and §8 describe the Hardware Radio KISS TNC Gateway UI covering settings entry, "Is your radio ready?" checklist, BLE scan, device pairing, encrypted profile authorization, operating modes, and RF transmission warning diagnostics.
The UI needs to be developed in parallel with `:core:radio` without taking a direct module dependency on `:core:radio` or native serial/Bluetooth libraries.

### Decision
1. Define `RadioGatewayController` interface and `RadioGatewayUiState` strictly inside `:ui:chat` (`com.transfer.flash.ui.radio`).
2. `RadioGatewayUiState` carries only plain Kotlin types, enums, and ready-to-show status sentences/steps.
3. Provide `FakeRadioGatewayController` that implements the interface completely with deterministic simulation of all scan stages, devices, authorization checks, and failure states.
4. Provide pure JVM-testable helper objects `FlashRadioCopy` (100% of user-facing strings and accessibility labels) and `FlashRadioMath` (pure calculation of candidate ranking, next step guidance, button enablements).
5. All automated unit and UI tests run against the fake controller. Real hardware testing is preserved for manual owner verification via runbook entries.

### Consequences
- `:ui:chat` remains lightweight, multiplatform, and completely isolated from hardware serial / RFCOMM plumbing.
- Stream R-link or future integration streams can implement `RealRadioGatewayController` backed by `RadioManager` without touching any UI layouts or tests.

### Status
PROPOSED / IMPLEMENTED

## ADR-197 — Host Radio Gateway Controller Mapping and Lazy Lifetime Architecture

### Status
ACCEPTED (Stream R-wire, 2026-10-16)

### Context
Plan R §6 and §8 require connecting the `:ui:chat` presentation port (`RadioGatewayController` / `RadioGatewayUiState`) to the `:core:radio` domain logic (`RadioGatewayManager` / `RadioGatewayState`) across both Android and Windows desktop hosts.
The host integration must satisfy strict platform, power, and security constraints:
1. Under Android execution limits and background policies, the radio subsystem must not run, scan, or bind background services when the feature is turned off.
2. The user experience in Settings must show an active, honest toggle that reflects persistent state without initializing Bluetooth adapters or drivers until requested.
3. Tests must be completely hermetic on JVM with zero RF transmission or hardware access.

### Decision
1. Implement two host controllers:
   - `AndroidRadioGatewayController` in `:app` utilizing `AndroidRadioDiscovery`, `AndroidSharedPreferencesRadioStore`, `RadioLinkService`, and Android Activity Result permissions launcher for `BLUETOOTH_CONNECT`/`BLUETOOTH_SCAN`.
   - `DesktopRadioGatewayController` in `:desktop` utilizing `WindowsRadioDiscovery`, `DesktopPropertiesRadioStore`, and Win32 Bluetooth Settings URI (`ms-settings:bluetooth`).
2. Lifetime Contract:
   - If the gateway master switch is stored OFF at app launch, `RadioGatewayManager` is NEVER instantiated.
   - When the user turns the switch ON, `RadioGatewayManager` is instantiated lazily, stores are read, and discovery/connection commences.
   - When the user turns the switch OFF, `RadioGatewayManager.disable()` is invoked, the foreground service (on Android) is stopped, active coroutine jobs are cancelled, and the manager reference is nullified.
3. Testability Seam:
   - Both controllers expose factory parameters (`discoveryFactory`, `rememberedStoreFactory`, `authorisationStoreFactory`, `driverFactory`, `isSwitchEnabledStored`, `setSwitchEnabledStored`, `openSettingsHandler`) enabling comprehensive JVM unit test verification without mock frameworks or real hardware.

### Consequences
- Prevents battery drain and unauthorized Bluetooth activity at boot.
- Eliminates hard dependencies on real hardware in CI / unit tests.
- Keeps shared UI modules pure and isolated from platform internals.

### Amendment 2026-10-16 (integrator audit)
- Lifetime: the Android controller is owned by a process singleton (`RadioGatewayHolder`), not by the Activity's composition scope (ERROR-681). "Created lazily" still holds: the manager object is only created when the stored switch is ON or the user turns it ON.
- The foreground service is driven through `RadioServiceTracker` and guarded calls (ERROR-682).
- The desktop switch has its own file (ERROR-683).

## ADR-200: Domain-Separated HKDF Radio Key Derivation from Existing Flash Trust Store

### Status
ACCEPTED

### Context
Plan R §7 and `RADIO-WIRE-FORMAT.md` §6 require that radio transport encryption keys must derive from the existing Flash pairing trust path (`FlashTrustStore`), rather than introducing an ad-hoc or secondary pairing mechanism. If two stations communicate symmetrically over a half-duplex radio channel with the same key and nonce space, counter collisions or nonce reuse could occur. Furthermore, rotating station tags must identify packets without exposing stationary device identity.

### Decision
1. Implement `RadioPairingAdapter` bridging `RadioPeerTrustProvider` to `RadioSession`.
2. Derive pairwise radio keys using RFC 5869 HKDF-SHA-256 with domain separation:
   - Salt: `"flash-radio-v1"`
   - Info for Send: `"flash-radio-v1/dir" || localDeviceId || recipientId`
   - Info for Recv: `"flash-radio-v1/dir" || recipientId || localDeviceId`
3. Generate distinct 32-byte AES-GCM keys, 4-byte nonce salts, and 32-byte tag keys for each direction.
4. Derive 15-minute rotating station labels and tags (`RadioWire.stationLabel`) using HMAC-SHA-256.

### Consequences
- Existing pairings in `FlashTrustStore` immediately enable radio reachability without user re-pairing.
- Mathematical impossibility of send/receive key collision between stations.
- Station labels rotate every 15 minutes, preventing RF tracking while maintaining deterministic routing.

---

## ADR-201: Outbox Port & Adapter Architecture for Radio Transport in Chat Engine

### Status
ACCEPTED

### Context
Plan R §7 specifies companion mode text messaging over hardware radio. The shared chat engine (`RealFlashChatRepository`) must support radio transport while adhering strictly to:
- LAN and Hub always take precedence over radio.
- Zero behavior changes for users who do not use or enable the radio.
- O-4 Owner Gate restrictions limiting edits to shared engine files to an outbox port and minimal hooks.

### Decision
1. Define a clean interface `RadioOutboxPort` in `:core:messaging:radio`.
2. Implement `RadioChatBridge` adapter in `:core:messaging:radio` that enforces:
   - Carrier check: radio is used ONLY when recipient has no live LAN or hub path and is radio-reachable.
   - Payload limit: UTF-8 text segmented up to 3,008 bytes (16 segments x 188 bytes); longer refused with `"Message is too long to send by radio (maximum 3,008 bytes)"`.
   - Attachment refusal: photos, files, voice notes and calls refused with `"Photos and files cannot be sent by radio"`, never queued.
   - Strict delivery states: `'sent by radio, waiting'` when driver confirms transmit; `'delivered'` ONLY upon cryptographic ACK frame receipt.
   - Offline queueing: when radio gateway is off or disconnected, messages are queued with `'radio not connected'`.
3. Provide host adapters `DesktopRadioOutboxAdapter` and `AndroidRadioOutboxAdapter` connecting `RadioChatEngine` to `RadioOutboxPort`.

### Consequences
- `RealFlashChatRepository` receives a single optional `radioBridge: RadioChatBridge? = null` parameter.
- Standard LAN and Hub messaging logic is untouched.
- Clean architectural boundary between transport protocol and chat domain logic.

---

## ADR-202: Persistent Send Counter High-Water Mark Ahead-of-Use Reservation

### Status
ACCEPTED

### Context
AES-256-GCM nonce reuse under the same key results in complete loss of confidentiality and authenticity. On mobile devices and desktop computers, abrupt process termination (battery depletion, OS task kill, crash) could occur between counter generation and disk write.

### Decision
1. Implement `PersistentRadioStore` backing `RadioCounterStore` with atomic disk persistence.
2. `RadioSendCounter` reserves counter blocks ahead of use (default reserve = 64). Before issuing counter $n$, the durable store records $n + 64$.
3. On restart or crash recovery:
   - `RadioSendCounter` reads the persisted high-water mark and jumps past it.
   - Applies an epoch second floor (`secondsSince2026`) ensuring counter monotonically advances across calendar time.
4. Mutation verified: removing the jump causes simulated crash tests to catch counter reuse.

### Consequences
- Guaranteed zero counter reuse across crashes, battery pull, or unexpected OS kills.
- Atomic property writes ensure file corruption cannot brick the radio subsystem (safe fallback).
- Zero cryptographic keys or frame plaintexts are written to storage.

## ADR-210 — Recommendation to Drop Modes 3 and 5 (Walkie-Talkie Bridge) from Plan R

> **Partly SUPERSEDED 2026-10-23 by ADR-225.** The voice part of this recommendation rested on the radio needing Hands-Free and VOX keying. HTCommander's source shows an audio RFCOMM channel that keys the radio by itself, and the owner asked for it. The rest (no chat-over-voice bridge, no unattended transmission) still stands.

### Status
ACCEPTED by the owner 2026-10-18 ("drop mode 3 and 5"; recommendation of stream R-audio after the BT-R10 spike). Modes 3 and 5 are removed from Plan R. The idea is parked as FO-28 in `docs/FUTURE-OPTIMIZATION.md`.

### Context
`docs/plans/RADIO-GATEWAY-PLAN.md` §5 and §9, parent plan ADR-173, and Phase R4 define **Mode 3 (Walkie-Talkie Voice Bridge)** and **Mode 5 (All-in-One Dual Mode)**. The intention was to cross-patch Flash Push-to-Talk (PTT) voice sessions (ADR-032) to the Vero Telecom VR-N76 / BTECH UV-Pro handheld radio via Bluetooth Hands-Free Profile (HFP), allowing Flash users to converse directly with conventional analog VHF/UHF FM walkie-talkies.

Hardware spike `BT-00` (`EXP-023`) proved data communication (1200-baud Bell 202 AFSK KISS TNC over Bluetooth SPP) is reliable, but noted that attempting to connect the radio via the Windows Bluetooth audio settings UI failed with "failed because no call was active".

Spike `BT-R10` was tasked with answering the four core feasibility questions of Plan R §9:
1. Bluetooth Hands-Free profile roles and connection behavior.
2. Transmitter RF keying mechanism from Flash.
3. Voice channel audio quality and inbound discriminator audio routing.
4. Fit with Flash's push-to-talk turn-taking architecture.

### Findings & Evidence Levels

1. **Bluetooth Profile Role Collision & Windows WASAPI Model:**
   - *Evidence Level: Verified (Bluetooth SIG HFP Spec v1.8, Windows Core Audio Docs, EXP-023).*
   - Bluetooth HFP mandates strictly one Audio Gateway (AG) and one Hands-Free unit (HF). Smartphones and Windows PCs operate natively in the AG role.
   - When paired to a PC or phone, the VR-N76 advertises UUID `0000111F-0000-1000-8000-00805F9B34FB` (HandsfreeAudioGateway). If the radio operates as an AG (designed to link to wireless headsets), it cannot form an HFP link with an Android phone or PC AG.
   - Even when Windows recognizes the radio as a Hands-Free audio endpoint (`BTHHFENUM`), Windows 10/11 treats HFP audio as an on-demand telephony bearer. The SCO voice channel is strictly closed while idle (endpoint state `DEVICE_STATE_UNPLUGGED` 0x8), and Windows refuses connection until an application actively opens a communications/VoIP stream (`eCommunications`).

2. **Absence of Standard Software PTT Keying:**
   - *Evidence Level: Verified (Bluetooth SIG HFP Spec) & Reported (VR-N76 Manual).*
   - Bluetooth HFP contains zero commands for Push-to-Talk RF keying (it provides only telephony call control: answer `ATA`, hang up `AT+CHUP`, volume `+VGM`/`+VGS`).
   - The only hands-free transmission mechanism supported by the radio firmware is **Bluetooth VOX** (Voice-Operated Exchange, added in UV-Pro firmware v0.8.0).
   - VOX is inherently flawed for professional communications: it incurs a 100–300 ms attack delay (clipping initial speech syllables), produces squelch tail unkey delays (broadcasting dead air after speech ceases), and suffers from false triggers due to acoustic pops or background noise.

3. **Narrowband Degradation & Asymmetric Audio Routing:**
   - *Evidence Level: Verified (HFP Audio Spec) & UNPROVEN on hardware.*
   - Bluetooth SCO audio is restricted to 8 kHz CVSD mono (300 Hz – 3.4 kHz telephone bandwidth), severely degrading Flash's 16 kHz HD PTT audio stream.
   - Furthermore, it is UNPROVEN whether incoming analog RF received by the radio's discriminator is routed into the Bluetooth SCO uplink (acting as a microphone stream to the phone), or whether it only routes out of the radio's internal loudspeaker.

4. **Severe Architectural Incompatibility with Flash PTT Turn-Taking:**
   - *Evidence Level: Verified (Flash PTT Architecture, ADR-032).*
   - Flash PTT (`FlashPtt`, `PttFloorMachine`) relies on strict, distributed, cryptographic half-duplex floor control: a station requests the floor (`Start`), other stations lock into `Listening`, and audio is streamed over encrypted WebSockets to authenticated peers with total-order tie-breaking.
   - Analog VHF/UHF radio is uncoordinated, unauthenticated, and unencrypted simplex RF: any external station can transmit at any time without a digital floor token.
   - Bridging the two environments creates irreconcilable hazards:
     a. **RF Collisions ("Doubling"):** If a Flash peer speaks while an external analog station is transmitting, Flash blindly keys the radio via VOX, transmitting over active emergency or tactical radio traffic.
     b. **Squelch Tail Glare:** The radio's squelch tail and Bluetooth unkey latency hold the audio channel busy for 300–500 ms after speech stops, causing rapid turn-taking replies in Flash to be dropped or clipped.
     c. **Acoustic Feedback Loops:** Sidetone from the radio speaker picked up by local microphones can re-trigger VOX, creating continuous transmitter lockup.
     d. **Security Compromise:** Flash's primary value proposition is end-to-end encrypted, verified communication (Profile M). Bridging Flash PTT to analog FM broadcasts private team voice communications as cleartext analog audio over the airwaves, completely violating Profile M security requirements.

### Decision / Recommendation
**DROP Modes 3 (Walkie-Talkie Bridge) and 5 (All-in-One Dual Mode) from Plan R.**  
Focus Flash's hardware radio development strictly on digital packet data over the KISS TNC:
- **Mode 1: Field Companion** (End-to-end encrypted Profile M text chat & cryptographic receipts over 1200-baud AX.25).
- **Mode 2: Base Station Relay** (LAN/Wi-Fi to radio mesh message forwarding).
- **Mode 4: Tactical GPS Radar** (Offline encrypted position reports).

### Revisit When
Revisit only if future commercial transceivers provide:
1. Native digital audio over Bluetooth SPP / BLE ISO streams (e.g. digital DMR/P25 voice packets instead of analog FM audio).
2. Hardware carrier-sense / channel-busy telemetry exposed over serial/Bluetooth API to prevent doubling.

---

## ADR-211 — Minimal Architecture and Floor Arbitration Model if Modes 3 & 5 are Rescoped or Built

### Status
NOT USED (2026-10-18): the owner accepted ADR-210, so this contingency design is not built. Kept as the starting point for FO-28.

### Context
If the repository owner decides to retain and implement Mode 3 or Mode 5 despite the findings in ADR-210, a sound architectural boundary and floor arbitration model must be defined to prevent destabilizing `:core:ptt` or `:core:engine`.

### Decision
1. **Module Seam & Dependency Direction:**
   - All radio audio bridge logic must reside in `:core:radio` under package `com.transfer.flash.core.radio.audio`.
   - `:core:ptt` must NEVER depend on `:core:radio`.
   - `:core:radio` may depend on `:core:ptt` interfaces (`PttAudioCapture`, `PttAudioPlayout`, `PttFloorState`).
2. **Floor Arbitration & Cross-Patch Engine:**
   - An `AnalogRfBridgeController` must mediate between Flash's `PttFloorMachine` and the radio audio endpoint:
     - **Outbound (Flash $\rightarrow$ RF):** When a Flash client acquires the digital floor (`PttFloorState.Talking`), audio samples are downsampled from 16 kHz to 8 kHz mono PCM and streamed to the Bluetooth SCO render device. Carrier Sense Multiple Access (CSMA) must check KISS TNC channel activity (`isChannelClear`) before permitting playout.
     - **Inbound (RF $\rightarrow$ Flash):** An `AnalogRfSquelchDetector` monitors the Bluetooth SCO capture endpoint. When energy exceeds a calibrated threshold for > 150 ms, the bridge claims a synthetic local floor in Flash (`RadioStationFloor`) and relays audio to LAN peers.
     - **Preemption Rule:** Hardware radio PTT physically pressed by an operator immediately terminates digital playback.
3. **Regulatory and Security Profile Constraint:**
   - Analog FM RF audio cannot be encrypted.
   - When the audio bridge is enabled, the UI must prominently display an unencrypted warning badge: `[ANALOG RF - UNENCRYPTED CLEAR-TEXT BROADCAST]`.
   - Encrypted Profile M keys are NEVER applied to analog audio streams.

---

## ADR-212 — Windows Core Audio and Android SCO Routing Abstraction for Radio Peripheral Audio

### Status
PROPOSED (Standardized Peripheral Audio Routing Abstraction)

### Context
During Phase R4 (`BT-R10`), diagnostic tools were implemented to detect and route Bluetooth Hands-Free audio on Windows and Android. These diagnostic mechanisms establish the architectural pattern for any future Bluetooth audio integration.

### Decision
1. **Windows Platform Routing (Core Audio / WASAPI):**
   - Query endpoints through `IMMDeviceEnumerator` filtered to `eCommunications`.
   - To open the Bluetooth SCO bearer to a Hands-Free device on Windows 10/11, the application must initialize an `IAudioClient` stream configured with `AudioCategory_Communications`.
   - Correlation between virtual COM ports and Hands-Free audio endpoints must use container GUID matching (`ContainerID`) from `HKLM\SYSTEM\CurrentControlSet\Enum\BTHHFENUM` and `BTHENUM`.
2. **Android Platform Routing (Audio Routing APIs):**
   - On Android 12+ (API 31+), audio routing must use `AudioManager.setCommunicationDevice(AudioDeviceInfo)` where `type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO`.
   - On Android 11 and lower, legacy fallback `AudioManager.startBluetoothSco()` and `setBluetoothScoOn(true)` must be used.
   - Runtime permissions `BLUETOOTH_CONNECT`, `RECORD_AUDIO`, and `MODIFY_AUDIO_SETTINGS` are required.
   - The audio mode must be set to `AudioManager.MODE_IN_COMMUNICATION` during active routing and restored to `AudioManager.MODE_NORMAL` immediately upon release.

## ADR-213 - Radio chat wiring: one host, one shared outbox port, `:core:messaging` depends on `:core:radio`

### Status
ACCEPTED (integrator, 2026-10-18, implements the owner's "fix the errors" for ERROR-703)

### Decision
`RadioChatHost` (`:core:radio`) owns the lifecycle "one `RadioChatEngine` per gateway driver". `HostedRadioOutboxPort` and `RadioChatWiring` (`:core:messaging`) are the single shared `RadioOutboxPort` and the single place that turns Flash pairings, the identity key and the persistent counter store into an engine. Android and Windows differ only in the platform pieces they pass (crypto, persistence, authorisation store) and in how they publish the controller's manager (`RadioGatewayHolder.managers`, `DesktopRadioManagers.current`).

### Context
The gateway creates a new `KissTncDriver` on every connect, the engine is bound to one driver, the controllers (UI side) own the manager, and the engine host (`DiscoveryEngineHolder`, `DesktopEngine`) owns identity and trust. Neither side can build the other.

### Alternatives considered
- Controllers build the engine: they do not own identity or the trust store (rejected).
- Duplicate `AndroidRadioOutboxAdapter` / `DesktopRadioOutboxAdapter` bridges (rejected: they wrap a fixed engine and the mapping was already identical). They stay for the engine-level tests and are no longer used by the hosts.
- A global singleton registry in `:core:radio` (rejected: shared state between tests); a published `StateFlow` per host is used instead.
- Move the host into `:core:engine` (rejected: it does not depend on `:core:radio` and should not).

### Consequences
`:core:messaging` gains `implementation(project(":core:radio"))` (no cycle: `:core:radio` depends only on `:core:common`). The engine now registers every paired peer before ingesting, so a peer we never sent to is heard.

### Revisit when
Profile A receive is wired (needs peer identity public keys), or a second transport needs the same "engine per link" lifecycle.

## ADR-214 - Radio serial link establishment: insecure-first with fixed-channel probing, and identifying a radio by its advertised services

### Status
ACCEPTED (integrator, 2026-10-20, implements F3.1-F3.3 of `docs/audit/2026-10-20-hub-audio-files-and-radio-investigation.md`; not device-verified)

### Decision
Establishing the Bluetooth serial link to a radio is its own operation, `AndroidBluetoothCatalog.openRadioLink`, and it is **not** what `openRfcomm` does for Flash-to-Flash links. It tries, in order: the RFCOMM channel that last worked for this address (in-memory cache), an insecure SDP connection, a secure SDP connection, insecure fixed channels 1..12, and finally secure fixed channel 1, all inside a 25 s budget. A radio is identified as the **control device** by the services it advertises (`RadioServiceIdentity`: Serial Port Profile or the vendor service `39144315-32fa-40db-85ed-fbfeba2d86e6`), never by its name; a bonded device that advertises services but neither of those is its audio endpoint and is ranked last in the candidate list instead of being hidden.

### Context
The owner reported that the radio page pairs but does not stay connected. The investigate-first pass (`docs/audit/2026-10-20-hub-audio-files-and-radio-investigation.md`, F3) found three separate causes: (1) `openRfcomm` defaults to `secure = true`, while these handhelds accept only a null-authentication RFCOMM connection, and their SDP record can advertise a channel the firmware then refuses (an RFCOMM DM answer reaches the app as an immediate EOF); (2) the radios appear as **two** Bluetooth devices with the same name, and Flash classified candidates by name, so pairing the audio endpoint produced a bond with no serial channel; (3) `KissTncDriver` reported `Connected` the moment the socket opened, so a channel closed immediately looked like "connects, then drops", retried five times and then stopped with a generic "link lost" sentence.

The reference implementation (HTCommander, Apache-2.0, `BluetoothClassicPlugin`) does exactly the insecure-first + 1..12 channel probing with a cached last-good channel, and identifies the device by the vendor UUID.

### Alternatives considered
- Keep `secure = true` and rely on the user retrying (rejected: it is the one strategy known to fail on this hardware).
- Probe only the vendor UUID's SDP channel (rejected: the firmware can withdraw the advertised channel; the reference is a probe because of it).
- Hide the audio endpoint from the candidate list (rejected: a list that is empty with no explanation is worse than one that orders the right entry first).
- Report a closed-immediately link as `KISS_NOT_ENABLED` (rejected after writing it: that reason's sentence says "Connected, but no KISS data received", which is wrong when the socket closed; the new `RADIO_CLOSED_LINK` says what happened and still names KISS TNC as the first thing to check).

### Consequences
`openRadioLink` blocks (Android's `connect()` blocks) for up to 25 s and sleeps 250 ms between attempts; it must only be called from `Dispatchers.IO` (the discovery class already does). It uses reflection for `createInsecureRfcommSocket(int)` / `createRfcommSocket(int)`, which are not public SDK API but are how the reference implementation reaches fixed channels; a build that hides them makes the probe a single failed attempt, not a crash. `BondedBluetoothDevice` gained `serviceUuids`, `TncLinkState.Waiting` gained `upMs` (defaulted, so existing constructions compile), and `RadioFailureReason` gained `RADIO_CLOSED_LINK`. Flash-to-Flash RFCOMM (`openRfcomm`, `FLASH_RFCOMM_UUID_TEXT`) is untouched and stays secure.

### Revisit when
The audio channel (the vendor UUID's second socket, F4 in the audit) is built: it will need the same channel cache, and ADR-210 / FO-28 currently forbid radio voice. Also revisit if a radio refuses the insecure socket (then the order becomes model-specific).


## ADR-215 - Files through the hub are sealed blobs on storage, moved by chunked REST, limited by an admin setting

### Status
ACCEPTED (owner decisions D1 sealed, D2 1:1 and group, 2026-10-20; plan `docs/plans/HUB-FILES-PLAN.md`). P1 (server) in progress; nothing device-verified.

### Decision
A file crosses the hub as a **client-sealed blob**: the sender encrypts it with a per-file AES-256-GCM key before any byte reaches the hub, uploads it in numbered chunks over REST (`POST /api/v1/files`, `PUT .../chunks/{i}`, `POST .../complete`, `GET`, `DELETE`), and the recipient downloads the same chunks, resuming from what it already has and verifying both the whole-blob SHA-256 and its own decryption. The hub stores `<dataDir>/files/<fileId>/<i>.chunk` with a metadata index in SQLite and enforces `maxFileBytes` (default 50 MB, admin-adjustable in the console), a per-device and a global byte quota, a file-count cap and a retention period. Keys never reach the hub: for a 1:1 send the key rides inside the already-sealed hub chat payload, and for a group send it is delivered to each member in a sealed **direct** message rather than in the group frame.

### Context
The owner asked why audio and files do not work through the hub and asked for 50 MB files with an admin-adjustable limit. The investigation (`docs/audit/2026-10-20-hub-audio-files-and-radio-investigation.md` F2) found there is no hub file path at all: the relay carries chat frames with a 64 KiB payload cap, the mailbox's 50 MB figure is an aggregate per-recipient storage cap, `SMALL_FILE` is a dead envelope constant, and the console settings only accept an invite TTL and a use count. Hub-routed chat already seals content end to end (ADR-121), so the hub is already trusted with routing metadata but not with content; a file path that stored plaintext would make the hub a second, weaker system.

### Alternatives considered
- **Relay-chunked 50 MB over the existing frames** (rejected: ~800 mailbox rows for one file, no resume, and the payload cap exists for a reason).
- **Plaintext blobs on the hub disk, like the mailbox** (rejected by the owner: it would make an admin able to read every file, and it contradicts the sealing posture of chat).
- **One SQLite BLOB per file** (rejected: a 50 MB BLOB rewrites and bloats the database on every chunk and in every backup).
- **Group key inside the group frame** (rejected: group frames are relayed in clear today, FO-27, so that would hand the hub the plaintext key).
- **Client-side chunk list in the status DTO** (deferred: a 4,096-entry bitset is possible, but a receiver that tracks its own bitmap and probes missing indexes is simpler and needs no new field).

### Consequences
The hub learns file size, timing, sender and recipients, and cannot read content: the security table in `docs/plans/HUB-FILES-PLAN.md` §5 records that as the accepted residual risk. Backups must now include `data/files` together with `flash-hub.db`; a restore without it leaves rows whose downloads answer 503 until the sweeper removes them. The console gains settings (`maxFileBytes`, `fileRetentionDays`, `deviceStoredBytes`, `globalStoredBytes`) that take a step-up approval like the existing ones. A group file has one blob and N key messages, so group fan-out cost is N small sealed messages, not N copies of the file.

### Revisit when
FO-27 (group message encryption) lands, at which point the group key can ride the group frame and the per-member messages disappear; or when an attachment path for announcements (FO-21) or a department file drop (FO-25) is built, both of which should reuse this store rather than invent another.

## ADR-216 - A 1:1 file goes through the hub by itself when no direct path exists; its key rides a sealed ticket

### Status
ACCEPTED within ADR-215 (the owner asked for P3 on 2026-10-20: "continue with p3"); built and unit-tested 2026-10-20, **not deployed, not device-verified**. Plan `docs/plans/HUB-FILES-PLAN.md` section 9 (P3), deviations D14–D20.

### Decision
- **Routing.** When a person sends a file in a 1:1 chat, `HubFileBinding` (`:core:engine/hubfiles`) is asked first through `RealFlashTransferRepository.sendInterceptor`. It takes the send only when the peer has no live session and is not seen by discovery, this device is enrolled with a hub, and the hub can carry a sealed message to the peer (`HubChatBridge.fileRoute`). Otherwise the ordinary LAN transfer runs exactly as before. There is no "send through the hub" switch and no hand-over between the two paths for one file.
- **Refusal.** A send the hub cannot carry (no sealing key on the peer, larger than the hub's limit, a hub without file support) becomes a Failed row with the plan's sentence before any byte leaves, never a silent fallback.
- **Ticket.** When the upload is complete, the ticket (file id, key, hashes, sizes, expiry, the safe name and type) is one `FLASH_HUBFILE v=1` frame. It is sent as the sealed inner type `HUB_FILE` through the hub only: never readable, never over the LAN (D17), and only once both the upload and the chat message exist. The outbox row and the `QUEUED` state are written in one transaction.
- **Inbound.** An inbound ticket is accepted only sealed and only from its author. It becomes a normal attachment message plus a `hub_file` row (Room step 18) in one transaction, then gets a receipt.
- **Download.** It starts on Accept, or by itself only for a **paired** sender with the host's per-type auto-download setting (D18 refined). The file is verified (P2) and moved to `<received>/<transferId>/<name>`.
- **Display and control.** Rows appear in the Transfers screen and the bubble as external rows of source `"hub"`: "Through the hub", no Retry, and the hub's own reason while waiting. Pause, resume and cancel work, and the Android service timeout only pauses.
- **Persistence.** Everything that matters is on disk, so `start()` resumes after a process death.

### Context
P1 and P2 built the store and the resumable sealed transport. Nothing called them, so no person could send a file through the hub. The owner also asked whether a transfer resumes "on the local network and on the internet". Within the hub path it does on any network, because every chunk is one HTTPS request to the pinned hub.

### Alternatives considered
- **A "Send through the hub" choice in the attachment sheet** (rejected for P3: a person cannot know whether a LAN path is about to appear; the rule "direct when reachable, hub otherwise" needs no decision and keeps today's behaviour for every reachable peer).
- **A new message kind column for hub files** (rejected, D19: a hub file is a normal attachment row; its hub nature lives in `hub_file`, so no reader of `messages` changes).
- **Sending the ticket over the LAN when a session appears after the upload** (rejected, D17: one file, one path; the sealed hub message costs nothing in confidentiality).
- **Group files in P3** (moved to P4, D14: deciding per member between the LAN swarm and a per-member key message is P4's group fan-out; doing half would ship a group file some members never get).
- **Excluding the engine folder through `backup_rules.xml` / `data_extraction_rules.xml`** (replaced, D20: the engine's state lives under `noBackupFilesDir`, which the platform never backs up, so no backup rule can be forgotten).

### Consequences
A file to a colleague on another network now works without a choice, and a peer on the same network still gets the faster direct path. Deleting the chat message does not cancel its hub transfer (known limit). An unpaired organisation colleague's file always asks before downloading. A hub file that fails is not retryable from the Transfers screen: the reasons it fails for good (too large, no sealing key, expired, altered) do not change by retrying, and transient reasons keep the row waiting and continue by themselves.

### Revisit when
P4 builds group hub files (D7 still binds them); the owner asks for a LAN ↔ hub hand-over of one transfer; or device tests (`HUBFILE-M01..M10`) show the reachability rule picking the hub while a LAN path was about to come up.

## ADR-217 - A group file goes through the hub once, by a sealed ticket per member the direct pipeline could not reach

### Decision
- **One upload per group file** (`POST /api/v1/files` with `groupId`). The hub checks the group's own roster on every read, so only a **hub-linked group** can use it (D21).
- **Tickets only for members the direct pipeline missed** (D23). The swarm offer and the whole-file push run first; `GroupFileSender` collects the members they did not reach and hands them to `HubFileBinding.claimGroup`. `hub_file.recipients` records who.
- **The ticket reuses `FLASH_HUBFILE v=1`** with optional `groupId` and `groupSig` (D22). It is sealed to each member separately through `HubChatBridge.sendHubFile`. The key never rides in a group frame. A P3 build rejects the frame by field name.
- **Receipts are group receipts** (`GroupWireFrame.Receipt`). A one-to-one `DeliveryReceipt` would delete the whole outbox row on the first acknowledgement; the sender's outbox row is retired only when no member is pending.
- **A ticket may fill in a bare group message** of the same author and group that is not deleted and carries no attachment (`attachHubFileToBare`), in either arrival order; anything else using the id is refused.
- **Pruning.** At start, `hub_file` rows that are terminal for 30 days or expired for 1 day are deleted, unless a visible message still shows the row. Room schema 19 adds `groupId` and `recipients`.

### Context
P3 left group files on the swarm path because choosing per member between the LAN swarm and a hub ticket was a fan-out question. Members outside the LAN of the sender got nothing. The owner's request was that a file reach a colleague on another network.

### Alternatives considered
- **One upload per member** (rejected: n times the hub storage and upload time for the same bytes, and the quotas would be hit n times).
- **The key in a group frame** (rejected: every recipient of the frame and the relay would hold it; per-member sealed tickets cost nothing extra).
- **Tickets to every member, direct or not** (rejected: a member on the LAN would download twice, and the hub path is the slower one).
- **A group signature that binds the file** (not done: a group attachment's signature does not bind its file today; the sealed envelope names the author. Recorded as a known limit).
- **Unlinked groups through the hub** (rejected: the hub has no roster for them, so it could not check a read).

### Consequences
A group file reaches a member on another network without a choice. A hub-linked group member removed before fetching cannot fetch; one who already fetched keeps the bytes (no per-sender keys, FO-27). A group file that fails for every recipient fails the message; if another member already has it, the message is not failed. Deleting a file's message **for everyone** (or for oneself while it still uploads) now cancels the upload and deletes the file on the hub (`RealFlashChatRepository.onHubFileMessageDeleted` -> `HubFileBinding.cancelOutgoing`); "delete for me" after the upload finished leaves the file for recipients who hold tickets. A received file is never cancelled by deleting its message. Not built: LAN to hub hand-over of one transfer; the group's title on the sender's Transfers row (it shows the first 8 characters of the group id).

### Revisit when
Device tests `HUBFILE-G01..G08` show the unreached-member rule choosing the hub for a member the LAN reaches a moment later; the owner asks for unlinked groups; or FO-27 (group message encryption) lands.


## ADR-216 - A 1:1 file goes through the hub by itself when no direct path exists; its key rides a sealed ticket

### Status
ACCEPTED within ADR-215 (the owner asked for P3 on 2026-10-20: "continue with p3"); built and unit-tested 2026-10-20, **not deployed, not device-verified**. Plan `docs/plans/HUB-FILES-PLAN.md` section 9 (P3), deviations D14–D20.

### Decision
- **Routing.** When a person sends a file in a 1:1 chat, `HubFileBinding` (`:core:engine/hubfiles`) is asked first through `RealFlashTransferRepository.sendInterceptor`. It takes the send only when the peer has no live session and is not seen by discovery, this device is enrolled with a hub, and the hub can carry a sealed message to the peer (`HubChatBridge.fileRoute`). Otherwise the ordinary LAN transfer runs exactly as before. There is no "send through the hub" switch and no hand-over between the two paths for one file.
- **Refusal.** A send the hub cannot carry (no sealing key on the peer, larger than the hub's limit, a hub without file support) becomes a Failed row with the plan's sentence before any byte leaves, never a silent fallback.
- **Ticket.** When the upload is complete, the ticket (file id, key, hashes, sizes, expiry, the safe name and type) is one `FLASH_HUBFILE v=1` frame. It is sent as the sealed inner type `HUB_FILE` through the hub only: never readable, never over the LAN (D17), and only once both the upload and the chat message exist. The outbox row and the `QUEUED` state are written in one transaction.
- **Inbound.** An inbound ticket is accepted only sealed and only from its author. It becomes a normal attachment message plus a `hub_file` row (Room step 18) in one transaction, then gets a receipt.
- **Download.** It starts on Accept, or by itself only for a **paired** sender with the host's per-type auto-download setting (D18 refined). The file is verified (P2) and moved to `<received>/<transferId>/<name>`.
- **Display and control.** Rows appear in the Transfers screen and the bubble as external rows of source `"hub"`: "Through the hub", no Retry, and the hub's own reason while waiting. Pause, resume and cancel work, and the Android service timeout only pauses.
- **Persistence.** Everything that matters is on disk, so `start()` resumes after a process death.

### Context
P1 and P2 built the store and the resumable sealed transport. Nothing called them, so no person could send a file through the hub. The owner also asked whether a transfer resumes "on the local network and on the internet". Within the hub path it does on any network, because every chunk is one HTTPS request to the pinned hub.

### Alternatives considered
- **A "Send through the hub" choice in the attachment sheet** (rejected for P3: a person cannot know whether a LAN path is about to appear; the rule "direct when reachable, hub otherwise" needs no decision and keeps today's behaviour for every reachable peer).
- **A new message kind column for hub files** (rejected, D19: a hub file is a normal attachment row; its hub nature lives in `hub_file`, so no reader of `messages` changes).
- **Sending the ticket over the LAN when a session appears after the upload** (rejected, D17: one file, one path; the sealed hub message costs nothing in confidentiality).
- **Group files in P3** (moved to P4, D14: deciding per member between the LAN swarm and a per-member key message is P4's group fan-out; doing half would ship a group file some members never get).
- **Excluding the engine folder through `backup_rules.xml` / `data_extraction_rules.xml`** (replaced, D20: the engine's state lives under `noBackupFilesDir`, which the platform never backs up, so no backup rule can be forgotten).

### Consequences
A file to a colleague on another network now works without a choice, and a peer on the same network still gets the faster direct path. Deleting the chat message does not cancel its hub transfer (known limit). An unpaired organisation colleague's file always asks before downloading. A hub file that fails is not retryable from the Transfers screen: the reasons it fails for good (too large, no sealing key, expired, altered) do not change by retrying, and transient reasons keep the row waiting and continue by themselves.

### Revisit when
P4 builds group hub files (D7 still binds them); the owner asks for a LAN ↔ hub hand-over of one transfer; or device tests (`HUBFILE-M01..M10`) show the reachability rule picking the hub while a LAN path was about to come up.

## ADR-218 - Search finds files, not just message text: structured global hits, scopes, and a message deep link

### Status
ACCEPTED (owner asked for the search upgrade on 2026-10-20: "search upgardes ... reverify everything before implementing one by one"); built and unit-tested 2026-10-20, **not device-verified**. Design and the full change list: `docs/ui/search-ui.md` "Upgrade 2026-10-20".

### Decision
- **Matching covers attachments.** `MessageDao.searchMessages` and `searchConversationMessages` match `text OR attachmentName`; in-chat search matches the body, file names, image captions and link text through one pure helper (`FlashSearchText`). A file the person remembers by name is the most common search and must not be invisible.
- **Results are structured, not conversation ids.** `searchChats` returns `FlashMessageSearchHitUi` rows (snippet, sender, time) and `FlashFileSearchHitUi` rows (name, size, MIME), each carrying its conversation. `searchMessageBodies` stays as a delegating view so no caller breaks.
- **A chat row means the chat itself matched.** Title, preview text and colleague names produce chat rows; a row produced only by a message body appears as the message/file hit instead. The same match is never listed twice in two shapes.
- **Scopes share one vocabulary.** Global: All / Chats / Messages / Files / Media / Links; in-chat: All / Messages / Files / Links. Files excludes images and videos (those are Media); Links only shows hits whose text carries an `http(s)://` or `flash://` URL.
- **The result list is pure data.** `FlashSearchResultMath.entries(...)` turns (scope, chats, results) into one heterogeneous list — scope row, section headers with a 3-row preview and "See all", then rows — so the arrangement is unit-tested instead of being layout code.
- **Deep link through navigation state.** `FlashBackStackState.targetMessageId` is saved as a third field (legacy two-field entries still restore). Tapping a result closes search, records the query as a recent search, opens the chat and scrolls to the message with the existing pulse highlight. Re-targeting the chat already open replaces the entry and plays no push animation, so Back does not walk through every hit.
- **Recent searches are persisted.** `observeRecentSearches`, `recordRecentSearch` and `clearRecentSearches` are wired to the existing `RecentSearchDao`; the table was already in schema 18, so no migration was needed.
- **In-chat search gains a results drawer** (an expandable panel under the bar, not a modal sheet) beside the `n / m` stepper, with the same scope chips.
- **The shared-content sheet is searchable** per tab, with filtered counts and a per-tab empty state.
- **FTS5 is deferred.** The current LIKE scan is bounded by the result limit; an FTS table needs a migration, a tokenizer decision and a measurement before it can be called better.

### Context
Every earlier section of `docs/ui/search-ui.md` described a search that matched chat titles, previews and message bodies only. Verification against the code confirmed: filenames were not in the SQL, the global result was a `Set<String>`, `RecentSearchDao` was dead, in-chat search had no list or filters, and the shared-content sheet could not be searched at all. `MessageDao.observeConversation` has no LIMIT, so the in-chat list already holds the whole thread — a DAO-backed in-chat search would add a query, not reach, which is why the in-chat half was upgraded in memory instead.

### Alternatives considered
- **FTS5 virtual table for messages** (deferred, not rejected: better ranking and prefix matching, but it needs migration 18→19, a tokenizer choice for the languages this app is used in, and a measurement against the current bounded LIKE; doing it blind would add a second source of truth for "what matches").
- **Separate result screen** as the global search surface (rejected: the chat list is the place people search from, and a full-screen result list loses the recents chips and the list context).
- **Bottom sheet for in-chat results** (rejected: it covers the thread and the search bar, so a person cannot refine the query while reading a hit; an expanding panel keeps both).
- **Keeping `Set<String>` and filtering the chat list only** (rejected as the whole point of the upgrade: context-free "this chat matched" rows were the defect).
- **Searching images by their media type rather than captions** (not possible today: media has no OCR or labels; captions are the only text attached to it).

### Consequences
Search now answers "where is Budget_Q4.pdf" as well as "where did we discuss the budget", from the chat list and inside a chat. The result rows carry enough context to choose without opening the chat first. The cost is a slightly wider DAO predicate (an extra LIKE on `attachmentName`, NULL-safe) and up to 300 rows per query on the IO dispatcher. A message that matches both its text and its own file name appears in **both** the Messages and Files sections (two different things to find, and the scopes filter them independently); in-chat search shows it once, as a file hit with the sentence as the snippet.

### Revisit when
Device tests (`SEARCH-01`…`SEARCH-12`) show the 3-row section preview to be the wrong size, the LIKE scan to be too slow on a large history, or people ask for word-stem matching — then evaluate FTS5 with a measured baseline; or when a paged message list lands, which must move in-chat search into the DAO.


## ADR-219 - A service timeout pauses a 1:1 transfer; a cancelled send is not retryable; a group origin has no notification Cancel

### Decision
(1) Android's dataSync timeout pauses every Transferring row (as swarm and hub already did) and cancels none. (2) A Cancelled 1:1 send
is final: tapping it does nothing, and `resumeTransfer` returns `FlashError.Cancelled`; the user sends again from the composer.
(3) The notification of a group file's origin has no Cancel action; cancelling a group file stays an in-app, confirmed action.

### Context
Audit `docs/audit/2026-10-20-cancel-error-resume-notification-audit.md` B-01, B-02, B-04. The owner had not answered section 7 when the
fixes were made; the audit's recommendations were taken and are recorded here so they can be reversed.

### Alternatives considered
Cancel on timeout (loses chunk state, contradicts the app's own sentence); retry that re-sends a cancelled file (surprising, a
consent problem); a confirmation dialog from a notification (cannot be shown reliably from a receiver).

### Consequences
A paused 1:1 transfer waits for the user: auto-resume after the service returns is not built. The rest of the group sees one fewer way
to destroy a file by accident.

### Revisit when
Device checks `CNCL-02` or `CNCL-04` show users expect the transfer to continue by itself, or the owner wants cancel from the notification.



## ADR-220 - A hub file stops retrying at the hub's own limits and Failed hub files can be retried (open-items C-07)

### Decision
An upload that is still being interrupted 24 hours after its row was created (the hub's upload window, counted from `createdAtMs` so it survives a restart) becomes Failed with `HubFileText.UPLOAD_WINDOW_ENDED`. A download whose ticket `expiresAtMs` has passed becomes Failed with the not-found sentence. Retry on a Failed hub row moves it back to Uploading/Downloading; for an upload the chat message, given up when the upload failed, goes back to waiting (`outgoingRetried` -> `hubFileRetried` -> `HubFileMessages.retried`) so the ticket is queued again when the upload finishes. `FlashTransfer.canRetry` is true for a Failed hub row.

### Context
ADR-216 retried an interrupted hub run with backoff for ever, so a phone that stayed offline kept a row "waiting" after the hub had already discarded the upload session. Retry was hidden for every hub row.

### Alternatives considered
- Bound by number of attempts: rejected, attempts say nothing about whether the hub can still accept the file.
- Keep retrying and let the server answer 404: rejected, the person never learns why.

### Revisit when
Device checks `CNCL-*` show the bound fires while a person is merely away for a day, or the hub's window becomes configurable.


## ADR-221 - A receiver that cannot take an offer says why, on the cancel frame (open-items C-11, audit B-15)

### Decision
The `FLASH_XFER` `cancel` frame gains an optional `reason` (`session_full`, `invalid_file_start`, `write_failed`). A sender that
receives a cancel with a known reason fails the row (retryable) with the receiver's sentence instead of reading a plain cancel
or waiting out its acknowledgement timeout. `docs/protocol.md` "Transfer control" is the authority. The router
(`FlashInboundRouter`, new `sendXferRefuse`), the Android service host (`DiscoveryEngineHolder`), `Flash.kt` and the desktop engine send it.

### Context
Before this the chunked protocol had no reject frame: the pipeline's `Rejected` event was only logged, so the sender sat at
Transferring until its timeout and then blamed the connection (audit B-15). The swarm protocol already has `SwarmFrame.Reject`.

### Alternatives considered
- A new `refuse` action: rejected, an older peer ignores an unknown action, so it would be no worse than today but strictly less
  informative than the cancel it does understand. A reason on `cancel` degrades to the old behaviour.
- Refuse `SESSION_CONFLICT` too: rejected, a re-declared session belongs to a transfer that is running fine.

### Not built
A Failed receive row on the refusing device (the pipeline event carries no file name or peer name; only `write_failed` already
fails a row there).

### Revisit when
Device checks show senders and receivers disagree about a refusal, or a future wire version carries file metadata in the reject.

## ADR-222 - Hub operational policy: sync body budget, 30-day certificates, mailbox quarantine, per-device re-auth, announcement expiry on edit

### Decision
The owner answered the five questions of `docs/audit/2026-10-21-server-hub-internals-audit.md` section 8 on 2026-10-21. **Recorded,
not implemented** (owner: "edit the audit, you will not be implementing it").

1. **Directory sync transport.** 64 group rosters per sync is the cap (the protocol text wins; `MAX_ROSTERS_PER_SYNC` 256 -> 64).
   `/api/v1/directory/sync` gets its own body bound, `MAX_DIRECTORY_SYNC_BODY_BYTES = 2 MiB`, while every other REST body keeps
   `MAX_REST_BODY_BYTES = 64 KiB`. The server pages by bytes as well as rows and never emits a body its client would refuse; the
   client asks for 200 members per page; truncation becomes explicit (`rostersTruncated`) instead of a silent replace.
2. **Device certificate lifetime.** 30 days by default, adjustable on the server (`FLASH_DEVICE_CERT_VALIDITY_DAYS`, 1..365). The
   renewal window and grace are derived from the lifetime with clamps (window >= 1 day and about 10 %, grace >= 3 days and about
   5 %) and remain overridable. A delegation shorter than lifetime + grace is warned about at startup; the leaf still never outlives
   its delegation (SEC-18). No client change is needed: `RenewalPolicy` reads the certificate's own `validTo`.
3. **A department move is immediate.** Because a 30-day certificate makes certificate-carried authorisation stale for longer, the
   principal's role and department come from the registry (`IdentityStore.device`) after the certificate authenticates the device;
   the move also revokes that device's bearers and kicks its live relay session, and the console says it takes effect immediately.
   There is no automatic re-issue: enrolment needs an invite token.
4. **An unopenable sealed mailbox row is quarantined.** The row keeps its place with an `undeliverable_reason`, `fetchPage` skips it
   (applying its `LIMIT` after the skip), the sender is told `DROPPED`, and the row ages out with the existing 7-day TTL. Refusing to
   drain the device is rejected: one row would otherwise become a permanent, unexplained outage.
5. **Re-authentication is limited per device, not per address.** `/auth/verify` gets its own bucket keyed by the `deviceId` in the
   body (burst 5, one per 5 s), falling back to the client IP when the body carries no parsable device id; `/auth/challenge` and
   `GET /api/v1/hub` stay on the per-IP bucket. The client refreshes a bearer single-flight (CLI-01) and jitters its first attempt.
   Supported scale: about 200 devices behind one public IP.
6. **An announcement edit keeps its expiry.** `expiresAtMs` non-null sets it, and clearing becomes explicit with
   `clearExpiry: Boolean = false`; omit plus no clear leaves it untouched. The console gains the expiry field on create and edit.

### Context
Read from the code at `df212ac2`: the client refused any sync body above 64 KiB while asking for 500 members a page (~288 KB), so any
organisation above ~110 members never synchronised (DIR-04, found while answering these questions); rosters were truncated silently
under replace-all semantics (DIR-05); a certificate lived 7 hard-coded days and carried the department that relay and announcements
scoped on (DEV-01); one undecryptable mailbox page stopped a device's drain for ever (RLY-01); `/auth/challenge` and `/auth/verify`
shared one per-IP bucket (AUTH-01); and a console edit cleared an announcement's expiry (ANN-02).

### Alternatives considered
- Raise `MAX_ROSTERS_PER_SYNC` to 256 and leave the 64 KiB guard: rejected, 256 rosters cannot fit in a single response and the guard
  is correct for every other route.
- Keep certificates at 7 days: rejected by the owner (too much churn for an on-prem hub), which is why decision 3 is required.
- Refuse to drain a device with an unopenable row: rejected, it converts a backup mistake into a permanent device outage.
- Persist REST bearers across a restart: rejected, revocation is re-checked when a token resolves and that is worth keeping.
- Let an edit clear the expiry: rejected, an edit is a new body, not a new lifetime, and the wire could not express "unchanged".

### Consequences
- Six implementation items, ordered in the audit's section 11, none started. The first three are prerequisites for putting a hub in
  front of real users.
- `docs/protocol.md` must be updated with the sync body budget, the roster cap and the announcement expiry tri-state when those land.
- The 30-day default widens the window in which any *other* certificate-carried attribute could be stale; decision 3 closes it for
  role and department, which are the only such attributes today.

### Revisit when
An organisation needs role changes without a new invite (that would make role a registry attribute everywhere), or measurements show
200 members per page is the wrong size for a slow link.

## ADR-223 - A quarantined mailbox row does not consume a device's quota, but it does consume disk

### Decision
`MailboxQueue.usage()` (the per-recipient and per-sender quota check behind `ERR_QUOTA_EXCEEDED`), `oldestAgeMs(deviceId)` and `oldestAgesMs(limit)`
ignore rows whose `undeliverable_reason` is set. `totals()`/`queuedCount()` — the global disk budget — keep counting them until the 7-day TTL sweep
deletes them, and `markQuarantined()` never writes `mailbox_totals` (the `mailbox_totals_ai`/`mailbox_totals_ad` triggers own that number; a manual
decrement is counted a second time when the row is later deleted).

So "how much can this device still receive" excludes rows the device will never receive, while "how much disk are these envelopes using" stays true.

### Context
ADR-222 decision 4 quarantines an unopenable sealed row instead of letting it drain the mailbox for ever, and tells the sender `DROPPED`. The row
correctly stays on disk, but the per-device quota still counted it. A hub whose `data.key` was replaced — or a sender flooding undecryptable
envelopes — could therefore fill a device's 1,000-row / 50 MB allowance with rows that can never be delivered, locking that device out of its own
mailbox for the whole TTL with no way to clear it (2026-10-22 review F1, SEC-01).

### Alternatives considered
- Delete the row when it is quarantined: rejected — the TTL sweep and the `DROPPED` accounting already own the lifecycle, and deleting on the relay
  thread turns one bad row into a write burst.
- Keep counting quarantined rows and shorten the TTL: rejected, it changes the retention promise for every mailbox to fix one case.
- Stop draining a device that has unreadable rows (ADR-222's rejected alternative): rejected there, not revisited.

### Consequences
- A device that already has quarantined rows can receive again as soon as it rejoins; the unreadable rows still age out at their own time.
- The disk totals can exceed what `usage()` reports. That is intentional, and both the KDoc and the tests say so, so nobody "fixes" it back.
- An attacker can still make a hub store 50 MB of undeliverable envelopes per device for up to 7 days. That is the same disk cost as delivering them,
  which is why the global budget was never the problem.

### Revisit when
A hub reports disk pressure from quarantined rows (the lever is then the TTL or the per-device envelope cap), or a client can show a device its own
quarantined rows and clear them.


## ADR-224 - The published library pairs: `FlashPairing` and `FlashEngine.pairing`

### Decision
`Flash.create()` builds a pairing coordinator and exposes it as `FlashEngine.pairing: FlashPairing?`. `FlashPairingCoordinator` moves to `core:security` `commonMain`; `FlashPairing` is the small UI-free interface hosts hold.

### Context
A watch app built on the published library could discover and connect but not pair: `FLASH_PAIR` frames were dropped because the library passed no `pairingHandler`, and the driver existed only in desktop code and the app's private coordinator. The third party had to patch `core-engine`.

### Alternatives considered
- Copy the app's `PairingCoordinator` into the library: a third copy of the protocol driver, rejected. The app's is UI-typed.
- Leave the class in `jvmMain` and add an Android twin: duplicates the protocol.

### Why this
One driver for desktop, Android and library hosts. The class used only `ConcurrentHashMap` and `javaClass`, which `SyncMap` and `::class` replace. The single pending-pair slot became per peer so two `beginPair` calls cannot overwrite each other.

### Revisit when
The app's private `PairingCoordinator` is folded onto `FlashPairing` (not done; the app is untouched). The interface is beta API and may change.


## ADR-225 - Radio voice: hear and talk through the handheld over its vendor audio channel (supersedes the voice part of ADR-210 / FO-28)

### Decision
Flash gets a **radio voice** feature on Android: a foreground-only audio link to the remembered radio on the vendor RFCOMM service
`39144315-32fa-40db-85ed-fbfeba2d86e6`, playing what the radio receives and sending the microphone while a button is held. It is
separate from the KISS data link and from Flash chat and push-to-talk (nothing is bridged). Design and wire format: `docs/network/RADIO-AUDIO.md`.

### Context
The owner asked (2026-10-23) for the app to be configured like HTCommander so that audio can be received and transmitted, and to move
on to data transfer only if that works. ADR-210 / FO-28 dropped radio voice because it assumed the radio audio needs Bluetooth Hands-Free
and a keying mechanism (VOX). HTCommander's source shows the opposite: the audio is SBC in `0x7E` frames on a vendor RFCOMM channel and
sending audio frames keys the radio. ADR-210's cost argument no longer holds, and the owner decided.

### Alternatives considered
- Keep voice dropped (ADR-210): rejected by the owner's request.
- Hands-Free profile / SCO audio: not what these radios use for this path; no keying.
- Bridge Flash push-to-talk into the radio: rejected for now; an unattended or chat-triggered transmission has regulatory weight
  (ADR-210's valid concern). Only an explicit hold-to-talk on the radio card transmits.
- Depend on an SBC library: none for Kotlin Multiplatform that suits; HTCommander's Apache-2.0 Dart codec was ported (attribution in `NOTICE`),
  and checked by round-trip SNR (45.8 dB at bitpool 18, 61.3 dB at bitpool 40).

### Consequences
- A new KMP-common audio package in `:core:radio` (framing, SBC, receiver, transmitter, session) with sans-IO tests, plus Android audio I/O.
- The `lastGoodChannel` cache in `AndroidBluetoothCatalog` was keyed by address only and would have sent the audio link to the serial
  channel; it is now keyed by address and service, and `openRadioLink` has `probeFixedChannels`.
- Voice goes out clear (the Profile A regime). The card tells the operator to identify with a callsign; this is not a licence check.
- Not built: background voice (no foreground service type for it), group/PTT bridging, a tuned bitpool.
- **Amended 2026-10-23: desktop voice is built** (Windows): the audio channel has no COM port, so it is a Winsock `AF_BTH` RFCOMM client socket to the vendor service UUID (`WindowsRfcomm`, `ws2_32` via JNA, 64-bit JVM only), speaker and microphone through Java Sound (`JvmRadioPcmOutput/Input`), the same `RadioAudioSession` as Android, hosted by `DesktopRadioVoice` in `DesktopRadioGatewayController`. `RadioDeviceDiscovery` gained `supportsAudioLink` / `openAudioLink` (default: unsupported), so the voice card appears only where a host can open the channel.

### Revisit when
The first device test (`RADVOICE-*`) says whether the audio channel coexists with the KISS link, whether SDP finds the service, and how
speech sounds at bitpool 18.


## ADR-226 - Security audit 2026-10-22: what was fixed first, what was refuted, what waits for the owner

### Decision
Remediation of `docs/audit/security-2026-10-22` starts with the findings that were verified against the code and decisions of the day. Each finding keeps its status in the ledger (`FIXED-IN-CODE`, `ALREADY-FIXED`, `REFUTED`, `ACCEPTED-RISK`, `DEFERRED`, `OPEN`). The audit is a lead list, not a spec: a finding that contradicts an owner decision is not implemented.

- **SEC-D02-01 (Critical).** `TofuX509TrustManager` (JVM and Android) accepts a peer only when `chain[0]` matches the pin. A handshake proves possession of the leaf key only, so a pinned certificate appended behind an attacker's own leaf proved nothing.
- **SEC-D02-02 and SEC-D10-01.** An unsolicited inbound connection, and an automatic dial that names no device (gateway probe, subnet sweep: `connectManual(..., recordFirstUse = false)`), are accepted but write no first-use pin. A user-typed IP and every dial that names a device are unchanged (ADR-040). The pairing check still needs the key TLS saw, so `ObservedPeerPins` (`:core:security`) keeps it in memory for the life of the process and `peerIdentityPin` falls back to it. It is never persisted and never grants trust; pairing decides that.
- **SEC-D05-01.** A direct LAN `TextMessage` from a sender that is neither paired nor a verified organisation colleague is dropped (`PeerTrustPolicy.mayChat`, probe `org.gate.deny reason=text_not_trusted`). The hub and radio bridges vet their senders themselves and call the handler with `vetSender = false`.
- **SEC-D07-01 / SEC-D07-03 / SEC-D13-01 / SEC-D11-01 / SEC-D16-01.** Desktop and Android receive containment checks the canonical root, then the transfer folder, then the file; inbound auto-accept needs a paired peer; desktop chat log lines carry a length, never the text; `ACTION_OPEN_FILE` on the exported `MainActivity` opens only a real file under the received-files root (no `content://` or `file://` strings); announcement search binds every value.
- **SEC-D04-01.** `SpoofingCharacters` (`:core:common`) lists the bidi and invisible characters. The file-name sanitizer replaces them, the hub-file codec refuses names containing them, and a chat sender name is stripped of them. Zero-width joiner and non-joiner stay (emoji sequences, Persian). Message text is not filtered. The Android receiver's private copy of the sanitizer was replaced by the shared `FlashPathSanitizer`.

### Refuted or already handled
- **SEC-D08-01** contradicts owner decision O-5 (every active v2 member receives and serves group files). Not implemented.
- **SEC-D06-01** was fixed by RVW22 F2 (`5ce1b407`), which landed after the audited commit.
- **SEC-D05-02** concerns legacy groups, whose forgeable membership is accepted (ERROR-082). v2 groups already verify the author.

### Deferred (owner or device decision needed)
- **SEC-D03-01** makes the initiator confirm the code too. That changes the pairing flow the owner device-verified on 2026-09-23.
- **SEC-D07-05** would drop plaintext binary frames when a session key exists. Several binary senders (swarm, PTT audio, `WsSession.send`) were not shown to encrypt, so a blanket drop could break them. Needs a sender survey plus device checks.
- **SEC-D01-01, SEC-D27-01**, and the Medium/Low list are not started.

### Addendum 2026-10-23, second tranche (Medium and Low)
Fixed in code, unit-tested, not device-verified (device checks `SECAUD-16..21`):
- **Wire and codecs.** A repeated key makes a text frame unreadable (D04-04); a reaction emoji is capped at 64 characters, long ZWJ family emoji still fit (D04-02); pooled 16/32 KiB buffers are wiped on release (D04-03). CR/LF escaping (D04-05) is NOT done: frames are WebSocket messages, and `%0A` would show up in multi-line text on older peers; it needs an owner call.
- **Messaging.** A delivery receipt retires a message only if this device sent it and the receipt comes from the peer it went to (D05-04); a direct typing indicator needs the same standing as chat and must name its transport peer (D05-03).
- **Pairing and pins (found while verifying).** Tranche 1 stopped inbound first contact from writing a pin, but nothing wrote it afterwards, so a device paired over an inbound connection had trust and no pin (two desktop group tests failed: "its security key could not be verified"). Both pairing coordinators now save the key the code covered (`observedPeerPin`) when the pairing is confirmed and no pin exists.
- **Invites.** Address hints are dialed only when they are private-LAN IPv4 (10/8, 172.16/12, 192.168/16, 100.64/10) or `.local` names with a port from 1024 up (`AddressHint`, D10-03).
- **Desktop.** The single-instance IPC needs a per-run token kept in an owner-only `app.port`; lines and path counts are bounded; the state directory is owner-only on POSIX (D12-01, D12-03 in part). UNC paths (D12-02) and log permissions are not changed.
- **Android.** Swarm pieces and received files are excluded from cloud backup and device transfer (D13-02); the pin-widget action is handled in debuggable builds only (D11-04).
- **Network.** `HandshakeAdmission`: at most 64 handshakes in flight and 16 per remote host (D24-01).
- **Hub.** At most 8 live bearer tokens per device (D14-03); a sender may hold at most half of one recipient's mailbox once quotas are production-sized (D15-01); step-up challenges are bound to the console session (D17-01); directory miss limiters are bounded (D16-02).
- **Build and repository.** `mavenLocal()` only serves group `com.transfer.flash` (D21-01); the CI token is read-only (D21-03); key and certificate extensions are git-ignored (D22-02); the deployment guide warns against tokens on the command line (D18-01).

Still open and needing the owner: D27-01 (hub-signed directory), D20-01 (frame direction in the AAD, wire change), D04-05 (CR/LF escaping).

### Addendum 2026-10-23, owner decisions on the open list
The owner answered the list above:
- **SEC-D03-01 and SEC-D03-06 — do them.** The initiator is now a consenting side too: after the code exists it enters `AwaitingLocalDecision` (the phase only the responder used), the dialog shows Accept/Decline plus "Accept only if <peer> shows the same code.", `PAIR_CONFIRM` is sent only once BOTH sides have accepted (no wire change: the initiator's accept is the confirm), and a PAIR_ACCEPT that arrives before the local user accepts is held rather than reported. Unit-tested both orders, mutation-checked (removing the "local accepted" condition fails the full-handshake test), device check `SECAUD-22` owed. This deliberately changes the pairing flow device-verified on 2026-09-23.
- **SEC-D07-05 and SEC-D01-01 — deferred to future optimisation** (`docs/FUTURE-OPTIMIZATION.md`).
- **SEC-D11-02 (FLAG_SECURE) and SEC-D11-06 (release log stripping) — left as they are** by owner decision; recorded in the ledger, not implemented.
- **SEC-D26-01, SEC-D21-02 and SEC-D15-02 — do them** (next in this tranche).
- **SEC-D27-01, SEC-D20-01 and SEC-D04-05 — explained to the owner, not implemented yet.**

### Addendum 2026-10-23, SEC-D15-02 (hub relay replay)
The recipient is the only side that can tell a replay from a fresh message, so the fix is there, and it needed no counter on the wire:
the hub already knows how long it keeps an undelivered message, so it announces that (`FLASH_HUB_WELCOME.limits.mailboxTtlMs`, optional;
a hub that predates it sends nothing and the client assumes 7 days) and `HubChatBridge` refuses and acknowledges a delivery older than the
announced retention plus `HubContract.MESSAGE_AGE_GRACE_MS` (5 min), counting it in `droppedStale` and showing that count in the connection
details. The sender's `sentAt` is inside the `SEALED_V1` AAD, so a hub cannot move it without the envelope failing to open.

- The rule bounds the PAST only. A message that is genuinely fresh is refused only when the sender's clock is days off, so the sending side
  measures the difference to the hub's announced time at the handshake and, past the grace, stamps with the hub's clock instead.
- A `sentAt` of 0 is not judged (a very old peer).
- Rejected, not retried: an old envelope that never becomes acceptable would otherwise be redelivered for ever.
- A per-sender counter (a ratchet) would close the remaining "replay inside the window of a message whose id is gone", and is a wire
  change; it is the reason the finding keeps a note instead of being closed outright.
- Tested in `HubChatBridgeTest` (fresh, edge, default window, zero stamp, sender clock, counter), `MessageFreshnessTest` (the DTO default and
  an older hub's WELCOME) and `RelayHandshakeContractTest` (a real hub announces its configured retention). Three mutations caught: dropping
  the age rule, dropping the default window, dropping the sender clock correction. Device check `SECAUD-25`.

### Revisit when
The device checks `SECAUD-01..15` have been run, or when a deferred item is picked up.

## ADR-227 - The radio is an optional per-chat fallback, not a transport (radio data, 2026-10-28)

### Status
ACCEPTED (owner, 2026-10-28: "the transfer should choose per chat ... the radio is also not a primary transport its optional").
Recommendation and runbook: `docs/plans/RADIO-DATA-INTEGRATION.md`.

### Decision
1. The hardware radio (KISS TNC over Bluetooth SPP) is a **fallback message path**, not a transport: it is absent from
   `CompositeDiscovery`, `ConnectionPlanner` and the session registry, it carries no presence, and `FlashTransportType.BLUETOOTH`
   is not used for routing.
2. The send path stays LAN -> hub -> radio (`RealFlashChatRepository.sendDirectViaPaths`), and the radio step runs only for a
   peer that is paired (so a 32-byte session key exists) and radio-reachable.
3. **Per-chat consent** is stored on the conversation row, `conversations.radioPolicy`: `AUTO` (radio may carry this chat when no
   other path exists; default) or `NEVER` (never transmitted by radio). `PREFER` (radio before LAN) is deliberately not shipped:
   it would make chats slow and occupy a shared half-duplex channel for no benefit; a one-off "send this one by radio" action is
   the right tool if it is ever needed.
4. Delivery is honest in the UI: a radio message shows "waiting for acknowledgement" until the cryptographic ACK returns, then
   "delivered"; a failure shows the engine's sentence, never a silent "sent".
5. Three gates must all be open before anything is transmitted: the global gateway switch (off by default), the operator
   authorisation for encrypted traffic (Profile M), and the per-chat policy. Attachments are refused with a sentence and never
   queued.

### Context
Radio voice was device-verified on 2026-10-28, which is why the radio is now a real feature rather than a spike. The data engine
(`RadioChatEngine`, ACK-based delivery, four priority lanes) was already built and wired (ADR-213), but nothing in the UI showed
that a message went by radio or whether it was acknowledged, so a healthy radio chat was indistinguishable from a LAN chat that
never delivered. The channel is 1200 baud Bell 202 (~80 B/s of goodput), half-duplex, shared by everyone in range, and a data
frame keys the transmitter for about 2 s; files, calls and presence chatter are therefore excluded.

### Alternatives considered
- **Radio as a first-class transport** (planner, presence, sessions): rejected. There is no discovery or handshake on the TNC, and
  presence/typing traffic would occupy the channel permanently.
- **A separate radio chat screen**: rejected. Two histories for one person, and no way to answer a radio message from the thread.
- **Global-only policy** (a single "use radio" switch): rejected. The per-chat choice is what the owner asked for, and it is the
  only way to keep a sensitive chat off the air while another chat still reaches a patrol.
- **`PREFER` mode**: not shipped (see 3).

### What this changes
- `FlashMessageUi.radioNote`, rendered under an outgoing bubble (built 2026-10-28).
- Probes `radio.tx.text`, `radio.tx.ack`, `radio.tx.fail`, `radio.rx.text`, `radio.rx.ack` (built 2026-10-28).
- `conversations.radioPolicy` (Room schema step 21, `AUTO`/`NEVER`), read by the repository through a host-supplied predicate —
  **planned, not built yet** (see `docs/plans/RADIO-DATA-INTEGRATION.md` section 7).
- The per-chat toggle in the peer details sheet, disabled with a reason while the gateway is off — **planned, not built yet**.

### Revisit when
The two-radio test (`RADCHAT-DEV01`) passes and telemetry/position (phase 2 of the plan) is designed, or when a `PREFER` use case
appears from real field use.

### Amendment 2026-10-28 (from the first hardware run and both logs, ERROR-869)
1. **Profile M is required for radio chat; Profile A is refused with a sentence.** Profile A frames are signed clear text, and a
   Flash station verifies them with `RadioSession.ingestSigned`, which needs the sender's identity public key in
   `addBroadcastSender`. No host registers one, and a Flash pairing stores only the key's **fingerprint**, so a signed frame from a
   paired peer is always dropped as `SIGNED_NOT_ENABLED`, silently and without an ACK. The two-radio run showed exactly that:
   ten such drops on the desktop after the phone restarted back to the default Profile A. Saying "Radio chat needs the encrypted
   profile (Profile M)" is better than putting frames on the air that no Flash station can read. Making Profile A work would
   require storing each peer's identity public key at pairing time (not built).
2. **A retry is the same frame, never a re-encode.** The receiver names an inbound text `rad-<first counter>`; a re-encoded retry
   is therefore a new message, and the first run stored one text three times. `RadioChatEngine` now keeps a sent message's
   encoded frames (bounded, five minutes) and resends them byte for byte, so the receiver's `peer:firstCounter` dedup keeps one
   message and only re-acks it.
3. **Radio retry pacing is not LAN pacing.** A measured radio ACK took 3.8 to 9.4 s; the outbox ladder's first steps are 1.4 s and
   2.6 s. A radio-carried message is now re-armed after `RADIO_RESEND_MS` (25 s), and the ACK deletes the row long before that.
4. **The send path says which path it took.** `radio.path` (`sent`, `refused`, `no_bridge`, `not_reachable`) is emitted whenever
   the radio is the last path, so a message that never touches the radio is no longer invisible in a log.


### Amendment 2, 2026-10-28 (the second hardware run; ERROR-869 round 2)

1. **No hidden attempt budget in the radio bridge.** The bridge's five-attempt cap was spent on "radio not connected" during a
   two-minute link outage and left the message refused for ever, while other messages went through (phone log: `1b5fe2e0`
   refused at 11:07:11-11:08:14, then again at 11:09:14 and 11:10:14 while `b5817d1c` and `ae5a8af8` were delivered). A link that
   is down is not the message's failure: it is not counted, `NotConnected` from the engine gives the count back, a success clears
   it, and the cap is gone. The outbox's wall-clock give-up budget (30 min) is the only give-up rule, exactly as ERROR-026 decided
   for the LAN ladder.
2. **Every refusal says why.** `radio.send.fail` carries a machine reason (`gateway_off`, `not_connected`, `too_long`,
   `attachment`, `authorisation`, `unreachable`, `failed`) and the attempt number. `radio.path` gained `gateway` and `connected`, so
   a `not_reachable` reads as "no pairing key for that peer here" (`gateway=true connected=true`) rather than "radio down".
3. **A 1:1 text says which path it took, or that none did.** `chat.path` (`lan`, `hub`, `radio`, `radio_refused`, `none`) is
   emitted once per attempt. The second run's desktop sends produced no line at all, and with the old probes that was
   indistinguishable from a stale build, a message never leaving the outbox, or a LAN sink claiming success.
4. **Radio does not become a presence source.** A peer we can only reach by radio still shows Offline; the proposal for a
   presentation-only "Radio only" state (and the desktop dial hardening around it) is written in
   `docs/network/PRESENCE-CONNECTIONS-PLAN.md` (section "2026-10-28") and is **not built**.
   **Superseded later the same day by ADR-228:** the presentation state and the dial skip are built; the radio is still not a
   presence source, a planner input or a trust claim.

### Amendment 3, 2026-10-29 — per-chat consent and attachment refusal implemented

1. `conversations.radioPolicy` is now Room schema **21**, defaults to `AUTO`, and is exposed only for direct chats as the
   device-local **Radio fallback** setting (`Automatic` / `Never`). `NEVER` prevents only outbound radio transmission from this
   device; it does not reject an inbound radio text from the peer.
2. A chat set to `NEVER` is not presented locally as `Radio only`: that state would promise a fallback the operator has disabled.
   LAN and hub routing remain eligible exactly as before.
3. Attachments are refused at the picker only if radio is genuinely the remaining delivery option: the peer is radio-only **and**
   `HubFileRoute` is not `READY`. A hub that can merely carry text is not sufficient evidence, while a sealed hub-file route is.
   The repository repeats the check at send time and leaves a visible failed attachment row if the route changes after selection.
4. The policy and refusal need the two-station device check `RADCHAT-POLICY-01`. The explicit operator **Stop sending** action for
   an unacknowledged radio text and telemetry/position remain separate unfinished work.
5. **Built 2026-10-30:** an outgoing message with a radio note that is neither delivered nor a permanent refusal offers
   **Stop sending**. It deletes only that message's durable outbox row and marks the local retry stopped; it cannot withdraw a
   transmitted frame, so a cryptographic ACK already in flight still becomes Delivered. `RADCHAT-STOP-01` remains device-owed.

---

## ADR-228 — "Radio only" is a presentation state, and a radio-carryable peer skips the LAN dial (2026-10-28)

### Status
ACCEPTED (implemented, unit-tested, **NOT device-verified**). Amends ADR-227 (radio data) and closes P-1, P-3 and P-2.1 of the
2026-10-28 proposal in `docs/network/PRESENCE-CONNECTIONS-PLAN.md`. Design note: `docs/ui/chat-screen.md` (UI-004 / UI-030).

### Context
The 2026-10-28 two-radio run produced a contradiction the owner asked about directly ("the online and connection how should we do
it"): texts went both ways by radio (ACKed 3.4 s and 3.5 s later) while the desktop's chat header could only say **Offline**,
because presence is the LAN session set. Worse, every outbox pass first spent `AutoConnector.ensureSession` (~1 s) on a dial that
could not succeed with the peer's Wi-Fi off, and then went to the radio.

### Decision
1. **One more presence state, ranked last.** `FlashPeerPresence.RadioOnly` is shown when all three hold: no session, no hub
   session and no discovery sighting with the peer; this device holds a radio pairing key for it
   (`RadioPairingAdapter.isPairedForRadio`); and this device's radio gateway is `CONNECTED`. It is fed by a new
   `RadioOutboxPort.radioPeerIds` flow (default empty, so other implementations are unaffected), which both hosts pass into
   `RealFlashChatRepository` as `radioOnlyPeerIds`; `PresenceHold.withRadioOnly` subtracts every stronger set, so a stale
   emission can only under-claim.
2. **It is presentation only.** It does not touch `PeerTrustPolicy`, presence sharing, typing, calls, files, group fan-out or the
   planner, and nothing on the send path reads it. The radio stays an optional per-chat fallback (ADR-227). Copy says what is
   true — "Radio only · texts go over the air" — never "online", because a station cannot be polled.
3. **A radio-carryable peer skips the on-demand LAN dial — unless discovery sees it right now.** Both hosts' transport sinks call
   `ensureSession` only when the radio cannot carry the target **or** the target is in `presence.reachablePeerIds`, because a live
   sighting means a ~1 s dial can win and the LAN is faster: the radio stays the fallback, never the preference. The 5 s sweep still
   dials the Wi-Fi path, and a real session still wins the next message, so nothing is permanently downgraded.
4. **The header stops claiming a transport it does not have.** `FlashNetworkTransport.Radio` (badge "Radio", Bluetooth glyph) is
   stamped by `directLinkUi` for that state, and the connection banner maps it to calm, non-blocking `Reachable` with the radio
   wording. The presence dot keeps the ring shape (still no session) in `accentSecondary`.
5. **The waiting sentence names the measured window** ("usually a few seconds", 3.4–3.5 s measured; resend pacing 25 s).

### Alternatives considered
- **Radio as a presence source** (report "I can hear you" between stations): rejected — a station cannot be polled, so it would be
  wrong most of the time, and ADR-227 already rejected radio in discovery, the planner and presence sharing.
- **Reusing `Reachable`** (seen without a session) for radio: rejected. It would label the peer "Online · connects when you send",
  which is exactly the false promise the owner reported, and it would hide which path a send actually takes.
- **Not skipping the dial** and only fixing the label: rejected. It leaves a second of latency per message on the one path that
  works, and it makes the retry ladder look stuck.
- **Adding a per-peer "one dial in flight" rule**: not needed. `ConnectionPlanner` already marks a device in flight while a dial
  runs; the 21 dials in 9.5 min in the log are 4 remembered endpoints rotated under rule 7 backoff (30 s doubling to 10 min),
  which is the designed behaviour, and expiries already log (`Remembered route expired peer=…`). Rule 6 requires 5 failures and
  7 days, so no route expires inside a session — documented here so the next reader does not "fix" it again.

### Consequences
- The owner sees "Radio only" instead of Offline while a text can still go out, and the desktop's sends no longer pay a second for
  a doomed dial.
- Two new enum values (`FlashPeerPresence.RadioOnly`, `FlashNetworkTransport.Radio`) are a source-breaking change for any
  external exhaustive `when`; the library is beta (ADR-103) and every in-repo site was updated.
- Still missing: the per-chat consent switch (Room step 21, ADR-227 §7), the refusal sentence in the UI, and telemetry/position.

### Revisit when
`RADCHAT-DEV05` passes on two radios, or if a peer that was radio-only comes back on Wi-Fi and the header lags (the set is
recomputed on gateway status / engine changes, not on every trust-store edit).

---

## ADR-229 — A hub mailbox deposit is not a delivery, so the radio is tried before it (2026-10-28)

### Status
ACCEPTED (implemented, unit-tested, **NOT device-verified**). Amends the path order ADR-227 introduced and fixes the reason the
desktop's texts never reached the radio in the 2026-10-28 two-radio run (ERROR-869 round 3).

### Context
The owner reported that Android→desktop radio texting worked while **desktop→Android did not**, although the desktop receives
Android's texts and its ACKs reach the phone ("it shows delivered on the android"). The desktop log shows a healthy radio link and
both directions at the frame level:

```text
12:15:52.709 I/PROBE: radio.link.up link=COM15_@115200 attempt=1
12:19:06.919 I/PROBE: radio.rx.text peer=adb2d87d bytes=2 duplicate=false signed=false
12:19:06.923 I/PROBE: radio.tx.ack  peer=adb2d87d
12:19:27.757 I/PROBE: chat.path peer=adb2d87d message=e624c8e2 path=hub
12:19:28.748 I/PROBE: chat.path peer=adb2d87d message=e624c8e2 path=hub
```

`path=hub` twice per message is the outbox retrying down the hub path. `sendDirectViaPaths` asked
`HubChatBridge.canCarry(target)` — relay usable **and** the directory lists the peer — and that returned true, so the hub took the
message and the radio step below it was never reached. `canCarry` does not mean "will deliver now": it also covers the hub's
**mailbox**, which is exactly what it does for an enrolled colleague who holds no live relay session. The message therefore sat in a
server mailbox while the radio link was up and idle, and the sender had no way to tell the two apart (no hub verdict was ever logged).

### Decision
1. **Path order for one direct text** (LAN unchanged, `HUB_FALLBACK_GRACE_MS` unchanged):

   | # | Path | Condition |
   |---|---|---|
   | 1 | LAN session | a live session exists and the write succeeded |
   | 2 | hub, immediate | `canCarry(target)` **and** the hub reports the peer online (it holds a relay session for it) |
   | 3 | radio | this device holds the peer's radio key and the gateway is connected |
   | 4 | hub, mailbox | `canCarry(target)`; the peer collects it when it next connects |

   Only a *live* hub session outranks the radio. A mailbox also loses to the radio because the radio is an immediate path (measured
   ACK 3.4–9.4 s) while a mailbox is a promise.
2. **"Online at the hub" comes from `EnterpriseHub.hubOnlinePeerIds`**, the same `StateFlow` the header already reads. The repository
   keeps a synchronous mirror (`hubOnlineNow`, fed by a collector) and reads a `StateFlow` directly when it is given one, so path
   selection never waits for a collector and can never pick a path from a half-initialised set.
3. **A permanently refused radio frame still stops the message.** `RadioChatBridge` marks too-long, attachment, unconfirmed-Profile-M
   and unreachable refusals as failures, and the mailbox is *not* used for those (`RadioDeliveryNote.isFailure`). A temporary refusal
   (link down, gateway off) does fall through to the mailbox — the message is better held than dropped.
4. **No message is left only on a silent radio.** If the radio carried a message once already and no ACK has come back, the next
   attempt also deposits it in the hub mailbox. Receivers de-duplicate by message id, so a peer that did hear the first frame stores
   it once. This is the safety net for a peer whose radio is off or out of range while the hub can still hold the text.
5. **The log says which of the four happened.** `chat.path` gained `hub_mailbox` (deposit after a temporary refusal); `hub.ack` records
   the hub's own verdict per message (`DELIVERED`, `HELD`, `UNDELIVERABLE`, `QUOTA`, `REFUSED`, `EXPIRED`, `DROPPED`); `hub.online`
   records what the presence poll answered (`read` / `unreadable` + count). Before this, "held in a mailbox" and "delivered" were
   indistinguishable, which is what made the run unreadable.

### Alternatives considered
- **Radio before the hub in every case**: rejected. A colleague on another network is a normal hub case; the radio would cap their
  chat at the air rate and could not even reach them if the stations are out of range.
- **Require a hub delivery receipt before considering a hub send done** (timer-driven fallback to the radio): rejected for now. It
  needs another timeout to tune and would duplicate ordinary hub traffic; the presence answer is already the fact we want ("does it
  hold a session for this peer"), it is cheap, and it is the same set the UI shows.
- **Drop `canCarry`'s mailbox behaviour for radio-capable peers**: rejected. A peer with a radio key is not always listening; the
  mailbox is the only path that survives that.
- **Make "Saved for later" visible on the bubble instead**: kept as a consequence (step 5), not as the fix. A note under a message
  does not make it arrive.

### Consequences
- Desktop (and any host) texts to a colleague the hub cannot deliver to now go over the radio instead of into a mailbox, which is the
  behaviour the owner asked for with two radios on the desk.
- A hub peer that is online is still carried by the hub, and a hub-only colleague (no radio key) is unchanged: step 4 is the old
  behaviour.
- A radio text is now sent even when the peer's radio is off, whenever the hub has no session for it. The deposit on the second
  attempt bounds that to one 25 s window before the text is also held for later.
- `chat.path`, `hub.ack` and `hub.online` are new probe vocabulary; `docs/testing/PROBES.md` lists them.

### Revisit when
`RADCHAT-DEV06` passes on two radios with the hub unreachable, or if hub users report texts arriving by radio when the hub was merely
a poll behind (the presence list is refreshed every `HubPresenceDefaults.POLL_MS`).

## ADR-230 - BouncyCastle stays on the desktop, pinned (finding OPT-O22-03 blocked) (2026-10-30)

### Decision
`OPT-O22-03` — remove the BouncyCastle suite (`bcprov`, `bcpkix`, `bcutil`, ~10.3 MB) from the desktop runtime — is **BLOCKED**
and waits for a dedicated review with a device TLS session. BouncyCastle stays, pinned to `1.81.1` in every configuration.

### Context
`core/network/src/jvmMain/.../tls/FlashCertMaker.kt` builds the self-signed certificate the desktop presents on its local
WebSocket server with `org.bouncycastle.cert.jcajce.*`. That is the handshake Android pins against, so removing the suite is a
handshake change, not a size change. The plan already classifies the finding as gated (§8).

### Why the pin, though the suite stays
`bcpkix:1.81` declares `bcutil` as a dynamic range `[1.81, 1.82)`, which Gradle resolves to the newest in the range and
re-checks daily (and `gradle/verification-metadata.xml` already carried `1.81.1`, i.e. the range was resolving there anyway).
Pinning `1.81.1` records today's behaviour and kills the dynamic check: **ERROR-871** is the failure it caused.

### Revisit when
Someone wants the 10.3 MB back and can run a TLS handshake test between a physical Android device and the packaged desktop app
across the supported API levels.

### Status
BLOCKED - owner decision + device session.

## ADR-231 - A build stream may not change what ships, and a benchmark must be forced before it is believed (2026-10-30)

### Decision
The integrator of the optimization programme (Wave 0, Stream A / build) reviewed `agent/opt-build` against the plan's
ownership rules and accepted **21 of 25** findings. Five were reverted and four settings corrected. The general rules that
come out of it, for every later stream as well:

1. **A stream may not change the shipped artifact shape.** ABI splits, jlink module pruning, installer contents and
   published-POM dependency sets are release decisions. They need the release tooling updated in the same change (here
   `tools/build-release.ps1:265` reads `app-release-unsigned.apk`, which ABI splits stop producing) and a device or desktop
   check, neither of which a build stream can do. Kept as proposals with measured numbers.
2. **A comment that records a past failure outranks an optimization idea.** `core/calling/consumer-rules.pro` documents a
   release-only `NoSuchMethodError` inside `PeerConnectionFactory` init and says the blunt `-keep class org.webrtc.**` is the
   only honest rule. Narrowing it cannot be validated by unit tests, so it is not done.
3. **A finding that is in the audit's list is still refused if the code it touches says why.** The `:ui:chat` block states
   that four unused dependencies are kept because `ui-chat` is published and removing them changes what every consumer
   resolves. "Zero references" was true and irrelevant.
4. **Before/after numbers must both be forced.** The stream compared an unforced gate run (almost everything up-to-date)
   with the plan's forced baseline and reported a 13 % win where the same command was really 70 % slower. Any performance
   claim in a stream log now carries its command line.
5. **A profile, a benchmark or a measurement is not "done" because the file exists.** The 25-line `baseline-prof.txt` was
   written by hand from the source tree; one rule cannot match (`RealFlashChatRepository` has no two-argument constructor).
   Deleted; the module and generator stay until a device produces the real one.

### Context
The audit (`docs/audit/optimization-2026-10-23/`) recommends all four reverted changes, and the plan (`docs/plans/
OPTIMIZATION-PARALLEL-PLAN.md` §9) assigned them to Stream A. The stream implemented them as written, unit-tested them and
logged them as complete. Nothing in the stream's report mentions the two in-code comments or the release script.

Two of the reverts cost measurable wins (17.5 MB per-ABI APK, 19.7 MB of installer, 1.8 MB of Material 2), so they are
recorded as proposals rather than deleted: the numbers are in EXP-80 and the decisions they need are PERF-A03/A04 in
`docs/testing/TEST-BACKLOG.md`.

The fork correction comes from measurement: with `org.gradle.parallel` already running up to max-workers test tasks,
`maxParallelForks = cpus/2` everywhere meant ~32 JVMs on 8 CPUs. Four forks helped nobody except `:server:test`, where it is
the only task running. Now 1 fork for every task, and `:server:test` keeps its explicit 4. Two forks for the Robolectric host
suites measured faster (gate 2 376 s) but made two `RealFlashChatRepositoryTest` cases fail under load, because they
synchronise with `delay(20)`/`delay(100)` — ERROR-873 — so determinism won.

### Alternatives considered
- **Merge everything and open follow-ups**: rejected. Two of the five are release-only failures that unit tests cannot see,
  and one breaks the release script outright; a follow-up would leave `dev` unable to build a release correctly until
  somebody noticed.
- **Cherry-pick the acceptable 21 commits instead of merging**: rejected as history laundering. The stream's work is real and
  its log stays; the reverts are separate, dated commits that name each rejected finding.
- **Revert the whole stream**: rejected. 21 findings are sound and verified here, including the two that made the gate
  meaningfully faster.
- **Keep `-Xshare:auto` "because it is harmless"**: rejected. It would leave `OPT-O19-05` closed for a change that does
  nothing; a false "done" costs more than an open item.

### Consequences
- `dev` keeps parallel Gradle, the build cache, the bigger daemon, `:server:test` forks, the CI changes, the composite build,
  the stripped sqlite jar and the Material 2 exclusion. Measured gate result after review (forced): gate 1 204 s with
  `--no-build-cache` (316 s while also filling the cache) against a 275 s baseline, and gate 2 490 s against 535 s — a 26 %
  and 8 % win, in the opposite direction to the 70 % gate-1 regression the branch shipped with. Gate 2's 376 s at two forks
  per task is 114 s faster and waits for PERF-A07, because those forks exposed ERROR-873.
- `OPT-O19-05` and `OPT-O01-06` stay **open**; `OPT-O01-03`/`OPT-O28-01` stay open until a device generates a profile;
  `OPT-O22-01`, `O22-04`, `O22-06`, `O22-07` become owner decisions rather than stream work.
- `:benchmark` exists but cannot run yet: `:app` has no `benchmark` build type. PERF-A02 records the steps.
- Future streams must paste the exact command line for both halves of any before/after.

### Revisit when
The owner answers PERF-A03/A04 (installer smoke test, per-ABI distribution), or when a device run makes
`OPT-O01-03` real, or if a merger finds gate time regressing after another stream's build edits.

## ADR-232 - The optimization programme's open decisions, answered (owner delegated, 2026-10-30)

### Decision
The eight §12 questions of `docs/plans/OPTIMIZATION-PARALLEL-PLAN.md` and the four items the Wave 0 merge left behind are
answered below. The owner delegates these to the integrator's recommendation, so a stream that reaches one of these findings
**implements the answer** instead of recording `BLOCKED — owner decision`. Each answer names what the stream does, and what
would reopen it.

The rule behind most of them: **a finding is not automatically worth taking.** An audit honest enough to list 211 findings
also lists ones whose fix costs more than the problem, and "we decided not to" is a decision only if it has a reason and a
trigger.

### 1. `OPT-O01-01` launch splash - KEEP ADR-080
The 3.7 s is not added to startup: `finishAt = engineSettled ? introEnd : max(introEnd, 6000)` in `FlashLaunchSplash`, so the
engine initialises underneath and the splash only refuses to end before the 3.45 s intro. The engineering cost is already
overlapped; the remaining time is a deliberate brand moment (UI-056), and the setting can already turn it off.

If cold start ever needs to feel shorter, **shorten the choreography** (the 0.3-2.2 s ink stroke) and keep it always playing.
Do not dismiss it on a timer or on readiness: a cut stroke looks like a bug, not a fast app. G may still change what happens
*during* the splash (engine work), never that the animation finishes.
### 2. `OPT-O06-03` FTS5 search - STAY on LIKE, with a measured trigger
FTS5 is the correct fix for a `LIKE '%x%'` full scan (~800 ms on a phone at 100k messages), and this repo already runs it
(the hub's announcements). It is still deferred, because the price is a Room step 23 migration plus a **full reindex on every
existing install**, for a path that is not a reported pain.

Trigger, in those words: a real device with a real large history measuring **more than ~300 ms** for a search over ~100k
messages. Then FTS5 is its own item (Room step 23, one owner), not part of a stream's batch. D's index work still stands on
its own merit - it fixes unread counts and previews, which are on every chat-list open.
### 3. `OPT-O13-06` `connectedDevice` FGS - STOP when idle, with one opt-in setting
A `connectedDevice` foreground service running with zero peers connected is what Play policy forbids, and a policy strike is
an existential cost, not a lint warning.

- Default: the service stops when there is no peer, no active transfer and no hub connection; the 15-minute WorkManager
  wake-up (ADR-041) is what remains.
- One setting, *"Keep listening in the background"*, restores today's behaviour for anyone who needs it, with the honest
  sentence that the system may still stop it (EXP-002: 90 % alive on Samsung, 4 % on Infinix, so today's service never
  actually promised what it looked like it promised).

G implements it in the same change as `O10-02`'s `MulticastLock` lease. Reopen if the owner wants the old default back.
### 4. `OPT-O06-10` PBKDF2 iterations - KEEP 256k, take the mmap half
Lowering SQLCipher's iteration count buys a one-time few hundred milliseconds and weakens the only thing protecting the chat
database; there is no user complaint to justify it. Take the finding's **other** half - the ineffective `mmap_size` on Android
startup - under the same ID.
### 5. `OPT-O22-03` BouncyCastle - KEEP (ADR-230 stands)
10.3 MB on the desktop for `FlashCertMaker`'s self-signed TLS identity. Every cheaper alternative is worse: JDK-internal
`sun.security.x509` needs `--add-exports` and breaks across JDKs; a build-time shared certificate gives every install the
**same** identity and guts pinning. The installer already lost 19.7 MB in Wave 0. Reopen only if desktop download size becomes
a real complaint, and then with a TLS test between a phone and the packaged app.
### 6. `OPT-O04-01` history paging - APPROVED for D, with one hard requirement
Page the conversation (newest N, older on scroll up). It is standard behaviour, and it fixes the real cost - opening a
30k-message chat maps the whole thread.

**Requirement, part of the finding and not a follow-up:** paging must be able to load *around an arbitrary message id*, because
search results deep-link through `FlashBackStackState.targetMessageId`. A paging implementation that can only append backwards
breaks "tap a search hit and land on it", which shipped in the search upgrade.
### 7. `OPT-O09-04` / `OPT-O09-07` wire format - NO change now
Base64 inflation and text-line framing are real overhead, but this is a breaking wire change across three implementations that
must ship together (Android, Windows, the hub relay) plus a published library, with mixed-version peers during any rollout.

N takes only the **allocation** half (`O09-05`, `O09-06`, `O14-02`), which changes no bytes. A wire v3 with a negotiated
fallback is a deliberate project with its own ADR, to be started only if bandwidth or framing latency becomes a reported
problem - the numbers in the audit are per-frame bytes, not user-visible symptoms.
### 8. `OPT-O08-03` swarm serve-slot fairness - APPROVED for S
A greedy slot reservation starves slow peers, and the user sees "my file never downloads" with nothing to report. It is inside
S's engine, needs no wire change, and the fix is a scoring change (age-weighted / deficit round-robin). S re-reads the SW
fairness invariant and proves it with a multi-device run (`PERF-S01`), which it owes anyway.
### 9. Per-ABI APKs (`OPT-O22-01`, PERF-A04) - APPROVED: ship per-ABI **and** universal
`Flash-<version>.apk` stays the universal build, and the release also carries `Flash-<version>-arm64-v8a.apk` (17.55 MB against
54.63 MB) for the case that is almost everyone. The change has three mandatory parts, because the current script would ship a
wrong file:

1. `tools/build-release.ps1` collects whatever `app/build/outputs/apk/release/*.apk` contains instead of the single
   hard-coded name.
2. It **fails on a stale output** (delete the directory before the build, or compare timestamps): today it only `Test-Path`s
   the file, and a leftover APK from an earlier build would be signed and shipped.
3. `docs/release-build.md` and the `REL-*` checks learn the new names; PERF-A01 (sideload a per-ABI APK) becomes runnable.
### 10. Desktop installer smoke test (PERF-A03) - DO before the next Windows build ships
It is the only check that covers the stripped sqlite driver, the Material 2 exclusion and the JVM flags at runtime. Steps are
in the backlog; it is 15 minutes of clicking, and until it passes, `O22-02`, `O22-05` and `O19-04` are claims.
### 11. Baseline profile (PERF-A02) - DEFER to when G touches startup
It needs a `benchmark` build type on `:app` plus a device run, and startup is not a reported problem. The hand-written profile
we deleted was worse than none; the module and generator stay ready.
### 12. `RealFlashChatRepositoryTest` (PERF-A07) - D's first commit
Replacing its `delay(20)`/`delay(100)` synchronisation with real waits is what lets `maxParallelForks` go back to 2 and reclaim
114 s per gate-2 run for every stream. Not optional, not a nice-to-have.

### Consequences
- D implements 2, 4, 6, 12; S implements 8; G implements 3; N implements 7's allocation half only; the integrator implements 9.
- 1 and 5 mean **nothing is done** for those findings, and that is recorded rather than left OPEN as if nobody had looked.
- Every answer has a trigger or a test that reopens it, so a future audit reads "decided, with this condition" instead of
  rediscovering the question.

### Revisit when
The named trigger fires (search latency above ~300 ms on a real 100k-message device; a wire/bandwidth complaint; desktop size as
a complaint; a Play policy warning), or the owner reverses one of the five "keep/defers".


## ADR-240 - Room step 22: the five secondary indexes and the desktop SQLite opener (2026-10-31)

Folded from Stream D's fragment (`logs/streams/data/decisions-additions.md`), corrected by the review
(`logs/streams/data/INTEGRATOR-REVIEW.md`).

### Decision
1. Room schema step 21 -> 22 adding `outbox(nextAttemptAt)`, `hub_file(createdAtMs)`,
   `conversations(pinned, sortOrder)`, `transfers(updatedAtMs)` and `swarm_content(createdAtMs)`, because each one
   backs an `ORDER BY` that SQLite had been serving with a full scan plus a temp B-tree. `O06-05`.
2. The desktop opener (`JvmFlashDatabaseOpener`) leaves rollback journal + `synchronous=FULL`: WAL,
   `synchronous=NORMAL`, `busy_timeout=5000`, `cache_size=-4096`, `journal_size_limit=4 MiB`, plus the `MemoryGovernor`
   trim listener that executes `PRAGMA shrink_memory`. `O02-06`/`O06-04`/`O06-06`.
3. `PRAGMA auto_vacuum=INCREMENTAL` on a **fresh** database, applied by a one-shot `VACUUM` in the adapter that follows
   creation; the trim hook runs `PRAGMA incremental_vacuum`. `O23-05` (see the review 2.3: a Room KMP callback has no
   `onConfigure`, and a `VACUUM` cannot run inside `onCreate`'s transaction, so the pragma alone did nothing).
4. `observeUnreadCounts` rewritten from a correlated subquery to a `LEFT JOIN` on the cursor row. `O06-01`.
5. `GroupMemberDao.allActiveMembers()` batched, so the chat-list combine stops issuing one member query per group. `O04-02`.

### Context
EXP-085 (baseline) and EXP-086 (after) on 100 000 messages. The measured effect of item 4 is 1 704 ms -> 1 018 ms
(1.7x) in that harness; the audit's "697 ms -> 0.41 ms" is a different scale and must not be quoted as achieved.
Items 1, 2, 3, 5 were confirmed by `EXPLAIN QUERY PLAN` going from `SCAN ... USE TEMP B-TREE FOR ORDER BY` to index
scans, not by a wall-clock before/after.

### Consequences
- Every existing install pays one migration; both migration harnesses validate the step against the exported `22.json`.
- `auto_vacuum` only converts fresh files, and the converting `VACUUM` runs once right after creation; an existing file
  stays NONE until some later VACUUM, and its trim hook only reclaims once it is INCREMENTAL. Accepted: an upgrade would
  rewrite the whole file, which is too slow at start.
- The index on a write-heavy table (`outbox`) costs one b-tree insert per write; measured worth it, revisit if outbox
  writes ever show up in a slow-statement log (statement >= 100 ms).

### Revisit when
A `slow statement` line names one of these tables, or the `O06-05` index set turns out to overlap an existing index on
the same columns.


## ADR-241 - Throttled reactive feeds, monotonic state versions and batched lookups (2026-10-31)

Folded from Stream D, corrected by the review.

### Decision
1. `throttleLatest(100)` on the receipt and reaction flows of an open conversation; `distinctUntilChanged().conflate()`
   on the chat-list feeds. `O04-03`, `O06-02`, `O04-04`.
2. A monotonic `stateVersion` on `FlashConversationUiState` with an `equals` that trusts it, and a **constant**
   `hashCode` (the review's fix: `equals` mixes version and structure, so no single field is a correct hash). `O14-05`.
3. `_conversationState` is cleared to `EMPTY_CONVERSATION` on close, and cleared again after the cancelled collector has
   joined unless another chat was opened meanwhile (a last in-flight emission used to re-publish the thread). `O02-02`.
4. ONE transaction for chunk completion + byte counter (`recordProgress`), reached through a `TransferStore` default
   method that Room overrides. `O06-07`/`O07-03` (the DAO existed on the branch without a caller).
5. `ConversationDao.getByIds` for search, and a `UNION` rewrite of `searchMembers` so the prefix branch is an index
   seek instead of being defeated by the leading wildcard of the contains branch. `O04-04`, `O06-09`.

### Context
Inbound receipt bursts re-derived the whole thread map, and both search paths scanned `org_directory_member`.

### Consequences
- Throttling costs up to 100 ms of visual latency on a reaction or a receipt tick and never loses the final value.
- A constant `hashCode` is a small cost wherever a state is compared structurally; these states are not map keys.
- The `UNION` cannot be worse than the `OR`: the contains branch still scans.

### Revisit when
A reaction or receipt needs to feel instant (drop to 50 ms), or D's summary projections give a state a cheap stable key.


## ADR-242 - Bounded history with target preservation, and summary projections (2026-10-31)

Folded from Stream D, corrected by the review.

### Decision
1. The conversation observation is bounded (`INITIAL_PAGE_SIZE = 100`) and `loadMoreHistory` grows the window.
2. A `FlashBackStackState.targetMessageId` deep link resolves how many messages are newer than the target
   (`countNewerThan`) and opens at `maxOf(100, count + 20)`. A stale target degrades to the newest page.
3. `SwarmContentSummary` and `OrgMemberSummary` exist so a listing can skip the `manifest` (up to 131 KB) and
   `statementBytes` BLOBs.

### Context
ADR-232 approved paging with the target requirement; an unbounded `SELECT *` over a long thread kept the whole history in
memory.

### Consequences
- **The paging window re-subscribes and re-reads every already loaded row** (`LIMIT n` over newest-first, no keyset).
  O(k^2) rows over one session, simple, and `PERF-D01` is the check that the UI does not jump.
- **The summary projections have no caller yet** (review 2.6): the one candidate needs `manifest`, and the two directory
  callers need `statementBytes`. `PERF-D03` decides between wiring and deleting; until then they deliver nothing.

### Revisit when
PERF-D01 shows a jump or an unacceptable re-read, or a listing feature needs the projections.


## ADR-250 - A single pass for the whole-file hash: **prepared, not delivered** (2026-10-31)

Folded from Stream T (`logs/streams/transfer/decisions-additions.md`), corrected by the review 3.1.

### Decision (as written by the stream)
Hash the whole file incrementally while slicing chunks instead of running `chunker.hashOnly` first.

### What is actually true
`MultiStreamDispatcher.send()` still starts with `resolvedDigest = fileSha256Hex ?: chunker.hashOnly(source)` and no
caller passes a digest, so an outgoing file is still read end to end before the first chunk is re-read and sent. The
change inside the stream is real but partial: `ChunkStream` no longer re-checks the prefix digest on a resume, and
`hashOnly` uses a 1 MB buffer.

### Why it cannot be finished without a wire decision
`FILE_START` carries the whole-file digest and is announced on every channel before any chunk, so the digest has to
exist up front. A true single pass needs either a new frame carrying the digest after the last chunk (and receivers
that accept it late) or buffering the file. **Gated in the plan section 8.** `PERF-T04`.

### Consequences
- REJ-02 is untouched: whole-file verification still happens on both ends.
- The 5.8 GB -> 1.9 GB figure belongs to ADR-250, not to today's `dev`.

### Revisit when
N or the owner takes the wire decision, or a device measurement shows the pre-pass is the dominant send delay.


## ADR-251 - Hash and write outside the pipeline lock (2026-10-31)

Folded from Stream T.

### Decision
`ReceivePipeline.onFrame` parses and hashes outside `PlatformLock` and takes the lock only for session lookup, the
duplicate check, the bit-vector update and the counter update.

### Context
One monitor serialised every receiver thread's hashing and disk write.

### Consequences
- The duplicate check is take-before-write, so two streams can write the same index concurrently; the sink's own
  positional write is internally locked, so a duplicate writes identical bytes to the same offset.
- The late-duplicate re-check inside the lock returns no event, so a chunk is ACKed exactly once.
- Chunk payloads are pooled buffers that `onFrame` releases on every path; a caller holding `frame.data` after the
  call gets a stale array.

### Revisit when
A sink implementation without its own internal lock is added (then the duplicate window becomes a correctness issue,
not a benign one).


## ADR-252 - `SeekableChunkSource` for resume: **introduced, inert without a host** (2026-10-31)

Folded from Stream T, corrected by the review 3.2.

### Decision
`SeekableChunkSource.openAt(offset)` plus `startIndex` handling in `ChunkStream`/`SendPipeline`/`MultiStreamDispatcher`,
so a resume can open at the first missing chunk instead of reading the prefix.

### What is actually true
No production source implements it: `executeSend` passes `ChunkSource { fileSourceOpener.open(uri) }`, a plain lambda, so
`source is SeekableChunkSource` is always false in the app (the only implementation is a test class). Resume now
**skips without hashing** the prefix instead of reading and hashing it, but the I/O is unchanged.

The review also found and fixed the bug this introduced: the dispatcher set `startIndex`/`pos` to the resumed index for
every source, so a non-seekable source opened at byte 0 while `ChunkStream` was told a later index - every frame carried
the previous chunk's bytes, and with the digest check skipped on resume the corruption only surfaced as a receiver
MISMATCH (ERROR-893). The rule now lives in `Chunker.openChunkStream`: seek when the source can, otherwise open at 0 and
`skip` the prefix, while the dispatcher's label and position stay at the pending index. `PERF-T05`.

### Consequences
- The skip is back, so resume is correct and unhashed for every source.
- `PERF-T01`/`PERF-T02` (2 GB send, resume) must assert payloads, not just counters - the stream's resume test only
  checked indexes and byte counts, which is why the bug passed it.

### Revisit when
`PERF-T05` adds an `openAt` over the filesystem path.


## ADR-253 - Endgame retransmission instead of a 15 s drain (2026-10-31)

Folded from Stream T.

### Decision
Before the feeds close, the materializer waits (bounded) for every chunk to have reached a wire once, lets the ACK batching
surface (200 ms), then resends what is still missing, twice at most. `ACK_DRAIN_GRACE_MS` drops 15 s -> 3 s. `O07-06`.
The 200 ms is measured *after* a bounded settle (2 s) in which every chunk must reach a wire once, because the first
version counted queued frames as missing (ERROR-894).

### Context
One lost chunk cost 15 s and a full session teardown.

### Consequences
- The wait is far shorter than the historical failure, and a lost chunk is recovered without a reconnect.
- The first version re-sent on a bare 200 ms look at the confirmed vector, which counts merely *queued* frames as missing:
  a resumed or slow send therefore put its whole queued tail on the wire two or three times (ERROR-894). The settle wait
  is what makes the retransmission mean "lost", not "not yet sent".
- The receiver ACKs in batches of 32 (`DEFAULT_ACK_EVERY`), so the last few chunks of a send are normally finished by
  their duplicate-triggered ACKs. That is by design even when nothing was lost.
- Not measured on a real slow link: `PERF-T09`, and the duplicate-round bound of a resume is `PERF-T10`.

### Revisit when
PERF-T09 shows a session ending while chunks are still in flight (raise back toward 5-8 s, do not return to 15 s).


## ADR-254 - `.part` staging: **prepared, not delivered** (2026-10-31)

Folded from Stream T, corrected by the review 3.3.

### Decision
`ReceivePipeline` renames `localPath` to the final name with `FileSystem.SYSTEM.atomicMove` once the file is verified, but
only when the path ends in `.part`.

### What is actually true
Nothing in the 1:1 receive path names the destination `.part`; the host passes the final display name. The `.part` users
in the tree belong to swarm piece storage and the hub file store. So the rename block is dead code today: a cancelled
receive still leaves its half file under the final name. `PERF-T06`.

### Revisit when
PERF-T06 gives the host a staging name (or deletes the block).


## ADR-255 - `O07-10` (drop TLS on the LAN) stays blocked (2026-10-31)

### Decision
Do not implement `O07-10`. Recorded as BLOCKED by REJ-01 and AGENTS section 19: LAN peers keep TLS with pinned TOFU
identities, so an eavesdropper on shared Wi-Fi cannot read or forge a transfer.

### Revisit when
A measured, credible CPU saving appears that cannot be had any other way.



## ADR-243 - Per-ABI *and* universal APKs, and a release script that verifies its own outputs (2026-10-31)

Implements ADR-232 item 9 (`OPT-O22-01`, `PERF-A04`). Folded from Stream A's reverted attempt, built by the integrator.

### Decision
1. `app/build.gradle.kts` enables `splits.abi` for `arm64-v8a`, `armeabi-v7a` and `x86_64`, **plus** `isUniversalApk`. The
   universal APK stays `Flash-<version>.apk`, the file every existing instruction names; the per-ABI files are
   `Flash-<version>-<abi>.apk` (about a third of the size, EXP-80).
2. `tools/build-release.ps1` deletes `app/build/outputs/apk/release` before the Android build, then reads
   `app/build/outputs/apk/release/output-metadata.json`, the build's own record, and fails when the file is missing, when a
   listed APK is absent and **when a listed APK is older than this build** (the old script only `Test-Path`ed one hard-coded
   name, so a leftover APK from an earlier build would be aligned, signed and shipped).

### Context
Stream A turned splits on and had to revert them, because `assembleRelease` stops producing `app-release-unsigned.apk`
and the script read exactly that. The owner answered (ADR-232): per-ABI *and* universal, with the script collecting outputs
and failing on a stale one.

### Alternatives considered
- Universal only (today's behaviour): one 54.63 MB file for everyone, double the download for a phone that can only use
  one ABI.
- Per-ABI only: small, but links to `Flash-<ver>.apk` and the store-install habit break.
- Trusting Gradle's exit code instead of the metadata: it cannot detect the stale-file case, which is the actual defect.

### Consequences
- A release produces four APKs; `SHA256SUMS.txt` covers all of them. Measured at 2.1.0: arm64 16.79 MB, armv7 11.16 MB,
  x86_64 18.19 MB, universal 52.15 MB.
- **All four carry the same `versionCode`** (AGP does not offset split codes; it wrote 4 for each). That is what a split
  install needs - the split set must match - and Android accepts an equal-code update of the same signature. The script
  prints the code so a forgotten bump stays visible; do not "fix" it by forcing offsets without a device test.
- A device that installed a split only accepts updates from that same split, so a split install is refreshed from that
  split and not from the universal APK.
- **Debug builds split too** (the DSL is variant-wide): `assembleDebug` now writes `app-<abi>-debug.apk` and
  `app-universal-debug.apk` instead of `app-debug.apk`. The runbook and backlog steps that named `app-debug.apk` were
  updated; a leftover file from before the change is stale.
- APK size per ABI and the update path are now device checks: `PERF-A01`, `REL-01b`.

---

## ADR-260 - A Compose stability configuration file for collections and domain models: **authored, wired into nothing** (2026-10-31, Stream U)

### Decision
`ui/chat/compose_compiler_config.conf` lists `kotlin.collections.*` and the two domain model packages as stable classes for the
Compose compiler's strong skipping.

### Context
`ComposeChatRepository` feeds the screen `List` instances that are structurally equal but referentially new on every Room emission.
Strong skipping compares parameters with `===` for classes it believes are unstable, so an unstable `List` defeats skipping on
`FlashMessageList` and `FlashConversationScreen` even when nothing changed.

### Status — read this before wiring it
**The file is added to no `build.gradle.kts`.** It is inert: no build reads it, so the promise is not in effect anywhere. The stream
had listed five packages as stable; the merged file lists only the two it reasoned about, and its header says plainly that:
- declaring `kotlin.collections.*` stable is an **unverified promise to the compiler**, and the failure mode of a wrong promise is a
  stale UI (a changed list that does not recompose), not a crash;
- wiring it is a build-file change and must land **alone**, so a stale-UI regression can be attributed to it.

### Revisit when
Someone owns `:ui:chat`'s build file and can wire it with a device test alongside. Device check owed: `PERF-U06`.

---

## ADR-261 - An optimistic echo is a UI-local overlay, never a durability claim (2026-10-31, Stream U)

### Decision
A sent message is drawn immediately as a `Pending` bubble from an in-memory overlay (`pendingOptimisticEchoes`), while the durable
row is still written by `onSendText` / `RealFlashChatRepository` as before. An echo is never marked `Sent`, never written to Room and
never counted as delivered.

### Context
Without a local echo the composer blanks and no bubble exists while SQLite commits, WAL fsyncs and Room re-runs the thread query -
tens to hundreds of milliseconds on a loaded handset, which reads as a lost message.

### How the overlay is retired (the part that matters)
The stream merged a version that matched echoes to rows **by text alone** and concatenated the overlay into `localMessages`. Both
are wrong in the same direction: any re-emission of an *old* outgoing row with the same text silently retires a fresh echo, and
folding the overlay into the durable list makes the two indistinguishable to every other consumer in the screen (search, pinned
messages, selection, Message Info). As merged:
- `FlashOptimisticEchoMath.unmatched` consumes **one echo per new outgoing row id** carrying the same text, where "new" means the id
  was not in the outgoing-id set captured when the echo was made. Sending the same text twice retires one echo per row; an unrelated
  emission cannot retire one early.
- `displayedMessages` is a render-time derivation, so an echo and its own durable row can never be on screen in the same frame;
  `localMessages` stays the durable list that every other consumer reads.
- The echo is recorded **before** `onSendText` is called (otherwise the durable row could already be in the known-id set and the echo
  would never match).

### Consequences / open risk
`onSendText` reports no failure, so an echo whose row never appears is never retired and a `Pending` bubble can sit at the bottom of
the thread for the session. Fixing that properly needs a completion/failure signal on the callback (an interface change), not a
timeout - a timeout would remove a bubble whose row is merely slow, which is the normal case on a loaded device. `PERF-U04`.

The stream's "<16 ms" render figure is unmeasured and is withdrawn (see `EXP-096`).

---

## ADR-262 - A single-pass `Layout` for the floating bottom-nav pill (2026-10-31, Stream U)

### Decision
`FlashBottomNav` replaces `BoxWithConstraints` with a custom single-pass `Layout`: the chip is measured with fixed constraints and
placed with `placeRelativeWithLayer`, and the translation/scale are applied in the layer-update phase.

### Context
`BoxWithConstraints` is a `SubcomposeLayout`: it defers its children's composition to the layout pass and keeps an independent
subcomposition slot table purely to read `maxWidth`. The pill needs no subcomposition - it needs the parent width, which a custom
`Layout` already has.

### Consequences
One fewer subcomposition slot table on every bottom-nav recomposition. No behaviour change (the pill's geometry and hit area are
unchanged).

---

## ADR-263 - Quoted reply cards drop `IntrinsicSize.Min` (2026-10-31, Stream U)

### Decision
`FlashQuotedReplyCard`'s `Row(Modifier.height(IntrinsicSize.Min))` plus a vertical accent `Box` becomes a single-pass
`Column(Modifier.drawBehind { drawRoundRect(...) }.padding(start = 3.dp + space8))`.

### Context
`IntrinsicSize.Min` forces a second measurement pass over every child. In a list of quoted replies, multi-line body text was measured
twice per card on every fling frame. `drawBehind` draws the accent line at the height the single pass already produced.

### Consequences
Half the text measurement per card. The accent line's geometry is now the card's own height by construction - it cannot disagree
with the measured height, which is what the `IntrinsicSize.Min` version was buying.

---

## ADR-264 - The voice card's 10 Hz tick moves out of composition (2026-10-31, Stream U)

### Decision
`playedBarCount: () -> Int` is passed to `FlashVoiceWaveform` and read inside the `Canvas` draw block; the duration label updates at
the second boundary through `derivedStateOf`; parsed waveforms are memoised in `FlashWaveformCache`.

### Context
Audio position updates every 100 ms. Reading `elapsedMs` in the card's composable body invalidated the whole card subtree ten times a
second for a label that changes once a second.

### Consequences
A tick now invalidates draw (the waveform) and at most one small composable per second. The stream's "90-100 % recomposition
reduction" is unmeasured and is withdrawn (see `EXP-096`).

`FlashWaveformCache` is keyed on `(amplitudes, barCount)` - initially on a hash of the amplitudes without comparing them, which
would have drawn another message's waveform on a collision.

---

## ADR-265 - A distance-bounded pre-jump before `animateScrollToItem` (2026-10-31, Stream U)

### Decision
When a search or quote jump target is more than 15 items away, `scrollToItem(preJumpIndex)` fast-forwards to within 10 items and
only then runs `animateScrollToItem`.

### Context
An unconstrained `animateScrollToItem` across hundreds of items makes `LazyColumn` compose, measure and place every intermediate
item, which drops frames on the main thread during a deep jump.

### Consequences
Deep jumps skip the intermediate items. The pre-jump lives inside the non-`reduceMotion` branch, so under reduce-motion the jump is
a plain `scrollToItem` - correct, and worth knowing before "fixing" it. The `> 15` threshold and the `10`-item lead are constants with
no measurement behind them; `PERF-U01` covers the felt result.

---

## ADR-270 - A priority-aware bounded send queue decouples socket writes from caller coroutines (2026-10-31, Stream N)

### Decision
1. `WsConnection` owns a `BoundedSendQueue<OutboundFrame>` (capacity 64, `priorityCapacity` 32), identical in `androidMain` and
   `jvmMain`.
2. Interactive frames - `sendText`, pings, PONGs, keepalives - go through the priority lane and leapfrog bulk frames.
3. Bulk file chunks go through the normal lane.
4. Physical socket writes move to a `writerLoop()` that drains the queue, so a caller never blocks on TCP backpressure.

### Context
Outbound frames previously held a monitor lock across the raw `OutputStream.write()`. When a large chunk filled the socket buffer,
every other frame - a chat message, a keepalive, a delivery receipt - waited behind it, which is what `OPT-O09-01` / `OPT-O14-01`
reported.

### Consequence that must not be undone
A full queue must **not** be reported as a channel failure. `StreamChannel.sendFrame` returns `Boolean` and the dispatcher reads
`false` as **permanent death of that channel** (it marks the lane dead and returns its un-ACKed chunks to the pool). Returning
`false` on "queue full" would therefore have killed a merely-behind writer's lane. The merged code waits, bounded to
`QUEUE_OFFER_TIMEOUT_MS = 5_000L`, and only then rejects with `Rejected(QueueFull)`; `notFull` is signalled whenever an item leaves
the queue and on close. Any future change to this path must preserve that distinction.

### Consequences
Callers never block on socket I/O; ordering within a lane is preserved. The stream's "< 1 ms dispatch" figure cited a test that does
not exist and is withdrawn (see `EXP-101`). Whether a chat message feels instant while a 200 MB transfer saturates the uplink is
`PERF-N02`.

---

## ADR-271 - Per-peer `SSLContext` caching so reconnects resume the TLS session (2026-10-31, Stream N; **security claim corrected by the integrator**)

### Decision
1. `FlashTlsContextFactory` caches `SSLContext` instances in `ConcurrentHashMap`s: `clientCache` keyed on
   `ClientKey(expectedDeviceId, pinVerifier, KeyManagersRef(keyManagers))`, `serverCache` likewise.
2. `sessionTimeout = 86400` and `sessionCacheSize = 256` on both the client and server session contexts.
3. `deferredPeerLeafFingerprintHex` is carried on `WsConnection` and read by the hosts (`WsFlashNetwork`, `JvmWsFlashNetwork`) and by
   the transfer client/server, which populate it, so the peer's leaf fingerprint is still available to the pin check when the handshake
   did not surface it.

### Context
A fresh `SSLContext` per connect meant TLS session caches - which are scoped to the `SSLContext` instance - were discarded on every
socket close, so every reconnect (Wi-Fi roaming, wake from Doze, a momentary fade) paid a full ECDHE + ECDSA handshake.

### Corrections to the stream's own text
- **The cache key is not `keyManagersIdentity`.** It is `KeyManagersRef`, compared by **reference identity** (`managers === other.managers`).
  The stream's first version keyed on `System.identityHashCode(keyManagers)`, on which an identity-hash collision would have presented
  **the wrong certificate**. The reference-equality wrapper removes that class of failure; do not "simplify" it back to a hash.
- **"Strict TOFU certificate pinning and identity verification guarantees remain 100% intact" is false as written.** On a resumed
  TLS 1.3 session the trust manager is **not re-invoked**: Java's session cache returns the established session before the
  `X509TrustManager` runs. What still holds is that the pin is checked at the point the session is created and that the resumed
  session is reachable only through the cached `SSLContext`, whose key includes `expectedDeviceId` and `pinVerifier`. That is
  *enforcement at session reuse*, not a per-connection callback, and this ADR must not be cited as the latter. `docs/security.md`
  carries the same correction.
- `deferredPeerLeafFingerprintHex` is a `WsConnection` **constructor parameter**, not something `WsConnection` computes.

### Consequences
Reconnects can resume instead of doing a full handshake; the session caches are what make that possible. The stream's "~32 ms -> ~3 ms"
is unmeasured - the test it cites times nothing (see `EXP-100`). `PERF-N01` is the measurement.

## ADR-280 - The CPU wake lock follows the session, and every lease is bounded (2026-11-01, Stream G; amended by the integrator)

### Decision
`DiscoveryEngineHolder` manages its `PARTIAL_WAKE_LOCK` through `updateCpuWakeLockState()`, mirroring `updateWifiLockState()`:
held while work exists — a transfer that is Transferring or Verifying, a call that has not ended, the PTT session floor,
a live session (`network.activeSessions` non-empty) or an active `WakeLockLease` — and released the moment the last of them
goes. Every lease carries `WAKE_LOCK_TIMEOUT_MS = 10 min`, refreshed by a 5-minute watchdog while its work is still live.

### Context
The lock was acquired once at engine start, with no timeout, and released only at full teardown, so an idle phone never
reached AP suspend. How much battery that cost is **not measured here**: `PERF-G01` is the device test (`dumpsys power` and
`batterystats`, with and without a peer connected), and the stream's "< 50 ms" / "> 90 % deep sleep" figures were withdrawn.

### Amendment (integrator, 2026-11-01) - a live session is work
As delivered, `needsWakeLock` did not include a connected peer, which is the case the lock was originally for. The mesh
keepalive is a **timer**, and a suspended CPU runs no timer: with the lock released, a connected peer would have timed this
device out inside one keepalive window while the app still showed it online — a silent background-delivery regression sold
as a battery win. The old KDoc said as much ("held to ensure keepalive pings are scheduled").

`hasConnectedPeers` is now part of `needsWakeLock` and a second collector on `activeSessions` re-evaluates the lock on every
session edge; without it the lock could only be re-evaluated when a transfer or call changed, so a phone that connected to a
peer and then went quiet would never take it. What the optimisation still buys: an isolated phone (no peers, nothing queued)
suspends instead of holding a lock for the life of the process. `PERF-G01` therefore has to be run both ways.

---

## ADR-281 - The keepalive worker looks at SQLite first, and honours the user's opt-in (2026-11-01, Stream G; amended by the integrator)

### Decision
`FlashKeepaliveWorker.doWork()` runs two scalar rowid-count queries (`outbox`, and `transfers` in Transferring / Verifying /
Queued / Paused and not dismissed) before booting anything. Nothing pending **and** the person has not switched on "Keep
listening in the background" means `Result.success()` with no engine, no socket bind and no wake lock. Otherwise it takes a
bounded lease and starts the engine to drain.

### Context
The worker booted the whole `DiscoveryEngineHolder` stack and waited `SESSION_WINDOW_MS = 45_000` every 15 minutes even with
an empty outbox and no queued transfers: a 180 s/hour awake ceiling by arithmetic, with the real per-run time unmeasured
(`PERF-G02`).

### Amendment (integrator, 2026-11-01) - the skip may not swallow ADR-232
The worker is not only a flush: the window it opens is the **only** time an otherwise-idle phone can be reached, so skipping
every run for an opted-in user would cancel the setting from inside the worker whose job is to restore what the system
stopped. The condition is now `hasPendingOutboundWork || keepListeningInBackground(applicationContext)`.

Reading that opt-in in a worker is not free. `DiscoveryEngineHolder.backgroundTransfers` is still `false` in a cold worker
process (nothing calls `AppEngine.start()` there), and the worker cannot open `FlashSettingsDataStore` itself: a second
DataStore for the same file throws **inside a process**, and the UI may later start in that same process. So the opt-in is
written by exactly one writer (`setBackgroundTransfers`, fed by AppEngine's initial read and its collector) into a
one-boolean `SharedPreferences` copy (`flash_flags` / `keep_listening_in_background`), and `keepListeningInBackground(context)`
answers "live mirror, else that copy", defaulting to `true` on a read failure (a broken read costs one engine boot rather
than silently switching the setting off). `FlashBackgroundService.evaluateServiceIdleStop` uses the same accessor, because a
`START_STICKY` regeneration also starts with an empty mirror.

Consequence, stated plainly: for a user with the opt-in **off** and nothing queued, the background device is not reachable —
which is what ADR-232 ("stop when idle") already meant.

---

## ADR-282 - `Verifying` counts for the Android 15 `dataSync` timeout (2026-11-01, Stream G)

### Decision
`TimeoutStopPlan.of` inspects `Verifying` as well as `Transferring`, so a transfer that is re-hashing when the 6-hour limit
lands is paused with `SERVICE_TIMEOUT` and saved for automatic resumption instead of being killed mid-verification.

### Context
On Android 15 (API 35) a `dataSync` foreground service has a cumulative 6-hour budget; `onTimeout` asked the plan which rows
must be paused, and `Verifying` was not one of them, so a large file could reach the limit during its whole-file SHA-256 and
be stopped with no state saved. Device check `PERF-G03`.

---

## ADR-283 - Screen-off downscales discovery to ECO, except while work is live (2026-11-01, Stream G)

### Decision
`DiscoveryEngineHolder` registers `ACTION_SCREEN_OFF` (with `RECEIVER_NOT_EXPORTED`) beside the existing `SCREEN_ON` /
`USER_PRESENT` registration. On screen-off, if no transfer, call or PTT session is active, it calls
`composite?.setScreenActive(false)`; an active workload holds the current mode and the downscale happens when that workload
finishes and the screen is still non-interactive (`PowerManager.isInteractive`). Screen-on restores the user's preferred
`STANDARD`/`BOOST` mode and re-arms discovery.

### Context
The screen receiver only listened for the screen coming on, so a phone locked in a pocket kept its `STANDARD`/`BOOST` tickers
and sweeps running. The "> 3,500 wakeups/hr" first written here was an estimate and is withdrawn; `PERF-G06` counts them.
This closes the Wave 2 handoff note: `FlashDiscovery.setScreenActive` existed but had no Android caller.

---

## ADR-284 - The `connectedDevice` foreground service stops when idle, and comes back (2026-11-01, Stream G; repaired by the integrator)

### Decision
`FlashBackgroundService.evaluateServiceIdleStop` arms a 30-second grace timer whenever sessions, transfers, calls, PTT and hub
relay all reach zero. At expiry the **live** state decides (no active session, no transfers, no online hub, `activeSessions`
empty, process no longer foreground-interactive); if it still holds, `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`,
and `onStart` brings the service back on return to the app. The question is asked on every mesh-activity change **and again
from `MainActivity.onStop`**. "Keep listening in the background" bypasses the stop; the Settings row now carries that name
(it used to say "Background transfers") and the honest subtitle that the system may still stop it (ADR-232, EXP-002).

### Context
The `connectedDevice` type was held indefinitely with nothing connected, which is the Google Play Android 14+ FGS policy
shape and keeps the app out of the `RESTRICTED`/`RARE` standby buckets.

### Repair (integrator, 2026-11-01)
As delivered the stop was effectively unreachable and one-shot. Backgrounding is not a mesh change, so the ordinary sequence
"open Flash with nobody nearby, then leave it" only evaluated while the app was on screen and declined; and a finished timer
could never re-arm (`idleStopJob?.isActive` is now the guard), so one declined round disarmed the mechanism for the life of
the process. `MainActivity.onStop` and the re-armable timer are what make it fire at all. `PERF-G08` covers all three arms.

---

## ADR-285 - Transsion keep-alive audio only while the screen is off, with an audio-focus cooldown (2026-11-01, Stream G)

### Decision
`TranssionHiberKeepAlive` observes `PowerManager.isInteractive`: the silent `AudioTrack` plays only while the screen is off,
pauses on screen-on and resumes on screen-off if the session is still active. `AUDIOFOCUS_LOSS` (or a refused request) arms
`PERMANENT_FOCUS_LOSS_COOLDOWN_MS = 10 min`, during which `determineBestTier()` skips the AUDIO tier and falls back to the
Bluetooth-scan or network-traffic shield; `onAppForegrounded()` clears the cooldown.

### Context
The Hiber freezer only freezes apps with the screen off (`IMPORT_SCREEN_OFF_FLAG = 389052`), so keeping the audio path powered
while the screen was on bought nothing; and background session changes re-requested focus without backoff, pausing or
stuttering a music player. The drain the first half saves is unmeasured (`PERF-G04`); the music-player behaviour is
`PERF-G05`. Known residual: during the cooldown the shield is spent waiting, so a Transsion device may freeze in that window.

---

## ADR-286 - The automatic subnet sweep waits 30 s after cold start (2026-11-01, Stream G)

### Decision
`DiscoveryEngineHolder.ensureStarted` defers `sweep.start()` by `INITIAL_SWEEP_START_DELAY_MS = 30_000L`. An explicit
"Scan network" and ordinary mDNS/NSD discovery stay immediate; only the automatic fallback sweep waits.

### Context
Cold start launched up to 254 TCP probes while SQLite was opening and the first Compose frame was rendering. The launch-time
saving is not measured (`PERF-G07`), and the cost is a slower join for a peer that only the sweep can find — by 30 s at most,
and only on a cold start, since a peer found by mDNS is unaffected.

---

## ADR-290 - Chunk bytes are staged outside the SQLite writer and published inside it (2026-11-01, Stream H; repaired by the integrator)

### Decision
`FileStore.putChunk` does its validation and its megabyte write outside `db.withTransaction`, into a uniquely named
`chunk-*.part` in the file's own directory. The transaction then re-validates, atomically **renames** the staged file into
place (a metadata operation in the same directory, not a second copy) and inserts the `file_chunk` row. A throw after the
rename deletes the published file; the staging file is always removed. A unique name matters because `OPT-O16-01` keeps three
chunks in flight and a retry can race the attempt it retries.

### Context
SQLite in WAL mode has one writer, so a 1 MiB disk write inside the transaction queued every other server write (relay,
mailbox, directory, device registration) behind chunk uploads.

### Repair (integrator, 2026-11-01)
As committed the branch wrote and moved the file **before** opening the transaction, which gave up "a committed `file_chunk`
row implies a present chunk file": a crash in between left a row whose download would 500 — and `complete()` checks counts and
byte totals, not file presence, so the file would even have been sealed. Staging outside and publishing inside keeps the
expensive I/O off the writer and the visibility switch inside the transaction. SQLite's single writer makes check+rename
atomic for this purpose. Crash test: `PERF-H07`; writer-hold measurement: `PERF-H05`.

### Alternatives rejected
Faster storage with the write inside the transaction (fails on loaded cloud volumes); a detached async chunk writer (same
orphan problem plus unbounded queues).

---

## ADR-291 - Three chunks in flight for hub file transfers (2026-11-01, Stream H)

### Decision
`HubFileTransfers` moves hub file chunks through a bounded worker pool (`CHUNK_CONCURRENCY = 3`) with sliding-window
dispatch, synchronising source reads and updating the done bitset per chunk under one mutex.

### Context
Stop-and-wait cost one round trip per 1 MiB chunk: on a 50 ms RTT link, 100 sequential round trips for 100 MB of pure idle.

### Why, and what is not claimed
Three chunks keep a latency-bound link busy while bounding heap to three buffers instead of the whole file, and correctness
is unchanged (seal + verify before write, done bit under the mutex). "2.5x-3.5x over WAN" and the `EXP-111` table
(3 350 ms -> 1 220 ms) were **withdrawn** on 2026-11-01: no harness produced them. `PERF-H02` is the measurement. The 50 ms
example is arithmetic on a hypothetical link, not a run.

### Alternatives rejected
A single multipart stream (no per-chunk resume, no per-chunk sealing); unbounded `launch` (buffer flood, OOM risk).

---

## ADR-292 - One handle per part file and one fsync per transfer: the durability cost, stated (2026-11-01, Stream H)

### Decision
`HubFileDisk` (jvm and android actuals) keeps one `RandomAccessFile` per part file open across chunk writes and performs a
single `fd.sync()` when the transfer finishes (`finishPart` -> `syncAndClose`). Delete, move and `close` evict the handle
first. `verify()` re-reads and re-seals every chunk from offset 0 before a download is called finished.

### Context
Each chunk used to open, seek, write, `fsync` and close the part file, and `replaceAtomically` (the state rewrite that
follows each chunk) fsynced too — roughly 1 600 fsyncs of each file for a 50 MB transfer at 32 KiB chunks. The per-fsync cost
is unmeasured; the "1-5 ms / 3.2 s" first written here came from no run.

### Cost, in both directions
1. The last chunk bytes may not be on the platter while their done bit is. `verify()` turns that into
   `HubFileError.Integrity` -> one full refetch (`verifyFailures++`), never a silently accepted corrupt file.
2. The state file lost its own `out.fd.sync()`, so after a power loss the done set can also lag **behind** the data — the
   cheaper direction: a few chunks are fetched again.

Neither direction produces a file the app calls complete and then cannot open; both cost re-download. A reader looking for
"durable at chunk N" will not find it and must not assume it. Residual: an interrupted (paused) transfer holds its
descriptor until it resumes, finishes or is deleted — one per paused transfer, bounded in practice but not capped. Revisit if
a user can queue many paused hub downloads.

---

## ADR-293 - Delegation revocation history in one indexed join (2026-11-01, Stream H)

### Decision
`SqliteRevocationService.revokeDelegation` inspects the certificate history of the revoked serials with one
`INNER JOIN hub_delegations d ON c.delegation_serial = d.serial` instead of one query per serial.

### Context
Revocation walked every revoked serial and queried its chain individually — an N+1 loop inside the write transaction. The
join holds the writer for one statement instead. How much that shortens the hold is unmeasured (`PERF-H05`-adjacent); the
"~2 100 ms -> ~8 ms" is withdrawn.

---

## ADR-294 - One encoded frame per group fan-out (2026-11-01, Stream H)

### Decision
`RelayFrameRouter.handleGroupSend` encodes the `Deliver` frame once and reuses the text for every recipient.

### Context and soundness
Fan-out re-serialised the identical payload per member on the relay dispatcher thread. `RelayFrame.Deliver` has **no
per-recipient field** — the frame is identical for every member — so one encoding is valid for all of them; the socket write
is still per recipient. The timing/allocation saving is unmeasured (`PERF-H06`); "8.2 ms -> 0.4 ms" is withdrawn.

---

## ADR-295 - O(M+D) directory sync, O(1) roster checks, no intermediate strings (2026-11-01, Stream H)

### Decision
`OrganizationDirectory.getSyncChanges` computes department member counts once (one aggregate) instead of scanning members per
department; `GroupCharter`/`Department` cache `memberSet`/`adminSet` lazily so membership is `Set.contains`; known-size
collections are pre-sized; `utf8ByteCount` counts a UTF-8 budget without building intermediate strings.

### Why
At 20 000 members and 100 departments the nested count was O(D·M) and roster checks were linear scans run per frame. Two
complexity classes genuinely drop — O(D·M) -> O(M+D) and O(n) -> O(1) per check — and that is visible in the code, not
inferred from timing. The "over 80 % faster generation" headline is unmeasured and withdrawn; `PERF-H01` is the measurement.

---

## ADR-296 - Batched mailbox receipt acks: the transport exists, the caller does not (2026-11-01, Stream H; capped by the integrator)

### Decision
`RelayFrame.RecvAck` gains an additive optional `ids: List<String>?`; `MailboxStore`/`MailboxQueue` gain
`acknowledgeBatch` (one transaction, JDBC batch deletes); `handleRecvAck` applies a batch under the same per-device budget;
`FlashRelayClient.acknowledgeReceipts` splits a list into frames of at most `MAX_RECV_ACK_IDS = 100`.

### The cap is load-bearing
`RelayFrameCodec` rejects a frame with more than 100 ids **as a whole**, so an uncapped list would have made the client throw
on its own ack and the hub redeliver the same messages for ever, on any drain longer than 100. The client therefore splits at
the codec's own limit.

### Honest scope
No product path sends a batch today: `HubChatBridge.handleInbound` still acks one delivery at a time. Until the drain
collects ids, the change is neutral. `PERF-H04` records the owed measurement. The wire change is additive and optional, so an
old client's single-id ack and an old server reading `msgId` both keep working.

---

## ADR-297 - Streaming member projection during directory sync (2026-11-01, Stream H)

### Decision
`OrgDirectorySync` stages `StagedMember(member, delegationSerial)` per page without pre-serialising `statementBytes` or
computing SPKI fingerprints, and projects `OrgDirectoryMemberEntity` lazily as Room inserts the rows.

### Context and what is not claimed
A full sync built every member's serialised statement and fingerprint before applying the page. Peak heap should now scale
with the page rather than the directory — a structural claim. The "35-45 MB -> < 4 MB" figures came from no run and are
withdrawn; `PERF-H01` (20 000 members on a 2 GB device) is the measurement. Failure atomicity is preserved: the batch is
still one Room transaction, so a failure rolls the whole page set back.

---

## ADR-298 - REJECTED: suppressing the presence REST poll while the relay is connected (2026-11-01, Stream H)

### Status
**Rejected by the integrator and reverted (`8b622a9b`).** Kept because the reasoning is instructive, not because it stands.

### What was proposed
`OPT-O16-03` slowed `GET /directory/presence` to once per 10 minutes (`RELAY_ONLINE_PRESENCE_POLL_MS = 600_000L`) whenever
`relay.state.value.isOnline`, on the claim that the connected tunnel delivers presence another way.

### Why it is false here
- `EnterpriseHub.hubOnline` has exactly two writers: the poll, and the clear-on-unenrolled path. Nothing else sets it.
- `HubPresence.kt` states in its own KDoc that the hub serves presence over REST and **has no presence push**; `RelayFrame`
  carries chat, mail and receipts — no presence frame.
- So with the relay up the only presence source stopped updating completely: the delivered code read
  `} else if (!isRelayOnline) {` around the request, so while the tunnel stayed up the poll **never fetched** and
  `hubOnline` kept whatever it last held. The 600 000 ms constant only bounded how often the relay state was re-read, so the
  staleness was not "ten minutes" but the whole length of the relay session - and `HubFacade` picks the `HUB` route from
  `hubOnline` (ADR-229), so a colleague appearing or disappearing stayed mis-routed for that entire time. (This review
  first recorded it as "30 s to 10 min", which understated it; corrected on reading the reverted hunk. The "30 s" was
  never the code's value either: `HubPresenceDefaults.POLL_MS` has been `15_000L` since the poll was introduced in
  `f32f5e16`, and nothing overrides it, so the saving the finding claimed was twice what the constant allowed, before
  it turned out to be no saving at all.)

This is Wave 2's `O10-05`/`O10-07` failure mode again: an unmeasured saving bought by deleting an invariant the code
documents. The uncited "120 radio activations/hour" and the "95 %" saving are withdrawn with it.

### What would make it revisitable
A hub->client roster presence event on the relay feeding `hubOnline`, after which the poll can become a minutes-scale
reconcile. That is a wire change and an owner decision.

---

## ADR-299 - A deployment profile, not a code fix, for hub connection scale (2026-11-01, Stream H)

### Decision
The hub's behaviour under large connection counts is treated as a deployment profile: the systemd and Docker templates and
`docs/deploy/HUB-SERVER-DEPLOYMENT.md` mandate `-Xmx2g`, `-XX:+UseG1GC` and `-XX:+ExitOnOutOfMemoryError`, and say what each
is for.

### Why
G1 keeps pause times tolerable with many sockets, `ExitOnOutOfMemoryError` turns a wedged half-alive process into a restart,
and 2 GB is the size the templates document. The failure mode (OOM under load) becomes legible instead of opaque.

### The figures are estimates
"~350 KB per connection", "~1.75 GB at 5 000 connections" and "a cliff at ~1 200 with `-Xmx512m`" were never produced by a
load run — `RelayLoadTest` exists but was not driven to those counts. `PERF-H03` records the owed soak. The configuration
baseline stands regardless of the exact numbers.

---

## Wave 4 reviewed decisions — 2026-11-01

Actual common base: `baf77753`; delivered E tip `00a7a51f`, K tip `6d9c9227`. The entries below fold the reviewed
stream decisions, not their superseded performance claims. At initial recording, repairs are targeted-tested in the
worktrees and not yet merged; merge/gate evidence belongs in `logs/progress.md` and plan §10. Full dispositions and
preserved history: `logs/streams/{desktop,kernel}/INTEGRATOR-REVIEW.md` and each stream's fragments.

## ADR-300 — Window-owned DropTarget with an updated whole sender (OPT-O19-01)

### Decision / context
Retain `DisposableEffect(window)` and updated navigation/header/pane/chat state. Also retain
`rememberUpdatedState(::sendFileToPeer)` and invoke the current function positionally with all arguments/defaults.
The local sender captures the current chat repository: pre-boot `EmptyFlashChatRepository` is not a forwarding
proxy. Updating only peer/header values leaves the DropTarget using that obsolete repository (`ERROR-948`).
ERROR-941's direct-call workaround is superseded: named arguments are illegal for function-type invocation,
but positional invocation preserves the updated closure without that compiler error.

### Verification / limits
Structural ownership regression passes. Actual AWT drop/navigation/pre-boot behavior: `PERF-E06` TODO.
Registration lifecycle is narrowed, not a measured frame/allocation gain.

## ADR-301 — Distinct notification-relevant transfer snapshots (OPT-O19-02)

### Decision
Filter toast rows to actionable Offered/retryable Failed transfers, then distinct relevant fields. Notifications
distinct id/state/fileName/peerName/direction/errorMessage, ignoring byte/speed/ETA churn. This is distinctness,
not timed throttling/debouncing. No measured 100 Hz emission rate or comparator defect was established.

### Verification / limits
Host suite passes; actual prompt/action/notification behavior remains `PERF-E02` TODO.

## ADR-302 — Narrow size-class invalidation, not all resize recompositions (OPT-O19-03)

### Context / decision
Base already read `LocalWindowInfo.containerSize` and density with an AWT first-frame fallback, not raw window.width
as its live width source. Remember a derived width-size class; class consumers invalidate at 600/840 dp boundaries.
Full pane geometry still observes actual width and may recompose/layout within a class. No zero-root-recomposition
claim. Compile/host checks pass; resize profiling remains `PERF-E02` NOT MEASURED.

## ADR-303 — Settings-local collection without moving controller lifetime (OPT-O03-10)

### Decision
Collect Settings-only flows in `DesktopSettingsDestination`; enterprise sheet values in their consumers. Preserve
radio controller ownership at application root, above the conditional window, using engine.scope; pass it down.
Stored ON initializes without visiting Settings; tabs/minimization/tray do not recreate/dispose it (`ERROR-944`).
Moving StateFlow collection does not authorize moving an operational owner's initialization/lifetime.

### Verification / limits
Structural ownership regression passes. Radio startup/tab/tray hardware check: `PERF-E07` TODO. No driver change.

## ADR-304 — Background crypto warming and non-initializing composition view (OPT-O19-06, OPT-O01-05)

### Decision
Lazy crypto/ephemeral key/pairing initialize during background assembly before readiness/discovery. Unconditional
composition uses nullable readyPairing, returning null before readiness, with keyed flows/effects/fingerprints.
Premature lazy access can generate on UI or wait on another thread's lazy monitor: by lazy alone was insufficient
(`ERROR-945`). Ready user actions can use the coordinator. Key/vault/pairing formats remain unchanged.

### Verification / limits
Boot regression proves constructor/pre-ready view do not initialize pairing and post-ready view does. First-frame
latency is NOT MEASURED; no immediate-frame guarantee. `PERF-E01` TODO.

## ADR-305 — Guard GHOST and every workload edge in desktop idle downscaling (OPT-O19-07)

### Decision
Use existing screen-active seam for window visibility/minimization. Active window, selected GHOST, Transferring/
Verifying row, non-ENDED call or non-Idle PTT prevents downscale. Reevaluate workload START and FINISH and mode
changes while inactive. Restore selected mode when active. Minimized GHOST must never become advertising ECO
(`ERROR-943`). Hub REST presence poll remains ungated (ADR-298).

### Inherited limits
Desktop connectionPolicy still reads selected mode; JmDNS/multicast honor advertising but not all Composite ECO
browse knobs. Mode transitions alone prove neither quieter sweeps, reduced power, fewer sessions nor desktop
disconnection. The delivered "downscale drops sessions" explanation is not established by these callers.

### Verification
Real host-engine tests cover idle/restore/GHOST and transfer/call START/FINISH; helper truth table covers PTT.
Packet/liveness/power and real PTT checks remain `PERF-E03` TODO.

## ADR-306 — One owner for asynchronous desktop output and shutdown (OPT-O20-03)

### Decision
DesktopFileLogSink producers offer raw Entry records to bounded queue 4096; overflow drops newest/counts it. One
worker formats, writes console/file, flushes and closes. Actual file writer buffer is 16,384 characters, not 8 KB.
The old FileWriter also had internal buffering; the entire baseline was not unbuffered.
Shutdown closes admission and joins that worker. Timeout returns false, never writes/closes under an in-flight
record or starts a second writer (`ERROR-946`). Output failures remain best-effort diagnostics.

### Verification / limits
Latch tests cover dequeued record, overflow and timeout without premature close. Raw records are temporarily
retained. No all-lines guarantee under overflow/disk failure/forced kill. Real process checks: `PERF-E04` TODO.

## ADR-307 — Host coroutine concurrency bounds, not total JVM-thread cap (OPT-O14-06)

### Decision
If unset, set kotlinx.coroutines.io.parallelism=16 before initialization; engine IO view uses limitedParallelism(8).
Networking/native/other JVM pools remain. These operation-concurrency bounds are not a cap of 16/20 total threads.
No measured 28–34 to under-20 saving is established; `PERF-E05` TODO.

## ADR-308 — Documented observable Windows reduced motion (OPT-O24-08)

### Decision
Replace unsupported AWT property names/non-observable atomic preference with SystemParametersInfoW,
SPI_GETCLIENTAREAANIMATION=0x1042, 32-bit BOOL output using existing JNA. Only successful query with output zero
means animations disabled. Failure is unknown. Cold IO Flow polls every five seconds, distincts values and preserves
last learned value on failure. Collect Compose state above conditional window; main window/toast combine with
Flash's setting. No new dependency. Mac/Linux OS detection is not implemented; in-app setting still works.

### Source / verification
Verified official source, checked 2026-11-01:
https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-systemparametersinfow
BOOL output, Vista+ API, zero uiParam/flags for read-only query. Mapping/observable-update tests and real read-only
Windows query pass. Runtime visual toggle/window/toast check: `PERF-E08` TODO. ERROR-947 supersedes AWT/macOS claims.

## ADR-309 — Lazy common and large taskbar icon caches (OPT-O19-06, OPT-O01-05)

### Decision / limits
Common 16/24/32/48/64 and large 96/128/256 caches are both lazy. Production getBaseIcons requests common sizes.
getAllBaseIcons can request large sizes but has no caller: high-DPI selection is not integrated/proven. Counts/cache
identity tests pass; DPI/clarity/startup profiling remains `PERF-E01`/`PERF-E02` TODO.

## ADR-310 — Source-compatible level-gated logging and direct-format probes (OPT-O20-01, OPT-O20-04)

### Context
The base `FlashLog` had `i`/`w`/`e`, not an existing `d` API. Enabled eager String calls still construct their arguments
before entering the logger. The original probe sanitizer already used a character loop, not a per-field regex.
The delivered "11 FPS contributor eliminated" and "zero-allocation probes" claims are withdrawn.

### Decision
- Add DEBUG and an INFO-default process-wide minimum level; preserve the existing eager overloads.
- Add inline lambda overloads, checking the level before evaluating the message. No per-tag filtering is implemented.
- Keep the vararg probe API and add zero-through-eight-field flat overloads. Append sanitized fields directly to the
  destination builder without changing probe names, field spelling, order, the 80-character bound, or null/empty/control handling.
- Copy the registered header-field list and capture one reference when exporting. Do not index a newly replaced volatile
  list during the same export (`ERROR-955`). Arbitrary values are not deep-copied.

### Consequences / limits
Disabled inline message bodies are not evaluated. This is unit-tested, not a claim about deployed frame rate.
No production minimum-level deployment or broad migration to lambda/flat calls was found. Benefits requiring those
callers are infrastructure until adopted. Flat callers avoid their Pair and vararg-array construction; builders,
output Strings, boxing and arbitrary `toString()` can still allocate. Existing vararg callers retain their caller
allocations. Host builds test source compatibility, not every external binary consumer's ABI compatibility.

## ADR-311 — Android writer formatting with synchronized flush and gzip snapshot (OPT-O20-02, OPT-O20-06)

### Decision
Ordinary writes enqueue raw timestamp/level/tag/message/throwable records. The writer normally performs date,
redaction and throwable formatting, then appends through an 8 KiB buffer. Admission has a separate monitor/wake
semaphore; overflow drops newest/counts it. Dequeue, formatting, append, explicit flush/crash and gzip copying share
a reentrant disk monitor so flush cannot miss a dequeued record (`ERROR-956`). Export cannot replace a rotating
source. Stop closes admission, wakes the writer, flushes and joins.

### Consequences / limits
Raw messages/throwables remain temporarily in a bounded queue; AGENTS §24 still forbids secret logging. Explicit
flush/crash/export can format/block on their caller; a forwarding sink has its own latency. Storage failures are
best-effort, not durable delivery. Gzip includes the standard CRC trailer, not independent verification. A stable
copy holds the disk monitor while producers can fill/overflow the queue. `exportGzip` has **no app caller**: Android
Share logs still manually creates text/plain `.txt`. `PERF-K03` uses an explicit developer harness. Retention is five
approximately 1,000,000-byte files with one encoded-line overshoot each, not 2.5 MB or a strict total-byte bound.
All compression/caller-time/flash-wear headlines remain NOT MEASURED (`EXP-124`).

## ADR-312 — Immutable public-key cache and Provider selection, not keyed operations (OPT-O15-01..04)

### Decision
- Keep a synchronized access-order LRU of at most 1,024 parsed public keys. Each map key owns copied SPKI bytes and
  parsing uses that exact snapshot (`ERROR-953`); never retain mutable caller equality data.
- Cache EC/AES-GCM/HMAC Provider selection; each parse owns a fresh KeyFactory. Do not assume shared factories have
  a portable concurrent-use contract.
- Reject delivered keyed Cipher/Mac ThreadLocals (`ERROR-954`). Fresh keyed operations use the cached Provider;
  `doFinal`/`reset` leaves initialized capability, not erasure. ERROR-952's replacement-Cipher workaround is superseded.
- Retain/reset only non-keyed SHA-256 ThreadLocal; streaming hashers own separate digests. KeyFileVault shares the
  existing SecureRandom. Android/JVM actual duplication remains intentional (D1 = Option B).

### Consequences / limits
AES-256-GCM, key sizes, nonce/AAD, ECDSA/ECDH and identical immutable hub-chunk resealing are preserved. Fresh objects
are not a zeroization guarantee. Immutable byte equality handles hash collisions; public cache membership is not
trust/authorization. `O15-02` is partial: Android PassphraseKeeper still creates its own RNG, while engine presence
salt already captured one on the base. `O15-04` changes the security helper, not transfer Sha256/platformSha256 or
IncrementalSha256/HashingSink. No new source set/dependency/algorithm/wire format; no speed/FD/heap improvement measured.

### Official sources — verified 2026-11-01
https://developer.android.com/reference/javax/crypto/Cipher and https://developer.android.com/reference/javax/crypto/Mac:
full-page extraction verified initialized-state reset/same-key reuse and Provider-object factories returning new
operations, after navigation-only/truncated WebFetch excerpts failed. Independently verified JDK 21:
https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Cipher.html and
https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Mac.html. Neither promises erasure.
Physical Android provider parity is `PERF-K05` TODO. See ADR-350 and `docs/security.md` for the shared contract.

## ADR-313 — NFKD folding with ASCII fast path and bounded LRU (OPT-O25-03)

### Decision / limits
Preserve NFKD, combining-mark removal and lowercase; ASCII bypasses normalization/regex. Android/JVM use one
top-level combining-mark regex and synchronized 512-entry access-order cache. The bound is entries, not total bytes.
Unicode, compatibility forms, decomposed accents, Turkish-locale equivalence and concurrent hit/miss/eviction tests
pass. No semantic defect confirmed. Delivered 216/120 ns and >95% claims lack a paired harness and are withdrawn
(`EXP-120`, `PERF-K04`).

## ADR-314 — Retain every security test and cover Android actuals (OPT-O27-06)

### Decision / verification
Do not tag out/exclude any security tests. Enterprise/server/messaging coverage remains in the inherited gate.
Explicitly add common/security Android-host suites alongside JVM coverage so classifier/actual/logger tests are not
silently omitted. Repaired K targeted run: common JVM 19, common Android host 144, security JVM 174 (two documented
POSIX skips), security Android host 265 in 33 suites; **602 tests, zero failures/errors**. Counts describe that
revision, not a fixed 170-test contract. No test removed to obtain green.

## ADR-350 — Optimization must preserve keyed-operation and immutable-identity lifetimes

### Date / status
2026-11-01; integrator security decision, accepted for reviewed Wave 4 repairs. No primitive or wire change.

### Context / alternatives
K cached initialized Cipher/Mac instances on long-lived threads and retained mutable caller SPKI bytes as cache keys.
Correct crypto output did not prove safe ownership. Retaining keyed operations, replacing one only on IV-reuse error,
and sharing mutable equality data are rejected. Removing all caches was unnecessary: public material, provider
selection and non-keyed digest reuse have distinct lifetimes.

### Decision
Cache Provider selection, not keyed capability; create fresh keyed operation/factory instances. Public-key cache
keys own immutable encodings and parsing/equality use the same snapshot. Cache hits never bypass verification,
pairing, pinning or authorization. Keep all security tests; add Android-host actual coverage. Never lower algorithm,
key-size, nonce/AAD, TLS/pinning or wire guarantees for an allocation headline.

### Consequences / verification
Fresh operation lifetime is not guaranteed zeroization of application/provider/GC-managed memory. Android and JDK
contracts independently verified 2026-11-01 (ADR-312) reset to initialized state, not erasure. Initial Android excerpt
failures are preserved, not credited as evidence. Host parity/concurrency/mutation regressions pass; physical provider
behavior remains `PERF-K05` TODO. Numeric benefits are NOT MEASURED. Raw bounded log queues never authorize secret
logging. Revisit only with a separately reviewed, measured alternative preserving these ownership/security invariants.

---

## ADR-330 — The radio read loop waits on a 60 s heartbeat, not a 250 ms poll (2026-11-02)

### Status
IMPLEMENTED by stream R (`OPT-O26-01`), merged 2026-11-02. Unit-tested; **not device-verified**.

### Context
`KissTncDriver.readLoop` called `ByteLink.read(buf, readTimeoutMs)` in a `while (isActive)` loop with
`readTimeoutMs = 250`. The loop does nothing with a 0 result — no probe, no state change, no retry — and its only real job
is to be cancelled, which `serve()`'s closer already delivers by calling `link.close()`. The 250 ms therefore bought four
wake-ups a second for nothing: EXP-130 counted **14 401** `read` calls per simulated idle hour against **61** with the new
default, measured side by side in one test binary.

### Decision
`KissTncConfig.readTimeoutMs` defaults to `DEFAULT_READ_HEARTBEAT_MS = 60_000` and is documented as a liveness **bound**,
not a poll interval. It is kept finite rather than infinite for one reason: a `ByteLink` that neither delivers bytes nor
honours `close()` must not be able to hold the read loop for the rest of the process. `require(readTimeoutMs > 0)` keeps
"infinite" unrepresentable.

### Alternatives considered
- **Infinite timeout (the audit's proposal).** Rejected: cancellation would depend entirely on every platform link honouring
  `close()` from another thread. 60 s costs 60 wakes an hour and removes that reliance.
- **Keep 250 ms.** Rejected: it is the cost the finding names, and the old comment's stated reason ("check for cancellation")
  is not what the loop does with the 0.
- **Emit a probe on each heartbeat.** Rejected: one `radio.*` line a minute per connected radio would drown the probe log.

### Consequences
Three test rigs that pass `readTimeoutMs = 50` explicitly are unaffected. The desktop serial link keeps
`TIMEOUT_READ_SEMI_BLOCKING`, so a read still returns as soon as **one** byte arrives and only the give-up interval grows;
`TIMEOUT_READ_BLOCKING` was deliberately not used because it waits for the whole buffer. Device behaviour — a text still
arriving after an idle hour, and the phone no longer waking 4×/s — is owed as `PERF-R01`.

---

## ADR-331 — Radio ACK bookkeeping and the priority lanes are bounded; a full ACK lane pauses reception rather than dropping an acknowledgement (2026-11-02)

### Status
IMPLEMENTED by stream R (`OPT-O26-03`), merged 2026-11-02, **amended by the integrator review**. Unit-tested; not
device-verified.

### Context
`RadioChatEngine` kept `pendingAcks: HashMap<Long, PendingOutbound>`, one entry per sent text, removed only by the peer's
cryptographic ACK. On a lossy channel an ACK is often lost, so entries lived for the life of the process. The four priority
lanes and `BlockingStreamReader.chunks` were `Channel.UNLIMITED`, so a disconnected or slowly paced radio could grow them
without limit.

### Decision
1. `PendingAckTable`: 256 entries and a 30-minute TTL (the outbox gives up on a radio send after 30 minutes), applied on
   insert, oldest evicted first.
2. The four priority lanes are bounded at `LANE_CAPACITY = 32` and keep using the suspending `send`.
3. `BlockingStreamReader.chunks` is bounded at 32 chunks with a **blocking** `send` from the pump thread, so RFCOMM flow
   control pushes back on the radio instead of bytes being dropped — a dropped byte would corrupt a frame.
4. Because (3) is the one place a *thread* can park, `BlockingStreamReader.close()` ends it: it closes the channel and
   **interrupts the pump thread** (integrator repair, ERROR-973). Closing the socket alone wakes a pump blocked in
   `InputStream.read`, not one parked handing a chunk over, and closing the channel alone did not release the parked
   sender in 3 of 3 full host-suite runs.

### Why bounding `pendingAcks` cannot lose a delivery
An evicted entry only means the ACK for that message is not matched. The outbox retries and re-sends **the identical
frame** (ERROR-869: the same counters, so the receiver sees a duplicate) and the receiver re-ACKs without storing the
message twice (ERROR-870). The cost of an eviction is one retransmission and a longer "waiting for acknowledgement" line,
never a lost message.

### Alternatives considered
- **Unbounded map with a periodic sweep.** Still unbounded between sweeps, and needs a timer.
- **`trySend` and drop the ACK when the lane is full.** Rejected by the stream; the integrator implemented it, measured it,
  and reverted it — see the amendment.
- **`Channel.UNLIMITED` with a byte budget.** More code, and the frames of one text are already bounded by the 16-segment
  message cap.

### Amendment 2026-11-02 (integrator review) — which lane may park its producer
The lane justification as first written ("the producer is already a suspending send path that waits for the transmit
result") is true of EMERGENCY, TEXT and LOCATION but **not** of ACK: `queueAckFrame` runs inside `rxCollectorJob`, so a full
ACK lane pauses the *receive* path. That pause is nonetheless the right trade:

- It is bounded at about one lane — 32 frames of airtime. The inbound rate and the ACK backlog scale with the same airtime,
  so the frames that accumulate meanwhile stay roughly constant (~32–40) at any baud rate, comfortably inside
  `KissTncDriver.rxFlow`'s 128-frame buffer with `DROP_OLDEST`. At 1200 baud the pause is ~16 s and nothing is dropped.
- The radio is **half-duplex**: while the pump transmits, the station is not receiving anyway.
- Dropping the ACK is not free: the peer retransmits the **whole message** — up to 16 segments, ~53 s of air for 3 KB at
  1200 baud (EXP-133) — to recover an acknowledgement that could have been queued for a fraction of that.

`RadioChatEngine`'s lane comment now states the real ACK producer so the next reader does not rediscover this. Revisit if a
link's inbound rate ever vastly exceeds its outbound pacing, or for a full-duplex / deeply buffered TNC.

### Consequences
Memory per engine is bounded at ~256 pending entries plus 4 × 32 queued tasks (each at most 16 frames of 236 B). A
pathological receive burst pauses the rx collector instead of growing the heap, and the frame source keeps its own
128-frame drop-oldest buffer. Device behaviour is owed as `PERF-R04`.

---

# Stream S (swarm) decisions - 2026-11-02

Merged with stream S (6eff1714). These are the decisions taken inside the findings; the reviewer's checks are in
`logs/streams/swarm/INTEGRATOR-REVIEW.md`.
## ADR-320 — The piece scan keeps its rarity semantics exactly, indexed instead of rescanned

### Context
`OPT-O08-01` asked for a rarity index in `ContentState` and an incremental update on HAVE/PIECE_STORED. That makes every
mutation path (HAVE, HAVE_ALL, SUMMARY, PeerUp, PeerDown, membership change, restore) responsible for keeping a parallel
counter array correct, and the engine is property-tested for determinism and for 7 wire invariants — a counter that
drifts silently would change which piece is requested, not crash.

### Decision
Compute the holder counts **once per scheduling pass** with a bit-sliced ripple-carry adder over 64-bit words, materialise
them into `buckets[k]` (a bitset of missing, still-eligible pieces with exactly `k` eligible holders), and keep the index
exact for the rest of that pass only: `onPeerRequested` moves one piece's bucket and drops a peer whose window just filled.
Across passes the index is rebuilt. `PiecePicker.pickNextPiece` (the original scan) stays as the semantic oracle and is
compared slot by slot by `PieceScanEquivalenceTest` over 250 randomised topologies.

### Consequences
- One pass costs `peers × words × levels` word ops plus one read per missing piece instead of `P × N` per requested piece:
  measured 1,308,320 -> 4,096 holder reads for a 16-slot pass (EXP-125).
- No counters to keep in sync across events, no risk of a drift that only shows up as "it picked a slightly different
  piece".
- The index is stale between passes, which is correct: the pass rebuilds it from the live bitfields.

### Revisit when
A profile shows the per-pass rebuild itself dominating (it is ~26k operations for 4,096 pieces); then an incremental index
becomes worth the invariant risk, and `PieceScanEquivalenceTest` is the safety net to extend.

---

## ADR-321 — A saturated swarm sends control frames and drops pieces, never the other way round

### Context
`OPT-O02-04` asked for bounded queues. A single bounded queue cannot be trivially safe: a dropped `Piece` frame is
recovered by the requester's timeout, but a dropped `CANCEL` is a cancelled file that keeps downloading, and a dropped
`SOURCE_STATUS(LOST)` leaves members waiting on an origin whose file is gone (ERROR-109).

### Decision
`SwarmSendQueue` is bounded at 16 frames per peer. When it is full a **piece** frame is dropped and counted
(`swarm.send.dropped`); a **control** frame is never dropped — it waits on the queue in a background coroutine. The queue
is per peer and per direction, so a slow member cannot starve a healthy one.

### Consequences
- Outbound memory per peer is capped instead of unbounded (a stalled link used to accumulate megabyte frames).
- Under saturation a peer loses piece frames and re-requests them after its 5 s timeout: throughput degrades, correctness
  does not.
- Control frames can overtake a dropped piece frame; the protocol already tolerates that (frames are independent and the
  piece is re-asked).

---

## ADR-322 — Serve-slot fairness is deficit round robin with an age gate, inside the existing BUSY answer

### Context
ADR-232 approved `OPT-O08-03` as "age-weighted / deficit round-robin serve slots, no wire change". The slot set is also
the admission control that keeps `READ` concurrency inside the profile budget, and the wire has exactly one way to say
"not now": `REJECT(BUSY, retryAfterMs)`.

### Decision
- A peer keeps its slot until it has been served `YIELD_AFTER_PIECES` (2) pieces in the current tenure.
- A member that has been refused for `ARRIVAL_MIN_WAIT_MS` (1 s) may take the slot of the peer with the **most** served
  bytes in its tenure (ties by id, deterministic).
- The displaced peer is simply not admitted to its next request — the same `BUSY` a newcomer used to receive. Its
  in-flight reads still complete; no request is cancelled.
- A first attempt never displaces anybody, so the policy cannot thrash on a brand-new member.

### Consequences
- Every member gets a turn: the pipelining member that used to hold a slot for a whole transfer now yields after two
  pieces (`SwarmServeFairnessTest`).
- A displaced member pays one congestion-window halving on its next BUSY — the cost the starved members already paid.
- No wire change, no new frame, no new rejection reason.

### Revisit when
`PERF-S01` (three devices) measures whether the rotation costs total throughput; if it does, raise `YIELD_AFTER_PIECES`
rather than removing the rotation.

---

## ADR-323 — The thermal governor is sampled by the host binding, not pushed by the app

### Context
`OPT-O08-06` wants the swarm to follow `AndroidThermalGovernor`. That class lives in `:core:common` and is installed as a
process-wide `ThermalGovernor` singleton by the Android host (`app/**`, Stream G's files).

### Decision
`SwarmHostBinding.updateEnvironment()` (the existing 0.5 Hz environment poll) samples `ThermalGovernor.get().status` and
forwards changes to `SwarmDriver.onThermalStatus`. The engine maps the status to a serve profile: `MODERATE` one notch
down, `SEVERE`+ to `LOW` **and** no serving; recovery restores the configured profile.

### Consequences
- No `app/**` edit and no new host wiring; desktop and tests get the no-op default and are unaffected.
- The governor's own hysteresis (dwell + delta) is what prevents flapping, so 0.5 Hz sampling adds at most 2 s of latency
  to a 15 s dwell decision.
- A person's "do not serve" is a separate flag: cooling cannot opt a device back in.

---

## ADR-324 — Served pieces are trusted; the source's whole-file identity is checked instead

### Context
`OPT-O08-02`: the serve path re-hashed every outgoing piece. Removing the hash entirely loses the detection that makes
ERROR-109 work (the origin notices its source changed and signs `LOST`).

### Decision
The serve path trusts the content bitfield (a piece is only ever served when it is marked verified) and compares the
source file's **whole-file size** with the announced size, at most once every two seconds per content. A missing or
truncated source already fails the read; a replaced one is caught by the size.

### Consequences
- 46.6 s of CPU removed when serving a 4 GB file to three members (EXP-127).
- A *same-size* edit of an origin's file is no longer caught by the sender: the receiving peer's per-piece hash rejects
  the piece and strikes the sender. Recorded deliberately; the alternative was keeping 3.8 ms of hashing per served MiB.
- A provider that reports no size (identity unknown) never fails a serve.

---

# Stream C (calls) decisions - 2026-11-02

Merged with stream C (`5e3a1822`). Reviewer's checks: `logs/streams/calls/INTEGRATOR-REVIEW.md`.
## ADR-341 — PTT learns its jitter-buffer start depth across bursts instead of fixing it at 120 ms

### Date
2026-11-02

### Decision
`PttJitterBuffer`'s target depth stays a constructor parameter, but the value the engine passes is now
`PttJitterDepth.targetDepthMs()`: a process-wide value that starts at the shipped 120 ms and moves one 20 ms step per
**finished burst**, inside 60–160 ms. A burst shorter than 50 packets is ignored; concealment above 2 % raises the gate;
a burst of at least 200 packets with no concealment at all lowers it.

### Context
`OPT-O12-04`: the 120 ms gate is pure turn-taking latency on a LAN, where jitter is a few milliseconds. But the same
constant protects a jittery 2.4 GHz link, and this stream has no way to measure either (no device session). Lowering
the default would be the "never trade a drop-out for a lower bitrate without a measurement" mistake.

### Why this shape and not an adaptive in-session depth
The target depth is consulted **only** in `poll()` before playout starts; once started, the host's tick pace governs and
the depth is irrelevant. So an in-session change cannot help, and a cross-burst change cannot hurt: a wrong guess costs
at most one concealed packet at the start of one burst, and the next burst corrects it in either direction. The ordering
that protects the link (raise on concealment) acts first in any bad burst.

### Alternatives considered
- **Leave 120 ms fixed.** Rejected only because the finding's whole point is that the number is unmeasured; the
  mechanism above is strictly better than a constant and starts from it.
- **Lower the default to 60 ms.** Rejected: no measurement, and the first burst of every process would risk a clipped
  syllable.
- **Per-peer memory.** Rejected for v1: `PttPlayoutCore` has no peer identity, and a PTT burst is usually with the same
  peer anyway. Revisit if a mixed population shows the gate oscillating.

### Verification
`PttJitterDepthTest` (7 tests) pins every rule and both bounds; `PttJitterRingTest` (6) pins the queue behaviour the
rewrite had to keep. The end-to-end effect is `PERF-C01` step 5 — nothing here is device-verified.

### Revisit when
`PERF-C01` has recorded start-of-burst latency and any clipped syllable per burst on a real LAN and a real 2.4 GHz link.

---

## ADR-342 — the SDP is not the video bitrate authority; `RtpSenderTuning` is

### Date
2026-11-02

### Decision
`CallSdp` tunes the **audio** section only. The video section is passed through untouched, and the tuner no longer writes
`x-google-{start,min,max}-bitrate`. Video bitrate is set where the stack honours it: `RtpSenderTuning`'s
`setParameters` (`maxBitrateBps`, `minBitrateBps`, `scaleResolutionDownBy`, `degradationPreference`).

### Context
`OPT-O11-05`: `enforceVp8Only` deletes every `a=fmtp:` line in the video section, on purpose and unconditionally
(libwebrtc's `VideoDecoderFactoryTemplate` compares a VP8 supported format's empty parameters against the offered ones;
any fmtp line turns the decoder lookup into `NullVideoDecoder`, i.e. black video). Every description this app installs
goes through `enforceVp8Only`, so the hints `tuneVideo` formatted were dead on the very next call — and, worse, they
made the code read as if the SDP bounded video bitrate.

### Consequences
- Wire output is **unchanged**: the fields were already stripped. A test asserts the sanitized body has no video fmtp for
  every tier, which is the invariant that mattered.
- If `OPT-O11-03` (per-leg codec rule, device-gated) ever stops stripping the video section, video hints would suddenly
  become live. **That change must reconsider this ADR**, not add hints back quietly.
- The tier's video numbers are still pinned, as the ladder `RtpSenderTuning` applies (`theVideoLadderIsMonotonicInEveryDimension`).

---

## ADR-343 — a covered 1:1 video tile is unbound from its track, not merely hidden

### Date
2026-11-02

### Decision
While `FlashRemoteVideoPlaceholder` covers the main call tile (data saver on, or the other camera off), the tile is
composed with `track = null`. The surface composable stays in the tree — the renderer must never be rebuilt — but no sink
is bound to the track, so no frame is converted, rasterised or uploaded.

### Context
`OPT-O11-06`: the tile kept the remote track bound and the desktop `DesktopVideoSink` converted and rasterised every
decoded frame underneath an opaque placeholder (15–30 % of a core by the audit's arithmetic), and Android uploaded each
one to its `SurfaceView`.

### Why not uncompose the surface
`FlashCallVideoSurface`'s contract (both actuals) is that the native renderer is initialised once per composable instance
and never released on a track change; releasing/recreating it on every data-saver toggle is the "two black tiles while
audio works" bug class. `bind(null)` already unbinds cleanly and clears the displayed frame, so hiding is enough.

### Verification
`DesktopVideoSinkBindingTest`: a stand-in track forwards frames to whatever sinks are bound; a shown tile starts one
scale conversion per frame, a covered one starts none, and re-binding still works. Device check `PERF-C01` step 3.

---

## ADR-351 - Pairing revocation is a capability-gated `PAIR_REVOKE` notice, not a silent local forget

### Date
2026-11-04

### Decision
When a device forgets a paired peer, it sends one authenticated, best-effort `FLASH_PAIR t=revoke` line on the live
session **before** removing its local trust. A receiver that understands it does five things:
1. removes the sender's pin, pairing and stored session key (the same local operation as Forget);
2. closes the live session;
3. stops treating the sender as trusted/online in the UI;
4. shows "<name> no longer trusts you. Pair again to reconnect." (or the generic sentence when the name is unknown);
5. fails its own queued outgoing messages to that peer, so the outbox stops retrying immediately. If a sealed
   frame arrives later with no session key (the first notice was lost, or the peer reconnected), the receiver
   resends this notice at most once per 10 s - the negative acknowledgement.

The frame is idempotent: a repeated or late `revoke` from the same peer is a no-op after the first. It carries no
request id and no payload beyond the type. It is advertised as the `pr1` capability in the `caps` HELLO field; a sender
sends it only to a peer that advertised `pr1`. A peer that does not advertise it is handled exactly as before: the local
trust is removed and the session is closed, but the old peer cannot be told.

### Context
`ERROR-982` (device test 2026-11-04): after A forgot B, B kept showing "Connected" and its message looked sent; A
dropped every sealed frame with "no stored session key"; B retried every 2-16 s. The transport ACK covers the frame, not
app delivery, and there is no revocation statement in the pairing protocol. The review's item 8 identified the missing
revoke frame; the device test made it a user-visible data-loss illusion.

### Alternatives considered
- **A typed `FLASH_ERR` on every dropped frame.** It would stop one retry loop but would not remove the stale
  pin/pairing/session key on the peer, and it turns a trust event into an error path. Rejected as the primary
  mechanism; a future negative ack may still complement it.
- **Bump the protocol version and require a new handshake.** It would strand every older install for a small notice, and
  the project already has a version-range item (review item 4). Rejected.
- **Hub revocation list.** Wrong scope: the hub is for organisation trust, not a one-to-one Forget on the LAN.
- **Do nothing and rely on the absent session key.** That is today's behaviour: the peer sees Connected and retries; it
  is the defect.

### Consequences
- A revoked peer learns immediately; its UI stops claiming "Connected" and reads "Not paired" while an unpaired
  transport session is up. Unsent messages are failed when the notice arrives (or when a no-key sealed frame triggers
  the rate-limited resend), so the outbox stops in seconds. Peers that do not advertise `pr1` never receive the notice
  and keep the old wall-clock budget; that is the only remaining gap.
- Old peers see no change (unknown `FLASH_PAIR` types are ignored by the codec); they still need a re-pair and still
  retry until their own session/retry policy gives up. This is no worse than today and does not block the change.
- The frame is a statement about the sender's own trust. A malicious peer can only make the receiver forget the
  malicious peer (a self-denial), never a third party. The receiver must apply it only for the session's authenticated
  peer id, never for an id carried inside the frame.
- Closing the session on the receiving side is safe: the pairing path admits unpaired peers for a new request, so a
  re-pair still works.
- **Removing the pin is local to the revoke.** A later outbound first-use dial can re-add a TOFU pin for the same id
  (the engine may auto-dial a remembered route). The peer is still **unpaired**, is listed as DISCOVERED with a Pair
  button, and cannot deliver trusted content. Refusing that would need a revocation tombstone and is a separate change.

### Verification
- Unit: `PairingWireCodecTest` (5) round-trips `revoke` and still ignores unknown `t`; `FlashPairingCoordinatorTest` (11)
  proves a received `revoke` removes the peer, emits the sentence, and calls the close callback; the sender emits one
  frame when `pr1` is advertised. `FlashChatHeaderLabelTest` (2) proves the header reads "Not paired" for an untrusted
  peer even while presence is Online. `FlashInboundRouterTest` (55) proves a no-key sealed frame invokes the resend
  callback once per 10 s window; `RealFlashChatRepositoryTest` proves a queued message becomes Failed and leaves the
  outbox when the notice arrives.
- Device, 2026-11-04 (Infinix X6882B / Android 14 and Samsung SM-G986U1 / Android 13, both this debug build): paired,
  sent and delivered a message, then revoked on the Infinix. The Samsung logged
  `Flash Hippo no longer trusts you. Pair again to reconnect.`; both stores dropped the `paired_` and `session_key_`
  entries; the Infinix moved the peer from TRUSTED PEERS to DISCOVERED. The Samsung auto-redial re-added a **pin** for
  the unpaired peer (see the last consequence). The header fix was verified on 2026-11-05 on both phones: after the
  revoke the Samsung header read **Not paired** while an unpaired session was up; the chat title still falls back to the
  raw device id (cosmetic). `W1-REVOKE-02`.
- Old-peer check: a build without `pr1` still connects; A's local Forget removes the pin and closes the session; the
  old peer cannot deliver content (the pre-ADR behaviour).

### Revisit
When the version-range/capability registry lands (review item 4), move `pr1` into the registry and consider a `reason`
field. If a future protocol carries delivery receipts, the negative ack can replace the retry-loop half.

## ADR-352 - A resume verifies the source identity; a changed file is refused, not restarted in place

### Decision
Every send records a source identity in its transfer row (Room schema 23): size, last-modified time and the SHA-256 of the
first 64 KiB. Before skipping any confirmed chunk on a resume, `RealFlashTransferRepository` recomputes the identity and
compares it:

- size differs -> change;
- both prefix digests present and different -> change (the prefix is the content signal);
- modification time differs when both have it -> change (a touch is refused conservatively rather than risking an edit
  beyond the prefix);
- only a size -> unverifiable.

A change fails the row with **"The file changed while it was being sent. Try sending it again."**, clears the sender's
confirmed chunks and resets `bytesDone` to 0. A row written before schema 23 that still has confirmed chunks is
**unverifiable** and fails with **"Flash could not verify that this file is unchanged since the transfer started. Send it
again."** An unchanged source resumes exactly as before. The same check runs when a live paused sender is unpaused: the
worker is cancelled, the row fails, and a `cancel` control frame tells the receiver to stop waiting.

The sender does **not** restart from zero inside the same transfer. That would be unsafe for the receiver: it keys its
session on `(transferId, fileId)` and an identical re-offer keeps its accumulated chunks. A new whole-file digest under the
same id is either rejected as `SESSION_CONFLICT` (live session) or, after a receiver restart, mixed with its persisted old
chunks and caught only by the final whole-file check. A correct in-place restart needs a receiver reset frame, which is a
protocol change and not part of this ADR. "Send it again" creates a new transfer id and a clean receiver session.

### Context
The NectarLink comparison (2026-11-03 review, item 3) found that `executeSend` loaded `store.doneChunks(transferId)` and
skipped them without checking that the source URI still pointed at the same bytes. A file edited between sessions could
therefore send old and new chunks in one transfer; only the receiver's final hash stopped delivery, after the whole cost.

### Alternatives considered
- **Whole-file SHA-256 at resume.** Decisive, but reads the entire file (potentially many GiB) before every resume. The
  chunker already computes the whole-file digest for `FILE_START`, and a resume with `initialIndex > 0` deliberately does
  not re-verify it. Rejected for the resume gate; the receiver's final check remains the backstop.
- **Size and modification time only.** Cheaper, but a copy/restore can preserve mtime across a content change. The prefix
  digest is the content signal; mtime is the fallback.
- **Sender-side zero restart.** Unsafe for the receiver reasons above; would ship a known corrupt-mix path.
- **Receiver reset frame.** The complete solution for in-place restarts, but changes the wire contract and needs a
  version/capability; deferred.

### Consequences
- Android: `transfers` gains nullable `sourceSizeBytes`, `sourceLastModifiedMs`, `sourcePrefixSha256` (migration 22 -> 23);
  `RoomTransferStore` reads/writes them. SAF metadata is best effort: `OpenableColumns.SIZE` and
  `DocumentsContract.Document.COLUMN_LAST_MODIFIED` are optional, and the first-64-KiB digest is always attempted.
- Desktop: the file provider reports real metadata, but the desktop transfer store is still `null`, so there is no
  persisted resume there yet; the check is a no-op until a store exists.
- A changed file becomes a Failed row; the person sends it again. No corrupt file is assembled.
- **Known residual:** a same-size edit beyond the first 64 KiB that also preserves the modification time is not detected
  before sending; the receiver's whole-file SHA-256 is the backstop, so it fails the transfer rather than delivering a
  mixed file. A last-64-KiB digest (the original audit suggested first/last) is the follow-up if this matters.
- Every start/resume reads 64 KiB of the source for the prefix; it is not on the chunk hot path.
- Tests: `SourceIdentityTest`, the repository changed-source test, the migration chain and the JVM migration suite.
  Device check: `W1-RESUME-01` (the audit plan's "restart from zero" wording is superseded by this ADR).

### Revisit
Add a receiver reset control frame if in-place restarts are wanted, and move the check to a capability (`si1`) so an old
peer can be told why. A desktop transfer store would make the same check apply there.

## ADR-353 - A revoke leaves a local tombstone; a direct chat keeps its last known name

### Decision
1. **Revocation tombstone.** A deliberate `revokeTrust` writes a local tombstone: `revoked_<deviceId> = timestamp` in
   Android's `flash_ws_pairing` preferences, `revoked.<deviceId>` in the desktop `trust.properties`. `trustPeer` (a new
   pairing or another deliberate trust grant) removes it. While the tombstone is present:
   - `savePin` is a silent success that stores nothing, so TOFU, the organisation directory and any other automatic path
     cannot recreate the pin;
   - the auto-connector filters the device out of its sightings, so discovery, presence tips and remembered routes do not
     auto-dial it; the device stays visible in Nearby so a person can start a manual Pair;
   - the pin is not trust. Even before this ADR a pin alone could not open sealed content; the tombstone makes the local
     "Forgot" state stick instead of being half-undone by the next handshake.
2. **Direct chat title.** One helper chooses it: the live name resolver, then the conversation's stored title, then
   **"Unknown device"**. A raw device id is never used as a title. The stored title survives revoke/unpair; a conversation
   created while the peer is unknown stores the neutral placeholder and is upgraded when a name is later resolved. A small
   in-memory cache seeds the header synchronously; the chat list, open header, hub notice and search results all use the
   same fallback.

### Context
The 2026-11-05 device run of ADR-351 (`ERROR-982`) found two residuals. After the Infinix revoked the Samsung, the
Samsung's auto-redial completed an unpaired TLS session and the TOFU path re-saved the Infinix's fingerprint as a pin. The
pairing and session key stayed gone and no trusted content was delivered, but "Forget" no longer looked forgotten. The
same run showed the Samsung chat title falling back to the raw UUID once the trust entry (and therefore the name
resolver) was removed.

### Alternatives considered
- **A permanent blocklist.** Rejected: it would also block a deliberate new pairing, and revocation is not a ban.
- **Clear the tombstone on first sighting.** Rejected: that is the bug, just earlier.
- **Only a UI "Revoked" label.** Rejected: it does not stop the automatic re-pin.
- **A database table for tombstones.** Not needed: the trust store already owns local identity policy and has a durable
  key-value surface on both hosts; a new Room schema would make a security-state change depend on a migration.
- **Keeping the UUID title.** Rejected: it is an internal identifier, not a name, and it is what a person sees.

### Consequences
- New `FlashTrustStore` methods (`isRevoked`, `revokedAt`, `clearRevocation`) with defaults, so test/lightweight stores
  keep compiling. Android and desktop real stores implement them; no schema migration.
- A blocked `savePin` does not publish a trust change, so a revoked peer that keeps reconnecting cannot churn the TLS
  cache. `revokeTrust` publishes once, as before.
- A vouched pin may remain after `revokeTrust` (group membership is a separate trust source); the tombstone blocks only
  automatic re-pinning, not the existing vouch. `trustPeer` is the deliberate exit.
- The tombstone is local and never synced to the hub. It is not the hub's device revocation list.
- A display name is presentation, not trust; keeping the last known name grants nothing.
- Device checks: `W1-REVOKE-03` (auto-redial cannot re-pin; manual Pair clears the tombstone) and `W1-TITLE-01` (the chat
  list/header keep the name through a revoke; an unknown peer reads "Unknown device").

### Revisit
When the capability/version registry lands, expose the tombstone in the Nearby row and consider an explicit "Un-revoke"
action alongside Pair. A receiver reset frame is unrelated; this is local state.

## ADR-354 - A radio path requires a live link, and "Radio fallback: Never" must not suppress the LAN dial

### Decision
1. `RadioOutboxPort.isRadioReachable()` and `RadioChatBridge.canCarry()` mean **can key the transmitter now**:
   the gateway is enabled, the serial/Bluetooth link is connected, and the peer's 32-byte radio key is present.
   A key without a link is not a path.
2. The host transport sink always makes its one-second on-demand LAN dial before path selection. It must not
   skip that dial merely because a radio key exists.
3. The per-chat radio policy is read from the conversation row already loaded by the outbox drain (with the
   in-process `radioPolicyNow` override winning), never by a second `SELECT conversations` in the send path.
4. `radio.path` carries `policy`, `pairKey`, `gateway` and `connected`, so `not_reachable` no longer conflates
   "Never", "no key" and "link down".
5. A `RefusedAuthorization` (Profile M unconfirmed) is a **transient** radio refusal: the red sentence remains,
   the row is not marked Failed, retries continue, and the hub mailbox is still allowed.

### Context
The 2026-11-03 phone log showed `radio.path result=not_reachable gateway=true connected=false` ten times while
the LAN was demonstrably reachable (`session.up` at 18:39:12). The old reachability check only asked whether a
pairing key existed, so the transport sink skipped `ensureSession`; the radio then refused with
`not_connected`, and the message had no path for ten minutes. The 2026-11-05 log showed the same probe with
`gateway=true connected=true` while inbound radio from the same peer was decrypted and ACKed; that is the
per-chat `NEVER` policy, which the probe could not name. The old host skip also applied to `NEVER` chats,
because it did not know the policy.

### Consequences
- A text to a radio-only peer now spends at most the `AutoConnector.DIAL_ON_DEMAND_BUDGET_MS` (1 s) on a LAN
  attempt when a remembered route exists; that is the price of never stranding a `NEVER` chat.
- A link drop makes the radio step report `not_reachable` with `pairKey=true`, `connected=false`; the path
  continues to the hub mailbox, and the LAN dial is attempted on the next pass.
- `never` still accepts inbound radio; only outbound is blocked. The chat header keeps its existing
  policy-aware suppression for the open conversation.

### Tests
`RADIO-PATH-01` (repository: link down is not a path; `NEVER` never transmits), `RadioChatBridgeTest`
(auth refusal is transient; `canCarry` is false with the link down), and the transfer retry test
`retrying a zero-byte failed row fails visibly...` (same phone log).

### Revisit
The auto-connect sweep still redials remembered routes while the hub is online or the radio is carrying; that
is a separate presentation/planner question (`PRESENCE-CONNECTIONS-PLAN` P-2.1) and needs a policy-aware
`Links` hook, not a blanket suppression.

## ADR-355 - Chat screen redesign v2 is presentation-only; the wallpaper is one app-wide setting

### Status
ACCEPTED 2026-11-05 (owner approved the mock and both screen sets, and chose option (a) for wallpaper storage)

### Decision
1. The conversation screen is redesigned as: a 60dp header with three actions (call, video, more; search stays in the
   conversation menu), three separated composer objects (44dp attach, 44dp pill at 22dp radius, one 44dp trailing
   control that crossfades mic to send), a redrawn chat icon set at a 1.75dp stroke on the same 24dp grid, five
   changeable chat wallpapers plus one custom colour, and a `Chat appearance` page that owns the choice.
2. The change is **presentation only**: no wire, protocol, repository, callback or settings logic changes.
3. The direction is built as a standalone web prototype (`design/chat-web`) and reviewed by the owner **before** any
   Compose change. The prototype is the visual authority for the port.
4. **The wallpaper is one app-wide setting** (the owner's choice, 2026-11-05): `FlashChatWallpaper` lives in
   `:core:common`, Android persists the stable key in `FlashSettingsDataStore` (`chat_wallpaper`) and the desktop in
   `DesktopSettingsStore` (`chat_wallpaper` in `settings.properties`). A per-chat wallpaper (Room step) and the mock's
   free colour are NOT built; the picker offers the five presets.

### Context
The owner asked for a chat screen that takes the separated send key, the pill text box and the changeable background
from WhatsApp and Telegram, with redrawn icons and settings, and said "design not logic" and "I should see the mock
first". The app already ships a custom design system, a 20dp bubble with an 8dp concave scoop (`FlashBubbleShape`), and
a no-Material-text-field composer, so the redesign keeps those and changes layout, colour slots and the icon paths.

### Alternatives considered
- **Port to Compose first, review on a device.** Rejected: motion timing, the 8dp scoop and the wallpaper contrast
  cannot be judged from a description, and a rejected direction would have touched the shipping UI.
- **An invented visual world for chat (new colours, new type).** Rejected: `AGENTS.md` section 34 forbids replacing the
  Flash design system; the Hub-tab prototype was rejected for the same reason (see the SUPERSEDED note in
  `docs/ui/hub-web-atlas-prototype.md`).
- **A third-party chat UI kit.** Rejected: ADR-003 and the premium UI rules.

### Consequences
- The port is a restyle of `FlashChatHeader`, `FlashComposer`, `FlashMessageList`, `FlashMessageBubble` and a new
  appearance sheet; every parameter and callback stays.
- Two token corrections are proposed: a darker tertiary text step for 12dp text outside bubbles (`graphite500` is
  4.50:1 on white and 3.86:1 on `graphite100`), and `pulse800` for outgoing timestamps (4.24:1 -> 6.40:1).
- `FlashConversationScreen`'s `Scaffold` has no `containerColor`, so overscroll currently reveals the Material scheme
  rather than `backgroundChat`; the wallpaper work fixes that.
- Nothing is device-verified. The owed checks are `CHATUI-01`..`CHATUI-07` in `docs/testing/TEST-BACKLOG.md`.

### Implementation (2026-11-05, same branch)
- `FlashChatWallpaper` (5 presets + **Custom**, `storageKey`, `fromStorageKey` defaulting unknown keys to Graphite).
- `FlashSettingsDataStore.chatWallpaper` + `setChatWallpaper`; `DesktopSettings`/`DesktopSettingsStore` the same;
  host wiring in `MainActivity` (collected + persisted through the app scope) and `DesktopShell`
  (`engine.updateSettings`).
- `ui/chat/FlashChatWallpaper.kt` paints the ground and the pattern (`drawPoints` dots, hatch and grid lines, four
  pulse rings) and falls back to the flat ground under `ultraLowUi`; `FlashTheme.isDark` is exposed for the preset pair.
  The custom ground is stored as `#RRGGBB` (`chat_wallpaper_custom` on both hosts) and is carried down towards the
  dark surface in dark mode (hue kept, contrast kept). **The modifier must chain its receiver** (`this.then(...)`);
  returning a fresh `Modifier` dropped every earlier size/clip in the chain and collapsed the swatches — ERROR-990.
- `FlashMessageList` paints it, the `Scaffold` uses its ground, and `FlashChatAppearanceSheet` is opened by the new
  `CHAT_APPEARANCE` menu item. The sheet mirrors the mock: day-chip preview, five presets + **Yours**, the six named
  colours, `Applied · <name>`, **Undo** to the value it opened with, and Done (design record and phone evidence:
  `docs/ui/chat-appearance-2026-11-05.png`).
- New theme tokens: `accentFill`/`onAccentFill` (5.21:1 light, 5.85:1 dark), `headingConversation` (17sp, the
  header title in the mock) and `composerInputBackground` moved to `graphite50`/`surface0`. The header's encryption
  badge is icon-only there (the mock's 13dp lock): its chip label used to clip to "En" beside three 48dp actions.
- Known deviations from the mock, to revisit after a device pass: the bubble time is a compact bottom-right line, not
  inline in the text (Compose inline content needs a measured placeholder); the group info/settings sheets keep their
  shipped structure with the new tokens rather than the mock's full re-layout; the swarm map keeps its tested
  16-column/fixed-height drawing and its longer summary string; the appearance sheet has no Light/Dark control because
  the theme is one app setting owned by Settings (the mock's separate appearance page had one). The file block's inner
  card was flattened on the phone pass (it is content on the message now).
- **Device pass 2026-11-05 (Infinix X6882B, Android 14):** wallpaper chosen, persisted across force-stop, applied to
  every chat, light and dark grounds seen; Undo reverts; the custom colour and its six presets render; the composer's
  send key replaces the mic in place with the IME open; the header shows the compact lock and a 13-character name.
  Full results: `docs/testing/TEST-BACKLOG.md` CHATUI-13..16.

### Revisit when
- Per-chat wallpapers or a custom colour are requested (then Room gains a step / a second stored value).
- The device pass (`CHATUI-13..16`) shows the inline time or the group-sheet re-layout is worth the risk.

### Scope extension (2026-11-05, still PROPOSED)
After seeing the first mock the owner approved the direct conversation, the desktop shell and the redrawn icons,
and asked for the rest of the chat surface before reviewing again: the three-dot menu's options, group chats with
their options and settings, the profile view and the swarm UI. Those are added to the same prototype and to the
same decision:

- The menu is `FlashConversationMenuMath`'s own list for a 1:1 chat and for a v2 group, plus one proposed item,
  **Chat appearance** (`CHAT_APPEARANCE`), which is how the wallpaper sheet is reached.
- The profile is the shipped `FlashPeerDetailsSheet` content; groups use the shipped group copy for roles, join
  requests, signed rules, device preferences, the group code and the relay row.
- The swarm UI is `FlashSwarmPieceMap`'s piece states drawn as a 12-column matrix, with `FlashSwarmUiMath`'s four
  sender/receiver sentences and a holder list.
- Still presentation only: no new storage, no new capability, and no app source touched. Confirmations, menu
  actions that do not navigate, and persistence remain outside this mock.


## ADR-356 — Categorize completed received files under the configured receive root

2026-11-07. The laptop exposed transport-specific storage. Direct transfers use a transfer-ID directory for their sink and resume state. Hub downloads stage under hub storage before binding publishes them to a transfer-ID directory. Swarm finalizes directly into the root. Desktop's outgoing voice recorder also supplies a system Temp file as the durable attachment source.

Use one completion-time placement policy for direct, Hub and swarm files. Keep the configured root (`FlashReceived` on Windows/macOS and Android by default, XDG download `Flash` on Linux). Sort completed files into Voice messages, Images, Videos, Audio, Documents, Archives, Folders and Other. Preserve folder transfer subpaths under Folders. Reserve collision suffixes without overwriting an existing file. Validate the category/parent boundary and reject linked destination directories. Direct writes and verification still use the existing staging path. When publication succeeds, save the new path to transfer/chat history and remove empty staging parents. If direct publication fails, retain the assembled file at its existing path. Hub and swarm keep their existing placement failure handling. Retain old stored paths for history and resume compatibility.

Desktop ownership records exact categorized files so a user-selected destination's category directory can also hold unrelated files. Continue honoring historical top-level ownership records. Persist newly sent voice clips in app-owned storage before their URI enters chat or a Hub upload, so retention of the recording cache cannot remove the source. Old Temp paths require the original files to be present and are not silently migrated.

Android app-specific storage rules checked 2026-11-07 for API 24+ and the configured target. Keep the existing app-specific root, permission model and user export flow. See [Android Developers app-specific storage](https://developer.android.com/training/data-storage/app-specific). No protocol, encryption, acceptance or database schema change.

## ADR-357 — Bind the Hub data key to its database

**Accepted and implemented 2026-11-07.** Hub remediation HR2 records an AES-GCM verifier in `hub_meta` before serving requests or writing sealed secrets. The verifier uses a dedicated AAD domain. Startup and `admin-recovery` refuse a missing or mismatched key. Older sealed stores authenticate a bounded sample of existing records before binding. A store that has never sealed data can create a key on first use. This retains the existing format and independent per-row validation and quarantine.

Generating a replacement key at startup left inaccessible rows behind a healthy process. A key checksum in a sidecar would prove only that two files were copied together. The database verifier is restored with the data it protects. The original key must be backed up separately. Restore with a matching pair and verify the actual records in HUBREADY-02. See ERROR-997.

## ADR-358 — Group removal retires the recipient's queued Hub copies

**Accepted and implemented 2026-11-07.** Hub remediation HR3 uses the live directory membership as the authority for undelivered group mailbox data. A trigger marks the recipient's queued copies for retirement in the same transaction as a membership delete. Rejoining cannot clear the retirement. The queue refuses writes while that group membership is absent and rechecks fetched group rows before relay hand-off. The ordinary sweep deletes marked rows and reports `DROPPED` per recipient to online senders. Direct mail and existing group file authorisation keep their delivery rules.

An administrative change can race a delivery already authorised for a connected session. The authorisation before hand-off is the boundary for mailbox replay. A removal cannot recall a payload handed off earlier. Events for disconnected senders follow the existing transient queue-state contract. The migration retires orphaned rows present at upgrade and cannot infer a removal followed by a rejoin that both occurred on older software. Physical acceptance is HUBREADY-03.

## ADR-359 — Persist Hub revocation lists and exchange them on authenticated LAN sessions

**Accepted and implemented 2026-11-07.** Implements D10 of Plan B. Android and desktop share a cache and LAN exchange. The cache verifies the existing signed list against the enrolled root and the matching trusted delegation, then writes it atomically under that root before using it. The LAN handler uses `rvg1` and the active TLS certificate key, checked against the directory snapshot. Directory leases and manual pairing policy are unchanged.

Use the signed list as a durable overlay on the directory and roster. This preserves signed records and supports restart without a Room migration. Group trust gates apply a learned cutoff even when a peer also has a manual pin. A matching cached TLS binding can still carry the signed cutoff while its lease is valid. Known delegation cutoffs must appear in each subsequent list. The Hub's serial-only revocation of a remote certificate needs Hub enforcement or refreshed directory state because the LAN directory uses a separate statement serial.

Follow [the wire and compatibility contract](protocol.md#offline-hub-revocations-on-the-lan-adr-359). HUBREADY-04 covers physical acceptance.

## ADR-360 — Reconcile durable revocation state before Hub directory service starts

2026-11-07. The release audit found a gap between loading root-signed revocations at startup
and registering asynchronous live callbacks. Startup now reconciles the directory after disk
imports and before serving requests. A revoked device, its current certificate, or its
issuing delegation blocks directory membership. Existing group membership removal triggers
ADR-358 mailbox retirement. Group versions advance durably for ordinary members as well as
admins. Repeating the cleanup after restart does not advance the version again.

The Android SDK supplies the same revocation-cache readiness gate as both apps. The linked
group receive path can retry while the cache loads instead of acknowledging a transient
trust refusal. Device checks are HUBREADY-04 and REL22-02.

## ADR-368 — Resume seeks to the first missing chunk instead of skipping the prefix

2026-11-30. ADR-252 introduced `SeekableChunkSource` but no production host implemented it, so every resume read and discarded the confirmed prefix. `FileSourceOpener` now has a defaulted, nullable `openAt(uri, offset)`; a null answer means "cannot seek" and keeps the linear fallback. Android opens a `content://`/`file://` descriptor and reads through `FileChannel` at explicit positions, answering null for pipes and sub-section providers; desktop opens an okio `FileHandle` at the offset and closes both the stream and the handle (okio 3.4.0 releases the fd only when both are closed).

`ChunkStream.skipTo` has three explicit modes: read-and-hash when the stream opened at chunk 0 (the whole-file digest guard is live), reposition when the stream opened past 0 and a seek is available, and the linear read-and-discard fallback. That also fixes a non-contiguous resume whose first pending chunk was 0, which used to skip holes without hashing and fail the whole-file cross-check. The honest limit remains: a send without a caller-supplied digest still runs `hashOnly` over the whole file, so the saving is in the chunking pass only. Device checks: `P1W2-SEEK-01`.

**F1 audit follow-up (ERROR-1057).** An all-confirmed `SendPipeline` resume sends `FILE_START` and returns the exact confirmed byte count without opening the chunk stream. Partial resumes group adjacent confirmed chunks into one skip. If the stream started at zero, a confirmed tail is still read and checked against the whole-file digest. A positional resume can leave an already confirmed tail untouched. Offset validation and initial skip cleanup apply to the shared stream, with matching EOF bounds in the Android and Desktop adapters. Device check `P1W2-SEEK-02` covers the new edge cases.

## ADR-369 — Conversation notifications keep a process-local transcript and follow the enabled launcher alias

2026-11-30. Chat notifications are `NotificationCompat.MessagingStyle` with a `Person` per sender, a group conversation title for groups, a bounded process-local transcript (eight conversations, ten entries), and an explicit mutable `RemoteInput` reply `PendingIntent` on API 31+ that routes into `FlashChatRepository.sendTextTo`. The reply is persisted first, the notification is updated rather than cancelled (messaging guidance), and the background service is promoted for delivery. Join requests and refused group offers stay plain notices because they share the conversation slot and have nothing to reply to.

Dynamic conversation shortcuts are long-lived, carry `Person` and `LocusId`, follow the currently enabled launcher `<activity-alias>` (five aliases exist), and are re-published after an icon switch. The budget leaves room for the three static shortcuts. The transcript is deliberately not restored after process death; the system keeps the posted notification. Device checks: `P1W2-NOTIF-01..03`.

**F2 audit follow-up (ERROR-1058).** Inline reply now calls `sendTextToPersisted`. It waits for the existing conversation, message, and outbox transaction to resolve before refreshing the notification. Delivery continues through the repository's outbox after commit. The receiver can time out while a shared engine startup completes on its own. A refused, empty, unavailable, or timed-out reply silently updates the matching active notification while preserving its transcript and Reply action. A successful reply adds one line and uses the live descriptor when available. The previous shortcut label survives a cold reply with no resolved title. Dynamic eviction respects the launcher's budget and preserves Android's long-lived cache. Delete, leave, peer revocation, and successful credential removal clear the corresponding notification and long-lived state. Icon changes snapshot existing dynamic shortcuts before disabling the old alias and republish to the new one. Device checks `P1W2-NOTIF-04..06` cover the follow-up.

## ADR-370 — Android voice notes play through Media3, and "ended" is decided by duration

2026-11-30. `android.media.MediaPlayer` was replaced by a lazily built ExoPlayer: asynchronous preparation, media `AudioAttributes` with `handleAudioFocus = true`, becoming-noisy handling, `PlaybackParameters` for 1x/1.5x/2x, and restart-at-zero for a finished clip. Because focus loss now pauses mid-note, the voice bubble and the shared-content sheet decide "ended" from the known duration instead of `!isPlaying`; the old rule snapped the bubble to full during a call and dropped its playback claim while the note later resumed. An unknown duration keeps the old rule so the progress loop can terminate. Device checks: `P1W2-VOICE-01`.

**F3 audit follow-up (ERROR-1059).** The voice card and shared audio row use the platform player's explicit playback state. Ended releases the playback claim and enables replay at zero even when stored duration differs from the decoded file. Paused and Failed release the claim at the current position. Buffering and transient suppression keep the claim while the player can resume. The Android implementation handles Media3 listener events, preserves a seek requested before the first play, normalizes file and content schemes, and configures speech audio attributes. P1W2-VOICE-03 covers installed Android behavior.

## ADR-371 — A direct video receive can play before Downloaded, from the verified prefix only

2026-11-30. The receive destination is pre-allocated at final size and zero-filled, so `File.length()` says nothing. `RealFlashTransferRepository.receiveAvailability` walks the verified-chunk bitfield under its existing lock and exposes the hole-free prefix; a pure `FlashProgressiveReader` waits in bounded slices for more; a Media3 `DataSource` serves that prefix and throws a plain `IOException` for "not yet" so the default retry policy applies. `Mp4BoxIndex` refuses a `moov`-after-`mdat` file instead of streaming zeros. The host opens one `RandomAccessFile` per in-progress transfer and closes it with the viewer; the fd survives the completion move.

Scope is deliberately narrow: MP4-family direct 1:1 receives only. Swarm and hub rows expose no partial path, `moov`-last files fall back to Download-Only, and audio stays on the ordinary player. No wire or integrity change. Device checks: `P1W2-STREAM-01`.

**Amendment 2026-11-30 (F4).** Six audit defects were fixed without changing the model:

1. A card whose transfer is still `Transferring` opens the viewer **only** after the host returns a non-null source (probed on `Dispatchers.IO`); otherwise it stays Download-Only. Save, Share, Forward and "Open in system player" are suppressed while a progressive source is active, and the poster decode (`MediaMetadataRetriever`) is skipped on the partial path. `Paused` is streamable for an already-open viewer but a tap resumes (`shouldStream` vs `shouldStreamOnTap`).
2. A zero-length read returns `0`, per Media3's `DataReader` contract.
3. A stopped transfer throws `FlashProgressiveTerminal` (mapped to the one non-retryable `DataSourceException` reason, `POSITION_OUT_OF_RANGE`); a missing row is terminal; `everComplete` latches **only** from the row reaching `Completed`, so a whole-file hash mismatch aborts playback instead of serving discarded bytes.
4. A seek past the verified prefix is recovered by seeking back 64 KiB and preparing again (bounded, only while the frontier advances); the scrubber stays visible for a progressive page, and dragging it clears the error and retries. An interrupted loader restores the interrupt flag and aborts non-retryably instead of becoming a retryable `IOException`.
5. Paths are percent-decoded before comparison; the viewer acquires the source by media/transfer id (rotation after completion finds the published file via `playableUri`); the file open and box probe run off the main thread; the handle is reference counted across the tap probe and the viewer; `Mp4BoxIndex.fill` loops on short reads.
6. Source-grep coverage was replaced by behavioural tests for the reader, the DataSource (Robolectric), the MP4 walk, the host media (Robolectric), the tap policy and the viewer playback state.

## ADR-372 — Desktop voice playback streams PCM and time-stretches incrementally

2026-11-30. The desktop player no longer decodes a whole note into RAM (up to 32 MB) or rebuilds a `Clip` on every speed change. One daemon thread reads bounded PCM blocks (JDK SPI or JCodec AAC one packet at a time), an incremental WSOLA stretcher consumes them with fixed history, and hops are written to a `SourceDataLine`. Pause, seek and speed changes are applied in the loop; memory is fixed rather than proportional to the file, and a missing mixer degrades to silence. Opus was deliberately not added: neither Concentus nor a JNI libopus binding is in `gradle/verification-metadata.xml`, so `.m4a`/`.wav` stay the supported formats and a future decision must add and verify a decoder. Device checks: `P1W2-VOICE-02`.

**F3 audit follow-up (ERROR-1059).** The playback worker owns decoder and mixer operations. Public commands snapshot state under a short lock, and a newer seek invalidates queued output from the older position. Short mixer writes leave output queued for subsequent iterations. EOF emits the remaining WSOLA tail and waits for mixer progress without a blocking drain. Resume can finish a retained mixer tail, and a later Play can retry a failed mixer open. JCodec seeks by AAC packet and decodes forward to the requested sample frame. The JVM regression fixture is a synthetic chirp encoded once using Windows Media Foundation. P1W2-VOICE-04 covers installed Desktop playback.

## ADR-373 — ICE pre-gathering is tiered and the relay-only switch refuses instead of leaking

2026-11-30. `CallIcePolicy` pre-gathers 0 candidate sets on LOW/ULTRA_LOW tiers and on direct routes (host candidates are immediate) and 2 on a relay route, capped at 4; the pool is latched per `PeerConnection` because JSEP forbids changing it after `setLocalDescription`, and every refreshed configuration re-applies the latched value so a TURN credential renewal still lands. `CallRouteCapabilities.userRelayOnly` forces `IceTransportPolicy.Relay` only when a `turn:`/`turns:` server exists; without one the resolution is `NO_COMPATIBLE_ROUTE` and the call is refused rather than silently going direct. The discovered-on-LAN rescue is disabled under force-relay, the call button is hidden when a forced call cannot work, and a direct LAN call reads only the cached hub ICE config so an unreachable hub cannot stall it on network I/O. Desktop cannot honour the pool size (webrtc-java 0.19 has no field). A mid-call toggle change applies to the next call. Device checks: `P1W2-CALLICE-01..03`.

**Amendment 2026-11-30 (F5).** Four audit defects were fixed:

1. `CallRouteCapabilities.evaluateOffLanEligibility` now refuses under `userRelayOnly` when no `turn:`/`turns:` server exists, before any hub question, so an off-LAN signal cannot leave the device through a STUN-only candidate. `resolveCallIce(userRelayOnly = true)` additionally requires the hub and peer to be able to carry the relayed path when the peer is not on the LAN (disconnected hub, no off-LAN support, unenrolled peer → `Unavailable`, not `Ready`).
2. `startGroupCall`/`joinGroupCall` resolve every member's ICE through `resolveGroupIce` **before** a `FlashGroupCallSession` exists: no microphone, no camera and no `GroupInvite`/`GroupJoin` when no member has a usable route. Members whose route failed are named on the caller's tile (`No usable call route`), and the resolved configuration is reused per leg instead of being re-resolved.
3. The candidate pool is derived from whether the resolved `iceServers` contain TURN, not from `iceTransportPolicy != Relay`: a normal off-LAN `DIRECT_PREFERRED_RELAY_FALLBACK` call with TURN now pre-gathers (2, or 4 for a group with two or more legs — `groupLegs` is wired). A STUN-only route still gathers nothing. Desktop's `webrtc-java` 0.19 has no pool field, so the value is Android-only.
4. The call button is hidden under `callsRelayOnly` without TURN for every chat kind (LAN, offline paired, colleague, group) on both hosts, via `directCallActionsVisible`/`groupCallActionsVisible`. Desktop's conversation pane now collects the setting and the hub ICE config and includes both in its `remember` keys, so toggling Settings updates the header immediately. Refusals use `FlashCallRefusalText` (the relay-only sentence wins), and a refused Desktop group join now shows a snackbar instead of nothing.

Device checks: `P1W2-CALLICE-04..05`.

## ADR-374 — `.flashtheme` is JSON validated through the existing accent clamp

2026-11-30. A theme preset is a JSON document (`format: flashtheme`, `version: 1`, name, light/dark accent pairs) decoded by a strict non-throwing codec: exact version, required variants and `accent`, `#RRGGBB` only, bounded name with control/bidi/zero-width rejection, 4 KiB cap, unknown keys ignored. Applying a preset funnels the seed through `FlashColors.withAccent`, so only the accent roles move and text/link/fill stay AA; surfaces, bubbles and text remain Flash-owned (ADR-005). The `kotlinx-serialization-json` runtime was added to `:ui:theme` commonMain; it is already declared and verified, used through `JsonElement` with no compiler plugin.

A preset disables the OS dynamic-accent override for as long as it is selected, so the picker, the clamp notice and Export describe what is actually on screen. An imported name that collides with a built-in is refused. Device checks: `P1W2-THEME-01..03`.

**Amendment 2026-11-30 (F6).** Six defects were fixed:

1. `FlashColors.withAccent` now clamps `accentPrimary` and `accentSecondary` to the 3:1 WCAG non-text minimum against every theme surface (text keeps the 4.5:1 `textLink`), and `clampReport` reports both raw-accent pairs with their ratios. Importing `#FFFFFF` in the light theme or `#000000` in the dark one can no longer make an icon, indicator or chip label disappear. `ThemePresetChip`'s selected label uses `textLink`.
2. The imported document is persisted in its own slot (`theme_preset_imported`, same token on both hosts) and the chip list is built from it, so switching to Default/Pulse/Amber/Teal no longer erases the user's theme. Selecting the imported chip applies that document rather than whatever is active.
3. Import has a real picker: SAF `OpenDocument` on Android (bounded to `MAX_BYTES` and read on `Dispatchers.IO`) and `JFileChooser.showOpenDialog` on Desktop (size-checked, read on `Dispatchers.IO`). Desktop export writes on `Dispatchers.IO` instead of the AWT UI thread. Paste remains available.
4. `isValidName` rejects blank and untrimmed names, `CharCategory.FORMAT`, `LINE_SEPARATOR` and `PARAGRAPH_SEPARATOR`; `FlashThemePresetNames.isReserved` blocks "Default" and every built-in case-insensitively on both hosts.
5. `FlashThemePresetMath.apply` is `remember`ed on `(preset, dark)` at all three theme scopes.
6. See ADR-375's amendment for the per-chat accent write.

Device checks: `P1W2-THEME-04..05`.

## ADR-375 — Per-conversation accents are UI-side seeds, never stored colours

2026-11-30. A conversation accent is a seed stored as a validated `id=#RRGGBB` map in the host preference store (no Room). The chat layer resolves it through `FlashColors.withAccent` once per conversation and tints only the chat title, the group sender name and the incoming quoted-reply bar; body text, timestamps, errors and outgoing bubbles keep their meaning. The write is read-modify-write against the store's current document so one pane cannot drop another chat's choice. Device checks: `P1W2-ACCENT-01..02`.

**Amendment 2026-11-30 (F6).** The Android write is now a single atomic `dataStore.edit` through `FlashSettingsDataStore.updateChatAccents { }`, closing the read-then-write window two chats could interleave. Both hosts `remember` the decoded accent on `(document, conversationId)` and the callback on `(conversationId, store/engine)`, so the whole map is no longer decoded and the lambda no longer recreated on every recomposition. At `MAX_ENTRIES` the codec evicts an older key instead of letting the sort-then-truncate drop the selection the user just made. Device checks: `P1W2-ACCENT-03`.

## ADR-376 — Chat folders are a UI-side filter over a validated id list

2026-11-30. Built-in All/Unread/Direct/Groups are implicit; custom folders store a name and included conversation ids as an escaped, capped, validated string in the host preference store (no Room, no repository change). Filtering happens after the archive swap and before search, and body/file search hits are intersected with the active folder so a folder search cannot show or deep-link to an excluded chat. Muted chats remain in Unread. Reorder is up/down in a management sheet, not drag: it is fully testable and avoids pointer-input risk on a hot screen. Device checks: `P1W2-FOLDER-01..02`.

**Amendment 2026-11-30 (F7).** Eight defects were fixed:

1. The archive is never filtered by a folder (`effectiveFolder = if (viewingArchived) null else selectedFolder`) and the "Archived" row is hidden while a folder is active, so opening the archive no longer shows an empty, doubly-filtered list.
2. A selected folder that no longer exists resets the stored selection (`LaunchedEffect` on the resolved folder) instead of keeping an id that a later folder could reuse.
3. The management sheet can Rename a folder (same name field and `isValidName`, plus a case-insensitive duplicate check) and toggle "Show in bar", which the model already stored but no UI wrote.
4. Folder writes are serialized (an Android `Mutex`; Desktop's `updateSettings` is already ordered) and the sheet ignores the host echo of its own commit, so a stale earlier emission cannot rewrite a newer draft.
5. `visibleSearchResults` is keyed on the effective folder, so a folder search cannot keep an All-scoped result set.
6. The chooser offers the inbox only (folders are inbox-only) and the row count counts chats that actually exist, so an archived id cannot inflate it.
7. The stored cap is 64 KiB (it was 8 KiB, which twenty folders of two hundred chats could exceed) and `encodeOrNull` refuses an oversized document; the hosts show a message instead of silently dropping folders.
8. The bar hides during multi-select, the empty state's "Choose chats" opens that folder's chooser directly, `FlashChatFolder` is `@Immutable`, and `unreadCount` is one allocation-free pass per chip.

Device checks: `P1W2-FOLDER-03..04`.

## ADR-377 — Gradient wallpapers and the outgoing bubble wash are opt-in and gated

2026-11-30. Presets may declare four stops per theme plus a pattern; the ground stays the first stop (Scaffold/overscroll contract), Custom keeps its exact lerp, and ultraLowUi keeps the flat ground. An eligible outgoing bubble (mine, HIGH tier: not minimalChrome, not ultraLowUi) may carry a subtle viewport-anchored vertical wash derived from the outgoing fill and the accent; the fraction is read only inside a draw cache, the outline is cached per size, the selection tint remains a layer on top, and the accent mix is capped so message and timestamp text keep their contrast. This extends the ADR-355 conversation language rather than replacing it. Device checks: `P1W2-WALL-01`, `P1W2-BUBGRAD-01`.

**Amendment 2026-11-30 (F7).** The bubble wash is now a `Brush.verticalGradient` (the diagonal `linearGradient` read as a stripe that shifted as the list scrolled), and `Modifier.flashChatWallpaper` uses `drawWithCache`, so the gradient Brush and the dot grid are built once per viewport size instead of on every frame. The pattern layer is split out (`drawChatWallpaperPattern`) so the cached modifier can reuse a prebuilt brush and dot list. Device checks: `P1W2-WALL-02`, `P1W2-BUBGRAD-02`.

## ADR-378 — Album rows are keyed by a message id and attribute to the newest photo

2026-11-30. Consecutive same-sender photos within sixty seconds, with no caption, reply, file, voice note, call event, radio note, day separator, failed or pending status, fold into one row of at most four. The row key is the first member's message id so DT-05 anchors, paging and jump-to-message keep resolving to the row that holds the target; paging and anchor restore count rows. `FlashMessageUi.sentAtMs` is a trailing defaulted field copied from the entity (no wire/Room change); zero means unknown and never folds. One reaction dock and the timestamp attribute to the newest member (the representative), because aggregation has no message id to act on; the sender header comes from the first member. The viewer opens with every member. Device checks: `P1W2-ALBUM-01..03`.

**Amendment 2026-11-30 (F7).** Seven defects were fixed:

1. Selection mode toggles the whole album in **one** state update (`onSetAlbumSelected(ids, selected)`) instead of calling the per-message toggle once per member; "Select multiple" from an album's focus overlay selects every member, resolved from the live rows.
2. A photo that starts a calendar day can start an album: `isAlbumEligible` no longer rejects `daySeparator`, while `canJoin` still refuses a later member that starts a new day, so the row carries the separator and the day label renders above a mosaic.
3. Reactions from every member are merged into the one dock (count, self flag and reactors combined); toggling or opening details targets the member that actually carries the emoji, not always the representative.
4. The album has the bubble's Desktop secondary-press (right-click) handler.
5. The album receives `isHighlighted` and renders the same 0.24f tint and 1.5 dp border as a bubble, including `stateDescription = "Selected"`.
6. `FlashImageGrid` reports the long-pressed tile index, so Reply/Pin/Message Info act on the pressed photo.
7. `FlashMessageUi.senderId` is projected from the entity and `canJoin` compares it when both sides carry one, so two people with the same display name never fold. An outgoing album renders `FlashDeliveryStatusIcon` beside its timestamp, and the row takes `viewportAnchor`/`layoutIndex` for the outgoing wash.

Device checks: `P1W2-ALBUM-04..05`.

## ADR-379 - Viewer and motion polish is measured geometry in a bounded overlay

2026-11-30. Three flourishes share one rule: geometry is measured from the widgets the user touched, the animation draws in a viewport overlay, and nothing on the persistence or layout path waits for it.

- **Hero open/close.** Each photo tile reports its window bounds (`onGloballyPositioned` ? `boundsInWindow`) when tapped; `FlashMediaViewer` takes the optional `originBounds` and starts the page at that rect (uniform scale from the thumbnail box, translation from its centre) via `FlashHeroTransitionMath`. Closing animates back to the thumbnail before `onDismiss`. With no bounds, reduced motion, or the ultra-low tier the ordinary fade plays, so a tile that scrolled away never blocks the open.
- **Send morph.** A single plain text send (no reply, no attachments) captures the composer input's bounds and the optimistic echo row's bounds. `FlashSendMorphMath` interpolates a bounded overlay for 180 ms; the destination row is alpha-hidden only while the overlay is in flight. Multi-message bursts, media/voice/reply sends, reduced motion, `minimalChrome`, `ultraLowUi`, or a row that never measures all fall back to plain insertion. The send callback never awaits geometry.
- **Reaction flight.** Picking a quick reaction captures the emoji's bounds and the target row's bounds; `FlashReactionFlightMath` draws a parabolic glyph in a viewport overlay (no row height or list re-layout), caps at three concurrent flights (oldest dropped), and expires each after 320 ms. The Unicode glyph and count update immediately and independently of the overlay. Both overlays convert window coordinates to the content Box origin and are skipped under reduced motion.

The maths are pure and unit-tested; a wiring guard asserts the screens pass the bounds through. Device checks: `P1W2-MOTION-01..03`.

## ADR-380 - Chrome glass is a role-specific tint, gated by a capability policy

2026-11-30. The header and the composer are the only chrome surfaces that may be translucent. `FlashChromeMaterial` defines role tokens (`Header`, `Composer`, `FloatingControl`) with an independent surface alpha, a 1 px top rim, a bottom hairline and a blur-radius hint; `FlashChromeGlassPolicy` answers the capability question as a mode: `None` (reduced motion, minimal chrome, the ultra-low tier, or a disabled preference), `Tint` (the crisp translucent surface every platform can draw), or `Blur` (API 31+). `supportsAgsl(apiLevel)` reports API 33+ separately so a future runtime-shader material can opt in without changing the gate. `Modifier.flashChromeGlass(role, fallback)` applies the tint + rim + hairline to exactly `FlashChatHeader` and `FlashComposer`; every other surface (message bubbles, password/security/enrolment sheets) keeps its opaque material, and a wiring test pins both facts. The cache key is `(width, height, isDark, tintArgb)` so an idle settled chrome reuses an effect instead of allocating per frame.

**Deliberately deferred, with reasons.** The live backdrop blur/AGSL material is not shipped yet:

1. A true backdrop effect needs the chat content captured into a `GraphicsLayer`/`RenderNode` and fed to `RenderEffect`/`RuntimeShader`; `Modifier.blur` on the chrome node would blur its own text. The capture path cannot be validated without a physical device, and the AGSL route would either need `androidx.graphics:graphics-core` (not in `gradle/verification-metadata.xml`, so barred by the dependency guardrail) or raw `android.graphics.RuntimeShader` behind a `GraphicsLayer` that is not yet wired.
2. There is no separate Settings toggle yet; the tier plus the existing reduce-motion/minimal-chrome/ultra-low gates control the material. Adding `glass_chrome` to both stores and the Appearance section is the next step when the backdrop path lands.

The policy already returns `Blur` for API 31+ and reports AGSL at 33+, so adopting the backdrop material later changes only the renderer. Device checks: `P1W2-GLASS-01..02`.

**Amendment 2026-12-05 (owner answers of 2026-12-01 to `docs/plans/CHROME-BACKDROP-BLUR.md` Q2 and Q5, restated by the owner on 2026-12-05).** The text above is stale where it describes a `Blur` mode and `supportsAgsl`: the code removed both on 2026-12-01 (`3a10e28a`), and `FlashChromeGlassMode` is `{ None, Tint }` until the blur plan's Phase 3 ships a real renderer. Two pieces of that plan are now built ahead of its Phase 0 spike, because neither depends on the blur measurement:

1. **One switch on both hosts (Q2, D9).** Android stores `chrome_glass` (default true, the same token the desktop has had since 2026-12-01) and shows "Translucent chat bars" in Settings → Appearance. Deferral point 2 above is closed.
2. **The OS transparency switch wins (Q5).** `FlashChromeGlassPolicy.mode/available(..., systemTransparency)` return `None` / unavailable when the OS asks for no transparency. The desktop reads Windows "Transparency effects" (`HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize\EnableTransparency`, polled every 5 s off the UI thread, failures read as on) and passes it as `FlashTheme(systemTransparency = ...)`. The bars are then **solid, not tinted**, and the row says "Solid while Windows transparency effects are off". Other hosts pass true.

Not changed: blur stays HIGH-tier only when it lands (Q1), no blur library unless Phase 0 shows the built-in approach fails and the library meets the same budget (Q3), and the vibrancy pass is built only if the owner's Phase 4 review finds the plain blur flat (Q4). Device checks: `CHROME-OS-01`, `CHROME-AND-01`.

**Amendment 2026-12-13 (D11, backdrop blur Phase 0).** The first paragraph's `Blur` mode and `supportsAgsl(apiLevel)` no longer exist (removed 2026-12-01); the base blur is NOT AGSL, AGSL is only the optional Phase 5. The deferral of the backdrop is closed by **ADR-403**: Compose `GraphicsLayer` + `BlurEffect`, no new dependency, `Blur` returns to `FlashChromeGlassMode` only when the renderer ships. The original deferral reasons were: (1) no validated capture path (now measured, EXP-148); (2) no Settings toggle (built 2026-12-05).

## ADR-386 — Cross-department relay reachability, anchored sealing-key rotation, and hidden-department contactability

2026-12-03. Owner decision (2026-12-01, Q1–Q3) for `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md` (D1–D7; `ADR-381..385` are reserved in `logs/streams/telegram-fix/`). When a device leaves an organisation and re-enrols into another department under the same `deviceId`, cross-department Hub relay messaging must recover within 60 s without weakening `HubSealingPins` protection or bypassing hidden-department privacy.

1. **D1 — Targeted per-id refresh (`HubPeerDirectory.refresh(deviceId)`).** Drop/replace only the target peer's cached row under `HubPeerDirectory.lock`, executing network `lookupPerson` outside the lock. Rate-limited per `deviceId` (`DEFAULT_MIN_PEER_REFRESH_MS = 10 s`; negative clock deltas allow refresh) so a queued send burst cannot hammer the Hub. Network failures retain the existing row; a `null` ("not found") removes only that row so standing becomes `UNKNOWN`.
2. **D2 — Targeted refresh triggers.** All triggers call D1: (a) `DirectoryHubSealing` refreshes once before reporting `KEY_CHANGED` and passes the refreshed key to `seal()`; (b) `DirectoryHubSealing.open()` and `HubChatBridge` trigger a rate-limited sender refresh when envelope opening fails; (c) **skipped** (no decrypt-failure `hub.ack` kind exists in `HubAckKind` / `RelayFrame`, and no new wire frame is added in this plan); (d) `OrgDirectorySync.onMemberChanged` and `EnterpriseHub.pollHubPresence()` invoke `peers.refresh(id)` for changed members; (e) `HubChatBridge` / `RealFlashChatRepository` triggers one refresh after a queued 1:1 message waits longer than `STALE_WAIT_REFRESH_MS` (2 minutes) with an unchanged reason.
3. **D3 — Anchored auto-rotation (`HubSealingRotationPolicy.mayAutoAccept`).** On `HubKeyVerdict.CHANGED`, `DirectoryHubSealing` auto-accepts and atomically calls `HubSealingPins.rotate(deviceId, expectedOld, newFingerprint)` **only** when all three hold: (i) the peer's identity key is anchored outside the Hub directory's bare say-so—either matching `pairedIdentityFingerprint` from direct pairing or matching a verified, non-expired, non-revoked `OrgMemberStatement` under the trusted organisation root; (ii) the new sealing key's binding signature verifies against that same identity key; and (iii) the pinned old key and the new key both bind to that same unchanged identity key. On auto-rotation, emit `hub.sealing.rotated` (`auto=true`) once and insert one quiet local system line (`"<name>'s security key was updated."`). Unanchored peers keep the manual `KEY_CHANGED` confirmation flow; identity mismatches remain `IDENTITY_MISMATCH`.
4. **D4 — Leaving still forgets the sealing key.** `EnterpriseHub.unenrol()` keeps `sealingKeys?.forget(tellHub = false)` (verified by `unenrolStillForgetsSealingKey`). Re-enrolment generates a fresh sealing keypair; D3 makes rotation seamless for anchored peers without retaining keys on exit.
5. **D5 — Hub-side re-enrolment nudge.** Re-enrolment (`POST /api/v1/enroll`) with an existing `deviceId` bumps the member/directory version, strips stale department admin/group/preauth/join-request scope via shared `cleanupDepartmentTransition` / `OrganizationDirectory.removeFromDepartmentScope` (and repairs mismatched departments in `HubServices.reconcileDirectory`), revokes prior bearer tokens, and kicks any live relay session (`FLASH_KICK reason="re_enrolled"`).
6. **D6 — Visible wait reasons (`HubWaitReason.NOT_VISIBLE`, `HubSealingStatus.NOT_VISIBLE`).** When the Hub is usable and peer standing is `UNKNOWN` (or the Hub refuses a lookup/relay frame), `HubChatBridge` surfaces `HubWaitReason.NOT_VISIBLE` mapped to `"This colleague can't be reached through the Hub. Their department may be hidden or closed to other departments."` instead of a silent wait. Group sealing separates `HubSealingStatus.NOT_VISIBLE` from `NOT_PUBLISHED` (`ERROR-1096`) so invisible members never mark a group `LEGACY_MEMBERS_PRESENT`.
7. **D7 — Hidden-department `externalContact` switch and exemptions.** Each department gains `externalContact: Boolean` (default `false`, Migration 6), editable only by organisation admins and that department's own `DEPT_ADMIN` via `PUT /admin/api/v1/departments/{id}` (audited as `directory.department.external_contact`). `ContactPolicy.mayContact` enforces it symmetrically across lookup, sealing-key lookup, 1:1 `FLASH_RELAY` (`ERR_UNKNOWN_RECIPIENT`), `FLASH_CALL_SIGNAL` (`ERR_NOT_FOUND`, allowing already-active calls to finish), 1:1 `FLASH_META` (silent drop), `MailboxQueue.enqueue`, and 1:1 `FileStore` upload/download; refusals match "not found" (`404`). Exemptions: **hub-linked groups** (Q2b — server serves redacted key-only `MemberDto` on `/api/v1/directory/members?deviceId=` / `?groupId=` so `GROUP_SEALED_V1` keeps working) and **explicit LAN pairing** (Q2a — direct LAN traffic between paired peers is unaffected).

**Rejected alternatives:**
- *Lower `DEFAULT_TTL_MS` globally:* increases Hub directory read load and battery/network churn for all peers instead of refreshing only on change or failure.
- *Remove or bypass `HubSealingPins`:* allows a compromised Hub to swap a colleague's sealing key silently even for unanchored peers.
- *Retain/reuse the local sealing key across `unenrol()`:* weakens the guarantee that leaving an organisation deletes all local enterprise keys.

Device checks: `XDEPT-01..10`.

## ADR-387 — Authoritative device display-name sync, admin lock, and unified peer precedence

2026-12-03. Owner problem statement (2026-12-01) for `docs/plans/NAME-CHANGE-INTEGRATION.md` (D1–D8, Q1–Q3): when a device changes its friendly name, the Hub (`hub_devices.name` and `dir_members.display_name`), Admin Console, and colleagues' Android and desktop clients must reflect one consistent, sanitised name without requiring an app restart and without weakening admin governance or backward compatibility.

1. **D1 — Device rename route (`PUT /api/v1/device/name`).** Authenticated by device bearer only (`requirePrincipal`); the target `deviceId` always comes from the authenticated principal and never from the request body. Accepts `DeviceNameRequest(name: String)` (bounded to 64 KiB, rate-limited per device in `HubRateLimits.deviceName` at burst 10, 10/min) and returns `DeviceNameResponse(name: String, locked: Boolean)` (`200` on change or idempotent no-op, `400` on invalid JSON or empty-after-clean, `403` when not `ACTIVE`, `409` when admin-locked, `429` with `Retry-After`).
2. **D2 — Optional `RenewRequest.friendlyName` during certificate renewal.** Added `public val friendlyName: String? = null` at the end of `RenewRequest`. Safe without a protocol bump because `HubAuth.renewProofBytes` (`flash-hub-renew-v1`) signs `(serverId, serverNonce, clientNonce, deviceId, currentCertSerial, subjectPublicKey)` only (matching `EnrollRequest.friendlyName`), and `HubJson.rest` sets `explicitNulls = false` and `ignoreUnknownKeys = true`. `AuthRoutes` best-effort passes non-null `friendlyName` to `DeviceNameService` (`DEVICE` source), never failing renewal when locked or invalid.
3. **D3 — Single shared cleaner (`HubNames.clean`).** Public `@FlashInternalApi` helper in `:core:hub-protocol` (`commonMain` + `expect/actual normalizeNfc` using `java.text.Normalizer` `Form.NFC` in `jvmMain`/`androidMain`), replacing the three prior server cleaners (`RelayFrameRouter`, `AdminAuthService`, `IdentityStore`) and shared with clients. Applies in order: bounded prefix scan (`MAX_NAME_LENGTH * 4 = 512` code points) stripping control chars (`< 0x20`, `0x7F`, `0x80..0x9F`), bidi overrides/isolates (`U+202A..202E`, `U+2066..2069`), zero-width/format chars (`U+200B`, `U+200C`, `U+200E`, `U+200F`, `U+2060`, `U+FEFF`), and unpaired surrogates while collapsing whitespace runs to `' '`; NFC normalisation; **Q2 ZWJ (`U+200D`) rule**: retain `U+200D` only when immediately joining two emoji code points (`0x2300..0x23FF`, `0x2600..0x27BF`, `0x2B00..0x2BFF`, `0x1F000..0x1FAFF`, allowing trailing `U+FE0F` on the left emoji) and strip elsewhere; truncate to `HubContract.MAX_NAME_LENGTH` (`128`) Unicode code points without splitting surrogate pairs, dropping trailing `' '` or `U+200D` for strict idempotency (`clean(clean(x)) == clean(x)`); return `null` if empty. *Limitation:* ZWJ sequences in non-emoji scripts (e.g. Indic/Arabic joining) or emoji outside those Unicode blocks have `U+200D` stripped.
4. **D4 — Single authoritative Hub writer (`DeviceNameService.setName`).** `hub_devices.name` is the single source of truth and `dir_members.display_name` is its projection. `DeviceNameService` serialises per-device updates under a 64-stripe lock, updates `dir_members.display_name` first via `OrganizationDirectory.registerMember` (when a directory row exists, bumping directory version by 1 and broadcasting `RelayFrameRouter.broadcastDirectorySync`; skipped cleanly for departmentless devices without a directory row), and then writes `hub_devices.name` (avoiding nested cross-store JDBC lock deadlocks). Startup `HubServices.reconcileDirectory` heals any mid-crash or legacy drift toward `HubNames.clean(device.name)` once (`directory.name.healed count=N`, idempotent on restart). `NameWritesGoThroughServiceTest` guards against stray column writers; `RelayFrameRouter` `Hello` stays presence-only and never writes either table.
5. **D5 — Admin lock (`name_locked_by_admin`, Q1).** `IdentityStore` Migration 5 adds `name_locked_by_admin INTEGER NOT NULL DEFAULT 0` to `hub_devices`. Admin rename (`PUT /admin/api/v1/devices/{id}` via `DeviceNameService(..., ADMIN)`) sets the lock to `1`, rejecting subsequent device self-renames with `409 Conflict` (`DeviceNameResponse(currentName, locked = true)`). `POST /admin/api/v1/devices/{id}/unlock-name` (`DeviceNameService.unlockName`, `OWN` scope) clears the lock without modifying the name. `DeviceDto.nameLocked` and `MeDto.nameLocked` surface the lock state.
6. **D6 — Live client name provider.** `EnterpriseHub`, `FlashRelayClient`, and `RelayIdentity` accept `friendlyNameProvider: () -> String` (retaining compatibility `friendlyName: String` constructors) so enrolment, reconnect `FLASH_HUB_HELLO`, and certificate renewal always read the live device name rather than a value captured at startup.
7. **D7 — Persistent offline rename queue and admin-lock adoption.** `EnterpriseTrustStore` persists `pendingDeviceName` and `deviceNameLocked` (`AndroidPreferencesEnterpriseTrustStore`, `JvmFileEnterpriseTrustStore`, cleared on `clearCredentials()`). `EnterpriseHub.onLocalNameChanged` uses a single `nameStateLock` and monotonic `nameSeq` guard so rapid renames keep only the latest target and stale in-flight HTTP responses never overwrite newer edits. Flushes run immediately when enrolled, and retry after enrolment, relay reconnect, and cert renewal with `HubSealingKeyManager`-aligned exponential backoff (`15 s` to `15 min`) and `429 Retry-After` handling. `403` drops the pending rename; `404`/`405` (pre-change Hub) pauses Hub sync until next app start without surfacing an error; `409` or `MeDto.nameLocked` adopts the Hub name locally via `onAdminLockedName` without echoing a `PUT` back (no ping-pong).
8. **D8 — Single peer display-name precedence (`PeerNameDirectory`) and disambiguation.** `DefaultPeerNameDirectory.nameOf(id)` in `:core:messaging` resolves peer names in strict 6-level order, passing every candidate through `HubNames.clean`: (1) local user alias hook (reserved/empty today), (2) Hub directory `OrgPeerResolver.displayName` when an active ORG member under a valid lease, (3) non-revoked `FlashTrustStore` name, (4) current live session name, (5) NSD/discovered name, (6) `deviceId` fallback (`nameOrId`). Whenever Hub directory (level 2) and trust store (level 3) disagree, level 2 wins and `reconcilePeerNameFromDirectory` / `refreshPeerNameIfChanged` updates trust store, direct chat title, and legacy (`certSig == null`) group member rows once per real change. Inbound LAN/group/file names are cleaned via `HubNames.clean` (keeping prior name on `null`), and `PeerNameDisambiguator` appends a 4-char fingerprint (or `deviceId` tail) suffix (e.g. `"Sam (a1f3)"`) in People, Nearby, and group-member lists only when distinct IDs collide.

**Rejected alternatives:**
- *Sign the display name inside `OrgMemberStatement` (`flash-org-member-v1`):* rejected because changing signed statement bytes breaks wire compatibility across clients and hubs, and display names are presentation metadata rather than cryptographic trust anchors.
- *Update Hub and directory names solely via relay `FLASH_HUB_HELLO`:* rejected because `Hello` has no rename-authorisation/conflict semantics, cannot enforce admin-locked names (`409`), and leaves REST-only or offline-queued clients inconsistent until WebSocket reconnect.
- *Sync device renames over LAN only:* rejected because off-LAN Hub directory sync, the Admin Console, and remote colleagues would never learn a device's new name.

Device checks: `NAME-01..10`.

## ADR-388 — Chat bubble polish architecture (`B1–B7`): grouped corners, inline meta, jumbo emoji, sender colours, double-tap 👍, confirmed links, and inline reactions

2026-12-04. Architecture record for `docs/plans/CHAT-BUBBLES-TELEGRAM-UPGRADE.md` (D1–D9; `docs/ui/message-bubble.md` §`Upgrade 2026-12 (B1-B7)` **IMPLEMENTED** across commits `e9cea055..914689a7` and host-verified `2026-12-04`; device/desktop checks `BUB-01..12` and `BUB-PERF-01` owed). Pure UI upgrade in `:ui:theme` and `:ui:chat` (zero Room, wire, or repository schema changes). All Flash shapes, palettes, icons, typography, and motion tokens remain Flash-owned; zero Telegram/Signal source code or assets are copied.

1. **D1 — Research-driven values within fixed architecture.** Comparative research (Telegram Android `DrKLO/Telegram`, Telegram Desktop `tdesktop`, Signal Android `Signal-Android`, WhatsApp reported UX, and Compose `developer.android.com` docs checked 2026-12-04) validates the interaction model; Flash token values may be tuned only with written design rationale.
2. **D2 — Grouped corners via hybrid `RoundedCornerShape` + inner-radius `FlashBubbleShape` (`B1`).** `TOP`/`MIDDLE` positions use cached `RoundedCornerShape` instances (`Outline.Rounded` fast clip path) with `FlashShapes.bubbleInnerRadius` (`6.dp`) on sender-side abutting corners and `FlashShapes.radius20` (`20.dp`) on outer corners; `BOTTOM` passes `bubbleInnerRadius` as the tail-side top corner into `FlashBubbleShape`, while `SINGLE` keeps `radius20`. Shape objects are cached (`<= 16` instances) to avoid per-recomposition allocations.
3. **D3 — Inline time & status via one custom `Layout` + `TextLayoutResult` (`B2`).** Replaces vertical `Column(text, timestamp)` with a single custom `Layout` using `onTextLayout` (`lineCount`, `getLineRight(lastLine)`, paragraph direction at the last line) — no `SubcomposeLayout`. Trailing space fitting `gap + metaWidth` places metadata inline and sets width `max(textWidth, lastLineRight + gap + metaWidth)`; trailing newlines, invite cards, full lines, and `ultraLowUi` fall back to `NEW_LINE`.
4. **D4 — Pure grapheme emoji scanner & backgroundless jumbo emoji (`B3`).** `FlashEmojiOnly.count(text): Int?` splits extended emoji clusters (ZWJ sequences, skin tones, regional-indicator flags, keycaps, variation selectors) and returns `1..3` only when no non-emoji text (including digits/`#`/`*`/lone ZWJ/lone regional indicators) is present. Eligible messages (no reply, attachment, call event, or forward) render at `44/36/28.sp` with no bubble background and time in a translucent pill (`minimalChrome` drops the pill; `ultraLowUi` renders normal bubble).
5. **D5 — Group sender colours shared with `FlashAvatar` + per-chat accent precedence (`B4`).** Shared `flashAvatarPaletteIndex(seed, size)` and `FlashColors.senderColor(seed, isDark)` in `:ui:theme` keep `FlashAvatar`, group sender headers, and quoted-reply accents consistent on `senderId.ifBlank { senderName }` (falling back to quoted `senderName` when the target message isn't loaded), clamped to `>= 4.5:1` for text and `>= 3.0:1` for bars against `chatBgIncoming`. Owner decision (2026-12-01, Q2): an active per-chat accent (`ADR-375`) overrides sender colours everywhere until cleared.
6. **D6 — Double-tap quick reaction 👍 (`B5`).** `FlashQuickReaction.EMOJI = "👍"` (owner decision 2026-12-01, Q1) wired via `combinedClickable(onDoubleClick = ...)` only when `!inSelectionMode && reactionsAllowed` (keeping selection-mode taps zero-delay), calling the repository's existing multi-reaction `toggleReaction` path guarded by `PeerTrustPolicy.mayReact`. Exposed via `"React with 👍"` custom TalkBack semantics action and guarded against double-opening media or selecting text on desktop.
7. **D7 — Confirmed links via `LinkAnnotation.Clickable` + punycode check (`B6`).** `FlashLinkify.find(text)` detects URLs, emails, and phone numbers cleanly (excluding trailing punctuation and `javascript:`), combined with search highlighting in one cached `AnnotatedString`. Owner decision (2026-12-01, Q3): every link tap uses `LinkAnnotation.Clickable` and asks first via `FlashConfirmHost` (`"Open this link?"`, scheme + host emphasis, Unicode + `xn--` punycode via `expect/actual` `IDN.toASCII`, and Open / Copy / Cancel), while only `http`/`https`/`mailto`/`tel` are openable and Flash group invite links keep their existing join confirmation sheet. Long-press adds **Copy link** inside `FlashMessageContextMenu`.
8. **D8 — Width-measured inline reactions (`B7`).** Extends the Phase 2 layout math with `INLINE_WITH_REACTIONS`, `REACTIONS_ROW`, and `DOCKED`, placing chips inside only when measured widths fit cleanly (media, emoji-only, `minimalChrome`, and `ultraLowUi` always dock; never both), passing `3:1` contrast against bubble and wash stops.
9. **D9 — Simpler paths & out-of-scope deferral.** `ultraLowUi` keeps plain rounded corners (`FlashShapes.attachment`), separate footer line, standard-size emoji, single `chatTextUsername`, and docked reactions; `minimalChrome` drops tails, the B3 pill, and inline reactions. Explicitly **out of scope** (future, requires wire/data-model protocol work): (8) "Edited" label, (9) forwarded-from header, (10) rich text entities/markdown/spoilers, and remote link previews. Overflow menu parity (`M1`/`M2`) is governed separately by `TELEGRAM-PARITY-STANDARD.md` in Phases 9–10.

Device/host checks: `BUB-PERF-01` (Phase 0 baseline, `EXP-144`) and `BUB-01..12` (Phases 1–8).

---

## ADR-389 — Conversation overflow popup menu (`M1`, `UI-079`) and `M2` parity gate (`CHAT-BUBBLES-TELEGRAM-UPGRADE.md` Phase 9)

### Decision
Replace Material 3 `DropdownMenu` / `DropdownMenuItem` / `HorizontalDivider` in `FlashConversationMenu` (`M1`) with a Flash-owned `FlashPopupMenu` built directly on `androidx.compose.ui.window.Popup`, `FlashPopupMenuMath`, and `FlashPopupMenuTokens` (`:ui:theme`), while preserving `FlashConversationMenu`'s public signature, `FlashConversationMenuItem`, `FlashConversationMenuMath`, and `FlashHaptic.Tick`. Hold Phase 10 (`M2` — migrating the remaining 5 `F22` `DropdownMenu` call sites) until physical 240 fps Android + Desktop 60 Hz captures and `PARITY-OVF-SIGNOFF` pass.

### Context
`FlashConversationMenu` relied on M3 `DropdownMenu` with a fixed `252.dp` width, M3 `Scale`/`Fade` transition, and zero per-item staggered reveal. `docs/plans/TELEGRAM-PARITY-STANDARD.md` requires measurable geometric/motion parity against Telegram Android (`Telegram-Android@21f7d10`) and Desktop (`tdesktop@c2d0ad9`), single-clock animation read exclusively in graphics/layout phases, immediate click dispatch on tap without waiting for the 150 ms close fade/slide, and zero per-frame recompositions or allocations.

No physical Android phone (`adb devices -l` empty) or `ffmpeg` binary is available in the current host environment (`EXP-145`). Under owner-approved Option 1, `M1` is implemented from verified upstream source geometry/timing tokens (`docs/ui/parity/overflow-menu/geometry.md`), explicitly labeled **built, parity unproven** (`A9.10`), and `M2` migration is blocked behind `PARITY-OVF-SIGNOFF`.

### Intentional Deviations from Reference (see `docs/ui/conversation-overflow-menu.md`)
1. **Window clipping & edge behavior (`D-OVF-01`):** `Popup` uses Compose clip bounds (`RoundedCornerShape(12.dp)` + vertical clip fraction `clipFraction`) plus `PopupPositionProvider` flip-above-anchor and `>= 8.dp` window edge clamping instead of Android `NinePatch` bitmap shadows (`popup_fixed_alert`).
2. **Container width (`D-OVF-02`):** Adaptive width `min = 196.dp`, `max = 300.dp`, capped at `windowWidth - 40.dp` (instead of Flash's old fixed `252.dp` or `tdesktop`'s narrower `156px` floor) to prevent crowding across compact/tablet/desktop viewports (`200%` font scale safe).
3. **Scroll & focus restoration (`D-OVF-03`):** Scrollable column inside max height (`windowHeight - 32.dp`) + Desktop hover/keyboard navigation (`Up`/`Down`/`Home`/`End`/`Enter`/`Space`/`Esc`) + anchor focus restoration; haptic remains `FlashHaptic.Tick` (Q5).

### Rejected Alternatives
- **Keep M3 `DropdownMenu` and wrap in custom `AnimatedVisibility`:** Rejected (`A9.2`, `D10` — retains M3 container chrome, `252.dp` lock, and conflicting open/close transitions).
- **`SubcomposeLayout` two-pass item measurement inside every frame:** Rejected (risks per-frame measurement overhead; single-pass `PopupPositionProvider` + `remember` / reusable `ContainerState` & `ItemState` avoids allocations).
- **Proceed immediately to `M2` without physical captures:** Rejected (`PARITY-OVF-SIGNOFF` gate).

Device/host checks owed (`TODO` in `docs/testing/TEST-BACKLOG.md`): `PARITY-OVF-01..06`, `PARITY-OVF-120HZ`, `PARITY-OVF-DESK`, `PARITY-OVF-SIGNOFF`.

### Amendment 2026-12-13 — Phase 10 implementation waiver

The owner explicitly authorized all five migrations before M1 sign-off and before the separate row recording.
This supersedes both sequencing constraints for implementation only. Keep `PARITY-OVF-SIGNOFF` and the
comparison checks open. The [UI-079 addendum](ui/conversation-overflow-menu.md) records the existing
row-relative start inset and the four button anchors. Preserve the Nearby verification hint in its action's
single semantic node. Use one popup and one motion policy across all five sites.

## ADR-390 — Call video CPU: hardware H.264 between phones (`hwv1`), desktop MEDIUM camera, 1:1 load governor (2026-12-05)

### Status
ACCEPTED in code (owner request 2026-12-05: "do the webrtc optimizations for windows and android and also find other
optimizations like actual hardware"). Host-tested only; nothing here is device-verified (`CALLHW-01..06`).

### Context
`docs/audit/2026-12-04-webrtc-video-call-cpu-review.md` found that every call leg is forced to VP8 (`CallSdp.enforceVp8Only`,
the desktop black-video fix), so Android phones encode VP8 in software even when MediaCodec has an H.264 block; that the desktop
(webrtc-java 0.19.0, software codecs only) sends the HIGH camera when no tier is pinned; that only the network drives the 1:1
step-down, so a busy or hot device on a clean LAN stays at full resolution; that the desktop renderer converts frames for tiles
with no size and redraws the whole window 30 times a second for the preview; and that the preview stays bound while the
camera is off.

### Decision
1. **`hwv1` HELLO token (`FEATURE_HW_VIDEO`).** Android advertises it (`DiscoveryEngineHolder.localFeatures`); the desktop does
   not. `CallCoordinator(localHardwareVideo = …)` decides per leg: `hardwareVideoFor(peer) = localHardwareVideo && hwv1 ∈ peer
   features`. `CallSdp.applyCodecPolicy(sdp, hardware)` is `enforceVp8Only` when false (unchanged desktop path) and
   `preferH264` when true: H.264 payload types move to the front of `m=video` (packetization-mode=1 first) and **nothing is
   removed**, so offer/answer still lands on VP8 when one phone has no H.264 encoder. Group calls apply it per leg (each leg is
   its own peer connection). The library facade `Flash.kt` has no calling and does not advertise it.
2. **Desktop camera MEDIUM when no tier is pinned** (`desktopCallVideoProfile`, `CallCoordinator(callVideoProfile = …)`,
   `FlashCallSession(videoProfile = …)`): 960 × 540 @ 24 instead of 1920 × 1080 @ 30. A pinned tier keeps its own profile. Audio
   and every other tier knob still follow `performanceMode`.
3. **1:1 load governor** (`CallLoadGovernor`): process CPU (share of all cores) ≥ 35 % for 8 s steps down one rung
   (NONE → LIGHT 1.5×/20 fps → HEAVY 2×/15 fps); ≤ 18 % for 30 s steps up one; MODERATE heat is a LIGHT floor and SEVERE+ a
   HEAVY floor at once. Combined with the network concession by the stricter value; the bitrate floor is dropped while a load
   rung is active; `maxFramerate` is now always sent explicitly so stepping up restores the tier rate on both backends. The
   thresholds are provisional like `CallHealthMonitor`'s (owed: `CALLHW-03`).
4. **Desktop renderer**: a surface with no size converts nothing; a small tile (longest side ≤ 480 px: the preview, strip
   thumbnails) draws at most 15 fps (camera send rate unchanged); no per-frame `Pair`. The preview is unbound while the local
   camera is off (`pipVideoTrack`), and a swapped main tile showing the off camera is unbound too.
5. **Android capture size** (fork `CaptureSizeChoice`): the largest camera mode within the request, requested shape first;
   `getClosestSupportedSize` only when nothing fits, so a 540p call no longer opens 720p/1080p.
6. **"stats flow" log**: on start/stop of the flow and every 10 s while flowing, instead of every tick.

### Alternatives considered
- **Drop `enforceVp8Only` everywhere:** rejected — the desktop's black video (NullVideoDecoder) is not re-tested on 0.19.0.
- **A "VP8-only" token from the desktop instead of `hwv1` from Android:** rejected — an older Android build without the token
  would then be offered H.264 by a new phone with nothing proving the old build handles it; opt-in by the capable side is safe.
- **Remove VP8 from Android-to-Android offers:** rejected — a phone without an H.264 encoder would then have no video.
- **Hardware encode on the desktop now:** deferred — webrtc-java 0.19.0 has no encoder-factory hook (verified with `javap`).
  0.20.0+ (current 1.0.2, Maven Central) adds `HardwareVideoEncoderFactory` (NVENC, Media Foundation H.264) through
  `PeerConnectionFactory.builder()`. That is an upgrade of the vendored fork with API changes, a TLS-roots change in 1.0.2 and
  device checks; recorded as the next step in `docs/plans/CALL-HARDWARE-VIDEO.md`. A home-made Media Foundation MFT encoder
  through JNA was rejected (weeks of D3D11/NV12/rate-control work that the upgrade provides).

### Revisit when
`CALLHW-01..06` report (H.264 negotiated between two phones, CPU before/after, governor thresholds), or when the webrtc-java
upgrade lands (then the desktop can advertise `hwv1` and `enforceVp8Only` can be retired per leg).

## ADR-391 — Hub tab lands on a front page; the segment bar is removed (Hub v3, 2026-12-05)

### Status
ACCEPTED in code (owner request 2026-12-05: "start the hub redesign"). Host-tested and rendered only; not device-verified
(`HUBV3-09..16`). The five open design questions are unanswered; the mock's defaults are used (`HUBV3-08`).

### Context
`docs/ui/hub-v3-redesign.md` replaces the v2 workspace header, status strip and four-segment bar with a front page: masthead, "the Line"
for the connection, the lead and latest news, the caller's department as faces, three groups, and "All …" links to full lists.

### Decision
1. `FlashHubSegment` gains `HOME` as its first entry and is the default selection. The four lists are views pushed from HOME with a back
   bar. The type keeps its name (the design called it `FlashHubView`) because hosts, previews and saved state use it.
2. The tab always lands on HOME. `FlashHubMath.defaultSegment` ("News first when something is unread, else the last segment") is removed:
   the lead story carries the news. `FlashHubUiPrefs.lastSegment` is still written and no longer read.
3. Reselecting the Hub tab pops a list to HOME (`ReselectResult.POP_TO_HOME`) or scrolls HOME to the top. `JUMP_TO_NEWS` is gone.
   System back on a list returns to HOME.
4. `FlashHubSelectionCodec` writes an eighth field, `"v3"`. A seven-field v2 value restores everything except its segment, which becomes
   HOME. An unknown version is rejected and restores the default.
5. The connection is one pure rule, `FlashHubLineMath`: six Line states, a status row and an attention note. The attention note is not
   hidden while offline, unlike the v2 strip.
6. Opening an announcement marks it read. The News list's visibility marking stays.

### Alternatives considered
- Keep the segment bar and restyle it (v2 workspace): rejected by the design review. It was the part that did not resonate.
- A new `FlashHubView` type beside `FlashHubSegment`: two names for one concept, with no gain.
- Keep "News first when unread": the front page already leads with news, so this would add a second landing rule.

### Consequences
- An install that saved a v2 segment opens on the front page once.
- Notes 6 and 8 of the design (list, reader, person and status restyle, and the 440dp desktop pane) are follow-ups.

### Revisit when
The owner answers the open design questions, or device checks show that people miss a direct landing on News.

## ADR-392 — Hub home becomes the "Badge" (design D); the bottom nav becomes slightly rectangular (Hub v4, 2026-12-06)

### Status
ACCEPTED in code (owner, 2026-12-06: "implement the D design pixel perfect", "I like the bottom nav in that design, it's a little
rectangular on mobile"). Host-tested and rendered only; not device-verified (`HUBV4-01..08`). Supersedes ADR-391's front page content;
ADR-391's navigation model (HOME first, lists pushed with a back bar, reselect pops to HOME, selection codec `v3`) stays.

### Context
After being enrolled on the test Hub the owner found the v3 front page cluttered ("a lot of things and not giving easy UI"). Four options
were mocked without code (`design/hub-v4-options/index.html`); the owner chose D.

### Decision
1. The Hub home is a membership card (organisation, this device and role, the connection in words, "Details" or "Retry"), three doors
   (News, People, Groups, each with one summary line) and at most one latest announcement. Spec: `docs/ui/hub-v4-badge.md`.
2. Removed from the home: the date eyebrow, the masthead, the Line drawing, the search field, the lead story, the faces strip, the groups
   rows, "Write an announcement" and the honesty footer. Each still exists in its list (search in every list bar, compose and the honesty
   note in News, departments in People, group actions in Groups).
3. The People door opens everyone, not the caller's department (the v3 "Everyone" link filtered by department).
4. The connection dot reuses `FlashHubLineMath` states; the Line composable stays in the code but is unused on the home.
5. Mobile bottom nav: 64dp bar with 24dp corners (was a 60dp full capsule), a ≤ 72dp × 52dp chip with 16dp corners, 22dp icons and 12sp
   labels in `textLink` when selected, 16dp bottom margin, the hairline only under minimal chrome. Motion is unchanged.

### Alternatives considered
- A "Main" (calmer v3 sections), B "Channel" (news as a channel), C "Directory" (people first): see the design doc's options table.
- Keeping a search field on the home: rejected to match D exactly; every pushed list keeps its search button.

### Consequences
- `FlashBottomNavDefaults.contentInset` grows from 80dp to 88dp, so screens reserve 8dp more above the bar.
- The dark card colour is derived from tokens (`accentFill` mixed into `backgroundApp`), so a custom accent keeps working; it is close to,
  not identical with, the mock's `#085F58`.

### Revisit when
`HUBV4-01..08` report, or the owner asks for the home to carry search or compose again.

### Amendment 2026-12-06 — the other screens
The owner liked the home ("i like it now design the other screens and wire them all"). Every screen behind the home (News, announcement,
People, colleague, Departments, department, Groups, Hub status, search) now uses the home's language: section eyebrows over grouped 16dp
surface cards of hairline rows, 40dp faces and tiles, small 32dp row buttons and 48dp wide buttons (`docs/ui/hub-v4-badge.md` "Other
screens", mock `design/hub-v4-screens/index.html`). The News row loses its "More" button; its actions open on long press and through a
screen-reader action. The department page previews five members instead of 25. No action, selection or repository call changed. Device
checks `HUBV4-09..13`.

## ADR-393 — Encode once per group call on Android with a shared hardware encoder (Stream E, 2026-12-07)

### Status
PROPOSED, then ACCEPTED in direction by the owner (D-7, 2026-12-07: "build a first then we add cloudflare after that"). Nothing built.
Plan: `docs/plans/ENCODE-ONCE-PLAN.md`. It moves to ACCEPTED in code only after the E3 device gate (`SHENC-*`, EXP-149).

### Context
In a group video call, each `PeerConnection` leg has its own video encoder fed by the same camera track. Four people means three
hardware encodes of the same picture on every phone (`FlashGroupCallSession.kt:1259-1270`, ENCODE-ONCE-PLAN §2). The owner asked
for "one stream to multiple devices so we encode once".

### Decision
1. On Android, wrap `HardwareVideoEncoderFactory` (not `DefaultVideoEncoderFactory`, which returns a native fallback that cannot be
   wrapped). Return `VideoEncoderFallback(software, SharedLegEncoder)` so the software fallback stays.
2. Legs whose key (codec, codec parameters, width, height, fps) matches share one real encoder, run on a serial executor per group.
   Encoded frames are copied into pooled ref-counted buffers for each leg.
3. A late joiner or a lost packet requests a keyframe for the whole group. Bitrate is the minimum across the group. A weak leg,
   simulcast, a key mismatch or an init failure detaches that leg to its own encoder.
4. It is behind the flag `shared_video_encoding` (off until E4) with the probe `call.sharedenc`.
5. The desktop is not changed (P-8): `webrtc-java 0.19.0` has no Java encoder-factory hook.

### Alternatives considered
- Simulcast per leg: still encodes several times. An SFU (Cloudflare, C3): needs the internet, so it does not help LAN calls.
  A local SFU on a phone: one more relay hop and more CPU on the host phone. A native libwebrtc patch: too large to maintain.

### Revisit when
E3 measurements show less than a 15 % CPU saving (corrected 2026-12-07 from 25 % to match the plan's target, ENCODE-ONCE-PLAN §1 and E4), or a webrtc-sdk upgrade changes the encoder factory API.

## ADR-394 — PostgreSQL is the only hub server database (Stream M, 2026-12-07)

### Status
ACCEPTED (owner D-3). **Built in M1 on 2026-12-07, host-verified, not yet on the test server.** `:server:test` on embedded
PostgreSQL 18.7: 91 suites, 800 tests, 0 failures, 0 skipped, `BUILD SUCCESSFUL in 6m 56s` (SQLite baseline: 783 tests,
162 s). Report: `docs/plans/MASTER-MULTITENANT-PLAN.md` §5.9. Test-server checks PGSQL-01..04 are owed (D-16).

### Context
The hub uses one SQLite file through raw JDBC and `BEGIN IMMEDIATE`. The master server needs a master database and one database per
organisation, with backups, roles and concurrent writers.

### Decision
1. Master and self-hosted hubs both use Postgres (P-5). There is one engine and one test matrix.
2. `immediate` becomes a transaction plus `pg_advisory_xact_lock(0x464C415348554231)`, which keeps SQLite's single-writer
   semantics. Every `INTEGER` becomes `BIGINT`. FTS5 becomes a `tsvector` GIN index (`'simple'`). The full mapping table is
   MASTER-MULTITENANT-PLAN §5.4.
3. Migrations are squashed to one Postgres baseline per component. `migrate-from-sqlite` imports a 2.3.x hub read-only.
4. Tests use embedded Postgres (zonky), with no Docker on the dev box.

### Alternatives considered
- Keep SQLite and use one file per organisation: no roles, weak concurrent writes, awkward backups across 50+ files.
- Supporting both SQLite and Postgres: two test matrices.

### Amendment 2026-12-07 (M0 inventory, `docs/plans/master/M0-INVENTORY.md`)
- **Every write takes the lock, in a transaction or not.** M0 found about 23 single-statement writes in autocommit and a fourth
  transaction entry point (`Migrator.applyStep`). All of them go through the one locked write function (plan §5.3).
- **`lock_timeout = '5s'` on every connection**, matching SQLite's `busy_timeout=5000`. Without it a nested writer on a second
  connection waits forever instead of failing.
- **The lock is also a correctness rule, not only a convenience.** The mailbox delivery cursor (`seq`) is safe only because commit
  order equals `seq` order under one writer. Narrowing the lock for enqueue needs a new cursor design.
- **Scope measured:** 438 SQL statements, 8 SQLite triggers (5 kept as plpgsql, 3 FTS triggers dropped), 9 migration components
  (including `mailbox_group_authorization`, which the plan had missed) plus `legacy`. New mapping rows: triggers, `GLOB`,
  `CAST AS INTEGER`, `SUM` over BIGINT, `COLLATE "C"` for paging order, column probes deleted.
- **Search keeps today's behaviour:** a query that is empty after cleaning returns an empty result, not a fallback match.

### Amendment 2026-12-07 (M1 build)
- **Search keeps FTS5's folding.** The generated `search` column is `to_tsvector('simple', flash_search_fold(title || ' ' || body))`.
  The IMMUTABLE SQL function applies NFD, strips U+0300..U+036F and turns ASCII punctuation into spaces, so "cafe" finds
  "café" and "org" finds "example.org", as `unicode61` did. The query is folded the same way in Kotlin. No extension is
  needed, but the database must be UTF8.
- **`COLLATE "C"` at the text sort sites** (M0 S-X1), not on the columns.
- **Tests use one schema per test** (`currentSchema=`) on one database per test JVM, not one database per test:
  `CREATE DATABASE` cost about 3.4 s per test on Windows.
- **Mutation check:** with `pg_advisory_xact_lock_shared` in place of the exclusive lock, the serialisation, pin-limit,
  request-id, file-quota and mailbox-quota tests fail. The two quota tests needed repeating rounds (and a warmed pool) to
  catch it.

### Revisit when
M1 shows the advisory lock is a throughput bottleneck (measure it in M8).

## ADR-395 — Master server: tenant runtimes, custodial organisation roots, path-based URLs (Stream M, 2026-12-07)

### Status
PROPOSED (design choices P-1, P-2, P-3 in `docs/plans/FLASH-MASTER-ROADMAP.md` §2; the owner may veto). It serves owner
decisions D-1, D-4 and D-10. Nothing built.

### Decision
1. Each organisation runs as a tenant runtime inside the master JVM: today's `HubServices`, with only the changes listed in
   MASTER-MULTITENANT-PLAN §7.6/§7.8 (fixed loopback ports `20000+2·org_id`/`20001+2·org_id`, `masterHooks`, `turnProvider`,
   `masterOrgId`; amended 2026-12-07 after the plan review — earlier text said "unchanged"), on loopback ports with its
   own Postgres database and role, data directory and keys. A front door proxies `/o/<slug>/...` (HTTP and WebSocket) to it.
2. The master generates each organisation's P-256 root, seals it under `master.kek` (AES-256-GCM, AAD
   `flash-master-root-v1|<org_id>`), and renews the 90-day delegation when fewer than 30 days remain.
3. Tenant URLs are `https://<master>/o/<slug>`. One domain, one certificate and one App Links file serve every organisation.
4. `HubUrlPolicy.sameHub` becomes path-aware, and the console JS takes its base path from the page.
5. (Added 2026-12-07, plan review.) Invite links stay at the master root (`https://<master>/invite/...` with the organisation in the
   signed payload), not under `/o/<slug>`, so the one App Links file and the existing `InviteAppLink` pattern keep working with no
   `pathPattern` per organisation. Tenant consoles use path-scoped `__Secure-` cookies, because `__Host-` forbids a `Path`
   (MASTER-MULTITENANT-PLAN §6.1a, §6.2).

### Consequences
Anyone holding `master.kek` plus a database dump can act as any organisation. This is stated in `docs/security.md` when M3 is built.
Self-hosted hubs keep the offline-root model.

### Alternatives considered
- One shared hub with a tenant column on every table: rewrites and re-reviews about 23 500 lines, and one missed `WHERE` leaks data
  between organisations.
- Subdomains: wildcard certificates and one App Links file per host.
- A separate process or container per organisation: heavier, needs an orchestrator.

### Amendment 2026-12-07 (M0 inventory)
- **Relay and REST login survive a proxy hop (P-1 confirmed).** The signed bytes are `serverId`, both nonces, the device id and the
  certificate serial (`HubAuth.authSigningBytes`). Nothing is bound to the TLS session, Host, URL or client IP, and `serverId` differs
  per organisation, so a signature cannot be replayed across organisations on one master.
- **The front door must strip `/o/<slug>`.** The bearer gate only checks paths that start with `/api/v1`, so an unstripped prefix
  would skip it. This is tested.
- **One process-wide map collides between tenants** (`lookupMissLimiters` in `DirectoryRoutes.kt`); it becomes per tenant. Everything
  else stateful is already per `HubServices.build`. `Dispatchers.IO`, heap and disk are shared and watched in M8.
- **Tenants keep HTTPS invites:** a separate `requireHttpsInvites` replaces the coupling to `allowInsecure`; tenants trust loopback as
  a proxy so per-client limits keep working; the setup banner is off for tenants.
- **The console cannot use `<base href>`** (its CSP has `base-uri 'none'`, kept). It uses relative links plus `data-base`. The
  reserved slugs gain `flash-relay`, `metrics` and `enroll-assets`.
- **Hub group invites are wrapped with the master host only.** The "different Hub" message cannot tell organisations on one master
  apart; a foreign token fails as "not found" on the device's own hub.

### Amendment 2026-12-12 (multi-tenant review finding #16)
- **Organisation slugs are permanently reserved and never reused.** `master_orgs.slug` stays `UNIQUE` across every status,
  including `DELETED`. Because apps pin `hubUrl = https://<master>/o/<slug>` together with the organisation's root fingerprint,
  reusing a deleted slug with a new root key would break or confuse existing devices and cross-contaminate path-scoped cookies.

### Revisit when
M8's 50-tenant load test does not fit the chosen server. The fallback is lazy start and stop of idle tenants, as an amendment.

## ADR-396 — Organisation list and request to join (Stream M, 2026-12-07)

### Status
PROPOSED for P-4 and P-7; it serves owner decisions D-6, D-11 and D-12. Nothing built. Plan: MASTER-MULTITENANT-PLAN §8, §9, §11.

### Decision
1. `GET /api/v1/orgs` returns entries signed by the master's listing key, under the domain tag `flash-org-listing-v1` and the
   canonical encoder of `OrgMemberStatement`. The app has the listing key built in, and drops an entry that is unsigned, older than
   24 h, or whose `hubUrl` is not `<master>/o/<slug>`.
2. An organisation is listed only when the master switch, the organisation switch and `status = active` are all true. Self-hosted
   hubs are never listed.
3. A request is signed with the device identity key (`flash-org-join-v1`). The admin's Accept mints a one-time invite bound to that
   key's SPKI hash. The app then runs the existing `/enroll` unchanged.
4. One organisation per device (D-2): the app refuses a request while enrolled, and an invite link cancels a pending request after
   asking.

### Alternatives considered
- Joining from the list without approval: rejected by D-11.
- An unsigned list protected by TLS alone: a compromised proxy could swap the root.

## ADR-397 — Simple tenant console: email login, optional TOTP (Stream M, 2026-12-07)

### Status
ACCEPTED in direction by the owner (D-5); P-6 (email as login id, master `/console` lookup) PROPOSED. Nothing built.
Plan: MASTER-MULTITENANT-PLAN §10.

### Decision
1. `consoleProfile = SIMPLE` for master tenants: email plus password, and TOTP optional per admin (`totp_secret` becomes
   nullable). Step-up is the password again. No approver phone, delegation panel or keytool text.
2. **SUPERSEDED 2026-12-07 by ADR-399 (D-14):** the first admin still gets a one-time setup link, but password reset, admin invites
   and email change go by email when mail is configured; links are shown to the operator only when mail is off.
   Original text: "The first admin and password resets use one-time setup links (72 h) made by the master operator. No email is sent."
   Decision 1's "Step-up is the password again" is **SUPERSEDED by D-13** (ADR-399 Consequences): SIMPLE has no step-up at all;
   the routes it guarded are either allowed with session + CSRF or return 404 (MASTER-MULTITENANT-PLAN §10.1a).
3. The master `/console` asks for the email and redirects to the organisation's console. This reveals whether an email has a
   console account, accepted as a trade-off and rate-limited to 10 per minute per IP.
   **Built in M6-3b (2026-12-09):** `ConsoleEntry` on the front door; the page names no organisation for an unknown address,
   and a form from another site is refused. The trade-off is in `docs/security.md` "The SIMPLE console and email".
4. The master console always requires TOTP. Standalone hubs keep `FULL` (today's console).

### Consequences
Tenant consoles are reachable from the internet. An admin with a weak password and no TOTP is the residual risk the owner accepted.

## ADR-398 — Cloudflare TURN behind a provider interface; SFU later (Stream C, 2026-12-07)

### Status
ACCEPTED in direction by the owner (D-8; P-9 PROPOSED). Nothing built. Plan: `docs/plans/INTERNET-CALLS-CLOUDFLARE-PLAN.md`.
C1 must record here the Cloudflare endpoint URL and the date it was checked. The SFU (C3) waits for OD-2. Push (C4) is **on hold**
by the owner (D-15); OD-1 is not asked until the owner lifts the hold.

### Decision
1. `CallIceService` takes a `TurnCredentialProvider`: `CoturnProvider` (today's HMAC output, byte-identical) or
   `CloudflareTurnProvider` (`generate-ice-servers`). It is selected by `FLASH_TURN_PROVIDER`, and the secrets live only in server files.
2. Credentials are cached per device and reused while more than half their lifetime is left. The TTL is the existing
   `FLASH_CALL_ICE_TTL_SECONDS` (suggest 7 200 s with Cloudflare), and the hub returns the **remaining** lifetime of a cached issue.
   The client is unchanged: it already renews at 75 % of the TTL it is given.
3. When the provider is down: STUN only, or `offLanCallingSupported = false` under `RELAY_ONLY`.
4. **SUPERSEDED 2026-12-07 by D-17** (ADR-399 Consequences): usage comes from Cloudflare's own GraphQL analytics per account and
   key, not from client-reported bytes. Warnings only; no enforcement until OD-4 is answered.
   Original text: "Usage is estimated from client-reported relay bytes, for warnings only (C2)."

### Alternatives considered
- coturn only: the owner wants a managed provider. RealtimeKit: per-minute pricing, and a second WebRTC stack in the app.

### Amendments 2026-12-07 (second round of owner answers)
- **ADR-397 amended (D-13):** SIMPLE removes the step-up phone proof (including when inviting an admin), the approver phone,
  mandatory TOTP and recovery codes/key screens. Step-up is **not** replaced by a password prompt. Self-hosted hubs keep FULL unchanged,
  and a standalone server refuses `SIMPLE`. Kept: lockout, CSRF, `SameSite=Strict`, session timeouts, audit chain, role scopes, rate
  limits. Residual risk recorded in MASTER-MULTITENANT-PLAN §14.
- **ADR-396 amended (D-18):** listing entries carry a signed `logoSha256`. The logo is a server-normalised 256×256 PNG uploaded by
  the organisation admin during onboarding.
- **ADR-398 amended (D-15, D-17):** push (C4) is on hold. The master keeps a pool of Cloudflare accounts, with one TURN key per
  organisation per account, a primary plus an optional backup used only on failure, and monthly usage read from Cloudflare's GraphQL
  analytics (`callsTurnUsageAdaptiveGroups`, *reported*, verify when building). There are no client-reported usage numbers.
- **D-16:** every server change runs on the test server before any formal deployment (`IMPLEMENTER-EXPECTATIONS.md` §6).

### Built 2026-12-11 (C1 and C2, branch `feature/internet-calls`): written without a build, not compiled, not run
Status stays **ACCEPTED in direction**: no Gradle task, node test, test server or device has run any of this code yet.

**Cloudflare documentation checked on 2026-12-10** (fetched pages; *verified* = the page states it, *reported* = inferred or
taken from a secondary summary):

| Fact | Source | |
|---|---|---|
| `POST https://rtc.live.cloudflare.com/v1/turn/keys/{key_id}/credentials/generate-ice-servers`, `Authorization: Bearer <key API token>`, body `{"ttl": <seconds>}`, answer `201` with `{"iceServers": [{"urls": [...], "username"?, "credential"?}]}` (the docs' example mixes `stun:`, `turn:` and `turns:` URLs in one entry or several) | https://developers.cloudflare.com/realtime/turn/generate-credentials/ | verified |
| No documented lower or upper bound for `ttl` | same page | verified (absence); Flash clamps to 600..86 400 s, a choice, not a Cloudflare rule |
| Create a TURN key: `POST https://api.cloudflare.com/client/v4/accounts/{account_id}/calls/turn_keys`, body `{"name"}`, answer `201`, `result {uid, name, secret, created, modified}` | https://developers.cloudflare.com/api/resources/calls/subresources/turn/methods/create/ | verified; the plan said `key` and an SDK summary also names `key`, so the parser accepts `secret` or `key` (reported) |
| List TURN keys: `GET .../calls/turn_keys`, `result` array of `{uid, name, created, modified}` | the same API reference (list method) | verified; pagination is **not** verified: Flash reads one page |
| Delete a TURN key: `DELETE .../calls/turn_keys/{key_id}`, answer `200` | the same API reference (delete method) | verified |
| TURN usage: GraphQL `POST https://api.cloudflare.com/client/v4/graphql`, dataset `callsTurnUsageAdaptiveGroups` under `viewer.accounts(filter: {accountTag})`, dimension `keyId`, sums `egressBytes` and `ingressBytes`, filters `date_geq`/`date_leq`; needs the Account Analytics permission | https://developers.cloudflare.com/realtime/turn/analytics/ | verified |
| Usage is sampled; query one summed figure per customer per period; Cloudflare bills TURN on egress | https://developers.cloudflare.com/realtime/turn/replacing-existing/ | verified |
| A GraphQL body is `{"query", "variables"}`; variables are typed (`string`, `Date`) | https://developers.cloudflare.com/analytics/graphql-api/getting-started/querying-basics/ | verified |
| `date_geq`/`date_leq` take a `Date` written `YYYY-MM-DD` | inferred from the analytics examples | reported |
| Token permission names "Calls Write" and "Account Analytics Read" | API reference "accepted permissions" and the analytics page | reported: the operator confirms them in the dashboard (plan §4.5) |

**As built** (plan §8 "C1/C2 report" lists every file):
1. `TurnCredentialProvider` with `CoturnProvider` (byte-identical HMAC output, golden test), `CloudflareTurnProvider`,
   `CachedTurnProvider` (per device, reused while more than half its lifetime is left, one fetch for concurrent misses, LRU cap)
   and `PooledTurnProvider` (master: primary, then backup for 5 minutes after a primary failure).
2. One `CloudflareApi` (JDK `HttpClient`, 5 s per request, 2 attempts for idempotent calls only, a shared 10-request retry budget
   refilled at 10 a minute, probe `cf.api op=<op> status=<code> ms=<n>`, a key id cut to 6 characters, no token, body or URL with
   a secret in any log line).
3. `FLASH_TURN_PROVIDER` (`coturn` | `cloudflare` | `none`; unset keeps today's behaviour), `FLASH_CF_TURN_KEY_ID_FILE`,
   `FLASH_CF_TURN_API_TOKEN_FILE` read with `SecureFiles.readSecretFile`; startup refuses a missing file and names the variable.
4. `CallIceService` returns the remaining lifetime of a cached issue, STUN only (`cf.api op=turn fallback=stun`) or
   `offLanCallingSupported = false` under `RELAY_ONLY` when the provider fails, and has its own `callIce` rate bucket (30, 0.5/s).
5. Master: `master_cf` migration (accounts with sealed tokens, organisation keys sealed, monthly usage), `CloudflarePool`
   (verify on add, create-store-switch-delete, daily reconcile of `flash-org-*` and `flash-verify-*` orphans older than 1 hour),
   `CloudflareUsage` (hourly, one GraphQL query per account per month grouped by `keyId`, the previous month again on the 1st,
   warn once per account per month: audit `cf.usage.warn` plus `cf_usage_warning` email) and the console page.

**Deviations, recorded here so nobody "fixes" them back:**
- `master_org_cloudflare` has an extra index on `cf_id`; usage rows use `org_id = 0` for "Other keys in this account".
- Usage on a key that was replaced or deleted during the month is no longer mapped to its organisation and counts under "Other keys"
  (owner question: keep a key history?).
- Master administrators have no email address, so the warning email goes to a new `FLASH_MASTER_ALERT_EMAILS` list (owner question).
- With both pool accounts failing, a tenant gets no TURN (STUN only or unavailable), not the master's coturn; coturn is used only
  when the organisation has no primary account. An explicit `FLASH_TURN_PROVIDER=coturn` requires URLs and a secret.
- `RELAY_ONLY` also drops Cloudflare's STUN entries (plan review 2026-12-07). OD-4 is unanswered, so usage only warns.
- `:server:master` now depends on `:server:calls` (MASTER-MULTITENANT-PLAN §6b.2 updated, `ServerModuleGraphTest` too).
- A failing primary key shows in the log (`failover=backup`) but not in the console; the console shows usage-check errors only.

### Built 2026-12-13 (C3-E2EE and C3 Cloudflare SFU, branch `feature/internet-calls`)
**Owner decision OD-2 (2026-12-13, `0fdf391a`):** E2EE frame encryption is mandatory on Cloudflare SFU (Cloudflare must never see decrypted media), and the online group participant cap stays at **8** video / **12** voice (`FlashGroupCallLimits`).

**Cloudflare Realtime SFU documentation & WebRTC library sources checked on 2026-12-13:**

| Fact | Source | Status |
|---|---|---|
| SFU base URL `https://rtc.live.cloudflare.com/v1/apps/{appId}`, `Authorization: Bearer <APP_SECRET>` | https://developers.cloudflare.com/realtime/sfu/api/ (OpenAPI `realtime-api-2024-05-21.yaml`, dateModified `2026-12-09`) | verified |
| `POST /v1/apps/{appId}/sessions/new` takes no request body (optional `?correlationId=`), answers `201` `{"sessionId": "..."}` | https://developers.cloudflare.com/realtime/static/realtime-api-2024-05-21.yaml | verified |
| `POST /v1/apps/{appId}/sessions/{sessionId}/tracks/new` publishes local (`location: "local"`, `mid`, `trackName`, `sessionDescription`) or subscribes remote (`location: "remote"`, `sessionId`, `trackName`), answers `200` with `requiresImmediateRenegotiation`, `sessionDescription`, and per-track `errorCode`/`errorDescription` | https://developers.cloudflare.com/realtime/static/realtime-api-2024-05-21.yaml & https://developers.cloudflare.com/realtime/sfu/get-started/connection-patterns/ (dateModified `2026-11-13`) | verified |
| `PUT /v1/apps/{appId}/sessions/{sessionId}/renegotiate` accepts `{"sessionDescription": {"type": "answer", "sdp": "..."}}`, answers `200` `{}` | https://developers.cloudflare.com/realtime/static/realtime-api-2024-05-21.yaml | verified |
| `PUT /v1/apps/{appId}/sessions/{sessionId}/tracks/close` accepts `{"tracks": [{"mid": "..."}], "force": true\|false, "sessionDescription"?}`, answers `200` with per-track `errorCode` (`close_track_error` = absent/already closed) | https://developers.cloudflare.com/realtime/static/realtime-api-2024-05-21.yaml | verified |
| `GET /v1/apps/{appId}/sessions/{sessionId}` answers `200` `{"tracks": [...], "dataChannels": [...]}` | https://developers.cloudflare.com/realtime/static/realtime-api-2024-05-21.yaml | verified |
| SFU GraphQL analytics dataset `callsUsageAdaptiveGroups` / `accountCallsUsageAdaptiveGroups` (`egressBytes`/`ingressBytes`) | No official `/realtime/sfu/analytics/` page on `developers.cloudflare.com` as of 2026-12-13; reported by third-party schema trackers (`cfdata.lol`, `johnspurlock.com`) | reported (unverified against live introspection; non-breaking parser `CloudflareJson.parseSfuUsage` added without disturbing live TURN `callsTurnUsageAdaptiveGroups` polling) |
| Android `FrameCryptor` AES-128-GCM wire format: PBKDF2-HMAC-SHA256 (100,000 iters, 16-byte key, `ratchetSalt = "FlashSfuE2eeSaltV1"`), layout `header[U] \|\| ciphertext \|\| tag[16] \|\| iv[12] \|\| 0x0C \|\| keyIndex`, `AAD = header`, `iv = be32(ssrc) \|\| be32(ts) \|\| be32(ts - (sendCount % 0xFFFF))`, header `U`: Opus `1`, VP8 `10`/`3`, H.264 `first(IDR\|Slice).payloadStartOffset + 2` + `H264::WriteRbsp`/`ParseRbsp`, AV1 `0` | `io.github.webrtc-sdk:android:125.6422.05` (`javap`) & `webrtc-sdk/webrtc` `m125_release/api/crypto/frame_crypto_transformer.cc` + `common_video/h264/h264_common.cc`; Desktop `dev.onvoid.webrtc:webrtc-java:0.19.0` (`javap` `RTCRtpSender/Receiver.setTransform(RTCEncodedFrameTransformer)`) | verified |

**As built (3 code commits on `feature/internet-calls`, local, host-verified, NOT pushed, NOT deployed):**
1. **C3-E2EE (`676c5ad3`):** `SfuMediaKeyDerivation` (derives 32-byte call media material from `GROUP_SEALED_V1` epoch key + `groupId` + `epoch` + `callId`, raw-byte RFC 2898 PBKDF2-HMAC-SHA256 avoiding `PBEKeySpec(char[])` corruption of bytes `>= 0x80`), `FrameCryptorWireCodec` (byte-identical VP8/H.264+RBSP/Opus/AV1 wire format + fail-closed decryption), `PlatformFrameCryptorSession` (`androidMain` `org.webrtc.FrameCryptor` with `discardFrameWhenCryptorNotReady = true`, `uncryptedMagicBytes = []`; `jvmMain` `RTCEncodedFrameTransformer` calling `frame.drop()` on missing key/tamper), minimal vendored fork visibility widening of `WebRtc.peerConnectionFactory` (documented in `third_party/webrtc-kmp/MODIFICATIONS.md`), and cross-platform golden-vector + key-rotation tests (`FrameCryptorWireCodecTest`).
2. **C3 Server (`58b68b92`):** `:core:hub-protocol` `FEATURE_CALL_SFU = "sfu1"`, 6 SFU route paths + `SfuCallDtos` + `sfuSupported` on `HubInfo` and `HubIceConfigDto`; `docs/protocol-routes.txt`; `:server:foundation` `FLASH_CF_SFU_APP_ID_FILE` / `FLASH_CF_SFU_APP_SECRET_FILE` + `HubRateLimits.callSfu`; `:server:calls` `CloudflareApi` SFU methods, `CallSfuService` (per-`cfSessionId` mutex, membership & forged-publisher `403` enforcement, 64 KiB SDP limit, 4-track cap, cap 8 video / 12 voice, per-track error preservation, 10-min expiry), `CallSfuRoutes`, `SfuProviders`, `CloudflareJson.parseSfuUsage`; wired in `HubServices` and verified by `CallSfuServiceTest`, `CallSfuRoutesTest`, `CloudflareSfuApiTest`, `RouteTableContractTest`, `ServerModuleGraphTest`.
3. **C3 Client (`e8b78781`):** `FEATURE_CALL_SFU = "sfu1"`, `sfu=1`/`sg=<gen>` group call wire fields (`CallWireFrame`/`CallFrameCodec`), `GroupCallRouteSelector` (LAN vs SFU vs TURN mesh fallback; single route per call; E2EE fail-closed), `SfuSubscriptionPlanner` (all remote audio + max 4 visible-tile videos with presenter/pinned/speaker priority), `SfuGroupMediaTransport` (single PC, mandatory E2EE, 5 s `Disconnected` ICE restart, `Failed` `generation + 1` recreate, ignore stale generation, 3 failures in 60 s -> `FlashCallEndReason.INTERNET_CALL_LOST` `"Internet call lost"`), `FlashGroupCallSession` + `CallCoordinator` integration, `:core:enterprise` `sfu1` HELLO advertisement + 6 hub SFU REST methods (`HubSession`/`EnterpriseHub`), `:ui:callui` `"Internet call lost"` text, and unit tests (`GroupCallRouteSelectorTest`, `SfuSubscriptionPlannerTest`, `SfuGroupMediaTransportTest`).
4. **Host verification (2026-12-13, exact JUnit XML counts, 0 failures):** `:core:hub-protocol:jvmTest` (20/153), `:server:calls:test` (13/61), `:server:foundation:test` (10/51), `:server:identity:test` (12/73), `:server:test` (48/328), `:core:calling:testAndroidHostTest` (40/466), `:core:calling:jvmTest` targeted SFU/E2EE/LAN suites (6/60), `:core:enterprise:jvmTest` (44/381), `:ui:callui:jvmTest` (16/117). Live device + test-server checks (`CFSFU-01..10`) and Android/Desktop app-host `CallCoordinator` adapter wiring (`DiscoveryEngineHolder`/`DesktopEngine` → `EnterpriseHub` + `HubGroupE2eeCoordinator`) remain owed before enabling SFU in production.

## ADR-399 — Master sends email for console password reset, admin invites and email change (Stream M, 2026-12-07)

### Status
ACCEPTED in direction by the owner (D-14: "send forgot password request to their email or even change their email too"). BUILT
in M6 (2026-12-09, `feature/master-server`; see "Built (M6-2)" to "Built (M6-5)" below); no real mailbox has received it yet (M8). Plan: `docs/plans/MASTER-MULTITENANT-PLAN.md` §10.6. The SMTP provider is OD-6.

### Decision
1. Only the master sends mail, through **Eclipse Angus Mail** over SMTP with STARTTLS or TLS and certificate checking on. There is no
   hand-written SMTP client. Tenants queue mail through `MasterHooks`.
2. A database outbox (`master_mail_outbox`) holds sealed parameters, retries temporary failures (1/5/15/60/240 min), and wipes the
   link after sending.
3. Forgot password always answers the same, at constant cost, rate-limited per email and per IP. A reset link lasts 60 minutes, is
   one-time, and **never removes TOTP**. Password and email changes notify the old address.
4. The master operator can send a reset, change an admin's email (old and new addresses notified, sessions ended) and remove an
   authenticator.
5. Self-hosted FULL hubs send no mail.

### Alternatives considered
- Showing links to the operator only (the previous plan): rejected by D-14.
- A provider HTTP API (Postmark, SES API): SMTP works with any provider and keeps the choice open (OD-6).

### Consequences
A mailbox compromise gives the console password for an account without TOTP. This is stated in `docs/security.md` when built.

### Built (M6-2, 2026-12-09)
- **Library:** `org.eclipse.angus:angus-mail` **2.0.5**, the newest stable release (Maven Central, 2025-09-23; 2.1.0 was a
  milestone on that date). It and its Jakarta Mail/Activation dependencies are in `gradle/verification-metadata.xml`.
- **Module:** `:server:mail` (`MailConfig`, `MailTemplates`, `MailOutbox`, `MailTransport`/`AngusMailTransport`, `MailWorker`),
  used only by `:server:master`. Tenants queue through `MasterHooks.queueMail`; the master fills in `org` from its own record and
  a hub may not send `master_test`. With no `FLASH_SMTP_HOST` the hooks report `mailEnabled = false` and refuse to queue.
- **Deviations from the plan text, each deliberate:**
  1. `master_mail_outbox.org_id` has **no foreign key** to `master_orgs`, and the table is migration component `mail` v1, so
     `:server:mail` never depends on the master's schema (M6 explain-back decision 6).
  2. The templates live in `server/mail/src/main/resources/mail/`, the module that renders them, not `server/src/main/resources`.
  3. A refused SMTP login (535) is **temporary**, not permanent: it is the master's configuration, not the message, so the five
     retries over about five hours give the operator time to fix the password before mail is lost.
  4. A row that fails for good has its parameters wiped too, as nobody will send it again.

### Built (M6-3a, 2026-12-09)
- **Tenant side of accounts and links:** `ConsoleAccounts` in `:server:admin` (admin migration step 3, `admin_setup_links`),
  the public routes `/password/forgot`, `/password/reset`, `/email/confirm`, `/setup/complete-link`, and the SIMPLE
  `POST /admins`, `DELETE /admins/{username}` and `POST /account/email`. `MasterHooks` gained `reserveConsoleEmail` and
  `releaseConsoleEmail`, implemented by `OrgHooks` over `master_console_logins` and audited with masked addresses. New rate
  buckets `consoleForgotEmail` (3/h) and `consoleForgotIp` (10/h).
- **Deviations from the plan text, each deliberate:**
  1. A link is `<console>/#/<page>/<token>` (`setup`, `reset`, `confirm-email`), not `<console>/setup#<token>`: the console is a
     hash-routed page, so the token is still only in the fragment and the hub needs no new HTML path.
  2. With no mail server, `POST /password/forgot` answers `503` with `mail_unavailable` for **every** address instead of a `202`
     that sends nothing: "nothing fails silently" (§10.6.1), and the answer says nothing about any account.
  3. `admin_setup_links` also stores `username` and `created_at_ms`: the username is the immutable key the link acts on (an email
     can change while a link is outstanding), and `created_by = master` is how the setup page knows to show the logo step.
  4. An email-change request holds the reservation of the new address until it is confirmed; an unconfirmed one is dropped by
     the master's reconcile job (M6-3b), which rewrites the index from the tenants' records.
  5. Four sentences the routes needed are added to the §10.5 table: `email_invalid`, `email_link_bad`, `admins_remove_self`,
     `admins_department_needed`.

### Built (M6-3b, 2026-12-09)
- **The master side of accounts:** `POST /orgs` takes `adminEmail`, reserves it in `master_console_logins` in the same
  transaction as the organisation's row, and step `ADMIN` makes the first administrator through `TenantAdminPort.createFirstAdmin`
  (72-hour setup link, `admin_welcome`). `OrgAdmins` gives the master console "Add the first admin", "Send password reset
  email", "Change email" and "Remove authenticator"; `MasterMail` gives the Mail page (configured host and port, the newest 100
  rows masked, a test email, "Retry now"). `ConsoleLoginReconciler` rewrites each running organisation's index rows from its
  hub's administrators at start and every hour. The front door serves `/console` (`ConsoleEntry`). Every tenant runs the SIMPLE
  profile, and `TenantAdminPort.setupCode` is gone with M3's setup code.
- **Deviations from the plan text, each deliberate:**
  1. The first admin's address needs no new column: it is the organisation's row in `master_console_logins`, made at create;
     step `ADMIN` reads it back, so a Retry needs nothing the operator typed. An organisation from before M6 has no row; its
     operator adds the first admin from its page (§15 M6 decision 7).
  2. A link is shown to the operator **whether or not** it was emailed (`mailSent` says which), because mail may land in spam;
     the plan's "links are shown only when mail is off" (ADR-397 decision 2) is the hub's own flows, not the operator's.
  3. `/console` redirects to `#/login?email=` (the console is hash-routed), not `/console/login?email=`.
  4. `POST /email/confirm` reserves the new address again before it commits: the reconcile job drops a waiting reservation
     (deviation 4 of M6-3a), and another organisation could have taken the address meanwhile.
  5. A refused master action that names a malformed address answers `400`; every other refusal `409`.

### Built (M6-4, 2026-12-09)
- **Logos, server side:** `LogoImage` in `:server:admin` (the §10.7 order, a process-wide limit of two decodes), the SIMPLE
  routes `GET|PUT|DELETE /admin/api/v1/org/logo`, `MasterHooks.setLogo`/`removeLogo`/`logo`/`logoSha256`, master migration v2
  (`master_org_logos`), the signed `logoSha256` in the organisation list, `GET /api/v1/orgs/{slug}/logo` on the front door,
  `HubInfo.logoSha256` and `GET /api/v1/hub/logo`. The console card is M6-5.
- **Deviations from the plan text, each deliberate:**
  1. `GET /admin/api/v1/org/logo` is added so the console can show the stored logo; the plan named only `PUT` and `DELETE`.
  2. The 1 MiB limit is applied twice: to the declared request length (plus 16 KiB for the form around it), so a larger upload
     is refused before any of it is read, and to the file part while it is read. An upload without a declared length gets
     `411`, because the limit could otherwise be met only after reading.
  3. `MasterHooks.logoSha256()` reads the hash without the bytes, because `GET /api/v1/hub` is asked often; it is a default
     method, so a delegating implementation that overrides `logo()` must override it too (documented on the method).
  4. The master checks that what it stores is a PNG of at most 1 MiB whose SHA-256 is the hash it is given, so a hub bug
     cannot sign a hash the bytes do not have.
  5. `/api/v1/hub/logo` answers `Cache-Control: private` (it needs a bearer); the front-door route answers `public`.
  6. An EXIF orientation is not applied: the decoder ignores metadata on purpose, so a sideways JPEG photo stays sideways.

### Built (M6-5, 2026-12-09)
- **Hub console, SIMPLE profile (§10.1-§10.5):** `profile.js` (navigation per profile), `routes.js` (pages loaded on demand per
  profile), `simple.js` (pure rules), and the pages Home, Join requests, Invite and Settings plus the signed-out pages (sign in,
  forgot password, and the setup, reset and confirm-email links). FULL is unchanged: same navigation, same pages, same step-up.
  A SIMPLE console never loads the step-up, approver, key or setup-wizard screens (`profile.test.mjs` walks the import graph).
- **Master console:** Send password reset email, Change email, Remove authenticator and Unlock on every administrator row, and the
  Mail page (SMTP host and port, Send test email, the outbox with Retry now).
- **Deviations from the plan text, each deliberate:**
  1. `app.js` still imports the step-up flow engine (`stepup.js`, `stepup-key.js`) statically; in SIMPLE it only defines
     constants, because `guarded` returns before using it. The step-up screens and dialogs are never loaded.
  2. A confirm-email link confirms only when the person presses the button, so a mail scanner that opens links does not confirm.
  3. Group join requests (FULL's Requests page) have no place in the SIMPLE navigation; Home links to them while any wait.
  4. `OverviewDto.waitingToJoin` is added for the Home count and the navigation badge: organisation join requests still waiting,
     for an organisation administrator of a hub a master runs; 0 for a department head and for a standalone hub.
  5. The SIMPLE invite has no note field: Options hold department, number of uses and expiry only.
  6. Remove authenticator is offered only while the administrator has codes on, and Retry now only on a queued mail that has
     failed an attempt: a failed mail has its parameters wiped (`MailOutbox.retryNow`), so it is sent again by repeating the action.
  7. The test email goes to an address the operator types: master logins have no stored email (§7.7 says "the operator's own
     address").
  8. `dom.js` accepts `src` on an `<img>` only, and only with a `blob:` URL the console made from bytes the hub served (the logo
     preview; CSP `img-src blob:`). Every other `src` is still refused.
- **Verified on the host:** admin UI Node 141/141, master UI Node 23/23, `AdminApiTest` 59/0, `AdminConsoleWebTest` 16/0, mutation
  checks listed in `logs/progress.md`. Rendered in headless Chrome against a stub API at 1440, 768 and 390 px
  (`docs/testing/measurements/2026-12-09-cons/`); that render found the four defects of ERROR-1141 before commit.

## ADR-400 — Split the hub server into Gradle modules after M2; no Rust port now (Stream M, 2026-12-07)

### Status
ACCEPTED in direction by the owner (D-19). Nothing built. Plan: `docs/plans/MASTER-MULTITENANT-PLAN.md` §6b (phase M2b).

### Context
`:server` is one Gradle module of about 23 500 lines in 13 packages. The master (M3) and later backends need to reuse parts of it.
The owner asked whether to port the server to Rust now instead.

### Decision
1. After M2 and before M3, split `:server` into `foundation`, `identity`, `directory`, `messaging`, `calls`, `announcements`,
   `files`, `admin` and `runtime`, plus `master` and `mail` when they are built. `calls` holds the ICE/TURN service and the
   active-call policy now, and all of Stream C's server code later. Signal forwarding stays on the relay socket in `messaging`. Dependency rules are enforced by a test. It is a pure
   refactor.
2. The modules are made publishable but not published (OD-7). Anyone building another backend imports them as libraries.
3. **No Rust port now.**
   - The Kotlin server is tested and security-reviewed. A rewrite throws that away and delays every M phase.
   - The server shares `:core:hub-protocol` (wire DTOs, certificates, canonical signing) with the Android and desktop clients. A
     Rust server would need a second copy that can drift.
   - Call media goes to Cloudflare or device to device, not through the server, so the server is a control plane where the JVM is
     fast enough.
   - Postgres moves the heavy data work out of the process.
4. What keeps a later port possible is the **protocol**, not the language: `docs/protocol.md`, `docs/protocol-routes.txt` with
   `RouteTableContractTest`, and the golden vectors. Any future implementation, Rust included, must pass those.

### Implementation (M2b, 2026-12-08)
Built on `feature/master-server` in ten commits (M2b-0..M2b-9), host-verified (`:server:test` 835/0, Node 102/0). The runtime is
`:server` itself in `server/`, not a renamed `:server:runtime`, so the jar, `installDist` and the Docker image keep their paths.
The libraries are `server/<name>/` with unchanged package names. `ServerModuleGraphTest` enforces the dependency table and was
mutation-checked. The list of every `internal` → `public` change, the deviations and the test count per step are in
`MASTER-MULTITENANT-PLAN.md` ("M2b report"). This ADR becomes fully ACCEPTED when `SRVMOD-01` passes on the test server.

### Alternatives considered
- Port everything to Rust now: months of rewrite and re-review, a duplicated protocol layer, and the M plan blocked.
- Port only hot parts now: no measurement says any part is hot.
- Keep one module: M3 would reach into internals, and nothing can be imported later.

### Revisit when
M8's 50-tenant load test shows the JVM does not fit the chosen server, or the relay needs more connections per GB than the JVM can
hold. Then port the **relay** first, as a separate process speaking the same wire protocol and checked against the golden vectors.

## ADR-401 — The master service: tenants through an injected runtime factory, one front door, a loopback console (Stream M, M3, 2026-12-08)

### Status
PROPOSED. Built and host-tested on `feature/master-server` (M3-1..M3-6); not deployed. Becomes ACCEPTED when the master runs on
the test server (M3-7, D-16) and MTEN-04..09, MTEN-16, MTEN-17 pass. Plan: `docs/plans/MASTER-MULTITENANT-PLAN.md` §7 and §15 ("M3 explain-back",
"M3 report").

### Context
M3 builds the master: one JVM that holds many organisations, each a full hub with its own database, role, root key, hub key and
delegation, published as `/o/<slug>`. The explain-back fixed five scope decisions before any code. Building it raised six more
that the owner has not answered; they are recorded here so a reviewer can overturn them in one place.

### Decision
1. **Dependency inversion, not a `:server:hub` module.** `:server:master` declares `TenantRuntimeFactory`/`TenantRuntime`; the
   runtime implements it over `HubServices.build` (`HubTenantRuntimeFactory`) and passes it to `serve-master`. The master
   depends on `foundation` and `identity` only (`ServerModuleGraphTest`).
2. **First administrator through the hub's own setup code** (M6 replaces it with the emailed link). The tenant never prints
   it; the master console shows the setup address and code while the organisation has no administrator.
3. **Suspended organisations are still renewed.** A delegation expiring during a suspension would force new keys on Resume;
   renewal signs nothing a suspended hub can use while it is stopped.
4. **The front door looks the organisation up by slug in the master database on every request.** No cache, so a suspend or a
   Discard takes effect on the next request. M8 measures the cost under 50 organisations and adds a cache only if needed.
5. **No direct TLS on the master in M3.** The public listener and the console bind loopback only (a non-loopback bind is
   refused at start); TLS is terminated in front (the test server's tunnel). Direct TLS is added when a deployment needs it.
6. **`ERR_UNAVAILABLE` (503) is a new `HubErrorCodes` value** for an organisation whose hub is not running, so a client can
   tell "try again later" from "suspended" (403).
7. **The master console reuses the hub console's assets** (`dom.js`, `api.js`, the router, widgets and the CSS) through a
   `StaticAssets("admin-ui")` the runtime passes in, served under `/master/ui/shared/` from a fixed list. `master` may not
   depend on `admin`, and copying the helpers would duplicate them. `CsrfGuard` and the console's security headers moved
   to `foundation` so both consoles use one copy.
8. **The console cookie is `__Host-flash_master`** (`Secure`, `Path=/`). The console is reached over an SSH tunnel at
   `http://127.0.0.1:<port>`, which browsers treat as a secure context; MTEN-16 checks a real browser keeps the cookie.

### Alternatives considered
- Move `HubServices` into a `:server:hub` library: about 300 runtime tests and four `internal` helpers would move or widen.
- Copy the console helpers into the master: two copies to keep in step, banned by the quality contract.
- Stop renewing suspended organisations: Resume would need a new delegation and, near expiry, a new root ceremony.
- Cache the slug lookup now: an unmeasured optimisation that delays suspend.

### Revisit when
M8 measures the front door (decision 4) or a deployment needs TLS on the master itself (decision 5); M6 replaces decision 2.

## ADR-402 — Accept a join request as department head; departments edited from their panel; a Monitoring page for the master (Stream M, after M8, 2026-12-10)

### Status
ACCEPTED (owner request 2026-12-10: "the department should be clickable to add a person … assign department head etc on accepting invite … the button nav in mobile department should be there … more monitoring to parent or master").

### Context
The owner tested the master deployment on two phones (OJR-09 PASS) and asked for a fuller tenant console. Accepting a join
request could only make a plain member, a department could not be filled from its own page, phones had no Departments entry
in the bottom bar, and the master console showed no live health.

### Decision
1. **`POST /org-join-requests/{id}/accept` takes an optional `role`: `member` (default) or `dept_admin`.** Any other value is
   `400`; `dept_admin` needs a department (`400 "Choose a department for a department head."`) and the organisation's
   delegation scope `enrol:dept_admin` (`OrgJoinRequests.validateInviteScope`, the same check invites use). The one-use invite
   the accept mints carries that role, so enrolment gives a `dept_admin` certificate and adds the device to the department's
   admin list exactly as a head invite does. Accepting can never make an organisation administrator: those are added in
   Settings by email (D-13). The SIMPLE invite form gains the same "Joins as" choice.
2. **The department panel is where a department is filled.** Organisation administrators can find a person and move them in,
   make or stop someone being head (the department's admin list), remove someone, or open an invite for this department.
   A device that **joined** as head has the role in its certificate, so the panel cannot demote it; it says to remove and
   re-invite instead. A department head opening the panel sees the list without the actions.
3. **The SIMPLE phone bottom bar is Home, Requests, People, Departments; Invite moves to More** and stays as a button on Home,
   People and the department panel. Home adds online-now and department counts and the five people who joined last.
4. **Each tenant answers `TenantAdminPort.stats()`** (devices by status, online, open invites, waiting to join, departments,
   groups, queued messages and bytes, console admins), computed in its own process from its own stores. The master never
   reads a tenant database for counts.
5. **`GET /master/api/v1/monitor`** (signed-in operator) returns the master process (uptime, heap, threads, CPU, load, disk,
   version), its Postgres (connections of `max_connections`, master database size), email counts, and per organisation its
   runtime state, a probe with its answer time, the stats above (3 s timeout each, 8 at a time), delegation end and database
   size. The Monitoring page lists what needs attention first (stopped or silent hubs, a delegation under 21 days, 90% of a
   device limit, people waiting, 85% heap, under 10% disk, 80% of connections, failed email) and refreshes every 15 s while
   visible. Suspended organisations are not alarms.

### Alternatives considered
- A head chosen only after enrolment (edit the department's admin list): works and is kept, but the owner asked for it at
  accept time, and an invite already supports the role.
- Letting accept mint an `admin` device: rejected, an administrator is a console account in SIMPLE (D-13), not a device role.
- The master reading every tenant database directly for counts: couples the master to every tenant schema and bypasses each
  hub's own rules; the port keeps the tenant the only reader of its data.
- A metrics stack (Prometheus/Grafana): more to deploy and secure for a single test server; revisit at M9 if the owner wants
  history and alerts.

### Revisit when
The owner wants history or alerts (the page shows only now), M9 sizes production, or MMON-03 shows the page is slow at 50
organisations.


## ADR-403 — Live backdrop blur for the chat header and composer: Compose GraphicsLayer capture, no dependency (2026-12-13)

### Status
PROPOSED (built in phases on `feature/chrome-backdrop-blur`; host-tested; not device-verified; `BLUR-*` owed). Closes the deferral in ADR-380. Plan: `docs/plans/CHROME-BACKDROP-BLUR.md` §14.

### Context
ADR-380 shipped a tint and deferred the live blur until a capture path was validated and measured. Owner answers Q1–Q5 (2026-12-01) fixed the product rules: HIGH tier only, one switch, no library unless the built-in approach fails, vibrancy only after sign-off, solid bars when Windows transparency is off.

### Decision
1. **Approach A (plan D1):** the conversation content `Box` is recorded into a `GraphicsLayer` inside its own draw pass (`flashBackdropSource`); each chrome bar draws the region of a downsampled (1/4), `BlurEffect` (16 dp) copy of it under its bounds (`flashBackdropBlur`), then the `blurSurfaceAlpha` tint, rim and hairline. Common code in `:ui:chat`; no `expect/actual`; no new dependency (G4: none added).
2. **Layer boundaries are part of the design** (EXP-148): the source and each bar are their own `graphicsLayer`, otherwise idle invalidations re-record the source every frame.
3. **Policy:** `FlashChromeGlassMode { None, Tint, Blur }`; `Blur` needs the user switch, HIGH tier, `FlashBlurCapability.canBlur` (Android API ≥ 31; desktop `GraphicsApi` GPU renderer) and no reduce-motion/minimal/ultra-low gate; otherwise Tint. A `BLUR_RENDERER_SHIPPED` constant keeps the policy from returning `Blur` before the renderer lands.
4. **Tokens:** `blurSurfaceAlpha` Header 0.84, Composer 0.88; contrast pinned by test at worst-case grounds.
5. **Security/scope:** only the header and composer; the source never includes sheets, menus, bubbles overlays or floating controls; the layer is released on dispose; nothing is stored or logged.

### Alternatives considered
- Haze or another KMP blur library: not needed — approach A has zero idle cost and small memory in EXP-148. Not proposed.
- AGSL/SkSL for the base blur: rejected (API 33+, no benefit for a plain blur); only Phase 5 may use it.
- Blur only the wallpaper (plan E): rejected, not a backdrop blur.
- `Modifier.blur` on the bar: would blur its own text.

### Measured (EXP-148, software raster only)
Tint 0.92 ms mean; blur 10.7–15.2 ms mean; idle 0 records / 0 blur passes with layer boundaries (120/120 without). Hence software renderers use Tint. Device and GPU numbers are owed (`BLUR-02`, `BLUR-06`).

### Revisit when
`BLUR-02` shows the slowest phone misses the section 5.4 budget (then that tier stays Tint), or `BLUR-SIGNOFF` asks for vibrancy (Phase 5).

## ADR-404 — Desktop codec factories and GPU-only H.264 (2026-12-13)

### Decision
The owner approved H4 and H5 with GPU-only H.264 encoding. This extends ADR-390. Use webrtc-java 1.0.2 for the
published JVM fork and matching runtime classifiers (ADR-103). Android stays on M125. Reuse the existing ADM
and audio processing configuration. Probe video once per process without opening a microphone or camera.

### Why eligibility is stricter than the original H5 proposal
Verified against the 1.0.2 sources on 2026-12-13. The
[factory builder](https://github.com/devopvoid/webrtc-java/blob/v1.0.2/webrtc-jni/src/main/cpp/src/media/video/codec/DefaultVideoCodecFactories.cpp)
passes its default encoder factory (including OpenH264 on Windows and Linux) to the
[hardware factory](https://github.com/devopvoid/webrtc-java/blob/v1.0.2/webrtc-jni/src/main/cpp/src/media/video/codec/HardwareVideoEncoderFactory.cpp).
That factory constructs a software fallback when its default formats match, even for an available GPU.
A nonempty GPU list could also mean an unrelated codec. Checking RTP stats after encoding starts cannot prevent a
software frame. No field trial, platform assumption or post-start monitor substitutes for a no-fallback contract.

### Enforcement
- The fork advertises VP8 as a sender format. To also offer H.264 it requires a known default list with VP8
  and **no H.264**, plus a common mode 1 Baseline or Constrained Baseline profile in the GPU, sender and decoder
  lists. The same allowlist guards encoder creation, including the SFU path. This limits sending, not remote decoding.
- Desktop HELLO and the built-in coordinator share that result. A host-supplied calling engine does not opt in.
  Mesh legs still need mutual `hwv1`. No token or wire format changed. A failed GPU probe falls back to a
  restricted VP8 sender. The stock 1.0.2 Linux and Windows path stays VP8 because default H.264 is present.
- Set camera MOTION and screen DETAIL at track creation. Apply the existing sender payloads for voice priority,
  camera frame rate and slide resolution. A load adjustment keeps frame-rate priority. BALANCED clears stale
  screen-share priority if a camera update supplies neither preference.

### Revisit
A native distribution that excludes the software H.264 encoder while retaining hardware encode and H.264 decode,
or an upstream strict factory, could make `hwv1` eligible. Repeat CALLHW-09..12 before rollout. Do not substitute
a different native binary under the pinned Maven checksums. See `docs/plans/CALL-HARDWARE-VIDEO.md` §§4–5.

### ADR-355 amendment · Per-chat wallpaper (2026-12-14)

Keep All chats as the default scope and let This chat override it. A reset inherits future changes. Undo restores both opening values and the accent. Use a bounded oldest-first chat_wallpapers map instead of a Room migration or per-chat preference keys. Prune on deletion, use the app default then Graphite on misses and preserve the opaque ADR-403 ground.

### ADR-374 amendment · New theme from a colour (2026-12-14)

Edit the name and seed inside Settings → Appearance → Themes. Preview both light and dark palettes with the existing mini chat and tell the user when the contrast clamp changes either. Save only a validated v1 document through the eight-slot library. Refuse duplicate names and leave existing themes intact. Export and import need no separate format.

### ADR-355 amendment · Local photo wallpaper (2026-12-14)

Choose a photo in either scope. Sample at import, honour orientation, store bounded JPEGs by content hash and keep paths out of preferences. Use 2048 px normally, 1280 px on LOW and a flat average on ULTRA_LOW. Cache the focused crop and apply the dark-only dim during drawing. Delete orphaned images at startup and exclude the directory from backup. Keep the ADR-403 source opaque.

### ADR-376 amendment · Folder icons and desktop side rail (2026-12-14)

Keep five-field folders readable. Append one optional allow-listed icon to custom folders and show it beside the label on both hosts. Settings → Chats → Folders selects the top bar or side rail on desktop. Use the scrollable rail only at expanded width, outside search and archive. Reuse counts, editing, focus and selection across resize.

## ADR-405 · Suggest this look (2026-12-14)

Advertise lk1 on both hosts. Require the capability and mayChat before offering or sending a suggestion. Use a bounded versioned payload in the existing outbox with only a suggestion ID, preset and optional RGB values. Reject malformed data. Never send a photo, path or device detail. Retain the newest offer per chat. Apply writes local overrides once and Keep mine dismisses without changing settings.

Use the authenticated direct family and its delivery receipt. A dedicated frame avoids interpreting user text as control input. The latest advertised capability permits offline queueing in this process. Only a live lk1 session permits sending. Retain one local answer per chat in preferences with the per-chat choices, capped at 200 chats. Revisit when a relay can prove recipient capabilities. See docs/protocol.md for the byte grammar.

## ADR-406 · Battery-saver effects (2026-12-14)

Settings → Performance → Save battery on effects defaults to Off. Read the system saver or latch below 15% until above 20%. An absent battery cannot trigger the threshold. Force reduced motion and suppress wash, glass, blur, palette crossfade and launch effects. This amends the static policy only for UI flags. Never change the tier, codecs, media, calls or transfers.

The default is off. A separate presentation policy consumes a platform snapshot and the previous threshold latch. It never writes a performance mode. Keep charging independent of percentage, so connecting a cable does not toggle the effects. System mode follows the platform flag even on mains. Use the existing Advanced & Power section beside Performance mode. The alternative of changing tiers would also change camera and transfer behaviour and is excluded by Q6.

## ADR-407 · Review 2026-12-17 fixes (2026-12-18)

Branch `fix/review-2026-12-17` addresses the 2026-12-17 multi-module review. These are the decisions in it that later work must preserve:

- **Transfer done-sets carry their chunk size (TP-01).** Schema 25 adds `TransferChunkEntity.chunkSize`; `STEP_24_25` backfills the legacy 64 KiB unit. Resume converts a stored done-set to the current unit through `ChunkUnits` and discards a chunk that only partly covers a new one. Changing the performance profile between attempts must never skip a byte range.
- **Control frames that find no session wait for one (J-01).** `deliverOutgoingControl` queues RESUME/REFUSE per peer and `onPeerSessionUp` flushes them on all three hosts. The retry watchdog reports `SENDER_NOT_CONNECTED`, not a receive failure.
- **A failed directory read is not "not a member" (F-01).** `HubPeerDirectory` answers unknown on a transport or server failure; `HubChatBridge` does not ack a frame it could not classify, and sealing fails closed with `PINS_UNAVAILABLE`.
- **`sfu1` is not advertised (CALL-02).** The relay HELLO no longer names it and `docs/protocol.md` says it is reserved. The SFU client code stays; wiring it (C3), CALL-05 and CALL-08 wait for the owner's ship-or-drop decision.
- **SFU ICE and teardown (CALL-01/03/04/06/07).** The SFU leg takes ICE servers from the hub route even when a peer is on LAN, latches its ICE pool at creation, counts one failure per generation, falls back to mesh when SFU setup fails on an outgoing call, and releases media before a `leave` bounded at 2 s.
- **Light palette (TH-01–TH-03).** Light `accentPrimary` is `pulse600` and light `textLink` is `pulse700`; amber text uses `statusTransfer`. Shipped palettes are asserted against 3:1 (accent) and 4.5:1 (link, amber text). Visual sign-off is pending.
- **Blur needs an explicit HIGH tier (TH-04).** `highTier` defaults to `false` in `FlashTheme` and `FlashChromeGlassPolicy.mode`.
- **Group fan-out dials only for content (ENG-01).** `GroupWireFrame.dialsOnDemand()` excludes receipts, read marks and roster frames, which every session-up re-sends through `reconcileGroupMembership`.
- **Hub posting rights follow the live directory (E2/E3).** Announcement rights and the "my department" lookups come from `MeDto` (refreshed on DIR_SYNC and before posting), with the certificate only as a fallback.
- **Programs are revealed, not run (D7).** Opening a received executable or script on desktop shows it in its folder.
- **Batched offline group delivery (SRV-02).** The relay router checks policy once per group send, hands live members off in parallel and enqueues the rest with `MailboxStore.enqueueAll` in 64-row transactions.
- **Unreadable sealed org-join records are kept for three launches (F-05)** before they are treated as lost, so a transient keystore or vault failure does not discard a pending request.
- **Expired announcements are retired, not deleted (SRV-05).** The purge turns an expired item into a tombstone with a new seq, like retention, so devices that synced it learn it is gone; the delta feed no longer sends a live item past its expiry.
- **Groups are capped at `GroupRosterStatement.MAX_MEMBERS` on every way in (SRV-08).** Direct adds, approved requests and join links refuse the next member with 409, matching creation, so a group never silently loses its offline roster. Groups already above the cap keep working and are still reported as too large.
- **Directory housekeeping and per-request counts (SRV-04, SRV-06, SRV-07).** Tombstone pruning runs in hub housekeeping, not in the sync GET; the unsigned-member count travels with its own sync page; lookup limiters evict the least recently used device instead of clearing every budget.
- **ZWNJ in names (SCH-05).** `HubNames.clean` keeps U+200C only between two letters or marks of the Arabic-script and Indic blocks, where it is spelling; elsewhere, Latin included, it stays an invisible character and is removed. An older hub still strips it, so a name can differ until the hub is updated.
- **A pairing prompt names the peer from verified sources first (SCH-11).** The order is alias, directory, name stored at pairing (`verifiedNameOf`), then the name in the request, then an older live or advertised name. The names after the stored one are the peer's own claims and count only when nothing verified exists. Both coordinators (`FlashPairingCoordinator` and `:app`'s `PairingCoordinator`) follow it (`ERROR-1162`).
- **A rotated hub sealing pin records no identity unless one is given (SCH-06),** instead of claiming the old key's binding.
- **Org-join proofs refuse malformed UTF-16 (SCH-09).** A lone surrogate is refused before verification. The canonical writer itself is unchanged, because stored certificates and delegations are verified through it and must not start failing.
- **Voice-first demotion is three-state (CALL-11).** `VideoSendTuning.demoteForVoice` is true (yield), false (restore the default bitrate priority) or null (a concession-ladder retune leaves it alone).
- **A kick says why (E4).** `HubStatus.kickReason` carries the hub's reason; the status line names a restart, a department change or a re-enrolment, and never claims a sign-in elsewhere.
- **Desktop settings are written off the UI thread (D9, D10),** newest value only, and flushed on shutdown; the write itself is atomic with a `.bak` copy (D8).
- **Deferred to the owner:** release version (X-01), v2.4.0 ADR-381–384 reconciliation, C3 ship-or-drop with CALL-05/CALL-08, the inspectable-mode audit preview (SRV-09), announcement-list audit removal (L7), light-palette visual sign-off, the MSG-01 hold policy, the navigation motion timing (TH-07) and CSRF reuse across tabs (L8, needs a master migration or a scheme change). Deferred pending measurement or a device check: DISC-01 (ERROR-1132 behaviour), ENG-05, L2, SRV-03 pagination, TP-04/TP-05/L6 (migrations), CALL-12 (desktop visual).

Alternatives considered: replaying the whole done-set after a profile change (rejected: wasted bytes and still unsafe for partial chunks); keeping `sfu1` advertised behind a flag (rejected: peers would choose a route no host can use); a durable queue for group roster frames (rejected: session-up reconciliation already converges).

## ADR-381 — Host-chosen PTT recipients (opt-in)

**Accepted and implemented 2026-12-02 on `feature/sigtrack-host-hooks` (from v2.3.2).** `FlashEngine.setPttTargets(provider)` lets a host limit who hears a push-to-talk transmission, for example to the members of one team. The provider is read on every transmission, so the host's live roster applies without re-attaching PTT. The engine still sends only to trusted, connected peers; the host set can narrow that, never widen it. A null provider (the default) keeps today's behaviour: every trusted, connected peer.

The filter sits in the facade's member snapshot (Android `Flash.create` and desktop), so `PttSessionEngine` and the wire are unchanged. Alternatives: a per-call recipient list on `PttSessionEngine.start` would change a stable API and every caller; a "PTT group" wire concept would need both sides upgraded. Neither was needed for the SigTrack case.

## ADR-382 — Host trust policy: automatic trust for proven, host-approved keys (opt-in)

**Accepted and implemented 2026-12-02.** `FlashConfig.trustPolicy: FlashTrustPolicy?` lets a host that already knows its users (a signed-in team roster) trust their devices without the pairing code. On each session the engine passes the policy the peer's device id and the SHA-256 fingerprint of the key the peer proved in the TLS handshake (`peerPublicKeyEncoded`, the same uppercase-hex form as the stored pin). If the policy says yes, the engine pins that key first, checks the pin stuck, and only then trusts and marks the peer verified (`pairVerifiedColleague`).

Rules, all enforced in `TrustPolicyGate` and covered by `TrustPolicyGateTest`:
- A user's revoke wins: a revoked peer is never auto-trusted (no tombstone is cleared).
- A peer whose stored pin differs from the presented key is never auto-trusted (no silent key change).
- A peer trusted by manual pairing is never taken back by the policy.
- Trust the policy granted is recorded in a separate ledger (`flash_trust_policy` prefs on Android, `trust-policy.properties` on desktop). When the policy later says no (`reevaluateTrust()` or the next session), only those peers lose trust. The removal uses `revokeTrust` + `clearRevocation`, so no tombstone is left and no `PairRevoke` is sent: the peer is trusted again if it rejoins the team.
- A policy that throws counts as no. No key, no trust.

Null (default) keeps pairing-only trust. Policy-trusted peers have no pairing session key, so their traffic relies on the pinned TLS session (as before for any TOFU-pinned peer without a key).

## ADR-383 — Host app-data messages over Flash sessions (opt-in, `ad1`)

**Accepted and implemented 2026-12-02.** `FlashConfig.enableAppData` exposes `FlashEngine.appData` (`FlashAppData`): a host can send small typed messages (type `[a-z0-9._-]{1,32}`, payload up to 192 KiB) to trusted peers and collect inbound ones as a `SharedFlow`. Frames are `FLASH_APPD` text frames on the existing session, sealed in `FLASH_SEC` when a pairing session key exists, otherwise carried by the pinned TLS session. The inbound router offers them to the host only after `FLASH_SEC` decryption; a plaintext app-data frame from a keyed peer is dropped as a downgrade, matching chat.

Compatibility: an engine with the feature on advertises the `ad1` HELLO capability, and `send` refuses peers without it. A v2.3.2 peer ignores unknown text frames without closing the session, so nothing breaks either way; the capability check just avoids silent loss. `PROTOCOL_VERSION` is unchanged. There is no outbox, retry or receipt: a host that needs store-and-forward keeps its own queue (SigTrack already has Firestore for that). Off by default: no capability, no handler, behaviour as before.

## ADR-384 — Per-identity storage namespaces and an alias-pinned TLS key

**Accepted and implemented 2026-12-02.** `FlashConfig.identityNamespace: String?` gives a host one Flash identity per signed-in user. Null (default) keeps every storage name exactly as before, so existing installs keep their device id and pairings. A value maps every per-identity name to `<name>_<first 16 hex of SHA-256(namespace)>`: identity prefs and keystore alias, trust and enterprise prefs, the database passphrase prefs and keystore alias, the database file (`flash_<hash>.db`), settings, Hub revocations and the trust-policy ledger. Desktop uses `<stateDir>/identities/<hash>`. The raw namespace (often a user id) is never written to a file name. One engine per namespace may be open; a second `create` is refused. The keystore seal key for trust secrets is shared because it holds no identity; received files are not namespaced.

`Flash.deleteIdentity(context, namespace)` / `FlashDesktop.deleteIdentity(namespace)` remove a namespace's storage. They refuse a blank value (the default identity cannot be deleted this way) and refuse while that namespace's engine is open.

TLS now offers only the engine's identity key through `AliasPinnedKeyManager` (always on, not only with a namespace). `KeyManagerFactory.init(AndroidKeyStore)` handed TLS every key in the app's keystore, so a host's own EC key, or a second identity, could be presented and then pinned by the peer (ERROR-1156). The identity key and its certificate chain are read once from the keystore when TLS is built. Storage constructors gained optional name parameters (`KeystoreFlashCrypto`, `KeystorePassphraseProvider`, `AndroidPreferencesEnterpriseTrustStore`, a named `FlashDatabaseOpener.openEncrypted` overload) with `@JvmOverloads` defaults that keep the old signatures.

## ADR-408 - Meshtastic LoRa mesh radios as a second radio kind in `:core:radio` (PROPOSED, 2026-12-11)

_Written as ADR-401 on `feature/telegram-audit-p1w2-p2`; renumbered on 2026-12-28 because ADR-401 is the master service._

### Decision
1. Flash becomes a **Meshtastic client**:
   - over BLE GATT on Android, and USB serial on desktop;
   - the radio keeps its stock firmware;
   - first device: Seeed SenseCAP MeshTracker X1.
2. The code lives in **`:core:radio`** under `radio/meshtastic/`, next to the KISS driver. It reuses:
   - find, pair and connect (Plan R section 6);
   - remembered radios and the authorisation gate;
   - service policy and the outbox port (ADR-201/213/227);
   - the Mode 4 position state.

   New parts: a message-based `PacketLink` beside `ByteLink`, a protobuf codec, a `MeshRadio` engine, provisioning and voice segmenting.
3. **Native Meshtastic formats** are used for position, text, SOS alerts (bell character) and telemetry, so radio-only units, relays, stations and the Meshtastic app understand them. Flash-only data (structured SOS with acknowledgement, voice messages) uses one **private port**.
4. **The host provisions the radio** with a `MeshRadioProfile` (region, preset, frequency slot, channels and keys, role, position interval, owner name, BLE PIN, alerts) through local admin messages:
   - a pure `diff` plus apply and verify;
   - drift is re-applied on connect;
   - keys go only through the host's secret store (ADR-190) and are never logged.
5. **Priority order on air:** SOS, then acknowledgements, then positions, then text, then voice. Voice obeys the ADR-173 amendment of 2026-12-11.
6. **Status:** design only. Phases L0..L6 are in `docs/plans/MESHTASTIC-LORA-PLAN.md`. No code until:
   - OD-L1 (codec licence) is answered;
   - a build machine is available (the owner's PC is at 4 GB RAM).

### Context
SigTrack (the first host) will use these radios at sea: fishermen, relay masts, shore stations, and navy and land monitors who must see positions and SOS. Not every fisherman will carry a phone. The owner wants SigTrack to configure the radios, carry PTT and SOS, and wants the radio code in Flash so SigTrack pulls it as a library.

Meshtastic's `.proto` files are GPL-3.0, and Flash is Apache-2.0. The Meshtastic Android app's AIDL service is deprecated, so binding to that app is not a viable route.

### Alternatives considered
- **Bind to the Meshtastic Android app (AIDL):** deprecated upstream, needs two apps, and limits control.
- **Meshtastic app plus an MQTT bridge only:** members would need two apps, and SigTrack would see the mesh only through a server.
- **Custom firmware:** a maintenance burden, and it loses interoperability with stock radios.
- **Put it in SigTrack only:** the owner wants Flash to own radio code (as with the KISS gateway), and Flash's desktop host can serve as a station.
- **Code generated from GPL `.proto` files, or a separate GPL module:** both kept open as OD-L1. A hand-written minimal codec is recommended, after legal advice.

### Revisit when
- Phase L0's sea test shows the channel cannot carry the planned position load.
- The X1 cannot do something the plan assumes (BLE PIN behaviour, button SOS).
- OD-L1 is answered differently.

## ADR-409 · Settings is a short list of pages (2026-12-28)

**Decision.** Settings opens on a short list of nine pages (Chats, Notifications, Calls, Transfers and storage, Nearby and connections, Privacy and security, Company hub, Appearance, Help and about). Five long items have a page of their own below those. From 840 dp the list stays beside the open page. The owner approved the drawing on 2026-12-28. The layout is described in `docs/ui/settings-page.md`; every setting, its store and its reader are in `docs/ui/settings-map.md`.

**Later work must preserve:**

- **One list of settings.** `FlashSettingId` names each setting, its page and its search words. `FlashSettingsPagesTest` fails when a setting is lost, unreachable or calls the wrong action.
- **Stored keys and values did not change.** Plainer names are only on screen, and search still finds the old names.
- **Notification kinds are switches in the app, on both hosts.** Everything starts on. The background service, ongoing calls, push-to-talk, screen sharing and the radio are never silenced by them.
- **Hidden means hidden.** Automatic changes to Eco (screen off, a call, a hidden window) never make a hidden device visible (`callQuietMode`, `ERROR-1165`).
- **Visibility and search effort share one stored value, with the last visible mode beside it** (updated the same day, `ERROR-1169`). Hidden is always written as `GHOST`, so an older version stays hidden. The switch, the tile and the tray box change visibility only.
- **A muted chat does not alert** for messages and files on either host; calls and requests to join a group do (`ERROR-1172`). The repository decides this, not each app.
- **Reset** returns every preference to the default of that host, the notification switches included. It never touches names, files, trusted devices, imported themes or the organisation.

**Alternatives.** Keep one page and close its sections: still long, and important switches stay buried. Tabs: nine do not fit a phone. Only link to Android's own notification settings: desktop has none, and message text cannot be hidden there.

**Clean room.** Telegram's settings were studied for ideas only (short index, values on rows, search that opens the right page). No code, assets, icons or text were used (ADR-003).

**Revisit when** a hidden device should also search less, which needs the two to be separate in `DiscoveryModePolicy` and `ConnectionModePolicy`.

## ADR-410 · Test tools: property tests, Flow tests, coverage and mutation testing (ACCEPTED, 2026-12-30)

**Status.** Proposed on 2026-12-28 after a trial in four modules. The owner accepted all four for the whole project on 2026-12-30 (T-1 in `docs/plans/TESTING-INFRASTRUCTURE-PLAN.md`).

**Decision.**

| Tool | Version | Used for | First used in |
|---|---|---|---|
| Kotest `kotest-property` | 6.0.5 | Generated inputs that shrink to the smallest failing one. The Kotest runner and assertions are not used. | `:core:hub-protocol` |
| Turbine | 1.2.1 | Waiting for Flow emissions one by one, in virtual time. New or rewritten Flow tests only. | `:core:enterprise` |
| Kover | 0.9.11 | Coverage, on JVM and Android host tests. Applied only when `-Pcoverage` is given, to every module with tests, from the root `build.gradle.kts`. | `:core:transfer`, `:server:identity` |
| PIT (`info.solidsoft.pitest` 1.19.0, engine 1.22.1) | | Mutation testing of plain JVM server modules. Run by hand, never part of `test`. | `:server:identity` |

**Checked.** Published versions and release notes on Maven Central, the Gradle Plugin Portal and GitHub, 2026-12-28. kotest-property 6.0.5 is the last release built against Kotlin 2.2.0; 6.0.6 and later ask for a standard library newer than this build's 2.2.10. The build still resolves 2.2.10. Kover supports AGP 9 since 0.9.4 and host tests of the multiplatform Android library since 0.9.3.

**Cost.** 122 new checksums for 65 components, none changed or removed. kotest-property brings the Kotest framework engine, mordant and JNA to the test classpath; Kover and PIT bring report writers to the build classpath. None is on a shipped classpath. Kotest, Turbine, Kover and PIT are Apache-2.0.

**Not adopted.** MockK (the code uses fakes on purpose), Testcontainers (embedded PostgreSQL covers it), Espresso (needs a phone), JUnit 5 (would touch every test for no gain here). jqwik and JaCoCo were the alternatives for property tests and coverage; both know less about Kotlin multiplatform.

**Limits.** PIT sees only the tests of its own module: `DelegationManager` is tested in `:server` and shows as uncovered. Kotlin's compiler-made null checks are excluded from mutation because they are not our code.

**How far each one goes.** Coverage covers every module now. Property and Flow tests come with the tests that need them, module by module; existing tests are not rewritten for them. PIT is added to a server module when its rules are being closed (stage 8).

**Revisit when** Kotlin moves past 2.2.10.

## ADR-411 · Desktop opens the system's own file windows (2026-12-31)

**Decision.** Choosing files, folders and save places on desktop goes through one seam, `FlashFileDialogs` (`:ui:platform-shims`, given to the screens as `LocalFlashFileDialogs`). `:desktop` installs the system's own window:

| System | Window | How |
|---|---|---|
| Linux | The desktop's own (KDE, GNOME and others) | XDG Desktop Portal over D-Bus, `PortalFileDialogs` |
| Windows | The Explorer window | `IFileOpenDialog` / `IFileSaveDialog` over JNA, `WindowsFileDialogs` |
| Others, or when the system offers none | Java's `JFileChooser`, as before | `FlashSwingFileDialogs` |

It covers attachments, sending from Nearby, the profile and wallpaper photo, importing and exporting a theme, and the folder for received files.

**Why.** The owner found the old windows out of place on both systems (2026-12-31). Phase 19 chose `JFileChooser` because `java.awt.FileDialog` ignores the file type filter on Windows. That reason still holds against `FileDialog`; both windows chosen here do filter. No dependency was added: D-Bus and JNA were already in `:desktop`.

**Later work must preserve:**

- **Settle who the files are for before the window opens.** On Linux Flash stays usable behind it, so the open chat can change. Reading "the current chat" when the answer arrives would send a file to the wrong person.
- **A cancelled window never opens a second one.** Only a system window that could not be opened at all falls back to Java's.
- **A library user of `:ui:chat` who installs nothing gets Java's window**, so the published modules need nothing new.
- **Portal patterns are case-sensitive.** `.JPG` from a camera must match `jpg`.

**Alternatives.** FileKit: still needs a newer Kotlin (see D7b in `docs/migration/DECISIONS.md`). Calling `kdialog` or `zenity`: not installed everywhere, and names with line breaks do not survive. LWJGL's native file dialogs: a new native library for each system.

**Revisit when** Kotlin moves past 2.2.10, for FileKit, or when macOS becomes a target.
