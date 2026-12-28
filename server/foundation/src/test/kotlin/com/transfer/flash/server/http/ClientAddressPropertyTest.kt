package com.transfer.flash.server.http

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * HUB-R-006 (docs/testing/BUSINESS-RULES.md): `X-Forwarded-For` is believed only from a trusted proxy, and then the
 * right-most entry that is not itself a trusted proxy is the client (REV-01). A client may prepend anything; it cannot
 * forge what its proxies appended.
 *
 * Each case is built so the right answer is known by construction (not recomputed with the production loop):
 * `[forged entries the client typed] , realClient , [trusted proxies that appended]`, received from a trusted proxy.
 * Seeded so a failure names its input.
 *
 * Written 2026-12-10 without a build (TQ Stage 4). Status WRITTEN until it has run and been mutation-checked
 * (mutations: iterate the chain left to right; drop the `!isTrusted(remoteAddress)` early return).
 */
class ClientAddressPropertyTest {

    private val proxies = TrustedProxies(listOf("10.0.0.0/8", "fd00::/8"))
    private val random = Random(20261210L)

    private fun trustedHop(): String =
        if (random.nextBoolean()) "10.${random.nextInt(256)}.${random.nextInt(256)}.${random.nextInt(1, 255)}"
        else "fd00::${random.nextInt(1, 0xffff).toString(16)}"

    private fun untrustedClient(): String =
        if (random.nextInt(4) == 0) "2001:db8::${random.nextInt(1, 0xffff).toString(16)}"
        else "${random.nextInt(11, 224)}.${random.nextInt(256)}.${random.nextInt(256)}.${random.nextInt(1, 255)}"

    private fun anyAddress(): String = if (random.nextBoolean()) trustedHop() else untrustedClient()

    @Test
    fun `the resolved client is never a trusted proxy when an untrusted hop exists`() {
        repeat(2_000) {
            // Given a client that typed forged entries, then its real address, then 0..3 trusted proxies that appended
            val forged = List(random.nextInt(0, 4)) { anyAddress() }
            val realClient = untrustedClient()
            val appended = List(random.nextInt(0, 4)) { trustedHop() }
            val header = (forged + realClient + appended).joinToString(if (random.nextBoolean()) ", " else ",")
            val remote = trustedHop()

            // When the hub resolves the client address
            val resolved = proxies.clientAddress(remote, header)

            // Then it is exactly the real client, whatever was forged in front of it
            assertEquals(realClient, resolved, "remote=$remote header=$header")
        }
    }

    @Test
    fun `a direct untrusted peer is always its own address whatever header it sends`() {
        repeat(2_000) {
            val remote = untrustedClient()
            val header = List(random.nextInt(0, 5)) { anyAddress() }.joinToString(", ")

            assertEquals(remote, proxies.clientAddress(remote, header.ifEmpty { null }), "header=$header")
        }
    }

    @Test
    fun `garbage to the right of the real client makes the hub keep the proxy address`() {
        val garbage = listOf("not-an-ip", "1.2.3", "999.1.1.1", "::g", "unknown", "_hidden")
        repeat(500) {
            val remote = trustedHop()
            val header = listOf(untrustedClient(), garbage[random.nextInt(garbage.size)], trustedHop()).joinToString(", ")

            assertEquals(remote, proxies.clientAddress(remote, header), "header=$header")
        }
    }
}
