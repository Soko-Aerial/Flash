package com.transfer.flash.core.hubprotocol

import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.hubprotocol.certs.EcdsaVerifier
import com.transfer.flash.core.hubprotocol.rest.OrgListingEntryDto
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A real P-256 signature over a listing entry, pinned, plus every field mutated against a fresh key (§8.1 tests). */
@OptIn(FlashInternalApi::class)
class OrgListingSignatureJvmTest {

    private object Jdk : EcdsaVerifier {
        override fun verify(publicKeySpki: ByteArray, data: ByteArray, signature: ByteArray): Boolean = try {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKeySpki))
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update(data)
                verify(signature)
            }
        } catch (_: Exception) {
            false
        }
    }

    private val entry = OrgListingEntryDto(
        slug = "acme", name = "Acme Ltd", description = "Builders of things.", hubUrl = "https://flash.example/o/acme",
        rootFingerprint = "AB".repeat(32), logoSha256 = null, issuedAtMs = 1_700_000_000_000L,
    )

    @Test
    fun aPinnedSignatureVerifiesUnderItsKeyOnly() {
        // Made once with openssl (`dgst -sha256 -sign`) over the pinned canonical bytes; the private key was not kept.
        val spki = Base64.getDecoder().decode(
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEbO/jbBK3iB4ZXvRpDdByl+iGt37I3y8KAhN1isXc1oCwraN1IUPnQQ+fPXpEQKEI3GKHzAbxENbiwbatQOpk9Q==",
        )
        val signed = entry.copy(signature = "MEUCIQC+z9bb5kU3crQLI4VnO2PdMWxerp9xngDlPUrLvOeBUgIgZXRq/6HDNr9zCejxuAMKZjhx4p5t+YK16VyQRLs57zY=")
        assertTrue(signed.verify(Jdk, spki))
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        assertFalse(signed.verify(Jdk, other.public.encoded))
    }

    @Test
    fun everyFieldMutatedBreaksTheSignature() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        fun sign(e: OrgListingEntryDto) = e.copy(
            signature = Base64.getEncoder().encodeToString(
                Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(e.canonicalBytes()); sign() },
            ),
        )
        val withLogo = sign(entry.copy(logoSha256 = "0123456789abcdef".repeat(4)))
        assertTrue(withLogo.verify(Jdk, pair.public.encoded))
        val mutants = listOf(
            withLogo.copy(slug = "acmf", hubUrl = "https://flash.example/o/acmf"),
            withLogo.copy(name = "Acme Ltd."),
            withLogo.copy(description = "Builders of things"),
            withLogo.copy(hubUrl = "https://flash.example.org/o/acme"),
            withLogo.copy(rootFingerprint = "AC" + "AB".repeat(31)),
            withLogo.copy(logoSha256 = "1123456789abcdef" + "0123456789abcdef".repeat(3)),
            withLogo.copy(logoSha256 = null),
            withLogo.copy(issuedAtMs = withLogo.issuedAtMs + 1),
            withLogo.copy(signature = "AAAA"),
        )
        mutants.forEach { assertFalse(it.verify(Jdk, pair.public.encoded), it.toString()) }
    }
}
