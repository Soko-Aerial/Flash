package com.transfer.flash.ui.chat

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.max

/**
 * T8: the shared-bounds hero transform for opening and closing the media viewer.
 *
 * The tapped thumbnail reports its root-window [Rect]; the viewer starts its page at that rect and
 * animates to the full viewport. Pure maths so the interpolation, the fallback rules and the
 * reduced-motion bypass are unit-testable without a device.
 */
public object FlashHeroTransitionMath {

    /** Whether the hero animation may run at all. */
    public fun enabled(
        reduceMotion: Boolean,
        ultraLowUi: Boolean,
        origin: Rect?,
    ): Boolean = !reduceMotion && !ultraLowUi &&
        origin != null && origin.width > 0f && origin.height > 0f

    /**
     * The page transform at [progress] (0 = thumbnail, 1 = full viewport).
     *
     * A uniform scale is used so the photo never stretches: it starts covering the thumbnail's box
     * and grows to 1, while the page centre travels from the thumbnail centre to the viewport centre.
     */
    public fun transform(
        origin: Rect,
        viewport: Size,
        progress: Float,
    ): FlashHeroTransform {
        if (viewport.width <= 0f || viewport.height <= 0f) return FlashHeroTransform.Identity
        val eased = progress.coerceIn(0f, 1f)
        val startScale = max(origin.width / viewport.width, origin.height / viewport.height)
            .coerceIn(0.01f, 1f)
        val scale = startScale + (1f - startScale) * eased
        val startX = origin.center.x - viewport.width / 2f
        val startY = origin.center.y - viewport.height / 2f
        return FlashHeroTransform(
            scale = scale,
            translationX = startX * (1f - eased),
            translationY = startY * (1f - eased),
        )
    }
}

/** The scale/translation applied to the viewer page while the hero runs. */
@Immutable
public data class FlashHeroTransform(
    public val scale: Float,
    public val translationX: Float,
    public val translationY: Float,
) {
    public companion object {
        public val Identity: FlashHeroTransform = FlashHeroTransform(1f, 0f, 0f)
    }
}

/**
 * T8: the bounded composer-to-bubble morph for a single outgoing text message.
 *
 * Deliberately narrow: only one plain text send at a time, never with media, a voice note, a reply,
 * reduced motion, minimal chrome or the ultra-low tier. The send itself never waits for geometry —
 * the overlay is cosmetic and expires on its own.
 */
public object FlashSendMorphMath {

    /** The overlay lifetime; short enough to never sit between the user and the new row. */
    public const val DURATION_MS: Int = 180

    public fun enabled(
        reduceMotion: Boolean,
        ultraLowUi: Boolean,
        minimalChrome: Boolean,
        textOnly: Boolean,
        composerBounds: Rect?,
        bubbleBounds: Rect?,
    ): Boolean = !reduceMotion && !ultraLowUi && !minimalChrome && textOnly &&
        composerBounds != null && composerBounds.width > 0f && composerBounds.height > 0f &&
        bubbleBounds != null && bubbleBounds.width > 0f && bubbleBounds.height > 0f

    /** The overlay rect at [progress] (0 = composer, 1 = destination bubble). */
    public fun overlayRect(composer: Rect, bubble: Rect, progress: Float): Rect {
        val t = progress.coerceIn(0f, 1f)
        return Rect(
            left = lerp(composer.left, bubble.left, t),
            top = lerp(composer.top, bubble.top, t),
            right = lerp(composer.right, bubble.right, t),
            bottom = lerp(composer.bottom, bubble.bottom, t),
        )
    }

    /** The overlay fades out over the last third, so it never competes with the real bubble. */
    public fun overlayAlpha(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return if (t <= 2f / 3f) 1f else ((1f - t) * 3f).coerceIn(0f, 1f)
    }

    private fun lerp(start: Float, end: Float, t: Float): Float = start + (end - start) * t
}

/**
 * One in-flight reaction glyph. [startedAtMs] is a monotonic timestamp from the caller.
 *
 * TGFIX-CHAT-09: [targetMessageId] names the message the glyph lands on, so the overlay can drop
 * the flight the moment that message's row leaves the screen ([FlashChatGeometry.hasRowFor]).
 */
@Immutable
public data class FlashReactionFlight(
    public val emoji: String,
    public val from: Offset,
    public val to: Offset,
    public val startedAtMs: Long,
    public val targetMessageId: String? = null,
)

/**
 * T8: the bounded parabolic reaction flight.
 *
 * The glyph is drawn in a viewport overlay above the list, so a flight never changes a row's height
 * or triggers a list re-layout. At most [MAX_CONCURRENT] flights exist; the oldest is dropped.
 */
public object FlashReactionFlightMath {

    /** Never more than three glyphs in the air, so a reaction burst cannot flood the frame. */
    public const val MAX_CONCURRENT: Int = 3

    /** A short arc; longer than the send morph but still under half a second. */
    public const val DURATION_MS: Int = 320

    /** The arc height as a fraction of the travel distance, capped so a long hop stays readable. */
    public fun peakOffset(from: Offset, to: Offset): Float {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val distance = kotlin.math.sqrt(dx * dx + dy * dy)
        return (distance * 0.22f).coerceIn(12f, 120f)
    }

    /** Position at [progress] (0 = picker, 1 = bubble), lifted by a parabola. */
    public fun pointAt(from: Offset, to: Offset, progress: Float, peak: Float = peakOffset(from, to)): Offset {
        val t = progress.coerceIn(0f, 1f)
        val x = from.x + (to.x - from.x) * t
        // 4t(1-t) peaks at 1 when t = 0.5.
        val y = from.y + (to.y - from.y) * t - 4f * peak * t * (1f - t)
        return Offset(x, y)
    }

    /** Drops finished flights and caps the list, keeping the newest entries. */
    public fun active(
        flights: List<FlashReactionFlight>,
        nowMs: Long,
        durationMs: Int = DURATION_MS,
    ): List<FlashReactionFlight> = flights
        .filter { nowMs - it.startedAtMs < durationMs }
        .takeLast(MAX_CONCURRENT)

    /** Appends [flight], dropping the oldest when the cap is reached. */
    public fun add(
        flights: List<FlashReactionFlight>,
        flight: FlashReactionFlight,
    ): List<FlashReactionFlight> = (flights + flight).takeLast(MAX_CONCURRENT)

    /**
     * TGFIX-CHAT-09: the flights still worth drawing - unexpired, capped, and landing on a row that
     * is still on screen. A flight without a target keeps the time-only rule.
     */
    public fun live(
        flights: List<FlashReactionFlight>,
        nowMs: Long,
        targetVisible: (String) -> Boolean,
        durationMs: Int = DURATION_MS,
    ): List<FlashReactionFlight> = active(flights, nowMs, durationMs).filter { flight ->
        val target = flight.targetMessageId
        target == null || targetVisible(target)
    }

    /**
     * The landing point for a reaction on [messageId]: the member's own tile when it is a photo in
     * an album (so the glyph lands on the photo that was reacted to), else the top of its row.
     */
    public fun landingPoint(geometry: FlashChatGeometry, messageId: String): Offset? {
        val tile = geometry.tile(messageId, 0)
        val rowBounds = geometry.rowFor(messageId)
        if (tile != null && rowBounds != null && geometry.isAlbumMember(messageId)) {
            return Offset(tile.center.x, tile.top + 10f)
        }
        return rowBounds?.let { Offset(it.center.x, it.top + 10f) }
    }
}

/**
 * TGFIX-CHAT-05 / -09: the measured geometry of one conversation's visible rows and photo tiles.
 *
 * Replaces two unbounded maps that lived for the whole screen, keyed by message id only: a
 * multi-photo message's tiles overwrote each other under one id (so the viewer opened from the last
 * tile whatever was tapped), and a reaction aimed at an album member missed because rows were keyed
 * by their first member.
 *
 * - Tiles are keyed by `(message id, tile index)` and also by the image attachment id, which is what
 *   a media-viewer page carries: `boundsForImage(item.image.id)` is the current page's thumbnail.
 * - Rows are keyed by row key, with a member-to-row index, so any member resolves to its row.
 * - A row that leaves the screen is forgotten ([forgetRow]), with its tiles.
 * - Both tables are bounded ([maxEntries], least recently written evicted first).
 *
 * One instance per conversation (`remember(conversationId)`); main-thread only. Not snapshot state:
 * writes happen every layout pass and must not trigger recomposition.
 */
public class FlashChatGeometry(private val maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    private val tiles = LinkedHashMap<String, Rect>()
    private val tilesByImage = LinkedHashMap<String, Rect>()
    private val tileKeysOfMessage = HashMap<String, MutableSet<String>>()
    private val imageIdsOfMessage = HashMap<String, MutableSet<String>>()
    private val rows = LinkedHashMap<String, Rect>()
    private val rowOfMessage = HashMap<String, String>()
    private val membersOfRow = HashMap<String, List<String>>()

    public val tileCount: Int get() = tiles.size
    public val rowCount: Int get() = rows.size

    /** Messages that still have a tile index entry; bounded by [maxEntries] like the tables. */
    public val indexedMessageCount: Int get() = tileKeysOfMessage.size

    public fun putTile(messageId: String, index: Int, imageId: String?, bounds: Rect) {
        val key = tileKey(messageId, index)
        touch(tiles, key, bounds)
        tileKeysOfMessage.getOrPut(messageId) { HashSet(2) }.add(key)
        if (!imageId.isNullOrBlank()) {
            touch(tilesByImage, imageId, bounds)
            imageIdsOfMessage.getOrPut(messageId) { HashSet(2) }.add(imageId)
        }
    }

    public fun tile(messageId: String, index: Int): Rect? = tiles[tileKey(messageId, index)]

    /** The thumbnail of a viewer page, by its image attachment id. */
    public fun boundsForImage(imageId: String): Rect? = tilesByImage[imageId]

    public fun putRow(rowKey: String, memberIds: List<String>, bounds: Rect) {
        touch(rows, rowKey, bounds)
        val previous = membersOfRow[rowKey]
        if (previous != memberIds) {
            previous?.forEach { if (rowOfMessage[it] == rowKey) rowOfMessage.remove(it) }
            membersOfRow[rowKey] = memberIds
            for (id in memberIds) rowOfMessage[id] = rowKey
        }
    }

    /** The bounds of the row holding [messageId] (as a member or as its key). */
    public fun rowFor(messageId: String): Rect? {
        val key = rowOfMessage[messageId] ?: messageId
        return rows[key]
    }

    public fun hasRowFor(messageId: String): Boolean = rowFor(messageId) != null

    public fun isAlbumMember(messageId: String): Boolean {
        val key = rowOfMessage[messageId] ?: return false
        return (membersOfRow[key]?.size ?: 0) > 1
    }

    /** A row left the screen (its item was disposed): drop it and its members' tiles. */
    public fun forgetRow(rowKey: String) {
        rows.remove(rowKey)
        val members = membersOfRow.remove(rowKey) ?: return
        for (id in members) {
            if (rowOfMessage[id] == rowKey) rowOfMessage.remove(id)
            tileKeysOfMessage.remove(id)?.forEach { tiles.remove(it) }
            imageIdsOfMessage.remove(id)?.forEach { tilesByImage.remove(it) }
        }
    }

    public fun clear() {
        tiles.clear()
        tilesByImage.clear()
        tileKeysOfMessage.clear()
        imageIdsOfMessage.clear()
        rows.clear()
        rowOfMessage.clear()
        membersOfRow.clear()
    }

    private fun touch(map: LinkedHashMap<String, Rect>, key: String, bounds: Rect) {
        // Re-insert so iteration order is "least recently written first"; evict from the front.
        if (map[key] == bounds) return
        map.remove(key)
        map[key] = bounds
        while (map.size > maxEntries) {
            val eldest = map.keys.iterator().next()
            map.remove(eldest)
            when {
                map === rows ->
                    membersOfRow.remove(eldest)?.forEach { if (rowOfMessage[it] == eldest) rowOfMessage.remove(it) }
                map === tiles -> {
                    val messageId = eldest.substringBeforeLast('#')
                    val keys = tileKeysOfMessage[messageId]
                    keys?.remove(eldest)
                    if (keys != null && keys.isEmpty()) tileKeysOfMessage.remove(messageId)
                }
                else -> {
                    // The image index: drop the evicted image id from whichever message listed it.
                    val owner = imageIdsOfMessage.entries.firstOrNull { eldest in it.value }
                    if (owner != null) {
                        owner.value.remove(eldest)
                        if (owner.value.isEmpty()) imageIdsOfMessage.remove(owner.key)
                    }
                }
            }
        }
    }

    private fun tileKey(messageId: String, index: Int): String = messageId + "#" + index

    public companion object {
        /** Far above one screen of rows and tiles, small enough to never matter for memory. */
        public const val DEFAULT_MAX_ENTRIES: Int = 192
    }
}
