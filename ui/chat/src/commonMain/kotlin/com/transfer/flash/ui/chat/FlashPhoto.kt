package com.transfer.flash.ui.chat

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.transfer.flash.core.common.model.FlashChatWallpaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Local-only Custom payload. No URI, path, device identifier or original metadata. */
internal data class FlashPhoto(
    val hash: String,
    val average: String,
    val dim: Int = 30,
    val x: Int = 50,
    val y: Int = 50,
    val blurred: String? = null,
    val blur: Boolean = false,
) {
    val selectedHash get() = if (blur) blurred ?: hash else hash
    fun token() = "p1:$hash:$average:$dim:$x:$y:${blurred ?: "-"}:${if (blur) 1 else 0}"
    fun choice() = FlashWallpaperChoice(FlashChatWallpaper.Custom, token())

    companion object {
        val digest = Regex("[a-f0-9]{64}")
        private val rgb = Regex("#[0-9A-F]{6}")

        fun parse(raw: String): FlashPhoto? {
            if (!raw.startsWith("p1:") || raw.length > 170) return null
            val fields = raw.split(':')
            if (fields.size != 8 || !digest.matches(fields[1]) || !rgb.matches(fields[2])) return null
            val blur = fields[6].takeUnless { it == "-" }
            if (blur != null && !digest.matches(blur)) return null
            if (fields[7] != "0" && (fields[7] != "1" || blur == null)) return null
            fun percent(i: Int, max: Int = 100) = fields[i].toIntOrNull()?.takeIf { it in 0..max }
            return FlashPhoto(
                fields[1], fields[2], percent(3, 60) ?: return null,
                percent(4) ?: return null, percent(5) ?: return null, blur, fields[7] == "1",
            )
        }
    }
}

internal object FlashPhotoMath {
    fun limit(low: Boolean) = if (low) 1280 else 2048

    fun fit(width: Int, height: Int, limit: Int): IntSize {
        require(width in 1..65535 && height in 1..65535 && width.toLong() * height <= 150_000_000)
        val scale = minOf(1.0, limit.toDouble() / maxOf(width, height))
        return IntSize(maxOf(1, (width * scale).roundToInt()), maxOf(1, (height * scale).roundToInt()))
    }

    fun sample(width: Int, height: Int, limit: Int): Int {
        fit(width, height, limit)
        var factor = 1
        while ((maxOf(width, height) + factor - 1) / factor > limit) factor *= 2
        return factor
    }

    fun crop(image: IntSize, target: IntSize, x: Int, y: Int): Pair<IntOffset, IntSize> {
        val scale = minOf(image.width.toDouble() / target.width, image.height.toDouble() / target.height)
        val w = (target.width * scale).roundToInt().coerceIn(1, image.width)
        val h = (target.height * scale).roundToInt().coerceIn(1, image.height)
        return IntOffset((image.width - w) * x / 100, (image.height - h) * y / 100) to IntSize(w, h)
    }

    fun average(pixels: IntArray): String {
        require(pixels.isNotEmpty())
        var r = 0L
        var g = 0L
        var b = 0L
        for (pixel in pixels) {
            r += (pixel ushr 16) and 255
            g += (pixel ushr 8) and 255
            b += pixel and 255
        }
        fun channel(sum: Long) = (sum / pixels.size).toString(16).padStart(2, '0').uppercase()
        return "#" + channel(r) + channel(g) + channel(b)
    }
}

/** Host-selected private directory. Empty in previews and non-persisting hosts. */
data class FlashPhotoHost(val directory: String, val low: Boolean)

internal data class PhotoFrame(val choice: FlashWallpaperChoice, val image: ImageBitmap? = null)

// An import can repair a file without changing its content address.
internal var wallpaperRevision by mutableIntStateOf(0)

@Composable
internal expect fun rememberPhotoPicker(host: FlashPhotoHost, onResult: (FlashPhoto?) -> Unit, onCancel: () -> Unit): () -> Unit

internal expect fun loadPhoto(host: FlashPhotoHost, hash: String, flat: Boolean): ImageBitmap?

internal expect fun blurPhoto(host: FlashPhotoHost, hash: String): String

/** Never reuse a previous chat's bitmap while its replacement loads. A missing file falls through. */
@Composable
internal fun rememberPhotoFrame(host: FlashPhotoHost?, choice: FlashWallpaperChoice, fallback: FlashWallpaperChoice): PhotoFrame {
    val photo = remember(choice) {
        if (choice.preset == FlashChatWallpaper.Custom) FlashPhoto.parse(choice.custom) else null
    }
    if (host == null || photo == null) return remember(choice) { PhotoFrame(choice) }
    val flat = com.transfer.flash.ui.theme.FlashTheme.ultraLowUi
    val hash = photo.selectedHash
    val frame = key(host, hash, flat, wallpaperRevision) {
        produceState<Pair<Boolean, ImageBitmap?>?>(initialValue = null) {
            value = withContext(Dispatchers.Default) {
                runCatching { true to loadPhoto(host, hash, flat) }.getOrElse { false to null }
            }
        }.value
    }
    if (frame?.first == false) {
        return if (choice != fallback) rememberPhotoFrame(host, fallback, fallback) else PhotoFrame(FlashWallpaperChoice())
    }
    return remember(choice, frame) { PhotoFrame(choice, frame?.second) }
}

/** Sliding box filter on a sampled preview, independent of the conversation draw path. */
internal fun softenPhoto(pixels: IntArray, width: Int, height: Int) {
    val tmp = IntArray(pixels.size)
    val radius = maxOf(1, maxOf(width, height) / 42)
    fun pass(source: IntArray, target: IntArray, lines: Int, length: Int, stride: Int, advance: Int) {
        for (line in 0 until lines) {
            val base = line * advance
            var r = 0
            var g = 0
            var b = 0
            var count = 0
            for (index in -radius until length) {
                val add = index + radius
                if (add < length) {
                    val p = source[base + add * stride]
                    r += (p ushr 16) and 255
                    g += (p ushr 8) and 255
                    b += p and 255
                    count++
                }
                val drop = index - radius - 1
                if (drop >= 0) {
                    val p = source[base + drop * stride]
                    r -= (p ushr 16) and 255
                    g -= (p ushr 8) and 255
                    b -= p and 255
                    count--
                }
                if (index >= 0) target[base + index * stride] =
                    (255 shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
            }
        }
    }
    pass(pixels, tmp, height, width, 1, width)
    pass(tmp, pixels, width, height, width, 1)
}
