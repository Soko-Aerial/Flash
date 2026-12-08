package com.transfer.flash.server.auth

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.security.KeyFileException
import com.transfer.flash.server.security.SecureFiles
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.KeyPair
import java.security.SecureRandom
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** PKCS#8 / SPKI key files, written and loaded fail-closed. */
object KeyFiles {
    private const val EC = "EC"

    fun writePair(privFile: Path, pubFile: Path, pair: KeyPair) {
        // Back up whatever is being replaced BEFORE the first write (a rotate must never destroy the only copy).
        SecureFiles.backup(privFile)
        SecureFiles.backup(pubFile)
        SecureFiles.writeOwnerOnly(privFile, Base64.getEncoder().encode(pair.private.encoded))
        SecureFiles.writeOwnerOnly(pubFile, Base64.getEncoder().encode(pair.public.encoded))
    }

    /**
     * Loads a key pair. Returns null ONLY when both files are absent. Any other situation that is not a clean,
     * matching pair throws [KeyFileException].
     */
    fun loadPair(privFile: Path, pubFile: Path): KeyPair? {
        val hasPriv = Files.exists(privFile)
        val hasPub = Files.exists(pubFile)
        if (!hasPriv && !hasPub) return null
        if (!hasPriv || !hasPub) {
            throw KeyFileException(
                "key pair is incomplete (${privFile.fileName}: $hasPriv, ${pubFile.fileName}: $hasPub); " +
                    "restore it from backup, the hub will not generate a replacement",
            )
        }
        val pair = try {
            val kf = KeyFactory.getInstance(EC)
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(Files.readString(privFile).trim())))
            val pub = kf.generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(Files.readString(pubFile).trim())))
            KeyPair(pub, priv)
        } catch (e: Exception) {
            throw KeyFileException(
                "key file ${privFile.fileName} / ${pubFile.fileName} is unreadable or corrupt; the hub will not generate a replacement",
                e,
            )
        }
        if (!matches(pair)) {
            throw KeyFileException("public key ${pubFile.fileName} does not belong to private key ${privFile.fileName}")
        }
        return pair
    }

    /** True when [pair]'s halves belong together (sign with the private key, verify with the public key). */
    fun matches(pair: KeyPair): Boolean {
        val probe = ByteArray(32).also(SecureRandom()::nextBytes)
        val sig = try {
            java.security.Signature.getInstance(FlashCrypto.ECDSA_SIGNATURE_ALGORITHM).run {
                initSign(pair.private)
                update(probe)
                sign()
            }
        } catch (_: Exception) {
            return false
        }
        return FlashCrypto.verifySignature(pair.public.encoded, probe, sig)
    }
}

/**
 * Pass-phrase protection for the OFFLINE root key (SEC-04): PBKDF2-HMAC-SHA256 (>= 600 000 iterations) derives an
 * AES-256-GCM key. The envelope is plain text so a human can see what a file is: `FLASH-ROOT-KEY-V1` and four lines.
 */
object RootKeyFile {
    const val MIN_ITERATIONS: Int = 600_000
    private const val MAGIC = "FLASH-ROOT-KEY-V1"
    private val random = SecureRandom()

    fun encrypt(pkcs8: ByteArray, passphrase: CharArray, iterations: Int = MIN_ITERATIONS): ByteArray {
        require(iterations >= MIN_ITERATIONS) { "at least $MIN_ITERATIONS PBKDF2 iterations are required" }
        require(passphrase.size >= 8) { "the root key pass-phrase must be at least 8 characters" }
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val key = derive(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(MAGIC.encodeToByteArray())
        val ct = cipher.doFinal(pkcs8)
        val b64 = Base64.getEncoder()
        return "$MAGIC\n$iterations\n${b64.encodeToString(salt)}\n${b64.encodeToString(nonce)}\n${b64.encodeToString(ct)}\n".encodeToByteArray()
    }

    fun isEncrypted(bytes: ByteArray): Boolean = bytes.decodeToString().startsWith(MAGIC)

    /** Decrypts an envelope; a wrong pass-phrase or a tampered file throws [KeyFileException]. */
    fun decrypt(envelope: ByteArray, passphrase: CharArray): ByteArray {
        val lines = envelope.decodeToString().trim().lines()
        if (lines.size != 5 || lines[0] != MAGIC) throw KeyFileException("not a Flash encrypted root key file")
        return try {
            val iterations = lines[1].toInt()
            if (iterations < MIN_ITERATIONS) throw KeyFileException("encrypted root key uses a weak KDF ($iterations iterations)")
            val b64 = Base64.getDecoder()
            val key = derive(passphrase, b64.decode(lines[2]), iterations)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, b64.decode(lines[3])))
            cipher.updateAAD(MAGIC.encodeToByteArray())
            cipher.doFinal(b64.decode(lines[4]))
        } catch (e: KeyFileException) {
            throw e
        } catch (e: Exception) {
            throw KeyFileException("wrong pass-phrase or corrupt encrypted root key", e)
        }
    }

    private fun derive(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(passphrase, salt, iterations, 256)).encoded
}
