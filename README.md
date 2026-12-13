<p align="center">
  <img src="art/flash-icon.png" alt="Flash" width="120" height="120">
</p>
<p align="center">
  <img src="art/flash-wordmark-dark.png#gh-light-mode-only" alt="Flash" height="52">
  <img src="art/flash-wordmark-light.png#gh-dark-mode-only" alt="Flash" height="52">
</p>

# Flash

**Peer-to-peer file transfer, messaging and calling for Android, Windows and Linux desktop.** Flash
discovers nearby devices over your local network (Wi-Fi, Ethernet or a phone hotspot) and opens a
direct encrypted channel for files, chat and calls. Direct LAN use works offline without an account
or server. Independent organisations can opt into a self-hosted Flash Hub for enrolled devices that
need off-LAN messaging, file delivery or call signalling. Free and open source under Apache-2.0.

Built as a set of small Kotlin Multiplatform library modules (Android and desktop JVM targets) so you can
take the whole engine or just the transport pieces you need. Supports **Android 7.0 (API 24) and up**.

[![](https://jitpack.io/v/Soko-Aerial/Flash.svg)](https://jitpack.io/#Soko-Aerial/Flash)

## Get the app

Download Flash for Android, Windows, or Linux from the
[Flash 2.3.2 release](https://github.com/Soko-Aerial/Flash/releases/tag/v2.3.2).
Use `Flash-2.3.2.apk` as the default Android download and choose the EXE or MSI on Windows.
Verify Android and Windows files against `SHA256SUMS.txt` and Linux files against `SHA256SUMS-linux.txt`.

- **Android 7.0 (API 24) or newer.** Allow app installation from your download source, then open the APK.
  **If you have `v2.0.0-beta` installed, uninstall it first** (this deletes its chats and pairings): that build was signed with a
  debug key and Android will not update it with the release-signed 2.1.0+ builds. Updates after 2.1.0 install in place.
- **Windows 10/11 x64.** Per-user install, no administrator rights. Exit Flash from the tray before upgrading.
  The installers are unsigned. If SmartScreen blocks the verified download, choose *More info*, then *Run anyway*.
- **Linux x86-64.** Use the `.deb` on Debian or Ubuntu, or extract the `.tar.gz` for a per-user setup. Linux desktop
  packages are built from the permanent `linux` branch (`origin/linux`), separate from `dev` and `main`.
  See [Install Flash on Linux](docs/install-linux.md) for the commands.
- For Nearby discovery, connect both devices to the same LAN. When discovery misses a reachable peer, use **Connect by IP** with the address and port shown in the peer's Nearby screen.
- The Flash Hub ships on a separate experimental server beta line. The Radio gateway and Android screen presenter are experimental. See
  [CHANGELOG.md](CHANGELOG.md).

## Install the library

Flash is distributed via [JitPack](https://jitpack.io). Add the repository and the umbrella artifact (`core-engine`).
The example uses the published `v2.2.0-beta.3` tag.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("com.github.Soko-Aerial.Flash:core-engine:v2.2.0-beta.3")
}
```

This branch documents the upcoming SDK beta `v2.3.0-beta.1`. Use that version once its JitPack build is
available to consume the API described here. The [release build guide](docs/release-build.md#publishing-the-library-jitpack-and-the-webrtc-fork)
covers local Maven builds under `com.transfer.flash`. See [published modules](#published-modules) for smaller dependencies.

## Quick start

One call builds and starts the engine. Keep it alive in your host while you observe peers, pair,
and transfer files. The Android `:sample:consumer` module exercises the same public API.

```kotlin
import android.content.Context
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.engine.Flash
import com.transfer.flash.core.engine.FlashConfig
import com.transfer.flash.core.engine.FlashEngine
import com.transfer.flash.core.transfer.model.FlashTransferId
import kotlinx.coroutines.flow.first

// Call off the main thread: create() opens the encrypted database synchronously.
fun createFlashEngine(context: Context): FlashEngine =
    Flash.create(context, FlashConfig(displayName = "My Device"))

// Call after pairing. fileUri is the content URI from Android's file picker.
suspend fun offerFile(
    engine: FlashEngine,
    pairedPeerId: String,
    fileUri: String,
    fileSize: Long,
): FlashResult<FlashTransferId> {
    val peer = engine.discovery.discoveredEndpoints
        .first { endpoints -> endpoints.any { it.deviceId.value == pairedPeerId } }
        .first { it.deviceId.value == pairedPeerId }

    return engine.transfers.sendFile(
        targetDevice = peer.device,
        fileUri = fileUri,
        displayName = "photo.jpg",
        fileSize = fileSize,
    )
}
```

By default the receiver must accept the offer. A successful result gives you a transfer ID, and
`engine.transfers.activeTransfers` reports progress and completion. Close the engine when the host
is done with it, after any transfers you want to finish.

### `FlashConfig` knobs

| Field | Default | Meaning |
|---|---|---|
| `displayName` | `null` | Friendly name advertised to peers; falls back to the stored device name. |
| `enableResume` | `true` | Both Android (`Flash.create`) and desktop (`DesktopEngine`) persist transfer state in the encrypted Room database to resume direct transfers across restarts (ADR-362); a custom JVM factory controls its own persistence. |
| `autoAcceptIncoming` | `false` | `true` = accept inbound offers automatically; `false` (default) = gate each with `engine.transfers.acceptIncoming(id)` / `declineIncoming(id)`. |
| `receivedFilesPath` | `null` | Absolute destination directory. The Android factory defaults to its app-specific receive directory. The legacy Android `FlashConfig` overload takes `receivedFilesDir: File?`. |


### Pairing (`engine.pairing`)

Devices that are discovered and connected are not trusted until they are paired. `engine.pairing`
(a `FlashPairing`, available since `2.1.0-beta.3`) runs the same commit-then-reveal pairing the Flash apps
use, over the `FLASH_PAIR` frames `Flash.create()` already routes. It has no UI; a phone, a watch or a
desktop host draws its own:

```kotlin
val pairing = engine.pairing ?: error("this engine has no pairing")

// Initiator: ask a discovered peer to pair. Both devices then show the same 6-digit code.
pairing.beginPair(peerId = peer.deviceId.value, peerName = peer.device.friendlyName)

// Observe the pairing in progress (null when idle) and draw the code from it.
pairing.pairing.collect { ui -> /* ui?.numericCode, ui?.peerName, ui?.phase */ }

// Both users confirm the codes match, then:
pairing.acceptLocal()      // or pairing.declineLocal()

pairing.trustedPeers       // StateFlow<List<FlashTrustedPeer>>
pairing.messages           // SharedFlow<String>: short sentences to show the user
pairing.revoke(peerId)     // forget a pairing
```

`beginPair` is safe to call from the main thread; it never blocks on the socket.

## Lifecycle

`Flash.create(...)` owns a shared `CoroutineScope` plus the network, discovery, and
database resources, so the returned `FlashEngine` is an `AutoCloseable`. **Always pair it
with `engine.close()`** — from `Activity.onDestroy`, `ViewModel.onCleared`, or a DI
scope teardown. `close()` cancels the scope, stops discovery/network, and closes the
encrypted database. It is idempotent, so calling it twice is safe.

## Developer Guide & Documentation

Flash includes a comprehensive, modular documentation suite located in [`docs/developer-guide/`](docs/developer-guide/README.md):

| Guide / Section | Description |
|---|---|
| [**Beginner's Guide**](docs/developer-guide/getting-started/beginner-guide.md) | Step-by-step setup, prerequisites, Maven coordinates, and complete "Hello World" connection & file transfer tutorial. |
| [**Architecture Overview**](docs/developer-guide/getting-started/architecture-overview.md) | Multi-module hierarchy, dependency boundaries, lifecycle management, and reactive state paradigms. |
| [**18 Per-Module Guides**](docs/developer-guide/README.md#1-documentation-map) | Documentation for each of the 14 `:core:*` and four `:ui:*` library modules. |
| [**Ultra-Low Resource Devices (Scenario 1)**](docs/developer-guide/scenarios/scenario-1-ultra-low-resource.md) | Building for devices far more constrained than standard phones (<512MB RAM, IoT, POS, smartwatches, 2.4GHz radios) with memory caps and single-stream transfers. |
| [**Custom Extensions & Architecture (Scenario 2)**](docs/developer-guide/scenarios/scenario-2-custom-extensions.md) | Custom transports (Bluetooth/BLE, LoRa, USB OTG), custom storage sinks, HSM hardware cryptography, and UI whitelabeling. |
| [**Open Protocol Specification (Scenario 3)**](docs/developer-guide/scenarios/scenario-3-open-protocol-interop.md) | Wire protocol specification and interop requirements (no runnable Python, Rust, or Go client samples are shipped; see the scenario note). |
| [**Practical Integration Examples**](docs/developer-guide/examples/) | Standalone module usage, full-stack application integration, and running Flash as a headless background daemon. |

## Performance Modes & Hardware Tiering (ADR-022)

Flash avoids hardcoded flagship assumptions by grading CPU, memory, radio airtime, and UI complexity through `FlashPerformanceMode` and `FlashTransferProfile`:

| Profile tier | Target hardware | Streams | Base / max chunk | Worker / shared queue | 1:1 video capture | Voice call Opus | Preview profile |
|---|---|---|---|---|---|---|---|
| **`ULTRA_LOW`** | Severely constrained handsets, slow storage, 2.4 GHz only | 1 | 16 / 32 KiB | 2 / 2 frames | 240p at 10 fps | 60 ms, DTX | 256 px, video thumbnails off |
| **`LOW`** | Constrained phones and embedded hosts | 1 | 32 / 64 KiB | 2 / 4 frames | 360p at 15 fps | 60 ms, DTX | 256 px, video thumbnails off |
| **`MEDIUM`** | Mid-tier phones, older laptops | 2 | 64 / 256 KiB | 8 / 16 frames | 540p at 24 fps | 20 ms, DTX | 512 px, video thumbnails on |
| **`HIGH`** | Flagships, desktop workstations | 4 | 64 / 1024 KiB | 16 / 64 frames | 1080p at 30 fps | 20 ms, DTX | 1024 px, video thumbnails on |

These are configured values from `FlashTransferProfile`, `FlashVideoProfile` and `FlashVoiceProfile`.
The UI also sets preview sizes for individual surfaces. Group video caps the outbound picture at
540p in `HIGH` and 360p in other tiers (ADR-098). Screen sharing has a separate profile (ADR-102).

## Voice & video calls

Calling is reachable through `Flash.create`, but it is **opt-in and host-built**. The facade owns
the seam — `engine.calls`, `engine.attachCalling(...)`, routing of inbound `FLASH_CALL` frames and
the signaling-recovery window it drives from the sessions it already observes — while the engine
itself is yours to construct, because a call needs three things only an app can supply: a signaling
channel (your `sendFrame`), runtime microphone/camera grants, and a `microphone|camera` foreground
service declared in your own manifest. So you depend on `core-calling` directly:

```kotlin
dependencies {
    implementation("com.github.Soko-Aerial.Flash:core-calling:v2.2.0-beta.3")
    implementation("com.github.Soko-Aerial.Flash:ui-callui:v2.2.0-beta.3")   // optional in-call screen
}
```

`core-calling` brings the WebRTC bindings with it. Since 2.1.0-beta those are Flash's own published artifact,
`com.github.Soko-Aerial.Flash:webrtc-kmp-android` (and `webrtc-kmp-jvm` for desktop), a vendored fork of
`com.shepeliev:webrtc-kmp` (Apache-2.0; the changes are listed in `third_party/webrtc-kmp/MODIFICATIONS.md`) that is
built and published in the same JitPack build as the other modules, so there is nothing extra to add. A **desktop JVM**
app that places calls must also choose the native libwebrtc for its operating system, for example
`runtimeOnly("dev.onvoid.webrtc:webrtc-java:0.19.0:windows-x86_64")` (or `linux-x86_64`, `linux-aarch64`, `macos-*`):
use the **same version** as the webrtc-java API resolved by your Flash release. The example above matches the
older release. For builds from this checkout the matching desktop native version is **1.0.2** (ADR-404).
Android needs nothing, the native libraries come
from `io.github.webrtc-sdk:android` on Maven Central.

`core-engine` declares `core-calling` as `compileOnly`, so the `FlashCalling` type is in the
facade's API but native WebRTC is **not** pulled in by the umbrella (see
[Published modules](#published-modules)).

Signaling is plain text (`FLASH_CALL …`), so any duplex text transport works — the Flash WebSocket
mesh is simply the one the sample app uses. Wire the outbound seam at construction and hand the
engine to the facade:

```kotlin
// outbound: every frame the module emits goes through your transport. `sendFrame` receives the
// typed `CallWireFrame` (encode it with `CallFrameCodec`) and the destination peer id, and returns
// whether it was sent. Everything after `sendFrame` (trust checks, call log, performance mode,
// roster names, ...) is optional.
val calling: FlashCalling = CallCoordinator(
    localDeviceId = myDeviceId,
    localName = myDisplayName,
    scope = myScope,
    sendFrame = { frame, peerId -> myTransport.send(peerId, CallFrameCodec.encode(frame)) },
)

// attach: from here the facade routes inbound FLASH_CALL frames to it and drives its
// signaling-recovery window from the live sessions it observes (ERROR-033) — you no longer
// hand-feed onInboundText / onSignalingLost yourself.
engine.attachCalling(calling)
```

With nothing attached, inbound call frames are recognized and dropped — they never reach the chat,
transfer or PTT parsers, and no calling class is loaded. `engine.detachCalling()` stops routing;
`engine.close()` detaches too. Detaching is deliberately not hanging up: the media, the audio route
and the foreground service are the host's, so ending a live call stays with your own
`calling.hangUp()`.

`calling.activeCall` is a `StateFlow<FlashCallUiState?>` — non-null while a call is in flight, so a
navigation layer pushes and pops its call route off that one flow. Pair it with
`calling.media` and hand both to `FlashCallScreen` from `ui-callui`. Grant the microphone (and, for
video, the camera) **before** calling `startCall`/`accept`: a microphone opened in the wrong audio
mode does not switch later.

**Screen share (ADR-102, 2.1.0-beta+):** `FlashCalling` also exposes `listShareSources()`, `startScreenShare(...)`,
`stopScreenShare()`, `setShareQuality(...)` and `dismissShareNotice()`. Desktop (Windows and Linux) supports presenting screens and windows,
and an experimental Android `MediaProjection` presenter is wired in `MainActivity` and `FlashScreenCaptureService`
alongside Android watching support. The share replaces the
camera track, one presenter per call, and the presenter encodes once per watcher (calls are a mesh), so watchers are capped
by device tier. Unit-tested, not device-verified (`SHARE-*` in `docs/testing/TEST-BACKLOG.md`).

**What the Flash apps themselves do:** the Android app (`DiscoveryEngineHolder`) and the desktop app (`DesktopEngine`) construct
`CallCoordinator` themselves, with trust, roster, call-log and performance-mode callbacks, and route `FLASH_CALL` frames and
signaling recovery in their own code; they do not go through `Flash.create` + `attachCalling`. The facade path above is the
supported library contract and is covered by `DefaultFlashEngineTest`, but it is not what the shipped apps exercise.

**Cost:** `core-calling` bundles native WebRTC — roughly 30 MB per ABI. `core-engine` does not
declare it for a consumer, so an app that does not call simply does not depend on it. See
[`docs/architecture/public-api.md`](docs/architecture/public-api.md) §7 for the full contract.

## Push-to-talk (PTT)

PTT is **inside** the umbrella: `core-engine` declares `api(project(":core:ptt"))`, so a
`core-engine` consumer already has `core-ptt` on its classpath and needs no extra dependency. What
it is *not* is automatic — a live floor needs a microphone grant and a foreground service that only
your app's manifest can declare, so nothing is created until you ask for it:

```kotlin
// 1. Attach the seam. The facade supplies identity, trust and the live sessions; you supply policy.
val ptt: FlashPtt = engine.attachPtt(
    hasMicPermission = { checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED },
    isCallActive = { callTracker.isInCall },          // mic exclusivity: a call tears PTT down
    audioRateHz = { if (lowEndDevice) 8_000 else 16_000 },
) ?: return   // null only on a hand-assembled DefaultFlashEngine (no wiring to attach to)
```

Inbound frames are already routed for you — `Flash.create` dispatches `FLASH_PTT`/`FLASH_PTSS`
text and `PTT1` binary frames to the attached engine, and recognizes-and-drops them when nothing is
attached. On the way out:

```kotlin
ptt.onPttButton()                       // hardware key / UI press: toggles the floor
ptt.state.collect { /* Idle | Talking | Listening */ }
ptt.stats.collect { /* elapsed, RTT, loss, level, member count */ }
ptt.pings.collect { /* someone pressed PTT: tone + your own notification */ }
ptt.stopLocal()                         // notification "Stop"/"Leave" action
engine.detachPtt()                      // stops PTT, keeps the engine; engine.close() does this too
```

| Type | Role |
|---|---|
| `FlashPtt` | The whole contract: press, state/stats/notices/pings, inbound seams, leases, shutdown. |
| `PttSessionEngine` | The one implementation. Hosts construct it directly only when they own their own transport (the sample app does). |
| `PttPressOutcome` | `ACCEPTED`, `NO_PEERS`, `NO_MIC`, `CALL_ACTIVE`, `VOICE_NOTE_ACTIVE`. |
| `PttSessionStats` | `sessionId`, `role`, elapsed, RTT, loss, buffer depth, `amplitude01`, members. |
| `PttPingEvent` | A deduplicated inbound press: `eventId`, `fromDeviceId`, `senderName`, `sentAtMs`. |

Two host duties beyond the attachment: `ptt.acquireVoiceNoteLease()` before your own voice
recorder opens the mic (returns null when PTT or a call holds it — a lease only its owner can
release), and `ptt.onCallStarted()` when a call becomes active if your call engine is not the one
driving `isCallActive`. Frames are fail-closed like the rest of the protocol: a `from` that does not
match the authenticated transport peer, or an untrusted peer, is dropped — and still consumed, so
it never reaches the chat handlers. See
[`docs/architecture/public-api.md`](docs/architecture/public-api.md) §14 and
[`docs/protocol.md`](docs/protocol.md) for the wire format.

## Permissions

The consuming app owns its permissions and service declarations. Inspect Android's merged manifest
for any entries supplied by transitive dependencies.

**Required** (discovery + transport will not work without these):

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
<uses-permission android:name="android.permission.CHANGE_WIFI_MULTICAST_STATE" />
```

| Permission | Why |
|---|---|
| `INTERNET` | Open TCP/WebSocket sockets for LAN transport and, when configured, the Hub. |
| `ACCESS_NETWORK_STATE` | Detect connectivity/interface changes to (re)bind discovery. |
| `ACCESS_WIFI_STATE` | Read Wi-Fi/hotspot state to pick the right interface to advertise on. |
| `CHANGE_WIFI_MULTICAST_STATE` | Acquire a multicast lock so NSD/mDNS discovery packets arrive. |

**Optional** — if your host runs transfers in a foreground service, declare the permissions
that match the service types you use:

```xml
<uses-permission android:name="android.permission.WAKE_LOCK" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
```

| Permission | Why |
|---|---|
| `WAKE_LOCK` | Keep the CPU awake so a transfer completes with the screen off. |
| `FOREGROUND_SERVICE` | Base foreground-service permission. |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Declare it for the `connectedDevice` type when targeting API 34+. The `CHANGE_WIFI_MULTICAST_STATE` declaration above satisfies a runtime prerequisite for this type. |
| `FOREGROUND_SERVICE_DATA_SYNC` | Required when using the [`dataSync` type](https://developer.android.com/develop/background-work/services/fgs/service-types#data-sync) on apps targeting API 34+. |
| `POST_NOTIFICATIONS` | Show transfer-progress notifications (runtime-requested on API 33+). |

**Only if you use `core-calling`** — voice/video calls need a microphone, a foreground service that
survives the screen turning off, and control of the platform audio route:

```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.RECORD_AUDIO" />
<uses-permission android:name="android.permission.CAMERA" />
<uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA" />
```

```xml
<service
    android:name=".calling.YourCallService"
    android:exported="false"
    android:foregroundServiceType="microphone|camera" />
```

| Permission | Why |
|---|---|
| `RECORD_AUDIO` | Capture the local microphone. Runtime-requested; must be granted **before** `startCall`/`accept`. |
| `CAMERA` | Video calls only. Runtime-requested at call start. |
| `MODIFY_AUDIO_SETTINGS` | Put the platform into `MODE_IN_COMMUNICATION` and pick the output device. Install-time, no prompt. |
| `FOREGROUND_SERVICE_MICROPHONE` | FGS type for the in-call service (API 34+). |
| `FOREGROUND_SERVICE_CAMERA` | FGS type for a video call (API 34+). |

`MODIFY_AUDIO_SETTINGS` looks harmless and is not: without it `setMode`,
`setCommunicationDevice`/`setSpeakerphoneOn` and `startBluetoothSco` are all refused, and the call
silently runs on the *media* audio path — no hardware echo cancellation, a long playout buffer, and
a dead speaker button. Routing to an already-connected Bluetooth headset needs no `BLUETOOTH_*`
permission, so none is required.

**Only if you use push-to-talk** — a PTT session captures the microphone while talking and plays
audio while listening, and it must survive the screen turning off:

```xml
<uses-permission android:name="android.permission.RECORD_AUDIO" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />
```

```xml
<service
    android:name=".ptt.YourPttSessionService"
    android:exported="false"
    android:foregroundServiceType="microphone|mediaPlayback" />
```

| Permission | Why |
|---|---|
| `RECORD_AUDIO` | Capture the talker's microphone. Runtime-requested; the host reads it through the `hasMicPermission` lambda so a refusal becomes `PttPressOutcome.NO_MIC` instead of a silent session. |
| `FOREGROUND_SERVICE` | Base permission for foreground services on API 28+ when targeting API 28 or higher. |
| `FOREGROUND_SERVICE_MICROPHONE` | FGS type the talker claims (API 34+); without it a `microphone` promotion is refused. |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | FGS type a listener claims (API 34+). A listener needs no runtime grant. |

Like calling, PTT ships **no manifest of its own** — the permission declarations and the service
entry above are yours. The module deliberately does not start that service: `FlashPtt` exposes the
session state and the host decides how to keep the process alive (the sample app starts its service
on the Idle→session edge and stops it on return to Idle). Supply a notification to promote the
service. On API 33+ the notification permission controls whether users see it in the notification
drawer. Android also restricts background launches and microphone access, so hosts surface the
app for the user to complete a pending press. [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) · [Notification permission](https://developer.android.com/develop/ui/views/notifications/notification-permission)

Flash 2.3.2 targets API 36. Consumer apps targeting API 37 or higher must account for Android's
LAN access rules for NSD and local sockets. [Android local network permission](https://developer.android.com/privacy-and-security/local-network-permission)

If you add the optional Bluetooth radio gateway, see the [radio permissions](docs/developer-guide/modules/core/core-radio.md#4-android-bluetooth-permissions).

## Compatibility

| Axis | Requirement |
|---|---|
| **minSdk** | 24 (Android 7.0) |
| **compileSdk (Android consumer)** | At least 35 for `core-*`; use 37 if you add `ui-*`. |
| **Verified Android build toolchain** | AGP 9.3.1, Gradle 9.5.0, Kotlin 2.2.10 |
| **JDK (to run the build)** | 17+ |
| **Language/bytecode target** | Java 11 |

The AAR metadata declares the minimum `compileSdk` for each variant. The build toolchain above is
the combination exercised by the consumer checks.

The `core-engine` and `core-persistence` artifacts bundle **SQLCipher** for the
encrypted database, which ships native `.so` libraries for four ABIs (`arm64-v8a`,
`armeabi-v7a`, `x86`, `x86_64`). To avoid that footprint, use the **transport-only**
path (`core-transfer` + `core-network` + `core-discovery`, no database), or restrict
ABIs with `ndk { abiFilters(...) }` / an ABI split in your app. `core-calling` adds native
**WebRTC** on top of that (~30 MB per ABI) and is the reason calling is a separate artifact that
`core-engine` does not put on your compile classpath — the facade declares it `compileOnly` and you
add it when you call.

## Published modules

Take the umbrella, or compose only the lightweight pieces:

| Artifact | Tier | Room/SQLCipher? | Use when |
|---|---|---|---|
| `core-engine` | **Supported — umbrella** | Yes | You want discovery, pairing, chat and transfers through `Flash.create` on Android. |
| `core-common` | Supported — lightweight | No | Shared models/results (usually transitive). |
| `core-discovery` | Supported — lightweight | No | Peer discovery/advertising only. |
| `core-network` | Supported — lightweight | No | Connection/session transport only. |
| `core-enterprise` | Experimental Hub integration | No | Enrolment, directory, relay and trust. Messaging exports it for the Hub return types. |
| `core-transfer` | Supported — lightweight | No | Chunked file transfer without a database (DB-less resume off). |
| `core-security` | Supported — lightweight | No | Trust store / pairing primitives. |
| `core-hub-protocol` | Internal — shipped (pulled in by `core-security` and `core-enterprise`) | No | The enterprise-hub wire contract: certificates, relay frames, REST DTOs and signing bytes shared by the hub server and its clients (ADR-107). Not a public API; do not depend on it directly. |
| `core-persistence` | Supported — optional storage | Yes | Add cross-restart persistence to a lightweight setup. |
| `core-messaging` | Experimental — shipped (API may change) | Yes (transitive) | Chat repository; pulled in transitively by `core-engine`. Don't depend on it directly yet. |
| `core-calling` | Experimental — shipped | No (but ~30 MB WebRTC) | Voice/video calls. Reachable via `Flash.create` (`engine.attachCalling(...)`) — but the umbrella declares it `compileOnly`, so **add it yourself**; see [Voice & video calls](#voice--video-calls). |
| `core-ptt` | Experimental — shipped (API may change) | No | Push-to-talk floor, capture, playout and wire codecs. Included by `core-engine` on Android and JVM; the host calls `engine.attachPtt(...)`. See [Push-to-talk](#push-to-talk-ptt). |
| `core-radio` | Experimental — shipped (API may change) | No | KISS/AX.25 gateway, hardware links and radio chat. Add it explicitly for radio APIs and wire them in your host. See the [radio module guide](docs/developer-guide/modules/core/core-radio.md). |
| `core-swarm` | Experimental — shipped (API may change) | No | Sans-IO group swarm file transfer engine, piece math, manifest builder/codec, and FSW1 wire frames. Reachable via `FlashEngine.attachSwarm(...)` — pulled in transitively by `core-engine`. |
| `ui-theme` | Experimental — shipped | No | The Flash design system (colors, typography, motion, icons) for Compose. |
| `ui-platform-shims` | Experimental — shipped | No | Platform seams (back handling, clipboard, file picking, permissions, image decode, audio playback, voice capture) that `ui-chat` compiles against. Transitive — depend on it only if you are reimplementing the chat UI. |
| `ui-chat` | Experimental — shipped | No | The chat list / conversation / transfers / settings UI. Stateless; add `core-messaging` for its state types. |
| `ui-callui` | Experimental — shipped | No (`api`s `core-calling` and `core-ptt`) | `FlashCallScreen`, the full-screen in-call surface, and `PttSessionOverlayContent`, the shared push-to-talk session card. |
| `webrtc-kmp` (`-android`, `-jvm`) | Supporting — transitive | No | Flash's vendored fork of the `webrtc-kmp` bindings, published from this repository (ADR-103). `core-calling` depends on it; you do not name it. A desktop app also adds the native `dev.onvoid.webrtc:webrtc-java` classifier for its OS (see [Voice & video calls](#voice--video-calls)). |

A LAN-only, no-database transfer app can depend on just `core-transfer`,
`core-network`, and `core-discovery`, skipping the SQLCipher native libraries entirely.

The `ui-*` artifacts are Compose libraries and are deliberately stateless — every screen takes a
`*UiState` plus callbacks and holds no repository, so you can render Flash's UI over your own data
source, or take the engine and none of the UI. They build against `compileSdk 37` while the `core-*`
modules stay on 35.

**Dependency shape:** `core-engine` exports its discovery, network, security, messaging, transfer,
persistence, enterprise, swarm and PTT libraries on Android and JVM, along with `core-common`.
Calling is `compileOnly`, so add `core-calling` when you use calls. `core-radio` is a runtime
dependency through `core-messaging` and through `ui-chat` when selected. On JVM it brings in
jSerialComm and JNA. A radio host adds the module explicitly to use its API and supplies the
hardware and chat routing. `ui-chat` also uses `ui-platform-shims` at runtime.

### Desktop JVM consumers (KMP, since the migration)

Every `core-*` and `ui-*` module above is now a **Kotlin Multiplatform** library: the same root
coordinate that an Android consumer writes also serves a plain **desktop JVM** app. Variant-aware
resolution picks the per-target artifact automatically — `-android` for an Android build, `-jvm`
for a JVM build — so the dependency line is identical on both platforms:

```kotlin
// Desktop app/build.gradle.kts  (plugins { kotlin("jvm") })
dependencies {
    // Same umbrella coordinate as the Android snippet above:
    implementation("com.github.Soko-Aerial.Flash:core-engine:v2.2.0-beta.3")
}
```

Gradle then resolves `core-engine-jvm` (and `core-common-jvm`, coroutines-jvm, …) from that root
coordinate's module metadata. This is proven in-repo by `sample/consumer-desktop`, a plain
`kotlin("jvm")` module with zero project dependencies whose compile gate is exactly this
resolution against a local Maven publication. `FlashDesktop.create` requires a host factory in a
standalone JVM consumer. See the [JVM setup example](docs/developer-guide/getting-started/beginner-guide.md#step-1-initialize-flash-engine).

On desktop, the `:desktop` module provides a complete Compose Desktop application shell bundling
`DesktopEngine`, Room encrypted SQLite database (`sqlite-jdbc-crypt`), system tray, single-instance
enforcement, and native Windows installers (`Flash-2.3.2.exe` and `Flash-2.3.2.msi`; Linux `.deb`/`.tar.gz` packages are built from the permanent `linux` branch). Voice and video
calling on JVM is enabled via vendored multiplatform WebRTC.

## License

Flash is licensed under the [Apache License 2.0](LICENSE). Copyright The Flash
Project. You are free to use, modify, and distribute it, including commercially,
under the terms of that license.
