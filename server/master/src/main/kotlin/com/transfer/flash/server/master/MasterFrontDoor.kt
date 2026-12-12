package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.server.http.ClientAddressResolver
import com.transfer.flash.server.http.canonicalPath
import com.transfer.flash.server.http.installRequestPathGuard
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.http.TokenBucketLimiter
import com.transfer.flash.server.http.withinLimit
import com.transfer.flash.server.invites.inviteWebRoutes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.request.header
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

/**
 * The master's public listener (MASTER-MULTITENANT-PLAN §7.6): `/health`, the invite and app-link routes at the root
 * (§6.2), the `/console` entry page (§10.3), the signed organisation list (§8.2) and `/o/<slug>/...` forwarded to that organisation's hub. Everything else is 404. The master console is on
 * its own listener and is never reachable here.
 *
 * Under `/o/<slug>`: `/console/...` goes to the hub's admin port at `/admin/...`; the relay WebSocket is joined to the
 * hub's; the management paths are refused here (the master checks its hubs in process); the rest goes to the public port.
 * A suspended organisation answers 403, one whose hub is not running 503, and an unknown or unfinished one 404.
 */
class MasterFrontDoor(
    private val store: MasterStore,
    private val runtimes: TenantRuntimeManager,
    private val proxy: TenantProxy,
    private val addresses: ClientAddressResolver,
    private val publicUrl: String,
    private val inviteSigningFingerprints: List<String>,
    private val listing: OrgListing,
    /** §8.2: 60 list requests a minute per client address. */
    private val listLimiter: TokenBucketLimiter = TokenBucketLimiter(capacity = 60, refillPerSecond = 1.0),
    /** §8.2: 120 logo requests a minute per client address. */
    private val logoLimiter: TokenBucketLimiter = TokenBucketLimiter(capacity = 120, refillPerSecond = 2.0),
) {
    private val log = LoggerFactory.getLogger(MasterFrontDoor::class.java)
    private val consoleEntry = ConsoleEntry(store, addresses, publicUrl)
    private val publicHost: String = URI.create(publicUrl).let { u -> u.host + if (u.port > 0) ":${u.port}" else "" }

    fun install(app: Application) {
        app.installRequestPathGuard()
        app.install(WebSockets) {
            pingPeriod = RELAY_PING_MS.milliseconds
            timeout = RELAY_PONG_TIMEOUT_MS.milliseconds
            maxFrameSize = HubContract.MAX_FRAME_BYTES.toLong()
            masking = false
        }
        app.routing {
            get(HubContract.PATH_HEALTH) {
                val status = if (runtimes.anyDegraded()) "degraded" else "ok"
                call.respondText("{\"status\":\"$status\"}", ContentType.Application.Json)
            }
            inviteWebRoutes(this, inviteSigningFingerprints)
            consoleEntry.install(this)
            get(HubContract.PATH_ORGS) {
                if (!call.withinLimit(listLimiter, addresses)) return@get
                val params = call.request.queryParameters
                val limit = params["limit"]?.let { it.toIntOrNull() ?: -1 }
                val page = try {
                    withContext(Dispatchers.IO) { listing.search(params["q"], params["cursor"], limit) }
                } catch (e: OrgListing.BadQuery) {
                    call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, "The ${e.field} parameter is not valid.")
                    return@get
                }
                call.respondJson(page)
            }
            get("${HubContract.PATH_ORGS}/{slug}/logo") {
                if (!call.withinLimit(logoLimiter, addresses)) return@get
                val logo = withContext(Dispatchers.IO) { listing.logo(call.parameters["slug"].orEmpty()) }
                    ?: return@get call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, NOT_FOUND)
                // The app uses the bytes only when their SHA-256 is the signed entry's logoSha256, so the route needs no signature.
                val etag = "\"${logo.sha256}\""
                call.response.header(HttpHeaders.ETag, etag)
                call.response.header(HttpHeaders.CacheControl, "public, max-age=86400")
                call.response.header("X-Content-Type-Options", "nosniff")
                if (call.request.header(HttpHeaders.IfNoneMatch) == etag) return@get call.respond(HttpStatusCode.NotModified)
                call.respondBytes(logo.png, ContentType.Image.PNG)
            }
            get("${HubContract.PATH_ORGS}/{slug}") {
                if (!call.withinLimit(listLimiter, addresses)) return@get
                val entry = withContext(Dispatchers.IO) { listing.entry(call.parameters["slug"].orEmpty()) }
                if (entry == null) {
                    call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, NOT_FOUND)
                } else {
                    call.respondJson(entry)
                }
            }
            route("/o/{slug}") {
                webSocket(HubContract.PATH_RELAY) {
                    val slug = call.parameters["slug"].orEmpty()
                    val org = withContext(Dispatchers.IO) { store.orgBySlug(slug) }
                    val runtime = org?.takeIf { it.status == OrgStatus.ACTIVE }?.let { runtimes.running(it.orgId) }
                    if (org == null || runtime == null) {
                        close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "unavailable"))
                        return@webSocket
                    }
                    proxy.relay(this, org.publicPort, HubContract.PATH_RELAY, forwarded(call, slug))
                }
                handle { forward(call) }
                route("{...}") { handle { forward(call) } }
            }
            route("{...}") {
                handle { call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, NOT_FOUND) }
            }
        }
    }

    private suspend fun forward(call: ApplicationCall) {
        // The path the guard canonicalised (REV-02) is the one every check below reads and the one the hub receives.
        val match = PREFIX.matchEntire(call.canonicalPath())
        val slug = match?.groupValues?.get(1)
        val org = slug?.let { withContext(Dispatchers.IO) { store.orgBySlug(it) } }
        if (match == null || org == null || org.status == OrgStatus.PROVISIONING) {
            call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, NOT_FOUND)
            return
        }
        if (org.status == OrgStatus.SUSPENDED) {
            call.respondError(HttpStatusCode.Forbidden, HubErrorCodes.ERR_FORBIDDEN, MasterStrings.ORG_SUSPENDED)
            return
        }
        if (runtimes.running(org.orgId) == null) {
            call.respondError(HttpStatusCode.ServiceUnavailable, HubErrorCodes.ERR_UNAVAILABLE, MasterStrings.ORG_UNAVAILABLE)
            return
        }
        val path = match.groupValues[2].ifEmpty { "/" }
        if (MANAGEMENT.any { path == it || path.startsWith("$it/") } || path == "/admin" || path.startsWith("/admin/")) {
            call.respondError(HttpStatusCode.NotFound, HubErrorCodes.ERR_NOT_FOUND, NOT_FOUND)
            return
        }
        val query = call.request.uri.substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }
        // The canonical path drops a trailing slash, but a hub tells `/admin` (a redirect to its page) from `/admin/` (the
        // page): without the slash `/o/<slug>/console/` redirected to itself. Only the slash is kept; the checks above read
        // the canonical path.
        val slash = if (path != "/" && call.request.local.uri.substringBefore('?').endsWith("/")) "/" else ""
        val (port, target) = if (path == CONSOLE || path.startsWith("$CONSOLE/")) {
            org.adminPort to "/admin" + path.removePrefix(CONSOLE) + slash + query
        } else {
            org.publicPort to path + slash + query
        }
        try {
            proxy.forward(call, port, target, forwarded(call, org.slug))
        } catch (e: UpstreamException) {
            log.warn("master.proxy org={} result=upstream_failed error={}", org.orgId, e.cause?.javaClass?.simpleName)
            call.respondError(HttpStatusCode.BadGateway, HubErrorCodes.ERR_UNAVAILABLE, MasterStrings.ORG_UNAVAILABLE)
        }
    }

    private fun forwarded(call: ApplicationCall, slug: String) = Forwarded(
        clientIp = addresses.clientIp(call),
        proto = if (addresses.isHttps(call, directTls = false)) "https" else "http",
        host = publicHost,
        prefix = "/o/$slug",
    )

    companion object {
        private val PREFIX = Regex("^/o/([a-z0-9-]{3,32})(/.*)?$")
        private const val CONSOLE = "/console"
        private const val NOT_FOUND = "Not found."

        /** Paths a hub guards with its management token; the front door never forwards them (§7.6). */
        private val MANAGEMENT = listOf("${HubContract.PATH_HEALTH}/detail", "/metrics")

        /** The hub's relay WebSocket settings (`RelayPolicy` defaults, `FlashServerEngine`), so both hops behave alike. */
        const val RELAY_PING_MS: Long = 15_000L
        const val RELAY_PONG_TIMEOUT_MS: Long = 30_000L
    }
}
