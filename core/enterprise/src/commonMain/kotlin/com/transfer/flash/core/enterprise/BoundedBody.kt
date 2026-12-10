package com.transfer.flash.core.enterprise

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.HubContract
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable

/**
 * Reads a hub response as text without ever holding more than [maxBytes] + 1 bytes of it (CLI-03, ADR-222).
 *
 * `bodyAsText()` materialises the whole body before [com.transfer.flash.core.hubprotocol.rest.HubRestCodec] gets to refuse an
 * oversized one, so a broken or compromised hub could make a phone allocate without limit. This stops reading at one byte past the
 * limit: a body that is too big comes back as text that is still too big, so the caller's decode refuses it exactly as before, but
 * the rest of the body is never read.
 */
@FlashInternalApi
internal suspend fun HttpResponse.boundedText(maxBytes: Int = HubContract.MAX_REST_BODY_BYTES): String =
    boundedBytes(maxBytes).decodeToString()

/**
 * The body as bytes, at most [maxBytes] + 1 of them: one byte past the limit says "too long" without reading the rest. A
 * `Content-Length` already above the limit is refused before any byte is read (the result is then `maxBytes + 1` zeros,
 * which every caller treats as too long). Shared by the text reads above, the files client and the organisation clients.
 */
@FlashInternalApi
internal suspend fun HttpResponse.boundedBytes(maxBytes: Int): ByteArray {
    val limit = maxBytes + 1
    val declared = headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (declared != null && declared > maxBytes) return ByteArray(limit)
    val channel = bodyAsChannel()
    // Grown on demand: most answers are a few hundred bytes, a directory page can be megabytes.
    var buffer = ByteArray(minOf(limit, INITIAL_BUFFER_BYTES))
    var filled = 0
    while (filled < limit) {
        if (filled == buffer.size) buffer = buffer.copyOf(minOf(limit, buffer.size * 2))
        val n = channel.readAvailable(buffer, filled, buffer.size - filled)
        if (n < 0) break
        filled += n
    }
    if (filled >= limit) {
        channel.cancel(null)
    }
    return if (filled == buffer.size) buffer else buffer.copyOf(filled)
}

private const val INITIAL_BUFFER_BYTES = 8 * 1024
