package com.transfer.flash.ui.chat

import com.transfer.flash.core.common.model.FlashChatWallpaper

/** A local choice. Custom holds an opaque RGB value. */
public data class FlashWallpaperChoice(
    val preset: FlashChatWallpaper = FlashChatWallpaper.Default,
    val custom: String = FlashChatWallpaper.DefaultCustomColour,
)

/** Oldest first, last valid write wins. No UI, file or Room access. */
public object FlashChatWallpaperCodec {
    private const val LIMIT = 200
    private const val ID_LENGTH = 256
    private const val MAX_LENGTH = LIMIT * (ID_LENGTH + 256)
    private val rgb = Regex("#[0-9a-fA-F]{6}")

    private fun valid(id: String) = id.length in 1..ID_LENGTH && id == id.trim() &&
        id.none { it == ';' || it == '=' || it.isISOControl() }

    private fun parse(token: String): FlashWallpaperChoice? {
        FlashPhoto.parse(token)?.let { return it.choice() }
        if (rgb.matches(token)) return FlashWallpaperChoice(FlashChatWallpaper.Custom, token.uppercase())
        val preset = FlashChatWallpaper.entries.firstOrNull {
            it != FlashChatWallpaper.Custom && it.storageKey == token
        } ?: return null
        return FlashWallpaperChoice(preset)
    }

    /** Discard broken entries without losing unrelated choices. */
    public fun decode(raw: String): Map<String, FlashWallpaperChoice> {
        if (raw.length > MAX_LENGTH) return emptyMap()
        val choices = linkedMapOf<String, FlashWallpaperChoice>()
        for (entry in raw.splitToSequence(';')) {
            val id = entry.substringBefore('=')
            if (!valid(id)) continue
            val value = parse(entry.substringAfter('=', "")) ?: continue
            choices.remove(id)
            choices[id] = value
            if (choices.size > LIMIT) choices.remove(choices.keys.first())
        }
        return choices
    }

    /** Limit even hand-built maps, dropping the oldest valid entry first. */
    public fun encode(choices: Map<String, FlashWallpaperChoice>): String =
        choices.mapNotNull { (id, choice) ->
            val token = when {
                choice.preset != FlashChatWallpaper.Custom -> choice.preset.storageKey
                rgb.matches(choice.custom) -> choice.custom.uppercase()
                else -> FlashPhoto.parse(choice.custom)?.token() ?: return@mapNotNull null
            }
            if (!valid(id)) null
            else "$id=$token"
        }.takeLast(LIMIT).joinToString(";")

    /** A null choice restores inheritance. */
    public fun with(raw: String, id: String, choice: FlashWallpaperChoice?): String {
        if (!valid(id)) return raw
        val choices = decode(raw).toMutableMap()
        choices.remove(id)
        if (choice != null) choices[id] = choice
        return encode(choices)
    }

    /** Prune a deletion without needing a snapshot of the other chats. */
    public fun without(raw: String, deleted: Set<String>): String =
        encode(decode(raw).filterKeys { it !in deleted })

    /** Remove deleted chats while preserving write order. */
    public fun retainOnly(raw: String, ids: Set<String>): String = encode(decode(raw).filterKeys { it in ids })

    /** Resolve the visible ground independently of the scope currently being edited. */
    public fun resolve(local: FlashWallpaperChoice?, global: FlashWallpaperChoice?): FlashWallpaperChoice =
        local ?: global ?: FlashWallpaperChoice()
}
