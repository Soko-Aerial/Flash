@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.ui.orgs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.ui.shims.FlashBackHandler
import com.transfer.flash.ui.theme.FlashTheme

/**
 * The organisation onboarding pages drawn over the app (UI-080): the first-run chooser, the list and the join sheet.
 * The host places it last in its root box, so the pages cover the shell, and supplies what only it knows.
 *
 * @param showChooser [FlashOrgJoinMath.shouldShowChooser] for this start; the chooser opens when it turns true.
 * @param onChooserAnswered persists `org_chooser_seen`; called once by whichever of the three answers is taken.
 * @param onInvite opens the existing invite-link enrolment dialog.
 * @param currentOrg the organisation this device is in, or null (D-2: the sheet then offers Leave).
 * @param onLeave takes the person to the host's existing unenrol row (Settings → Enterprise & Organization).
 * @param onUseInvite enrols with an invite link held while a request waited, after the request was cancelled.
 */
@Composable
public fun FlashOrgOnboardingLayer(
    controller: FlashOrgOnboardingController,
    showChooser: Boolean,
    onChooserAnswered: () -> Unit,
    onInvite: () -> Unit,
    deviceName: String,
    currentOrg: String?,
    onLeave: () -> Unit,
    onUseInvite: (String) -> Unit,
) {
    var chooserOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showChooser) { if (showChooser) chooserOpen = true }
    val motion = FlashTheme.motion

    val notNow = {
        chooserOpen = false
        onChooserAnswered()
    }
    AnimatedVisibility(
        visible = chooserOpen && !controller.listOpen,
        enter = fadeIn(tween(motion.normalMillis)),
        exit = fadeOut(tween(motion.fastMillis)),
    ) {
        FlashBackHandler(onBack = notNow)
        FlashOrgChooserScreen(
            onFind = {
                chooserOpen = false
                onChooserAnswered()
                controller.openList(fromChooser = true)
            },
            onInvite = {
                chooserOpen = false
                onChooserAnswered()
                onInvite()
            },
            onLater = notNow,
        )
    }

    if (controller.listOpen) {
        val state by controller.list.state.collectAsState()
        val back = { if (controller.closeList()) chooserOpen = true }
        FlashBackHandler(enabled = controller.selected == null, onBack = back)
        FlashOrgListScreen(
            state = state,
            onQueryChange = controller.list::setQuery,
            onRetry = controller.list::retry,
            onLoadMore = controller.list::loadMore,
            onOpen = controller::openSheet,
            onBack = back,
            logoFiles = controller.logoFiles,
        )
    }

    if (controller.inviteWhilePending != null) {
        FlashOrgInviteVsPendingDialog(
            orgName = controller.onboarding.flow.pending.collectAsState().value?.orgName.orEmpty(),
            onUseInvite = { controller.useHeldInvite(onUseInvite) },
            onKeepWaiting = controller::dropHeldInvite,
        )
    }

    controller.selected?.let { org ->
        FlashOrgJoinSheet(
            org = org,
            deviceName = deviceName,
            currentOrg = currentOrg,
            sending = controller.sending,
            error = controller.sheetError,
            onSubmit = { name, note -> controller.submit(name, note, currentOrg) },
            onLeave = {
                controller.closeSheet()
                onLeave()
            },
            onDismiss = controller::closeSheet,
            logoFiles = controller.logoFiles,
        )
    }
}
