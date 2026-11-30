package com.transfer.flash.ui.shims

public actual fun flashSleepMillis(millis: Long) {
    // Media3 calls FlashProgressiveReader.read from a loader thread; blocking it is the intended
    // back-pressure. `SystemClock.sleep` is not used because it swallows interrupts, and the reader
    // is never on the main thread.
    try {
        Thread.sleep(millis.coerceAtLeast(1L))
    } catch (interrupted: InterruptedException) {
        // The player is being released. Restore the flag (never swallow it) and report a clean
        // abort: the reader must not turn this into a retryable read error.
        Thread.currentThread().interrupt()
        throw FlashProgressiveInterrupted()
    }
}
