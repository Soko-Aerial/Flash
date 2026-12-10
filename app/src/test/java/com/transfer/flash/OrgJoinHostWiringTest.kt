package com.transfer.flash

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** UI-080 / MASTER-MULTITENANT-PLAN M7 on Android: how the shell, the engine holder and the worker use the shared layer. */
class OrgJoinHostWiringTest {

    private fun repoFile(relativePath: String): String {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath).readText()
    }

    private val main get() = repoFile("app/src/main/java/com/transfer/flash/MainActivity.kt")
    private val holder get() = repoFile("app/src/main/java/com/transfer/flash/debug/DiscoveryEngineHolder.kt")

    @Test
    fun `an invite link while a request waits asks first, and the enrolment itself stays in one place`() {
        val action = main.substringAfter("val onEnrollDeviceAction: (String) -> Unit = { link ->").substringBefore("\n    }")
        assertTrue(action.contains("orgController?.admitInvite(link) != false"))
        assertTrue(action.contains("enrollWithLink(link)"))
        assertEquals("one enrolment call in the shell", 1, Regex("""hub\.enroll\(invite\)""").findAll(main).count())
        assertTrue(main.contains("onUseInvite = enrollWithLink,"))
    }

    @Test
    fun `the override row and the stored override are for a debuggable build only`() {
        assertTrue(main.contains("masterOverride = if (orgDebuggable) masterOverride.first else null,"))
        assertTrue(main.contains("onEditMasterOverride = if (orgDebuggable) ({ showMasterOverride = true }) else null,"))
        val resolve = holder.substringAfter("MasterEndpoint.resolve(").substringBefore(")\n")
        assertTrue(resolve.contains("builtInUrl = com.transfer.flash.BuildConfig.MASTER_URL"))
        assertTrue(resolve.contains("allowOverride = debuggable"))
    }

    @Test
    fun `the background poll exists exactly while a request waits`() {
        val scheduling = holder.substringAfter("orgOnboarding.flow.pending.map { it != null }").substringBefore("\n        }")
        assertTrue(scheduling.contains("if (waiting) OrgJoinPollWorker.schedule(appContext) else OrgJoinPollWorker.cancel(appContext)"))
        val worker = repoFile("app/src/main/java/com/transfer/flash/debug/OrgJoinPollWorker.kt")
        assertTrue(worker.contains("\"org-join-poll\""))
        assertTrue(worker.contains("NetworkType.CONNECTED"))
    }

    @Test
    fun `the waiting card tightens polling only while it is on screen`() {
        assertTrue(main.contains("LaunchedEffect(orgCardOnScreen) { DiscoveryEngineHolder.setOrgJoinScreenVisible(orgCardOnScreen) }"))
        val onScreen = main.substringAfter("val orgCardOnScreen =").substringBefore("LaunchedEffect(orgCardOnScreen)")
        assertTrue(onScreen.contains("Lifecycle.State.RESUMED"))
    }
}
