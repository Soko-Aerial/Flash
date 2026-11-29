package com.transfer.flash.ui.shims

public actual fun flashSleepMillis(millis: Long) {
    // Media3 calls FlashProgressiveReader.read from a loader thread; blocking it is the intended
    // back-pressure. `SystemClock.sleep` is not used because it swallows interrupts, and the reader
    // is never on the main thread.
    Thread.sleep(millis.coerceAtLeast(1L))
}
