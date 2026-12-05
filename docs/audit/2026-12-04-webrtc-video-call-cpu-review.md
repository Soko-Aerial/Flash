# Deep Review: WebRTC Video Call CPU/GPU Usage & Optimization Inventory (2026-12-04)

**Status:** Read-only code + native artifact review (zero product code changed; nothing compiled or run during this review).
**Branch / HEAD at inspection:** `feature/telegram-audit-p1w2-p2`
**Supersedes / extends status of:** `docs/audit/optimization-2026-10-23/O11-calls-webrtc.md` and `docs/audit/2026-12-01-desktop-video-call-log-review.md` (`ERROR-1092..1099`, `CALLLOG-01..05`).

---

## 1. Current Status of Earlier Optimization Findings (`OPT-O11-01..07`)

Inspected directly in the working source tree on 2026-12-04:

| Earlier ID | Title | Current Status in Tree | Verified Evidence |
|---|---|---|---|
| **OPT-O11-01** | 1:1 calls default to `HIGH` (1080p30) software VP8 on Desktop | **OPEN** | `DesktopEngine.kt:2228` and `DesktopMain.kt:339` default unset `performanceMode` to `FlashPerformanceMode.HIGH`; `FlashCallSession.kt:109,1492` requests `FlashVideoProfile.HIGH` (`1920x1080@30fps`, `2500 kbps`). |
| **OPT-O11-02** | Desktop camera stays running when toggled off | **IMPLEMENTED (code)** | `third_party/webrtc-kmp/webrtc-kmp/src/jvmMain/kotlin/com/shepeliev/webrtckmp/LocalVideoStreamTrack.kt:63-77` now calls `videoSource.stop()` on `onSetEnabled(false)` and `videoSource.start()` on `onSetEnabled(true)`, and `switchCamera` respects `sourceRunning`. Composite build `includeBuild("third_party/webrtc-kmp")` wires this for `:desktop` local builds; published Maven artifacts still note `third_party/webrtc-kmp/MODIFICATIONS.md:31`. Note: `DesktopVideoStreamTrack.kt:19-21` still only toggles `native.isEnabled` (teardown goes through `onStop()`). |
| **OPT-O11-03** | Unconditional VP8-only SDP strips HW `MediaCodec` on Android-to-Android calls | **OPEN** | `CallSdp.enforceVp8Only` is still invoked unconditionally on every local and remote SDP in `FlashCallSession.kt:1346,1381` and `FlashGroupCallSession.kt:2952,2975`. |
| **OPT-O11-04** | Group mesh `sampleMeshStats` multi-filter allocation churn | **PARTIAL** | Group calls (`FlashGroupCallSession.kt:1927-1975`) were rewritten to a single-pass scan over `report.stats.values` with reusable `scanPairs`/`scanRtts`/`scanQuality`. However, **1:1 `FlashCallSession.sampleStats` (`FlashCallSession.kt:2239-2376`)** still performs 7+ separate filter/map/groupBy allocations and per-second `"stats flow ..."` formatting, `RtcStatsReport.kt` (Android & JVM) still wraps every `RtcStats` map on each tick, and 1 Hz polling remains active when the stats sheet is closed. |
| **OPT-O11-05** | Dead `x-google-*` SDP video bitrate formatting stripped by `enforceVp8Only` | **IMPLEMENTED** | `CallSdp.kt:18-25,199-203` removed dead video `a=fmtp:` formatting; `startBitrateKbps` in `FlashVideoProfile.kt:43,105` remains declared/unused (`ERROR-1095`). |
| **OPT-O11-06** | 1:1 remote video surface rasterizes hidden frames during Data Saver / peer mute | **PARTIAL** | `FlashCallScreen.kt:638,654-664` unbinds `mainTrack` (`mainVideoTrack(...)`) when `!remoteShown`. However, the **local PiP surface (`FlashCallScreen.kt:683` and `FlashGroupVideoGrid.kt:168`)** still keeps `localTrack` bound when `state.cameraOff == true` (and `swapped` when `pipIsLocal && remoteShown` leaves local off-state uncovered on `mainTrack`). |
| **OPT-O11-07** | Multi-watcher 1080p screen share software VP8 encoding | **OPEN** | `ScreenShare.kt:96-101,124-129` still sets `RUNGS[0] = 1080p@10fps, 2500kbps` and `watcherCap(HIGH) = 4` independent encoders. |

---

## 2. Verified Root Causes of High / 100% CPU & GPU Usage

### 2.1 Desktop Video Codec & Missing Hardware Classification (`ERROR-1093`)
- **No `DesktopDeviceProfile`:** Unlike Android (`AppEngine.kt:203-211` -> `AndroidDeviceProfile.read`), Desktop has no hardware classifier (`DesktopEngine.kt:1578,2228`, `DesktopMain.kt:339`) and defaults every machine to `FlashPerformanceMode.HIGH` (`1920x1080@30fps`, `2500 kbps`).
- **Zero hardware video encoders/decoders in `webrtc-java` native library:** Direct inspection of `E:\AndroidDev\Gradle\caches\modules-2\files-2.1\dev.onvoid.webrtc\webrtc-java\0.19.0\3747f13229f531c6f16258d956d6a06fc29d52be\webrtc-java-0.19.0-windows-x86_64.jar` (`webrtc-java-windows-x86_64.dll`) shows only software codecs (`LibvpxVp8Encoder/Decoder`, `LibvpxVp9Encoder/Decoder`, `LibaomAv1Encoder`, and `OpenH264` wrapper requiring an external `openh264.dll` and falling back to `NullVideoDecoder` when absent) — no MediaFoundation, NVENC, or QuickSync hardware encoder exists in the bundled library.
- As recorded in `2026-12-01-desktop-video-call-log-review.md` §4.2, software `libvpx` VP8 encoding at 720p30 measured **16.8–21.4 ms/frame (~0.50–0.65 cores solely inside the encoder)** plus capture MJPEG/YUY2→I420 conversion (plus external Windows Camera Frame Server work) and `libvpx` decode (`2–16 ms/frame`).

### 2.2 Missing 1:1 CPU / Thermal Governor & Missing Desktop `degradationPreference`
- `RtpSenderTuning.jvm.kt:33-48` logs once that `webrtc-java` does not expose `degradationPreference` (`MAINTAIN_FRAMERATE`) or pacer priority.
- `FlashCallSession.kt:2161-2216` (`applyVoicePriority` / `applyVideoConcession`) reads only network metrics (`rttMs`, `audioJitterMs`, `lastIntervalLoss`). Unlike `FlashGroupCallSession.kt:2039-2055`, **1:1 `FlashCallSession` never feeds `processCpuTimeNanos()` or `ThermalGovernor` into resolution/framerate step-down** (`scaleResolutionDownBy` stays `1.0`, `maxBitrate` stays at full tier ceiling). On a clean LAN (`loss=0`, `rtt=10 ms`), 1:1 calls stay pinned at maximum pixel/FPS load even at 100% CPU.

### 2.3 Desktop Skia Raster Allocation, Synchronous Conversion & Full-Window Redraws (`FlashCallVideoSurface.jvm.kt`)
- **Per-frame native `SkiaImage` allocation & GPU cache bust (`FlashCallVideoSurface.jvm.kt:308-320`):** Every frame calls `SkiaImage.makeRaster(info, bytes, w * 4)`, allocating a fresh native C++ `SkImage` (~2.2 MB at 990x556 + ~50 KB for PiP) with a new unique image ID, forcing Skia/Skiko GPU backends to upload a brand-new texture every frame and discard it on the next draw.
- **Synchronous decode/capture-thread conversion (`FlashCallVideoSurface.jvm.kt:290-330`):** `cropAndScale` + `VideoBufferConverter.convertFromI420` + `SkiaImage.makeRaster` run synchronously inside `VideoTrackSink.onVideoFrame` on WebRTC's decode/capture thread (measured up to `8.6 ms/frame`), plus allocating `Pair<Int, Int>` in `outputSize()` on every frame.
- **30 Hz PiP triggers 30+ full-window redraws (`FlashCallVideoSurface.jvm.kt:330`, `FlashCallScreen.kt:683`):** The local `120x160 dp` PiP preview bumps `frameTick.longValue++` from WebRTC's capture thread at camera rate (24–30 Hz). Because Compose Desktop repaints the entire window per snapshot invalidation, every preview frame redraws the whole `1920x991` window — including the workspace (`DesktopSideBarSlot` + two-pane chat UI) still mounted behind `DesktopCallOverlayHost` inside the root `Box` (`DesktopShell.kt:1816-1889`).
- **Unbounded fallback on zero size (`FlashCallVideoSurface.jvm.kt:347`):** When `targetW <= 0 || targetH <= 0` (before first layout or when minimized/collapsed), `outputSize()` returns **full unscaled `width to height`**, converting 720p/1080p frames instead of skipping work.

### 2.4 Android-to-Android Hardware Codecs Stripped & Capture Oversizing
- **Unconditional `enforceVp8Only` (`FlashCallSession.kt:1346,1381`, `FlashGroupCallSession.kt:2952,2975`):** Android phones supporting hardware H.264/VP9 (`MediaCodec`) are forced onto VP8 even on Android-to-Android calls, causing software `libvpx` CPU saturation (`ERROR-1099` / `OPT-O11-03`).
- **Capture mode snapping above request (`CameraVideoCapturerController.kt:69-73`):** `CameraEnumerationAndroid.getClosestSupportedSize` picks closest resolution by distance and can snap *up* (e.g. 720p/1080p when `FlashVideoProfile.MEDIUM` requests `960x540` if 540p is not a native camera mode), forcing CPU color conversion/scaling before encoding (`FlashVideoProfile.kt:13-19`).

### 2.5 Virtual Adapter ICE Churn (`ERROR-1094`) & 1:1 Stats / Thread Contention
- **`CallCoordinator.kt` & `RtcConfiguration.kt`:** Do not filter virtual/tunnel network adapters (`VirtualAdapters` in `core/discovery` is unused by calling) and do not expose/set `PortAllocatorConfig` flags (available in `webrtc-java 0.19.0`: `PORTALLOCATOR_DISABLE_LINK_LOCAL_NETWORKS`), causing continuous STUN retry bursts (`WSAENETUNREACH 10051`) across VirtualBox/Hyper-V/WSL sockets for the whole call.
- **1:1 `sampleStats` churn (`FlashCallSession.kt:2239-2376`) & `CallDiagnostics.kt`:** Runs every `1000 ms` on single-threaded `flash-call-media` (`CallThreading.jvm.kt:20-25`) even when `FlashCallStatsPanel` is closed; runs 7+ separate filter/map/associate passes; emits `stats flow ...` strings on every tick; `CallDiagnostics.kt` omits `framesReceived` (`ERROR-1099` gap) and has the 1000x `avDriftMs` unit bug (`CallQualityMath.kt:56-59`, `ERROR-1092`).

---

## 3. Recommended Optimizations (Prioritized Backlog)

> **Implementation status (2026-12-05, ADR-390, host-tested only, `CALLHW-01..06` owed):** items 1, 2, 3 (Android ↔ Android only, via the `hwv1` token), 4 (zero-size skip, 15 fps small tiles, no per-frame `Pair`; the off-thread conversion and persistent Skia storage are NOT done), 6 (the preview half; pausing `VideoDesktopSource` on disable was already done by OPT-O11-02), 7 (the "stats flow" spam only; single-pass stats and idle polling NOT done) and 8 are built. Items 5, 9 and 10 are NOT done. Desktop hardware encoding needs the webrtc-java upgrade in `docs/plans/CALL-HARDWARE-VIDEO.md`.

1. **Desktop device classification + `540p24` (`MEDIUM`) video default (`DesktopEngine`, `DesktopDeviceProfile`):** Classify Desktop (`hasHardwareVideoEncoder = false` from `webrtc-java` binary truth) so Desktop calls default to `540p24` (`12.4M px/s`, -55% vs 720p30 and -80% vs 1080p30) while decoupling UI animations from `minimalChrome`/`reduceMotion` if desired. *(Owes `CALLLOG-02`, `CALLLOG-03` Fix A.)*
2. **Proactive 1:1 CPU + Thermal Governor (`FlashCallSession` + `RtpSenderTuning`):** Poll `processCpuTimeNanos()` + `ThermalGovernor` in 1:1 calls; step down `scaleResolutionDownBy` and `maxFramerate` (especially vital on Desktop where `degradationPreference` is unsupported) with asymmetric hysteresis when sustained CPU or thermal limits are hit on clean LANs.
3. **Conditional VP8-only SDP (per-leg Android HW `MediaCodec`, `OPT-O11-03`):** Exchange a desktop/VP8-only capability flag in `HELLO` features / peer metadata so Android-to-Android 1:1 calls and group legs retain hardware H.264/VP9 (`MediaCodec`), while Desktop legs keep `enforceVp8Only`.
4. **Desktop Skia renderer & PiP overhaul (`FlashCallVideoSurface.jvm.kt`):**
   - Skip conversion when `targetW <= 0 || targetH <= 0` or window is minimized/occluded.
   - Cap local PiP surface render cadence (`maxRenderFps = 15`) without reducing outgoing camera RTP framerate.
   - Move `cropAndScale` + `convertFromI420` off WebRTC's decode/capture thread to a conflated single-slot render worker (drop-if-busy) with zero per-frame `Pair` allocation (`CALLLOG-03` Fix D/E).
   - Reuse persistent pixel storage / `Bitmap` backed image instead of per-frame `SkiaImage.makeRaster` copy churn (`CALLLOG-03` Fix C).
5. **Hide/pause background Desktop workspace under active fullscreen video calls (`DesktopShell.kt:1816-1889`):** Skip composing/drawing the obscured sidebar & chat panes when an opaque fullscreen video call is active.
6. **Unbind local PiP when `cameraOff == true` (`FlashCallScreen.kt:683`, `FlashGroupVideoGrid.kt:168`):** Pass `null` when camera is off (and cover swapped local-off cleanly); also pause `VideoDesktopSource` on `DesktopVideoStreamTrack.onSetEnabled(false)`.
7. **Optimize 1:1 `sampleStats()` + throttle idle `getStats()` polling:** Convert `FlashCallSession.sampleStats` and `CallDiagnostics.legLine` to single-pass scans without `.filter`/`.groupBy` allocations; drop per-tick `"stats flow"` info spam; widen polling interval (e.g. `2000–2500 ms`) while `FlashCallStatsPanel` is closed (`CALLLOG-03` Fix F).
8. **Android Camera2 largest-mode `<= requested` cap (`CameraVideoCapturerController.kt`):** Mirror `jvmMain` `MediaDevices.getMatchingCapabilities` so phones requesting 540p/360p never snap up to 720p/1080p capture before encoder scaling.
9. **Virtual-adapter ICE filter (`CallCoordinator`, `FlashCallSession`, `FlashGroupCallSession`, `RtcConfiguration.kt`):** Enable `PORTALLOCATOR_DISABLE_LINK_LOCAL_NETWORKS` on JVM and filter virtual-adapter host candidates via `VirtualAdapters` (preserving its "never empty" fallback) (`ERROR-1094`, `CALLLOG-04`).
10. **Group screen-share encoder cap (`ScreenShare.kt`, `OPT-O11-07`) & `PeerConnectionFactory` / diagnostics cleanup:** Lower top multi-watcher Desktop screen-share ceiling (`720p@10fps` or `540p@5fps` for extra watchers), wire `startBitrate` / WebRTC field trials safely (`ERROR-1095`), fix `avDriftMs` (`ERROR-1092`, `CALLLOG-05`), and add `framesReceived` to `CallDiagnostics` (`ERROR-1099`, `CALLLOG-01`).
