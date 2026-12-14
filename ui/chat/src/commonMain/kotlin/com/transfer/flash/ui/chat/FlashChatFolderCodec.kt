package com.transfer.flash.ui.chat

/**
 * Task 7c: the stored form of the chat folders — one line per folder, records separated by `;`.
 *
 * ```
 * f1|Work|custom|1|conv-a,conv-b;f2|Quiet|custom|1|;f3|Later|custom|0|conv-c
 * ```
 *
 * Field order is `id | name | kind | showInTabBar | includeIds [| icon:FlashFolderIcon]`:
 * - `kind` is one of `all`, `unread`, `direct`, `groups`, `custom` (the [FlashChatFolderKind] name in
 *   lower case). An unknown token drops that folder and keeps the rest.
 * - `showInTabBar` is `1` or `0`. Any other value drops that folder.
 * - `includeIds` is a comma-separated list, empty for a folder with no chats yet.
 *
 * A tiny explicit escape (percent, pipe, semicolon and comma) keeps conversation ids readable —
 * ids are opaque strings and may legitimately contain any of the separators. A `%` sequence this
 * codec did not produce is **not** decoded; the folder is dropped instead of guessing.
 *
 * This is not a preference schema. The hosts persist exactly this one string (Android DataStore,
 * desktop properties file) and this object owns the format, so a bad file can only ever cost the
 * folders, never a launch: [decode] is total and never throws.
 */
public object FlashChatFolderCodec {

    /** A whole stored value larger than this many characters is treated as garbage (a local
     *  preference, not a trust boundary; it is compared as characters, not UTF-8 bytes).
     *
     *  F7: raised from 8 KiB, which twenty folders of two hundred chats could silently exceed —
     *  [encode] stopped early and dropped whole folders with no feedback. [encodeOrNull] is the
     *  saving path so a too-large document is refused instead of truncated.
     */
    public const val MAX_BYTES: Int = 65_536

    private const val RECORD_SEPARATOR: Char = ';'
    private const val FIELD_SEPARATOR: Char = '|'
    private const val ID_SEPARATOR: Char = ','

    private const val ESCAPE: Char = '%'
    private const val ESCAPED_ESCAPE: String = "%25"
    private const val ESCAPED_FIELD: String = "%7C"
    private const val ESCAPED_RECORD: String = "%3B"
    private const val ESCAPED_ID: String = "%2C"

    private const val TAB_BAR_ON: String = "1"
    private const val TAB_BAR_OFF: String = "0"

    /**
     * The stored form of [folders], in list order.
     *
     * Folders that could not be read back are skipped rather than written: an invalid name, a blank
     * id, a repeated id, or an id that collides with a built-in tab. A value that would exceed
     * [MAX_BYTES] stops early, so this never writes something [decode] would reject as oversized.
     */
    public fun encode(folders: List<FlashChatFolder>): String {
        if (folders.isEmpty()) return ""
        val out = StringBuilder()
        val seen = HashSet<String>()
        var written = 0
        for (folder in folders) {
            if (written >= FlashChatFolderMath.MAX_FOLDERS) break
            if (!isEncodable(folder)) continue
            if (!seen.add(folder.id)) continue
            val record = encodeRecord(folder)
            if (out.length + record.length + 1 > MAX_BYTES) break
            if (out.isNotEmpty()) out.append(RECORD_SEPARATOR)
            out.append(record)
            written++
        }
        return out.toString()
    }

    /**
     * The stored form of [folders], or null when the whole document would exceed [MAX_BYTES].
     *
     * This is the saving path: a host must never persist a silently truncated list, because the
     * folders that were dropped look like they were deleted. [encode] keeps its total behaviour for
     * callers that only need a bounded string (tests, previews).
     */
    public fun encodeOrNull(folders: List<FlashChatFolder>): String? {
        if (folders.isEmpty()) return ""
        val out = StringBuilder()
        val seen = HashSet<String>()
        var written = 0
        for (folder in folders) {
            if (written >= FlashChatFolderMath.MAX_FOLDERS) break
            if (!isEncodable(folder)) continue
            if (!seen.add(folder.id)) continue
            val record = encodeRecord(folder)
            if (out.length + record.length + 1 > MAX_BYTES) return null
            if (out.isNotEmpty()) out.append(RECORD_SEPARATOR)
            out.append(record)
            written++
        }
        return out.toString()
    }

    /**
     * Total: garbage, a truncated tail, a bad name or a duplicate id is dropped, never thrown.
     * An empty, blank or oversized value reads as "no folders".
     */
    public fun decode(raw: String): List<FlashChatFolder> {
        if (raw.isBlank() || raw.length > MAX_BYTES) return emptyList()
        val result = ArrayList<FlashChatFolder>()
        val seen = HashSet<String>()
        for (record in raw.split(RECORD_SEPARATOR)) {
            if (result.size >= FlashChatFolderMath.MAX_FOLDERS) break
            if (record.isEmpty()) continue
            val folder = decodeRecord(record) ?: continue
            if (!seen.add(folder.id)) continue
            result += folder
        }
        return result
    }

    private fun isEncodable(folder: FlashChatFolder): Boolean =
        folder.id.isNotBlank() &&
            folder.id == folder.id.trim() &&
            folder.id !in FlashChatFolderMath.builtInIds &&
            FlashChatFolderMath.isValidName(folder.name)

    private fun encodeRecord(folder: FlashChatFolder): String = buildString {
        append(escape(folder.id))
        append(FIELD_SEPARATOR)
        append(escape(folder.name))
        append(FIELD_SEPARATOR)
        append(kindToken(folder.kind))
        append(FIELD_SEPARATOR)
        append(if (folder.showInTabBar) TAB_BAR_ON else TAB_BAR_OFF)
        append(FIELD_SEPARATOR)
        var first = true
        for (id in folder.includeIds) {
            if (id.isEmpty()) continue
            if (!first) append(ID_SEPARATOR)
            append(escape(id))
            first = false
        }
        folder.icon?.let { append(FIELD_SEPARATOR).append("icon:").append(it.name) }
    }

    private fun decodeRecord(record: String): FlashChatFolder? {
        val fields = record.split(FIELD_SEPARATOR)
        if (fields.size !in 5..6) return null
        val icon = fields.getOrNull(5)?.let { token ->
            if (!token.startsWith("icon:")) return null
            // A newer app may know another glyph. Keep membership on downgrade.
            FlashFolderIcon.entries.firstOrNull { it.name == token.substringAfter(':') }
        }
        val id = unescape(fields[0]) ?: return null
        val name = unescape(fields[1]) ?: return null
        val kind = kindFromToken(fields[2]) ?: return null
        val showInTabBar = when (fields[3]) {
            TAB_BAR_ON -> true
            TAB_BAR_OFF -> false
            else -> return null
        }
        if (id.isBlank() || id != id.trim()) return null
        if (id in FlashChatFolderMath.builtInIds) return null
        if (!FlashChatFolderMath.isValidName(name)) return null
        val includeIds = decodeIds(fields[4]) ?: return null
        return FlashChatFolder(
            id = id,
            name = name,
            kind = kind,
            includeIds = includeIds,
            showInTabBar = showInTabBar,
            icon = icon,
        )
    }

    private fun decodeIds(field: String): Set<String>? {
        if (field.isEmpty()) return emptySet()
        val ids = LinkedHashSet<String>()
        for (piece in field.split(ID_SEPARATOR)) {
            if (piece.isEmpty()) continue
            val id = unescape(piece) ?: return null
            if (id.isEmpty()) return null
            ids += id
        }
        return ids
    }

    private fun kindToken(kind: FlashChatFolderKind): String = when (kind) {
        FlashChatFolderKind.All -> "all"
        FlashChatFolderKind.Unread -> "unread"
        FlashChatFolderKind.Direct -> "direct"
        FlashChatFolderKind.Groups -> "groups"
        FlashChatFolderKind.Custom -> "custom"
    }

    private fun kindFromToken(token: String): FlashChatFolderKind? = when (token) {
        "all" -> FlashChatFolderKind.All
        "unread" -> FlashChatFolderKind.Unread
        "direct" -> FlashChatFolderKind.Direct
        "groups" -> FlashChatFolderKind.Groups
        "custom" -> FlashChatFolderKind.Custom
        else -> null
    }

    private fun escape(value: String): String {
        var needsEscape = false
        for (ch in value) {
            if (ch == ESCAPE || ch == FIELD_SEPARATOR || ch == RECORD_SEPARATOR || ch == ID_SEPARATOR) {
                needsEscape = true
                break
            }
        }
        if (!needsEscape) return value
        val out = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                ESCAPE -> out.append(ESCAPED_ESCAPE)
                FIELD_SEPARATOR -> out.append(ESCAPED_FIELD)
                RECORD_SEPARATOR -> out.append(ESCAPED_RECORD)
                ID_SEPARATOR -> out.append(ESCAPED_ID)
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    /** Null when the value is not a sequence [escape] produced. */
    private fun unescape(value: String): String? {
        if (value.indexOf(ESCAPE) < 0) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch != ESCAPE) {
                out.append(ch)
                index++
                continue
            }
            if (index + 2 >= value.length) return null
            val hex = value.substring(index + 1, index + 3)
            if (hex[0] == '+' || hex[0] == '-') return null
            val code = hex.toIntOrNull(16) ?: return null
            val decoded = when (code) {
                0x25 -> ESCAPE
                0x7C -> FIELD_SEPARATOR
                0x3B -> RECORD_SEPARATOR
                0x2C -> ID_SEPARATOR
                else -> return null
            }
            out.append(decoded)
            index += 3
        }
        return out.toString()
    }
}
