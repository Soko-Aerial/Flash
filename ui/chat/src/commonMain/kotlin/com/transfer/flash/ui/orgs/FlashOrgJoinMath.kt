@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import androidx.compose.runtime.Immutable
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.orgs.OrgJoinEvent
import com.transfer.flash.core.enterprise.orgs.OrgJoinFailure
import com.transfer.flash.core.enterprise.orgs.OrgJoinFlow
import com.transfer.flash.core.enterprise.orgs.OrgJoinState
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.ui.hub.FlashHubMath

/** What the Settings card (and, for [Kind.WAITING], the chat-list banner) shows for the join request (UI-080). */
@Immutable
public data class FlashOrgCardUi(
    val kind: Kind,
    val title: String,
    val line: String?,
    val slug: String,
    val logoSha256: String?,
    /** The card's button: [FlashOrgJoinCopy.OJR_CANCEL] while waiting, [FlashOrgJoinCopy.OJR_DISMISS] after an outcome. */
    val actionLabel: String?,
) {
    public enum class Kind {
        /** A request is waiting (or being enrolled): the banner shows it too. */
        WAITING,

        /** An outcome the person has not dismissed yet. */
        OUTCOME,
    }
}

/** The pure decisions of the organisation onboarding screens (UI-080, `docs/ui/org-onboarding.md`). */
public object FlashOrgJoinMath {
    /** §11.3: the search waits this long after the last keystroke. */
    public const val SEARCH_DEBOUNCE_MS: Long = 300L

    /** The next page loads when fewer than this many rows are left below the last visible one. */
    public const val LOAD_MORE_THRESHOLD: Int = 5

    /** What the search field accepts: the master refuses a longer query. */
    public const val MAX_QUERY_CHARS: Int = 64

    /** §11.3: the chooser shows once, after the splash, to a device with no organisation and no request, when a master exists. */
    public fun shouldShowChooser(
        masterConfigured: Boolean,
        chooserSeen: Boolean,
        enrolled: Boolean,
        hasPendingRequest: Boolean,
        splashSettled: Boolean,
    ): Boolean = masterConfigured && !chooserSeen && !enrolled && !hasPendingRequest && splashSettled

    /** The name field's error, or null when the name is usable. An untouched empty field shows no error. */
    public fun nameError(name: String, touched: Boolean): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty() && !touched) return null
        val ok = trimmed.isNotEmpty() && HubNames.codePointCount(trimmed) <= OrgJoinFlow.MAX_NAME_CODE_POINTS
        return if (ok) null else FlashOrgJoinCopy.OJR_NAME_INVALID
    }

    /** Code points in the note as it will be sent (trimmed). */
    public fun noteCount(note: String): Int = HubNames.codePointCount(note.trim())

    public fun noteTooLong(note: String): Boolean = noteCount(note) > OrgJoinFlow.MAX_NOTE_CODE_POINTS

    /** The sheet's button is enabled only for a valid request, while nothing is sending, from a device in no organisation (D-2). */
    public fun canSubmit(name: String, note: String, sending: Boolean, currentOrg: String?): Boolean =
        !sending && currentOrg == null && OrgJoinFlow.isValidRequest(name.trim(), note.trim())

    /** The sentence for a request that did not go through. */
    public fun failureText(failure: OrgJoinFailure, org: String, currentOrg: String?): String = when (failure) {
        OrgJoinFailure.SEND_FAILED -> FlashOrgJoinCopy.OJR_SEND_FAILED
        OrgJoinFailure.REFUSED -> FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_REFUSED, org)
        OrgJoinFailure.ALREADY_MEMBER -> FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_ALREADY_MEMBER, org)
        OrgJoinFailure.ALREADY_WAITING -> FlashOrgJoinCopy.OJR_ALREADY_WAITING
        OrgJoinFailure.NOT_LISTED -> FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_NOT_LISTED, org)
        OrgJoinFailure.TOO_MANY -> FlashOrgJoinCopy.OJR_TOO_MANY
        OrgJoinFailure.ALREADY_IN_ORG -> FlashOrgJoinCopy.alreadyInOrg(currentOrg ?: org)
        OrgJoinFailure.ENROLL_FAILED -> FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_ENROLL_FAILED, org)
        OrgJoinFailure.ENROLL_LOST -> FlashOrgJoinCopy.OJR_ENROLL_LOST
        OrgJoinFailure.STORAGE_FAILED -> FlashOrgJoinCopy.OJR_STORAGE_FAILED
    }

    /** The card for [state], or null when there is nothing to show (idle, sending, cancelled, enrolled, a sheet-only failure). */
    public fun card(state: OrgJoinState, nowMs: Long): FlashOrgCardUi? = when (state) {
        is OrgJoinState.Pending -> waiting(state.join.orgName, state.join.slug, state.join.logoSha256, state.join.createdAtMs, nowMs, true)
        is OrgJoinState.Enrolling -> waiting(state.join.orgName, state.join.slug, state.join.logoSha256, state.join.createdAtMs, nowMs, false)
        is OrgJoinState.Failed -> if (state.failure == OrgJoinFailure.ENROLL_LOST) {
            FlashOrgCardUi(
                FlashOrgCardUi.Kind.OUTCOME, FlashOrgJoinCopy.OJR_ENROLL_LOST, null, "", null, FlashOrgJoinCopy.OJR_DISMISS,
            )
        } else {
            state.join?.let { join ->
                if (state.failure == OrgJoinFailure.ENROLL_FAILED) {
                    FlashOrgCardUi(
                        FlashOrgCardUi.Kind.WAITING, FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_ENROLL_FAILED, join.orgName), null,
                        join.slug, join.logoSha256, FlashOrgJoinCopy.OJR_CANCEL,
                    )
                } else {
                    waiting(join.orgName, join.slug, join.logoSha256, join.createdAtMs, nowMs, true)
                }
            }
        }
        is OrgJoinState.Rejected -> FlashOrgCardUi(
            FlashOrgCardUi.Kind.OUTCOME, FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_REJECTED, state.orgName),
            state.reason?.let(FlashOrgJoinCopy::rejectedReason), "", null, FlashOrgJoinCopy.OJR_DISMISS,
        )
        is OrgJoinState.Expired -> FlashOrgCardUi(
            FlashOrgCardUi.Kind.OUTCOME, FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_EXPIRED, state.orgName), null, "", null,
            FlashOrgJoinCopy.OJR_DISMISS,
        )
        OrgJoinState.Idle, is OrgJoinState.Submitting, is OrgJoinState.Enrolled, is OrgJoinState.Cancelled -> null
    }

    private fun waiting(org: String, slug: String, logo: String?, createdAtMs: Long, nowMs: Long, cancellable: Boolean) =
        FlashOrgCardUi(
            FlashOrgCardUi.Kind.WAITING,
            FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_PENDING_TITLE, org),
            FlashOrgJoinCopy.sentAgo(FlashHubMath.relativeTime(createdAtMs, nowMs)),
            slug,
            logo,
            if (cancellable) FlashOrgJoinCopy.OJR_CANCEL else null,
        )

    /** A notification's title and body for [event]. */
    public fun notification(event: OrgJoinEvent): Pair<String, String?> = when (event) {
        is OrgJoinEvent.Accepted -> FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_ACCEPTED, event.orgName) to FlashOrgJoinCopy.OJR_ACCEPTED_BODY
        is OrgJoinEvent.Rejected ->
            FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_REJECTED, event.orgName) to event.reason?.let(FlashOrgJoinCopy::rejectedReason)
        is OrgJoinEvent.Expired -> FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_EXPIRED, event.orgName) to null
    }

    /** True when the list should ask for its next page. */
    public fun shouldLoadMore(lastVisibleIndex: Int, rowCount: Int, hasMore: Boolean, loading: Boolean): Boolean =
        hasMore && !loading && rowCount > 0 && lastVisibleIndex >= rowCount - LOAD_MORE_THRESHOLD

    /** The letter of the logo fallback tile: the first letter or digit of [name], upper-cased, or "?" when there is none. */
    public fun initial(name: String): String {
        val first = name.trim().firstOrNull { it.isLetterOrDigit() } ?: return "?"
        return first.uppercase()
    }
}
