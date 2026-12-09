package com.transfer.flash.server.admin

import com.transfer.flash.server.orgjoin.OrgJoinRequests
import com.transfer.flash.server.tenancy.MasterHooks
import com.transfer.flash.server.http.CsrfGuard
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.certs.DelegationCert
import com.transfer.flash.core.hubprotocol.certs.HubRoles
import com.transfer.flash.core.hubprotocol.certs.RevocationList
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.auth.BearerTokenStore
import com.transfer.flash.server.auth.DelegationLoad
import com.transfer.flash.server.auth.DelegationManager
import com.transfer.flash.server.auth.DelegationStatus
import com.transfer.flash.server.auth.EnrollmentService
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.auth.InviteScope
import com.transfer.flash.server.auth.SqliteRevocationService
import com.transfer.flash.server.http.QrCodeGenerator
import com.transfer.flash.server.http.receiveBoundedText
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.config.ConsoleProfile
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.directory.DirectoryActor
import com.transfer.flash.server.directory.DirectoryConflictException
import com.transfer.flash.server.directory.OrganizationDirectory
import com.transfer.flash.server.identity.BeginReplacementOutcome
import com.transfer.flash.server.identity.DeviceNameService
import com.transfer.flash.server.identity.DeviceRecord
import com.transfer.flash.server.identity.DeviceReplacementRecord
import com.transfer.flash.server.identity.DeviceStatus
import com.transfer.flash.server.identity.IdentityStore
import com.transfer.flash.server.identity.InviteRecord
import com.transfer.flash.server.identity.InviteState
import com.transfer.flash.server.identity.NameChangeOutcome
import com.transfer.flash.server.identity.NameChangeSource
import com.transfer.flash.server.observability.MailboxStats
import com.transfer.flash.server.observability.RelayMetrics
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Everything the console API needs. Constructed once by the hub wiring; tests build it from in-memory parts.
 *
 * [revocations] and [enrollment] may be null on a hub that is still awaiting its delegation: the routes then answer
 * with a fixed "not available yet" sentence instead of failing.
 */
class AdminApiDeps(
    val web: AdminWeb,
    val admins: AdminAuthService,
    val audit: AuditLogger,
    val directory: OrganizationDirectory,
    val identities: IdentityStore,
    val stepUp: StepUpAuth,
    val config: ServerConfig,
    val enrollment: EnrollmentService? = null,
    val revocations: SqliteRevocationService? = null,
    val bearerTokens: BearerTokenStore? = null,
    val delegations: DelegationManager? = null,
    val mailboxStats: MailboxStats = MailboxStats.Empty,
    val limits: HubRateLimits = HubRateLimits(),
    val clock: () -> Long = System::currentTimeMillis,
    /** Extra work after a device is revoked (the relay already kicks through `RevocationService.onRevoked`). */
    val onDeviceRevoked: (String) -> Unit = {},
    /** Relay counters for `GET /metrics`; null on a hub without them (the page then shows what it has). */
    val metrics: RelayMetrics? = null,
    /** The hub's own public key (base64 SPKI) so the console can print the `keytool issue-delegation` command while awaiting delegation. */
    val hubPublicKey: String = "",
    val startedAtMs: Long = System.currentTimeMillis(),
    val announcements: com.transfer.flash.server.announcements.AnnouncementStore? = null,
    /** The sealed file store (ADR-215); null on a hub built without one (tests that do not need it). */
    val files: com.transfer.flash.server.files.FileStore? = null,
    val router: com.transfer.flash.server.relay.RelayFrameRouter? = null,
    val groupJoinLinks: com.transfer.flash.server.directory.HubGroupJoinLinks? = null,
    val deviceNames: DeviceNameService = DeviceNameService(identities, directory, audit),
    /** The master that runs this hub (M4 listing routes), or [MasterHooks.None] for a standalone hub. */
    val masterHooks: MasterHooks = MasterHooks.None,
    /** Join requests (M5, §9.3); null on a hub that cannot enrol yet. Its routes also need [masterHooks] to name an organisation. */
    val orgJoin: OrgJoinRequests? = null,
    /** SIMPLE accounts and their one-time links (§10.2), linking to this hub's console as a browser opens it. */
    val accounts: ConsoleAccounts = ConsoleAccounts(admins, ConsoleAccounts.consoleUrl(config), clock),
)

internal const val ERR_STEP_UP = "ERR_STEP_UP"
internal const val ERR_CSRF = CsrfGuard.ERR_CODE
internal const val MSG_STEP_UP = "Confirm this action on your admin device first."
internal const val MSG_CSRF = CsrfGuard.MESSAGE
internal const val MSG_NOT_AVAILABLE = "This is not available until the hub has its delegation."
internal const val MSG_BAD_REQUEST = "The request is not valid."
internal const val MSG_NOT_FOUND = "Not found."
internal const val MSG_CONFLICT = "That conflicts with the current state."
internal const val MSG_FORBIDDEN = "You are not allowed to do that."

private val DAY_MS = 24L * 60 * 60 * 1000

/**
 * The administration JSON API, `/admin/api/v1/...`. Every route except setup status/begin/complete and login needs a
 * valid session cookie; every state-changing route also needs the session's `X-CSRF-Token` and a same-origin
 * `Origin` / `Sec-Fetch-Site` (SEC-13); the dangerous ones also need a step-up proof (`X-Step-Up`, SEC-12).
 */
fun Route.adminApiRoutes(d: AdminApiDeps) {
    route("/admin/api/v1") {
        authRoutes(d)
        overviewRoutes(d)
        deviceRoutes(d)
        inviteRoutes(d)
        revocationRoutes(d)
        delegationRoutes(d)
        settingsRoutes(d)
        orgListingRoutes(d)
        orgLogoRoutes(d)
        orgJoinAdminRoutes(d)
        stepUpRoutes(d)
        metricsRoutes(d)
        adminDirectoryRoutes(d)
        adminAccountRoutes(d)
        simpleAccountRoutes(d)
        simpleLinkRoutes(d)
        auditRoutes(d)
        announcementAdminRoutes(d)
        fileAdminRoutes(d)
    }
}

// ---------------------------------------------------------------------------------------------------------- guard

/** Result of the common admission checks. */
internal suspend fun ApplicationCall.adminSession(d: AdminApiDeps, requireSession: Boolean = true): AdminSession? {
    if (!d.web.listenerAllowed(this)) {
        respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, MSG_NOT_FOUND)
        return null
    }
    val session = if (requireSession) d.web.session(this) else null
    if (requireSession && session == null) {
        respondError(HttpStatusCode.Unauthorized, HubErrorCodes.ERR_AUTH, "Sign in to continue.")
        return null
    }
    val verdict = d.web.csrfVerdict(this, session, requireToken = requireSession)
    if (verdict != CsrfGuard.Verdict.OK) {
        respondError(HttpStatusCode.Forbidden, ERR_CSRF, MSG_CSRF)
        return null
    }
    if (session != null && !d.limits.principal.tryAcquire("admin:${session.username}")) {
        response.header("Retry-After", "5")
        respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many requests. Try again later.")
        return null
    }
    return session
}

/**
 * Admission for the routes that run BEFORE a session exists (setup, login): the listener policy and the Origin /
 * Fetch-Metadata check (a cross-site page must not be able to post a login or a setup). Responds and returns false when
 * refused.
 */
internal suspend fun ApplicationCall.preAuth(d: AdminApiDeps): Boolean {
    if (!d.web.listenerAllowed(this)) {
        notFound()
        return false
    }
    if (d.web.csrfVerdict(this, null, requireToken = false) != CsrfGuard.Verdict.OK) {
        respondError(HttpStatusCode.Forbidden, ERR_CSRF, MSG_CSRF)
        return false
    }
    return true
}

/** True on a hub that serves the SIMPLE console (MASTER-MULTITENANT-PLAN §10.1). */
internal val AdminApiDeps.simple: Boolean get() = config.consoleProfile == ConsoleProfile.SIMPLE

/** A FULL-only route on a SIMPLE hub answers 404 like an unknown route (§10.1a). Responds and returns false there. */
internal suspend fun ApplicationCall.fullOnly(d: AdminApiDeps): Boolean {
    if (!d.simple) return true
    notFound()
    return false
}

/** A SIMPLE-only route on a FULL hub answers 404 (§10.1a). Responds and returns false there. */
internal suspend fun ApplicationCall.simpleOnly(d: AdminApiDeps): Boolean {
    if (d.simple) return true
    notFound()
    return false
}

/**
 * Verifies the step-up header for [action] on [target]; responds 403 [ERR_STEP_UP] and returns false when missing. On a SIMPLE
 * hub there is no step-up (D-13): a valid session and its CSRF token are enough, and the route audits the action itself.
 */
internal suspend fun ApplicationCall.stepUpOk(d: AdminApiDeps, session: AdminSession, action: String, target: String): Boolean {
    if (d.simple) return true
    val id = request.headers["X-Step-Up"]
    if (id.isNullOrBlank() || !d.stepUp.authorize(id, session.username, action, target, session.sessionId)) {
        d.audit.logUnauthenticated(session.username, "stepup.refused", "action=$action target=$target")
        respondError(HttpStatusCode.Forbidden, ERR_STEP_UP, MSG_STEP_UP)
        return false
    }
    d.audit.log(session.username, "stepup.accepted", "action=$action target=$target")
    return true
}

internal suspend inline fun <reified T> ApplicationCall.body(): T? {
    val text = receiveBoundedText() ?: return null
    val value = HubRestCodec.decodeOrNull<T>(text)
    if (value == null) respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_BAD_REQUEST)
    return value
}

internal suspend fun ApplicationCall.badRequest() =
    respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_BAD_REQUEST)

internal suspend fun ApplicationCall.notFound() =
    respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, MSG_NOT_FOUND)

internal suspend fun ApplicationCall.notAvailable() =
    respondError(HttpStatusCode.ServiceUnavailable, HubErrorCodes.ERR_INTERNAL, MSG_NOT_AVAILABLE)

/** Maps the directory's and the services' failures to fixed sentences (SEC-16: never exception text). */
internal suspend fun ApplicationCall.guarded(block: suspend () -> Unit) {
    try {
        block()
    } catch (_: com.transfer.flash.server.directory.DirectoryNotFoundException) {
        notFound()
    } catch (_: com.transfer.flash.server.directory.DirectoryConflictException) {
        respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MSG_CONFLICT)
    } catch (_: SecurityException) {
        respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, MSG_FORBIDDEN)
    } catch (_: IllegalStateException) {
        respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MSG_CONFLICT)
    } catch (_: IllegalArgumentException) {
        badRequest()
    }
}

internal fun String?.toIntOr(default: Int, range: IntRange): Int = (this?.toIntOrNull() ?: default).coerceIn(range)

// ---------------------------------------------------------------------------------------------------------- auth

private fun Route.authRoutes(d: AdminApiDeps) {
    get("/setup/status") {
        if (!d.web.listenerAllowed(call)) return@get call.notFound()
        if (!call.fullOnly(d)) return@get
        // REV-07: nothing but "can the setup still be done" before sign-in. Whether administrators exist and the delegation state
        // are not for an anonymous caller (hasAdmins stays in the DTO, always false, for older consoles).
        call.respondJson(SetupStatusDto(setupOpen = d.admins.isSetupOpen(), hasAdmins = false))
    }

    post("/setup/begin") {
        if (!call.preAuth(d)) return@post
        if (!call.fullOnly(d)) return@post
        if (!d.limits.adminLogin.tryAcquire(d.web.clientKey(call))) return@post call.tooMany()
        if (!d.admins.isSetupOpen()) return@post respondConflict(call)
        val b = call.body<SetupBeginBody>() ?: return@post
        try {
            val begin = d.admins.beginSetup(b.token)
            call.respondJson(SetupBeginDto(begin.setupId, begin.totpSecret, begin.otpAuthUri, QrCodeGenerator.generateSvg(begin.otpAuthUri)))
        } catch (_: SecurityException) {
            d.audit.logUnauthenticated("setup", "admin.setup.refused", "invalid or locked setup token (begin) from ${d.web.clientIp(call)}")
            call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "The setup token is not valid, or setup is locked for a while.")
        } catch (_: IllegalStateException) {
            call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Setup is busy or already complete. Try again in a few minutes.")
        }
    }

    post("/setup/complete") {
        if (!call.preAuth(d)) return@post
        if (!call.fullOnly(d)) return@post
        if (!d.limits.adminLogin.tryAcquire(d.web.clientKey(call))) return@post call.tooMany()
        val b = call.body<SetupCompleteBody>() ?: return@post
        // The proof of the browser key is checked BEFORE the one-shot setup token is consumed: a bad key must not burn the setup.
        val key = b.consoleKey
        if (key != null && !validConsoleKeyProof(b.username.trim(), key)) return@post call.badRequest()
        try {
            val admin = d.admins.completeSetup(b.setupId, b.token, b.username, b.password, b.confirmCode)
            val codes = d.admins.generateRecoveryCodes(admin.username)
            val keyId = key?.let { d.admins.registerConsoleKey(admin.username, it.publicKey, it.label) }
            d.audit.log(admin.username, "admin.setup", "first administrator created through setup from ${d.web.clientIp(call)}")
            if (keyId != null) d.audit.log(admin.username, "admin.consolekey.enrol", "key=$keyId (during setup)")
            call.respondJson(SetupCompleteDto(admin.username, codes), HttpStatusCode.Created)
        } catch (_: SecurityException) {
            d.audit.logUnauthenticated("setup", "admin.setup.refused", "invalid or locked setup token from ${d.web.clientIp(call)}")
            call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "The setup token is not valid, or setup is locked for a while.")
        } catch (_: IllegalStateException) {
            call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Setup is already complete or has expired. Start again.")
        } catch (_: IllegalArgumentException) {
            call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Check the username, the password (10 characters or more) and the 6-digit code.")
        }
    }

    post("/login") {
        if (!call.preAuth(d)) return@post
        val ip = d.web.clientIp(call)
        val ipKey = d.web.clientKey(call)
        if (!d.limits.adminLogin.tryAcquire(ipKey)) return@post call.tooMany()
        if (d.simple) return@post call.simpleLogin(d, ip, ipKey)
        val b = call.body<LoginBody>() ?: return@post
        when (val r = d.admins.authenticate(b.username, b.password, b.code, ipKey)) {
            is AuthResult.Success -> {
                d.web.setSessionCookie(call, r.session)
                d.audit.log(r.session.username, "admin.login", "from $ip")
                if (r.recoveryCodeUsed) d.audit.log(r.session.username, "admin.login.recovery", "a recovery code was used; ${d.admins.recoveryCodesRemaining(r.session.username)} left")
                call.respondJson(
                    LoginDto(r.session.username, r.session.role, r.session.csrfToken, r.session.expiresAtMs, r.recoveryCodeUsed, d.admins.recoveryCodesRemaining(r.session.username)),
                )
            }
            is AuthResult.Locked -> {
                d.audit.logUnauthenticated(b.username.take(64), "admin.login.locked", "locked for ${r.remainingSeconds}s from $ip")
                call.response.header("Retry-After", r.remainingSeconds.coerceAtLeast(1).toString())
                call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many failed attempts. Try again later.")
            }
            is AuthResult.InvalidCredentials -> {
                d.audit.logUnauthenticated(b.username.take(64), "admin.login.failed", "from $ip")
                call.respondError(HttpStatusCode.Unauthorized, HubErrorCodes.ERR_AUTH, "The username, password or code is not right.")
            }
            is AuthResult.SetupRequired -> call.respondError(HttpStatusCode.Conflict, "ERR_SETUP_REQUIRED", "Finish the first-run setup first.")
            // Only SIMPLE sign-in asks for a code separately; a FULL hub never answers these.
            is AuthResult.CodeRequired, is AuthResult.CodeWrong -> {
                d.audit.logUnauthenticated(b.username.take(64), "admin.login.failed", "from $ip")
                call.respondError(HttpStatusCode.Unauthorized, HubErrorCodes.ERR_AUTH, "The username, password or code is not right.")
            }
        }
    }

    post("/logout") {
        val session = call.adminSession(d) ?: return@post
        d.admins.invalidateSession(session.token)
        d.web.clearSessionCookie(call)
        d.audit.log(session.username, "admin.logout", "")
        call.respondJson(OkDto())
    }

    get("/session") {
        val session = call.adminSession(d) ?: return@get
        val admin = d.admins.getAdmin(session.username)
        val scope = d.scopeOf(session)
        call.respondJson(
            SessionDto(
                session.username, session.role, session.csrfToken, session.expiresAtMs, d.stepUp.hasUsableDevice(session.username),
                admin?.enrolledDeviceId, session.sessionId, d.clock(), admin?.approverDeviceId,
                admin?.displayName.orEmpty(),
                when (scope) {
                    ConsoleScope.Org -> emptyList()
                    is ConsoleScope.Departments -> scope.ids.sorted().map { id -> DepartmentRefDto(id, d.directory.getDepartment(id)?.name.orEmpty()) }
                },
                email = admin?.email,
                totpEnabled = admin?.totpEnabled ?: true,
            ),
        )
    }
}

/** True when [key] is a P-256 public key and [ConsoleKeys.proofMessage] for [username] is signed by it. */
internal fun validConsoleKeyProof(username: String, key: ConsoleKeyProof): Boolean =
    ConsoleKeys.isValidKey(key.publicKey) &&
        ConsoleKeys.verifyBase64(key.publicKey, ConsoleKeys.proofMessage(username, key.publicKey), key.proof)

internal suspend fun ApplicationCall.tooMany() {
    response.header("Retry-After", "30")
    respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, "Too many requests. Try again later.")
}

private suspend fun respondConflict(call: ApplicationCall) =
    call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "Setup is already complete.")

// ---------------------------------------------------------------------------------------------------------- overview

private fun delegationStatusName(d: AdminApiDeps): String =
    d.delegations?.status?.name ?: if (d.enrollment != null) DelegationStatus.ACTIVE.name else DelegationStatus.AWAITING.name

internal fun delegationDto(d: AdminApiDeps): DelegationDto {
    val now = d.clock()
    val manager = d.delegations
    val cert: DelegationCert? = manager?.current ?: d.enrollment?.delegationCert
    val status = delegationStatusName(d)
    val days = manager?.daysLeft() ?: cert?.let { Math.floorDiv(it.validTo - now, DAY_MS) }
    val warning = when {
        days == null -> null
        days < 0 -> "The delegation expired ${-days} day(s) ago. Enrolment and renewal are refused."
        days < 3 -> "The delegation expires in $days day(s)."
        days < 14 -> "The delegation expires in $days day(s)."
        else -> null
    }
    return DelegationDto(
        status = status,
        serial = cert?.serial,
        validFrom = cert?.validFrom,
        validTo = cert?.validTo,
        daysLeft = days,
        maxDevices = cert?.maxDevices,
        scopes = cert?.scopes?.sorted().orEmpty(),
        rootFingerprint = cert?.let { DelegationManager.rootFingerprint(it) },
        delegatePublicKey = cert?.delegatePublicKey,
        error = manager?.lastError,
        warning = warning,
        hubPublicKey = d.hubPublicKey.ifBlank { null },
    )
}

private fun Route.overviewRoutes(d: AdminApiDeps) {
    get("/overview") {
        val session = call.adminSession(d) ?: return@get
        val scope = d.scopeOf(session)
        val now = d.clock()
        val invites = d.identities.countInvitesByState(now, (scope as? ConsoleScope.Departments)?.ids)
        val groups = d.directory.listGroups().filter { g ->
            when (scope) {
                ConsoleScope.Org -> true
                is ConsoleScope.Departments -> g.departmentId.isNotBlank() && g.departmentId in scope.ids
            }
        }
        val rev = d.revocations?.status()
        val head = d.audit.head()
        val scopedDepartments = when (scope) {
            ConsoleScope.Org -> d.directory.listDepartments().size
            is ConsoleScope.Departments -> scope.ids.size
        }
        // Counted without a row cap (review F5): the department filter runs in SQL, not over the first 500 rows.
        val activeIdsInScope: List<String> = when (scope) {
            ConsoleScope.Org -> d.identities.activeDeviceIds()
            is ConsoleScope.Departments -> scope.ids.flatMap { d.identities.activeDeviceIds(it) }.distinct()
        }
        call.respondJson(
            OverviewDto(
                hubName = d.config.hubName,
                serverId = d.enrollment?.serverId.orEmpty(),
                devicesByStatus = if (scope is ConsoleScope.Org) d.identities.countByStatus().mapKeys { it.key.name } else mapOf(DeviceStatus.ACTIVE.name to activeIdsInScope.size.toLong()),
                onlineDevices = activeIdsInScope.count { d.directory.isOnline(it) },
                invites = InviteCountsDto(
                    invites[InviteState.PENDING] ?: 0, invites[InviteState.USED] ?: 0,
                    invites[InviteState.EXPIRED] ?: 0, invites[InviteState.REVOKED] ?: 0,
                ),
                departments = scopedDepartments,
                groups = groups.size,
                pendingJoinRequests = groups.sumOf { d.directory.pendingCount(it.id) },
                queueDepth = if (scope is ConsoleScope.Org) d.mailboxStats.queuedCount() else 0L,
                queueBytes = if (scope is ConsoleScope.Org) d.mailboxStats.queuedBytes() else 0L,
                delegation = delegationDto(d),
                revocations = if (scope is ConsoleScope.Org) rev?.let { RevocationStatusDto(it.listVersion, it.revokedSerials, it.revokedDeviceIds, it.unpublishedChanges, it.canSign, it.revokedDelegations.sorted()) } else null,
                audit = if (scope is ConsoleScope.Org) AuditHeadDto(head?.first, head?.second, d.audit.size()) else AuditHeadDto(),
                deviceQuota = if (scope is ConsoleScope.Org) d.config.deviceQuota else 0,
                serverVersion = com.transfer.flash.server.config.ServerVersion.value,
                waitingToJoin = if (scope is ConsoleScope.Org && d.masterHooks.orgId != null) d.orgJoin?.pendingCount(d.clock()) ?: 0 else 0,
            ),
        )
    }
}

// ---------------------------------------------------------------------------------------------------------- devices

internal fun DeviceRecord.toDto(online: Boolean, replacement: DeviceReplacementRecord? = null) = DeviceDto(
    deviceId, name, department, role, status.name, serial, enrolledAt, certExpiry, lastSeenAt, online, subjectPublicKey, inviteId,
    replacementState = replacement?.state?.name,
    replacementInviteId = replacement?.inviteId,
    nameLocked = nameLockedByAdmin,
)

private fun Route.deviceRoutes(d: AdminApiDeps) {
    val replaceLocks = Array(64) { Mutex() }
    route("/devices") {
        get {
            val session = call.adminSession(d) ?: return@get
            val scope = d.scopeOf(session)
            val q = call.request.queryParameters
            val status = q["status"]?.let { s -> DeviceStatus.entries.firstOrNull { it.name.equals(s, true) } ?: return@get call.badRequest() }
            // A list endpoint filters; it never returns forbidden for a partly allowed list.
            val askedDept = q["department"]
            if (askedDept != null && scope !is ConsoleScope.Org && !scope.allows(askedDept)) {
                return@get call.respondJson(emptyList<DeviceDto>())
            }
            val list = d.identities.listDevices(
                status = status,
                department = askedDept,
                search = q["search"],
                limit = q["limit"].toIntOr(100, 1..500),
                offset = q["offset"].toIntOr(0, 0..1_000_000),
                allowedDepartments = (scope as? ConsoleScope.Departments)?.ids,
            )
            val replacements = d.identities.listDeviceReplacements(list.map { it.deviceId })
            call.respondJson(list.map { it.toDto(d.directory.isOnline(it.deviceId), replacements[it.deviceId]) })
        }

        get("/{id}") {
            val session = call.adminSession(d) ?: return@get
            val scope = d.scopeOf(session)
            val device = d.identities.device(call.parameters["id"].orEmpty())
            // Cross-scope object ids answer exactly like a non-existent id (no existence leak).
            if (device == null || (scope !is ConsoleScope.Org && !scope.allows(device.department))) return@get call.notFound()
            call.respondJson(device.toDto(d.directory.isOnline(device.deviceId), d.identities.getDeviceReplacement(device.deviceId)))
        }

        put("/{id}") {
            val session = call.adminSession(d) ?: return@put
            val scope = d.scopeOf(session)
            val id = call.parameters["id"].orEmpty()
            val b = call.body<DeviceUpdateBody>() ?: return@put
            call.guarded {
                val device = d.identities.device(id) ?: return@guarded call.notFound()
                if (scope !is ConsoleScope.Org && !scope.allows(device.department)) return@guarded call.notFound()
                val target = b.department?.trim()?.ifEmpty { null }
                if (b.moveToDepartment) {
                    // Cross-department moves are org-admin work; a head may only rename.
                    if (scope !is ConsoleScope.Org) {
                        return@guarded call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "Only an organisation administrator can move a device.")
                    }
                    if (target != null && d.directory.getDepartment(target) == null) throw com.transfer.flash.server.directory.DirectoryNotFoundException("department")
                    if (!call.stepUpOk(d, session, StepUpActions.MOVE_DEVICE, id)) return@guarded
                }
                val changes = ArrayList<String>()
                if (b.name != null) {
                    when (d.deviceNames.setName(id, b.name, actor = session.username, source = NameChangeSource.ADMIN)) {
                        is NameChangeOutcome.Changed -> changes += "name"
                        is NameChangeOutcome.Unchanged -> Unit
                        is NameChangeOutcome.InvalidName ->
                            return@guarded call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Device name cannot be blank.")
                        is NameChangeOutcome.NotActive ->
                            return@guarded call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "Only active devices can be renamed.")
                        is NameChangeOutcome.Locked ->
                            return@guarded call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MSG_CONFLICT)
                    }
                }
                if (b.moveToDepartment) {
                    val previous = d.directory.getDepartmentMember(id)?.departmentId
                    val registryBefore = device.department.orEmpty()
                    val targetDepartment = target.orEmpty()
                    d.identities.setDepartment(id, target)
                    d.directory.getDepartmentMember(id)?.let { d.directory.registerMember(it.copy(departmentId = targetDepartment)) }
                    changes += "department=$targetDepartment"
                    // The principal now comes from the registry (DEV-01): drop old department scope and, when
                    // the registry department changed, revoke cached bearers and kick the live relay session.
                    com.transfer.flash.server.auth.cleanupDepartmentTransition(
                        deviceId = id,
                        previousDepartment = previous,
                        newDepartment = targetDepartment,
                        directory = d.directory,
                        bearerTokens = d.bearerTokens,
                        router = d.router,
                        kickReason = "department_changed",
                        revokeSession = registryBefore != targetDepartment,
                    )
                }
                if (changes.isNotEmpty()) {
                    d.audit.log(session.username, "device.update", "device=${device.deviceId} ${changes.joinToString(" ")}")
                }
                call.respondJson(d.identities.device(id)!!.toDto(d.directory.isOnline(id)))
            }
        }

        post("/{id}/unlock-name") {
            val session = call.adminSession(d) ?: return@post
            val scope = d.scopeOf(session)
            val id = call.parameters["id"].orEmpty()
            val device = d.identities.device(id) ?: return@post call.notFound()
            if (scope !is ConsoleScope.Org && !scope.allows(device.department)) return@post call.notFound()
            d.deviceNames.unlockName(id, session.username)
            call.respondJson(d.identities.device(id)!!.toDto(d.directory.isOnline(id), d.identities.getDeviceReplacement(id)))
        }

        post("/{id}/revoke") {
            val session = call.adminSession(d) ?: return@post
            if (!call.requireOrg(d.scopeOf(session))) return@post
            val id = call.parameters["id"].orEmpty()
            val b = call.body<RevokeBody>() ?: return@post
            val revocations = d.revocations ?: return@post call.notAvailable()
            if (d.identities.device(id) == null) return@post call.notFound()
            if (!call.stepUpOk(d, session, StepUpActions.REVOKE_DEVICE, id)) return@post
            val result = revocations.revokeDevice(id, b.reason.take(200), session.username)
            d.bearerTokens?.revokeDevice(id)
            d.directory.removeDevice(id)
            d.onDeviceRevoked(id)
            d.audit.log(session.username, "device.revoke", "device=$id changed=${result.changed} published=${result.publishedVersion} reason=${b.reason.take(200)}")
            call.respondJson(d.identities.device(id)!!.toDto(false))
        }

        post("/{id}/unrevoke") {
            val session = call.adminSession(d) ?: return@post
            if (!call.requireOrg(d.scopeOf(session))) return@post
            val id = call.parameters["id"].orEmpty()
            val revocations = d.revocations ?: return@post call.notAvailable()
            if (d.identities.device(id) == null) return@post call.notFound()
            if (!call.stepUpOk(d, session, StepUpActions.UNREVOKE_DEVICE, id)) return@post
            val result = revocations.unrevokeDevice(id, session.username)
            d.audit.log(session.username, "device.unrevoke", "device=$id changed=${result.changed} published=${result.publishedVersion}")
            call.respondJson(d.identities.device(id)!!.toDto(false))
        }

        post("/{id}/replace") {
            val session = call.adminSession(d) ?: return@post
            val scope = d.scopeOf(session)
            val id = call.parameters["id"].orEmpty()
            val b = call.body<DeviceReplaceBody>() ?: return@post
            val revocations = d.revocations ?: return@post call.notAvailable()
            val enrollment = d.enrollment ?: return@post call.notAvailable()
            val oldDevice = d.identities.device(id) ?: return@post call.notFound()

            if (scope !is ConsoleScope.Org && !scope.allows(oldDevice.department)) return@post call.notFound()

            val targetDept = (b.department ?: oldDevice.department)?.trim()?.ifEmpty { null }
            val isOldAdmin = oldDevice.role == HubRoles.ADMIN
            val targetRole = b.role ?: if (isOldAdmin && scope is ConsoleScope.Org) HubRoles.ADMIN else if (isOldAdmin) HubRoles.MEMBER else oldDevice.role
            if (!HubRoles.isValid(targetRole)) {
                return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Unknown role.")
            }
            if (scope !is ConsoleScope.Org) {
                if (targetDept.isNullOrBlank()) {
                    return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Choose a department for this replacement.")
                }
                if (!scope.allows(targetDept)) {
                    return@post call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "A head can only replace devices in their own department.")
                }
                if (targetRole != HubRoles.MEMBER) {
                    return@post call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "A department head can only issue member replacements.")
                }
            }
            if (targetDept != null && d.directory.getDepartment(targetDept) == null) {
                return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "That department no longer exists.")
            }

            for (groupId in (b.allowedGroups + b.autoJoinGroups)) {
                val group = d.directory.getGroup(groupId)
                if (group == null || (targetDept != null && group.departmentId != targetDept && scope !is ConsoleScope.Org)) {
                    return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Invalid group for department.")
                }
            }

            val adminsList = d.admins.listAdmins()
            val isBoundApprover = adminsList.any { it.approverDeviceId == id }
            val isBoundSigner = adminsList.any { it.enrolledDeviceId == id }
            val isBoundLinked = adminsList.any { it.linkedDeviceId == id }

            if (isOldAdmin || targetRole == HubRoles.ADMIN || isBoundApprover || isBoundSigner || isBoundLinked) {
                if (scope !is ConsoleScope.Org) {
                    return@post call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "Only an organisation administrator can replace an administrator or approver device.")
                }
            }
            if (!call.stepUpOk(d, session, StepUpActions.REPLACE_DEVICE, id)) return@post

            val lock = replaceLocks[(id.hashCode() and 0x7fffffff) % replaceLocks.size]
            lock.withLock {
                call.guarded {
                    val now = d.clock()
                    val ttl = (b.ttlMinutes ?: (d.admins.getSetting(SETTING_TTL)?.toLongOrNull() ?: DEFAULT_TTL_MINUTES))
                        .also { require(it in 5..MAX_TTL_MINUTES) }
                    val reason = b.reason.take(200)
                    val inviteNote = "replacement:$id ${b.note.orEmpty()}".trim().take(128)
                    val inviteScope = InviteScope(
                        department = targetDept,
                        allowedGroups = b.allowedGroups.toSet(),
                        role = targetRole,
                        expiry = now + ttl * 60_000L,
                        maxUses = 1,
                        autoJoinGroups = b.autoJoinGroups.toSet(),
                        note = inviteNote,
                        createdBy = session.username,
                    )
                    enrollment.validateInviteScope(d.config.externalUrl, inviteScope, now)

                    val freshDevice = d.identities.device(id) ?: return@guarded call.notFound()
                    if (enrollment.remainingQuotaAssumingRevoked(freshDevice.status == DeviceStatus.ACTIVE) <= 0) {
                        return@guarded call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_QUOTA_EXCEEDED, "Device quota exceeded.")
                    }

                    val claim = d.identities.beginDeviceReplacement(
                        oldDeviceId = id,
                        department = targetDept,
                        role = targetRole,
                        allowedGroups = inviteScope.allowedGroups,
                        autoJoinGroups = inviteScope.autoJoinGroups,
                        ttlMinutes = ttl,
                        note = b.note?.take(128),
                        reason = reason,
                        requestedBy = session.username,
                        nowMs = now,
                    )
                    val replacementId = when (claim) {
                        is BeginReplacementOutcome.Acquired -> claim.replacementId
                        is BeginReplacementOutcome.AlreadyInProgress -> return@guarded call.respondError(
                            HttpStatusCode.Conflict,
                            HubErrorCodes.ERR_CONFLICT,
                            "A replacement for this device is already in progress.",
                        )
                        is BeginReplacementOutcome.InviteAlreadyPending -> return@guarded call.respondError(
                            HttpStatusCode.Conflict,
                            HubErrorCodes.ERR_CONFLICT,
                            "Replacement invite ${claim.invite.inviteId} is already pending for this device. Revoke it before issuing a new replacement.",
                        )
                        is BeginReplacementOutcome.InviteAlreadyUsed -> return@guarded call.respondError(
                            HttpStatusCode.Conflict,
                            HubErrorCodes.ERR_CONFLICT,
                            "This device was already replaced using invite ${claim.invite.inviteId}.",
                        )
                    }

                    val createdInvite = try {
                        val created = enrollment.createInvite(d.config.externalUrl, inviteScope, now)
                        InviteCreatedDto(created.record.toDto(now), created.token, created.link, QrCodeGenerator.generateSvg(created.link))
                    } catch (t: Throwable) {
                        d.identities.failDeviceReplacement(id, replacementId, t.message ?: t.javaClass.simpleName, d.clock())
                        d.audit.log(session.username, "device.replace.failed", "oldDevice=$id replacement=$replacementId stage=invite error=${t.javaClass.simpleName}")
                        return@guarded call.respondError(
                            HttpStatusCode.ServiceUnavailable,
                            HubErrorCodes.ERR_INTERNAL,
                            "Could not issue the replacement invite. The original device was left untouched.",
                        )
                    }
                    d.identities.recordReplacementInvite(id, replacementId, createdInvite.invite.inviteId, d.clock())

                    try {
                        revocations.revokeDevice(id, reason, session.username)
                        d.bearerTokens?.revokeDevice(id)
                        d.directory.removeDevice(id)
                        d.onDeviceRevoked(id)

                        if (isBoundApprover || isBoundSigner || isBoundLinked) {
                            d.admins.listAdmins().forEach { admin ->
                                if (admin.approverDeviceId == id) d.admins.clearApprover(admin.username)
                                if (admin.enrolledDeviceId == id) d.admins.clearEnrolledDevice(admin.username)
                                if (admin.linkedDeviceId == id) d.admins.clearLinkedDevice(admin.username)
                            }
                        }
                        d.identities.completeDeviceReplacement(id, replacementId, createdInvite.invite.inviteId, d.clock())
                    } catch (t: Throwable) {
                        runCatching { d.identities.revokeInvite(createdInvite.invite.inviteId, d.clock()) }
                        d.identities.failDeviceReplacement(id, replacementId, "revocation failed: ${t.message ?: t.javaClass.simpleName}", d.clock())
                        d.audit.log(
                            session.username,
                            "device.replace.failed",
                            "oldDevice=$id replacement=$replacementId stage=revoke invite=${createdInvite.invite.inviteId} error=${t.javaClass.simpleName}",
                        )
                        return@guarded call.respondError(
                            HttpStatusCode.ServiceUnavailable,
                            HubErrorCodes.ERR_INTERNAL,
                            "Could not finish revoking the original device; the draft replacement invite was revoked.",
                        )
                    }

                    d.audit.log(
                        session.username,
                        "device.replace",
                        "oldDevice=$id replacement=$replacementId department=${targetDept.orEmpty()} role=$targetRole invite=${createdInvite.invite.inviteId} reason=$reason",
                    )

                    val updatedDevice = d.identities.device(id)!!
                    call.respondJson(
                        DeviceReplaceResultDto(
                            oldDevice = updatedDevice.toDto(false, d.identities.getDeviceReplacement(id)),
                            invite = createdInvite,
                        ),
                        HttpStatusCode.OK,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------- invites

private fun InviteRecord.toDto(now: Long) = InviteDto(
    inviteId, state(now).name, department, role, allowedGroups.sorted(), autoJoinGroups.sorted(),
    createdAt, expiresAt, maxUses, uses, note, createdBy,
)

private fun Route.inviteRoutes(d: AdminApiDeps) {
    route("/invites") {
        get {
            val session = call.adminSession(d) ?: return@get
            val scope = d.scopeOf(session)
            val now = d.clock()
            val state = call.request.queryParameters["state"]?.let { s -> InviteState.entries.firstOrNull { it.name.equals(s, true) } ?: return@get call.badRequest() }
            val invites = d.identities.listInvites(
                limit = call.request.queryParameters["limit"].toIntOr(200, 1..1000),
                offset = call.request.queryParameters["offset"].toIntOr(0, 0..1_000_000),
                allowedDepartments = (scope as? ConsoleScope.Departments)?.ids,
                state = state,
                nowMs = now,
            )
            call.respondJson(invites.map { it.toDto(now) })
        }

        post {
            val session = call.adminSession(d) ?: return@post
            val scope = d.scopeOf(session)
            val b = call.body<InviteCreateBody>() ?: return@post
            val enrollment = d.enrollment ?: return@post call.notAvailable()
            if (!HubRoles.isValid(b.role)) return@post call.badRequest()
            if (scope !is ConsoleScope.Org) {
                // Heads invite employees to their own department only (plan §3.5, exact sentences in en.js).
                if (b.role != HubRoles.MEMBER) {
                    return@post call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "Only an organisation administrator can invite a department head.")
                }
                val dept = b.department?.trim().orEmpty()
                if (dept.isBlank()) {
                    return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Choose a department for this invite.")
                }
                if (!scope.allows(dept)) {
                    return@post call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, "A head can only invite employees to their own department.")
                }
                for (groupId in (b.allowedGroups + b.autoJoinGroups)) {
                    val group = d.directory.getGroup(groupId)
                    if (group == null || group.departmentId != dept) {
                        return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "That department no longer exists.")
                    }
                }
            }
            // An invite that can mint an administrator device is as dangerous as creating an administrator.
            if (b.role != HubRoles.MEMBER && !call.stepUpOk(d, session, StepUpActions.ADMIN_CREATE, "invite:${b.role}")) return@post
            // A department-head invite names its department (required) so enrolment can grant the device role.
            if (b.role == HubRoles.DEPT_ADMIN && b.department.isNullOrBlank()) {
                return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Choose a department for a department head.")
            }
            call.guarded {
                val created = createInvite(d, enrollment, session.username, b)
                d.audit.log(session.username, "invite.create", "invite=${created.invite.inviteId} role=${b.role} department=${b.department.orEmpty()} uses=${created.invite.maxUses}")
                call.respondJson(created, HttpStatusCode.Created)
            }
        }

        post("/bulk") {
            val session = call.adminSession(d) ?: return@post
            val scope = d.scopeOf(session)
            val b = call.body<BulkInviteBody>() ?: return@post
            val enrollment = d.enrollment ?: return@post call.notAvailable()
            if (b.role != HubRoles.MEMBER) return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Bulk invites are for members only.")
            val rows = parseCsv(b.csv)
            if (rows.isEmpty() || rows.size > MAX_BULK) return@post call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "Send between 1 and $MAX_BULK rows.")
            val out = rows.map { (line, name, dept) ->
                try {
                    // Heads are bound to their scope row by row; out-of-scope rows fail with the row sentence.
                    if (scope !is ConsoleScope.Org) {
                        val rowDept = dept?.trim().orEmpty()
                        if (rowDept.isBlank() || !scope.allows(rowDept)) throw IllegalArgumentException("out of scope")
                    }
                    val created = createInvite(d, enrollment, session.username, InviteCreateBody(dept, b.role, ttlMinutes = b.ttlMinutes, note = name))
                    BulkInviteRowDto(line, name, created)
                } catch (_: IllegalArgumentException) {
                    BulkInviteRowDto(line, name, error = "This row is not valid.")
                } catch (_: IllegalStateException) {
                    BulkInviteRowDto(line, name, error = "An invite can not be made right now.")
                }
            }
            d.audit.log(session.username, "invite.bulk", "rows=${rows.size} created=${out.count { it.created != null }}")
            call.respondJson(BulkInviteDto(out), HttpStatusCode.Created)
        }

        post("/{id}/revoke") {
            val session = call.adminSession(d) ?: return@post
            val scope = d.scopeOf(session)
            val id = call.parameters["id"].orEmpty()
            val invite = d.identities.invite(id)
            if (invite == null) return@post call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, "That invite does not exist or is already revoked.")
            if (scope !is ConsoleScope.Org && (invite.department.isNullOrBlank() || !scope.allows(invite.department))) {
                return@post call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, "That invite does not exist or is already revoked.")
            }
            val ok = d.identities.revokeInvite(id, d.clock())
            if (!ok) return@post call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, "That invite does not exist or is already revoked.")
            d.audit.log(session.username, "invite.revoke", "invite=$id")
            call.respondJson(d.identities.invite(id)!!.toDto(d.clock()))
        }
    }
}

private const val MAX_BULK = 200

/** `name[,department]` per line; a first line `name,department` is a header. Returns (lineNumber, name, department). */
internal fun parseCsv(csv: String): List<Triple<Int, String, String?>> {
    val out = ArrayList<Triple<Int, String, String?>>()
    csv.lineSequence().forEachIndexed { i, raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEachIndexed
        val cells = line.split(',').map { it.trim().trim('"') }
        if (i == 0 && cells.firstOrNull().equals("name", ignoreCase = true)) return@forEachIndexed
        val name = cells.getOrNull(0).orEmpty().take(64)
        if (name.isEmpty()) return@forEachIndexed
        out += Triple(i + 1, name, cells.getOrNull(1)?.ifEmpty { null })
    }
    return out
}

private fun createInvite(d: AdminApiDeps, enrollment: EnrollmentService, admin: String, b: InviteCreateBody): InviteCreatedDto {
    val now = d.clock()
    val ttl = (b.ttlMinutes ?: (d.admins.getSetting(SETTING_TTL)?.toLongOrNull() ?: DEFAULT_TTL_MINUTES)).also { require(it in 5..MAX_TTL_MINUTES) }
    val uses = (b.maxUses ?: (d.admins.getSetting(SETTING_USES)?.toIntOrNull() ?: 1)).also { require(it in 1..EnrollmentService.MAX_INVITE_USES) }
    if (b.department != null) require(d.directory.getDepartment(b.department) != null) { "unknown department" }
    val scope = InviteScope(
        department = b.department?.ifBlank { null },
        allowedGroups = b.allowedGroups.toSet(),
        role = b.role,
        expiry = now + ttl * 60_000L,
        maxUses = uses,
        autoJoinGroups = b.autoJoinGroups.toSet(),
        note = b.note?.take(128),
        createdBy = admin,
    )
    val created = enrollment.createInvite(d.config.externalUrl, scope, now)
    return InviteCreatedDto(created.record.toDto(now), created.token, created.link, QrCodeGenerator.generateSvg(created.link))
}

internal const val SETTING_TTL = "invite.defaultTtlMinutes"
internal const val SETTING_USES = "invite.defaultMaxUses"
internal const val DEFAULT_TTL_MINUTES = 1440L
internal const val MAX_TTL_MINUTES = 43_200L

// ---------------------------------------------------------------------------------------------------------- revocations

private fun Route.revocationRoutes(d: AdminApiDeps) {
    route("/revocations") {
        get {
            val session = call.adminSession(d) ?: return@get
            if (!call.requireOrg(d.scopeOf(session))) return@get
            val r = d.revocations ?: return@get call.notAvailable()
            val s = r.status()
            call.respondJson(
                RevocationsDto(
                    RevocationStatusDto(s.listVersion, s.revokedSerials, s.revokedDeviceIds, s.unpublishedChanges, s.canSign, s.revokedDelegations.sorted()),
                    r.entries().map { RevocationEntryDto(it.kind, it.subject, it.reason, it.revokedAt, it.revokedBy) },
                ),
            )
        }

        // REV-04: a list signed OFFLINE by the root (`keytool revoke`), the only way to revoke a delegation. Verified against the root key,
        // strictly monotonic, merged; every certificate under a revoked delegation dies at once.
        post("/install") {
            val session = call.adminSession(d) ?: return@post
            if (!call.fullOnly(d)) return@post
            if (!call.requireOrg(d.scopeOf(session))) return@post
            val r = d.revocations ?: return@post call.notAvailable()
            val list = call.body<RevocationList>() ?: return@post
            if (!call.stepUpOk(d, session, StepUpActions.REVOCATION_INSTALL, "version:${list.version}")) return@post
            val installed = r.installRootSigned(list)
            d.audit.log(session.username, "revocation.install", "version=${list.version} delegations=${list.revokedDelegationSerials.sorted()} installed=$installed")
            if (!installed) {
                return@post call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "The list was not accepted: it must be signed by the organisation root key and have a higher version than the current list.")
            }
            call.respondJson(OkDto(true))
        }

        post("/serial") {
            val session = call.adminSession(d) ?: return@post
            if (!call.fullOnly(d)) return@post
            if (!call.requireOrg(d.scopeOf(session))) return@post
            val b = call.body<RevokeSerialBody>() ?: return@post
            val r = d.revocations ?: return@post call.notAvailable()
            if (!call.stepUpOk(d, session, StepUpActions.REVOKE_DEVICE, "serial:${b.serial}")) return@post
            val result = r.revokeSerial(b.serial, b.reason.take(200), session.username)
            d.identities.deviceForSerial(b.serial)?.let { id -> d.bearerTokens?.revokeDevice(id); d.onDeviceRevoked(id) }
            d.audit.log(session.username, "serial.revoke", "serial=${b.serial} changed=${result.changed} published=${result.publishedVersion}")
            call.respondJson(OkDto(result.changed))
        }
    }
}

// ---------------------------------------------------------------------------------------------------------- delegation

private fun Route.delegationRoutes(d: AdminApiDeps) {
    route("/delegation") {
        get {
            val session = call.adminSession(d) ?: return@get
            if (!call.requireOrg(d.scopeOf(session))) return@get
            call.respondJson(delegationDto(d))
        }

        post("/reload") {
            val session = call.adminSession(d) ?: return@post
            if (!call.fullOnly(d)) return@post
            if (!call.requireOrg(d.scopeOf(session))) return@post
            val manager = d.delegations ?: return@post call.notAvailable()
            if (!call.stepUpOk(d, session, StepUpActions.DELEGATION_RELOAD, "delegation")) return@post
            val result = manager.reload()
            d.audit.log(session.username, "delegation.reload", result.javaClass.simpleName)
            if (result is DelegationLoad.Rejected) {
                return@post call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "The delegation file was not accepted. See the hub log.")
            }
            call.respondJson(delegationDto(d))
        }

        post {
            val session = call.adminSession(d) ?: return@post
            if (!call.requireOrg(d.scopeOf(session))) return@post
            if (!call.fullOnly(d)) return@post
            val manager = d.delegations ?: return@post call.notAvailable()
            val cert = call.body<DelegationCert>() ?: return@post
            if (!call.stepUpOk(d, session, StepUpActions.DELEGATION_INSTALL, "serial:${cert.serial}")) return@post
            val result = manager.install(cert)
            d.audit.log(session.username, "delegation.install", "serial=${cert.serial} result=${result.javaClass.simpleName}")
            if (result is DelegationLoad.Rejected) {
                return@post call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, "The delegation was not accepted. See the hub log.")
            }
            call.respondJson(delegationDto(d))
        }
    }
}

// ---------------------------------------------------------------------------------------------------------- settings

private fun Route.settingsRoutes(d: AdminApiDeps) {
    route("/settings") {
        get {
            val session = call.adminSession(d) ?: return@get
            if (!call.requireOrg(d.scopeOf(session))) return@get
            val c = d.config
            call.respondJson(
                SettingsDto(
                    hubName = c.hubName, externalUrl = c.externalUrl, tlsMode = c.tlsMode, port = c.port, adminPort = c.adminPort,
                    adminOnPublicPort = c.adminOnPublicPort, deviceQuota = c.deviceQuota, mailboxTtlDays = c.mailboxTtlDays,
                    challengeTimeoutMs = c.challengeTimeoutMs, trustedProxies = c.trustedProxies.size, allowInsecure = c.allowInsecure,
                    inviteDefaultTtlMinutes = d.admins.getSetting(SETTING_TTL)?.toLongOrNull() ?: DEFAULT_TTL_MINUTES,
                    inviteDefaultMaxUses = d.admins.getSetting(SETTING_USES)?.toIntOrNull() ?: 1,
                    delegationFile = c.delegationPath.name,
                    maxFileBytes = fileLimits(d).maxFileBytes,
                    fileRetentionDays = (fileLimits(d).retentionMs / DAY_MS).toInt(),
                    deviceStoredBytes = fileLimits(d).deviceStoredBytes,
                    globalStoredBytes = fileLimits(d).globalStoredBytes,
                    allowPersonalHubLink = effectiveAllowPersonalHubLink(d.admins, c),
                    groupE2eeMode = effectiveGroupE2eeMode(d.admins, c),
                ),
            )
        }

        put {
            val session = call.adminSession(d) ?: return@put
            if (!call.requireOrg(d.scopeOf(session))) return@put
            val b = call.body<SettingChangeBody>() ?: return@put
            val invalid = when (b.key) {
                SETTING_TTL -> if (b.value.toLongOrNull()?.let { it in 5..MAX_TTL_MINUTES } == true) {
                    null
                } else {
                    "$SETTING_TTL must be a whole number of minutes between 5 and $MAX_TTL_MINUTES"
                }
                SETTING_USES -> if (b.value.toIntOrNull()?.let { it in 1..EnrollmentService.MAX_INVITE_USES } == true) {
                    null
                } else {
                    "$SETTING_USES must be a whole number between 1 and ${EnrollmentService.MAX_INVITE_USES}"
                }
                SETTING_ALLOW_PERSONAL_HUB_LINK -> if (b.value == "true" || b.value == "false") {
                    null
                } else {
                    "$SETTING_ALLOW_PERSONAL_HUB_LINK must be 'true' or 'false'"
                }
                SETTING_GROUP_E2EE_MODE -> if (b.value in com.transfer.flash.server.config.ServerConfig.GROUP_E2EE_MODES) {
                    null
                } else {
                    "$SETTING_GROUP_E2EE_MODE must be one of ${com.transfer.flash.server.config.ServerConfig.GROUP_E2EE_MODES}"
                }
                else -> com.transfer.flash.server.files.FileSettings.validate(b.key, b.value)
            }
            if (invalid != null) {
                return@put call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, invalid)
            }
            if (!call.stepUpOk(d, session, StepUpActions.SETTINGS_CHANGE, "${b.key}=${b.value}")) return@put
            d.admins.putSetting(b.key, b.value, session.username)
            if (b.key == SETTING_GROUP_E2EE_MODE && b.value != com.transfer.flash.core.hubprotocol.HubContract.GROUP_E2EE_HUB_INSPECTABLE) {
                d.router?.retireReadableGroupRows()
            }
            if (b.key == SETTING_ALLOW_PERSONAL_HUB_LINK || b.key == SETTING_GROUP_E2EE_MODE) {
                d.router?.broadcastGroupPolicyChanged()
            }
            d.audit.log(session.username, "settings.change", "${b.key}=${b.value}")
            call.respondJson(OkDto())
        }
    }
}

/** The administrator's file policy (ADR-215), read from the settings on every call. */
internal fun fileLimits(d: AdminApiDeps): com.transfer.flash.server.files.FileLimits =
    com.transfer.flash.server.files.FileSettings.limits(d.admins::getSetting)

internal const val SETTING_ALLOW_PERSONAL_HUB_LINK: String = "allowPersonalHubLink"
internal const val SETTING_GROUP_E2EE_MODE: String = "groupE2eeMode"

/** The console setting if an administrator set one, else the config value. Public since M2b: the runtime wires it (ADR-400). */
fun effectiveAllowPersonalHubLink(
    admins: AdminAuthService,
    config: com.transfer.flash.server.config.ServerConfig,
): Boolean = when (admins.getSetting(SETTING_ALLOW_PERSONAL_HUB_LINK)) {
    "true" -> true
    "false" -> false
    else -> config.allowPersonalHubLink
}

/** The console setting if an administrator set one, else the config value. Public since M2b: the runtime wires it (ADR-400). */
fun effectiveGroupE2eeMode(
    admins: AdminAuthService,
    config: com.transfer.flash.server.config.ServerConfig,
): String = admins.getSetting(SETTING_GROUP_E2EE_MODE)
    ?.takeIf { it in com.transfer.flash.server.config.ServerConfig.GROUP_E2EE_MODES }
    ?: config.groupE2eeMode

/**
 * `GET /admin/api/v1/files/stats`: what the hub is holding, for the operator. Counts and bytes only: the console never
 * sees a file name, a recipient list or any content (ADR-215).
 */
private fun Route.fileAdminRoutes(d: AdminApiDeps) {
    route("/files") {
        get("/stats") {
            val session = call.adminSession(d) ?: return@get
            if (!call.requireOrg(d.scopeOf(session))) return@get
            val store = d.files
            if (store == null) {
                return@get call.respondJson(com.transfer.flash.core.hubprotocol.rest.FileStatsDto())
            }
            call.respondJson(store.stats())
        }
    }
}

// ---------------------------------------------------------------------------------------------------------- step-up

private fun Route.stepUpRoutes(d: AdminApiDeps) {
    route("/stepup") {
        post("/challenge") {
            val session = call.adminSession(d) ?: return@post
            if (!call.fullOnly(d)) return@post
            val b = call.body<StepUpChallengeBody>() ?: return@post
            when (val r = d.stepUp.createChallenge(session.username, b.action, b.target, session.sessionId)) {
                is StepUpAuth.Created.Ok -> {
                    val c = r.challenge
                    call.respondJson(
                        StepUpChallengeDto(
                            c.challengeId, c.action, c.target, c.deviceId, c.nonce, c.expiresAtMs, Base64.getEncoder().encodeToString(c.proofBytes()),
                            approvalRequired = c.approvalRequired,
                            approvalCode = if (c.approvalRequired) c.approvalCode else "",
                            browserKeyRequired = c.action !in StepUpActions.WITHOUT_BROWSER_KEY,
                        ),
                    )
                }
                is StepUpAuth.Created.Refused -> call.respondError(
                    if (r.code == "ERR_TOO_MANY") HttpStatusCode.TooManyRequests else HttpStatusCode.BadRequest,
                    r.code, r.message,
                )
            }
        }

        post("/verify") {
            val session = call.adminSession(d) ?: return@post
            if (!call.fullOnly(d)) return@post
            val b = call.body<StepUpVerifyBody>() ?: return@post
            val challenge = d.stepUp.getChallenge(b.challengeId)
            if (challenge == null || challenge.adminUsername != session.username) {
                return@post call.respondError(HttpStatusCode.Forbidden, ERR_STEP_UP, MSG_STEP_UP)
            }
            if (!d.stepUp.verifyBase64(b.challengeId, b.signature)) {
                d.audit.logUnauthenticated(session.username, "stepup.bad-signature", "action=${challenge.action}")
                return@post call.respondError(HttpStatusCode.Forbidden, ERR_STEP_UP, MSG_STEP_UP)
            }
            call.respondJson(OkDto())
        }

        // The console polls this while the administrator answers on the phone (ADR-131).
        get("/{id}") {
            val session = call.adminSession(d) ?: return@get
            if (!call.fullOnly(d)) return@get
            val challenge = d.stepUp.getChallenge(call.parameters["id"].orEmpty())
            if (challenge == null || challenge.adminUsername != session.username) {
                return@get call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, "That confirmation has expired.")
            }
            call.respondJson(StepUpStatusDto(challenge.verified, challenge.approvalRequired, challenge.approved, challenge.expiresAtMs))
        }
    }
}

// ---------------------------------------------------------------------------------------------------------- metrics

private fun Route.metricsRoutes(d: AdminApiDeps) {
    get("/metrics") {
        val session = call.adminSession(d) ?: return@get
        if (!call.requireOrg(d.scopeOf(session))) return@get
        val m = d.metrics
        val stats = d.mailboxStats
        val now = d.clock()
        call.respondJson(
            MetricsDto(
                serverTimeMs = now,
                uptimeSeconds = ((now - d.startedAtMs) / 1000L).coerceAtLeast(0),
                onlineDevices = d.identities.activeDeviceIds().count { d.directory.isOnline(it) },
                queueDepth = stats.queuedCount(),
                queueBytes = stats.queuedBytes(),
                oldestWaitingMs = stats.oldestAgesMs(1).values.firstOrNull(),
                messagesDelivered = m?.count(RelayMetrics.MESSAGES, "outcome" to "delivered_live") ?: 0,
                messagesQueued = m?.count(RelayMetrics.MESSAGES, "outcome" to "queued") ?: 0,
                messagesRejected = (m?.count(RelayMetrics.MESSAGES, "outcome" to "rejected") ?: 0) +
                    (m?.count(RelayMetrics.MESSAGES, "outcome" to "quota_exceeded") ?: 0),
                redeliveries = m?.total(RelayMetrics.REDELIVERIES) ?: 0,
                framesIn = m?.total(RelayMetrics.FRAMES_IN) ?: 0,
                framesOut = m?.total(RelayMetrics.FRAMES_OUT) ?: 0,
                bytesIn = m?.total(RelayMetrics.BYTES_IN) ?: 0,
                bytesOut = m?.total(RelayMetrics.BYTES_OUT) ?: 0,
                rateLimitHits = m?.total(RelayMetrics.RATE_LIMIT_HITS) ?: 0,
                handshakesOk = m?.count(RelayMetrics.HANDSHAKES, "result" to "ok") ?: 0,
                handshakesRefused = (m?.total(RelayMetrics.HANDSHAKES) ?: 0) - (m?.count(RelayMetrics.HANDSHAKES, "result" to "ok") ?: 0),
                mailboxDelivered = stats.deliveredTotal(),
                mailboxExpired = stats.expiredTotal(),
                mailboxDropped = stats.droppedTotal(),
                mailboxQuarantined = stats.quarantinedTotal(),
            ),
        )
    }
}
