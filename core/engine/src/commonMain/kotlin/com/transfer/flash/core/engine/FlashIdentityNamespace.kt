package com.transfer.flash.core.engine

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.security.crypto.FlashFingerprint

/** Maps [FlashConfig.identityNamespace] to the storage-name suffix both platforms use. */
@FlashInternalApi
public object FlashIdentityNamespace {
    /** 16 lowercase hex chars of SHA-256 of [namespace]: stable, file-name safe, and not the raw value. */
    public fun hash(namespace: String): String {
        require(namespace.isNotBlank()) { "identityNamespace must not be blank" }
        val digest = FlashFingerprint.fingerprint(namespace.encodeToByteArray())
        return digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }.take(HASH_CHARS)
    }

    /** "" for the default (null) namespace, otherwise `_<hash>`. */
    public fun suffix(namespace: String?): String = if (namespace == null) "" else "_" + hash(namespace)

    private const val HASH_CHARS = 16
}
