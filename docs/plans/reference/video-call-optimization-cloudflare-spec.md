# Video Calling Optimization & Cloudflare Integration

**Engineering specification and coding-agent implementation prompt**  
**Version:** 1.0 | **Reference date:** 7 December 2026  
**Scope:** Existing offline-first messaging app, LAN video/voice mesh (maximum four participants), optional internet messaging, Android/Kotlin/Jetpack Compose assumed pending repository inspection.

## 1. Mission and non-negotiable requirements

Improve CPU, GPU, RAM, battery, thermal behavior and call reliability of the existing implementation; add optional internet video/voice calls without routing media through the existing low-powered messaging server. Preserve offline LAN operation, the current app UI and user identity, messaging, permissions and call behavior. Do not rewrite working subsystems merely to adopt a different library. Use measured results, not claimed percentage savings.

- LAN calls must work without internet, DNS, external STUN/TURN, cloud credentials or cloud authentication. Respect the existing local trust mechanism.
- Preserve the four-person limit by default for local and online calls until a deliberate product change. Enforce admission atomically, not only in the UI.
- Existing messaging backend handles identity, invitation signaling, call state, access authorization and small control-plane requests. No raw frames, RTP, media proxying, video mixing, recording or transcoding on that server.
- Cloudflare handles online media forwarding; cloud usage must be opt-in or consistent with the existing explicit online-mode setting. Do not silently send local media to the cloud.
- Retain direct local calls as a fallback where mutually reachable and authorized; never present unavailable cloud service as successful connection.
- No hardcoded cloud credentials, unbounded frame queues, raw video in Compose state, or unverified automatic reconnection loops.
- Do not remove encryption, echo cancellation or access controls to gain performance. Do not claim end-to-end encryption without verification.
- Implement incrementally behind feature flags; provide tests, profiling data, migration and rollback notes.

**Important limitation:** The repository, media library, current codecs, profiles, memory measurements and backend language were not inspected. This is a design and implementation brief, not a diagnosis or a benchmark result. First establish whether the current implementation uses native WebRTC, custom MediaCodec/RTP, or some other stack. All illustrative interfaces and thresholds must be adapted to the actual versions and architecture.

## 2. Architecture decision and expected benefits

| Four-person call, per endpoint | Mesh | SFU (single layer) | MCU (composite) |
|---|---:|---:|---:|
| Outgoing logical video streams | 3 | 1 | 1 |
| Incoming remote video streams | 3 | 3 | 1 |
| Potential encoder instances | 1–3, implementation-dependent | 1, unless extra layers/codecs | 1 |
| Potential remote decoder instances | 3 | 3, fewer if unsubscribed | 1 |
| Server media processing | None | Packet routing | Decode, mix, encode |
| Client workload | Potentially high | Lower upload and duplicate encoding | Potentially lowest decoding load |
| Offline availability | Yes | Only with a reachable local SFU | Only with a reachable local MCU |

Mesh has N(N−1)/2 peer connections and N(N−1) directional streams when everyone transmits to everyone. Four participants produce six peer connections and twelve directional streams. SFU removes the requirement to upload a separate copy to each remote peer, but normally does not transcode. An endpoint still encodes its own camera and decodes each subscribed stream. Simulcast can introduce extra encoder instances. MCU reduces remote decoder count by composing a single video, but adds server processing, latency, layout limitations, privacy implications and costs. Cloudflare Realtime SFU is **not** a live MCU; neither TURN nor a recording export offloads normal camera encoding. Do not assume Zoom uses a particular topology or that integrating its SDK guarantees lower CPU.

```mermaid
flowchart TD
  A[Existing application / call UI] --> R[CallRouter]
  R -->|LAN-only or preferred local| L[Local mesh media engine]
  R -->|Online mode with permission| C[Cloudflare SFU media engine]
  R -. optional online 1:1 experiment .-> P[WebRTC P2P + Cloudflare STUN/TURN]
  C <-->|Direct WebRTC media| S[Cloudflare media edge]
  P <-->|Direct or relay| T[Remote device / TURN]
  C <-->|Authorized HTTPS + call signaling| B[Existing messaging backend]
  B <-->|Authenticated control API only| S
  L <-->|LAN discovery, signaling, media| D[Local peers]
```

### Recommended deployment

1. Optimize existing LAN engine first or in parallel with a minimal online proof of concept.
2. If already using native WebRTC, reuse capture/render infrastructure and implement a Cloudflare Realtime SFU adapter; use managed RealtimeKit as an alternative if speed of delivery and SDK support outweigh integration and participant-minute pricing.
3. If custom media transport, Cloudflare SFU cannot accept arbitrary UDP/TCP video packets. Add a standards-compliant WebRTC online adapter or use RealtimeKit; keep existing LAN protocol intact. Avoid writing an entire WebRTC stack from scratch.
4. Optional online direct 1:1 with TURN fallback after SFU works; do not require both approaches in the first release. TURN does not reduce mesh encoding work.
5. Optional local SFU on a separate capable LAN machine if a deployment has one; do not depend on this or a cloud service for offline calls. Optional real MCU evaluation only if measured receive/decode load remains unacceptable.

## 3. Phase zero: repository audit and baseline

Coding agent must inspect and document these before modifying production media code:

- Module paths, Gradle dependencies, WebRTC artifact/version/ABI, native C/C++ code, Camera2/CameraX/MediaCodec use, codec factories and signaling protocol.
- Exact call graph from camera/microphone to encoder, packetizer, peer connection, decoder, renderer, and the resource ownership/lifecycle graph.
- Number of PeerConnectionFactory, PeerConnection, audio device module, camera capturer, SurfaceTextureHelper, VideoSource, VideoTrack, audio source, EGL contexts, MediaCodec encoder/decoder, renderer, coroutine scopes, threads and buffers per call/peer.
- Whether each sender creates its own encoder or shares encoded output, whether capture is duplicated, actual codec implementation and fallback reasons. Sharing a VideoTrack or factory alone does not prove shared encoders.
- Codec/resolution/FPS/bitrate configuration, negotiated profiles, keyframe frequency, software color conversion, CPU↔GPU copies, bitmap use, native buffers, queue lengths, packet transport, frame drops, UI recomposition, logs, retries, packet loss and audio behavior.
- Resource acquisition/disposal on accept, reject, timeout, camera toggle, peer departure, rotation, background, network switch, reconnect and failed setup. Check native/JNI references, thread lifetimes, audio focus, foreground services.
- Existing local and online identity/trust, invitation format, backend auth, networking, security, call history and current tests. Do not assume cloud token model.
- Capture baseline on a physical lower-end Android phone and a faster phone (e.g. Infinix Hot 50 and Galaxy S20+ if available). Record Android version, SoC, negotiated codec, screen brightness, battery state, ambient conditions, network and build variant.

Output `docs/media-baseline.md` with a diagram, findings supported by code paths and measurements, known unknowns, and prioritized changes. Use the same repeatable scenario for each before/after comparison.

## 4. Client optimization inventory (implement in priority order)

### P0 — Capture and hardware codec pipeline

- Create one camera capture session/source per active local camera, share raw texture/track with senders and local preview; keep a single microphone capture/audio-processing path. Avoid a new capturer per recipient. Use one call-scoped media factory where supported and one compatible shared EGL root context, with correctly owned per-surface resources. Never assume one global factory works across incompatible SDKs.
- Prefer hardware encode/decode via Android MediaCodec. For native WebRTC, verify hardware-capable encoder/decoder factories and actual selected implementations from logs/stats; do not create a second manual encoder in front of a WebRTC encoder. For custom transport, prefer hardware codecs and use input/output surfaces where appropriate.
- Query `MediaCodecList`/`MediaCodecInfo` for MIME, encoder/decoder, size/rate, profile/level, color formats, hardware/software flags (API 29+), performance points and reported max instances. Advertised capacity is not a guarantee; test concurrent instances and resource exhaustion on real devices. Cache capabilities, not active codec handles. On older API versions use conservative detection and measurement.
- H.264 hardware-first for broad compatibility if supported and negotiated; VP8 fallback where efficient; consider VP9, AV1 or H.265 only if supported across endpoints, provider, profile and device hardware. Prefer hardware H.264 to an expensive software codec. Do not force codec/profile combinations not present in SDP. Record actual implementation and fallback reason.
- Hardware encoder initialization failure: try compatible hardware profile/lower resolution, then a bounded software fallback at lower quality; if still failing, preserve audio and notify user. Avoid retry storms and repeated resource exhaustion.
- Keep video in native texture/surface path: Camera2/SurfaceTexture -> native texture/EGL -> encoder input surface -> encoded RTP; decoder output surface -> renderer. Minimize copies; do not promise literal zero-copy across every vendor driver. Avoid `Bitmap`, JPEG conversion, Base64, per-frame byte array allocations, CPU RGBA conversion and `glReadPixels` in normal calls. Preserve timestamps, rotation, aspect ratio and synchronization.
- For custom MediaCodec use low-latency settings when supported, avoid long lookahead/B-frames when configurable, consider sustainable keyframe interval (e.g. 1–3 s starting point), and test bitrate mode. Use WebRTC's native negotiation and keyframe feedback instead of overriding internals blindly. Use actual encoder output formats and handle parameter sets and resolution changes correctly.
- Capture only required pixels and FPS; avoid capturing 1080p and scaling every frame if 360p suffices. Preview must use existing capture rather than another camera session. Turn camera off when muted; stop capture and encoding if contract permits rather than merely drawing a black tile while expensive processing continues.

### P0 — Mesh send optimization: encode once where feasible

- Baseline actual encoder count for 2/3/4 participants. For four-person calls, three independent senders may encode three times; one common encode can eliminate two of three encoding operations, not two thirds of total CPU.
- For custom transport, a shared encoder can fan out immutable, reference-counted encoded frames/access units. Negotiate common codec/profile/resolution first; preserve per-peer packetization, independent sequence numbers/timestamps where required, congestion control, retransmission and encryption/authentication; drop for a slow peer without blocking others; synchronize new subscribers at keyframes and parameter sets. Use secure per-peer media keys where required. Never share ciphertext across incompatible security contexts.
- For standard native WebRTC, sharing a raw track typically still leaves separate encoding pipelines per PeerConnection. Do not assume sharing factory or track is sufficient; avoid injecting encoded frames through unsupported APIs. Consider a tested native adapter only if profiling justifies its maintenance. Alternative: local quality reduction, or a reachable optional SFU. A shared encode trades independent per-peer bitrate adaptation for lower compute; consider a small number of shared layers only when worth it.
- If sharing cannot be done safely, cap encoder instances/quality, preserve current protocol and document the tradeoff. Never break peer interoperability to claim a performance win.

### P0 — Receive-side decoding and rendering

- Limit decoded streams to visible/pinned participants; use one decoder per required remote video, not per renderer. Do not instantiate decoding resources for participants whose camera is off or whose video is not requested. Keep remote audio active.
- In cloud SFU use supported subscription controls to stop forwarding hidden tracks (or request suitable layers); disabling a UI tile alone does not necessarily stop decoding or bandwidth. In LAN negotiate video pause/resume with sender if supported. Debounce visibility changes; avoid reinitializing codecs each time a tile briefly leaves view.
- Use active-speaker/pinned video at higher resolution and thumbnails at low resolution (180p/240p). In balanced four-person grid, request similar moderate quality. Avoid decoding a 1080p stream to display a 100px tile. If the SFU/provider cannot request layers, use subscription pause and sender quality policy; do not invent an API.
- Use native surface rendering (`SurfaceViewRenderer` or SDK equivalent) hosted by Compose `AndroidView` if native WebRTC, with stable ownership and lifecycle. Avoid unnecessary EGL contexts, overlapping expensive UI layers, offscreen renders, repeated view recreation and CPU texture readback. Prefer GPU texture transforms for rotation/scaling; benchmark SurfaceView vs TextureView tradeoffs on devices, especially animations/overlays.
- Preview FPS may be lower than transmission FPS in battery saver; avoid drawing hidden/offscreen surfaces. When app backgrounded, stop or suspend video when platform policy and call UX allow; preserve audio where permitted and restore explicitly.
- Effects such as background blur, segmentation, beautification, live filters and recording are optional and off by default on low-end devices; use hardware-backed paths only if benchmarked. No simultaneous duplicate local renders for PiP and full-screen unless required.

### P0 — RAM, allocations and lifecycle

- Bound all frame queues by count and age (start with 1–3 raw frames in live processing where practical); use newest-frame policy before encoding. Never arbitrarily discard reference-dependent encoded frames; use codec/RTP-aware dropping and request keyframe/resync where necessary. Audio queues require latency-aware behavior and jitter handling, not blind latest-only dropping.
- Separate camera, audio, media and control work; do not allow a slow network peer to block camera or other peers. Use structured concurrency, bounded channels, supervised jobs, per-peer backpressure, reusable buffers and pooled allocations only where ownership is provably safe. Do not introduce unbounded executor queues or per-frame coroutines.
- Avoid per-frame allocation, conversion, object wrappers, JSON, logging and synchronized global locks on the hot path. Reuse fixed-size buffers where safe; retain/release ref-counted native frames correctly on every path including cancellation and drop. Do not reuse a buffer while any async consumer still holds it.
- Audit Camera2 Image/ImageReader closure, SurfaceTextureHelper, VideoFrame, MediaCodec buffers, decoder surfaces, renderer disposal, native tracks/sources, data channels, PeerConnection and factory, audio modules, EGL resources, listeners and coroutines. Release in dependency-aware order: stop inputs, prevent new work, detach sinks, close peers/tracks and stop codecs, release surfaces/context/factories only once children are done. Follow SDK-specific ownership rules rather than double-disposing shared objects.
- Call termination must be idempotent, time-bounded, safe during partial initialization, and invoked on all exit paths. Do not retain Activity/context/views in singleton engine. Use application context where appropriate. Use heap/native/graphics profiling; Java heap alone misses codec and graphics allocations.
- Do not enable `largeHeap`, force GC periodically or globally increase buffer sizes as fixes. Lazy initialize online SDK only when needed, and release when no active calls; do not keep two complete media engines active during normal operation.

### P1 — Audio, network, power and scheduling

- Prefer native Opus mono voice, starting target 16–32 kbps, 20 ms packets where supported, DTX and in-band FEC according to network quality and stack support. Avoid unnecessary stereo and repeated resampling. Maintain acoustic echo cancellation, noise suppression, gain control, A/V sync and safe audio routing. Use one compatible audio processing path, not simultaneous OS and app effects that fight each other. Test Bluetooth headsets, speaker, earpiece and interruptions.
- Prioritize audio/control over video; reduce video before audio in congestion. For WebRTC use built-in congestion control, pacing, RTCP, NACK/PLI, jitter buffering and DTLS-SRTP. Avoid competing custom bitrate controllers that repeatedly override WebRTC adaptation. Custom transport must preserve authentication, encryption, pacing, loss recovery and MTU-safe packetization; do not reimplement insecure crypto or reliability blindly. Avoid large reliable queues for stale video and head-of-line blocking.
- Batch low-priority telemetry and signaling; avoid per-packet Kotlin/Java crossings if native engine can handle them. No spin loops; use callbacks, blocking waits or structured asynchronous scheduling. Do not set all threads to high priority. Profile contention, CPU wakeups, GC pauses, allocation churn and frame times before tuning.
- Use thermal status (API 29+), power-save mode, device performance history, battery state and codec timing. Severe thermal status: reduce effects, video layers/subscriptions, FPS and resolution; critical status: offer audio-only. Respect Android background camera/mic restrictions, foreground service types and runtime permissions on target SDK. Use Core-Telecom where appropriate, audio focus, PiP, wake locks only for justified call lifetimes; release on termination.
- Prefer hardware-accelerated operations without assuming all GPU work is cheap; GPU shaders, memory traffic and video hardware blocks are distinct. Measure system-wide codec/driver load in addition to process CPU. Keep the screen brightness constant for benchmarks.

### P1 — Compose UI and app integration

- Keep video buffers outside Compose state, ViewModel StateFlow and navigation arguments. Use SDK/native surfaces; Compose renders control/status only. Stable participant IDs and keyed tiles; retain renderer across recomposition, avoid releasing and creating on ordinary state changes.
- Separate fast stats from UI state; aggregate UI updates at ~1 Hz or only on meaningful changes. Use immutable/stable UI models, narrow state reads, derivedStateOf where it prevents unnecessary recomposition, lifecycle-aware collection, and DisposableEffect for ownership boundaries. Avoid expensive operations during composition.
- Keep transitions lightweight around video surfaces; no animation on every frame, avoid full-screen blur/shadows/overdraw on weak devices. Profile frame jank and rendering pipeline before adding fancy effects. Never block main thread on negotiation or codec operations. Test rotations, PiP, background/foreground, navigation away and return without duplicate renderers or unexpected camera/mic use.

## 5. Adaptive quality controller

Suggested starting profiles (16:9 approximate, camera video only, not a promise of visual quality):

| Profile | Resolution | FPS | Video bitrate kbps |
|---|---|---:|---:|
| Audio only | none | 0 | 0 |
| Minimal | 320×180 | 10 | 80–150 |
| Low data | 426×240 | 15 | 150–250 |
| Battery saver | 640×360 | 15 | 250–400 |
| Balanced group | 640×360 | 24 | 350–600 |
| Standard | 854×480 | 24 | 400–800 |
| HD | 1280×720 | 30 | 800–1500 |
| Optional full HD | 1920×1080 | 30 | 1500–3000 |

Default low-end four-person call: 360p/15–24 fps and 250–600 kbps per outgoing video, hardware codec. Start higher for capable 1:1 devices only when sustained performance allows. Prefer larger active speaker and low-resolution thumbnails if supported. Full HD is opt-in and must be tested. Screen share is separate (text clarity may favor resolution over FPS); do not apply camera assumptions unchanged.

Controller inputs: selected codec/implementation, encoder/decoder count, delta encode/decode time, capture/encode/render FPS, dropped frames, queue age/depth, bitrate estimate, RTT, loss, jitter, selected ICE path, app visibility, tile sizes, thermal status, battery saver and user cap. Native WebRTC stats availability varies by version; missing values are unknown, not zero.

Proposed hysteresis: sample every 2 s, maintain rolling 10–20 s window; downgrade after 2–3 sustained bad samples, immediately on severe thermal/resource failure; wait 20–30 s of stability before upgrading one step. Start thresholds (tune with profiling): average encode time >70% of frame interval, sustained FPS <80% of target, loss >5%, RTT >300 ms, or growing queue age; never interpret one sample as root cause. Network congestion should generally be handled by the native congestion controller, with this policy setting sustainable resolution/FPS/subscription caps. Reduce effects and hidden subscriptions first; reduce FPS/resolution for CPU pressure; cap bitrate and let congestion controller adapt for network pressure. Thermal recovery must be gradual. Provide user overrides (Auto, Data saver, Audio only, HD cap) without overriding safety/thermal restrictions.

Pseudocode (not production SDK syntax):

```kotlin
interface CallMediaEngine {
    suspend fun start(context: CallContext)
    suspend fun setMicEnabled(enabled: Boolean)
    suspend fun setCameraEnabled(enabled: Boolean)
    suspend fun setQuality(profile: QualityProfile)
    suspend fun updateVisibleParticipants(ids: Set<String>)
    suspend fun stop()
    val events: kotlinx.coroutines.flow.Flow<MediaEvent>
}
// Existing LAN adapter, Cloudflare SFU adapter or RealtimeKit adapter implement this.
// Scope ownership and cancellation to a CallSession, not an Activity.
```

```text
onStatsWindow(stats):
  if criticalThermal or repeatedCodecFailure:
      audioOnly(); return
  if severeThermal or sustainedComputeOverload:
      disableOptionalEffects(); pauseHiddenVideos(); lowerQualityStep(); return
  if sustainedNetworkPressure:
      lowerNetworkQualityCap(); return
  if stableForUpgradeWindow and cooldownExpired:
      raiseOneStepWithinDeviceAndUserCaps()
```

## 6. Cloudflare product selection and setup

Verified documentation as of the reference date (links in section 14):

| Product | Role | Pricing model | Good fit |
|---|---|---|---|
| Realtime SFU | Low-level WebRTC forwarding; app implements rooms and auth | Shared SFU/TURN 1,000 GB monthly included; $0.05/GB egress above | Existing WebRTC + custom UI/signaling |
| Realtime TURN | Relay when direct connectivity fails | Same shared allowance and rate; STUN free | Online P2P fallback, or SFU connectivity |
| RealtimeKit | Managed meeting abstraction, Android Core SDK, participant tokens | A/V 10,000 participant min/month included; then $0.002/min; audio-only 10,000 included then $0.0005/min | Faster SDK integration, custom UI via Core SDK |

RealtimeKit minutes are separate from raw SFU/TURN bandwidth billing. Audio-only pricing depends on the participant preset's meeting type, not simply switching off a camera. Exports/recordings, AI, Workers and other services can have separate charges. Verify account settings, billing period, service availability and current pricing before enabling paid usage. Cloudflare does not provide arbitrary live composite MCU via the documented SFU interface.

### Dashboard provisioning

1. Create/sign in to Cloudflare account; open Realtime products in dashboard. Create SFU app (separate dev/staging/prod if practical), save app ID and app secret in backend environment/secret manager. Create TURN key if needed; save key ID and key secret separately. For RealtimeKit alternative, create app and restricted backend API token, participant presets and permissions.
2. Prefer existing backend as lightweight API proxy; optionally Cloudflare Worker for short control requests if desired, but not required. Stateful room membership remains authoritative in existing backend/database, or a designed Durable Object if explicitly selected. Never use ordinary HTTP proxy or Cloudflare Tunnel as an RTP/TURN replacement.
3. Separate environment configs, e.g. `CF_SFU_APP_ID`, `CF_SFU_APP_SECRET`, `CF_TURN_KEY_ID`, `CF_TURN_KEY_API_TOKEN`, `CF_ACCOUNT_ID`, `CF_REALTIMEKIT_APP_ID`, `CF_REALTIMEKIT_API_TOKEN`. Only relevant credentials are necessary per implementation. Never embed secrets in Android APK, Gradle BuildConfig, git, logs, URLs or push payloads.
4. Configure limits, test credentials with one test room, record API errors, set cost tracking and app-level admission controls. Enable feature only after LAN regression and internet tests pass.

## 7. Raw Cloudflare Realtime SFU integration (recommended with WebRTC)

### Control plane responsibilities

- Backend implements authenticated room/call lifecycle and per-participant session ownership; Cloudflare session IDs, track names and MIDs are identifiers, not authorization. Do not expose a generic pass-through to Cloudflare.
- Endpoint media is direct WebRTC to Cloudflare; the backend calls Cloudflare HTTPS API and returns negotiated SDP and safe metadata. Existing messaging channel delivers invites/accept/decline/end and roster updates; SFU does not provide your app's room membership automatically.
- Use one logical Cloudflare session / PeerConnection per endpoint in the normal bidirectional call, unless a validated connection pattern requires otherwise. One peer connection may still contain multiple transceivers and simulcast layers.

### API operations (verify schema with current docs before implementation)

Base: `https://rtc.live.cloudflare.com/v1/apps/{appId}`. Backend authenticates using `Authorization: Bearer <SFU_APP_SECRET>`; JSON where required. Paths below relative to base.

| Purpose | Method/path |
|---|---|
| Create session | POST `/sessions/new` |
| Publish/subscribe | POST `/sessions/{sessionId}/tracks/new` |
| Update tracks | PUT `/sessions/{sessionId}/tracks/update` |
| Complete server-offer negotiation | PUT `/sessions/{sessionId}/renegotiate` |
| Close tracks | PUT `/sessions/{sessionId}/tracks/close` |
| Inspect session | GET `/sessions/{sessionId}` |

The current connection-pattern documentation creates a session first with no request body. Do not blindly copy old examples that pass an SDP to session creation; use pinned current schema. Serialize all same-session mutations through an actor/mutex and include their full offer/answer exchange; avoid SDP glare and stale answers. Different sessions can progress independently. Check HTTP status, top-level errors and individual track results. Session creation is not idempotent merely because a correlation ID is supplied.

### Publish/subscribe lifecycle

1. Caller initiates authorized invite; backend checks membership, block policy, online permissions, room cap, rate limits and budget. Callee accepts; do not activate remote camera/mic without local permission/UX. Allocate room/session only as needed.
2. Android creates native PeerConnection with ICE config; add camera/mic tracks/transceivers and onTrack handlers. For publish, create/set local offer and gather candidates according to current API pattern with bounded timeout. Get transceiver MIDs after local description. Backend creates Cloudflare session and stores ID owned by participant/call.
3. Backend publishes tracks with local location, unique track name and corresponding MID, plus appropriate local SDP offer per API; apply returned remote answer. Example shape (illustrative, see docs):

```json
{
  "sessionDescription": {"type":"offer","sdp":"<local SDP>"},
  "tracks": [
    {"location":"local","mid":"0","trackName":"<generated-audio-name>"},
    {"location":"local","mid":"1","trackName":"<generated-video-name>"}
  ]
}
```

4. Once confirmed, publish authorized roster event containing owner/session/track identifiers and kind, not secrets. Each recipient requests remote tracks; backend resolves identifiers from authorized roster and rejects any out-of-room request. Example remote track reference: `{"location":"remote","sessionId":"<publisher-session>","trackName":"<publisher-track>"}`. Follow exact request and response schema for the selected publish/receive pattern.
5. If API requires immediate renegotiation, apply returned remote offer, create/set local answer, collect candidates as documented, send local answer via `/renegotiate`. Finish exchange before next mutation. Attach remote tracks to stable participant renderer mapping by verified MID/track identity; never assume order. Respect per-track errors and partial success.
6. Subscribe to audio and only visible/pinned videos where possible; optional simulcast/layer selection must use documented provider support and actual negotiated codec. Close or update subscriptions using documented operations (closing uses receiving session's MID, not publisher MID). No arbitrary invented `setQuality` provider endpoint. Re-subscribe carefully, avoid rapid churn.
7. On peer leaving or call end: cancel pending mutations, close owned tracks and verify results, close local PeerConnection, dispose resources, expire room mappings and notify peers. Implement bounded cleanup retries/reconciliation for partial failure. Do not assume a generic session DELETE API exists; use documented lifecycle/timeout behavior.
8. On ICE disconnected, allow a short grace period; if failed, follow supported ICE restart/recovery or recreate SFU session with new generation, re-publish and re-subscribe, remove stale publications. Exponential backoff with jitter, max attempts and clear state. Never keep both media paths active indefinitely.

### Proposed app-facing API (not Cloudflare endpoints)

Adapt to existing conventions: `POST /calls`, `POST /calls/{id}/accept`, `POST /calls/{id}/decline`, `POST /calls/{id}/media/session`, `POST /calls/{id}/media/publish`, `POST /calls/{id}/media/subscribe`, `PUT /calls/{id}/media/renegotiate`, `POST /calls/{id}/media/unsubscribe`, `POST /calls/{id}/leave`, `POST /calls/{id}/end`, `POST /calls/{id}/ice-credentials`. Existing endpoints should be reused rather than duplicated. Require auth, device binding as appropriate, room membership, participant ownership, schema validation, rate limiting, version/generation and request IDs. Restrict track counts/kinds, SDP size and arbitrary IDs. Use app-side idempotency keys and reconcile provider ambiguity; don't retry create blindly.

Suggested persistence: call ID, initiator, participant/device ID, mode, state, roster revision, joined/left times, provider session ID, media generation, publication kind/name/MID and status, last update, cleanup state. Never persist raw media or unnecessary SDP/IP data. Roster events may use existing WebSocket/message transport. Authenticate all events, reject stale generation, handle duplicates/out-of-order, synchronize on reconnect.

## 8. TURN and optional online P2P

Cloudflare STUN (`stun:stun.cloudflare.com:3478`) helps ICE find public-facing candidates and does not relay media. TURN relays if direct ICE connectivity fails (carrier-grade NAT, restrictive Wi-Fi, etc.). It does not combine streams or offload encoding. Configure supported UDP and TCP/TLS URLs from returned credentials; use relay-only policy for tests or explicit privacy mode, not by default. A public internet IP need not be assigned to the phone. Keep ICE local-only in offline mode.

Backend-only credential generation example (environment variables are placeholders):

```bash
curl --fail-with-body -X POST \
  "https://rtc.live.cloudflare.com/v1/turn/keys/${CF_TURN_KEY_ID}/credentials/generate-ice-servers" \
  -H "Authorization: Bearer ${CF_TURN_KEY_API_TOKEN}" \
  -H 'Content-Type: application/json' \
  --data '{"ttl":7200}'
```

Return the `iceServers` array only to authorized callers. TTL of 7,200 seconds is illustrative; choose based on maximum call duration, abuse exposure and refresh/reconnect support. Credentials must be refreshed before expiry if the call may outlast them. Test whether updated ICE configuration and restart are required by your SDK. Use short-lived credentials and server-side issuance limits; never provide permanent TURN key/secret to clients. Do not use a public unauthenticated credential route. Parse all supported ICE server URL entries and username/credential fields into native WebRTC `IceServer` configuration. Handle port restrictions on tested networks. Never log credentials. Test TURN-only from distinct networks as well as normal ICE and verify selected candidate type in stats.

Optional online 1:1 route: use authenticated messaging signaling for SDP/ICE, attempt direct WebRTC P2P, permit TURN fallback. Handle offer collisions and trickle ICE according to native stack, protect SDP and ICE candidate messages from unauthorized recipients. For multiparty online calls prefer SFU rather than relayed mesh. Direct P2P may expose peers' network addresses; if this conflicts with policy, use SFU or relay-only route. Direct P2P can avoid media egress costs, but never promise direct connectivity on every mobile network.

## 9. RealtimeKit alternative and future MCU

If the existing engine is custom or the SFU adapter proves costly to maintain, prototype Cloudflare RealtimeKit Android Core SDK using the existing app UI. Verify current Android min SDK, ABI, dependencies and Gradle requirements, and pin a tested version; do not add both SDKs to active call resources or force incompatible WebRTC native libraries into one process.

- Create meeting via backend; create authorized participants with restricted presets and appropriate meeting type. API prefix: `https://api.cloudflare.com/client/v4/accounts/{account_id}/realtime/kit/{app_id}`; use current create-meeting and add-participant schema. The add-participant response supplies an auth token; return it only to that participant and join using Android Core SDK. Restrict recording, screen sharing and administrative privileges to needed features.
- Use Core SDK for custom UI, not a prebuilt UI if preserving existing interface. Subscribe to meeting/participant events, use documented view modes and remote participant controls. Verify whether changing visible tiles reduces actual decoded and received media. Revoke tokens according to supported APIs and close meeting/participant state on end. RealtimeKit manages transport negotiation/TURN rather than implementing raw SFU negotiation in parallel.
- Keep local media path unchanged. Benchmark SDK memory footprint and CPU against the existing engine and raw SFU before selecting the final implementation. RealtimeKit SDK support and pricing are not proof of superior device performance.
- If three remote decoder instances remain the measured bottleneck, evaluate a separate live MCU service or dedicated cloud transcoding/composition pipeline. Candidate exploration: LiveSwitch MCU capabilities, Janus or other media platforms with explicit live video mixing support, custom GStreamer-based mixer on separate compute. Do not mistake audio mixing or recording/RTMP export for an interactive composite video return path. Verify vendor SDK support, latency, hardware acceleration, capacity, current price, geographic performance and privacy before procurement. An MCU receives/decrypts video for composition and cannot preserve ordinary opaque media E2EE across the mixing step; explicit threat model and consent required. Phone still encodes its own camera. Do not deploy MCU on messaging backend. This is future research, not a dependency for initial release.

## 10. Routing, state, failure and security

Route decision: evaluate actual local peer reachability and whether every intended participant is locally reachable, not just same SSID or internet availability. Treat Wi-Fi/hotspot client isolation, IP changes and captive portals as normal. Confirm shared mode with peers. Local mode is default for reachable peers when offline or user prefers local. Online mode requires consent/settings, authenticated internet backend and service health; group call with remote participants uses one consistent cloud route. Avoid silently splitting a room into incompatible LAN and cloud meshes. Start with no mid-call transport switching; implement it later only with coordinated generation changes, bounded handoff, rollback and user-visible indication. Network switching within SFU should use SDK recovery. If internet fails, fall back to LAN only if all required peers are reachable, mutually agree and pass trust checks; otherwise show disconnected/reconnecting and stop after policy timeout. Do not promise seamless fallback.

Suggested states: `IDLE -> INVITING/RINGING -> ACCEPTED -> CONNECTING -> CONNECTED -> RECONNECTING -> ENDING -> ENDED`; any recoverable setup failure may transition through bounded retry; terminal `FAILED`, `DECLINED`, `MISSED` statuses where applicable. Preserve existing call history semantics; identify all async events by call ID, media generation and roster revision; late events must not resurrect ended calls. Add call timeouts, cancellation, offline recovery and explicit end for both participant and whole call roles. Handle duplicate invite, simultaneous call, fifth participant race and caller cancellation before accept.

Security checklist:

- HTTPS and authenticated signaling; preserve existing identity, device trust, blocked-user checks and authorization. For WebRTC use DTLS-SRTP, verify transport negotiation and identity binding. For LAN custom protocol audit encryption/replay protection; do not introduce unencrypted fallback.
- Standard SFU transport encryption is hop-by-hop to provider. Genuine media E2EE across the SFU requires compatible frame encryption, group key distribution/rotation and client SDK interoperability. Treat this as a separately tested feature, not an automatic property of WebRTC. Do not weaken existing E2EE; if incompatible, require clear opt-in or block online route until security requirements are satisfied.
- Room/session/track authorization on every operation, including reads, subscriptions and closures. Reject guessed session IDs, forged track names and stale participant generations. Validate limits and enforce membership transactionally. Rate-limit session creation, token/credential generation, invite spam, and repeated reconnects by authenticated identity/device and reasonable IP rules. Do not trust client-supplied usage for billing enforcement.
- Separate secrets and environments; use least-privilege API token, rotation, redacted logs, request correlation ID, secure storage and no credential analytics. No raw SDP, camera frames, audio recordings, contact data or private IP addresses in production telemetry unless explicitly necessary and justified. Minimize retention and delete session mappings after defined cleanup period.
- Permission prompts and user-visible indicators for camera/mic; no hidden camera activation on invite. Follow current Android permissions, foreground-service and notification requirements; integrate incoming calls using existing signaling/push channel as appropriate, without leaking secrets.
- User notice: internet calls use external media provider; explain data usage and distinction between local-only and cloud routes. No recording by default. If adding recording or transcription later, require separate user-facing permissions/consent and billing controls.

## 11. Cost, data and workload calculations

Use decimal network units: 1 Mbps = 1,000,000 bits/s, 1 GB = 1,000,000,000 bytes. For SFU with N participants, all transmitting and receiving all others at mean bitrate b Mbps (video plus audio per publication), and H call-hours:

```
Directed subscriptions = N * (N - 1)
Egress_GB = N * (N - 1) * b * H * 0.45
Estimated_egress_with_overhead = Egress_GB * (1 + overhead_fraction)
Cloudflare_SFU_TURN_cost_USD = max(0, combined_monthly_billable_GB - 1000) * 0.05
Participant_minutes = sum(each participant's connected minutes)
RealtimeKit_AV_cost_USD = max(0, AV_participant_minutes - 10000) * 0.002
RealtimeKit_audio_only_cost_USD = max(0, audio_only_participant_minutes - 10000) * 0.0005
```

Use actual per-subscription rates and measured time for asymmetric calls. Do not count publisher ingress as billable SFU egress; forwarded media from Cloudflare edge toward endpoints is billed. The shared TURN/SFU free allowance is not 1 TB for each service; Cloudflare does not double charge their internal TURN-to-SFU path. Do not assume all TURN relay traffic is free. Add other applicable account usage, taxes and service charges. Estimates exclude audio unless expressly included, RTCP, retransmission and overhead; 10–20% reserve is a planning assumption only. Measure provider usage to reconcile.

### Four-person SFU calls: video-only at 0.5 Mbps per publication, all subscribe to all

| Monthly group call-hours | GB egress | Estimated USD beyond free tier |
|---:|---:|---:|
| 100 | 270 | 0 |
| 200 | 540 | 0 |
| 350 | 945 | 0 |
| 500 | 1,350 | 17.50 |
| 1,000 | 2,700 | 85 |
| 5,000 | 13,500 | 625 |

Theoretical free group call-hours: 1,000 / 2.7 ≈ 370.37 h. With 0.032 Mbps mono audio and illustrative 15% overhead: 12 × 0.532 × 0.45 × 1.15 ≈ 3.304 GB/h, or about 303 h. This assumes no other SFU/TURN usage and all users constantly receiving all tracks. At 1 Mbps per video publication, video-only egress is 5.4 GB/h (~185 free hours). Two-person calls at 0.5 Mbps per publication use 0.45 GB/h (~2,222 free hours). These are aggregate call-hours, not participant-hours or concurrency guarantees.

### User data and compare RealtimeKit

For a four-person 0.5 Mbps single-layer SFU call, one phone uploads 0.5 Mbps and downloads 1.5 Mbps, about 0.9 GB/hour total user media traffic excluding audio and overhead. Direct mesh could upload 1.5 Mbps and download 1.5 Mbps (~1.35 GB/h). Adaptive subscriptions reduce downloads and SFU egress; lower resolution/FPS does not automatically lower bytes unless bitrate also falls.

Four people connected for one hour = 240 participant minutes. RealtimeKit A/V included 10,000 min permits ~41.67 four-person group hours. At 100 group hours, 24,000 participant minutes => $28 after inclusion; 500 h => 120,000 minutes => $220. Raw SFU's bandwidth model may be materially cheaper for moderate-quality calls. Do not use both cost formulas to charge the same RealtimeKit participant usage unless actual separate services apply.

### Cost protection

- Track backend call duration/participant count and conservative egress estimates per account and user; compare provider analytics/billing regularly. Use usage dashboards, alerts if available, and application thresholds (e.g., 60/80/90% warnings, soft cap before 100%) with headroom for delayed reporting and active calls. No assumption of provider hard spending cap. Configure quota, reject new online sessions or offer audio-only when limits near, with user-visible reason. Never disable local calling due to cloud budget. Consider explicit maximum call duration, bounded TURN credentials, admission caps and abuse detection. Avoid abrupt emergency cutoffs without UX policy; protect against long-running orphaned sessions. Review actual usage before opening public registration.

### Memory and compute models (not measurements)

```
Frame bytes ≈ width * height * bytes_per_pixel  # RGBA 4; YUV420 1.5
Buffer MiB ≈ frame_bytes * buffer_count * stream_count / 1048576
Pixel_work_per_second = width * height * FPS
Encode_time_per_frame_ms = 1000 * delta(totalEncodeTime_seconds) / delta(framesEncoded)
Decode_time_per_frame_ms = 1000 * delta(totalDecodeTime_seconds) / delta(framesDecoded)
Actual_bitrate_bps = 8 * delta(bytes) / delta(time_seconds)
```

One 1920×1080 RGBA frame ≈ 7.91 MiB, or 2.97 MiB YUV420. Three streams with eight 720p RGBA buffers each ≈ 84.38 MiB before encoder/decoder internal buffers, alignment, native memory and graphics surfaces. 1080p30 RGBA raw bandwidth ≈ 249 MB/s. 640×360 at 15 fps is 5.56% of 1080p30 pixel throughput (~94.4% less pixel throughput); CPU, power and RAM do not scale proportionally. Stats counters are cumulative and per-stream; handle resets and missing/zero denominators, and avoid double-counting simulcast/RTX/transport stats.

## 12. Profiling, testing and acceptance criteria

### Measurement plan

Use physical release/profileable build, same SDK version, settings, brightness, device charge conditions, network, participant content and ambient temperature. Repeat at least three times per condition. Record idle baseline, first minute setup, sustained 10–15 min call and 30–60 min thermal/soak call, post-call at 30–120 s, and repeated join/leave (20+ cycles). Record median and p95 where appropriate, not just a screenshot.

```bash
# Replace package name; exact tool output varies by Android version.
adb shell dumpsys meminfo com.example.app
adb shell dumpsys cpuinfo
adb shell dumpsys procstats --hours 3
adb shell dumpsys thermalservice
adb shell dumpsys media.codec
adb shell dumpsys gfxinfo com.example.app framestats
adb shell dumpsys batterystats com.example.app
adb shell pidof com.example.app
```

Use Android Studio Profiler for allocation/CPU/native heap, Perfetto for system scheduling, frame timeline, frequency/thermal and GPU/codec activity where available; inspect system media/graphics services because app process CPU/PSS alone can undercount device cost. Record PSS, Java/native heap, graphics allocations, peak memory, post-call baseline, CPU average/p95 (state whether one core=100% or whole device=100%), battery drain, thermal status, encoder/decoder instances and implementations, frame rates and drops. Avoid heavy tracing while collecting comparative battery measurements. `dumpsys batterystats` is cumulative and estimated; use controlled test methodology and power tools if available. Don't require root for ordinary tests.

WebRTC stats (availability varies): outbound framesEncoded/framesSent, totalEncodeTime, encoderImplementation, qualityLimitationReason, bytesSent, retransmittedBytesSent, targetBitrate; inbound framesDecoded/dropped, totalDecodeTime, decoderImplementation, jitter, packetsLost, jitterBufferDelay; candidate pair currentRoundTripTime, availableOutgoingBitrate, relay/direct type; audio concealment metrics; native capture/render FPS, queue depth and age. Aggregate every 2 s, UI at 1 Hz; do not upload sensitive details. Measure end-to-end latency using observable timestamps/test patterns rather than equating RTT with glass-to-glass latency. Track time-to-ring/connect, first audio/video frame, freezes, A/V sync, reconnect success, call drops and cleanup.

### Test matrix

| Dimension | Cases |
|---|---|
| Participants | 1:1, 3 and 4; reject fifth atomically |
| Network | LAN without WAN, same router, hotspot, isolated Wi-Fi, distinct home Wi-Fi, mobile data/CGNAT, UDP restricted/TURN, Wi-Fi-to-cellular switch, captive portal, cloud unavailable |
| Impairment | controlled 100/300 ms RTT, 1/5/10% loss, limited bandwidth, jitter, brief and prolonged outages (use test router/network emulator) |
| Video | camera off/on, front/back switch, different resolutions, hidden tile, active speaker, software fallback, codec failure, mute, audio-only, permission denial |
| Lifecycle | rotation, PiP, background/foreground, screen off, incoming notification, accept/decline, cancel during negotiation, end during reconnect, process restart, repeated calls |
| Security | forged token, expired TURN credential, unauthorized session/track access, blocked user, invalid SDP, invite spam, concurrent joins, stale events |
| Cost | actual SFU/TURN analytics vs estimates, quota warning, reject online on limit, offline calls unaffected |

### Automated test strategy

Reuse repository testing framework. For Kotlin use JUnit (project-compatible version), kotlinx-coroutines-test, Turbine if appropriate and existing mocking framework; use fake clock/dispatchers and fake stats/media engines for deterministic policy tests. Use MockWebServer or current backend HTTP mocking framework for provider schema/error/timeout tests. Android instrumented tests for lifecycle/permissions/renderer stability, Macrobenchmark if appropriate for UI startup/jank, physical device tests for codec/thermal/power. Do not claim emulator tests validate hardware encoding.

Required assertions: LAN route never calls cloud when offline/local-only; cloud media never traverses messaging server; roster cap enforced transactionally; no out-of-room track subscriptions; all same-session mutations serialized including negotiation; stale/duplicate messages idempotent; per-track failures recover or clean up; session-create ambiguous timeout doesn't trigger uncontrolled duplicates; adaptation hysteresis stable; disabled camera stops or suspends intended resources; frame queue bounds and retain/release balanced; peer leave stops associated streams; stop/cancel idempotent even during setup; local messages/calls remain compatible; failed cloud setup doesn't break local availability. Include integration tests for API auth and secret redaction.

### Proposed acceptance targets (baseline-dependent, not guaranteed)

- First hard gate: local 1–4 participant calls work without internet, and online 1–4 participant calls work between distinct networks with TURN fallback; no regressions in messaging and trust.
- For default single-layer SFU, one active camera encoder expected on capable hardware (verify actual count); only necessary remote decoders. One shared capture and microphone path for LAN and online; no per-frame Compose state.
- Target ≥25% lower median app CPU and ≥20% lower peak PSS on the measured four-person LAN scenario versus baseline at comparable quality, if baseline reveals avoidable duplication. Record exact result and explain shortfall rather than gaming via lower quality. Report matched quality and adaptive-profile comparisons separately. Online SFU benchmark independently; no guaranteed savings against an already shared-encoder mesh.
- No sustained monotonic post-call memory growth across 20 cycles; post-cleanup PSS within a proposed 10% or 20 MiB (whichever larger) of warmed baseline, accounting for allocator/cache behavior and native allocation evidence. No leaked active camera, audio, decoder, encoder, renderer or PeerConnection. No crash, ANR or OOM in soak tests.
- Suggested starting UX targets: p95 connect ≤5 s on clean supported network after accept, reasonable recovery ≤10 s after short outage where reachable, video target FPS achieved ≥90% on supported profile, no persistent audio starvation. These are engineering targets; document actual network/device results and avoid hard claims for mobile networks.
- Record before/after table with device, scenario, resolution, FPS, codec hardware status, counts, CPU, RAM, battery, thermal, bitrate, loss, RTT and latency; retain redacted traces, build hash and test method. Verify online control API only carries small signaling/SDP payloads, not media. Any untested acceptance criterion explicitly marked unverified.

## 13. Implementation sequence and coding agent deliverables

1. **Audit and measure:** inventory existing media architecture, bottlenecks and regression tests. Add lightweight diagnostics under feature flags. Produce baseline report. Do not optimize based on guesswork.
2. **Fix high-value LAN problems:** shared capture, hardware codec verification/fallback, surface pipeline, bounded queues, lifecycle, rendering and Compose state. Test one-to-one and group calls at same quality. Investigate safe encoded sharing only if duplicate encode is proven; otherwise retain working native WebRTC.
3. **Implement adaptive quality:** profile table, device/thermal caps, visibility-aware decode, audio priority and telemetry. Test hysteresis and explicit data saver/audio-only modes. Preserve existing app interactions.
4. **Online prototype:** provision dev SFU app, authorized backend session/track API, Android online adapter and optional TURN. Prove two devices on different networks then four; verify no media traffic through messaging backend. If raw SFU integration conflicts with native engine, prototype RealtimeKit Core SDK instead and document choice.
5. **Production integration:** route selection, existing invitation flow, state machine, user settings, access checks, idempotency, reconnect, cleanup, permissions, limits, billing estimates/alerts, analytics. Protect offline fallback; deploy feature-flagged.
6. **Benchmark and harden:** execute test matrix, controlled comparisons and soak, real mobile networks in Ghana where feasible, security and cost review. Fix regressions. Document known limitations. No MCU until data demonstrates a receiver bottleneck not addressed by subscription/quality changes.

Suggested deliverables (adapt paths to repository):

- `docs/media-baseline.md`, `docs/media-architecture.md`, `docs/cloudflare-setup.md`, `docs/media-benchmarks.md`, `docs/media-security.md`, `docs/media-test-plan.md`, and short rollback instructions.
- Local engine fixes, shared ownership/lifecycle, `CallRouter`, call state machine, `MediaPerformanceController`, metrics sampler, cloud adapter and authenticated backend routes. Reuse existing patterns and naming instead of creating parallel duplicated modules.
- Environment template without secrets, feature flags `ONLINE_CALLS_ENABLED`, `MEDIA_PROVIDER`, `ADAPTIVE_MEDIA_ENABLED`, local-only preference and budget policy. Add schema migrations only if necessary, reversible and compatible with current backend.
- Unit/integration/instrumentation tests, CI command results and actual device benchmark artifacts. Provide concise implementation summary, changed files, choices, unresolved risks, exact reproduction steps. If access to devices/provider credentials is missing, complete safe code and mock tests and mark integration/benchmarks unverified; never invent results.

### Copy-ready instruction to coding agent

Use this entire document as the engineering specification. Start by reading the repository's AGENTS.md, existing architecture and tests. Map the current LAN mesh, measure or instrument actual encoder/decoder counts, CPU and native/graphics memory, and identify the causes with evidence. Keep all offline functionality and the existing UI. Implement high-priority fixes first, then Cloudflare Realtime SFU for optional online calls if the current WebRTC stack supports it; otherwise evaluate a separate WebRTC/RealtimeKit adapter without replacing the working offline engine. Do not send actual media through the current messaging server. Use current official API schemas, never hardcode credentials, implement access control and usage protection, preserve encryption requirements, and verify cleanup and renegotiation under failures. Prefer small testable changes. Run available tests and profile real hardware where available. Document changes, measurements, caveats and outstanding work. Do not fabricate benchmark results or claim unsupported MCU/zero-copy/E2EE behavior. Report any material tradeoff before breaking compatibility.

## 14. Official references and implementation resources

Cloudflare product/API/pricing references checked for this specification:

- [Realtime overview](https://developers.cloudflare.com/realtime/)
- [SFU overview](https://developers.cloudflare.com/realtime/sfu/)
- [SFU and TURN pricing](https://developers.cloudflare.com/realtime/sfu/pricing/)
- [SFU Connection API](https://developers.cloudflare.com/realtime/sfu/api/)
- [SFU application architecture](https://developers.cloudflare.com/realtime/sfu/concepts/architecture/)
- [SFU sessions and tracks](https://developers.cloudflare.com/realtime/sfu/concepts/sessions-tracks/)
- [SFU connection patterns, offers/answers and ICE](https://developers.cloudflare.com/realtime/sfu/get-started/connection-patterns/)
- [SFU negotiation and lifecycle](https://developers.cloudflare.com/realtime/sfu/concepts/negotiation/)
- [SFU best practices](https://developers.cloudflare.com/realtime/sfu/best-practices/)
- [SFU limits, timeouts and quotas](https://developers.cloudflare.com/realtime/sfu/platform/limits/)
- [SFU error codes](https://developers.cloudflare.com/realtime/sfu/observability/error-codes/)
- [TURN overview](https://developers.cloudflare.com/realtime/turn/)
- [TURN credential generation](https://developers.cloudflare.com/realtime/turn/generate-credentials/)
- [TURN FAQ and charging model](https://developers.cloudflare.com/realtime/turn/faq/)
- [RealtimeKit pricing](https://developers.cloudflare.com/realtime/realtimekit/platform/pricing/)
- [RealtimeKit quickstart](https://developers.cloudflare.com/realtime/realtimekit/quickstart/)
- [RealtimeKit participant lifecycle and tokens](https://developers.cloudflare.com/realtime/realtimekit/concepts/participant/)
- [RealtimeKit Android Core release notes](https://developers.cloudflare.com/realtime/realtimekit/release-notes/android-core/)
- [RealtimeKit view modes](https://developers.cloudflare.com/realtime/realtimekit/humans/core/view-modes/)
- [RealtimeKit remote participant controls](https://developers.cloudflare.com/realtime/realtimekit/humans/core/remote-participants/)

Android/WebRTC primary references:

- [Android MediaCodec](https://developer.android.com/reference/android/media/MediaCodec), [MediaCodecInfo](https://developer.android.com/reference/android/media/MediaCodecInfo), [codec performance guidance](https://developer.android.com/media/optimize/performance/codec)
- [Android PowerManager and thermal status](https://developer.android.com/reference/android/os/PowerManager)
- [Android dumpsys](https://developer.android.com/tools/dumpsys), [memory assessment tools](https://developer.android.com/topic/performance/memory/guide/tools-overview), [system-wide memory](https://developer.android.com/topic/performance/memory/guide/system-wide-memory)
- [WebRTC standard](https://www.w3.org/TR/webrtc/), [WebRTC statistics standard](https://www.w3.org/TR/webrtc-stats/)
- [WebRTC native Android HardwareVideoEncoder source](https://webrtc.googlesource.com/src/+/lkgr/sdk/android/src/java/org/webrtc/HardwareVideoEncoder.java), [SurfaceTextureHelper source](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/api/org/webrtc/SurfaceTextureHelper.java), [AndroidVideoDecoder source](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/src/java/org/webrtc/AndroidVideoDecoder.java)

Additional starting points for coding agent to verify against its actual SDK and project versions:

- [WebRTC official site](https://webrtc.org/), [WebRTC native source](https://webrtc.googlesource.com/src/)
- [Perfetto](https://perfetto.dev/docs/), [Android Studio Profiler](https://developer.android.com/studio/profile), [Compose performance](https://developer.android.com/develop/ui/compose/performance), [Compose interoperability](https://developer.android.com/develop/ui/compose/migrate/interoperability-apis/views-in-compose)
- [Android Telecom](https://developer.android.com/develop/connectivity/telecom), [foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types), [Android PiP](https://developer.android.com/develop/ui/views/picture-in-picture)
- [LiveKit server (optional SFU alternative)](https://github.com/livekit/livekit), [LiveKit Android](https://github.com/livekit/client-sdk-android), [coturn (self-hosted TURN alternative)](https://github.com/coturn/coturn), [mediasoup](https://mediasoup.org/), [Janus](https://janus.conf.meetecho.com/), [LiveSwitch documentation](https://developer.liveswitch.io/), [Zoom Video SDK Android](https://developers.zoom.us/docs/video-sdk/android/), [GStreamer](https://gstreamer.freedesktop.org/)

**Final decision:** Optimize the LAN engine independently, use managed Cloudflare Realtime SFU for optional online calls, and reserve MCU-style live composition for a measured need and separate budget. Keep the existing messaging server a control plane only. Exact implementation, device performance and vendor charges must be validated with the repository, physical hardware and the actual Cloudflare account before release.
