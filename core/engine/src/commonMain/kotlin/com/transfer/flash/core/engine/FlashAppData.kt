package com.transfer.flash.core.engine

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.protocol.Base64
import com.transfer.flash.core.common.protocol.FlashTextFraming
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.security.crypto.E2eFrameCodec
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Host-defined messages over Flash's peer sessions (opt-in, [FlashConfig.enableAppData]).
 *
 * The host picks a short [type] and the payload format; Flash only carries the bytes to and from
 * **trusted** peers, over the session's pinned TLS connection, and inside Flash's end-to-end layer
 * (`FLASH_SEC`) when a pairing session key exists. There is no outbox, retry or delivery receipt: a
 * host that needs store-and-forward keeps its own queue and resends.
 *
 * Wire compatibility: peers that enabled it advertise the `ad1` capability. A peer without it
 * (any older Flash) would silently drop these frames, so [send] refuses such a peer up front.
 */
public interface FlashAppData {
    /**
     * Messages from trusted peers, in arrival order per session. No replay: collect from engine start,
     * because a message that arrives while nothing collects is not kept. A slow collector is buffered
     * (the oldest messages drop past the buffer).
     */
    public val inbound: SharedFlow<FlashAppDataMessage>

    /** True when [peerId] is trusted, connected and understands app-data messages. */
    public fun supports(peerId: String): Boolean

    /**
     * Sends one message. False when [supports] is false, [type] or [payload] is invalid (see
     * [FlashAppDataLimits]), or the write failed. True means handed to the session, not delivered.
     */
    public suspend fun send(peerId: String, type: String, payload: ByteArray): Boolean
}

/** One inbound app-data message. [payload] is the sender's bytes, unchanged. */
public class FlashAppDataMessage(
    public val fromDeviceId: String,
    public val type: String,
    public val payload: ByteArray,
    public val receivedAtMs: Long,
)

/** Limits [FlashAppData.send] enforces. */
public object FlashAppDataLimits {
    /** Largest payload per message: well under the transport's frame cap once Base64 and encryption are added. */
    public const val MAX_PAYLOAD_BYTES: Int = 192 * 1024

    /** Allowed message types: 1-32 of `a-z`, `0-9`, `.`, `_`, `-`. */
    public val TYPE_PATTERN: Regex = Regex("[a-z0-9._-]{1,32}")
}

/** The `FLASH_APPD` text frame. */
@FlashInternalApi
public object AppDataCodec {
    public const val PREFIX: String = "FLASH_APPD"

    /** Capability token advertised by a peer that enabled app data. */
    public const val FEATURE: String = "ad1"

    private const val KEY_TYPE = "type"
    private const val KEY_PAYLOAD = "payload"

    public fun matches(text: String): Boolean = text.startsWith("$PREFIX ") || text == PREFIX

    public fun encode(type: String, payload: ByteArray): String? {
        if (!FlashAppDataLimits.TYPE_PATTERN.matches(type)) return null
        if (payload.size > FlashAppDataLimits.MAX_PAYLOAD_BYTES) return null
        return FlashTextFraming.encodeFields(PREFIX, KEY_TYPE to type, KEY_PAYLOAD to Base64.encode(payload))
    }

    /** The type and payload, or null when malformed or over the limits. */
    public fun decode(text: String): Pair<String, ByteArray>? {
        val fields = FlashTextFraming.parseFields(text, PREFIX) ?: return null
        val type = fields[KEY_TYPE]?.takeIf { FlashAppDataLimits.TYPE_PATTERN.matches(it) } ?: return null
        val payload = fields[KEY_PAYLOAD]?.let { runCatching { Base64.decode(it) }.getOrNull() } ?: return null
        if (payload.size > FlashAppDataLimits.MAX_PAYLOAD_BYTES) return null
        return type to payload
    }
}

/**
 * The engine's [FlashAppData]: transport-agnostic, so the Android and desktop engines share it.
 *
 * @param sendText writes one text frame on the peer's live session; false when there is none.
 */
@FlashInternalApi
public class DefaultFlashAppData(
    private val isTrusted: (peerId: String) -> Boolean,
    private val peerFeatures: (peerId: String) -> Set<String>,
    private val sessionKey: (peerId: String) -> ByteArray?,
    private val sendText: suspend (peerId: String, text: String) -> Boolean,
    private val nowMs: () -> Long = { SystemTimeSource.nowMs() },
) : FlashAppData {

    private val _inbound = MutableSharedFlow<FlashAppDataMessage>(
        extraBufferCapacity = INBOUND_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val inbound: SharedFlow<FlashAppDataMessage> = _inbound.asSharedFlow()

    override fun supports(peerId: String): Boolean = isTrusted(peerId) && AppDataCodec.FEATURE in peerFeatures(peerId)

    override suspend fun send(peerId: String, type: String, payload: ByteArray): Boolean {
        if (!supports(peerId)) return false
        val plain = AppDataCodec.encode(type, payload) ?: return false
        val key = sessionKey(peerId)
        val wire = if (key != null) E2eFrameCodec.encryptToWireFrame(plain, key) else plain
        return runCatching { sendText(peerId, wire) }
            .onFailure { FlashLog.w(TAG, "App data send failed peer=$peerId type=$type", it) }
            .getOrDefault(false)
    }

    /**
     * Router hook, called with the frame after `FLASH_SEC` decryption. True when [plainText] is an
     * app-data frame (consumed, including dropped ones), false when it is not one.
     */
    public fun onInboundText(peerId: String, plainText: String): Boolean {
        if (!AppDataCodec.matches(plainText)) return false
        if (!isTrusted(peerId)) {
            FlashLog.w(TAG, "App data from untrusted peer $peerId dropped")
            return true
        }
        val (type, payload) = AppDataCodec.decode(plainText) ?: run {
            FlashLog.w(TAG, "Malformed app data from $peerId dropped")
            return true
        }
        _inbound.tryEmit(FlashAppDataMessage(peerId, type, payload, nowMs()))
        return true
    }

    private companion object {
        const val TAG = "FlashAppData"
        const val INBOUND_BUFFER = 1024
    }
}
