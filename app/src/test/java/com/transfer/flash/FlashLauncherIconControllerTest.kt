package com.transfer.flash

import android.content.pm.PackageManager
import com.transfer.flash.ui.settings.FlashLauncherIconPresets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [FlashLauncherIconController] and its manifest/resource contracts (P0-5).
 */
class FlashLauncherIconControllerTest {

    private data class SetCall(
        val aliasClassName: String,
        val newState: Int,
        val flags: Int,
    )

    private class FakePackageStore(
        initialStates: Map<String, Int> = emptyMap(),
        private val failOnAlias: String? = null,
        private val throwOnRead: Boolean = false,
    ) {
        val states = mutableMapOf<String, Int>().apply { putAll(initialStates) }
        val calls = mutableListOf<SetCall>()

        fun getState(aliasClassName: String): Int {
            if (throwOnRead) throw SecurityException("Simulated PM read failure")
            return states[aliasClassName] ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }

        fun setState(aliasClassName: String, newState: Int, flags: Int) {
            calls += SetCall(aliasClassName, newState, flags)
            if (aliasClassName == failOnAlias && newState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                throw SecurityException("Simulated PM write failure")
            }
            states[aliasClassName] = newState
        }

        fun controller(): FlashLauncherIconController = FlashLauncherIconController(
            getComponentState = ::getState,
            setComponentState = ::setState,
        )
    }

    private fun repoRoot(): File =
        generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "app/src/main/AndroidManifest.xml").isFile }

    @Test
    fun `fresh install reports Default and selecting Default is an idempotent no-op`() {
        val store = FakePackageStore()
        val controller = store.controller()

        assertEquals(FlashLauncherIconPresets.DEFAULT_ID, controller.currentIconId())
        assertEquals(FlashLauncherIconController.Preset.Default, controller.currentPreset())

        val changed = controller.selectIcon(FlashLauncherIconPresets.DEFAULT_ID)
        assertFalse("Selecting already-active Default must be a no-op", changed)
        assertTrue("No PackageManager writes should occur on no-op", store.calls.isEmpty())
    }

    @Test
    fun `switching icons enables target alias BEFORE disabling any other alias using DONT_KILL_APP`() {
        val store = FakePackageStore()
        val controller = store.controller()

        val changed = controller.selectIcon(FlashLauncherIconPresets.MIDNIGHT_ID)
        assertTrue(changed)
        assertTrue("Must invoke PackageManager at least twice", store.calls.size >= 2)

        val firstCall = store.calls.first()
        assertEquals(FlashLauncherIconController.Preset.Midnight.aliasClassName, firstCall.aliasClassName)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, firstCall.newState)
        assertEquals(PackageManager.DONT_KILL_APP, firstCall.flags)

        val disableCalls = store.calls.drop(1)
        assertTrue(
            "Every subsequent call must disable a non-target alias with DONT_KILL_APP",
            disableCalls.all {
                it.aliasClassName != FlashLauncherIconController.Preset.Midnight.aliasClassName &&
                    it.newState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
                    it.flags == PackageManager.DONT_KILL_APP
            },
        )
        assertTrue(
            "Previous Default alias must be disabled",
            disableCalls.any { it.aliasClassName == FlashLauncherIconController.Preset.Default.aliasClassName },
        )
        assertEquals(FlashLauncherIconPresets.MIDNIGHT_ID, controller.currentIconId())
    }

    @Test
    fun `selecting already-active alternate icon is an idempotent no-op`() {
        val store = FakePackageStore()
        val controller = store.controller()

        assertTrue(controller.selectIcon(FlashLauncherIconPresets.SIGNAL_ID))
        val callCountAfterSwitch = store.calls.size

        assertFalse(controller.selectIcon(FlashLauncherIconPresets.SIGNAL_ID))
        assertEquals(callCountAfterSwitch, store.calls.size)
        assertEquals(FlashLauncherIconPresets.SIGNAL_ID, controller.currentIconId())
    }

    @Test
    fun `switching between alternate icons enables new icon first and disables previous icon`() {
        val store = FakePackageStore()
        val controller = store.controller()

        assertTrue(controller.selectIcon(FlashLauncherIconPresets.AMBER_ID))
        store.calls.clear()

        assertTrue(controller.selectIcon(FlashLauncherIconPresets.MONO_ID))
        assertEquals(2, store.calls.size)
        assertEquals(
            SetCall(
                FlashLauncherIconController.Preset.Mono.aliasClassName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            ),
            store.calls[0],
        )
        assertEquals(
            SetCall(
                FlashLauncherIconController.Preset.Amber.aliasClassName,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            ),
            store.calls[1],
        )
        assertEquals(FlashLauncherIconPresets.MONO_ID, controller.currentIconId())
    }

    @Test
    fun `currentIconId falls back safely to Default when PackageManager throws or all disabled`() {
        val failingStore = FakePackageStore(throwOnRead = true)
        assertEquals(FlashLauncherIconPresets.DEFAULT_ID, failingStore.controller().currentIconId())

        val allDisabledStore = FakePackageStore(
            initialStates = FlashLauncherIconController.Preset.entries.associate {
                it.aliasClassName to PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            },
        )
        assertEquals(FlashLauncherIconPresets.DEFAULT_ID, allDisabledStore.controller().currentIconId())
    }

    @Test
    fun `if enabling target alias fails, no other alias is disabled`() {
        val store = FakePackageStore(failOnAlias = FlashLauncherIconController.Preset.Midnight.aliasClassName)
        val controller = store.controller()

        val changed = controller.selectIcon(FlashLauncherIconPresets.MIDNIGHT_ID)
        assertFalse(changed)
        assertEquals(1, store.calls.size)
        assertEquals(FlashLauncherIconPresets.DEFAULT_ID, controller.currentIconId())
    }

    @Test
    fun `unknown icon id is a safe no-op`() {
        val store = FakePackageStore()
        val controller = store.controller()

        assertFalse(controller.selectIcon("nonexistent"))
        assertTrue(store.calls.isEmpty())
    }

    @Test
    fun `AndroidManifest declares all five exported activity-aliases targeting MainActivity and preserves non-launcher filters`() {
        val root = repoRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText().replace("\r\n", "\n")

        val mainActivityBlock = manifest.substringAfter("android:name=\".MainActivity\"").substringBefore("</activity>")
        assertTrue(mainActivityBlock.contains("android:exported=\"true\""))
        assertTrue(mainActivityBlock.contains("android.intent.action.SEND"))
        assertTrue(mainActivityBlock.contains("android.intent.action.SEND_MULTIPLE"))
        assertTrue(mainActivityBlock.contains("android.service.quicksettings.action.QS_TILE_PREFERENCES"))
        assertTrue(mainActivityBlock.contains("android:scheme=\"flash\" android:host=\"g\""))
        assertTrue(mainActivityBlock.contains("android:scheme=\"flash\" android:host=\"enroll\""))
        assertFalse(
            "MAIN/LAUNCHER must live on <activity-alias> entries, not directly on MainActivity",
            mainActivityBlock.contains("android.intent.category.LAUNCHER"),
        )

        FlashLauncherIconController.Preset.entries.forEach { preset ->
            val shortName = "." + preset.aliasClassName.substringAfterLast('.')
            assertTrue("Missing alias $shortName in AndroidManifest.xml", manifest.contains("android:name=\"$shortName\""))
            val aliasBlock = manifest.substringAfter("android:name=\"$shortName\"").substringBefore("</activity-alias>")
            assertTrue("$shortName must declare android:exported=\"true\"", aliasBlock.contains("android:exported=\"true\""))
            assertTrue("$shortName must target .MainActivity", aliasBlock.contains("android:targetActivity=\".MainActivity\""))
            assertTrue("$shortName must carry MAIN/LAUNCHER", aliasBlock.contains("android.intent.category.LAUNCHER"))
            assertTrue("$shortName must attach @xml/shortcuts", aliasBlock.contains("android:resource=\"@xml/shortcuts\""))
            val expectedEnabled = if (preset.defaultEnabledInManifest) "true" else "false"
            assertTrue(
                "$shortName must declare android:enabled=\"$expectedEnabled\"",
                aliasBlock.contains("android:enabled=\"$expectedEnabled\""),
            )
        }
    }

    @Test
    fun `every alternate launcher icon ships API 26+ adaptive and API 24-25 fallback resources`() {
        val resDir = File(repoRoot(), "app/src/main/res")
        listOf("midnight", "signal", "amber", "mono").forEach { variant ->
            assertTrue(File(resDir, "drawable/ic_launcher_${variant}_background.xml").isFile)
            assertTrue(File(resDir, "drawable/ic_launcher_${variant}_foreground.xml").isFile)
            assertTrue(File(resDir, "mipmap-anydpi-v26/ic_launcher_${variant}.xml").isFile)
            assertTrue(File(resDir, "mipmap-anydpi-v26/ic_launcher_${variant}_round.xml").isFile)
            assertTrue(File(resDir, "mipmap-anydpi/ic_launcher_${variant}.xml").isFile)
            assertTrue(File(resDir, "mipmap-anydpi/ic_launcher_${variant}_round.xml").isFile)
        }
    }
}
