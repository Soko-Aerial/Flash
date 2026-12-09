package com.transfer.flash.server.master

import java.security.PrivateKey
import com.transfer.flash.server.http.ClientAddressResolver
import com.transfer.flash.server.http.StaticAssets
import com.transfer.flash.server.http.TrustedProxies
import com.transfer.flash.server.security.SecretBox
import com.transfer.flash.server.storage.ServerDatabase
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import com.transfer.flash.server.mail.AngusMailTransport
import com.transfer.flash.server.mail.MailOutbox
import com.transfer.flash.server.mail.MailTemplates
import com.transfer.flash.server.mail.MailWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory

/**
 * `server serve-master` (MASTER-MULTITENANT-PLAN §7): the master's services, its organisations' hubs and its public front
 * door. The runtime builds it with its [TenantRuntimeFactory]; the master knows nothing of `HubServices`.
 */
class MasterServer(
    val config: MasterConfig,
    val db: ServerDatabase,
    kek: SecretBox,
    val databases: TenantDatabases,
    factory: TenantRuntimeFactory,
    trustedProxies: List<String>,
    inviteSigningFingerprints: List<String>,
    /** The hub console's assets (`admin-ui`), which the master console reuses; null serves the master console without them. */
    consoleShared: StaticAssets?,
    /** The listing signing key (`ListingKey.load`), which signs every organisation list entry (§8.1). */
    listingKey: PrivateKey,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = LoggerFactory.getLogger(MasterServer::class.java)

    val store = MasterStore(db, clock)
    val audit = MasterAudit(db, clock)
    val auth = MasterAuth(db, kek, clock)
    val delegations = OrgDelegations(store, audit, kek, clock)
    private val mailTemplates = MailTemplates.load()
    private val mailOutbox = MailOutbox(db, kek, mailTemplates, clock)
    private val mailWorker = config.mail?.let { MailWorker(mailOutbox, mailTemplates, AngusMailTransport(it), clock) }
    private val mailScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val runtimes = TenantRuntimeManager(store, kek, databases, factory, config.publicUrl, config.tenantPoolSize) {
        OrgHooks(store, audit, it, mailOutbox.takeIf { config.mail != null })
    }
    val provisioner = OrgProvisioner(store, audit, kek, databases, runtimes, delegations, config.orgsDir, config.publicUrl, clock)
    val operations = OrgOperations(store, audit, delegations, runtimes, clock)
    val renewer = DelegationRenewer(store, audit, delegations, clock)
    val frontDoor = MasterFrontDoor(
        store, runtimes, TenantProxy(), ClientAddressResolver(TrustedProxies(trustedProxies)), config.publicUrl, inviteSigningFingerprints,
        OrgListing(db, listingKey, config.publicUrl, clock),
    )

    val console = MasterConsoleWeb(auth, store, audit, provisioner, operations, runtimes, delegations, config.publicUrl, consoleShared)

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "flash-master-daily").apply { isDaemon = true } }

    private val publicEngine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration> = embeddedServer(
        factory = Netty,
        configure = { connector { host = config.bindHost; port = config.bindPort } },
        module = { frontDoor.install(this) },
    )

    private val adminEngine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration> = embeddedServer(
        factory = Netty,
        configure = { connector { host = config.adminBindHost; port = config.adminBindPort } },
        module = { console.install(this) },
    )

    /** Refuses a database role that cannot create tenants, warns about `max_connections`, starts the hubs and the front door. */
    fun start(wait: Boolean) {
        databases.missingPrivileges()?.let {
            throw MasterSetupException("The master's database role lacks $it. Grant it (ALTER ROLE ... $it) and start again.")
        }
        checkConnections()
        db.withConnection { TenantDatabases.openToEveryRole(it) }?.let { name ->
            log.warn(
                "Every PostgreSQL role may connect to the master's database {}. As its owner run: REVOKE CONNECT, TEMPORARY ON DATABASE {} FROM PUBLIC " +
                    "(docs/deploy/MASTER-SERVER-DEPLOYMENT.md).",
                name, name,
            )
        }
        runBlocking { runtimes.startAll() }
        runCatching { renewer.renewDue() }.onFailure { log.warn("master.delegation.renew result=failed error={}", it.javaClass.simpleName) }
        scheduler.scheduleWithFixedDelay({ runCatching { renewer.renewDue() } }, 1, 1, TimeUnit.DAYS)
        val mail = config.mail
        if (mail != null && mailWorker != null) {
            mailWorker.start(mailScope)
            log.info("Mail: on through {}:{} ({})", mail.host, mail.port, mail.security.name.lowercase())
        } else {
            log.warn("Mail: off (FLASH_SMTP_HOST is not set). Console flows show their links instead of emailing them.")
        }
        log.info(
            "Flash master: {} organisation(s), front door {}:{}, console {}:{}",
            store.orgs().size, config.bindHost, config.bindPort, config.adminBindHost, config.adminBindPort,
        )
        adminEngine.start(wait = false)
        publicEngine.start(wait)
    }

    fun stop() {
        scheduler.shutdownNow()
        mailScope.cancel()
        runCatching { publicEngine.stop(1000, 5000) }
        runCatching { adminEngine.stop(1000, 5000) }
        runBlocking { runtimes.stopAll() }
    }

    /** §7.2: `max_connections` must hold every tenant pool, the master's own and 10 spare. */
    private fun checkConnections() {
        val orgs = store.orgs().count { it.status == OrgStatus.ACTIVE }
        val needed = orgs * config.tenantPoolSize + MASTER_POOL + 10
        val have = db.withConnection { c -> c.createStatement().use { st -> st.executeQuery("SHOW max_connections").use { it.next(); it.getString(1).toInt() } } }
        if (have < needed) {
            log.warn("PostgreSQL max_connections is {} but {} organisation(s) need at least {} ({} x {} + {} + 10).", have, orgs, needed, orgs, config.tenantPoolSize, MASTER_POOL)
        } else {
            log.info("PostgreSQL max_connections {} (needed {}).", have, needed)
        }
    }

    companion object {
        /** The master's own pool (`openMasterDatabase`). */
        const val MASTER_POOL: Int = 4
    }
}
