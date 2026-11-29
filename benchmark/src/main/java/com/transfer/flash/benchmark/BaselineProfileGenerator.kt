package com.transfer.flash.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.PACKAGE_NAME
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.navigateAndScrollAllTabs
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.openAndScrollSeededConversationIfConfigured
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.waitForShellReady
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * OPT-O01-03 / P0-2 / OP-05: Baseline & Startup Profile generator for Flash.
 *
 * Run on a physical device or emulator with `-PflashBenchmarkMinify=false` so captured class and
 * method signatures are unobfuscated for R8 remapping during release builds:
 *   `./gradlew :benchmark:connectedBenchmarkAndroidTest -PflashBenchmarkMinify=false -Pandroid.testInstrumentationRunnerArguments.class=com.transfer.flash.benchmark.BaselineProfileGenerator`
 *
 * Optionally pass `-Pandroid.testInstrumentationRunnerArguments.flash.benchmark.conversationTitle=<title>`
 * on a seeded device to capture conversation-open and message-list scrolling in the profile.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generateStartupProfile() = baselineProfileRule.collect(
        packageName = PACKAGE_NAME,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()
        waitForShellReady()
    }

    @Test
    fun generateBaselineProfile() = baselineProfileRule.collect(
        packageName = PACKAGE_NAME,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait()
        waitForShellReady()
        navigateAndScrollAllTabs()
        openAndScrollSeededConversationIfConfigured()
    }
}
