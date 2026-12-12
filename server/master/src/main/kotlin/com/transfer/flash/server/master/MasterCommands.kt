package com.transfer.flash.server.master

import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.server.auth.KeyFiles
import com.transfer.flash.server.auth.generateEcKeyPair
import com.transfer.flash.server.auth.sha256FingerprintHex
import com.transfer.flash.server.auth.toBase64Spki
import com.transfer.flash.server.security.SecureFiles
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/** Where a master command asks the operator. The runtime wires it to the terminal; tests script it. */
interface MasterPrompt {
    val out: PrintStream

    /** A secret typed without echo; null when there is no terminal or the operator gave up. */
    fun secret(prompt: String): CharArray?

    /** A line typed with echo; null at end of input. */
    fun line(prompt: String): String?
}

/**
 * The master's one-off commands (MASTER-MULTITENANT-PLAN §7.1). `serve-master` is in [MasterServer]. The runtime's `Main`
 * dispatches to these and maps a [MasterSetupException] to exit code 1.
 */
object MasterCommands {
    const val LISTING_PRIV: String = "master-listing.pk8"
    const val LISTING_PUB: String = "master-listing.pub"

    /** The audit actor of `master-debug-renew`. */
    const val DEBUG_ACTOR: String = "debug-cli"

    /**
     * `server master-init --data <dir>`: creates the directory owner-only, the master key and the listing key pair, and prints the
     * listing key for the app build (§11.1). Refuses when any of the files exists, so it can never replace a live key.
     */
    fun init(dataDir: Path, out: PrintStream) {
        val existing = listOf(MasterKek.FILE_NAME, LISTING_PRIV, LISTING_PUB).map(dataDir::resolve).filter { Files.exists(it) }
        if (existing.isNotEmpty()) {
            throw MasterSetupException("Refusing to initialise: ${existing.joinToString { it.fileName.toString() }} already exist in $dataDir.")
        }
        Files.createDirectories(dataDir)
        SecureFiles.restrictDirectory(dataDir)
        MasterKek.create(dataDir)
        val listing = FlashCrypto.generateEcKeyPair()
        KeyFiles.writePair(dataDir.resolve(LISTING_PRIV), dataDir.resolve(LISTING_PUB), listing)
        val spki = listing.toBase64Spki()
        out.println("Master initialised in ${dataDir.toAbsolutePath()}")
        out.println("  ${MasterKek.FILE_NAME}        the master key. Back it up apart from the database: without it no organisation's keys can be read.")
        out.println("  $LISTING_PRIV  the organisation list signing key (owner-only)")
        out.println("Listing key (Base64 SPKI, for the app build):")
        out.println("  $spki")
        out.println("Listing key SHA-256 fingerprint:")
        out.println("  ${FlashCrypto.sha256FingerprintHex(spki)}")
        out.println("Next: server master-admin-add --data ${dataDir.toAbsolutePath()} --username <name>")
    }

    /**
     * `server master-admin-add --username <u>`: a password typed twice and an authenticator confirmed with one code. Nothing is
     * stored until the code matches, so an administrator can never be created without a working authenticator (D-5).
     */
    fun addAdmin(auth: MasterAuth, audit: MasterAudit, username: String, prompt: MasterPrompt): Boolean {
        if (!MasterAuth.isValidUsername(username)) {
            prompt.out.println("${MasterAuth.USERNAME_RULE}. Nothing was saved.")
            return false
        }
        if (auth.exists(username)) {
            prompt.out.println("A master administrator named ${username.trim()} already exists. To replace a lost authenticator use --reset-totp.")
            return false
        }
        val password = prompt.secret("Password (12 to 128 characters): ") ?: return cancelled(prompt)
        val again = prompt.secret("Password again: ") ?: return cancelled(prompt)
        try {
            if (!password.contentEquals(again)) {
                prompt.out.println("The two passwords differ. Nothing was saved.")
                return false
            }
            if (password.size !in MasterAuth.MIN_PASSWORD_CHARS..MasterAuth.MAX_PASSWORD_CHARS) {
                prompt.out.println("The password must be ${MasterAuth.MIN_PASSWORD_CHARS} to ${MasterAuth.MAX_PASSWORD_CHARS} characters. Nothing was saved.")
                return false
            }
            val secret = confirmAuthenticator(auth, username, prompt) ?: return false
            auth.createAdmin(username, password, secret)
            audit.record("console", "master.admin.add", "admin:${username.trim()}")
            prompt.out.println("Master administrator ${username.trim()} created.")
            return true
        } finally {
            password.fill(' ')
            again.fill(' ')
        }
    }

    /**
     * `server master-debug-renew --org <slug>` (MASTER-MULTITENANT-PLAN §12.3, M8 decision 2): renews [slug]'s delegation now,
     * as the daily renewer does when one is due, so a test can see devices take a new serial without waiting 60 days. The
     * runtime refuses it unless the server was built as a debug build. True when renewed; otherwise the reason is printed.
     */
    fun debugRenew(store: MasterStore, renewer: DelegationRenewer, slug: String, out: PrintStream): Boolean {
        val org = store.orgBySlug(slug)
        if (org == null) {
            out.println("There is no organisation '$slug'.")
            return false
        }
        if (org.status != OrgStatus.ACTIVE && org.status != OrgStatus.SUSPENDED) {
            out.println("'$slug' is ${org.status.db}: only an active or suspended organisation has a delegation to renew.")
            return false
        }
        val cert = try {
            renewer.renew(org, DEBUG_ACTOR)
        } catch (e: IllegalStateException) {
            out.println("'$slug' could not be renewed: ${e.message}")
            return false
        } catch (e: java.io.IOException) {
            out.println("'$slug' could not be renewed: ${e.message ?: e.javaClass.simpleName}")
            return false
        }
        out.println("Renewed '$slug': serial ${cert.serial}, valid to ${java.time.Instant.ofEpochMilli(cert.validTo)}.")
        return true
    }

    /** `server master-admin-add --reset-totp --username <u>`: the password proves it is the owner; then a new authenticator. */
    fun resetTotp(auth: MasterAuth, audit: MasterAudit, username: String, prompt: MasterPrompt): Boolean {
        val password = prompt.secret("Password of ${username.trim()}: ") ?: return cancelled(prompt)
        try {
            val secret = confirmAuthenticator(auth, username, prompt) ?: return false
            if (!auth.resetTotp(username, password, secret)) {
                prompt.out.println("Wrong username or password. Nothing was changed.")
                return false
            }
            audit.record("console", "master.admin.reset_totp", "admin:${username.trim()}")
            prompt.out.println("The authenticator of ${username.trim()} was replaced and its sessions were ended.")
            return true
        } finally {
            password.fill(' ')
        }
    }

    private fun confirmAuthenticator(auth: MasterAuth, username: String, prompt: MasterPrompt): String? {
        val secret = auth.newTotpSecret()
        prompt.out.println("Add this to an authenticator app (scan it as a QR code, or type the secret):")
        prompt.out.println("  ${auth.otpAuthUri(username.trim(), secret)}")
        prompt.out.println("  secret: $secret")
        repeat(3) {
            val code = prompt.line("Code from the authenticator: ") ?: return null.also { cancelled(prompt) }
            if (auth.codeMatches(secret, code)) return secret
            prompt.out.println("That code does not match. Check the time on the phone and try again.")
        }
        prompt.out.println("Three wrong codes. Nothing was saved.")
        return null
    }

    private fun cancelled(prompt: MasterPrompt): Boolean {
        prompt.out.println("Cancelled. Nothing was saved.")
        return false
    }
}
