// M2b (ADR-400): device identity, enrolment, certificates, revocation, bearer tokens and invites, plus the enrolment and
// invite landing pages. Depends only on `:server:foundation` (MASTER-MULTITENANT-PLAN §6b.2).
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
    implementation(project(":core:security"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(testFixtures(project(":server:foundation")))
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}
