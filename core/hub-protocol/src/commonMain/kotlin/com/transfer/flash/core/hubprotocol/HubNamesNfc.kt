package com.transfer.flash.core.hubprotocol

/**
 * Normalises [input] using Unicode Canonical Decomposition followed by Canonical Composition (NFC).
 */
internal expect fun normalizeNfc(input: String): String
