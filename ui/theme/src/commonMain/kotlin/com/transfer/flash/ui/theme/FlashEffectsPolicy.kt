package com.transfer.flash.ui.theme

/** Local preference. No platform setting is ever modified. */
public enum class FlashPowerSaverEffects(public val token: String, public val label: String) {
    Off("off", "Off"),
    System("system", "With system battery saver"),
    Below15("below15", "Below 15%");

    /** Storage vocabulary for both hosts. */
    public companion object {
        /** Unknown and absent settings leave presentation unchanged. */
        public fun stored(token: String?): FlashPowerSaverEffects = entries.firstOrNull { it.token == token } ?: Off
    }
}

/** UI-only restrictions. A false flag defers to the user's original choice and accessibility policy. */
public data class FlashEffects(public val saving: Boolean = false) {
    /** Override even a full-motion preference. */
    public val forceReducedMotion: Boolean get() = saving
    /** Omit decorative outgoing gradients. */
    public val disableWash: Boolean get() = saving
    /** Both translucent and blurred bars become solid. */
    public val disableGlass: Boolean get() = saving
    /** Never record a backdrop for blur while saving. */
    public val disableBlur: Boolean get() = saving
    /** Apply palette changes immediately. */
    public val disableCrossfade: Boolean get() = saving
    /** Omit the app launch animation. */
    public val skipLaunch: Boolean get() = saving
}

/** ADR-406. Deliberately independent of tiers, codecs and network activity. */
public object FlashEffectsPolicy {
    /** Feed the last result for this setting only. A missing battery clears the threshold latch. */
    public fun resolve(
        setting: FlashPowerSaverEffects,
        systemSaver: Boolean,
        percent: Int?,
        previouslySaving: Boolean = false,
    ): FlashEffects = FlashEffects(
        when (setting) {
            FlashPowerSaverEffects.Off -> false
            FlashPowerSaverEffects.System -> systemSaver
            FlashPowerSaverEffects.Below15 -> when (percent) {
                in 0..14 -> true
                in 15..20 -> previouslySaving
                else -> false
            }
        },
    )
}
