package com.transfer.flash.notifications

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.FileProvider
import androidx.core.content.pm.ShortcutInfoCompat
import com.transfer.flash.MainActivity
import com.transfer.flash.R
import com.transfer.flash.core.transfer.TransferFailureText
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferDirection
import com.transfer.flash.core.transfer.model.FlashTransferState
import com.transfer.flash.ui.navigation.FlashDestination
import com.transfer.flash.ui.settings.FlashNotificationSetting
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile

/**
 * Revamped system notifications manager for Flash.
 *
 * Handles:
 * - Inbound chat traffic (messages and attachments)
 * - File transfers: live progress in foreground service, swipeable completed/failed alerts with direct open
 * - PTT sessions & alerts: ping alerts, tap-to-talk, reliable dismissal upon stop
 * - Pairing requests: heads-up prompt when backgrounded
 *
 * ## Suppression
 * [appForeground] + [openConversationId] are process-level state maintained by
 * `MainActivity` (onStart/onStop) and the shell's conversation open/close path. A message
 * for the conversation the user is currently reading on a foregrounded app is silent.
 */
object FlashNotificationManager {

    private const val TAG = "NOTIFY"

    // Unified notification channels
    const val CHANNEL_MESSAGES = "flash_messages"
    const val CHANNEL_TRANSFERS = "flash_transfers"
    const val CHANNEL_PTT = "flash_ptt"
    const val CHANNEL_PAIRING = "flash_pairing"
    const val CHANNEL_CALLS = "flash_calls_v2"
    private const val LEGACY_CHANNEL_CALLS = "flash_calls"
    const val CHANNEL_DISCOVERY = "flash_discovery_bg"
    const val CHANNEL_ANNOUNCEMENTS = "flash_announcements"
    const val CHANNEL_ORGANISATION = "flash_organisation"

    // Backward compatibility alias
    private const val CHANNEL_ID = CHANNEL_MESSAGES

    // Notification ID ranges
    const val NOTIFICATION_ID_BASE = 2000
    /** Fixed slot for PTT pings: collapses repeat pings. */
    const val PTT_NOTIFICATION_ID = 310
    /** Tap-to-talk prompt slot (Phase 3): a backgrounded hardware press the app surfaces. */
    const val PTT_TAP_TO_TALK_ID = 311
    /** Pairing request notification ID */
    const val PAIRING_NOTIFICATION_ID = 320
    /** The answer to this device's request to join an organisation (UI-080): one slot, the latest answer replaces the last. */
    const val ORG_JOIN_NOTIFICATION_ID = 330
    /** Base ID for individual active/completed/failed transfer notifications */
    const val TRANSFER_NOTIFICATION_BASE = 3000
    const val TRANSFER_NOTIFICATION_SLOTS = 1000
    /** Base ID for announcement notifications */
    const val ANNOUNCEMENT_NOTIFICATION_BASE = 4000
    const val ANNOUNCEMENT_NOTIFICATION_SLOTS = 1000

    /** Actions */
    const val ACTION_VIEW_TRANSFERS = "com.transfer.flash.action.VIEW_TRANSFERS"
    const val ACTION_VIEW_NEARBY = "com.transfer.flash.action.VIEW_NEARBY"
    const val ACTION_OPEN_FILE = "com.transfer.flash.action.OPEN_FILE"

    /** Intent extras */
    const val EXTRA_CONVERSATION_ID = "com.transfer.flash.EXTRA_CONVERSATION_ID"
    const val EXTRA_PEER_DEVICE_ID = "com.transfer.flash.EXTRA_PEER_DEVICE_ID"
    const val EXTRA_TRANSFER_ID = "extra_transfer_id"
    const val EXTRA_FILE_PATH = "extra_file_path"
    const val EXTRA_HUB_ROUTE = "com.transfer.flash.extra.HUB_ROUTE"

    /** Set true in MainActivity.onStart, false in onStop. */
    @Volatile
    var appForeground: Boolean = false

    /** The destination currently open on screen, or null. Maintained by the shell. */
    @Volatile
    var currentDestination: FlashDestination? = null

    /** The conversation currently open on screen, or null. Maintained by the shell. */
    @Volatile
    var openConversationId: String? = null

    // ---------------------------------------------------------------------------------------------
    // Conversation notifications (MessagingStyle + inline reply + conversation shortcuts)
    // ---------------------------------------------------------------------------------------------

    /**
     * Process-local, bounded transcript backing the conversation notifications.
     *
     * The notification is a *view* of this, never a store: the durable copy of a message is the chat
     * database, and the inline reply re-enters the repository rather than this list (see
     * [FlashMessageReplyReceiver]).
     */
    internal val history = FlashNotificationConversationHistory()

    /**
     * Resolves a conversation's title and group-ness, installed by the host (`DiscoveryEngineHolder`).
     *
     * The manager deliberately holds no engine reference: it is a stateless singleton object with no
     * constructor, and must stay usable from a plain JVM test with no `Context`. A `null` answer simply means
     * the caller-supplied sender name is used as the title, which is what the single-line notification did.
     */
    @Volatile
    internal var conversationDescriptorResolver: ((conversationId: String) -> FlashConversationDescriptor?)? = null

    /**
     * Resolves a peer device id's current display name (D8 `PeerNameDirectory::nameOf`), installed by the host.
     */
    @Volatile
    internal var peerNameResolver: ((peerId: String) -> String?)? = null

    /**
     * The local display name shown as the "user" of a conversation (the account the messages are *from*).
     *
     * Same reasoning as [conversationDescriptorResolver]: the host installs a lambda reading the live engine
     * name, so this file imports nothing from the engine and staying name-less degrades to "You".
     */
    @Volatile
    internal var localUserNameResolver: (() -> String?)? = null

    /**
     * Arrival counter for history entries. Two inbound frames can share a millisecond, so timestamps alone
     * cannot define the order a conversation is drawn in.
     */
    private val arrivalSequence = AtomicLong(0L)

    /**
     * Last title/isGroup posted per conversation, so shortcuts can be re-published after a launcher icon
     * change without touching the repository. Access-ordered and bounded like the history: the two are
     * written together, so their eviction order agrees.
     */
    private val conversationDescriptors =
        LinkedHashMap<String, FlashConversationDescriptor>(16, 0.75f, true)

    /** Serializes conversation posts, reply refreshes and shortcut changes with deletion. */
    private val conversationLock = Any()

    private const val MAX_TRACKED_CONVERSATIONS = 8

    /** How many recent lines a conversation notification carries; Android caps the retained set anyway. */
    private const val MESSAGING_STYLE_MAX_MESSAGES = 6

    /** Stands in for what was written, on the lock screen and wherever "Show message text" is off. */
    private const val HIDDEN_MESSAGE_BODY = "New message"

    private const val TRANSFER_NOTIFICATION_TAG_PREFIX = "flash.transfer:"

    /**
     * Conversation notifications are posted as (tag = this prefix + conversation id, id =
     * [CONVERSATION_NOTIFICATION_ID]). The old scheme hashed the id into 1000 slots, so two chats could
     * share (and overwrite) one notification; see [notificationIdFor].
     */
    private const val CONVERSATION_NOTIFICATION_TAG_PREFIX = "flash.conversation:"
    internal const val CONVERSATION_NOTIFICATION_ID = NOTIFICATION_ID_BASE
    private const val LEGACY_CONVERSATION_SLOTS = 1000

    /** Marks a notification posted by [postConversationMessage] (a plain notice in the same slot has none). */
    private const val EXTRA_CONVERSATION_NOTIFICATION = "com.transfer.flash.EXTRA_CONVERSATION_NOTIFICATION"
    const val COMPLETED_AUTO_DISMISS_DELAY_MS: Long = 15_000L
    private val legacyExpiryHandler by lazy { Handler(Looper.getMainLooper()) }

    private val channelsInitialized = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Creates and registers all app notification channels on Android 8.0+ (API 26+).
     * Safe to call repeatedly (idempotent; guarded by [channelsInitialized] to avoid system IPC thrashing).
     */
    fun initChannels(context: Context) {
        if (channelsInitialized.get()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_CALLS) }

        val messagesChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "Messages",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Incoming messages and files from nearby devices"
        }

        val transfersChannel = NotificationChannel(
            CHANNEL_TRANSFERS,
            "File transfers",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "File transfer progress and completions"
        }

        val pttChannel = NotificationChannel(
            CHANNEL_PTT,
            "PTT sessions",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Live push-to-talk voice sessions and alerts"
            setSound(null, null)
            enableVibration(false)
        }

        val pairingChannel = NotificationChannel(
            CHANNEL_PAIRING,
            "Pairing requests",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Incoming device pairing requests"
        }

        val callsChannel = NotificationChannel(
            CHANNEL_CALLS,
            "Calls",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Incoming and ongoing voice and video calls"
            setSound(null, null)
            enableVibration(false)
        }

        val discoveryChannel = NotificationChannel(
            CHANNEL_DISCOVERY,
            "Flash nearby presence",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps nearby discovery ready in the background"
        }

        val announcementsChannel = NotificationChannel(
            CHANNEL_ANNOUNCEMENTS,
            "Company announcements",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Notifications for company and department announcements"
        }

        val organisationChannel = NotificationChannel(
            CHANNEL_ORGANISATION,
            com.transfer.flash.ui.orgs.FlashOrgJoinCopy.NOTIF_CHANNEL_ORG,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = com.transfer.flash.ui.orgs.FlashOrgJoinCopy.NOTIF_CHANNEL_ORG_DESC
        }

        manager.createNotificationChannels(
            listOf(
                messagesChannel, transfersChannel, pttChannel, pairingChannel, callsChannel, discoveryChannel, announcementsChannel,
                organisationChannel,
            ),
        )
        channelsInitialized.set(true)
    }

    fun showMessage(
        context: Context,
        conversationId: String,
        senderName: String?,
        text: String,
        groupTitle: String? = null,
    ): Unit = synchronized(conversationLock) {
        // Suppression first: the person is reading this exact thread, so nothing is added to the history
        // either — otherwise the next unrelated notification would replay a message they already saw.
        if (!FlashNotificationPrefs.isOn(context, FlashNotificationSetting.MESSAGES)) return@synchronized
        if (isSuppressed(conversationId)) return@synchronized
        restoreTranscriptIfLost(context, conversationId)
        val resolution = resolveConversation(conversationId, senderName, groupTitle)
        history.append(
            conversationId = conversationId,
            senderName = resolution.senderName,
            body = text,
            timestampMs = System.currentTimeMillis(),
            seq = arrivalSequence.incrementAndGet(),
        )
        val posted = runCatching {
            postConversationMessage(context, conversationId, resolution.isGroup, resolution.title)
        }
        // Safe fallback: if building a conversation notification fails for any reason (an OEM launcher
        // rejecting the style or the shortcut), the message still has to be visible. Same wording as before.
        if (posted.isFailure) {
            posted.exceptionOrNull()?.let { Log.w(TAG, "Falling back to a plain message notice", it) }
            val content = messageBodyForNotice(
                conversationId,
                if (resolution.isGroup) senderName else resolution.title,
                if (showsMessageText(context)) text else HIDDEN_MESSAGE_BODY,
                if (resolution.isGroup) resolution.title else groupTitle,
            )
            postNotice(context, conversationId, content.title, content.body)
        }
    }

    fun showAttachment(
        context: Context,
        conversationId: String,
        senderName: String?,
        fileName: String,
        mimeType: String,
        groupTitle: String? = null,
    ): Unit = synchronized(conversationLock) {
        if (!FlashNotificationPrefs.isOn(context, FlashNotificationSetting.MESSAGES)) return@synchronized
        if (isSuppressed(conversationId)) return@synchronized
        restoreTranscriptIfLost(context, conversationId)
        val resolution = resolveConversation(conversationId, senderName, groupTitle)
        history.append(
            conversationId = conversationId,
            senderName = resolution.senderName,
            body = replyBodyForAttachment(fileName, mimeType),
            timestampMs = System.currentTimeMillis(),
            seq = arrivalSequence.incrementAndGet(),
        )
        val posted = runCatching {
            postConversationMessage(context, conversationId, resolution.isGroup, resolution.title)
        }
        if (posted.isFailure) {
            posted.exceptionOrNull()?.let { Log.w(TAG, "Falling back to a plain attachment notice", it) }
            val sender = if (resolution.isGroup) senderName else resolution.title
            val group = if (resolution.isGroup) resolution.title else groupTitle
            val content = if (showsMessageText(context)) {
                attachmentNotificationContent(conversationId, sender, fileName, mimeType, group)
            } else {
                messageBodyForNotice(conversationId, sender, HIDDEN_MESSAGE_BODY, group)
            }
            postNotice(context, conversationId, content.title, content.body)
        }
    }

    /**
     * GM-10: Posts notification for an incoming group join request.
     * Collapsed per group: it shares the group's notification slot, so a repeat replaces the previous one.
     *
     * This deliberately uses the plain notice builder and NEVER a conversation style: a join request is
     * not a message, and a MessagingStyle notification would offer the person an inline reply box for
     * "Ada wants to join".
     */
    fun showJoinRequest(
        context: Context,
        groupId: String,
        groupName: String,
        applicantName: String,
    ) {
        if (!FlashNotificationPrefs.isOn(context, FlashNotificationSetting.MESSAGES)) return
        val title = groupName.ifBlank { "Group" }
        val body = "$applicantName wants to join"
        postNotice(context, groupId, title, body)
    }

    /**
     * M-23: this device was added to a signed group it cannot accept; [message] says why and what to do.
     * Plain notice for the same reason as [showJoinRequest]: there is nothing to reply to.
     */
    fun showGroupOfferRefused(context: Context, groupId: String, groupName: String, message: String) {
        postNotice(context, groupId, groupName.ifBlank { "Group" }, message)
    }

    /**
     * Plan A3 §4.4 / HR7: System notification for an eligible new company or department announcement.
     * Content is STRICTLY title-only (lock-screen confidentiality). Tapping opens the announcement.
     */
    @SuppressLint("MissingPermission")
    fun showAnnouncement(
        context: Context,
        announcementId: String,
        title: String,
        departmentName: String? = null,
    ) {
        val appContext = context.applicationContext
        initChannels(appContext)

        val content = announcementNotificationContent(title, departmentName)
        val notifId = notificationIdForAnnouncement(announcementId)

        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_HUB_ROUTE, "hub/announcement/$announcementId")
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ANNOUNCEMENTS)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(appContext).notify(notifId, notification)
        }.onFailure { Log.w(TAG, "Failed to post announcement notification", it) }
    }

    /**
     * The answer to this device's request to join an organisation (MASTER-MULTITENANT-PLAN M7 decision 6): accepted,
     * not accepted, or expired. [title] and [body] come from `FlashOrgJoinMath.notification`; tapping opens Flash.
     */
    @SuppressLint("MissingPermission")
    fun showOrgJoinOutcome(context: Context, title: String, body: String?) {
        val appContext = context.applicationContext
        initChannels(appContext)
        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            ORG_JOIN_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ORGANISATION)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(title)
            .apply { if (body != null) setContentText(body) }
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext).notify(ORG_JOIN_NOTIFICATION_ID, notification)
        }.onFailure { Log.w(TAG, "Failed to post organisation join notification", it) }
    }

    /** Clears the notification for a conversation (e.g. the user just opened it). */
    fun clearConversation(context: Context, conversationId: String): Unit = synchronized(conversationLock) {
        val appContext = context.applicationContext
        runCatching { cancelConversationNotifications(appContext, conversationId) }
            .onFailure { Log.w(TAG, "Failed to clear conversation notification", it) }
        // The transcript goes with it: the thread was read, so a later notification must not replay it.
        // The conversation *shortcut* stays on purpose — it is a launcher affordance, not an unread mark.
        history.clear(conversationId)
    }

    /** Removes the posted notification and both forms of the conversation's launcher shortcut. */
    fun removeConversation(context: Context, conversationId: String): Unit = synchronized(conversationLock) {
        clearConversation(context, conversationId)
        conversationDescriptors.remove(conversationId)
        lastPublishedShortcut = null
        removeConversationShortcuts(context.applicationContext, listOf(shortcutIdFor(conversationId)))
    }

    /** [removeConversation] for each of [conversationIds], under one lock. */
    fun removeConversations(context: Context, conversationIds: Collection<String>): Unit =
        synchronized(conversationLock) {
            conversationIds.toSet().forEach { removeConversation(context, it) }
        }

    /**
     * Every conversation this manager knows about right now: posted notifications (including ones a previous
     * process posted), tracked transcripts and descriptors, and conversation shortcuts. Used to decide, before
     * state changes, which of them a narrower cleanup (unenrolment) has to remove.
     */
    fun trackedConversationIds(context: Context): Set<String> = synchronized(conversationLock) {
        val appContext = context.applicationContext
        val active = runCatching { activeNotifications(appContext) }.getOrDefault(emptyArray())
        buildSet {
            active.forEach { status -> conversationIdOfStatus(status)?.let(::add) }
            addAll(conversationDescriptors.keys)
            addAll(history.conversationIds())
            allConversationShortcutIds(appContext).mapNotNullTo(this, ::conversationIdFromShortcut)
        }
    }

    /** Clears conversation state, including notifications and cached shortcuts from a previous process. */
    fun removeAllConversations(context: Context): Unit = synchronized(conversationLock) {
        val appContext = context.applicationContext
        val active = runCatching { activeNotifications(appContext) }.getOrDefault(emptyArray())
        val activeConversations = active.filter { status ->
            conversationIdOfStatus(status) != null || isLegacyConversationStatus(status)
        }
        val shortcuts = allConversationShortcutIds(appContext) +
            conversationDescriptors.keys.map(::shortcutIdFor) +
            history.conversationIds().map(::shortcutIdFor) +
            activeConversations.mapNotNull { status -> conversationIdOfStatus(status)?.let(::shortcutIdFor) }
        activeConversations.forEach { status ->
            runCatching { NotificationManagerCompat.from(appContext).cancel(status.tag, status.id) }
        }
        (conversationDescriptors.keys + history.conversationIds()).toSet().forEach { conversationId ->
            runCatching { cancelConversationNotifications(appContext, conversationId) }
        }
        history.clearAll()
        conversationDescriptors.clear()
        lastPublishedShortcut = null
        removeConversationShortcuts(appContext, shortcuts.toList())
    }

    /**
     * Posts or updates an ongoing progress notification on [CHANNEL_TRANSFERS] for an active file transfer.
     * Uses stable id [transferNotificationTag] which smoothly morphs into completed/failed upon finish.
     */
    @SuppressLint("MissingPermission")
    fun showTransferProgress(context: Context, transfer: FlashTransfer) {
        val appContext = context.applicationContext
        val transferId = transfer.id.value
        if (transfersMuted(appContext, transferId)) return
        initChannels(appContext)
        val isReceiving = transfer.direction == FlashTransferDirection.Receiving
        val content = transferProgressNotificationContent(
            fileName = transfer.fileName,
            bytesDone = transfer.bytesDone,
            bytesTotal = transfer.bytesTotal,
            speedBytesPerSec = transfer.speedBytesPerSec,
            etaSeconds = transfer.etaSeconds,
            isReceiving = isReceiving,
            holdersOnline = transfer.holdersOnline,
            canGoOffline = transfer.canGoOffline,
            state = transfer.state,
        )
        val progress = calculateNotificationProgress(transfer.state, transfer.bytesDone, transfer.bytesTotal)

        val viewTransfersIntent = createTransfersTabPendingIntent(appContext, transferId)

        // Cancelling the origin of a group file tombstones it for every member; that is confirmed in the app,
        // never from a one-tap notification button (audit B-04).
        val cancelPendingIntent = if (transfer.groupOrigin || transfer.state == FlashTransferState.Verifying) {
            null
        } else {
            createCancelTransferPendingIntent(appContext, transferId)
        }

        val builder = NotificationCompat.Builder(appContext, CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setProgress(progress.max, progress.progress, progress.indeterminate)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(viewTransfersIntent)
        if (cancelPendingIntent != null) {
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPendingIntent,
            )
        }

        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(transferNotificationTag(transferId), TRANSFER_NOTIFICATION_BASE, builder.build())
        }.onFailure { Log.w(TAG, "Failed to post transfer progress notification", it) }
    }

    /**
     * Posts a dismissable completion notification when a file transfer successfully finishes.
     * Replaces the progress notification with the same [transferNotificationTag] and explicitly clears progress.
     * Includes "Open" action (routing through MainActivity to ensure notification dismissal and error handling)
     * and "View Transfers" navigation.
     */
    @SuppressLint("MissingPermission")
    fun showTransferCompleted(context: Context, transfer: FlashTransfer) {
        val appContext = context.applicationContext
        val transferId = transfer.id.value
        if (transfersMuted(appContext, transferId)) return

        // Immediate dismissal if user is already viewing Transfers screen in foreground
        if (appForeground && currentDestination == FlashDestination.Transfers) {
            clearTransfer(appContext, transferId)
            return
        }

        initChannels(appContext)
        val isReceiving = transfer.direction == FlashTransferDirection.Receiving
        val content = transferCompletedNotificationContent(
            fileName = transfer.fileName,
            bytesTotal = transfer.bytesTotal,
            isReceiving = isReceiving,
        )

        val openIntent = createOpenFilePendingIntent(appContext, transfer.localPath, transferId)
        val viewTransfersIntent = createTransfersTabPendingIntent(appContext, transferId)
        val contentIntent = openIntent ?: viewTransfersIntent

        val builder = NotificationCompat.Builder(appContext, CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setProgress(0, 0, false)
            .setTimeoutAfter(COMPLETED_AUTO_DISMISS_DELAY_MS)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(contentIntent)

        if (openIntent != null) {
            builder.addAction(
                android.R.drawable.ic_menu_view,
                "Open",
                openIntent,
            )
        }
        builder.addAction(
            android.R.drawable.ic_menu_manage,
            "View Transfers",
            viewTransfersIntent,
        )

        runCatching {
            val notification = builder.build()
            val tag = transferNotificationTag(transferId)
            val manager = NotificationManagerCompat.from(appContext)
            // ERROR-1108: explicitly retire any ongoing progress card first. Android's enqueue
            // rate-limiter can drop a terminal replacement notify(), but cancel() always clears
            // the old ongoing card so a 100% progress card can never linger after completion.
            manager.cancel(tag, TRANSFER_NOTIFICATION_BASE)
            manager.notify(tag, TRANSFER_NOTIFICATION_BASE, notification)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                legacyExpiryHandler.postDelayed({
                    val manager = appContext.getSystemService(NotificationManager::class.java)
                    if (manager?.activeNotifications?.any {
                            it.tag == tag && it.notification.`when` == notification.`when` &&
                                it.notification.category == NotificationCompat.CATEGORY_STATUS
                        } == true
                    ) {
                        clearTransfer(appContext, transferId)
                    }
                }, COMPLETED_AUTO_DISMISS_DELAY_MS)
            }
        }.onFailure { Log.w(TAG, "Failed to post transfer completed notification", it) }

    }

    /**
     * Posts a dismissable failure notification when a file transfer fails.
     * Includes quick "Retry" and "View Transfers" action buttons.
     */
    @SuppressLint("MissingPermission")
    fun showTransferFailed(context: Context, transfer: FlashTransfer) {
        val appContext = context.applicationContext
        val transferId = transfer.id.value
        if (transfersMuted(appContext, transferId)) return
        initChannels(appContext)
        val isReceiving = transfer.direction == FlashTransferDirection.Receiving
        val content = transferFailedNotificationContent(
            fileName = transfer.fileName,
            errorMessage = transfer.errorMessage,
            isReceiving = isReceiving,
        )

        val contentIntent = createTransfersTabPendingIntent(appContext, transferId)

        val builder = NotificationCompat.Builder(appContext, CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setProgress(0, 0, false)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(contentIntent)
        // Retry only where it can do something (audit B-06): a hub row fails for a reason a retry cannot change.
        if (transfer.canRetry) {
            builder.addAction(
                android.R.drawable.ic_menu_rotate,
                "Retry",
                createResumeTransferPendingIntent(appContext, transferId),
            )
        }
        val notification = builder
            .addAction(
                android.R.drawable.ic_menu_manage,
                "View Transfers",
                contentIntent,
            )
            .build()

        runCatching {
            val tag = transferNotificationTag(transferId)
            val manager = NotificationManagerCompat.from(appContext)
            // ERROR-1108: explicitly retire any ongoing progress card before posting the failure card.
            manager.cancel(tag, TRANSFER_NOTIFICATION_BASE)
            manager.notify(tag, TRANSFER_NOTIFICATION_BASE, notification)
        }.onFailure { Log.w(TAG, "Failed to post transfer failed notification", it) }
    }

    /**
     * Posts an incoming file transfer offer notification with "Accept" and "Decline" actions.
     * Tapping the notification opens the Transfers tab.
     */
    @SuppressLint("MissingPermission")
    fun showTransferOffered(context: Context, transfer: FlashTransfer) {
        val appContext = context.applicationContext
        val transferId = transfer.id.value
        if (transfersMuted(appContext, transferId)) return
        initChannels(appContext)
        val content = transferOfferedNotificationContent(
            fileName = transfer.fileName,
            bytesTotal = transfer.bytesTotal,
            peerName = transfer.peerName,
        )

        val viewTransfersIntent = createTransfersTabPendingIntent(appContext, transferId)
        val acceptIntent = createAcceptTransferPendingIntent(appContext, transferId)
        val declineIntent = createDeclineTransferPendingIntent(appContext, transferId)

        val builder = NotificationCompat.Builder(appContext, CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(viewTransfersIntent)
            .addAction(
                android.R.drawable.ic_input_add,
                "Accept",
                acceptIntent,
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Decline",
                declineIntent,
            )

        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(transferNotificationTag(transferId), TRANSFER_NOTIFICATION_BASE, builder.build())
        }.onFailure { Log.w(TAG, "Failed to post transfer offered notification", it) }
    }

    /**
     * Posts a dismissable paused notification on [CHANNEL_TRANSFERS] when a transfer is paused.
     * Prevents leaving a frozen ongoing progress notification in the shade.
     */
    @SuppressLint("MissingPermission")
    fun showTransferPaused(context: Context, transfer: FlashTransfer) {
        val appContext = context.applicationContext
        val transferId = transfer.id.value
        if (transfersMuted(appContext, transferId)) return
        initChannels(appContext)
        val isReceiving = transfer.direction == FlashTransferDirection.Receiving
        val content = transferPausedNotificationContent(
            fileName = transfer.fileName,
            bytesDone = transfer.bytesDone,
            bytesTotal = transfer.bytesTotal,
            isReceiving = isReceiving,
        )
        val percent = if (transfer.bytesTotal > 0L) {
            ((transfer.bytesDone * 100) / transfer.bytesTotal).toInt().coerceIn(0, 100)
        } else 0

        val viewTransfersIntent = createTransfersTabPendingIntent(appContext, transferId)
        val resumePendingIntent = createResumeTransferPendingIntent(appContext, transferId)

        val builder = NotificationCompat.Builder(appContext, CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(content.title)
            .setContentText(content.body)
            .setProgress(100, percent, false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(viewTransfersIntent)
            .addAction(
                android.R.drawable.ic_media_play,
                "Resume",
                resumePendingIntent,
            )
            .addAction(
                android.R.drawable.ic_menu_manage,
                "View Transfers",
                viewTransfersIntent,
            )

        runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(transferNotificationTag(transferId), TRANSFER_NOTIFICATION_BASE, builder.build())
        }.onFailure { Log.w(TAG, "Failed to post transfer paused notification", it) }
    }

    fun clearTransfer(context: Context, transferId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(transferNotificationTag(transferId), TRANSFER_NOTIFICATION_BASE)
        }
    }

    fun clearAllTransfers(context: Context) = reconcileTransferNotifications(context, emptySet())

    /** The OS owns the active set across process restarts. Untagged slots belong to older builds. */
    fun reconcileTransferNotifications(context: Context, keepTransferIds: Set<String>) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val keepTags = keepTransferIds.mapTo(HashSet(), ::transferNotificationTag)
            for (notice in manager.activeNotifications) {
                val tag = notice.tag
                val legacy = tag == null && notice.id in TRANSFER_NOTIFICATION_BASE until
                    TRANSFER_NOTIFICATION_BASE + TRANSFER_NOTIFICATION_SLOTS
                if (legacy || (tag?.startsWith(TRANSFER_NOTIFICATION_TAG_PREFIX) == true && tag !in keepTags)) {
                    manager.cancel(tag, notice.id)
                }
            }
        }.onFailure { Log.w(TAG, "Failed to reconcile transfer notifications", it) }
    }

    internal fun transferNotificationTag(transferId: String): String = TRANSFER_NOTIFICATION_TAG_PREFIX + transferId

    internal fun transferActionIdentity(transferId: String): String =
        "flash-notification://transfer/" + java.net.URLEncoder.encode(transferId, "UTF-8")

    /**
     * PTT ping alert (v1): a paired device pressed its hardware PTT button. Single shared
     * slot — repeat pings collapse into one notification on [CHANNEL_PTT]. Tap opens the app with no
     * conversation target. Best-effort like [post]: never crashes the receive path.
     */
    @SuppressLint("MissingPermission")
    fun showPttPing(context: Context, senderName: String?) {
        val name = senderName?.ifBlank { null } ?: "Paired device"
        val appContext = context.applicationContext
        initChannels(appContext)
        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            PTT_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_PTT)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle("PTT ping")
            .setContentText("$name pressed the PTT button")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext).notify(PTT_NOTIFICATION_ID, notification)
        }.onFailure { Log.w(TAG, "Failed to post PTT ping notification", it) }
    }

    /** Clears the PTT ping notification. */
    fun clearPttPing(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(PTT_NOTIFICATION_ID)
        }
    }

    /**
     * Tap-to-talk prompt (Phase 3): a hardware press arrived while the app was backgrounded
     * or unpermitted, so the session could not start directly. Tapping foregrounds the app
     * with [com.transfer.flash.core.ptt.PttSessionEngine.EXTRA_PTT_PRESS], and the shell
     * completes the press (permission prompt included). Best-effort like every post here.
     */
    @SuppressLint("MissingPermission")
    fun showPttTapToTalk(context: Context) {
        val appContext = context.applicationContext
        initChannels(appContext)
        val intent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(com.transfer.flash.core.ptt.PttSessionEngine.EXTRA_PTT_PRESS, true)
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            PTT_TAP_TO_TALK_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_PTT)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle("PTT button pressed")
            .setContentText("Tap to start talking")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext).notify(PTT_TAP_TO_TALK_ID, notification)
        }.onFailure { Log.w(TAG, "Failed to post PTT tap-to-talk notification", it) }
    }

    /** Clears the tap-to-talk prompt (session started, or the shell consumed the press). */
    fun clearPttTapToTalk(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(PTT_TAP_TO_TALK_ID)
        }
    }

    /** Posts notification for an incoming device pairing request. */
    @SuppressLint("MissingPermission")
    fun showPairingRequest(context: Context, peerName: String?, peerDeviceId: String? = null) {
        val appContext = context.applicationContext
        if (!FlashNotificationPrefs.isOn(appContext, FlashNotificationSetting.PAIRING)) return
        initChannels(appContext)
        val resolved = peerDeviceId?.let { runCatching { peerNameResolver?.invoke(it) }.getOrNull() }?.ifBlank { null }
        val name = resolved ?: peerName?.ifBlank { null } ?: "Nearby device"
        val intent = Intent(appContext, MainActivity::class.java).apply {
            action = ACTION_VIEW_NEARBY
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (peerDeviceId != null) {
                putExtra(EXTRA_PEER_DEVICE_ID, peerDeviceId)
            }
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            PAIRING_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_PAIRING)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle("Pairing request")
            .setContentText("$name wants to pair with this device")
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext).notify(PAIRING_NOTIFICATION_ID, notification)
        }.onFailure { Log.w(TAG, "Failed to post pairing notification", it) }
    }

    /** Clears the pairing request notification. */
    fun clearPairingRequest(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(PAIRING_NOTIFICATION_ID)
        }
    }

    /**
     * Suppression rule (see class doc): the person is reading that exact conversation right now, with the
     * app in front of them. Process-level state, so a backgrounded app still notifies.
     */
    private fun isSuppressed(conversationId: String): Boolean =
        appForeground && openConversationId == conversationId

    /**
     * The plain single-line notice.
     *
     * Used by the non-message events that share a conversation's notification slot (join request, refused
     * offer) and by nothing else: they must never carry a reply box.
     */
    @SuppressLint("MissingPermission")
    private fun postNotice(
        context: Context,
        conversationId: String,
        title: String,
        body: String,
    ): Unit = synchronized(conversationLock) {
        if (isSuppressed(conversationId)) return@synchronized

        val appContext = context.applicationContext
        initChannels(appContext)

        val contentIntent = openConversationPendingIntent(appContext, conversationId)

        val notification = NotificationCompat.Builder(appContext, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicMessageVersion(appContext))
            .apply { extras.putString(EXTRA_CONVERSATION_ID, conversationId) }
            .build()

        runCatching {
            cancelLegacyConversationSlot(appContext, conversationId)
            NotificationManagerCompat.from(appContext)
                .notify(conversationNotificationTag(conversationId), CONVERSATION_NOTIFICATION_ID, notification)
        }.onFailure { Log.w(TAG, "Failed to post message notification", it) }
    }

    /**
     * The conversation notification: `MessagingStyle` over the recent transcript, an inline reply action, and
     * the shortcut id that ties it to this thread's dynamic launcher shortcut.
     *
     * Android 11+ only ranks a notification as a *conversation* when all three are present — a messaging
     * style, a `setShortcutId` matching a long-lived shortcut, and the action marked as a reply — so they are
     * applied together rather than as optional extras.
     *
     * An own reply that was not sent keeps its text as a "Not sent: …" line, sets the sub-text and, when the
     * same text can still succeed, offers Retry. A refusal (the conversation is gone or this device may not
     * write to it) also removes Reply, so the shade does not invite a second reply that would be refused.
     *
     * [alert] `false` re-posts silently (`setOnlyAlertOnce`), which is what every reply refresh wants.
     */
    @SuppressLint("MissingPermission")
    private fun postConversationMessage(
        context: Context,
        conversationId: String,
        isGroup: Boolean,
        title: String,
        alert: Boolean = true,
    ) {
        val appContext = context.applicationContext
        initChannels(appContext)
        rememberDescriptor(conversationId, title, isGroup)

        val entries = history.entries(conversationId).takeLast(MESSAGING_STYLE_MAX_MESSAGES)
        val showText = showsMessageText(appContext)
        val messages = entries.map {
            FlashConversationMessageSpec(
                senderName = it.senderName,
                body = if (showText || it.fromSelf) it.body else HIDDEN_MESSAGE_BODY,
                timestampMs = it.timestampMs,
                fromSelf = it.fromSelf,
                notSent = it.state == NotificationLineState.NotSent,
            )
        }
        val style = buildConversationStyle(
            localUserName = localUserName(),
            conversationTitle = title,
            isGroup = isGroup,
            messages = messages,
        )
        val lastOwn = entries.lastOrNull { it.fromSelf }
        val refused = lastOwn != null && lastOwn.state == NotificationLineState.NotSent && !lastOwn.retryable
        val retry = entries.lastOrNull { it.state == NotificationLineState.NotSent && it.retryable && it.messageId != null }
        val subText = when {
            entries.any { it.state == NotificationLineState.NotSent } -> NOT_SENT_SUBTEXT
            entries.any { it.state == NotificationLineState.Sending } -> SENDING_SUBTEXT
            else -> null
        }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setStyle(style)
            // Ties the notification to the thread's dynamic shortcut so the system can render it as that
            // conversation (avatar, bubble, conversation settings) instead of an anonymous alert.
            .setShortcutId(shortcutIdFor(conversationId))
            .setContentIntent(openConversationPendingIntent(appContext, conversationId))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alert)
            .setSubText(subText)
            // Lock screen: the sender and body stay hidden until the device is unlocked, like announcements.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicMessageVersion(appContext))
            .apply {
                if (retry != null) addAction(retryAction(appContext, conversationId, retry.body, checkNotNull(retry.messageId)))
                if (!refused) addAction(replyAction(appContext, conversationId))
                // A group title is not a person; only a direct chat's title names the other participant.
                if (!isGroup && isConversationTitle(conversationId, title)) {
                    addPerson(Person.Builder().setName(title).setImportant(true).build())
                }
                extras.putString(EXTRA_CONVERSATION_ID, conversationId)
                extras.putBoolean(EXTRA_CONVERSATION_NOTIFICATION, true)
            }
            .build()

        // Publish BEFORE notify: the system only attaches a conversation ShortcutInfo to a notification whose
        // shortcut already exists, so the other order leaves the first message of every thread un-ranked
        // until the second one arrives. The publish is exception-isolated (a launcher that refuses shortcuts
        // must not cost the message), and the rank follows the recent-conversation order so the busiest
        // thread is the one a launcher keeps when the dynamic budget is full.
        if (isConversationTitle(conversationId, title)) publishShortcut(appContext, conversationId, title)

        runCatching {
            cancelLegacyConversationSlot(appContext, conversationId)
            NotificationManagerCompat.from(appContext)
                .notify(conversationNotificationTag(conversationId), CONVERSATION_NOTIFICATION_ID, notification)
        }.onFailure { Log.w(TAG, "Failed to post conversation notification", it) }
    }

    /** "Show message text". Off names the sender and keeps what they wrote inside the app. */
    private fun showsMessageText(context: Context): Boolean =
        FlashNotificationPrefs.isOn(context, FlashNotificationSetting.MESSAGE_TEXT)

    /** True when transfer notifications are off; an older one for the same file is then taken down. */
    private fun transfersMuted(context: Context, transferId: String): Boolean {
        if (FlashNotificationPrefs.isOn(context, FlashNotificationSetting.TRANSFERS)) return false
        clearTransfer(context, transferId)
        return true
    }

    /** What the lock screen shows for a message notification: that something arrived, never who or what. */
    private fun publicMessageVersion(context: Context): Notification =
        NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification_flash)
            .setContentTitle("Flash")
            .setContentText(HIDDEN_MESSAGE_BODY)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .build()

    /**
     * Tapping the notification (or its shortcut) opens the thread; the extra is the single source of truth.
     *
     * The data URI is per conversation: PendingIntents are matched on (action, data, component), not
     * extras, so without it two conversations sharing a request code would share one intent and a tap on
     * one could open the other.
     */
    private fun openConversationPendingIntent(context: Context, conversationId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_VIEW_CONVERSATION
            data = Uri.parse("flash-notification://open/" + Uri.encode(conversationId))
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * The explicit broadcast a RemoteInput result is delivered to.
     *
     * Explicit (a concrete component, not an implicit action) for two reasons: the reply must not depend on
     * which other apps are installed, and Android 12+ refuses to deliver an implicit broadcast to a
     * non-exported receiver — the receiver is `android:exported="false"`, so only an explicit intent from
     * the system's notification UI, which our own PendingIntent authorised, can reach it.
     *
     * `FLAG_MUTABLE` on API 31+: the system has to *fill in* the `RemoteInput` results before delivering, which
     * it cannot do to an immutable PendingIntent. Immutability remains the default everywhere else.
     */
    private fun replyPendingIntent(context: Context, conversationId: String): PendingIntent {
        val intent = Intent(context, FlashMessageReplyReceiver::class.java).apply {
            action = ACTION_REPLY
            // Distinct data per conversation: the system distinguishes PendingIntents by (action, data,
            // component), so without it every thread would share one reply slot.
            data = Uri.parse("flash-notification://conversation/" + Uri.encode(conversationId))
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    /**
     * The reply action itself.
     *
     * `setSemanticAction(REPLY)` is what makes the system treat this as an inline reply (direct-reply from the
     * shade, auto-generated smart replies) rather than a button that happens to open the app;
     * `setShowsUserInterface(false)` keeps the person in the shade after sending.
     * `setAuthenticationRequired(true)` (API 31+) makes a reply from the lock screen unlock the device first,
     * so a person holding a locked phone cannot write as its owner.
     * `ic_menu_send` is a platform drawable the status bar can mask; the `stat_*` system icons are forbidden
     * here (they are the "system is doing something" language, not "send a message").
     */
    private fun replyAction(context: Context, conversationId: String): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Reply")
            .build()
        return NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Reply",
            replyPendingIntent(context, conversationId),
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAuthenticationRequired(true)
            .build()
    }

    /**
     * Resends the exact text of a "Not sent" reply with its original client id, so a reply whose first
     * attempt did commit after all is not stored twice. Immutable: nothing is filled in by the system.
     */
    private fun retryAction(
        context: Context,
        conversationId: String,
        text: String,
        clientMessageId: String,
    ): NotificationCompat.Action {
        val intent = Intent(context, FlashMessageReplyReceiver::class.java).apply {
            action = ACTION_RETRY_REPLY
            data = Uri.parse("flash-notification://retry/" + Uri.encode(conversationId))
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
            putExtra(EXTRA_RETRY_TEXT, text)
            putExtra(EXTRA_CLIENT_MESSAGE_ID, clientMessageId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(android.R.drawable.ic_menu_rotate, "Retry", pendingIntent)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_NONE)
            .setShowsUserInterface(false)
            .setAuthenticationRequired(true)
            .build()
    }

    /**
     * Shows the message the person just sent from a notification, in the same thread, without a second alert.
     * The notification is updated, never cancelled: the thread still has unread context behind it. A thread
     * whose notification is gone (opened, deleted, left) is not brought back.
     */
    internal fun refreshAfterReply(
        context: Context,
        conversationId: String,
        text: String,
        clientMessageId: String = java.util.UUID.randomUUID().toString(),
    ): Unit = synchronized(conversationLock) {
        updateOwnReply(context, conversationId, text, clientMessageId, NotificationLineState.Shown, false, postIfMissing = false)
    }

    /**
     * The receiver's budget ran out before the repository answered. The text is shown as written with a
     * "Sending…" sub-text, never as a failure: the row may already be committed.
     */
    internal fun refreshPendingReply(
        context: Context,
        conversationId: String,
        text: String,
        clientMessageId: String,
    ): Unit = synchronized(conversationLock) {
        updateOwnReply(context, conversationId, text, clientMessageId, NotificationLineState.Sending, false, postIfMissing = false)
    }

    /**
     * A reply that was not committed. The typed text stays visible as "Not sent: …". A [retryable] failure
     * offers Retry and is posted even when the notification was dismissed meanwhile, so the text is never
     * lost; a refusal of a conversation whose notification is gone is only logged (the chat is gone too).
     */
    internal fun refreshAfterFailedReply(
        context: Context,
        conversationId: String,
        text: String,
        clientMessageId: String,
        retryable: Boolean,
    ): Unit = synchronized(conversationLock) {
        updateOwnReply(context, conversationId, text, clientMessageId, NotificationLineState.NotSent, retryable, postIfMissing = retryable)
    }

    /** Unblocks direct reply (clears the system's spinner) without appending a message. */
    internal fun refreshWithoutAddingReply(context: Context, conversationId: String): Unit =
        synchronized(conversationLock) {
            val appContext = context.applicationContext
            val active = activeConversationNotification(appContext, conversationId) ?: return@synchronized
            val target = restoreTranscript(conversationId, active)
            postConversationMessage(appContext, conversationId, target.isGroup, target.title, alert = false)
        }

    private fun updateOwnReply(
        context: Context,
        conversationId: String,
        text: String,
        clientMessageId: String,
        state: NotificationLineState,
        retryable: Boolean,
        postIfMissing: Boolean,
    ) {
        val appContext = context.applicationContext
        val active = runCatching { activeConversationNotification(appContext, conversationId) }.getOrNull()
        if (active == null && !postIfMissing) return
        val target = if (active != null) {
            restoreTranscript(conversationId, active)
        } else {
            val descriptor = descriptorFor(conversationId)
            ReplyTarget(descriptor?.title ?: conversationId, descriptor?.isGroup ?: false)
        }
        history.upsertOwn(
            conversationId = conversationId,
            messageId = clientMessageId,
            senderName = localUserName(),
            body = text,
            timestampMs = System.currentTimeMillis(),
            seq = arrivalSequence.incrementAndGet(),
            state = state,
            retryable = retryable,
        )
        // A failure that has to be re-posted alerts once so the person learns the text did not go out.
        postConversationMessage(appContext, conversationId, target.isGroup, target.title, alert = active == null)
    }

    private data class ReplyTarget(val title: String, val isGroup: Boolean)

    /**
     * Seeds the transcript from the notification the system still shows (the process that posted it may be
     * gone) and resolves the title/group-ness to re-post it under: the live descriptor when the host knows
     * the conversation, otherwise what the posted style says.
     */
    private fun restoreTranscript(conversationId: String, active: StatusBarNotification): ReplyTarget {
        val style = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(active.notification)
        }.getOrNull()
        if (style != null) history.seedIfEmpty(conversationId, transcriptOf(style))
        val descriptor = descriptorFor(conversationId)
        val isGroup = descriptor?.isGroup ?: style?.isGroupConversation ?: false
        val title = descriptor?.title
            ?: style?.conversationTitle?.toString()?.ifBlank { null }
            ?: conversationId
        return ReplyTarget(title, isGroup)
    }

    private fun transcriptOf(style: NotificationCompat.MessagingStyle): List<NotificationMessageEntry> {
        val userName = style.user.name?.toString()
        val userKey = style.user.key
        return style.messages.map { message ->
            val person = message.person
            val fromSelf = person == null ||
                (userKey != null && person.key == userKey) ||
                (person.key == null && person.name?.toString() == userName)
            val text = message.text?.toString().orEmpty()
            val notSent = fromSelf && text.startsWith(NOT_SENT_PREFIX)
            NotificationMessageEntry(
                senderName = if (fromSelf) localUserName() else person?.name?.toString().orEmpty(),
                body = if (notSent) text.removePrefix(NOT_SENT_PREFIX) else text,
                timestampMs = message.timestamp,
                arrivalSeq = arrivalSequence.incrementAndGet(),
                fromSelf = fromSelf,
                // The client id did not survive the process, so a restored failure cannot be retried safely.
                state = if (notSent) NotificationLineState.NotSent else NotificationLineState.Shown,
                retryable = false,
            )
        }
    }

    private fun activeNotifications(context: Context): Array<out StatusBarNotification> =
        context.getSystemService(NotificationManager::class.java)?.activeNotifications.orEmpty()

    private fun notificationConversationId(notification: Notification): String? =
        notification.extras.getString(EXTRA_CONVERSATION_ID)
            ?: conversationIdFromShortcut(NotificationCompat.getShortcutId(notification))

    /** Notification tag of a conversation: one fixed id plus a tag per conversation cannot collide. */
    internal fun conversationNotificationTag(conversationId: String): String =
        CONVERSATION_NOTIFICATION_TAG_PREFIX + conversationId

    /** Whether [status] lives in a pre-tag (hash-slot) conversation notification. */
    private fun isLegacyConversationStatus(status: StatusBarNotification): Boolean =
        status.tag == null && status.id in NOTIFICATION_ID_BASE until NOTIFICATION_ID_BASE + LEGACY_CONVERSATION_SLOTS &&
            status.notification.category == NotificationCompat.CATEGORY_MESSAGE

    /** The conversation a posted message notification belongs to, in either the tagged or the legacy scheme. */
    private fun conversationIdOfStatus(status: StatusBarNotification): String? {
        val tag = status.tag
        if (tag != null) {
            return if (status.id == CONVERSATION_NOTIFICATION_ID && tag.startsWith(CONVERSATION_NOTIFICATION_TAG_PREFIX)) {
                tag.removePrefix(CONVERSATION_NOTIFICATION_TAG_PREFIX).ifBlank { null }
            } else {
                null
            }
        }
        return if (isLegacyConversationStatus(status)) notificationConversationId(status.notification) else null
    }

    /** Every posted notification of [conversationId]: its tagged slot and an old hash slot it still owns. */
    private fun conversationStatuses(context: Context, conversationId: String): List<StatusBarNotification> =
        activeNotifications(context).filter { conversationIdOfStatus(it) == conversationId }

    private fun cancelConversationNotifications(context: Context, conversationId: String) {
        val manager = NotificationManagerCompat.from(context)
        conversationStatuses(context, conversationId).forEach { manager.cancel(it.tag, it.id) }
        // Also cancel the tagged slot directly: activeNotifications can lag a notify on some builds.
        manager.cancel(conversationNotificationTag(conversationId), CONVERSATION_NOTIFICATION_ID)
    }

    /**
     * Removes the pre-tag notification of [conversationId] when one is still posted (an update installed
     * over a running thread), so the thread is not shown twice once it moves to its tagged slot. A legacy
     * slot owned by another conversation (the old hash collision) is left alone.
     */
    private fun cancelLegacyConversationSlot(context: Context, conversationId: String) {
        val legacyId = notificationIdFor(conversationId)
        activeNotifications(context)
            .firstOrNull { it.tag == null && it.id == legacyId && conversationIdOfStatus(it) == conversationId }
            ?.let { NotificationManagerCompat.from(context).cancel(null, legacyId) }
    }

    /**
     * The conversation notification of [conversationId] that a reply can refresh: its tagged slot, or the
     * legacy slot it owns. A plain notice (join request) in the same slot is not one.
     */
    private fun activeConversationNotification(context: Context, conversationId: String): StatusBarNotification? =
        conversationStatuses(context, conversationId)
            .sortedBy { if (it.tag == null) 1 else 0 }
            .firstOrNull { isConversationNotification(it.notification) }

    private fun isConversationNotification(notification: Notification): Boolean {
        if (notification.extras.getBoolean(EXTRA_CONVERSATION_NOTIFICATION, false)) return true
        return (0 until NotificationCompat.getActionCount(notification)).any { index ->
            NotificationCompat.getAction(notification, index)?.remoteInputs.orEmpty()
                .any { it.resultKey == KEY_TEXT_REPLY }
        }
    }

    /**
     * Cached launcher alias. Resolving it costs five `PackageManager` IPC calls, which must not happen on
     * every inbound message; it is refreshed by [republishConversationShortcuts], which is the only path a
     * change of icon can take.
     */
    @Volatile
    private var launcherAliasCache: String? = null

    private fun launcherAlias(context: Context): String {
        launcherAliasCache?.let { return it }
        val resolved = enabledLauncherAlias(context) ?: MainActivity::class.java.name
        launcherAliasCache = resolved
        return resolved
    }

    /**
     * Re-publishes the conversation shortcuts for the conversations that still have notifications.
     *
     * Called after a launcher-icon change: a dynamic shortcut is bound to the activity component that
     * published it, and Flash's launcher component is one of five `<activity-alias>` entries, so switching
     * icons moves the shortcut owner. Without this, the launcher would keep showing conversations whose
     * shortcut points at an alias that is now disabled.
     */
    internal fun republishConversationShortcuts(
        context: Context,
        beforeIconSwitch: List<ShortcutInfoCompat> = emptyList(),
    ): Unit = synchronized(conversationLock) {
        val appContext = context.applicationContext
        // The icon just changed, so the cached alias is stale by definition.
        launcherAliasCache = enabledLauncherAlias(appContext)
        lastPublishedShortcut = null
        val budget = maxDynamicConversationShortcuts(appContext)
        val shortcuts = sortConversationShortcuts(
            (dynamicConversationShortcuts(appContext) + beforeIconSwitch).distinctBy { it.id },
        )
        removeDynamicConversationShortcuts(appContext, shortcuts.drop(budget).map { it.id })
        shortcuts.take(budget).forEachIndexed { index, shortcut ->
            val conversationId = conversationIdFromShortcut(shortcut.id) ?: return@forEachIndexed
            val title = descriptorFor(conversationId)?.title
            val oldTitle = (shortcut.longLabel ?: shortcut.shortLabel).toString()
            val spec = conversationShortcutSpec(
                conversationId, title ?: oldTitle, title ?: oldTitle, launcherAlias(appContext), index,
            )
            val updated = if (title != null) spec else spec.copy(
                shortLabel = shortcut.shortLabel.toString(),
                longLabel = oldTitle,
            )
            publishConversationShortcut(appContext, updated)
        }
    }

    /** Snapshot before the old alias is disabled, since Android may remove its shortcuts at that point. */
    internal fun changeLauncherIcon(context: Context, change: () -> Boolean): Boolean = synchronized(conversationLock) {
        val previous = dynamicConversationShortcuts(context.applicationContext)
        if (!change()) return@synchronized false
        republishConversationShortcuts(context, previous)
        true
    }

    /**
     * The last shortcut this process pushed (conversation, title, alias). Another message in the same thread
     * with the same title changes nothing a launcher shows, so the ~4 `ShortcutManager` IPC calls are skipped.
     * The calls stay inside [conversationLock] on purpose: done outside it, a publish could race a deletion
     * and bring back the shortcut of a chat the person just deleted.
     */
    @Volatile
    private var lastPublishedShortcut: List<String>? = null

    /** Shortcut pushes actually sent to the system; tests assert that an unchanged thread sends none. */
    internal val shortcutPushCount = java.util.concurrent.atomic.AtomicInteger(0)

    private fun publishShortcut(context: Context, conversationId: String, title: String) {
        val key = listOf(conversationId, title, launcherAlias(context))
        if (key == lastPublishedShortcut) return
        shortcutPushCount.incrementAndGet()
        val budget = maxDynamicConversationShortcuts(context)
        val id = shortcutIdFor(conversationId)
        val excess = sortConversationShortcuts(dynamicConversationShortcuts(context).filterNot { it.id == id })
            .drop(budget - 1)
        // Budget eviction keeps any cached long-lived shortcuts available to active notifications.
        removeDynamicConversationShortcuts(context, excess.map { it.id })
        val spec = conversationShortcutSpec(
            conversationId = conversationId,
            title = title,
            personName = title,
            activityClassName = launcherAlias(context),
            rank = 0,
        )
        publishConversationShortcut(context, spec)
        lastPublishedShortcut = key
    }

    private fun sortConversationShortcuts(shortcuts: List<ShortcutInfoCompat>): List<ShortcutInfoCompat> {
        val recency = history.conversationIds()
        return shortcuts.sortedWith(
            compareBy<ShortcutInfoCompat> { shortcut ->
                val id = conversationIdFromShortcut(shortcut.id) ?: return@compareBy Int.MAX_VALUE
                recency.indexOf(id).takeIf { it >= 0 } ?: Int.MAX_VALUE
            }
                .thenBy { it.rank }
                .thenByDescending { it.lastChangedTimestamp },
        )
    }

    /**
     * Invalidates cached shortcut state for [conversationId] and immediately republishes its
     * launcher shortcut label (and refreshes any active notification silently) when its title changes (A4.7).
     */
    internal fun onConversationTitleChanged(
        context: Context,
        conversationId: String,
        newTitle: String? = null,
    ): Unit = synchronized(conversationLock) {
        val appContext = context.applicationContext
        if (lastPublishedShortcut?.firstOrNull() == conversationId) {
            lastPublishedShortcut = null
        }
        val existingDescriptor = conversationDescriptors[conversationId]
        val liveDescriptor = runCatching { conversationDescriptorResolver?.invoke(conversationId) }.getOrNull()
        val resolvedPeerName = runCatching { peerNameResolver?.invoke(conversationId) }.getOrNull()
        val resolvedTitle = newTitle?.takeIf { isConversationTitle(conversationId, it) }
            ?: liveDescriptor?.title?.takeIf { isConversationTitle(conversationId, it) }
            ?: resolvedPeerName?.takeIf { isConversationTitle(conversationId, it) }
            ?: return@synchronized
        val isGroup = liveDescriptor?.isGroup ?: existingDescriptor?.isGroup ?: false
        if (existingDescriptor != null) {
            rememberDescriptor(conversationId, resolvedTitle, isGroup)
        }
        val shortcutId = shortcutIdFor(conversationId)
        val hasDynamicShortcut = runCatching {
            dynamicConversationShortcuts(appContext).any { it.id == shortcutId }
        }.getOrDefault(false)
        val active = runCatching { activeConversationNotification(appContext, conversationId) }.getOrNull()
        if (hasDynamicShortcut || active != null || existingDescriptor != null) {
            publishShortcut(appContext, conversationId, resolvedTitle)
        }
        if (active != null) {
            restoreTranscript(conversationId, active)
            postConversationMessage(appContext, conversationId, isGroup, resolvedTitle, alert = false)
        }
    }

    /**
     * Title/group-ness/sender for one conversation, using the host resolver when it can answer and the wire
     * fields otherwise. A resolver miss may mean the chat list has not projected the new row yet.
     */
    private fun resolveConversation(
        conversationId: String,
        senderName: String?,
        groupTitle: String?,
    ): ConversationResolution {
        val descriptor = descriptorFor(conversationId)
        val group = groupTitle?.ifBlank { null }
        val sender = senderName?.ifBlank { null }
        val isGroup = descriptor?.isGroup ?: (group != null)
        val title = descriptor?.title ?: group ?: sender ?: conversationId
        return ConversationResolution(
            title = title,
            isGroup = isGroup,
            // In a group the line under the title is the member, so the wire sender is kept. In a direct
            // chat the title already *is* the sender.
            senderName = if (isGroup) (sender ?: title) else title,
        )
    }

    /**
     * After process death the in-memory transcript is empty while the system still shows the thread; seed it
     * from that notification so the next message continues the thread instead of starting a new one.
     */
    private fun restoreTranscriptIfLost(context: Context, conversationId: String) {
        if (history.entries(conversationId).isNotEmpty()) return
        val active = runCatching {
            activeConversationNotification(context.applicationContext, conversationId)
        }.getOrNull() ?: return
        restoreTranscript(conversationId, active)
    }

    internal fun localUserName(): String =
        runCatching { localUserNameResolver?.invoke() }.getOrNull()?.ifBlank { null } ?: "You"

    private fun rememberDescriptor(conversationId: String, title: String, isGroup: Boolean) {
        if (!isConversationTitle(conversationId, title)) return
        conversationDescriptors[conversationId] = FlashConversationDescriptor(title, isGroup)
        while (conversationDescriptors.size > MAX_TRACKED_CONVERSATIONS) {
            val leastRecent = conversationDescriptors.keys.firstOrNull() ?: break
            conversationDescriptors.remove(leastRecent)
        }
    }

    private fun descriptorFor(conversationId: String): FlashConversationDescriptor? {
        val live = runCatching {
            conversationDescriptorResolver?.invoke(conversationId)
        }.getOrNull()
        if (live != null && isConversationTitle(conversationId, live.title)) return live
        val peerName = runCatching {
            peerNameResolver?.invoke(conversationId)
        }.getOrNull()?.takeIf { isConversationTitle(conversationId, it) }
        if (peerName != null) {
            return FlashConversationDescriptor(
                title = peerName,
                isGroup = conversationDescriptors[conversationId]?.isGroup ?: false,
            )
        }
        return conversationDescriptors[conversationId]
    }

    private fun isConversationTitle(conversationId: String, title: String): Boolean =
        title.isNotBlank() && title != conversationId

    private data class ConversationResolution(
        val title: String,
        val isGroup: Boolean,
        val senderName: String,
    )

    private fun createOpenFilePendingIntent(
        context: Context,
        localPath: String?,
        transferId: String,
    ): PendingIntent? {
        if (localPath.isNullOrBlank()) return null
        val file = File(localPath)
        if (!file.exists() || !file.isFile) return null
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_FILE
            data = Uri.parse(transferActionIdentity(transferId))
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_TRANSFER_ID, transferId)
            putExtra(EXTRA_FILE_PATH, localPath)
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createTransfersTabPendingIntent(context: Context, transferId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_VIEW_TRANSFERS
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            data = Uri.parse(transferActionIdentity(transferId))
            putExtra(EXTRA_TRANSFER_ID, transferId)
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    internal fun createCancelTransferPendingIntent(context: Context, transferId: String): PendingIntent {
        val cancelIntent = Intent(context, FlashTransferActionReceiver::class.java).apply {
            action = FlashTransferActionReceiver.ACTION_CANCEL_TRANSFER
            data = Uri.parse(transferActionIdentity(transferId))
            putExtra(FlashTransferActionReceiver.EXTRA_TRANSFER_ID, transferId)
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createResumeTransferPendingIntent(context: Context, transferId: String): PendingIntent {
        val resumeIntent = Intent(context, FlashTransferActionReceiver::class.java).apply {
            action = FlashTransferActionReceiver.ACTION_RESUME_TRANSFER
            data = Uri.parse(transferActionIdentity(transferId))
            putExtra(FlashTransferActionReceiver.EXTRA_TRANSFER_ID, transferId)
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createAcceptTransferPendingIntent(context: Context, transferId: String): PendingIntent {
        val acceptIntent = Intent(context, FlashTransferActionReceiver::class.java).apply {
            action = FlashTransferActionReceiver.ACTION_ACCEPT_TRANSFER
            data = Uri.parse(transferActionIdentity(transferId))
            putExtra(FlashTransferActionReceiver.EXTRA_TRANSFER_ID, transferId)
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            acceptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createDeclineTransferPendingIntent(context: Context, transferId: String): PendingIntent {
        val declineIntent = Intent(context, FlashTransferActionReceiver::class.java).apply {
            action = FlashTransferActionReceiver.ACTION_DECLINE_TRANSFER
            data = Uri.parse(transferActionIdentity(transferId))
            putExtra(FlashTransferActionReceiver.EXTRA_TRANSFER_ID, transferId)
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * The pre-tag notification slot of a conversation (hash into 1000 ids). Two conversations can share a
     * slot, which is why conversation notifications now use [conversationNotificationTag] with one fixed id;
     * this remains only so a notification posted by an older build can be found and moved or cancelled.
     */
    fun notificationIdFor(conversationId: String): Int =
        NOTIFICATION_ID_BASE + (conversationId.hashCode() and 0x7FFFFFFF) % 1000


    /** Stable id per announcement within [ANNOUNCEMENT_NOTIFICATION_BASE] range. */
    fun notificationIdForAnnouncement(announcementId: String): Int =
        ANNOUNCEMENT_NOTIFICATION_BASE + (announcementId.hashCode() and 0x7FFFFFFF) % ANNOUNCEMENT_NOTIFICATION_SLOTS
}

internal data class FlashNotificationContent(
    val title: String,
    val body: String,
)

/**
 * Generates notification title and body for an announcement.
 * Strict lock-screen confidentiality: body is strictly the announcement title (never the announcement body).
 */
internal fun announcementNotificationContent(
    title: String,
    departmentName: String? = null,
): FlashNotificationContent {
    val notifTitle = if (departmentName.isNullOrBlank()) "New announcement" else "New announcement · $departmentName"
    return FlashNotificationContent(
        title = notifTitle,
        body = title.trim(),
    )
}

internal fun messageNotificationContent(
    conversationId: String,
    senderName: String?,
    text: String,
    groupTitle: String?,
): FlashNotificationContent {
    val sender = senderName?.ifBlank { null } ?: conversationId
    val group = groupTitle?.ifBlank { null }
    return FlashNotificationContent(
        title = group ?: sender,
        body = if (group != null) "$sender: $text" else text,
    )
}

internal fun attachmentNotificationContent(
    conversationId: String,
    senderName: String?,
    fileName: String,
    mimeType: String,
    groupTitle: String?,
): FlashNotificationContent {
    val sender = senderName?.ifBlank { null } ?: conversationId
    val group = groupTitle?.ifBlank { null }
    val attachment = "${attachmentKind(mimeType)}: $fileName"
    return FlashNotificationContent(
        title = group ?: sender,
        body = if (group != null) "$sender: $attachment" else attachment,
    )
}

internal fun transferCompletedNotificationContent(
    fileName: String,
    bytesTotal: Long,
    isReceiving: Boolean,
): FlashNotificationContent {
    val title = if (isReceiving) "Download complete" else "Transfer complete"
    val sizeStr = formatNotificationBytes(bytesTotal)
    val body = if (sizeStr.isNotBlank()) "$fileName ($sizeStr)" else fileName
    return FlashNotificationContent(title, body)
}

internal fun transferFailedNotificationContent(
    fileName: String,
    errorMessage: String?,
    isReceiving: Boolean,
): FlashNotificationContent {
    val title = if (isReceiving) "Download failed" else "Transfer failed"
    val body = TransferFailureText.displayReason(errorMessage)?.ifBlank { null } ?: "Failed to transfer $fileName"
    return FlashNotificationContent(title, body)
}

internal fun transferOfferedNotificationContent(
    fileName: String,
    bytesTotal: Long,
    peerName: String?,
): FlashNotificationContent {
    val sender = peerName?.ifBlank { null } ?: "Nearby device"
    val title = "Incoming transfer from $sender"
    val sizeStr = formatNotificationBytes(bytesTotal)
    val body = if (sizeStr.isNotBlank()) "$fileName ($sizeStr)" else fileName
    return FlashNotificationContent(title, body)
}

internal fun transferPausedNotificationContent(
    fileName: String,
    bytesDone: Long,
    bytesTotal: Long,
    isReceiving: Boolean,
): FlashNotificationContent {
    val title = if (isReceiving) "Download paused" else "Transfer paused"
    val percent = if (bytesTotal > 0L) {
        ((bytesDone * 100) / bytesTotal).toInt().coerceIn(0, 100)
    } else 0
    val doneStr = if (bytesDone <= 0L && bytesTotal > 0L) "0 B" else formatNotificationBytes(bytesDone)
    val totalStr = formatNotificationBytes(bytesTotal)
    val sizeText = if (doneStr.isNotBlank() && totalStr.isNotBlank()) "$doneStr / $totalStr" else ""
    val body = if (sizeText.isNotBlank()) "$fileName ($percent%) • $sizeText" else "$fileName ($percent%)"
    return FlashNotificationContent(title, body)
}

internal fun formatNotificationBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes.toDouble() / 1024
    val mb = kb / 1024
    val gb = mb / 1024
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}

internal fun attachmentKind(mimeType: String): String = when {
    mimeType.startsWith("image/") -> "Photo"
    mimeType.startsWith("video/") -> "Video"
    mimeType.startsWith("audio/") -> "Voice message"
    else -> "File"
}

internal data class NotificationProgress(
    val max: Int,
    val progress: Int,
    val indeterminate: Boolean,
)

internal fun calculateNotificationProgress(
    state: FlashTransferState,
    bytesDone: Long,
    bytesTotal: Long,
): NotificationProgress {
    val isVerifying = state == FlashTransferState.Verifying
    val percent = if (bytesTotal > 0L) {
        ((bytesDone * 100) / bytesTotal).toInt().coerceIn(0, 100)
    } else 0
    return NotificationProgress(
        max = if (isVerifying) 0 else 100,
        progress = if (isVerifying) 0 else percent,
        indeterminate = isVerifying || bytesTotal <= 0L,
    )
}

internal fun transferProgressNotificationContent(
    fileName: String,
    bytesDone: Long,
    bytesTotal: Long,
    speedBytesPerSec: Long,
    etaSeconds: Long,
    isReceiving: Boolean,
    holdersOnline: Int = 0,
    canGoOffline: Boolean = false,
    state: FlashTransferState = FlashTransferState.Transferring,
): FlashNotificationContent {
    if (state == FlashTransferState.Verifying) {
        return FlashNotificationContent(
            title = "Verifying $fileName…",
            body = "Checking file integrity…",
        )
    }
    val percent = if (bytesTotal > 0L) {
        ((bytesDone * 100) / bytesTotal).toInt().coerceIn(0, 100)
    } else 0
    val verb = if (isReceiving) "Downloading" else "Sending"
    val title = "$verb $fileName — $percent%"
    val doneStr = if (bytesDone <= 0L && bytesTotal > 0L) "0 B" else formatNotificationBytes(bytesDone)
    val totalStr = formatNotificationBytes(bytesTotal)
    val sizeText = if (doneStr.isNotBlank() && totalStr.isNotBlank()) "$doneStr / $totalStr" else ""
    val speedText = formatNotificationSpeed(speedBytesPerSec)
    val etaText = formatNotificationEta(etaSeconds)
    val swarmDetail = if (!isReceiving && canGoOffline) {
        "You can go offline now"
    } else if (isReceiving && holdersOnline > 1) {
        "Getting it from $holdersOnline devices"
    } else null
    val body = listOfNotNull(
        swarmDetail,
        sizeText.takeIf { it.isNotBlank() },
        speedText.takeIf { it.isNotBlank() },
        etaText.takeIf { it.isNotBlank() },
    ).joinToString(" • ").ifBlank { "$percent% completed" }
    return FlashNotificationContent(title, body)
}

internal fun formatNotificationSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return ""
    val mb = bytesPerSec.toDouble() / (1024 * 1024)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB/s", mb)
    } else {
        val kb = bytesPerSec.toDouble() / 1024
        String.format(Locale.US, "%.0f KB/s", kb)
    }
}

internal fun formatNotificationEta(etaSeconds: Long): String {
    if (etaSeconds <= 0L) return ""
    val hours = etaSeconds / 3600
    val mins = (etaSeconds % 3600) / 60
    val secs = etaSeconds % 60
    return when {
        hours > 0 -> "${hours}h ${mins}m left"
        mins > 0 -> "${mins}m ${secs}s left"
        else -> "${secs}s left"
    }
}
