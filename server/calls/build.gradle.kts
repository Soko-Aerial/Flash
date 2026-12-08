// M2b (ADR-400): calls. Today the ICE/TURN configuration route and the call-signal policy the relay asks before it forwards
// a signal; later Stream C (TURN providers, the SFU control plane). Depends on foundation and identity (§6b.2).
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

    testImplementation(testFixtures(project(":server:foundation")))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
