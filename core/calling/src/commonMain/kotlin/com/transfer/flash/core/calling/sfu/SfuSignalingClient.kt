package com.transfer.flash.core.calling.sfu

/** SDP payload exchanged with the hub's SFU control plane. */
public data class SfuSdp(
    public val type: String,
    public val sdp: String,
)

/** Local transceiver published to the hub SFU (`POST /api/v1/calls/{callId}/sfu/publish`). */
public data class SfuLocalTrackSpec(
    public val mid: String,
    public val kind: String,
)

/** Remote track requested from the hub SFU (`POST /api/v1/calls/{callId}/sfu/subscribe`). */
public data class SfuRemoteTrackSpec(
    public val publisherDeviceId: String,
    public val kind: String,
)

/** Per-track result returned by publish, subscribe, or unsubscribe. */
public data class SfuTrackOutcome(
    public val mid: String = "",
    public val kind: String = "",
    public val trackName: String = "",
    public val publisherDeviceId: String = "",
    public val errorCode: String? = null,
    public val errorDescription: String? = null,
) {
    public val ok: Boolean get() = errorCode.isNullOrBlank()
}

/** Remote publication advertised on session creation. */
public data class SfuPublishedTrackSummary(
    public val publisherDeviceId: String,
    public val kind: String,
    public val generation: Int,
)

/** Result of `POST /api/v1/calls/{callId}/sfu/session`. */
public data class SfuSessionInfo(
    public val callId: String,
    public val cfSessionId: String,
    public val generation: Int,
    public val publishedTracks: List<SfuPublishedTrackSummary> = emptyList(),
)

/** Result of publish, subscribe, or unsubscribe. */
public data class SfuTracksResult(
    public val generation: Int,
    public val sessionDescription: SfuSdp? = null,
    public val requiresImmediateRenegotiation: Boolean = false,
    public val tracks: List<SfuTrackOutcome> = emptyList(),
)

/**
 * Port in `:core:calling` for the hub's `/api/v1/calls/{callId}/sfu/...` control plane (ADR-024 / ADR-398).
 * Implemented by `:core:enterprise` (`HubSfuCallClient`) and faked in `:core:calling` unit tests.
 */
public interface SfuSignalingClient {
    public suspend fun createSession(
        callId: String,
        groupId: String?,
        generation: Int,
        video: Boolean,
    ): SfuSessionInfo?

    public suspend fun publish(
        callId: String,
        generation: Int,
        offer: SfuSdp,
        tracks: List<SfuLocalTrackSpec>,
    ): SfuTracksResult?

    public suspend fun subscribe(
        callId: String,
        generation: Int,
        tracks: List<SfuRemoteTrackSpec>,
    ): SfuTracksResult?

    public suspend fun renegotiate(
        callId: String,
        generation: Int,
        answer: SfuSdp,
    ): Boolean

    public suspend fun unsubscribe(
        callId: String,
        generation: Int,
        mids: List<String>,
        offer: SfuSdp? = null,
        force: Boolean = true,
    ): SfuTracksResult?

    public suspend fun leave(
        callId: String,
        generation: Int,
    ): Boolean
}
