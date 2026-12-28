package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import com.transfer.flash.server.http.ConsoleSecurityHeaders
import com.transfer.flash.server.http.CsrfGuard
import com.transfer.flash.server.http.StaticAssets
import com.transfer.flash.server.http.TokenBucketLimiter
import com.transfer.flash.server.http.installRequestPathGuard
import com.transfer.flash.server.http.receiveBoundedText
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.origin
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The master console (MASTER-MULTITENANT-PLAN §7.7), on the admin bind only: nothing of it is reachable through the front
 * door. The page is `/master/`, its assets `/master/ui/`, its JSON `/master/api/v1/`.
 *
 * Sign-in is username, password and authenticator code ([MasterAuth]). The session cookie is
 * `__Host-flash_master` (`HttpOnly; Secure; SameSite=Strict; Path=/`). Every state-changing call needs the session's CSRF
 * token in `X-CSRF-Token` and a same-origin `Origin` / `Sec-Fetch-Site`, as the hub console does (SEC-13).
 *
 * [shared] is the hub console's asset directory, handed over by the runtime: the master console reuses its DOM, API and
 * style building blocks ([SHARED]) instead of copying them, and the module graph keeps `admin` out of `master`.
 */
class MasterConsoleWeb(
    private val auth: MasterAuth,
    private val store: MasterStore,
    private val audit: MasterAudit,
    private val provisioner: OrgProvisioner,
    private val operations: OrgOperations,
    private val orgAdmins: OrgAdmins,
    private val mail: MasterMail,
    private val runtimes: TenantRuntimeManager,
    private val delegations: OrgDelegations,
    private val publicUrl: String,
    private val shared: StaticAssets?,
    private val assets: StaticAssets = StaticAssets("master-ui"),
    /** The Monitoring page's numbers (§7.9); null answers 404, as in tests that build the console without one. */
    private val monitor: MasterMonitor? = null,
    /** The Cloudflare pool (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5); null answers 404 on its routes. */
    private val cloudflarePool: CloudflarePool? = null,
    /** Its usage and the page's numbers (§5); null answers 404 on its routes. */
    private val cloudflareUsage: CloudflareUsage? = null,
    /**
     * L1 (review 2026-12-17): per client address on sign-in, the hub console's budget (burst 8, then 1 every 15 s).
     * Every attempt verifies a 600,000-iteration PBKDF2 hash in the JVM all tenant hubs share.
     */
    private val loginLimiter: TokenBucketLimiter = TokenBucketLimiter(8, 1.0 / 15.0),
) {
    fun install(app: Application) {
        app.installRequestPathGuard()
        app.install(MasterConsoleHeaders)
        app.routing { routes() }
    }

    private fun Route.routes() {
        get("/") { call.respondRedirect("$BASE/", permanent = false) }
        route(BASE) {
            get { call.respondRedirect("$BASE/", permanent = false) }
            get("/") { assets.respond(call, listOf("index.html"), StaticAssets.CACHE_NO_STORE) }
            get("/ui/shared/{path...}") {
                val path = call.parameters.getAll("path").orEmpty()
                if (shared == null || path.joinToString("/") !in SHARED) return@get call.notFound()
                shared.respond(call, path)
            }
            get("/ui/{path...}") { assets.respond(call, call.parameters.getAll("path").orEmpty()) }
            route("/api/v1") {
                sessionRoutes()
                orgRoutes()
                get("/audit") { call.signedIn() ?: return@get; auditPage(call) }
                mailRoutes()
                get("/monitor") {
                    call.signedIn() ?: return@get
                    val m = monitor ?: return@get call.notFound()
                    call.respondJson(m.snapshot())
                }
                cloudflareRoutes()
                route("{...}") { handle { call.notFound() } }
            }
        }
        route("{...}") { handle { call.notFound() } }
    }

    // ------------------------------------------------------------------------------------------------------------ session

    private fun Route.sessionRoutes() {
        post("/session") {
            if (!call.sameOrigin()) return@post
            val client = call.request.origin.remoteHost
            if (!loginLimiter.tryAcquire(client)) {
                val seconds = loginLimiter.retryAfterSeconds(client)
                call.response.header(HttpHeaders.RetryAfter, seconds.toString())
                return@post call.respondError(
                    HttpStatusCode.TooManyRequests,
                    HubErrorCodes.ERR_RATE_LIMIT,
                    MasterStrings.fill(MasterStrings.LOGIN_LOCKED, "minutes" to (seconds + 59) / 60),
                )
            }
            val req = call.body<MasterLoginRequest>() ?: return@post
            when (val result = auth.login(req.username, req.password, req.code)) {
                is MasterLogin.Ok -> {
                    call.response.cookies.append(sessionCookie(result.token, (MasterAuth.ABSOLUTE_MS / 1000).toInt()))
                    audit.record(result.session.username, "master.login", result.session.username)
                    call.respondJson(MasterSessionDto(result.session.username, result.csrf, result.session.expiresAtMs))
                }
                MasterLogin.Failed -> call.respondError(HttpStatusCode.Unauthorized, HubErrorCodes.ERR_AUTH, MasterStrings.LOGIN_FAILED)
                is MasterLogin.Locked -> {
                    call.response.header(HttpHeaders.RetryAfter, result.retryAfterSeconds.toString())
                    val minutes = (result.retryAfterSeconds + 59) / 60
                    call.respondError(HttpStatusCode.TooManyRequests, HubErrorCodes.ERR_RATE_LIMIT, MasterStrings.fill(MasterStrings.LOGIN_LOCKED, "minutes" to minutes))
                }
            }
        }
        get("/session") {
            val session = call.signedIn() ?: return@get
            // The stored CSRF token is a hash, so a reloaded page gets a fresh one.
            val csrf = auth.rotateCsrf(call.request.cookies[COOKIE].orEmpty()) ?: return@get call.sessionEnded()
            call.respondJson(MasterSessionDto(session.username, csrf, session.expiresAtMs))
        }
        delete("/session") {
            val session = call.signedIn() ?: return@delete
            auth.logout(call.request.cookies[COOKIE].orEmpty())
            audit.record(session.username, "master.logout", session.username)
            call.response.cookies.append(sessionCookie("", 0))
            call.respond(HttpStatusCode.NoContent)
        }
    }

    // -------------------------------------------------------------------------------------------------------- organisations

    private fun Route.orgRoutes() {
        get("/orgs") {
            call.signedIn() ?: return@get
            call.respondJson(MasterOrgListDto(store.orgs().filter { it.status != OrgStatus.DELETED }.map { dto(it) }, publicUrl))
        }
        post("/orgs") {
            val session = call.signedIn() ?: return@post
            val req = call.body<MasterCreateOrgRequest>() ?: return@post
            call.provisioned(provisioner.create(NewOrg(req.displayName, req.slug, req.maxDevices, req.adminEmail), session.username), HttpStatusCode.Created)
        }
        route("/orgs/{id}") {
            get {
                call.signedIn() ?: return@get
                val org = call.org() ?: return@get
                call.respondJson(detail(org))
            }
            post("/retry") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                if (org.status != OrgStatus.PROVISIONING) return@post call.conflict()
                val outcome = provisioner.retry(org.orgId, session.username) ?: return@post call.conflict()
                call.provisioned(outcome, HttpStatusCode.OK)
            }
            post("/discard") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                if (!provisioner.discard(org.orgId, session.username)) return@post call.conflict()
                call.respond(HttpStatusCode.NoContent)
            }
            post("/suspend") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                val req = call.body<MasterSuspendRequest>() ?: return@post
                if (!operations.suspend(org.orgId, req.reason, session.username)) return@post call.conflict()
                call.respondJson(detail(store.org(org.orgId)!!))
            }
            post("/resume") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                if (!operations.resume(org.orgId, session.username)) return@post call.conflict()
                call.respondJson(detail(store.org(org.orgId)!!))
            }
            post("/restart") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                when (org.status) {
                    OrgStatus.ACTIVE -> Unit
                    OrgStatus.SUSPENDED -> return@post call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MasterStrings.ORG_SUSPENDED)
                    else -> return@post call.conflict()
                }
                val error = operations.restart(org.orgId, session.username)
                if (error != null) {
                    return@post call.respondError(
                        HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT,
                        MasterStrings.fill(MasterStrings.ORG_DEGRADED, "org" to org.displayName, "error" to error),
                    )
                }
                call.respondJson(detail(store.org(org.orgId)!!))
            }
            put("/listing") {
                val session = call.signedIn() ?: return@put
                val org = call.org() ?: return@put
                val req = call.body<MasterListingRequest>() ?: return@put
                if (!operations.setListingAllowed(org.orgId, req.allowed, session.username)) return@put call.notFound()
                call.respondJson(detail(store.org(org.orgId)!!))
            }
            put("/max-devices") {
                val session = call.signedIn() ?: return@put
                val org = call.org() ?: return@put
                val req = call.body<MasterMaxDevicesRequest>() ?: return@put
                when (val outcome = operations.changeMaxDevices(org.orgId, req.maxDevices, session.username)) {
                    is MaxDevicesOutcome.Saved -> call.respondJson(detail(outcome.org))
                    is MaxDevicesOutcome.Refused -> call.respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, outcome.message)
                }
            }
            post("/first-admin") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                if (org.status != OrgStatus.ACTIVE) return@post call.conflict()
                val req = call.body<MasterEmailRequest>() ?: return@post
                call.adminAction(orgAdmins.addFirstAdmin(org, req.email, session.username))
            }
            post("/admins/{username}/reset") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                call.adminAction(orgAdmins.sendReset(org, call.parameters["username"].orEmpty(), session.username))
            }
            post("/admins/{username}/email") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                val req = call.body<MasterEmailRequest>() ?: return@post
                call.adminAction(orgAdmins.changeEmail(org, call.parameters["username"].orEmpty(), req.email, session.username))
            }
            post("/admins/{username}/remove-totp") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                call.adminAction(orgAdmins.removeTotp(org, call.parameters["username"].orEmpty(), session.username))
            }
            post("/admins/{username}/unlock") {
                val session = call.signedIn() ?: return@post
                val org = call.org() ?: return@post
                val username = call.parameters["username"].orEmpty()
                val runtime = runtimes.running(org.orgId)
                    ?: return@post call.respondError(HttpStatusCode.ServiceUnavailable, HubErrorCodes.ERR_UNAVAILABLE, MasterStrings.ORG_UNAVAILABLE)
                if (!runtime.admins.unlock(username)) return@post call.notFound()
                audit.record(session.username, "org.admin.unlock", "org:${org.orgId}", "admin=$username")
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }

    private fun Route.mailRoutes() {
        get("/mail") {
            call.signedIn() ?: return@get
            call.respondJson(
                MasterMailDto(
                    mail.configured, mail.host, mail.port,
                    mail.recent().map {
                        MasterMailRowDto(it.id, it.orgId, it.to, it.template, it.status, it.attempts, it.lastError, it.createdAtMs, it.nextAttemptAtMs, it.sentAtMs)
                    },
                ),
            )
        }
        post("/mail/test") {
            val session = call.signedIn() ?: return@post
            val req = call.body<MasterEmailRequest>() ?: return@post
            when (val outcome = mail.sendTest(req.email, session.username)) {
                is MailTestOutcome.Queued -> call.respondJson(MasterMessageDto(outcome.message))
                is MailTestOutcome.Refused -> call.respondError(
                    if (outcome.invalid) HttpStatusCode.BadRequest else HttpStatusCode.Conflict,
                    if (outcome.invalid) HubErrorCodes.ERR_BAD_REQUEST else HubErrorCodes.ERR_CONFLICT,
                    outcome.message,
                )
            }
        }
        post("/mail/{id}/retry") {
            val session = call.signedIn() ?: return@post
            val id = call.parameters["id"]?.toLongOrNull() ?: return@post call.notFound()
            if (!mail.retryNow(id, session.username)) return@post call.conflict()
            call.respond(HttpStatusCode.NoContent)
        }
    }

    // ---------------------------------------------------------------------------------------- Cloudflare pool (Stream C §4.5)

    private fun Route.cloudflareRoutes() {
        get("/cloudflare") {
            call.signedIn() ?: return@get
            val usage = cloudflareUsage ?: return@get call.notFound()
            call.respondJson(withContext(Dispatchers.IO) { usage.overview() })
        }
        post("/cloudflare/accounts") {
            val session = call.signedIn() ?: return@post
            val pool = cloudflarePool ?: return@post call.notFound()
            val usage = cloudflareUsage ?: return@post call.notFound()
            val req = call.body<MasterCfAddRequest>() ?: return@post
            when (val outcome = pool.addAccount(NewCfAccount(req.label, req.accountId, req.apiToken, req.includedGb), session.username)) {
                is CfOutcome.Ok -> call.respondJson(withContext(Dispatchers.IO) { usage.overview() }, HttpStatusCode.Created)
                else -> call.cfRefused(outcome)
            }
        }
        put("/cloudflare/accounts/{cfId}") {
            val session = call.signedIn() ?: return@put
            val pool = cloudflarePool ?: return@put call.notFound()
            val usage = cloudflareUsage ?: return@put call.notFound()
            val cfId = call.parameters["cfId"]?.toLongOrNull() ?: return@put call.notFound()
            val req = call.body<MasterCfEditRequest>() ?: return@put
            val edit = CfAccountEdit(req.label, req.includedGb, req.warnPercent, req.active, req.apiToken)
            when (val outcome = pool.editAccount(cfId, edit, session.username)) {
                is CfOutcome.Ok -> call.respondJson(withContext(Dispatchers.IO) { usage.overview() })
                else -> call.cfRefused(outcome)
            }
        }
        get("/orgs/{id}/cloudflare") {
            call.signedIn() ?: return@get
            val usage = cloudflareUsage ?: return@get call.notFound()
            val org = call.org() ?: return@get
            call.respondJson(withContext(Dispatchers.IO) { usage.orgView(org.orgId) })
        }
        put("/orgs/{id}/cloudflare") {
            val session = call.signedIn() ?: return@put
            val pool = cloudflarePool ?: return@put call.notFound()
            val usage = cloudflareUsage ?: return@put call.notFound()
            val org = call.org() ?: return@put
            val req = call.body<MasterOrgCfRequest>() ?: return@put
            when (val outcome = pool.assign(org.orgId, req.primaryCfId, req.backupCfId, session.username)) {
                is CfOutcome.Ok -> call.respondJson(withContext(Dispatchers.IO) { usage.orgView(org.orgId) })
                else -> call.cfRefused(outcome)
            }
        }
    }

    /** A refused or missing pool change: 400 for a malformed field, 409 otherwise, 404 for an unknown account or organisation. */
    private suspend fun ApplicationCall.cfRefused(outcome: CfOutcome<*>) = when (outcome) {
        is CfOutcome.Refused -> if (outcome.invalid) {
            respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, outcome.message)
        } else {
            respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, outcome.message)
        }
        CfOutcome.NotFound -> notFound()
        is CfOutcome.Ok<*> -> Unit
    }

    private suspend fun ApplicationCall.adminAction(action: AdminAction) = when (action) {
        is AdminAction.Done -> respondJson(MasterAdminActionDto(action.link?.let(::linkDto)))
        is AdminAction.Refused -> if (action.invalid) {
            respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, action.message)
        } else {
            respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, action.message)
        }
        AdminAction.NotFound -> notFound()
        AdminAction.Unavailable -> respondError(HttpStatusCode.ServiceUnavailable, HubErrorCodes.ERR_UNAVAILABLE, MasterStrings.ORG_UNAVAILABLE)
    }

    private fun linkDto(l: OperatorLink) = MasterLinkDto(l.link.email, l.link.link, l.link.expiresAtMs, l.mailSent)

    private suspend fun ApplicationCall.provisioned(outcome: ProvisionOutcome, created: HttpStatusCode) = when (outcome) {
        is ProvisionOutcome.Ready -> respondJson(MasterOrgCreatedDto(dto(outcome.org), outcome.firstAdmin?.let(::linkDto)), created)
        is ProvisionOutcome.Refused -> respondJson(
            MasterFieldErrorDto(HubErrorCodes.ERR_BAD_REQUEST, outcome.field, outcome.message), HttpStatusCode.BadRequest,
        )
        is ProvisionOutcome.Stopped -> respondJson(
            MasterOrgStoppedDto(
                HubErrorCodes.ERR_CONFLICT, dto(outcome.org), stepName(outcome.step),
                MasterStrings.fill(MasterStrings.ORG_RETRY, "org" to outcome.org.displayName, "step" to stepName(outcome.step)),
            ),
            HttpStatusCode.Conflict,
        )
    }

    private suspend fun auditPage(call: ApplicationCall) {
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, MAX_AUDIT_PAGE) ?: DEFAULT_AUDIT_PAGE
        // L3 (review 2026-12-17): bounded, so one request cannot make the database walk the whole audit index.
        val offset = call.request.queryParameters["offset"]?.toIntOrNull()?.coerceIn(0, MAX_AUDIT_OFFSET) ?: 0
        val chain = if (call.request.queryParameters["verify"] == "full") audit.verify() else audit.verifyCached()
        call.respondJson(
            MasterAuditPageDto(
                audit.page(limit, offset).map { MasterAuditEntryDto(it.id, it.atMs, it.actor, it.action, it.target, it.details) },
                audit.count(), chain.ok, chain.firstBrokenId,
            ),
        )
    }

    private suspend fun dto(org: OrgRecord): MasterOrgDto {
        val state = runtimes.state(org.orgId)
        val runtime = runtimes.running(org.orgId)
        return MasterOrgDto(
            orgId = org.orgId,
            slug = org.slug,
            displayName = org.displayName,
            status = org.status.db,
            // The row records the last step that finished; setting up stopped at the one after it.
            step = if (org.status == OrgStatus.PROVISIONING) stepName(org.provisioningStep?.next ?: ProvisioningStep.ROW) else null,
            runtime = when (state) {
                TenantState.Running -> "running"
                TenantState.Stopped -> "stopped"
                is TenantState.Degraded -> "degraded"
            },
            runtimeError = (state as? TenantState.Degraded)?.error,
            devices = runtime?.let { runCatching { it.admins.activeDevices() }.getOrNull() },
            maxDevices = org.maxDevices,
            listingAllowed = org.listingAllowedByMaster,
            listedByOrg = org.listedByOrg,
            createdAtMs = org.createdAtMs,
            address = "$publicUrl/o/${org.slug}",
        )
    }

    private suspend fun detail(org: OrgRecord): MasterOrgDetailDto {
        val runtime = runtimes.running(org.orgId)
        val delegation = runCatching { delegations.current(org) }.getOrNull()
        val admins = runtime?.let { r -> runCatching { r.admins.listAdmins() }.getOrNull() }
        return MasterOrgDetailDto(
            org = dto(org),
            suspendedReason = org.suspendedReason,
            rootFingerprint = org.rootFingerprint,
            delegationSerial = delegation?.serial,
            delegationValidToMs = delegation?.validTo,
            firstAdminNeeded = org.status == OrgStatus.ACTIVE && admins?.isEmpty() == true,
            admins = admins?.map {
                MasterAdminDto(it.username, it.displayName, it.role, it.totpEnabled, it.disabled, it.locked, it.createdAtMs, it.email, it.lastLoginMs)
            },
        )
    }

    // ---------------------------------------------------------------------------------------------------------- admission

    /** The signed-in operator, after the CSRF checks a state-changing call needs; responds and returns null otherwise. */
    private suspend fun ApplicationCall.signedIn(): MasterSession? {
        val token = request.cookies[COOKIE]
        val session = auth.session(token)
        if (session == null) {
            sessionEnded()
            return null
        }
        if (!CsrfGuard.isSafe(request.httpMethod)) {
            if (!sameOrigin()) return null
            if (!auth.csrfMatches(token!!, request.headers[CsrfGuard.HEADER])) {
                respondError(HttpStatusCode.Forbidden, CsrfGuard.ERR_CODE, CsrfGuard.MESSAGE)
                return null
            }
        }
        return session
    }

    /** The Origin / Fetch-Metadata layer alone: the sign-in form needs it before any session exists. */
    private suspend fun ApplicationCall.sameOrigin(): Boolean {
        val h = request.headers
        val verdict = CsrfGuard.check(request.httpMethod, h["Origin"], h["Sec-Fetch-Site"], h["Host"], null, null, null, requireToken = false)
        if (verdict == CsrfGuard.Verdict.OK) return true
        respondError(HttpStatusCode.Forbidden, CsrfGuard.ERR_CODE, CsrfGuard.MESSAGE)
        return false
    }

    private suspend fun ApplicationCall.org(): OrgRecord? {
        val org = parameters["id"]?.toLongOrNull()?.let { store.org(it) }?.takeIf { it.status != OrgStatus.DELETED }
        if (org == null) notFound()
        return org
    }

    private suspend inline fun <reified T> ApplicationCall.body(): T? {
        val value = receiveBoundedText()?.let { HubRestCodec.decodeOrNull<T>(it) }
        if (value == null) respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_BAD_REQUEST)
        return value
    }

    private suspend fun ApplicationCall.sessionEnded() =
        respondError(HttpStatusCode.Unauthorized, HubErrorCodes.ERR_AUTH, MasterStrings.SESSION_ENDED)

    private suspend fun ApplicationCall.notFound() =
        respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, MSG_NOT_FOUND)

    private suspend fun ApplicationCall.conflict() =
        respondError(HttpStatusCode.Conflict, HubErrorCodes.ERR_CONFLICT, MSG_CONFLICT)

    private fun sessionCookie(value: String, maxAge: Int) = Cookie(
        name = COOKIE,
        value = value,
        maxAge = maxAge,
        path = "/",
        httpOnly = true,
        secure = true,
        extensions = mapOf("SameSite" to "Strict"),
    )

    companion object {
        const val BASE: String = "/master"

        /** `__Host-`: the browser keeps it only with `Secure`, `Path=/` and no `Domain`. */
        const val COOKIE: String = "__Host-flash_master"

        /** The hub console's building blocks the master console loads, under `/master/ui/shared/`. */
        val SHARED: Set<String> = setOf("js/dom.js", "js/api.js", "js/tenant.js", "js/i18n.js", "js/strings/en.js", "js/router.js", "js/format.js", "js/icons.js", "js/ui/widgets.js", "js/ui/dialog.js", "js/ui/toast.js", "css/tokens.css", "css/base.css", "css/components.css")

        const val MSG_BAD_REQUEST: String = "The request is not valid."
        const val MSG_NOT_FOUND: String = "Not found."
        const val MSG_CONFLICT: String = "That conflicts with the current state."
        const val DEFAULT_AUDIT_PAGE: Int = 50
        const val MAX_AUDIT_PAGE: Int = 200

        fun stepName(step: ProvisioningStep): String = step.name.lowercase()
    }
}

/** The console's security headers on every answer of the admin bind, and `no-store` unless an asset chose its own. */
private val MasterConsoleHeaders = createApplicationPlugin("MasterConsoleHeaders") {
    onCall { call ->
        ConsoleSecurityHeaders.ALL.forEach { (k, v) -> if (!call.response.headers.contains(k)) call.response.headers.append(k, v) }
    }
    onCallRespond { call, _ ->
        if (!call.response.headers.contains(HttpHeaders.CacheControl)) call.response.headers.append(HttpHeaders.CacheControl, StaticAssets.CACHE_NO_STORE)
    }
}

/** The deepest audit page the console serves (L3); older entries stay in the database. */
private const val MAX_AUDIT_OFFSET: Int = 100_000
