package com.transfer.flash.core.discovery.core

/**
 * "Can others see this device" and "how hard does it search" are two choices that share one stored [FlashDiscoveryMode],
 * because older versions know only that value and must keep reading a hidden device as [FlashDiscoveryMode.GHOST].
 * Hiding therefore overwrites the search choice, so every host stores the last visible mode beside it and goes back to
 * that one when the device is shown again (ERROR-1169). These are the two rules both hosts apply.
 */
public object DiscoveryVisibility {

    /** What to remember after [mode] was chosen: the mode itself, or [previous] when it only hides the device. */
    public fun remember(mode: FlashDiscoveryMode, previous: FlashDiscoveryMode): FlashDiscoveryMode =
        if (mode == FlashDiscoveryMode.GHOST) visible(previous) else mode

    /** The mode for "visible" ([remembered], never GHOST) or "hidden". */
    public fun modeFor(visible: Boolean, remembered: FlashDiscoveryMode): FlashDiscoveryMode =
        if (visible) visible(remembered) else FlashDiscoveryMode.GHOST

    /**
     * The remembered mode at start-up. [stored] is null on an install from before it was kept: the current mode is then
     * the best evidence, and a device that is hidden now goes back to the normal search.
     */
    public fun restore(stored: FlashDiscoveryMode?, current: FlashDiscoveryMode): FlashDiscoveryMode =
        remember(mode = current, previous = stored ?: FlashDiscoveryMode.STANDARD)

    private fun visible(mode: FlashDiscoveryMode): FlashDiscoveryMode =
        if (mode == FlashDiscoveryMode.GHOST) FlashDiscoveryMode.STANDARD else mode
}
