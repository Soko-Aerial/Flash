package com.transfer.flash.server.master

import com.transfer.flash.core.hubprotocol.HubContract
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondOutputStream
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.utils.io.jvm.javaio.toInputStream
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletionStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The forwarded headers the front door sets for one request (§7.6). Incoming values of these names are dropped. */
data class Forwarded(val clientIp: String, val proto: String, val host: String, val prefix: String)

/** The tenant did not answer; the front door turns this into 502. */
class UpstreamException(cause: Throwable) : RuntimeException("the organisation's hub did not answer", cause)

/**
 * Forwards one request to a tenant hub on loopback (MASTER-MULTITENANT-PLAN §7.6): the JDK HTTP client, HTTP/1.1, no
 * redirects followed, bodies streamed both ways. Hop-by-hop headers are removed in both directions and the forwarding
 * headers are replaced, never appended to.
 */
class TenantProxy(
    private val client: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(5))
        .build(),
) {
    /** Forwards [call] to `http://127.0.0.1:[port][path]` and streams the answer back. Throws [UpstreamException]. */
    suspend fun forward(call: ApplicationCall, port: Int, path: String, forwarded: Forwarded) {
        val method = call.request.httpMethod
        val hasBody = method != HttpMethod.Get && method != HttpMethod.Head && method != HttpMethod.Options
        // A body with a declared length keeps it: a stream of unknown length goes out chunked, and a hub route that must see
        // the length before reading (the logo upload answers 411 without it) would refuse every request.
        val declared = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        val body = when {
            !hasBody || declared == 0L -> HttpRequest.BodyPublishers.noBody()
            else -> {
                val stream: InputStream = call.receiveChannel().toInputStream()
                val streamed = HttpRequest.BodyPublishers.ofInputStream { stream }
                if (declared != null && declared > 0) HttpRequest.BodyPublishers.fromPublisher(streamed, declared) else streamed
            }
        }
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(if (path.startsWith(HubContract.PATH_FILES)) FILE_TIMEOUT else REQUEST_TIMEOUT)
            .method(method.value, body)
            .apply {
                for ((name, values) in call.request.headers.entries()) {
                    if (!forwardable(name)) continue
                    if (name.equals("cookie", ignoreCase = true)) {
                        // L4 (review 2026-12-17): the tenant console needs its own cookie; it never gets the master's.
                        values.mapNotNull(::withoutMasterCookie).forEach { header(name, it) }
                    } else {
                        values.forEach { header(name, it) }
                    }
                }
                header("X-Forwarded-For", forwarded.clientIp)
                header("X-Forwarded-Proto", forwarded.proto)
                header("X-Forwarded-Host", forwarded.host)
                header("X-Forwarded-Prefix", forwarded.prefix)
            }
            .build()
        val response = try {
            client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).await()
        } catch (e: Exception) {
            throw UpstreamException(e)
        }
        val status = HttpStatusCode.fromValue(response.statusCode())
        for ((name, values) in response.headers().map()) {
            if (name.startsWith(":") || HOP_BY_HOP.contains(name.lowercase()) || name.equals(HttpHeaders.ContentLength, true) ||
                name.equals(HttpHeaders.ContentType, true)
            ) {
                continue
            }
            values.forEach { call.response.header(name, it) }
        }
        val type = response.headers().firstValue(HttpHeaders.ContentType).map { ContentType.parse(it) }.orElse(null)
        response.body().use { input ->
            call.respondOutputStream(type, status) { withContext(Dispatchers.IO) { input.copyTo(this@respondOutputStream) } }
        }
    }

    /**
     * Joins the client's WebSocket [session] to the tenant's relay at `ws://127.0.0.1:[port][path]`. Frames are passed on
     * in order both ways, a close on either side closes the other with the same code and reason, and an error closes both
     * with 1011. Each hop answers its own pings.
     */
    suspend fun relay(session: DefaultWebSocketServerSession, port: Int, path: String, forwarded: Forwarded) {
        val toClient = Channel<Frame>(capacity = 64)
        val listener = Upstream(session, toClient)
        val upstream = try {
            client.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .header("X-Forwarded-For", forwarded.clientIp)
                .header("X-Forwarded-Proto", forwarded.proto)
                .header("X-Forwarded-Host", forwarded.host)
                .header("X-Forwarded-Prefix", forwarded.prefix)
                .buildAsync(URI.create("ws://127.0.0.1:$port$path"), listener)
                .await()
        } catch (e: Exception) {
            session.close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "unavailable"))
            return
        }
        val pump = session.launch {
            try {
                for (frame in toClient) session.outgoing.send(frame)
            } catch (_: Exception) {
                upstream.abort()
            }
            val reason = listener.closeReason ?: CloseReason(CloseReason.Codes.INTERNAL_ERROR, "")
            runCatching { session.close(reason) }
        }
        try {
            for (frame in session.incoming) {
                when (frame) {
                    is Frame.Text -> upstream.sendText(frame.readText(), true).await()
                    is Frame.Binary -> upstream.sendBinary(ByteBuffer.wrap(frame.readBytes()), true).await()
                    else -> Unit
                }
            }
            val reason = session.closeReason.await() ?: CloseReason(CloseReason.Codes.NORMAL, "")
            if (!upstream.isOutputClosed) runCatching { upstream.sendClose(closeCode(reason.code.toInt()), reason.message).await() }
        } catch (e: ClosedReceiveChannelException) {
            if (!upstream.isOutputClosed) runCatching { upstream.sendClose(WebSocket.NORMAL_CLOSURE, "").await() }
        } catch (e: Exception) {
            upstream.abort()
            runCatching { session.close(CloseReason(CloseReason.Codes.INTERNAL_ERROR, "")) }
        }
        pump.join()
    }

    /** The upstream side: whole messages go to the client in arrival order, one at a time. */
    private class Upstream(private val scope: CoroutineScope, private val toClient: Channel<Frame>) : WebSocket.Listener {
        private val text = StringBuilder()
        private val bytes = ByteArrayOutputStream()

        @Volatile
        var closeReason: CloseReason? = null

        override fun onOpen(webSocket: WebSocket) = webSocket.request(1)

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (text.length > HubContract.MAX_FRAME_BYTES) return tooBig(webSocket)
            if (last) deliver(webSocket, Frame.Text(text.toString()).also { text.setLength(0) }) else webSocket.request(1)
            return null
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            val chunk = ByteArray(data.remaining()).also(data::get)
            bytes.write(chunk)
            if (bytes.size() > HubContract.MAX_FRAME_BYTES) return tooBig(webSocket)
            if (last) deliver(webSocket, Frame.Binary(true, bytes.toByteArray()).also { bytes.reset() }) else webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            // 1005 (no code) and 1006 (connection lost) may not be sent on; they become a normal close and 1011.
            val code = when (statusCode) {
                1005 -> CloseReason.Codes.NORMAL.code
                1006, 1015 -> CloseReason.Codes.INTERNAL_ERROR.code
                else -> statusCode.toShort()
            }
            closeReason = CloseReason(code, reason)
            toClient.close()
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            closeReason = CloseReason(CloseReason.Codes.INTERNAL_ERROR, "")
            toClient.close()
        }

        private fun deliver(webSocket: WebSocket, frame: Frame) {
            scope.launch {
                runCatching { toClient.send(frame) }
                webSocket.request(1)
            }
        }

        private fun tooBig(webSocket: WebSocket): CompletionStage<*>? {
            closeReason = CloseReason(CloseReason.Codes.TOO_BIG, "")
            webSocket.abort()
            toClient.close()
            return null
        }
    }

    companion object {
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(60)
        val FILE_TIMEOUT: Duration = Duration.ofMinutes(10)

        /** RFC 9110 §7.6.1 hop-by-hop headers, removed in both directions (§7.6). */
        val HOP_BY_HOP: Set<String> = setOf(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailer", "transfer-encoding", "upgrade",
        )

        /** Headers the JDK client sets itself or refuses, and the forwarding headers the front door replaces. */
        private val NOT_FORWARDED: Set<String> = setOf(
            "host", "content-length", "expect", "x-forwarded-for", "x-forwarded-proto", "x-forwarded-host", "x-forwarded-prefix",
            "forwarded", "x-real-ip",
        )

        private fun forwardable(name: String): Boolean = name.lowercase().let { it !in HOP_BY_HOP && it !in NOT_FORWARDED }

        /** One `Cookie` header without the master session cookie, or null when nothing else is left. */
        internal fun withoutMasterCookie(header: String): String? =
            header.split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it.substringBefore('=').trim() != MasterConsoleWeb.COOKIE }
                .joinToString("; ")
                .ifEmpty { null }

        /** 1005/1006/1015 may not be sent in a close frame; they become a normal close. */
        private fun closeCode(code: Int): Int = if (code in setOf(1005, 1006, 1015) || code < 1000) WebSocket.NORMAL_CLOSURE else code
    }
}
