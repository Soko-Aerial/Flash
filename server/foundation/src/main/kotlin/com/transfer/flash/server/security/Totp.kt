package com.transfer.flash.server.security

import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * RFC 6238 TOTP (HMAC-SHA1, 30 s steps, 6 digits), shared by the hub console (`AdminAuthService`) and the master console
 * (M3). Moved out of `AdminAuthService` unchanged; the service keeps its methods and delegates here.
 */
object Totp {
    const val STEP_SECONDS: Long = 30L
    const val DIGITS: Int = 6

    /** A new 160-bit secret as base32 (RFC 4226 §4 recommends 160 bits). */
    fun newSecret(random: SecureRandom): String = encodeBase32(ByteArray(20).also(random::nextBytes))

    fun code(secretBase32: String, timeSeconds: Long, stepSeconds: Long = STEP_SECONDS, digits: Int = DIGITS): String {
        val keyBytes = decodeBase32(secretBase32)
        val counter = timeSeconds / stepSeconds
        val counterBytes = ByteArray(8)
        var v = counter
        for (i in 7 downTo 0) {
            counterBytes[i] = (v and 0xff).toByte()
            v = v ushr 8
        }

        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
        val hash = mac.doFinal(counterBytes)

        val offset = hash[hash.size - 1].toInt() and 0x0f
        val binary = ((hash[offset].toInt() and 0x7f) shl 24) or
            ((hash[offset + 1].toInt() and 0xff) shl 16) or
            ((hash[offset + 2].toInt() and 0xff) shl 8) or
            (hash[offset + 3].toInt() and 0xff)

        var modulo = 1
        repeat(digits) { modulo *= 10 }
        return (binary % modulo).toString().padStart(digits, '0')
    }

    /** The 30 s step number whose code equals [code] within +-[window] steps of [timeSeconds], or null. */
    fun matchStep(secretBase32: String, code: String, timeSeconds: Long, window: Int = 1): Long? {
        val sanitized = code.trim()
        if (sanitized.length != DIGITS || !sanitized.all { it.isDigit() }) return null
        var found: Long? = null
        for (offset in -window..window) {
            val stepTime = timeSeconds + (offset * STEP_SECONDS)
            val expected = code(secretBase32, stepTime)
            // No early exit: every window position is compared in constant time.
            if (MessageDigest.isEqual(sanitized.toByteArray(), expected.toByteArray())) found = stepTime / STEP_SECONDS
        }
        return found
    }

    fun otpAuthUri(account: String, secretBase32: String, issuer: String = "Flash"): String {
        val label = URLEncoder.encode("$issuer:$account", Charsets.UTF_8).replace("+", "%20")
        return "otpauth://totp/$label?secret=$secretBase32&issuer=${URLEncoder.encode(issuer, Charsets.UTF_8)}"
    }
}
