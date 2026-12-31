package com.transfer.flash.desktop

import com.transfer.flash.core.common.model.FlashDevice
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashTransportType
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.engine.group.GroupFileSender
import com.transfer.flash.core.messaging.EmptyFlashChatRepository
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.core.messaging.model.FlashGroupMemberUi
import com.transfer.flash.core.transfer.FlashTransferRepository
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferId
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** ERROR-1187: a file dropped on the window was sent, but its message went to the stand-in from before the chats were ready. */
class ChatFileSenderTest {
    private val sentTo = CopyOnWriteArrayList<String>()
    private val messages = CopyOnWriteArrayList<String>()
    private var sendWorks = true

    private val transfers = object : FlashTransferRepository {
        override val activeTransfers = MutableStateFlow(emptyList<FlashTransfer>())
        override suspend fun sendFile(targetDevice: FlashDevice, fileUri: String, displayName: String, fileSize: Long): FlashResult<FlashTransferId> {
            sentTo += "${targetDevice.id.value} ${targetDevice.transportType} $displayName"
            return if (sendWorks) FlashResult.Success(FlashTransferId("t-1")) else FlashResult.Failure(FlashError.NetworkUnavailable("off"))
        }
        override suspend fun pauseTransfer(transferId: FlashTransferId) = FlashResult.Success(Unit)
        override suspend fun resumeTransfer(transferId: FlashTransferId) = FlashResult.Success(Unit)
        override suspend fun cancelTransfer(transferId: FlashTransferId) = FlashResult.Success(Unit)
    }

    private val realChats = object : FlashChatRepository by EmptyFlashChatRepository {
        override suspend fun groupMembers(groupId: String) = listOf("me", "ama", "kofi").map { FlashGroupMemberUi(it, it, it.take(1)) }

        override fun sendAttachment(
            conversationId: String, transferId: String, fileName: String, mimeType: String, sizeBytes: Long, localPath: String?,
            voiceDurationMs: Long, voiceAmplitudes: List<Int>,
        ) {
            messages += "$conversationId $transferId $fileName $mimeType $sizeBytes $localPath"
        }
    }

    /** What the engine answers: the stand-in until the database is open. */
    private var chats: FlashChatRepository = EmptyFlashChatRepository

    private suspend fun sending(use: (ChatFileSender) -> Unit) = coroutineScope {
        val sender = ChatFileSender(
            scope = this,
            transfers = { transfers },
            chats = { chats },
            transportOf = { null },
            groupSender = { chats, transfers ->
                GroupFileSender(
                    localDeviceId = { "me" },
                    groupMembers = { chats.groupMembers(it) },
                    deviceFor = { id, name -> FlashDevice(FlashDeviceId(id), name, FlashTransportType.LAN) },
                    announce = { _, _, _, _, _, _, _, _, _, _, _, _ -> true },
                    sendFile = { device, uri, name, size, transferId, wireFileId ->
                        transfers.sendFile(device, uri, name, size, transferId, wireFileId)
                    },
                    sendGroupAttachment = { groupId, _, _, name, _, _, _, _, _ -> messages += "$groupId $name" },
                    idFactory = { "id" },
                )
            },
        )
        use(sender)
    }

    @Test
    fun `a sender made before the chats were ready writes the message to the chats that are ready now`() = runBlocking {
        sending { sender ->
            chats = realChats
            sender.send("ama", "Ama", isGroup = false, uri = "file:/a%20b.jpg", displayName = "a b.jpg", size = 5)
        }
        assertEquals(listOf("ama LAN a b.jpg"), sentTo)
        assertEquals(listOf("ama t-1 a b.jpg image/jpeg 5 file:/a%20b.jpg"), messages)
    }

    @Test
    fun `a sender made before the chats were ready reaches the members of a group`() = runBlocking {
        sending { sender ->
            chats = realChats
            sender.send("g2-1", "Team", isGroup = true, uri = "file:/a.txt", displayName = "a.txt", size = 5)
        }
        assertEquals(listOf("ama LAN a.txt", "kofi LAN a.txt"), sentTo.sorted())
        assertEquals(listOf("g2-1 a.txt"), messages)
    }

    @Test
    fun `a file that could not be sent leaves no message`() = runBlocking {
        chats = realChats
        sendWorks = false
        sending { it.send("ama", "Ama", isGroup = false, uri = "file:/a.txt", displayName = "a.txt", size = 5) }
        assertEquals(1, sentTo.size)
        assertEquals(emptyList(), messages)
    }
}
