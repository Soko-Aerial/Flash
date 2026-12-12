@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.rest.ApprovalDto
import com.transfer.flash.core.hubprotocol.rest.ApprovalSubmitBody
import com.transfer.flash.core.hubprotocol.rest.CreateGroupBody
import com.transfer.flash.core.hubprotocol.rest.CreateGroupWithMembersBody
import com.transfer.flash.core.hubprotocol.rest.CreateGroupJoinLinkBody
import com.transfer.flash.core.hubprotocol.rest.GroupJoinLinkTarget
import com.transfer.flash.core.hubprotocol.rest.GroupJoinLinkToken
import com.transfer.flash.core.hubprotocol.rest.DepartmentDto
import com.transfer.flash.core.hubprotocol.rest.DeviceNameRequest
import com.transfer.flash.core.hubprotocol.rest.DeviceNameResponse
import com.transfer.flash.core.hubprotocol.rest.GroupDto
import com.transfer.flash.core.hubprotocol.rest.GroupMemberBody
import com.transfer.flash.core.hubprotocol.rest.HubDirectoryValues
import com.transfer.flash.core.hubprotocol.rest.DirectorySyncDto
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.core.hubprotocol.rest.JoinDecisionBody
import com.transfer.flash.core.hubprotocol.rest.JoinRequestBody
import com.transfer.flash.core.hubprotocol.rest.JoinRequestDto
import com.transfer.flash.core.hubprotocol.rest.JoinResponse
import com.transfer.flash.core.hubprotocol.rest.MeDto
import com.transfer.flash.core.hubprotocol.rest.MemberDto
import com.transfer.flash.core.hubprotocol.rest.SealingKeyRequest
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The answer to a join request (CLI-04): joined at once, waiting for an admin, or refused. */
@FlashInternalApi
public enum class EnterpriseJoinStatus { JOINED, PENDING, REJECTED }

/** The hub's answer to a join request or to an admin's decision. [reason] is a hub-written sentence, may be null. */
@FlashInternalApi
public data class EnterpriseJoinResult(
    public val status: EnterpriseJoinStatus,
    public val groupId: String,
    public val name: String? = null,
    public val requestId: String? = null,
    public val reason: String? = null,
)

/** A pending request to join a group, as a group admin sees it. */
@FlashInternalApi
public data class EnterpriseJoinRequest(
    public val requestId: String,
    public val groupId: String,
    public val deviceId: String,
    public val displayName: String,
    public val requestedAtMs: Long = 0L,
    public val message: String? = null,
)

/** How the hub answered a sealing-key publish (ADR-124); the host's retry policy depends on which. */
@FlashInternalApi
public enum class SealingPublishResult {
    /** The hub stored (or already had) this key. */
    PUBLISHED,

    /** 409: this device retired that key earlier and the hub never takes a retired key back. Make a new key. */
    KEY_RETIRED,

    /** 429: wait (burst 5, then one per 30 s). */
    RATE_LIMITED,

    /** 404 or 405: the hub does not know the route (an older hub). */
    HUB_TOO_OLD,

    /** 400, 401, 403 or 413: the hub will not take this key from this device as it is now. */
    REFUSED,

    /** No network, the hub did not answer, or this device could not sign in. Try again later. */
    UNREACHABLE,

    /** Any other answer (5xx). */
    SERVER_ERROR,
}

/** Outcome of `PUT /api/v1/device/name`. */
@FlashInternalApi
public sealed interface DeviceNamePutResult {
    public data class Updated(public val name: String, public val locked: Boolean = false) : DeviceNamePutResult
    public data class Locked(public val hubName: String) : DeviceNamePutResult
    public data object NotEnrolled : DeviceNamePutResult
    public data object Unsupported : DeviceNamePutResult
    public data class RateLimited(public val retryAfterMs: Long) : DeviceNamePutResult
    public data class RetryableFailure(public val message: String) : DeviceNamePutResult
}

/**
 * A dangerous console action waiting for THIS device (the administrator's approver phone) to approve (ADR-131, FO-14).
 * [code] is the six digits the console shows too: the person compares them before approving.
 */
@FlashInternalApi
public data class EnterpriseApproval(
    public val challengeId: String,
    public val action: String,
    public val admin: String,
    public val target: String,
    public val nonce: String,
    public val code: String,
    public val expiresAtMs: Long,
)

/** The two sealing-key calls the key manager needs, so its state machine is tested with a fake hub. */
@FlashInternalApi
public interface HubSealingKeyApi {
    /** Publishes (or rotates to) the sealing key. Idempotent for an unchanged key. */
    public suspend fun publish(hubUrl: String, sealingPublicKey: String, signature: String): SealingPublishResult

    /** Asks the hub to forget this device's sealing key. Best effort; true when the hub confirmed. */
    public suspend fun remove(hubUrl: String): Boolean
}

/** Organization-wide group policy flags surfaced by `GET /api/v1/hub`. */
@FlashInternalApi
@kotlinx.serialization.Serializable
public data class HubGroupPolicy(
    public val allowPersonalHubLink: Boolean = false,
    public val groupE2eeMode: String = GROUP_E2EE_MODE_REQUIRED,
) {
    public companion object {
        public const val GROUP_E2EE_MODE_REQUIRED: String = "E2EE_REQUIRED"
        public const val GROUP_E2EE_MODE_HUB_INSPECTABLE: String = "HUB_INSPECTABLE"
    }
}

/**
 * What the chat repository needs from the hub's directory. An interface so repository tests use a fake and the real
 * [EnterpriseDirectoryClient] stays an HTTP detail.
 */
@FlashInternalApi
public interface HubDirectoryApi {
    public suspend fun fetchVisibleGroups(hubUrl: String, deviceId: String, department: String? = null): FlashResult<List<EnterpriseDirectoryGroup>>

    public suspend fun fetchDepartmentMembers(hubUrl: String, departmentId: String): FlashResult<List<EnterpriseDirectoryMember>>

    public suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>>

    /** Asks to join [groupId]. JOINED, PENDING and REJECTED are all successful answers; only an error is a failure. */
    public suspend fun requestJoin(hubUrl: String, groupId: String, message: String? = null): FlashResult<EnterpriseJoinResult>

    /** Pending requests the caller may decide (group admin), optionally only for [groupId]. */
    public suspend fun fetchJoinRequests(hubUrl: String, groupId: String? = null): FlashResult<List<EnterpriseJoinRequest>>

    public suspend fun decideJoinRequest(hubUrl: String, requestId: String, approve: Boolean, reason: String? = null): FlashResult<EnterpriseJoinResult>

    /** Caller's own directory identity (`GET /api/v1/directory/me`). */
    public suspend fun fetchMe(hubUrl: String): FlashResult<MeDto> =
        FlashResult.Failure(FlashError.Unknown("fetchMe not implemented"))

    /** Creates an organization/department group on the Hub (`POST /api/v1/groups`). */
    public suspend fun createHubGroup(
        hubUrl: String,
        id: String,
        name: String,
        departmentId: String = "",
        visibility: String = HubDirectoryValues.VISIBILITY_LISTED,
        joinMode: String = HubDirectoryValues.JOIN_REQUEST_APPROVAL,
        adminDeviceIds: List<String> = emptyList(),
    ): FlashResult<EnterpriseDirectoryGroup> =
        FlashResult.Failure(FlashError.Unknown("createHubGroup not implemented"))

    /** Creates the group and its entire initial roster in one Hub request. */
    public suspend fun createHubGroupWithMembers(
        hubUrl: String,
        id: String,
        name: String,
        departmentId: String,
        memberIds: Set<String>,
    ): FlashResult<EnterpriseDirectoryGroup> =
        FlashResult.Failure(FlashError.Unknown("This Hub does not support group creation with members."))

    public suspend fun createGroupJoinLink(hubUrl: String, groupId: String): FlashResult<GroupJoinLinkToken> =
        FlashResult.Failure(FlashError.Unknown("This Hub does not support group join links."))

    public suspend fun resolveGroupJoinLink(hubUrl: String, token: String): FlashResult<GroupJoinLinkTarget> =
        FlashResult.Failure(FlashError.Unknown("This Hub does not support group join links."))

    /** Adds or removes a member in a Hub group (`POST /api/v1/groups/members`). */
    public suspend fun setHubGroupMember(
        hubUrl: String,
        groupId: String,
        deviceId: String,
        add: Boolean = true,
    ): FlashResult<Unit> =
        FlashResult.Failure(FlashError.Unknown("setHubGroupMember not implemented"))

    /** Fetches organization group policy flags from `GET /api/v1/hub`. */
    public suspend fun fetchHubGroupPolicy(hubUrl: String): FlashResult<HubGroupPolicy> =
        FlashResult.Success(HubGroupPolicy())

    /**
     * Looks up a single member's sealing/identity key record via `GET /api/v1/directory/members?deviceId=<deviceId>`,
     * which succeeds for hidden-department peers who share a hub-linked group with the caller (Q2b, ERROR-1096).
     * Returns null on 404 (not visible or no shared hub-linked group).
     */
    public suspend fun lookupGroupMember(hubUrl: String, deviceId: String): FlashResult<EnterpriseDirectoryMember?> =
        FlashResult.Success(null)

    /**
     * Fetches members of a hub group via `GET /api/v1/directory/members?groupId=<groupId>`,
     * including key-only redacted entries for hidden-department group mates (Q2b, ERROR-1096).
     */
    public suspend fun fetchGroupMembers(hubUrl: String, groupId: String): FlashResult<List<EnterpriseDirectoryMember>> =
        FlashResult.Success(emptyList())
}

/**
 * Outcome of fetching one page of directory sync changes from the hub.
 */
@FlashInternalApi
public sealed interface DirectorySyncPageResult {
    public data class Success(val dto: DirectorySyncDto) : DirectorySyncPageResult
    public data object HubUnsupported : DirectorySyncPageResult
    public data class RateLimited(val retryAfterSeconds: Long?) : DirectorySyncPageResult
    public data class AuthRefused(val statusCode: Int, val message: String) : DirectorySyncPageResult
    public data class Unreachable(val message: String) : DirectorySyncPageResult
    public data class ServerError(val statusCode: Int, val message: String) : DirectorySyncPageResult
}

/**
 * Interface for fetching directory sync pages from the hub.
 */
@FlashInternalApi
public interface DirectorySyncApi {
    public suspend fun fetchDirectorySync(
        hubUrl: String,
        since: Long = 0L,
        epoch: String? = null,
        cursor: String? = null,
        limit: Int = 500,
    ): DirectorySyncPageResult
}

/**
 * REST HTTP client for the Enterprise Organization Directory and scoped groups.
 *
 * Bodies are the shared `:core:hub-protocol` DTOs; query values are URL-encoded by Ktor. Every call sends
 * `Authorization: Bearer <token>` from [bearerSource] (the challenge/verify session, [HubSession]); a 401 refreshes the
 * token once and retries. The legacy `X-Device-Id` identification is gone: the hub reads the caller from the bearer.
 *
 * Calls are refused when [hubUrl] is not the pinned hub ([pinnedHubUrl]) or is cleartext outside the development
 * opt-in ([HubUrlPolicy]); the device never sends a bearer to a host it did not enrol with.
 */
@FlashInternalApi
public class EnterpriseDirectoryClient(
    private val httpClient: HttpClient = EnterpriseEnrollmentClient.createDefaultClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val bearerSource: HubBearerSource? = null,
    /** The hub address stored in the credentials, or null when not enrolled. When non-null, every call must be that hub (host, port and path). */
    private val pinnedHubUrl: () -> String? = { null },
    private val allowCleartext: () -> Boolean = { false },
    private val expectedServerId: () -> String? = { null },
) : HubDirectoryApi, HubSealingKeyApi, DirectorySyncApi, DirectoryPrivacyApi {

    private class Reply(val response: HttpResponse, val body: String)

    /** One authenticated request with a single refresh-and-retry on 401. */
    private suspend fun execute(
        hubUrl: String,
        publicRequest: Boolean = false,
        bodyLimit: Int = HubContract.MAX_REST_BODY_BYTES,
        send: suspend (base: String, bearer: String?) -> HttpResponse,
    ): FlashResult<Reply> {
        val pinned = pinnedHubUrl()
        if (pinned != null && !HubUrlPolicy.sameHub(hubUrl, pinned)) {
            return FlashResult.Failure(FlashError.Unknown("This is not the hub this device is enrolled with."))
        }
        if (HubUrlPolicy.check(hubUrl, allowCleartext()) != HubUrlPolicy.Verdict.OK) {
            return FlashResult.Failure(FlashError.Unknown("The hub address is not a secure address."))
        }
        val base = HubUrlPolicy.baseUrl(hubUrl)
        var forceRefresh = false
        repeat(2) {
            val bearer = if (publicRequest) null else bearerSource?.bearer(forceRefresh)
            if (!publicRequest && bearerSource != null && bearer == null) {
                return FlashResult.Failure(FlashError.NetworkUnavailable("This device could not sign in to the organisation hub."))
            }
            val reply = runSuspendCatching {
                val response = send(base, bearer)
                Reply(response, response.boundedText(bodyLimit))
            }.getOrElse { return FlashResult.Failure(FlashError.NetworkUnavailable("The hub could not be reached.")) }
            if (!publicRequest && reply.response.status == HttpStatusCode.Unauthorized && bearerSource != null && !forceRefresh) {
                forceRefresh = true
            } else {
                return FlashResult.Success(reply)
            }
        }
        return FlashResult.Failure(FlashError.Unknown("The hub did not accept this device's sign-in."))
    }

    private fun HttpRequestBuilder.authorize(bearer: String?) {
        if (bearer != null) header(HubContract.HEADER_AUTHORIZATION, HubContract.BEARER_PREFIX + bearer)
    }

    private fun friendlyHttpFailure(status: HttpStatusCode): FlashResult.Failure = FlashResult.Failure(
        FlashError.Unknown(
            when (status.value) {
                401 -> "The hub did not accept this device's sign-in."
                403 -> "You are not allowed to do that in this organisation."
                404 -> "That group or request no longer exists."
                409 -> "That was already decided."
                429 -> "Too many requests. Try again in a moment."
                in 500..599 -> "The hub had a problem. Try again later."
                else -> "The hub could not do that."
            },
        ),
    )

    private suspend fun <T> hubGet(hubUrl: String, path: String, params: Map<String, String?> = emptyMap(), parse: (String) -> T?): FlashResult<T> =
        withContext(ioDispatcher) {
            val reply = when (
                val r = execute(hubUrl) { base, bearer ->
                    httpClient.get("$base$path") {
                        params.forEach { (k, v) -> if (!v.isNullOrBlank()) parameter(k, v) }
                        authorize(bearer)
                    }
                }
            ) {
                is FlashResult.Failure -> return@withContext r
                is FlashResult.Success -> r.value
            }
            if (reply.response.status != HttpStatusCode.OK) return@withContext friendlyHttpFailure(reply.response.status)
            runCatching { parse(reply.body) }.getOrNull()?.let { FlashResult.Success(it) }
                ?: FlashResult.Failure(FlashError.Unknown("The hub sent an answer this app does not understand."))
        }

    private suspend fun <T> hubPost(
        hubUrl: String,
        path: String,
        body: String,
        refusalMayCarryBody: Boolean = true,
        parse: (String) -> T?,
    ): FlashResult<T> =
        withContext(ioDispatcher) {
            val reply = when (
                val r = execute(hubUrl) { base, bearer ->
                    httpClient.post("$base$path") {
                        contentType(ContentType.Application.Json)
                        authorize(bearer)
                        setBody(body)
                    }
                }
            ) {
                is FlashResult.Failure -> return@withContext r
                is FlashResult.Success -> r.value
            }
            val status = reply.response.status
            if (status != HttpStatusCode.OK && status != HttpStatusCode.Created && status != HttpStatusCode.Accepted) {
                // A refusal can still carry a JoinResponse (REJECTED + reason): hand it to the parser first.
                if (!refusalMayCarryBody) return@withContext friendlyHttpFailure(status)
                return@withContext runCatching { parse(reply.body) }.getOrNull()?.let { FlashResult.Success(it) } ?: friendlyHttpFailure(status)
            }
            runCatching { parse(reply.body) }.getOrNull()?.let { FlashResult.Success(it) }
                ?: FlashResult.Failure(FlashError.Unknown("The hub sent an answer this app does not understand."))
        }

    /** The console actions waiting for this device to approve (`GET /api/v1/approvals`). Empty for any device that is nobody's approver. */
    public suspend fun fetchApprovals(hubUrl: String): FlashResult<List<EnterpriseApproval>> =
        hubGet(hubUrl, HubContract.PATH_APPROVALS) { body ->
            HubRestCodec.decodeList<ApprovalDto>(body).map {
                EnterpriseApproval(it.challengeId, it.action, it.admin, it.target, it.nonce, it.code, it.expiresAtMs)
            }
        }

    /**
     * Sends this device's signature for one approval (`POST /api/v1/approvals/{id}`). [signature] comes from
     * `HubClientAuth.signApproval`. A refusal (expired, already answered, not this device's) is a 403 failure sentence.
     */
    public suspend fun submitApproval(hubUrl: String, challengeId: String, signature: String): FlashResult<Unit> =
        hubPost(hubUrl, "${HubContract.PATH_APPROVALS}/$challengeId", HubRestCodec.encode(ApprovalSubmitBody(signature = signature)), refusalMayCarryBody = false) { Unit }

    override suspend fun fetchVisibleGroups(hubUrl: String, deviceId: String, department: String?): FlashResult<List<EnterpriseDirectoryGroup>> =
        hubGet(hubUrl, HubContract.PATH_DIRECTORY_GROUPS, mapOf("department" to department)) { body ->
            HubRestCodec.decodeList<GroupDto>(body).map { it.toDirectoryGroup() }
        }

    override suspend fun fetchDepartmentMembers(hubUrl: String, departmentId: String): FlashResult<List<EnterpriseDirectoryMember>> =
        hubGet(hubUrl, HubContract.PATH_DIRECTORY_MEMBERS, mapOf("departmentId" to departmentId)) { body ->
            HubRestCodec.decodeList<MemberDto>(body).map { it.toDirectoryMember() }
        }

    override suspend fun lookupGroupMember(hubUrl: String, deviceId: String): FlashResult<EnterpriseDirectoryMember?> =
        withContext(ioDispatcher) {
            if (deviceId.isBlank()) return@withContext FlashResult.Success(null)
            val reply = when (
                val r = execute(hubUrl) { base, bearer ->
                    httpClient.get("$base${HubContract.PATH_DIRECTORY_MEMBERS}") {
                        parameter("deviceId", deviceId)
                        authorize(bearer)
                    }
                }
            ) {
                is FlashResult.Failure -> return@withContext r
                is FlashResult.Success -> r.value
            }
            val status = reply.response.status
            if (status == HttpStatusCode.NotFound) return@withContext FlashResult.Success(null)
            if (status != HttpStatusCode.OK) return@withContext friendlyHttpFailure(status)
            val decoded = runCatching { HubRestCodec.decodeList<MemberDto>(reply.body) }.getOrNull()
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("The hub sent an answer this app does not understand."))
            FlashResult.Success(decoded.firstOrNull { it.deviceId == deviceId }?.toDirectoryMember())
        }

    override suspend fun fetchGroupMembers(hubUrl: String, groupId: String): FlashResult<List<EnterpriseDirectoryMember>> =
        withContext(ioDispatcher) {
            if (groupId.isBlank()) return@withContext FlashResult.Success(emptyList())
            val reply = when (
                val r = execute(hubUrl) { base, bearer ->
                    httpClient.get("$base${HubContract.PATH_DIRECTORY_MEMBERS}") {
                        parameter("groupId", groupId)
                        authorize(bearer)
                    }
                }
            ) {
                is FlashResult.Failure -> return@withContext r
                is FlashResult.Success -> r.value
            }
            val status = reply.response.status
            if (status == HttpStatusCode.NotFound) return@withContext FlashResult.Success(emptyList())
            if (status != HttpStatusCode.OK) return@withContext friendlyHttpFailure(status)
            val decoded = runCatching { HubRestCodec.decodeList<MemberDto>(reply.body) }.getOrNull()
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("The hub sent an answer this app does not understand."))
            FlashResult.Success(decoded.map { it.toDirectoryMember() })
        }

    override suspend fun fetchPeople(
        hubUrl: String,
        cursor: String?,
        limit: Int,
        q: String?,
        departmentId: String?,
    ): FlashResult<PeoplePage> = withContext(ioDispatcher) {
        val reply = when (
            val r = execute(hubUrl, bodyLimit = HubContract.MAX_DIRECTORY_SYNC_BODY_BYTES) { base, bearer ->
                httpClient.get("$base${HubContract.PATH_DIRECTORY_PEOPLE}") {
                    if (!cursor.isNullOrBlank()) parameter("cursor", cursor)
                    parameter("limit", limit.coerceIn(1, 500).toString())
                    if (!q.isNullOrBlank()) parameter("q", q.take(64))
                    if (!departmentId.isNullOrBlank()) parameter("departmentId", departmentId.take(128))
                    authorize(bearer)
                }
            }
        ) {
            is FlashResult.Failure -> return@withContext r
            is FlashResult.Success -> r.value
        }
        val status = reply.response.status
        if (status == HttpStatusCode.NotFound || status == HttpStatusCode.MethodNotAllowed) {
            return@withContext FlashResult.Success(PeoplePage(emptyList(), null, hubTooOld = true))
        }
        if (status != HttpStatusCode.OK) return@withContext friendlyHttpFailure(status)
        decodePeoplePage(reply.body)?.let { FlashResult.Success(it) }
            ?: FlashResult.Failure(FlashError.Unknown("The hub sent an answer this app does not understand."))
    }

    override suspend fun lookupPerson(hubUrl: String, deviceId: String): FlashResult<EnterpriseDirectoryMember?> =
        withContext(ioDispatcher) {
            if (deviceId.isBlank()) return@withContext FlashResult.Success(null)
            val reply = when (
                val r = execute(hubUrl) { base, bearer ->
                    httpClient.get("$base${HubContract.PATH_DIRECTORY_PEOPLE}/$deviceId") { authorize(bearer) }
                }
            ) {
                is FlashResult.Failure -> return@withContext r
                is FlashResult.Success -> r.value
            }
            val status = reply.response.status
            if (status == HttpStatusCode.NotFound) return@withContext FlashResult.Success(null)
            if (status != HttpStatusCode.OK) return@withContext friendlyHttpFailure(status)
            val dto = HubRestCodec.decodeOrNull<com.transfer.flash.core.hubprotocol.rest.PersonDto>(reply.body)
                ?: return@withContext FlashResult.Failure(FlashError.Unknown("The hub sent an answer this app does not understand."))
            FlashResult.Success(dto.toDirectoryMember())
        }

    override suspend fun fetchDepartments(hubUrl: String): FlashResult<List<EnterpriseDepartment>> =
        hubGet(hubUrl, HubContract.PATH_DIRECTORY_DEPARTMENTS) { body ->
            HubRestCodec.decodeList<DepartmentDto>(body).map { it.toDepartment() }
        }

    override suspend fun requestJoin(hubUrl: String, groupId: String, message: String?): FlashResult<EnterpriseJoinResult> =
        hubPost(hubUrl, HubContract.PATH_GROUP_JOIN_REQUEST, HubRestCodec.encode(JoinRequestBody(groupId = groupId, message = message))) { body ->
            HubRestCodec.decodeOrNull<JoinResponse>(body)?.toJoinResult(groupId)
        }

    override suspend fun fetchJoinRequests(hubUrl: String, groupId: String?): FlashResult<List<EnterpriseJoinRequest>> =
        hubGet(hubUrl, HubContract.PATH_GROUP_JOIN_REQUESTS, mapOf("groupId" to groupId)) { body ->
            HubRestCodec.decodeList<JoinRequestDto>(body)
                .filter { groupId == null || it.groupId == groupId }
                .map { it.toJoinRequest() }
        }

    override suspend fun decideJoinRequest(hubUrl: String, requestId: String, approve: Boolean, reason: String?): FlashResult<EnterpriseJoinResult> =
        hubPost(hubUrl, HubContract.PATH_GROUP_JOIN_DECISION, HubRestCodec.encode(JoinDecisionBody(requestId = requestId, approve = approve, reason = reason))) { body ->
            HubRestCodec.decodeOrNull<JoinResponse>(body)?.toJoinResult("")
        }

    override suspend fun fetchMe(hubUrl: String): FlashResult<MeDto> =
        hubGet(hubUrl, HubContract.PATH_DIRECTORY_ME) { body ->
            HubRestCodec.decodeOrNull<MeDto>(body)
        }

    /** Caller's own directory identity mapped to [EnterpriseMe]. */
    public suspend fun fetchEnterpriseMe(hubUrl: String): FlashResult<EnterpriseMe> = when (val result = fetchMe(hubUrl)) {
        is FlashResult.Success -> FlashResult.Success(result.value.toEnterpriseMe())
        is FlashResult.Failure -> result
    }

    /** Updates this device's display name on the Hub (`PUT /api/v1/device/name`). */
    public suspend fun putDeviceName(hubUrl: String, name: String): DeviceNamePutResult = withContext(ioDispatcher) {
        val body = HubRestCodec.encode(DeviceNameRequest(name = name))
        val reply = when (
            val r = execute(hubUrl) { base, bearer ->
                httpClient.put("$base${HubContract.PATH_DEVICE_NAME}") {
                    contentType(ContentType.Application.Json)
                    authorize(bearer)
                    setBody(body)
                }
            }
        ) {
            is FlashResult.Failure -> {
                val msg = (r.error as? FlashError.NetworkUnavailable)?.message
                    ?: (r.error as? FlashError.Unknown)?.message
                    ?: "The hub could not be reached."
                return@withContext DeviceNamePutResult.RetryableFailure(msg)
            }
            is FlashResult.Success -> r.value
        }
        when (reply.response.status.value) {
            200 -> {
                val dto = HubRestCodec.decodeOrNull<DeviceNameResponse>(reply.body)
                    ?: return@withContext DeviceNamePutResult.RetryableFailure("Malformed device name response")
                DeviceNamePutResult.Updated(name = dto.name, locked = dto.locked)
            }
            409 -> {
                val dto = HubRestCodec.decodeOrNull<DeviceNameResponse>(reply.body)
                DeviceNamePutResult.Locked(hubName = dto?.name.orEmpty())
            }
            403 -> DeviceNamePutResult.NotEnrolled
            404, 405 -> DeviceNamePutResult.Unsupported
            429 -> {
                val retryAfterSec = reply.response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
                val retryAfterMs = if (retryAfterSec != null && retryAfterSec > 0L) {
                    retryAfterSec * 1000L
                } else {
                    HubSealingKeyManager.RATE_LIMIT_WAIT_MS
                }
                DeviceNamePutResult.RateLimited(retryAfterMs)
            }
            else -> DeviceNamePutResult.RetryableFailure("Hub returned HTTP ${reply.response.status.value}")
        }
    }

    override suspend fun createHubGroup(
        hubUrl: String,
        id: String,
        name: String,
        departmentId: String,
        visibility: String,
        joinMode: String,
        adminDeviceIds: List<String>,
    ): FlashResult<EnterpriseDirectoryGroup> =
        hubPost(
            hubUrl = hubUrl,
            path = HubContract.PATH_GROUPS,
            body = HubRestCodec.encode(
                CreateGroupBody(
                    id = id,
                    name = name,
                    departmentId = departmentId,
                    visibility = visibility,
                    joinMode = joinMode,
                    adminDeviceIds = adminDeviceIds,
                ),
            ),
            refusalMayCarryBody = false,
        ) { body ->
            HubRestCodec.decodeOrNull<GroupDto>(body)?.toDirectoryGroup()
        }

    override suspend fun createHubGroupWithMembers(
        hubUrl: String,
        id: String,
        name: String,
        departmentId: String,
        memberIds: Set<String>,
    ): FlashResult<EnterpriseDirectoryGroup> =
        hubPost(
            hubUrl = hubUrl,
            path = HubContract.PATH_GROUP_CREATE_WITH_MEMBERS,
            body = HubRestCodec.encode(CreateGroupWithMembersBody(id, name, departmentId, memberIds)),
            refusalMayCarryBody = false,
        ) { HubRestCodec.decodeOrNull<GroupDto>(it)?.toDirectoryGroup()?.takeIf { group -> group.groupId == id } }

    override suspend fun createGroupJoinLink(hubUrl: String, groupId: String): FlashResult<GroupJoinLinkToken> =
        hubPost(
            hubUrl, HubContract.PATH_GROUP_JOIN_LINKS, HubRestCodec.encode(CreateGroupJoinLinkBody(groupId)),
            refusalMayCarryBody = false,
        ) { HubRestCodec.decodeOrNull<GroupJoinLinkToken>(it) }

    override suspend fun resolveGroupJoinLink(hubUrl: String, token: String): FlashResult<GroupJoinLinkTarget> =
        hubPost(
            hubUrl, HubContract.PATH_GROUP_JOIN_LINK_RESOLVE, HubRestCodec.encode(GroupJoinLinkToken(token)),
            refusalMayCarryBody = false,
        ) { HubRestCodec.decodeOrNull<GroupJoinLinkTarget>(it) }

    override suspend fun setHubGroupMember(
        hubUrl: String,
        groupId: String,
        deviceId: String,
        add: Boolean,
    ): FlashResult<Unit> =
        hubPost(
            hubUrl = hubUrl,
            path = HubContract.PATH_GROUP_MEMBERS,
            body = HubRestCodec.encode(GroupMemberBody(groupId = groupId, deviceId = deviceId, add = add)),
            refusalMayCarryBody = false,
        ) { Unit }

    override suspend fun fetchHubGroupPolicy(hubUrl: String): FlashResult<HubGroupPolicy> = withContext(ioDispatcher) {
        val expected = expectedServerId()
        val reply = when (val result = execute(hubUrl, publicRequest = true, bodyLimit = HubContract.MAX_REST_BODY_BYTES) { base, _ ->
            httpClient.get("$base${HubContract.PATH_HUB_INFO}")
        }) {
            is FlashResult.Failure -> return@withContext result
            is FlashResult.Success -> result.value
        }
        val advertised = HubRestCodec.decodeOrNull<com.transfer.flash.core.hubprotocol.rest.HubInfo>(reply.body)
        if (reply.response.status != HttpStatusCode.OK || advertised == null || expectedServerId() != expected ||
            (expected != null && !advertised.serverId.equals(expected, ignoreCase = true))
        ) {
            return@withContext FlashResult.Failure(FlashError.Unknown("Could not verify the Hub group policy."))
        }
        val policy = HubRestCodec.decodeOrNull(HubGroupPolicy.serializer(), reply.body)
            ?: return@withContext FlashResult.Failure(FlashError.Unknown("Could not read the Hub group policy."))
        FlashResult.Success(policy)
    }

    override suspend fun fetchDirectorySync(
        hubUrl: String,
        since: Long,
        epoch: String?,
        cursor: String?,
        limit: Int,
    ): DirectorySyncPageResult = withContext(ioDispatcher) {
        val reply = when (
            val r = execute(hubUrl, bodyLimit = HubContract.MAX_DIRECTORY_SYNC_BODY_BYTES) { base, bearer ->
                httpClient.get("$base${HubContract.PATH_DIRECTORY_SYNC}") {
                    parameter("since", since.toString())
                    if (!epoch.isNullOrBlank()) parameter("epoch", epoch)
                    if (!cursor.isNullOrBlank()) parameter("cursor", cursor)
                    parameter("limit", limit.toString())
                    authorize(bearer)
                }
            }
        ) {
            is FlashResult.Failure -> {
                val msg = (r.error as? FlashError.NetworkUnavailable)?.message
                    ?: (r.error as? FlashError.Unknown)?.message
                    ?: "The hub could not be reached."
                return@withContext DirectorySyncPageResult.Unreachable(msg)
            }
            is FlashResult.Success -> r.value
        }
        val status = reply.response.status
        when (status.value) {
            200 -> {
                // This route alone may exceed the 64 KiB default: a page of signed member statements is far larger (DIR-04).
                val dto = runCatching {
                    HubRestCodec.decode<DirectorySyncDto>(reply.body, HubContract.MAX_DIRECTORY_SYNC_BODY_BYTES)
                }.getOrNull()
                if (dto != null) DirectorySyncPageResult.Success(dto)
                else DirectorySyncPageResult.ServerError(200, "Malformed directory sync response")
            }
            404, 405 -> DirectorySyncPageResult.HubUnsupported
            429 -> {
                val retryAfter = reply.response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()
                DirectorySyncPageResult.RateLimited(retryAfter)
            }
            401, 403 -> DirectorySyncPageResult.AuthRefused(status.value, reply.body.ifBlank { status.description })
            in 500..599 -> DirectorySyncPageResult.ServerError(status.value, reply.body.ifBlank { status.description })
            else -> DirectorySyncPageResult.ServerError(status.value, reply.body.ifBlank { status.description })
        }
    }

    /**
     * Publishes this device's end-to-end SEALING public key (ADR-121, ADR-124): [sealingPublicKey] is the Base64 SPKI of
     * the key, [signature] the Base64 identity-key signature from `HubSealingKeyPair.bindingSignature`. The hub verifies
     * the binding before it serves the key to colleagues. A hub without the route answers 404 ("hub too old").
     * Callers that need to tell the answers apart (retired key, rate limit, offline) use [publish].
     */
    public suspend fun publishSealingKey(hubUrl: String, sealingPublicKey: String, signature: String): FlashResult<Unit> =
        when (publish(hubUrl, sealingPublicKey, signature)) {
            SealingPublishResult.PUBLISHED -> FlashResult.Success(Unit)
            SealingPublishResult.KEY_RETIRED -> friendlyHttpFailure(HttpStatusCode.Conflict)
            SealingPublishResult.RATE_LIMITED -> friendlyHttpFailure(HttpStatusCode.TooManyRequests)
            SealingPublishResult.HUB_TOO_OLD -> friendlyHttpFailure(HttpStatusCode.NotFound)
            SealingPublishResult.REFUSED -> friendlyHttpFailure(HttpStatusCode.Forbidden)
            SealingPublishResult.UNREACHABLE -> FlashResult.Failure(FlashError.NetworkUnavailable("The hub could not be reached."))
            SealingPublishResult.SERVER_ERROR -> friendlyHttpFailure(HttpStatusCode.InternalServerError)
        }

    override suspend fun publish(hubUrl: String, sealingPublicKey: String, signature: String): SealingPublishResult =
        withContext(ioDispatcher) {
            val body = HubRestCodec.encode(SealingKeyRequest(sealingPublicKey = sealingPublicKey, signature = signature))
            val reply = when (
                val r = execute(hubUrl) { base, bearer ->
                    httpClient.put("$base${HubContract.PATH_DEVICE_SEALING_KEY}") {
                        contentType(ContentType.Application.Json)
                        authorize(bearer)
                        setBody(body)
                    }
                }
            ) {
                is FlashResult.Failure -> return@withContext SealingPublishResult.UNREACHABLE
                is FlashResult.Success -> r.value
            }
            when (reply.response.status.value) {
                200 -> SealingPublishResult.PUBLISHED
                409 -> SealingPublishResult.KEY_RETIRED
                429 -> SealingPublishResult.RATE_LIMITED
                404, 405 -> SealingPublishResult.HUB_TOO_OLD
                400, 401, 403, 413 -> SealingPublishResult.REFUSED
                else -> SealingPublishResult.SERVER_ERROR
            }
        }

    override suspend fun remove(hubUrl: String): Boolean = withContext(ioDispatcher) {
        val reply = when (
            val r = execute(hubUrl) { base, bearer ->
                httpClient.delete("$base${HubContract.PATH_DEVICE_SEALING_KEY}") { authorize(bearer) }
            }
        ) {
            is FlashResult.Failure -> return@withContext false
            is FlashResult.Success -> r.value
        }
        reply.response.status == HttpStatusCode.OK
    }

    /**
     * Source-compatible wrapper: true when the device joined OR is waiting for approval (the old behaviour folded both
     * into success). New code uses [requestJoin].
     */
    public suspend fun requestJoinGroup(
        hubUrl: String,
        groupId: String,
        deviceId: String,
        departmentId: String? = null,
    ): FlashResult<Boolean> = when (val r = requestJoin(hubUrl, groupId)) {
        is FlashResult.Success -> if (r.value.status == EnterpriseJoinStatus.REJECTED) {
            FlashResult.Failure(FlashError.Unknown(r.value.reason ?: "The request was refused."))
        } else {
            FlashResult.Success(true)
        }
        is FlashResult.Failure -> r
    }

    public companion object {
        public fun createDefaultClient(): HttpClient = EnterpriseEnrollmentClient.createDefaultClient()
    }
}

private fun JoinResponse.toJoinResult(fallbackGroupId: String): EnterpriseJoinResult? {
    val mapped = when (status) {
        HubDirectoryValues.JOIN_STATUS_JOINED -> EnterpriseJoinStatus.JOINED
        HubDirectoryValues.JOIN_STATUS_PENDING -> EnterpriseJoinStatus.PENDING
        HubDirectoryValues.JOIN_STATUS_REJECTED -> EnterpriseJoinStatus.REJECTED
        else -> return null
    }
    return EnterpriseJoinResult(mapped, groupId ?: fallbackGroupId, name, requestId, reason)
}

private fun JoinRequestDto.toJoinRequest(): EnterpriseJoinRequest = EnterpriseJoinRequest(
    requestId = requestId,
    groupId = groupId,
    deviceId = deviceId,
    displayName = displayName.ifBlank { deviceId },
    requestedAtMs = requestedAt,
    message = message,
)
