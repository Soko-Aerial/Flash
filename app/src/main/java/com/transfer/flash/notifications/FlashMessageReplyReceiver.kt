package com.transfer.flash.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.debug.DiscoveryEngineHolder
import com.transfer.flash.debug.FlashBackgroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Delivers an inline notification reply ("Reply" action of a conversation notification) to the real chat
 * repository, so a reply typed in the shade is an ordinary message: persisted through the durable outbox,
 * retried like any other, and visible in the thread.
 *
 * Shape mirrors [FlashTransferActionReceiver]:
 * - [goAsync] plus one scope **per broadcast** (a receiver instance is short-lived, so a scope kept in a
 *   field would never be cancelled), cancelled in `finally`;
 * - a hard [ACTION_TIMEOUT_MS] ceiling so a cold-start engine initialization cannot exceed Android's ~10s
 *   BroadcastReceiver ANR window.
 *
 * The receiver waits cancellably for an application-owned cold start. Every handled outcome
 * updates the existing notification so the shade can close its inline reply UI.
 */
class FlashMessageReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REPLY) return
        // Same extra the notification's content intent uses, so the two entry points cannot drift apart.
        val conversationId = intent.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return
        val rawReply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT_REPLY)

        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                val appContext = context.applicationContext
                val outcome = finishNotificationReply(appContext, conversationId, rawReply, ACTION_TIMEOUT_MS) {
                    DiscoveryEngineHolder.chatsForNotificationReply(appContext)
                }
                when (outcome) {
                    is FlashReplyOutcome.Sent -> {
                        // A refused background start delays delivery of the already-persisted reply.
                        FlashBackgroundService.start(appContext)
                    }
                    null -> Log.w(TAG, "Timed out before replying to conversation $conversationId")
                    FlashReplyOutcome.Empty -> Log.i(TAG, "Empty notification reply for $conversationId; nothing sent")
                    FlashReplyOutcome.NoRepository ->
                        Log.w(TAG, "No chat repository to send notification reply for $conversationId")
                    is FlashReplyOutcome.Failed ->
                        Log.w(TAG, "Notification reply for $conversationId failed: ${outcome.cause}")
                }
            } finally {
                pendingResult.finish()
                scope.cancel()
            }
        }
    }

    companion object {
        /**
         * Upper bound for the reply work, matching [FlashTransferActionReceiver]'s ceiling.
         * Kept below the ~10s broadcast ANR window.
         */
        internal const val ACTION_TIMEOUT_MS = 8_000L
    }
}

/** Awaits a durable send before updating the shade and letting the receiver finish. */
internal suspend fun finishNotificationReply(
    context: Context,
    conversationId: String,
    rawReply: CharSequence?,
    timeoutMs: Long,
    loadRepository: suspend () -> FlashChatRepository?,
): FlashReplyOutcome? {
    val outcome = withTimeoutOrNull(timeoutMs) {
        FlashMessageReplyRouter.sendReply(conversationId, rawReply) {
            loadRepository()?.let { it::sendTextToPersisted }
        }
    }
    runCatching {
        if (outcome is FlashReplyOutcome.Sent) {
            FlashNotificationManager.refreshAfterReply(context, outcome.conversationId, outcome.text)
        } else {
            FlashNotificationManager.refreshWithoutAddingReply(context, conversationId)
        }
    }.onFailure { Log.w(TAG, "Failed to refresh the notification after inline reply", it) }
    return outcome
}

private const val TAG = "REPLY"
