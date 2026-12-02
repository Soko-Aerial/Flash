@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.core.engine.trust.PolicyTrustLedger
import java.io.File
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

/** [PolicyTrustLedger] in `trust-policy.properties` beside `trust.properties`: one key per policy-trusted id. */
internal class DesktopPolicyTrustLedger(private val file: File) : PolicyTrustLedger {
    private val lock = Any()
    private val ids = ConcurrentHashMap.newKeySet<String>()

    init {
        if (file.isFile) {
            runCatching {
                val props = Properties()
                file.inputStream().use { props.load(it) }
                props.stringPropertyNames().filter { it.startsWith(PREFIX) }.forEach { ids += it.removePrefix(PREFIX) }
            }
        }
    }

    override fun contains(deviceId: String): Boolean = deviceId in ids

    override fun add(deviceId: String) {
        if (ids.add(deviceId)) persist()
    }

    override fun remove(deviceId: String) {
        if (ids.remove(deviceId)) persist()
    }

    override fun all(): Set<String> = ids.toSet()

    private fun persist() = synchronized(lock) {
        runCatching {
            file.parentFile?.mkdirs()
            val props = Properties()
            ids.forEach { props.setProperty(PREFIX + it, "1") }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { props.store(it, "Flash host trust policy: device ids it trusted") }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private companion object {
        const val PREFIX = "policy."
    }
}
