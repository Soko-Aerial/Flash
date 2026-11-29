package com.transfer.flash.ui.navigation

import androidx.compose.runtime.Composable

@Composable
internal actual fun FlashRetainedSlotLifecycle(
    active: Boolean,
    content: @Composable () -> Unit,
) {
    content()
}
