@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.hub

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme

/**
 * The attention colour of the Line and its note: spark700 in light (4.71:1 on `backgroundApp`) and spark400 in dark. Light
 * `accentSecondary` is only 2.22:1 and is rejected by the design's contrast table. `statusTransfer` is exactly that pair, so the
 * port uses it instead of a new token (`docs/ui/hub-v3-redesign.md`, "Line colours").
 */
@Composable
internal fun hubAttentionColor(): Color = FlashTheme.colors.statusTransfer

/**
 * The Line: a 2dp wire from a filled node (this device, start edge) to an open node (the company hub, end edge). Decoration only:
 * the status row beside it says the same thing in words, so the drawing has no semantics.
 */
@Composable
internal fun FlashHubLine(state: FlashHubLineState, modifier: Modifier = Modifier) {
    val colors = FlashTheme.colors
    val motion = FlashTheme.motion
    val target = when (state) {
        FlashHubLineState.CONNECTED, FlashHubLineState.UPDATING -> colors.accentPrimary
        FlashHubLineState.OFFLINE -> colors.statusOffline
        FlashHubLineState.ATTENTION -> hubAttentionColor()
        FlashHubLineState.NEVER -> colors.borderStrong
        FlashHubLineState.REMOVED -> colors.textTertiary
    }
    val color by animateColorAsState(target, tween(motion.fastMillis), label = "hubLineColor")
    val ring = colors.backgroundApp
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // The travelling light exists only while a refresh runs and motion is allowed: no idle infinite transition.
    val light = if (state == FlashHubLineState.UPDATING && !motion.reduceMotion) {
        val t = rememberInfiniteTransition(label = "hubLineLight")
        t.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(LIGHT_PERIOD_MS, easing = LinearEasing), RepeatMode.Restart),
            label = "hubLineLightPhase",
        )
    } else {
        null
    }
    Box(
        modifier.fillMaxWidth().height(LINE_HEIGHT).clearAndSetSemantics { }.drawWithCache {
            val radius = NODE.toPx() / 2f
            val gap = NODE_GAP.toPx()
            val wire = WIRE.toPx()
            val cy = size.height / 2f
            val deviceX = if (rtl) size.width - radius else radius
            val hubX = if (rtl) radius else size.width - radius
            val dir = if (rtl) -1f else 1f
            val wireStart = deviceX + dir * (radius + gap)
            val wireEnd = hubX - dir * (radius + gap)
            val wireLeft = minOf(wireStart, wireEnd)
            val wireRight = maxOf(wireStart, wireEnd)
            val span = wireEnd - wireStart
            val dotted = when (state) {
                FlashHubLineState.OFFLINE, FlashHubLineState.ATTENTION ->
                    PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))
                FlashHubLineState.NEVER -> PathEffect.dashPathEffect(floatArrayOf(0.01f, 6.dp.toPx()))
                else -> null
            }
            val cap = if (state == FlashHubLineState.NEVER) StrokeCap.Round else StrokeCap.Butt
            val ringStroke = Stroke(
                width = 2.dp.toPx(),
                pathEffect = if (state == FlashHubLineState.NEVER) {
                    PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))
                } else null,
            )
            val halfLight = LIGHT.toPx() / 2f
            val lightBrush = light?.let {
                Brush.horizontalGradient(
                    listOf(Color.Transparent, ring.copy(alpha = 0.85f), Color.Transparent),
                    startX = -halfLight,
                    endX = halfLight,
                )
            }
            onDrawBehind {
                val wireColor = color
                if (state == FlashHubLineState.REMOVED) {
                    // Leave the middle 12% empty when access has been removed.
                    drawLine(wireColor, Offset(wireStart, cy), Offset(wireStart + span * 0.44f, cy), wire)
                    drawLine(wireColor, Offset(wireStart + span * 0.56f, cy), Offset(wireEnd, cy), wire)
                } else {
                    drawLine(wireColor, Offset(wireStart, cy), Offset(wireEnd, cy), wire, cap = cap, pathEffect = dotted)
                }
                if (lightBrush != null) {
                    // Move the cached gradient in draw space while keeping the light inside the wire.
                    val x = wireEnd - span * light.value
                    translate(left = x) {
                        drawLine(
                            lightBrush,
                            Offset(maxOf(-halfLight, wireLeft - x), cy),
                            Offset(minOf(halfLight, wireRight - x), cy),
                            wire,
                        )
                    }
                }
                drawCircle(wireColor, radius, Offset(deviceX, cy))
                drawCircle(ring, radius, Offset(hubX, cy))
                drawCircle(wireColor, radius - ringStroke.width / 2f, Offset(hubX, cy), style = ringStroke)
            }
        },
    )
}

/**
 * The words under the Line. The row is one button that opens Hub status; the trailing control refreshes, or offers Retry when
 * offline or in attention. While a refresh runs the icon turns into the busy mark and says "Updating…".
 */
@Composable
internal fun FlashHubStatusRow(
    status: FlashHubLineStatus,
    refreshing: Boolean,
    onStatus: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    firstLoad: Boolean = false,
) {
    val colors = FlashTheme.colors
    val type = FlashTheme.typography
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.weight(1f).heightIn(min = STATUS_ROW_MIN)
                .hubInkClickable(onClick = onStatus)
                .semantics(mergeDescendants = true) {
                    contentDescription = "${status.word}${status.detail?.let { ", $it" } ?: ""}. ${FlashHubCopy.STATUS_OPEN}"
                    liveRegion = LiveRegionMode.Polite
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            FlashText(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = type.metadataEmphasis.fontWeight, color = colors.textPrimary)) { append(status.word) }
                    status.detail?.let { append(" · "); append(it) }
                },
                style = type.metadataDefault,
                color = colors.textSecondary,
            )
        }
        when (status.trailing) {
            FlashHubLineTrailing.REFRESH -> FlashHubIconButton(
                FlashIcons.Retry,
                if (refreshing) FlashHubCopy.REFRESHING else FlashHubCopy.STATUS_REFRESH,
                onRefresh,
                enabled = !refreshing && !firstLoad,
                busy = refreshing && !firstLoad,
            )
            FlashHubLineTrailing.RETRY -> FlashHubTextAction(FlashHubCopy.RETRY, onRefresh, enabled = !refreshing)
            FlashHubLineTrailing.NONE -> Unit
        }
    }
}

/** Only for trust, clock and identity: the existing sentence with a 2dp attention rule on the start edge, and "Why?". */
@Composable
internal fun FlashHubAttentionNote(note: FlashHubStrip, onWhy: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FlashTheme.colors
    val rule = hubAttentionColor()
    Row(
        modifier.fillMaxWidth().padding(top = FlashSpacing.space8).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(2.dp).heightIn(min = 32.dp).padding(vertical = FlashSpacing.space2).hubStartRule(rule))
        Column(Modifier.weight(1f).padding(start = FlashSpacing.space12)) {
            FlashText(note.text, style = FlashTheme.typography.captionDefault, color = colors.textSecondary)
        }
        if (note.action == FlashHubStripAction.WHY) FlashHubTextAction(FlashHubCopy.STRIP_WHY, onWhy)
    }
}

/** A quiet information sentence under the Line (an older server), without a rule. */
@Composable
internal fun FlashHubInfoNote(text: String, modifier: Modifier = Modifier) {
    FlashText(
        text,
        modifier = modifier.fillMaxWidth().padding(top = FlashSpacing.space8),
        style = FlashTheme.typography.captionDefault,
        color = FlashTheme.colors.textSecondary,
    )
}

private val LINE_HEIGHT = 14.dp
private val NODE = 10.dp
private val NODE_GAP = 4.dp
private val WIRE = 2.dp
private val LIGHT = 64.dp
private val STATUS_ROW_MIN = 44.dp
private const val LIGHT_PERIOD_MS = 1400
