// M2b (ADR-400): announcements. The organisation news feed: store (Postgres full-text search), routes and text
// cleaning. The relay push goes through AnnouncementBroadcaster, wired by the runtime. Depends on foundation, identity and
// directory (§6b.2).
plugins {
    kotlin("jvm")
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
    api(project(":server:identity"))
    api(project(":server:directory"))

    testImplementation(testFixtures(project(":server:foundation")))
    // AnnouncementClientContractTest drives the real client against these routes. Test only: no server module depends on
    // a client module at runtime (ADR-107, ModuleBoundaryTest).
    testImplementation(project(":core:enterprise"))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
