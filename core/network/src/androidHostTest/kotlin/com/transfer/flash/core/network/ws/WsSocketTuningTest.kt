package com.transfer.flash.core.network.ws

import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit and loopback tests for P0-3 WebSocket socket tuning (`TCP_NODELAY = true` and 1 MiB
 * `SO_SNDBUF` / `SO_RCVBUF` requests across [WsSocketTuning], [WsTransferClient], and
 * [WsTransferServer]).
 */
class WsSocketTuningTest {

    private class RecordingSocket(
        private val failTcpNoDelay: Boolean = false,
        private val failSendBuffer: Boolean = false,
        private val failReceiveBuffer: Boolean = false,
    ) : Socket() {
        var recordedTcpNoDelay: Boolean? = null
        var recordedSendBufferSize: Int? = null
        var recordedReceiveBufferSize: Int? = null

        override fun setTcpNoDelay(on: Boolean) {
            if (failTcpNoDelay) throw SocketException("TCP_NODELAY rejected")
            recordedTcpNoDelay = on
        }

        override fun getTcpNoDelay(): Boolean = recordedTcpNoDelay ?: false

        override fun setSendBufferSize(size: Int) {
            if (failSendBuffer) throw SocketException("SO_SNDBUF rejected")
            recordedSendBufferSize = size
        }

        override fun getSendBufferSize(): Int = recordedSendBufferSize ?: 0

        override fun setReceiveBufferSize(size: Int) {
            if (failReceiveBuffer) throw SocketException("SO_RCVBUF rejected")
            recordedReceiveBufferSize = size
        }

        override fun getReceiveBufferSize(): Int = recordedReceiveBufferSize ?: 0

        override fun getInputStream(): InputStream {
            throw AssertionError("Socket tuning must never touch plain input streams (TLS clean-boundary rule)")
        }

        override fun getOutputStream(): OutputStream {
            throw AssertionError("Socket tuning must never touch plain output streams (TLS clean-boundary rule)")
        }
    }

    private class RecordingServerSocket(
        private val failReceiveBuffer: Boolean = false,
    ) : ServerSocket() {
        var recordedReceiveBufferSize: Int? = null

        override fun setReceiveBufferSize(size: Int) {
            if (failReceiveBuffer) throw SocketException("ServerSocket SO_RCVBUF rejected")
            recordedReceiveBufferSize = size
        }

        override fun getReceiveBufferSize(): Int = recordedReceiveBufferSize ?: 0
    }

    private val noOpListener = object : WsConnection.Listener {
        override suspend fun onTextMessage(connection: WsConnection, text: String) = Unit
        override suspend fun onBinaryMessage(connection: WsConnection, data: ByteArray) = Unit
        override fun onConnectionClosed(connection: WsConnection, reason: String) = Unit
    }

    @Test
    fun `tuneServerSocketBeforeBind requests 1 MiB receive buffer`() {
        RecordingServerSocket().use { serverSocket ->
            WsSocketTuning.tuneServerSocketBeforeBind(serverSocket)
            assertEquals(1024 * 1024, serverSocket.recordedReceiveBufferSize)
        }
    }

    @Test
    fun `tuneServerSocketBeforeBind ignores SocketException gracefully`() {
        RecordingServerSocket(failReceiveBuffer = true).use { serverSocket ->
            WsSocketTuning.tuneServerSocketBeforeBind(serverSocket)
            assertNull(serverSocket.recordedReceiveBufferSize)
        }
    }

    @Test
    fun `tuneClientSocketBeforeConnect requests 1 MiB buffers without touching streams`() {
        val socket = RecordingSocket()
        WsSocketTuning.tuneClientSocketBeforeConnect(socket)
        assertEquals(1024 * 1024, socket.recordedSendBufferSize)
        assertEquals(1024 * 1024, socket.recordedReceiveBufferSize)
    }

    @Test
    fun `tuneConnectedClientSocket enables tcpNoDelay without touching streams`() {
        val socket = RecordingSocket()
        WsSocketTuning.tuneConnectedClientSocket(socket)
        assertEquals(true, socket.recordedTcpNoDelay)
    }

    @Test
    fun `tuneAcceptedSocket enables tcpNoDelay and requests 1 MiB buffers`() {
        val socket = RecordingSocket()
        WsSocketTuning.tuneAcceptedSocket(socket)
        assertEquals(true, socket.recordedTcpNoDelay)
        assertEquals(1024 * 1024, socket.recordedSendBufferSize)
        assertEquals(1024 * 1024, socket.recordedReceiveBufferSize)
    }

    @Test
    fun `SocketException on send buffer does not block tcpNoDelay or receive buffer`() {
        val clientSocket = RecordingSocket(failSendBuffer = true)
        WsSocketTuning.tuneClientSocketBeforeConnect(clientSocket)
        assertNull(clientSocket.recordedSendBufferSize)
        assertEquals(1024 * 1024, clientSocket.recordedReceiveBufferSize)

        val acceptedSocket = RecordingSocket(failSendBuffer = true)
        WsSocketTuning.tuneAcceptedSocket(acceptedSocket)
        assertEquals(true, acceptedSocket.recordedTcpNoDelay)
        assertNull(acceptedSocket.recordedSendBufferSize)
        assertEquals(1024 * 1024, acceptedSocket.recordedReceiveBufferSize)
    }

    @Test
    fun `SocketException on receive buffer or tcpNoDelay does not abort remaining tuning`() {
        val failRcv = RecordingSocket(failReceiveBuffer = true)
        WsSocketTuning.tuneAcceptedSocket(failRcv)
        assertEquals(true, failRcv.recordedTcpNoDelay)
        assertEquals(1024 * 1024, failRcv.recordedSendBufferSize)
        assertNull(failRcv.recordedReceiveBufferSize)

        val failNoDelay = RecordingSocket(failTcpNoDelay = true)
        WsSocketTuning.tuneAcceptedSocket(failNoDelay)
        assertNull(failNoDelay.recordedTcpNoDelay)
        assertEquals(1024 * 1024, failNoDelay.recordedSendBufferSize)
        assertEquals(1024 * 1024, failNoDelay.recordedReceiveBufferSize)
    }

    @Test(timeout = 15_000L)
    fun `loopback client and accepted server sockets enable tcpNoDelay and tune buffers`() = runBlocking {
        val acceptedRef = AtomicReference<WsConnection>()
        val acceptedLatch = CountDownLatch(1)
        val server = WsTransferServer(
            connectionListener = noOpListener,
            onConnection = { conn ->
                acceptedRef.set(conn)
                conn.start()
                acceptedLatch.countDown()
            },
        )
        var clientConn: WsConnection? = null
        try {
            val port = server.start(preferredPort = 0)
            assertTrue("server must bind an ephemeral port", port > 0)
            assertTrue("listening ServerSocket must have positive SO_RCVBUF", server.serverReceiveBufferSize > 0)

            val client = WsTransferClient(context = null, connectionListener = noOpListener)
            clientConn = client.connect("127.0.0.1", port)
            clientConn.start()

            assertTrue("server should accept loopback connection", acceptedLatch.await(5, TimeUnit.SECONDS))
            val serverConn = acceptedRef.get()!!

            assertTrue("client socket must enable TCP_NODELAY", clientConn.isTcpNoDelayEnabled)
            assertTrue("accepted server socket must enable TCP_NODELAY", serverConn.isTcpNoDelayEnabled)
            assertTrue("client socket must have positive SO_SNDBUF", clientConn.socketSendBufferSize > 0)
            assertTrue("client socket must have positive SO_RCVBUF", clientConn.socketReceiveBufferSize > 0)
            assertTrue("accepted server socket must have positive SO_SNDBUF", serverConn.socketSendBufferSize > 0)
            assertTrue("accepted server socket must have positive SO_RCVBUF", serverConn.socketReceiveBufferSize > 0)
        } finally {
            clientConn?.close("test complete")
            acceptedRef.get()?.close("test complete")
            server.stop()
        }
    }
}
