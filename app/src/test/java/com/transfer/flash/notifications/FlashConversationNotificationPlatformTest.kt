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
        FlashNotificationManager.removeAllConversations(app)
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
    fun `an empty reply silently restores the existing reply action`() = runBlocking {
        val id = "empty-reply"
        seedConversationNotification(id, "Previous", spinner = true)

        val outcome = finishNotificationReply(app, id, " ", "client-e", 2_000L) { error("A blank reply started the engine") }

        assertEquals(FlashReplyOutcome.Empty, outcome)
        val refreshed = notification(id)
        assertEquals(listOf("Previous"), lines(id))
        assertTrue(refreshed.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertFalse(refreshed.extras.getBoolean("android.remoteInputSpinner"))
        assertFalse(refreshed.extras.getBoolean("android.hideSmartReplies"))
        assertReplyAction(refreshed)
    }

    @Test
    fun `a reply that could not be persisted keeps its text and offers Retry and Reply`() = runBlocking {
        val cases = listOf<Pair<FlashReplyOutcome, suspend () -> FlashChatRepository?>>(
            FlashReplyOutcome.NoRepository to { null },
            FlashReplyOutcome.Failed("disk full", retryable = true) to {
                object : FlashChatRepository by EmptyFlashChatRepository {
                    override suspend fun sendTextToPersisted(conversationId: String, text: String, clientMessageId: String): Boolean =
                        error("disk full")
                }
            },
        )
        for ((index, case) in cases.withIndex()) {
            val (expected, load) = case
            val id = "failed-reply-$index"
            seedConversationNotification(id, "Previous", spinner = true)

            assertEquals(expected, finishNotificationReply(app, id, "hello", "client-$index", 2_000L, loadRepository = load))

            val refreshed = notification(id)
            assertEquals(listOf("Previous", notSentLine("hello")), lines(id))
            // The unsent line is the person's own, drawn as the style's user rather than as a named sender.
            assertNull(conversationStyle(id).messages.last().person)
            assertEquals(NOT_SENT_SUBTEXT, refreshed.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
            assertFalse(refreshed.extras.getBoolean("android.remoteInputSpinner"))
            val retry = retryIntent(refreshed)
            assertEquals("hello", retry.getStringExtra(EXTRA_RETRY_TEXT))
            assertEquals("client-$index", retry.getStringExtra(EXTRA_CLIENT_MESSAGE_ID))
            assertEquals(id, retry.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID))
            assertReplyAction(refreshed)
        }
    }

    @Test
    fun `a refused reply keeps its text and removes the Reply action`() = runBlocking {
        val id = "refused-reply"
        seedConversationNotification(id, "Previous", spinner = true)

        val outcome = finishNotificationReply(app, id, "hello", "client-x", 2_000L) { EmptyFlashChatRepository }

        assertEquals(FlashReplyOutcome.Failed(REPLY_REFUSED_CAUSE, retryable = false), outcome)
        val refreshed = notification(id)
        assertEquals(listOf("Previous", notSentLine("hello")), lines(id))
        assertEquals(0, NotificationCompat.getActionCount(refreshed))
    }

    @Test
    fun `a failed reply is posted again when its notification was dismissed`() = runBlocking {
        val id = "dismissed-before-failure"
        assertNull(notificationOrNull(id))

        finishNotificationReply(app, id, "keep me", "client-d", 2_000L) { null }

        assertEquals(listOf(notSentLine("keep me")), lines(id))
        assertEquals("keep me", retryIntent(notification(id)).getStringExtra(EXTRA_RETRY_TEXT))
    }

    @Test
    fun `a slow persist shows Sending and settles to sent without ever reporting a failure`() = runBlocking {
        val id = "slow-commit"
        seedConversationNotification(id, "Previous", spinner = true)
        val commit = CompletableDeferred<Boolean>()
        val settled = CompletableDeferred<FlashReplyOutcome>()
        val repository = object : FlashChatRepository by EmptyFlashChatRepository {
            override suspend fun sendTextToPersisted(conversationId: String, text: String, clientMessageId: String): Boolean =
                commit.await()
        }

        val outcome = finishNotificationReply(
            app, id, "hello", "client-s", 100L, onSettled = { settled.complete(it) },
        ) { repository }

        assertEquals(FlashReplyOutcome.Pending("client-s"), outcome)
        assertEquals(listOf("Previous", "hello"), lines(id))
        assertEquals(SENDING_SUBTEXT, notification(id).extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
        assertNull(retryIntentOrNull(notification(id)))

        commit.complete(true)
        assertEquals(FlashReplyOutcome.Sent(id, "hello", "client-s"), settled.await())
        assertEquals(listOf("Previous", "hello"), lines(id))
        assertNull(notification(id).extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    @Test
    fun `a slow persist that is finally refused turns into Not sent`() = runBlocking {
        val id = "slow-refusal"
        seedConversationNotification(id, "Previous")
        val commit = CompletableDeferred<Boolean>()
        val settled = CompletableDeferred<FlashReplyOutcome>()
        val repository = object : FlashChatRepository by EmptyFlashChatRepository {
            override suspend fun sendTextToPersisted(conversationId: String, text: String, clientMessageId: String): Boolean =
                commit.await()
        }

        finishNotificationReply(app, id, "hello", "client-f", 100L, onSettled = { settled.complete(it) }) { repository }
        commit.complete(false)
        settled.await()

        assertEquals(listOf("Previous", notSentLine("hello")), lines(id))
        assertEquals(NOT_SENT_SUBTEXT, notification(id).extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
    }

    @Test
    fun `retrying an unsent reply reuses its client id and replaces the line in place`() = runBlocking {
        val id = "retry-in-place"
        seedConversationNotification(id, "Previous")
        finishNotificationReply(app, id, "hello", "client-1", 2_000L) { null }
        val retry = retryIntent(notification(id))

        val ids = mutableListOf<String>()
        val repository = object : FlashChatRepository by EmptyFlashChatRepository {
            override suspend fun sendTextToPersisted(conversationId: String, text: String, clientMessageId: String): Boolean {
                ids += clientMessageId
                return true
            }
        }
        val outcome = finishNotificationReply(
            app,
            id,
            retry.getStringExtra(EXTRA_RETRY_TEXT),
            checkNotNull(retry.getStringExtra(EXTRA_CLIENT_MESSAGE_ID)),
            2_000L,
        ) { repository }

        assertEquals(FlashReplyOutcome.Sent(id, "hello", "client-1"), outcome)
        assertEquals(listOf("client-1"), ids)
        assertEquals(listOf("Previous", "hello"), lines(id))
        assertNull(retryIntentOrNull(notification(id)))
        assertNull(notification(id).extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    @Test
    fun `reply refresh waits for persistence and cannot restore a removed notification`() = runBlocking {
        val id = "remove-while-replying"
        FlashNotificationManager.showMessage(app, id, "Ada", "Previous")
        val started = CompletableDeferred<Unit>()
        val committed = CompletableDeferred<Unit>()
        val repository = object : FlashChatRepository by EmptyFlashChatRepository {
            override suspend fun sendTextToPersisted(conversationId: String, text: String, clientMessageId: String): Boolean {
                started.complete(Unit)
                committed.await()
                return true
            }
        }
        val finished = async { finishNotificationReply(app, id, "New reply", "client-r", 2_000L) { repository } }
        started.await()
        assertFalse(finished.isCompleted)
        assertEquals(listOf("Previous"), conversationStyle(id).messages.map { it.text.toString() })

        FlashNotificationManager.removeConversation(app, id)
        committed.complete(Unit)

        assertEquals(FlashReplyOutcome.Sent(id, "New reply", "client-r"), finished.await())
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
        // Java String hashes collide for Aa and BB, so they shared the legacy notification slot.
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
        platformNotifications.activeNotifications.singleOrNull {
            (it.tag == FlashNotificationManager.conversationNotificationTag(id) &&
                it.id == FlashNotificationManager.CONVERSATION_NOTIFICATION_ID) ||
                (it.tag == null && it.id == FlashNotificationManager.notificationIdFor(id))
        }?.notification

    private fun notification(id: String): Notification = checkNotNull(notificationOrNull(id))

    private fun conversationStyle(id: String): NotificationCompat.MessagingStyle =
        checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification(id)))

    @Test
    fun `colliding conversation ids get separate notifications and content intents`() {
        assertEquals(FlashNotificationManager.notificationIdFor("Aa"), FlashNotificationManager.notificationIdFor("BB"))
        FlashNotificationManager.showMessage(app, "Aa", "Ada", "A")
        FlashNotificationManager.showMessage(app, "BB", "Bo", "B")

        assertEquals(listOf("A"), lines("Aa"))
        assertEquals(listOf("B"), lines("BB"))
        val openA = shadowOf(checkNotNull(notification("Aa").contentIntent)).savedIntent
        val openB = shadowOf(checkNotNull(notification("BB").contentIntent)).savedIntent
        assertEquals("Aa", openA.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID))
        assertEquals("BB", openB.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID))
        assertFalse(openA.data == openB.data)

        FlashNotificationManager.clearConversation(app, "Aa")
        assertNull(notificationOrNull("Aa"))
        assertEquals(listOf("B"), lines("BB"))
    }

    @Test
    fun `a notification posted by an older build moves to the tagged slot and keeps its transcript`() {
        val id = "legacy-thread"
        seedConversationNotification(id, "Message")
        assertTrue(FlashNotificationManager.history.entries(id).isEmpty())

        FlashNotificationManager.showMessage(app, id, "Ada", "New")

        val posted = platformNotifications.activeNotifications.filter {
            it.tag == FlashNotificationManager.conversationNotificationTag(id) ||
                (it.tag == null && it.id == FlashNotificationManager.notificationIdFor(id))
        }
        assertEquals(listOf(FlashNotificationManager.conversationNotificationTag(id)), posted.map { it.tag })
        // Process death lost the in-memory transcript; the posted notification restored it.
        assertEquals(listOf("Message", "New"), lines(id))
    }

    @Test
    fun `own replies render as the user and a group title is not added as a person`() {
        FlashNotificationManager.showMessage(app, "team", "Ada", "hi", groupTitle = "Team")
        FlashNotificationManager.refreshAfterReply(app, "team", "hello", "client-own")

        val style = conversationStyle("team")
        assertNull(style.messages.last().person)
        assertEquals("Ada", style.messages.first().person?.name.toString())
        assertTrue(NotificationCompat.getPeople(notification("team")).none { it.name.toString() == "Team" })

        FlashNotificationManager.showMessage(app, "direct", "Bo", "hey")
        assertEquals(listOf("Bo"), NotificationCompat.getPeople(notification("direct")).map { it.name.toString() })
    }

    @Test
    fun `a reply refresh rebuilds a posted notification that carries no messaging style`() {
        val id = "styleless"
        FlashNotificationManager.initChannels(app)
        val reply = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Reply",
            PendingIntent.getBroadcast(app, 0, Intent(app, FlashMessageReplyReceiver::class.java), PendingIntent.FLAG_MUTABLE),
        ).addRemoteInput(RemoteInput.Builder(KEY_TEXT_REPLY).build()).build()
        val plain = NotificationCompat.Builder(app, FlashNotificationManager.CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle("Ada")
            .setContentText("Message")
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .addAction(reply)
            .apply { extras.putBoolean("android.remoteInputSpinner", true) }
            .build()
        platformNotifications.notify(
            FlashNotificationManager.conversationNotificationTag(id),
            FlashNotificationManager.CONVERSATION_NOTIFICATION_ID,
            plain,
        )

        FlashNotificationManager.refreshAfterReply(app, id, "Reply")

        assertEquals(listOf("Reply"), lines(id))
        assertFalse(notification(id).extras.getBoolean("android.remoteInputSpinner"))
    }

    @Test
    fun `another message in an unchanged thread does not push its shortcut again`() {
        val before = FlashNotificationManager.shortcutPushCount.get()
        FlashNotificationManager.showMessage(app, "steady", "Ada", "one")
        FlashNotificationManager.showMessage(app, "steady", "Ada", "two")
        FlashNotificationManager.showMessage(app, "steady", "Ada", "three")
        assertEquals(before + 1, FlashNotificationManager.shortcutPushCount.get())

        FlashNotificationManager.showMessage(app, "other", "Bo", "one")
        FlashNotificationManager.showMessage(app, "steady", "Ada", "four")
        assertEquals(before + 3, FlashNotificationManager.shortcutPushCount.get())
        assertEquals(setOf(shortcutIdFor("steady"), shortcutIdFor("other")), dynamicShortcuts().map { it.id }.toSet())
    }

    @Test
    fun `the lock screen shows no sender or body and Reply needs an unlocked device`() {
        FlashNotificationManager.showMessage(app, "private", "Ada", "secret plans")

        val posted = notification("private")
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, posted.visibility)
        val public = checkNotNull(posted.publicVersion)
        assertEquals("New message", public.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertFalse(public.extras.toString().contains("secret plans"))
        assertFalse(public.extras.toString().contains("Ada"))
        assertTrue(checkNotNull(NotificationCompat.getAction(posted, 0)).isAuthenticationRequired)
    }

    private fun lines(id: String): List<String> = conversationStyle(id).messages.map { it.text.toString() }

    private fun assertReplyAction(notification: Notification) {
        val actions = (0 until NotificationCompat.getActionCount(notification)).mapNotNull { NotificationCompat.getAction(notification, it) }
        val reply = actions.single { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY }
        assertEquals(KEY_TEXT_REPLY, reply.remoteInputs?.single()?.resultKey)
    }

    private fun retryIntentOrNull(notification: Notification): Intent? =
        (0 until NotificationCompat.getActionCount(notification))
            .mapNotNull { NotificationCompat.getAction(notification, it) }
            .firstOrNull { it.title.toString() == "Retry" }
            ?.let { shadowOf(checkNotNull(it.actionIntent)).savedIntent }

    private fun retryIntent(notification: Notification): Intent = checkNotNull(retryIntentOrNull(notification))
}
