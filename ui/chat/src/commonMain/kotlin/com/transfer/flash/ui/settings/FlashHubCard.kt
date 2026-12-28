@file:OptIn(FlashInternalApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.transfer.flash.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.enterprise.HubStatus
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import kotlinx.coroutines.delay

/** A clock for relative texts ("Trying again in 20 seconds"). Ticks every second, and only while [active]. */
@Composable
internal fun rememberHubNow(active: Boolean): State<Long> = produceState(initialValue = SystemTimeSource.nowMs(), active) {
    value = SystemTimeSource.nowMs()
    while (active) {
        delay(1_000L)
        value = SystemTimeSource.nowMs()
    }
}

/** The coloured dot at the end of a status row. The words beside it always say the same thing. */
@Composable
private fun HubStatusDot(dot: FlashHubDot) {
    val colors = FlashTheme.colors
    val dotColor by animateColorAsState(
        when (dot) {
            FlashHubDot.GOOD -> colors.statusOnline
            FlashHubDot.PROGRESS -> colors.accentFill
            FlashHubDot.WARNING -> colors.statusTransfer
            FlashHubDot.BAD -> colors.textError
            FlashHubDot.NEUTRAL -> colors.statusOffline
        },
        label = "hubDot",
    )
    Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
}

/** The organisation's name and the live state of the hub link. */
@Composable
internal fun FlashHubStatusRow(status: HubStatus, nowMs: Long) {
    SettingsRow(
        id = FlashSettingId.HUB_CONNECTION,
        title = status.hubName.ifBlank { "Organisation hub" },
        subtitle = FlashHubStatusMath.statusText(status, nowMs),
        onClick = null,
        trailing = { HubStatusDot(FlashHubStatusMath.dot(status)) },
    )
}

/** Plan B Phase B3: whether colleagues can be trusted without pairing, and until when. */
@Composable
internal fun FlashOrgTrustStatusRow(
    state: FlashHubStatusMath.OrgTrustState,
    formatDate: (Long) -> String = { FlashHubStatusMath.formatEpochDate(it) },
) {
    SettingsRow(
        id = FlashSettingId.HUB_TRUST,
        title = FlashSettingId.HUB_TRUST.title,
        subtitle = FlashHubStatusMath.orgTrustStatusText(state, formatDate),
        onClick = null,
        trailing = { HubStatusDot(FlashHubStatusMath.orgTrustDot(state)) },
    )
}

/** A short banner for a state that needs the user (revoked, expiring, offline ...). */
@Composable
internal fun FlashHubBannerCard(
    banner: FlashHubBanner,
    onPrimary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FlashTheme.colors
    val severe = banner.kind != com.transfer.flash.core.enterprise.HubLinkState.OFFLINE
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FlashShapes.radius20))
            .background(colors.backgroundSurface)
            .padding(FlashSpacing.space16)
            .semantics(mergeDescendants = false) { },
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(
            text = banner.title,
            style = FlashTheme.typography.bodyEmphasis,
            color = if (severe) colors.textError else colors.textPrimary,
        )
        FlashText(text = banner.body, style = FlashTheme.typography.metadataDefault, color = colors.textSecondary)
        if (banner.primary != FlashHubBannerAction.NONE) {
            Row(horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
                HubCardActionChip(
                    label = banner.primaryLabel,
                    emphasized = true,
                    onClickLabel = banner.primaryLabel,
                    onClick = onPrimary,
                )
                if (banner.dismissible) {
                    HubCardActionChip(
                        label = "Dismiss",
                        emphasized = false,
                        onClickLabel = "Dismiss",
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
}

/** The long-press sheet: everything technical about the link, in plain labels. */
@Composable
internal fun FlashHubDetailDialog(status: HubStatus, nowMs: Long, onClose: () -> Unit, sealing: FlashHubSealingUi? = null) {
    val colors = FlashTheme.colors
    FlashConfirmHost(
        onDismiss = onClose,
        containerColor = colors.backgroundSurface,
        title = { FlashText(text = "Connection details", style = FlashTheme.typography.headingMedium, color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
                for (line in FlashHubStatusMath.detailLines(status, nowMs, sealing)) {
                    Column {
                        FlashText(text = line.label, style = FlashTheme.typography.metadataDefault, color = colors.textTertiary)
                        FlashText(text = line.value, style = FlashTheme.typography.bodyDefault, color = colors.textPrimary)
                    }
                }
            }
        },
        confirmButton = {
            FlashSettingsTextButton(label = "Close", color = colors.textLink, onClick = onClose)
        },
        dismissButton = {},
    )
}

/** Shown before readable content may travel through the hub: the user must understand the hub can read it. */
@Composable
internal fun FlashHubContentDisclosureDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    val colors = FlashTheme.colors
    FlashConfirmHost(
        onDismiss = onCancel,
        containerColor = colors.backgroundSurface,
        title = { FlashText(text = "Let the hub read these messages?", style = FlashTheme.typography.headingMedium, color = colors.textPrimary) },
        text = { FlashText(text = FlashHubStatusMath.CONTENT_VIA_HUB_DISCLOSURE, style = FlashTheme.typography.bodyDefault, color = colors.textSecondary) },
        confirmButton = {
            FlashSettingsTextButton(label = "Allow", color = colors.textLink, onClick = onConfirm)
        },
        dismissButton = {
            FlashSettingsTextButton(label = "Not now", color = colors.textSecondary, onClick = onCancel)
        },
    )
}

/** Offer after enrolling again with the same organisation: link the groups that were linked before. */
@Composable
internal fun FlashHubRelinkOffer(count: Int, onRestore: () -> Unit, onForget: () -> Unit) {
    val colors = FlashTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FlashShapes.radius20))
            .background(colors.backgroundSurface)
            .padding(FlashSpacing.space16),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(text = FlashHubStatusMath.relinkOfferText(count), style = FlashTheme.typography.bodyDefault, color = colors.textPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space8)) {
            HubCardActionChip(
                label = "Restore",
                emphasized = true,
                onClickLabel = "Restore groups",
                onClick = onRestore,
            )
            HubCardActionChip(
                label = "No thanks",
                emphasized = false,
                onClickLabel = "Not now",
                onClick = onForget,
            )
        }
    }
}

@Composable
private fun HubCardActionChip(
    label: String,
    emphasized: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
) {
    val colors = FlashTheme.colors
    Box(
        modifier = Modifier
            .heightIn(min = FlashDimensions.minTouchTarget)
            .clip(FlashShapes.chip)
            .then(if (emphasized) Modifier.background(colors.accentFill.copy(alpha = 0.14f)) else Modifier)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space8),
        contentAlignment = Alignment.Center,
    ) {
        FlashText(
            text = label,
            style = FlashTheme.typography.metadataEmphasis,
            color = if (emphasized) colors.textLink else colors.textSecondary,
        )
    }
}
