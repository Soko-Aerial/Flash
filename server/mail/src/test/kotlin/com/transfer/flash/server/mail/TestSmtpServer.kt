package com.transfer.flash.server.mail

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.Collections
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/** A certificate made by the JDK's own `keytool` for [dnsName]: its key store and a socket factory that trusts only it. */
internal class TestCertificate(val dnsName: String) {
    private val password = "changeit".toCharArray()
    val keyStore: KeyStore

    init {
        val dir = Files.createTempDirectory("flash-smtp-cert")
        val file: Path = dir.resolve("smtp.p12")
        val keytool = Path.of(System.getProperty("java.home"), "bin", if (System.getProperty("os.name").startsWith("Windows")) "keytool.exe" else "keytool")
        val process = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "smtp", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=$dnsName", "-ext", "SAN=dns:$dnsName", "-validity", "2",
            "-keystore", file.toString(), "-storetype", "PKCS12", "-storepass", String(password), "-keypass", String(password),
        ).redirectErrorStream(true).start()
        val output = process.inputStream.readBytes().decodeToString()
        check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) { "keytool failed: $output" }
        keyStore = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(file).use { load(it, password) } }
    }

    fun serverContext(): SSLContext = SSLContext.getInstance("TLS").apply {
        init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, password) }.keyManagers, null, null)
    }

    /** Trusts this certificate and nothing else. */
    fun trustingFactory(): SSLSocketFactory {
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("smtp", keyStore.getCertificate("smtp")) }
        return SSLContext.getInstance("TLS").apply {
            init(null, TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }.trustManagers, null)
        }.socketFactory
    }
}

/**
 * A small SMTP server on a real loopback socket (§15 M6 guard 5): enough of RFC 5321 and RFC 3207 for Angus to send one
 * message. It records every command it receives and the message data, so a test can prove what did and did not reach it.
 */
internal class TestSmtpServer(
    private val certificate: TestCertificate,
    private val offerStartTls: Boolean = true,
    /** The reply to RCPT TO, e.g. "250 OK", "451 try later" or "550 no such user". */
    private val rcptReply: String = "250 OK",
) : AutoCloseable {
    private val socket = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    val port: Int get() = socket.localPort
    val commands: MutableList<String> = Collections.synchronizedList(ArrayList())
    @Volatile var data: String? = null
    @Volatile var tlsUsed: Boolean = false

    private val worker = thread(isDaemon = true, name = "test-smtp") {
        runCatching { socket.accept().use { serve(it) } }
    }

    private fun serve(plain: Socket) {
        plain.soTimeout = 20_000
        var conn: Socket = plain
        var reader = BufferedReader(InputStreamReader(conn.getInputStream(), Charsets.US_ASCII))
        var out: OutputStream = conn.getOutputStream()
        fun reply(text: String) {
            out.write("$text\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
        reply("220 test.invalid ESMTP")
        while (true) {
            val line = reader.readLine() ?: return
            commands += line
            val verb = line.substringBefore(' ').uppercase()
            when (verb) {
                "EHLO" -> {
                    if (offerStartTls && !tlsUsed) {
                        reply("250-test.invalid")
                        reply("250 STARTTLS")
                    } else {
                        reply("250 test.invalid")
                    }
                }
                "STARTTLS" -> {
                    reply("220 Go ahead")
                    val tls = certificate.serverContext().socketFactory.createSocket(conn, "localhost", port, true) as SSLSocket
                    tls.useClientMode = false
                    tls.startHandshake()
                    tlsUsed = true
                    conn = tls
                    reader = BufferedReader(InputStreamReader(conn.getInputStream(), Charsets.US_ASCII))
                    out = conn.getOutputStream()
                }
                "MAIL" -> reply("250 OK")
                "RCPT" -> reply(rcptReply)
                "DATA" -> {
                    reply("354 End data with <CR><LF>.<CR><LF>")
                    val body = StringBuilder()
                    while (true) {
                        val dataLine = reader.readLine() ?: return
                        if (dataLine == ".") break
                        body.append(dataLine).append('\n')
                    }
                    data = body.toString()
                    reply("250 OK queued")
                }
                "RSET", "NOOP" -> reply("250 OK")
                "QUIT" -> {
                    reply("221 Bye")
                    return
                }
                else -> reply("502 not implemented")
            }
        }
    }

    override fun close() {
        socket.close()
        worker.join(5_000)
    }
}
