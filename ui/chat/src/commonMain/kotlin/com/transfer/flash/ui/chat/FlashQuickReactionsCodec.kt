package com.transfer.flash.ui.chat

import com.transfer.flash.core.messaging.protocol.ChatTextFrameCodec

/** Six distinct single graphemes. The separator is never part of a valid emoji. */
object FlashQuickReactionsCodec {
    /** Original Flash bar, also the upgrade and corruption fallback. */
    val defaults = listOf("❤️", "👍", "🔥", "😂", "😮", "🙏")
    private const val LIMIT = ChatTextFrameCodec.MAX_EMOJI_CHARS

    internal fun valid(items: List<String>): Boolean =
        items.size == defaults.size &&
            items.all { it.length in 1..LIMIT && it.none(Char::isWhitespace) && FlashEmojiOnly.count(it) == 1 } &&
            items.distinctBy { it.replace("\uFE0F", "") }.size == items.size

    /** Bound work before splitting even a hand-edited properties file. */
    fun decode(value: String?): List<String> =
        value?.takeIf { it.length <= defaults.size * (LIMIT + 1) - 1 }
            ?.split('|')?.takeIf(::valid) ?: defaults

    /** Never persist malformed or partial selections. */
    fun encode(items: List<String>): String = (items.takeIf(::valid) ?: defaults).joinToString("|")

    internal fun choose(items: List<String>, slot: Int, emoji: String): List<String> {
        val other = items.indexOfFirst { it.replace("\uFE0F", "") == emoji.replace("\uFE0F", "") }
        val changed = items.toMutableList()
        if (other >= 0) changed[other] = items[slot]
        changed[slot] = emoji
        return changed.takeIf(::valid) ?: items
    }

    internal fun move(items: List<String>, from: Int, to: Int): List<String> {
        if (from !in items.indices || to !in items.indices || from == to) return items
        return items.toMutableList().apply { add(to, removeAt(from)) }
    }
}
