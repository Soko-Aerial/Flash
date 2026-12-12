// M2b (ADR-400): admin. The admin console: its REST API, sign-in, step-up, audit log and the admin-ui web assets
// (served from this module's resources). It sees every feature module; only the runtime depends on it (§6b.2). The
// console's Node tests live in admin-ui-tests/ next to the assets they read.
plugins {
    kotlin("jvm")
    // SEC-15: the admin JSON API uses kotlinx.serialization DTOs (no regex / hand-built JSON).
    alias(libs.plugins.kotlin.serialization)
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
    // calls comes in through messaging (RelayFrameRouter's CallSignalPolicy); the console does not use it directly.
    api(project(":server:foundation"))
    api(project(":server:identity"))
    api(project(":server:directory"))
    api(project(":server:messaging"))
    api(project(":server:announcements"))
    api(project(":server:files"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(testFixtures(project(":server:foundation")))
    testImplementation(testFixtures(project(":server:messaging")))
    // Phone approval and enrolment tests sign with the real client keys and call the real client. Test only: no server
    // module depends on a client module at runtime (ADR-107, ModuleBoundaryTest).
    testImplementation(project(":core:security"))
    testImplementation(project(":core:enterprise"))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
