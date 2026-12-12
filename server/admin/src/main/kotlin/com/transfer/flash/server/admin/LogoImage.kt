package com.transfer.flash.server.admin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.ImageIO
import javax.imageio.ImageReader

/**
 * Turns an uploaded organisation logo into the one stored form (MASTER-MULTITENANT-PLAN §10.7): a 256×256 PNG drawn on a fresh
 * ARGB image, so no metadata, EXIF block or colour profile of the upload survives. The checks run in the plan's order, cheapest
 * first, and the pixels are decoded only after the header has shown that the image is small enough, so a decompression bomb is
 * refused before it costs any memory. At most [MAX_CONCURRENT_DECODES] uploads are decoded at once in the whole process.
 */
object LogoImage {
    const val MAX_BYTES: Int = 1024 * 1024
    const val MAX_SIDE_PIXELS: Int = 4096
    const val MAX_DECODE_SIDE_PIXELS: Int = 1024
    const val SIZE_PIXELS: Int = 256
    const val MAX_CONCURRENT_DECODES: Int = 1

    /** Why an upload was refused; [id] is the plan's string id (§10.5a) and [message] its text. */
    enum class Refusal(val id: String, val message: String) {
        TOO_BIG("logo_too_big", "This image is larger than 1 MB."),
        BAD_TYPE("logo_bad_type", "Use a PNG or JPEG image."),
        TOO_LARGE_PIXELS("logo_too_large_pixels", "This image is larger than 4096 × 4096 pixels."),
        UNREADABLE("logo_unreadable", "We couldn't read this image. Try saving it again as PNG."),
    }

    sealed interface Outcome {
        /** [png] is the stored logo and [sha256] its 64 lower-hex hash. */
        class Normalized(val png: ByteArray, val sha256: String) : Outcome

        data class Refused(val refusal: Refusal) : Outcome
    }

    private val decodes = Semaphore(MAX_CONCURRENT_DECODES)

    init {
        // A decode must not write temporary files: the bytes are already in memory and at most 1 MiB.
        ImageIO.setUseCache(false)
    }

    suspend fun normalize(upload: ByteArray): Outcome {
        if (upload.size > MAX_BYTES) return Outcome.Refused(Refusal.TOO_BIG)
        val format = formatOf(upload) ?: return Outcome.Refused(Refusal.BAD_TYPE)
        return decodes.withPermit { withContext(Dispatchers.IO) { process(upload, format) } }
    }

    /** `png` or `jpeg` from the first bytes; the client's Content-Type is never trusted. */
    private fun formatOf(bytes: ByteArray): String? = when {
        bytes.startsWith(PNG_MAGIC) -> "png"
        bytes.startsWith(JPEG_MAGIC) -> "jpeg"
        else -> null
    }

    private fun process(upload: ByteArray, format: String): Outcome {
        val reader: ImageReader = ImageIO.getImageReadersByFormatName(format).asSequence().firstOrNull()
            ?: return Outcome.Refused(Refusal.UNREADABLE)
        val source = try {
            ImageIO.createImageInputStream(ByteArrayInputStream(upload)).use { input ->
                reader.setInput(input, true, true)
                // The header only: width and height are known before a single pixel is inflated.
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                if (width > MAX_SIDE_PIXELS || height > MAX_SIDE_PIXELS) return Outcome.Refused(Refusal.TOO_LARGE_PIXELS)
                if (width < 1 || height < 1) return Outcome.Refused(Refusal.UNREADABLE)
                // Crop to the centred square and subsample before inflating pixels, so a 4096×4096 16-bit RGBA upload
                // decodes into at most a 1024×1024 raster (~8 MiB) instead of ~128 MiB on the shared master heap.
                val side = minOf(width, height)
                val sub = subsamplingFor(side)
                val param = reader.defaultReadParam.apply {
                    sourceRegion = Rectangle((width - side) / 2, (height - side) / 2, side, side)
                    if (sub > 1) setSourceSubsampling(sub, sub, 0, 0)
                }
                reader.read(0, param)
            }
        } catch (e: IOException) {
            return Outcome.Refused(Refusal.UNREADABLE)
        } catch (e: RuntimeException) {
            // The JDK decoders throw unchecked exceptions (for example on a truncated stream or an unsupported colour model)
            // for input they cannot handle; for an upload that is a picture we cannot read, nothing more.
            return Outcome.Refused(Refusal.UNREADABLE)
        } finally {
            reader.dispose()
        }
        val png = encode(square(source))
        return Outcome.Normalized(png, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)))
    }

    /** The centred square of [source], scaled bicubically to [SIZE_PIXELS] on a fresh ARGB image. */
    private fun square(source: BufferedImage): BufferedImage {
        val side = minOf(source.width, source.height)
        val x = (source.width - side) / 2
        val y = (source.height - side) / 2
        val out = BufferedImage(SIZE_PIXELS, SIZE_PIXELS, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(source, 0, 0, SIZE_PIXELS, SIZE_PIXELS, x, y, x + side, y + side, null)
        } finally {
            g.dispose()
        }
        return out
    }

    private fun encode(image: BufferedImage): ByteArray {
        val out = ByteArrayOutputStream()
        check(ImageIO.write(image, "png", out)) { "the JDK has no PNG writer" }
        return out.toByteArray()
    }

    internal fun subsamplingFor(side: Int): Int =
        ((side + MAX_DECODE_SIDE_PIXELS - 1) / MAX_DECODE_SIDE_PIXELS).coerceAtLeast(1)

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
    private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
}
