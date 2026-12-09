package com.transfer.flash.server.master

import com.transfer.flash.server.auth.KeyFiles
import com.transfer.flash.server.security.KeyFileException
import com.transfer.flash.server.security.SecureFiles
import java.nio.file.Path
import java.security.PrivateKey

/**
 * The master's listing signing key (MASTER-MULTITENANT-PLAN §7.1, §8.1): the pair `master-init` writes. The app builds in
 * its public half (§11.1), so `serve-master` must never make a new one: a missing or damaged key stops the master.
 */
object ListingKey {
    /** Loads the private half of [dataDir]'s listing key pair, checking that the pair matches and is owner-only. */
    fun load(dataDir: Path): PrivateKey {
        val priv = dataDir.resolve(MasterCommands.LISTING_PRIV)
        val pub = dataDir.resolve(MasterCommands.LISTING_PUB)
        val pair = try {
            KeyFiles.loadPair(priv, pub)
        } catch (e: KeyFileException) {
            throw MasterSetupException("The listing key in $dataDir cannot be used: ${e.message}. Restore it from backup.", e)
        } ?: throw MasterSetupException(
            "$priv is missing. Run `server master-init --data $dataDir` once, or restore the listing key from backup.",
        )
        if (!SecureFiles.isOwnerOnly(priv)) {
            throw MasterSetupException("$priv can be read by other users. Restrict it to the master's account (chmod 600) and start again.")
        }
        return pair.private
    }
}
