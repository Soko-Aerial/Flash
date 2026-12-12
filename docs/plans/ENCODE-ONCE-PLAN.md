# Encode once: one hardware video encode shared by every watcher (Stream E)

**Status:** PLANNED, not built. Owner decision D-7 (2026-12-07): "build a first then we add cloudflare after that".
**ADR:** ADR-393. **Roadmap:** [`FLASH-MASTER-ROADMAP.md`](FLASH-MASTER-ROADMAP.md). **Quality contract:** [`HUB-QUALITY-CONTRACT.md`](HUB-QUALITY-CONTRACT.md) applies to every phase.
**Required reading before code:** [`IMPLEMENTER-EXPECTATIONS.md`](IMPLEMENTER-EXPECTATIONS.md) (what "done" means) and [`HUB-QUALITY-CONTRACT.md`](HUB-QUALITY-CONTRACT.md).

**Test IDs:** `SHENC-01..10` in `docs/testing/TEST-BACKLOG.md`.

---

## 1. Goal and non-goals

**Goal.** In an Android group video call where this phone sends its camera to N watchers, run **one** hardware encode per distinct output size instead of N. Every watcher's connection still packetises and encrypts its own copy (DTLS-SRTP per leg), so end-to-end encryption, the mesh topology and offline LAN calls are unchanged.

**What "done" means, measured:** in scenario S1 (§5), the sending phone runs one MediaCodec encoder for its camera, not three. Its median process CPU drops against the E0 baseline (target 15 % or more; the real number is recorded either way). Video does not break up more than in the baseline.

**Non-goals (do not do these in this stream):**
- No SFU, local or Cloudflare. That is stream C (C3).
- No desktop change. `webrtc-java 0.19.0` has no Java encoder-factory hook. Verified 2026-12-07: the jar contains only `RTCRtpCodecCapability` and `RTCRtpCodecParameters` among codec classes (ADR-393, P-8).
- No change to the wire, SDP, the `hwv1` negotiation (ADR-390), or to which peers receive video (ADR-049).
- No software (libvpx) sharing. A software VP8 encoder lives in native code (`LibvpxVp8Encoder` extends `WrappedNativeVideoEncoder`), and its `encode()` cannot be called from Kotlin.
- No change to the 8/12 participant caps (`FlashGroupCallLimits`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/model/FlashCallModels.kt:231-234`).

## 2. Facts about the current pipeline (checked 2026-12-07)

| Fact | Where |
|---|---|
| Calls use native WebRTC through the vendored `webrtc-kmp` fork (ADR-103). The Android backend is `io.github.webrtc-sdk:android:125.6422.05`. | `third_party/webrtc-kmp/gradle/libs.versions.toml`, `third_party/webrtc-kmp/MODIFICATIONS.md` |
| There is one process-wide `PeerConnectionFactory`, built once by `FlashWebRtcEngine.configureOnce`. That function calls `WebRtc.configure(peerConnectionFactoryBuilder = WebRtc.createPeerConnectionFactoryBuilder().setAudioDeviceModule(adm))`. | `core/calling/src/androidMain/kotlin/com/transfer/flash/core/calling/FlashWebRtcEngine.kt:128-131` (re-read on the day; it was 122-126 in an earlier draft) |
| `createPeerConnectionFactoryBuilder` sets `DefaultVideoEncoderFactory(rootEglBase.eglBaseContext, enableIntelVp8Encoder = true, enableH264HighProfile = true)`. `WebRtc.rootEglBase` is a public lazy property. | `third_party/webrtc-kmp/webrtc-kmp/src/androidMain/kotlin/com/shepeliev/webrtckmp/WebRtc.kt:23-24,58-74` |
| `DefaultVideoEncoderFactory.createEncoder` returns `VideoEncoderFallback(software, hardware)` when both exist. `VideoEncoderFallback` extends `WrappedNativeVideoEncoder`, whose `encode()` is final and native. **So the default factory's output cannot be wrapped from Kotlin.** The shared encoder must take its inner encoder from `org.webrtc.HardwareVideoEncoderFactory` directly. | `javap` of `android-125.6422.05.aar` `classes.jar` |
| `HardwareVideoEncoder` keeps a private `ThreadUtils.ThreadChecker encodeThreadChecker`. Every call (`initEncode`, `encode`, `setRates`, `release`) must come from **one thread**. Several legs call from different threads, so a shared inner encoder needs its own thread. | `javap -p org.webrtc.HardwareVideoEncoder` |
| A group call has one `PeerConnection` per leg, and the same camera track is added to every leg: `pc.addTrack(cameraTrack, stream)`. Each leg's video sender therefore gets its own encoder from the factory. **This is why there are N encodes today.** | `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/FlashGroupCallSession.kt:1259-1270` |
| A leg sends video only while that peer asks for it (ADR-049). A sender that is not watched does not encode. | `docs/decisions.md` ADR-049 |
| Send and receive caps by tier and Wi-Fi band: LOW 1/1, MEDIUM 2/2, HIGH send 3/4/5 (2.4 GHz / unknown / 5–6 GHz or Ethernet). Send height is 540p on HIGH and 360p otherwise. A struggling device asks for 360p. | `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/GroupVideoRouter.kt:52-97` |
| Per-leg sender tuning goes through `VideoSendTuning` (`maxBitrateBps`, `scaleResolutionDownBy`, `maintainFramerate`, `maintainResolution`, ...). The Android actual reaches `org.webrtc.RtpParameters` and can set `degradationPreference`. | `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/RtpSenderTuning.kt:38-48`, `core/calling/src/androidMain/kotlin/com/transfer/flash/core/calling/RtpSenderTuning.android.kt` |
| `CallQualityGovernor` is per leg and can halve resolution on one leg (rung `REDUCED_RESOLUTION`). `CallLoadGovernor` (CPU/heat) is **1:1 only** (`FlashCallSession.kt:323`); nothing in this plan wires it into group calls, and no step may claim it does. `GroupVideoRouter` has an `ULTRA_LOW` tier besides LOW/MEDIUM/HIGH; read all tiers before E4. | `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallQualityGovernor.kt`, `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/CallLoadGovernor.kt`, `FlashCallSession.kt:323` |
| Nothing call-side is device-measured. `PERF-C01..C03` and `CALLHW-01..06` are all TODO. | `docs/testing/TEST-BACKLOG.md` |

**Where the reference spec does not apply:** spec §4 "P0 — Mesh send optimization" says that sharing a raw track still leaves separate encoders, and that an encoded-frame adapter should be built only if profiling justifies it. That is exactly this plan. E0 is the profiling, and E3 is the gate. Spec §4 "custom MediaCodec transport" does not apply, because we use native WebRTC. Spec §9 (RealtimeKit, MCU) is out of scope.

## 3. Why this works, and the rules that keep it safe

libwebrtc gives each leg's video sender its own `VideoStreamEncoder`. Each one calls **its** encoder's `encode(frame)` with the same captured `VideoFrame`: one camera source, frames broadcast to every sink. If every leg's "encoder" is a thin **leg encoder** that forwards to one **shared group encoder**, the group encodes each frame once and hands the compressed bytes to every leg's callback. After the callback, each leg's native wrapper packetises, paces and encrypts independently. Sequence numbers, SRTP keys, NACK and retransmission all stay per leg.

Five rules keep a leg's video decodable, and E1 tests each one:

1. **Same encoder settings only.** Legs share a group only when codec name, codec parameters (H.264 profile and packetization mode), width, height and max frame rate are all equal. A leg asked for 360p while others send 540p joins (or opens) the 360p group.
2. **A leg never receives a frame that references a frame it did not get.** If a leg did not submit frame T1 but the group encoded T1, the leg's next delta frame would point at a frame its receiver never saw. That leg is then **suppressed**: it outputs nothing until the next keyframe, and the group forces one.
3. **A new leg starts with a keyframe.** A leg that joins a running group is suppressed until the next keyframe, and the group forces one.
4. **One bitrate for all.** The group encodes at the **lowest** target bitrate of its legs, so no leg is sent more than its bandwidth estimate allows. A leg far below the others is **detached** to a private encoder, so it does not drag everyone down (§4.6).
5. **Anything unexpected detaches the leg.** That covers simulcast, an initialisation failure, or repeated misses. A detached leg runs its own hardware encoder (today's behaviour), so the worst case is today's cost, never broken video.

## 4. Design

### 4.1 Files (all new unless marked)

| File | Source set | Contents |
|---|---|---|
| `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/sharedenc/SharedEncoderPolicy.kt` | commonMain | Pure decision logic. No `org.webrtc` and no Android imports. Fake-clock testable (§4.5). |
| `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/sharedenc/SharedEncoderKey.kt` | commonMain | `data class SharedEncoderKey(codec: String, params: List<Pair<String,String>> /* sorted */, width: Int, height: Int, maxFramerate: Int)` |
| `core/calling/src/commonMain/kotlin/com/transfer/flash/core/calling/sharedenc/SharedEncoderStats.kt` | commonMain | Counters and the probe line format (§4.9) |
| `core/calling/src/androidMain/kotlin/com/transfer/flash/core/calling/sharedenc/FlashSharedVideoEncoderFactory.kt` | androidMain | `VideoEncoderFactory` implementation (§4.2) |
| `core/calling/src/androidMain/kotlin/com/transfer/flash/core/calling/sharedenc/SharedEncoderGroup.kt` | androidMain | Owns one inner `HardwareVideoEncoder`, its serial executor, the frame cache and the leg list |
| `core/calling/src/androidMain/kotlin/com/transfer/flash/core/calling/sharedenc/SharedLegEncoder.kt` | androidMain | `org.webrtc.VideoEncoder` per leg |
| `core/calling/src/androidMain/kotlin/com/transfer/flash/core/calling/sharedenc/SharedEncodedFrame.kt` | androidMain | Ref-counted copy of one encoded frame (§4.4) |
| `core/calling/src/androidMain/kotlin/com/transfer/flash/core/calling/sharedenc/SerialExecutor.kt` | androidMain | `fun interface SerialExecutor { fun execute(task: Runnable) }` plus `HandlerThreadExecutor` (production) and `close()`. Tests inject a single-thread `java.util.concurrent` executor. |
| `FlashWebRtcEngine.kt` (**modified**) | androidMain | Installs the factory (§4.2) |
| `RtpSenderTuning.kt` / `.android.kt` / `.jvm.kt` (**modified**) | all | New `VideoSendTuning.disableDegradation: Boolean = false` (§4.7) |
| Settings files (**modified**) | app + ui | Flag `sharedVideoEncoding` (§4.8) |

### 4.2 The factory

```kotlin
internal class FlashSharedVideoEncoderFactory(
    private val eglContext: EglBase.Context,
    private val software: VideoEncoderFactory = SoftwareVideoEncoderFactory(),
    private val hardware: VideoEncoderFactory = HardwareVideoEncoderFactory(eglContext, /* enableIntelVp8Encoder = */ true, /* enableH264HighProfile = */ true),
    private val passThrough: VideoEncoderFactory = DefaultVideoEncoderFactory(eglContext, true, true),
    private val executors: () -> SerialExecutor = { HandlerThreadExecutor("FlashSharedEnc") },
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) : VideoEncoderFactory
```

- `getSupportedCodecs()` returns `passThrough.getSupportedCodecs()` **unchanged**. SDP negotiation must not change (ADR-390).
- `createEncoder(info)`:
  1. If `enabled` (a `@Volatile var`, §4.8) is false, return `passThrough.createEncoder(info)`. This is exactly today's behaviour.
  2. If `hardware.getSupportedCodecs()` has no codec equal to `info` by name **and** params, return `passThrough.createEncoder(info)`.
  3. Otherwise return `VideoEncoderFallback(software.createEncoder(info) ?: return passThrough.createEncoder(info), SharedLegEncoder(info, registry, hardware, ...))`. The `VideoEncoderFallback` wrapper keeps libwebrtc's automatic software fallback: if the leg returns `FALLBACK_SOFTWARE` or fails `initEncode`, libwebrtc switches that leg to libvpx/OpenH264, as it does today.
- **Only group calls share.** The factory is process-wide, so it also creates the encoder for 1:1 calls. `FlashSharedEncodingControl` has `var groupCallActive: Boolean`, set to true by `FlashGroupCallSession` when it starts and false when it ends (in a `finally`). When it is false, step 1 behaves as if `enabled` were false and returns the pass-through encoder. 1:1 calls therefore keep libwebrtc's quality scaler (`getScalingSettings` from the real encoder) exactly as today. Test E2-15: with `groupCallActive = false` the created encoder is the pass-through class.
- `registry` is a factory-owned `SharedEncoderRegistry` (a map `SharedEncoderKey -> SharedEncoderGroup`, guarded by `synchronized(registry)`).

**Install it** in `FlashWebRtcEngine.configureOnce`, as the builder's last call before `WebRtc.configure`:

```kotlin
WebRtc.createPeerConnectionFactoryBuilder()
    .setAudioDeviceModule(adm)
    .setVideoEncoderFactory(FlashSharedVideoEncoderFactory(WebRtc.rootEglBase.eglBaseContext).also { sharedFactory = it })
```

`PeerConnectionFactory.Builder` is a Java builder, so the last setter wins. Verify this in the explain-back by reading `PeerConnectionFactory$Builder.setVideoEncoderFactory` with `javap -c`. Expose `FlashWebRtcEngine.sharedEncoding: FlashSharedEncodingControl?`, a small interface with `var enabled: Boolean` and `fun stats(): SharedEncoderStats`, for the host to drive (§4.8).

### 4.3 Threads and the order of calls

- **Leg threads.** libwebrtc calls each `SharedLegEncoder` on that leg's encoder queue thread. Different legs use different threads.
- **Group executor.** Each `SharedEncoderGroup` owns one `SerialExecutor` (in production a `HandlerThread` named `FlashSharedEnc-<codec>-<w>x<h>-<n>`). **Every** call on the inner hardware encoder (`initEncode`, `setRates`, `encode`, `release`) is posted to it, in submission order. This satisfies `encodeThreadChecker`.
- **Inner output thread.** `HardwareVideoEncoder` delivers `onEncodedFrame` on its own output thread. The group callback copies the frame (§4.4), then delivers it to the legs.
- **Lock.** One `ReentrantLock` per group guards its state: legs, cache, in-flight set and policy state. **Never call a leg's callback, or post to the executor, while holding the lock.** Collect the actions under the lock, release it, then run them. This prevents a lock-order inversion with libwebrtc's own locks inside the callback.
- **`encode()` returns `OK` at once.** The leg does not wait for the group, because libwebrtc's encode path must not block.

### 4.4 Frame flow

`SharedLegEncoder.encode(frame, info)` on a leg thread:

1. If the leg is `DETACHED`, call `private.encode(frame, info)` and return its status. The private encoder was created and initialised on this same leg thread (§4.6).
2. Otherwise call `group.submit(leg, frame.timestampNs, wantsKey = info.frameTypes.contains(EncodedImage.FrameType.VideoFrameKey), frame)`. Under the lock it does the following:
   - **(a)** Records `leg.lastSubmittedTs` and runs the policy miss check (§4.5, rule M).
   - **(b)** If `cache[ts]` exists (another leg already caused this encode), it queues a delivery of that frame to this leg.
   - **(c)** Otherwise, if `ts` is in flight, it adds the leg to `waiters[ts]`.
   - **(d)** Otherwise, if `ts > group.lastEncodeTs`, this is a **new frame**:
     - It asks the policy for the frame type: KEY if a forced or requested keyframe is due, else DELTA.
     - It adds `ts` to in-flight, with `waiters[ts] = {leg}`.
     - It calls `frame.retain()`, then posts to the executor: `inner.encode(frame, EncodeInfo(arrayOf(type))); frame.release()`.
     - If the inner encode returns a status other than `OK`, the leg that triggered the encode gets that status on its **next** call, and every waiter is marked missed (rule M).
   - **(e)** Otherwise (`ts` is older than the last encode and not cached), it treats the frame as a miss for this leg (rule M) and outputs nothing for it.
3. It returns `VideoCodecStatus.OK`.

Group callback `onEncodedFrame(image, info)` on the inner output thread:

1. It copies `image.buffer` (from `position()` to `limit()`) into a direct `ByteBuffer` taken from the group's pool. The pool is sized for `CACHE_FRAMES` (8) frames and grows to the largest frame seen; it is never shared across groups. The copy releases the MediaCodec output buffer at once: `HardwareVideoEncoder` calls `encodedImage.release()` itself right after the callback. Do **not** retain the original image.
2. It builds a `SharedEncodedFrame(ts = image.captureTimeNs, type = image.frameType, width = image.encodedWidth, height = image.encodedHeight, rotation = image.rotation, qp = image.qp, bytes, refCount = 1 /* the cache's own reference */)`.
3. Under the lock it:
   - inserts the frame into `cache`, evicting the oldest past `CACHE_FRAMES` and dropping the cache's reference;
   - takes `waiters.remove(ts)` and removes `ts` from in-flight;
   - asks the policy, for each waiter, whether to deliver (rule S: a suppressed leg receives only a KEY, which also un-suppresses it).
4. Outside the lock, for each delivery:
   - it calls `frame.retain()`;
   - **Never call `setCaptureTimeMs`.** In AAR 125.6422.05, `EncodedImage.Builder.setCaptureTimeMs(ms)` writes `captureTimeNs = MILLISECONDS.toNanos(ms)` (verified with `javap -c`, plan review 2026-12-07), the **same field** as `setCaptureTimeNs`. Calling it after `setCaptureTimeNs` truncates the timestamp, the native encoder wrapper then finds no matching input frame, and every frame is dropped (no video). Test E2-12 asserts `copy.captureTimeNs == original.captureTimeNs` to the nanosecond;
   - it builds `EncodedImage.builder().setBuffer(frame.bytes.duplicate(), { frame.release() }).setEncodedWidth(..).setEncodedHeight(..).setCaptureTimeNs(ts).setFrameType(type).setRotation(rotation).setQp(qp).createEncodedImage()`;
   - it calls `leg.callback.onEncodedFrame(img, VideoEncoder.CodecSpecificInfo())`;
   - then `img.release()` (the same pattern `HardwareVideoEncoder` uses: the consumer retains if it needs the buffer longer).

**Why `captureTimeNs` must equal the leg's submitted timestamp:** the native `VideoEncoderWrapper` matches each output to the input it remembered for that leg. An output without a matching input is dropped, and stale inputs are discarded when a later output arrives. E2 must confirm this on a device by reading the probe counters: if the leg's `framesSent` (stats) is far below the group's deliveries, timestamps are being remapped. **In that case stop and record it as an ERROR. Do not work around it.**

### 4.4a Frames that never come back (in-flight expiry)

`HardwareVideoEncoder.encode` can return `NO_OUTPUT` (its queue is at `MAX_ENCODER_Q_SIZE`) and MediaCodec can drop a frame without ever producing output. Without a rule, `in-flight`/`waiters` entries would leak and the legs waiting on them would be counted as misses until they detach.

- **`NO_OUTPUT` from the inner `encode`:** remove `ts` from in-flight at once, and return `NO_OUTPUT` to **every** leg in `waiters[ts]` the next time each of them calls `encode`. This is **not a miss** (the encoder dropped the frame for everyone, which libwebrtc already handles).
- **Silent drop:** when an encoded frame with timestamp `T` arrives, every in-flight `ts < T` is expired: removed from in-flight, its waiters released with no frame, **not** counted as a miss. In addition, an in-flight entry older than `IN_FLIGHT_MAX_AGE_MS = 1000` (by the group clock) is expired by the next `encode` on any leg.
- **Detach:** removing a leg (§4.6) also removes it from **every** `waiters[ts]` set and from the cache's delivery bookkeeping, under the group lock.
- Tests: E1 policy tests 20-22 (expire older ts on newer output; age expiry at 1000 ms and not at 999 ms; detach clears all waiter sets) and E2 host test 13 (fake encoder returns `NO_OUTPUT` for 1 of every 10 frames for 300 frames: no leg detaches, no reference leaks).

### 4.4b A paused leg is a leave, not a miss

Group video already turns a leg's camera sender off and on (`VideoSendTuning.active`, `RtpSenderTuning.kt:38-48`; ADR-049 watch toggles). A paused leg stops calling `encode`, which would otherwise look like a run of misses.

- When the session applies `active = false` to a sender whose encoder is a `SharedLegEncoder`, the leg **leaves** its group (same bookkeeping as release, without releasing the leg's own state). It does not count misses while away.
- When it applies `active = true`, the leg **joins** again as a joiner: suppressed until the next frame, which is a forced KEY (rule J). Probe `event=key reason=join`.
- `FlashSharedEncodingControl` gets `fun onSenderActive(senderId: String, active: Boolean)`; the group session calls it at both `applyVideoTuning` call sites (`FlashGroupCallSession.kt` about lines 2558 and 3125; re-read on the day).
- Tests: E1 policy test 23 (leave then join: no miss counted, next frame KEY) and E2 host test 14.

### 4.5 `SharedEncoderPolicy` (pure, commonMain)

Inputs are events; outputs are decisions. Constants (`internal const val`, each with a KDoc that says why):

| Constant | Value | Meaning |
|---|---|---|
| `KEYFRAME_MIN_INTERVAL_MS` | 500 | Forced or requested keyframes are spaced at least this far apart. A request inside the window is served by the next eligible frame. |
| `MISS_WINDOW_MS` | 10 000 | Window for counting a leg's misses |
| `MISSES_BEFORE_DETACH` | 2 | A second miss inside the window detaches the leg |
| `WEAK_LEG_RATIO` | 0.5 | A leg whose target bitrate is below 0.5 × the median of the other legs counts as weak |
| `WEAK_LEG_DURATION_MS` | 10 000 | Weak for this long continuously → detach |
| `RATE_APPLY_THRESHOLD` | 0.05 | Re-apply group rates only when the target changes by more than 5 % or the fps changes |
| `CACHE_FRAMES` | 8 | Encoded frames kept for late legs |
| `MAX_LEGS_PER_GROUP` | `FlashGroupCallLimits.MAX_VIDEO_PARTICIPANTS - 1` (7) | A further leg opens a new group with the same key |
| `MAX_GROUPS` | 2 | Hardware groups per process (camera + screen share). A leg that would open a third group is created as pass-through. |
| `STATS_PERIOD_MS` | 10 000 | Probe stats period |

Rules (each one is a named test in E1):

- **K (keyframes).** The first frame of a group is KEY. A frame is KEY when `forcedKeyPending || anySubmitterWantsKey` and `now - lastKeyAtMs >= KEYFRAME_MIN_INTERVAL_MS`. A request inside the window sets `forcedKeyPending`. Encoding a KEY clears `forcedKeyPending`.
- **J (join).** A leg joining a group that already encoded at least one frame starts `SUPPRESSED` and sets `forcedKeyPending`.
- **M (miss).** A leg misses frame T1 when the group encoded T1 with `leg.lastSubmittedTs < T1 < currentTs` and the leg did not submit T1, or when the leg submits a `ts` older than the last encode and it is not cached. On a miss:
  - the leg becomes `SUPPRESSED` and `forcedKeyPending` is set;
  - the leg's misses inside `MISS_WINDOW_MS` are counted, and at `MISSES_BEFORE_DETACH` the leg is `DETACH(MISS)`.
- **S (suppressed delivery).** A `SUPPRESSED` leg receives no DELTA frames. The first KEY delivered sets it back to `JOINED`.
- **R (rates).**
  - The group target is the minimum of `bitrate.sum` over `JOINED` and `SUPPRESSED` legs whose sum is greater than 0.
  - The group fps is the minimum `framerateFps` over the same legs where it is greater than 0.
  - Rates are re-applied per `RATE_APPLY_THRESHOLD`.
  - If every leg has 0, the inner rates are not changed, because libwebrtc stops calling `encode` on its own.
- **W (weak leg).** Rule W runs only when the group has 3 or more legs (with 2 legs the median is the other leg, and detaching would just recreate today's state). If a leg is weak continuously for `WEAK_LEG_DURATION_MS`, it is `DETACH(WEAK)`.
- **I (init).** A leg whose settings have `numberOfSimulcastStreams != 1` is `DETACH(SIMULCAST)` at `initEncode` and never joins.
- **C (close).** When the last leg leaves, the group is released: `inner.release()` is posted, then the executor is closed.

### 4.6 Detach

The leg's own thread handles a detach, inside its next `encode`, `setRates` or `initEncode` call:

1. Remove the leg from the group (under the lock), and recompute the group rates (rule R).
2. Create `private = hardware.createEncoder(info)`. If that returns null, return `VideoCodecStatus.FALLBACK_SOFTWARE`. The surrounding `VideoEncoderFallback` then switches this leg to software.
3. Call `private.initEncode(leg.settings, leg.callback)` on the leg thread. A result other than `OK` → return `FALLBACK_SOFTWARE`.
4. Call `private.setRates(leg.lastRates)`. The next `private.encode` is passed `EncodeInfo(arrayOf(VideoFrameKey))`.
5. Emit probe `leg.detach` (§4.9). A detached leg never rejoins a group in that call; this keeps the logic simple, and a new call starts fresh.

### 4.7 Sender tuning when sharing is on

`VideoStreamEncoder`'s own adaptation (frame dropping under `MAINTAIN_RESOLUTION` or `BALANCED`, resolution shedding under `MAINTAIN_FRAMERATE`) acts **per leg**. That makes legs submit different frames or sizes and defeats sharing. When `sharedVideoEncoding` is on **and** the session is a group call **and** the sender carries the camera:

- Add `val disableDegradation: Boolean = false` to `VideoSendTuning`.
  - Android actual: when it is true, set `parameters.degradationPreference = RtpParameters.DegradationPreference.DISABLED`. This takes precedence over `maintainFramerate` and `maintainResolution`.
  - JVM actual: log once, as the existing knobs do. The desktop has no shared encoder anyway.
- Set it from the group session where camera sender tuning is built. Find the call sites of `applyVideoTuning` in `FlashGroupCallSession.kt` and record them in the explain-back.
- `SharedLegEncoder.getScalingSettings()` returns `VideoEncoder.ScalingSettings.OFF`, so libwebrtc's quality scaler does not resize one leg. (Only group-call legs get a `SharedLegEncoder`, §4.2.)
- **Methods `SharedLegEncoder` must implement** (checked against `org.webrtc.VideoEncoder` in AAR 125.6422.05): `initEncode`, `release`, `encode`, `setRateAllocation(BitrateAllocation, Int)` (the group target uses `BitrateAllocation.getSum()`), `setRates` (default calls `setRateAllocation`; override it so `RateControlParameters` fps is kept), `getScalingSettings` (OFF), `getImplementationName` (`"FlashShared(" + inner name + ")"`), `getEncoderInfo` (forward the inner hardware encoder's value: `HardwareVideoEncoder` returns `EncoderInfo(2, false)`, alignment 2, and the interface default of 1 would be wrong), `getResolutionBitrateLimits` (forward the inner value), `isHardwareEncoder` (true), `createNative` (not overridden: it is a Java encoder). `VideoEncoderFallback` extends `WrappedNativeVideoEncoder` with final methods, so wrapping it as in §4.2 is fine.
- **Resolution changes stay with our governors.** `CallQualityGovernor` (per leg, `scaleResolutionDownBy`) and the receiver's requested height (`GroupVideoRouter`) still apply. A leg that changes size re-initialises its encoder and moves to the group for its new key (rule 1). **That split is intended:** a struggling receiver gets its own smaller encode, and everyone else keeps sharing.
- **Screen share** (ADR-102) is a separate track and size, so it forms its own group. No special code is needed, but E4 verifies it.

### 4.8 Flag and settings

- **Android setting:** `FlashSettingsDataStore` (`core/persistence/src/androidMain/.../settings/FlashSettingsDataStore.kt`, test in `core/persistence/src/androidHostTest/`) key `shared_video_encoding` (Boolean). It is **false** in E2 and E3 and becomes **true** in E4 (an explicit stored value still wins, as with `groupSwarmEnabled`). Find `groupSwarmEnabled` in `FlashSettingsDataStore` and copy its pattern, including the test in `FlashSettingsDataStoreTest`.
- **Host wiring:** `DiscoveryEngineHolder` collects the setting and sets `FlashWebRtcEngine.sharedEncoding?.enabled`. A change affects encoders created **after** it, so a call in progress keeps its current mode.
- **UI:** Settings → the calls section (find where "Prioritise voice" lives, `FlashSettingsScreen.kt`, and add the row next to it). Android only: `FlashSettingsModel` gets `sharedVideoEncodingAvailable: Boolean` (default false); Android sets it true, the desktop leaves it false, and the row is hidden when it is false.

| String id | Text |
|---|---|
| `settings_shared_video_title` | Encode video once in group calls |
| `settings_shared_video_subtitle` | Uses less battery and heat in group video calls. Turn off if someone's video freezes. |

### 4.9 Probe namespace `call.sharedenc`

Register these in `docs/testing/PROBES.md` before E2 emits them. Leg and group ids are local counters (`g1`, `l3`); **never peer ids**.

```text
call.sharedenc event=group.open group=g1 codec=H264 size=960x540 fps=24
call.sharedenc event=leg.join group=g1 leg=l2 legs=2
call.sharedenc event=leg.miss group=g1 leg=l2 misses=1
call.sharedenc event=leg.detach group=g1 leg=l2 reason=MISS|WEAK|SIMULCAST|INIT
call.sharedenc event=key group=g1 reason=join|miss|request|first
call.sharedenc event=leg.pause group=g1 leg=l2
call.sharedenc event=frame.drop group=g1 reason=no_output|expired|age
call.sharedenc event=group.close group=g1 encodes=… deliveries=…
call.sharedenc event=stats group=g1 legs=3 encodes=720 deliveries=2160 keys=4 forcedKeys=1 misses=0 detached=0 copyKiB=8810 cacheHits=1440
```

`deliveries / encodes` is the sharing ratio: with 3 legs it should be about 3.

## 5. Phase E0: baseline (owner device session; no product code)

**Purpose:** spec phase zero. There are no device numbers today, so E3 has nothing to compare against until this runs.

**Agent work (no device needed):**

1. Write `tools/call-bench/sample.ps1`. Parameters: `-Serial <adb serial>`, `-Package com.transfer.flash`, `-Seconds 600`, `-Out <csv>`. Every 10 s it appends one CSV row:
   - `utc`;
   - `cpuPct`, from `adb -s $Serial shell top -b -n 1 -p <pid>`, `%CPU` column. State in the header that 100 % = one core;
   - `encoders`, the count of `Encoder` component lines for video MIME types in `adb shell dumpsys media.codec`. Read the actual output on the V760 first, write the parsing to match it, and paste a sample in the script's comment;
   - `thermalStatus`, from `adb shell dumpsys thermalservice`, line `Thermal Status:`;
   - `batteryTempC` and `batteryPct`, from `adb shell dumpsys battery`.

   Use PowerShell 5.1 syntax: no `&&`, no ternary.
2. Write `tools/call-bench/README.md` with the scenarios below and the exact commands.
3. Confirm that `CallDiagnostics` (`CALL_DIAG`) already logs per-leg outbound `encoderImplementation`, `framesEncoded` and `qualityLimitationReason`. If any of these is missing, add it to the existing `CALL_DIAG` stats line (no new namespace), with a unit test on the formatter.

**Scenarios (always the same):**
- **S1:** a group video call between 3 phones and the Windows desktop. All cameras on, all tiles visible, on the same 5 GHz Wi-Fi, screen brightness 50 %, phones above 50 % battery and not charging, 10 minutes. The phone under test is the **V760**; repeat with the Infinix X6882B.
- **S2:** a 1:1 video call V760 ↔ Infinix, 10 minutes, same conditions.
- Repeat each scenario 3 times. Record the median and p95 per column.

**Exit:** `logs/experiments.md` **EXP-148**, "Group call encode baseline", with a table: device, Android version, scenario, run, negotiated codec per leg, encoder count, median and p95 CPU, max thermal status, battery temperature start and end, battery drop. The raw CSVs go under `docs/testing/measurements/2026-12-xx-shenc-baseline/`. Mark `SHENC-01` done.

## 6. Phase E1: policy and tests (host only)

**Code:** `SharedEncoderKey`, `SharedEncoderPolicy` and `SharedEncoderStats` (§4.1, §4.5, §4.9) in commonMain.

**API shape** (adapt names, keep semantics):

```kotlin
internal class SharedEncoderPolicy(private val clock: () -> Long) {
    fun onLegInit(leg: LegId, simulcastStreams: Int, groupHasEncoded: Boolean): LegInitDecision // JOIN, JOIN_SUPPRESSED, DETACH(SIMULCAST)
    fun onSubmit(leg: LegId, ts: Long, wantsKey: Boolean): SubmitDecision                       // ENCODE_NEW(type) / DELIVER_CACHED / WAIT / MISS
    fun onEncoded(ts: Long, type: FrameKind, waiters: List<LegId>): List<Pair<LegId, Boolean>>  // deliver or skip, per leg
    fun onRates(leg: LegId, bitrateBps: Long, fps: Double): RatesDecision                        // APPLY(target, fps) / KEEP / DETACH(WEAK) for that leg
    fun onLegRelease(leg: LegId): ReleaseDecision                                               // KEEP / CLOSE_GROUP
}
```

**Tests** in `core/calling/src/commonTest/kotlin/com/transfer/flash/core/calling/sharedenc/SharedEncoderPolicyTest.kt`, run by both `:core:calling:jvmTest` and `:core:calling:testAndroidHostTest`. One test per line:

1. The first frame of a group is KEY; the second is DELTA.
2. A key request from any leg makes the next new frame KEY.
3. A second key request inside 500 ms is deferred to the first frame at or after 500 ms, never dropped.
4. Exactly at 500 ms, the frame is KEY (boundary).
5. A joining leg is suppressed and the next frame is a forced KEY.
6. A suppressed leg is not given DELTA frames.
7. A suppressed leg is given the KEY and becomes JOINED.
8. A miss (encoded T1 not submitted by the leg) suppresses it and forces a key.
9. Two misses inside 10 s detach; two misses 10 001 ms apart do not.
10. A late submit (older than the last encode, not cached) is a miss.
11. A cached frame is delivered to a late leg exactly once.
12. Rates: the target is the minimum over legs with bitrate greater than 0; zero-bitrate legs are ignored; all zero → KEEP.
13. A 4 % change → KEEP; a 6 % change → APPLY; an fps change → APPLY.
14. Weak leg: at 0.49 × median for 10 s → DETACH(WEAK); at 0.51 → no; at 9 999 ms → no; with 2 legs → never.
15. Simulcast 2 → DETACH(SIMULCAST) at init.
16. Releasing the last leg → CLOSE_GROUP; releasing others → KEEP.
17. Key equality: the same codec with H.264 params in a different order is equal; different `packetization-mode` is not equal.
18. Load: 7 legs × 3 000 frames with random submit order inside a 3-frame jitter. No leg is ever given a DELTA after a miss without a KEY first. This is the invariant; check it with a model in the test.
19. The stats line format matches the golden string in §4.9.

**Exit:** both test tasks are green, and the explain-back plus phase report are in §11.

## 7. Phase E2: Android implementation (flag off by default)

**Code:** §4.1–§4.4 and §4.6–§4.8 in full.

**Host tests** in `core/calling/src/androidHostTest/...` (check the source-set name in `core/calling/build.gradle.kts` and record it):
- **Fake inner encoder.** A Kotlin `class FakeHwEncoder : VideoEncoder` that:
  - records the calling thread of every method and fails the test if two threads ever call it (this mimics `encodeThreadChecker`);
  - "encodes" by producing an `EncodedImage` whose buffer holds the timestamp bytes, using a type chosen by the test;
  - delivers it on a separate "output" thread.
- **Fake frames.** A `VideoFrame.Buffer` fake implementing `getWidth`, `getHeight`, `toI420` (throws, unused), `cropAndScale` (throws), `retain` and `release` with a counter. **Check that every retain has a matching release at the end of every test.**
- **Fake software factory** returning a recording encoder.

Tests:
1. Three legs, 300 frames: 300 inner encodes and 900 deliveries. Every delivery's `captureTimeNs` matches the frame submitted.
2. Every buffer reference count returns to 0 after the legs release.
3. The inner encoder is only ever called from the group executor thread.
4. A leg submitting from 3 different threads concurrently gets no deadlock: run with a 10 s timeout and 50 repetitions.
5. An inner `initEncode` failure → the first leg's `initEncode` returns the failure status and no group is left registered.
6. Detach-by-miss produces a private encoder whose first frame is KEY.
7. With `enabled = false`, `createEncoder` returns the pass-through encoder (assert the class).
8. A codec the hardware factory does not offer → pass-through.
9. A third group → pass-through (`MAX_GROUPS`).
10. Releasing legs in every order (permutations of 3) closes the group exactly once.
11. A copy is made even when `image.buffer` is a read-only or position-shifted `ByteBuffer`: the payload bytes match.

Before writing these tests, confirm in the explain-back that the AAR's `classes.jar` is on the host-test classpath (Android unit tests include it) and that `EncodedImage` and `VideoFrame` load without native code. If they don't, use Robolectric only if it is already a dependency of the module; otherwise stop and ask.

**Device smoke** (owner session, SHENC-02..05): turn the flag on in Settings and repeat S1 and S2 once. Look for `call.sharedenc event=stats` with `deliveries/encodes ≈ legs`, no `leg.detach` on stable Wi-Fi, and video on every tile.

**Exit:** host tests green; `:app:assembleDebug` green; `:core:calling:jvmTest` and the Android host test green; flag default false; probe registered; device smoke results recorded, or the SHENC items left TODO with that stated.

## 8. Phase E3: device gate (owner session)

Repeat S1 and S2 three times each with the flag on, then compare against EXP-148. Record the result as **EXP-149**.

| Check | Pass condition | If it fails |
|---|---|---|
| Encoder count (S1, V760) | `dumpsys media.codec` shows 1 camera video encoder while 3 peers watch (2 if one peer asked for 360p) | ERROR entry; leave the flag off |
| Sharing ratio | `deliveries/encodes` ≥ 2.7 with 3 watching legs | Investigate misses (probe) |
| Detaches | ≤ 1 `leg.detach` per leg per 10 min on stable Wi-Fi | Tune `MISSES_BEFORE_DETACH` only with an ADR amendment |
| Visual | Owner sees no smearing or green blocks on any receiver; receivers' `pliCount`/`firCount` (CALL_DIAG) ≤ baseline + 20 % | ERROR entry; flag off |
| CPU (S1, V760) | Median process CPU ≥ 15 % below EXP-148 | Record the real number and ask the owner. Do not lower quality to reach it (spec §12) |
| 1:1 (S2) | CPU and quality not worse than EXP-148 (± 5 %) | Have the factory skip sharing until a second leg exists (ADR amendment), retest |
| Heat | Max thermal status not higher than the baseline | Record |
| Lifecycle | 20 join/leave cycles in one call: no leaked encoder in `dumpsys media.codec` after the call; no crash | ERROR entry |

**Exit:** EXP-149 written, `SHENC-06..08` updated, and the ADR-393 status set to ACCEPTED (gate passed) or REJECTED (with the measured reason; the flag stays off and the code stays, inert).

## 9. Phase E4: default on, caps, screen share

Only after E3 passes:
1. Flip the default of `shared_video_encoding` to true. An explicit opt-out still wins (test).
2. **Send caps** (`GroupVideoRouter.kt:52-97`): with sharing, a HIGH-tier phone could serve more watchers for the same CPU, **but upload bandwidth is unchanged**: each leg still sends its own bytes. Do **not** raise caps in this phase without an EXP that measures upload on 2.4 GHz and 5 GHz. If the owner wants higher caps, write an ADR-098 amendment with the measurement.
3. **Screen share:** run SHARE-01/02 with sharing on and confirm a separate group with `size=` matching the share. Record SHENC-09.
4. Update `docs/ui/calling-ui.md` if the settings row text changed, and update `docs/decisions.md` ADR-393 with "Default on since <date>".

**Exit:** SHENC-09/10 recorded, defaults flipped, progress and handoff updated.

## 10. Risks and what to do if they happen

| Risk | Sign | Response |
|---|---|---|
| libwebrtc remaps capture timestamps per leg | Low `framesSent` on legs versus deliveries; "unexpected frame" in logcat from `VideoEncoderWrapper` | Stop. ERROR entry. Do not ship |
| Vendor encoder rejects a second `initEncode` after `release` on the same thread | `initEncode` error in the probe | A new group creates a new inner encoder; never reuse one |
| `degradationPreference = DISABLED` causes stalls on a weak network | Receivers freeze; the pacer queue grows (`CALL_DIAG` send delay) | Rely on rule W (weak leg detach); if not enough, ADR amendment to use `BALANCED` and accept more detaches |
| One leg's PLI storm forces keys for all | Key rate in stats > 2/s | Raise `KEYFRAME_MIN_INTERVAL_MS` to 1 000 with an ADR amendment |

## 11. Implementation log

(Empty. Each phase writes its explain-back here before code and its report after, per the quality contract §2 and §7.)

### Plan review 2026-12-07 (independent reviewer; fixed in this plan)
Fixed: setCaptureTimeMs overwrite (§4.4), in-flight expiry and NO_OUTPUT (§4.4a), paused legs (§4.4b), sharing limited to group calls so 1:1 keeps the quality scaler (§4.2), the full method list (§4.7), probe vocabulary incl. `event=key reason=join` (§4.9), FlashWebRtcEngine line numbers, settings file location, CallLoadGovernor scope, both applyVideoTuning call sites.
