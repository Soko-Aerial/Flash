package com.transfer.flash.server.deploy

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * M2b (ADR-400, MASTER-MULTITENANT-PLAN §6b.4): the hub's Gradle modules depend on each other only as §6b.2 allows.
 *
 * Reads every `server/<module>/build.gradle.kts` and the runtime's `server/build.gradle.kts`, collects each
 * `project(":server:<name>")` it names (main and test configurations alike, `testFixtures(...)` included) and fails on:
 * - a module directory that is not in [ALLOWED] (a new module must be added to the table, and to §6b.2, on purpose);
 * - a module in [ALLOWED] that does not exist or is not included in `settings.gradle.kts`;
 * - an edge [ALLOWED] does not list (rules 1 and 2: feature modules never see each other except as listed, and nothing but
 *   the runtime sees `admin`; nothing sees the runtime);
 * - a cycle.
 *
 * [ALLOWED] mirrors the "May depend on" column of §6b.2. A module may use fewer edges than allowed (`files` needs only
 * `foundation` in main code today).
 */
class ServerModuleGraphTest {

    private companion object {
        /** The runtime module is `:server` itself, in `server/` (§6b.2 calls it `:server:runtime`). */
        const val RUNTIME = "runtime"

        val ALLOWED: Map<String, Set<String>> = mapOf(
            "foundation" to emptySet(),
            "identity" to setOf("foundation"),
            "directory" to setOf("foundation", "identity"),
            "calls" to setOf("foundation", "identity"),
            "messaging" to setOf("foundation", "identity", "directory", "calls"),
            "announcements" to setOf("foundation", "identity", "directory"),
            "files" to setOf("foundation", "identity", "directory"),
            "admin" to setOf("foundation", "identity", "directory", "calls", "messaging", "announcements", "files"),
            // M3: the master builds hubs only through the TenantRuntimeFactory the runtime gives it (§15, M3 decision 1).
            // Stream C (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5): the Cloudflare pool uses CloudflareApi and TurnAccount from calls.
            "master" to setOf("foundation", "identity", "mail", "calls"),
            // M6: the master's email; it never sees the master's schema (M6 explain-back decision 6).
            "mail" to setOf("foundation"),
        ).let { it + (RUNTIME to it.keys) }

        /** Modules only `master` uses: the runtime reaches them through the master, never directly (M6: the mail outbox). */
        val MASTER_ONLY: Set<String> = setOf("mail")

        /** `project(":server:<name>")`, or `project(":server")` itself (the runtime). */
        val SERVER_PROJECT = Regex("""project\(\s*":server(?::([A-Za-z0-9_-]+))?"\s*\)""")
        val INCLUDE = Regex("""include\(\s*":server:([A-Za-z0-9_-]+)"\s*\)""")
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return requireNotNull(dir) { "repository root not found" }
    }

    /** Non-comment lines of a build file. */
    private fun codeLines(file: File): List<String> =
        file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") && !it.startsWith("*") }

    /** module name -> the server modules its build file names. */
    private fun declaredGraph(): Map<String, Set<String>> {
        val server = File(repoRoot(), "server")
        val graph = sortedMapOf<String, Set<String>>()
        graph[RUNTIME] = edges(File(server, "build.gradle.kts"))
        server.listFiles().orEmpty()
            .filter { it.isDirectory && File(it, "build.gradle.kts").isFile }
            .forEach { graph[it.name] = edges(File(it, "build.gradle.kts")) }
        return graph
    }

    private fun edges(buildFile: File): Set<String> =
        codeLines(buildFile).flatMap { line ->
            SERVER_PROJECT.findAll(line).map { it.groupValues[1].ifEmpty { RUNTIME } }
        }.toSortedSet()

    @Test
    fun everyServerModuleIsInTheTableAndIncludedInTheBuild() {
        val declared = declaredGraph().keys
        assertEquals(ALLOWED.keys.toSortedSet(), declared.toSortedSet(), "server modules on disk vs the §6b.2 table")
        val included = codeLines(File(repoRoot(), "settings.gradle.kts"))
            .flatMap { line -> INCLUDE.findAll(line).map { it.groupValues[1] } }.toSet()
        assertEquals(ALLOWED.keys - RUNTIME, included, "server modules included in settings.gradle.kts vs the §6b.2 table")
    }

    @Test
    fun everyModuleDependsOnlyOnWhatTheTableAllows() {
        val violations = declaredGraph().flatMap { (module, deps) ->
            val allowed = ALLOWED[module].orEmpty()
            (deps - allowed).map { "$module -> $it" }
        }
        assertTrue(violations.isEmpty(), "edges not allowed by MASTER-MULTITENANT-PLAN §6b.2: $violations")
    }

    @Test
    fun noModuleDependsOnTheRuntimeOrOnItself() {
        val graph = declaredGraph()
        for ((module, deps) in graph) {
            assertTrue(module !in deps, "$module names itself")
            assertTrue(RUNTIME !in deps, "$module depends on the runtime")
        }
        val adminUsers = graph.filterValues { "admin" in it }.keys
        assertEquals(setOf(RUNTIME), adminUsers, "only the runtime may depend on admin")
    }

    @Test
    fun theModuleGraphHasNoCycle() {
        val graph = declaredGraph()
        val done = mutableSetOf<String>()
        fun visit(module: String, path: List<String>) {
            if (module in path) fail("cycle: ${(path.dropWhile { it != module } + module).joinToString(" -> ")}")
            if (!done.add(module)) return
            graph[module].orEmpty().forEach { visit(it, path + module) }
        }
        graph.keys.forEach { visit(it, emptyList()) }
    }

    @Test
    fun theFeatureModulesReallyAreSplit() {
        // Guards the guard: an edge parser that found nothing would pass every rule above.
        val graph = declaredGraph()
        assertEquals(ALLOWED.keys - RUNTIME - MASTER_ONLY, graph.getValue(RUNTIME), "the runtime wires every module but the master's own")
        for (module in MASTER_ONLY) assertTrue(module in graph.getValue("master"), "the master uses $module")
        assertEquals(setOf("foundation"), graph.getValue("identity"))
        assertTrue("calls" in graph.getValue("messaging"), "messaging uses CallSignalPolicy from calls")
    }
}
