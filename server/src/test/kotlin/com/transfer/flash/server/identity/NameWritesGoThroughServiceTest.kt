package com.transfer.flash.server.identity

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Source-guard test (D4, A2.10): ensures all production device-name writes route through
 * [DeviceNameService] and no inline `code >= 0x20` name cleaners remain in `AdminAuthService`
 * or `RelayFrameRouter`.
 */
class NameWritesGoThroughServiceTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return requireNotNull(dir) { "repository root not found" }
    }

    /**
     * Every server module's main Kotlin (M2b: `server/src/main/kotlin` is the runtime, `server/<module>/src/main/kotlin`
     * the others). The scan must keep covering the files it guards wherever they move, or it would pass while checking
     * nothing: [requiredFiles] fails the test when one of them is not found.
     */
    private fun serverMainKotlinFiles(): List<File> {
        val server = File(repoRoot(), "server")
        val roots = listOf(File(server, "src/main/kotlin")) +
            server.listFiles().orEmpty().filter { it.isDirectory }.map { File(it, "src/main/kotlin") }
        val files = roots.filter { it.isDirectory }
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        val names = files.map { it.name }.toSet()
        val missing = requiredFiles - names
        assertTrue(missing.isEmpty(), "the source scan no longer finds $missing; update the scanned roots")
        return files
    }

    private val requiredFiles = setOf(
        "IdentityStore.kt", "DeviceNameService.kt", "OrganizationDirectory.kt", "HubServices.kt", "AdminApi.kt",
        "AdminAuthService.kt", "RelayFrameRouter.kt",
    )

    private fun serverMainFile(name: String): File = serverMainKotlinFiles().single { it.name == name }

    private fun codeLinesWithoutComments(file: File): List<String> =
        file.readLines().map { it.trim() }.filter {
            it.isNotEmpty() && !it.startsWith("//") && !it.startsWith("/*") && !it.startsWith("*")
        }

    @Test
    fun noStrayDeviceNameOrDirectoryDisplayNameWritersExistInServerMain() {
        val files = serverMainKotlinFiles()
        assertTrue(files.isNotEmpty())

        val strayRenameCalls = ArrayList<String>()
        val strayHubDevicesNameUpdates = ArrayList<String>()
        val strayDirMembersWrites = ArrayList<String>()

        val allowedDirMembersWriters = setOf(
            "OrganizationDirectory.kt",
            "HubServices.kt",       // applyToDirectory + reconcileDirectory (enrolment & startup drift heal)
            "DeviceNameService.kt", // authoritative rename projection
            "AdminApi.kt",          // moveToDepartment only (must not touch displayName)
        )

        for (file in files) {
            val name = file.name
            val code = codeLinesWithoutComments(file)
            val joined = code.joinToString("\n")

            if (name != "IdentityStore.kt" && name != "DeviceNameService.kt") {
                if (Regex("""\bidentities\.rename\s*\(|\.\s*rename\s*\(""").containsMatchIn(joined)) {
                    strayRenameCalls += name
                }
            }
            if (name != "IdentityStore.kt") {
                if (Regex("""UPDATE\s+hub_devices\s+SET\s+[^;]*\bname\s*=""").containsMatchIn(joined)) {
                    strayHubDevicesNameUpdates += name
                }
            }
            if (name !in allowedDirMembersWriters) {
                if (Regex("""(INSERT\s+INTO|UPDATE)\s+dir_members\b|\bregisterMember\s*\(|\bapplyEnrollment\s*\(""").containsMatchIn(joined)) {
                    strayDirMembersWrites += name
                }
            }
            if (name == "AdminApi.kt") {
                // AdminApi may only call registerMember for moveToDepartment, never setting displayName.
                val registerLines = code.filter { it.contains("registerMember") }
                assertTrue(
                    registerLines.all { it.contains("departmentId = targetDepartment") && !it.contains("displayName") },
                    "AdminApi.kt must only call registerMember for department moves: $registerLines",
                )
            }
        }

        assertTrue(strayRenameCalls.isEmpty(), "Stray IdentityStore.rename callers: $strayRenameCalls")
        assertTrue(strayHubDevicesNameUpdates.isEmpty(), "Stray UPDATE hub_devices SET name SQL: $strayHubDevicesNameUpdates")
        assertTrue(strayDirMembersWrites.isEmpty(), "Stray dir_members / registerMember writers: $strayDirMembersWrites")
    }

    @Test
    fun adminAuthServiceAndRelayFrameRouterUseSharedHubNamesClean() {
        val adminAuth = serverMainFile("AdminAuthService.kt").readText()
        val relayRouter = serverMainFile("RelayFrameRouter.kt").readText()

        assertFalse(adminAuth.contains("code >= 0x20"), "AdminAuthService must not keep inline cleaner")
        assertTrue(adminAuth.contains("HubNames.clean("), "AdminAuthService must use HubNames.clean")

        assertFalse(relayRouter.contains("code >= 0x20"), "RelayFrameRouter must not keep inline cleaner")
        assertTrue(relayRouter.contains("HubNames.clean("), "RelayFrameRouter must use HubNames.clean")
    }
}
