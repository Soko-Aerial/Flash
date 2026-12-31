package com.transfer.flash.ui.chat

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.transfer.flash.ui.shims.FlashFileType
import com.transfer.flash.ui.shims.LocalFlashFileDialogs
import com.transfer.flash.ui.shims.LocalFlashHostWindow
import java.awt.image.BufferedImage
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal actual fun rememberPhotoPicker(host: FlashPhotoHost, onResult: (FlashPhoto?) -> Unit, onCancel: () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val dialogs = LocalFlashFileDialogs.current
    val owner = LocalFlashHostWindow.current
    return {
        scope.launch {
            val file = try {
                dialogs.openFiles("Choose a photo", PHOTO_FILES, owner = owner).firstOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onResult(null)
                return@launch
            } ?: return@launch onCancel()
            onResult(withContext(Dispatchers.IO) { runCatching { importPhoto(host, file) }.getOrNull() })
        }
    }
}

/** What `ImageIO` reads without a plug-in. */
private val PHOTO_FILES = FlashFileType("Photos", listOf("jpg", "jpeg", "png", "gif", "bmp"))

/** Inspect JPEG metadata only, before the scan. APP1 length is an unsigned short. */
private fun photoOrientation(file: File): Int = runCatching {
    DataInputStream(file.inputStream().buffered()).use { input ->
        if (input.readUnsignedShort() != 0xffd8) return 0
        repeat(128) {
            val marker = input.readUnsignedShort()
            if (marker == 0xffda || marker == 0xffd9) return 0
            val length = input.readUnsignedShort() - 2
            require(length >= 0)
            if (marker != 0xffe1) {
                if (input.skipBytes(length) != length) return 0
            } else {
                val data = ByteArray(length)
                input.readFully(data)
                if (length < 14 || String(data, 0, 6, Charsets.US_ASCII) != "Exif\u0000\u0000") return@repeat
                val tiff = ByteBuffer.wrap(data, 6, length - 6).slice()
                tiff.order(if (tiff.getShort(0).toInt() == 0x4949) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                if (tiff.getShort(2).toInt() != 42) return 0
                val offset = tiff.getInt(4)
                require(offset in 8..tiff.limit() - 2)
                val count = tiff.getShort(offset).toInt() and 65535
                require(count <= (tiff.limit() - offset - 2) / 12)
                for (i in 0 until count) {
                    val entry = offset + 2 + 12 * i
                    if (tiff.getShort(entry).toInt() == 274 && tiff.getShort(entry + 2).toInt() == 3 &&
                        tiff.getInt(entry + 4) == 1
                    ) return tiff.getShort(entry + 8).toInt()
                }
            }
        }
        0
    }
}.getOrDefault(0)

private fun rotation(orientation: Int) = when (orientation) {
    5, 6 -> 90
    3, 4 -> 180
    7, 8 -> 270
    else -> 0
}

private fun sampled(file: File, limit: Int): BufferedImage =
    requireNotNull(ImageIO.createImageInputStream(file)).use { input ->
        val reader = ImageIO.getImageReaders(input).next()
        try {
            reader.setInput(input, true, true)
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            FlashPhotoMath.fit(width, height, limit)
            val step = (maxOf(width, height) + limit - 1) / limit
            reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) })
        } finally {
            reader.dispose()
        }
    }

private fun store(host: FlashPhotoHost, image: BufferedImage) =
    FlashPhotoFiles.save(host) { check(ImageIO.write(image, "jpg", it)) }

internal fun importPhoto(host: FlashPhotoHost, file: File): FlashPhoto {
    val raw = sampled(file, FlashPhotoMath.limit(host.low))
    val orientation = photoOrientation(file)
    val rotation = rotation(orientation)
    val swap = rotation == 90 || rotation == 270
    val image = BufferedImage(if (swap) raw.height else raw.width, if (swap) raw.width else raw.height, BufferedImage.TYPE_INT_RGB)
    val graphics = image.createGraphics()
    try {
        if (orientation in setOf(2, 4, 5, 7)) {
            graphics.translate(image.width, 0)
            graphics.scale(-1.0, 1.0)
        }
        when (rotation) {
            90 -> graphics.translate(image.width, 0)
            180 -> graphics.translate(image.width, image.height)
            270 -> graphics.translate(0, image.height)
        }
        graphics.rotate(Math.toRadians(rotation.toDouble()))
        graphics.drawImage(raw, 0, 0, null)
    } finally {
        graphics.dispose()
        raw.flush()
    }
    val tile = IntArray(32 * 32) { image.getRGB((it % 32) * image.width / 32, (it / 32) * image.height / 32) }
    return FlashPhoto(store(host, image), FlashPhotoMath.average(tile))
}

internal actual fun loadPhoto(host: FlashPhotoHost, hash: String, flat: Boolean): ImageBitmap? {
    val file = FlashPhotoFiles.file(host, hash)
    check(file.isFile && file.length() > 0)
    return if (flat) null else sampled(file, FlashPhotoMath.limit(host.low)).toComposeImageBitmap()
}

internal actual fun blurPhoto(host: FlashPhotoHost, hash: String): String {
    val image = sampled(FlashPhotoFiles.file(host, hash), 512)
    val w = image.width
    val h = image.height
    val pixels = image.getRGB(0, 0, w, h, null, 0, w)
    softenPhoto(pixels, w, h)
    image.setRGB(0, 0, w, h, pixels, 0, w)
    return store(host, image)
}
