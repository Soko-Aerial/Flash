@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.ui.settings

import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.ui.chat.FlashOrgStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** JVM tests for UI-049 settings-page pure helpers. */
class FlashSettingsLogicTest {

    @Test
    fun `theme mode labels are user facing`() {
        assertEquals("System", FlashSettingsMath.themeModeLabel(FlashThemeMode.System))
        assertEquals("Light", FlashSettingsMath.themeModeLabel(FlashThemeMode.Light))
        assertEquals("Dark", FlashSettingsMath.themeModeLabel(FlashThemeMode.Dark))
    }

    @Test
    fun `trusted peers subtitle pluralizes honestly`() {
        assertEquals(
            "No verified devices yet",
            FlashSettingsMath.trustedPeersSubtitle(0),
        )
        assertEquals("1 device verified", FlashSettingsMath.trustedPeersSubtitle(1))
        assertEquals("4 devices verified", FlashSettingsMath.trustedPeersSubtitle(4))
    }

    @Test
    fun `system theme mode follows the OS`() {
        assertTrue(FlashSettingsMath.resolveDarkTheme(FlashThemeMode.System, systemDark = true))
        assertFalse(FlashSettingsMath.resolveDarkTheme(FlashThemeMode.System, systemDark = false))
    }

    @Test
    fun `explicit theme modes override the OS`() {
        assertFalse(FlashSettingsMath.resolveDarkTheme(FlashThemeMode.Light, systemDark = true))
        assertTrue(FlashSettingsMath.resolveDarkTheme(FlashThemeMode.Dark, systemDark = false))
    }

    /**
     * ERROR-031 / D7. The restricted copy has to name the *consequence* — a user who reads
     * "battery optimisation" has no way to connect it to messages not arriving overnight — and it
     * has to be the one that asks for a tap, because the exempt state needs no action.
     */
    @Test
    fun `the battery row explains the screen-off consequence and only asks for a tap when restricted`() {
        val restricted = FlashSettingsMath.batteryExemptionSubtitle(exempt = false)
        val exempt = FlashSettingsMath.batteryExemptionSubtitle(exempt = true)

        assertNotEquals(exempt, restricted)
        assertTrue(restricted.contains("screen"), "restricted copy must mention the screen: $restricted")
        assertTrue(exempt.contains("screen"), "exempt copy must mention the screen: $exempt")
        assertTrue(restricted.contains("tap"), "restricted copy must ask for a tap: $restricted")
        assertFalse(exempt.contains("tap"), "exempt copy must not ask for a tap: $exempt")
    }

    @Test
    fun `the battery row value states the exemption at a glance`() {
        assertEquals("Allowed", FlashSettingsMath.batteryExemptionValue(exempt = true))
        assertEquals("Restricted", FlashSettingsMath.batteryExemptionValue(exempt = false))
    }

    /**
     * ERROR-031 / D8. Both halves have to say what the switch trades, because the honest question
     * a user is asking here is "what do I lose" — and the answer differs by state, not just in
     * tone: on, the picture degrades first; off, both streams compete.
     */
    @Test
    fun `the voice priority row says which stream pays`() {
        val on = FlashSettingsMath.prioritiseVoiceSubtitle(enabled = true)
        val off = FlashSettingsMath.prioritiseVoiceSubtitle(enabled = false)

        assertNotEquals(off, on)
        assertTrue(on.contains("Video", ignoreCase = true), "on copy must name video: $on")
        assertTrue(off.contains("video", ignoreCase = true), "off copy must name video: $off")
    }

    /** ADR-053: off by default, and the copy says what shrinks. */
    @Test
    fun `the smaller-video row is off by default and names the heights`() {
        assertFalse(FlashSettingsModel().smallerVideoForMany)
        val on = FlashSettingsMath.smallerVideoForManySubtitle(enabled = true)
        // ADR-098: on means 360p for everyone; off names the tier defaults (540p, 360p).
        assertTrue(on.contains("360p"), on)
        val off = FlashSettingsMath.smallerVideoForManySubtitle(enabled = false)
        assertTrue(off.contains("540p") && off.contains("360p"), off)
        assertNotEquals(on, off)
    }

    @Test
    fun `the relay-only row is off by default and explains all three states`() {
        val model = FlashSettingsModel()
        assertFalse(model.callsRelayOnly)
        assertFalse(model.relayAvailable)

        // No relay: the switch is disabled, and the copy says who can fix it rather than reading as a choice.
        val unavailable = FlashSettingsMath.relayOnlySubtitle(enabled = false, relayAvailable = false)
        assertTrue(unavailable.contains("No relay is configured"), unavailable)
        assertTrue(unavailable.contains("TURN"), unavailable)

        // On: names the benefit (address hidden) and the cost (more data).
        val on = FlashSettingsMath.relayOnlySubtitle(enabled = true, relayAvailable = true)
        assertTrue(on.contains("relay only"), on)
        assertTrue(on.contains("IP address"), on)
        assertTrue(on.contains("more data"), on)

        // Off with a relay available: says what a direct call reveals.
        val off = FlashSettingsMath.relayOnlySubtitle(enabled = false, relayAvailable = true)
        assertTrue(off.contains("reveals your IP address"), off)
        assertNotEquals(on, off)
        assertNotEquals(on, unavailable)

        // A stale "on" whose relay has gone: the resolver refuses calls, and the copy must say so and
        // tell the person how to recover (the switch stays turnable off in that state).
        val stale = FlashSettingsMath.relayOnlySubtitle(enabled = true, relayAvailable = false)
        assertTrue(stale.contains("will be refused"), stale)
        assertTrue(stale.contains("Turn this off"), stale)
        assertNotEquals(unavailable, stale)
    }

    /** SW-11 / UI-055: swarm defaults. The master switch is on since 2026-10-19 (owner decision O-8). */
    @Test
    fun `group swarm defaults to sharing, keeping files and the master switch on`() {
        val model = FlashSettingsModel()
        assertTrue(model.swarmHelpShare)
        assertTrue(model.swarmKeepFinishedFiles)
        assertTrue(model.swarmEnabled)
    }

    /** UI-056 / ADR-080: on by default, and the copy says it does not replay on a switch back. */
    @Test
    fun `the launch animation is on by default and says when it plays`() {
        assertTrue(FlashSettingsModel().launchAnimation)
        val on = FlashSettingsMath.launchAnimationSubtitle(enabled = true)
        assertTrue(on.contains("starts") && on.contains("switch back"), on)
        assertNotEquals(on, FlashSettingsMath.launchAnimationSubtitle(enabled = false))
    }

    /** ERROR-033. Auto is the absence of a pin, so it needs a label of its own alongside the tiers. */
    @Test
    fun `the performance picker labels auto separately from the four tiers`() {
        assertEquals("Auto", FlashSettingsMath.performanceModeLabel(null))
        assertEquals("Ultra Low", FlashSettingsMath.performanceModeLabel(FlashPerformanceMode.ULTRA_LOW))
        assertEquals("Low", FlashSettingsMath.performanceModeLabel(FlashPerformanceMode.LOW))
        assertEquals("Medium", FlashSettingsMath.performanceModeLabel(FlashPerformanceMode.MEDIUM))
        assertEquals("High", FlashSettingsMath.performanceModeLabel(FlashPerformanceMode.HIGH))

        val labels = (listOf(null) + FlashPerformanceMode.entries)
            .map { FlashSettingsMath.performanceModeLabel(it) }
        assertEquals(labels.size, labels.toSet().size, "labels must be distinct: $labels")
    }

    /**
     * ERROR-033. On Auto the row has to name the tier that was chosen for the user: a device
     * misclassified LOW and a device on a bad link look identical from the outside otherwise, and
     * the pin is the only lever for the second case.
     */
    @Test
    fun `auto names the detected tier and a pin does not`() {
        val auto = FlashSettingsMath.performanceModeSubtitle(
            pinned = null,
            detected = FlashPerformanceMode.LOW,
        )
        assertTrue(auto.contains("Low"), "auto copy must name the detected tier: $auto")
        assertTrue(auto.contains("Matched to this device"), "auto copy must say it was matched: $auto")

        val pinned = FlashSettingsMath.performanceModeSubtitle(
            pinned = FlashPerformanceMode.LOW,
            detected = FlashPerformanceMode.HIGH,
        )
        assertFalse(pinned.contains("Matched"), "a pin is not 'matched to this device': $pinned")
        assertFalse(pinned.contains("1080p"), "a pin must not describe the detected tier: $pinned")
    }

    /**
     * The subtitle is the only place the tier's cost is visible, so it has to move with the tier —
     * all three of the things field testing changed (capture size, packet rate, animations).
     */
    @Test
    fun `the subtitle reports the tier actually in force`() {
        val low = FlashSettingsMath.performanceModeSubtitle(
            pinned = FlashPerformanceMode.LOW,
            detected = FlashPerformanceMode.HIGH,
        )
        val high = FlashSettingsMath.performanceModeSubtitle(
            pinned = FlashPerformanceMode.HIGH,
            detected = FlashPerformanceMode.LOW,
        )

        val ultraLow = FlashSettingsMath.performanceModeSubtitle(
            pinned = FlashPerformanceMode.ULTRA_LOW,
            detected = FlashPerformanceMode.HIGH,
        )
        assertNotEquals(high, low)
        assertTrue(low.contains("360p15"), "LOW must show its capture size: $low")
        assertTrue(high.contains("1080p30"), "HIGH must show its capture size: $high")
        assertTrue(ultraLow.contains("ultra-light voice"), "ULTRA_LOW must describe voice mode plainly: $ultraLow")
        assertTrue(low.contains("power-saving voice"), "LOW must describe voice mode plainly: $low")
        assertTrue(high.contains("full-quality voice"), "HIGH must describe voice mode plainly: $high")
        assertFalse(low.contains("packets/s"), "Subtitles must avoid packet-rate jargon: $low")
        assertFalse(high.contains("packets/s"), "Subtitles must avoid packet-rate jargon: $high")
        assertTrue(low.contains("animations off"), "LOW must disclose that it stops animating: $low")
        assertFalse(high.contains("animations off"), "HIGH animates, so it must not claim otherwise: $high")
    }

    /** A pinned tier reads the same whatever auto-detect would have said — the pin wins outright. */
    @Test
    fun `a pin ignores the detected tier entirely`() {
        FlashPerformanceMode.entries.forEach { pin ->
            val subtitles = FlashPerformanceMode.entries.map {
                FlashSettingsMath.performanceModeSubtitle(pinned = pin, detected = it)
            }
            assertEquals(1, subtitles.toSet().size, "$pin must not vary with detection: $subtitles")
        }
    }

    @Test
    fun `theme preset terms belong to Appearance only`() {
        for (term in FlashSettingsMath.themePresetRowTerms) {
            assertEquals(
                listOf(FlashSettingsMath.Section.APPEARANCE),
                FlashSettingsMath.Section.entries.filter { FlashSettingsMath.sectionVisible(term, it) },
                "term '$term'",
            )
            assertTrue(
                FlashSettingsMath.rowVisible(
                    term,
                    FlashSettingsMath.Section.APPEARANCE,
                    *FlashSettingsMath.themePresetRowTerms.toTypedArray(),
                ),
                "row '$term'",
            )
        }
        // A host that cannot persist presets hides the row, and then the term matches nothing.
        assertFalse(
            FlashSettingsMath.sectionVisible(
                ".flashtheme",
                FlashSettingsMath.Section.APPEARANCE,
                showThemePreset = false,
            ),
        )
        assertTrue(
            FlashSettingsMath.sectionVisible(
                ".flashtheme",
                FlashSettingsMath.Section.APPEARANCE,
                showThemePreset = true,
            ),
        )
    }

    @Test
    fun `discovery mode labels and subtitles match known modes`() {
        assertEquals("Standard", FlashSettingsMath.discoveryModeShortLabel("STANDARD"))
        assertEquals("Ghost", FlashSettingsMath.discoveryModeShortLabel("GHOST"))
        assertEquals("Eco", FlashSettingsMath.discoveryModeShortLabel("ECO"))
        assertEquals("Boost", FlashSettingsMath.discoveryModeShortLabel("BOOST"))

        assertTrue(FlashSettingsMath.discoveryModeSubtitle("STANDARD").contains("Discoverable"))
        assertTrue(FlashSettingsMath.discoveryModeSubtitle("GHOST").contains("Browse only"))
        assertTrue(FlashSettingsMath.discoveryModeSubtitle("ECO").contains("Battery saver"))
        assertTrue(FlashSettingsMath.discoveryModeSubtitle("BOOST").contains("responsiveness"))
    }

    @Test
    fun `device name sync status defaults to IDLE and surfaces canonical strings and editability`() {
        val defaults = FlashSettingsModel()
        assertEquals(FlashDeviceNameSyncStatus.IDLE, defaults.deviceNameSyncStatus)
        assertNull(FlashSettingsMath.deviceNameSyncStatusText(FlashDeviceNameSyncStatus.IDLE))
        assertEquals(
            FlashOrgStrings.DEVICE_NAME_QUEUED,
            FlashSettingsMath.deviceNameSyncStatusText(FlashDeviceNameSyncStatus.QUEUED),
        )
        assertEquals(
            FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED,
            FlashSettingsMath.deviceNameSyncStatusText(FlashDeviceNameSyncStatus.ADMIN_LOCKED),
        )

        assertTrue(FlashSettingsMath.isDeviceNameEditable(FlashDeviceNameSyncStatus.IDLE))
        assertTrue(FlashSettingsMath.isDeviceNameEditable(FlashDeviceNameSyncStatus.QUEUED))
        assertFalse(FlashSettingsMath.isDeviceNameEditable(FlashDeviceNameSyncStatus.ADMIN_LOCKED))
    }

    @Test
    fun `device name sync status updates TalkBack description, search terms, and leaves Reset defaults untouched`() {
        val idleDesc = FlashSettingsMath.identityContentDescription("Aurora", FlashDeviceNameSyncStatus.IDLE)
        val queuedDesc = FlashSettingsMath.identityContentDescription("Aurora", FlashDeviceNameSyncStatus.QUEUED)
        val lockedDesc = FlashSettingsMath.identityContentDescription("Aurora", FlashDeviceNameSyncStatus.ADMIN_LOCKED)

        assertTrue(idleDesc.contains("Aurora") && idleDesc.contains("edit button"))
        assertTrue(queuedDesc.contains(FlashOrgStrings.DEVICE_NAME_QUEUED) && queuedDesc.contains("edit button"))
        assertTrue(lockedDesc.contains(FlashOrgStrings.DEVICE_NAME_ADMIN_LOCKED) && lockedDesc.contains("locked"))
        assertFalse(lockedDesc.contains("edit button"))

        val lockedTerms = FlashSettingsMath.identityRowTerms("Aurora", FlashDeviceNameSyncStatus.ADMIN_LOCKED).toTypedArray()
        assertTrue(FlashSettingsMath.matches("organisation", *lockedTerms))
        assertTrue(FlashSettingsMath.matches("Display name", *lockedTerms))

        val queuedTerms = FlashSettingsMath.identityRowTerms("Aurora", FlashDeviceNameSyncStatus.QUEUED).toTypedArray()
        assertTrue(FlashSettingsMath.matches("connected to your hub", *queuedTerms))

        val d = FlashSettingsModel()
        assertTrue(FlashSettingsMath.isAtDefaults(d.copy(deviceNameSyncStatus = FlashDeviceNameSyncStatus.QUEUED)))
        assertTrue(FlashSettingsMath.isAtDefaults(d.copy(deviceNameSyncStatus = FlashDeviceNameSyncStatus.ADMIN_LOCKED)))
    }
}
