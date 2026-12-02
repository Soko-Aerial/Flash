package com.transfer.flash.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AndroidIdentityNamesTest {
    @Test
    fun theDefaultIdentityUsesTheOriginalNamesExactly() {
        val n = AndroidIdentityNames.of(null)
        assertEquals("flash_identity", n.identityPrefs)
        assertEquals("flash_ws_pairing", n.trustPrefs)
        assertEquals("flash_enterprise_trust", n.enterprisePrefs)
        assertEquals("flash_db_secure", n.dbSecurePrefs)
        assertEquals("flash_db_passphrase_key", n.dbKeyAlias)
        assertEquals("flash_identity", n.identityAlias)
        assertEquals("flash_trust_policy", n.trustPolicyPrefs)
        assertEquals("flash.db", n.databaseName)
        assertEquals("flash_settings.preferences_pb", n.settingsFile)
        assertEquals("hub-revocations", n.hubRevocationsDir)
    }

    @Test
    fun aNamespaceMovesEveryName() {
        val legacy = AndroidIdentityNames.of(null)
        val a = AndroidIdentityNames.of("alice")
        val b = AndroidIdentityNames.of("bob")
        val legacyAll = legacy.allPrefs + legacy.allKeyAliases + listOf(legacy.databaseName, legacy.settingsFile, legacy.hubRevocationsDir)
        val aAll = a.allPrefs + a.allKeyAliases + listOf(a.databaseName, a.settingsFile, a.hubRevocationsDir)
        val bAll = b.allPrefs + b.allKeyAliases + listOf(b.databaseName, b.settingsFile, b.hubRevocationsDir)
        assertTrue(aAll.none { it in legacyAll }, "$aAll")
        assertTrue(aAll.none { it in bAll })
        assertTrue(aAll.all { a.suffix.removePrefix("_") in it })
        assertEquals(aAll, (AndroidIdentityNames.of("alice").let { it.allPrefs + it.allKeyAliases + listOf(it.databaseName, it.settingsFile, it.hubRevocationsDir) }))
    }
}
