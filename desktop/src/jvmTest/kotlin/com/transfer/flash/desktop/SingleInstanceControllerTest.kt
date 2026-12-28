package com.transfer.flash.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SingleInstanceControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    @After
    fun cleanup() {
        SingleInstanceController.release()
    }

    @Test
    fun acquireOrActivateSucceedsForFirstInstance() {
        val testDir = tempFolder.newFolder("single_inst_test_1")
        val acquired = SingleInstanceController.acquireOrActivate(testDir)
        assertTrue("First instance should acquire lock", acquired)

        // Clean up
        SingleInstanceController.release()
    }

    @Test
    fun activationMessageTriggersCallback() {
        val testDir = tempFolder.newFolder("single_inst_test_2")
        val acquired = SingleInstanceController.acquireOrActivate(testDir)
        assertTrue("Primary instance should acquire lock", acquired)

        val latch = CountDownLatch(1)
        SingleInstanceController.onActivate = {
            latch.countDown()
        }

        // Simulate a secondary instance attempting to acquire on the same directory
        val secondaryAcquired = SingleInstanceController.acquireOrActivate(testDir)
        assertFalse("Second instance should fail lock acquisition", secondaryAcquired)

        // Verify the onActivate callback was triggered
        val activated = latch.await(3, TimeUnit.SECONDS)
        assertTrue("onActivate should be called when second instance attempts launch", activated)

        SingleInstanceController.release()
    }

    // D1 (review 2026-12-17): a crash leaves the old port and token behind; a second launch must reach this run.
    @Test
    fun aStalePortFileFromACrashedRunDoesNotSwallowTheSecondLaunch() {
        val testDir = tempFolder.newFolder("single_inst_test_stale")
        val stalePort = java.net.ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        File(testDir, "app.port").writeText("$stalePort\nold-run-token")

        assertTrue(SingleInstanceController.acquireOrActivate(testDir))
        val published = File(testDir, "app.port").readText().lines()
        assertTrue("this run replaced the stale file", published.getOrNull(1) != "old-run-token")
        val latch = CountDownLatch(1)
        SingleInstanceController.onActivate = { latch.countDown() }

        assertFalse(SingleInstanceController.acquireOrActivate(testDir))
        assertTrue("the second launch activated the running instance", latch.await(3, TimeUnit.SECONDS))
        assertTrue(
            "no temp file is left next to app.port",
            testDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") },
        )
        SingleInstanceController.release()
    }

    @Test
    fun aRequestWithoutTheInstanceTokenIsIgnored() {
        // SEC-D12-01: another local process that finds the port must not be able to focus the window or stage files.
        val testDir = tempFolder.newFolder("single_inst_test_token")
        assertTrue(SingleInstanceController.acquireOrActivate(testDir))
        val latch = CountDownLatch(1)
        SingleInstanceController.onActivate = { latch.countDown() }
        SingleInstanceController.onShareFiles = { latch.countDown() }

        val port = File(testDir, "app.port").readText().lines().first().trim().toInt()
        val stray = tempFolder.newFile("stray.txt")
        Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
            socket.getOutputStream().bufferedWriter().apply {
                write("ACTIVATE\n")
                write("SEND ${stray.absolutePath}\nEND_SEND\n")
                flush()
            }
            socket.soTimeout = 2000
            val reply = runCatching { socket.getInputStream().bufferedReader().readLine() }.getOrNull()
            assertTrue("no OK for a request without the token, got $reply", reply != "OK")
        }
        assertFalse("the callbacks must not run", latch.await(1, TimeUnit.SECONDS))
        SingleInstanceController.release()
    }

    @Test
    fun theTokenComparisonAcceptsOnlyTheExactToken() {
        assertTrue(SingleInstanceController.tokenMatches("abc", "abc"))
        assertFalse(SingleInstanceController.tokenMatches("abd", "abc"))
        assertFalse(SingleInstanceController.tokenMatches("", "abc"))
    }

    @Test
    fun parseFilesFromArgsParsesExistingFiles() {
        val f1 = tempFolder.newFile("test_file_1.txt")
        val f2 = tempFolder.newFile("test_file_2.png")
        val parsed = SingleInstanceController.parseFilesFromArgs(
            arrayOf("--send", f1.absolutePath, "non_existent_file_abc.xyz", "\"${f2.absolutePath}\"", "--other-flag")
        )
        org.junit.Assert.assertEquals(2, parsed.size)
        assertTrue(parsed.contains(f1))
        assertTrue(parsed.contains(f2))
    }

    @Test
    fun sendFilesMessageTriggersOnShareFilesCallback() {
        val testDir = tempFolder.newFolder("single_inst_test_files")
        val acquired = SingleInstanceController.acquireOrActivate(testDir)
        assertTrue("Primary instance should acquire lock", acquired)

        val testFile = tempFolder.newFile("shared_document.pdf")
        val latch = CountDownLatch(1)
        var receivedFiles: List<File>? = null

        SingleInstanceController.onShareFiles = { files ->
            receivedFiles = files
            latch.countDown()
        }

        // Secondary instance launches with a file to send
        val secondaryAcquired = SingleInstanceController.acquireOrActivate(
            testDir,
            arrayOf("--send", testFile.absolutePath)
        )
        assertFalse("Second instance should fail lock acquisition", secondaryAcquired)

        val triggered = latch.await(3, TimeUnit.SECONDS)
        assertTrue("onShareFiles should be triggered on primary instance", triggered)
        org.junit.Assert.assertEquals(1, receivedFiles?.size)
        org.junit.Assert.assertEquals(testFile.absolutePath, receivedFiles?.first()?.absolutePath)

        SingleInstanceController.release()
    }

    @Test
    fun inviteOpensInThePrimaryInstanceAtLaunchAndThroughLocalActivation() {
        val state = tempFolder.newFolder()
        val group = "flash://g/1/example"
        val enroll = "flash://enroll?server=https%3A%2F%2Fhub.example.org&token=synthetic"

        assertTrue(SingleInstanceController.acquireOrActivate(state, arrayOf(group)))
        assertEquals(group, SingleInstanceController.invites.value)
        SingleInstanceController.consumeInvite(group)
        assertEquals(null, SingleInstanceController.invites.value)

        val activateLatch = CountDownLatch(1)
        SingleInstanceController.onActivate = { activateLatch.countDown() }
        assertFalse(SingleInstanceController.acquireOrActivate(state, arrayOf("--open-invite", enroll)))
        assertEquals(enroll, SingleInstanceController.invites.value)
        assertTrue("onActivate must fire on COMMAND_INVITE", activateLatch.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun parseInviteArgHandlesBrowserNormalizationQuotesEqualsAndHttpsWrappers() {
        val group = "flash://g/1/AbCdEf_123"
        val hubGroup = "flash://g/2/Tok_XYZ"
        val enroll = "flash://enroll?server=https%3A%2F%2Fhub.example.org&token=synthetic&root=AABB"

        // Trailing slash after enroll authority + uppercase scheme (preserving payload/query case)
        assertEquals(
            enroll,
            SingleInstanceController.parseInviteArg(
                arrayOf("--open-invite", "FLASH://ENROLL/?server=https%3A%2F%2Fhub.example.org&token=synthetic&root=AABB"),
            ),
        )
        assertEquals(
            group,
            SingleInstanceController.parseInviteArg(arrayOf("--open-invite", "  \"FLASH://G/1/AbCdEf_123\"  ")),
        )
        assertEquals(
            hubGroup,
            SingleInstanceController.parseInviteArg(arrayOf("--open-invite=$hubGroup")),
        )
        assertEquals(
            group,
            SingleInstanceController.parseInviteArg(arrayOf("--some-flag", "--open-invite", group, "--extra")),
        )

        val wrappedGroup = com.transfer.flash.core.common.protocol.InviteAppLink.wrap("join.example.org", group)!!
        val wrappedHubGroup = com.transfer.flash.core.common.protocol.InviteAppLink.wrap("hub-b.example.org", hubGroup)!!
        val wrappedEnroll = com.transfer.flash.core.common.protocol.InviteAppLink.wrap("hub.example.org", enroll)!!
        assertEquals(wrappedGroup, SingleInstanceController.parseInviteArg(arrayOf("--open-invite", wrappedGroup)))
        assertEquals(wrappedHubGroup, SingleInstanceController.parseInviteArg(arrayOf("--open-invite", wrappedHubGroup)))
        assertEquals(enroll, SingleInstanceController.parseInviteArg(arrayOf(wrappedEnroll)))
    }

    /** Plan M2 §6.2: an enrol invite for a hub under `/o/<slug>` keeps its path through the single-instance handoff. */
    @OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)
    @Test
    fun anEnrolInviteForATenantPathKeepsThePathThroughTheHandoff() {
        val invites = com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
        val direct = invites.buildLink("https://m.example/o/acme", "tok-1", "AABB")
        val wrapped = com.transfer.flash.core.common.protocol.InviteAppLink.wrap("m.example", direct)!!
        for (args in listOf(arrayOf("--open-invite", direct), arrayOf(wrapped), arrayOf("--open-invite=$wrapped"))) {
            val handedOff = SingleInstanceController.parseInviteArg(args)
            assertEquals(direct, handedOff)
            assertEquals("https://m.example/o/acme", invites.parseOrNull(handedOff!!)?.serverUrl)
        }
    }

    @Test
    fun consecutiveDistinctInvitesQueueWithoutDropping() {
        val state = tempFolder.newFolder("single_inst_queue")
        val first = "flash://g/1/firstInvite"
        val second = "flash://g/2/secondInvite"

        assertTrue(SingleInstanceController.acquireOrActivate(state, arrayOf("--open-invite", first)))
        assertFalse(SingleInstanceController.acquireOrActivate(state, arrayOf("--open-invite", second)))

        assertEquals(first, SingleInstanceController.invites.value)
        SingleInstanceController.consumeInvite(first)
        assertEquals(second, SingleInstanceController.invites.value)
        SingleInstanceController.consumeInvite(second)
        assertEquals(null, SingleInstanceController.invites.value)
    }

    @Test
    fun invalidExplicitInviteSurfacesErrorAndFocusesPrimaryInstance() {
        val state = tempFolder.newFolder("single_inst_invalid_invite")
        assertTrue(SingleInstanceController.acquireOrActivate(state))
        val latch = CountDownLatch(1)
        SingleInstanceController.onActivate = { latch.countDown() }

        assertFalse(SingleInstanceController.acquireOrActivate(state, arrayOf("--open-invite", "not-a-valid-invite")))
        assertTrue("onActivate must fire on invalid explicit invite", latch.await(3, TimeUnit.SECONDS))
        assertEquals(null, SingleInstanceController.invites.value)
        val err = SingleInstanceController.inviteErrors.value
        assertEquals(SingleInstanceController.INVALID_INVITE_MESSAGE, err)
        SingleInstanceController.consumeInviteError(err!!)
        assertEquals(null, SingleInstanceController.inviteErrors.value)
    }

    @Test
    fun invalidExplicitInviteAtColdLaunchSurfacesError() {
        val state = tempFolder.newFolder("single_inst_cold_invalid")
        assertTrue(SingleInstanceController.acquireOrActivate(state, arrayOf("--open-invite")))
        assertEquals(null, SingleInstanceController.invites.value)
        assertEquals(SingleInstanceController.INVALID_INVITE_MESSAGE, SingleInstanceController.inviteErrors.value)
    }

    @Test
    fun initialFilesBufferedWhenAcquiredWithArgs() {
        val testDir = tempFolder.newFolder("single_inst_test_initial")
        val testFile = tempFolder.newFile("boot_share.zip")

        val acquired = SingleInstanceController.acquireOrActivate(testDir, arrayOf(testFile.absolutePath))
        assertTrue("Primary instance should acquire lock", acquired)

        val initial = SingleInstanceController.consumeInitialShareFiles()
        org.junit.Assert.assertEquals(1, initial.size)
        org.junit.Assert.assertEquals(testFile.absolutePath, initial.first().absolutePath)

        // Second consume should be empty
        val secondConsume = SingleInstanceController.consumeInitialShareFiles()
        assertTrue(secondConsume.isEmpty())

        SingleInstanceController.release()
    }
}
