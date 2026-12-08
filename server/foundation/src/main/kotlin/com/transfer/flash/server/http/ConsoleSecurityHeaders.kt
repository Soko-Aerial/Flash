package com.transfer.flash.server.http

/**
 * The security headers of a browser console: the hub's (`AdminSecurityHeaders`, ADR-125) and the master's (§7.7). One
 * definition, so the two consoles cannot drift apart.
 */
object ConsoleSecurityHeaders {
    /** Scripts, styles, images, fonts and connections only from the console's own origin. */
    const val CSP: String =
        "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; " +
            "form-action 'self'; frame-ancestors 'none'; base-uri 'none'"

    const val PERMISSIONS_POLICY: String =
        "accelerometer=(), autoplay=(), bluetooth=(), camera=(), display-capture=(), geolocation=(), gyroscope=(), hid=(), " +
            "magnetometer=(), microphone=(), midi=(), payment=(), serial=(), usb=(), xr-spatial-tracking=()"

    /** Header name to value. `Cache-Control` is chosen per response (`no-store`, or `no-cache` with an ETag for assets). */
    val ALL: List<Pair<String, String>> = listOf(
        "Content-Security-Policy" to CSP,
        "X-Content-Type-Options" to "nosniff",
        "Referrer-Policy" to "no-referrer",
        "Cross-Origin-Opener-Policy" to "same-origin",
        "Cross-Origin-Resource-Policy" to "same-origin",
        "Permissions-Policy" to PERMISSIONS_POLICY,
        "X-Frame-Options" to "DENY",
    )
}
