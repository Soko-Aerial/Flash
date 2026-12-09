package com.transfer.flash.server.master

import com.transfer.flash.server.http.ClientAddressResolver
import com.transfer.flash.server.http.ConsoleSecurityHeaders
import com.transfer.flash.server.http.CsrfGuard
import com.transfer.flash.server.http.TokenBucketLimiter
import com.transfer.flash.server.http.receiveBoundedText
import com.transfer.flash.server.http.withinLimit
import com.transfer.flash.server.text.ConsoleEmail
import com.transfer.flash.server.text.HtmlText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodeURLParameter
import io.ktor.http.parseQueryString
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The front door's `/console` page (MASTER-MULTITENANT-PLAN §10.3): one email field that sends an administrator to their
 * organisation's console. A known address answers `303` to `<public>/o/<slug>/console/#/login?email=...`; anything else
 * shows the page again with `console_email_unknown`.
 *
 * This tells whoever asks whether an address has a console account somewhere on this master. That is the accepted
 * trade-off of ADR-397 (an administrator needs no organisation address to remember); it is bounded by 10 lookups a minute
 * per client address and the page names no organisation. The form must come from this page (`Origin` and `Sec-Fetch-Site`).
 */
class ConsoleEntry(
    private val store: MasterStore,
    private val addresses: ClientAddressResolver,
    private val publicUrl: String,
    /** §10.3: 10 lookups a minute per client address. */
    private val limiter: TokenBucketLimiter = TokenBucketLimiter(capacity = 10, refillPerSecond = 10.0 / 60.0),
) {
    fun install(route: Route) {
        route.get(PATH) { call.page(HttpStatusCode.OK, email = "", error = null) }
        route.get(STYLE_PATH) {
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.respondText(STYLE, ContentType.Text.CSS)
        }
        route.post(PATH) {
            if (!call.withinLimit(limiter, addresses)) return@post
            val verdict = CsrfGuard.check(
                call.request.httpMethod, call.request.header(HttpHeaders.Origin), call.request.header("Sec-Fetch-Site"),
                call.request.header(HttpHeaders.Host), publicUrl, csrfToken = null, sessionToken = null, requireToken = false,
            )
            if (verdict != CsrfGuard.Verdict.OK) return@post call.page(HttpStatusCode.Forbidden, email = "", error = CsrfGuard.MESSAGE)
            val body = call.receiveBoundedText(MAX_FORM_BYTES) ?: return@post
            val typed = parseQueryString(body)["email"].orEmpty().take(MAX_EMAIL_CHARS)
            val email = ConsoleEmail.normalize(typed)
                ?: return@post call.page(HttpStatusCode.OK, typed, MasterStrings.EMAIL_INVALID)
            val org = withContext(Dispatchers.IO) { store.consoleLoginOrg(email)?.let(store::org) }
            if (org == null || org.status == OrgStatus.PROVISIONING || org.status == OrgStatus.DELETED) {
                return@post call.page(HttpStatusCode.OK, typed, MasterStrings.CONSOLE_EMAIL_UNKNOWN)
            }
            // 303, so the browser follows with a GET (§10.3).
            call.response.header(HttpHeaders.Location, loginUrl(publicUrl, org.slug, email))
            call.respond(HttpStatusCode.SeeOther)
        }
    }

    private suspend fun ApplicationCall.page(status: HttpStatusCode, email: String, error: String?) {
        for ((name, value) in ConsoleSecurityHeaders.ALL) response.header(name, value)
        response.header(HttpHeaders.CacheControl, "no-store")
        respondText(html(email, error), ContentType.Text.Html.withParameter("charset", "utf-8"), status)
    }

    companion object {
        const val PATH: String = "/console"
        const val STYLE_PATH: String = "/console/entry.css"
        private const val MAX_FORM_BYTES = 2048
        private const val MAX_EMAIL_CHARS = 254

        /** The organisation console's sign-in page with the address filled in. */
        fun loginUrl(publicUrl: String, slug: String, email: String): String =
            "${publicUrl.trimEnd('/')}/o/$slug/console/#/login?email=${email.encodeURLParameter()}"

        fun html(email: String, error: String?): String {
            val title = HtmlText.escape(MasterStrings.CONSOLE_ENTRY_TITLE)
            val errorBlock = error?.let { "<p class=\"error\" role=\"alert\" id=\"email-error\">${HtmlText.escape(it)}</p>" }.orEmpty()
            val described = if (error != null) " aria-describedby=\"email-error\" aria-invalid=\"true\"" else ""
            return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>$title</title>
<link rel="stylesheet" href="$STYLE_PATH">
</head>
<body>
<main>
<h1>$title</h1>
<form method="post" action="$PATH" novalidate>
<label for="email">${HtmlText.escape(MasterStrings.CONSOLE_ENTRY_EMAIL)}</label>
<input id="email" name="email" type="email" autocomplete="email" required maxlength="$MAX_EMAIL_CHARS" value="${HtmlText.escape(email)}"$described autofocus>
$errorBlock
<button type="submit">${HtmlText.escape(MasterStrings.CONSOLE_ENTRY_NEXT)}</button>
</form>
</main>
</body>
</html>
"""
        }

        private const val STYLE = """:root{color-scheme:light dark;font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:Canvas;color:CanvasText}
main{width:min(100% - 2rem,24rem)}
h1{font-size:1.375rem;font-weight:600;margin:0 0 1.5rem}
form{display:flex;flex-direction:column;gap:.5rem}
label{font-size:.875rem;font-weight:500}
input{font:inherit;padding:.625rem .75rem;border:1px solid GrayText;border-radius:.5rem;background:Field;color:FieldText}
input:focus-visible,button:focus-visible{outline:2px solid Highlight;outline-offset:2px}
.error{margin:0;color:#b3261e;font-size:.875rem}
@media (prefers-color-scheme:dark){.error{color:#f2b8b5}}
button{margin-top:.75rem;font:inherit;font-weight:600;padding:.625rem;border:0;border-radius:.5rem;background:#0b6e6e;color:#fff;cursor:pointer}
button:hover{background:#095959}
"""
    }
}
