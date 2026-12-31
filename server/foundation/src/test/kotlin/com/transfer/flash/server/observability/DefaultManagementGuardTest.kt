package com.transfer.flash.server.observability

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals

/** SEC-16, REL-13: who may read the pages that describe the hub's inside. The in-memory test host calls from "localhost". */
class DefaultManagementGuardTest {

    private fun allows(guard: ManagementGuard, vararg headers: Pair<String, String>): Boolean {
        var answer = false
        testApplication {
            routing { get("/") { call.respondText(guard.allows(call as ApplicationCall).toString()) } }
            answer = client.get("/") { headers.forEach { (name, value) -> header(name, value) } }.bodyAsText().toBoolean()
        }
        return answer
    }

    @Test
    fun `a program on the hub machine itself may read them without a token`() {
        assertEquals(true, allows(DefaultManagementGuard(token = null, allowLoopback = true)))
        assertEquals(true, allows(DefaultManagementGuard(token = "s3cret", allowLoopback = true)))
    }

    @Test
    fun `being on the hub machine counts for nothing when it is switched off`() {
        assertEquals(false, allows(DefaultManagementGuard(token = null, allowLoopback = false)))
        assertEquals(false, allows(DefaultManagementGuard(token = "", allowLoopback = false), "Authorization" to "Bearer "))
    }

    @Test
    fun `a request that any proxy passed on is not local`() {
        for (name in listOf("X-Forwarded-For", "Forwarded", "X-Real-IP")) {
            assertEquals(false, allows(DefaultManagementGuard(token = null, allowLoopback = true), name to "127.0.0.1"), name)
        }
    }

    @Test
    fun `the token works through a proxy and only when it is exactly right`() {
        val guard = DefaultManagementGuard(token = "s3cret", allowLoopback = false)
        val proxied = "X-Forwarded-For" to "203.0.113.9"
        assertEquals(true, allows(guard, proxied, "Authorization" to "Bearer s3cret"))
        for (wrong in listOf("Bearer s3cre", "Bearer s3cret2", "Bearer ", "s3cret", "Basic s3cret")) {
            assertEquals(false, allows(guard, proxied, "Authorization" to wrong), wrong)
        }
    }
}
