import java.time.Duration

plugins {
    kotlin("jvm")
    application
}

// M2b (ADR-400, MASTER-MULTITENANT-PLAN §6b): `:server` is the runtime module (the wiring and the executable). The hub's
// other modules are `:server:<name>` in `server/<name>/`. They are publishable under one group and this version, but not
// published (OD-7). `:server:foundation` stamps this version into `flash-server-version.txt`.
val hubVersion = "2.3.0-beta.1"
version = hubVersion
subprojects {
    group = "com.transfer.flash.server"
    version = hubVersion
    // The jars in the installed lib/ name the hub module they hold (server-admin-<v>.jar, not admin-<v>.jar), so a
    // library with a short name can never collide with one. Maven coordinates (artifactId = module name) are unchanged.
    val module = this
    module.plugins.withType<BasePlugin> {
        module.extensions.getByType<BasePluginExtension>().archivesName.set("server-${module.name}")
    }
}

application {
    mainClass.set("com.transfer.flash.server.MainKt")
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

// M8 (MASTER-MULTITENANT-PLAN §12.4): `*LoadTest` runs only with -PincludeLoad, in a test JVM with the test server's heap
// (-PloadXmx, default 768m like tools/master-test-server), sized by -PloadTenants and -PloadDevices.
val includeLoad = providers.gradleProperty("includeLoad").isPresent
tasks.withType<Test>().configureEach {
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    if (includeLoad) {
        jvmArgs("-Xmx" + providers.gradleProperty("loadXmx").getOrElse("768m"), "-XX:+UseG1GC")
        providers.gradleProperty("loadTenants").orNull?.let { systemProperty("flash.load.tenants", it) }
        providers.gradleProperty("loadDevices").orNull?.let { systemProperty("flash.load.devices", it) }
        // A measurement is never "up to date".
        outputs.upToDateWhen { false }
        // The 50-organisation run takes about 10 minutes on the PC; a hang ends here instead of holding the build lock.
        timeout.set(Duration.ofMinutes(30))
    } else {
        jvmArgs("-Xmx1024m", "-XX:+UseG1GC")
        filter.excludeTestsMatching("*LoadTest")
    }
}

// M8 (MASTER-MULTITENANT-PLAN §15 "M8 explain-back" decision 1): `-PflashServerDebugCommands=true` builds a server whose
// debug commands (`master-debug-renew`) run; every other build refuses them. Only the test server is built with it (§13).
tasks.processResources {
    val raw = providers.gradleProperty("flashServerDebugCommands").orNull?.trim().orEmpty()
    val debugCommands = when (raw) {
        "", "false" -> false
        "true" -> true
        else -> throw GradleException("flashServerDebugCommands must be true or false, was '$raw'")
    }
    inputs.property("debugCommands", debugCommands)
    filesMatching("flash-server-build.properties") { expand("debugCommands" to debugCommands.toString()) }
}

// `:server:test` stays the one command for the whole hub suite: it runs every module's tests too.
tasks.named("test") {
    dependsOn(subprojects.map { "${it.path}:test" })
}

dependencies {
    // 0. The hub's own modules (M2b).
    implementation(project(":server:foundation"))
    implementation(project(":server:identity"))
    implementation(project(":server:directory"))
    implementation(project(":server:calls"))
    implementation(project(":server:messaging"))
    implementation(project(":server:announcements"))
    implementation(project(":server:files"))
    implementation(project(":server:admin"))
    implementation(project(":server:master"))

    // 1. Shared core logic from monorepo (headless, zero-UI). core:common comes in through foundation's API; core:security
    //    is used here only by KeyTool.
    implementation(project(":core:hub-protocol"))
    implementation(project(":core:security"))

    // 2. Ktor server engine & plugins
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.server.status.pages)

    // 3. Persistence. The pool (HikariCP) comes in through foundation's API.
    // M1 (ADR-394): PostgreSQL is the hub's only database; the driver is named here too because the runtime loads it.
    implementation(libs.postgresql.jdbc)
    // Kept ONLY for `migrate-from-sqlite` (reads a 2.3.x hub file read-only); never on the data path.
    implementation(libs.sqlite.jdbc.crypt)

    // 4. Logging & Utilities
    implementation(libs.logback.classic)
    implementation(libs.kotlinx.coroutines.core)
    // JsonPrimitive for the hand-built /health/detail body. The @Serializable admin DTOs and the self-signed TLS
    // certificate (BouncyCastle) live in :server:admin and :server:foundation since M2b.
    implementation(libs.kotlinx.serialization.json)

    // 5. Test suite
    testImplementation(testFixtures(project(":server:foundation")))
    testImplementation(testFixtures(project(":server:messaging")))
    testImplementation(testFixtures(project(":server:master")))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
    // Real Postgres binaries (PostgresTestDatabase) come with foundation's test fixtures.

    // Contract test (RelayHandshakeContractTest): the REAL client transport against the REAL server handshake.
    // testImplementation ONLY: the server never depends on a client module at runtime (ADR-107).
    testImplementation(project(":core:network"))
    testImplementation(project(":core:enterprise"))
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.ktor.client.websockets)
    // The e2e contract tests (`server/src/test/.../e2e`) open real sockets with the same engine the apps use (CIO); the
    // test-host artifact on the classpath would otherwise pick an engine without WebSocket support.
    testImplementation(libs.ktor.client.cio)
}
