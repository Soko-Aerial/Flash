// M2b (ADR-400): files. Sealed hub file transfer: the chunk store on disk with quotas and retention (FileStore)
// and the /api/v1/files routes. The hub never sees a file key (ADR-215). Depends on foundation only today; §6b.2
// also allows identity and directory.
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
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(testFixtures(project(":server:foundation")))
    // The route tests authenticate with the real bearer tokens.
    testImplementation(project(":server:identity"))
    // E2eHubFileTransferContractTest drives the real client and sealing against these routes. Test only: no server module
    // depends on a client module at runtime (ADR-107, ModuleBoundaryTest).
    testImplementation(project(":core:enterprise"))
    testImplementation(project(":core:security"))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
