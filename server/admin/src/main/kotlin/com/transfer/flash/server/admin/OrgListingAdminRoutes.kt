package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.server.text.OrgDescription
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import java.io.IOException
import kotlinx.serialization.Serializable

/** What the console's "Organisation list" card shows (MASTER-MULTITENANT-PLAN §8.3). */
@Serializable
data class OrgListingSettingsDto(
    val allowedByMaster: Boolean,
    val listedByOrg: Boolean,
    val active: Boolean,
    val visible: Boolean,
    val description: String,
    val maxDescriptionChars: Int = OrgDescription.MAX_CODE_POINTS,
)

@Serializable
data class OrgListedBody(val listed: Boolean)

@Serializable
data class OrgDescriptionBody(val description: String)

/** The step-up targets of the two changes: the console confirms exactly the value it sends. */
internal object OrgListingTargets {
    fun listed(listed: Boolean) = "org.listed=$listed"
    fun description(text: String) = "org.description=$text"
}

internal const val MSG_DESCRIPTION_TOO_LONG = "The description is longer than ${OrgDescription.MAX_CODE_POINTS} characters."

/**
 * `GET|PUT /org/listing` and `PUT /org/description` (§8.3, D-6 switch 2): an organisation administrator lists the
 * organisation and writes its line in the list, through [AdminApiDeps.masterHooks]. Organisation scope only, each change
 * confirmed like any other setting. A standalone hub answers 404 on all three, and its console hides the card (D-12).
 * The operator's switch stays master-only: while it is off, switch 2 is stored but lists nothing.
 */
internal fun Route.orgListingRoutes(d: AdminApiDeps) {
    route("/org") {
        get("/listing") {
            call.orgAdminInMasterMode(d) ?: return@get
            call.respondJson(d.masterHooks.listingState().dto())
        }

        put("/listing") {
            val session = call.orgAdminInMasterMode(d) ?: return@put
            val b = call.body<OrgListedBody>() ?: return@put
            if (!call.stepUpOk(d, session, StepUpActions.SETTINGS_CHANGE, OrgListingTargets.listed(b.listed))) return@put
            d.masterHooks.setListedByOrg(b.listed)
            d.audit.log(session.username, "org.listing", "listed=${b.listed}")
            call.respondJson(d.masterHooks.listingState().dto())
        }

        put("/description") {
            val session = call.orgAdminInMasterMode(d) ?: return@put
            val b = call.body<OrgDescriptionBody>() ?: return@put
            val clean = OrgDescription.clean(b.description)
                ?: return@put call.respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_DESCRIPTION_TOO_LONG)
            if (!call.stepUpOk(d, session, StepUpActions.SETTINGS_CHANGE, OrgListingTargets.description(b.description))) return@put
            d.masterHooks.setDescription(clean)
            d.audit.log(session.username, "org.description", "length=${clean.codePointCount(0, clean.length)}")
            call.respondJson(d.masterHooks.listingState().dto())
        }
    }
}

/** What the console's logo card shows after a change: the stored logo's hash, or null when there is none. */
@Serializable
data class OrgLogoDto(val sha256: String?)

/**
 * `GET|PUT|DELETE /org/logo` (§10.7, D-18): an organisation administrator of a SIMPLE hub its master runs uploads, replaces or
 * removes the organisation's logo. The upload is `multipart/form-data` with one file part `logo`; [LogoImage] checks and
 * redraws it, and the master stores the result. `GET` serves the stored PNG to the console's preview.
 */
internal fun Route.orgLogoRoutes(d: AdminApiDeps) {
    route("/org/logo") {
        get {
            call.orgAdminInMasterMode(d) ?: return@get
            if (!call.simpleOnly(d)) return@get
            val logo = d.masterHooks.logo() ?: return@get call.notFound()
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.response.header("X-Content-Type-Options", "nosniff")
            call.respondBytes(logo.png, ContentType.Image.PNG)
        }

        put {
            val session = call.orgAdminInMasterMode(d) ?: return@put
            if (!call.simpleOnly(d)) return@put
            val upload = call.receiveLogoUpload() ?: return@put
            when (val outcome = LogoImage.normalize(upload)) {
                is LogoImage.Outcome.Refused -> call.refuseLogo(outcome.refusal)
                is LogoImage.Outcome.Normalized -> {
                    d.masterHooks.setLogo(outcome.png, outcome.sha256)
                    d.audit.log(session.username, "org.logo.set", "sha256=${outcome.sha256.take(12)}")
                    call.respondJson(OrgLogoDto(outcome.sha256))
                }
            }
        }

        delete {
            val session = call.orgAdminInMasterMode(d) ?: return@delete
            if (!call.simpleOnly(d)) return@delete
            if (d.masterHooks.removeLogo()) d.audit.log(session.username, "org.logo.remove", "")
            call.respondJson(OrgLogoDto(null))
        }
    }
}

/**
 * The bytes of the `logo` file part, or null after answering. The declared length is checked first, so an upload over the
 * limit is refused before any of it is read; the part itself is read to at most one byte over [LogoImage.MAX_BYTES].
 */
private suspend fun ApplicationCall.receiveLogoUpload(): ByteArray? {
    val declared = request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (declared == null) {
        respondError(HttpStatusCode.LengthRequired, HubErrorCodes.ERR_BAD_REQUEST, MSG_LOGO_FORM)
        return null
    }
    if (declared > LogoImage.MAX_BYTES + MULTIPART_OVERHEAD_BYTES) {
        refuseLogo(LogoImage.Refusal.TOO_BIG)
        return null
    }
    if (request.contentType().withoutParameters() != ContentType.MultiPart.FormData) {
        respondError(HttpStatusCode.UnsupportedMediaType, HubErrorCodes.ERR_BAD_REQUEST, MSG_LOGO_FORM)
        return null
    }
    var logo: ByteArray? = null
    var tooBig = false
    try {
        // Ktor applies this limit to every part, files included; the declared length already bounds the whole body.
        val parts = receiveMultipart(formFieldLimit = LogoImage.MAX_BYTES + MULTIPART_OVERHEAD_BYTES.toLong())
        var count = 0
        while (true) {
            val part = parts.readPart() ?: break
            try {
                count++
                if (count <= MAX_PARTS && logo == null && !tooBig && part is PartData.FileItem && part.name == "logo") {
                    val bytes = part.provider().readRemaining(LogoImage.MAX_BYTES + 1L).readByteArray()
                    if (bytes.size > LogoImage.MAX_BYTES) tooBig = true else logo = bytes
                }
            } finally {
                part.dispose()
            }
        }
    } catch (e: IOException) {
        respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_LOGO_FORM)
        return null
    }
    if (tooBig) {
        refuseLogo(LogoImage.Refusal.TOO_BIG)
        return null
    }
    if (logo == null) {
        respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, MSG_LOGO_FORM)
        return null
    }
    return logo
}

/** Every logo refusal is a 400 whose message is the plan's sentence; the console shows it next to the field. */
private suspend fun ApplicationCall.refuseLogo(refusal: LogoImage.Refusal) =
    respondError(HttpStatusCode.BadRequest, HubErrorCodes.ERR_BAD_REQUEST, refusal.message)

/** Room for the multipart boundaries and part headers around a logo of the largest size. */
private const val MULTIPART_OVERHEAD_BYTES = 16 * 1024

/** The form has one part; only the first few are looked at, the rest are skipped (the body is bounded by its length). */
private const val MAX_PARTS = 4

/** Not one of the plan's sentences: only a caller that is not the console sends a request without the `logo` file part. */
internal const val MSG_LOGO_FORM = "Send the logo as a multipart form with one file part named logo."

/** The session of an organisation-scope administrator on a hub run by a master; null after answering otherwise. */
internal suspend fun ApplicationCall.orgAdminInMasterMode(d: AdminApiDeps): AdminSession? {
    val session = adminSession(d) ?: return null
    if (!requireOrg(d.scopeOf(session))) return null
    if (d.masterHooks.orgId == null) {
        notFound()
        return null
    }
    return session
}

private fun ListingState.dto() = OrgListingSettingsDto(allowedByMaster, listedByOrg, active, visible, description)
