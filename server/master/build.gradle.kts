// M3 (MASTER-MULTITENANT-PLAN §7, ADR-400 amended): master. It lists organisations, provisions each one (its own Postgres
// database and role, root key sealed under master.kek, hub key and delegation), runs each as a tenant hub and publishes
// them through one front door. It never sees a hub's classes: the runtime hands it a TenantRuntimeFactory (§15, M3
// explain-back decision 1), so the module graph stays acyclic.
plugins {
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.addAll(
            "-opt-in=com.transfer.flash.core.common.annotation.FlashInternalApi"
        )
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
}

tasks.withType<Test>().configureEach {
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    jvmArgs("-Xmx1024m", "-XX:+UseG1GC")
}

dependencies {
    api(project(":server:foundation"))
    // DelegationIssuer, HubKeyStore and the EC key helpers: the master creates exactly the keys a hub expects.
    api(project(":server:identity"))
    // M6: the outbox and its worker (§10.6); tenants reach it only through OrgHooks.queueMail.
    implementation(project(":server:mail"))
    // Stream C (INTERNET-CALLS-CLOUDFLARE-PLAN §4.5, §5; MASTER-MULTITENANT §6b): the Cloudflare account pool and usage use the
    // one CloudflareApi of :server:calls; TenantSpec carries its TurnAccount type, hence api.
    api(project(":server:calls"))
    implementation(project(":core:security"))
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.websockets)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.postgresql.jdbc)

    // The master's PostgreSQL test role and database, shared with the runtime's end-to-end tests (M3 exit test).
    testFixturesImplementation(testFixtures(project(":server:foundation")))
    testFixturesImplementation(kotlin("test"))
    testImplementation(testFixtures(project(":server:foundation")))
    testImplementation(kotlin("test"))
    testImplementation(libs.logback.classic)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.ktor.client.websockets)
    testImplementation(libs.ktor.client.cio)
}
