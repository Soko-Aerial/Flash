package com.transfer.flash.core.hubprotocol.rest

import com.transfer.flash.core.common.annotation.FlashInternalApi
import kotlinx.serialization.Serializable

/**
 * WebRTC SDP payload carried on SFU control-plane requests and responses (Stream C Phase C3, ADR-398).
 * [type] is `"offer"` or `"answer"`; [sdp] is capped at [com.transfer.flash.core.hubprotocol.HubContract.MAX_SFU_SDP_BYTES].
 */
@FlashInternalApi
@Serializable
public data class SfuSessionDescriptionDto(
    public val type: String,
    public val sdp: String,
)

/** `POST /api/v1/calls/{callId}/sfu/session` request. */
@FlashInternalApi
@Serializable
public data class SfuSessionCreateRequest(
    public val groupId: String? = null,
    public val generation: Int = 1,
    public val video: Boolean = true,
)

/** Summary of a published track currently held by the hub for a participant in an SFU call. */
@FlashInternalApi
@Serializable
public data class SfuPublishedTrackInfoDto(
    public val publisherDeviceId: String,
    public val kind: String,
    public val generation: Int = 1,
)

/** `POST /api/v1/calls/{callId}/sfu/session` response. */
@FlashInternalApi
@Serializable
public data class SfuSessionCreateResponse(
    public val callId: String,
    public val cfSessionId: String,
    public val generation: Int,
    public val publishedTracks: List<SfuPublishedTrackInfoDto> = emptyList(),
)

/** Local transceiver declaration on `POST /api/v1/calls/{callId}/sfu/publish`. */
@FlashInternalApi
@Serializable
public data class SfuPublishTrackSpecDto(
    public val mid: String,
    public val kind: String,
)

/** `POST /api/v1/calls/{callId}/sfu/publish` request. */
@FlashInternalApi
@Serializable
public data class SfuPublishRequest(
    public val generation: Int = 1,
    public val sessionDescription: SfuSessionDescriptionDto,
    public val tracks: List<SfuPublishTrackSpecDto>,
)

/** Per-track result echoed by publish, subscribe, and unsubscribe (preserves partial success & per-track errors). */
@FlashInternalApi
@Serializable
public data class SfuTrackResultDto(
    public val mid: String = "",
    public val kind: String = "",
    public val trackName: String = "",
    public val publisherDeviceId: String = "",
    public val errorCode: String? = null,
    public val errorDescription: String? = null,
) {
    public val ok: Boolean get() = errorCode.isNullOrBlank()
}

/** `POST /api/v1/calls/{callId}/sfu/publish` response. */
@FlashInternalApi
@Serializable
public data class SfuPublishResponse(
    public val generation: Int,
    public val sessionDescription: SfuSessionDescriptionDto? = null,
    public val requiresImmediateRenegotiation: Boolean = false,
    public val tracks: List<SfuTrackResultDto> = emptyList(),
)

/** Remote track subscription request item (`POST /api/v1/calls/{callId}/sfu/subscribe`). */
@FlashInternalApi
@Serializable
public data class SfuSubscribeTrackSpecDto(
    public val publisherDeviceId: String,
    public val kind: String,
)

/** `POST /api/v1/calls/{callId}/sfu/subscribe` request. */
@FlashInternalApi
@Serializable
public data class SfuSubscribeRequest(
    public val generation: Int = 1,
    public val tracks: List<SfuSubscribeTrackSpecDto>,
)

/** `POST /api/v1/calls/{callId}/sfu/subscribe` response. */
@FlashInternalApi
@Serializable
public data class SfuSubscribeResponse(
    public val generation: Int,
    public val sessionDescription: SfuSessionDescriptionDto? = null,
    public val requiresImmediateRenegotiation: Boolean = false,
    public val tracks: List<SfuTrackResultDto> = emptyList(),
)

/** `PUT /api/v1/calls/{callId}/sfu/renegotiate` request. */
@FlashInternalApi
@Serializable
public data class SfuRenegotiateRequest(
    public val generation: Int = 1,
    public val sessionDescription: SfuSessionDescriptionDto,
)

/** `PUT /api/v1/calls/{callId}/sfu/renegotiate` response. */
@FlashInternalApi
@Serializable
public data class SfuRenegotiateResponse(
    public val ok: Boolean = true,
    public val generation: Int,
)

/** `POST /api/v1/calls/{callId}/sfu/unsubscribe` request. */
@FlashInternalApi
@Serializable
public data class SfuUnsubscribeRequest(
    public val generation: Int = 1,
    public val mids: List<String>,
    public val sessionDescription: SfuSessionDescriptionDto? = null,
    public val force: Boolean = true,
)

/** `POST /api/v1/calls/{callId}/sfu/unsubscribe` response. */
@FlashInternalApi
@Serializable
public data class SfuUnsubscribeResponse(
    public val generation: Int,
    public val sessionDescription: SfuSessionDescriptionDto? = null,
    public val requiresImmediateRenegotiation: Boolean = false,
    public val tracks: List<SfuTrackResultDto> = emptyList(),
)

/** `POST /api/v1/calls/{callId}/sfu/leave` request. */
@FlashInternalApi
@Serializable
public data class SfuLeaveRequest(
    public val generation: Int = 0,
)

/** `POST /api/v1/calls/{callId}/sfu/leave` response. */
@FlashInternalApi
@Serializable
public data class SfuLeaveResponse(
    public val ok: Boolean = true,
    public val closedTracks: Int = 0,
)
