package com.transfer.flash.ui.shims

public actual fun flashSleepMillis(millis: Long) {
    // Desktop playback uses the Media Foundation surface, which never asks for a progressive
    // source; this exists so the seam still compiles and so a test can drive the real default.
    try {
        Thread.sleep(millis.coerceAtLeast(1L))
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        throw FlashProgressiveInterrupted()
    }
}
