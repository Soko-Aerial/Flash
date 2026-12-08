package com.transfer.flash.server.admin

import com.transfer.flash.server.http.BaselineHeaders
import com.transfer.flash.server.http.StaticAssets
import com.transfer.flash.server.http.canonicalPath
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

/*
 * The static admin console (ADR-125): a dependency-free single page application served from the hub's own classpath
 * (`admin-ui/`), no build step, no CDN, no request to any other origin. This file holds the three pieces that make that
 * safe: the security headers every console response carries, the static asset handler (whitelisted names, ETags, no
 * directory listing, no traversal) and the routes (`/admin/` shell, assets under `/admin/ui/`, legacy URL redirects).
 */

/** The security headers of the console (and of the public enrolment landing page). One definition, asserted by tests. */
object AdminSecurityHeaders {
    /** The exact Content-Security-Policy: scripts, styles, images, fonts and connections only from the hub's own origin. */
    const val CSP: String =
        "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; " +
            "form-action 'self'; frame-ancestors 'none'; base-uri 'none'"

    const val PERMISSIONS_POLICY: String =
        "accelerometer=(), autoplay=(), bluetooth=(), camera=(), display-capture=(), geolocation=(), gyroscope=(), hid=(), " +
            "magnetometer=(), microphone=(), midi=(), payment=(), serial=(), usb=(), xr-spatial-tracking=()"

    /** Header name to value, applied to every response whose path is [covers]. `Cache-Control` is separate: see [CACHE_NO_STORE]. */
    val ALL: List<Pair<String, String>> = listOf(
        "Content-Security-Policy" to CSP,
        "X-Content-Type-Options" to "nosniff",
        "Referrer-Policy" to "no-referrer",
        "Cross-Origin-Opener-Policy" to "same-origin",
        "Cross-Origin-Resource-Policy" to "same-origin",
        "Permissions-Policy" to PERMISSIONS_POLICY,
        "X-Frame-Options" to "DENY",
    )

    const val CACHE_NO_STORE: String = StaticAssets.CACHE_NO_STORE

    /** Assets are revalidated with their ETag on every use (cheap on a LAN, and an upgrade is never stale). */
    const val CACHE_REVALIDATE: String = StaticAssets.CACHE_REVALIDATE

    /** True for the paths this policy covers: the console, and the public enrolment landing page with its assets. */
    fun covers(path: String): Boolean =
        path == "/admin" || path.startsWith("/admin/") || path == "/enroll" || path.startsWith("/enroll-assets/") ||
            path.startsWith("/invite/")
}

/**
 * Application plugin: adds [AdminSecurityHeaders] to EVERY response under the console (success, redirect, 304, 4xx, 5xx, status pages) and
 * defaults `Cache-Control` to `no-store` where the handler did not choose another value (static assets choose `no-cache` + ETag).
 */
val AdminConsoleHeaders = createApplicationPlugin("AdminConsoleHeaders") {
    onCall { call ->
        // REV-02: the decision reads the canonical path (decoded once), never the raw one, and EVERY other response of the
        // hub still gets the baseline set (nosniff, a closed CSP, no framing) and no-store.
        if (AdminSecurityHeaders.covers(call.canonicalPath())) {
            AdminSecurityHeaders.ALL.forEach { (k, v) -> if (!call.response.headers.contains(k)) call.response.headers.append(k, v) }
        } else {
            BaselineHeaders.apply(call)
        }
    }
    onCallRespond { call, _ ->
        if (!call.response.headers.contains(HttpHeaders.CacheControl)) {
            call.response.headers.append(HttpHeaders.CacheControl, AdminSecurityHeaders.CACHE_NO_STORE)
        }
    }
}

/**
 * The console routes: `GET /admin` redirects to `/admin/` (the shell, `no-store`), `GET /admin/ui/{path...}` serves the assets, and the old
 * server-rendered URLs (`/admin/login`, `/admin/dashboard`, ...) redirect into the new shell. Everything else under `/admin/` that no
 * other route handles is a 404. The listener policy applies: on a listener that may not serve the console every one of these answers 404.
 *
 * The routes are always `/admin`: a master's proxy maps its `/o/<slug>/console/...` onto them (M2). What the browser is told,
 * though, uses [AdminWeb.consoleBasePath]: the shell carries it as `<html data-base="...">`, its asset links are relative to the
 * shell's own address, and every redirect `Location` starts with it.
 */
fun Route.adminConsoleRoutes(web: AdminWeb, assets: StaticAssets = StaticAssets("admin-ui")) {
    val base = web.consoleBasePath
    val shell = StaticAssets.Render("data-base=$base") { bytes -> withDataBase(bytes, base) }
    route("/admin") {
        get {
            if (!web.listenerAllowed(call)) return@get call.notFoundText()
            call.respondRedirect("$base/", permanent = false)
        }
        get("/") {
            if (!web.listenerAllowed(call)) return@get call.notFoundText()
            assets.respond(call, listOf("index.html"), AdminSecurityHeaders.CACHE_NO_STORE, shell)
        }
        get("/ui/{path...}") {
            if (!web.listenerAllowed(call)) return@get call.notFoundText()
            assets.respond(call, call.parameters.getAll("path").orEmpty())
        }
        for ((old, fragment) in LEGACY_REDIRECTS) {
            get(old) {
                if (!web.listenerAllowed(call)) return@get call.notFoundText()
                call.respondRedirect("$base/$fragment", permanent = false)
            }
        }
    }
}

/** Old server-rendered console URLs and the shell fragment each now opens (appended to `<consoleBasePath>/`). */
private val LEGACY_REDIRECTS = mapOf(
    "/login" to "",
    "/setup" to "#/setup",
    "/dashboard" to "#/overview",
    "/departments" to "#/organization",
    "/groups" to "#/organization",
    "/invites" to "#/invites",
    "/audit" to "#/audit",
)

/**
 * Adds `data-base="<base>"` to the shell's `<html>` element, which the console scripts read for their API and storage names.
 * [base] matches the base-path pattern checked by `ServerConfig` (lowercase letters, digits, `-` and `/`), so it needs no escaping.
 */
internal fun withDataBase(html: ByteArray, base: String): ByteArray {
    require(Regex("^(/[a-z0-9-]+)+$").matches(base)) { "not a console base path: '$base'" }
    val text = String(html, Charsets.UTF_8)
    val tag = "<html "
    val at = text.indexOf(tag)
    check(at >= 0 && text.indexOf(tag, at + 1) < 0) { "the console shell must have exactly one '<html ' element" }
    return (text.substring(0, at + tag.length) + "data-base=\"$base\" " + text.substring(at + tag.length)).toByteArray(Charsets.UTF_8)
}

private suspend fun ApplicationCall.notFoundText() = respondText("Not found.", ContentType.Text.Plain, HttpStatusCode.NotFound)
