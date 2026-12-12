package com.transfer.flash.server.security

// Moved from `admin/AdminAuthService.kt` in M3 (MASTER-MULTITENANT-PLAN §15, M3 explain-back) so the master's console login
// reuses the same encoders, TOTP and password hashing as the hub's console. Bodies unchanged.

private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

fun encodeBase32(data: ByteArray): String {
    if (data.isEmpty()) return ""
    val out = StringBuilder((data.size * 8 + 4) / 5)
    var buffer = 0
    var bitsLeft = 0
    for (b in data) {
        buffer = (buffer shl 8) or (b.toInt() and 0xff)
        bitsLeft += 8
        while (bitsLeft >= 5) {
            bitsLeft -= 5
            val index = (buffer shr bitsLeft) and 0x1f
            out.append(BASE32_ALPHABET[index])
        }
    }
    if (bitsLeft > 0) {
        val index = (buffer shl (5 - bitsLeft)) and 0x1f
        out.append(BASE32_ALPHABET[index])
    }
    return out.toString()
}

/** Strict RFC 4648 base32: only A-Z and 2-7 (padding and case tolerated by the caller), no skipped characters. */
fun isStrictBase32(text: String): Boolean = text.isNotEmpty() && text.all { it in BASE32_ALPHABET }

fun decodeBase32(base32: String): ByteArray {
    val clean = base32.trim().uppercase().replace("=", "")
    require(isStrictBase32(clean)) { "Invalid base32 text" }
    val out = ArrayList<Byte>()
    var buffer = 0
    var bitsLeft = 0
    for (char in clean) {
        val index = BASE32_ALPHABET.indexOf(char)
        buffer = (buffer shl 5) or index
        bitsLeft += 5
        if (bitsLeft >= 8) {
            bitsLeft -= 8
            out.add(((buffer shr bitsLeft) and 0xff).toByte())
        }
    }
    return out.toByteArray()
}

fun ByteArray.toHex(): String {
    val hexChars = "0123456789abcdef"
    val result = StringBuilder(size * 2)
    for (b in this) {
        val i = b.toInt() and 0xff
        result.append(hexChars[i shr 4])
        result.append(hexChars[i and 0x0f])
    }
    return result.toString()
}

fun String.hexToBytes(): ByteArray {
    val len = length
    require(len % 2 == 0) { "Hex string must have an even length" }
    val data = ByteArray(len / 2)
    var i = 0
    while (i < len) {
        val high = Character.digit(this[i], 16)
        val low = Character.digit(this[i + 1], 16)
        require(high != -1 && low != -1) { "Invalid hex character in string" }
        data[i / 2] = ((high shl 4) + low).toByte()
        i += 2
    }
    return data
}
