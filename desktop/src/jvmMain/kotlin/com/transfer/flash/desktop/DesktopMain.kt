@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import com.transfer.flash.ui.theme.FlashEffects
import com.transfer.flash.ui.theme.FlashPowerSaverEffects
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.transfer.flash.core.common.logging.FlashLog
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.ui.settings.FlashInterfaceScale
import com.transfer.flash.ui.settings.FlashSettingId
import com.transfer.flash.ui.settings.FlashSettingsMath
import com.transfer.flash.ui.theme.FlashLaunchSplashGate
import com.transfer.flash.ui.theme.FlashLaunchSplashOverlay
import com.transfer.flash.ui.theme.FlashMaterialTheme
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashThemePresetCodec
import com.transfer.flash.ui.theme.FlashThemePresetMath
import com.transfer.flash.ui.theme.rememberFlashMotion
import com.shepeliev.webrtckmp.WebRtc
import dev.onvoid.webrtc.logging.Logging
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.TrayState
import androidx.compose.ui.window.rememberTrayState
import com.transfer.flash.ui.navigation.FlashDestination
import com.transfer.flash.ui.navigation.FlashNavigationState
import com.transfer.flash.ui.navigation.rememberFlashNavigationState
import com.transfer.flash.ui.icons.FlashIcons
import org.jetbrains.compose.resources.painterResource
import java.awt.SystemTray
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.BufferedWriter
import java.io.FileWriter
import kotlinx.coroutines.launch

/**
 * Flash desktop entry point (Phase 21, sub-step 21-3).
 *
 * Assembles the desktop composition root ([DesktopEngine] — the no-Hilt, no-`Context`
 * equivalent of `:app`'s `AppEngine`) and opens one window hosting a thin shell over the four
 * shared `:ui:chat` tab screens (Option B: `:app`'s `FlashApp`/`FlashShell` stays Android-only;
 * `:desktop` cannot depend on an `android.application` module).
 *
 * Theme: `FlashTheme` with its system-dark default, exactly like the app's shell. The desktop
 * window has no dynamic-color (Material You) source, so `dynamicAccent` stays off.
 *
 * **Gate status (see the phase file's C3 correction):** this entry point exists and compiles,
 * but running it is NOT the Phase 16 interop gate — that gate needs a physical Android endpoint
 * on the same LAN and remains CLOSED until a human runs G1–G6. Runtime smoke-testing of the
 * desktop window is manual testing, not a gate scenario.
 */
public fun main(args: Array<String> = emptyArray()) {
    // Skiko vsync and framerate tuning to prevent GPU spin on integrated graphics (e.g. Intel UHD 620)
    if (System.getProperty("skiko.vsync.enabled") == null) {
        System.setProperty("skiko.vsync.enabled", "true")
    }
    if (System.getProperty("skiko.fps") == null) {
        System.setProperty("skiko.fps", "60")
    }

    // OPT-O14-06: Cap default Dispatchers.IO thread pool to 16 threads (default is 64 on modern multi-core PCs).
    // Reduces idle thread footprint and stack memory allocation without bottlenecking file I/O or networking.
    if (System.getProperty("kotlinx.coroutines.io.parallelism") == null) {
        System.setProperty("kotlinx.coroutines.io.parallelism", "16")
    }

    // Enforce single-instance: if another instance is already running, forward files or activate, then exit.
    // Before the log sink on purpose (ERROR-744): the sink truncates `desktop.log`, and a duplicate launch used to
    // wipe the running instance's log, the file a bug report depends on.
    val isPrimary = try {
        SingleInstanceController.acquireOrActivate(args = args)
    } catch (e: java.io.IOException) {
        System.err.println("Could not acquire Flash's instance lock: ${e.message}")
        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            javax.swing.JOptionPane.showMessageDialog(
                null,
                "Flash could not open its local data folder. Check access to the folder and try again.",
                "Flash",
                javax.swing.JOptionPane.ERROR_MESSAGE,
            )
        }
        return
    }
    if (!isPrimary) {
        FlashLog.i("MAIN", "Flash is already running. Request forwarded to existing instance. Exiting duplicate instance.")
        return
    }
    installDesktopLogSink()

    installNativeWebRtcLogging()

    application {
        val engine = remember { DesktopEngine() }
        engine.start()
        // Own the controller above the conditional Window and Settings destinations.
        // A stored-ON gateway starts now and keeps the same manager across tray/tab changes.
        val radioGatewayController = remember(engine) {
            com.transfer.flash.desktop.radio.DesktopRadioGatewayController(
                scope = engine.scope,
                onManagerChanged = com.transfer.flash.desktop.radio.DesktopRadioManagers::publish,
            )
        }

        var pendingFilesToShare by remember {
            mutableStateOf(SingleInstanceController.consumeInitialShareFiles())
        }

        // UI-056 / ADR-080: the launch animation plays once per process, at start-up. The gate lives
        // here, above `if (isWindowVisible)`, because hiding to the tray disposes the window's
        // composition and reopening it must not replay the splash. Skip when launched directly into
        // a file share (e.g. "Send with Flash" from Explorer) so the target sheet appears immediately.
        val desktopSettings by engine.settings.collectAsState()
        val powerState = rememberDesktopPowerEffects(FlashPowerSaverEffects.stored(desktopSettings.powerSaverEffects))
        val powerEffects = powerState.value ?: FlashEffects(saving = true)
        val launchSplash = remember { FlashLaunchSplashGate(nowMillis = { System.nanoTime() / 1_000_000L }) }
        LaunchedEffect(launchSplash) {
            val launchEffects = withTimeoutOrNull(250L) {
                snapshotFlow { powerState.value }.filterNotNull().first()
            }
            launchSplash.decide(
                enabled = shouldPlayDesktopLaunchSplash(
                    // D3: a slow first power probe (powerprofilesctl/pmset) must not cancel the splash for the whole run:
                    // only a probe that answered "skip" does.
                    launchAnimationEnabled = engine.settings.value.launchAnimation && launchEffects?.skipLaunch != true,
                    hasInitialShareFiles = pendingFilesToShare.isNotEmpty(),
                ),
            )
        }

    var isWindowVisible by remember { mutableStateOf(true) }
    var isWindowFocused by remember { mutableStateOf(true) }
    var backgroundUnreadCount by remember { mutableStateOf(0) }
    var currentComposeWindow by remember { mutableStateOf<java.awt.Window?>(null) }

    val windowState = rememberWindowState(width = 1200.dp, height = 800.dp)

    fun bringWindowToFront() {
        isWindowVisible = true
        windowState.isMinimized = false
        currentComposeWindow?.let { win ->
            win.isVisible = true
            if (win is java.awt.Frame) {
                val state = win.extendedState
                if ((state and java.awt.Frame.ICONIFIED) != 0) {
                    win.extendedState = state and java.awt.Frame.ICONIFIED.inv()
                }
            }
            win.toFront()
            win.requestFocus()
        }
        backgroundUnreadCount = 0
        DesktopTaskbarBadgeManager.clearBadge(currentComposeWindow)
    }

    val nav = rememberFlashNavigationState()

    // UI-058 H9: `--hub-route=hub/person/<id>` on the command line opens that Hub page once the app is ready.
    val pendingHubRoute = remember {
        val route = if (SingleInstanceController.hasExplicitInviteArg(args)) null else
            com.transfer.flash.ui.hub.FlashHubMath.routeFromArgs(args)
        kotlinx.coroutines.flow.MutableStateFlow(route)
    }

    // Phase 3: Desktop notification manager — native OS balloon / LinuxNotifier D-Bus dispatch
    // remains intentionally unassigned (`sendNotification = null`) in favor of DesktopTransferToastWindow
    // while `origin/linux` branch integration is deferred.
    val notificationManager = remember {
        DesktopNotificationManager(
            engine = engine,
            scope = engine.scope,
            sendNotification = null,
            isWindowVisible = { isWindowVisible },
            activeConversationId = { nav.current.conversationId },
            isNotificationsEnabled = { engine.settings.value.showNotifications },
            isWindowMinimized = { windowState.isMinimized },
            isWindowFocused = { isWindowFocused },
            isAnnouncementNotificationsEnabled = { engine.settings.value.announcementNotifications },
        ).apply {
            onBackgroundMessageReceived = {
                backgroundUnreadCount++
                DesktopTaskbarBadgeManager.updateBadge(currentComposeWindow, backgroundUnreadCount)
            }
            onOpenAnnouncement = { announcementId ->
                javax.swing.SwingUtilities.invokeLater {
                    pendingHubRoute.value = "hub/announcement/$announcementId"
                    bringWindowToFront()
                }
            }
        }
    }

    DisposableEffect(notificationManager) {
        notificationManager.start()
        onDispose { notificationManager.stop() }
    }

    // OPT-O19-07: Downscale discovery to ECO when window is hidden in tray or minimized (guarded by active workloads).
    LaunchedEffect(isWindowVisible, windowState.isMinimized) {
        val active = isWindowVisible && !windowState.isMinimized
        engine.setWindowActive(active)
        notificationManager.onWindowVisibilityChanged(active)
    }

    val trayState = rememberTrayState()
    val ready by engine.ready.collectAsState()
    DesktopMainActivationEffect(
        launchSplash = launchSplash,
        onBringWindowToFront = ::bringWindowToFront,
    )
    val enterpriseCredentials by engine.enterpriseTrustStore.credentials.collectAsState()
    var toastActionError by remember { mutableStateOf<String?>(null) }
    // OPT-O24-08: Cross-platform OS reduce-motion probe (Windows SPI, Linux GNOME/KDE, macOS defaults)
    // collected off the UI thread.
    val osReduceMotion by DesktopOsReduceMotion.preferences.collectAsState(initial = false)
    // Blur plan Q5: Windows "Transparency effects" off keeps the chat bars solid.
    val osTransparency by DesktopOsTransparency.preferences.collectAsState(initial = true)
    var trayNavTick by remember { mutableStateOf(0) }

    LaunchedEffect(ready, enterpriseCredentials != null) {
        if (ready) nav.updateHubEnrolled(enterpriseCredentials != null)
    }

    DisposableEffect(desktopSettings.windowsContextMenu) {
        if (WindowsContextMenuManager.isSupported && desktopSettings.windowsContextMenu) {
            WindowsContextMenuManager.setContextMenuEnabled(true)
        }
        onDispose {}
    }

    val appIconPainter = remember {
        BitmapPainter(DesktopTaskbarBadgeManager.renderIcon(64, badgeCount = 0).toComposeImageBitmap())
    }

    // System Tray (scoped in its own composable so discoveryMode updates do not recompose the window)
    if (SystemTray.isSupported()) {
        DesktopTrayHost(
            engine = engine,
            ready = ready,
            appIconPainter = appIconPainter,
            trayState = trayState,
            isWindowVisible = isWindowVisible,
            trayNavItems = desktopTrayNavItems(nav.hubEnrolled),
            onToggleVisible = {
                if (isWindowVisible) {
                    isWindowVisible = false
                } else {
                    bringWindowToFront()
                }
            },
            onBringToFront = ::bringWindowToFront,
            onNavigateFromTray = { destination ->
                bringWindowToFront()
                trayNavTick++
                if (destination == FlashDestination.Transfers) {
                    nav.openTransfers()
                } else {
                    nav.selectTab(destination)
                }
            },
            onExit = ::exitApplication,
        )
    }

    if (isWindowVisible) {
        Window(
            onCloseRequest = {
                if (desktopSettings.closeToTray && SystemTray.isSupported()) {
                    isWindowVisible = false
                } else {
                    exitApplication()
                }
            },
            title = "Flash",
            icon = appIconPainter,
            state = windowState,
        ) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        // C1: the 640 x 480 dp minimum follows the interface size, capped to the screen's usable
        // area so 150 % on a small screen can still be resized to fit.
        val minimumScale = FlashInterfaceScale.sanitize(desktopSettings.uiScale)
        DisposableEffect(window, density, minimumScale) {
            currentComposeWindow = window
            val usable = runCatching {
                val config = window.graphicsConfiguration
                val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(config)
                val bounds = config.bounds
                java.awt.Dimension(
                    bounds.width - insets.left - insets.right,
                    bounds.height - insets.top - insets.bottom,
                )
            }.getOrNull()
            // AWT units are already OS-scaled (1 unit = 1 dp in Compose Desktop): no density here.
            val minWidth = FlashInterfaceScale.minimumWindowUnits(640, minimumScale, usable?.width ?: 0)
            val minHeight = FlashInterfaceScale.minimumWindowUnits(480, minimumScale, usable?.height ?: 0)
            window.minimumSize = java.awt.Dimension(minWidth, minHeight)

            // Supply multi-resolution high-DPI icons (16, 24, 32, 48, 64px) for OS title bar, Alt+Tab, and taskbar
            window.iconImages = DesktopTaskbarBadgeManager.getBaseIcons()

            // Ensure taskbar reflects current badge state
            DesktopTaskbarBadgeManager.updateBadge(window, backgroundUnreadCount)

            val focusListener = object : java.awt.event.WindowFocusListener {
                override fun windowGainedFocus(e: java.awt.event.WindowEvent?) {
                    isWindowFocused = true
                    backgroundUnreadCount = 0
                    DesktopTaskbarBadgeManager.clearBadge(window)
                    notificationManager.onWindowFocusChanged(true)
                }

                override fun windowLostFocus(e: java.awt.event.WindowEvent?) {
                    isWindowFocused = false
                    notificationManager.onWindowFocusChanged(false)
                }
            }
            window.addWindowFocusListener(focusListener)
            isWindowFocused = window.isFocused

            onDispose {
                window.removeWindowFocusListener(focusListener)
                if (currentComposeWindow == window) {
                    currentComposeWindow = null
                }
            }
        }

        // Reactive settings: Theme Mode and Performance Mode are observed directly from the engine's
        // StateFlow so changes in Settings take effect immediately without requiring an app restart.
        val desktopSettings by engine.settings.collectAsState()
        val darkTheme = FlashSettingsMath.resolveDarkTheme(
            mode = desktopSettings.themeMode,
            systemDark = isSystemInDarkTheme(),
        )
        // Task 7a: a stored .flashtheme contributes only its accent pair; the base palette stays
        // Flash-owned and withAccent re-derives readable fill/link from the accent.
        val themePreset = remember(desktopSettings.themePreset) {
            FlashThemePresetCodec.decodeSelection(desktopSettings.themePreset)
        }
        val themedColors = remember(themePreset, darkTheme) {
            themePreset?.let { FlashThemePresetMath.apply(it, darkTheme) }
                ?: if (darkTheme) FlashColors.dark() else FlashColors.light()
        }
        val effectivePerformanceMode = desktopSettings.effectivePerformance()
        // CHROME-BACKDROP-BLUR: Skiko resolves its renderer on the first frames; retry with short
        // stepped delays and exit as soon as a concrete GraphicsApi is known. A failed or software
        // probe keeps the tint.
        var blurCapability by remember(window) { mutableStateOf(desktopBlurCapability(window.renderApi)) }
        LaunchedEffect(window) {
            val delaysMs = longArrayOf(0L, 50L, 150L, 500L, 1_000L, 2_000L)
            for (delayMs in delaysMs) {
                if (delayMs > 0L) kotlinx.coroutines.delay(delayMs)
                androidx.compose.runtime.withFrameNanos { }
                val api = window.renderApi
                blurCapability = desktopBlurCapability(api)
                if (api != org.jetbrains.skiko.GraphicsApi.UNKNOWN) break
            }
        }
        // OPT-O24-08: Honor OS-level accessibility reduce-motion settings alongside app performance mode
        // C2: the tier is a floor, then the user's "Animations" choice, then the OS (FlashMotionPolicy).
        val reduceMotionResolved = desktopReduceMotion(desktopSettings, osReduceMotion)

        val baseDensity = androidx.compose.ui.platform.LocalDensity.current
        val effectiveDensity = remember(baseDensity, desktopSettings.uiScale) {
            androidx.compose.ui.unit.Density(
                density = baseDensity.density * FlashInterfaceScale.sanitize(desktopSettings.uiScale),
                fontScale = baseDensity.fontScale,
            )
        }

        val fileDialogs = remember { desktopFileDialogs() }
        CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides effectiveDensity,
            // SH-01: an inline video pauses while this window is minimised.
            com.transfer.flash.ui.shims.LocalFlashHostWindow provides window,
            com.transfer.flash.ui.shims.LocalFlashFileDialogs provides fileDialogs,
        ) {
            FlashMaterialTheme(
                darkTheme = darkTheme,
                dynamicColor = desktopSettings.dynamicAccent,
            ) {
                FlashTheme(
                    darkTheme = darkTheme,
                    dynamicAccent = desktopSettings.dynamicAccent,
                    hapticsEnabled = false,
                    minimalChrome = effectivePerformanceMode.minimalChrome,
                    ultraLowUi = effectivePerformanceMode.ultraLowUi,
                    motion = rememberFlashMotion(reduceMotionResolved),
                    colors = themedColors,
                    chromeGlass = desktopSettings.chromeGlass,
                    systemTransparency = osTransparency,
                    blurCapability = blurCapability,
                    highTier = effectivePerformanceMode == FlashPerformanceMode.HIGH,
                    powerEffects = powerEffects,
                    // 2026-12-01: a theme or light/dark change crossfades (HIGH tier only).
                    animatePalette = true,
                ) {
                    // Baseline text colour for the whole desktop window.
                    CompositionLocalProvider(LocalContentColor provides FlashTheme.colors.textPrimary) {
                        val ready by engine.ready.collectAsState()
                        val startError by engine.startError.collectAsState()
                        Box(Modifier.fillMaxSize()) {
                            DesktopShell(
                                engine = engine,
                                themeMode = desktopSettings.themeMode,
                                onThemeModeSelected = { mode ->
                                    engine.storeThemeMode(mode)
                                },
                                window = window,
                                nav = nav,
                                trayNavTick = trayNavTick,
                                externalShareFiles = pendingFilesToShare,
                                onClearExternalShareFiles = { pendingFilesToShare = emptyList() },
                                onQuitApp = { exitApplication() },
                                pendingHubRoute = pendingHubRoute,
                                radioGatewayController = radioGatewayController,
                                notificationActionError = toastActionError,
                                onNotificationActionErrorShown = { toastActionError = null },
                                osReduceMotion = osReduceMotion,
                                splashSettled = launchSplash.phase == FlashLaunchSplashGate.Phase.Skipped ||
                                    launchSplash.phase == FlashLaunchSplashGate.Phase.Finished,
                            )
                            FlashLaunchSplashOverlay(
                                gate = launchSplash,
                                engineSettled = ready || startError != null,
                            )
                        }
                    }
                }
            }
        }
    }
    }

    // Phase 3: Desktop Unified Custom Notification Center and OS Balloon Retirement.
    // Isolated in its own composable so toastCard emissions do not recompose the main Window or Tray.
    DesktopToastWindowHost(
        powerEffects = powerEffects,
        notificationManager = notificationManager,
        desktopSettings = desktopSettings,
        osReduceMotion = osReduceMotion,
        appInForeground = isWindowVisible && isWindowFocused && !windowState.isMinimized,
        onBringToFront = ::bringWindowToFront,
        onActionFailed = { error -> toastActionError = error },
        onOpenConversation = { convId ->
            isWindowVisible = true
            bringWindowToFront()
            nav.navigate(FlashDestination.Conversation, conversationId = convId)
        },
    )

    // Teardown, in a `DisposableEffect` and NOT as a bare statement — this one line is why pairing
    // worked in the harness and not in the app (2026-09-14).
    //
    // A composable body is not a `main` function: it re-executes on every recomposition, and
    // `Window(...)` does **not** block until the window closes — `application { }` is what keeps the
    // process alive (its `runBlocking` parks the main thread, which is exactly what a thread dump
    // shows). So a trailing `engine.stop()` runs ~immediately after the first composition, a few
    // milliseconds after `start()`:
    //
    //  - `scope.cancel()` kills the engine's scope while `assemble()` is still in flight. The
    //    blocking part of the bring-up still runs (the WS server binds, the transports start and
    //    keep their own loops), so the console looks healthy — `Found Flash V760`, multicast bound —
    //    while every `scope.launch` from then on (the dial triggers, the roster collector, the
    //    session collectors) is created on a cancelled scope and never runs.
    //  - Result: a peer in the roster, `active sessions=[]` forever, no dial attempt, no session-up
    //    pairing hello, and a Pair tap that does nothing but report "Couldn't reach …".
    //  - `discoveryImpl?.stopAll()`/`networkImpl?.stop()` in `stop()` no-op, because at that instant
    //    `assemble()` has not yet assigned them — which is why the transports outlived their engine.
    //
    // Keyed on `Unit`, so it disposes only when this content leaves the composition (exit or
    // `exitApplication`), never on a recomposition. `onDispose` runs on the Compose thread, so
    // `stop()` stays a plain synchronous call.
    DisposableEffect(Unit) {
        SingleInstanceController.onActivate = {
            bringWindowToFront()
        }
        SingleInstanceController.onShareFiles = { files ->
            launchSplash.finish()
            bringWindowToFront()
            pendingFilesToShare = (pendingFilesToShare + files).distinctBy { it.absolutePath }
        }
        onDispose {
            SingleInstanceController.onActivate = null
            SingleInstanceController.onShareFiles = null
            SingleInstanceController.release()
            engine.stop()
        }
    }
    }
}

@Composable
private fun DesktopMainActivationEffect(
    launchSplash: FlashLaunchSplashGate,
    onBringWindowToFront: () -> Unit,
) {
    val activationInvite by SingleInstanceController.invites.collectAsState()
    val activationInviteError by SingleInstanceController.inviteErrors.collectAsState()
    LaunchedEffect(activationInvite, activationInviteError) {
        if (activationInvite != null || activationInviteError != null) {
            launchSplash.skip()
            launchSplash.finish()
            onBringWindowToFront()
        }
    }
}

@Composable
private fun ApplicationScope.DesktopTrayHost(
    engine: DesktopEngine,
    ready: Boolean,
    appIconPainter: BitmapPainter,
    trayState: TrayState,
    isWindowVisible: Boolean,
    trayNavItems: List<DesktopTrayNavItem>,
    onToggleVisible: () -> Unit,
    onBringToFront: () -> Unit,
    onNavigateFromTray: (FlashDestination) -> Unit,
    onExit: () -> Unit,
) {
    val currentMode by engine.discoveryMode.collectAsState()
    val modeLabel = FlashSettingsMath.discoveryModeShortLabel(currentMode.name)
    val trayTooltip = if (ready) "Flash - Online ($modeLabel)" else "Flash - Connecting..."

    Tray(
        icon = appIconPainter,
        state = trayState,
        tooltip = trayTooltip,
        onAction = onBringToFront,
        menu = {
            Item(
                text = if (isWindowVisible) "Hide Flash" else "Open Flash",
                onClick = onToggleVisible,
            )
            Separator()
            CheckboxItem(
                text = FlashSettingId.VISIBLE.title,
                checked = currentMode != FlashDiscoveryMode.GHOST,
                onCheckedChange = engine::setVisibleToOthers,
            )
            Item(
                text = "Mode: $modeLabel (Switch)",
                // As in Settings: the box above decides who sees this device, this row only how hard it searches.
                enabled = currentMode != FlashDiscoveryMode.GHOST,
                onClick = { engine.setDiscoveryMode(nextTraySearchMode(currentMode)) },
            )
            Separator()
            trayNavItems.forEach { navItem ->
                Item(
                    text = navItem.label,
                    onClick = { onNavigateFromTray(navItem.destination) },
                )
            }
            Separator()
            Item(
                text = "Quit Flash",
                onClick = onExit,
            )
        },
    )
}

/** The next of Settings' three search choices; hiding is the tray's own checkbox and is never one of them. */
internal fun nextTraySearchMode(current: FlashDiscoveryMode): FlashDiscoveryMode = when (current) {
    FlashDiscoveryMode.STANDARD -> FlashDiscoveryMode.ECO
    FlashDiscoveryMode.ECO -> FlashDiscoveryMode.BOOST
    FlashDiscoveryMode.BOOST, FlashDiscoveryMode.RECEIVE_KIOSK -> FlashDiscoveryMode.STANDARD
    FlashDiscoveryMode.GHOST -> FlashDiscoveryMode.GHOST
}

@Composable
private fun DesktopToastWindowHost(
    powerEffects: FlashEffects,
    notificationManager: DesktopNotificationManager,
    desktopSettings: DesktopSettings,
    osReduceMotion: Boolean,
    appInForeground: Boolean,
    onBringToFront: () -> Unit,
    onActionFailed: (String) -> Unit,
    onOpenConversation: (String) -> Unit,
) {
    val toastCards by notificationManager.toastCards.collectAsState()
    val toastDark = FlashSettingsMath.resolveDarkTheme(mode = desktopSettings.themeMode, systemDark = isSystemInDarkTheme())
    // Task 7a: the toast window is a separate composition, so it must decode the same preset too.
    val toastPreset = remember(desktopSettings.themePreset) {
        FlashThemePresetCodec.decodeSelection(desktopSettings.themePreset)
    }
    val toastColors = remember(toastPreset, toastDark) {
        toastPreset?.let { FlashThemePresetMath.apply(it, toastDark) }
            ?: if (toastDark) FlashColors.dark() else FlashColors.light()
    }
    val toastPerformance = desktopSettings.effectivePerformance()
    val toastBaseDensity = androidx.compose.ui.platform.LocalDensity.current
    val toastEffectiveDensity = remember(toastBaseDensity, desktopSettings.uiScale) {
        androidx.compose.ui.unit.Density(
            density = toastBaseDensity.density * FlashInterfaceScale.sanitize(desktopSettings.uiScale),
            fontScale = toastBaseDensity.fontScale,
        )
    }
    CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides toastEffectiveDensity,
    ) {
        FlashMaterialTheme(darkTheme = toastDark, dynamicColor = desktopSettings.dynamicAccent) {
            FlashTheme(
                darkTheme = toastDark,
                dynamicAccent = desktopSettings.dynamicAccent,
                hapticsEnabled = false,
                minimalChrome = toastPerformance.minimalChrome,
                powerEffects = powerEffects,
                ultraLowUi = toastPerformance.ultraLowUi,
                motion = rememberFlashMotion(desktopReduceMotion(desktopSettings, osReduceMotion)),
                colors = toastColors,
            ) {
                DesktopTransferToastWindow(
                    cards = if (desktopSettings.showNotifications) toastCards else emptyList(),
                    appInForeground = appInForeground,
                    onAction = { action, card ->
                        notificationManager.handleToastAction(
                            action = action,
                            card = card,
                            onReviewPairing = { javax.swing.SwingUtilities.invokeLater { onBringToFront() } },
                            onActionFailed = { error ->
                                javax.swing.SwingUtilities.invokeLater {
                                    onActionFailed(error)
                                    onBringToFront()
                                }
                            },
                            onOpenConversation = { convId ->
                                javax.swing.SwingUtilities.invokeLater {
                                    onOpenConversation(convId)
                                }
                            },
                        )
                    },
                    onDismiss = { id ->
                        notificationManager.dismissToast(id)
                    },
                )
            }
        }
    }
}

internal fun shouldPlayDesktopLaunchSplash(
    launchAnimationEnabled: Boolean,
    hasInitialShareFiles: Boolean,
): Boolean = launchAnimationEnabled && !hasInitialShareFiles

internal data class DesktopTrayNavItem(
    val destination: FlashDestination,
    val label: String,
)

internal fun desktopTrayNavItems(hubEnrolled: Boolean): List<DesktopTrayNavItem> = buildList {
    add(DesktopTrayNavItem(FlashDestination.ChatList, "Chats"))
    if (hubEnrolled) {
        add(DesktopTrayNavItem(FlashDestination.Hub, "Hub"))
    }
    add(DesktopTrayNavItem(FlashDestination.Transfers, "Transfers"))
    add(DesktopTrayNavItem(FlashDestination.NearbyDevices, "Nearby Devices"))
    add(DesktopTrayNavItem(FlashDestination.Settings, "Settings"))
}

/**
 * Forwards webrtc-java's NATIVE log (WASAPI/COM HRESULTs, ADM device opens, APM init) to the
 * console. Java exceptions never carry these failures — the silent buzz/zeros failure mode is
 * only visible here. WARNING, not INFO: INFO logs every ICE ping and buries the call.
 * Raise to [Logging.Severity.INFO] (or VERBOSE) for one run when chasing a live audio fault.
 * Must run before the first call: the fork reads the builder once at factory init.
 * Test-safe: `DesktopEngine` in tests never touches this (no factory init without a call).
 */
private fun installNativeWebRtcLogging() {
    try {
        WebRtc.configureBuilder { loggingSeverity = Logging.Severity.WARNING }
    } catch (_: Throwable) {
        // Native logging is diagnostic-only; never fail the launch for it.
    }
}

/**
 * Tees `FlashLog` to stderr and `<stateDir>/desktop.log` (default `~/.flash/desktop.log`).
 *
 * The file exists because the console is not a reliable record. `:desktop:run` is a Gradle
 * `JavaExec` under a progress renderer that rewrites lines, and stderr from the forked JVM
 * interleaves with Gradle's own output — so a diagnosis has twice now been argued from the
 * *absence* of a line in a pasted console, which is not evidence anyone should have to rely on.
 * The worker preserves admitted record order; overflow and unwritable output are counted/best-effort,
 * so the file must not be described as complete or guaranteed durable.
 *
 * Truncated per run (`append = false`) rather than appended: what a hardware run needs is one
 * run's timeline, and an append-only file quietly grows on a machine where the app is relaunched
 * all day. Format and stream are unchanged from the default JVM sink (`I/WS: message`, stderr) so
 * every existing grep in the runbook keeps working.
 *
 * Deliberately not routed through the engine: `DesktopEngine` is also constructed by tests, which
 * must not write to a user's home directory.
 */
private fun installDesktopLogSink() {
    val file = try {
        DesktopPaths.stateDir().apply { mkdirs() }.resolve("desktop.log")
    } catch (_: Throwable) {
        return
    }
    val output = try {
        BufferedWriter(FileWriter(file, false), 16_384)
    } catch (_: Throwable) {
        // Unwritable home directory: keep the default sink rather than fail the launch.
        return
    }
    val sink = DesktopFileLogSink(output)
    Runtime.getRuntime().addShutdownHook(Thread({
        // The worker alone drains and closes. Never race it with a second shutdown writer.
        sink.closeAndAwait()
    }, "FlashDesktopLogFlusher"))
    FlashLog.installSink(sink)
}

/**
 * C2 (docs/plans/CHAT-CUSTOMIZATION-PORT.md): the desktop's one reduce-motion answer, shared by the
 * main window and the toast window. LOW and ULTRA_LOW always reduce; then the user's "Animations"
 * choice ("Full" overrides the OS, owner Q2); then the OS setting.
 */
internal fun desktopReduceMotion(
    settings: DesktopSettings,
    osReduceMotion: Boolean,
    detected: FlashPerformanceMode = DesktopPerformance.detected.mode,
): Boolean =
    com.transfer.flash.core.common.perf.FlashMotionPolicy.resolveReduceMotion(
        mode = settings.effectivePerformance(detected),
        overrideForcesReduce = com.transfer.flash.ui.settings.FlashMotionPreference
            .fromToken(settings.reduceMotionOverride).forcesReduce,
        systemReduceMotion = osReduceMotion,
    )
