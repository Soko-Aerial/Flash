package com.transfer.flash.server.calls

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.sun.net.httpserver.HttpServer
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * A local stand-in for Cloudflare's two hosts (INTERNET-CALLS-CLOUDFLARE-PLAN §4.3: "a local fake HTTP server"), on the JDK's own
 * `com.sun.net.httpserver`, so no library is added. [handler] answers every request; [requests] records what arrived.
 *
 * Written without a build, not compiled or run.
 */
class FakeCloudflare(
    @Volatile var handler: (Request) -> Answer = { Answer(404, "{}") },
) : AutoCloseable {
    class Request(val method: String, val path: String, val authorization: String?, val body: String)
    class Answer(val status: Int, val body: String, val delayMs: Long = 0)

    val requests: MutableList<Request> = CopyOnWriteArrayList()
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "fake-cloudflare").apply { isDaemon = true } }

    init {
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            val request = Request(exchange.requestMethod, exchange.requestURI.path, exchange.requestHeaders.getFirst("Authorization"), body)
            requests += request
            val answer = handler(request)
            if (answer.delayMs > 0) runCatching { Thread.sleep(answer.delayMs) }
            val bytes = answer.body.toByteArray(Charsets.UTF_8)
            runCatching {
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(answer.status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            }
            exchange.close()
        }
        server.executor = pool
        server.start()
    }

    val base: String get() = "http://127.0.0.1:${server.address.port}"

    /** A client pointed at this server for both hosts, with a short timeout so the timeout test is quick. */
    fun api(timeout: Duration = Duration.ofSeconds(2), maxAttempts: Int = 2): CloudflareApi =
        CloudflareApi(rtcBase = base, apiBase = "$base/client/v4", requestTimeout = timeout, maxAttempts = maxAttempts)

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }

    companion object {
        /** The documented `generate-ice-servers` answer shape (Cloudflare docs example, not a recorded live response). */
        fun iceServersBody(username: String = "bc91b63e2b5d759f8eb9f3b58062439e0a0e15893d76317d833265ad08d6631099ce7c7087caabb31ad3e1c386424e3e", credential: String = "ebd71f1d3edbc2b0edae3cd5a6d82284aeb5c3b8fdaa9b8e3bf9cec683e0d45fe9f5b44e5145db3300f06c250a15b4a0"): String =
            """
            {"iceServers":[
              {"urls":["stun:stun.cloudflare.com:3478","stun:stun.cloudflare.com:53"]},
              {"urls":["turn:turn.cloudflare.com:3478?transport=udp","turn:turn.cloudflare.com:3478?transport=tcp","turns:turn.cloudflare.com:5349?transport=tcp","turn:turn.cloudflare.com:53?transport=udp","turn:turn.cloudflare.com:80?transport=tcp","turns:turn.cloudflare.com:443?transport=tcp"],
               "username":"$username","credential":"$credential"}
            ]}
            """.trimIndent()

        const val KEY_ID = "abcdef0123456789abcdef0123456789"
        const val KEY_TOKEN = "TOKEN-very-secret-0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKL"
    }
}

/** Collects what the root logger writes while [block] runs (the `OrgProvisionerTest` pattern). */
inline fun <T> capturingLogs(block: (ListAppender<ILoggingEvent>) -> T): T {
    val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
    val appender = ListAppender<ILoggingEvent>().apply { start() }
    root.addAppender(appender)
    try {
        return block(appender)
    } finally {
        root.detachAppender(appender)
        appender.stop()
    }
}

/** Every formatted line plus every throwable message the appender saw. */
fun ListAppender<ILoggingEvent>.allText(): String = list.joinToString("\n") { e ->
    buildString {
        append(e.formattedMessage)
        e.throwableProxy?.let { append(' ').append(it.message) }
    }
}
