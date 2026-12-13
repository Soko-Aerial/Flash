package com.transfer.flash.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.transfer.flash.ui.chat.FlashExtendedEmojiPickerSheet
import com.transfer.flash.ui.chat.FlashQuickReactionsCodec
import com.transfer.flash.ui.icons.FlashIcon
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import kotlin.math.roundToInt

/** Preview drag order locally and persist a single edit on release. */
@Composable
internal fun FlashQuickReactionEditor(items: List<String>, onChange: (List<String>) -> Unit) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val target = FlashDimensions.minTouchTarget
    var picking by remember { mutableStateOf<Int?>(null) }
    var dragFrom by remember(items) { mutableStateOf<Int?>(null) }
    var dragTo by remember(items) { mutableStateOf<Int?>(null) }
    val commit by rememberUpdatedState(onChange)
    val preview = FlashQuickReactionsCodec.move(items, dragFrom ?: -1, dragTo ?: -1)
    Column {
        FlashText("Quick reactions", style = typography.bodyDefault)
        FlashText(
            "Tap to change an emoji. Hold and drag to reorder, or use the arrows.",
            style = typography.captionDefault,
            color = colors.textSecondary,
        )
        preview.forEachIndexed { index, emoji ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space4),
            ) {
                Row(
                    modifier = Modifier.weight(1f).sizeIn(minHeight = target)
                        .clip(FlashShapes.button)
                        .background(if (dragTo == index) colors.backgroundSurfaceStrong else colors.backgroundSurface)
                        .pointerInput(items, index) {
                            var distance = 0f
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    distance = 0f
                                    dragFrom = index
                                    dragTo = index
                                },
                                onDragCancel = { dragFrom = null; dragTo = null },
                                onDragEnd = {
                                    val to = dragTo
                                    dragFrom = null
                                    dragTo = null
                                    if (to != null && to != index) commit(FlashQuickReactionsCodec.move(items, index, to))
                                },
                                onDrag = { _, delta ->
                                    distance += delta.y
                                    dragTo = (index + (distance / size.height.coerceAtLeast(1)).roundToInt())
                                        .coerceIn(items.indices)
                                },
                            )
                        }
                        .clickable(role = Role.Button, onClickLabel = "Change reaction") { picking = index },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
                ) {
                    FlashText((index + 1).toString(), style = typography.captionDefault, color = colors.textSecondary)
                    FlashText(emoji, style = typography.headingSmall)
                }
                for (step in listOf(-1, 1)) {
                    val up = step < 0
                    val enabled = index + step in items.indices
                    val label = if (up) "Move $emoji up" else "Move $emoji down"
                    Box(
                        modifier = Modifier.size(target).clip(FlashShapes.button)
                            .clickable(enabled = enabled, role = Role.Button) {
                                onChange(FlashQuickReactionsCodec.move(items, index, index + step))
                            }.semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        FlashIcon(
                            icon = FlashIcons.ChevronDown,
                            contentDescription = null,
                            tint = if (enabled) colors.textPrimary else colors.textTertiary,
                            size = FlashDimensions.iconSm,
                            modifier = Modifier.rotate(if (up) 180f else 0f),
                        )
                    }
                }
            }
        }
        FlashSettingsTextButton(
            label = "Reset",
            color = colors.textLink,
            enabled = items != FlashQuickReactionsCodec.defaults,
            onClick = { onChange(FlashQuickReactionsCodec.defaults) },
        )
    }
    picking?.let { index ->
        FlashExtendedEmojiPickerSheet(
            editingSlot = index + 1,
            onSelectEmoji = { onChange(FlashQuickReactionsCodec.choose(items, index, it)) },
            onDismiss = { picking = null },
        )
    }
}
