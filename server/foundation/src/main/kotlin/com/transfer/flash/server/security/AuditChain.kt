package com.transfer.flash.server.security

import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * The hash of one link of a hash-chained audit log, shared by the hub's `AuditLogger` and the master's audit (M3, §7.3:
 * "reuse the function, do not copy it"). Moved out of `AuditLogger` unchanged.
 */
object AuditChain {
    const val GENESIS_HASH: String = "0000000000000000000000000000000000000000000000000000000000000000"

    /** Hash form written by this build. Version 1 is the original `a|b|c` text form, still verified for old rows. */
    const val VERSION: Int = 2

    fun hash(version: Int, prevHash: String, timestampMs: Long, actor: String, action: String, details: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        if (version <= 1) {
            digest.update("$prevHash|$timestampMs|$actor|$action|$details".toByteArray(Charsets.UTF_8))
        } else {
            // Version 2: a tag, then every field as a 4-byte big-endian length and its UTF-8 bytes. No separator to forge.
            fun field(text: String) {
                val bytes = text.toByteArray(Charsets.UTF_8)
                digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
                digest.update(bytes)
            }
            field("flash-audit-chain-v2")
            field(prevHash)
            field(timestampMs.toString())
            field(actor)
            field(action)
            field(details)
        }
        return digest.digest().toHex()
    }
}
