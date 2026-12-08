package com.transfer.flash.server.http

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream

/**
 * Serves files of one classpath directory ([root], for example `admin-ui`). Only whitelisted names and extensions are
 * served: every path segment must match `[A-Za-z0-9][A-Za-z0-9._-]*`, `..` is refused, the last segment needs a known extension (so a
 * directory can never be listed), and the answer carries a strong ETag (SHA-256) so `If-None-Match` gets a 304.
 */
class StaticAssets(private val root: String) {
    private class Asset(
        val bytes: ByteArray,
        val etag: String,
        val type: ContentType,
        val gzipBytes: ByteArray?,
        val deflateBytes: ByteArray?,
    )

    private val cache = ConcurrentHashMap<String, Asset>()

    private fun find(segments: List<String>, render: Render? = null): Asset? {
        if (segments.isEmpty() || segments.size > 6) return null
        if (!segments.all { SEGMENT.matches(it) && !it.contains("..") }) return null
        val name = segments.last()
        val type = typeOf(name) ?: return null
        val key = segments.joinToString("/")
        val cacheKey = if (render == null) key else "$key\u0000${render.key}"
        cache[cacheKey]?.let { return it }
        val raw = StaticAssets::class.java.classLoader.getResourceAsStream("$root/$key")?.use { it.readNBytes(MAX_ASSET_BYTES + 1) } ?: return null
        if (raw.size > MAX_ASSET_BYTES) return null
        // A rendered file is cached, compressed and tagged from its RENDERED bytes, so two renderings never share an ETag.
        val bytes = render?.transform?.invoke(raw) ?: raw
        val etag = "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes)).take(27) + "\""

        val isCompressible = type.match(ContentType.Text.Any) ||
            type.match(ContentType.Application.Json) ||
            type.match(ContentType.Image.SVG) ||
            name.endsWith(".js") || name.endsWith(".mjs") || name.endsWith(".css")

        val gzipBytes = if (isCompressible && bytes.size >= 128) {
            val bos = ByteArrayOutputStream()
            GZIPOutputStream(bos).use { it.write(bytes) }
            val compressed = bos.toByteArray()
            if (compressed.size < bytes.size) compressed else null
        } else null

        val deflateBytes = if (isCompressible && bytes.size >= 128) {
            val bos = ByteArrayOutputStream()
            DeflaterOutputStream(bos).use { it.write(bytes) }
            val compressed = bos.toByteArray()
            if (compressed.size < bytes.size) compressed else null
        } else null

        return Asset(bytes, etag, type, gzipBytes, deflateBytes).also { cache[cacheKey] = it }
    }

    /** A change applied to a file's bytes before it is served; [key] names the result (the same key must give the same bytes). */
    class Render(val key: String, val transform: (ByteArray) -> ByteArray)

    /**
     * Responds with the asset or 404 / 304. [cacheControl] is `no-store` for the HTML shell and `no-cache` (revalidate) for assets.
     * [render], when given, changes the bytes first (the console shell gets its `data-base`).
     */
    suspend fun respond(
        call: ApplicationCall,
        segments: List<String>,
        cacheControl: String = CACHE_REVALIDATE,
        render: Render? = null,
    ) {
        val asset = find(segments, render)
        if (asset == null) {
            call.response.headers.append(HttpHeaders.CacheControl, CACHE_NO_STORE)
            call.respondText("Not found.", ContentType.Text.Plain, HttpStatusCode.NotFound)
            return
        }
        call.response.headers.append(HttpHeaders.ETag, asset.etag)
        call.response.headers.append(HttpHeaders.CacheControl, cacheControl)
        if (asset.gzipBytes != null || asset.deflateBytes != null) {
            // Set before any body is chosen, so the 304 carries it too: an answer that depends on Accept-Encoding must say
            // so on every response, or a shared cache may hand the gzip bytes to a client that asked for identity.
            call.response.headers.append(HttpHeaders.Vary, HttpHeaders.AcceptEncoding)
        }
        if (call.request.headers[HttpHeaders.IfNoneMatch]?.split(',')?.any { it.trim() == asset.etag } == true) {
            call.respond(HttpStatusCode.NotModified)
            return
        }
        val acceptEncoding = call.request.headers[HttpHeaders.AcceptEncoding].orEmpty()
        when {
            acceptEncoding.contains("gzip") && asset.gzipBytes != null -> {
                call.response.headers.append(HttpHeaders.ContentEncoding, "gzip")
                call.respondBytes(asset.gzipBytes, asset.type)
            }
            acceptEncoding.contains("deflate") && asset.deflateBytes != null -> {
                call.response.headers.append(HttpHeaders.ContentEncoding, "deflate")
                call.respondBytes(asset.deflateBytes, asset.type)
            }
            else -> call.respondBytes(asset.bytes, asset.type)
        }
    }

    companion object {
        const val CACHE_NO_STORE: String = "no-store"

        /** Assets are revalidated with their ETag on every use (cheap on a LAN, and an upgrade is never stale). */
        const val CACHE_REVALIDATE: String = "no-cache"

        private val SEGMENT = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
        private const val MAX_ASSET_BYTES = 2 * 1024 * 1024

        private fun typeOf(name: String): ContentType? = when (name.substringAfterLast('.', "").lowercase()) {
            "html" -> ContentType.Text.Html.withCharset(Charsets.UTF_8)
            "js", "mjs" -> ContentType.parse("text/javascript; charset=utf-8")
            "css" -> ContentType.Text.CSS.withCharset(Charsets.UTF_8)
            "svg" -> ContentType.Image.SVG
            "json" -> ContentType.Application.Json
            "txt" -> ContentType.Text.Plain.withCharset(Charsets.UTF_8)
            "png" -> ContentType.Image.PNG
            "ico" -> ContentType.parse("image/x-icon")
            else -> null
        }
    }
}
