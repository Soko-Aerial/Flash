package com.transfer.flash.core.common.perf

/**
 * How much work this device is allowed to do (ERROR-033).
 *
 * Flash runs on a wider hardware range than a chat app usually has to care about. The
 * reference phones — a Pixel 7, an Infinix — carry a 5 GHz radio, a hardware video encoder and
 * enough CPU that the stack's defaults are simply correct. The other end of the range is a
 * rugged PTT handset (BelFone SCP810: 2 GB RAM, Android 8.1, a 480x640 screen and a
 * 2.4 GHz-only b/g/n radio) and, below that, a wearable. On those, the same defaults do not
 * merely run slower — they fail differently: capture at 1080p30 saturates the CPU before the
 * link is even tested, 10 ms Opus packets spend airtime the radio does not have, and animation
 * work competes with the media threads for the same two or four cores.
 *
 * This enum is the single place that decides which of those defaults bend. It is deliberately
 * a *policy table* rather than a set of booleans scattered across modules: every consumer reads
 * one of the profiles below, so the whole tiering is auditable in one file and a tier can be
 * retuned from field measurements without touching call, transport or UI code.
 *
 * ## Not a quality setting
 *
 * A tier is a statement about the **device**, not about the user's taste. It is resolved once
 * from hardware ([FlashPerformanceClassifier]) and then persisted, and the user may pin it —
 * but nothing in the app raises or lowers it in reaction to a bad second. That is the adaptive
 * governor's job (`CallQualityGovernor`), which operates *inside* the envelope a tier defines.
 * Keeping the two separate is what stops a device from oscillating between two control loops.
 *
 * ## Why [ULTRA_LOW] and [LOW] share reduced-motion UI treatment, while [MEDIUM] allows light transitions
 *
 * [ULTRA_LOW] and [LOW] disable animation outright (see [reduceMotion]). On [MEDIUM] hardware,
 * lightweight GPU-composited slides and fades are enabled (`reduceMotion == false`), while costly
 * decorative chrome (drop-shadows, blur layers, gradient washes, staggered list entry) stays
 * disabled via [minimalChrome] (`this != HIGH`) so composition and fill-rate remain bounded.
 *
 * Pure Kotlin, no platform types: this is `commonMain` so `:ui:theme`, `:core:calling` and
 * `:core:network` can all speak the same vocabulary without depending on each other.
 */
public enum class FlashPerformanceMode {
    /**
     * Severely constrained hardware: BelFone SCP810, 2GB RAM, Android <= 8.1,
     * low-clock Cortex-A53, slow eMMC, 2.4 GHz b/g/n only.
     * Enforces: zero video thumbnail decoding, 256px max image preview, pooled buffers,
     * throttled subnet scanning, cooperative scroll-priority CPU scheduling, and tuned SQLite.
     */
    ULTRA_LOW,

    /**
     * Rugged/PTT handsets, 2 GB-class devices, wearables, anything the platform itself calls
     * low-RAM. Extreme minimalism: no animation, 360p video, 60 ms voice packets with DTX.
     */
    LOW,

    /**
     * Mid-range and older flagship hardware. Lightweight GPU-composited slides/fades are allowed
     * (`reduceMotion == false`), while heavy decorative chrome stays off (`minimalChrome == true`)
     * and media is capped at 540p @ 24 fps with ordinary 20 ms voice packets.
     */
    MEDIUM,

    /**
     * Current phones. Every default in the stack applies unchanged; this tier exists so that
     * "High" is provably a no-op rather than a fourth set of numbers to keep in sync.
     */
    HIGH,
    ;

    /** Whether this is the ultra-low performance tier. */
    public val isUltraLow: Boolean get() = this == ULTRA_LOW

    /**
     * Whether the UI must render without animation — the same switch the accessibility
     * reduce-motion setting drives, reused rather than duplicated so all existing
     * `FlashMotion` consumers are covered at once.
     *
     * [ULTRA_LOW] and [LOW] force reduced motion; [MEDIUM] and [HIGH] allow lightweight
     * GPU-composited transitions unless disabled by user or platform preference.
     */
    public val reduceMotion: Boolean get() = this == LOW || this == ULTRA_LOW

    /**
     * Whether to drop decorative-but-costly chrome beyond animation: gradient washes, blur
     * layers, elevation shadows, staggered list entry. "Extreme minimalist" in the tier's own
     * terms — the screen still says everything it said before, with fewer draw passes to say it.
     */
    public val minimalChrome: Boolean get() = this != HIGH

    /**
     * Radical optimization: disables all non-rectangular clipping, graphicsLayer allocations,
     * canvas loops, alpha blending, and gradient shaders.
     */
    public val ultraLowUi: Boolean get() = this == ULTRA_LOW

    /** Camera capture + video encode envelope for a call placed on this tier. */
    public val video: FlashVideoProfile
        get() = when (this) {
            ULTRA_LOW -> FlashVideoProfile.ULTRA_LOW
            LOW -> FlashVideoProfile.LOW
            MEDIUM -> FlashVideoProfile.MEDIUM
            HIGH -> FlashVideoProfile.HIGH
        }

    /** Opus packetization + bitrate envelope for a call placed on this tier. */
    public val voice: FlashVoiceProfile
        get() = when (this) {
            ULTRA_LOW -> FlashVoiceProfile.ULTRA_LOW
            LOW -> FlashVoiceProfile.LOW
            MEDIUM -> FlashVoiceProfile.MEDIUM
            HIGH -> FlashVoiceProfile.HIGH
        }

    /** Signaling keepalive + reconnect envelope for this tier. */
    public val transport: FlashTransportProfile
        get() = when (this) {
            ULTRA_LOW -> FlashTransportProfile.ULTRA_LOW
            LOW -> FlashTransportProfile.LOW
            MEDIUM -> FlashTransportProfile.MEDIUM
            HIGH -> FlashTransportProfile.HIGH
        }

    /** File-transfer chunking, concurrency, and buffer envelope for this tier. */
    public val transfer: FlashTransferProfile
        get() = when (this) {
            ULTRA_LOW -> FlashTransferProfile.ULTRA_LOW
            LOW -> FlashTransferProfile.LOW
            MEDIUM -> FlashTransferProfile.MEDIUM
            HIGH -> FlashTransferProfile.HIGH
        }

    /** Stable persistence token. Never derived from [name] — see [Keys]. */
    public val key: String
        get() = when (this) {
            ULTRA_LOW -> Keys.ULTRA_LOW
            LOW -> Keys.LOW
            MEDIUM -> Keys.MEDIUM
            HIGH -> Keys.HIGH
        }

    /**
     * Persistence tokens, spelled out rather than taken from [Enum.name].
     *
     * The stored value is user data: renaming an enum constant must not silently reset a
     * device to auto-detection, and lowercase tokens match the convention the rest of
     * `FlashSettingsDataStore` already uses for its string keys.
     */
    public object Keys {
        /**
         * "Decide from the hardware." The shipped default, and the reason the modes
         * "detect automatically on first run" without a first-run flag anywhere: an
         * unset preference *is* auto, and auto is resolved on every boot.
         */
        public const val AUTO: String = "auto"
        public const val ULTRA_LOW: String = "ultra_low"
        public const val LOW: String = "low"
        public const val MEDIUM: String = "medium"
        public const val HIGH: String = "high"
    }

    public companion object {
        /**
         * Parses a persisted token, or returns null for [Keys.AUTO] **and for anything
         * unrecognised**.
         *
         * Both map to null on purpose: null means "classify the hardware", which is the right
         * answer for a value this build does not understand — a downgrade that meets a token
         * written by a newer build re-detects instead of guessing a tier.
         */
        public fun fromKey(value: String?): FlashPerformanceMode? = when (value?.lowercase()) {
            Keys.ULTRA_LOW -> ULTRA_LOW
            Keys.LOW -> LOW
            Keys.MEDIUM -> MEDIUM
            Keys.HIGH -> HIGH
            else -> null
        }

        /** Token for a pinned [mode], or [Keys.AUTO] when null (auto-detect). */
        public fun toKey(mode: FlashPerformanceMode?): String = mode?.key ?: Keys.AUTO
    }
}
