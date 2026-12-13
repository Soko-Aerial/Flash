package com.transfer.flash.core.calling

import com.shepeliev.webrtckmp.VideoStreamTrack
import com.transfer.flash.core.calling.model.FlashCallReactionKind
import com.transfer.flash.core.calling.model.FlashCallStats
import com.transfer.flash.core.calling.model.FlashCallUiState
import com.transfer.flash.core.calling.model.OngoingGroupCallUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * ADR-078: the HELLO feature token (`[a-z0-9]{1,16}`) a build advertises when it can take a camera added to a 1:1 call
 * mid-call. A call offers "Turn on camera" only to a peer that advertised it.
 */
public const val FEATURE_VIDEO_UPGRADE: String = "cv1"

/**
 * ADR-390: the HELLO feature token a build advertises when its WebRTC stack encodes and decodes
 * H.264 in hardware (Android's MediaCodec factories). A 1:1 or group leg prefers H.264 only when
 * both ends advertised it ([CallSdp.applyCodecPolicy]); every other leg stays VP8-only. Desktop
 * eligibility additionally excludes any software H.264 encoder fallback (ADR-404).
 */
public const val FEATURE_HW_VIDEO: String = "hwv1"

/**
 * Stream C (C3, ADR-398): the HELLO / relay capability token (`sfu1`) a build advertises when it
 * supports E2EE group calls routed through the Cloudflare Realtime SFU. A group call selects SFU
 * only when the hub advertises `sfu1`, every member's build advertises `sfu1`, and a `GROUP_SEALED_V1`
 * epoch key is present; otherwise it falls back to mesh over TURN so a call never splits.
 */
public const val FEATURE_CALL_SFU: String = "sfu1"

/**
 * Public voice/video calling contract (ADR-025) — the calling counterpart of `FlashDiscovery`
 * and `FlashNetwork`.
 *
 * Owns at most one live call at a time. A second inbound invite while a call is live is
 * auto-declined "busy" rather than queued, so a caller's UI never hangs on DIALING.
 *
 * Calling is **not** part of the `FlashEngine` facade: it needs a signaling channel the host
 * already owns, plus runtime microphone/camera permissions and a foreground service that only an
 * app can declare. Consumers therefore depend on `core-calling` directly and wire two
 * host-supplied seams:
 *
 *  - **outbound** — every frame this contract emits is handed to the host's `sendFrame` lambda,
 *    which is expected to deliver it to a specific peer over an already-established session.
 *  - **inbound** — the host passes every received text frame to [onInboundText], which returns
 *    true when the text was a call frame it consumed.
 *
 * Signaling is plain text (`FLASH_CALL|…`, see `docs/protocol.md`), so any duplex text transport
 * works — the Flash WebSocket mesh is simply the one the app happens to use.
 *
 * All suspend operations are safe to call from the main dispatcher; they hand off internally.
 */
public interface FlashCalling {

    /**
     * The active call, or null when no call is in flight. Emits on every state transition
     * (DIALING → RINGING → CONNECTING → ACTIVE → ENDED) and is the single input a navigation
     * layer needs to push and pop a call route.
     *
     * A finished call lingers as ENDED for a short grace window so the UI can render the end
     * reason, then goes null.
     */
    public val activeCall: StateFlow<FlashCallUiState?>

    /**
     * Known ongoing group calls advertised by peers, keyed by [OngoingGroupCallUi.groupId].
     */
    public val ongoingGroupCalls: StateFlow<Map<String, OngoingGroupCallUi>>
        get() = MutableStateFlow(emptyMap())

    /**
     * Why the most recent `startCall`/`startGroupCall`/`joinGroupCall` returned false, or null when
     * it succeeded (or the implementation does not report causes). Read by a host right after a
     * refusal so the sentence it shows names the real cause ([FlashCallRefusalText.forRefusal]).
     */
    public val lastStartRefusal: CallStartRefusal? get() = null

    /**
     * Renderable media for the active call, or null when no call is in flight. Split out from
     * [activeCall] because tracks and statistics are not state a `data class` can carry — they
     * are live objects bound to the platform renderer.
     */
    public val media: FlashCallMedia?

    /**
     * Places an outgoing call. Returns false when a call is already live (one at a time) or the
     * local media capture could not be acquired — typically a missing `RECORD_AUDIO` / `CAMERA`
     * runtime grant, which the host must obtain **before** calling this.
     */
    public suspend fun startCall(peerId: String, peerName: String, video: Boolean): Boolean

    /**
     * Places an outgoing group call to [memberIds] in [groupId]. Returns false when a call is
     * already live or local media capture could not be acquired.
     */
    public suspend fun startGroupCall(
        groupId: String,
        groupName: String,
        memberIds: List<String>,
        video: Boolean,
    ): Boolean = false

    /**
     * Joins an ongoing group call announced by peers in [groupId].
     */
    public suspend fun joinGroupCall(
        groupId: String,
        callId: String,
        memberIds: List<String>,
        video: Boolean = false,
    ): Boolean = false

    /**
     * Queries online members of [groupId] to discover if an active call is ongoing.
     */
    public suspend fun queryGroupCall(groupId: String, memberIds: List<String>): Unit {}

    /**
     * Accepts the ringing inbound call and starts local media. Returns false when there is
     * nothing to accept.
     *
     * The host must hold the runtime microphone grant (and the camera grant for a video call)
     * before this returns true, and should put the platform audio route into its
     * communication mode first — a microphone opened in the wrong mode does not switch later.
     *
     * [audioOnly] (ERROR-105) answers a *video* call without opening the camera: the host passes it when the camera
     * grant was refused, so the call is joined with the microphone only (camera off, a notice on the call state)
     * instead of staying on the ringing screen. It has no effect on a voice call.
     */
    public suspend fun accept(audioOnly: Boolean = false): Boolean

    /** Declines the ringing inbound call. Returns false when there is nothing to decline. */
    public suspend fun decline(): Boolean

    /** Ends the live call. Returns false when there is no live call. */
    public suspend fun hangUp(): Boolean

    /** Toggles the local microphone. Returns the resulting muted state; false when idle. */
    public fun toggleMute(): Boolean

    /** Toggles the local camera. Returns the resulting camera-off state; false when idle. */
    public fun toggleCamera(): Boolean

    /** Flips between the front and rear camera. No-op when idle or on an audio-only call. */
    public suspend fun switchCamera()

    /**
     * ADR-078: adds this device's camera to a live 1:1 call that has none of its own (the host asks for the CAMERA
     * permission first). Only offered while [FlashCallUiState.canUpgradeToVideo] is true. False when it did not happen
     * (no such call, a group call, a peer that cannot take it, or a camera that would not open).
     */
    public suspend fun upgradeToVideo(): Boolean = false

    /**
     * Records the caller's speakerphone preference on [activeCall]. Selecting the physical
     * output device is the host's job — platform audio routing is not reachable from any
     * per-call API, so a consumer mirrors this flag onto its own `AudioManager` policy.
     */
    public fun setSpeaker(on: Boolean)

    /**
     * Group video calls (G3): pins [peerId]'s video, so it is requested first and a talking
     * sender does not drop it; null returns to following the active speaker. No-op for a 1:1
     * call or when no call is live.
     */
    public fun setVideoFocus(peerId: String?): Unit = Unit

    /**
     * Group video calls (G6): "Show fewer" caps this device at one received video until turned
     * off, to save heat and battery. No-op for a 1:1 call or when no call is live.
     */
    public fun setShowFewerVideos(on: Boolean): Unit = Unit

    /**
     * ADR-067: raises or lowers this device's hand; the other participants see it on this device's tile. No-op when idle.
     */
    public fun setHandRaised(raised: Boolean): Unit = Unit

    /**
     * ADR-067: shows [kind] on every participant's screen for a few seconds. Returns false when it was not sent (no live
     * call, or inside the short gap that stops a button held down from flooding the call).
     */
    public fun sendReaction(kind: FlashCallReactionKind): Boolean = false

    /**
     * ADR-067 data saver: stops receiving video without ending the call. In a 1:1 call the other end is told and stops
     * encoding for this device; in a group call this device asks nobody for video. Audio is untouched. No-op when idle.
     */
    public fun setDataSaver(on: Boolean): Unit = Unit

    /**
     * ADR-102: what this device can present, screens first and then windows. On Android, returns the device screen
     * entry once the host has wired MediaProjection consent and `FlashScreenCaptureService` via
     * `AndroidScreenCaptureSupport`. Empty when the platform or host cannot present or lists nothing. May take a
     * moment (a native call); call it when the picker opens, not per frame.
     */
    public suspend fun listShareSources(): List<ShareSource> = emptyList()

    /**
     * ADR-102: true on a platform where the system asks which screen to share (Wayland), so the app's list may be short
     * and the picker should say the system will ask.
     */
    public val shareUsesSystemPicker: Boolean get() = false

    /**
     * ADR-102: starts presenting [source] to the call, replacing this device's camera picture on every connection. False
     * (and a [FlashCallUiState.shareNotice]) when it did not start. Another participant already presenting is taken over
     * only with [takeOver] true; without it the call is left alone and the notice is
     * [FlashShareNotice.SOMEONE_PRESENTING], which the UI answers with a confirmation.
     */
    public suspend fun startScreenShare(
        source: ShareSource,
        quality: ShareQuality = ShareQuality.STANDARD,
        takeOver: Boolean = false,
    ): Boolean = false

    /** ADR-102: stops presenting and puts the camera back. No-op when not presenting. */
    public suspend fun stopScreenShare(): Unit = Unit

    /** ADR-102: "Share at lower quality" on or off while presenting (also the choice made for the next share). */
    public fun setShareQuality(quality: ShareQuality): Unit = Unit

    /** ADR-102: clears [FlashCallUiState.shareNotice] once the UI has shown it. */
    public fun dismissShareNotice(): Unit = Unit

    /**
     * Feeds one inbound text frame in. Returns true when the text was a `FLASH_CALL` frame that
     * was consumed, false when it is not a call frame at all — letting a host chain this ahead
     * of its other text handlers.
     *
     * Frames for unknown or already-finished call ids are dropped silently.
     */
    public suspend fun onInboundText(peerId: String, text: String): Boolean

    /**
     * Notifies the contract that the signaling channel to [peerId] died.
     *
     * Opens a recovery window rather than ending the call outright (ERROR-033). A mesh Wi-Fi roam
     * takes the signaling session down as a matter of course — same radio, same association — and
     * the transport layer redials it within seconds. Ending the call on the spot meant a two-second
     * radio outage was indistinguishable from the peer hanging up. A call that is genuinely
     * unreachable still ends, once the window closes.
     *
     * Pair this with [onSignalingRestored] or the window is the only thing keeping the call, and
     * every roam costs the full grace period even when signaling came back immediately.
     */
    public fun onSignalingLost(peerId: String)

    /**
     * Notifies the contract that a signaling channel to [peerId] is live again — a host should
     * call this whenever a session comes up, not only after an [onSignalingLost].
     *
     * Closes the window [onSignalingLost] opened and lets the call resume renegotiating: the media
     * path still has to be rebuilt, and the ICE restart offer that does it needs this channel to
     * travel on.
     */
    public fun onSignalingRestored(peerId: String)
}

/**
 * Renderable media and live quality metrics for one call.
 *
 * Deliberately read-only: controls live on [FlashCalling] so a UI layer can bind video and a
 * latency readout without being handed the ability to mutate the call.
 *
 * Video tracks are exposed as `StateFlow` rather than plain values because a track's identity
 * changes mid-call — renegotiation, a camera flip, or the remote peer enabling video all swap
 * the object. A renderer must re-bind on every emission and must **not** be released on a track
 * change; releasing an `EglRenderer` is terminal and leaves the surface permanently black.
 *
 * [VideoStreamTrack] comes from webrtc-kmp. This is the one place Flash lets a third-party type through
 * a public boundary: a renderer has to be handed the real track, and any wrapper would have to
 * expose it again to be useful (ADR-025). `:core:calling` re-exports webrtc-kmp via `api()` so
 * consumers get the type transitively.
 */
public interface FlashCallMedia {

    /**
     * Live call quality, sampled about once a second while media flows: RTT, jitter, frame rate,
     * negotiated resolutions, bitrates and packet loss. Null before the first sample.
     */
    public val stats: StateFlow<FlashCallStats?>

    /** The local camera track, or null on an audio-only call or while the camera is off. */
    public val localVideoStreamTrack: StateFlow<VideoStreamTrack?>

    /**
     * The remote camera track, or null until the peer publishes video. In a group call, the video of
     * the participant whose video arrived last; [remoteVideoTracks] has everyone's.
     */
    public val remoteVideoStreamTrack: StateFlow<VideoStreamTrack?>

    /**
     * Group calls (G1): each participant's camera track by device id, in participant order. Empty
     * on a 1:1 call, whose one remote track is [remoteVideoStreamTrack].
     */
    public val remoteVideoTracks: StateFlow<Map<String, VideoStreamTrack>> get() = NO_REMOTE_VIDEO_TRACKS
}

private val NO_REMOTE_VIDEO_TRACKS: StateFlow<Map<String, VideoStreamTrack>> = MutableStateFlow(emptyMap())
