package com.transfer.flash.desktop

import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.core.engine.awaitReady
import com.transfer.flash.core.messaging.model.FlashMessageStatus
import com.transfer.flash.core.messaging.model.FlashMessageUi
import com.transfer.flash.core.security.pairing.PairingPhase
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferState
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Two whole desktop apps over real TLS on this computer: pair, talk, send a file, lose the other side halfway, and finish.
 *
 * Everything is the product's own: pairing, encrypted database, message outbox, transfers. Only the microphone and the operating
 * system's key store are stand-ins. It cannot show what two computers on a real network do.
 */
class TwoDesktopsJourneyTest {

    private val dirs = mutableListOf<File>()
    private val engines = mutableListOf<DesktopEngine>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        engines.forEach { runCatching { it.close() } }
        dirs.forEach { it.deleteRecursively() }
    }

    private fun dir(name: String) = Files.createTempDirectory("flash-journey-$name").toFile().also { dirs += it }

    /** Hidden, so that the only connection is the one the test makes. */
    private suspend fun started(state: File, received: File): DesktopEngine {
        val engine = testDesktopEngine(receivedRoot = received, stateDir = state).also { engines += it }
        engine.updateSettings { it.copy(saveLocation = received.absolutePath) }
        engine.setDiscoveryMode(FlashDiscoveryMode.GHOST)
        engine.start()
        engine.awaitReady()
        return engine
    }

    private suspend fun <T : Any> eventually(what: String, state: () -> Any? = { null }, value: suspend () -> T?): T =
        withTimeoutOrNull(60_000) {
            var found = value()
            while (found == null) {
                delay(5)
                found = value()
            }
            found
        } ?: fail("$what never happened: ${state()}")

    private fun DesktopEngine.sees(other: DesktopEngine) = network.activeSessions.value.containsKey(FlashDeviceId(other.localDeviceId))

    private suspend fun connect(ama: DesktopEngine, bo: DesktopEngine) {
        assertIs<FlashResult.Success<*>>(ama.network.connectManual("127.0.0.1", bo.boundPort))
        eventually("the connection") { Unit.takeIf { ama.sees(bo) && bo.sees(ama) } }
    }

    private suspend fun pair(ama: DesktopEngine, bo: DesktopEngine) {
        ama.pairing.beginPair(bo.localDeviceId, "Bo") {}
        eventually("the question on both screens", { ama.pairing.pairing.value to bo.pairing.pairing.value }) {
            Unit.takeIf {
                ama.pairing.pairing.value?.phase == PairingPhase.AwaitingLocalDecision &&
                    bo.pairing.pairing.value?.phase == PairingPhase.RequestReceived
            }
        }
        assertEquals(ama.pairing.pairing.value?.numericCode, bo.pairing.pairing.value?.numericCode)
        bo.pairing.acceptLocal()
        ama.pairing.acceptLocal()
        eventually("the pairing", { ama.pairing.pairing.value to bo.pairing.pairing.value }) {
            Unit.takeIf { ama.trust.isTrusted(FlashDeviceId(bo.localDeviceId)) && bo.trust.isTrusted(FlashDeviceId(ama.localDeviceId)) }
        }
    }

    private fun DesktopEngine.messages() = chats.conversationState.value.messages

    private suspend fun DesktopEngine.message(what: String, wanted: (FlashMessageUi) -> Boolean) =
        eventually(what, { messages().map { Triple(it.text, it.isMine, it.deliveryStatus) } }) { messages().singleOrNull(wanted) }

    private fun DesktopEngine.transfer(name: String): FlashTransfer? = transfers.activeTransfers.value.singleOrNull { it.fileName == name }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun payload(megabytes: Int): File = File(dir("payload"), "film-$megabytes.bin").apply {
        outputStream().buffered().use { out ->
            for (block in 0 until megabytes) out.write(ByteArray(1 shl 20) { (it * 31 + block).toByte() })
        }
    }

    @Test
    fun `two people pair, talk, and a file cut off by a restart is finished`() = runBlocking<Unit> {
        val ama = started(dir("ama"), dir("ama-received"))
        val boState = dir("bo")
        val boReceived = dir("bo-received")
        val bo = started(boState, boReceived)
        connect(ama, bo)
        pair(ama, bo)

        ama.chats.openConversation(bo.localDeviceId)
        bo.chats.openConversation(ama.localDeviceId)
        ama.chats.sendTextTo(bo.localDeviceId, "First line\nsecond line, 100 % sure")
        bo.message("the first message") { it.text == "First line\nsecond line, 100 % sure" && !it.isMine }
        ama.message("the tick on it") {
            it.isMine && it.deliveryStatus in setOf(FlashMessageStatus.Delivered, FlashMessageStatus.Read)
        }
        bo.chats.sendTextTo(ama.localDeviceId, "Yes")
        ama.message("the answer") { it.text == "Yes" && !it.isMine }

        // A fast computer can finish a file before it is paused; then a larger one is tried.
        val sender = ChatFileSender.of(ama, scope)
        val file = listOf(32, 128, 512).firstNotNullOf { size ->
            val file = payload(size)
            sender.send(bo.localDeviceId, "Bo", isGroup = false, uri = file.absolutePath, displayName = file.name, size = file.length())
            eventually("the offer") { bo.transfer(file.name) }
            bo.transfer(file.name)?.takeIf { it.state == FlashTransferState.Offered }?.let { bo.transfers.acceptIncoming(it.id) }
            eventually("the first part", { bo.transfer(file.name) }) { Unit.takeIf { (bo.transfer(file.name)?.bytesDone ?: 0L) > 1L shl 20 } }
            ama.transfers.pauseTransfer(ama.transfer(file.name)!!.id)
            file.takeIf { ama.transfer(it.name)?.state == FlashTransferState.Paused && bo.transfer(it.name)?.state != FlashTransferState.Completed }
        }

        bo.close()
        eventually("the lost connection") { Unit.takeIf { !ama.sees(bo) } }
        ama.chats.sendTextTo(bo.localDeviceId, "Written while you were away")

        val boAgain = started(boState, boReceived)
        assertEquals(bo.localDeviceId, boAgain.localDeviceId)
        assertTrue(boAgain.trust.isTrusted(FlashDeviceId(ama.localDeviceId)), "still paired")
        val kept = eventually("the unfinished file after the restart") { boAgain.transfer(file.name) }
        assertTrue(kept.bytesDone in (1L shl 20) until file.length(), "it keeps what arrived: ${kept.bytesDone} of ${file.length()}")
        boAgain.chats.openConversation(ama.localDeviceId)
        connect(ama, boAgain)
        boAgain.message("the message from before") { it.text == "Written while you were away" }

        assertIs<FlashResult.Success<*>>(ama.transfers.resumeTransfer(ama.transfer(file.name)!!.id))

        val done = eventually("the whole file", { boAgain.transfer(file.name) to ama.transfer(file.name) }) {
            boAgain.transfer(file.name)?.takeIf { it.state == FlashTransferState.Completed }
        }
        assertEquals(sha256(file), sha256(File(done.localPath!!)))
        eventually("the sender knows", { ama.transfer(file.name) }) { ama.transfer(file.name)?.takeIf { it.state == FlashTransferState.Completed } }
        assertEquals(
            listOf("First line\nsecond line, 100 % sure", "Yes", "Written while you were away"),
            boAgain.messages().map { it.text }.filter { it.isNotBlank() && !it.contains(file.name) },
            "each message once and in order",
        )
        boAgain.message("one message for the file") { message -> message.fileAttachments.any { it.name == file.name } }
    }
}
