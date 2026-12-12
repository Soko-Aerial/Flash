package com.transfer.flash.server.mail

import com.transfer.flash.server.security.SecretFileException
import com.transfer.flash.server.security.SecureFiles
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** §10.6.1: `FLASH_SMTP_*`. No host means mail is off; a wrong value stops the master with a sentence. */
class MailConfigTest {

    private val base = mapOf("FLASH_SMTP_HOST" to "smtp.example.com", "FLASH_SMTP_FROM" to "Flash <no-reply@example.com>")

    private fun passwordFile(text: String): String {
        val file = Files.createTempDirectory("flash-smtp").resolve("smtp-password")
        Files.writeString(file, text)
        SecureFiles.restrictToOwner(file)
        return file.toString()
    }

    @Test
    fun noHostMeansMailIsOff() {
        assertNull(MailConfig.fromEnvironment(emptyMap()))
        assertNull(MailConfig.fromEnvironment(mapOf("FLASH_SMTP_HOST" to "  ", "FLASH_SMTP_FROM" to "x@example.com")))
    }

    @Test
    fun theDefaultsAreStartTlsOn587AndTlsOn465() {
        val starttls = MailConfig.fromEnvironment(base)!!
        assertEquals(SmtpSecurity.STARTTLS, starttls.security)
        assertEquals(587, starttls.port)
        assertNull(starttls.user)
        val tls = MailConfig.fromEnvironment(base + ("FLASH_SMTP_SECURITY" to "TLS"))!!
        assertEquals(SmtpSecurity.TLS, tls.security)
        assertEquals(465, tls.port)
        assertEquals(2525, MailConfig.fromEnvironment(base + ("FLASH_SMTP_PORT" to "2525"))!!.port)
        assertEquals("no-reply@example.com", starttls.from.address)
    }

    @Test
    fun aWrongValueIsRefusedWithItsName() {
        assertTrue(assertFailsWith<IllegalArgumentException> { MailConfig.fromEnvironment(base + ("FLASH_SMTP_SECURITY" to "plain")) }.message!!.contains("FLASH_SMTP_SECURITY"))
        assertTrue(assertFailsWith<IllegalArgumentException> { MailConfig.fromEnvironment(base + ("FLASH_SMTP_PORT" to "70000")) }.message!!.contains("FLASH_SMTP_PORT"))
        assertTrue(assertFailsWith<IllegalArgumentException> { MailConfig.fromEnvironment(mapOf("FLASH_SMTP_HOST" to "smtp.example.com")) }.message!!.contains("FLASH_SMTP_FROM"))
        assertTrue(assertFailsWith<IllegalArgumentException> { MailConfig.fromEnvironment(base + ("FLASH_SMTP_FROM" to "not an address")) }.message!!.contains("FLASH_SMTP_FROM"))
        assertTrue(assertFailsWith<IllegalArgumentException> { MailConfig.fromEnvironment(base + ("FLASH_SMTP_USER" to "flash")) }.message!!.contains("go together"))
    }

    @Test
    fun thePasswordComesFromAnOwnerOnlyFileAndIsNeverPrinted() {
        val config = MailConfig.fromEnvironment(base + mapOf("FLASH_SMTP_USER" to "flash", "FLASH_SMTP_PASSWORD_FILE" to passwordFile("s3cret-smtp\n")))!!
        assertEquals("s3cret-smtp", config.password())
        assertFalse(config.toString().contains("s3cret"))
        assertFailsWith<SecretFileException> {
            MailConfig.fromEnvironment(base + mapOf("FLASH_SMTP_USER" to "flash", "FLASH_SMTP_PASSWORD_FILE" to passwordFile("   ")))
        }
        assertFailsWith<SecretFileException> {
            MailConfig.fromEnvironment(base + mapOf("FLASH_SMTP_USER" to "flash", "FLASH_SMTP_PASSWORD_FILE" to "/no/such/file"))
        }
    }
}
