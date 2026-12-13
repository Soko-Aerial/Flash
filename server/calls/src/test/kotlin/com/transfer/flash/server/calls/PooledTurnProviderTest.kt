@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.server.calls

import com.transfer.flash.core.hubprotocol.rest.HubIceServerDto
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * INTERNET-CALLS-CLOUDFLARE-PLAN §4.5 "Credential issuing in master mode": the organisation's primary key, the backup when the
 * primary fails (logged `failover=backup`), the primary again after 5 minutes, a cache per key, and the coturn fallback only
 * when no primary is assigned.
 *
 * Written without a build, not compiled or run.
 */
class PooledTurnProviderTest {
    private val primaryUid = "1111111111aaaaaaaaaa111111111111"
    private val backupUid = "2222222222bbbbbbbbbb222222222222"
    private val primaryToken = "primary-token-0123456789abcdefghijklmnopqrstuvwxyz0123456789ABCD"
    private val backupToken = "backup-token-0123456789abcdefghijklmnopqrstuvwxyz0123456789ABCDE"
    private val clock = AtomicLong(1_700_000_000_000L)

    @Volatile private var primaryStatus = 201
    private val fake = FakeCloudflare { request ->
        when {
            request.path.contains(primaryUid) -> FakeCloudflare.Answer(primaryStatus, if (primaryStatus == 201) FakeCloudflare.iceServersBody(username = "from-primary") else "{}")
            request.path.contains(backupUid) -> FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody(username = "from-backup"))
            else -> FakeCloudflare.Answer(404, "{}")
        }
    }

    @AfterTest
    fun tearDown() = fake.close()

    private var accounts: List<TurnAccount> = listOf(
        TurnAccount(TurnRole.PRIMARY, primaryUid, primaryToken),
        TurnAccount(TurnRole.BACKUP, backupUid, backupToken),
    )

    private fun pool(fallback: TurnCredentialProvider? = null) =
        PooledTurnProvider("acme", { accounts }, fake.api(maxAttempts = 1), fallback, { clock.get() })

    private fun TurnIssue.turnUser(): String = servers.first { it.username.isNotEmpty() }.username

    @Test
    fun thePrimaryIsUsedAndItsIssueIsCachedPerKeyAndDevice() = runBlocking {
        val p = pool()
        val first = assertNotNull(p.iceServersFor("alice", 3600L))
        assertEquals("from-primary", first.turnUser())
        assertSame(first, p.iceServersFor("alice", 3600L))
        assertEquals(1, fake.requests.size)
        p.iceServersFor("bob", 3600L)
        assertEquals(2, fake.requests.size)
    }

    @Test
    fun aFailingPrimaryFailsOverToTheBackupAndIsRetriedAfterFiveMinutes() = runBlocking {
        primaryStatus = 500
        val p = pool()
        capturingLogs { logs ->
            assertEquals("from-backup", assertNotNull(p.iceServersFor("alice", 3600L)).turnUser())
            assertTrue(logs.allText().contains("cf.api op=turn failover=backup org=acme"), logs.allText())
            assertTrue(!logs.allText().contains(primaryToken) && !logs.allText().contains(backupToken))
            assertTrue(!logs.allText().contains(primaryUid) && !logs.allText().contains(backupUid), "full key ids never logged")
        }
        val primaryAsked = fake.requests.count { it.path.contains(primaryUid) }

        // Within the 5 minutes the primary is not asked again (a new device misses the cache and goes straight to the backup).
        clock.addAndGet(PooledTurnProvider.RETRY_PRIMARY_AFTER_MS - 1)
        assertEquals("from-backup", assertNotNull(p.iceServersFor("bob", 3600L)).turnUser())
        assertEquals(primaryAsked, fake.requests.count { it.path.contains(primaryUid) })

        // After them, and with the primary healthy again, the next miss uses it.
        primaryStatus = 201
        clock.addAndGet(2)
        assertEquals("from-primary", assertNotNull(p.iceServersFor("carol", 3600L)).turnUser())
    }

    @Test
    fun bothAccountsFailingGivesNullNotTheCoturnFallback() = runBlocking {
        primaryStatus = 500
        accounts = listOf(TurnAccount(TurnRole.PRIMARY, primaryUid, primaryToken))
        val coturn = CoturnProvider(listOf("turn:coturn.example:3478"), "s") { clock.get() }
        assertNull(pool(fallback = coturn).iceServersFor("alice", 3600L))
    }

    @Test
    fun noPrimaryAssignedUsesTheMastersCoturnAsBefore() = runBlocking {
        accounts = emptyList()
        val coturn = CoturnProvider(listOf("turn:coturn.example:3478"), "s") { clock.get() }
        val issue = assertNotNull(pool(fallback = coturn).iceServersFor("alice", 3600L))
        assertEquals(listOf("turn:coturn.example:3478"), issue.servers.single().urls)
        assertTrue(fake.requests.isEmpty(), "no Cloudflare request for an organisation without an account")
        assertNull(pool(fallback = null).iceServersFor("alice", 3600L))
    }

    @Test
    fun aReplacedKeyNeverServesItsCachedIssue() = runBlocking {
        val p = pool()
        assertEquals("from-primary", assertNotNull(p.iceServersFor("alice", 3600L)).turnUser())
        accounts = listOf(TurnAccount(TurnRole.PRIMARY, backupUid, backupToken)) // the console moved the org to another key
        assertEquals("from-backup", assertNotNull(p.iceServersFor("alice", 3600L)).turnUser())
    }

    @Test
    fun aFailingAccountReadGivesNull() = runBlocking {
        val p = PooledTurnProvider("acme", { error("database down") }, fake.api(), null, { clock.get() })
        assertNull(p.iceServersFor("alice", 3600L))
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun theDocExampleShapeIsKeptWhole() {
        val parsed = CloudflareJson.parseIceServers(FakeCloudflare.iceServersBody())!!
        assertEquals(0, parsed.dropped)
        assertEquals(HubIceServerDto(urls = listOf("stun:stun.cloudflare.com:3478", "stun:stun.cloudflare.com:53")), parsed.servers[0])
    }
}
