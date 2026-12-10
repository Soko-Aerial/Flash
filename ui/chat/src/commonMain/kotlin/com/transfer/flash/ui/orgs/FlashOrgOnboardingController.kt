@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.enterprise.orgs.OrgJoinCancelOutcome
import com.transfer.flash.core.enterprise.orgs.OrgJoinFailure
import com.transfer.flash.core.enterprise.orgs.OrgJoinState
import com.transfer.flash.core.enterprise.orgs.OrgListing
import com.transfer.flash.core.enterprise.orgs.OrgOnboarding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What Settings → Enterprise & Organization shows for joining an organisation (UI-080). Null rows are hidden. */
@Immutable
public data class FlashOrgSettingsUi(
    /** The request's card, or null when there is none to show. */
    val card: FlashOrgCardUi?,
    /** The organisation the card is about (for the logo's letter). */
    val cardOrgName: String,
    /** A cancel is in flight: the card's button is disabled. */
    val cardBusy: Boolean,
    /** "Find an organisation" is offered: the build has a list, the device is in no organisation and nothing is waiting. */
    val canFind: Boolean,
)

/**
 * The screens' side of organisation onboarding, shared by Android and desktop (UI-080): which page is open, the sheet's
 * sending/error state and the card's cancel. Everything durable is in [OrgOnboarding]'s flow; this only holds what the
 * screens show between taps, so a process restart loses nothing but an open page.
 */
@Stable
public class FlashOrgOnboardingController(
    public val onboarding: OrgOnboarding,
    private val scope: CoroutineScope,
) {
    /** The list page is open. */
    public var listOpen: Boolean by mutableStateOf(false)
        private set

    /** The list was opened from the chooser, so Back returns there. */
    public var listFromChooser: Boolean by mutableStateOf(false)
        private set

    /** The organisation whose join sheet is open. */
    public var selected: OrgListing? by mutableStateOf(null)
        private set

    public var sending: Boolean by mutableStateOf(false)
        private set

    /** The sheet's error line: the sentence of the last refusal. */
    public var sheetError: String? by mutableStateOf(null)
        private set

    public var cancelBusy: Boolean by mutableStateOf(false)
        private set

    /** An invite link that arrived while a request waits; the layer asks before it is used (`ojr_pending_vs_invite`). */
    public var inviteWhilePending: String? by mutableStateOf(null)
        private set

    public val list: FlashOrgListController = FlashOrgListController(scope) { query, cursor -> onboarding.directory.search(query, cursor) }

    public val logoFiles: FlashOrgLogoFiles = { slug, sha -> onboarding.logoFile(slug, sha) }

    public fun openList(fromChooser: Boolean) {
        listFromChooser = fromChooser
        listOpen = true
        list.refresh()
    }

    /** Back from the list. Returns true when the chooser should show again (the list came from there). */
    public fun closeList(): Boolean {
        listOpen = false
        selected = null
        scope.launch { onboarding.flushLogos() }
        return listFromChooser
    }

    public fun openSheet(org: OrgListing) {
        selected = org
        sheetError = null
    }

    public fun closeSheet() {
        if (sending) return
        selected = null
        sheetError = null
    }

    /** Sends the request for the open sheet. On success the sheet and the list close and the card takes over. */
    public fun submit(name: String, note: String, currentOrg: String?) {
        val org = selected ?: return
        if (!FlashOrgJoinMath.canSubmit(name, note, sending, currentOrg)) return
        sending = true
        sheetError = null
        scope.launch {
            val result = onboarding.flow.submit(org, name, note)
            sending = false
            when (result) {
                is OrgJoinState.Pending -> {
                    selected = null
                    listOpen = false
                }
                is OrgJoinState.Failed -> sheetError = FlashOrgJoinMath.failureText(result.failure, org.name, currentOrg)
                else -> Unit
            }
        }
    }

    /** The card's button: **Cancel request** while waiting, **Dismiss** after an outcome. */
    public fun cardAction(onCancelFailed: (String) -> Unit) {
        val state = onboarding.flow.state.value
        val waiting = state is OrgJoinState.Pending ||
            (state is OrgJoinState.Failed && state.join != null && state.failure != OrgJoinFailure.STORAGE_FAILED)
        scope.launch {
            if (!waiting) {
                onboarding.flow.dismissOutcome()
                return@launch
            }
            cancelBusy = true
            val outcome = onboarding.flow.cancel()
            cancelBusy = false
            if (outcome == OrgJoinCancelOutcome.OFFLINE) onCancelFailed(FlashOrgJoinCopy.OJR_CANCEL_FAILED)
        }
    }

    /**
     * True when [link] may be used to enrol now. While a request waits it is held instead and the layer asks whether to
     * cancel the request for it, so an invite link never silently strands a request (or the other way round).
     */
    public fun admitInvite(link: String): Boolean {
        if (onboarding.flow.pending.value == null) return true
        inviteWhilePending = link
        return false
    }

    /** **Use invite link**: the request is cancelled (or forgotten when the hub cannot be reached), then [enrol] runs. */
    public fun useHeldInvite(enrol: (String) -> Unit) {
        val link = inviteWhilePending ?: return
        inviteWhilePending = null
        scope.launch {
            onboarding.flow.abandonForInvite()
            enrol(link)
        }
    }

    /** **Keep waiting**: the link is dropped. */
    public fun dropHeldInvite() {
        inviteWhilePending = null
    }

    /** The Settings rows for [state], given whether the device is enrolled. */
    public fun settings(state: OrgJoinState, enrolled: Boolean, nowMs: Long): FlashOrgSettingsUi {
        val card = FlashOrgJoinMath.card(state, nowMs)
        val orgName = when (state) {
            is OrgJoinState.Pending -> state.join.orgName
            is OrgJoinState.Enrolling -> state.join.orgName
            is OrgJoinState.Failed -> state.join?.orgName.orEmpty()
            else -> ""
        }
        return FlashOrgSettingsUi(
            card = card,
            cardOrgName = orgName,
            cardBusy = cancelBusy,
            canFind = !enrolled && card?.kind != FlashOrgCardUi.Kind.WAITING,
        )
    }
}

/**
 * The Settings rows of [controller] for a device that is [enrolled] or not. Null when the build has no organisation list.
 * While a request waits the time is re-read every minute so "Sent X ago" moves; otherwise nothing ticks, so a host that calls
 * this high in its tree recomposes only when the request changes. Both hosts use this one function.
 */
@Composable
public fun rememberFlashOrgSettings(controller: FlashOrgOnboardingController?, enrolled: Boolean): FlashOrgSettingsUi? {
    if (controller == null) return null
    val state by controller.onboarding.flow.state.collectAsState()
    val waiting = state is OrgJoinState.Pending || state is OrgJoinState.Enrolling || state is OrgJoinState.Failed
    val nowMs by produceState(SystemTimeSource.nowMs(), waiting) {
        value = SystemTimeSource.nowMs()
        while (waiting) {
            delay(SENT_AGO_REFRESH_MS)
            value = SystemTimeSource.nowMs()
        }
    }
    return controller.settings(state, enrolled, nowMs)
}

private const val SENT_AGO_REFRESH_MS: Long = 60_000L
