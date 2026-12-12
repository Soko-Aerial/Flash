package com.transfer.flash.core.engine

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.transfer.flash.core.transfer.SourceIdentity
import com.transfer.flash.core.transfer.chunked.Sha256
import java.io.File

/**
 * Reads a [SourceIdentity] snapshot for an Android `content://` or `file://` URI (ADR-352).
 *
 * Shared between the public Android SDK ([Flash]) and the app host (`DiscoveryEngineHolder`) so
 * resumed sends in both entry points verify that the source bytes have not changed before skipping
 * already-confirmed chunks (ERROR-1110).
 *
 * Returns `null` only when nothing at all could be read.
 */
public fun readAndroidSourceIdentity(uriString: String, context: Context): SourceIdentity? = runCatching {
    val uri = Uri.parse(uriString)
    val file = if (uri.scheme.equals("file", ignoreCase = true)) {
        uri.path?.let(::File)?.takeIf { it.isFile }
    } else {
        null
    }
    var size = file?.length() ?: queryLongColumn(context, uri, OpenableColumns.SIZE)?.takeIf { it >= 0L }
    val modified = file?.lastModified()?.takeIf { it > 0L }
        ?: queryLongColumn(context, uri, DocumentsContract.Document.COLUMN_LAST_MODIFIED)?.takeIf { it > 0L }
    val prefix = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            var total = 0
            while (total < buffer.size) {
                val read = input.read(buffer, total, buffer.size - total)
                if (read < 0) break
                total += read
            }
            Sha256.digestHex(buffer.copyOf(total))
        }
    }.getOrNull()
    if (file == null && size == 0L && prefix != null && prefix != Sha256.digestHex(ByteArray(0))) {
        // Some content providers report 0 for a size they do not know. The prefix proves this source is not
        // empty, so 0 is not a real size; treating it as one would refuse a valid resume.
        size = null
    }
    if (size == null && modified == null && prefix == null) {
        null
    } else {
        SourceIdentity(sizeBytes = size, lastModifiedMs = modified, prefixSha256Hex = prefix)
    }
}.getOrNull()

private fun queryLongColumn(context: Context, uri: Uri, column: String): Long? = runCatching {
    context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) {
            null
        } else {
            val index = cursor.getColumnIndex(column)
            if (index < 0 || cursor.isNull(index)) null else cursor.getLong(index).takeIf { it >= 0L }
        }
    }
}.getOrNull()
