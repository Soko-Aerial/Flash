package com.transfer.flash.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Resting → pressed scale of a Flash row; matches the chat-list row press feel. */
private const val PressedScale = 0.98f

private object RestingScale : State<Float> {
    override val value = 1f
}

/** Shared draw-phase scale for controls that already have a graphics layer. */
@Composable
fun rememberFlashPressScale(pressed: Boolean, pressedScale: Float = PressedScale): State<Float> {
    val motion = FlashTheme.motion
    // Leaving the animation's composition also stops an in-flight return when Reduced is selected.
    if (motion.reduceMotion || FlashTheme.ultraLowUi) return RestingScale
    return animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = if (FlashTheme.minimalChrome) motion.springSnappySpec() else motion.controlScaleSpec(pressed),
        visibilityThreshold = FlashMotion.ControlScaleThreshold,
        label = "flashPressScale",
    )
}

/**
 * Shared press feedback for Flash rows and cards (UI-041 family).
 *
 * The animated value is read inside [graphicsLayer] so a press costs a render pass instead of
 * recomposing the row's whole subtree. Reduced motion omits the scale layer.
 *
 * Pair it with the same [InteractionSource] you hand to `clickable`/`combinedClickable`:
 *
 * ```
 * val interactionSource = remember { MutableInteractionSource() }
 * Row(Modifier.flashPressScale(interactionSource).clickable(interactionSource, null) { ... })
 * ```
 */
@Composable
fun Modifier.flashPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = PressedScale,
): Modifier {
    if (FlashTheme.motion.reduceMotion || FlashTheme.ultraLowUi) return this
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = rememberFlashPressScale(pressed, pressedScale)
    return this.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}
