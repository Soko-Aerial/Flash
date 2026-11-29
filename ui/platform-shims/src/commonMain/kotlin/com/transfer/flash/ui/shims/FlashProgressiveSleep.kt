package com.transfer.flash.ui.shims

/**
 * Blocks the **calling** thread for [millis] (Task 4).
 *
 * Exists because `commonMain` has no `Thread.sleep`: [FlashProgressiveReader] is synchronous by
 * contract (Media3 calls it from its own loader thread, never the main thread) and its production
 * default needs a real sleep rather than a spin. Tests inject their own sleeper instead.
 */
public expect fun flashSleepMillis(millis: Long)
