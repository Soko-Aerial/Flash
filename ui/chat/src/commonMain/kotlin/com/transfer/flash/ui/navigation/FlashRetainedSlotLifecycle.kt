package com.transfer.flash.ui.navigation

import androidx.compose.runtime.Composable

/**
 * Scopes the lifecycle of a retained tab slot so inactive tabs pause lifecycle-aware side
 * effects (such as `BackHandler` or `repeatOnLifecycle(STARTED)`) while staying composed in
 * memory.
 */
@Composable
internal expect fun FlashRetainedSlotLifecycle(
    active: Boolean,
    content: @Composable () -> Unit,
)
