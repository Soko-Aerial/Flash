@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.rest.HubRestCodec
import kotlinx.serialization.Serializable

/**
 * The one join request this device has waiting (§11.2, D-2: one organisation at a time). [pollToken] is a secret: whoever
 * holds it can read the request's status and, once accepted, its enrolment token. Its stores seal it at rest.
 */
@FlashInternalApi
@Serializable
public data class PendingOrgJoin(
    val masterUrl: String,
    val slug: String,
    val orgName: String,
    val hubUrl: String,
    val rootFingerprint: String,
    val requestId: String,
    val pollToken: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    /** 64 lower hex of the organisation's logo when it had one, so the waiting card can show it from the cache. */
    val logoSha256: String? = null,
) {
    override fun toString(): String = "PendingOrgJoin(slug=$slug, requestId=${requestId.take(8)}, pollToken=redacted)"

    @FlashInternalApi
    public companion object {
        public fun encode(join: PendingOrgJoin): ByteArray = HubRestCodec.encode(join).encodeToByteArray()

        /** The record in [bytes], or null when they are not one (a truncated or foreign file). */
        public fun decode(bytes: ByteArray): PendingOrgJoin? =
            runCatching { HubRestCodec.decodeOrNull<PendingOrgJoin>(bytes.decodeToString()) }.getOrNull()
                ?.takeIf { it.requestId.isNotBlank() && it.pollToken.isNotBlank() && it.hubUrl.isNotBlank() }
    }
}

/**
 * Where the waiting request is kept across restarts (§11.2). Implementations seal the record at rest (Android
 * Keystore, desktop `IdentityKeyVault`), because the plain enterprise trust store is not encrypted on either host.
 *
 * [get] never throws: a record that cannot be opened (a restored backup on another device, a wiped keystore, a damaged
 * file) is reported as none and removed, so the person can send a new request instead of being stuck.
 */
@FlashInternalApi
public interface PendingOrgJoinStore {
    public suspend fun get(): PendingOrgJoin?

    /** Replaces the record. Throws when it cannot be written, so the caller never believes an unsaved request is kept. */
    public suspend fun put(join: PendingOrgJoin)

    public suspend fun clear()
}

/** A [PendingOrgJoinStore] in memory: tests, and a host whose sealed storage is unavailable. */
@FlashInternalApi
public class MemoryPendingOrgJoinStore(initial: PendingOrgJoin? = null) : PendingOrgJoinStore {
    private var record: PendingOrgJoin? = initial

    override suspend fun get(): PendingOrgJoin? = record

    override suspend fun put(join: PendingOrgJoin) {
        record = join
    }

    override suspend fun clear() {
        record = null
    }
}
