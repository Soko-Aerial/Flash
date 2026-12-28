package com.transfer.flash.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import com.transfer.flash.ui.navigation.FlashBackStackState
import com.transfer.flash.ui.navigation.FlashDestination
import com.transfer.flash.ui.navigation.FlashNavigationMath
import com.transfer.flash.ui.navigation.FlashScreenTransition
import com.transfer.flash.ui.theme.FlashTheme

internal const val DESKTOP_TAB_TRANSITION_MILLIS: Int = 150
internal const val DESKTOP_PUSH_TRANSITION_MILLIS: Int = 180
internal const val DESKTOP_TAB_SLIDE_FRACTION: Float = 0.06f
internal const val DESKTOP_PUSH_SLIDE_FRACTION: Float = 0.18f

internal fun isDesktopRetainedTab(destination: FlashDestination): Boolean =
    destination != FlashDestination.Conversation

internal fun desktopSlotSaveKey(entry: FlashBackStackState): String = when (entry.destination) {
    FlashDestination.Conversation -> "Conversation:${entry.conversationId.orEmpty()}"
    else -> entry.destination.name
}

internal fun updateRetainedDesktopTabs(
    currentVisited: Set<FlashDestination>,
    activeDestination: FlashDestination,
    hubEnrolled: Boolean,
): Set<FlashDestination> {
    val shouldAdd = isDesktopRetainedTab(activeDestination) &&
        (activeDestination != FlashDestination.Hub || hubEnrolled)
    val needsHubEviction = !hubEnrolled && FlashDestination.Hub in currentVisited
    val alreadyHasActive = !shouldAdd || activeDestination in currentVisited
    if (!needsHubEviction && alreadyHasActive) return currentVisited
    return buildSet {
        currentVisited.forEach { dest ->
            if (dest != FlashDestination.Hub || hubEnrolled) add(dest)
        }
        if (shouldAdd) add(activeDestination)
    }
}

internal fun resolveDesktopPaneTransition(
    previousEntry: FlashBackStackState?,
    nextEntry: FlashBackStackState,
    hubEnrolled: Boolean,
    reduceMotion: Boolean,
): FlashScreenTransition {
    if (reduceMotion || previousEntry == null) return FlashScreenTransition.None
    return FlashNavigationMath.transitionFor(previousEntry, nextEntry, hubEnrolled)
}

internal fun desktopTransitionDurationMillis(
    transition: FlashScreenTransition,
    reduceMotion: Boolean,
): Int {
    if (reduceMotion) return 0
    return when (transition) {
        FlashScreenTransition.None -> 0
        FlashScreenTransition.TabForward, FlashScreenTransition.TabBackward -> DESKTOP_TAB_TRANSITION_MILLIS
        FlashScreenTransition.Push, FlashScreenTransition.Pop -> DESKTOP_PUSH_TRANSITION_MILLIS
    }
}

internal fun desktopTransitionSlideFraction(transition: FlashScreenTransition): Float = when (transition) {
    FlashScreenTransition.None -> 0f
    FlashScreenTransition.TabForward, FlashScreenTransition.TabBackward -> DESKTOP_TAB_SLIDE_FRACTION
    FlashScreenTransition.Push, FlashScreenTransition.Pop -> DESKTOP_PUSH_SLIDE_FRACTION
}

internal data class DesktopSlotLayerTransform(
    val translationX: Float,
    val alpha: Float,
)

internal fun computeDesktopTransitionLayer(
    transition: FlashScreenTransition,
    progress: Float,
    widthPx: Float,
    isEntering: Boolean,
    isRtl: Boolean,
): DesktopSlotLayerTransform {
    val t = progress.coerceIn(0f, 1f)
    if (transition == FlashScreenTransition.None || widthPx <= 0f) {
        return DesktopSlotLayerTransform(translationX = 0f, alpha = 1f)
    }
    val slidePx = widthPx * desktopTransitionSlideFraction(transition)
    val rtlSign = if (isRtl) -1f else 1f
    val directionSign = when (transition) {
        FlashScreenTransition.Push, FlashScreenTransition.TabForward -> 1f * rtlSign
        FlashScreenTransition.Pop, FlashScreenTransition.TabBackward -> -1f * rtlSign
        FlashScreenTransition.None -> 0f
    }
    return if (isEntering) {
        DesktopSlotLayerTransform(
            translationX = (1f - t) * slidePx * directionSign,
            alpha = 0.25f + 0.75f * t,
        )
    } else {
        DesktopSlotLayerTransform(
            translationX = -t * slidePx * directionSign,
            alpha = 1f - t,
        )
    }
}

internal fun desktopTransitionZIndex(
    transition: FlashScreenTransition,
    isEntering: Boolean,
): Float = when (transition) {
    FlashScreenTransition.Pop -> if (isEntering) 0f else 1f
    else -> if (isEntering) 1f else 0f
}

private data class DesktopActiveTransition(
    val from: FlashBackStackState,
    val to: FlashBackStackState,
    val kind: FlashScreenTransition,
)

private data class DesktopSlotLayoutMeta(
    val rendered: Boolean,
    val zIndex: Float,
)

/**
 * Retains visited desktop root tabs (`ChatList`, `Hub`, `Transfers`, `NearbyDevices`, `Settings`)
 * warm in composition across tab switches, using [rememberSaveableStateHolder] and a custom
 * [Layout] that skips measurement/drawing of inactive tabs.
 *
 * Inactive/exiting slots are blocked from keyboard focus, accessibility traversal, and pointer
 * input so hidden tabs never intercept keystrokes or TalkBack/UIA focus. Transitions use
 * GPU-lightweight `graphicsLayer` transforms only while actively animating and allocate no
 * offscreen layer at rest.
 */
@Composable
internal fun DesktopRetainedTabHost(
    activeEntry: FlashBackStackState,
    hubEnrolled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (entry: FlashBackStackState, isActive: Boolean) -> Unit,
) {
    val motion = FlashTheme.motion
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val saveableStateHolder = rememberSaveableStateHolder()

    var visitedTabs by remember {
        mutableStateOf(updateRetainedDesktopTabs(emptySet(), activeEntry.destination, hubEnrolled))
    }
    val effectiveVisitedTabs = updateRetainedDesktopTabs(visitedTabs, activeEntry.destination, hubEnrolled)

    var lastTargetEntry by remember { mutableStateOf(activeEntry) }
    var runningTransition by remember { mutableStateOf<DesktopActiveTransition?>(null) }
    val transitionProgress = remember { Animatable(1f) }

    val transitionJustRequested = lastTargetEntry != activeEntry
    val effectiveTransition = when {
        runningTransition != null && runningTransition?.to == activeEntry -> runningTransition
        transitionJustRequested -> {
            val kind = resolveDesktopPaneTransition(
                previousEntry = lastTargetEntry,
                nextEntry = activeEntry,
                hubEnrolled = hubEnrolled,
                reduceMotion = motion.reduceMotion,
            )
            if (kind == FlashScreenTransition.None) null
            else DesktopActiveTransition(from = lastTargetEntry, to = activeEntry, kind = kind)
        }
        else -> null
    }
    val progressProvider: () -> Float = {
        if (transitionJustRequested) 0f else transitionProgress.value
    }

    SideEffect {
        if (effectiveVisitedTabs != visitedTabs) {
            visitedTabs = effectiveVisitedTabs
        }
    }

    LaunchedEffect(activeEntry, hubEnrolled, motion.reduceMotion) {
        val prev = lastTargetEntry
        if (prev == activeEntry && runningTransition == null) {
            transitionProgress.snapTo(1f)
            return@LaunchedEffect
        }
        val kind = resolveDesktopPaneTransition(
            previousEntry = prev,
            nextEntry = activeEntry,
            hubEnrolled = hubEnrolled,
            reduceMotion = motion.reduceMotion,
        )
        lastTargetEntry = activeEntry
        val durationMs = desktopTransitionDurationMillis(kind, motion.reduceMotion)
        if (kind == FlashScreenTransition.None || durationMs <= 0) {
            runningTransition = null
            transitionProgress.snapTo(1f)
        } else {
            val active = DesktopActiveTransition(from = prev, to = activeEntry, kind = kind)
            runningTransition = active
            try {
                transitionProgress.snapTo(0f)
                transitionProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
                )
            } finally {
                // D6: animateTo throws when a newer tab interrupts it; clearing only after it returned left the abandoned
                // transition in place, so returning to that tab later drew a frame or two at a frozen partial alpha.
                if (runningTransition == active) {
                    runningTransition = null
                }
            }
        }
    }

    // Single-pane pushed conversation entry (either active or currently popping out).
    val singlePaneConvEntry: FlashBackStackState? = when {
        activeEntry.destination == FlashDestination.Conversation -> activeEntry
        effectiveTransition?.from?.destination == FlashDestination.Conversation -> effectiveTransition.from
        else -> null
    }

    Layout(
        modifier = modifier,
        content = {
            effectiveVisitedTabs.forEach { tab ->
                val slotEntry = FlashBackStackState(tab)
                val isActive = activeEntry.destination == tab
                val isExiting = effectiveTransition != null &&
                    effectiveTransition.from.destination == tab &&
                    effectiveTransition.to.destination != tab
                val rendered = isActive || isExiting
                val transitionKind = effectiveTransition?.kind ?: FlashScreenTransition.None
                val zIndex = if (effectiveTransition != null && rendered) {
                    desktopTransitionZIndex(transitionKind, isEntering = isActive)
                } else {
                    0f
                }

                androidx.compose.runtime.key(tab.name) {
                    DesktopRetainedSlotContainer(
                        rendered = rendered,
                        isActive = isActive,
                        isExiting = isExiting,
                        zIndex = zIndex,
                        transitionKind = if (effectiveTransition != null && rendered) transitionKind else FlashScreenTransition.None,
                        progressProvider = progressProvider,
                        isRtl = isRtl,
                    ) {
                        saveableStateHolder.SaveableStateProvider(tab.name) {
                            content(slotEntry, isActive)
                        }
                    }
                }
            }

            if (singlePaneConvEntry != null) {
                val isConvActive = activeEntry.destination == FlashDestination.Conversation &&
                    activeEntry.conversationId == singlePaneConvEntry.conversationId
                val isConvExiting = !isConvActive &&
                    effectiveTransition?.from?.destination == FlashDestination.Conversation
                val rendered = isConvActive || isConvExiting
                val transitionKind = effectiveTransition?.kind ?: FlashScreenTransition.None
                val zIndex = if (effectiveTransition != null && rendered) {
                    desktopTransitionZIndex(transitionKind, isEntering = isConvActive)
                } else {
                    0f
                }

                androidx.compose.runtime.key(desktopSlotSaveKey(singlePaneConvEntry)) {
                    DesktopRetainedSlotContainer(
                        rendered = rendered,
                        isActive = isConvActive,
                        isExiting = isConvExiting,
                        zIndex = zIndex,
                        transitionKind = if (effectiveTransition != null && rendered) transitionKind else FlashScreenTransition.None,
                        progressProvider = progressProvider,
                        isRtl = isRtl,
                    ) {
                        content(singlePaneConvEntry, isConvActive)
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val measured = ArrayList<Pair<androidx.compose.ui.layout.Placeable, Float>>(2)
        for (measurable in measurables) {
            val meta = measurable.layoutId as? DesktopSlotLayoutMeta
            if (meta?.rendered == true) {
                measured.add(measurable.measure(constraints) to meta.zIndex)
            }
        }
        measured.sortBy { it.second }
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        layout(width, height) {
            for ((placeable, _) in measured) {
                placeable.place(0, 0)
            }
        }
    }
}

@Composable
private fun DesktopRetainedSlotContainer(
    rendered: Boolean,
    isActive: Boolean,
    isExiting: Boolean,
    zIndex: Float,
    transitionKind: FlashScreenTransition,
    progressProvider: () -> Float,
    isRtl: Boolean,
    content: @Composable () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    var slotHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(isActive) {
        if (!isActive && slotHasFocus) {
            focusManager.clearFocus(force = false)
        }
    }

    val isTransitioning = transitionKind != FlashScreenTransition.None && (isActive || isExiting)
    val layerModifier = if (isTransitioning) {
        Modifier.graphicsLayer {
            val transform = computeDesktopTransitionLayer(
                transition = transitionKind,
                progress = progressProvider(),
                widthPx = size.width,
                isEntering = isActive,
                isRtl = isRtl,
            )
            translationX = transform.translationX
            alpha = transform.alpha
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
    } else {
        Modifier
    }

    val pointerGuardModifier = if (isExiting) {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    } else {
        Modifier
    }

    val a11yModifier = if (!isActive) {
        Modifier.clearAndSetSemantics { }
    } else {
        Modifier
    }

    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .layoutId(DesktopSlotLayoutMeta(rendered = rendered, zIndex = zIndex))
            .focusProperties { canFocus = isActive }
            .onFocusChanged { slotHasFocus = it.hasFocus }
            .then(a11yModifier)
            .then(pointerGuardModifier)
            .then(layerModifier),
    ) {
        content()
    }
}
