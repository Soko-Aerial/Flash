package com.transfer.flash.notifications

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import com.transfer.flash.FlashLauncherIconController
import com.transfer.flash.MainActivity
import com.transfer.flash.R
import com.transfer.flash.core.messaging.EmptyFlashChatRepository
import com.transfer.flash.core.messaging.FlashChatRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FlashConversationNotificationPlatformTest {
    private val app = RuntimeEnvironment.getApplication()
    private val platformNotifications = checkNotNull(app.getSystemService(NotificationManager::class.java))
    private val platformShortcuts = checkNotNull(app.getSystemService(ShortcutManager::class.java))

    @After
    fun resetNotificationState() {
        FlashNotificationManager.conversationDescriptorResolver = null
        FlashNotificationManager.history.clearAll()
    }

    @Test
    fun `a live group rename wins over the descriptor of the posted notification`() {
        val id = "rename-group"
        var title = "Old group title"
        FlashNotificationManager.conversationDescriptorResolver = { FlashConversationDescriptor(title, true) }
        FlashNotificationManager.showMessage(app, id, "Ada", "Message")
        assertEquals("Old group title", conversationStyle(id).conversationTitle.toString())

        title = "New group title"
        FlashNotificationManager.refreshAfterReply(app, id, "Reply")

        assertEquals("New group title", conversationStyle(id).conversationTitle.toString())
        assertEquals(listOf("Message", "Reply"), conversationStyle(id).messages.map { it.text.toString() })
    }

    @Test
    fun `cold reply with no descriptor keeps the existing launcher label and transcript`() {
        val id = "02c5906c-adf7-416b-96a2-3c94a3b58c71"
        seedConversationShortcut(id, "Ada Lovelace")
        seedConversationNotification(id, "Message")

        FlashNotificationManager.refreshAfterReply(app, id, "Reply")

        assertEquals("Ada Lovelace", dynamicShortcuts().single().longLabel.toString())
        assertEquals(listOf("Message", "Reply"), conversationStyle(id).messages.map { it.text.toString() })
        assertTrue(notification(id).flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    @Test
    fun `posting messages enforces the dynamic conversation budget`() {
        shadowOf(platformShortcuts).setMaxShortcutCountPerActivity(6)
        for (i in 1..4) FlashNotificationManager.showMessage(app, "budget-$i", "Peer $i", "Message")

        assertEquals(setOf(shortcutIdFor("budget-3"), shortcutIdFor("budget-4")), dynamicShortcuts().map { it.id }.toSet())
    }

    @Test
    fun `launcher icon switch moves a shortcut retained by Android after app restart`() {
        val id = "cold-shortcut"
        seedConversationShortcut(id, "Grace Hopper")
        val target = FlashLauncherIconController.Preset.Midnight
        assertTrue(FlashLauncherIconController(app).selectPreset(target))

        FlashNotificationManager.republishConversationShortcuts(app)

        val shortcut = dynamicShortcuts().single()
        assertEquals(target.aliasClassName, shortcut.activity?.className)
        assertEquals("Grace Hopper", shortcut.longLabel.toString())
        assertEquals(id, shortcut.intent.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID))
    }

    @Test
    fun `icon switch restores a shortcut removed when Android disables the old alias`() {
        val id = "shortcut-to-realias"
        seedConversationShortcut(id, "Grace Hopper")
        val target = FlashLauncherIconController.Preset.Amber

        assertTrue(FlashNotificationManager.changeLauncherIcon(app) {
            val changed = FlashLauncherIconController(app).selectPreset(target)
            if (changed) ShortcutManagerCompat.removeDynamicShortcuts(app, listOf(shortcutIdFor(id)))
            changed
        })

        assertEquals(target.aliasClassName, dynamicShortcuts().single().activity?.className)
    }

    @Test
    fun `empty missing rejected and timed-out replies silently restore the existing reply action`() = runBlocking {
        val id = "failed-reply"
        val cases = listOf<Triple<CharSequence, FlashReplyOutcome?, suspend () -> FlashChatRepository?>>(
            Triple(" ", FlashReplyOutcome.Empty, { error("A blank reply started the engine") }),
            Triple("hello", FlashReplyOutcome.NoRepository, { null }),
            Triple("hello", FlashReplyOutcome.Failed("The conversation cannot accept this reply"), { EmptyFlashChatRepository }),
            Triple("hello", null, { awaitCancellation() }),
        )
        for ((text, expected, load) in cases) {
            seedConversationNotification(id, "Previous", spinner = true)
            val timeout = if (expected == null) 100L else 2_000L

            assertEquals(expected, finishNotificationReply(app, id, text, timeout, load))

            val refreshed = notification(id)
            assertEquals(listOf("Previous"), conversationStyle(id).messages.map { it.text.toString() })
            assertTrue(refreshed.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
            assertFalse(refreshed.extras.getBoolean("android.remoteInputSpinner"))
            assertFalse(refreshed.extras.getBoolean("android.hideSmartReplies"))
            val action = checkNotNull(NotificationCompat.getAction(refreshed, 0))
            assertEquals(KEY_TEXT_REPLY, action.remoteInputs?.single()?.resultKey)
            assertEquals(NotificationCompat.Action.SEMANTIC_ACTION_REPLY, action.semanticAction)
        }
    }

    @Test
    fun `reply refresh waits for persistence and cannot restore a removed notification`() = runBlocking {
        val id = "remove-while-replying"
        FlashNotificationManager.showMessage(app, id, "Ada", "Previous")
        val started = CompletableDeferred<Unit>()
        val committed = CompletableDeferred<Unit>()
        val repository = object : FlashChatRepository by EmptyFlashChatRepository {
            override suspend fun sendTextToPersisted(conversationId: String, text: String): Boolean {
                started.complete(Unit)
                committed.await()
                return true
            }
        }
        val finished = async { finishNotificationReply(app, id, "New reply", 2_000L) { repository } }
        started.await()
        assertFalse(finished.isCompleted)
        assertEquals(listOf("Previous"), conversationStyle(id).messages.map { it.text.toString() })

        FlashNotificationManager.removeConversation(app, id)
        committed.complete(Unit)

        assertEquals(FlashReplyOutcome.Sent(id, "New reply"), finished.await())
        assertNull(notificationOrNull(id))
        assertTrue(FlashNotificationManager.history.entries(id).isEmpty())
        assertTrue(dynamicShortcuts().isEmpty())
    }

    @Test
    fun `deleting a chat or leaving a group removes its shortcut and display state`() {
        FlashNotificationManager.showMessage(app, "chat", "Ada", "Previous")
        FlashNotificationManager.showMessage(app, "group", "Bo", "Previous", groupTitle = "Old group")
        assertEquals(2, dynamicShortcuts().size)

        FlashNotificationManager.removeConversation(app, "chat")
        assertEquals(listOf(shortcutIdFor("group")), dynamicShortcuts().map { it.id })
        assertNull(notificationOrNull("chat"))
        assertTrue(FlashNotificationManager.history.entries("chat").isEmpty())

        FlashNotificationManager.removeConversation(app, "group")
        assertTrue(dynamicShortcuts().isEmpty())
        assertNull(notificationOrNull("group"))
        assertTrue(FlashNotificationManager.history.entries("group").isEmpty())

        FlashNotificationManager.showMessage(app, "group", "Renamed peer", "After removal")
        assertEquals("Renamed peer", dynamicShortcuts().single().longLabel.toString())
        assertFalse(conversationStyle("group").isGroupConversation)
    }

    @Test
    fun `remove all clears persisted conversation notifications but leaves other shortcut and notification types`() {
        seedConversationNotification("cold", "Previous")
        seedConversationShortcut("cold", "Ada")
        val other = ShortcutInfoCompat.Builder(app, "other")
            .setShortLabel("Other")
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.test/other")))
            .build()
        assertTrue(ShortcutManagerCompat.addDynamicShortcuts(app, listOf(other)))
        FlashNotificationManager.showAnnouncement(app, "notice", "Announcement")

        FlashNotificationManager.removeAllConversations(app)

        assertNull(notificationOrNull("cold"))
        assertEquals(listOf("other"), dynamicShortcuts().map { it.id })
        assertTrue(platformNotifications.activeNotifications.any { it.notification.channelId == FlashNotificationManager.CHANNEL_ANNOUNCEMENTS })
    }

    @Test
    fun `refresh cannot change a colliding chat or a plain join request`() {
        // Java String hashes collide for Aa and BB, so they share the legacy notification slot.
        assertEquals(FlashNotificationManager.notificationIdFor("Aa"), FlashNotificationManager.notificationIdFor("BB"))
        FlashNotificationManager.showMessage(app, "Aa", "Ada", "A")
        val initial = notification("Aa")
        val firstReply = checkNotNull(NotificationCompat.getAction(initial, 0))
        assertFalse(checkNotNull(firstReply.actionIntent).isImmutable)
        FlashNotificationManager.showMessage(app, "BB", "Bo", "B")
        val secondReply = checkNotNull(NotificationCompat.getAction(notification("BB"), 0))
        assertFalse(checkNotNull(firstReply.actionIntent) == checkNotNull(secondReply.actionIntent))

        FlashNotificationManager.refreshAfterReply(app, "Aa", "Reply to A")
        assertEquals(listOf("B"), conversationStyle("BB").messages.map { it.text.toString() })

        FlashNotificationManager.showJoinRequest(app, "BB", "Team", "Visitor")
        FlashNotificationManager.refreshWithoutAddingReply(app, "BB")
        val notice = notification("BB")
        assertEquals(0, NotificationCompat.getActionCount(notice))
        assertEquals("Visitor wants to join", notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `platform registers the inline reply receiver as non-exported`() {
        val component = ComponentName(app, FlashMessageReplyReceiver::class.java)
        val receiver = app.packageManager.getReceiverInfo(component, PackageManager.ComponentInfoFlags.of(0))
        assertFalse(receiver.exported)
    }

    private fun seedConversationShortcut(id: String, title: String) {
        val info = ShortcutInfoCompat.Builder(app, shortcutIdFor(id))
            .setActivity(ComponentName(app.packageName, FlashLauncherIconController.Preset.Default.aliasClassName))
            .setShortLabel(title)
            .setLongLabel(title)
            .setLongLived(true)
            .setIntent(Intent(app, MainActivity::class.java).apply {
                action = ACTION_VIEW_CONVERSATION
                putExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID, id)
            })
            .build()
        assertTrue(ShortcutManagerCompat.addDynamicShortcuts(app, listOf(info)))
    }

    private fun seedConversationNotification(id: String, body: String, spinner: Boolean = false) {
        FlashNotificationManager.initChannels(app)
        val notificationId = FlashNotificationManager.notificationIdFor(id)
        val intent = Intent(app, FlashMessageReplyReceiver::class.java).apply {
            action = ACTION_REPLY
            data = Uri.parse("flash-notification://conversation/" + Uri.encode(id))
            putExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID, id)
        }
        val pendingIntent = PendingIntent.getBroadcast(app, notificationId, intent, PendingIntent.FLAG_MUTABLE)
        val reply = NotificationCompat.Action.Builder(android.R.drawable.ic_menu_send, "Reply", pendingIntent)
            .addRemoteInput(RemoteInput.Builder(KEY_TEXT_REPLY).build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()
        val notification = NotificationCompat.Builder(app, FlashNotificationManager.CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setShortcutId(shortcutIdFor(id))
            .setStyle(buildConversationStyle("You", null, false, listOf(FlashConversationMessageSpec("Ada", body, 1))))
            .addAction(reply)
            .apply {
                if (spinner) {
                    extras.putBoolean("android.remoteInputSpinner", true)
                    extras.putBoolean("android.hideSmartReplies", true)
                }
            }
            .build()
        platformNotifications.notify(notificationId, notification)
    }

    private fun dynamicShortcuts(): List<ShortcutInfoCompat> = ShortcutManagerCompat.getDynamicShortcuts(app)

    private fun notificationOrNull(id: String): Notification? =
        platformNotifications.activeNotifications.singleOrNull { it.id == FlashNotificationManager.notificationIdFor(id) }?.notification

    private fun notification(id: String): Notification = checkNotNull(notificationOrNull(id))

    private fun conversationStyle(id: String): NotificationCompat.MessagingStyle =
        checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification(id)))
}
