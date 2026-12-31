package com.transfer.flash.server.core

import com.transfer.flash.server.http.HubRateLimits
import com.transfer.flash.server.e2e.E2eHub
import com.transfer.flash.server.e2e.ListedHooks
import com.transfer.flash.server.master.MasterRouteList
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Keeps `docs/protocol-routes.txt` (the checked-in REST surface of the hub) equal to the routes the running server really answers, so a
 * route added in code cannot go undocumented (REV docs gap: `POST /api/v1/departments`, `/groups`, `/admin/api/v1/delegation`, ... were
 * missing from `docs/protocol.md` for a whole release). A failure prints the new table; copy it to the file and describe the route in
 * `docs/protocol.md`.
 */
class RouteTableContractTest {

    private val hubs = ArrayList<E2eHub>()

    @AfterTest
    fun stop() = hubs.forEach { it.close() }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return requireNotNull(dir) { "repository root not found" }
    }

    @Test
    fun theCheckedInRouteListEqualsTheRoutesTheServerAnswers() {
        val hub = E2eHub(limits = { HubRateLimits.unlimited() }).provision().start().also { hubs += it }
        val actual = hub.services.engine.routeTable()
        assertTrue(actual.isNotEmpty(), "the routing tree could not be read")
        val actualText = actual.joinToString("\n", postfix = "\n")
        val file = File(repoRoot(), "docs/protocol-routes.txt")
        File(System.getProperty("user.dir"), "build/route-table.txt").also { it.parentFile.mkdirs() }.writeText(actualText)
        val expected = if (file.exists()) file.readText().replace("\r\n", "\n") else ""
        assertEquals(
            expected.lines().filter { it.isNotBlank() && !it.startsWith("#") },
            actual,
            "docs/protocol-routes.txt is out of date. Copy server/build/route-table.txt over it (keep the header comment) and document " +
                "the route in docs/protocol.md.\nCurrent table:\n$actualText",
        )
    }

    /** The routes only a hub its master runs answers (MASTER-MULTITENANT-PLAN §9.2) are the `# [tenant]` section of docs/master-routes.txt. */
    @Test
    fun theRoutesOnlyAMasterRunHubAnswersAreListedInTheMasterRouteFile() {
        val standalone = E2eHub(limits = { HubRateLimits.unlimited() }).provision().start().also { hubs += it }
        val tenant = E2eHub(limits = { HubRateLimits.unlimited() }, masterHooks = ListedHooks()).provision().start().also { hubs += it }
        val standaloneRoutes = standalone.services.engine.routeTable().toSet()
        val tenantRoutes = tenant.services.engine.routeTable()
        assertTrue(standaloneRoutes.all { it in tenantRoutes }, "a hub run by a master answers every standalone route too")
        MasterRouteList.assertMatches("tenant", tenantRoutes.filterNot { it in standaloneRoutes })
    }

    @Test
    fun directorySyncRouteConstantMatchesContractAndIsPresent() {
        assertEquals("/api/v1/directory/sync", com.transfer.flash.core.hubprotocol.HubContract.PATH_DIRECTORY_SYNC)
        val hub = E2eHub(limits = { HubRateLimits.unlimited() }).provision().start().also { hubs += it }
        val routes = hub.services.engine.routeTable()
        assertTrue(routes.contains("GET /api/v1/directory/sync"), "Directory sync route missing from route table")
    }

    /** The addresses a device must reach before it can have a token; `docs/protocol.md` names them. The join requests carry their own token. */
    private val publicRoutes = setOf(
        "GET /api/v1/auth/challenge", "POST /api/v1/auth/challenge", "POST /api/v1/auth/verify", "POST /api/v1/enroll", "POST /api/v1/enroll/renew",
        "GET /api/v1/hub", "GET /api/v1/revocations",
        "POST /api/v1/org-join-requests", "GET /api/v1/org-join-requests/{id}", "DELETE /api/v1/org-join-requests/{id}",
    )

    @Test
    fun everyApiRouteRefusesACallerWithoutAValidTokenExceptThePublicOnes() {
        val hub = E2eHub(limits = { HubRateLimits.unlimited() }, masterHooks = ListedHooks()).provision().start().also { hubs += it }
        val routes = hub.services.engine.routeTable().filter { " /api/v1/" in it }
        assertTrue(routes.size > 40, "only ${routes.size} routes")
        val client = HttpClient.newHttpClient()
        fun status(route: String, vararg headers: String): Int {
            val (method, path) = route.split(" ")
            val request = HttpRequest.newBuilder(URI(hub.url + path.replace(Regex("\\{[^}]+}"), "x")))
                .method(method, HttpRequest.BodyPublishers.ofString("{}")).header("Content-Type", "application/json")
            headers.toList().chunked(2).forEach { (name, value) -> request.header(name, value) }
            return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
        }
        assertEquals(publicRoutes, routes.filter { status(it) != 401 }.toSet(), "answered without a token")
        val claimed = arrayOf("Authorization", "Bearer made-up", "X-Device-Id", "admin-1", "X-Department", "eng")
        assertEquals(emptyList(), (routes - publicRoutes).filter { status(it, *claimed) != 401 }, "answered a made-up token")
    }
}
