package com.transfer.flash.server.master

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `docs/master-routes.txt`: the master's two listeners, each under its `# [name]` line. A test compares one section with the
 * routes its listener answers, and writes the live table to `build/master-routes-<name>.txt` to copy from when it differs.
 */
internal object MasterRouteList {
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return requireNotNull(dir) { "repository root not found" }
    }

    /** The route lines of section [name]: the lines after `# [name]` up to the next section, without comments. */
    private fun section(name: String): List<String> {
        val file = File(repoRoot(), "docs/master-routes.txt")
        val lines = if (file.exists()) file.readText().replace("\r\n", "\n").lines() else emptyList()
        val start = lines.indexOf("# [$name]")
        if (start < 0) return emptyList()
        return lines.drop(start + 1).takeWhile { !it.startsWith("# [") }.filter { it.isNotBlank() && !it.startsWith("#") }
    }

    fun assertMatches(name: String, actual: List<String>) {
        assertTrue(actual.isNotEmpty(), "the routing tree could not be read")
        val actualText = actual.joinToString("\n", postfix = "\n")
        File(System.getProperty("user.dir"), "build/master-routes-$name.txt").also { it.parentFile.mkdirs() }.writeText(actualText)
        assertEquals(
            section(name),
            actual,
            "docs/master-routes.txt section [$name] is out of date. Copy server/master/build/master-routes-$name.txt under its " +
                "'# [$name]' line and document the route in docs/protocol.md.\nCurrent table:\n$actualText",
        )
    }
}
