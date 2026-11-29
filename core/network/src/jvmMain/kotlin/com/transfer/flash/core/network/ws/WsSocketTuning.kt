package com.transfer.flash.core.network.ws

import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

/**
 * DESKTOP DUPLICATE of `androidMain`'s [WsSocketTuning] — byte-identical apart from this note.
 * D1 = Option B forbids a shared JVM tier, so JDK-bound plumbing is duplicated per target
 * (CONVENTIONS.md R5 amendment). Do NOT edit one copy without the other.
 *
 * TCP socket tuning shared by [WsTransferClient] and [WsTransferServer] (P0-3).
 *
 * Mirrors `DataChannelClient` / `DataChannelServer`:
 * - `TCP_NODELAY = true` eliminates Nagle + delayed-ACK stalls on small WS control/ACK frames
 *   and TLS/HTTP upgrade handshakes.
 * - 1 MiB `SO_SNDBUF` / `SO_RCVBUF` gives the kernel room for high-BDP LAN / Wi-Fi Direct links;
 *   setting `SO_RCVBUF` before `bind` / `connect` lets TCP advertise an appropriately scaled
 *   receive window during the SYN / SYN-ACK handshake.
 *
 * Buffer-size requests are OS hints and may be clamped or rejected with [SocketException] on
 * constrained kernels; each buffer option is guarded independently so a rejection never blocks
 * `TCP_NODELAY` or aborts the connection. None of these calls touch socket I/O streams, keeping
 * the TLS pre-wrap clean-boundary invariant intact.
 */
internal object WsSocketTuning {

    /** Target TCP send/receive buffer size (1 MiB), matching the dedicated data-channel sockets. */
    const val SOCKET_BUFFER_BYTES: Int = 1024 * 1024

    private const val TAG = "WS"

    /**
     * Requests a 1 MiB receive buffer on an unbound [ServerSocket] BEFORE `bind(...)` so accepted
     * connections inherit a scaled TCP receive window during SYN-ACK.
     */
    fun tuneServerSocketBeforeBind(serverSocket: ServerSocket) {
        try {
            serverSocket.receiveBufferSize = SOCKET_BUFFER_BYTES
        } catch (error: SocketException) {
            WsLog.d(TAG, "ServerSocket receiveBufferSize=$SOCKET_BUFFER_BYTES ignored: ${error.message}")
        }
    }

    /**
     * Requests 1 MiB send/receive buffers on an outbound [Socket] BEFORE `connect(...)` so the
     * initial SYN advertises a scaled TCP receive window.
     */
    fun tuneClientSocketBeforeConnect(socket: Socket) {
        applySendBufferSize(socket)
        applyReceiveBufferSize(socket)
    }

    /**
     * Disables Nagle's algorithm on a connected outbound [Socket] before TLS or HTTP upgrade
     * handshake bytes are exchanged.
     */
    fun tuneConnectedClientSocket(socket: Socket) {
        applyTcpNoDelay(socket)
    }

    /**
     * Applies `TCP_NODELAY = true` and 1 MiB send/receive buffers on a newly accepted server
     * [Socket] before TLS wrapping or HTTP upgrade parsing.
     */
    fun tuneAcceptedSocket(socket: Socket) {
        applyTcpNoDelay(socket)
        applySendBufferSize(socket)
        applyReceiveBufferSize(socket)
    }

    private fun applyTcpNoDelay(socket: Socket) {
        try {
            socket.tcpNoDelay = true
        } catch (error: SocketException) {
            WsLog.w(TAG, "Socket tcpNoDelay=true failed: ${error.message}", error)
        }
    }

    private fun applySendBufferSize(socket: Socket) {
        try {
            socket.sendBufferSize = SOCKET_BUFFER_BYTES
        } catch (error: SocketException) {
            WsLog.d(TAG, "Socket sendBufferSize=$SOCKET_BUFFER_BYTES ignored: ${error.message}")
        }
    }

    private fun applyReceiveBufferSize(socket: Socket) {
        try {
            socket.receiveBufferSize = SOCKET_BUFFER_BYTES
        } catch (error: SocketException) {
            WsLog.d(TAG, "Socket receiveBufferSize=$SOCKET_BUFFER_BYTES ignored: ${error.message}")
        }
    }
}
