package com.transfer.flash.server.relay

/**
 * A transport-shaped group envelope. The relay tests here and in the runtime do not open the encrypted payload. In the
 * messaging test fixtures since M2b, because runtime tests (e2e, directory) build the same envelope (ADR-400).
 */
fun testGroupEnvelope(group: String, sender: String, cipherBytes: Int = 48): String {
    val encoder = java.util.Base64.getUrlEncoder().withoutPadding()
    fun encode(text: String) = encoder.encodeToString(text.encodeToByteArray())
    fun bytes(size: Int) = encoder.encodeToString(ByteArray(size))
    return listOf("1", encode(group), "1", encode("key"), encode(sender), encode("GROUP"),
        bytes(12), bytes(cipherBytes), bytes(64)).joinToString(".")
}
