@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreateDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestCreatedDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinRequestStatusDto
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** The answer to `POST /api/v1/org-join-requests` (§9.2). */
@FlashInternalApi
public sealed interface OrgJoinCreateResult {
    public data class Created(val created: OrgJoinRequestCreatedDto) : OrgJoinCreateResult

    /** `409`: this device already has an active membership at that organisation. */
    public data object AlreadyMember : OrgJoinCreateResult

    /** `409`: a request from this device with another key is waiting there. */
    public data object AlreadyWaiting : OrgJoinCreateResult

    /** `404`: the organisation is no longer listed, so it takes no new requests. */
    public data object NotListed : OrgJoinCreateResult

    /** `429`: this address or device sent too many, or the organisation has too many waiting. */
    public data class TooMany(val retryAfterSeconds: Int?) : OrgJoinCreateResult

    /** `400`: a field, the proof, or the clock (more than 5 minutes off) was refused. */
    public data object Refused : OrgJoinCreateResult

    /** No answer, a refused address, or an answer that makes no sense. */
    public data object Offline : OrgJoinCreateResult
}

/** The answer to `GET /api/v1/org-join-requests/{id}`. */
@FlashInternalApi
public sealed interface OrgJoinPollResult {
    public data class Status(val status: OrgJoinRequestStatusDto) : OrgJoinPollResult

    /** `404`: an unknown id or a token that no longer works (a newer request replaced it, or it was purged). */
    public data object Gone : OrgJoinPollResult
    public data class RateLimited(val retryAfterSeconds: Int?) : OrgJoinPollResult
    public data object Offline : OrgJoinPollResult
}

/** The answer to `DELETE /api/v1/org-join-requests/{id}`. */
@FlashInternalApi
public enum class OrgJoinCancelResult {
    /** `204`: the waiting request is cancelled. */
    CANCELLED,

    /** `409`: it is no longer waiting (decided or expired). */
    NOT_PENDING,

    /** `404`: unknown id or token. */
    GONE,

    /** No answer, rate limited, or a refused address: nothing changed on the hub. */
    OFFLINE,
}

/**
 * The three join-request routes of an organisation hub (§9.2), reached through the master at `<hubUrl>`. They are public:
 * no bearer is ever sent (the routes refuse `Authorization` with 400), and the poll token travels only in
 * [OrgJoinStatus.POLL_TOKEN_HEADER].
 */
@FlashInternalApi
public class OrgJoinRequestClient(
    private val httpClient: HttpClient,
    allowCleartext: () -> Boolean = { false },
    ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val rest = OrgRest(allowCleartext, ioDispatcher)

    public suspend fun create(hubUrl: String, request: OrgJoinRequestCreateDto): OrgJoinCreateResult {
        val answer = rest.exchange(hubUrl, HubContract.MAX_REST_BODY_BYTES) { base ->
            httpClient.post("$base${HubContract.PATH_ORG_JOIN_REQUESTS}") {
                contentType(ContentType.Application.Json)
                setBody(HubRestCodec.encode(request))
            }
        }
        if (answer !is OrgRest.Answer.Reply) return OrgJoinCreateResult.Offline
        return when (answer.status) {
            201 -> HubRestCodec.decodeOrNull<OrgJoinRequestCreatedDto>(answer.text())
                ?.takeIf { isRequestId(it.requestId) && it.pollToken.isNotBlank() && it.expiresAtMs > 0 }
                ?.let { OrgJoinCreateResult.Created(it) }
                ?: OrgJoinCreateResult.Offline
            400 -> OrgJoinCreateResult.Refused
            404 -> OrgJoinCreateResult.NotListed
            409 -> when (answer.error()?.takeIf { it.code == HubErrorCodes.ERR_CONFLICT }?.message) {
                OrgJoinStatus.CONFLICT_ALREADY_MEMBER -> OrgJoinCreateResult.AlreadyMember
                OrgJoinStatus.CONFLICT_ALREADY_WAITING -> OrgJoinCreateResult.AlreadyWaiting
                else -> OrgJoinCreateResult.Refused
            }
            429 -> OrgJoinCreateResult.TooMany(answer.retryAfterSeconds())
            else -> OrgJoinCreateResult.Offline
        }
    }

    public suspend fun status(hubUrl: String, requestId: String, pollToken: String): OrgJoinPollResult {
        if (!isRequestId(requestId)) return OrgJoinPollResult.Gone
        val answer = rest.exchange(hubUrl, HubContract.MAX_REST_BODY_BYTES) { base ->
            httpClient.get("$base${HubContract.PATH_ORG_JOIN_REQUESTS}/$requestId") {
                header(OrgJoinStatus.POLL_TOKEN_HEADER, pollToken)
            }
        }
        if (answer !is OrgRest.Answer.Reply) return OrgJoinPollResult.Offline
        return when (answer.status) {
            200 -> HubRestCodec.decodeOrNull<OrgJoinRequestStatusDto>(answer.text())
                ?.takeIf { it.status in OrgJoinStatus.ALL }
                ?.let { OrgJoinPollResult.Status(it) }
                ?: OrgJoinPollResult.Offline
            404 -> OrgJoinPollResult.Gone
            429 -> OrgJoinPollResult.RateLimited(answer.retryAfterSeconds())
            else -> OrgJoinPollResult.Offline
        }
    }

    public suspend fun cancel(hubUrl: String, requestId: String, pollToken: String): OrgJoinCancelResult {
        if (!isRequestId(requestId)) return OrgJoinCancelResult.GONE
        val answer = rest.exchange(hubUrl, HubContract.MAX_REST_BODY_BYTES) { base ->
            httpClient.delete("$base${HubContract.PATH_ORG_JOIN_REQUESTS}/$requestId") {
                header(OrgJoinStatus.POLL_TOKEN_HEADER, pollToken)
            }
        }
        if (answer !is OrgRest.Answer.Reply) return OrgJoinCancelResult.OFFLINE
        return when (answer.status) {
            204, 200 -> OrgJoinCancelResult.CANCELLED
            409 -> OrgJoinCancelResult.NOT_PENDING
            404 -> OrgJoinCancelResult.GONE
            else -> OrgJoinCancelResult.OFFLINE
        }
    }

    private companion object {
        /** 128-bit base64url ids (§9.1); anything else is never put into a path. */
        private val REQUEST_ID = Regex("^[A-Za-z0-9_-]{16,64}$")

        fun isRequestId(id: String): Boolean = REQUEST_ID.matches(id)
    }
}
