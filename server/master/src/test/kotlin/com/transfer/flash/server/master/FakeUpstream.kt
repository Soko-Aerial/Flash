package com.transfer.flash.server.master

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.readRemaining
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.io.readByteArray

/** What a fake hub saw of one request. */
data class Seen(val method: String, val uri: String, val headers: Map<String, List<String>>, val bodySize: Int)

/**
 * A stand-in for a tenant hub on a loopback port: it records each request and answers with the body's size, and its
 * `/flash-relay` echoes frames ("close:<code>" closes with that code). Stopping it is a hub that crashed.
 */
class FakeUpstream(val port: Int) {
    val seen = ConcurrentLinkedQueue<Seen>()
    val closes = ConcurrentLinkedQueue<CloseReason>()

    private val server: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration> = embeddedServer(
        Netty,
        configure = { connector { host = "127.0.0.1"; port = this@FakeUpstream.port } },
    ) {
        install(WebSockets) { maxFrameSize = Long.MAX_VALUE }
        routing {
            webSocket("/flash-relay") {
                try {
                    for (frame in incoming) {
                        if (frame is Frame.Text) {
                            val text = frame.readText()
                            when {
                                text.startsWith("close:") -> { close(CloseReason(text.removePrefix("close:").toShort(), "bye")); return@webSocket }
                                else -> outgoing.send(Frame.Text(text))
                            }
                        } else if (frame is Frame.Binary) {
                            outgoing.send(Frame.Binary(true, frame.data))
                        }
                    }
                } finally {
                    closeReason.await()?.let { closes += it }
                }
            }
            route("{...}") {
                handle {
                    val body = call.receiveChannel().readRemaining().readByteArray()
                    seen += Seen(call.request.httpMethod.value, call.request.uri, call.request.headers.entries().associate { it.key to it.value }, body.size)
                    call.response.header("Keep-Alive", "timeout=5")
                    call.response.header("X-Upstream", "yes")
                    if (call.request.uri.startsWith("/redirect")) call.response.header("Location", "/elsewhere")
                    val status = if (call.request.uri.startsWith("/redirect")) HttpStatusCode.Found else HttpStatusCode.OK
                    call.respondText("size=${body.size}", ContentType.Text.Plain, status)
                }
            }
        }
    }

    fun start(): FakeUpstream = also { server.start(wait = false) }

    fun stop() = server.stop(0, 1000)
}
