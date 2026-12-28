@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.engine

import com.transfer.flash.core.engine.store.KeystorePassphraseProvider
import com.transfer.flash.core.enterprise.AndroidPreferencesEnterpriseTrustStore
import com.transfer.flash.core.persistence.db.FlashDatabase
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.identity.AndroidPreferencesIdentityStore
import com.transfer.flash.core.security.trust.AndroidPreferencesTrustStore

/** Device ids a host trust policy trusted (FlashTrustPolicy), so it may take back only those. */
internal const val TRUST_POLICY_PREFS = "flash_trust_policy"

/**
 * Every per-identity storage name `Flash.create` uses, for one [FlashConfig.identityNamespace].
 * The default namespace (null) gives the original names, byte for byte, so existing installs keep
 * their identity. The keystore seal key for trust secrets is shared: it holds no identity.
 */
internal class AndroidIdentityNames private constructor(val suffix: String) {
    val identityPrefs = AndroidPreferencesIdentityStore.PREFERENCES_NAME + suffix
    val trustPrefs = AndroidPreferencesTrustStore.PREFERENCES_NAME + suffix
    val enterprisePrefs = AndroidPreferencesEnterpriseTrustStore.PREFS_NAME + suffix
    val dbSecurePrefs = KeystorePassphraseProvider.PREFS + suffix
    val dbKeyAlias = KeystorePassphraseProvider.KEY_ALIAS + suffix
    val identityAlias = FlashCrypto.IDENTITY_KEY_ALIAS + suffix
    val trustPolicyPrefs = TRUST_POLICY_PREFS + suffix
    val databaseName = if (suffix.isEmpty()) FlashDatabase.DATABASE_NAME else "flash$suffix.db"
    val settingsFile = "flash_settings$suffix.preferences_pb"
    val hubRevocationsDir = "hub-revocations$suffix"

    val allPrefs: List<String> get() = listOf(identityPrefs, trustPrefs, enterprisePrefs, dbSecurePrefs, trustPolicyPrefs)
    val allKeyAliases: List<String> get() = listOf(identityAlias, dbKeyAlias)

    companion object {
        fun of(namespace: String?): AndroidIdentityNames = AndroidIdentityNames(FlashIdentityNamespace.suffix(namespace))
    }
}
