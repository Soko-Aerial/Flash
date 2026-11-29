package com.transfer.flash.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.RemoteInput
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
 * KDoc note on that ceiling: [DiscoveryEngineHolder.ensureStarted] runs on [kotlinx.coroutines.NonCancellable]
 * on purpose (ERROR-026 — startup side effects outlive the caller), so the timeout does **not** bound a
 * pathological cold start. It bounds the reply work around it.
 *
 * The notification is never cancelled on failure: the person can retry from the same notification, and a
 * silently disappearing thread would look like the message was sent.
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
                val outcome = withTimeoutOrNull(ACTION_TIMEOUT_MS) {
                    var chats = DiscoveryEngineHolder.currentChats()
                    if (chats == null) {
                        runCatching { DiscoveryEngineHolder.ensureStarted(appContext) }
                        chats = DiscoveryEngineHolder.currentChats()
                    }
                    val repository = chats
                    val send: ((String, String) -> Unit)? = repository?.let { repo ->
                        { id: String, text: String -> repo.sendTextTo(id, text) }
                    }
                    // sendTextTo persists the message and lets the outbox deliver it; it deliberately does not
                    // touch whichever conversation the UI happens to have open.
                    FlashMessageReplyRouter.sendReply(conversationId, rawReply, send)
                }
                when (outcome) {
                    is FlashReplyOutcome.Sent -> {
                        // Show the reply in the thread it was typed into, without re-alerting, and make sure the
                        // mesh is up so the queued outbox row actually goes out. The reply itself is already
                        // persisted, so a refused service start (Android 12+ background start rules) only delays
                        // delivery until the next wake-up; FlashBackgroundService.start() already logs that.
                        //
                        // The refresh touches NotificationManager/LayoutInflater-backed code, so a throw here
                        // must not escape this receiver's coroutine: a SupervisorJob has no handler, and the
                        // crash would happen with no UI on screen. The message is already sent either way.
                        runCatching {
                            FlashNotificationManager.refreshAfterReply(
                                appContext,
                                outcome.conversationId,
                                outcome.text,
                            )
                        }.onFailure { Log.w(TAG, "Reply sent but the notification refresh failed", it) }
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
        private const val TAG = "REPLY"

        /**
         * Upper bound for the reply work, matching [FlashTransferActionReceiver]'s ceiling.
         * Kept below the ~10s broadcast ANR window.
         */
        internal const val ACTION_TIMEOUT_MS = 8_000L
    }
}
