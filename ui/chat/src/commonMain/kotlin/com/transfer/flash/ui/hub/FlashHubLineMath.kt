@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.hub

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.core.messaging.model.HubSyncStatus
import com.transfer.flash.core.messaging.model.HubUiState
import com.transfer.flash.ui.settings.FlashHubStatusMath

/**
 * What the Line on the Hub front page draws (`docs/ui/hub-v3-redesign.md`, "The Line"). Every state also has words in the
 * status row beside it: the colour and dash pattern are never the only signal.
 */
public enum class FlashHubLineState {
    /** Solid wire: connected and up to date. */
    CONNECTED,

    /** Solid wire with a travelling light: a refresh, a first load or a reconnect is running. */
    UPDATING,

    /** Dotted grey wire: offline, or the last update failed; cached information is shown. */
    OFFLINE,

    /** Dotted attention wire: colleague trust, the clock, the identity or the sign-in needs the person. */
    ATTENTION,

    /** Faint dots and a dashed hub ring: nothing was ever loaded. */
    NEVER,

    /** A broken wire: the organisation removed this device. */
    REMOVED,
}

/** The trailing control of the status row. */
public enum class FlashHubLineTrailing { REFRESH, RETRY, NONE }

/** The status row under the Line: [word] in emphasis, then the optional [detail], then the trailing control. */
public data class FlashHubLineStatus(
    public val word: String,
    public val detail: String?,
    public val trailing: FlashHubLineTrailing,
) {
    /** The whole row as one sentence, for the row's single accessibility label. */
    public val text: String get() = if (detail == null) word else "$word · $detail"
}

/** Pure rules of the Line, its status row and the attention note. Same inputs as [FlashHubMath.strip]. */
public object FlashHubLineMath {

    public fun lineState(state: HubUiState, link: HubLinkState, nowMs: Long): FlashHubLineState {
        if (link == HubLinkState.REVOKED) return FlashHubLineState.REMOVED
        if (!state.enrolled || link == HubLinkState.NOT_ENROLLED) return FlashHubLineState.NEVER
        if (needsAttention(state, link, nowMs)) return FlashHubLineState.ATTENTION
        return connectivity(state, link)
    }

    /** The row under the Line. For [FlashHubLineState.ATTENTION] it still describes the connection; the note says why. */
    public fun status(state: HubUiState, link: HubLinkState, nowMs: Long): FlashHubLineStatus {
        val age = state.lastSyncedAtMs?.let { FlashHubMath.relativeTime(it, nowMs) }
        return when (lineState(state, link, nowMs)) {
            FlashHubLineState.REMOVED -> FlashHubLineStatus(FlashHubCopy.WORKSPACE_REMOVED, null, FlashHubLineTrailing.NONE)
            FlashHubLineState.ATTENTION -> when (link) {
                HubLinkState.CERT_EXPIRED -> FlashHubLineStatus(FlashHubCopy.WORKSPACE_EXPIRED, showing(age), FlashHubLineTrailing.RETRY)
                HubLinkState.SERVER_MISMATCH -> FlashHubLineStatus(FlashHubCopy.WORKSPACE_ATTENTION, showing(age), FlashHubLineTrailing.RETRY)
                else -> connectionStatus(connectivity(state, link), state, link, age)
            }
            else -> connectionStatus(lineState(state, link, nowMs), state, link, age)
        }
    }

    /**
     * The sentence under the status row, only for trust, clock and identity (design "Attention note"). Unlike the old strip it is
     * not hidden by an offline state: an attention Line always has its reason in words, except for the sign-in states, whose
     * status word already is the reason.
     */
    public fun attentionNote(state: HubUiState, link: HubLinkState, nowMs: Long): FlashHubStrip? {
        if (link == HubLinkState.REVOKED || !state.enrolled) return null
        if (state.clockWrong) return FlashHubStrip(FlashHubCopy.STRIP_CLOCK_WRONG, FlashHubStripTone.WARNING)
        if (state.identityMismatch) {
            return FlashHubStrip(
                FlashHubStatusMath.orgTrustStatusText(FlashHubStatusMath.OrgTrustState.IdentityMismatch),
                FlashHubStripTone.WARNING,
            )
        }
        return when (val trust = trust(state, nowMs)) {
            is FlashHubStatusMath.OrgTrustState.Expired ->
                if (state.syncStatus == HubSyncStatus.NEVER) null
                else FlashHubStrip(FlashHubCopy.STRIP_LEASE_EXPIRED, FlashHubStripTone.WARNING, FlashHubStripAction.WHY)
            is FlashHubStatusMath.OrgTrustState.Expiring ->
                FlashHubStrip(FlashHubStatusMath.orgTrustStatusText(trust), FlashHubStripTone.WARNING, FlashHubStripAction.WHY)
            else -> null
        }
    }

    /** The one information sentence the Line keeps from the old strip: an older server without offline colleague chat. */
    public fun infoNote(state: HubUiState, link: HubLinkState): String? =
        if (state.enrolled && link != HubLinkState.REVOKED && state.syncStatus == HubSyncStatus.UNSUPPORTED) FlashHubCopy.STRIP_UNSUPPORTED else null

    private fun needsAttention(state: HubUiState, link: HubLinkState, nowMs: Long): Boolean =
        link == HubLinkState.CERT_EXPIRED || link == HubLinkState.SERVER_MISMATCH || attentionNote(state, link, nowMs) != null

    private fun trust(state: HubUiState, nowMs: Long): FlashHubStatusMath.OrgTrustState = FlashHubStatusMath.orgTrustState(
        lease = state.lease,
        clockOk = true,
        hubSupports = true,
        identityMismatch = false,
        nowMs = nowMs,
    )

    private fun isOnline(link: HubLinkState): Boolean = link == HubLinkState.ONLINE || link == HubLinkState.CERT_EXPIRING

    /** The Line ignoring attention: the same first-load rule as [FlashHubMath.mode]. */
    private fun connectivity(state: HubUiState, link: HubLinkState): FlashHubLineState {
        val connecting = link == HubLinkState.CONNECTING || link == HubLinkState.AUTHENTICATING
        if (state.isRefreshing || connecting) return FlashHubLineState.UPDATING
        val neverLoaded = state.lastSyncedAtMs == null && state.peopleCount == 0
        if (neverLoaded) {
            val awaitingFirstSync = state.syncStatus == HubSyncStatus.NEVER && isOnline(link)
            return if (awaitingFirstSync) FlashHubLineState.UPDATING else FlashHubLineState.NEVER
        }
        val failed = state.syncStatus == HubSyncStatus.FAILED_OFFLINE || state.syncStatus == HubSyncStatus.FAILED_OTHER
        return if (!isOnline(link) || failed) FlashHubLineState.OFFLINE else FlashHubLineState.CONNECTED
    }

    private fun connectionStatus(line: FlashHubLineState, state: HubUiState, link: HubLinkState, age: String?): FlashHubLineStatus =
        when (line) {
            FlashHubLineState.UPDATING -> FlashHubLineStatus(
                if (link == HubLinkState.CONNECTING || link == HubLinkState.AUTHENTICATING) hubWorkspaceConnection(link) else FlashHubCopy.REFRESHING,
                showing(age),
                FlashHubLineTrailing.REFRESH,
            )
            FlashHubLineState.NEVER -> {
                val enrolled = state.enrolled && link != HubLinkState.NOT_ENROLLED
                FlashHubLineStatus(
                    if (enrolled) FlashHubCopy.STATUS_NEVER_SYNCED else FlashHubCopy.WORKSPACE_UNENROLLED,
                    null,
                    if (enrolled) FlashHubLineTrailing.RETRY else FlashHubLineTrailing.NONE,
                )
            }
            FlashHubLineState.OFFLINE -> FlashHubLineStatus(
                if (state.syncStatus == HubSyncStatus.FAILED_OTHER && isOnline(link)) FlashHubCopy.STRIP_UPDATE_FAILED else FlashHubCopy.OVERVIEW_OFFLINE,
                showing(age),
                FlashHubLineTrailing.RETRY,
            )
            else -> FlashHubLineStatus(FlashHubCopy.OVERVIEW_CONNECTED, age?.let { "updated $it" }, FlashHubLineTrailing.REFRESH)
        }

    private fun showing(age: String?): String? = age?.let { "showing information from $it" }
}
