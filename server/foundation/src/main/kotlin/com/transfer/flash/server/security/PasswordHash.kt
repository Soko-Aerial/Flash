package com.transfer.flash.server.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PBKDF2-HMAC-SHA256 password hashes in the versioned form `pbkdf2-sha256$<iterations>$<saltHex>$<hashHex>`, shared by the
 * hub console (`AdminAuthService`) and the master console (M3). Moved out of `AdminAuthService` unchanged. The legacy
 * `saltHex:hashHex` form (100 000 iterations) still verifies.
 */
object PasswordHash {
    const val SCHEME: String = "pbkdf2-sha256"
    const val ITERATIONS: Int = 600_000
    const val LEGACY_ITERATIONS: Int = 100_000
    const val SALT_LENGTH_BYTES: Int = 16
    const val KEY_LENGTH_BITS: Int = 256

    private val random = SecureRandom()

    fun newSalt(): ByteArray = ByteArray(SALT_LENGTH_BYTES).also(random::nextBytes)

    fun hash(password: String, salt: ByteArray = newSalt(), iterations: Int = ITERATIONS): String {
        val hash = pbkdf2(password, salt, iterations)
        return "$SCHEME\$$iterations\$${salt.toHex()}\$${hash.toHex()}"
    }

    /** Verifies [password] against the versioned form or the legacy `saltHex:hashHex` (100 000 iterations). */
    fun verify(password: String, stored: String): Boolean {
        return try {
            if (stored.startsWith("$SCHEME\$")) {
                val parts = stored.split('$')
                if (parts.size != 4) return false
                val iterations = parts[1].toIntOrNull() ?: return false
                if (iterations < 1 || iterations > 10_000_000) return false
                MessageDigest.isEqual(parts[3].hexToBytes(), pbkdf2(password, parts[2].hexToBytes(), iterations))
            } else {
                val parts = stored.split(":")
                if (parts.size != 2) return false
                MessageDigest.isEqual(parts[1].hexToBytes(), pbkdf2(password, parts[0].hexToBytes(), LEGACY_ITERATIONS))
            }
        } catch (_: Exception) {
            false
        }
    }

    /** True for a legacy hash or one made with fewer than [iterations]. */
    fun needsUpgrade(stored: String, iterations: Int): Boolean {
        if (!stored.startsWith("$SCHEME\$")) return true
        val used = stored.split('$').getOrNull(1)?.toIntOrNull() ?: return true
        return used < iterations
    }

    private fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
