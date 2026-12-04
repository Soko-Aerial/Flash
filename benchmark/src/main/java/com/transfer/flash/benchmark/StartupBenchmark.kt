package com.transfer.flash.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.PACKAGE_NAME
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.cycleConversationOverflowMenuIfConfigured
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.navigateAndScrollAllTabs
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.openAndScrollSeededConversationIfConfigured
import com.transfer.flash.benchmark.FlashBenchmarkJourneys.waitForShellReady
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * OPT-O01-03 / OPT-O28-01 / OP-05: Macrobenchmark suite comparing Android cold startup and
 * tab/scroll CUJs with and without Baseline Profile compilation.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startupColdNoCompilation() = measureColdStartup(CompilationMode.None())

    @Test
    fun startupColdBaselineProfile() = measureColdStartup(
        CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require),
    )

    @Test
    fun tabNavigationAndScrollNoCompilation() = measureTabNavigationAndScroll(CompilationMode.None())

    @Test
    fun tabNavigationAndScrollBaselineProfile() = measureTabNavigationAndScroll(
        CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require),
    )

    @Test
    fun conversationOverflowMenu120Hz() = benchmarkRule.measureRepeated(
        packageName = PACKAGE_NAME,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require),
        startupMode = StartupMode.WARM,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            waitForShellReady()
        },
    ) {
        cycleConversationOverflowMenuIfConfigured(cycles = 20)
    }

    private fun measureColdStartup(compilationMode: CompilationMode) = benchmarkRule.measureRepeated(
        packageName = PACKAGE_NAME,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilationMode,
        startupMode = StartupMode.COLD,
        iterations = 5,
    ) {
        pressHome()
        startActivityAndWait()
        waitForShellReady()
    }

    private fun measureTabNavigationAndScroll(compilationMode: CompilationMode) = benchmarkRule.measureRepeated(
        packageName = PACKAGE_NAME,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilationMode,
        startupMode = StartupMode.WARM,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            waitForShellReady()
        },
    ) {
        navigateAndScrollAllTabs()
        openAndScrollSeededConversationIfConfigured()
    }
}
