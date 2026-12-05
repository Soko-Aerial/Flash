@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.hub

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.core.messaging.model.HubPersonUi
import com.transfer.flash.ui.theme.FlashSpacing

/** Connection wording is independent of directory refresh: cached data does not mean a live connection. */
internal fun hubWorkspaceConnection(link: HubLinkState): String = when (link) {
    HubLinkState.ONLINE, HubLinkState.CERT_EXPIRING -> FlashHubCopy.OVERVIEW_CONNECTED
    HubLinkState.CONNECTING -> FlashHubCopy.WORKSPACE_CONNECTING
    HubLinkState.AUTHENTICATING -> FlashHubCopy.WORKSPACE_SIGNING_IN
    HubLinkState.CERT_EXPIRED -> FlashHubCopy.WORKSPACE_EXPIRED
    HubLinkState.SERVER_MISMATCH -> FlashHubCopy.WORKSPACE_ATTENTION
    HubLinkState.REVOKED -> FlashHubCopy.WORKSPACE_REMOVED
    HubLinkState.NOT_ENROLLED -> FlashHubCopy.WORKSPACE_UNENROLLED
    HubLinkState.DISCONNECTED, HubLinkState.OFFLINE -> FlashHubCopy.OVERVIEW_OFFLINE
}

/** Scrollable list padding that clears the floating bottom navigation capsule when [bottomInset] > 0. */
internal fun hubContentPadding(bottomInset: Dp = 0.dp): PaddingValues =
    PaddingValues(bottom = FlashSpacing.space16 + bottomInset.coerceAtLeast(0.dp))

/** Prevents flashing unfiltered [allPeople] while async people search results ([searchHits]) are still loading. */
internal fun resolveHubPeopleForScreen(
    searching: Boolean,
    searchHits: List<HubPersonUi>?,
    allPeople: List<HubPersonUi>,
): List<HubPersonUi> = if (searching) searchHits.orEmpty() else allPeople
