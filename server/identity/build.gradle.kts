// M2b (ADR-400): device identity, enrolment, certificates, revocation, bearer tokens and invites, plus the enrolment and
// invite landing pages. Depends only on `:server:foundation` (MASTER-MULTITENANT-PLAN §6b.2).
plugins {
    kotlin("jvm")
    alias(libs.plugins.kover)
    alias(libs.plugins.pitest)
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

// Mutation testing pilot (stream TQ, ADR-410). Not part of `test` or `check`: run `:server:identity:pitest` by hand.
pitest {
    pitestVersion.set(libs.versions.pitest)
    targetClasses.set(
        listOf(
            "com.transfer.flash.server.auth.BearerTokenStore*",
            "com.transfer.flash.server.auth.DelegationIssuer*",
            "com.transfer.flash.server.auth.DelegationManager*",
        ),
    )
    targetTests.set(listOf("com.transfer.flash.server.auth.*"))
    threads.set(2)
    // Null checks the Kotlin compiler adds are not our code; the rest is PIT's own default list, which this replaces.
    avoidCallsTo.set(listOf("kotlin.jvm.internal", "java.util.logging", "org.apache.log4j", "org.slf4j", "org.apache.commons.logging"))
    // The default 4 s counted slow tests on a busy machine as "timed out", which PIT reports as a caught fault.
    timeoutConstInMillis.set(20_000)
    jvmArgs.set(listOf("-Xmx1024m"))
    outputFormats.set(listOf("XML", "HTML"))
    timestampedReports.set(false)
}

// Coverage is measured only when asked for (-Pcoverage), so ordinary and CI test runs are unchanged.
kover {
    currentProject { instrumentation { disabledForAll.set(!providers.gradleProperty("coverage").isPresent) } }
}

dependencies {
    api(project(":server:foundation"))
    implementation(project(":core:security"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(testFixtures(project(":server:foundation")))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
