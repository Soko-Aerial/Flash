package com.transfer.flash.ui.orgs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.hub.FlashHubIconTile
import com.transfer.flash.ui.hub.FlashHubSmallButton
import com.transfer.flash.ui.hub.HUB_LIST_MARGIN
import com.transfer.flash.ui.hub.HubRowPos
import com.transfer.flash.ui.hub.HubShapes
import com.transfer.flash.ui.hub.hubCardRow
import com.transfer.flash.ui.hub.hubClickable
import com.transfer.flash.ui.hub.hubLineStyle
import com.transfer.flash.ui.hub.hubTitleStyle
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.settings.FlashSettingsTextButton
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * The join request's card in Settings → Enterprise & Organization (UI-080): a request waiting, or an outcome until it is
 * dismissed. [onAction] is **Cancel request** for [FlashOrgCardUi.Kind.WAITING] and **Dismiss** for an outcome; [busy]
 * disables it while a cancel is in flight.
 */
@Composable
public fun FlashOrgPendingCard(
    card: FlashOrgCardUi,
    orgName: String,
    onAction: () -> Unit,
    logoFiles: FlashOrgLogoFiles,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    margin: Dp = HUB_LIST_MARGIN,
    cardColor: Color = FlashTheme.colors.backgroundSurface,
) {
    val colors = FlashTheme.colors
    Row(
        modifier
            .hubCardRow(HubRowPos.SINGLE, margin, cardColor)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (card.kind == FlashOrgCardUi.Kind.WAITING) {
            FlashOrgLogo(orgName, card.slug, card.logoSha256, logoFiles)
        } else {
            FlashHubIconTile(FlashIcons.Hub)
        }
        Column(
            Modifier.weight(1f).semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(card.title, card.line).joinToString(", ")
            },
        ) {
            FlashText(card.title, style = hubTitleStyle(), color = colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            card.line?.let { FlashText(it, style = hubLineStyle(), color = colors.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
        card.actionLabel?.let { label -> FlashHubSmallButton(label, onAction, enabled = !busy) }
    }
}

/**
 * The chat list's slim banner for a waiting request (UI-080): a dot and `ojr_pending_title`, the whole row a button that
 * opens Settings → Enterprise. Shown only for [FlashOrgCardUi.Kind.WAITING]; it grows in and out with the standard motion.
 */
@Composable
public fun FlashOrgPendingBanner(
    card: FlashOrgCardUi?,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = FlashTheme.motion
    val shown = card?.takeIf { it.kind == FlashOrgCardUi.Kind.WAITING }
    AnimatedVisibility(
        visible = shown != null,
        modifier = modifier,
        enter = expandVertically(tween(motion.normalMillis)) + fadeIn(tween(motion.normalMillis)),
        exit = shrinkVertically(tween(motion.normalMillis)) + fadeOut(tween(motion.normalMillis)),
    ) {
        val colors = FlashTheme.colors
        val title = shown?.title.orEmpty()
        Row(
            Modifier
                .padding(horizontal = HUB_LIST_MARGIN, vertical = 4.dp)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(HubShapes.control)
                .background(colors.backgroundSurfaceSubtle)
                .hubClickable(onClick = onOpen)
                .semantics(mergeDescendants = true) { contentDescription = "$title, ${FlashOrgJoinCopy.OJR_BANNER_OPEN}" }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accentFill))
            FlashText(title, modifier = Modifier.weight(1f), style = FlashTheme.typography.bodyDefault, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The invite-link-while-waiting question (UI-080): **Use invite link** cancels the request and enrols with the link,
 * **Keep waiting** drops the link.
 */
@Composable
public fun FlashOrgInviteVsPendingDialog(
    orgName: String,
    onUseInvite: () -> Unit,
    onKeepWaiting: () -> Unit,
) {
    val colors = FlashTheme.colors
    FlashConfirmHost(
        onDismiss = onKeepWaiting,
        containerColor = colors.backgroundSurface,
        title = {
            FlashText(FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_PENDING_TITLE, orgName), style = FlashTheme.typography.headingMedium, color = colors.textPrimary)
        },
        text = {
            FlashText(
                FlashOrgJoinCopy.withOrg(FlashOrgJoinCopy.OJR_PENDING_VS_INVITE, orgName),
                style = FlashTheme.typography.bodyDefault,
                color = colors.textSecondary,
            )
        },
        confirmButton = { FlashSettingsTextButton(label = FlashOrgJoinCopy.OJR_USE_INVITE, color = colors.textLink, onClick = onUseInvite) },
        dismissButton = { FlashSettingsTextButton(label = FlashOrgJoinCopy.OJR_KEEP_WAITING, color = colors.textSecondary, onClick = onKeepWaiting) },
    )
}
