package com.transfer.flash

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * PERS-R-006 (docs/testing/BUSINESS-RULES.md): trust state, sealed keys, the device identity, the wrapped database
 * passphrase and the SQLCipher database never leave the device through Auto Backup or device transfer (audit S4,
 * 2026-09-23). The manifest has `allowBackup="true"`, so these two XML files are the only thing standing between the
 * keys and a cloud backup; a deleted `<exclude>` line would pass every other test.
 *
 * The required set is written out here as literals from the audit, not read from the files.
 *
 * Written 2026-12-10 without a build (TQ Stage 4). Status WRITTEN until it has run and been mutation-checked
 * (mutation: delete `<exclude domain="sharedpref" path="." />` from the device-transfer section).
 */
class BackupExclusionRulesTest {

    private fun repoFile(relativePath: String): File {
        val base = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, relativePath).isFile }
        return File(base, relativePath)
    }

    /** The `domain:path` pairs excluded directly under [section] (or under the root when [section] is null). */
    private fun excludes(relativePath: String, section: String?): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(repoFile(relativePath))
        val parent: Element = if (section == null) {
            doc.documentElement
        } else {
            val nodes = doc.getElementsByTagName(section)
            assertEquals("exactly one <$section> in $relativePath", 1, nodes.length)
            nodes.item(0) as Element
        }
        val out = mutableSetOf<String>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && node.tagName == "exclude") {
                out += node.getAttribute("domain") + ":" + node.getAttribute("path")
            }
        }
        return out
    }

    private val keysAndDatabase = setOf("sharedpref:.", "database:.")
    private val deviceProtected = setOf("device_sharedpref:.", "device_database:.")
    private val appFiles = setOf("file:logs", "file:swarm", "file:FlashReceived", "file:sent")

    @Test
    fun `cloud backup on Android 12 and later excludes keys, database, received files and logs`() {
        val got = excludes("app/src/main/res/xml/data_extraction_rules.xml", "cloud-backup")
        val missing = (keysAndDatabase + deviceProtected + appFiles + "external:.") - got
        assertTrue("cloud-backup is missing $missing", missing.isEmpty())
    }

    @Test
    fun `device transfer on Android 12 and later excludes keys and database`() {
        val got = excludes("app/src/main/res/xml/data_extraction_rules.xml", "device-transfer")
        val missing = (keysAndDatabase + deviceProtected + appFiles) - got
        assertTrue("device-transfer is missing $missing", missing.isEmpty())
    }

    @Test
    fun `Auto Backup on Android 11 and lower excludes keys, database and received files`() {
        val got = excludes("app/src/main/res/xml/backup_rules.xml", null)
        val missing = (keysAndDatabase + appFiles + "external:.") - got
        assertTrue("full-backup-content is missing $missing", missing.isEmpty())
    }

    @Test
    fun `the manifest points at both rule files`() {
        val manifest = repoFile("app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
    }
}
