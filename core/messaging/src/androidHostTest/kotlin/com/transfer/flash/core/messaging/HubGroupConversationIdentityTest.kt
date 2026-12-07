@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.time.FlashTimeSource
import com.transfer.flash.core.enterprise.HubGroupRoster
import com.transfer.flash.core.enterprise.HubGroupRosterView
import com.transfer.flash.core.enterprise.HubRosterOfferPayload
import com.transfer.flash.core.enterprise.RosterAdoption
import com.transfer.flash.core.persistence.db.entity.ConversationEntity
import com.transfer.flash.core.security.enterprise.MemoryEnterpriseTrustStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ERROR-1103 (`docs/audit/2026-12-05-hub-group-unknown-device.md`): a hub group must stay a group with its own title.
 * - (A) A send, call or file used to rename a group whose title equals its id (a console group named "test" has id
 *   "test") to "Unknown device".
 * - (B) A group whose chat was deleted came back as a direct "Unknown device" chat when it was opened or sent to.
 * - Projection repairs rows damaged by either, and applies a hub-side rename.
 */
class HubGroupConversationIdentityTest {

    private val local = "dev-local"
    private val alice = "dev-alice"

    private class Time(var now: Long = 1_000_000L) : FlashTimeSource {
        override fun nowMs(): Long = now
    }

    private class RosterView(var roster: HubGroupRoster?) : HubGroupRosterView {
        override fun current(groupId: String, nowMs: Long) = roster?.takeIf { it.groupId == groupId }
        override fun isHubGroup(groupId: String) = roster?.groupId == groupId
        override fun offerFor(groupId: String, nowMs: Long): HubRosterOfferPayload? = null
        override fun groupIds(): Set<String> = setOfNotNull(roster?.groupId)
        override suspend fun refresh() {}
        override suspend fun clear() { roster = null }
        override suspend fun adopt(offer: HubRosterOfferPayload, offeredBy: String?) = RosterAdoption.INVALID
    }

    private inner class Rig(groupId: String, groupName: String, members: Set<String> = setOf(local, alice)) {
        val conversations = InMemoryConversationDao()
        val messages = InMemoryMessageDao()
        val outbox = InMemoryOutboxDao()
        val members = InMemoryGroupMemberDao()
        val deliveries = InMemoryGroupDeliveryDao()
        val trust = MemoryEnterpriseTrustStore()
        val view = RosterView(HubGroupRoster(groupId, groupName, 1L, members, setOf(alice), validUntilMs = 99_000_000L))
        val time = Time()
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val repo = RealFlashChatRepository(
            localDeviceId = local,
            localDisplayName = "Me",
            messageDao = messages,
            conversationDao = conversations,
            outboxDao = outbox,
            receiptDao = NoopReceiptDao(),
            draftDao = NoopDraftDao(),
            recentSearchDao = NoopRecentSearchDao(),
            reactionDao = NoopReactionDao(),
            groupMemberDao = this.members,
            groupDeliveryDao = deliveries,
            isOrgPeer = { it == alice },
            enterpriseTrustStore = trust,
            hubGroupRosters = view,
            peerNameResolver = { if (it == alice) "Alice" else null },
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            timeSource = time,
        )

        fun roster(name: String, version: Long, members: Set<String> = setOf(local, alice)) {
            view.roster = HubGroupRoster(view.roster!!.groupId, name, version, members, setOf(alice), validUntilMs = 99_000_000L)
        }

        fun close() {
            repo.close()
            scope.cancel()
        }
    }

    private val rigs = mutableListOf<Rig>()

    private fun rig(groupId: String, groupName: String, members: Set<String> = setOf(local, alice)): Rig =
        Rig(groupId, groupName, members).also { rigs += it }

    @After
    fun tearDown() {
        rigs.forEach { it.close() }
    }

    @Test
    fun aSendAndACallKeepAHubGroupTitleThatEqualsItsId() = runBlocking {
        val rig = rig(groupId = "test", groupName = "test")
        rig.repo.refreshHubGroupRosters()
        assertEquals(ConversationEntity(id = "test", title = "test", isGroup = true), rig.conversations.get("test")?.identity())

        assertTrue(rig.repo.sendTextToPersisted("test", "hello"))
        assertEquals("test", rig.conversations.get("test")?.title)
        assertTrue(rig.conversations.get("test")!!.isGroup)
        assertEquals(1, rig.deliveries.rows.size)

        rig.repo.recordCallEvent(alice, "call-1", "Alice", outgoing = false, video = false, durationMs = 0L, endedAt = 2_000_000L, groupId = "test")
        assertNotNull(rig.messages.getByLocalId("call-1"))
        assertEquals("test", rig.conversations.get("test")?.title)
        assertTrue(rig.conversations.get("test")!!.isGroup)
    }

    @Test
    fun aDeletedHubGroupComesBackAsAGroupWhenItIsOpenedOrSentTo() = runBlocking {
        val rig = rig(groupId = "hub-grp", groupName = "Platform")
        rig.repo.refreshHubGroupRosters()
        rig.repo.deleteConversations(setOf("hub-grp"))
        assertNull(rig.conversations.get("hub-grp"))

        rig.repo.openConversation("hub-grp")
        rig.repo.closeConversation()
        val reopened = rig.conversations.get("hub-grp")
        assertEquals("Platform", reopened?.title)
        assertEquals(true, reopened?.isGroup)

        rig.repo.deleteConversations(setOf("hub-grp"))
        rig.repo.sendTextTo("hub-grp", "after delete")
        val row = rig.conversations.get("hub-grp")
        assertEquals("Platform", row?.title)
        assertEquals(true, row?.isGroup)
        val sent = rig.messages.messages.values.single { it.text == "after delete" }
        assertEquals("hub-grp", sent.conversationId)
        assertEquals("the text went to the group's members, not to a direct peer", setOf(alice), rig.deliveries.rows.keys.map { it.second }.toSet())
    }

    @Test
    fun aTextToAHubGroupThisDeviceIsNotInCreatesNoDirectChat() = runBlocking {
        val rig = rig(groupId = "hub-grp", groupName = "Platform", members = setOf(alice, "dev-bob"))
        rig.trust.linkGroupToHub("hub-grp")
        rig.repo.refreshHubGroupRosters()
        assertNull(rig.conversations.get("hub-grp"))

        rig.repo.sendTextTo("hub-grp", "should not go anywhere")
        rig.repo.openConversation("hub-grp")
        rig.repo.closeConversation()

        assertNull(rig.conversations.get("hub-grp"))
        assertTrue(rig.messages.messages.isEmpty())
        assertTrue(rig.outbox.queue.isEmpty())
    }

    @Test
    fun projectionRepairsADamagedRowAndAppliesAHubRenameButNotOverALocalName() = runBlocking {
        val rig = rig(groupId = "hub-grp", groupName = "Platform")
        rig.trust.linkGroupToHub("hub-grp")
        rig.conversations.upsert(
            ConversationEntity(
                id = "hub-grp", title = "Unknown device", isGroup = false,
                pinned = true, muted = true, lastReadCursor = "m-9", sortOrder = 7L,
            ),
        )

        rig.repo.refreshHubGroupRosters()
        val repaired = rig.conversations.get("hub-grp")!!
        assertTrue(repaired.isGroup)
        assertEquals("Platform", repaired.title)
        assertTrue(repaired.pinned)
        assertTrue(repaired.muted)
        assertEquals("m-9", repaired.lastReadCursor)
        assertEquals(7L, repaired.sortOrder)

        rig.roster("Platform Team", version = 2L)
        rig.repo.refreshHubGroupRosters()
        assertEquals("Platform Team", rig.conversations.get("hub-grp")?.title)

        // A title set another way (a LAN rename of a hub-linked group) is not reverted to the roster's.
        rig.conversations.upsert(rig.conversations.get("hub-grp")!!.copy(title = "Our team"))
        rig.roster("Platform Group", version = 3L)
        rig.repo.refreshHubGroupRosters()
        assertEquals("Our team", rig.conversations.get("hub-grp")?.title)
    }

    @Test
    fun aDamagedRowWithNoRosterNameFallsBackToTheGroupId() = runBlocking {
        val rig = rig(groupId = "hub-grp", groupName = "")
        rig.trust.linkGroupToHub("hub-grp")
        rig.conversations.upsert(ConversationEntity(id = "hub-grp", title = "Unknown device", isGroup = true))
        rig.repo.refreshHubGroupRosters()
        assertEquals("hub-grp", rig.conversations.get("hub-grp")?.title)
        assertFalse(rig.conversations.get("hub-grp")?.title == "Unknown device")
    }

    /** Only the fields that make up a chat's identity; recency and cursors are not compared. */
    private fun ConversationEntity.identity() = ConversationEntity(id = id, title = title, isGroup = isGroup)
}
