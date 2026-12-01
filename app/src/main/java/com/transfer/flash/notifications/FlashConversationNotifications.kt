package com.transfer.flash.notifications

import androidx.core.app.NotificationCompat
import androidx.core.app.Person

/**
 * What only the host engine knows about a conversation: the title the chat list shows and whether it is
 * a group. `FlashNotificationManager` never imports the engine, so these two facts arrive through a
 * resolver the host installs (`DiscoveryEngineHolder`); a missing descriptor simply means "fall back to
 * the sender name the wire gave us".
 */
internal data class FlashConversationDescriptor(
    val title: String,
    val isGroup: Boolean,
)

/** One line of a conversation notification, already resolved to display strings. */
internal data class FlashConversationMessageSpec(
    val senderName: String,
    val body: String,
    val timestampMs: Long,
    /** Written by this device: added with a `null` person so Android renders it as the style's user ("me"). */
    val fromSelf: Boolean = false,
    /** An own reply that was not committed: the typed text stays, marked so it cannot read as sent. */
    val notSent: Boolean = false,
)

/** Line shown for an own notification reply that did not reach the chat. The typed text is kept whole. */
internal fun notSentLine(text: String): String = "$NOT_SENT_PREFIX$text"

internal const val NOT_SENT_PREFIX = "Not sent: "

/** Sub-text of a conversation notification that carries an unsent reply. */
internal const val NOT_SENT_SUBTEXT = "Not sent · tap to open"

/** Sub-text while a reply is still being saved after the receiver's budget ran out. */
internal const val SENDING_SUBTEXT = "Sending…"

/** Broadcast action of the Retry button on a "Not sent" reply. */
internal const val ACTION_RETRY_REPLY = "com.transfer.flash.action.RETRY_REPLY_MESSAGE"

/** Extras of a retry: the exact text that was not sent and its client message id (idempotency key). */
internal const val EXTRA_RETRY_TEXT = "com.transfer.flash.notification.EXTRA_RETRY_TEXT"
internal const val EXTRA_CLIENT_MESSAGE_ID = "com.transfer.flash.notification.EXTRA_CLIENT_MESSAGE_ID"


/**
 * Result key for the inline reply [androidx.core.app.RemoteInputBuilder]. The reply notification action
 * and [FlashMessageReplyReceiver] must agree on it; it is a name-spaced constant rather than a literal
 * because it is part of the wire between the system UI and this app.
 */
internal const val KEY_TEXT_REPLY = "com.transfer.flash.notification.KEY_TEXT_REPLY"

/**
 * Broadcast action of the inline reply action. The receiver is declared in the manifest with this action
 * inside its intent filter, which is what lets the system deliver a reply while the app is not running.
 */
internal const val ACTION_REPLY = "com.transfer.flash.action.REPLY_MESSAGE"

/**
 * Stable per-conversation shortcut id.
 *
 * Notification conversation shortcuts are matched to conversations by id, and the id must survive a
 * process restart (it is persisted by the system launcher, not by us), so it is derived from the
 * conversation id only and never from an in-memory counter.
 */
internal fun shortcutIdFor(conversationId: String): String = "$CONVERSATION_SHORTCUT_PREFIX$conversationId"

internal fun conversationIdFromShortcut(shortcutId: String?): String? =
    shortcutId?.takeIf { it.startsWith(CONVERSATION_SHORTCUT_PREFIX) }
        ?.removePrefix(CONVERSATION_SHORTCUT_PREFIX)?.takeIf { it.isNotBlank() }

private const val CONVERSATION_SHORTCUT_PREFIX = "flash-conversation:"

/**
 * Builds the `MessagingStyle` a conversation notification uses.
 *
 * Android only treats a notification as a *conversation* (people ranked in the shade, bubbles, the
 * conversation settings sheet, inline reply) when it carries a messaging style whose group flag and
 * conversation title are consistent with what it shows:
 * - a group **must** have a conversation title (the title is the group; the lines are members), and
 * - a direct chat must not, because its title is the sender.
 * That is why the title is set only for groups.
 */
internal fun buildConversationStyle(
    localUserName: String,
    conversationTitle: String?,
    isGroup: Boolean,
    messages: List<FlashConversationMessageSpec>,
): NotificationCompat.MessagingStyle {
    val me = localUserName.ifBlank { FALLBACK_LOCAL_USER_NAME }
    val style = NotificationCompat.MessagingStyle(
        Person.Builder().setName(me).build(),
    )
    style.setGroupConversation(isGroup)
    if (isGroup) {
        conversationTitle?.ifBlank { null }?.let { style.setConversationTitle(it) }
    }
    messages.forEach { message ->
        val body = if (message.notSent) notSentLine(message.body) else message.body
        // A null person is the style's user. A Person named after the local user would be drawn as a
        // second participant who happens to share the name.
        val sender = if (message.fromSelf) {
            null
        } else {
            Person.Builder().setName(message.senderName.ifBlank { FALLBACK_SENDER_NAME }).build()
        }
        style.addMessage(body, message.timestampMs, sender)
    }
    return style
}

/**
 * Title/body for the plain notice used when a conversation notification cannot be built.
 * Delegates so the wording stays in exactly one place (`messageNotificationContent`).
 */
internal fun messageBodyForNotice(
    conversationId: String,
    senderName: String?,
    text: String,
    groupTitle: String?,
): FlashNotificationContent = messageNotificationContent(conversationId, senderName, text, groupTitle)

/**
 * Body line for an attachment notification ("Photo: cat.jpg", "Voice message: note.m4a").
 *
 * The same [attachmentKind] wording as [attachmentNotificationContent] is reused on purpose: the
 * notification for a photo must read the same whether it went through the single-line or the
 * conversation path.
 */
internal fun replyBodyForAttachment(fileName: String, mimeType: String): String =
    "${attachmentKind(mimeType)}: $fileName"

/**
 * Trims a shortcut label to [maxChars] characters, appending "…" when it had to be shortened.
 *
 * Launchers clip (and ellipsize with their own rules) at unpredictable widths; cutting here keeps the
 * visible part of the name intact instead of letting it be cut mid-word by the launcher. At least one
 * character of the result is guaranteed to be the ellipsis itself.
 */
internal fun truncateShortcutLabel(label: String, maxChars: Int): String {
    val trimmed = label.trim()
    if (maxChars <= 0) return ""
    if (trimmed.length <= maxChars) return trimmed
    if (maxChars == 1) return "…"
    return trimmed.take(maxChars - 1).trimEnd() + "…"
}

private const val FALLBACK_LOCAL_USER_NAME = "You"
private const val FALLBACK_SENDER_NAME = "Unknown"
