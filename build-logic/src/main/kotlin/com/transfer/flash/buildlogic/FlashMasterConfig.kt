package com.transfer.flash.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * The organisation-list server built into an app (MASTER-MULTITENANT-PLAN M7 decision 1), read and checked once for both
 * the Android and the desktop build.
 *
 * - `flashMasterUrl` (or `FLASH_MASTER_URL`): empty, or `https://host[:port]` with no path, query, fragment or trailing slash.
 * - `flashMasterListingSpki` (or `FLASH_MASTER_LISTING_SPKI`): empty, or standard Base64 of the listing key's
 *   uncompressed P-256 SubjectPublicKeyInfo (the master prints it as `listingKeySpki` on `/api/v1/info`).
 * - Both empty (a build with no list: every list entry point is hidden, invite links still work) or both set.
 *
 * The app checks the same values again at start (`MasterEndpoint.parse`), so a bad value can never reach a device
 * silently; this check makes the build fail with the reason instead.
 */
public object FlashMasterConfig {
    public data class Values(val url: String, val listingSpki: String)

    public fun read(providers: ProviderFactory): Values = validate(
        providers.gradleProperty("flashMasterUrl").orElse(providers.environmentVariable("FLASH_MASTER_URL")).orElse("").get(),
        providers.gradleProperty("flashMasterListingSpki").orElse(providers.environmentVariable("FLASH_MASTER_LISTING_SPKI")).orElse("").get(),
    )

    public fun validate(rawUrl: String, rawKey: String): Values {
        val url = rawUrl.trim()
        val key = rawKey.trim()
        if (url.isEmpty() != key.isEmpty()) {
            throw GradleException("flashMasterUrl and flashMasterListingSpki must both be set or both be empty")
        }
        if (url.isEmpty()) return Values("", "")
        if (!ORIGIN.matches(url)) {
            throw GradleException("flashMasterUrl must be https://host[:port] with no path, query or trailing slash, was '$url'")
        }
        val bytes = try {
            Base64.getDecoder().decode(key)
        } catch (e: IllegalArgumentException) {
            throw GradleException("flashMasterListingSpki is not standard Base64", e)
        }
        val ec = try {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes)) as ECPublicKey
        } catch (e: Exception) {
            throw GradleException("flashMasterListingSpki is not an EC SubjectPublicKeyInfo", e)
        }
        if (ec.params.curve.field.fieldSize != 256 || !ec.encoded.contentEquals(bytes) || bytes.size != P256_SPKI_BYTES) {
            throw GradleException("flashMasterListingSpki must be an uncompressed P-256 key (91 bytes of SubjectPublicKeyInfo)")
        }
        return Values(url, key)
    }

    private val ORIGIN = Regex("""https://[A-Za-z0-9.-]+(?::[0-9]{1,5})?""")
    private const val P256_SPKI_BYTES = 91
}

/** Writes `flash-master.properties` (keys `url`, `listingSpki`) for the desktop app to read at start. */
@CacheableTask
public abstract class FlashMasterPropertiesTask : DefaultTask() {
    @get:Input
    public abstract val url: Property<String>

    @get:Input
    public abstract val listingSpki: Property<String>

    @get:OutputDirectory
    public abstract val outputDir: DirectoryProperty

    @TaskAction
    public fun write() {
        val values = FlashMasterConfig.validate(url.get(), listingSpki.get())
        val dir = outputDir.get().asFile
        dir.mkdirs()
        // Plain key=value lines need no escaping: neither value holds a backslash, colon-free key or newline, and only the
        // first '=' separates, so Base64 padding stays in the value.
        dir.resolve(FILE_NAME).writeText("url=${values.url}\nlistingSpki=${values.listingSpki}\n", Charsets.UTF_8)
    }

    public companion object {
        public const val FILE_NAME: String = "flash-master.properties"
    }
}
