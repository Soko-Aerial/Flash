// M2b (ADR-400): the hub's lowest module. Configuration, storage (PostgreSQL, migrations), observability, the shared HTTP
// helpers every route uses, and the secret box. It depends on no other server module (MASTER-MULTITENANT-PLAN §6b.2).
plugins {
    kotlin("jvm")
    `java-test-fixtures`
}

tasks.processResources {
    val hubVersion = project.version.toString()
    inputs.property("hubVersion", hubVersion)
    filesMatching("flash-server-version.txt") { expand("version" to hubVersion) }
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
    // Types of these appear in this module's public API (ApplicationCall helpers, HubPrincipal, ServerDatabase).
    api(project(":core:common"))
    api(project(":core:hub-protocol"))
    api(libs.ktor.server.core)
    api(libs.hikaricp)

    implementation(project(":core:security"))
    implementation(libs.postgresql.jdbc)
    implementation(libs.kotlinx.coroutines.core)
    // tlsMode=self: generates the self-signed TLS certificate (X.509 builder). Server-side only; BSD-style MIT licence.
    implementation(libs.bouncycastle)
    implementation(libs.bouncycastle.pkix)
    // QR images for the enrolment landing page and the console (invite links, authenticator setup).
    implementation("com.google.zxing:core:3.5.3")

    // Shared test helpers of every server module (PostgresTestDatabase): real Postgres binaries, no Docker.
    testFixturesApi(project(":core:common"))
    // Declared before embedded-postgres so its older transitive pgjdbc is never selected (the hub tests run on the
    // production driver, and that older version is not in gradle/verification-metadata.xml).
    testFixturesImplementation(libs.postgresql.jdbc)
    // Its slf4j 1.7 API is excluded for the same reason: the slf4j 2 API that Ktor brings serves it.
    testFixturesImplementation(libs.embedded.postgres) { exclude(group = "org.slf4j") }
    testFixturesImplementation(platform(libs.embedded.postgres.binaries.bom))

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
