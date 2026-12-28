package com.transfer.flash.core.enterprise.orgs

import android.content.Context
import android.content.SharedPreferences
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.security.trust.KeystoreSecretSealer
import com.transfer.flash.core.security.trust.SecretSealer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [PendingOrgJoinStore] for Android. The record (with its poll token) is sealed by its own non-exportable AES-256-GCM key in
 * AndroidKeystore ([KEY_ALIAS]) and only the sealed form is written, to its own preferences file ([PREFS_NAME]); every
 * preferences file is excluded from backup (`backup_rules.xml`, `data_extraction_rules.xml`). This is stronger than the
 * plain enterprise trust store on purpose (MASTER-MULTITENANT-PLAN §15, M7 explain-back decision 4).
 *
 * A record that cannot be opened (the keystore key is gone after a reset or a restore onto another phone) is reported as
 * none and, after [UNREADABLE_LIMIT] launches in a row that could not open it, removed, so the person can send a new
 * request. F-05: a single failure is not taken as "the key is gone": a busy or restarting keystore fails the same way.
 */
@FlashInternalApi
public class AndroidPendingOrgJoinStore(
    private val preferences: SharedPreferences,
    private val sealer: SecretSealer,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PendingOrgJoinStore {

    public constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        KeystoreSecretSealer(KEY_ALIAS),
    )

    override suspend fun get(): PendingOrgJoin? = withContext(ioDispatcher) {
        val sealed = preferences.getString(KEY_RECORD, null) ?: return@withContext null
        val join = openOnce(sealed) ?: run {
            kotlinx.coroutines.delay(RETRY_DELAY_MS)
            openOnce(sealed)
        }
        if (join == null) {
            val failures = preferences.getInt(KEY_UNREADABLE_COUNT, 0) + 1
            FlashProbe.emit(OrgJoinFlow.PROBE, "step", "store", "result", "unreadable", "count", failures)
            if (failures >= UNREADABLE_LIMIT) {
                preferences.edit().remove(KEY_RECORD).remove(KEY_UNREADABLE_COUNT).commit()
            } else {
                preferences.edit().putInt(KEY_UNREADABLE_COUNT, failures).commit()
            }
        } else if (preferences.contains(KEY_UNREADABLE_COUNT)) {
            preferences.edit().remove(KEY_UNREADABLE_COUNT).commit()
        }
        join
    }

    override suspend fun put(join: PendingOrgJoin): Unit = withContext(ioDispatcher) {
        val plain = PendingOrgJoin.encode(join)
        val sealed = try {
            sealer.seal(plain)
        } finally {
            plain.fill(0)
        }
        check(preferences.edit().putString(KEY_RECORD, sealed).remove(KEY_UNREADABLE_COUNT).commit()) { "could not write the join request" }
    }

    override suspend fun clear(): Unit = withContext(ioDispatcher) {
        check(preferences.edit().remove(KEY_RECORD).remove(KEY_UNREADABLE_COUNT).commit()) { "could not remove the join request" }
    }

    /** True when a sealed request is stored, without opening it (the background poll asks this before starting Flash). */
    public fun hasRecord(): Boolean = preferences.contains(KEY_RECORD)

    private fun openOnce(sealed: String): PendingOrgJoin? {
        val plain = runCatching { sealer.open(sealed) }.getOrNull() ?: return null
        return try {
            runCatching { PendingOrgJoin.decode(plain) }.getOrNull()
        } finally {
            plain.fill(0)
        }
    }

    public companion object {
        /** F-05: launches in a row that could not open the record before it is treated as lost. */
        internal const val UNREADABLE_LIMIT: Int = 3
        private const val RETRY_DELAY_MS: Long = 250L
        private const val KEY_UNREADABLE_COUNT: String = "unreadable_count"
        public const val PREFS_NAME: String = "flash_org_join"
        public const val KEY_ALIAS: String = "flash_org_join_wrap_v1"
        private const val KEY_RECORD = "pending_v1"
    }
}
