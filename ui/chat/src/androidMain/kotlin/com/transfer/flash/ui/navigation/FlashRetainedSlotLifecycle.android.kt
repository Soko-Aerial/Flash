package com.transfer.flash.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
internal actual fun FlashRetainedSlotLifecycle(
    active: Boolean,
    content: @Composable () -> Unit,
) {
    val parentOwner = LocalLifecycleOwner.current
    val slotOwner = remember(parentOwner) {
        object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
    }

    fun syncState() {
        val parentState = parentOwner.lifecycle.currentState
        if (parentState == Lifecycle.State.DESTROYED) {
            if (slotOwner.registry.currentState != Lifecycle.State.INITIALIZED) {
                slotOwner.registry.currentState = Lifecycle.State.DESTROYED
            }
            return
        }
        val targetState = if (active) {
            parentState
        } else {
            minOf(parentState, Lifecycle.State.CREATED)
        }
        if (slotOwner.registry.currentState != targetState) {
            slotOwner.registry.currentState = targetState
        }
    }

    LaunchedEffect(parentOwner, active) {
        syncState()
    }
    DisposableEffect(parentOwner, active) {
        syncState()
        val observer = LifecycleEventObserver { _, _ -> syncState() }
        parentOwner.lifecycle.addObserver(observer)
        onDispose {
            parentOwner.lifecycle.removeObserver(observer)
        }
    }
    DisposableEffect(slotOwner) {
        onDispose {
            if (slotOwner.registry.currentState != Lifecycle.State.INITIALIZED) {
                slotOwner.registry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }
    CompositionLocalProvider(LocalLifecycleOwner provides slotOwner) {
        content()
    }
}
