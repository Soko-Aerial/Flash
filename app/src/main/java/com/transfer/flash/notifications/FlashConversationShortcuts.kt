package com.transfer.flash.notifications

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.Person
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.transfer.flash.FlashLauncherIconController
import com.transfer.flash.MainActivity
import com.transfer.flash.R

/**
 * Pure description of one dynamic launcher shortcut for a conversation.
 *
 * Every field is plain data (no `Context`, no `Intent`) so a JUnit test can assert exactly what will be
 * published without an Android runtime.
 */
internal data class ConversationShortcutSpec(
    val id: String,
    /** Launcher alias (or activity) the shortcut is published for; see [enabledLauncherAlias]. */
    val activityClassName: String,
    val shortLabel: String,
    val longLabel: String,
    val personName: String,
    val conversationId: String,
    val rank: Int,
    val intentAction: String,
    val intentExtraConversationId: String,
)

/**
 * Intent action of a conversation shortcut.
 *
 * No new branch in `MainActivity.handleIncomingIntent` is needed: the conversation is opened purely from
 * [FlashNotificationManager.EXTRA_CONVERSATION_ID], exactly as a notification tap is (see
 * `dispatchIncomingIntent`), so the action only labels the entry for logs and for launcher debugging.
 */
internal const val ACTION_VIEW_CONVERSATION = "com.transfer.flash.action.VIEW_CONVERSATION"

/** Number of shortcuts `res/xml/shortcuts.xml` declares statically on every launcher alias. */
private const val STATIC_SHORTCUT_COUNT = 3

private const val TAG = "SHORTCUT"

private const val SHORT_LABEL_MAX = 10
private const val LONG_LABEL_MAX = 25

/**
 * How many dynamic conversation shortcuts may exist beside [staticCount] static ones.
 *
 * The launcher API caps shortcuts **per activity**, statics included, so the dynamic budget is what is
 * left — clamped to at least 1 (a conversation shortcut is the point of the feature; an off-by-one in the
 * launcher's report must not silently disable it) and at most 2 (the shade is the place for a backlog,
 * the long-press menu for the last two conversations).
 */
internal fun shortcutBudget(maxTotal: Int, staticCount: Int = STATIC_SHORTCUT_COUNT): Int =
    minOf(2, maxOf(1, maxTotal - staticCount))

/** Dynamic conversation shortcuts this device will keep, per launcher activity. */
internal fun maxDynamicConversationShortcuts(context: Context): Int {
    val maxTotal = runCatching {
        ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
    }.getOrDefault(0)
    return shortcutBudget(maxTotal)
}

internal fun dynamicConversationShortcuts(context: Context): List<ShortcutInfoCompat> =
    runCatching { ShortcutManagerCompat.getDynamicShortcuts(context) }
        .onFailure { Log.w(TAG, "Failed to read dynamic conversation shortcuts", it) }
        .getOrDefault(emptyList())
        .filter { conversationIdFromShortcut(it.id) != null }

internal fun allConversationShortcutIds(context: Context): Set<String> {
    val flags = ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED
    return runCatching { ShortcutManagerCompat.getShortcuts(context, flags) }
        .onFailure { Log.w(TAG, "Failed to read cached conversation shortcuts", it) }
        .getOrDefault(emptyList())
        .mapNotNullTo(mutableSetOf()) { shortcut -> shortcut.id.takeIf { conversationIdFromShortcut(it) != null } }
}

internal fun removeDynamicConversationShortcuts(context: Context, shortcutIds: List<String>) {
    if (shortcutIds.isEmpty()) return
    runCatching { ShortcutManagerCompat.removeDynamicShortcuts(context, shortcutIds) }
        .onFailure { Log.w(TAG, "Failed to remove dynamic conversation shortcuts", it) }
}

internal fun removeConversationShortcuts(context: Context, shortcutIds: List<String>) {
    if (shortcutIds.isEmpty()) return
    runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, shortcutIds) }
        .onFailure { Log.w(TAG, "Failed to remove long-lived conversation shortcuts", it) }
    removeDynamicConversationShortcuts(context, shortcutIds)
}

/**
 * The launcher alias that is enabled right now.
 *
 * Dynamic shortcuts belong to an *activity component*, and Flash ships its launcher entry as five
 * `<activity-alias>` entries of which exactly one is enabled. Publishing against `MainActivity` would
 * attach the shortcuts to a component the launcher does not show, so the shortcuts follow the alias the
 * person actually selected in Settings → App icon.
 */
internal fun enabledLauncherAlias(context: Context): String? =
    runCatching { FlashLauncherIconController(context).currentPreset().aliasClassName }.getOrNull()

/** Builds the pure spec for one conversation shortcut. Labels are shortened for the launcher. */
internal fun conversationShortcutSpec(
    conversationId: String,
    title: String,
    personName: String,
    activityClassName: String,
    rank: Int,
): ConversationShortcutSpec = ConversationShortcutSpec(
    id = shortcutIdFor(conversationId),
    activityClassName = activityClassName,
    shortLabel = truncateShortcutLabel(title, SHORT_LABEL_MAX),
    longLabel = truncateShortcutLabel(title, LONG_LABEL_MAX),
    personName = personName,
    conversationId = conversationId,
    rank = rank,
    intentAction = ACTION_VIEW_CONVERSATION,
    intentExtraConversationId = conversationId,
)

/**
 * Publishes (or updates) one conversation shortcut. Best effort: a device whose launcher refuses dynamic
 * shortcuts, or whose limit is already taken, must still get its notification.
 *
 * `setLongLived(true)` is what makes Android treat the shortcut as a *conversation* rather than a
 * one-shot launcher entry: the notification's `setShortcutId` is matched against it so the system can
 * show the person's avatar, the bubble and the conversation settings for this thread.
 */
internal fun publishConversationShortcut(context: Context, spec: ConversationShortcutSpec) {
    runCatching {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = spec.intentAction
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID, spec.conversationId)
        }
        val info = ShortcutInfoCompat.Builder(context, spec.id)
            .setShortLabel(spec.shortLabel)
            .setLongLabel(spec.longLabel)
            .setActivity(ComponentName(context.packageName, spec.activityClassName))
            .setIcon(IconCompat.createWithResource(context, launcherIconFor(spec.activityClassName)))
            .setIntent(intent)
            .setPerson(Person.Builder().setName(spec.personName).setImportant(true).build())
            .setLongLived(true)
            .setRank(spec.rank)
            .setLocusId(LocusIdCompat(spec.conversationId))
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, info)
    }.onFailure { Log.w(TAG, "Failed to publish conversation shortcut ${spec.id}", it) }
}

private fun launcherIconFor(alias: String): Int =
    when (FlashLauncherIconController.Preset.entries.firstOrNull { it.aliasClassName == alias }) {
        FlashLauncherIconController.Preset.Midnight -> R.mipmap.ic_launcher_midnight
        FlashLauncherIconController.Preset.Signal -> R.mipmap.ic_launcher_signal
        FlashLauncherIconController.Preset.Amber -> R.mipmap.ic_launcher_amber
        FlashLauncherIconController.Preset.Mono -> R.mipmap.ic_launcher_mono
        FlashLauncherIconController.Preset.Default, null -> R.mipmap.ic_launcher
    }
