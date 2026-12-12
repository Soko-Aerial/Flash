package com.transfer.flash.server.auth

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.server.http.ClientAddressResolver
import com.transfer.flash.server.http.HubPrincipalAttribute
import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.http.MESSAGE_AUTH_REQUIRED
import com.transfer.flash.server.http.canonicalPath
import com.transfer.flash.server.http.HubPrincipalResolver
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.tooManyRequests
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call

/**
 * Every route under `/api/v1` needs a valid bearer token EXCEPT the few a device must reach before it has one
 * (SEC-03): enrol, renew, the auth challenge and verify, the hub info and the root-signed revocation list (a revoked
 * device has no token and must still be able to confirm its revocation; ADR-124). The gate also rate limits by principal
 * (authenticated) and by client address (everything without a valid token), and records the principal for the handlers.
 *
 * Handlers do NOT trust the gate alone: they call [requirePrincipal] too (defence in depth, and so a route mounted in a
 * test without the gate is still protected).
 */
class HubApiGate(
    private val resolver: HubPrincipalResolver,
    private val limits: HubRateLimits = HubRateLimits(),
    private val addresses: ClientAddressResolver = ClientAddressResolver(),
    private val publicPaths: Set<String> = DEFAULT_PUBLIC_PATHS,
    /**
     * Collections whose items are public too: `<prefix>/<one segment>` passes, nothing deeper. A hub its master runs adds the
     * join requests (MASTER-MULTITENANT-PLAN §9.2), whose caller has no certificate yet.
     */
    private val publicItemPrefixes: Set<String> = emptySet(),
) {
    fun isPublic(path: String): Boolean {
        val p = normalise(path)
        if (p in publicPaths) return true
        return publicItemPrefixes.any { prefix ->
            p.startsWith("$prefix/") && p.length > prefix.length + 1 && p.indexOf('/', prefix.length + 1) < 0
        }
    }

    /** Returns true when the call may proceed; responds and returns false otherwise. */
    suspend fun admit(call: ApplicationCall): Boolean {
        val path = call.canonicalPath()
        if (path != HubContract.PATH_API && !path.startsWith(HubContract.PATH_API + "/")) return true
        if (isPublic(path)) return true
        val principal = resolver.resolve(call)
        if (principal == null) {
            val ip = addresses.clientKey(call)
            if (!limits.unauthenticated.tryAcquire(ip)) {
                call.tooManyRequests(limits.unauthenticated.retryAfterSeconds(ip))
                return false
            }
            call.respondError(HttpStatusCode.Unauthorized, HubErrorCodes.ERR_AUTH, MESSAGE_AUTH_REQUIRED)
            return false
        }
        if (!limits.principal.tryAcquire(principal.deviceId)) {
            call.tooManyRequests(limits.principal.retryAfterSeconds(principal.deviceId))
            return false
        }
        call.attributes.put(HubPrincipalAttribute, principal)
        return true
    }

    companion object {
        val DEFAULT_PUBLIC_PATHS: Set<String> = setOf(
            HubContract.PATH_ENROLL,
            HubContract.PATH_ENROLL_RENEW,
            HubContract.PATH_AUTH_CHALLENGE,
            HubContract.PATH_AUTH_VERIFY,
            HubContract.PATH_HUB_INFO,
            HubContract.PATH_REVOCATIONS,
        )

        private fun normalise(path: String): String = if (path.length > 1) path.trimEnd('/') else path
    }
}

/** Installs [gate] in front of every route of the application. */
fun Application.installHubApiGate(gate: HubApiGate) {
    intercept(ApplicationCallPipeline.Plugins) {
        if (!gate.admit(call)) finish()
    }
}
