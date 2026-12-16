# Android Platform Notes

## 2026-12-05 — Fully drawn startup and frame benchmarking

`ReportDrawnWhen` is available from Activity Compose 1.7.0. Flash’s Android shell uses it to report a successful startup once the engine is ready and the launch animation gate is settled. Android 12/API 31 and later expose `frameOverrunMs` alongside CPU frame duration. Use the non-debuggable, profileable benchmark variant for those measurements. Android 14/API 34 and later preserve app data when Macrobenchmark resets compilation state. [Activity API](https://developer.android.com/reference/kotlin/androidx/activity/compose/ReportDrawnWhen.composable) · [Macrobenchmark metrics](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics) · [Macrobenchmark setup](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview)

## 2026-12-05 — Group history while the device idles

Doze applies from Android 6.0/API 23 and can suspend network access for apps until maintenance or wake. Flash's LAN history catch-up needs a live peer session, and the Android 14/API 34 field export does not establish successful catch-up under Doze. The installed-app case interrupts a page, wakes Flash, and checks for recovery from the last complete watermark. [Android Developers Doze guide](https://developer.android.com/training/monitoring-device-state/doze-standby#understand_doze) · [Group sync review](audit/2026-12-05-group-and-offline-sync-review.md).

## 2026-11-30 — Media3 voice playback state and audio focus

Media3 exposes playback state, play intent, suppression reason, and playback errors separately. A `Player.Listener` can read them together in `onEvents`. `onPlayerError` arrives before the transition to `STATE_IDLE`. Flash uses the explicit ended state for completion and retains its playback claim during transient focus suppression. The voice player uses speech content attributes so audio focus treats the note as spoken content. On apps targeting API 35 or higher, Android 15 and later require the top-app or foreground-service state to obtain audio focus. The voice cards are driven from the visible conversation or shared media sheet. [Media3 player events](https://developer.android.com/media/media3/exoplayer/listening-to-player-events) · [Android audio focus](https://developer.android.com/media/optimize/audio-focus)

## 2026-11-30 — Updating direct replies and moving conversation shortcuts

Direct replies are available from API 24. Android ends the inline reply UI when the app updates the same notification ID and tag. The posting app can retrieve its active notifications from API 23, including their original IDs and tags. Flash can use that record after a process restart to keep the current actions and transcript during a silent reply refresh. [Android direct reply guide](https://developer.android.com/develop/ui/compose/notifications/create-notification#add-a-direct-reply-action) · [Active notification API](https://developer.android.com/reference/android/app/NotificationManager#getActiveNotifications())

Removing a dynamic shortcut can leave a long-lived shortcut cached by Android. The compat API can query dynamic and cached shortcuts and remove long-lived IDs on supported releases. The Android launcher service can remove a dynamic shortcut when its activity stops qualifying as a launcher activity, so Flash snapshots the current shortcuts before disabling the old launcher alias. [ShortcutManagerCompat reference](https://developer.android.com/reference/androidx/core/content/pm/ShortcutManagerCompat) · [Android shortcut package implementation](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/pm/ShortcutPackage.java)

## 2026-11-30 — Positional reads from Android document providers

On Flash's supported API 24+ range, `ContentResolver.openFileDescriptor(uri, "r")` accepts
`content:` and `file:` URIs. Read providers can return pipes or sockets, and a provider returning
a file subsection can reject a raw descriptor request. `ParcelFileDescriptor.getStatSize()`
returns `-1` for non-files. Flash uses its linear source in these cases and checks an invalid
negative offset before it asks the resolver to open a descriptor. Host coverage uses a file URI
and a real `FileChannel` with Robolectric API 34. Device provider coverage remains in P1W2-SEEK-01/02.
[ContentResolver reference](https://developer.android.com/reference/android/content/ContentResolver#openFileDescriptor(android.net.Uri,%20java.lang.String)) · [ParcelFileDescriptor reference](https://developer.android.com/reference/android/os/ParcelFileDescriptor#getStatSize())

## 2026-11-23 — LAN and foreground-service requirements for SDK hosts

The Flash 2.3.2 APK targets API 36. Starting on Android 17 (API 37), consumer apps targeting API 37
or higher must obtain LAN access through the runtime permission or use the supported system-mediated
discovery flow as applicable. Direct local sockets and NSD are covered by the new rules.
[Android local network permission](https://developer.android.com/privacy-and-security/local-network-permission)

For hosts targeting API 34 or later, `connectedDevice` needs the corresponding foreground-service
permission and a runtime prerequisite. Declaring `CHANGE_WIFI_MULTICAST_STATE`, as Flash does,
satisfies one of the platform's listed conditions. On API 33 and later `POST_NOTIFICATIONS` controls
whether a foreground service notification appears in the notification drawer. The service still
supplies a notification when it goes foreground.
[Foreground-service types](https://developer.android.com/develop/background-work/services/fgs/service-types) · [Notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission)

## 2026-11-23 — Discovery service startup after a signed update

On the Android 13 V760 (API 33, app target API 36), the first launch after an in-place update could receive a `ForegroundServiceDidNotStartInTimeException` before the discovery service logged its foreground promotion. A visible activity can use `startService()`, which starts the service without the deadline attached to a `startForegroundService()` request. The service promotes itself in `onCreate` and can retry promotion on a new start request if the instance was already running. The Quick Settings and background retry entry points use the foreground-service start API and its existing restrictions. [Background execution limits](https://developer.android.com/about/versions/oreo/background) · [Foreground-service troubleshooting](https://developer.android.com/develop/background-work/services/fgs/troubleshooting)

## 2026-11-22 — Refresh Nearby after a LAN address change

On the app's supported API 24+ range, Nearby requests Wi-Fi and Ethernet callbacks and refreshes its address snapshot when link properties change. From Android 8.0 (API 26), the platform documents the initial link-properties callback immediately after availability and capability callbacks. Flash reads addresses asynchronously and also samples while Nearby is visible to cover hosted hotspot interfaces without a corresponding Android `Network`. The Wi-Fi radio toggle alone does not indicate that a LAN address is ready. [Android network state](https://developer.android.com/develop/connectivity/network-ops/reading-network-state) · [NetworkCallback](https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback)

## 2026-11-19 — Voice capture, Quick Settings and foreground-service lifecycle

- Voice notes use [MediaRecorder pause and resume](https://developer.android.com/reference/android/media/MediaRecorder) on Android API 24 and later. The recorder omits the pause interval from the output. Both commands must succeed before Flash changes the displayed capture state.
- [TileService](https://developer.android.com/reference/android/service/quicksettings/TileService) receives tile taps independently of the activity. Flash applies the existing Hidden discovery mode and keeps the mesh engine available for calls, chat, and transfers.
- Android API 31 restricts background foreground-service starts. API 34 applies foreground-service type and while-in-use permission checks. Call and PTT services promote from the current session state at entry, including the teardown edge after a start has already been requested. Radio handles refused starts. See [foreground-service launch](https://developer.android.com/develop/background-work/services/fgs/launch) and [foreground-service troubleshooting](https://developer.android.com/develop/background-work/services/fgs/troubleshooting).


## 2026-11-15 — Radio Radar and PTT bridge research

- **API 24+ planned Radar host.** Request `ACCESS_COARSE_LOCATION` from the user's Share Position action and use the existing AndroidX Core `LocationManagerCompat` one-shot API with cancellation. On API 31+, the user can grant approximate location even when precise is requested. Show the reported accuracy and handle denied access, disabled providers and stale fixes. Reception and the manual reference position require no location-provider access. [Android runtime location access](https://developer.android.com/develop/sensors-and-location/location/permissions/runtime) · [LocationManagerCompat](https://developer.android.com/reference/androidx/core/location/LocationManagerCompat)
- **API 34+ foreground service restrictions.** The existing radio `connectedDevice` service covers the radio link. A future background location session needs the applicable `location` service type and permissions, with while-in-use launch checks. The first Radar sharing session stops requesting fixes and drops pending reports when the app leaves the foreground. [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types#location) · [While-in-use restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- **API 29+ audio input arbitration.** Android can silence an input when its capture priority loses. The proposed bridge routes decoded RF PCM into an explicit PTT session using the existing device seam, and leaves microphone ownership with the active local audio feature. Keep on-device coverage for incoming calls, revocation and loss of capture. [Android audio input sharing](https://developer.android.com/media/platform/sharing-audio-input) · [Radio modes proposal](plans/RADIO-MODES-IMPLEMENTATION.md)

## 2026-11-15 — In-viewer video playback

The Android viewer uses a `TextureView` attached with Media3 `Player.setVideoTextureView` on the player's application thread. The documented `SurfaceView` path can offer better frame timing and power use. The TextureView path supports the Compose overlay and viewport transform on the same view hierarchy. Playback pauses on Android host stop and releases as the video leaves composition. The app's minimum remains API 24. Glass uses a dark translucent tint on all versions, and the poster blur depends on platform rendering support. [Media3 surface types](https://developer.android.com/media/media3/ui/surface) · [Player lifecycle](https://developer.android.com/media/media3/exoplayer/hello-world) · [Compose blur API](https://developer.android.com/reference/kotlin/androidx/compose/ui/draw/package-summary#blur(androidx.compose.ui.Modifier,androidx.compose.ui.unit.Dp,androidx.compose.ui.draw.BlurredEdgeTreatment))

## 2026-11-14 — Verified invite links

- Android App Links verify the HTTPS hosts declared by the app against `/.well-known/assetlinks.json` on each host. The file must be served directly over trusted HTTPS and identify the distributed app's package and signing certificate. Android 11 (API 30) and earlier require all declared App Links hosts to verify. Android 12 (API 31) and later verify hosts independently. Flash uses separate exact path filters for group and enrollment, with browser and paste flows for Hubs outside those filters. [Add Android App Links](https://developer.android.com/training/app-links/add-applinks) · [Configure website associations](https://developer.android.com/training/app-links/configure-assetlinks)

## 2026-11-14 — Transfer notification identity and expiry

- Android matches PendingIntents using the intent's action, data and component, among other matching fields. Extras do not distinguish otherwise equivalent intents. Flash includes the full transfer ID in intent data so colliding hash values cannot retarget actions. [PendingIntent reference](https://developer.android.com/reference/android/app/PendingIntent)
- Active notification enumeration is available from API 23. Flash uses the returned tag and ID to reconcile stale transfer cards on startup and migrate the untagged slots used by older builds. The app minimum is API 24. [NotificationManager reference](https://developer.android.com/reference/android/app/NotificationManager#getActiveNotifications())
- API 26+ supports system-side expiry for completed cards. On API 24–25 the process schedules expiry while it is alive and the next startup reconciles any remaining card. [Notification.Builder reference](https://developer.android.com/reference/android/app/Notification.Builder#setTimeoutAfter(long))

## 2026-11-08 — Permissions for SDK hosts using transfers or radio

- **Android 14 (API 34) and later:** An app targeting API 34+ must declare the permission for
  each foreground-service type it uses. For `dataSync`, that is `FOREGROUND_SERVICE_DATA_SYNC`.
  The Flash app already declares it; an SDK host supplies its own service and manifest.
  Verified against the [foreground-service types](https://developer.android.com/develop/background-work/services/fgs/service-types#data-sync).
- **Android 12 (API 31) and later:** A modern radio host needs runtime `BLUETOOTH_CONNECT` to
  list and connect to bonded radios, and `BLUETOOTH_SCAN` for discovery or cancelling discovery.
  Cap legacy `BLUETOOTH`/`BLUETOOTH_ADMIN` declarations at API 30 and handle location permission
  if actively discovering on older Android. Verified against the [Bluetooth permission guide](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)
  and [`BluetoothAdapter.cancelDiscovery`](https://developer.android.com/reference/android/bluetooth/BluetoothAdapter#cancelDiscovery()).

## 2026-11-01 — JCA reset preserves initialized capability; cache Provider selection, not keyed operations (ADR-312/350)

### Android version / APIs
- Supported Android API 24+; `javax.crypto.Cipher`, `javax.crypto.Mac`, Provider-object `getInstance` overloads.
- The referenced method/factory contracts are available since API 1. Physical provider behavior is not established
  by Android-host tests running on the Windows JDK.

### Official sources and verified facts
- https://developer.android.com/reference/javax/crypto/Cipher — **verified 2026-11-01** from the full official page:
  `doFinal` resets to the state established by `init`, making the object available for more encryption/decryption.
  After an exception it may need resetting before reuse. No key-erasure contract is stated.
- https://developer.android.com/reference/javax/crypto/Mac — **verified 2026-11-01** from the full official page:
  `doFinal`/`reset` permits another MAC from the same initialized key. Provider-object factories create new operation
  objects; keeping the Provider is distinct from retaining an initialized operation.
- Independently verified JDK 21 references:
  https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Cipher.html and
  https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Mac.html.
- **Failed extraction preserved:** initial WebFetch excerpts contained navigation/truncated text, not the requested
  Android method bodies. Direct full-page HTML text extraction subsequently found the actual contracts; the initial
  excerpts alone were not evidence.

### Project implication / verification limits
Reject keyed Cipher/Mac ThreadLocals (`ERROR-954`). Both PlatformCrypto actuals cache Provider selection and use fresh
keyed operations/factories; only non-keyed SHA reuse is retained/reset. Immutable copied SPKI cache keys prevent
caller mutation from changing lookup identity (`ERROR-953`). No algorithm/key-size/nonce/AAD/pin/wire downgrade.
Fresh JCA objects are not a portable zeroization guarantee. Host parity, key-change, failure, identical-immutable-chunk
reseal and concurrency tests pass; physical supported API/provider combinations remain `PERF-K05` TODO. No throughput,
FD, thermal or allocation improvement is measured by those correctness tests.

## 2026-10-24 - MediaProjection screen sharing: consent is single-use, the FGS type is mandatory, and the callback is the only revocation signal (ADR-102, UI-050g)

### Android version / API level
- MediaProjection: API 21+.
- App screen sharing (share one app window instead of the display) and `MediaProjectionConfig`: API 34 (Android 14).
- `FOREGROUND_SERVICE_MEDIA_PROJECTION` + `android:foregroundServiceType="mediaProjection"`: required when targeting API 34+ (this app
  targets 36).
- Status-bar chip and auto-stop on screen lock: **Android 15 QPR1+**.

### Official documentation source
- https://developer.android.com/media/grow/media-projection (fetched 2026-10-24, **verified**). The facts the implementation rests on:
  - The manifest needs `FOREGROUND_SERVICE` **and** `FOREGROUND_SERVICE_MEDIA_PROJECTION`, and the service needs
    `android:foregroundServiceType="mediaProjection"`. Without a type in the manifest `startForeground` throws
    `MissingForegroundServiceTypeException`.
  - **Consent is per session and the token is single-use**: `createVirtualDisplay()` throws `SecurityException` if the `Intent` from
    `createScreenCaptureIntent()` is passed to `getMediaProjection()` more than once, or if `createVirtualDisplay()` is called twice on one
    `MediaProjection`. Every share therefore asks again; a share cannot be resumed from an old consent.
  - A `MediaProjection.Callback` must be registered, otherwise `createVirtualDisplay()` throws `IllegalStateException`. `onStop()` is
    invoked when the user stops the projection (status-bar chip), when the screen is locked, when another projection starts, or when the
    process is killed. A stopped projection can never create a virtual display again.
  - `createScreenCaptureIntent(createConfigForUserChoice())` is the same as the plain `createScreenCaptureIntent()` on API 34+;
    `createConfigForDefaultDisplay()` is the opt-out (whole display only).
  - `WindowManager.getMaximumWindowMetrics()` is the recommended way to size the capture; `Display.getRealMetrics()` is deprecated as of
    API 31 and returns the app window's bounds for a non-resizable app.
- The shipped capturer, checked by decompiling the AAR (`io.github.webrtc-sdk:android:125.6422.05`, 2026-10-24, **read**): `startCapture`
  calls `getMediaProjection`, then `registerCallback` with the callback the app passed in, then creates the virtual display (the documented
  order); `changeCaptureFormat` recreates it; the version has **no** `onCapturedContentResize` handling.

### Project implication
- `FlashScreenCaptureService` (app) is the `mediaProjection` FGS; `MainActivity` owns the consent launcher; `AndroidScreenCaptureProvider`
  (`:core:calling` androidMain) sequences consent -> service promoted -> capture, and refuses to open the projection if the service was not
  promoted in 3 s.
- Because the callback the app passes is the only callback (WebRTC registers it), `HandleState.onStop` is where a revocation becomes
  `AndroidCaptureHandle.revoked` -> `ScreenShareRun.Check.SOURCE_LOST` -> `stopShare(ShareStopReason.SOURCE_LOST)`. Without it a revoked
  projection would look like a frozen picture until the 5 s first-frame timeout, and after the first frame it would never be noticed at all.
- **Unverified on a device**: whether a single-app share is letterboxed inside the full-screen virtual display (the AAR has no resize
  handling), and how the status-bar chip behaves on an OEM build. `SHARE-MOB-01`...`08` in `docs/testing/TEST-BACKLOG.md`.
- Note the app targets API 36, so `FOREGROUND_SERVICE_MEDIA_PROJECTION` is mandatory; a build without it fails at `startForeground`, which the
  provider reports as "Sharing could not start" rather than crashing the call.

## 2026-09-03 - A mesh Wi-Fi roam is invisible to `ConnectivityManager`; `VOICE_COMMUNICATION` is a request, not a contract; and what a 2 GB API-27 handset actually cannot afford

### Android version / API level
- Roam invisibility: all supported versions (API 24+). The *severity* depends on the **client**, not the
  OS: a device without 802.11k/v/r fast transition does a full scan + reassociation + DHCP.
- Silent `AudioRecord`: observed on Android 8.1 / API 27 (BelFone SCP810, qcom). Not version-specific —
  it is a HAL property.
- `AudioManager.setMode` audio-focus requirement: API 31+.
- Reduce-motion detection: `ANIMATOR_DURATION_SCALE` all versions; the accessibility reduce-motion
  toggle is API 33+.

### APIs / permissions involved
- `ConnectivityManager.NetworkCallback` — `onAvailable` / `onLost` / `onLinkPropertiesChanged` /
  `onCapabilitiesChanged`; `Network`, `LinkProperties`, `NetworkCapabilities`
- `MediaRecorder.AudioSource.VOICE_COMMUNICATION` / `MIC` / `DEFAULT`; `AudioRecord.getState()` and
  `read()`; `AudioManager.setMode(MODE_IN_COMMUNICATION)`; `RECORD_AUDIO`
- `ActivityManager.MemoryInfo.totalMem`, `Runtime.availableProcessors()`, `DisplayMetrics`
- `Settings.Global.ANIMATOR_DURATION_SCALE`; `AccessibilityManager.isReduceMotionEnabled` (API 33+,
  reached reflectively — it is not in the public SDK surface we compile against)

### Sources
Reference pages consulted for the API contracts above:
- https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback
- https://developer.android.com/reference/android/media/MediaRecorder.AudioSource
- https://developer.android.com/reference/android/media/AudioManager#setMode(int)
- https://developer.android.com/reference/android/provider/Settings.Global#ANIMATOR_DURATION_SCALE

Discoveries 1 and 2 below were established **on device** in this project (EXP-006, ERROR-032/033), not
read out of a doc page. Neither behaviour is documented as such, which is the point of recording them.

### Discovery 1 — a roam between mesh APs keeps the same `Network` object
Android hands out one `Network` per *network*, not per *association*. An AP-to-AP handoff inside one
SSID therefore keeps the same `Network`: **`onAvailable` and `onLost` never fire**, and any recovery
logic hung off them is unreachable for the single most common real-world connectivity event in a mesh
deployment. What does change is the link — `LinkProperties` (interface, routes, DNS, addresses) and
`NetworkCapabilities` — so `onLinkPropertiesChanged` / `onCapabilitiesChanged` are the only callbacks
that see it, and they fire for benign reasons too, so they are a *hint* rather than a verdict.

The differential is entirely client-side. A Pixel 7 and an Infinix X6882B crossed the same node
boundary without a visible interruption; a BelFone SCP810 with no 802.11k/v/r support lost seconds to a
full scan, reassociation and DHCP. Same network, same build, same walk.

**Do not** infer "the link moved" from a socket error either: on a roam the sockets survive the address
change often enough that failure is not reliable evidence, and a session that is merely paused looks
identical to one that is dead. The workable shape is: diff successive link snapshots to *suspect* a
move, then **probe** each live session and reap only the ones that fail to answer within a bounded
window.
### Discovery 2 — `AudioSource.VOICE_COMMUNICATION` can open, verify, and deliver nothing
`MediaRecorder.AudioSource` values are **requests, not contracts**. An OEM HAL that carries a vendor
radio stack on the voice path can accept `VOICE_COMMUNICATION`, report `AudioRecord.getState() ==
INITIALIZED`, pass libwebrtc's own `verifyAudioConfig`, enable both hardware effects — and then never
return a frame from `read()`. No exception, no `AudioRecordErrorCallback`, nothing to detect after the
fact. The only symptoms are downstream: libwebrtc's "Join of AudioRecordJavaThread timed out",
"AudioRecord.read failed: 0", and a `stop()` that blocks for 8 seconds. Those blocking HAL calls also
ANR the app, which presents as an unrelated second bug.

Three properties of the workaround are worth carrying forward:
- **The pass criterion must be frame delivery, never loudness.** A healthy mic in a quiet room returns
  buffers of zeros and a broken HAL returns nothing — a non-zero-PCM check scores both the same. Two
  identical SCP810 units proved it: the noisy one fell back correctly, the quiet one rejected every
  candidate and kept the source that does not work.
- **Probe in `MODE_IN_COMMUNICATION`.** The stall is mode-dependent on this HAL, so a measurement taken
  in `MODE_NORMAL` caches the source that is about to fail. From API 31 the platform refuses the mode
  change without audio focus, so this is best-effort — and a probe that ends up measuring `MODE_NORMAL`
  is still no worse than not probing.
- **Hardware AEC/NS belong to `VOICE_COMMUNICATION` only.** On a raw `MIC` fallback there is no platform
  echo-cancellation path for them to attach to; stacking them anyway is a known way to produce a capture
  stream that is present but useless. Software APM does that work instead — and the effects log lines
  become the field tell for which source won.

### Discovery 3 — what a 2 GB / API 27 / 480x640 handset cannot afford
- **Capture size is a CPU cost paid before the encoder exists.** `getUserMedia` at 1920x1080@30 means
  ≈62 Mpixel/s of scale and colour conversion on the way *in*, spent whether or not a byte of it survives
  the encoder's decision to send 360p. Both adaptive mechanisms in the stack (WebRTC's
  `MAINTAIN_FRAMERATE` degradation, and Flash's `CallQualityGovernor`) act on the encoder and therefore
  cannot reach it. Capping the **request** is the only lever.
- **Packet rate, not bit rate, is what a congested 2.4 GHz link cannot afford.** 802.11 charges a largely
  fixed airtime price per frame — preamble, PHY header, inter-frame spacing, an ACK — on a half-duplex
  shared medium. At 100 packets/s, RTP 12 + UDP 8 + IPv4 20 + SRTP tag 10 ≈ 50 bytes of header is
  ~40 kbit/s of wrapping around 25 kbit/s of speech. Opus's legal frame sizes are 10/20/40/60 ms, so
  60 ms framing is the available 6× reduction in frames on the air.
- **`totalMem` is a classification input, not a truth.** Some OEMs under-report it, so a RAM threshold
  should be one signal among several and a low reading should never be the *only* thing that demotes a
  device irreversibly. Recompute on every boot rather than persisting a verdict.
- **Two ways to ask "should this device animate?", and they are not the same question.**
  `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` is the developer-options / OEM answer and works
  everywhere; the accessibility reduce-motion toggle is API 33+ and is not in the public SDK surface, so
  it needs reflection. A device that cannot animate smoothly reports neither — the hardware verdict has
  to come from classification, and it has to be a **floor** under the other two rather than another vote,
  because on such hardware the animation is the jank.

### Project implication
1. `LinkChangeTracker` + `AndroidNetworkWatcher.onLinkChanged` + `probeSessionsAfterLinkChange()` exist
   because of Discovery 1; do not "simplify" any of the three back onto `onAvailable`/`onLost`.
2. `FlashWebRtcEngine.configureOnce` probes the capture source once per process because of Discovery 2 —
   `WebRtc.configure` builds the `PeerConnectionFactory` immediately and throws if one exists, so the ADM
   is process-wide and permanent and there is no later window to fix a bad source in.
3. Discovery 3 is the empirical basis for `FlashPerformanceClassifier`'s thresholds and for
   `FlashVideoProfile`/`FlashVoiceProfile` (ADR-028). The numbers are field-derived, not tasteful.
4. Known gap: the source probe needs `RECORD_AUDIO`, which may not be granted at engine construction. It
   is then skipped and `VOICE_COMMUNICATION` is used as before, so a device that both prompts for the mic
   *and* needs the fallback gets it from the next process start rather than the first call.


## 2026-09-01 - Battery saver / low-battery power policy supersedes FGS priority; why WhatsApp-class apps use FCM (and why Flash cannot)

### Android version / API level
- Applies to all supported versions (battery saver since API 21+; behavior intensifies on 15/16)
- Verified against official docs 2026-09-01

### APIs / permissions involved
- `PowerManager.isPowerSaveMode` / `PowerManager.isIgnoringBatteryOptimizations`
- Foreground service priority vs. device power state
- FCM high-priority messages (research only — not adopted)

### Official documentation source
- Power management resource limits: https://developer.android.com/topic/performance/power/power-details
- Doze & App Standby (incl. acceptable-use-case exemption table): https://developer.android.com/training/monitoring-device-state/doze-standby
- FGS background-start exemptions: https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start

### Discovery 1 — battery saver / low-battery states supersede FGS priority
The official power-management resource-limits table shows device state can override app
state: while battery saver is on, restrictions apply regardless of the app's standby bucket
or FGS status. At critically low battery (e.g. the Infinix test device at ~4%), OEM power
managers (Transsion "Phone Master"/"Phoenix") and/or AOSP battery saver aggressively kill
background processes **even when they hold foreground-service priority**. This matches the
2026-09-01 differential test (EXP-002): Samsung at 90% stayed online with screen off (Bug 6
fix verified), Infinix at 4% went offline within seconds.

### Discovery 2 — how WhatsApp-class apps receive messages with screen off
WhatsApp/Telegram-class messengers do NOT keep their own socket alive through Doze. They use
**FCM (Firebase Cloud Messaging)**: Google maintains ONE shared persistent connection to the
device that is exempt from Doze; a high-priority FCM message wakes the app, grants temporary
network + partial wake lock, delivers the notification, then the device returns to idle.
This is why the user sees a WhatsApp notification with the screen off — the app itself is
not running a live connection; Google's transport is.

**Flash cannot use FCM**: we are LAN P2P with no cloud server, no Google account
dependency, and no internet path — FCM requires Google's cloud. The official Doze
acceptable-use-case table explicitly covers this case: *"can't use FCM because of technical
dependency on another messaging service, or Doze/App Standby break the core function of
the app" → exemption acceptable*. Our Settings "Background transfers" toggle +
`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is the sanctioned equivalent for a P2P app.

### Discovery 3 — battery-optimization exemption unblocks sticky-restart FGS promotion
The official FGS background-start exemptions list includes *"The user turns off battery
optimizations for your app"* — meaning once the user grants our exemption, even the
START_STICKY restart path may legally promote to foreground. Without the exemption, our
`stopSelf()` fallback keeps the process alive but unprotected (no FGS priority), which is
exactly when OEM power managers kill it. **The exemption is the load-bearing lever for
background liveness on aggressive OEMs; the wake lock alone is not.**

### Project implication
1. Bug 6 fix stack is correct and now physically verified on the Samsung (EXP-002).
2. On the Infinix, expect background liveness to fail while battery saver / critically low
   battery is active — this is platform behavior, not a Flash bug. EXP-003 (charged Infinix +
   exemption granted) will separate "low battery" from "OEM auto-kill".
3. Optional UX follow-up (needs owner approval): detect `isPowerSaveMode` and surface a
   hint in Settings/Nearby ("Battery saver is on — background receiving may be interrupted")
   rather than silently going offline.

## 2026-08-31 (b) - Sticky FGS restarts CANNOT call startForeground; WifiLock is ineffective in background

### Android version / API level
- Device: Infinix X6882B (Transsion, Android 15/16, targetSdk 36 runtime)
- ForegroundServiceStartNotAllowedException applies to Android 12 / API 31+
- WifiLock mode remap applies to Android 14 / API 34+

### APIs / permissions involved
- `Service.startForeground()` + `START_STICKY` restart path
- `ForegroundServiceStartNotAllowedException` (API 31+)
- `WifiManager.WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY` / `WIFI_MODE_FULL_HIGH_PERF`)
- `PowerManager.isIgnoringBatteryOptimizations` + `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`

### Official documentation source
- Background-start restrictions (exemptions list): https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- `startForegroundService()` contract ("did not then call startForeground" kill): https://developer.android.com/reference/android/content/Context#startForegroundService()
- WifiLock modes incl. the API 34 HIGH_PERF→LOW_LATENCY remap: https://developer.android.com/reference/android/net/wifi/WifiManager#WIFI_MODE_FULL_LOW_LATENCY
- Battery-optimization exemption: https://developer.android.com/training/monitoring-device-state/doze-standby

### Discovery 1 — sticky restart crash loop (ERROR-020 root cause)
Device logcat captured SEVEN `FATAL EXCEPTION` process deaths (2026-08-29…31):

```text
java.lang.RuntimeException: Unable to create service com.transfer.flash.debug.FlashBackgroundService
Caused by: android.app.ForegroundServiceStartNotAllowedException: Service.startForeground()
not allowed due to mAllowStartForeground false
  at FlashBackgroundService.startAsForeground(FlashBackgroundService.kt:153)
  at FlashBackgroundService.onCreate(FlashBackgroundService.kt:74)
```

The chain: OEM/Android kills the backgrounded Flash process → `START_STICKY` restarts the
service with a **null intent while the app is NOT TOP** → `onCreate` called `startForeground()`
unconditionally → the throw was **uncaught** → process death → restart → crash loop. This is
the actual "goes offline after a few seconds" Bug 6 behavior — the earlier FGS-launch-site fix
was necessary but not sufficient, because the restart path re-enters through `onCreate`.

Implication for the app: a sticky service's `onCreate` may run at ANY process state.
`startForeground()` there must be wrapped: on failure, log, and `stopSelf()` (which also cancels
the 5-second `startForegroundService()` follow-up obligation instead of triggering the
"did not then call startForeground" kill). Locks + engine start happen BEFORE the promotion
attempt so the mesh is restored even when foreground priority is refused. Empirically, the
system's sticky restart was NOT on the BG-start exemption list on this OEM — treat the
exemption list as best-effort, never as a guarantee.

### Discovery 2 — WifiLock cannot keep the radio powered while backgrounded (API 34+)
`dumpsys wifi` on the test device while Flash was backgrounded:

```text
WifiLock{flash:ws-mesh-wifi type=4 uid=1000 workSource=WorkSource{10445 com.transfer.flash}}
Low-latency uid watchlist:
    UidRec{uid=10445, lockCount=1, isFg=false, isFgExempt=false, isScreenExempt=false}
is_low_latency_activated=false
```

Per current reference docs, `WIFI_MODE_FULL_LOW_LATENCY` is active ONLY while the app is
foreground AND the screen is on; from API 34, `WIFI_MODE_FULL_HIGH_PERF` is automatically
**replaced** by `WIFI_MODE_FULL_LOW_LATENCY` (deprecated), so the old "keeps radio out of power
save even with screen off / background" lock no longer exists on modern Android. The WifiLock
is therefore retained (helps foreground + screen-on hot path) but is NOT part of the
background-liveness story. Background survival rests on: FGS priority + partial wake lock
(CPU) + the battery-optimization exemption.

### Discovery 3 — battery-optimization exemption is the user-facing lever
`dumpsys deviceidle` showed Flash NOT on the doze whitelist; `am get-standby-bucket` returned 10
(ACTIVE) only while in use. The Settings "Background transfers" toggle now fires
`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (permission `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)
so the user can exempt Flash from AOSP Doze/App Standby. Caveat recorded honestly: Transsion
("Phone Master"/"Phoenix" — visible in the device's own doze whitelist) applies a SECOND,
OEM-specific auto-kill that AOSP exemption does not control; on such devices the user may
additionally need Settings → Battery → Flash → allow background activity.

### Project implication
Bug 6 fix stack: (1) crash-proof `startAsForeground` with graceful `stopSelf` fallback;
(2) locks + engine start ordered before promotion; (3) user-initiated battery-optimization
exemption on the Background transfers toggle. Verified: build green, crash loop eliminated in
code. Physical two-phone re-verification still required (see `logs/errors.md` ERROR-020).

## 2026-08-31 - Foreground mesh service must start from a visible activity

### Android version / API level
- Project target SDK: 36
- Foreground-service background-start restriction applies to Android 12 / API 31+
- Type-specific foreground-service permissions apply to target/API 34+

### APIs / permissions involved
- `ContextCompat.startForegroundService`
- `foregroundServiceType="connectedDevice"`
- `FOREGROUND_SERVICE`
- `FOREGROUND_SERVICE_CONNECTED_DEVICE`
- `CHANGE_WIFI_MULTICAST_STATE`

### Official documentation source
- Launch a foreground service: https://developer.android.com/develop/background-work/services/fgs/launch
- Background-start restrictions: https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- Foreground-service types: https://developer.android.com/develop/background-work/services/fgs/service-types

### Project implication
Android 12+ rejects most foreground-service launches after an app is already in the background. Flash therefore starts `FlashBackgroundService` synchronously from `MainActivity.onStart`, while the activity is user-visible, and deliberately does not stop it from `onStop`; the service keeps the WebSocket mesh and NSD runtime alive after backgrounding. The previous launch inside asynchronous `DiscoveryEngineHolder.ensureStarted` was timing-dependent and could occur after the activity had stopped.

The `connectedDevice` type remains appropriate for the local-network mesh. Its Android 14+ prerequisites are satisfied by the manifest's `FOREGROUND_SERVICE_CONNECTED_DEVICE` and `CHANGE_WIFI_MULTICAST_STATE` declarations. `ContextCompat.startForegroundService` preserves the API 24-25 fallback to `startService`.

## 2026-08-18 - Pixel 7 local-network permission issue

### Android version / API level
- Project compile SDK: 37
- Project target SDK changed from 37 to 36 for the LAN MVP.

### APIs / permissions involved
- `ACCESS_LOCAL_NETWORK`
- `INTERNET`
- `NsdManager`

### Official documentation source
- Android local network permission: https://developer.android.com/privacy-and-security/local-network-permission
- Android 17 behavior changes: https://developer.android.com/about/versions/17/behavior-changes-17
- Android `NsdManager` reference: https://developer.android.com/reference/android/net/nsd/NsdManager

### Project implication
Android documentation says `ACCESS_LOCAL_NETWORK` is required only for apps targeting Android 17 / SDK 37 or higher. For apps targeting SDK 36 or lower, local network access is implicitly granted through `INTERNET`, and apps should not declare or request `ACCESS_LOCAL_NETWORK`.

During Pixel 7 testing, the app logged repeated system-server errors:

```text
Operation not found: uid=10315 pkg=com.transfer.flash(null) op=ACCESS_LOCAL_NETWORK
```

The Pixel also showed a system-mediated local-network device prompt that was not part of this app's UI. For the current LAN MVP, the app now targets SDK 36 and no longer declares `ACCESS_LOCAL_NETWORK`. When the app returns to target SDK 37, it needs a deliberate runtime permission or system-device-picker flow.

## 2026-08-18 - LAN NSD kickoff

### Android version / API level
- Project compile SDK: 37
- Project target SDK: 36
- Project min SDK: 24

### APIs / permissions involved
- `NsdManager`
- `NsdServiceInfo`
- `WifiManager.MulticastLock`
- `INTERNET`
- `ACCESS_NETWORK_STATE`
- `ACCESS_WIFI_STATE`
- `CHANGE_WIFI_MULTICAST_STATE`

### Official documentation source
- Android `NsdManager` reference: https://developer.android.com/reference/android/net/nsd/NsdManager
- Android NSD guide: https://developer.android.com/develop/connectivity/wifi/use-nsd

### Project implication
- NSD registration and discovery are asynchronous and must be stopped when the app no longer needs them.
- `NsdManager.resolveService` remains usable for the minSdk 24 MVP path, but current documentation deprecates it on newer API levels in favor of service-info callbacks that keep service addresses current.
- mDNS reception over Wi-Fi can require a multicast lock on older devices / extension levels. The LAN MVP acquires a non-reference-counted multicast lock only while LAN discovery is running.
- API 37 targets need to account for local network restrictions. The MVP currently avoids that path by targeting SDK 36 until the local-network runtime permission/user flow is implemented.

### Current project implication
The first LAN implementation uses classic NSD discovery and per-service resolution to keep compatibility down to API 24. A later reliability pass should introduce the newer `registerServiceInfoCallback` path for API levels/extensions where it is available.

## 2026-09-09 - tydtech clip-mic PTT button: 4 intents per press, Zello hook is the public one

### Android version / API level
Observed on an MT6789 phone (rugged/PTT white-label, tydtech system service tag � a
Shenzhen ODM firmware layer). Implicit-broadcast rules are API 26+: manifest-declared
receivers never see these actions, and API 34+ requires an explicit export flag on every
runtime registration.

### APIs / permissions involved
- `ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED)`
- `adb shell am broadcast -a <action>` (hardware-free test path)

### Behavior (logcat, one press of the main button)
Four broadcasts fire simultaneously for the same press:
- `shmaker.android.intent.action.SCANER_KEYEVENT_DOWN/UP` (barcode-scanner trigger reuse)
- `android.intent.action.ptt.down/up` and `android.intent.action.PTT.down/up` (generic conventions)
- `com.zello.ptt.down/up` (Zello walkie-talkie hook)

Volume/play-pause/voice buttons do NOT produce custom broadcasts: they route through the
standard `mt6789-mt6366 Headset Jack` input device (normal headset-remote keys, catchable
in `Activity.onKeyDown` if ever needed � not implemented in v1).

### Project implication
- Listen to `com.zello.ptt.down` ONLY via an engine-lifetime dynamic receiver
  (`DiscoveryEngineHolder.registerPttReceiver`); the other three actions would 4x the
  fan-out and are ignored by the filter.
- No new permission, no manifest receiver entry.
- Other vendors will differ; nothing beyond the Zello action is assumed.

## 2026-09-10 - Background PTT transmit must re-enter foreground before microphone capture

### Android version / API level
Android 12+ restricts starting foreground services from the background, and Android 14+
additionally checks while-in-use microphone permission when a `microphone` foreground service is
created. A runtime permission grant does not by itself make background microphone capture eligible.

### APIs / permissions involved
- `RECORD_AUDIO`
- `FOREGROUND_SERVICE`
- `FOREGROUND_SERVICE_MICROPHONE`
- `ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE`
- `ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`

### Official documentation sources
- Android foreground-service launch restrictions:
  https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- Foreground-service types and microphone while-in-use restrictions:
  https://developer.android.com/develop/background-work/services/fgs/service-types#microphone
- Restrictions on starting foreground services that need while-in-use permissions:
  https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start#wiu-restrictions

### Project implication
- A hardware PTT broadcast received while Flash is backgrounded must not directly create a
  microphone foreground service or assume `AudioRecord` will provide usable samples.
- The press is deferred and surfaced through the foreground activity/notification path; capture
  starts only after Flash is visible and microphone permission is confirmed. If that path cannot
  run, v1 may fall back to the non-audio PTT ping rather than silently opening the microphone.
- A talking session uses the `microphone` service type. A receiving session uses
  `mediaPlayback`; call semantics and `Notification.CallStyle` are not reused for PTT.
- This platform rule is separate from Flash's call/PTT/voice-note ownership gate: both Android
  eligibility and exclusive in-app audio ownership must succeed before capture starts.

## 2026-09-28 - OEM freezers ignore the foreground service and the battery whitelist (Transsion "Hiber")

### Android version / API level
Seen on Android 14 (API 34), Transsion XOS (Infinix X6882B). Not an AOSP behaviour: the freezer is Transsion's own
`Hiber/sceneManager` in `system_server`. Other OEMs ship similar ones (see dontkillmyapp.com, a community source).

### APIs / permissions involved
- Foreground service (manifest types `connectedDevice|dataSync`), partial wake lock, Wi-Fi multicast lock
- `dumpsys deviceidle whitelist` (what "Battery: Unrestricted" sets), appop `RUN_ANY_IN_BACKGROUND`

### Evidence (measured, ERROR-074)
- `Hiber/sceneManager: freeze uid: 10455 com.transfer.flash` about 10 s after every screen-off, `unfreeze ...
  reason:appToTop` only when Flash came to the front. Flash logged nothing in between.
- The foreground service, the deviceidle whitelist, `RUN_ANY_IN_BACKGROUND=allow` and standby bucket ACTIVE did not
  prevent it. `dumpsys hiber` fails; there is no shell switch.

### Official documentation sources
None: the behaviour is outside the Android platform. Android's own rules (foreground services keep a process
runnable; https://developer.android.com/develop/background-work/services/fgs) do not hold on this device.

### Project implication
- On Transsion phones with default settings Flash sends and receives nothing while the screen is off: no
  keepalive, no messages, no calls. No connection mode (PC5) can change that.
- The user must exempt Flash in the OEM's own settings. Reported, **not verified here**: Settings → Battery → power
  saving → untick Flash under "screen-off sleep" and "screen-off push block"; Phone Master → Auto-start management
  → allow. Verify on the device before the final test pass (plan P8) and then write the exact path into the app.
- Before trusting any screen-off measurement, grep logcat for `Hiber` (PC0 runbook §4 step 4).
- An in-app hint (detect `Build.MANUFACTURER` in {INFINIX, TECNO, ITEL} and link to the settings) is a candidate
  UI task; it needs a component doc first (AGENTS.md §34) and a verified settings path.

### Addendum 2026-10-02 - the owner's three candidate fixes for the Transsion freeze (assessed, none built)
The owner pasted a community write-up (Don't Kill My App style; source and date not recorded, **community claim**, not verified here).
Its claims: Transsion's phone manager hardcodes OEM whitelists; WhatsApp is woken by FCM and YouTube by audio focus / MediaSession.
Three workarounds came from it. Assessment against this app (no code changed):

1. **Guide the user to the OEM screens** (an Intent to a `ComponentName` in `com.transsion.phonemaster`). Recommended first, because it
   needs no new permission or service and it is already half there: Settings "Background transfers" requests the battery exemption
   and then tries the OEM screen (`OemBatteryOptimizationHelper`, with a MainActivity fallback). **Discrepancy to settle on the
   device:** the helper uses `com.transsion.phonemaster.autostart.AutoStartActivity`; the pasted text uses
   `com.transsion.phonemaster.autostart.AutoStartManageActivity`. Phone Master activities differ by version and the `ComponentName`
   may be missing, so every launch needs `resolveActivity`/try-catch and a fallback to the app's own settings page. Test `HIB-01`.
   An autostart permission does not by itself prove the freezer will spare Flash; EXP-002 already shows the battery exemption is not enough.
2. **Silent audio loop in a `mediaPlayback` foreground service** (the idea is that Hiber spares an app holding audio focus).
   Unverified on this handset. Costs: continuous audio output wakes the audio stack and drains battery; Play policy and the Android 14+
   foreground-service-type rules (`mediaPlayback` needs a real media use) put a store release at risk; a call or a music app would
   have to share audio focus. It is an experiment, not a design: test `HIB-02`, measure battery and whether `Hiber` still logs `freeze`.
3. **High-priority FCM data messages.** This is how WhatsApp is woken, but it needs a push server holding a key plus Google Play
   Services on the phone. Flash has no server and no Google dependency (checked 2026-10-02: no Firebase or Play Services entry in
   any Gradle, version-catalog or manifest file), and "no server, no account" is a product property. Not recommended unless the owner
   changes that property; it would also tell Google that "someone messaged you". Needs an ADR before any work.

Suggested order: 1, then 2 as a measured experiment, 3 only if both fall short. All measured claims stay as in the 2026-09-28 entry above
(freeze about 10 s after screen-off; Infinix 4 % vs Samsung 90 % delivery with the screen off, EXP-002).

### Update 2026-10-02 (b) - the Transsion options checked against public sources
- **Guide the user: real.** dontkillmyapp.com (Tecno page; the Infinix page returned 404, so XOS steps are unconfirmed there) lists:
  Battery Lab, Power Saving Management off; Phone Master, Auto-start Management allow; lock the app in the Recents list (lock icon);
  Power Boost off in Power Marathon; App Booster; Sleep Mode and the screen-off options ("Sleep when screen is off", "Block push
  notifications when screen is off"). A Dimagi CommCare support page reports the same for HiOS and XOS and says a registered
  foreground service is still killed. Same page, verbatim: **"No known solution on the developer end."** The app can only guide the user.
  *community sources, not verified on the Infinix here.*
- **Silent audio loop: unproven.** A search found no source that Transsion's freezer spares a process that plays audio; the claim came
  from the owner's pasted text. Android defines `mediaPlayback` as "continue audio or video playback from the background"
  (https://developer.android.com/develop/background-work/services/fgs/service-types, checked 2026-10-02); a silent loop is outside
  that intent. Experiment HIB-02 only.
- **Companion Device Manager: a real server-free option, unproven here.** After a companion association the app may hold
  `REQUEST_COMPANION_RUN_IN_BACKGROUND`, `REQUEST_COMPANION_USE_DATA_IN_BACKGROUND` and
  `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`; Android 16 adds `startObservingDevicePresence()`; device filters are
  Bluetooth, BLE or Wi-Fi (https://developer.android.com/develop/connectivity/bluetooth/companion-device-pairing, checked 2026-10-02).
  Flash has no Bluetooth code, and nothing says Transsion's freezer honours the exemption. Experiment only; recorded as HIB-04.
- **Already in the code, server-free:** the sender's durable outbox keeps retrying (a message to a frozen phone is late, not lost; not
  measured on the Infinix) and discovery re-arms on screen-on (ERROR entry of 2026-09-30). **Idea, not built:** tell the sender the
  other phone is probably asleep.
- **FCM stays excluded:** it needs a push server and Google Play Services (owner: no server).

## 2026-10-02 - Mobile hotspot: phones joined to it cannot reach each other (client isolation)

### Android version / API level
Seen on an Infinix Hot 50 hotspot (ERROR entry of 2026-09-30); the owner reports the same on a hotspot generally (2026-10-02).

### APIs involved
`SoftApConfiguration` (tethered hotspot), `WifiManager.startLocalOnlyHotspot` (API 26), `WifiAwareManager` (API 26),
`WifiP2pManager` (Wi-Fi Direct).

### Official documentation sources (checked 2026-10-02)
- https://source.android.com/docs/core/connect/wifi-softap: does **not** mention client isolation.
- https://developer.android.com/develop/connectivity/wifi/localonlyhotspot: local-only hotspot exists "to enable applications on devices
  connected to the Wi-Fi hotspot to communicate with each other"; no internet; permission `NEARBY_WIFI_DEVICES` (API 33+) or
  `ACCESS_FINE_LOCATION` (to API 32); one request per app.
- https://developer.android.com/develop/connectivity/wifi/wifi-aware: API 26+, no access point, publish/subscribe discovery, data path
  through `WifiAwareNetworkSpecifier` (IPv6), `NEARBY_WIFI_DEVICES` on 13+, hardware dependent, may not work while Wi-Fi Direct, SoftAP
  or tethering is in use on some devices.
- https://developer.android.com/develop/connectivity/wifi/wifip2p: Wi-Fi Direct connects "without an intermediate access point";
  `NEARBY_WIFI_DEVICES` on 13+; the doc does not say whether normal Wi-Fi can stay connected at the same time.

### Project implication
- Isolation is most likely a phone-maker setting, not Android behaviour; which models do it is unmeasured (HOT-01).
- Today's discovery cannot cross it. Options and trade-offs: `docs/FUTURE-OPTIMIZATION.md` FO-06. Nothing is built.

## 2026-09-28 - Reading the connected Wi-Fi band without location permission (G2)

### Android version / API level
All supported levels. API 31+ reads `WifiInfo` from `NetworkCapabilities.getTransportInfo()`; below that,
`WifiManager.getConnectionInfo()` (deprecated in API 31).

### APIs / permissions involved
- `ConnectivityManager.getActiveNetwork` / `getNetworkCapabilities` (ACCESS_NETWORK_STATE)
- `WifiInfo.getFrequency()` (ACCESS_WIFI_STATE); both are normal permissions the app already declares.

### Official documentation sources
- https://developer.android.com/reference/android/net/wifi/WifiInfo (checked 2026-09-28): the class documentation
  names SSID and BSSID as the fields redacted without location permission. Frequency is not listed.
  **Verified in part:** the page was read through a search summary (the direct fetch returned only navigation), and
  no device has been checked yet.

### Project implication
- `AndroidNetworkBand` requests no location permission. A frequency of 0 or less (redacted, or unknown) reads as
  UNKNOWN, so a redacting OEM degrades to "no band shown", never to a wrong band.
- A phone hosting the hotspot reports UNKNOWN: its default network is cellular, and its own AP band needs a system API.
- Device check pending (GROUP-VIDEO-PLAN §8 G2): confirm a real frequency on the Infinix (API 34) and the V760.

## 2026-10-02 - Picture-in-picture and the proximity screen-off for calls (ADR-067)

### Android version / API level
- Picture-in-picture: `enterPictureInPictureMode` and `PictureInPictureParams` from API 26; `setAutoEnterEnabled` from API 31.
- Proximity: `PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK` (guarded by `isWakeLockLevelSupported`); the app already holds `WAKE_LOCK`.

### Official documentation source
- https://developer.android.com/develop/ui/views/picture-in-picture (fetched 2026-10-02, **verified**): the activity needs
  `android:supportsPictureInPicture="true"` and `android:configChanges="screenSize|smallestScreenSize|screenLayout|orientation"` to avoid being
  relaunched on the transition; `setAutoEnterEnabled(true)` (API 31+) enters PiP without `onUserLeaveHint`; PiP params from API 26.
- The proximity wake lock was **not re-fetched** this session (the API has existed since API 21); treat the exact release behaviour as unverified
  until `CALLX-08` is run.

### Project implication
- `MainActivity` now declares both attributes and is no longer recreated on a size change (Compose handles it); the activity's state in
  `remember` survives a PiP transition.
- Below API 31 the user enters PiP from the call's More panel; no `onUserLeaveHint` override was added.
- PiP is auto-enabled only while a live 1:1 video call exists and is switched off when it ends.
- Device check pending: `CALLX-06` (PiP), `CALLX-08` (proximity), on a Samsung and the Infinix (Transsion may behave differently).

## Discovery review 2026-10-03: multicast lock on API 34+ for an app-owned UDP socket (UNVERIFIED)
- **API / version:** `WifiManager.MulticastLock`, Android 14 (API 34) and later.
- **What the code assumes:** `NsdTransport` and `AndroidMulticastSocketFactory` both skip the explicit lock from API 34 ("the framework manages it"). For NSD this matches the platform
  `NsdService` holding its own lock (`docs/network/PC0-RUNBOOK.md`). Nothing found in the official documentation says the platform lock also covers a `MulticastSocket` the app opens itself.
- **Project implication:** while NSD holds a lock the chipset filter is open for every socket, so the multicast beacon works by side effect; when NSD is not browsing (ECO idle) it may hear nothing.
  Source status: *not verified* (a documentation search returned only API-reference headings). Settled by the device check `DISC-07`; do not change the lock rule before it runs.

## 2026-10-05 - Group secrets, Room schema v8, and Auto Backup / Data Extraction protection (GM-2)

### Android version / API level
All supported Android versions (API 24+).
- API 24–30: legacy Auto Backup governed by `res/xml/backup_rules.xml`.
- API 31+ (Android 12+): Data Extraction rules governed by `res/xml/data_extraction_rules.xml`.

### APIs / files involved
- `app/src/main/res/xml/backup_rules.xml` (`<exclude domain="database" path="." />`)
- `app/src/main/res/xml/data_extraction_rules.xml` (`<exclude domain="database" path="." />`, `<exclude domain="device_database" path="." />`)
- Room schema v8: `group_secret`, `group_invite`, `group_join_request` tables in the primary SQLCipher encrypted database.

### Official documentation sources
- https://developer.android.com/guide/topics/data/autobackup (verified): on Android 12+ `android:dataExtractionRules` takes precedence over `android:fullBackupContent`; `device-transfer` must be explicitly configured because `allowBackup="false"` does not prevent OEM device-to-device transfers.

### Project implication
- The `group_secret` table stores 32-byte group encryption secrets (`secretWrapped` column). The database is encrypted at rest via SQLCipher with a passphrase protected by AndroidKeyStore (`KeystorePassphraseProvider`).
- Because `backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude `domain="database"` and `domain="device_database"` from both `<cloud-backup>` and `<device-transfer>`, group secrets and encrypted chat databases never leave the device to Google Drive or unencrypted device migration tools.
- Restoring onto another device would fail to open the database anyway (as the AndroidKeyStore master key is non-exportable hardware-backed), but excluding the files prevents quota exhaustion, unopenable file leaks, and corrupted state on new devices.


## Addendum 2026-10-08 - Background delivery on Transsion: what the official documentation allows

- Android developer documentation (read 2026-10-08): starting a foreground service from the background is allowed for a high-priority FCM message, Companion Device Manager (with `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`), exact alarms for user actions, boot broadcasts, battery optimisation disabled, and device/profile owners. Android 14+ forbids creating camera, microphone or location foreground services from the background even then.
- Companion Device Manager presence is BLE and Bluetooth only, not Wi-Fi. Android 16 deprecates the string-based `startObservingDevicePresence`/`onDeviceAppeared`.
- None of these is documented to unfreeze a process that an OEM freezer holds; whether Transsion's Hiber respects them is unverified (HIB-04, HIB-06, HIB-07). Project impact and ranked options: `docs/network/TRANSSION-BACKGROUND-DELIVERY-RESEARCH.md`.

## 2026-10-14 - AndroidKeyStore self-signed certificate binding (B0.1) unprovable on host JVM

### Android version / API level
- All supported Android versions (API 24+).
- `KeyGenParameterSpec`, `AndroidKeyStore`, StrongBox (API 28+).

### Official documentation source
- https://developer.android.com/privacy-and-security/keystore (read 2026-10-14, **verified**): "Use the Android Keystore provider to create and use keys stored inside the device's Trusted Execution Environment (TEE) or StrongBox."
- https://developer.android.com/reference/java/security/KeyStore (read 2026-10-14, **verified**): "The KeyStore class provides an interface to a security token or credential store." The `AndroidKeyStore` provider is a platform provider provided by the Android OS framework and is not available in standard Java/JVM runtimes without physical device hardware or system emulation.

### Project implication
- The `AndroidKeyStore` security provider does not exist on a standard JVM (`KeyStore.getInstance("AndroidKeyStore")` throws `KeyStoreException`). `core:security` has no Robolectric dependency and no fake keystore mock (dependency addition is forbidden without approval).
- Therefore, `KeystoreFlashCrypto` cannot be instantiated in `androidHostTest` on the JVM. Any host test attempting to assert keystore binding on plain JVM would either fail with `KeyStoreException` or degenerate into a tautological test on pure Java `KeyPairGenerator` that proves nothing about AndroidKeyStore.
- **Status of Android B0.1 on JVM vs Device:** On the plain JVM, B0.1 remains unprovable by automated host unit tests (by-construction reading only from `KeystoreFlashCrypto.kt` lines 74-79 and 104-107). On physical hardware, B0.1 was verified via instrumented test and live TLS handshake under `ORGT-B01` (Infinix X6882B, Android 14 / API 34; run by an agent session at owner request; owner to confirm; see section below).
- **Phase B2 Gate Requirement:** Physical device test `ORGT-B01` has been executed and logged in `logs/progress.md` and `docs/testing/TEST-BACKLOG.md` (owner to confirm).

## 2026-10-14 — AndroidKeyStore physical device observations (ORGT-B01: certificate validity and hardware backing)

### Android version / API level
- Android 14 (API 34), build `ro.build.version.release=14`, `ro.build.version.sdk=34`, model `Infinix X6882B`.

### APIs / components involved
- `java.security.KeyStore` (`"AndroidKeyStore"`)
- `android.security.keystore.KeyGenParameterSpec.Builder.setCertificateNotAfter`
- `android.security.keystore.KeyInfo.isInsideSecureHardware`
- `com.transfer.flash.core.security.crypto.KeystoreFlashCrypto`

### Official documentation source
- RFC 5280 Section 4.1.2.5.1 (UTCTime): "Where YY is greater than or equal to 50, the year SHALL be interpreted as 19YY; and Where YY is less than 50, the year SHALL be interpreted as 20YY."
- https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setCertificateNotAfter(java.util.Date) (read 2026-10-14, **verified**): "Sets the end of the validity period for the self-signed certificate of the generated key pair."
- https://developer.android.com/reference/android/security/keystore/KeyInfo#isInsideSecureHardware() (read 2026-10-14, **verified**): "Returns true if the key resides inside secure hardware (e.g., Trusted Execution Environment (TEE) or Secure Element (SE))."

### Observed platform behaviour on physical handset
1. **Certificate Validity Wrapping (Y2050 UTCTime):**
   `KeystoreFlashCrypto` sets certificate validity to 25 years (`now + 25L * 365 * 24 * 60 * 60 * 1000`), which evaluates to year 2051 from 2026. AOSP `AndroidKeyStoreKeyPairGeneratorSpi` serializes this certificate notAfter date using 2-digit `ASN1UTCTime` (`511006085339Z`) instead of `ASN1GeneralizedTime`. Because YY = 51 >= 50, every standard RFC 5280 X.509 parser (including Android's `OpenSSLX509Certificate` and Java's `CertificateFactory`) decodes `cert.notAfter` as `Sat Oct 06 08:53:39 GMT 1951`.
2. **Hardware Key Backing:**
   On the Infinix X6882B (MediaTek Helio G99), `KeyInfo.isInsideSecureHardware` evaluated to `true`, confirming the ECDSA P-256 identity key material is generated within and non-exportable from hardware TEE / secure enclave.
3. **Public Key SPKI Equality:**
   Byte-for-byte SPKI comparison and SHA-256 fingerprint comparison confirmed that `crypto.identityPublicKeyEncoded == cert.publicKey.encoded` (`F5ACB0C2AC578DE80D5FCCDF4600B316147F4AF6EBC4D37A9C4D28505510E49D`).

### Project implication
- **Custom Trust Verification Mandatory:** A standard platform `X509TrustManager` or strict validity validator would immediately reject the leaf certificate as expired in 1951. Flash's P2P TLS architecture bypasses standard PKIX expiry verification by design, authenticating peers strictly by public key SHA-256 pinning via `TofuPinVerifier` and `OrgMemberStatement`. Any future TLS verification logic must maintain this invariant and NOT reject self-signed peer certificates based on PKIX date checks.
- **B0.1 Verified on Device:** Confirmed on physical hardware that the key enrolled with is identical to the TLS leaf certificate presented on LAN.

<!-- folded 2026-10-16 from logs/streams/R-spike/platform-notes-additions.md (integration of agent/R-spike); the fragment stays as the full record -->

# Android Platform Notes (Stream R-spike Additions)

## 2026-10-16 — Bluetooth Permissions, Discovery Scanning, In-App Bonding, and Companion Device Manager

### Android version / API level
- Android 12 (API level 31) and higher: Runtime permissions `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT` required.
- Android 11 (API level 30) and lower: Install-time `BLUETOOTH` and `BLUETOOTH_ADMIN`, plus runtime `ACCESS_FINE_LOCATION` for discovery scanning.
- Android 8.0 (API level 26) and higher: `CompanionDeviceManager` available for companion device association without runtime location permissions.

### APIs / permissions involved
- Manifest permissions:
  - `<uses-permission android:name="android.permission.BLUETOOTH_SCAN" android:usesPermissionFlags="neverForLocation" />`
  - `<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />`
  - `<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" android:maxSdkVersion="30" />`
  - `<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />`
  - `<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" android:maxSdkVersion="30" />`
- APIs:
  - `BluetoothAdapter.startDiscovery()` and `BluetoothAdapter.cancelDiscovery()`
  - Broadcast intents: `BluetoothDevice.ACTION_FOUND`, `BluetoothAdapter.ACTION_DISCOVERY_STARTED`, `BluetoothAdapter.ACTION_DISCOVERY_FINISHED`, `BluetoothDevice.ACTION_BOND_STATE_CHANGED`
  - `BluetoothDevice.createBond()`
  - `android.companion.CompanionDeviceManager`, `BluetoothDeviceFilter`, `AssociationRequest`

### Official sources
- Official guide: Bluetooth permissions: https://developer.android.com/develop/connectivity/bluetooth/bt-permissions (checked 2026-10-16; verified)
- Official guide: Find Bluetooth devices: https://developer.android.com/develop/connectivity/bluetooth/find-bluetooth-devices (checked 2026-10-16; verified)
- Official reference: BluetoothDevice.createBond(): https://developer.android.com/reference/android/bluetooth/BluetoothDevice#createBond() (checked 2026-10-16; verified)
- Official guide: Companion device pairing: https://developer.android.com/develop/connectivity/bluetooth/companion-device-pairing (checked 2026-10-16; verified)

### Discovery 1 — `BLUETOOTH_SCAN` with `neverForLocation` avoids location prompts but requires verification on physical radios
On Android 12+, declaring `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` allows apps to discover nearby Bluetooth devices without prompting the user for location access (`ACCESS_FINE_LOCATION`). This places the permission prompt into the user-friendly "Nearby devices" group rather than the sensitive location group.
However, official documentation specifically notes that the operating system filters out certain Bluetooth LE advertisements/beacons when this flag is present. Because classic Bluetooth (BR/EDR) inquiry discovery is used for Bluetooth KISS TNCs, physical device verification (`BT-R11`) is required to confirm whether the VR-N76 / UV-Pro handheld transceivers are received via `ACTION_FOUND` across major OEM implementations.

### Discovery 2 — `createBond()` provides in-app pairing without forcing users to system Bluetooth settings
Prior groundwork in 2026-10-09 relied strictly on querying already-paired devices (`BluetoothAdapter.getBondedDevices()`), requiring the operator to leave Flash and pair via system settings.
Calling `BluetoothDevice.createBond()` directly initiates pairing from within Flash. The OS manages the necessary PIN or numeric comparison overlay on top of Flash's screen and notifies completion via `ACTION_BOND_STATE_CHANGED` (`BOND_BONDING` -> `BOND_BONDED` or `BOND_NONE`). This keeps pairing within the app while respecting platform security boundaries.

### Discovery 3 — Discovery is an active radio hog; canceling before connecting and bounding duration is mandatory
`BluetoothAdapter.startDiscovery()` significantly throttles radio bandwidth and increases latency for any active Bluetooth connection. Furthermore, continuous background discovery rapidly drains battery.
Project rules established in R-spike:
1. Active discovery scans must be bounded by an automatic timeout (12 seconds in `RadioSpikeActivity`).
2. Scans must cancel immediately on activity lifecycle stop/pause (`onStop`).
3. Active discovery must be cancelled before initiating bonding or opening RFCOMM sockets.

### Discovery 4 — Companion Device Manager provides zero-location pairing but enforces an uncustomizable system dialog
`CompanionDeviceManager` (API 26+) provides an association workflow where the OS displays a system chooser dialog matching a `BluetoothDeviceFilter` without requiring location or scan permissions.
However, the CDM chooser cannot be customized or themed using `FlashTheme` tokens, and requires strict filter criteria (matching specific device names or service UUIDs). If the radio firmware advertises an unpredicted name or omits SDP records prior to pairing, CDM fails to present the device to the user.
Therefore, Flash's custom Jetpack Compose list is the primary recommended design, with CDM kept as an architectural fallback if `neverForLocation` encounters OEM filtering.

<!-- folded 2026-10-16 from logs/streams/R-link/platform-notes-additions.md (integration of agent/R-link, with integrator corrections); the fragment stays as the full record -->

# Android Platform Notes Additions — Stream R-link

## Foreground Service Type `connectedDevice` on Android 14 (API 34) & Android 15 (API 35)

- **Date verified**: 2026-10-16
- **Official Documentation Sources**:
  - Android Developers: *Foreground service types are required* (Android 14 changes)
    `https://developer.android.com/about/versions/14/changes/fgs-types-required#connected-device`
  - Android Developers: *Foreground service types and permissions*
    `https://developer.android.com/develop/background-work/services/fg-service-types#connected-device`
  - Android Developers: *Behavior changes: all apps (Android 15)*
    `https://developer.android.com/about/versions/15/behavior-changes-all`

### 1. Requirements for `connectedDevice`
1. **Manifest Declaration**:
   - Must declare `<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" />`. (Normal permission; granted automatically at install time).
   - In `<service>`, must specify `android:foregroundServiceType="connectedDevice"`.
2. **Runtime Invocation on API 34+ (Android 14+)**:
   - `Service.startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)` must explicitly pass the type flag. Calling the legacy 2-argument `startForeground(id, notification)` without type flag defaults to the manifest type on API 34, but passing `ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` avoids ambiguity and meets CTS requirements.
   - If started with a type not declared in the manifest, Android 14+ throws `MissingForegroundServiceTypeException`.
3. **Notification Permission (Android 13+ / API 33+)**:
   - Notification display requires runtime `android.permission.POST_NOTIFICATIONS`. If denied, the service still runs in foreground, but the notification is suppressed (or appears in the Task Manager).
4. **Android 15 Behavior & Lifetime**:
   - Android 15 introduces execution timeouts (6-hour limits) for `dataSync` and `mediaProcessing`, but `connectedDevice` is **exempt** from the 6-hour timeout as long as communication with the external device is maintained.
   - The service must be shut down promptly (`stopSelf()` / `stopForeground(STOP_FOREGROUND_REMOVE)`) when the device disconnects or is no longer communicating.
5. **OEM Battery & App Standby Constraints**:
   - Aggressive OEM battery savers (Transsion HiOS/XOS, Xiaomi MIUI/HyperOS, Samsung OneUI) may freeze or terminate background apps even with an active foreground service unless battery optimization is disabled by the user ("Unrestricted"). No claim of background reliability on Transsion hardware until verified on physical test devices.

### 2. Architecture in Flash
- Pure logic policy: `RadioServicePolicy` in `:core:radio` (`commonMain`), pure Kotlin, decides whether the service should run based on `RadioGatewayState`:
  - `shouldServiceRun(state)`: returns true iff `state.isEnabled` AND `state.connectState is Connected`.
  - Determines honest notification title and text (e.g. "Radio Connected — VR-N76", "Radio Disconnected — Reconnecting...").
- Host adapter: `RadioLinkService` in `:app` (`app/src/main/java/com/transfer/flash/service/RadioLinkService.kt`), thin Android `Service` bound to gateway lifecycle, passing `ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` on API 34+.

## Radio audio bridge research (stream R-audio, BT-R10, 2026-10-16)

- **Verified:** Directly validated against official documentation (Android Developers / Microsoft Learn / Bluetooth SIG) or empirical test runs.
- **Reported:** Published in official manufacturer manuals, datasheets, or firmware release notes.
- **Community-claim:** Observed in amateur radio forums, APRS user groups, or third-party write-ups.
- **UNPROVEN:** Hypothesized or asserted in earlier plan drafts without authoritative verification; must remain unproven until tested on hardware.

---

## 1. Bluetooth Hands-Free Profile (HFP) Roles and Protocols

### Facts
1. **Dual HFP Roles (Audio Gateway vs. Hands-Free Unit):**
   - *Status:* **Verified** (Bluetooth SIG HFP Specification v1.8 / v1.9, checked 2026-10-17; https://www.bluetooth.com/specifications/specs/hands-free-profile-1-9/).
   - **Audio Gateway (AG):** The device that acts as the gateway of the audio, both for input and output (typically a cellular phone or PC). Service Class UUID: `0x111F` (`0000111F-0000-1000-8000-00805F9B34FB` - `HandsfreeAudioGateway`) or `0x1112` (`HeadsetAudioGateway`).
   - **Hands-Free Unit (HF):** The device that acts as the remote audio input/output mechanism (typically a wireless car kit, headset, or speaker-mic). Service Class UUID: `0x111E` (`0000111E-0000-1000-8000-00805F9B34FB` - `Handsfree`).
   - **Interoperability Constraint:** An HFP connection requires strictly one AG and one HF. Two AG devices cannot establish an HFP link to each other; two HF devices cannot establish an HFP link to each other.

2. **HFP Signaling and Audio Bearers:**
   - *Status:* **Verified** (Bluetooth SIG HFP Specification v1.8, checked 2026-10-17).
   - Control signaling operates over an RFCOMM channel using AT commands (e.g., `AT+BRSF` for supported features, `AT+CIND` for call indicators, `AT+BCS` for codec selection).
   - Voice audio is transmitted strictly over a synchronous SCO (Synchronous Connection-Oriented) or eSCO (Extended SCO) physical link, negotiated after the RFCOMM control connection is established.
   - Codecs: Narrowband speech uses CVSD at 8 kHz sampling rate (~64 kbps). Wideband speech (HFP 1.6+) uses mSBC at 16 kHz sampling rate.

3. **VR-N76 Advertised Bluetooth Audio UUIDs:**
   - *Status:* **Verified** (Empirical observation in `EXP-023` on Windows 11 host, 2026-10-16).
   - The VR-N76 advertises a service with UUID `0000111F-0000-1000-8000-00805F9B34FB` under the name `VR-N76 Hands-Free HF`.
   - Note on role naming vs. UUID: Although the device name includes "HF", UUID `0x111F` is the standard Bluetooth SIG identifier for `HandsfreeAudioGateway`. Whether the radio firmware acts as an AG (expecting to connect outward to wireless headsets) or as an HF (expecting to connect inward to smartphones) when audio is routed remains **UNPROVEN**.

---

## 2. Android Audio Routing and Bluetooth SCO APIs

### Facts
1. **Modern Communication Device Routing (Android 12+, API 31+):**
   - *Status:* **Verified** (developer.android.com/reference/android/media/AudioManager#setCommunicationDevice(android.media.AudioDeviceInfo), checked 2026-10-17; https://developer.android.com/develop/connectivity/bluetooth/bt-permissions).
   - `AudioManager.setCommunicationDevice(AudioDeviceInfo device)` is the official API on API 31+ for routing VoIP and communication audio.
   - Target device must have `device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO`.
   - Replaces deprecated legacy APIs: `startBluetoothSco()`, `stopBluetoothSco()`, and `setBluetoothScoOn()`.
   - Requires `AudioManager.mode = AudioManager.MODE_IN_COMMUNICATION`.
   - Requires runtime permissions: `RECORD_AUDIO` and `BLUETOOTH_CONNECT` (on API 31+), plus `MODIFY_AUDIO_SETTINGS`.
   - Audio routing is released via `AudioManager.clearCommunicationDevice()`.

2. **Bluetooth Headset Profile Proxy:**
   - *Status:* **Verified** (developer.android.com/reference/android/bluetooth/BluetoothHeadset, checked 2026-10-17).
   - Obtained via `BluetoothAdapter.getProfileProxy(context, listener, BluetoothProfile.HEADSET)`.
   - Provides `getConnectionState(BluetoothDevice)` returning `STATE_CONNECTED`, `STATE_CONNECTING`, `STATE_DISCONNECTED`.
   - `isAudioConnected(BluetoothDevice)` indicates whether the synchronous SCO audio channel is physically established.

3. **Android Hands-Free Client Role Limitation:**
   - *Status:* **Verified** (Android Open Source Project / developer.android.com, checked 2026-10-17).
   - Standard Android smartphone builds (AOSP / Google Pixel / Samsung OneUI) support only the **Audio Gateway (AG)** role for HFP.
   - The `BluetoothHeadsetClient` (HF role) profile is restricted to Android Automotive OS (AAOS) for car head units. A standard Android smartphone cannot connect to another AG as a client headset.

---

## 3. Windows Core Audio (WASAPI) Endpoint Model for Bluetooth Hands-Free

### Facts
1. **Windows Audio Endpoint Enumeration via Core Audio / COM:**
   - *Status:* **Verified** (learn.microsoft.com/en-us/windows/win32/coreaudio/mmdevice-api, checked 2026-10-17; https://learn.microsoft.com/en-us/windows/win32/api/mmdeviceapi/nn-mmdeviceapi-immdeviceenumerator).
   - Endpoints are enumerated via `IMMDeviceEnumerator::EnumAudioEndpoints(EDataFlow, DWORD dwStateMask, IMMDeviceCollection**)`.
   - Data flows: `eRender` (playback/speaker) and `eCapture` (recording/microphone).
   - State masks: `DEVICE_STATE_ACTIVE` (0x1), `DEVICE_STATE_DISABLED` (0x2), `DEVICE_STATE_NOTPRESENT` (0x4), `DEVICE_STATE_UNPLUGGED` (0x8).
   - Roles: `eConsole` (games/system), `eMultimedia` (music), `eCommunications` (telephony, VoIP).

2. **Dual-Endpoint Architecture for Bluetooth Devices in Windows:**
   - *Status:* **Verified** (learn.microsoft.com/en-us/windows-hardware/drivers/audio/bluetooth-bypass-audio-streaming, checked 2026-10-17).
   - Windows exposes Bluetooth audio devices through two distinct endpoint pairs:
     1. **Stereo Playback (A2DP):** High-definition render endpoint (e.g., 44.1/48 kHz, 16/24-bit stereo). Playback only; no mic capture.
     2. **Hands-Free AG Audio (HFP):** Bidirectional communications endpoint managed by `BthHfenum.sys` (Microsoft Bluetooth Hands-Free Audio driver). Render and capture are both narrowband 8 kHz CVSD or 16 kHz mSBC mono.

3. **Windows Hands-Free Endpoint Connection Behavior & EXP-023 Diagnosis:**
   - *Status:* **Verified** (Empirical validation in `EXP-023` and Windows Audio Architecture docs, checked 2026-10-17).
   - On Windows 10 and 11, the Windows Bluetooth Audio stack does NOT keep the Bluetooth SCO voice channel open in an idle state.
   - In `EXP-023`, clicking "Connect" in Windows Settings / Sound Control Panel failed with "failed because no call was active" because Windows treats the HFP audio endpoint as an on-demand telephony bearer.
   - A Hands-Free endpoint will only open its SCO bearer when an active WASAPI audio stream is initialized (`IAudioClient::Initialize`) with `eCommunications` or via Windows Call/Telephony APIs (`Windows.ApplicationModel.Calls`).
   - If the paired device is not ready to negotiate the HFP RFCOMM service level connection or if it advertises an unexpected role, Windows marks the audio endpoint as `DEVICE_STATE_UNPLUGGED` or refuses to transition to `DEVICE_STATE_ACTIVE`.

---

## 4. Vero Telecom VGC VR-N76 / BTECH UV-Pro Manufacturer Material

### Facts
1. **App-Defined Radio Architecture:**
   - *Status:* **Reported** (Vero Telecom VR-N76 User Manual; https://www.verotelecom.com/, checked 2026-10-17).
   - The VR-N76 is designed to connect to the "HT App" (Android/iOS) over Bluetooth SPP / BLE for frequency programming, APRS messaging, and network radio cross-linking.

2. **Supported Bluetooth Accessories:**
   - *Status:* **Reported** (Vero Telecom Accessories Datasheet: BHM-79, BHM-88, BS-PTT; checked 2026-10-17).
   - The radio natively pairs with wireless speaker-microphones (BHM-79, BHM-88) and wireless Bluetooth PTT buttons (BS-PTT).
   - In this mode, the radio's internal firmware acts as the **Audio Gateway / Master Host** communicating with the peripheral mic and speaker.

3. **Bluetooth VOX (Voice-Operated Exchange):**
   - *Status:* **Reported** (BTECH UV-Pro Firmware v0.8.0 Release Notes and VR-N76 manual, checked 2026-10-17; https://baofengtech.com/).
   - Firmware v0.8.0 added "Bluetooth VOX", enabling the radio to detect incoming voice audio from a paired Bluetooth audio peripheral and automatically trigger transmitter PTT without pressing a physical button.
   - Syllabic delay caveat: Voice-activated transmission inherently incurs a 100–300 ms attack delay (clipping the beginning of speech) and an unkey hold delay (transmitting dead air/tail).

4. **Software PTT via Bluetooth Command:**
   - *Status:* **UNPROVEN**.
   - Standard Bluetooth HFP has no AT command for RF PTT transmission (HFP is a telephone call profile, not a two-way radio profile).
   - The BS-PTT wireless button uses custom BLE GATT packets (`39144315-32FA-40DB-85ED-FBFEBA2D86E6`).
   - Whether Flash can issue a software command over BLE or SPP to key the analog RF transmitter without relying on VOX is **UNPROVEN**.

5. **Inbound RF Audio Discriminator Routing over Bluetooth:**
   - *Status:* **UNPROVEN**.
   - When an analog FM signal breaks squelch on the radio receiver, does the radio route discriminator audio into the Bluetooth SCO uplink (acting as a microphone stream to a connected smartphone/PC)?
   - When paired to a wireless headset (radio as AG), it routes audio to the headset speaker. But when paired to a phone, whether the radio functions as an audio source for received RF is **UNPROVEN**.

## 2026-11-01 - Wake locks, screen state, FGS idleness and audio focus (Stream G, ADR-280..285)

Platform facts the Wave 3 Android stream relied on. Each is marked **verified** (the page was opened and says this),
**reported** (believed true, no source opened) or **not checked**, per §13 of `AGENTS.md`.

### Android version / API level
- `WakeLock.acquire(long timeout)`: API 1.
- `PowerManager.isInteractive()`: API 20 (replaced the deprecated `isScreenOn()`).
- `RECEIVER_NOT_EXPORTED` for context-registered receivers: required from API 34 (behaviour published with Android 14).
- `Service.onTimeout(int, int)` for a `dataSync` foreground service: API 35 (Android 15).
- Audio focus (`AUDIOFOCUS_LOSS`, `AUDIOFOCUS_REQUEST_FAILED`): API 8, reworked in API 26.

### 1. `PowerManager.WakeLock.acquire(long timeout)` - **verified**
https://developer.android.com/reference/android/os/PowerManager.WakeLock#acquire(long) (fetched 2026-11-01)

Acquires the lock and guarantees release after the given timeout if the caller has not released it. A safety timeout is what
keeps a leaked lock from blocking AP suspend when a background task fails or aborts.

- **Not verified:** that Play/Vitals penalise a continuous background wake lock past a specific hour threshold. No policy page
  stating such a number was opened; the project's reason to bound the lock rests on the leak argument alone.
- **Project implication:** `DiscoveryEngineHolder` applies `WAKE_LOCK_TIMEOUT_MS = 10 min` to every acquisition and holds
  bounded leases for background workers (ADR-280). The lock is now released when the last peer session, transfer, call, PTT
  floor or lease goes.

### 2. `PowerManager.isInteractive()` - **verified**
https://developer.android.com/reference/android/os/PowerManager#isInteractive() (fetched 2026-11-01)

`true` when the device is interactive — the screen is on and able to show content.

- **Project implication:** gates the discovery downscale to ECO (ADR-283) and the Transsion keep-alive audio (ADR-285). Note
  it is not the same question as "is the app foreground": a device can be interactive with Flash in the background, which is
  why `FlashBackgroundService`'s idle stop asks both.

### 3. Context-registered screen receivers need `RECEIVER_NOT_EXPORTED` - **verified**
https://developer.android.com/about/versions/14/behavior-changes-14#context-registered-broadcasting (fetched 2026-11-01)

Apps targeting API 34+ must pass `RECEIVER_EXPORTED` or `RECEIVER_NOT_EXPORTED` when registering a receiver from a context.
Protected system broadcasts — `ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`, `ACTION_USER_PRESENT` — are the
`ContextCompat.RECEIVER_NOT_EXPORTED` case (they are sent by the system, never by another app).

- **Project implication:** `DiscoveryEngineHolder` and `TranssionHiberKeepAlive` both register with
  `ContextCompat.RECEIVER_NOT_EXPORTED`. Left off, the registration throws on API 34+, which would have taken the whole
  screen-state feature down on the devices it matters most for.

### 4. Android 15 `dataSync` foreground-service hard timeout - **verified**
https://developer.android.com/about/versions/15/behavior-changes-15#data-sync-timeout (fetched 2026-11-01)

A `dataSync` foreground service has a cumulative 6-hour budget per 24 hours. At the limit the system calls
`Service.onTimeout(int, int)` and the app has a few seconds to stop the service; failing to call `stopSelf()` is an ANR or a
crash.

- **Project implication:** `FlashBackgroundService.onTimeout` must pause every transfer the plan names before `stopSelf()`.
  `TimeoutStopPlan` now counts `Verifying` as well as `Transferring` (ADR-282) — a multi-gigabyte file spends longer hashing
  than the row says it is "transferring", and that is exactly where the budget can land.

### 5. Google Play policy on `connectedDevice` foreground services - **verified** (policy sentence), **reported** (standby claim)
https://support.google.com/googleplay/android-developer/answer/13392821 (fetched 2026-11-01)

`FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` may only be maintained while actively communicating or interacting with an external
connected device, so holding it indefinitely with nothing connected is a policy violation.

- **Reported, not verified:** that holding it also keeps the process out of the `RESTRICTED`/`RARE` App Standby buckets.
  Plausible, but no page opened says so. The policy sentence alone justifies the idle stop.
- **Project implication:** `FlashBackgroundService.evaluateServiceIdleStop` stops the service after a 30 s grace period with
  no sessions, transfers, calls, PTT or online hub relay and no foreground interactivity — unless the user opted into "Keep
  listening in the background" (ADR-284). The timer is re-armed from `MainActivity.onStop`, re-reads the live state when it
  expires, and can re-arm after a declined round.

### 6. Audio focus: a lost focus must not be re-requested at once - **verified**
https://developer.android.com/media/optimize/audio-focus (fetched 2026-11-01)

When another app takes audio focus the system sends `AUDIOFOCUS_LOSS`; a permanent loss means stop playing and do not
immediately ask for focus again. Thrashing focus makes the other app's playback stutter or pause.

- **Project implication:** `TranssionHiberKeepAlive` arms a 10-minute cooldown on `AUDIOFOCUS_LOSS` or a refused request,
  during which it falls back to the Bluetooth-scan or network-traffic shield, and clears the cooldown when the app is
  foregrounded (ADR-285). Residual, stated for the record: during that window the shield it would have used is spent, so a
  Transsion device may freeze — the right trade against interrupting the user's music, but not a free one.

### 7. SAF document metadata for a verified resume (ADR-352) - **verified**
https://developer.android.com/reference/android/provider/OpenableColumns (fetched 2026-11-05)
https://developer.android.com/reference/android/provider/DocumentsContract.Document (fetched 2026-11-05)

- `OpenableColumns.SIZE` is "The number of bytes in the file identified by the openable URI. Null if unknown."
  Providers that serve openable URIs must support the column, but a null size is explicitly allowed.
- `DocumentsContract.Document.COLUMN_LAST_MODIFIED` is required for document providers but "may be null if unknown";
  `COLUMN_SIZE` is likewise nullable.
- **Project implication:** `Wiring.readSourceIdentity` queries each column on its own inside `runCatching`, treats
  absent/null/negative values as unknown, and always computes the first-64-KiB SHA-256 by opening the URI. The digest is
  the content signal (ADR-352); size and modification time are also checked when both sides report them, and any
  difference refuses the resume. A `file://` URI uses
  `File.length()`/`lastModified()`. Querying the two optional columns together would let one unsupported column fail the
  whole cursor and lose the other signal, so they are separate queries.

### 8. Foreground-service start deadline (API 26+) - **verified**
https://developer.android.com/reference/android/content/Context#startForegroundService(android.content.Intent) (fetched 2026-11-05)
https://developer.android.com/develop/background-work/services/fgs (fetched 2026-11-05)

- `Context.startForegroundService()` requires the service to call `startForeground()` within five seconds. If it does not, the
  system throws `android.app.RemoteServiceException$ForegroundServiceDidNotStartInTimeException` on the main thread; the process
  is killed, not merely warned.
- **Project implication:** `FlashBackgroundService.onCreate` now promotes first, before constructing or starting
  `TranssionHiberKeepAlive`; the keep-alive start is dispatched to `Dispatchers.Default`. This is a platform deadline, not a
  device-specific workaround. The 2026-10-26 Infinix log is the evidence (`ERROR-984` bundle).

### 9. App-specific receive and voice storage (ADR-356) — verified documentation

Checked 2026-11-07 for the app's API 24+ support. Android distinguishes persistent app-specific files from cache files and provides app-specific external storage without new broad storage permission. Flash uses its existing app-specific FlashReceived directory for completed receives and a dedicated private sent voice directory for submitted recordings. FileProvider grants use the existing receive roots and the new narrow `sent/Voice messages/` root. Export uses the existing sharing flow. Device playback and export remain RECEIVE-CAT-02. [Android Developers app-specific storage](https://developer.android.com/training/data-storage/app-specific)

## 2026-11-07 — Offline Hub revocation state in app-private storage

**Verified against Android Developers for API 21+, including Flash's minSdk 24.** `Context.getNoBackupFilesDir()` supplies an internal directory excluded from automatic remote backup and needs no extra permissions. Flash derives the current directory path at runtime and stores signed revocation state beneath it. This preserves the list across process restart and avoids restoring an older list from Android's automatic backup. [Android Developers Context reference](https://developer.android.com/reference/android/content/Context#getNoBackupFilesDir())

The existing Android file helper keeps the temporary and destination files in the same directory, checks rename success and now syncs revocation-list writes before replacement. The Windows Android-host JVM uses atomic NIO replacement because Windows `File.renameTo` failed when a destination already existed. Physical Android replacement remains part of HUBREADY-04. [Android Developers File reference](https://developer.android.com/reference/java/io/File#renameTo(java.io.File))

## 2026-11-07 — Exclude submitted voice recordings from backup

**Verified against Android Developers.** Android 7–11 (API 24–30) uses the manifest's
`fullBackupContent` rules. Android 12+ (API 31+) uses `dataExtractionRules`, with separate
cloud backup and device-to-device sections. A file-domain exclusion applies recursively
under `filesDir`. Flash excludes `sent` in all three applicable sections, so existing and new
submitted recordings keep their local playback paths. Physical restore verification is
REL22-01. [Android Developers Auto Backup documentation](https://developer.android.com/identity/data/autobackup).

## 2026-11-07 — Widget pinning API guard

**Verified against Android Developers.** `AppWidgetManager.requestPinAppWidget` and its
launcher capability query require Android 8.0 (API 26). Flash still supports API 24–25.
The widget helper returns false below API 26 and annotates that guarantee for release lint.
[AppWidgetManager](https://developer.android.com/reference/android/appwidget/AppWidgetManager#requestPinAppWidget(android.content.ComponentName,%20android.os.Bundle,%20android.app.PendingIntent))
and [ChecksSdkIntAtLeast](https://developer.android.com/reference/kotlin/androidx/annotation/ChecksSdkIntAtLeast).

## 2026-12-05 — Transfer notification updates and terminal cleanup

Android may drop rapid updates submitted through `NotificationManagerCompat.notify()`. Reusing the same identity creates a fresh card if the previous one was dismissed. Explicit cancellation removes an ongoing card. `NotificationCompat.Builder.setTimeoutAfter()` requires Android 8.0 (API 26), so Flash's Android 7.x completion path uses its existing fallback. For Flash, a live transfer should have bounded progress updates and explicit terminal cleanup because a timeout on a replacement card only applies once that card is posted. Physical checks are `XFERNOTE-01/02`. [Android notification update and removal guidance](https://developer.android.com/develop/ui/compose/notifications/create-notification#update-notification) · [NotificationCompat.Builder](https://developer.android.com/reference/androidx/core/app/NotificationCompat.Builder#setTimeoutAfter(long)).

## 2026-12-05 — Engine and process lifetimes in a Flash app export

On the Android 14 (API 34) field device, the app export shows a Flash server starting and network sessions stopping. Android's `ApplicationExitInfo.getReason()` and `getTimestamp()` are available from API 30 for distinguishing process exits from in-process engine restarts on a matching capture. WorkManager's periodic interval has a 15-minute floor and execution depends on constraints and system scheduling. A roughly ten-minute pattern in the app export is insufficient to identify its caller. A separate system log also supplies notification manager and app exit evidence outside Flash's rotating file. [ApplicationExitInfo](https://developer.android.com/reference/android/app/ApplicationExitInfo) · [WorkManager periodic work](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work#schedule-periodic-work) · [Field log review](audit/2026-12-05-android-full-log-review.md).

## 2026-12-14 · C9 private wallpaper import (min API 24, compile 37)

Verified [Photo Picker](https://developer.android.com/training/data-storage/shared/photopicker) — use the single-image contract and consume its temporary URI grant immediately. No broad media permission or persistent URI. [BitmapFactory.Options](https://developer.android.com/reference/android/graphics/BitmapFactory.Options) supports bounds-only reads and power-of-two sampling. [ExifInterface](https://developer.android.com/reference/android/media/ExifInterface) accepts an input stream from API 24. Read orientation on a fresh stream before the sampled decode. OEM format support and actual memory are CUST-09 checks.

[Backup rules](https://developer.android.com/identity/data/autobackup) — exclude the file-domain wallpapers directory from legacy Auto Backup and Android 12+ cloud and device transfer. A missing image reference falls back to the inherited ground.

## 2026-12-14 · C12 presentation only

Verified for API 21+ in the [PowerManager reference](https://developer.android.com/reference/android/os/PowerManager#ACTION_POWER_SAVE_MODE_CHANGED) that saver changes require a registered receiver. Read isPowerSaveMode for the current value. The [battery monitoring guide](https://developer.android.com/training/monitoring-device-state/battery-monitoring) describes the sticky ACTION_BATTERY_CHANGED with level and scale. Read it for the initial percentage and ignore absent or invalid values. Use a composition-scoped receiver with AndroidX registration and remove it on disposal. No polling or background service on Android.
