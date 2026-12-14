package com.transfer.flash.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.messaging.FlashChatRepository
import com.transfer.flash.core.messaging.protocol.FlashLookCodec
import com.transfer.flash.core.messaging.protocol.MessageWireFrame
import com.transfer.flash.ui.settings.FlashSettingsTextButton
import com.transfer.flash.ui.theme.*

/** Bind actions to this peer, never the next conversation opened while a save is in flight. */
class FlashLookControls(
    val peer: String,
    val repository: FlashChatRepository,
    inbox: String,
    val answer: (String, Boolean) -> Unit,
) {
    internal val offer = FlashLookInbox.read(inbox, peer)
}

internal data class LookOffer(val frame: MessageWireFrame.Look, val answer: Char) {
    val choice = FlashChatWallpaper.entries.firstOrNull { it.storageKey == frame.preset }?.let {
        FlashWallpaperChoice(it, frame.custom?.let { hex -> "#$hex" } ?: FlashChatWallpaper.DefaultCustomColour)
    }
    val accent = frame.accent?.let { FlashChatAccentCodec.parseOpaqueHex("#$it") }
}

/** Latest ordered offer per chat. Answer status never crosses the wire. */
object FlashLookInbox {
    private const val MAX_CHATS = 200
    private fun valid(peer: String) = peer.length in 1..256 && peer == peer.trim() &&
        peer.none { it == ';' || it == '=' || it == '#' || it.isISOControl() }

    private fun decode(raw: String): Map<String, LookOffer> {
        if (raw.isEmpty() || raw.length > MAX_CHATS * 400) return emptyMap()
        val rows = linkedMapOf<String, LookOffer>()
        for (row in raw.split(';', limit = MAX_CHATS + 1)) {
            val peer = row.substringBefore('=')
            val value = row.substringAfter('=', "")
            if (!valid(peer) || value.length < 3 || value[1] != ':' || value[0] !in "PAKF") continue
            val frame = FlashLookCodec.decode(value.substring(2)) ?: continue
            rows[peer] = LookOffer(frame, value[0])
        }
        return rows
    }

    private fun encode(rows: Map<String, LookOffer>) =
        rows.entries.toList().takeLast(MAX_CHATS).joinToString(";") { (peer, row) ->
            "$peer=${row.answer}:${FlashLookCodec.encode(row.frame)}"
        }

    internal fun read(raw: String, peer: String) = decode(raw)[peer]

    /** Idempotent across re-delivery, even when a receipt for an answered offer is lost. */
    fun receive(raw: String, peer: String, frame: MessageWireFrame.Look): String {
        if (!valid(peer) || FlashLookCodec.encode(frame) == null) return raw
        val rows = decode(raw).toMutableMap()
        if (frame.id <= rows[peer]?.frame?.id.orEmpty()) return raw
        rows.remove(peer)
        rows[peer] = LookOffer(frame, 'P')
        return encode(rows)
    }

    /** Remove deleted conversations, including answered offers. */
    fun without(raw: String, deleted: Set<String>): String = encode(decode(raw) - deleted)

    /** Compare and commit in the host's settings transaction, including both per-chat documents. */
    fun answer(
        raw: String, walls: String, accents: String, peer: String, id: String, apply: Boolean,
    ): Triple<String, String, String> {
        val rows = decode(raw).toMutableMap()
        val row = rows[peer]
        if (row == null || row.frame.id != id || row.answer !in "PF" || (apply && row.choice == null)) {
            return Triple(raw, walls, accents)
        }
        val nextWalls = if (apply) FlashChatWallpaperCodec.with(walls, peer, row.choice) else walls
        val nextAccents = if (apply) FlashChatAccentCodec.with(accents, peer, row.accent) else accents
        // A direct suggestion must never evict a different chat, even at the byte budget.
        if (apply && (FlashChatWallpaperCodec.decode(walls) - peer != FlashChatWallpaperCodec.decode(nextWalls) - peer ||
                FlashChatAccentCodec.decode(accents) - peer != FlashChatAccentCodec.decode(nextAccents) - peer)
        ) {
            rows[peer] = row.copy(answer = 'F')
            return Triple(encode(rows), walls, accents)
        }
        rows[peer] = row.copy(answer = if (apply) 'A' else 'K')
        return Triple(encode(rows), nextWalls, nextAccents)
    }

    internal fun shareable(choice: FlashWallpaperChoice): Boolean =
        choice.preset != FlashChatWallpaper.Custom || FlashChatAccentCodec.parseOpaqueHex(choice.custom) != null

    internal fun send(controls: FlashLookControls, choice: FlashWallpaperChoice, accent: Color?) {
        if (!shareable(choice)) return
        controls.repository.suggestLook(
            controls.peer, choice.preset.storageKey,
            if (choice.preset == FlashChatWallpaper.Custom) choice.custom.drop(1).uppercase() else null,
            accent?.let { FlashChatAccentCodec.hexOf(it).drop(1).uppercase() },
        )
    }
}

@Composable
internal fun FlashLookServiceRow(controls: FlashLookControls) {
    val row = controls.offer ?: return
    val colors = FlashTheme.colors
    val label = when {
        row.answer == 'A' -> "Chat look applied"
        row.answer == 'F' -> "No room for this look. Remove a chat wallpaper or accent and try again."
        row.answer == 'K' -> "Kept your chat look"
        row.choice == null -> "This suggested look can’t be shown in this version."
        else -> "Suggested look · " + (row.frame.custom?.let { "#$it" } ?: chatWallpaperLabel(row.choice.preset)) +
            (row.frame.accent?.let { " · Accent #$it" } ?: "")
    }
    FlowRow(
        Modifier.fillMaxWidth().background(colors.backgroundSurface, FlashShapes.chip)
            .padding(horizontal = FlashSpacing.space12, vertical = FlashSpacing.space4),
        horizontalArrangement = Arrangement.spacedBy(FlashSpacing.space12),
    ) {
        FlashText(label, Modifier.padding(vertical = FlashSpacing.space12), color = colors.textPrimary)
        if (row.answer in "PF") {
            if (row.choice != null) FlashSettingsTextButton("Apply", colors.textLink, { controls.answer(row.frame.id, true) })
            FlashSettingsTextButton("Keep mine", colors.textLink, { controls.answer(row.frame.id, false) })
        }
    }
}
