@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.enterprise.orgs

import android.content.SharedPreferences
import com.transfer.flash.core.security.trust.SecretSealer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidPendingOrgJoinStoreTest {
    private val prefs = MapPreferences()
    private var keyGone = false

    /** Hex "sealing" with a marker: proves only the sealed form is written, and models a keystore key that is gone. */
    private val sealer = object : SecretSealer {
        override fun seal(plain: ByteArray): String = "sealed:" + plain.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

        override fun open(sealed: String): ByteArray? {
            if (keyGone || !sealed.startsWith("sealed:")) return null
            return sealed.removePrefix("sealed:").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }
    }
    private val store = AndroidPendingOrgJoinStore(prefs, sealer, Dispatchers.Unconfined)
    private val join = PendingOrgJoin(
        "https://flash.example", "acme", "Acme", "https://flash.example/o/acme", TestMaster.FINGERPRINT,
        "REQUESTREQUESTREQUEST1", "poll-secret-token", 1L, 2L, "c".repeat(64),
    )

    @Test
    fun aRecordIsStoredSealedAndReadBack() = runTest {
        assertNull(store.get())
        assertFalse(store.hasRecord())
        store.put(join)
        assertTrue(store.hasRecord())
        val stored = prefs.values.values.single() as String
        assertTrue(stored.startsWith("sealed:"))
        assertFalse(stored.contains("poll-secret-token"))
        assertEquals(join, store.get())
        store.clear()
        assertTrue(prefs.values.isEmpty())
        assertFalse(store.hasRecord())
    }

    // F-05 (review 2026-12-17): a keystore that fails once (locked, restarting, StrongBox busy) must not lose the request.
    @Test
    fun aTransientKeystoreFailureKeepsTheRequest() = runTest {
        store.put(join)
        keyGone = true
        assertNull(store.get())
        assertTrue(store.hasRecord(), "kept after one failed launch")
        keyGone = false
        assertEquals(join, store.get())
        assertEquals(1, prefs.values.size, "the failure count was reset")
    }

    @Test
    fun aRecordWhoseKeyIsGoneIsNoneAndRemovedAfterThreeLaunches() = runTest {
        store.put(join)
        keyGone = true
        repeat(2) {
            assertNull(store.get())
            assertTrue(store.hasRecord())
        }
        assertNull(store.get())
        assertTrue(prefs.values.isEmpty())
    }

    /** Just the parts of [SharedPreferences] the store uses: strings, remove, commit. */
    private class MapPreferences : SharedPreferences {
        val values = mutableMapOf<String, Any?>()

        override fun getString(key: String?, defValue: String?): String? = values[key] as String? ?: defValue
        override fun contains(key: String?): Boolean = key in values
        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as Int? ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = mutableMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()
            override fun putString(key: String, value: String?) = apply { changes[key] = value }
            override fun remove(key: String) = apply { removed += key }
            override fun commit(): Boolean {
                removed.forEach(values::remove)
                values.putAll(changes)
                return true
            }
            override fun apply() {
                commit()
            }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { changes[key] = values }
            override fun putInt(key: String, value: Int) = apply { changes[key] = value }
            override fun putLong(key: String, value: Long) = apply { changes[key] = value }
            override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
            override fun clear() = apply { removed += values.keys }
        }
    }
}
