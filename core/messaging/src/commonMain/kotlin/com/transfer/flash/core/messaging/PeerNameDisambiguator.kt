@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.core.messaging

import com.transfer.flash.core.common.annotation.FlashInternalApi

/**
 * Presentation-layer disambiguator for peer lists (People, Nearby, group members) when two or more
 * distinct device IDs share the same displayed name (Phase 4 step 6).
 *
 * Appends `" (<4-char suffix>)"` (e.g. `"Sam (a1f3)"`) ONLY when two or more distinct device IDs
 * in the list share a name; unique names are left untouched. Never mutates persisted data.
 */
@FlashInternalApi
public object PeerNameDisambiguator {

    /**
     * Computes the 4-character lowercase suffix for a peer using the last 4 hex characters of
     * [fingerprint] when available, or falling back to the last 4 characters of [deviceId].
     */
    public fun suffixFor(deviceId: String, fingerprint: String? = null): String {
        if (!fingerprint.isNullOrBlank()) {
            val hex = fingerprint
                .filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
                .takeLast(4)
                .lowercase()
            if (hex.length == 4) return hex
            val alnum = fingerprint
                .filter { it.isLetterOrDigit() }
                .takeLast(4)
                .lowercase()
            if (alnum.isNotEmpty()) return alnum
        }
        val idAlnum = deviceId
            .filter { it.isLetterOrDigit() }
            .takeLast(4)
            .lowercase()
        return idAlnum.ifEmpty { deviceId.takeLast(4).lowercase() }
    }

    /** Eight characters of the device id, used only when two short suffixes in one name group are equal. */
    private fun wideSuffix(deviceId: String): String {
        val alnum = deviceId.filter { it.isLetterOrDigit() }.lowercase()
        return (alnum.ifEmpty { deviceId.lowercase() }).takeLast(8)
    }

    /**
     * Returns a map from device ID to presentation display name for [items], appending the 4-char
     * suffix ONLY to entries whose trimmed, case-insensitive name is shared by more than one
     * distinct device ID.
     */
    public fun <T> disambiguateMap(
        items: List<T>,
        deviceIdOf: (T) -> String,
        nameOf: (T) -> String,
        fingerprintOf: (T) -> String? = { null },
    ): Map<String, String> {
        if (items.size <= 1) {
            return items.associate { deviceIdOf(it) to nameOf(it) }
        }
        val idsByNormalizedName = HashMap<String, MutableSet<String>>(items.size)
        for (item in items) {
            val trimmed = nameOf(item).trim()
            if (trimmed.isEmpty()) continue
            idsByNormalizedName.getOrPut(trimmed.lowercase()) { HashSet(2) }.add(deviceIdOf(item))
        }
        // MSG-05 (review 2026-12-17): two colliding names whose fingerprints share their last four hex digits got the same
        // suffix. Within a name group, a suffix that repeats is widened to the full device id tail until the labels differ.
        val suffixes = HashMap<String, String>(items.size)
        for (item in items) {
            val trimmed = nameOf(item).trim()
            if (trimmed.isNotEmpty() && (idsByNormalizedName[trimmed.lowercase()]?.size ?: 0) > 1) {
                suffixes[deviceIdOf(item)] = suffixFor(deviceIdOf(item), fingerprintOf(item))
            }
        }
        for (ids in idsByNormalizedName.values) {
            if (ids.size < 2) continue
            val repeated = ids.groupBy { suffixes[it] }.values.filter { it.size > 1 }.flatten()
            for (id in repeated) suffixes[id] = "${suffixes[id]}·${wideSuffix(id)}"
        }
        val out = LinkedHashMap<String, String>(items.size)
        for (item in items) {
            val id = deviceIdOf(item)
            val rawName = nameOf(item)
            val suffix = suffixes[id]
            out[id] = if (suffix != null) "${rawName.trim()} ($suffix)" else rawName
        }
        return out
    }

    /**
     * Maps [items] to presentation items with duplicate names disambiguated via [applyName].
     * Unique entries are returned unmodified without calling [applyName].
     */
    public fun <T> disambiguate(
        items: List<T>,
        deviceIdOf: (T) -> String,
        nameOf: (T) -> String,
        fingerprintOf: (T) -> String? = { null },
        applyName: (T, String) -> T,
    ): List<T> {
        if (items.size <= 1) return items
        val resolved = disambiguateMap(items, deviceIdOf, nameOf, fingerprintOf)
        return items.map { item ->
            val rawName = nameOf(item)
            val updated = resolved[deviceIdOf(item)] ?: rawName
            if (updated == rawName) item else applyName(item, updated)
        }
    }
}
