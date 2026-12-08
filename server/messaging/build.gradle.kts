// M2b (ADR-400): messaging. The relay (WebSocket sessions, frame router, connection pool, group fan-out) and the
// store-and-forward mailbox. Depends on foundation, identity, directory and calls (only CallSignalPolicy) (§6b.2).
plugins {
    kotlin("jvm")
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
    // Types of these appear in this module's public API (RelayFrameRouter's constructor, MailboxStore).
    api(project(":server:foundation"))
    api(project(":server:identity"))
    api(project(":server:directory"))
    api(project(":server:calls"))
    api(libs.ktor.server.websockets)
    implementation(project(":core:security"))
    implementation(libs.kotlinx.coroutines.core)

    // FakeWebSocketSession / fakeSession: relay tests here and in the runtime drive a RelaySession without a socket.
    testFixturesApi(libs.ktor.server.websockets)
    testFixturesImplementation(libs.kotlinx.coroutines.core)

    testImplementation(testFixtures(project(":server:foundation")))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
