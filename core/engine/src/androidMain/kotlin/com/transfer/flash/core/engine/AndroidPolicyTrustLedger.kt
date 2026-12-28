package com.transfer.flash.core.engine

import android.content.SharedPreferences
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.engine.trust.PolicyTrustLedger

/** [PolicyTrustLedger] in its own SharedPreferences file: one boolean key per policy-trusted device id. */
@FlashInternalApi
internal class AndroidPolicyTrustLedger(private val prefs: SharedPreferences) : PolicyTrustLedger {
    override fun contains(deviceId: String): Boolean = prefs.getBoolean(KEY_PREFIX + deviceId, false)

    override fun add(deviceId: String) {
        prefs.edit().putBoolean(KEY_PREFIX + deviceId, true).apply()
    }

    override fun remove(deviceId: String) {
        prefs.edit().remove(KEY_PREFIX + deviceId).apply()
    }

    override fun all(): Set<String> =
        prefs.all.keys.filter { it.startsWith(KEY_PREFIX) }.map { it.removePrefix(KEY_PREFIX) }.toSet()

    private companion object {
        const val KEY_PREFIX = "policy_"
    }
}
