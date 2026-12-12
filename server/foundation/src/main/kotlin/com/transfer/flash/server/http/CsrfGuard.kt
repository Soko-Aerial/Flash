package com.transfer.flash.server.http

import io.ktor.http.HttpMethod
import java.net.URI
import java.security.MessageDigest

/**
 * Anti-CSRF checks for the console (SEC-13). Three independent layers:
 *  1. `SameSite=Strict` session cookie (set by the console);
 *  2. the request's `Sec-Fetch-Site` / `Origin` must show it came from the console itself;
 *  3. every state-changing JSON API call must carry the session's own CSRF token in `X-CSRF-Token`.
 */
object CsrfGuard {
    const val HEADER = "X-CSRF-Token"

    /** The error code and the sentence of a refused call (the hub console and the master console answer alike). */
    const val ERR_CODE = "ERR_CSRF"
    const val MESSAGE = "The request did not come from the console."

    enum class Verdict { OK, BAD_ORIGIN, BAD_TOKEN }

    private val SAFE = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)

    fun isSafe(method: HttpMethod): Boolean = method in SAFE

    /**
     * @param origin the request's `Origin` header or null; @param secFetchSite its `Sec-Fetch-Site` or null;
     * @param hostAuthority the `Host` header (`host[:port]`); @param externalUrl the configured public URL or null;
     * @param requireToken true for the JSON API (a matching [csrfToken] must be presented for [sessionToken]).
     */
    fun check(
        method: HttpMethod,
        origin: String?,
        secFetchSite: String?,
        hostAuthority: String?,
        externalUrl: String?,
        csrfToken: String?,
        sessionToken: String?,
        requireToken: Boolean,
    ): Verdict {
        if (isSafe(method)) return Verdict.OK
        if (secFetchSite != null && secFetchSite != "same-origin" && secFetchSite != "none") return Verdict.BAD_ORIGIN
        if (origin != null && !originAllowed(origin, hostAuthority, externalUrl)) return Verdict.BAD_ORIGIN
        if (requireToken) {
            if (csrfToken.isNullOrEmpty() || sessionToken.isNullOrEmpty()) return Verdict.BAD_TOKEN
            if (!MessageDigest.isEqual(csrfToken.toByteArray(), sessionToken.toByteArray())) return Verdict.BAD_TOKEN
        }
        return Verdict.OK
    }

    private fun originAllowed(origin: String, hostAuthority: String?, externalUrl: String?): Boolean {
        if (origin == "null") return false
        val authority = try {
            val uri = URI(origin)
            if (uri.host == null) return false
            if (uri.port == -1) uri.host else "${uri.host}:${uri.port}"
        } catch (_: Exception) {
            return false
        }
        if (hostAuthority != null && authority.equals(hostAuthority, ignoreCase = true)) return true
        val external = externalUrl?.let { runCatching { URI(it) }.getOrNull() }
        if (external?.host != null) {
            val ext = if (external.port == -1) external.host else "${external.host}:${external.port}"
            if (authority.equals(ext, ignoreCase = true)) return true
        }
        return false
    }
}
