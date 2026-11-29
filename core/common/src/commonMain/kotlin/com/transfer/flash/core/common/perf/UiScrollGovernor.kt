package com.transfer.flash.core.common.perf

/**
 * Coordinates background worker execution and non-critical visual ticks with UI scroll fling
 * and screen transition activity.
 *
 * When the user is scrolling/flinging a list or navigating between screens, background tasks like
 * subnet sweepers and non-critical background visual ticks yield execution or pause briefly so
 * the UI main thread can hit its frame deadline without stutter or dropped frames.
 */
public object UiScrollGovernor {

    public interface StateFlow<out T> {
        public val value: T
    }

    @kotlin.jvm.Volatile
    private var _scrolling: Boolean = false

    @kotlin.jvm.Volatile
    private var _transitioning: Boolean = false

    private val scrollingFlow: StateFlow<Boolean> = object : StateFlow<Boolean> {
        override val value: Boolean
            get() = _scrolling
    }

    private val transitioningFlow: StateFlow<Boolean> = object : StateFlow<Boolean> {
        override val value: Boolean
            get() = _transitioning
    }

    private val busyFlow: StateFlow<Boolean> = object : StateFlow<Boolean> {
        override val value: Boolean
            get() = _scrolling || _transitioning
    }

    public val isScrolling: StateFlow<Boolean> get() = scrollingFlow

    /** True while a screen or tab transition (including predictive-back drag) is active. */
    public val isTransitioning: StateFlow<Boolean> get() = transitioningFlow

    /** True whenever the UI is scrolling or running a screen/tab transition. */
    public val isBusy: StateFlow<Boolean> get() = busyFlow

    /**
     * Updates the current scrolling state. Called from UI scroll listeners or LaunchedEffects.
     */
    public fun onScrollChanged(scrolling: Boolean) {
        _scrolling = scrolling
    }

    /**
     * Updates whether a screen or tab transition is currently active.
     */
    public fun onTransitionChanged(transitioning: Boolean) {
        _transitioning = transitioning
    }
}
