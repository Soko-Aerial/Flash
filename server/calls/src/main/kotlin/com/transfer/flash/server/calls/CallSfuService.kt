@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveRequest
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveResponse
import com.transfer.flash.core.hubprotocol.rest.SfuPublishRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishResponse
import com.transfer.flash.core.hubprotocol.rest.SfuPublishedTrackInfoDto
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSessionDescriptionDto
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeResponse
import com.transfer.flash.core.hubprotocol.rest.SfuTrackResultDto
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * Authorization callback supplied by the hub runtime (`HubServices`) so `:server:calls` enforces
 * group/call membership on every SFU route without depending on `:server:directory` (ADR-400).
 */
public fun interface SfuCallAuthorizer {
    /** True when [deviceId] is currently authorized to participate in SFU call [callId] (bound to [groupId] when non-null). */
    public fun isAuthorized(callId: String, groupId: String?, deviceId: String): Boolean
}

/** Provider interface over Cloudflare Realtime SFU HTTP calls (enables unit/concurrency/fault tests without sockets). */
public interface SfuBackend {
    public suspend fun createSession(correlationId: String? = null): String?
    public suspend fun addTracks(
        sessionId: String,
        tracks: List<CfTrackSpec>,
        sessionDescription: SfuSessionDescriptionDto? = null,
    ): CfTracksReply?

    public suspend fun renegotiate(sessionId: String, sessionDescription: SfuSessionDescriptionDto): Boolean
    public suspend fun closeTracks(
        sessionId: String,
        mids: List<String>,
        force: Boolean,
        sessionDescription: SfuSessionDescriptionDto? = null,
    ): CfTracksReply?
}

/** Production [SfuBackend] backed by [CloudflareApi] (verified 2026-12-13 against `realtime-api-2024-05-21.yaml`). */
public class CloudflareSfuBackend(
    private val appId: String,
    private val appSecret: String,
    private val api: CloudflareApi = CloudflareApi(),
) : SfuBackend {
    override suspend fun createSession(correlationId: String?): String? {
        val resp = api.sfuCreateSession(appId, appSecret, correlationId)
        if (!resp.ok) return null
        return CloudflareSfuJson.parseNewSessionId(resp.body)
    }

    override suspend fun addTracks(
        sessionId: String,
        tracks: List<CfTrackSpec>,
        sessionDescription: SfuSessionDescriptionDto?,
    ): CfTracksReply? {
        val body = CloudflareSfuJson.buildTracksNewRequest(tracks, sessionDescription)
        val resp = api.sfuTracksNew(appId, appSecret, sessionId, body)
        if (!resp.ok) return null
        return CloudflareSfuJson.parseTracksReply(resp.body)
    }

    override suspend fun renegotiate(sessionId: String, sessionDescription: SfuSessionDescriptionDto): Boolean {
        val body = CloudflareSfuJson.buildRenegotiateRequest(sessionDescription)
        val resp = api.sfuRenegotiate(appId, appSecret, sessionId, body)
        if (!resp.ok) return false
        return CloudflareSfuJson.isRenegotiateOk(resp.body)
    }

    override suspend fun closeTracks(
        sessionId: String,
        mids: List<String>,
        force: Boolean,
        sessionDescription: SfuSessionDescriptionDto?,
    ): CfTracksReply? {
        val body = CloudflareSfuJson.buildCloseTracksRequest(mids, force, sessionDescription)
        val resp = api.sfuTracksClose(appId, appSecret, sessionId, body)
        if (!resp.ok) return null
        return CloudflareSfuJson.parseTracksReply(resp.body)
    }
}

/** Result of an SFU service call mapped cleanly to Ktor HTTP status + standard `ErrorBody`. */
public sealed interface SfuOutcome<out T> {
    public data class Ok<T>(public val value: T) : SfuOutcome<T>
    public data class Error(
        public val status: HttpStatusCode,
        public val code: String,
        public val message: String,
    ) : SfuOutcome<Nothing>
}

/**
 * Hub SFU control-plane state and mutation coordinator (Stream C Phase C3, INTERNET-CALLS-CLOUDFLARE-PLAN §6.2, ADR-398).
 *
 * Security & correctness invariants:
 * - **Membership on every route:** verified via [authorizer] before any SFU API call; revoked or removed members fail with 403.
 * - **Never trust client publisher identifiers:** `subscribe` resolves `(publisher.cfSessionId, publishedTrack.trackName)` strictly
 *   from this service's table; a forged or out-of-call `publisherDeviceId` returns `403 ERR_FORBIDDEN`.
 * - **One mutation at a time per `cfSessionId`:** serialized by a per-session [Mutex] to prevent SDP glare.
 * - **Limits:** 64 KiB SDP cap, at most 4 published tracks per member, participant cap 8 video / 12 voice (OD-2).
 * - **Per-track error inspection:** partial successes are preserved; every Cloudflare per-track error is returned and logged (`cf.sfu`).
 * - **Retention:** ended call rows expire 10 minutes after the last active member leaves.
 */
public class CallSfuService(
    private val backend: SfuBackend? = null,
    private val authorizer: SfuCallAuthorizer = SfuCallAuthorizer { _, _, _ -> false },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class PublishedTrack(
        val mid: String,
        val kind: String,
        val trackName: String,
        val generation: Int,
    )

    private data class SubscribedTrack(
        val mid: String,
        val publisherDeviceId: String,
        val kind: String,
        val trackName: String,
    )

    private class MemberSession(
        val deviceId: String,
        @Volatile var cfSessionId: String,
        @Volatile var generation: Int,
        @Volatile var left: Boolean = false,
        val published: ConcurrentHashMap<String, PublishedTrack> = ConcurrentHashMap(), // keyed by kind
        val subscribed: ConcurrentHashMap<String, SubscribedTrack> = ConcurrentHashMap(), // keyed by local receiver mid
    )

    private class CallRecord(
        val callId: String,
        val groupId: String?,
        val maxParticipants: Int,
        val members: ConcurrentHashMap<String, MemberSession> = ConcurrentHashMap(),
        @Volatile var endedAtMs: Long? = null,
        @Volatile var lastTouchedAtMs: Long = 0L,
    )

    private val calls = ConcurrentHashMap<String, CallRecord>()
    private val callCreationLocks = ConcurrentHashMap<String, Any>()
    private val sessionLocks = ConcurrentHashMap<String, Mutex>()

    public val isConfigured: Boolean get() = backend != null

    /** Number of calls currently held in memory (for tests & expiry checks). */
    public val trackedCallCount: Int get() = calls.size

    private fun sessionMutex(cfSessionId: String): Mutex =
        sessionLocks.computeIfAbsent(cfSessionId) { Mutex() }

    /** Removes calls whose last member left more than [EXPIRY_AFTER_END_MS] (10 minutes) ago. */
    public fun purgeExpired(nowMs: Long = clockMs()): Int {
        var removed = 0
        for ((callId, record) in calls.entries) {
            val endedAt = record.endedAtMs
            val expired = (endedAt != null && nowMs - endedAt >= EXPIRY_AFTER_END_MS) ||
                (record.members.values.all { it.left } && nowMs - record.lastTouchedAtMs >= EXPIRY_AFTER_END_MS)
            if (expired && calls.remove(callId, record)) {
                record.members.values.forEach { sessionLocks.remove(it.cfSessionId) }
                callCreationLocks.remove(callId)
                removed++
            }
        }
        return removed
    }

    /** `POST /api/v1/calls/{callId}/sfu/session` */
    public suspend fun createSession(
        callId: String,
        deviceId: String,
        request: SfuSessionCreateRequest,
    ): SfuOutcome<SfuSessionCreateResponse> {
        val sfu = backend ?: return unavailable()
        if (!isValidId(callId)) return badRequest("Invalid callId")
        if (request.generation < 1 || request.generation > MAX_GENERATION) return badRequest("Invalid generation")
        val groupId = request.groupId?.trim()?.takeIf { it.isNotEmpty() }
        if (groupId != null && !isValidId(groupId)) return badRequest("Invalid groupId")

        val now = clockMs()
        purgeExpired(now)

        val existingRecord = calls[callId]
        val boundGroupId = existingRecord?.groupId ?: groupId
        if (existingRecord != null && existingRecord.groupId != null && groupId != null && existingRecord.groupId != groupId) {
            return forbidden("Call belongs to a different group")
        }
        if (!authorizer.isAuthorized(callId, boundGroupId, deviceId)) {
            log.warn("cf.sfu op=session call={} device={} result=denied reason=not_member", callId.take(8), deviceId.take(8))
            return forbidden("Device is not a member of this call")
        }

        val maxParticipants = if (request.video) MAX_VIDEO_PARTICIPANTS else MAX_VOICE_PARTICIPANTS
        val record = synchronized(callCreationLocks.computeIfAbsent(callId) { Any() }) {
            val current = calls[callId]
            if (current != null) {
                if (current.groupId != null && groupId != null && current.groupId != groupId) {
                    return forbidden("Call belongs to a different group")
                }
                val activeOther = current.members.values.count { !it.left && it.deviceId != deviceId }
                if (activeOther >= current.maxParticipants) {
                    return SfuOutcome.Error(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Call is full")
                }
                current.endedAtMs = null
                current.lastTouchedAtMs = now
                current
            } else {
                CallRecord(
                    callId = callId,
                    groupId = groupId,
                    maxParticipants = maxParticipants,
                    lastTouchedAtMs = now,
                ).also { calls[callId] = it }
            }
        }

        val existingMember = record.members[deviceId]
        if (existingMember != null && !existingMember.left && request.generation < existingMember.generation) {
            return SfuOutcome.Error(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Stale session generation")
        }

        val correlationId = "${short8(callId)}-${short8(deviceId)}-g${request.generation}"
        val cfSessionId = sfu.createSession(correlationId)
            ?: return SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU session creation failed")

        // If replacing an earlier generation, best-effort close the previous session's tracks first.
        if (existingMember != null && !existingMember.left && existingMember.cfSessionId != cfSessionId) {
            val oldSessionId = existingMember.cfSessionId
            val oldMids = (existingMember.published.values.map { it.mid } + existingMember.subscribed.keys).distinct()
            if (oldMids.isNotEmpty()) {
                sessionMutex(oldSessionId).withLock {
                    runCatching { sfu.closeTracks(oldSessionId, oldMids, force = true) }
                }
            }
            sessionLocks.remove(oldSessionId)
        }

        record.members[deviceId] = MemberSession(
            deviceId = deviceId,
            cfSessionId = cfSessionId,
            generation = request.generation,
            left = false,
        )
        record.endedAtMs = null
        record.lastTouchedAtMs = now

        val published = record.members.values
            .filter { !it.left && it.deviceId != deviceId }
            .flatMap { m ->
                m.published.values.map { p ->
                    SfuPublishedTrackInfoDto(
                        publisherDeviceId = m.deviceId,
                        kind = p.kind,
                        generation = p.generation,
                    )
                }
            }

        log.info(
            "cf.sfu op=session call={} device={} gen={} active={}",
            callId.take(8),
            deviceId.take(8),
            request.generation,
            record.members.values.count { !it.left },
        )
        return SfuOutcome.Ok(
            SfuSessionCreateResponse(
                callId = callId,
                cfSessionId = cfSessionId,
                generation = request.generation,
                publishedTracks = published,
            ),
        )
    }

    /** `POST /api/v1/calls/{callId}/sfu/publish` */
    public suspend fun publish(
        callId: String,
        deviceId: String,
        request: SfuPublishRequest,
    ): SfuOutcome<SfuPublishResponse> {
        val sfu = backend ?: return unavailable()
        val (record, member) = requireActiveMember(callId, deviceId, request.generation)
            .let { if (it is SfuOutcome.Error) return it else (it as SfuOutcome.Ok).value }

        val sdpError = validateSdp(request.sessionDescription, expectedType = "offer")
        if (sdpError != null) return sdpError
        if (request.tracks.isEmpty()) return badRequest("At least one track is required")
        if (request.tracks.size > HubContract.MAX_SFU_PUBLISHED_TRACKS) {
            return badRequest("At most ${HubContract.MAX_SFU_PUBLISHED_TRACKS} published tracks are allowed")
        }

        val normalized = ArrayList<Pair<String, String>>(request.tracks.size)
        val seenKinds = HashSet<String>()
        for (spec in request.tracks) {
            val mid = spec.mid.trim()
            val kind = spec.kind.trim().lowercase()
            if (mid.isEmpty() || mid.length > MAX_MID_LEN || !SAFE_MID.matches(mid)) return badRequest("Invalid track mid")
            if (kind !in ALLOWED_KINDS) return badRequest("Unsupported track kind")
            if (!seenKinds.add(kind)) return badRequest("Duplicate track kind in publish request")
            normalized += mid to kind
        }

        return sessionMutex(member.cfSessionId).withLock {
            if (member.left || member.generation != request.generation) {
                return@withLock SfuOutcome.Error(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Session generation changed")
            }
            val resultingKinds = member.published.keys + seenKinds
            if (resultingKinds.size > HubContract.MAX_SFU_PUBLISHED_TRACKS) {
                return@withLock badRequest("Published track limit (${HubContract.MAX_SFU_PUBLISHED_TRACKS}) exceeded")
            }
            val cfSpecs = normalized.map { (mid, kind) ->
                val trackName = buildTrackName(callId, deviceId, kind, member.generation)
                CfTrackSpec(location = "local", mid = mid, trackName = trackName)
            }
            val reply = sfu.addTracks(member.cfSessionId, cfSpecs, request.sessionDescription)
                ?: return@withLock SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU publish failed")

            if (!reply.errorCode.isNullOrBlank()) {
                log.warn("cf.sfu op=publish call={} device={} errorCode={}", callId.take(8), deviceId.take(8), reply.errorCode)
                return@withLock SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU rejected publish")
            }

            val outcomesByMid = reply.tracks.associateBy { it.mid }
            val results = ArrayList<SfuTrackResultDto>(cfSpecs.size)
            var trackErrors = 0
            for (i in cfSpecs.indices) {
                val spec = cfSpecs[i]
                val kind = normalized[i].second
                val outcome = outcomesByMid[spec.mid] ?: reply.tracks.getOrNull(i)
                val errCode = outcome?.errorCode
                val errDesc = outcome?.errorDescription
                if (errCode.isNullOrBlank()) {
                    val assignedMid = outcome?.mid?.ifBlank { spec.mid!! } ?: spec.mid!!
                    val assignedName = outcome?.trackName?.ifBlank { spec.trackName } ?: spec.trackName
                    member.published[kind] = PublishedTrack(assignedMid, kind, assignedName, member.generation)
                    results += SfuTrackResultDto(
                        mid = assignedMid,
                        kind = kind,
                        trackName = assignedName,
                        publisherDeviceId = deviceId,
                    )
                } else {
                    trackErrors++
                    results += SfuTrackResultDto(
                        mid = spec.mid.orEmpty(),
                        kind = kind,
                        trackName = spec.trackName,
                        publisherDeviceId = deviceId,
                        errorCode = errCode,
                        errorDescription = errDesc,
                    )
                }
            }
            record.lastTouchedAtMs = clockMs()
            log.info(
                "cf.sfu op=publish call={} device={} gen={} tracks={} errors={}",
                callId.take(8),
                deviceId.take(8),
                member.generation,
                results.size,
                trackErrors,
            )
            SfuOutcome.Ok(
                SfuPublishResponse(
                    generation = member.generation,
                    sessionDescription = reply.sessionDescription,
                    requiresImmediateRenegotiation = reply.requiresImmediateRenegotiation,
                    tracks = results,
                ),
            )
        }
    }

    /** `POST /api/v1/calls/{callId}/sfu/subscribe` */
    public suspend fun subscribe(
        callId: String,
        deviceId: String,
        request: SfuSubscribeRequest,
    ): SfuOutcome<SfuSubscribeResponse> {
        val sfu = backend ?: return unavailable()
        val (record, member) = requireActiveMember(callId, deviceId, request.generation)
            .let { if (it is SfuOutcome.Error) return it else (it as SfuOutcome.Ok).value }

        if (request.tracks.isEmpty()) return badRequest("At least one subscription track is required")
        if (request.tracks.size > MAX_SUBSCRIBE_BATCH) return badRequest("Too many tracks in one subscribe request")

        // Validate every publisher against THIS call's active roster and group membership (never trust client track/session ids).
        val resolved = ArrayList<Triple<String, String, CfTrackSpec>>(request.tracks.size)
        for (spec in request.tracks) {
            val pubId = spec.publisherDeviceId.trim()
            val kind = spec.kind.trim().lowercase()
            if (!isValidId(pubId)) return badRequest("Invalid publisherDeviceId")
            if (kind !in ALLOWED_KINDS) return badRequest("Unsupported track kind")
            if (pubId == deviceId) return badRequest("Cannot subscribe to own track")

            val publisher = record.members[pubId]
            if (publisher == null || publisher.left || !authorizer.isAuthorized(callId, record.groupId, pubId)) {
                log.warn(
                    "cf.sfu op=subscribe call={} device={} pub={} result=denied reason=forged_or_non_member",
                    callId.take(8),
                    deviceId.take(8),
                    pubId.take(8),
                )
                return forbidden("Publisher is not a member of this call")
            }
            val pubTrack = publisher.published[kind]
                ?: return SfuOutcome.Error(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, "Publisher track not found")

            resolved += Triple(
                pubId,
                kind,
                CfTrackSpec(
                    location = "remote",
                    sessionId = publisher.cfSessionId,
                    trackName = pubTrack.trackName,
                ),
            )
        }

        return sessionMutex(member.cfSessionId).withLock {
            if (member.left || member.generation != request.generation) {
                return@withLock SfuOutcome.Error(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Session generation changed")
            }
            val cfSpecs = resolved.map { it.third }
            val reply = sfu.addTracks(member.cfSessionId, cfSpecs, sessionDescription = null)
                ?: return@withLock SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU subscribe failed")

            if (!reply.errorCode.isNullOrBlank()) {
                log.warn("cf.sfu op=subscribe call={} device={} errorCode={}", callId.take(8), deviceId.take(8), reply.errorCode)
                return@withLock SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU rejected subscribe")
            }

            val outcomesByName = reply.tracks.associateBy { it.trackName }
            val results = ArrayList<SfuTrackResultDto>(resolved.size)
            var trackErrors = 0
            for (i in resolved.indices) {
                val (pubId, kind, spec) = resolved[i]
                val outcome = outcomesByName[spec.trackName] ?: reply.tracks.getOrNull(i)
                val errCode = outcome?.errorCode
                val errDesc = outcome?.errorDescription
                if (errCode.isNullOrBlank()) {
                    val assignedMid = outcome?.mid.orEmpty()
                    if (assignedMid.isNotEmpty()) {
                        member.subscribed[assignedMid] = SubscribedTrack(assignedMid, pubId, kind, spec.trackName)
                    }
                    results += SfuTrackResultDto(
                        mid = assignedMid,
                        kind = kind,
                        trackName = spec.trackName,
                        publisherDeviceId = pubId,
                    )
                } else {
                    trackErrors++
                    results += SfuTrackResultDto(
                        mid = outcome?.mid.orEmpty(),
                        kind = kind,
                        trackName = spec.trackName,
                        publisherDeviceId = pubId,
                        errorCode = errCode,
                        errorDescription = errDesc,
                    )
                }
            }
            record.lastTouchedAtMs = clockMs()
            log.info(
                "cf.sfu op=subscribe call={} device={} gen={} tracks={} errors={} reneg={}",
                callId.take(8),
                deviceId.take(8),
                member.generation,
                results.size,
                trackErrors,
                reply.requiresImmediateRenegotiation,
            )
            SfuOutcome.Ok(
                SfuSubscribeResponse(
                    generation = member.generation,
                    sessionDescription = reply.sessionDescription,
                    requiresImmediateRenegotiation = reply.requiresImmediateRenegotiation,
                    tracks = results,
                ),
            )
        }
    }

    /** `PUT /api/v1/calls/{callId}/sfu/renegotiate` */
    public suspend fun renegotiate(
        callId: String,
        deviceId: String,
        request: SfuRenegotiateRequest,
    ): SfuOutcome<SfuRenegotiateResponse> {
        val sfu = backend ?: return unavailable()
        val (record, member) = requireActiveMember(callId, deviceId, request.generation)
            .let { if (it is SfuOutcome.Error) return it else (it as SfuOutcome.Ok).value }

        val sdpError = validateSdp(request.sessionDescription, expectedType = "answer")
        if (sdpError != null) return sdpError

        return sessionMutex(member.cfSessionId).withLock {
            if (member.left || member.generation != request.generation) {
                return@withLock SfuOutcome.Error(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Session generation changed")
            }
            val ok = sfu.renegotiate(member.cfSessionId, request.sessionDescription)
            if (!ok) {
                return@withLock SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU renegotiate failed")
            }
            record.lastTouchedAtMs = clockMs()
            SfuOutcome.Ok(SfuRenegotiateResponse(ok = true, generation = member.generation))
        }
    }

    /** `POST /api/v1/calls/{callId}/sfu/unsubscribe` */
    public suspend fun unsubscribe(
        callId: String,
        deviceId: String,
        request: SfuUnsubscribeRequest,
    ): SfuOutcome<SfuUnsubscribeResponse> {
        val sfu = backend ?: return unavailable()
        val (record, member) = requireActiveMember(callId, deviceId, request.generation)
            .let { if (it is SfuOutcome.Error) return it else (it as SfuOutcome.Ok).value }

        if (request.mids.isEmpty() || request.mids.size > MAX_SUBSCRIBE_BATCH) {
            return badRequest("Invalid mids list")
        }
        val cleanMids = request.mids.map { it.trim() }.distinct()
        if (cleanMids.any { it.isEmpty() || it.length > MAX_MID_LEN || !SAFE_MID.matches(it) }) {
            return badRequest("Invalid mid value")
        }
        if (!request.force) {
            val sdp = request.sessionDescription ?: return badRequest("sessionDescription is required when force=false")
            val sdpError = validateSdp(sdp, expectedType = "offer")
            if (sdpError != null) return sdpError
        }

        return sessionMutex(member.cfSessionId).withLock {
            if (member.left || member.generation != request.generation) {
                return@withLock SfuOutcome.Error(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Session generation changed")
            }
            val reply = sfu.closeTracks(
                sessionId = member.cfSessionId,
                mids = cleanMids,
                force = request.force,
                sessionDescription = if (request.force) null else request.sessionDescription,
            ) ?: return@withLock SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU unsubscribe failed")

            if (!reply.errorCode.isNullOrBlank()) {
                return@withLock SfuOutcome.Error(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, "SFU rejected unsubscribe")
            }

            val outcomesByMid = reply.tracks.associateBy { it.mid }
            val results = cleanMids.map { mid ->
                val outcome = outcomesByMid[mid]
                val errCode = outcome?.errorCode
                // Cloudflare docs: close_track_error means absent or already closed -> safe to drop from local table.
                if (errCode.isNullOrBlank() || errCode == "close_track_error") {
                    member.subscribed.remove(mid)
                }
                SfuTrackResultDto(
                    mid = mid,
                    errorCode = errCode,
                    errorDescription = outcome?.errorDescription,
                )
            }
            record.lastTouchedAtMs = clockMs()
            SfuOutcome.Ok(
                SfuUnsubscribeResponse(
                    generation = member.generation,
                    sessionDescription = reply.sessionDescription,
                    requiresImmediateRenegotiation = reply.requiresImmediateRenegotiation,
                    tracks = results,
                ),
            )
        }
    }

    /** `POST /api/v1/calls/{callId}/sfu/leave` */
    public suspend fun leave(
        callId: String,
        deviceId: String,
        request: SfuLeaveRequest = SfuLeaveRequest(),
    ): SfuOutcome<SfuLeaveResponse> {
        val sfu = backend ?: return unavailable()
        if (!isValidId(callId)) return badRequest("Invalid callId")
        val now = clockMs()
        purgeExpired(now)

        val record = calls[callId]
            ?: return if (authorizer.isAuthorized(callId, null, deviceId)) {
                SfuOutcome.Ok(SfuLeaveResponse(ok = true, closedTracks = 0))
            } else {
                forbidden("Device is not a member of this call")
            }

        if (!authorizer.isAuthorized(callId, record.groupId, deviceId) && record.members[deviceId] == null) {
            return forbidden("Device is not a member of this call")
        }

        val member = record.members[deviceId] ?: return SfuOutcome.Ok(SfuLeaveResponse(ok = true, closedTracks = 0))
        if (request.generation > 0 && request.generation < member.generation) {
            return SfuOutcome.Ok(SfuLeaveResponse(ok = true, closedTracks = 0))
        }

        val closedCount = sessionMutex(member.cfSessionId).withLock {
            if (member.left) return@withLock 0
            val mids = (member.published.values.map { it.mid } + member.subscribed.keys).distinct()
            if (mids.isNotEmpty()) {
                runCatching { sfu.closeTracks(member.cfSessionId, mids, force = true) }
            }
            member.published.clear()
            member.subscribed.clear()
            member.left = true
            mids.size
        }

        record.lastTouchedAtMs = now
        if (record.members.values.all { it.left }) {
            record.endedAtMs = now
        }
        log.info("cf.sfu op=leave call={} device={} closedTracks={}", callId.take(8), deviceId.take(8), closedCount)
        return SfuOutcome.Ok(SfuLeaveResponse(ok = true, closedTracks = closedCount))
    }

    private fun requireActiveMember(
        callId: String,
        deviceId: String,
        generation: Int,
    ): SfuOutcome<Pair<CallRecord, MemberSession>> {
        if (!isValidId(callId)) return badRequest("Invalid callId")
        val now = clockMs()
        purgeExpired(now)
        val record = calls[callId] ?: return forbidden("Device is not a member of this call")
        if (!authorizer.isAuthorized(callId, record.groupId, deviceId)) {
            log.warn("cf.sfu op=auth call={} device={} result=denied reason=not_member", callId.take(8), deviceId.take(8))
            return forbidden("Device is not a member of this call")
        }
        val member = record.members[deviceId]
        if (member == null || member.left) {
            return forbidden("No active SFU session for this device")
        }
        if (generation != member.generation) {
            return SfuOutcome.Error(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Stale session generation")
        }
        return SfuOutcome.Ok(record to member)
    }

    private fun validateSdp(sdp: SfuSessionDescriptionDto, expectedType: String): SfuOutcome.Error? {
        if (sdp.type != expectedType) return badRequest("Expected SDP type '$expectedType'")
        if (sdp.sdp.isBlank()) return badRequest("SDP must not be blank")
        if (sdp.sdp.encodeToByteArray().size > HubContract.MAX_SFU_SDP_BYTES) {
            return SfuOutcome.Error(HttpStatusCode.PayloadTooLarge, HubErrorCodes.ERR_TOO_LARGE, "SDP exceeds 64 KiB limit")
        }
        return null
    }

    private fun isValidId(id: String): Boolean =
        id.isNotBlank() && id.length <= HubContract.MAX_ID_LENGTH && SAFE_ID.matches(id)

    private fun unavailable(): SfuOutcome.Error =
        SfuOutcome.Error(HttpStatusCode.ServiceUnavailable, HubErrorCodes.ERR_UNAVAILABLE, "SFU calling is not enabled on this hub")

    private fun badRequest(message: String): SfuOutcome.Error =
        SfuOutcome.Error(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, message)

    private fun forbidden(message: String): SfuOutcome.Error =
        SfuOutcome.Error(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, message)

    public companion object {
        /** Online participant caps locked by OD-2 (matching `FlashGroupCallLimits`: 8 video / 12 voice). */
        public const val MAX_VIDEO_PARTICIPANTS: Int = 8
        public const val MAX_VOICE_PARTICIPANTS: Int = 12

        /** Retention period after the last member leaves a call (INTERNET-CALLS-CLOUDFLARE-PLAN §6.2). */
        public const val EXPIRY_AFTER_END_MS: Long = 10L * 60L * 1000L

        private const val MAX_GENERATION: Int = 10_000
        private const val MAX_SUBSCRIBE_BATCH: Int = 32
        private const val MAX_MID_LEN: Int = 32
        private val ALLOWED_KINDS = setOf("audio", "video")
        private val SAFE_ID = Regex("^[A-Za-z0-9_.:-]{1,128}$")
        private val SAFE_MID = Regex("^[A-Za-z0-9_-]{1,32}$")
        private val log = LoggerFactory.getLogger(CallSfuService::class.java)

        internal fun short8(id: String): String =
            id.filter { it.isLetterOrDigit() }.take(8).ifEmpty { "x" }

        /** Server-assigned SFU track name: `<callId8>-<deviceId8>-<kind>-<gen>` (plan §6.2). */
        public fun buildTrackName(callId: String, deviceId: String, kind: String, generation: Int): String =
            "${short8(callId)}-${short8(deviceId)}-$kind-$generation"
    }
}
