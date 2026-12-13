@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.rest.SfuSessionDescriptionDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Request item sent to Cloudflare `POST /sessions/{sessionId}/tracks/new`. */
public data class CfTrackSpec(
    public val location: String,
    public val trackName: String,
    public val mid: String? = null,
    public val sessionId: String? = null,
)

/** Per-track item parsed from Cloudflare `tracks/new` or `tracks/close`. */
public data class CfTrackOutcome(
    public val mid: String = "",
    public val trackName: String = "",
    public val sessionId: String = "",
    public val errorCode: String? = null,
    public val errorDescription: String? = null,
) {
    public val ok: Boolean get() = errorCode.isNullOrBlank()
}

/** Parsed response of Cloudflare `POST /tracks/new` or `PUT /tracks/close`. */
public data class CfTracksReply(
    public val sessionDescription: SfuSessionDescriptionDto? = null,
    public val requiresImmediateRenegotiation: Boolean = false,
    public val tracks: List<CfTrackOutcome> = emptyList(),
    public val errorCode: String? = null,
    public val errorDescription: String? = null,
)

/**
 * JSON builders and parsers for Cloudflare Realtime SFU Connection API (`https://rtc.live.cloudflare.com/v1`),
 * verified on 2026-12-13 against `https://developers.cloudflare.com/realtime/static/realtime-api-2024-05-21.yaml`.
 *
 * Parsers return `null` on unreadable responses, never throw, and never leak secrets or raw SDPs into exceptions.
 */
public object CloudflareSfuJson {
    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(body: String): JsonElement? =
        if (body.isEmpty() || body.length > CloudflareApi.MAX_BODY_CHARS) null else runCatching { json.parseToJsonElement(body) }.getOrNull()

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

    /** `POST /apps/{appId}/sessions/new` response -> `sessionId`, or null when missing/invalid. */
    public fun parseNewSessionId(body: String): String? {
        val root = parse(body).obj() ?: return null
        val id = root["sessionId"].str()?.trim() ?: return null
        return id.takeIf { CloudflareApi.isSafeSfuSessionId(it) }
    }

    /** Builds request body for `POST /sessions/{sessionId}/tracks/new`. */
    public fun buildTracksNewRequest(
        tracks: List<CfTrackSpec>,
        sessionDescription: SfuSessionDescriptionDto? = null,
    ): String = buildJsonObject {
        if (sessionDescription != null) {
            put(
                "sessionDescription",
                buildJsonObject {
                    put("type", sessionDescription.type)
                    put("sdp", sessionDescription.sdp)
                },
            )
        }
        put(
            "tracks",
            buildJsonArray {
                for (t in tracks) {
                    add(
                        buildJsonObject {
                            put("location", t.location)
                            put("trackName", t.trackName)
                            if (t.mid != null) put("mid", t.mid)
                            if (t.sessionId != null) put("sessionId", t.sessionId)
                        },
                    )
                }
            },
        )
    }.toString()

    /** Builds request body for `PUT /sessions/{sessionId}/renegotiate`. */
    public fun buildRenegotiateRequest(sessionDescription: SfuSessionDescriptionDto): String =
        buildJsonObject {
            put(
                "sessionDescription",
                buildJsonObject {
                    put("type", sessionDescription.type)
                    put("sdp", sessionDescription.sdp)
                },
            )
        }.toString()

    /** Builds request body for `PUT /sessions/{sessionId}/tracks/close`. */
    public fun buildCloseTracksRequest(
        mids: List<String>,
        force: Boolean,
        sessionDescription: SfuSessionDescriptionDto? = null,
    ): String = buildJsonObject {
        put(
            "tracks",
            buildJsonArray {
                for (mid in mids) {
                    add(buildJsonObject { put("mid", mid) })
                }
            },
        )
        put("force", force)
        if (!force && sessionDescription != null) {
            put(
                "sessionDescription",
                buildJsonObject {
                    put("type", sessionDescription.type)
                    put("sdp", sessionDescription.sdp)
                },
            )
        }
    }.toString()

    /** Parses `TracksResponse` or `CloseTracksResponse`. */
    public fun parseTracksReply(body: String): CfTracksReply? {
        val root = parse(body).obj() ?: return null
        val errCode = root["errorCode"].str()
        val errDesc = root["errorDescription"].str()
        val requiresReneg = root["requiresImmediateRenegotiation"].bool() ?: false
        val sdpObj = root["sessionDescription"].obj()
        val sdp = if (sdpObj != null) {
            val type = sdpObj["type"].str()
            val text = sdpObj["sdp"].str()
            if (type != null && text != null) SfuSessionDescriptionDto(type, text) else null
        } else {
            null
        }
        val tracks = root["tracks"].arr()?.mapNotNull { elem ->
            val o = elem.obj() ?: return@mapNotNull null
            CfTrackOutcome(
                mid = o["mid"].str().orEmpty(),
                trackName = o["trackName"].str().orEmpty(),
                sessionId = o["sessionId"].str().orEmpty(),
                errorCode = o["errorCode"].str(),
                errorDescription = o["errorDescription"].str(),
            )
        }.orEmpty()
        return CfTracksReply(
            sessionDescription = sdp,
            requiresImmediateRenegotiation = requiresReneg,
            tracks = tracks,
            errorCode = errCode,
            errorDescription = errDesc,
        )
    }

    /** Parses `RenegotiateResponse` (`{}` or `{"errorCode": ...}`). Returns `null` when top-level errorCode is present or JSON invalid. */
    public fun isRenegotiateOk(body: String): Boolean {
        if (body.isBlank()) return true
        val root = parse(body).obj() ?: return false
        return root["errorCode"].str().isNullOrBlank()
    }
}
