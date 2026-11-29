package com.transfer.flash.notifications

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural tests for the notification inline reply.
 *
 * The receiver itself needs a real `BroadcastReceiver` dispatch, a `Context` and the engine, none of which a
 * plain JUnit test has (and `:app` deliberately has no Robolectric: the Hilt `FlashApplication` would be
 * instantiated by it). So the *logic* is tested through [FlashMessageReplyRouter], and the parts that only
 * exist as wiring — goAsync/timeout/scope hygiene, explicit intent, mutable pending intent, the reply action,
 * the shortcut link, the manifest registration — are asserted against the source, the same way
 * `AndroidEntryShellWiringTest` guards the other receivers.
 */
class FlashMessageReplyReceiverTest {

    private fun repoFile(relativePath: String): String {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath).readText().replace("\r\n", "\n")
    }

    private val receiverFile: String
        get() = repoFile("app/src/main/java/com/transfer/flash/notifications/FlashMessageReplyReceiver.kt")

    private val managerFile: String
        get() = repoFile("app/src/main/java/com/transfer/flash/notifications/FlashNotificationManager.kt")

    private val shortcutsFile: String
        get() = repoFile("app/src/main/java/com/transfer/flash/notifications/FlashConversationShortcuts.kt")

    @Test
    fun `reply receiver uses goAsync with a per-broadcast scope inside the ANR window`() {
        val receiver = receiverFile

        assertTrue(receiver.contains("goAsync()"))
        assertTrue(receiver.contains("withTimeoutOrNull(ACTION_TIMEOUT_MS)"))
        assertTrue(receiver.contains("scope.cancel()"))
        assertTrue(receiver.contains("ACTION_TIMEOUT_MS = 8_000L"))
        // A receiver instance is short-lived: a field-held scope is never cancelled (audit B-10).
        assertFalse(receiver.contains("private val scope = CoroutineScope"))
        assertTrue(receiver.contains("CoroutineScope(SupervisorJob() + Dispatchers.Default)"))
        // The reply must land on the pendingResult even when the work throws.
        assertTrue(receiver.contains("pendingResult.finish()"))
    }

    @Test
    fun `reply receiver only acts on the reply action and reads the conversation extra`() {
        val receiver = receiverFile

        assertTrue(receiver.contains("if (intent.action != ACTION_REPLY) return"))
        assertTrue(receiver.contains("FlashNotificationManager.EXTRA_CONVERSATION_ID"))
        // The RemoteInput result is the reply text; a missing result is not an error, it is an empty reply.
        assertTrue(receiver.contains("RemoteInput.getResultsFromIntent(intent)"))
        assertTrue(receiver.contains("getCharSequence(KEY_TEXT_REPLY)"))
        // The repository seam is the pure router, never a direct repository call inside the receiver.
        assertTrue(receiver.contains("FlashMessageReplyRouter.sendReply("))
        // A sent reply shows in the thread and wakes the service that delivers the outbox row.
        assertTrue(receiver.contains("FlashNotificationManager.refreshAfterReply("))
        assertTrue(receiver.contains("FlashBackgroundService.start(appContext)"))
        // Nothing cancels the notification: a failed reply must be retryable from the same notification.
        assertFalse(receiver.contains("clearConversation"))
        assertFalse(receiver.contains("NotificationManagerCompat"))
    }

    @Test
    fun `reply pending intent is explicit and mutable so the system can fill in the reply`() {
        val manager = managerFile

        assertTrue(manager.contains("Intent(context, FlashMessageReplyReceiver::class.java)"))
        assertTrue(manager.contains("FLAG_MUTABLE"))
        // Immutability is the rule everywhere else; only API 31+ needs mutability for RemoteInput results.
        assertTrue(manager.contains("Build.VERSION_CODES.S"))
        assertTrue(manager.contains("PendingIntent.getBroadcast("))
        // A distinct data URI per conversation, or every thread would share one pending-intent slot.
        assertTrue(manager.contains("flash-notification://conversation/"))
    }

    @Test
    fun `reply action is a real inline reply rather than a button that opens the app`() {
        val manager = managerFile

        assertTrue(manager.contains("RemoteInput.Builder(KEY_TEXT_REPLY)"))
        assertTrue(manager.contains("SEMANTIC_ACTION_REPLY"))
        assertTrue(manager.contains("setShowsUserInterface(false)"))
        assertTrue(manager.contains("setAllowGeneratedReplies(true)"))
        // A send glyph, not the system "something is syncing" language the background service must not use.
        assertTrue(manager.contains("android.R.drawable.ic_menu_send"))
        assertFalse(manager.contains("android.R.drawable.stat_"))
    }

    @Test
    fun `conversation notification links its shortcut, its style and the branded icon`() {
        val manager = managerFile
        val shortcuts = shortcutsFile

        assertTrue(manager.contains("setShortcutId(shortcutIdFor("))
        assertTrue(manager.contains("buildConversationStyle("))
        assertTrue(manager.contains("addAction(replyAction("))
        assertTrue(manager.contains("R.drawable.ic_notification_flash"))
        // Best-effort publish BEFORE notify (the system attaches a conversation ShortcutInfo only when the
        // shortcut already exists), and the publish is exception-isolated so a launcher without shortcut
        // support cannot cost the message.
        assertTrue(manager.contains("publishConversationShortcut("))
        assertTrue(shortcuts.contains("setLongLived(true)"))
        assertTrue(shortcuts.contains("pushDynamicShortcut("))
    }

    @Test
    fun `join request and refused offer keep the plain notice builder without a reply box`() {
        val manager = managerFile

        val joinRequest = manager.substringAfter("fun showJoinRequest(").substringBefore("fun showGroupOfferRefused(")
        assertTrue(joinRequest.contains("postNotice("))
        assertFalse(joinRequest.contains("postConversationMessage("))

        val refused = manager.substringAfter("fun showGroupOfferRefused(").substringBefore("fun showAnnouncement(")
        assertTrue(refused.contains("postNotice("))
        assertFalse(refused.contains("postConversationMessage("))

        // postNotice is the old single-line builder: title + text, no style and no action.
        val notice = manager.substringAfter("private fun postNotice(").substringBefore("private fun postConversationMessage(")
        assertTrue(notice.contains("setContentTitle(title)"))
        assertTrue(notice.contains("setContentText(body)"))
        assertFalse(notice.contains("setStyle("))
        assertFalse(notice.contains("addAction("))
        assertFalse(notice.contains("setShortcutId("))
    }

    @Test
    fun `manifest registers the reply receiver as non-exported for the reply action only`() {
        val manifest = repoFile("app/src/main/AndroidManifest.xml").replace("\r\n", "\n")

        assertTrue(manifest.contains("android:name=\".notifications.FlashMessageReplyReceiver\""))
        assertTrue(manifest.contains("com.transfer.flash.action.REPLY_MESSAGE"))

        val block = manifest.substringAfter("\".notifications.FlashMessageReplyReceiver\"")
            .substringBefore("</receiver>")
        assertTrue(block.contains("android:exported=\"false\""))
        assertTrue(block.contains("com.transfer.flash.action.REPLY_MESSAGE"))
    }
}
