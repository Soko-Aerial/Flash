package com.transfer.flash.core.persistence.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.persistence.db.entity.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** ERROR-1172, real Room and SQLite: which transfers belong to a muted chat. */
class MutedAttachmentJvmTest {

    @Test
    fun `an attachment is quiet only while its own chat is muted`() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder<FlashDatabase>(factory = FlashDatabaseConstructor::initialize)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        try {
            val conversations = database.conversationDao()
            val messages = database.messageDao()
            for (chat in listOf("quiet", "loud")) {
                conversations.upsert(ConversationEntity(id = chat, title = chat, isGroup = true, muted = chat == "quiet"))
                messages.insert(
                    MessageEntity(
                        localId = "m-$chat", conversationId = chat, senderId = "peer", senderName = "Peer", text = "",
                        sentAt = 1L, status = "DELIVERED", attachmentTransferId = "tx-$chat",
                    ),
                )
            }
            assertEquals(true, messages.attachmentInMutedChat("tx-quiet"))
            assertEquals(false, messages.attachmentInMutedChat("tx-loud"))
            assertEquals(false, messages.attachmentInMutedChat("tx-unknown"))

            conversations.setMuted("quiet", false)
            assertEquals(false, messages.attachmentInMutedChat("tx-quiet"))
        } finally {
            database.close()
        }
    }
}
