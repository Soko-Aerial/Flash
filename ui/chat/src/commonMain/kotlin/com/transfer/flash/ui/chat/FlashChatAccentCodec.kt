package com.transfer.flash.ui.chat

import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/**
 * Task 7b: the stored form of the per-conversation accents, `conversationId=#RRGGBB;...`.
 *
 * A tiny pure codec, not a preference schema: the hosts persist this one string (Android DataStore,
 * desktop properties file) and this object owns the format, so a bad file can only ever cost the
 * accents, never a launch. [decode] is total — it never throws and drops anything it cannot read.
 *
 * Deliberately self-contained: `:ui:theme`'s palette helpers are `internal`, so the strict
 * `#RRGGBB` parse lives here rather than being imported or duplicated from another module.
 */
public object FlashChatAccentCodec {

    /** Enough for any realistic device's chat list; the cap bounds a corrupted or hostile file. */
    public const val MAX_ENTRIES: Int = 200

    /**
     * A whole stored value larger than this is treated as garbage. Sized so [MAX_ENTRIES] entries of
     * a long id (a 64-character group id plus `=#RRGGBB;`) always fit: the entry cap, not the byte
     * budget, is what normally evicts. [with] still checks the budget, so an unusually long id
     * evicts an older entry rather than being silently cut off by [encode].
     */
    public const val MAX_BYTES: Int = 16384

    private const val ENTRY_SEPARATOR: Char = ';'
    private const val KEY_VALUE_SEPARATOR: Char = '='

    /** `"id=#RRGGBB;..."` in the map's iteration order: oldest first, most recently set last. */
    public fun encode(accents: Map<String, Color>): String {
        if (accents.isEmpty()) return ""
        val entries = accents.entries.filter { isValidId(it.key) }
        // Keep the NEWEST entries when the map is over either budget: drop from the front.
        var start = maxOf(0, entries.size - MAX_ENTRIES)
        while (start < entries.size && encodedLength(entries, start) > MAX_BYTES) start++
        val out = StringBuilder()
        for (index in start until entries.size) {
            val (id, colour) = entries[index]
            if (out.isNotEmpty()) out.append(ENTRY_SEPARATOR)
            out.append(id).append(KEY_VALUE_SEPARATOR).append(hexOf(colour))
        }
        return out.toString()
    }

    private fun encodedLength(entries: List<Map.Entry<String, Color>>, start: Int): Int {
        var length = 0
        for (index in start until entries.size) {
            if (length > 0) length += 1
            length += entries[index].key.length + 1 + HEX_LENGTH
        }
        return length
    }

    private const val HEX_LENGTH = 7

    /** Total: garbage, a truncated tail, a bad id or a bad colour is dropped, never thrown. */
    public fun decode(raw: String): Map<String, Color> {
        if (raw.isBlank() || raw.length > MAX_BYTES) return emptyMap()
        val result = LinkedHashMap<String, Color>()
        for (entry in raw.split(ENTRY_SEPARATOR)) {
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) continue
            val separator = trimmed.indexOf(KEY_VALUE_SEPARATOR)
            if (separator <= 0 || separator == trimmed.lastIndex) continue
            val id = trimmed.substring(0, separator).trim()
            val hex = trimmed.substring(separator + 1).trim()
            if (!isValidId(id)) continue
            val colour = parseOpaqueHex(hex) ?: continue
            // A repeated id moves to the end: the later occurrence is the newer write.
            result.remove(id)
            result[id] = colour
        }
        // Over the cap (a hand-edited or hostile file): keep the newest entries.
        while (result.size > MAX_ENTRIES) result.remove(result.keys.first())
        return result
    }

    /** The accent for [conversationId], or null when that conversation has none. */
    public fun get(raw: String, conversationId: String): Color? {
        if (!isValidId(conversationId)) return null
        return decode(raw)[conversationId]
    }

    /**
     * A new stored value with [conversationId] set to [accent] (it becomes the most recent entry);
     * a null [accent] removes it. When the cap or byte budget is reached the OLDEST entries are
     * evicted, never the one just set. An id that alone cannot fit the budget is refused ([raw] is
     * returned unchanged) instead of being stored and then cut off.
     */
    public fun with(raw: String, conversationId: String, accent: Color?): String {
        if (!isValidId(conversationId)) return raw
        val current = LinkedHashMap(decode(raw))
        if (accent == null) {
            if (current.remove(conversationId) == null) return raw
            return encode(current)
        }
        if (conversationId.length + 1 + HEX_LENGTH > MAX_BYTES) return raw
        current.remove(conversationId)
        current[conversationId] = accent.copy(alpha = 1f)
        return encode(current)
    }

    /**
     * Drops every accent whose conversation is not in [existingIds] (deleted chats). Returns [raw]
     * unchanged when nothing was dropped, so a host can skip the write.
     */
    public fun retainOnly(raw: String, existingIds: Set<String>): String {
        val current = decode(raw)
        if (current.keys.all { it in existingIds }) return raw
        val kept = LinkedHashMap<String, Color>()
        for ((id, colour) in current) if (id in existingIds) kept[id] = colour
        return encode(kept)
    }

    private fun isValidId(id: String): Boolean =
        id.isNotBlank() &&
            id == id.trim() &&
            id.none { it == ENTRY_SEPARATOR || it == KEY_VALUE_SEPARATOR || it == '#' }

    internal fun hexOf(colour: Color): String {
        val red = (colour.red * 255f).roundToInt().coerceIn(0, 255)
        val green = (colour.green * 255f).roundToInt().coerceIn(0, 255)
        val blue = (colour.blue * 255f).roundToInt().coerceIn(0, 255)
        return "#" + hexByte(red) + hexByte(green) + hexByte(blue)
    }

    private fun hexByte(value: Int): String = value.toString(16).uppercase().padStart(2, '0')

    internal fun parseOpaqueHex(hex: String): Color? {
        if (hex.length != 7 || hex[0] != '#') return null
        val digits = hex.substring(1)
        if (!digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        val value = digits.toLongOrNull(16) ?: return null
        return Color(0xFF000000L or value)
    }
}
