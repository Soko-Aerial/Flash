import com.transfer.flash.buildlogic.FlashMasterConfig
import com.transfer.flash.buildlogic.ThirdPartyNoticesTask

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.aboutlibraries)
    id("flash.third-party-notices")
}

val inviteLinkHost = providers.gradleProperty("flashInviteLinkHost")
    .orElse(providers.environmentVariable("FLASH_INVITE_LINK_HOST"))
    .orElse("invite.flash.invalid")
    .get()
require(inviteLinkHost.length <= 253 &&
    Regex("""[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+""").matches(inviteLinkHost)
) { "flashInviteLinkHost must be a lowercase DNS hostname without a scheme, port or path" }

val hubInviteLinkHost = providers.gradleProperty("flashHubInviteLinkHost")
    .orElse(providers.environmentVariable("FLASH_HUB_INVITE_LINK_HOST"))
    .orElse(inviteLinkHost)
    .get()
require(Regex("""[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+""").matches(hubInviteLinkHost)) {
    "flashHubInviteLinkHost must be a lowercase DNS hostname without a scheme, port or path"
}

// The organisation-list server (MASTER-MULTITENANT-PLAN M7): empty in a build that has none.
val flashMaster = FlashMasterConfig.read(providers)

android {
    namespace = "com.transfer.flash"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.transfer.flash"
        minSdk = 24
        targetSdk = 36
        versionCode = 7
        versionName = "2.3.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["flashInviteHost"] = inviteLinkHost
        manifestPlaceholders["flashHubInviteHost"] = hubInviteLinkHost
        buildConfigField("String", "HUB_INVITE_LINK_HOST", "\"$hubInviteLinkHost\"")
        buildConfigField("String", "INVITE_LINK_HOST", "\"$inviteLinkHost\"")
        buildConfigField("String", "MASTER_URL", "\"${flashMaster.url}\"")
        buildConfigField("String", "MASTER_LISTING_SPKI", "\"${flashMaster.listingSpki}\"")
    }

    buildTypes {
        release {
            // AGP 9.3+ DSL: one flag enables both R8 code shrinking/obfuscation and the
            // optimized resource-shrinker pipeline (replaces isMinifyEnabled +
            // isShrinkResources; default platform keep rules are included). No first-party
            // reflection exists in core/* (verified 2026-08-27); Room/SQLCipher/WebRTC ship
            // their own consumer rules.
            optimization {
                enable = true
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("benchmark") {
            initWith(buildTypes.getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            isProfileable = true
            // BaselineProfileGenerator requires unobfuscated class/method names so R8 can remap
            // captured rules during release builds. Pass -PflashBenchmarkMinify=false when running
            // BaselineProfileGenerator; leave default true for StartupBenchmark measurements.
            if (!providers.gradleProperty("flashBenchmarkMinify").map(String::toBoolean).getOrElse(true)) {
                optimization {
                    enable = false
                }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    // O22-01 / PERF-A04 (ADR-232 item 9): ship a universal APK *and* per-ABI ones. The universal
    // APK stays the plain `Flash-<version>.apk` of the release folder; the per-ABI files are about a
    // third of the size for side-loading. `tools/build-release.ps1` collects every output the build
    // reports and fails on a stale one.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:persistence"))
    implementation(project(":core:security"))
    implementation(project(":core:discovery"))
    implementation(project(":core:network"))
    implementation(project(":core:enterprise"))
    implementation(project(":core:transfer"))
    implementation(project(":core:messaging"))
    implementation(project(":core:engine"))
    implementation(project(":core:calling"))
    implementation(project(":core:ptt"))
    implementation(project(":core:radio"))
    implementation(project(":ui:theme"))
    implementation(project(":ui:chat"))
    implementation(project(":ui:callui"))
    // PTT session overlay uses the platform permission seam (D7c) instead of a hand-rolled
    // ActivityResultLauncher, mirroring the composer voice-record flow.
    implementation(project(":ui:platform-shims"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.work.runtime.ktx)
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.6.1")
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// Audit C1 (ADR-043): THIRD_PARTY_NOTICES.txt, generated from what the release APK actually ships and
// packaged as an asset for Settings → About → Open-source licences. Every variant shows the release
// list, because release is what gets distributed.
aboutLibraries {
    // offlineMode: the plugin would otherwise download licence texts during the build and silently leave
    // them out when offline. The texts are checked in under config/aboutlibraries/ instead.
    offlineMode = true
    collect {
        configPath = rootProject.file("config/aboutlibraries")
        // BOMs carry no code; listing them as "libraries" would only pad the notices.
        includePlatform = false
    }
    export { prettyPrint = true }
    exports {
        create("release") { outputFile = layout.buildDirectory.file("generated/aboutLibraries/release/aboutlibraries.json") }
    }
}

val thirdPartyNotices = tasks.register<ThirdPartyNoticesTask>("generateThirdPartyNotices") {
    platformName.set("Android")
    libraryDefinitions.set(layout.buildDirectory.file("generated/aboutLibraries/release/aboutlibraries.json"))
    dependsOn("exportLibraryDefinitionsRelease")
    outputDir.set(layout.buildDirectory.dir("generated/thirdPartyNotices"))
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(thirdPartyNotices, ThirdPartyNoticesTask::outputDir)
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(
        rootProject.layout.projectDirectory.file("ui/chat/compose_compiler_config.conf"),
    )
    val emitReports = providers.gradleProperty("flashComposeCompilerReports").map(String::toBoolean).getOrElse(false)
    val emitMetrics = emitReports || providers.gradleProperty("flashComposeCompilerMetrics").map(String::toBoolean).getOrElse(false)
    if (emitMetrics) {
        metricsDestination.set(layout.buildDirectory.dir("compose_compiler/metrics"))
    }
    if (emitReports) {
        reportsDestination.set(layout.buildDirectory.dir("compose_compiler/reports"))
    }
}
