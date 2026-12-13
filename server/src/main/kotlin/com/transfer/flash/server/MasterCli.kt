package com.transfer.flash.server

import com.transfer.flash.server.config.ServerConfig
import com.transfer.flash.server.http.StaticAssets
import com.transfer.flash.server.master.MasterAudit
import com.transfer.flash.server.master.MasterConfig
import com.transfer.flash.server.master.MasterServer
import com.transfer.flash.server.master.TenantDatabases
import com.transfer.flash.server.tenant.HubTenantRuntimeFactory
import com.transfer.flash.server.master.MasterAuth
import com.transfer.flash.server.master.DelegationRenewer
import com.transfer.flash.server.master.OrgDelegations
import com.transfer.flash.server.master.MasterCommands
import com.transfer.flash.server.master.ListingKey
import com.transfer.flash.server.master.MasterKek
import com.transfer.flash.server.master.MasterPrompt
import com.transfer.flash.server.master.MasterSetupException
import com.transfer.flash.server.master.MasterStore
import com.transfer.flash.server.storage.ServerDatabase
import java.io.PrintStream
import java.nio.file.Path
import java.nio.file.Paths

/** The environment variable naming the master's data directory (MASTER-MULTITENANT-PLAN §7.2). */
internal const val MASTER_DATA_DIR_ENV: String = "FLASH_MASTER_DATA_DIR"

/** `--name value`, `--name=value`, or the environment variable [envName]. */
internal fun Array<String>.option(name: String, env: Map<String, String> = emptyMap(), envName: String? = null): String? {
    val i = indexOf("--$name")
    return firstOrNull { it.startsWith("--$name=") }?.substringAfter('=')
        ?: getOrNull(i + 1)?.takeIf { i >= 0 && !it.startsWith("--") }
        ?: envName?.let { env[it] }?.takeIf { it.isNotBlank() }
}

private fun masterDataDir(args: Array<String>, env: Map<String, String>): Path? =
    args.option("data", env, MASTER_DATA_DIR_ENV)?.let { Paths.get(it) }

/** `server master-init --data <dir>` (§7.1). Exit 0 done, 1 refused, 2 usage. */
internal fun masterInit(args: Array<String>, env: Map<String, String> = System.getenv(), out: PrintStream = System.out): Int {
    val dir = masterDataDir(args, env) ?: run {
        System.err.println("master-init needs --data <dir> (or $MASTER_DATA_DIR_ENV)")
        return 2
    }
    return try {
        MasterCommands.init(dir, out)
        0
    } catch (e: MasterSetupException) {
        System.err.println("FLASH MASTER: ${e.message}")
        1
    }
}

/**
 * Opens `flash_master` from FLASH_DB_URL / FLASH_DB_USER / FLASH_DB_PASSWORD_FILE, with the same password rules as a hub
 * ([readDbPassword]) and without the hub's own tables.
 */
internal fun openMasterDatabase(env: Map<String, String>, poolSize: Int = 4): ServerDatabase {
    val url = env["FLASH_DB_URL"]?.takeIf { it.startsWith("jdbc:postgresql:") }
        ?: throw HubStartupException("Refusing to start: FLASH_DB_URL must be the jdbc:postgresql: URL of the flash_master database.")
    val user = env["FLASH_DB_USER"]?.takeIf { it.isNotBlank() }
        ?: throw HubStartupException("Refusing to start: FLASH_DB_USER is not set.")
    val password = readDbPassword(env["FLASH_DB_PASSWORD_FILE"], env)
    return try {
        ServerDatabase(jdbcUrl = url, user = user, password = password, maxPoolSize = poolSize, poolName = "FlashMasterPool", legacySchema = false)
    } catch (e: Exception) {
        throw HubStartupException(
            "Refusing to start: the master database ${ServerDatabase.describe(url)} could not be opened (${e.javaClass.simpleName}: ${e.message}).",
            e,
        )
    }
}

/** `server master-admin-add --data <dir> --username <u> [--reset-totp]` (§7.1). Exit 0 done, 1 refused, 2 usage. */
internal fun masterAdminAdd(
    args: Array<String>,
    env: Map<String, String> = System.getenv(),
    prompt: MasterPrompt = TerminalPrompt(),
    database: (Map<String, String>) -> ServerDatabase = { openMasterDatabase(it) },
): Int {
    val dir = masterDataDir(args, env) ?: run {
        System.err.println("master-admin-add needs --data <dir> (or $MASTER_DATA_DIR_ENV)")
        return 2
    }
    val username = args.option("username") ?: run {
        System.err.println("master-admin-add needs --username <name>")
        return 2
    }
    return try {
        val kek = MasterKek.load(dir)
        database(env).use { db ->
            MasterStore(db)
            val auth = MasterAuth(db, kek)
            val audit = MasterAudit(db)
            val done = if ("--reset-totp" in args) {
                MasterCommands.resetTotp(auth, audit, username, prompt)
            } else {
                MasterCommands.addAdmin(auth, audit, username, prompt)
            }
            if (done) 0 else 1
        }
    } catch (e: MasterSetupException) {
        System.err.println("FLASH MASTER: ${e.message}")
        1
    }
}

/**
 * Whether this server was built with `-PflashServerDebugCommands=true` (MASTER-MULTITENANT-PLAN M8 decision 1), read from the
 * `flash-server-build.properties` resource the build writes. A build without the property, or a missing resource, is not.
 */
internal object ServerBuildFlags {
    val debugCommands: Boolean by lazy {
        val props = java.util.Properties()
        ServerBuildFlags::class.java.getResourceAsStream("/flash-server-build.properties")?.use(props::load)
        props.getProperty("debugCommands") == "true"
    }
}

/**
 * `server master-debug-renew --org <slug>` (§12.3): renews one organisation's delegation now, in a debug build of the server
 * only. Exit 0 renewed, 1 refused, 2 usage or not a debug build. The running master's tenant hub reloads the file itself.
 */
internal fun masterDebugRenew(
    args: Array<String>,
    env: Map<String, String> = System.getenv(),
    out: PrintStream = System.out,
    debugBuild: Boolean = ServerBuildFlags.debugCommands,
    database: (Map<String, String>) -> ServerDatabase = { openMasterDatabase(it) },
): Int {
    if (!debugBuild) {
        System.err.println("master-debug-renew exists only in a debug build of the server (built with -PflashServerDebugCommands=true)")
        return 2
    }
    val dir = masterDataDir(args, env) ?: run {
        System.err.println("master-debug-renew needs --data <dir> (or $MASTER_DATA_DIR_ENV)")
        return 2
    }
    val slug = args.option("org") ?: run {
        System.err.println("master-debug-renew needs --org <slug>")
        return 2
    }
    return try {
        val kek = MasterKek.load(dir)
        database(env).use { db ->
            val store = MasterStore(db)
            val audit = MasterAudit(db)
            val renewer = DelegationRenewer(store, audit, OrgDelegations(store, audit, kek))
            if (MasterCommands.debugRenew(store, renewer, slug, out)) 0 else 1
        }
    } catch (e: MasterSetupException) {
        System.err.println("FLASH MASTER: ${e.message}")
        1
    }
}

/**
 * `server serve-master` (MASTER-MULTITENANT-PLAN §7.1, §7.2): the master and every active organisation's hub in this JVM.
 * The master's own settings are the `FLASH_MASTER_*` variables ([MasterConfig]); the trusted proxies, App Link fingerprints
 * and STUN/TURN keep the hub's names and apply to every organisation. Exit 1 when it refuses to start.
 */
internal fun serveMaster(args: Array<String>, env: Map<String, String> = System.getenv()): Int {
    val master = try {
        val config = MasterConfig.fromEnvironment(env)
        val kek = MasterKek.load(config.dataDir)
        val listingKey = ListingKey.load(config.dataDir)
        val shared = ServerConfig.fromEnvironment(args)
        if (shared.turnProvider == ServerConfig.TURN_CLOUDFLARE) {
            // INTERNET-CALLS-CLOUDFLARE-PLAN §4.2: a master uses its account pool (console → Cloudflare), never these files.
            System.err.println("FLASH MASTER: FLASH_TURN_PROVIDER=cloudflare is ignored on a master; add Cloudflare accounts in the master console instead.")
        }
        val db = openMasterDatabase(env, MasterServer.MASTER_POOL)
        val password = readDbPassword(env["FLASH_DB_PASSWORD_FILE"], env)
        val databases = TenantDatabases(config.dbAdminUrl ?: db.jdbcUrl, env.getValue("FLASH_DB_USER"), password, config.tenantDbHost)
        MasterServer(
            config, db, kek, databases, HubTenantRuntimeFactory(shared), shared.trustedProxies, shared.inviteSigningFingerprints,
            consoleShared = StaticAssets("admin-ui"), listingKey = listingKey,
        )
    } catch (e: MasterSetupException) {
        System.err.println("FLASH MASTER: ${e.message}")
        return 1
    }
    Runtime.getRuntime().addShutdownHook(Thread({ master.stop(); master.db.close() }, "flash-master-shutdown"))
    return try {
        master.start(wait = true)
        0
    } catch (e: MasterSetupException) {
        System.err.println("FLASH MASTER: ${e.message}")
        1
    }
}

/** The operator's terminal. Without one (a pipe, a service) every question answers null and the command stops. */
internal class TerminalPrompt(override val out: PrintStream = System.out) : MasterPrompt {
    override fun secret(prompt: String): CharArray? = System.console()?.readPassword("%s", prompt) ?: noTerminal()

    override fun line(prompt: String): String? = System.console()?.readLine("%s", prompt) ?: noTerminal()

    private fun noTerminal(): Nothing? {
        out.println("This command asks questions: run it in a terminal (docker compose run -it ...).")
        return null
    }
}
