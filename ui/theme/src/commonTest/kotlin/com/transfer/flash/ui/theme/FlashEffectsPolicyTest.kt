package com.transfer.flash.ui.theme

import kotlin.test.*

class FlashEffectsPolicyTest {
    @Test
    fun everyEffectFollowsTheSelectedPolicy() {
        for (setting in FlashPowerSaverEffects.entries) {
            assertEquals(setting, FlashPowerSaverEffects.stored(setting.token))
            for (saver in listOf(true, false)) for (last in listOf(true, false)) {
                for (level in listOf(null, -1, 0, 14, 15, 17, 20, 21, 100, 255)) {
                    val expected = when (setting) {
                        FlashPowerSaverEffects.Off -> false
                        FlashPowerSaverEffects.System -> saver
                        FlashPowerSaverEffects.Below15 -> level != null && level >= 0 && level <= if (last) 20 else 14
                    }
                    val result = FlashEffectsPolicy.resolve(setting, saver, level, last)
                    assertTrue(listOf(result.saving, result.forceReducedMotion, result.disableWash,
                        result.disableGlass, result.disableBlur, result.disableCrossfade, result.skipLaunch).all { it == expected })
                }
            }
        }
        assertEquals(FlashPowerSaverEffects.Off, FlashPowerSaverEffects.stored("15"))
        assertEquals(FlashPowerSaverEffects.Off, FlashPowerSaverEffects.stored(null))
    }

    @Test
    fun dischargeAndChargingDoNotFlap() {
        val levels = listOf(15, 14, 15, 16, 14, 20, 21, 20, 14, null, 15)
        val actual = levels.runningFold(false) { previous, level ->
            FlashEffectsPolicy.resolve(FlashPowerSaverEffects.Below15, false, level, previous).saving
        }.drop(1)
        assertEquals(listOf(false, true, true, true, true, true, false, false, true, false, false), actual)
    }

    @Test
    fun restoredThresholdAtSeventeenPercentKeepsThePriorDecision() {
        val mode = FlashPowerSaverEffects.Below15
        val saved = FlashEffectsPolicy.resolve(mode, false, 14).saving
        assertTrue(FlashEffectsPolicy.resolve(mode, false, 17, previouslySaving = saved).saving)
        assertFalse(FlashEffectsPolicy.resolve(mode, false, 17, previouslySaving = false).saving)
    }
}
