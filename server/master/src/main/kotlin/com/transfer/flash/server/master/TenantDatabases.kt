package com.transfer.flash.server.master

import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import org.postgresql.core.Utils

/** A database step failed. The message names the step and the SQLSTATE only: never a statement, never a password. */
class TenantDatabaseException(message: String) : RuntimeException(message)

/**
 * Creates and drops an organisation's PostgreSQL role and database (MASTER-MULTITENANT-PLAN §7.5 step `ROLE_DB`,
 * Discard). It connects as the master's own role, which needs `CREATEROLE` and `CREATEDB` and nothing more.
 *
 * Every operation checks the catalogue first, so repeating it after a crash is safe. The role password cannot be bound as
 * a parameter in DDL, so it is written as a literal with the driver's own escaping and is never logged; a failure is
 * reported with its SQLSTATE only, because a server message may quote the statement.
 */
class TenantDatabases(
    private val masterUrl: String,
    private val user: String,
    private val password: String,
    /** The host (and port) tenants connect to, when it is not the master's (`FLASH_TENANT_DB_HOST`). */
    private val tenantHost: String? = null,
) {
    /** The JDBC URL of [dbName] on the master's server, with the master's connection options (no `currentSchema`). */
    fun url(dbName: String): String = tenantUrl(masterUrl, checkName(dbName), tenantHost)

    /** The master role's privileges, checked at `serve-master` start. Null when it may create roles and databases. */
    fun missingPrivileges(): String? = connect { c ->
        c.prepareStatement("SELECT rolsuper, rolcreaterole, rolcreatedb FROM pg_roles WHERE rolname = current_user").use { st ->
            st.executeQuery().use { rs ->
                check(rs.next()) { "the master's role is not in pg_roles" }
                val missing = buildList {
                    if (!rs.getBoolean(1) && !rs.getBoolean(2)) add("CREATEROLE")
                    if (!rs.getBoolean(1) && !rs.getBoolean(3)) add("CREATEDB")
                }
                missing.takeIf { it.isNotEmpty() }?.joinToString(" and ")
            }
        }
    }

    /**
     * Makes sure role [name] logs in with [rolePassword] and owns database [name], which nobody else may connect to.
     * Each part is skipped when the catalogue shows it done, except the password, which is always set (a crash between
     * `CREATE ROLE` and storing the sealed password cannot happen, because the password is stored first, §7.5).
     */
    fun ensure(name: String, rolePassword: String) {
        checkName(name)
        connect { c ->
            val version = c.queryInt("SHOW server_version_num")
            val literal = literal(c, rolePassword)
            if (exists(c, "SELECT 1 FROM pg_roles WHERE rolname = ?", name)) {
                ddl(c, "ALTER ROLE", "ALTER ROLE $name WITH LOGIN PASSWORD $literal")
            } else {
                ddl(c, "CREATE ROLE", "CREATE ROLE $name WITH LOGIN PASSWORD $literal")
            }
            ddl(c, "GRANT", grantStatement(name, c.queryString("SELECT current_user"), version))
            if (!exists(c, "SELECT 1 FROM pg_database WHERE datname = ?", name)) {
                ddl(c, "CREATE DATABASE", "CREATE DATABASE $name OWNER $name")
            }
            ddl(c, "REVOKE", "REVOKE CONNECT, TEMPORARY ON DATABASE $name FROM PUBLIC")
        }
    }

    /**
     * Refuses when role or database [name] already exists in PostgreSQL: protects a newly created organisation row from
     * adopting an older organisation's database after a `flash_master` restore or re-initialisation on a kept cluster.
     */
    fun requireAbsent(name: String) {
        checkName(name)
        connect { c ->
            if (exists(c, "SELECT 1 FROM pg_roles WHERE rolname = ?", name) || exists(c, "SELECT 1 FROM pg_database WHERE datname = ?", name)) {
                throw TenantDatabaseException("$name already exists; it belongs to an organisation this master does not know.")
            }
        }
    }

    /** True when role and database [name] both exist. */
    fun exists(name: String): Boolean = connect { c ->
        exists(c, "SELECT 1 FROM pg_roles WHERE rolname = ?", checkName(name)) && exists(c, "SELECT 1 FROM pg_database WHERE datname = ?", name)
    }

    /** Drops database and role [name], ending any session still on the database. Missing parts are skipped. */
    fun drop(name: String) {
        checkName(name)
        connect { c ->
            if (exists(c, "SELECT 1 FROM pg_database WHERE datname = ?", name)) ddl(c, "DROP DATABASE", "DROP DATABASE $name WITH (FORCE)")
            if (exists(c, "SELECT 1 FROM pg_roles WHERE rolname = ?", name)) ddl(c, "DROP ROLE", "DROP ROLE $name")
        }
    }

    private fun <T> connect(block: (Connection) -> T): T = try {
        DriverManager.getConnection(masterUrl, user, password).use { c ->
            c.autoCommit = true
            block(c)
        }
    } catch (e: SQLException) {
        throw TenantDatabaseException("The master could not reach its database (SQLSTATE ${e.sqlState ?: "none"}).")
    }

    private fun ddl(c: Connection, what: String, sql: String) {
        try {
            c.createStatement().use { it.execute(sql) }
        } catch (e: SQLException) {
            throw TenantDatabaseException("$what failed (SQLSTATE ${e.sqlState ?: "none"}).")
        }
    }

    private fun exists(c: Connection, sql: String, value: String): Boolean =
        c.prepareStatement(sql).use { st -> st.setString(1, value); st.executeQuery().use { it.next() } }

    private fun Connection.queryInt(sql: String): Int = queryString(sql).toInt()

    private fun Connection.queryString(sql: String): String =
        createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getString(1) } }

    private fun literal(c: Connection, value: String): String {
        val standard = c.queryString("SHOW standard_conforming_strings") == "on"
        return "'" + Utils.escapeLiteral(null, value, standard) + "'"
    }

    companion object {
        private val NAME = Regex("^flash_org_[1-9][0-9]{0,8}$")
        private const val PG16: Int = 160_000

        /**
         * The name of [conn]'s database when every role may connect to it (PostgreSQL's default for a new database), else
         * null. §7.2 wants only the master's role in `flash_master`: a tenant's role could otherwise connect and list the
         * master's tables (it cannot read their rows). `serve-master` warns; the test deployment's init script revokes it.
         */
        fun openToEveryRole(conn: Connection): String? =
            conn.prepareStatement("SELECT current_database(), has_database_privilege('public', current_database(), 'CONNECT')").use { st ->
                st.executeQuery().use { rs -> rs.next(); rs.getString(1).takeIf { rs.getBoolean(2) } }
            }

        private fun checkName(name: String): String {
            require(NAME.matches(name)) { "not an organisation database name" }
            return name
        }

        /**
         * PostgreSQL 16 and later let a `CREATEROLE` role make a database owned by another role only when it may
         * `SET ROLE` to it, so the membership needs `WITH SET TRUE` there; older majors have no such option.
         */
        internal fun grantStatement(name: String, masterRole: String, serverVersionNum: Int): String {
            val role = "\"" + masterRole.replace("\"", "\"\"") + "\""
            return if (serverVersionNum >= PG16) "GRANT $name TO $role WITH SET TRUE" else "GRANT $name TO $role"
        }

        /** The master's own schema and credentials, which must never reach a tenant's connection. */
        private val DROPPED_OPTIONS = listOf("currentSchema", "user", "password")

        /** [masterUrl] with its database replaced by [dbName] and its `currentSchema`, `user` and `password` options removed. */
        internal fun tenantUrl(masterUrl: String, dbName: String, host: String? = null): String {
            require(masterUrl.startsWith("jdbc:postgresql://")) { "not a jdbc:postgresql:// URL" }
            val rest = masterUrl.removePrefix("jdbc:postgresql://")
            val hostPort = host ?: rest.substringBefore('/')
            val query = rest.substringAfter('?', "").split('&')
                .filter { option -> option.isNotEmpty() && DROPPED_OPTIONS.none { option.startsWith("$it=", ignoreCase = true) } }
            return "jdbc:postgresql://$hostPort/$dbName" + if (query.isEmpty()) "" else "?" + query.joinToString("&")
        }
    }
}
