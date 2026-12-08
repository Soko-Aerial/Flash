package com.transfer.flash.server

import com.transfer.flash.server.security.SecureFiles
import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.storage.ServerDatabase
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

private val log = LoggerFactory.getLogger("com.transfer.flash.server.HubDatabase")

/** The environment variable that may carry the database password directly (a startup warning prefers the file). */
internal const val DB_PASSWORD_ENV: String = "FLASH_DB_PASSWORD"

/**
 * Opens the hub's PostgreSQL database from [config] (MASTER-MULTITENANT-PLAN §5.2, ADR-394). Refuses to start, with a
 * [HubStartupException], when `FLASH_DB_URL` is missing or is not `jdbc:postgresql:`, when the role is missing, or when
 * no password is given. The password comes from `FLASH_DB_PASSWORD_FILE` (a file other users can not read), or from
 * `FLASH_DB_PASSWORD` with a warning. The log names only the host and the database, never the password or URL parameters.
 */
internal fun openHubDatabase(config: ServerConfig, env: Map<String, String> = System.getenv()): ServerDatabase {
    val url = config.dbUrl?.takeIf { it.isNotBlank() }
        ?: throw HubStartupException(
            "Refusing to start: FLASH_DB_URL is not set. The hub stores its data in PostgreSQL since 2.4 " +
                "(jdbc:postgresql://<host>:5432/<db>); see docs/deploy/HUB-SERVER-DEPLOYMENT.md \"Database\".",
        )
    if (!url.startsWith("jdbc:postgresql:")) {
        throw HubStartupException("Refusing to start: FLASH_DB_URL must be a jdbc:postgresql: URL (the hub no longer uses SQLite).")
    }
    val user = config.dbUser?.takeIf { it.isNotBlank() }
        ?: throw HubStartupException("Refusing to start: FLASH_DB_USER is not set.")
    val password = readDbPassword(config.dbPasswordFile, env)
    log.info("Database: PostgreSQL {} as {} (pool {})", ServerDatabase.describe(url), user, config.dbPoolSize)
    return try {
        ServerDatabase(jdbcUrl = url, user = user, password = password, maxPoolSize = config.dbPoolSize)
    } catch (e: Exception) {
        throw HubStartupException(
            "Refusing to start: the database ${ServerDatabase.describe(url)} could not be opened or migrated (${e.javaClass.simpleName}: ${e.message}).",
            e,
        )
    }
}

internal fun readDbPassword(passwordFile: String?, env: Map<String, String>): String {
    if (!passwordFile.isNullOrBlank()) {
        val path: Path = Paths.get(passwordFile)
        if (!Files.isRegularFile(path)) throw HubStartupException("Refusing to start: FLASH_DB_PASSWORD_FILE $path does not exist.")
        if (!SecureFiles.isOwnerOnly(path)) {
            try {
                SecureFiles.restrictToOwner(path)
            } catch (e: IOException) {
                throw HubStartupException("Refusing to start: FLASH_DB_PASSWORD_FILE $path is readable by others and could not be restricted.", e)
            }
        }
        val text = String(Files.readAllBytes(path), Charsets.UTF_8).trim()
        if (text.isEmpty()) throw HubStartupException("Refusing to start: FLASH_DB_PASSWORD_FILE $path is empty.")
        return text
    }
    val direct = env[DB_PASSWORD_ENV]?.takeIf { it.isNotEmpty() }
        ?: throw HubStartupException("Refusing to start: set FLASH_DB_PASSWORD_FILE (or FLASH_DB_PASSWORD) for the database role.")
    log.warn("The database password comes from FLASH_DB_PASSWORD; prefer FLASH_DB_PASSWORD_FILE (environment variables leak into process listings and crash reports).")
    return direct
}
