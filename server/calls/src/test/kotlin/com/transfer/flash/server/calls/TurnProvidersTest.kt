package com.transfer.flash.server.calls

import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.security.SecretFileException
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * INTERNET-CALLS-CLOUDFLARE-PLAN §4.2: `FLASH_TURN_PROVIDER`, the two secret files, the refusal that names the missing variable,
 * and the default before C1 (coturn when `FLASH_TURN_SECRET` is set, otherwise none).
 *
 * Written without a build, not compiled or run.
 */
class TurnProvidersTest {
    private val dir: Path = Files.createTempDirectory("turn-providers")
    private val fake = FakeCloudflare { FakeCloudflare.Answer(201, FakeCloudflare.iceServersBody()) }

    @AfterTest
    fun tearDown() {
        fake.close()
        dir.toFile().deleteRecursively()
    }

    private fun file(name: String, text: String): String = dir.resolve(name).also { Files.writeString(it, text) }.toString()

    @Test
    fun theDefaultIsWhatItWasBeforeC1() {
        assertEquals(ServerConfig.TURN_NONE, ServerConfig().effectiveTurnProvider)
        val coturn = ServerConfig(turnUrls = listOf("turn:t.example:3478"), turnSharedSecret = "s")
        assertEquals(ServerConfig.TURN_COTURN, coturn.effectiveTurnProvider)
        assertIs<CoturnProvider>(TurnProviders.standalone(coturn))
        assertNull(TurnProviders.standalone(ServerConfig()))
        assertNull(TurnProviders.standalone(coturn.copy(turnProvider = ServerConfig.TURN_NONE)), "none switches coturn off")
        assertNull(TurnProviders.standalone(ServerConfig(turnSharedSecret = "s")), "a secret without a URL is still no TURN, as before")
    }

    @Test
    fun cloudflareWithoutBothFilesIsRefusedNamingTheVariable() {
        val noId = assertFailsWith<IllegalArgumentException> { ServerConfig(turnProvider = ServerConfig.TURN_CLOUDFLARE, cfTurnApiTokenFile = "/x") }
        assertTrue(noId.message!!.contains("FLASH_CF_TURN_KEY_ID_FILE"), noId.message)
        val noToken = assertFailsWith<IllegalArgumentException> { ServerConfig(turnProvider = ServerConfig.TURN_CLOUDFLARE, cfTurnKeyIdFile = "/x") }
        assertTrue(noToken.message!!.contains("FLASH_CF_TURN_API_TOKEN_FILE"), noToken.message)
        assertFailsWith<IllegalArgumentException> { ServerConfig(turnProvider = "twilio") }
        assertFailsWith<IllegalArgumentException> { ServerConfig(turnProvider = ServerConfig.TURN_COTURN) }
    }

    @Test
    fun aMissingOrEmptyFileIsRefusedWithoutItsContent() {
        val missing = ServerConfig(
            turnProvider = ServerConfig.TURN_CLOUDFLARE,
            cfTurnKeyIdFile = dir.resolve("nope").toString(),
            cfTurnApiTokenFile = file("token", FakeCloudflare.KEY_TOKEN),
        )
        val e = assertFailsWith<SecretFileException> { TurnProviders.standalone(missing) }
        assertTrue(e.message!!.contains(TurnProviders.KEY_ID_ENV))

        val badToken = missing.copy(cfTurnKeyIdFile = file("id", FakeCloudflare.KEY_ID), cfTurnApiTokenFile = file("token2", "has spaces in it"))
        val bad = assertFailsWith<IllegalArgumentException> { TurnProviders.standalone(badToken) }
        assertFalse(bad.message!!.contains("has spaces"), "the file's content is never in the message")
    }

    @Test
    fun cloudflareIsReadOnceCachedAndMakesNoRequestUntilAskedForCredentials() = runBlocking {
        val config = ServerConfig(
            turnProvider = ServerConfig.TURN_CLOUDFLARE,
            cfTurnKeyIdFile = file("id", "  ${FakeCloudflare.KEY_ID}\n"),
            cfTurnApiTokenFile = file("token", FakeCloudflare.KEY_TOKEN + "\n"),
        )
        capturingLogs { logs ->
            val provider = assertNotNull(TurnProviders.standalone(config, fake.api()))
            assertIs<CachedTurnProvider>(provider)
            assertTrue(fake.requests.isEmpty(), "building the provider never calls Cloudflare")
            assertFalse(provider.toString().contains(FakeCloudflare.KEY_ID))

            assertNotNull(provider.iceServersFor("alice", 3600L))
            assertNotNull(provider.iceServersFor("alice", 3600L))
            assertEquals(1, fake.requests.size)
            assertEquals("Bearer ${FakeCloudflare.KEY_TOKEN}", fake.requests.single().authorization, "the file was trimmed")

            val text = logs.allText()
            assertTrue(text.contains("key ${FakeCloudflare.KEY_ID.take(6)}"), text)
            assertFalse(text.contains(FakeCloudflare.KEY_ID) || text.contains(FakeCloudflare.KEY_TOKEN))
        }
    }
}
