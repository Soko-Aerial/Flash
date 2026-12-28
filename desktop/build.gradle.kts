import com.transfer.flash.buildlogic.StripSqliteTask
import com.transfer.flash.buildlogic.FlashMasterConfig
import com.transfer.flash.buildlogic.FlashMasterPropertiesTask
import com.transfer.flash.buildlogic.ThirdPartyNoticesTask
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

plugins {
    // A pure-JVM Compose Desktop application module (Phase 21). KMP plugin + `jvm()` target:
    // this is a CONSUMER of the KMP library modules, not a library with dual targets — same
    // shape the phase file's Step 3 prescribes, with the R5 corrections applied.
    kotlin("multiplatform")
    // The CMP plugin, same alias the four ui/* modules use (pinned at 1.9.3 by the version
    // catalog — R10). It supplies the `compose.*` dependency DSL and `compose.desktop.*`.
    alias(libs.plugins.jetbrains.compose)
    // The Compose COMPILER plugin, tracking the Kotlin version (2.2.10) exactly like the
    // kotlin-compose alias in ui/* — required for any @Composable code.
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.aboutlibraries)
    id("flash.third-party-notices")
}

// Single source of the desktop application version: the MSI/EXE packageVersion and the
// Implementation-Version manifest attribute that Settings -> About reads. Change this one value
// when the desktop release version changes, so the About card can never drift from the installer
// again (2.2.0 shipped a hardcoded "1.0.0-desktop").
val desktopAppVersion = "2.3.2"
val desktopBuildJdk = providers.environmentVariable("FLASH_JDK")
    .orElse(providers.environmentVariable("JAVA_HOME"))
    .orElse(providers.systemProperty("java.home"))

val sqliteJdbcStripped: Configuration = configurations.create("sqliteJdbcStripped") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    "sqliteJdbcStripped"(libs.sqlite.jdbc.crypt)
}

val stripSqliteNatives = tasks.register<StripSqliteTask>("stripSqliteNatives") {
    inputJar.from(sqliteJdbcStripped)
    val osName = System.getProperty("os.name", "")
    val hostArch = System.getProperty("os.arch", "").lowercase().let { if (it == "amd64") "x86_64" else it }
    targetOs.set(osName)
    targetArch.set(hostArch)
    outputJar.set(layout.buildDirectory.file("stripped-libs/sqlite-jdbc-crypt-stripped.jar"))
}

configurations.configureEach {
    if (name.contains("RuntimeClasspath", ignoreCase = true)) {
        exclude(group = "io.github.willena", module = "sqlite-jdbc")
    }
}

kotlin {
    // Plain `jvm()`, never `jvm("desktop")` — CONVENTIONS.md R5 (and this module has exactly
    // one target anyway, so there is nothing to disambiguate). The compile task is
    // `:desktop:compileKotlinJvm`.
    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }

    sourceSets {
        val jvmMain by getting {
            dependencies {
                // Engine + core modules — all jvm()-capable KMP. `:core:engine`'s jvm target
                // is thin (PlatformLock only) but carries the six api() core modules, so this
                // one line brings the whole stack. `:core:ptt` is not part of it: `:core:engine`
                // names it in androidMain only, and it joins below (it converted to KMP in ADR-058,
                // ending ERROR-049). `:core:calling` converted to KMP in Phase 25 and joins below
                // for Phase 33a (D11 = B).
                implementation(project(":core:engine"))
                implementation(project(":core:common"))
                implementation(project(":core:security"))
                implementation(project(":core:discovery"))
                implementation(project(":core:network"))
                implementation(project(":core:enterprise"))
                implementation(project(":core:transfer"))
                implementation(project(":core:messaging"))
                // Phase 2 slice 4: the chat repository's DAOs + the encrypted database open
                // seam (`openEncryptedFlashDatabase`) live in `:core:persistence`. The cipher
                // driver itself stays `implementation`-scoped there — this module never names it.
                implementation(project(":core:persistence"))

                // UI modules — all KMP since Phase 17–20. `:ui:callui` joined for
                // Phase 33a (the call overlay is shared commonMain; desktop renders it
                // directly rather than porting a screen).
                implementation(project(":ui:theme"))
                implementation(project(":ui:platform-shims"))
                implementation(project(":ui:chat"))
                implementation(project(":ui:callui"))
                // Phase 33a: the shared call engine. webrtc-kmp arrives transitively via
                // `:core:calling`'s api() edge (ADR-025 re-export), so no direct webrtc dep here.
                implementation(project(":core:calling"))
                // ADR-058: push-to-talk. The engine is commonMain; the jvm target brings the
                // javax.sound.sampled microphone and speaker.
                implementation(project(":core:ptt"))
                implementation(project(":core:radio"))

                // Desktop native windowing for the CURRENT OS. This is the artifact that
                // supplies `androidx.compose.ui.window.Window`/`application` on a JVM.
                // OPT-O22-05: exclude unused Material 2 runtime pulled by compose.desktop.currentOs
                implementation(compose.desktop.currentOs) {
                    exclude(group = "org.jetbrains.compose.material", module = "material")
                    exclude(group = "org.jetbrains.compose.material", module = "material-desktop")
                }

                // The `compose.*` coordinates (redirect to the Skiko-backed desktop artifacts
                // for jvm()); same set ui:chat declares.
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)

                // File-backed identity/trust stores + discovery wiring need coroutines.
                implementation(libs.kotlinx.coroutines.core)
                // Okio: FileSourceOpener opens sources over okio's FileSystem (13B-2 seam).
                implementation(libs.okio)
                // Linux plan L1 (D-L2): D-Bus client for the Secret Service keyring (ADR-092). Used only on Linux at run time.
                implementation(libs.dbus.java.core)
                implementation(libs.dbus.java.transport.native.unixsocket)
                // Windows Bluetooth Win32 API access for BT-R11 radio spike (ADR-035 JNA 5.17.0).
                implementation(libs.jna)
                implementation(libs.jna.platform)
                // Phase 33a: the NATIVE libwebrtc for THIS host at product runtime.
                // `webrtc-java`'s main jar (arriving transitively via `:core:calling`) is the
                // Java API only; the native library is a per-OS/arch classified artifact that
                // `:core:calling` declares test-only (its `jvmTest` block — which is why the
                // media smoke test passed while `:desktop:run` died in `NativeLoader` with an
                // NPE inside `Files.copy`: the classes were there, the natives were not).
                // `runtimeOnly`, not `implementation`: no API comes from it, only the `.dll`
                // the loader extracts. OS/arch mapping mirrors calling's block exactly so the
                // two can never disagree about which artifact this host needs.
                val osName = System.getProperty("os.name")
                val hostOS = when {
                    osName == "Mac OS X" -> "macos"
                    osName.startsWith("Win") -> "windows"
                    osName.startsWith("Linux") -> "linux"
                    else -> error("Unsupported OS: $osName")
                }
                val hostArch = when (val arch = System.getProperty("os.arch").lowercase()) {
                    "amd64" -> "x86_64"
                    else -> arch
                }
                runtimeOnly("dev.onvoid.webrtc:webrtc-java:1.0.2:$hostOS-$hostArch")

                // OPT-O22-02: Strip foreign multiplatform native libraries from sqlite-jdbc.jar
                // Packaging all 24 multiplatform shared libraries wastes 16.4 MB of compressed payload
                // in the desktop installer. Retain only the host OS/arch native binary.
                runtimeOnly(files(stripSqliteNatives))
            }
        }

        // The module's FIRST test source set, and it exists for one job nothing else can do:
        // boot the REAL `DesktopEngine` headlessly. `:desktop:run` needs a window, a human and a
        // phone, so a bring-up step that throws after discovery is already advertising is
        // invisible there — which is exactly how a `require(startAll.isSuccess)` in `assemble()`
        // ran for a whole session: the roster showed a peer, `active sessions` stayed empty, and
        // there was nothing on the console to read. `jvmTest` closes that hole.
        val jvmTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.junit)
                implementation(libs.kotlinx.coroutines.core)
            }
        }
    }
}

compose.desktop {
    application {
        javaHome = desktopBuildJdk.get()
        mainClass = "com.transfer.flash.desktop.DesktopMainKt"

        // Windows/JDK multicast fix, same one Phase 16 needed on `:core:engine`'s
        // `interopHarness` task. `DesktopEngine.start()` starts `CompositeDiscovery`, whose
        // JmDNS transport binds a socket per interface; on this host the JDK's IPv6-preferred
        // stack makes that bind fail with `Invalid argument: setsockopt` on BOTH the interface
        // and the fallback path, so discovery never advertises and the desktop is invisible to
        // phones. `run` forks a new JVM, so the flag has to be declared here — it is not
        // inherited from the Gradle daemon's JAVA_TOOL_OPTIONS.
        //
        // Trade-off, stated plainly: this disables IPv6 for the app's JVM. Flash is LAN/hotspot
        // only and reachability is by host candidates, so v4-only is acceptable today; a future
        // phase that wants v6 peers must replace this with a per-transport bind fix in
        // `JmdnsTransport` rather than dropping the flag globally.
        jvmArgs += listOf("-Djava.net.preferIPv4Stack=true")

        // Heap ceiling. Without one the JVM takes the default of a quarter of physical RAM, which
        // on this 20 GB host is ~5 GB — and on 2026-09-14 the app actually reached 5.19 GB committed
        // / 2.93 GB live while merely discovering peers (a leaked-coroutine bug in
        // `DesktopEngine`'s session collector, since fixed).
        //
        // 1 GB rather than something tighter: a Compose/Skiko app wants several hundred MB of
        // headroom, and capping too low turns a bounded-heap problem into a GC-thrash one, which
        // shows up as high CPU — the very symptom this exists to prevent. The ceiling is a seatbelt,
        // not the fix. If the heap pins at this value again, something is leaking and
        // `jcmd <pid> GC.heap_info` will show it.
        jvmArgs += listOf("-Xmx1g", "-XX:+HeapDumpOnOutOfMemoryError")

        // Give idle heap back to the OS (2026-09-29, owner: "600-700 MB even after the call").
        // Measured then: 527 MB private after a call with the G1 heap at 196 MB committed /
        // 94 MB used — the JVM's default initial heap is 1/64 of RAM (320 MB on a 20 GB host)
        // and G1 never uncommits below it, nor at all without a GC. A small -Xms lets it shrink;
        // the periodic GC (only when the app is idle, JDK 12+) is what actually returns the
        // pages. The rest of the footprint is native (Skia, libwebrtc, JIT code), not heap.
        jvmArgs += listOf("-Xms64m", "-XX:G1PeriodicGCInterval=30000")

        // Skiko vsync and framerate tuning to prevent GPU spin on integrated graphics (e.g. Intel UHD 620)
        jvmArgs += listOf(
            "-Dskiko.vsync.enabled=true",
            "-Dskiko.fps=60"
        )

        // OPT-O19-04: tune JVM flags for Compose Desktop 60 FPS frame budget and lower native thread memory
        jvmArgs += listOf(
            "-Xss512k",
            "-XX:MaxGCPauseMillis=20",
            "-XX:+UseStringDeduplication",
            "-XX:+ExitOnOutOfMemoryError"
        )

        val groupInviteHost = providers.gradleProperty("flashInviteLinkHost")
            .orElse(providers.environmentVariable("FLASH_INVITE_LINK_HOST")).orNull
        if (groupInviteHost != null) jvmArgs += "-Dflash.inviteLinkHost=$groupInviteHost"

        // Native distribution packaging (MSI/DEB/DMG) is Phase 24 polish, deliberately NOT
        // wired into any verification gate here — the phase's own Do-NOT list forbids it
        // (packaging tools may not be installed). This block exists only so the entry point is
        // declared where a future phase can extend it.
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "Flash"
            packageVersion = desktopAppVersion
            description = "Offline LAN peer-to-peer file transfer & messaging"
            vendor = "Flash"
            modules(
                "java.sql",
                "java.naming",
                "jdk.unsupported",
                "java.management",
                // com.sun.management: installed memory (DesktopPerformance) and process CPU time (ProcessCpu).
                "jdk.management",
                "java.instrument",
                "jdk.crypto.cryptoki",
                "jdk.security.auth",
            )
            // jdk.crypto.mscapi exists only in a Windows JDK; jlink on Linux fails with "Module not found" if it is
            // listed (Linux plan L0). A package is built on its own OS, so the host decides.
            if (System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) {
                modules("jdk.crypto.mscapi")
            }
            windows {
                menuGroup = "Flash"
                upgradeUuid = "6d9b4b0e-3c58-45b7-8df1-e3e9d8f8e021"
                perUserInstall = true
                shortcut = true
                iconFile.set(project.file("src/jvmMain/resources/icons/flash.ico"))
            }
            linux {
                iconFile.set(project.file("src/jvmMain/resources/icons/flash.png"))
            }
        }
    }
}

// Build the standard Compose app image, then package it with the platform's invite handler.
abstract class PackageFlashInviteInstaller : DefaultTask() {
    @get:InputDirectory
    abstract val image: DirectoryProperty

    @get:InputDirectory
    abstract val resources: DirectoryProperty

    @get:InputFile
    abstract val icon: RegularFileProperty

    @get:Input
    abstract val format: Property<String>

    @get:Input
    abstract val version: Property<String>

    @get:InputFile
    abstract val packager: RegularFileProperty

    @get:InputDirectory
    @get:Optional
    abstract val wixDir: DirectoryProperty

    @get:OutputDirectory
    abstract val destination: DirectoryProperty

    @get:Inject
    abstract val execOperations: org.gradle.process.ExecOperations

    @TaskAction
    fun packageInstaller() {
        val windows = format.get() in listOf("msi", "exe")
        val launcher = image.get().asFile
        val jpackage = packager.get().asFile
        val outputDirectory = destination.get().asFile.apply { mkdirs() }
        val stagedDirectory = Files.createTempDirectory(temporaryDir.toPath(), "jpackage-").toFile()
        val arguments = mutableListOf(
            "--type", format.get(), "--name", "Flash", "--app-version", version.get(),
            "--app-image", launcher.absolutePath, "--dest", stagedDirectory.absolutePath,
            "--vendor", "Flash", "--description", "Offline LAN peer-to-peer file transfer & messaging",
            "--resource-dir", resources.get().asFile.absolutePath, "--icon", icon.get().asFile.absolutePath,
        )
        if (windows) {
            arguments += listOf("--win-dir-chooser", "--win-per-user-install", "--win-menu", "--win-menu-group", "Flash", "--win-shortcut",
                "--win-upgrade-uuid", "6d9b4b0e-3c58-45b7-8df1-e3e9d8f8e021")
        } else {
            arguments += listOf("--linux-shortcut", "--linux-package-name", "flash")
        }
        try {
            execOperations.exec {
                executable(jpackage)
                args(arguments)
                if (windows) {
                    wixDir.orNull?.asFile?.takeIf { it.isDirectory }?.let { wix ->
                        val pathEntry = environment.entries.firstOrNull { it.key.equals("PATH", ignoreCase = true) }
                        val pathKey = pathEntry?.key ?: "PATH"
                        val currentPath = pathEntry?.value?.toString().orEmpty()
                        environment(
                            pathKey,
                            if (currentPath.isBlank()) wix.absolutePath else "${wix.absolutePath}${File.pathSeparator}$currentPath",
                        )
                    }
                }
            }
            val installer = stagedDirectory.listFiles().orEmpty().single { it.extension == format.get() }
            val output = outputDirectory.resolve(installer.name)
            if (windows && output.isFile && !output.canWrite()) output.setWritable(true)
            Files.move(installer.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            stagedDirectory.deleteRecursively()
        }
    }
}

val windowsInviteInstaller = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
val inviteInstallerFormats = if (windowsInviteInstaller) {
    listOf("msi", "exe")
} else if (System.getProperty("os.name").startsWith("Linux", ignoreCase = true)) {
    listOf("deb")
} else emptyList()

for (installerFormat in inviteInstallerFormats) {
    val suffix = installerFormat.replaceFirstChar(Char::uppercaseChar)
    val buildInviteInstaller = tasks.register<PackageFlashInviteInstaller>("buildFlash${suffix}WithInviteHandler") {
        dependsOn("createDistributable")
        if (windowsInviteInstaller) {
            dependsOn(":unzipWix")
            wixDir.set(rootProject.layout.buildDirectory.dir("wix311"))
        }
        image.set(layout.buildDirectory.dir("compose/binaries/main/app/Flash"))
        resources.set(layout.projectDirectory.dir("src/packaging/" + if (windowsInviteInstaller) "windows" else "linux"))
        icon.set(layout.projectDirectory.file("src/jvmMain/resources/icons/" + if (windowsInviteInstaller) "flash.ico" else "flash.png"))
        format.set(installerFormat)
        version.set(desktopAppVersion)
        packager.fileProvider(desktopBuildJdk.map { home ->
            File(home, if (windowsInviteInstaller) "bin/jpackage.exe" else "bin/jpackage")
        })
        destination.set(layout.buildDirectory.dir("compose/binaries/main/$installerFormat"))
    }
    tasks.matching { it.name == "package$suffix" }.configureEach {
        dependsOn(buildInviteInstaller)
        onlyIf("Flash installer was built with the invite protocol handler") { false }
    }
}

// The SAME IPv4 flag as `run` above, for the same reason — a test JVM does not inherit the
// application block's jvmArgs. Without it the boot test would measure an environment the product
// never runs in (JmDNS failing its per-interface bind with `Invalid argument: setsockopt`), and a
// test that passes only because the transports under test are broken proves nothing.
//
// `showStandardStreams` is load-bearing for this suite rather than a convenience: `DesktopEngine`
// reports through `FlashLog` (console), and the lines that matter during a bring-up failure —
// the partial-`startAll` warning, the auto-dial attempts, the roster — exist nowhere else.
tasks.named<Test>("jvmTest") {
    jvmArgs("-Djava.net.preferIPv4Stack=true")
    testLogging { showStandardStreams = true }
}

// Audit C1 (ADR-043): THIRD_PARTY_NOTICES.txt from the jvm runtime classpath. It is a classpath
// resource (for Settings → About → Open-source licences) AND a file next to the installed app.
aboutLibraries {
    // offlineMode: see app/build.gradle.kts. The texts are checked in under config/aboutlibraries/.
    offlineMode = true
    collect {
        configPath = rootProject.file("config/aboutlibraries")
        // BOMs carry no code; listing them as "libraries" would only pad the notices.
        includePlatform = false
    }
    export { prettyPrint = true }
    exports {
        create("jvm") { outputFile = layout.buildDirectory.file("generated/aboutLibraries/jvm/aboutlibraries.json") }
    }
}

val thirdPartyNotices = tasks.register<ThirdPartyNoticesTask>("generateThirdPartyNotices") {
    platformName.set("Windows desktop")
    libraryDefinitions.set(layout.buildDirectory.file("generated/aboutLibraries/jvm/aboutlibraries.json"))
    dependsOn("exportLibraryDefinitionsJvm")
    outputDir.set(layout.buildDirectory.dir("generated/thirdPartyNotices"))
}
kotlin.sourceSets.named("jvmMain") { resources.srcDir(thirdPartyNotices) }

// The organisation-list server (MASTER-MULTITENANT-PLAN M7), read once at start by DesktopMasterConfig.
// Desktop has no debug build type, so a test build passes -PflashMasterUrl and -PflashMasterListingSpki.
val flashMasterProperties = tasks.register<FlashMasterPropertiesTask>("generateFlashMasterProperties") {
    val values = FlashMasterConfig.read(providers)
    url.set(values.url)
    listingSpki.set(values.listingSpki)
    outputDir.set(layout.buildDirectory.dir("generated/flashMaster"))
}
kotlin.sourceSets.named("jvmMain") { resources.srcDir(flashMasterProperties) }

// The installers also carry the file visibly: jpackage copies appResourcesRootDir/common/ into the
// installed app's resources folder. (The bundled Java runtime ships its own notices in runtime/legal/.)
val installerNotices = tasks.register<Sync>("syncInstallerThirdPartyNotices") {
    from(thirdPartyNotices)
    into(layout.buildDirectory.dir("generated/installerResources/common"))
}
compose.desktop.application.nativeDistributions.appResourcesRootDir.set(layout.buildDirectory.dir("generated/installerResources"))
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(installerNotices) }

// BT-00 radio hardware-spike tools (docs/ui/radio-link-test.md). Not part of the shipped app.
//   ./gradlew :desktop:radioLinkTest                                   -> "Experimental: Radio link test" window
//   ./gradlew :desktop:radioLinkTestCli -PradioArgs="--list"           -> headless; see RadioLinkTestCli.kt for options
// Both run the desktop JVM classpath (jSerialComm comes in through :core:radio).
run {
    val radioMain = kotlin.targets.getByName("jvm").compilations.getByName("main")
    fun registerRadioTool(taskName: String, entryPoint: String, text: String) = tasks.register<JavaExec>(taskName) {
        group = "flash tools"
        description = text
        dependsOn("jvmMainClasses")
        classpath = files(radioMain.output.allOutputs, radioMain.runtimeDependencyFiles)
        mainClass.set(entryPoint)
        // jSerialComm loads its native library; this silences the JDK 24+ restricted-method warning.
        jvmArgs("-Djava.net.preferIPv4Stack=true", "--enable-native-access=ALL-UNNAMED")
        args = (findProperty("radioArgs") as String?)?.split(" ")?.filter { it.isNotBlank() } ?: emptyList()
        standardInput = System.`in`
    }
    registerRadioTool("radioLinkTest", "com.transfer.flash.desktop.RadioLinkTestApp", "Opens the experimental radio link test window (BT-00).")
    registerRadioTool("radioLinkTestCli", "com.transfer.flash.core.radio.diag.RadioLinkTestCliKt", "Headless radio link test; pass options with -PradioArgs=\"--list\" (BT-00).")
    registerRadioTool("radioSpike", "com.transfer.flash.desktop.radiospike.RadioSpikeCliKt", "Runs the BT-R11 Windows Bluetooth radio spike tool (read-only by default; active mode needs owner flag).")
    registerRadioTool("radioGatewayDemo", "com.transfer.flash.desktop.DesktopRadioGatewayDemoAppKt", "Runs the standalone Radio Gateway UI demo window.")
    registerRadioTool("radioAudioProbe", "com.transfer.flash.desktop.radioaudio.RadioAudioProbeKt", "Runs the BT-R10 Windows radio audio endpoint probe (read-only enumeration of audio endpoints and Hands-Free Bluetooth association).")
    registerRadioTool("apexHubShowcase", "com.transfer.flash.desktop.ApexHubShowcaseAppKt", "Runs the standalone Apex Zenith Flash Hub Competition showcase window.")
    registerRadioTool("runShowcase", "com.transfer.flash.desktop.ApexHubShowcaseAppKt", "Runs the standalone Apex Zenith Flash Hub Competition showcase window.")
}

// The BT-00 window and BT-R11 spike tools are hardware-spike tools (ADR-101), not features: keep their classes out of the desktop jar, and so out of the
// MSI/EXE and the uber jar, without moving or renaming the source. The tasks above run from the compiled classes directory
// (radioMain.output.allOutputs), not from this jar, so they are unaffected. `RadioLinkTest*` covers RadioLinkTestApp and the
// file class RadioLinkTestMainKt (+ its lambdas); the Compose compiler also emits ComposableSingletons$RadioLinkTestMainKt.
// The headless CLI lives in :core:radio (core/radio/.../diag), outside this module.
tasks.named<Jar>("jvmJar") {
    manifest { attributes["Implementation-Version"] = desktopAppVersion }
    exclude("com/transfer/flash/desktop/RadioLinkTest*", "com/transfer/flash/desktop/ComposableSingletons\$RadioLinkTest*", "com/transfer/flash/desktop/radiospike/*", "com/transfer/flash/desktop/DesktopRadioGatewayDemoApp*", "com/transfer/flash/desktop/radioaudio/*", "com/transfer/flash/desktop/ApexHubShowcaseApp*")
}

// Flash Hub UI/UX competition entry "Command Deck" (docs/ui/hub-competition-command-deck.md, an isolated design package
// that no production screen references). A preview window, not a feature: the task runs from the compiled classes
// directory and the class is excluded from the jar below, so the product artifact is unchanged.
//   ./gradlew :desktop:opencodeHubShowcase
// Every entry registers its own task this way (see `apexHubShowcase` above). Keep to per-entry names: the generic
// `runShowcase` already belongs to one entry, and two agents cannot share one task name.
run {
    val opencodeHubShowcaseMain = kotlin.targets.getByName("jvm").compilations.getByName("main")
    tasks.register<JavaExec>("opencodeHubShowcase") {
        group = "flash tools"
        description = "Opens the standalone Flash Hub competition showcase for the \"Command Deck\" entry (package opencode)."
        dependsOn("jvmMainClasses")
        classpath = files(opencodeHubShowcaseMain.output.allOutputs, opencodeHubShowcaseMain.runtimeDependencyFiles)
        mainClass.set("com.transfer.flash.desktop.OpencodeHubShowcaseAppKt")
    }
    tasks.named<Jar>("jvmJar") {
        exclude("com/transfer/flash/desktop/OpencodeHubShowcaseApp*", "com/transfer/flash/desktop/ComposableSingletons\$OpencodeHubShowcaseApp*")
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
