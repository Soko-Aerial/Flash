package com.transfer.flash.server.admin

import com.transfer.flash.core.hubprotocol.HubErrorCodes
import com.transfer.flash.server.http.respondError
import com.transfer.flash.server.http.respondJson
import com.transfer.flash.server.tenancy.ListingState
import com.transfer.flash.server.text.OrgDescription
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route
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
