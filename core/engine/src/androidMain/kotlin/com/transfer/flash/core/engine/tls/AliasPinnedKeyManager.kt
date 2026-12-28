package com.transfer.flash.core.engine.tls

import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/**
 * TLS key manager that offers exactly one key: the engine's identity.
 *
 * `KeyManagerFactory.init(AndroidKeyStore)` hands TLS every key in the app's keystore, so a host's own
 * EC key, or a second Flash identity, could be presented instead of this engine's, and the peer would
 * then pin the wrong key. This offers only [alias], and only for a key type its key can serve.
 */
internal class AliasPinnedKeyManager(
    private val alias: String,
    private val privateKey: PrivateKey,
    private val chain: Array<X509Certificate>,
) : X509ExtendedKeyManager() {

    /** `EC` (ECDHE_ECDSA and TLS 1.3) or `EC_EC`; never another algorithm's slot. */
    private fun serves(keyType: String?): Boolean {
        if (keyType == null) return false
        val algorithm = privateKey.algorithm
        return keyType.equals(algorithm, ignoreCase = true) || keyType.equals("${algorithm}_$algorithm", ignoreCase = true)
    }

    private fun servesAny(keyTypes: Array<out String>?): Boolean = keyTypes?.any(::serves) == true

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
        if (serves(keyType)) arrayOf(alias) else null

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
        if (serves(keyType)) arrayOf(alias) else null

    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
        if (servesAny(keyType)) alias else null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? =
        if (serves(keyType)) alias else null

    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
        if (servesAny(keyType)) alias else null

    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
        if (serves(keyType)) alias else null

    override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
        if (alias == this.alias) chain.copyOf() else null

    override fun getPrivateKey(alias: String?): PrivateKey? =
        if (alias == this.alias) privateKey else null
}
