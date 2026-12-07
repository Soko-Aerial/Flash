# Desktop 1:1 video call log review and CPU/GPU cost (2026-12-01)

Status: **read-only diagnosis.** No product code was changed and nothing was built or run. The input is one desktop
log the owner pasted on 2026-12-01. It covers start-up, a hub refusal, LAN reconnect, file receives and a 38 s 1:1
video call to phone `adb2d87d`. The log has **no timestamps**, so every "how often" below is an inference from line
order. Owner report: "in one on one video call it's taking a lot of CPU, like full, and like GPU 50%".

Labels: **VERIFIED** means the code was read and it does what is claimed. **SUSPECTED** means the claim is
consistent with the log and the code but was not proven by a run.

New errors: ERROR-1092 .. ERROR-1099 in `logs/errors.md`. All are `Status: OPEN`.

---------------------------------------------------------------------------------------------------

## 1. Summary, ranked by impact

| Rank | Finding | Label | Severity | Error |
|------|---------|-------|----------|-------|
| 1 | The desktop always calls on the HIGH tier: it asks for 1080p30 and encodes 720p30 VP8 **in software** at 2.5 Mbit/s. It has no hardware classification, and the VP8-only rule blocks any hardware codec. This is the largest fixed CPU cost of a call. | VERIFIED default; cost SUSPECTED | High (owner-visible) | ERROR-1093 |
| 2 | Incoming phone video plays at only 3.6-10 fps at 540p/720p on a clean link (rtt about 10 ms, bwe about 4.5 Mbit/s, 0 loss). The pattern points at the **phone's sender**. The desktop diagnostics cannot prove which side, because they log no `framesReceived`. | SUSPECTED | High (call quality) | ERROR-1099 |
| 3 | A hub group member the directory cannot see is classed `NOT_PUBLISHED`. That turns the whole group into `LEGACY_MEMBERS_PRESENT` and blocks **every** hub group send. The user is told the cause is an "older app or offline sync". | VERIFIED | Medium | ERROR-1096 |
| 4 | Every video frame rebuilds a CPU Skia raster image, which is uploaded to the GPU again when drawn. Each new frame from either sink also redraws the whole Compose window, about 30 times a second from the local preview alone. This is the most likely source of the GPU load. | Mechanism VERIFIED; share of GPU SUSPECTED | Medium | (in ERROR-1093) |
| 5 | `avDrift` is 1000x too large: W3C `estimatedPlayoutTimestamp` is in milliseconds, but the code treats it as seconds. The unit test encodes the same mistake. | VERIFIED | Medium (misleading diagnostics) | ERROR-1092 |
| 6 | ICE gathers host candidates on the VirtualBox and Hyper-V adapters and sends them to the phone. The STUN pings from those sockets fail with WSAENETUNREACH (10051). Discovery already filters these adapters (DR5); calling does not. | VERIFIED | Low-Medium (noise; leaks VM subnet addresses to the peer) | ERROR-1094 |
| 7 | `FlashVideoProfile.startBitrateKbps` is never used. libwebrtc starts at its default 300 kbit/s, below the 600 kbit/s floor this code sets. Result: "start bitrate smaller than min bitrate" and a blurry first seconds of video. | VERIFIED | Low | ERROR-1095 |
| 8 | One refused hub file logged `hubfile.ticket.dropped reason=failed` ten times. | SUSPECTED repeated give-up | Low | ERROR-1097 |
| 9 | Every non-ASCII character in the desktop log (`—`, `·`) prints as `∩┐╜`. | SUSPECTED console charset | Low (cosmetic) | ERROR-1098 |

Not defects, explained in section 2: `Unable to set playout device`, `Attempt to set Windows AEC with recording
already initialized`, the HDMI monitor chosen as speaker, `Frame scheduled out of order`, one SRTP replay drop,
`Native object was not deleted`, the PSNR histogram lines, `rotation=270`, 1080p asked but 720p opened, the
`UNEXPECTED_DIRECTION` line, `hubfile.download step=discard`, the stale-route redials and the empty sweep.

The `chat.path path=none` lines and the refused hub file at start-up are the cross-department relay problem.
`docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md` covers it, and finding 3 belongs to that plan's Phase 4. Notably, the
org sync logged `membersCount=0` while `hub.ui.snapshot people=6`.

---------------------------------------------------------------------------------------------------

## 2. WebRTC native warnings, one by one

### 2.1 `stun_port.cc:324 ... Net[VirtualBox:192.168.56.x] ... failed with error 10051` (and Hyper-V 172.18.112.x)

- **Meaning.** Error 10051 is WSAENETUNREACH. libwebrtc opened a UDP socket on each virtual adapter, gathered a host
  candidate there, and tries to ping the phone's `192.168.0.x` candidates from it. No route exists. `C--I` means
  the pair is inactive, and the call ran on the Wi-Fi pair (`path=host/host`). It keeps retrying for the whole
  call: about 40 lines in 38 s.
- **Code.** VERIFIED: no adapter filter on the call path.
  - `third_party/webrtc-kmp/webrtc-kmp/src/jvmMain/kotlin/com/shepeliev/webrtckmp/RtcConfiguration.kt:8-14`
    maps only bundle, certificates, ICE servers, transport policy and rtcp-mux.
  - `core/calling/.../CallCoordinator.kt:295-304` builds `RtcConfiguration` with no network option.
  - A repo-wide grep for `networkIgnoreMask`/`VirtualAdapters` in `core/calling` and the fork found nothing.
  - Discovery has the filter (`core/discovery/src/jvmMain/.../net/VirtualAdapters.kt`, ADR "DR5"), but calling never
    uses it.
- **Effect.**
  - Log noise and a few wasted packets.
  - The phone receives the desktop's VM host-only and Hyper-V addresses in its ICE candidates, a small privacy leak.
  - On a machine whose only working adapter is virtual, a blanket filter would break calls. Any fix must keep DR5's
    "never empty" fallback.
- **Fix.**
  - (a) If webrtc-java exposes `PeerConnectionFactory` options with a network-ignore mask or adapter-type filter
    (check the bundled version's API; not verified here), set it to ignore VPN/loopback, or better, filter by name.
  - (b) Otherwise, drop outgoing `IceCandidate`s whose address is on an adapter `VirtualAdapters` classifies as
    virtual, unless every adapter is virtual. Do this where the session hands local candidates to signaling.
- **Verify.** Run one desktop call with the VirtualBox and Hyper-V adapters up. Pass: no `10051` lines; the
  `CALL_DIAG` path is still `host/host`; and the candidates the phone logs contain no `192.168.56.`/`172.18.` address.

### 2.2 `adm_helpers.cc:44: Unable to set playout device`

- **Meaning.** At voice-engine start, libwebrtc's `adm_helpers::Init` calls `SetPlayoutDevice(default)`. Our ADM was
  already selected **and initialised** before the factory was built, and set-after-init fails, so libwebrtc keeps
  the device we initialised.
- **Code.** VERIFIED, by design: `third_party/webrtc-kmp/.../WebRtc.kt:204-218` selects and initialises both
  directions pre-factory. ERROR-060/061 explain why re-selecting later is impossible.
- **Effect.** None. The device in use is the one our code chose.
- **Severity.** Not a defect.

### 2.3 `audio_device_core_win.cc:3347: Attempt to set Windows AEC with recording already initialized` (x2)

- **Meaning.** libwebrtc tries to switch the Windows built-in (DMO) echo canceller on or off. Because recording is
  already initialised (same cause as 2.2), it is refused.
- **Effect.** Echo cancellation comes from the WebRTC software APM, since `audioProcessing` is null and the factory
  builds its default (`WebRtc.kt:58-60`, `DesktopMain.kt:642` sets only logging). That is the intended path.
- **Severity.** Not a defect, as long as echo cancellation works in practice; the owner's call showed no echo
  complaint. Worth one acoustic check: speakers, not headphones.

### 2.4 Playout device = `MS3463 (Intel(R) Display Audio)`

- **Meaning.** The ADM plays through the monitor's HDMI/DisplayPort audio.
- **Code.** VERIFIED: it uses `MediaDevices.getDefaultAudioRenderDevice()` (`WebRtc.kt:207`), the Windows default
  render device at the moment the factory was first built. So the monitor was the Windows default output (or the
  default communications device, depending on webrtc-java's mapping; not verified). Recording used the Windows
  default `Microphone Array (Realtek)`.
- **Effect.** If the owner expected laptop speakers or Voicemeeter, the call plays on the monitor. Selection is
  pre-factory-only, so changing the Windows default mid-session has no effect until the app restarts (ERROR-061).
- **Severity.** Not a defect; a product gap if the owner wants an in-app speaker choice.

### 2.5 `goog_cc_network_control.cc:353: start bitrate smaller than min bitrate` and `Estimated available bandwidth 300 kbps is below configured min bitrate 649600 bps`

- **Meaning.** The congestion controller starts at its default 300 kbit/s, below the minimum it was given.
- **Code.** VERIFIED.
  - The video floor is `FlashVideoProfile.HIGH.minBitrateKbps = 600`
    (`core/common/.../perf/FlashVideoProfile.kt:99-106`), applied as `encoding.minBitrate`
    (`core/calling/.../FlashCallSession.kt:1676`, `RtpSenderTuning.jvm.kt:42`). libwebrtc adds the audio stream and
    overhead to reach 649.6 kbit/s.
  - `startBitrateKbps = 1_200` is declared but never read: a grep for `startBitrateKbps`/`x-google` outside the
    profile file finds only comments.
  - `CallSdp.enforceVp8Only` strips every video `a=fmtp:` line (`CallSdp.kt:141-149`), because a fmtp line breaks
    the VP8 decoder lookup (OPT-O11-05). So `x-google-start-bitrate` cannot be used, and the documented "seeds the
    bandwidth estimate" never happens.
- **Effect.** The first CALL_DIAG shows `bwe=300kbps` while the encoder is told not to go below about 650. The first
  seconds are starved or overshoot, then it recovers: bwe was 4088 kbit/s 5 s later.
- **Fix.** Pick one:
  - drop the field;
  - set the start rate where it can be honoured (the transceiver/sender setup, if webrtc-java exposes a start
    bitrate, or `RTCConfiguration`/factory field trials; check the API);
  - lower the HIGH floor during the first seconds.

  The field's KDoc must stop claiming an effect it does not have.
- **Verify.** First `CALL_DIAG` of a call: `bwe` at or near the chosen start rate; the warning is gone.

### 2.6 `video_render_frames.cc:75: Frame scheduled out of order` (17 in a burst at about 10-11 s, 1 at about 3 s)

- **Meaning.** The receive-side render scheduler got a frame whose render time is earlier than the last one
  scheduled. The jitter buffer re-timed frames after a jump in its timing estimate, and it drops the late ones.
- **Evidence.** The burst coincides with incoming `jitter` going from 48 to 29 ms and `jb` going from 111 to 168 ms
  (audio). It sits inside the low-fps episode of finding 2.7.
- **Severity.** Symptom, not a cause. It follows irregular frame arrival from the sender (see 3.2).

### 2.7 `srtp_session.cc:319 Failed to unprotect SRTP packet, err=9`

- **Meaning.** libsrtp error 9 is `srtp_err_status_replay_fail`: a duplicate (already-seen) packet, typically a
  network duplicate or a retransmission that arrived twice. It happened once in the call.
- **Severity.** Not a defect.

### 2.8 `JNI_AudioTrackSource.cpp:33` / `JNI_VideoDeviceSource.cpp:133: Native object was not deleted. A reference is still around somewhere.`

- **Meaning.** webrtc-java prints this when `dispose()` drops the Java side's reference and the native object still
  has another holder.
- **Code.** VERIFIED: on stop, `LocalAudioStreamTrack.onStop()` (`third_party/.../LocalAudioStreamTrack.kt:14-16`) and
  `LocalVideoStreamTrack.onStop()` (`LocalVideoStreamTrack.kt:79-83`) dispose the **source** while the native track
  (and the sender, until `PeerConnection` disposal at `PeerConnection.kt:136-199`) still holds it. The fork's own
  comment says this is intentional: "the track keeps what it needs, so dropping ours on stop frees the source with
  the track".
- **Severity.** SUSPECTED benign; one line per call, not per frame. To prove there is no leak: run 10 calls in a row
  and watch native memory and the "Native object was not deleted" count. Pass: memory is flat and the count stays
  at 2 per call, not growing per frame.

### 2.9 `send_statistics_proxy.cc: Failed to create histogram for WebRTC.Video.Psnr.*`

- **Meaning.** At sender teardown, libwebrtc tries to record UMA histograms. The build has no metrics backend. The
  PSNR values (Y 42.1 dB) are fine.
- **Severity.** Not a defect.

---------------------------------------------------------------------------------------------------

## 3. Metrics that look wrong

### 3.1 `avDrift=1185000ms` (later 103000 .. 426000)

VERIFIED unit bug.

- `CallDiagnostics.kt:145-148` passes `estimatedPlayoutTimestamp` of the inbound audio and video streams to
  `CallQualityMath.avDriftMs` (`CallQualityMath.kt:56-59`). That function multiplies by 1000 as if the values were
  seconds.
- The W3C `RTCInboundRtpStreamStats.estimatedPlayoutTimestamp` is a `DOMHighResTimeStamp`, i.e. **milliseconds** (an
  NTP-epoch time).
- So 1185000 "ms" is really 1185 ms, and the later values are 103-426 ms. A gap of hundreds of ms is plausible here
  (the video ran at 4-7 fps, audio `jb` was 111-526 ms), but it still overstates true lip-sync error: the two
  timestamps are sampled from different streams at slightly different moments.
- `CallQualityMathTest.kt:54-56` asserts the seconds interpretation, so the test protects the bug.
- **Fix.** Treat the inputs as ms, update the test with a spec-shaped input (e.g. `3.9e12` ms), and rename the
  parameters.
- **Verify.** A normal call shows a two- or three-digit `avDrift` value.

### 3.2 Incoming video at 3.6-10 fps while the link is clean

Evidence from the log:

| CALL_DIAG `vin` | fps | dec | jitter | kbps |
|---|---|---|---|---|
| 640x360 | 10.0 | - | 48 ms | - |
| 640x360 | 23.6 | 1.9 ms | 29 ms | 907 |
| 640x360 | 31.4 | 2.5 ms | 12 ms | 1106 |
| 960x540 | 7.0 | 5.5 ms | 96 ms | 737 |
| 960x540 | 3.6 | 10.3 ms | 150 ms | 1276 |
| 1280x720 | 6.0 | 9.9 ms | 103 ms | 2015 |
| 1280x720 | 4.0 | 15.7 ms | 158 ms | 1984 |

- The whole time: rtt 7-23 ms, bwe 4.4-4.6 Mbit/s, `lost=0`, `pli=0`, `dropped=0`, `freezes` 1.
- Matching `CALL_RENDER` for the remote track: `in=` equals the decode rate (5.1, 3.7, 6.2, 4.1 fps) with
  `dropped=0`, so the desktop sink is not throwing frames away.

Reading:

- The fps collapse begins exactly when the **phone raised its send resolution** (360p to 540p to 720p). From then
  on, the bytes per second stay high (about 2 Mbit/s) while frames per second fall to 4-6, meaning each frame is
  large and they arrive rarely and irregularly (jitter 100-160 ms on a 10 ms link).
- That is the signature of the **sender** (phone) delivering few frames: camera or encoder CPU limit, or the
  phone's own adaptation. It does not look like a desktop receive bottleneck: decoding at 10-15 ms per frame could
  sustain about 60 fps, and the sink drops nothing.
- The phone's own `CALL_DIAG vout` line (with `limit=cpu|bandwidth|none`, its encoder, its encode ms and its fps)
  would settle it. That log was not provided.
- **Gap (VERIFIED).** `CallDiagnostics.kt:60` takes the rate from `framesDecoded` only. It never logs
  `framesReceived`, `framesDropped` vs received, `totalInterFrameDelay` or `framesAssembledFromMultiplePackets`, so the
  desktop alone cannot tell "the phone sent 4 fps" from "the desktop received 25 and decoded 4". Add `framesReceived`
  (and per-interval received fps) to the `vin` part.
- A second SUSPECTED contributor: `RtpSenderTuning` on the phone uses `MAINTAIN_FRAMERATE` (per its KDoc,
  `FlashCallSession.kt:1648-1653`), which should hold fps and drop resolution. The observed behaviour (resolution up,
  fps down) contradicts that. Either the preference did not apply on the phone, or the bottleneck is upstream of the
  encoder (camera delivering few frames at the higher size, e.g. low light auto-exposure, or a Transsion camera HAL).
  The phone's `cam` fps in its `CALL_DIAG` will show which.
- **Verify.**
  1. Repeat the call and capture **both** logs.
  2. On the phone, look at `vout ... fps limit=` and `cam ... fps`.
  3. On the desktop (after the diag fix), compare `vin` received fps with decoded fps.
  4. Then repeat in good light to rule out camera exposure.

### 3.3 `rotation=270` on the remote track

- Expected: an upright phone sends landscape buffers tagged with a rotation, and the desktop canvas turns them
  (`ui/callui/src/jvmMain/.../FlashCallVideoSurface.jvm.kt:62-66, 115-145`). VERIFIED.
- The conversion is done on the unrotated buffer and Skia rotates at draw time. Correct and cheap.
- Not a defect.

### 3.4 Asked 1920x1080@30, camera opened 1280x720@30

- The integrated camera offers no 1080p mode, so the enumerator snapped down, as `FlashVideoProfile`'s KDoc says it
  should (`FlashVideoProfile.kt:24-26`).
- Not a defect, but it means "HIGH" on this laptop is really 720p30 software VP8, which is still the main encode
  cost (section 4).

---------------------------------------------------------------------------------------------------

## 4. Why a 1:1 video call costs so much CPU and GPU on the desktop

### 4.1 What the log measured

| Metric | Values | Source |
|--------|--------|--------|
| Process CPU | `cpu=137%core (17% of 8 cores)`, then 256 % (32 %), 209 % (26 %), 195 %, 196 %, 222 % (28 %) | `CALL_DIAG proc` |
| Outgoing encode | 1280x720, 27-30 fps, `enc=libvpx` (software VP8) at **16.8-21.4 ms per frame**, about 2.5 Mbit/s, `limit=bandwidth` then `none` | `CALL_DIAG vout` |
| Incoming decode | `dec=libvpx` 2-16 ms per frame at 4-31 fps | `CALL_DIAG vin` |
| Local preview conversion | 1280x720 to 150x84 at 27-30 fps, `convertMs` 0.4-1.3 | `CALL_RENDER` |
| Remote conversion | 640x360 to 960x540 to 990x556 (scaled for a 1920x991 target), `convertMs` 1.1-8.6, at the incoming 4-26 fps | `CALL_RENDER` |

- The process used about 1.4-2.6 logical cores, i.e. 17-32 % of the machine. The log does **not** show the machine
  "full". If Task Manager showed near-100 % total, the rest came from outside the JVM. Candidates, none verified:
  - the Windows Camera Frame Server (camera format conversion);
  - `audiodg.exe`, which with Voicemeeter's many virtual endpoints can be costly;
  - `dwm.exe` composing the window;
  - a laptop at reduced clock (power plan or heat), where the same work shows as a higher percentage.

  Measure per-process: Task Manager "Details" tab, sorted by CPU, during a call.

### 4.2 Where the JVM CPU goes, ranked (estimates from per-frame times; not profiled)

1. **Software VP8 encode of 720p30: about 0.5-0.65 cores.**
   - Calculation: 16.8-21.4 ms per frame x 30 fps = 504-642 ms of encoder time per second.
   - Cause (VERIFIED):
     - the desktop tier defaults to HIGH with no classification (`desktop/.../DesktopEngine.kt:1524, 2146`,
       `DesktopMain.kt:339`: `performanceMode ?: FlashPerformanceMode.HIGH`);
     - HIGH is 1080p30 at 600-2500 kbit/s (`FlashVideoProfile.kt:99-106`);
     - the stack is **VP8 only** (`CallSdp.enforceVp8Only`), so no hardware encoder could be chosen even where the
       GPU has one. libwebrtc's VP8 here is libvpx, software.
   - The jvm sender tuning cannot set degradation preference or pacer priority (log line
     `desktop webrtc backend: pacer priority and degradation preference are not exposed`, `RtpSenderTuning.jvm.kt:58`).
2. **Camera capture and conversion to I420: SUSPECTED 0.1-0.3 cores**, not measured. The webcam usually delivers MJPEG
   or YUY2 and webrtc-java converts every frame at 720p30 before encoding. Part of this cost may sit in the Windows
   Camera Frame Server process rather than the JVM.
3. **Per-frame conversion and allocation in the video sink** (`FlashCallVideoSurface.jvm.kt:273-337`, VERIFIED):
   - `cropAndScale` (libyuv) to tile size, then `VideoBufferConverter.convertFromI420` into a reused byte array:
     good, no JVM garbage per frame;
   - **then `SkiaImage.makeRaster(info, bytes, w*4)`, a new native Skia image per frame**, a full copy (about 2.2 MB
     for 990x556, about 50 KB for the preview) plus a native allocation and free per frame;
   - the remote conversion runs on WebRTC's decode/render thread (comment at line 170), at 1-8.6 ms per frame, so
     at 30 fps it would cost up to 0.25 cores. In this call the incoming rate was low, so it was small;
   - the preview's 30 fps x about 1 ms is small.
4. **Compose recomposition and draw, on the UI thread, about 30-60 times a second.**
   - Each converted frame bumps `frameTick`, a snapshot state written from the WebRTC thread (`frameTick.longValue++`,
     line 330), which invalidates the Canvas draw.
   - The local preview alone does this 30 times a second, for a 150x84 tile.
   - The draw itself is cheap, but Compose Desktop renders and presents the **whole window** for every frame in which
     anything was invalidated (Skiko has no partial-damage present on Windows; SUSPECTED, behaviour of the
     framework, not read in this repo).
   - So the full 1920x991 scene, with every layer, gradient and text behind the call, is redrawn and presented 30+
     times a second. This costs both CPU (scene replay, Skia command recording) and GPU.
5. **WebRTC audio processing, Opus, stats polling: small.** A 1 s `getStats` loop plus a 5 s `CALL_DIAG` builds
   Java maps of every stat. It is unmeasured and likely a few percent. The `stats shape` and `stats flow` lines
   show the per-second poll.

### 4.3 Where the GPU goes (SUSPECTED; the log has no GPU numbers)

- **Whole-window present at 30-60 Hz** (item 4 above) on an Intel integrated GPU (inferred from the Intel 8265
  Wi-Fi and Intel Display Audio), at 1920x991. The likely main share.
- **Texture upload every frame.** Each `SkiaImage.makeRaster` is a new CPU-side image, so drawing it on the
  GPU-backed surface uploads a new texture every frame (about 2.2 MB per remote frame, plus the preview). Skia
  caches by image id, and a new image per frame defeats the cache.
- **`SamplingMode.LINEAR` scaling with rotation**, done by the GPU: cheap per frame, but per full-window frame.
- **Task Manager's "GPU" column shows the busiest engine.** Camera capture via Media Foundation can use the GPU's
  "Video Processing" engine for format conversion; that would show as GPU percent and is outside our code. Check
  which engine (3D, Video Processing, Copy) is at 50 % in Task Manager's GPU graph.

### 4.4 Proposed fixes, in order of expected payoff (none measured; measure each before and after)

How to measure each change (same method every time):

- Run a 2-minute 1:1 call with the same phone, the same window size, and the phone placed so its picture is the
  same.
- Record the `CALL_DIAG proc cpu` average, the `vout enc` ms and fps, and the `CALL_RENDER` stats.
- Record the Task Manager JVM CPU and the GPU engine percentages (screenshot at 60 s).
- Log each run in `logs/experiments.md` as an EXP entry. Per AGENTS.md §23, do not claim a number not measured.

| # | Fix | Expected effect | Risk |
|---|-----|-----------------|------|
| A | Give the desktop a real tier: classify (cores, CPU model or a short encode benchmark) or default desktop calls to MEDIUM (540p24, 900 kbit/s) unless the user picks HIGH. | 540p24 is about 0.45x the pixels per second of 720p30, so roughly halves encode CPU. | Lower picture quality on strong PCs if the classifier is too cautious; keep it a setting. |
| B | Use hardware encoding where available: allow H.264 in the desktop codec preference when webrtc-java offers a hardware H.264 encoder (check the bundled version; not verified that it has one on Windows), keeping VP8 as fallback. Needs care because `enforceVp8Only` exists for a decoder-lookup bug (OPT-O11-05). | Large: encode moves to the GPU's media engine. | Interop with Android decoders, SDP changes; needs its own ADR. |
| C | Stop rebuilding a Skia image per frame: keep one `Bitmap` per surface and `installPixels`/`peekPixels` into it, or upload into one persistent GPU texture. | Removes per-frame native alloc and copy; with a persistent texture, removes the re-upload. | Thread safety between WebRTC and UI threads; must keep the ERROR-075/078 guarantees. |
| D | Cap the local preview's redraw rate (e.g. 15 fps for a 150x84 tile) and skip conversion when the tile is hidden or covered. | Halves the window presents caused by the preview. | A slightly less smooth self-view. |
| E | Move the remote conversion off the decode thread (a single-slot handoff to a worker). | Keeps the decoder from being delayed by up to 8.6 ms per frame at high fps. | One more thread; must keep "drop if busy". |
| F | Throttle `getStats` to 2 s when the stats sheet is closed. | Small. | Slower quality adaptation if adaptation reads the same stats; check first. |

---------------------------------------------------------------------------------------------------

## 5. Other lines in the log

### 5.1 `W/WS: Group frame dropped: no active session for fe91abce...` then `I/HUB: group E2EE send blocked (fail-closed) group=data-group reason=group E2EE cannot send (LEGACY_MEMBERS_PRESENT)`

- **What retries.** VERIFIED path.
  - The repository's `groupTransportSink` (`core/messaging/.../RealFlashChatRepository.kt:840-849`) tries LAN first.
  - The desktop LAN sink (`desktop/.../DesktopEngine.kt:1912-1924`) dials (`ensureSession`) and logs "dropped" when
    there is no session with `fe91abce`.
  - Because the frame is chat-level (Message, Receipt, Read or DeleteForEveryone), it then tries the hub
    (`HubChatBridge.sendGroup`, `HubChatBridge.kt:414-443`). The hub refuses because the group's E2EE state is
    `LEGACY_MEMBERS_PRESENT`.
  - The pair appears about 14 times in this log, interleaved with roughly every few `hub.online` polls. With no
    timestamps, the cadence is unknown. It is the outbox/receipt retry of one or more frames for the offline member
    `fe91abce`, not a tight loop.
- **Why the group is "legacy".** VERIFIED.
  - `HubGroupE2eeCoordinator` (`HubGroupE2eeCoordinator.kt:147-176`) marks a member `NOT_PUBLISHED` -> legacy whenever
    `sealing.statusFor(member)` is `NOT_PUBLISHED`.
  - `DirectoryHubSealing.statusFor` (`DirectoryHubSealing.kt:74-79`, `sealingStatus` at 66-73) returns `NOT_PUBLISHED`
    whenever the directory `lookup` returns **null**, including a member the desktop cannot see (hidden department,
    moved department, not in this department's listing, or a stale cache).
  - So one invisible member blocks hub delivery of every message in the group, and the disclosure text
    (`HubGroupE2eeCoordinator.kt:43-45`) blames an "older app or offline sync".
  - In this log the phone had just moved departments and the org snapshot listed `membersCount=0`, which fits.
- **Fix.**
  - Distinguish "member not visible in the directory" from "member has published no key" (a new status, e.g.
    `NOT_VISIBLE`).
  - Give it its own sentence, and decide (owner) whether an invisible member should block the group or be skipped
    for hub delivery.
  - Belongs with `docs/plans/CROSS-DEPARTMENT-RELAY-FIX.md` Phase 4 (`HubWaitReason.NOT_VISIBLE`).
  - Also: the `Blocked` branch calls `setWaiting(to, ...)` for the 1:1 recipient from a group send
    (`HubChatBridge.kt:441`). Check that a group block does not overwrite a correct 1:1 waiting reason. This was not
    traced further.
- **Verify.** A unit test in which one member's `lookup` returns null: the group state is the new status, not
  LEGACY. Then a device check with a hidden-department member.

### 5.2 `hubfile.send.claimed id=b0e4ad8a peer=adb2d87d bytes=234320 outcome=refused group=false` then 10 x `hubfile.ticket.dropped id=b0e4ad8a reason=failed`

- `outcome=refused`: VERIFIED meaning. `HubFileBinding.record` (`core/engine/.../hubfiles/HubFileBinding.kt:301-311,
  343-350`) stores the row already FAILED. The route was `NEEDS_SEALING` (no usable sealing key for the phone, i.e.
  the cross-department problem) or the hub limit was unknown.
- The ten drops: `HubFileMessages.giveUp` (`core/messaging/.../hub/HubFileMessages.kt:110-116`) deletes the outbox row
  and emits one probe per call. It is reached from `ended()` (line 76) and from the outbox drain
  (`RealFlashChatRepository.kt:7318-7321`).
- Ten emissions for one file mean either the outbox row came back nine times or `ended()` ran repeatedly. SUSPECTED;
  not traced to a cause.
- If something re-enqueues the same message id (for example a LAN retry of the attachment reusing the outbox id),
  the hub-ticket drain would delete that row each time. That would be a real interference between the LAN retry and
  the hub ticket path.
- In this log the file was later delivered by LAN (`hubfile.handover.hub_to_lan id=b0e4ad8a`, `transfer.summary ...
  completed`), so there was no user-visible loss here.
- **Verify.** A repository test: a refused hub file whose message is later re-queued must emit one `ticket.dropped`
  and must not delete a LAN outbox row.

### 5.3 `[flash-desktop] receiver rejected: UNEXPECTED_DIRECTION tid=e1ee8496...`

- VERIFIED: after this desktop finished **sending** a resumed transfer (`transfer.summary ... completed`), a late
  `Complete`/`AckBatch` frame for it reached the receive pipeline, which rejects any frame of the wrong direction
  (`core/transfer/.../chunked/ReceivePipeline.kt:136-137`).
- Android logs this as debug "Late/unmatched frame ignored" (`app/.../DiscoveryEngineHolder.kt:3332-3333`). The
  desktop prints it to stdout as a rejection (`DesktopEngine.kt:2702-2709`).
- Harmless, but the desktop wording suggests a failure. Optional fix: mirror Android's wording or level. Not filed as
  an ERROR.

### 5.4 `hubfile.download step=discard` x4 after four LAN receives

- VERIFIED expected. The phone sent four images, and the transfer continuity coordinator completed them over LAN.
  The hub binding then discards the duplicate hub download records (`HubFileBinding.kt:595-606, 811-818`;
  `HubFileTransfers.kt:227-236`).
- Side note: it means the phone **also** started hub uploads for files LAN delivered. That is upload bandwidth spent
  for nothing, by design of the race. Not a defect.

### 5.5 Auto-connect redialing four stale routes every cycle

- `Remembered routes: loaded 4 route(s) for 1 paired peer(s)`. The desktop dials 192.168.0.49, 10.43.144.16,
  192.168.0.212 and 192.168.1.122 in turn, each to a connect timeout, then again on the next sweep.
- This is the documented rule: a route expires only after 5 failures **and** 7 days (`PRESENCE-CONNECTIONS-PLAN`,
  ADR-228 note).
- Cost: a few seconds of dialing per cycle while the phone is away. It did not prevent the real connection: the
  phone appeared at .215 by multicast and connected at once.
- Not a defect. Could be improved by dialing remembered routes in parallel with a short shared deadline.

### 5.6 `Sweep started hosts=253 ... answered=0`

- The phone was not on the network at that moment; it appeared later at 192.168.0.215.
- Expected. Not a defect.

### 5.7 `∩┐╜` in `[bring-up] session collectors armed ∩┐╜ assemble complete`, `Session up ... outbound=true ∩┐╜ sending pairing hello`, `desktop webrtc backend: ... ∩┐╜ audio/video tuning ...`

- The sources contain a real em dash: verified with `od` at `DesktopEngine.kt:2591`, bytes `342 200 224` (UTF-8
  U+2014).
- The console shows `∩┐╜`, which is the UTF-8 bytes of U+FFFD (EF BF BD) displayed in code page 437. So somewhere the
  dash became a replacement character.
- Most likely cause: the JVM wrote stdout in the Windows ANSI code page (the em dash becomes byte 0x97), and the
  process reading it (Gradle's `run` output forwarding, or the shell) decoded those bytes as UTF-8, got an invalid
  byte, substituted U+FFFD, and re-emitted it as UTF-8 to a CP437 console. SUSPECTED; how the owner launched the
  desktop was not checked.
- `desktop/build.gradle.kts` sets no `stdout.encoding`/`file.encoding` jvmArgs (lines 190-228).
- **Fix.** Either add `-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8` to the run/packaged jvmArgs (and run the
  console with `chcp 65001`), or keep log text ASCII (`-` instead of `—`).
- **Verify.** The bring-up line shows a dash.

---------------------------------------------------------------------------------------------------

## 6. Not verified in this review

- The phone's log for the same call (needed for 3.2).
- What Task Manager actually showed (total vs per-process CPU; which GPU engine).
- Whether webrtc-java's bundled version exposes a network-ignore mask, a start bitrate, or a hardware H.264
  encoder on Windows.
- Whether Skiko presents the whole window on every invalidation on this machine's renderer (D3D12 or OpenGL).
- The retry cadence of 5.1 (the log has no timestamps; ask for a log with timestamps, or add them to `FlashLog` on
  desktop).
- The exact cause of the ten `ticket.dropped` lines (5.2).

## 7. Device and measurement checks to add to `docs/testing/TEST-BACKLOG.md`

Proposed IDs; the main session or the next agent adds them:

| ID | What it checks | Section |
|----|----------------|---------|
| `CALLLOG-01` | Repeat a 1:1 video call with both logs captured; classify the incoming fps limit as phone-side or desktop-side. | 3.2 |
| `CALLLOG-02` | Task Manager per-process CPU and GPU engine during a call. | 4.1, 4.3 |
| `CALLLOG-03` | Before/after EXP for each of fixes A-F. | 4.4 |
| `CALLLOG-04` | A call with the VirtualBox and Hyper-V adapters up: no 10051 lines, no virtual candidates sent. | 2.1 |
| `CALLLOG-05` | `avDrift` shows double-digit to low three-digit ms after the unit fix. | 3.1 |
