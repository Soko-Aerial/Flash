package com.transfer.flash.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.debug.DiscoveryEngineHolder
import com.transfer.flash.debug.FlashBackgroundService
import com.transfer.flash.debug.FlashKeepaliveWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Delivers an inline notification reply ("Reply" action of a conversation notification), or the "Retry" of a
 * reply that was not sent, to the real chat repository, so a reply typed in the shade is an ordinary message:
 * persisted through the durable outbox, retried like any other, and visible in the thread.
 *
 * - The background service is started **first**, while the notification action's background-start
 *   exemption is fresh; a slow cold engine start must not spend it. A refused start is only logged: the
 *   persist still runs, and a one-shot [FlashKeepaliveWorker] flush is queued once the reply is committed.
 * - [goAsync] plus one scope **per broadcast** (cancelled in `finally`) bounds how long the receiver waits
 *   ([ACTION_TIMEOUT_MS], below Android's ~10 s broadcast ANR window). The persist itself runs in
 *   [NotificationReplyWork.scope] and is never cancelled by that budget: a slow commit is shown as
 *   "Sending…" and settles to sent or "Not sent" when it answers, so a timeout cannot report a failure for a
 *   row that was committed.
 * - Every reply carries a client message id; Retry reuses it so a retried reply is stored once.
 */
class FlashMessageReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != ACTION_REPLY && action != ACTION_RETRY_REPLY) return
        // Same extra the notification's content intent uses, so the two entry points cannot drift apart.
        val conversationId = intent.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return
        val rawReply: CharSequence?
        val clientMessageId: String
        if (action == ACTION_RETRY_REPLY) {
            rawReply = intent.getStringExtra(EXTRA_RETRY_TEXT)
            clientMessageId = intent.getStringExtra(EXTRA_CLIENT_MESSAGE_ID)?.takeIf { it.isNotBlank() }
                ?: UUID.randomUUID().toString()
        } else {
            rawReply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT_REPLY)
            clientMessageId = UUID.randomUUID().toString()
        }
        val appContext = context.applicationContext
        if (FlashMessageReplyRouter.normalizeReplyText(rawReply) != null) {
            // Before any slow work: the exemption from the background-start restriction comes from the
            // person's tap on the notification and is temporary.
            FlashBackgroundService.start(appContext)
        }

        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                val outcome = finishNotificationReply(
                    context = appContext,
                    conversationId = conversationId,
                    rawReply = rawReply,
                    clientMessageId = clientMessageId,
                    timeoutMs = ACTION_TIMEOUT_MS,
                    onSettled = { settled -> logOutcome(appContext, conversationId, settled) },
                ) { DiscoveryEngineHolder.chatsForNotificationReply(appContext) }
                if (outcome is FlashReplyOutcome.Pending) {
                    Log.w(TAG, "Reply to $conversationId still persisting after ${ACTION_TIMEOUT_MS}ms")
                }
            } finally {
                pendingResult.finish()
                scope.cancel()
            }
        }
    }

    private fun logOutcome(context: Context, conversationId: String, outcome: FlashReplyOutcome) {
        when (outcome) {
            is FlashReplyOutcome.Sent -> FlashKeepaliveWorker.enqueueOutboxFlush(context)
            FlashReplyOutcome.Empty -> Log.i(TAG, "Empty notification reply for $conversationId; nothing sent")
            FlashReplyOutcome.NoRepository ->
                Log.w(TAG, "No chat repository to send notification reply for $conversationId")
            is FlashReplyOutcome.Failed ->
                Log.w(TAG, "Notification reply for $conversationId failed (retryable=${outcome.retryable}): ${outcome.cause}")
            is FlashReplyOutcome.Pending -> Unit
        }
    }

    companion object {
        /**
         * Upper bound for the receiver's wait, matching [FlashTransferActionReceiver]'s ceiling.
         * Kept below the ~10s broadcast ANR window.
         */
        internal const val ACTION_TIMEOUT_MS = 8_000L
    }
}

/** Process-wide home of notification reply persists, so the receiver's budget can end without cancelling them. */
internal object NotificationReplyWork {
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

/**
 * Persists one notification reply and reflects the outcome in the shade.
 *
 * Waits at most [timeoutMs] for the repository. If it has not answered, the reply is shown as "Sending…"
 * and [FlashReplyOutcome.Pending] is returned; the persist keeps running in [persistScope] and its final
 * outcome updates the notification (and reaches [onSettled]) when it arrives. A reply that the repository
 * commits also marks the conversation read, as answering from the shade means the message was read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun finishNotificationReply(
    context: Context,
    conversationId: String,
    rawReply: CharSequence?,
    clientMessageId: String,
    timeoutMs: Long,
    persistScope: CoroutineScope = NotificationReplyWork.scope,
    onSettled: (FlashReplyOutcome) -> Unit = {},
    loadRepository: suspend () -> FlashChatRepository?,
): FlashReplyOutcome {
    val text = FlashMessageReplyRouter.normalizeReplyText(rawReply)
    if (text == null) {
        applyReplyOutcome(context, conversationId, "", clientMessageId, FlashReplyOutcome.Empty)
        onSettled(FlashReplyOutcome.Empty)
        return FlashReplyOutcome.Empty
    }
    val work = persistScope.async {
        var repository: FlashChatRepository? = null
        val outcome = FlashMessageReplyRouter.sendReply(conversationId, text, clientMessageId) {
            loadRepository()?.let { loaded ->
                repository = loaded
                { id, body, clientId -> loaded.sendTextToPersisted(id, body, clientId) }
            }
        }
        if (outcome is FlashReplyOutcome.Sent) {
            runCatching { repository?.markConversationReadFromNotification(conversationId) }
                .onFailure { Log.w(TAG, "Could not mark $conversationId read after a notification reply", it) }
        }
        outcome
    }
    val outcome = withTimeoutOrNull(timeoutMs) { work.await() }
    if (outcome != null) {
        applyReplyOutcome(context, conversationId, text, clientMessageId, outcome)
        onSettled(outcome)
        return outcome
    }
    val pending = FlashReplyOutcome.Pending(clientMessageId)
    applyReplyOutcome(context, conversationId, text, clientMessageId, pending)
    work.invokeOnCompletion { cause ->
        val settled = when (cause) {
            null -> work.getCompleted()
            is CancellationException -> FlashReplyOutcome.Failed("The reply was interrupted", retryable = true)
            else -> FlashReplyOutcome.Failed(cause.message ?: cause::class.simpleName ?: "unknown error", retryable = true)
        }
        applyReplyOutcome(context, conversationId, text, clientMessageId, settled)
        onSettled(settled)
    }
    return pending
}

private fun applyReplyOutcome(
    context: Context,
    conversationId: String,
    text: String,
    clientMessageId: String,
    outcome: FlashReplyOutcome,
) {
    runCatching {
        when (outcome) {
            is FlashReplyOutcome.Sent ->
                FlashNotificationManager.refreshAfterReply(context, conversationId, outcome.text, outcome.clientMessageId)
            is FlashReplyOutcome.Pending ->
                FlashNotificationManager.refreshPendingReply(context, conversationId, text, outcome.clientMessageId)
            FlashReplyOutcome.Empty -> FlashNotificationManager.refreshWithoutAddingReply(context, conversationId)
            // The engine could not start in time: the same text can succeed later.
            FlashReplyOutcome.NoRepository ->
                FlashNotificationManager.refreshAfterFailedReply(context, conversationId, text, clientMessageId, retryable = true)
            is FlashReplyOutcome.Failed ->
                FlashNotificationManager.refreshAfterFailedReply(
                    context, conversationId, text, clientMessageId, retryable = outcome.retryable,
                )
        }
    }.onFailure { Log.w(TAG, "Failed to refresh the notification after inline reply", it) }
}

private const val TAG = "REPLY"
