@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.font.FontWeight
import com.transfer.flash.core.enterprise.HubLinkState
import com.transfer.flash.core.messaging.model.HubSyncStatus
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIconSpec
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/** One line of the status page: an icon in a tone medallion, the topic, the plain-language value. Tone is never colour alone. */
internal data class FlashHubStatusRow(
    val icon: FlashIconSpec,
    val title: String,
    val value: String,
    val tone: HubTone,
)

/**
 * The rows of the Hub status page, built only from what the screen already knows (link, last sync, lease, clock). Pure, so
 * the wording and tones are unit-tested without composing.
 */
internal fun hubStatusRows(data: FlashHubScreenData): List<FlashHubStatusRow> {
    val state = data.state
    val online = data.link == HubLinkState.ONLINE || data.link == HubLinkState.CERT_EXPIRING
    val server = FlashHubStatusRow(
        icon = FlashIcons.Relay,
        title = FlashHubCopy.STATUS_SERVER,
        value = hubWorkspaceConnection(data.link),
        tone = if (online) HubTone.SUCCESS else HubTone.NEUTRAL,
    )
    val age = state.lastSyncedAtMs?.let { FlashHubMath.relativeTime(it, data.nowMs) }
    val directory = when {
        age == null -> FlashHubStatusRow(FlashIcons.Group, FlashHubCopy.STATUS_DIRECTORY, FlashHubCopy.STATUS_NEVER_SYNCED, HubTone.NEUTRAL)
        state.syncStatus == HubSyncStatus.FAILED_OFFLINE || state.syncStatus == HubSyncStatus.FAILED_OTHER ->
            FlashHubStatusRow(FlashIcons.Group, FlashHubCopy.STATUS_DIRECTORY, FlashHubCopy.statusShowing(age), HubTone.WARNING)
        else -> FlashHubStatusRow(FlashIcons.Group, FlashHubCopy.STATUS_DIRECTORY, FlashHubCopy.statusUpdated(age), HubTone.SUCCESS)
    }
    val days = FlashHubVisualMath.leaseDaysLeft(state.lease, data.nowMs)
    val trust = FlashHubStatusRow(
        icon = FlashIcons.Encryption,
        title = FlashHubCopy.STATUS_TRUST,
        value = when (days) {
            null -> FlashHubCopy.STATUS_NO_LEASE
            0 -> FlashHubCopy.STATUS_LEASE_ENDED
            else -> FlashHubCopy.statusLeaseDays(days)
        },
        tone = FlashHubVisualMath.leaseTone(state.lease, data.nowMs).hubTone(),
    )
    val clock = FlashHubStatusRow(
        icon = FlashIcons.Clock,
        title = FlashHubCopy.STATUS_CLOCK,
        value = if (state.clockWrong) FlashHubCopy.STRIP_CLOCK_WRONG else FlashHubCopy.STATUS_CLOCK_OK,
        tone = if (state.clockWrong) HubTone.WARNING else HubTone.SUCCESS,
    )
    return listOf(server, directory, trust, clock)
}

/**
 * The Hub status sheet (Hub v4 screen 8): the state in one large line with its dot and age, the four rows in one card (the
 * tone is the icon tile and the words, never colour alone), the plain explanation of offline trust, and Refresh.
 */
@Composable
internal fun FlashHubStatusContent(
    data: FlashHubScreenData,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    val rows = hubStatusRows(data)
    val line = FlashHubLineMath.lineState(data.state, data.link, data.nowMs)
    val status = FlashHubLineMath.status(data.state, data.link, data.nowMs)
    Column(modifier = modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = HUB_LIST_MARGIN + 4.dp).padding(top = 4.dp)
                .semantics(mergeDescendants = true) { contentDescription = "${FlashHubCopy.STATUS_TITLE}: ${status.text}" },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlashText(FlashHubCopy.STATUS_TITLE.uppercase(), modifier = Modifier.semantics { heading() }, style = type.eyebrow, color = colors.textTertiary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HubStatusDot(line)
                FlashText(
                    status.word,
                    style = type.headingMedium.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            status.detail?.let { FlashText(it.replaceFirstChar { c -> c.uppercaseChar() }, style = type.bodyDefault, color = colors.textSecondary) }
        }
        Column(Modifier.padding(top = 16.dp)) {
            rows.forEachIndexed { index, row -> HubStatusRowView(row, hubRowPos(index, rows.size), Modifier.hubStagger(index + 1, "hub-status")) }
        }
        FlashText(
            FlashHubCopy.WHY_BODY,
            modifier = Modifier.padding(horizontal = HUB_LIST_MARGIN + 4.dp).padding(top = 12.dp),
            style = hubLineStyle(),
            color = colors.textSecondary,
        )
        FlashHubWideButton(
            label = if (data.state.isRefreshing) FlashHubCopy.REFRESHING else FlashHubCopy.STATUS_REFRESH,
            onClick = onRefresh,
            enabled = !data.state.isRefreshing,
            icon = FlashIcons.Retry,
            primary = false,
            modifier = Modifier.fillMaxWidth().padding(horizontal = HUB_LIST_MARGIN).padding(top = 16.dp),
        )
    }
}

/** 10dp dot before the state word: online green, attention amber, offline grey, never synced a ring. Decoration. */
@Composable
private fun HubStatusDot(line: FlashHubLineState) {
    val colors = FlashTheme.colors
    val fill = when (line) {
        FlashHubLineState.CONNECTED, FlashHubLineState.UPDATING -> colors.statusOnline
        FlashHubLineState.ATTENTION -> colors.accentSecondary
        FlashHubLineState.OFFLINE, FlashHubLineState.REMOVED -> colors.textTertiary
        FlashHubLineState.NEVER -> null
    }
    Box(
        Modifier.size(10.dp).clip(CircleShape)
            .then(if (fill != null) Modifier.background(fill) else Modifier.border(1.5.dp, colors.textTertiary, CircleShape)),
    )
}

@Composable
private fun HubStatusRowView(row: FlashHubStatusRow, pos: HubRowPos, modifier: Modifier = Modifier) {
    val colors = FlashTheme.colors
    val tint = row.tone.color()
    Row(
        modifier = modifier
            .hubCardRow(pos, HUB_LIST_MARGIN, colors.backgroundSurfaceSubtle)
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) { contentDescription = "${row.title}: ${row.value}" }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FlashHubIconTile(row.icon, size = 36.dp, tint = tint, wash = tint.copy(alpha = 0.12f))
        Column(Modifier.weight(1f)) {
            FlashText(row.title, style = hubLineStyle(), color = colors.textSecondary, maxLines = 1)
            FlashText(
                row.value,
                style = FlashTheme.typography.bodyEmphasis.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = colors.textPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
