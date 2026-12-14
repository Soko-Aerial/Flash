package com.transfer.flash.ui.chat

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream

@Composable
internal actual fun rememberPhotoPicker(host: FlashPhotoHost, onResult: (FlashPhoto?) -> Unit, onCancel: () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri == null) onCancel() else scope.launch {
            onResult(withContext(Dispatchers.IO) { runCatching { importPhoto(host, resolver, uri) }.getOrNull() })
        }
    }
    return {
        try {
            picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        } catch (_: Exception) {
            onResult(null)
        }
    }
}

private fun sampled(limit: Int, open: () -> InputStream): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, options) }
    options.inSampleSize = FlashPhotoMath.sample(options.outWidth, options.outHeight, limit)
    options.inJustDecodeBounds = false
    return requireNotNull(open().use { BitmapFactory.decodeStream(it, null, options) })
}

private fun store(host: FlashPhotoHost, image: Bitmap): String = FlashPhotoFiles.save(host) {
    check(image.compress(Bitmap.CompressFormat.JPEG, 90, it))
}

private fun importPhoto(host: FlashPhotoHost, resolver: ContentResolver, uri: Uri): FlashPhoto {
    fun open() = requireNotNull(resolver.openInputStream(uri))
    val orientation = runCatching {
        open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
    }.getOrDefault(1)
    val raw = sampled(FlashPhotoMath.limit(host.low), ::open)
    val transform = Matrix().apply {
        when (orientation) {
            3, 4 -> postRotate(180f)
            5, 6 -> postRotate(90f)
            7, 8 -> postRotate(270f)
        }
        if (orientation in setOf(2, 4, 5, 7)) postScale(-1f, 1f)
    }
    val image = if (transform.isIdentity) raw else Bitmap.createBitmap(
        raw, 0, 0, raw.width, raw.height, transform, false,
    ).also { raw.recycle() }
    try {
        val tile = Bitmap.createScaledBitmap(image, 32, 32, true)
        val pixels = IntArray(tile.width * tile.height)
        tile.getPixels(pixels, 0, tile.width, 0, 0, tile.width, tile.height)
        if (tile !== image) tile.recycle()
        return FlashPhoto(store(host, image), FlashPhotoMath.average(pixels))
    } finally {
        image.recycle()
    }
}

internal actual fun loadPhoto(host: FlashPhotoHost, hash: String, flat: Boolean): ImageBitmap? {
    val file = FlashPhotoFiles.file(host, hash)
    check(file.isFile && file.length() > 0)
    if (flat) return null
    return sampled(FlashPhotoMath.limit(host.low)) { file.inputStream() }.asImageBitmap()
}

internal actual fun blurPhoto(host: FlashPhotoHost, hash: String): String {
    val image = sampled(512) { FlashPhotoFiles.file(host, hash).inputStream() }
    val pixels = IntArray(image.width * image.height)
    image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
    softenPhoto(pixels, image.width, image.height)
    val blurred = Bitmap.createBitmap(pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
    image.recycle()
    return try { store(host, blurred) } finally { blurred.recycle() }
}
