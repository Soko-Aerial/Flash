package com.transfer.flash.ui.orgs

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.hub.FlashHubContentMaxWidth
import com.transfer.flash.ui.hub.FlashHubIconTile
import com.transfer.flash.ui.hub.FlashHubWideButton
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * The first-run question (UI-080): does this device belong to an organisation? Three equal answers; each one is final for
 * the chooser (the host sets `org_chooser_seen`), and system Back counts as [onLater].
 */
@Composable
public fun FlashOrgChooserScreen(
    onFind: () -> Unit,
    onInvite: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    Box(
        modifier
            .fillMaxSize()
            .background(colors.backgroundApp)
            .pointerInput(Unit) { detectTapGestures {} }
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = FlashHubContentMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FlashHubIconTile(FlashIcons.Hub, size = 56.dp)
            Spacer(Modifier.height(24.dp))
            FlashText(
                FlashOrgJoinCopy.ORGCHOOSER_TITLE,
                modifier = Modifier.semantics { heading() },
                style = FlashTheme.typography.headingLarge,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            FlashText(
                FlashOrgJoinCopy.ORGCHOOSER_BODY,
                style = FlashTheme.typography.bodyDefault,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlashHubWideButton(FlashOrgJoinCopy.ORGCHOOSER_FIND, onFind, Modifier.fillMaxWidth(), icon = FlashIcons.Search)
                FlashHubWideButton(FlashOrgJoinCopy.ORGCHOOSER_INVITE, onInvite, Modifier.fillMaxWidth(), primary = false)
                FlashHubWideButton(FlashOrgJoinCopy.ORGCHOOSER_LATER, onLater, Modifier.fillMaxWidth(), primary = false)
            }
        }
    }
}
