package com.transfer.flash.notifications

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Verifies Phase 4 A4.7 notification and shortcut name behaviour on [FlashNotificationManager]:
 * - [FlashNotificationManager.peerNameResolver] is consulted at notification post time
 * - [FlashNotificationManager.onConversationTitleChanged] invalidates cached shortcut state and
 *   republishes the launcher shortcut label immediately (both with and without an active notification)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FlashNotificationNameRefreshTest {
    private val app = RuntimeEnvironment.getApplication()
    private val platformNotifications = checkNotNull(app.getSystemService(NotificationManager::class.java))

    @After
    fun resetNotificationState() {
        FlashNotificationManager.conversationDescriptorResolver = null
        FlashNotificationManager.peerNameResolver = null
        FlashNotificationManager.localUserNameResolver = null
        FlashNotificationManager.removeAllConversations(app)
        FlashNotificationManager.history.clearAll()
    }

    private fun dynamicShortcuts(): List<ShortcutInfoCompat> = ShortcutManagerCompat.getDynamicShortcuts(app)

    private fun activeNotification(conversationId: String): Notification =
        checkNotNull(
            platformNotifications.activeNotifications.singleOrNull {
                it.tag == FlashNotificationManager.conversationNotificationTag(conversationId) &&
                    it.id == FlashNotificationManager.CONVERSATION_NOTIFICATION_ID
            }?.notification,
        )

    @Test
    fun `showMessage resolves live peer name at post time and onConversationTitleChanged updates shortcut and notification`() {
        val peerId = "peer-rename-1"
        var currentPeerName = "Old Peer Name"
        FlashNotificationManager.peerNameResolver = { id -> if (id == peerId) currentPeerName else null }

        FlashNotificationManager.showMessage(app, peerId, "Stale Wire Name", "Hello there")

        assertEquals("Old Peer Name", dynamicShortcuts().single().longLabel.toString())
        assertEquals(
            listOf("Old Peer Name"),
            NotificationCompat.getPeople(activeNotification(peerId)).map { it.name.toString() },
        )

        currentPeerName = "New Peer Name"
        FlashNotificationManager.onConversationTitleChanged(app, peerId)

        val updatedShortcut = dynamicShortcuts().single()
        assertEquals("New Peer Name", updatedShortcut.shortLabel.toString())
        assertEquals("New Peer Name", updatedShortcut.longLabel.toString())
        val refreshed = activeNotification(peerId)
        assertTrue(refreshed.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(
            listOf("New Peer Name"),
            NotificationCompat.getPeople(refreshed).map { it.name.toString() },
        )
    }

    @Test
    fun `onConversationTitleChanged republishes shortcut label even when notification was cleared`() {
        val peerId = "peer-rename-cleared"
        var currentPeerName = "Initial Name"
        FlashNotificationManager.conversationDescriptorResolver = { id ->
            if (id == peerId) FlashConversationDescriptor(title = currentPeerName, isGroup = false) else null
        }

        FlashNotificationManager.showMessage(app, peerId, "Initial Name", "Ping")
        FlashNotificationManager.clearConversation(app, peerId)
        assertEquals("Initial Name", dynamicShortcuts().single().longLabel.toString())

        currentPeerName = "Renamed After Clear"
        FlashNotificationManager.onConversationTitleChanged(app, peerId)

        val updatedShortcut = dynamicShortcuts().single()
        assertEquals("Renamed After Clear", updatedShortcut.shortLabel.toString())
        assertEquals("Renamed After Clear", updatedShortcut.longLabel.toString())
    }
}
