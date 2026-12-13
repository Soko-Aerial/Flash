package com.transfer.flash.server.calls

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The readers of Cloudflare's v4 and GraphQL answers (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5, §5.6 "the parser on the fixture:
 * 0 keys, 1 key, many keys, an unknown key"). The fixture is the documentation's example, not a recorded live answer (see
 * `resources/cloudflare/README.txt`).
 *
 * Written without a build, not compiled or run.
 */
class CloudflareJsonTest {
    private fun fixture(name: String): String =
        requireNotNull(CloudflareJsonTest::class.java.getResourceAsStream("/cloudflare/$name")) { name }.use { String(it.readBytes(), Charsets.UTF_8) }

    private fun usage(vararg groups: String) =
        """{"data":{"viewer":{"accounts":[{"callsTurnUsageAdaptiveGroups":[${groups.joinToString(",")}]}]}},"errors":null}"""

    @Test
    fun theDocsExampleReadsOneKeyWithNoIngress() {
        val rows = assertNotNull(CloudflareJson.parseUsage(fixture("usage-docs-example.json")))
        assertEquals(listOf(KeyUsage("82a58d0aeabfa8f4a4e0c4a9efc9cda5", 160_040_068_147L, 0L)), rows)
    }

    @Test
    fun zeroManyAndUnknownKeys() {
        assertEquals(emptyList(), CloudflareJson.parseUsage(usage()))
        val many = assertNotNull(
            CloudflareJson.parseUsage(
                usage(
                    """{"dimensions":{"keyId":"a"},"sum":{"egressBytes":1,"ingressBytes":2}}""",
                    """{"dimensions":{"keyId":"b"},"sum":{"egressBytes":3.0e2,"ingressBytes":4}}""",
                    """{"dimensions":{"keyId":"not-ours"},"sum":{"egressBytes":5,"ingressBytes":6}}""",
                ),
            ),
        )
        assertEquals(listOf("a", "b", "not-ours"), many.map { it.keyId }, "an unknown key is reported, the caller maps it to Other")
        assertEquals(300L, many[1].egressBytes, "a sum written with an exponent")
    }

    @Test
    fun refusedOrBrokenAnswersAreNull() {
        assertNull(CloudflareJson.parseUsage("""{"data":null,"errors":[{"message":"not authorized"}]}"""))
        assertNull(CloudflareJson.parseUsage(usage("""{"dimensions":{"keyId":"a"},"sum":{"egressBytes":-1}}""")))
        assertNull(CloudflareJson.parseUsage(usage("""{"dimensions":{},"sum":{"egressBytes":1}}""")))
        assertNull(CloudflareJson.parseUsage("<html>"))
        assertTrue(CloudflareJson.isGraphqlOk(usage()))
    }

    @Test
    fun aCreatedKeyAndAKeyList() {
        val created = assertNotNull(
            CloudflareJson.parseCreatedKey(
                """{"success":true,"errors":[],"messages":[],"result":{"created":"2014-01-02T02:20:00Z","modified":"2014-01-02T02:20:00Z","name":"flash-org-acme","secret":"${"s".repeat(64)}","uid":"${"0".repeat(31)}1"}}""",
            ),
        )
        assertEquals("${"0".repeat(31)}1", created.uid)
        assertTrue(!created.toString().contains("s".repeat(64)), "toString hides the secret")
        assertNotNull(CloudflareJson.parseCreatedKey("""{"success":true,"result":{"uid":"abc","key":"${"k".repeat(64)}"}}"""), "the SDK's name for it")
        assertNull(CloudflareJson.parseCreatedKey("""{"success":false,"errors":[{"code":10000}]}"""))
        assertEquals(10000, CloudflareJson.errorCode("""{"success":false,"errors":[{"code":10000,"message":"x"}]}"""))

        val list = assertNotNull(
            CloudflareJson.parseKeyList(
                """{"success":true,"result":[{"uid":"abc","name":"flash-org-acme","created":"2026-12-10T10:00:00Z"},{"uid":"../x","name":"bad"},{"uid":"def","name":"n","created":"garbage"}]}""",
            ),
        )
        assertEquals(listOf("abc", "def"), list.map { it.uid }, "an unsafe uid is skipped")
        assertEquals(1_796_896_800_000L, list[0].createdAtMs)
        assertNull(list[1].createdAtMs)
    }
}
