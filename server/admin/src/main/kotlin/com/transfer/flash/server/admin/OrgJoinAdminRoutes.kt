package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.HubRoles
import com.transfer.flash.core.hubprotocol.rest.OrgJoinStatus
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.orgjoin.OrgJoinDecision
import com.transfer.flash.server.orgjoin.OrgJoinRequestView
import com.transfer.flash.server.orgjoin.OrgJoinRequests
import com.transfer.flash.server.storage.scalarLong
import com.transfer.flash.server.text.OneLineText
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable

/** One join request in the console (MASTER-MULTITENANT-PLAN §9.3). The list shows the first 8 characters of [deviceId]. */
@Serializable
data class OrgJoinRequestDto(
    val id: String,
    val deviceId: String,
    val displayName: String,
    val note: String,
    val status: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val decidedAtMs: Long? = null,
    val decidedBy: String? = null,
    val departmentId: String? = null,
    val rejectReason: String? = null,
)

@Serializable
data class OrgJoinRequestPageDto(val items: List<OrgJoinRequestDto>, val nextCursor: String? = null)

/**
 * [role] is `member` (the default) or `dept_admin`, a department head of [departmentId]: the device enrols with that role, so
 * it manages its department's people in the app. A department head needs a department.
 */
@Serializable
data class OrgJoinAcceptBody(val departmentId: String? = null, val role: String? = null)

@Serializable
data class OrgJoinRejectBody(val reason: String? = null)

@Serializable
data class OrgJoinBulkRejectDto(val rejected: Int)

internal const val MSG_JOIN_NOT_WAITING = "This request is no longer waiting."
internal const val MSG_REASON_TOO_LONG = "The reason is longer than ${OrgJoinStatus.MAX_NOTE_CHARS} characters."
internal const val MSG_DEPARTMENT_GONE = "That department no longer exists."
internal const val MSG_HEAD_NEEDS_DEPARTMENT = "Choose a department for a department head."

/**
 * `GET /org-join-requests`, `POST /org-join-requests/{id}/accept` and `.../reject` (§9.3): an organisation administrator
 * answers the devices that asked to join. Organisation scope only (a department head gets 403). A hub its master does not
 * run, or one that cannot enrol yet, answers 404. Accepting needs no step-up, like creating a member invite: the invite it
 * mints is one-use, member-only and bound to the key that asked.
 */
internal fun Route.orgJoinAdminRoutes(d: AdminApiDeps) {
    route("/org-join-requests") {
        get {
            val (_, requests) = call.joinRequestsAdmin(d) ?: return@get
            val q = call.request.queryParameters
            val status = q["status"] ?: OrgJoinStatus.PENDING
            if (status !in OrgJoinStatus.ALL) return@get call.badRequest()
            val limit = q["limit"].toIntOr(DEFAULT_PAGE, 1..OrgJoinRequests.MAX_PAGE)
            val page = requests.list(status, q["cursor"]?.ifBlank { null }, limit, d.clock()) ?: return@get call.badRequest()
            call.respondJson(OrgJoinRequestPageDto(page.items.map { it.dto() }, page.nextCursor))
        }

        post("/{id}/accept") {
            val (session, requests) = call.joinRequestsAdmin(d) ?: return@post
            val b = call.body<OrgJoinAcceptBody>() ?: return@post
            val department = b.departmentId?.trim()?.ifEmpty { null }
            val role = b.role?.trim()?.ifEmpty { null } ?: HubRoles.MEMBER
            if (role !in OrgJoinRequests.ACCEPT_ROLES) return@post call.badRequest()
            if (role == HubRoles.DEPT_ADMIN && department == null) {
                return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_HEAD_NEEDS_DEPARTMENT)
            }
            if (department != null && d.directory.getDepartment(department) == null) {
                return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_DEPARTMENT_GONE)
            }
            val id = call.parameters["id"].orEmpty()
            call.guarded {
                val decision = requests.accept(id, department, session.username, d.clock(), role) { conn, deptId ->
                    conn.scalarLong("SELECT COUNT(*) FROM dir_departments WHERE id = ?", deptId) > 0
                }
                call.answer(decision) {
                    d.audit.log(session.username, "orgjoin.accept", "request=${id.take(8)} department=${department.orEmpty()} role=$role")
                }
            }
        }

        post("/reject-all") {
            val (session, requests) = call.joinRequestsAdmin(d) ?: return@post
            val b = call.body<OrgJoinRejectBody>() ?: return@post
            val reason = OneLineText.clean(b.reason.orEmpty(), OrgJoinStatus.MAX_NOTE_CHARS)
                ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_REASON_TOO_LONG)
            val rejected = requests.rejectAllPending(reason, session.username, d.clock())
            d.audit.log(session.username, "orgjoin.reject_all", "count=$rejected reasonLength=${reason.codePointCount(0, reason.length)}")
            call.respondJson(OrgJoinBulkRejectDto(rejected))
        }

        post("/{id}/reject") {
            val (session, requests) = call.joinRequestsAdmin(d) ?: return@post
            val b = call.body<OrgJoinRejectBody>() ?: return@post
            val reason = OneLineText.clean(b.reason.orEmpty(), OrgJoinStatus.MAX_NOTE_CHARS)
                ?: return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_REASON_TOO_LONG)
            val id = call.parameters["id"].orEmpty()
            call.answer(requests.reject(id, reason, session.username, d.clock())) {
                d.audit.log(session.username, "orgjoin.reject", "request=${id.take(8)} reasonLength=${reason.codePointCount(0, reason.length)}")
            }
        }
    }
}

/** The organisation administrator's session and the hub's join requests; null after answering 401, 403 or 404. */
private suspend fun ApplicationCall.joinRequestsAdmin(d: AdminApiDeps): Pair<AdminSession, OrgJoinRequests>? {
    val session = orgAdminInMasterMode(d) ?: return null
    val requests = d.orgJoin ?: run {
        notFound()
        return null
    }
    return session to requests
}

/** Answers a decision; [audit] runs only when it took effect. */
private suspend fun ApplicationCall.answer(decision: OrgJoinDecision, audit: () -> Unit) {
    when (decision) {
        is OrgJoinDecision.Done -> {
            audit()
            respondJson(decision.request.dto())
        }
        OrgJoinDecision.NotFound -> notFound()
        OrgJoinDecision.NotPending -> respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MSG_JOIN_NOT_WAITING)
        OrgJoinDecision.DepartmentNotFound -> respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_DEPARTMENT_GONE)
    }
}

private fun OrgJoinRequestView.dto() = OrgJoinRequestDto(
    requestId, deviceId, displayName, note, status, createdAtMs, expiresAtMs, decidedAtMs, decidedBy, departmentId, rejectReason,
)

private const val DEFAULT_PAGE = 50
