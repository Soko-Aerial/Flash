package com.transfer.flash.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.transfer.flash.core.messaging.model.FlashReaction
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashContrast
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashHaptic
import com.transfer.flash.ui.theme.FlashMotion
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.flashPressScale
import com.transfer.flash.ui.theme.rememberFlashHaptics
import org.jetbrains.compose.ui.tooling.preview.Preview

@Immutable
data class FlashReactionChipColors(
    val background: Color,
    val border: Color,
    val countText: Color,
)

/**
 * Resolves reaction-chip fill, border, and count text colors so in-bubble chips preserve >= 3:1
 * non-text contrast against both incoming/outgoing bubble fills and gradient wash stops, and
 * >= 4.5:1 text contrast for counts (`B7`, `D8`).
 */
object FlashReactionChipColorsMath {

    fun bubbleSurfaces(colors: FlashColors, isOutgoingBubble: Boolean, isDark: Boolean): List<Color> =
        if (isOutgoingBubble) {
            listOf(colors.chatBgOutgoing) + FlashBubbleGradientMath.viewportStops(colors, isDark)
        } else {
            listOf(colors.chatBgIncoming)
        }

    fun resolve(
        colors: FlashColors,
        isSelfReacted: Boolean,
        inBubble: Boolean,
        isOutgoingBubble: Boolean,
        isDark: Boolean,
    ): FlashReactionChipColors {
        if (!inBubble) {
            return FlashReactionChipColors(
                background = if (isSelfReacted) colors.accentPrimary.copy(alpha = 0.14f) else colors.backgroundSurfaceSubtle,
                border = if (isSelfReacted) colors.accentPrimary else colors.borderSubtle,
                countText = if (isSelfReacted) colors.textLink else colors.textSecondary,
            )
        }
        val surfaces = bubbleSurfaces(colors, isOutgoingBubble, isDark)
        val anchorSurface = surfaces.first()
        val pole = if (FlashContrast.ratio(Color.Black, anchorSurface) >= FlashContrast.ratio(Color.White, anchorSurface)) {
            Color.Black
        } else {
            Color.White
        }
        return if (isSelfReacted) {
            val bg = adjustToward(
                base = colors.accentFill.copy(alpha = 1f),
                target = pole,
                surfaces = surfaces,
                minRatio = FlashContrast.NON_TEXT,
            )
            val textPole = if (FlashContrast.ratio(Color.Black, bg) >= FlashContrast.ratio(Color.White, bg)) {
                Color.Black
            } else {
                Color.White
            }
            val countText = adjustToward(
                base = colors.onAccentFill.copy(alpha = 1f),
                target = textPole,
                surfaces = listOf(bg),
                minRatio = FlashContrast.TEXT_AA,
            )
            FlashReactionChipColors(
                background = bg,
                border = bg,
                countText = countText,
            )
        } else {
            val baseBg = if (isOutgoingBubble) {
                lerp(colors.chatBgOutgoing.copy(alpha = 1f), pole, 0.10f)
            } else {
                colors.backgroundSurfaceSubtle.copy(alpha = 1f)
            }
            val borderBase = if (isOutgoingBubble) colors.chatTextOutgoing.copy(alpha = 1f) else colors.borderDefault.copy(alpha = 1f)
            val border = adjustToward(
                base = borderBase,
                target = pole,
                surfaces = surfaces,
                minRatio = FlashContrast.NON_TEXT,
            )
            val textBase = if (isOutgoingBubble) colors.chatTextOutgoing.copy(alpha = 1f) else colors.textPrimary.copy(alpha = 1f)
            val textPole = if (FlashContrast.ratio(Color.Black, baseBg) >= FlashContrast.ratio(Color.White, baseBg)) {
                Color.Black
            } else {
                Color.White
            }
            val countText = adjustToward(
                base = textBase,
                target = textPole,
                surfaces = listOf(baseBg),
                minRatio = FlashContrast.TEXT_AA,
            )
            FlashReactionChipColors(
                background = baseBg,
                border = border,
                countText = countText,
            )
        }
    }

    private fun adjustToward(
        base: Color,
        target: Color,
        surfaces: List<Color>,
        minRatio: Float,
    ): Color {
        if (surfaces.all { FlashContrast.ratio(base, it) >= minRatio }) return base
        var lo = 0f
        var hi = 1f
        repeat(20) {
            val mid = (lo + hi) * 0.5f
            val candidate = lerp(base, target, mid)
            if (surfaces.all { FlashContrast.ratio(candidate, it) >= minRatio }) hi = mid else lo = mid
        }
        val adjusted = lerp(base, target, hi)
        return if (surfaces.all { FlashContrast.ratio(adjusted, it) >= minRatio }) adjusted else target
    }
}

/**
 * UI-009 Interactive Reaction Chip with animated count roll and gentle selection scale/puff.
 *
 * 1-tap toggles reaction; long-press opens reactor attribution list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FlashReactionChip(
    reaction: FlashReaction,
    onToggle: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    inBubble: Boolean = false,
    isOutgoingBubble: Boolean = false,
    compact: Boolean = false,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val motion = FlashTheme.motion
    val isDark = FlashTheme.isDark
    val haptics = rememberFlashHaptics()
    val chipColors = FlashReactionChipColorsMath.resolve(
        colors = colors,
        isSelfReacted = reaction.isSelfReacted,
        inBubble = inBubble,
        isOutgoingBubble = isOutgoingBubble,
        isDark = isDark,
    )
    val interactionSource = remember { MutableInteractionSource() }

    val scaleAnim = remember { Animatable(1f) }
    val puffProgress = remember { Animatable(1f) }

    LaunchedEffect(reaction.isSelfReacted) {
        if (reaction.isSelfReacted && !motion.reduceMotion) {
            scaleAnim.snapTo(0.6f)
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.65f,
                    stiffness = 500f,
                ),
            )
        }
    }

    LaunchedEffect(reaction.isSelfReacted) {
        if (reaction.isSelfReacted && !motion.reduceMotion) {
            puffProgress.snapTo(0f)
            puffProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 250,
                    easing = FlashMotion.Decelerate,
                ),
            )
        }
    }

    // OPT-O03-02: Keep color and border width animations as State to defer reads into drawBehind
    val backgroundColorAnim = animateColorAsState(
        targetValue = chipColors.background,
        animationSpec = motion.tweenFastSpec(),
        label = "reactionChipBg",
    )

    val borderColorAnim = animateColorAsState(
        targetValue = chipColors.border,
        animationSpec = motion.tweenFastSpec(),
        label = "reactionChipBorder",
    )

    val borderWidthAnim = animateDpAsState(
        targetValue = if (reaction.isSelfReacted) 1.5.dp else FlashDimensions.borderHairline,
        animationSpec = motion.springSnappySpec(),
        label = "reactionChipBorderWidth",
    )

    val contentDesc = buildString {
        append(reaction.emoji)
        append(": ")
        append(reaction.count)
        append(" ")
        append(if (reaction.count == 1) "reaction" else "reactions")
        if (reaction.isSelfReacted) {
            append(", you reacted")
        }
        append(". Tap to toggle.")
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        // OPT-O03-02: Read puffProgress.value inside Canvas draw block to prevent 15-30 chip recompositions per toggle
        val accent = colors.accentPrimary
        Canvas(Modifier.matchParentSize()) {
            val progress = puffProgress.value
            if (progress < 1f) {
                val alpha = (1f - progress).coerceIn(0f, 1f)
                val radius = (size.maxDimension / 2f + 8.dp.toPx()) * progress
                val particleRadius = 2.dp.toPx()
                val particleColor = accent.copy(alpha = accent.alpha * alpha)
                drawCircle(particleColor, particleRadius, center = Offset(center.x - radius, center.y))
                drawCircle(particleColor, particleRadius, center = Offset(center.x + radius, center.y))
                drawCircle(particleColor, particleRadius, center = Offset(center.x, center.y - radius))
                drawCircle(particleColor, particleRadius, center = Offset(center.x, center.y + radius))
            }
        }

        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                }
                .sizeIn(
                    minWidth = if (compact) 32.dp else 36.dp,
                    minHeight = if (compact) 24.dp else 28.dp,
                )
                .flashPressScale(interactionSource, pressedScale = 0.94f)
                .clip(CircleShape)
                .drawBehind {
                    val cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                    drawRoundRect(
                        color = backgroundColorAnim.value,
                        cornerRadius = cornerRadius,
                    )
                    val strokeWidth = borderWidthAnim.value.toPx()
                    if (strokeWidth > 0f) {
                        drawRoundRect(
                            color = borderColorAnim.value,
                            topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f),
                            size = Size(size.width - strokeWidth, size.height - strokeWidth),
                            cornerRadius = CornerRadius((size.height - strokeWidth) / 2f, (size.height - strokeWidth) / 2f),
                            style = Stroke(width = strokeWidth),
                        )
                    }
                }
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = {
                        haptics(FlashHaptic.Tick)
                        onToggle()
                    },
                    onLongClick = {
                        haptics(FlashHaptic.Confirm)
                        onLongClick()
                    },
                )
                .padding(
                    horizontal = if (compact) FlashSpacing.space4 else FlashSpacing.space8,
                    vertical = if (compact) FlashSpacing.space2 else FlashSpacing.space4,
                )
                .semantics {
                    role = Role.Button
                    contentDescription = contentDesc
                },
            contentAlignment = Alignment.Center,
        ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            FlashText(
                text = reaction.emoji,
                style = typography.bodyDefault.copy(fontSize = 14.sp, lineHeight = 16.sp),
            )

            if (reaction.count > 0) {
                Spacer(modifier = Modifier.width(FlashSpacing.space4))
                AnimatedContent(
                    targetState = reaction.count,
                    transitionSpec = {
                        if (motion.reduceMotion) {
                            fadeIn() togetherWith fadeOut()
                        } else if (targetState > initialState) {
                            (slideInVertically { -it } + fadeIn()) togetherWith
                                (slideOutVertically { it } + fadeOut())
                        } else {
                            (slideInVertically { it } + fadeIn()) togetherWith
                                (slideOutVertically { -it } + fadeOut())
                        }
                    },
                    label = "reactionCountRoll",
                ) { count ->
                    FlashText(
                        text = count.toString(),
                        style = if (reaction.isSelfReacted) {
                            typography.numericEmphasis
                        } else {
                            typography.numericDefault
                        },
                        color = chipColors.countText,
                    )
                }
            }
        }
    }
    }
}

@Preview(name = "Reaction Chip - Inactive", showBackground = true)
@Composable
private fun FlashReactionChipInactivePreview() {
    FlashTheme {
        Box(modifier = Modifier.padding(FlashSpacing.space16)) {
            FlashReactionChip(
                reaction = FlashReaction(emoji = "👍", count = 3, isSelfReacted = false),
                onToggle = {},
                onLongClick = {},
            )
        }
    }
}

@Preview(name = "Reaction Chip - Self Reacted", showBackground = true)
@Composable
private fun FlashReactionChipSelfPreview() {
    FlashTheme {
        Box(modifier = Modifier.padding(FlashSpacing.space16)) {
            FlashReactionChip(
                reaction = FlashReaction(emoji = "❤️", count = 5, isSelfReacted = true),
                onToggle = {},
                onLongClick = {},
            )
        }
    }
}
