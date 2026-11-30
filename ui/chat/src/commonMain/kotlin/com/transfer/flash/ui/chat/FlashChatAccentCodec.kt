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

    /** A whole stored value larger than this is treated as garbage (200 ids cannot reach it). */
    public const val MAX_BYTES: Int = 8192

    private const val ENTRY_SEPARATOR: Char = ';'
    private const val KEY_VALUE_SEPARATOR: Char = '='

    /** `"id=#RRGGBB;..."`, sorted by id so the same map always produces the same string. */
    public fun encode(accents: Map<String, Color>): String {
        if (accents.isEmpty()) return ""
        val out = StringBuilder()
        var written = 0
        for ((id, colour) in accents.entries.sortedBy { it.key }) {
            if (written >= MAX_ENTRIES) break
            if (!isValidId(id)) continue
            val hex = hexOf(colour)
            if (out.length + id.length + hex.length + 2 > MAX_BYTES) break
            if (out.isNotEmpty()) out.append(ENTRY_SEPARATOR)
            out.append(id).append(KEY_VALUE_SEPARATOR).append(hex)
            written++
        }
        return out.toString()
    }

    /** Total: garbage, a truncated tail, a bad id or a bad colour is dropped, never thrown. */
    public fun decode(raw: String): Map<String, Color> {
        if (raw.isBlank() || raw.length > MAX_BYTES) return emptyMap()
        val result = LinkedHashMap<String, Color>()
        for (entry in raw.split(ENTRY_SEPARATOR)) {
            if (result.size >= MAX_ENTRIES) break
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) continue
            val separator = trimmed.indexOf(KEY_VALUE_SEPARATOR)
            if (separator <= 0 || separator == trimmed.lastIndex) continue
            val id = trimmed.substring(0, separator).trim()
            val hex = trimmed.substring(separator + 1).trim()
            if (!isValidId(id)) continue
            val colour = parseOpaqueHex(hex) ?: continue
            result[id] = colour
        }
        return result
    }

    /** The accent for [conversationId], or null when that conversation has none. */
    public fun get(raw: String, conversationId: String): Color? {
        if (!isValidId(conversationId)) return null
        return decode(raw)[conversationId]
    }

    /** A new stored value with [conversationId] set to [accent]; a null [accent] removes it. */
    public fun with(raw: String, conversationId: String, accent: Color?): String {
        if (!isValidId(conversationId)) return raw
        val current = decode(raw).toMutableMap()
        if (accent == null) {
            if (current.remove(conversationId) == null) return raw
        } else {
            current[conversationId] = accent.copy(alpha = 1f)
            // `encode` sorts and truncates at the cap, so a new id that sorts last used to be the
            // one dropped while an older entry survived. Evict an older key instead: the selection
            // the user just made must always be the one that persists.
            if (current.size > MAX_ENTRIES) {
                val evictable = current.keys.filter { it != conversationId }.sorted()
                for (id in evictable) {
                    if (current.size <= MAX_ENTRIES) break
                    current.remove(id)
                }
            }
        }
        return encode(current)
    }

    private fun isValidId(id: String): Boolean =
        id.isNotBlank() &&
            id == id.trim() &&
            id.none { it == ENTRY_SEPARATOR || it == KEY_VALUE_SEPARATOR || it == '#' }

    private fun hexOf(colour: Color): String {
        val red = (colour.red * 255f).roundToInt().coerceIn(0, 255)
        val green = (colour.green * 255f).roundToInt().coerceIn(0, 255)
        val blue = (colour.blue * 255f).roundToInt().coerceIn(0, 255)
        return "#" + hexByte(red) + hexByte(green) + hexByte(blue)
    }

    private fun hexByte(value: Int): String = value.toString(16).uppercase().padStart(2, '0')

    private fun parseOpaqueHex(hex: String): Color? {
        if (hex.length != 7 || hex[0] != '#') return null
        val digits = hex.substring(1)
        if (!digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        val value = digits.toLongOrNull(16) ?: return null
        return Color(0xFF000000L or value)
    }
}
