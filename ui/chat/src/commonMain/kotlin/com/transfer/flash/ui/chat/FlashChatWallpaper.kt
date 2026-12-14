package com.transfer.flash.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashTheme

/**
 * ADR-355 / Task 7d: the pattern geometry a preset may draw over its ground or gradient.
 *
 * The pattern is presentation only; it is independent of which ground paints it, so a future
 * preset reuses one of these drawings instead of copying `drawPoints`/`drawLine` maths.
 */
public enum class FlashChatWallpaperPattern {
    None,
    Dots,
    Hatch,
    Grid,
    Rings,
}

/**
 * ADR-355: the chat wallpaper, drawn from the same presets as the approved mock
 * (`design/chat-web`) plus two gradient washes (Task 7d). The wallpaper is a field BEHIND the
 * bubbles: message text, timestamps and day chips always sit on an opaque surface, so a preset can
 * never cost contrast.
 *
 * Patterns are geometry, not bitmaps: one `drawPoints` call for the dot grid, `drawLine` for the
 * hatch and the paper grid, and four stroked circles for the pulse. Under
 * [FlashTheme.ultraLowUi] every preset falls back to its flat ground (or its first gradient stop);
 * `minimalChrome` does NOT flatten the wallpaper — it only simplifies bubble chrome.
 *
 * [lightStops]/[darkStops] are the whole story for the field: one stop means a flat ground, four
 * means a diagonal gradient. [lightGround]/[darkGround] stay because they name the single colour a
 * flat preset paints and remain the first stop of a gradient, so a caller that only needs one
 * colour (a Scaffold, the overscroll glow) never has to know about brushes.
 */
public data class FlashChatWallpaperPreset(
    val wallpaper: FlashChatWallpaper,
    val label: String,
    val note: String,
    val lightGround: Color,
    val darkGround: Color,
    val lightStops: List<Color> = listOf(lightGround),
    val darkStops: List<Color> = listOf(darkGround),
    val pattern: FlashChatWallpaperPattern = FlashChatWallpaperPattern.None,
)

/** Ordered as in the approved sheet: the shipped flat surface first. */
public val FlashChatWallpaperPresets: List<FlashChatWallpaperPreset> = listOf(
    FlashChatWallpaperPreset(
        FlashChatWallpaper.Graphite,
        "Graphite",
        "Flat. The shipped surface.",
        Color(0xFFEBEDF2),
        Color(0xFF101218),
    ),
    FlashChatWallpaperPreset(
        FlashChatWallpaper.Signal,
        "Signal",
        "The device mesh, as a dot grid.",
        Color(0xFFEDF0F4),
        Color(0xFF0D1014),
        pattern = FlashChatWallpaperPattern.Dots,
    ),
    FlashChatWallpaperPreset(
        FlashChatWallpaper.Blueprint,
        "Blueprint",
        "Surveyor’s hatching.",
        Color(0xFFE6EEEF),
        Color(0xFF0A211F),
        pattern = FlashChatWallpaperPattern.Hatch,
    ),
    FlashChatWallpaperPreset(
        FlashChatWallpaper.Draft,
        "Draft",
        "Graph paper for long reads.",
        Color(0xFFF2EEE6),
        Color(0xFF171310),
        pattern = FlashChatWallpaperPattern.Grid,
    ),
    FlashChatWallpaperPreset(
        FlashChatWallpaper.Pulse,
        "Pulse",
        "Rings from the corner.",
        Color(0xFFE6F7F4),
        Color(0xFF07211F),
        pattern = FlashChatWallpaperPattern.Rings,
    ),
    // Task 7d: two four-stop washes. Deliberately quiet — the gradient carries a few percent of
    // luminance across the viewport, never a saturated field, and every bubble still keeps its own
    // opaque surface, so text contrast does not depend on them.
    FlashChatWallpaperPreset(
        FlashChatWallpaper.Aurora,
        "Aurora",
        "A cool wash. Teal into indigo.",
        Color(0xFFDFF1EC),
        Color(0xFF0B1B24),
        lightStops = listOf(
            Color(0xFFDFF1EC),
            Color(0xFFE0ECF4),
            Color(0xFFE6E6F5),
            Color(0xFFEEE8F6),
        ),
        darkStops = listOf(
            Color(0xFF0B1B24),
            Color(0xFF0D1B2B),
            Color(0xFF111A30),
            Color(0xFF17162D),
        ),
        pattern = FlashChatWallpaperPattern.None,
    ),
    FlashChatWallpaperPreset(
        FlashChatWallpaper.Ember,
        "Ember",
        "A warm wash. Sand into clay.",
        Color(0xFFF7EEE0),
        Color(0xFF1C1410),
        lightStops = listOf(
            Color(0xFFF7EEE0),
            Color(0xFFF5E8DA),
            Color(0xFFF2E3D6),
            Color(0xFFEFDCD3),
        ),
        darkStops = listOf(
            Color(0xFF1C1410),
            Color(0xFF201510),
            Color(0xFF241711),
            Color(0xFF281912),
        ),
        pattern = FlashChatWallpaperPattern.Hatch,
    ),
)

/** One named flat colour for "Yours", exactly the mock's six. All are light by design; the same
 * ground is used in dark mode because the choice is the user's, and every bubble keeps its own
 * surface so contrast never depends on it. */
public data class FlashChatWallpaperColour(val hex: String, val name: String)

public val FlashChatWallpaperColours: List<FlashChatWallpaperColour> = listOf(
    FlashChatWallpaperColour("#E7E9EC", "Stone"),
    FlashChatWallpaperColour("#E4EDE3", "Sage"),
    FlashChatWallpaperColour("#F2E8D8", "Sand"),
    FlashChatWallpaperColour("#F0E1DC", "Clay"),
    FlashChatWallpaperColour("#DFF1EC", "Mint"),
    FlashChatWallpaperColour("#DEE9F2", "Sky"),
)

/** `#RRGGBB` / `#AARRGGBB`; null for anything a stored file might contain that we cannot draw. */
public fun parseFlashWallpaperColour(hex: String?): Color? {
    val raw = hex?.trim()?.removePrefix("#") ?: return null
    if (raw.length != 6 && raw.length != 8) return null
    val value = raw.toLongOrNull(16) ?: return null
    return if (raw.length == 6) Color(0xFF000000L or value) else Color(value)
}

/** The name shown in the sheet's applied line. */
public fun chatWallpaperLabel(wallpaper: FlashChatWallpaper): String =
    if (wallpaper == FlashChatWallpaper.Custom) "Your colour" else presetFor(wallpaper).label

public fun presetFor(wallpaper: FlashChatWallpaper): FlashChatWallpaperPreset =
    FlashChatWallpaperPresets.firstOrNull { it.wallpaper == wallpaper }
        ?: FlashChatWallpaperPresets.first()

/**
 * Task 7d: the colours the wallpaper's field is painted from, in order.
 *
 * One stop means a flat ground; two or more mean a diagonal gradient drawn from the top-left to the
 * bottom-right of whatever the modifier is attached to (the message list, so the wash is
 * viewport-anchored and does not scroll with the bubbles). [FlashChatWallpaper.Custom] is always a
 * single flat colour: the user picked a colour, not a gradient.
 */
public fun chatWallpaperStops(
    wallpaper: FlashChatWallpaper,
    dark: Boolean,
    custom: String = FlashChatWallpaper.DefaultCustomColour,
): List<Color> {
    if (wallpaper == FlashChatWallpaper.Custom) {
        FlashPhoto.parse(custom)?.let { photo ->
            val average = requireNotNull(parseFlashWallpaperColour(photo.average))
            return listOf(if (dark) lerp(average, Color.Black, photo.dim / 100f) else average)
        }
        val base = parseFlashWallpaperColour(custom)
            ?: parseFlashWallpaperColour(FlashChatWallpaper.DefaultCustomColour)!!
        // The palette is deliberately light (bubbles are opaque and keep their own depth). In dark
        // mode the same colour is carried down towards the surface instead of turning the whole
        // thread into a bright field under light text: the hue survives, the contrast does too.
        return listOf(if (dark) lerp(base, Color(0xFF101218), 0.82f) else base)
    }
    val preset = presetFor(wallpaper)
    return if (dark) preset.darkStops else preset.lightStops
}

/** The ground for the current theme: the first stop, flat or gradient. */
public fun chatWallpaperGround(
    wallpaper: FlashChatWallpaper,
    dark: Boolean,
    custom: String = FlashChatWallpaper.DefaultCustomColour,
): Color = chatWallpaperStops(wallpaper, dark, custom).first()

/** Task 7d: the geometry over the field. `Custom` never draws a pattern. */
public fun wallpaperPatternFor(wallpaper: FlashChatWallpaper): FlashChatWallpaperPattern =
    if (wallpaper == FlashChatWallpaper.Custom) FlashChatWallpaperPattern.None
    else presetFor(wallpaper).pattern

@Composable
public fun flashChatWallpaperGround(
    wallpaper: FlashChatWallpaper,
    custom: String = FlashChatWallpaper.DefaultCustomColour,
): Color = chatWallpaperGround(wallpaper, FlashTheme.isDark, custom)

/**
 * Paints the chosen ground and its pattern. Apply to the conversation surface only; it does not
 * draw bubbles or text.
 */
@Composable
public fun Modifier.flashChatWallpaper(
    wallpaper: FlashChatWallpaper,
    custom: String = FlashChatWallpaper.DefaultCustomColour,
    image: androidx.compose.ui.graphics.ImageBitmap? = null,
): Modifier {
    val colors = FlashTheme.colors
    val dark = FlashTheme.isDark
    val flat = FlashTheme.ultraLowUi
    if (image != null && !flat) {
        val photo = remember(custom) { FlashPhoto.parse(custom) }
        if (photo != null) return this.then(remember(image, photo, dark) {
            Modifier.drawWithCache {
                val target = androidx.compose.ui.unit.IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
                val (offset, crop) = FlashPhotoMath.crop(
                    androidx.compose.ui.unit.IntSize(image.width, image.height), target, photo.x, photo.y,
                )
                val scrim = Color.Black.copy(alpha = photo.dim / 100f)
                onDrawBehind {
                    drawImage(image, srcOffset = offset, srcSize = crop, dstSize = target)
                    if (dark && photo.dim > 0) drawRect(scrim)
                }
            }
        })
    }
    val draw = remember(wallpaper, colors, dark, flat, custom) {
        // `drawWithCache`, not `drawBehind`: the gradient Brush and the dot grid are rebuilt only
        // when the viewport size or the theme changes, not on every scroll frame.
        Modifier.drawWithCache {
            val stops = chatWallpaperStops(wallpaper, dark, custom)
            val brush = if (!flat && stops.size >= 2) {
                Brush.linearGradient(
                    colors = stops,
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                )
            } else {
                null
            }
            val pattern = wallpaperPatternFor(wallpaper)
            val dots = if (pattern == FlashChatWallpaperPattern.Dots) {
                val pitch = 22.dp.toPx()
                val points = ArrayList<Offset>()
                var y = pitch
                while (y < size.height) {
                    var x = pitch
                    while (x < size.width) {
                        points += Offset(x, y)
                        x += pitch
                    }
                    y += pitch
                }
                points
            } else {
                emptyList()
            }
            val dotColor = colors.textPrimary.copy(alpha = if (dark) 0.055f else 0.07f)
            val dotWidth = 2.2.dp.toPx()
            onDrawBehind {
                if (brush != null) drawRect(brush) else drawRect(stops.first())
                if (pattern == FlashChatWallpaperPattern.Dots) {
                    drawPoints(
                        points = dots,
                        pointMode = PointMode.Points,
                        color = dotColor,
                        strokeWidth = dotWidth,
                        cap = StrokeCap.Round,
                    )
                } else {
                    drawChatWallpaperPattern(wallpaper, colors, dark)
                }
            }
        }
    }
    // `this.then(...)`: a Modifier extension that returns a fresh Modifier instead of chaining the
    // receiver silently drops every earlier size/clip in the chain — that is what made the preset
    // swatches measure 0dp and the appearance sheet's preview lose its 132dp height.
    return this.then(draw)
}

internal fun DrawScope.drawChatWallpaper(
    wallpaper: FlashChatWallpaper,
    colors: FlashColors,
    dark: Boolean,
    flat: Boolean = false,
    custom: String = FlashChatWallpaper.DefaultCustomColour,
) {
    val stops = chatWallpaperStops(wallpaper, dark, custom)
    if (flat) {
        // `ultraLowUi` keeps the calmest field this preset can be: its first stop, no gradient.
        drawRect(stops.first())
        return
    }
    if (stops.size >= 2) {
        drawRect(
            brush = Brush.linearGradient(
                colors = stops,
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
    } else {
        drawRect(stops.first())
    }
    drawChatWallpaperPattern(wallpaper, colors, dark)
}

/** The pattern layer alone, so the cached modifier can reuse a prebuilt Brush and dot grid. */
internal fun DrawScope.drawChatWallpaperPattern(
    wallpaper: FlashChatWallpaper,
    colors: FlashColors,
    dark: Boolean,
) {
    val ink = colors.textPrimary
    when (wallpaperPatternFor(wallpaper)) {
        FlashChatWallpaperPattern.None -> Unit

        FlashChatWallpaperPattern.Dots -> {
            val pitch = 22.dp.toPx()
            val dot = 2.2.dp.toPx()
            val points = ArrayList<Offset>()
            var y = pitch
            while (y < size.height) {
                var x = pitch
                while (x < size.width) {
                    points += Offset(x, y)
                    x += pitch
                }
                y += pitch
            }
            drawPoints(
                points = points,
                pointMode = PointMode.Points,
                color = ink.copy(alpha = if (dark) 0.055f else 0.07f),
                strokeWidth = dot,
                cap = StrokeCap.Round,
            )
        }

        FlashChatWallpaperPattern.Hatch -> {
            val pitch = 28.dp.toPx()
            val hairline = 1.dp.toPx()
            val long = ink.copy(alpha = if (dark) 0.13f else 0.09f)
            val short = ink.copy(alpha = if (dark) 0.07f else 0.05f)
            var x = -size.height
            while (x < size.width) {
                drawLine(long, Offset(x, 0f), Offset(x + size.height, size.height), hairline)
                drawLine(short, Offset(x, size.height), Offset(x + size.height, 0f), hairline)
                x += pitch
            }
        }

        FlashChatWallpaperPattern.Grid -> {
            val fine = 24.dp.toPx()
            val coarse = 96.dp.toPx()
            val hairline = 1.dp.toPx()
            val inkFine = ink.copy(alpha = if (dark) 0.04f else 0.05f)
            val inkCoarse = ink.copy(alpha = if (dark) 0.05f else 0.06f)
            var x = fine
            while (x < size.width) {
                drawLine(inkFine, Offset(x, 0f), Offset(x, size.height), hairline)
                x += fine
            }
            var y = fine
            while (y < size.height) {
                drawLine(inkFine, Offset(0f, y), Offset(size.width, y), hairline)
                y += fine
            }
            x = coarse
            while (x < size.width) {
                drawLine(inkCoarse, Offset(x, 0f), Offset(x, size.height), hairline)
                x += coarse
            }
            y = coarse
            while (y < size.height) {
                drawLine(inkCoarse, Offset(0f, y), Offset(size.width, y), hairline)
                y += coarse
            }
        }

        FlashChatWallpaperPattern.Rings -> {
            val center = Offset(size.width, 0f)
            val stroke = 1.dp.toPx()
            val alpha = if (dark) 0.15f else 0.10f
            listOf(150.dp, 260.dp, 380.dp, 520.dp).forEach { radius ->
                drawCircle(
                    color = ink.copy(alpha = alpha),
                    radius = radius.toPx(),
                    center = center,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                )
            }
        }
    }
}
