@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash

import com.transfer.flash.ui.chat.FlashChatTextScale
import com.transfer.flash.ui.chat.FlashQuickReactionsCodec
import com.transfer.flash.ui.settings.FlashEnterMode
import android.annotation.SuppressLint
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.transfer.flash.ui.theme.FlashDimensions
import com.transfer.flash.ui.theme.FlashShapes
import com.transfer.flash.ui.theme.FlashSpacing
import com.transfer.flash.ui.theme.FlashText
import com.transfer.flash.ui.theme.FlashBlurCapability
import com.transfer.flash.ui.theme.FlashColors
import com.transfer.flash.ui.theme.FlashThemePresetCodec
import com.transfer.flash.ui.theme.FlashThemePresetMath
import com.transfer.flash.ui.theme.FlashThemeLibrary
import com.transfer.flash.ui.theme.FlashColourTheme
import com.transfer.flash.ui.adaptive.FlashAdaptiveMath
import com.transfer.flash.ui.adaptive.FlashAdaptiveTwoPane
import com.transfer.flash.ui.adaptive.FlashNavigationRail
import com.transfer.flash.ui.adaptive.FlashNavigationRailTab
import com.transfer.flash.ui.adaptive.FlashPlaceholderDetailPane
import com.transfer.flash.ui.adaptive.FlashTransferDetailPane
import com.transfer.flash.ui.adaptive.FlashNearbyDetailPane
import com.transfer.flash.ui.adaptive.FlashWindowSizeClass
import com.transfer.flash.ui.adaptive.rememberFlashAdaptiveWindowWidthDp
import com.transfer.flash.ui.transfers.FlashTransferItemUi
import com.transfer.flash.ui.chat.FlashSharePayloadUi
import com.transfer.flash.ui.chat.FlashShareItemUi
import com.transfer.flash.ui.chat.FlashShareRecipientUi
import com.transfer.flash.ui.chat.FlashShareTargetSheet
import com.transfer.flash.ui.chat.FlashShareTargetMath
import com.transfer.flash.ui.chat.FlashConfirmHost
import com.transfer.flash.ui.chat.FlashEncryptionBadgeState
import com.transfer.flash.ui.chat.FlashEncryptionSheet
import com.transfer.flash.ui.chat.FlashPairingDialog
import com.transfer.flash.ui.chat.FlashSearchScope
import com.transfer.flash.ui.chat.FlashSheetHost
import com.transfer.flash.ui.nearby.FlashManualConnectDialog
import com.transfer.flash.transfer.progressiveMediaFor
import com.transfer.flash.ui.shims.FlashProgressiveMedia
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.transfer.flash.core.messaging.EmptyFlashChatRepository
import com.transfer.flash.core.common.model.FlashDevice
import com.transfer.flash.core.common.model.FlashDeviceId
import com.transfer.flash.core.common.model.FlashTransportType
import com.transfer.flash.core.common.model.FlashPeerPresence
import com.transfer.flash.core.network.FlashSession
import com.transfer.flash.core.network.sweep.SweepRefusal
import com.transfer.flash.core.network.sweep.SweepState
import com.transfer.flash.core.common.perf.FlashMotionPolicy
import com.transfer.flash.core.common.perf.FlashPerformanceMode
import com.transfer.flash.core.common.perf.UiScrollGovernor
import com.transfer.flash.core.common.protocol.FlashProtocol
import com.transfer.flash.core.common.result.getOrNull
import com.transfer.flash.core.discovery.FlashDiscoveredEndpoint
import com.transfer.flash.core.discovery.FlashDiscoveryState
import com.transfer.flash.core.discovery.core.FlashDiscoveryMode
import com.transfer.flash.di.AppEngine
import com.transfer.flash.core.engine.group.GroupFileSender
import com.transfer.flash.debug.DiscoveryEngineHolder
import com.transfer.flash.debug.FlashBackgroundService
import com.transfer.flash.debug.OemBatteryOptimizationHelper
import com.transfer.flash.debug.TranssionGuideDialog
import com.transfer.flash.debug.TranssionSetupGuide
import com.transfer.flash.ui.chat.FlashChatListScreen
import com.transfer.flash.ui.chat.FlashChatDensity
import com.transfer.flash.ui.theme.FlashPowerSaverEffects
import com.transfer.flash.ui.chat.FlashChatAccentCodec
import com.transfer.flash.ui.chat.FlashChatWallpaperCodec
import com.transfer.flash.ui.chat.FlashLookInbox
import com.transfer.flash.ui.chat.FlashLookControls
import com.transfer.flash.ui.chat.FlashChatFolderCodec
import com.transfer.flash.ui.chat.FlashConversationScreen
import com.transfer.flash.ui.navigation.FlashAnimatedScreen
import com.transfer.flash.ui.shell.FlashShellTabs
import com.transfer.flash.ui.navigation.FlashBackStackState
import com.transfer.flash.ui.navigation.FlashDestination
import com.transfer.flash.ui.navigation.FlashNavigationMath
import com.transfer.flash.ui.navigation.FlashNavigationState
import com.transfer.flash.ui.navigation.FlashRecentKeyCache
import com.transfer.flash.ui.navigation.rememberFlashNavigationState
import com.transfer.flash.ui.nearby.FlashNearbyMath
import com.transfer.flash.ui.nearby.FlashNearbyScreen
import com.transfer.flash.ui.nearby.NearbyIdentityUi
import com.transfer.flash.ui.nearby.NearbyNetworkScan
import com.transfer.flash.ui.nearby.NearbyScanBlock
import com.transfer.flash.ui.nearby.NearbyPeerUi
import com.transfer.flash.ui.nearby.NearbyTrustedPeerUi
import com.transfer.flash.ui.nearby.NearbyUiState
import com.transfer.flash.ui.chat.FlashPairingPhase
import com.transfer.flash.core.calling.FlashCallRefusalText
import com.transfer.flash.core.calling.model.FlashCallUiState
import com.transfer.flash.core.calling.model.FlashCallState
import com.transfer.flash.calling.FlashCallAudioRouter
import com.transfer.flash.calling.FlashCallPictureInPicture
import com.transfer.flash.calling.FlashCallProximity
import com.transfer.flash.calling.findActivity
import com.transfer.flash.core.calling.model.FlashCallAudioRoute
import com.transfer.flash.core.calling.model.FlashCallAudioRouting
import com.transfer.flash.calling.FlashCallService
import com.transfer.flash.calling.FlashScreenCaptureService
import com.transfer.flash.core.calling.AndroidScreenCaptureHost
import com.transfer.flash.core.calling.AndroidScreenCaptureSupport
import com.transfer.flash.core.ptt.PttSessionEngine
import com.transfer.flash.ptt.PttSessionOverlay
import com.transfer.flash.pairing.PairingUiModel
import com.transfer.flash.ui.calling.FlashCallScreen
import com.transfer.flash.ui.calling.FlashCallShareHost
import com.transfer.flash.core.enterprise.DeviceNameSyncState
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.ui.settings.FlashDeviceNameSyncStatus
import com.transfer.flash.ui.settings.FlashDisplayNameDialog
import com.transfer.flash.ui.settings.FlashLauncherIconOption
import com.transfer.flash.ui.settings.FlashLauncherIconPresets
import com.transfer.flash.ui.settings.FlashSettingsModel
import com.transfer.flash.ui.settings.FlashSettingsMath
import com.transfer.flash.ui.settings.FlashSettingsPage
import com.transfer.flash.ui.settings.FlashSettingsScreen
import com.transfer.flash.ui.settings.FlashThemeMode
import com.transfer.flash.ui.settings.rememberFlashSettingsNavigation
import com.transfer.flash.core.common.model.FlashChatWallpaper
import com.transfer.flash.core.persistence.settings.FlashSettingsDataStore
import com.transfer.flash.ui.shell.FlashBottomNav
import com.transfer.flash.ui.shell.FlashBottomNavDefaults
import com.transfer.flash.ui.shell.FlashBottomNavItem
import com.transfer.flash.ui.shell.rememberAutoNavVisible
import com.transfer.flash.ui.splash.FlashLaunchSplashProcess
import com.transfer.flash.ui.transfers.FlashTransfersScreen
import com.transfer.flash.ui.transfers.FlashTransfersMath
import com.transfer.flash.ui.transfers.FlashTransferState
import com.transfer.flash.ui.transfers.TransfersUiState
import com.transfer.flash.ui.throttleLatest
import com.transfer.flash.core.transfer.model.FlashTransfer
import com.transfer.flash.core.transfer.model.FlashTransferId
import com.transfer.flash.notifications.FlashNotificationManager
import com.transfer.flash.notifications.FlashNotificationPrefs
import com.transfer.flash.ui.icons.FlashIcons
import com.transfer.flash.core.messaging.model.FlashChatListItemUi
import com.transfer.flash.core.messaging.model.FlashChatSearchResultsUi
import com.transfer.flash.core.messaging.model.FlashConversationUiState
import com.transfer.flash.core.messaging.model.FlashNetworkTransport
import com.transfer.flash.ui.theme.FlashLaunchSplashGate
import com.transfer.flash.ui.theme.FlashLaunchSplashOverlay
import com.transfer.flash.ui.theme.FlashMaterialTheme
import com.transfer.flash.ui.theme.FlashTheme
import com.transfer.flash.ui.theme.rememberFlashMotion
import com.transfer.flash.ui.theme.rememberSystemReduceMotion
import com.transfer.flash.ui.settings.FlashMotionPreference
import com.transfer.flash.ui.settings.FlashNotificationSetting
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Showcase host (Phase 8 app shell, docs/ui-page-plan.md): four-tab FlashBottomNav +
 * FlashNavigationState-driven content. Tab switches reset the stack (selectTab); pushes
 * are reserved for Conversation and overlays. Demo tab states below are shaped exactly
 * like the future C5/C3/C1.4 engine mappings so wiring is substitution, not rewrite.
 */
data class FlashReceivedStorageState(
    val totalBytes: Long? = null,
    val isLoading: Boolean = false,
    val hasError: Boolean = false,
    val isClearing: Boolean = false,
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var appEngine: AppEngine

    // #13: POST_NOTIFICATIONS is a runtime permission on Android 13+ (TIRAMISU). Deferred until
    // after the launch splash settles and paired with an inline rationale / Settings fallback.
    private val hasNotificationPermission = MutableStateFlow(true)
    private val notificationPromptedBefore = MutableStateFlow(false)
    private val notificationBannerDismissed = MutableStateFlow(false)
    private val shouldShowNotificationRationale = MutableStateFlow(false)

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            getSharedPreferences(PERMISSION_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_NOTIFICATIONS_PROMPTED, true)
                .apply()
            notificationPromptedBefore.value = true
            hasNotificationPermission.value = granted
            shouldShowNotificationRationale.value = !granted &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ActivityCompat.shouldShowRequestPermissionRationale(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS,
                )
        }

    /**
     * ADR-102 (UI-050g): the system's screen-capture consent dialog. A field-level launcher so it survives configuration
     * changes; [screenCaptureConsentWaiter] carries the answer back to the capturer, which is suspended on it while the
     * dialog is up.
     */
    private var screenCaptureConsentWaiter: CompletableDeferred<Intent?>? = null
    private val screenCaptureConsentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val waiter = screenCaptureConsentWaiter
            screenCaptureConsentWaiter = null
            waiter?.complete(if (result.resultCode == android.app.Activity.RESULT_OK) result.data else null)
        }

    /**
     * Bug 7: conversation a notification-tap wants to open. Emitted from [onNewIntent] and
     * from the cold-start intent in [onCreate]; consumed by [FlashShell] once the engine
     * is ready (it needs the real repository + navigator), then nulled. A plain
     * MutableStateFlow shared between the activity and the shell in the same process.
     */
    private val pendingNotificationConversation = MutableStateFlow<String?>(null)
    private val pendingCallAnswer = MutableStateFlow(false)
    /**
     * Deferred hardware PTT press (Phase 3): set when a press surfaces the app while
     * backgrounded/unpermitted/pre-boot. The session overlay consumes it (permission
     * prompt included) once the engine is ready — the background itself can never start
     * capture (API 34+ forbids, API 28+ silences).
     */
    private val pendingPttPress = MutableStateFlow(false)

    /**
     * Whether the OS currently exempts Flash from battery optimisation (ERROR-031 / D7).
     *
     * Read here rather than in Compose because the value can only change while the user is away in
     * the system prompt, so [onResume] is exactly the refresh point — and reading it from the
     * activity avoids depending on a lifecycle-aware Compose API just to notice that. Shared with
     * the shell the same way [pendingNotificationConversation] is: one MutableStateFlow, one process.
     */
    private val ignoringBatteryOptimizations = MutableStateFlow(false)

    /** HIB-03: the Transsion set-up guide, opened from the same Settings entry as the battery prompt. */
    private val transsionGuideVisible = MutableStateFlow(false)

    private val pendingShare = MutableStateFlow<FlashSharePayloadUi?>(null)
    private val pendingWidgetSendPicker = MutableStateFlow(false)
    private val widgetSendPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) {
                uris.forEach { uri ->
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                }
                resolvePendingShare(uris, null)
            }
        }
    private val pendingShortcutTab = MutableStateFlow<FlashDestination?>(null)
    private val pendingJoinLink = MutableStateFlow<String?>(null)
    private val pendingEnrollLink = MutableStateFlow<String?>(null)
    /** UI-058: `hub/announcement/<id>` or `hub/person/<deviceId>` from a notification (explicit intent extra); validated by the Hub before use. */
    private val pendingHubRoute = MutableStateFlow<String?>(null)

    private val receivedStorageState = MutableStateFlow(FlashReceivedStorageState())
    private var receivedStorageJob: Job? = null

    /**
     * ADR-102 (UI-050g): gives `:core:calling` the two things only this activity can provide for a screen share — the
     * system consent dialog and the `mediaProjection` foreground service. Installed on every create (a recreated
     * activity owns a new consent launcher); the capturer reads it per share, so a process that never got here simply
     * cannot present.
     */
    private fun installScreenCaptureSupport() {
        AndroidScreenCaptureSupport.install(object : AndroidScreenCaptureHost {
            override suspend fun requestConsent(): Intent? = requestScreenCaptureConsent()
            override suspend fun startProjection(): Boolean = FlashScreenCaptureService.startAndAwait(this@MainActivity)
            override fun stopProjection() = FlashScreenCaptureService.stop(this@MainActivity)
        })
    }

    /**
     * Shows the system consent dialog and suspends until it is answered (null when refused). Android 14+ lets the user
     * pick the whole screen or a single app (`MediaProjectionConfig.createConfigForUserChoice`); before that the display
     * is the only choice.
     */
    private suspend fun requestScreenCaptureConsent(): Intent? = withContext(Dispatchers.Main) {
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return@withContext null
        // One dialog at a time. A second request while the dialog is up waits for the same answer: the launcher delivers
        // exactly one result, so a waiter of its own would sit there until the timeout and then report a refusal nobody
        // made. (Two shares from one consent cannot happen: the session allows one presenter, and Android refuses a
        // second projection on the same consent anyway.)
        screenCaptureConsentWaiter?.let { pending ->
            return@withContext withTimeoutOrNull(SCREEN_CAPTURE_CONSENT_TIMEOUT_MS) { pending.await() }
        }
        val waiter = CompletableDeferred<Intent?>()
        screenCaptureConsentWaiter = waiter
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
        } else {
            manager.createScreenCaptureIntent()
        }
        screenCaptureConsentLauncher.launch(intent)
        // The dialog is modal. The timeout only guards the case where no answer ever arrives (the activity went away).
        try {
            withTimeoutOrNull(SCREEN_CAPTURE_CONSENT_TIMEOUT_MS) { waiter.await() }
        } finally {
            if (screenCaptureConsentWaiter === waiter) screenCaptureConsentWaiter = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must be called before super.onCreate to take over the theme's splash window.
        //
        // UI-056 / ADR-080: on a cold start the handwritten Ink splash (Compose) follows the system
        // splash and plays to its end. The process-wide gate decides once whether it plays:
        //  - Pending: the "Launch animation" setting is being read. Hold the system splash.
        //  - Playing: release the system splash at once and fade it into the Ink splash.
        //  - Skipped / Finished (setting off, a call answer or PTT press, or not the first window of
        //    this process): the old rule. Hold the system splash for as long as the engine takes to
        //    boot, with no fixed minimum, and release on a start failure so it never traps the user.
        val splashScreen = installSplashScreen()
        val launchSplash = FlashLaunchSplashProcess.gate
        if (shouldSkipLaunchSplashForIntent(intent)) launchSplash.skip()
        splashScreen.setKeepOnScreenCondition {
            when (launchSplash.phase) {
                FlashLaunchSplashGate.Phase.Pending -> true
                FlashLaunchSplashGate.Phase.Playing -> false
                FlashLaunchSplashGate.Phase.Skipped, FlashLaunchSplashGate.Phase.Finished ->
                    !appEngine.ready.value && appEngine.startError.value == null
            }
        }
        splashScreen.setOnExitAnimationListener { provider ->
            // With a listener set, the app must remove the system splash itself (androidx docs).
            if (launchSplash.phase == FlashLaunchSplashGate.Phase.Playing) {
                provider.view.animate()
                    .alpha(0f)
                    .setDuration(SYSTEM_SPLASH_FADE_MS)
                    .withEndAction { provider.remove() }
                    .start()
            } else {
                provider.remove()
            }
        }
        super.onCreate(savedInstanceState)
        if (launchSplash.phase == FlashLaunchSplashGate.Phase.Pending) {
            lifecycleScope.launch {
                // Bounded DataStore reads. A read slower than this means a struggling device, which is
                // the wrong moment to add an animation: skip it rather than hold the splash longer.
                val enabled = withTimeoutOrNull(LAUNCH_SETTING_READ_TIMEOUT_MS) {
                    val settings = appEngine.settingsStore
                    settings.launchAnimation.first() && !readLaunchEffects(
                        this@MainActivity, FlashPowerSaverEffects.stored(settings.powerSaverEffects.first()),
                    ).skipLaunch
                } ?: false
                launchSplash.decide(enabled)
            }
        }
        enableEdgeToEdge()
        loadNotificationPermissionPrefs()
        refreshNotificationPermissionState()
        installScreenCaptureSupport()
        // OPT-O01-02: initialize notification channels off the main thread to avoid blocking Binder IPCs on launch.
        lifecycleScope.launch(Dispatchers.Default) {
            FlashNotificationManager.initChannels(this@MainActivity)
        }
        // Bug 7: a notification tap can cold-start the activity (no onNewIntent on cold
        // start) — consume the launch intent here too, only on initial create so config-change
        // recreation (uiMode / fontScale / locale) never replays an already-handled intent.
        if (savedInstanceState == null) {
            dispatchIncomingIntent(intent)
        } else if (savedInstanceState.getBoolean(STATE_SHARE_PENDING, false)) {
            // A-04 / J-06 (review 2026-12-17): a share that was still waiting for a target when the activity was recreated
            // (locale, ui mode) or the process was killed lives only in this instance's state; take it again from the intent.
            handleIncomingIntent(intent)
        }
        // Boot the real WS mesh stack once, idempotently. The holder de-dupes against the Dev
        // Console / background service, so this never spins up a second server. Failures are
        // captured into appEngine.startError (permission gating lands in Phase 4).
        appEngine.start()
        setContent {
            FlashApp(
                engine = appEngine,
                pendingNotificationConversation = pendingNotificationConversation,
                pendingCallAnswer = pendingCallAnswer,
                pendingPttPress = pendingPttPress,
                pendingShare = pendingShare,
                pendingWidgetSendPicker = pendingWidgetSendPicker,
                onLaunchWidgetSendPicker = { widgetSendPickerLauncher.launch(arrayOf("*/*")) },
                pendingShortcutTab = pendingShortcutTab,
                pendingJoinLink = pendingJoinLink,
                pendingEnrollLink = pendingEnrollLink,
                pendingHubRoute = pendingHubRoute,
                onEnableBackgroundTransfers = ::requestIgnoreBatteryOptimizations,
                ignoringBatteryOptimizations = ignoringBatteryOptimizations,
                transsionGuideVisible = transsionGuideVisible,
                onOpenTranssionTarget = { target ->
                    if (!OemBatteryOptimizationHelper.openTarget(this, target)) {
                        Toast.makeText(
                            this,
                            TranssionTargetFeedback.failureMessage(target),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                },
                receivedStorageState = receivedStorageState,
                onRefreshStorageUsage = ::refreshReceivedStorageUsage,
                onClearReceivedFiles = ::clearReceivedFiles,
                onRestartApp = ::restartApp,
                onExportLogs = ::exportLogs,
                hasNotificationPermission = hasNotificationPermission,
                notificationPromptedBefore = notificationPromptedBefore,
                notificationBannerDismissed = notificationBannerDismissed,
                shouldShowNotificationRationale = shouldShowNotificationRationale,
                onRequestNotificationPermission = ::requestNotificationPermissionFromBanner,
                onOpenNotificationSettings = ::openAppNotificationSettings,
                onDismissNotificationBanner = ::dismissNotificationBanner,
            )
        }
        // OPT-O01-02: Defer recursive scanReceivedFilesBytes() to on-demand navigation in Settings
    }

    override fun onResume() {
        super.onResume()
        // The exemption can only have changed while we were away in the system prompt (or in the
        // OEM battery screen), so re-read it here — this is what makes the Settings row reflect
        // reality instead of whatever was true at launch.
        refreshBatteryOptimizationState()
        refreshNotificationPermissionState()
        FlashBackgroundService.reevaluateKeepAlive()
    }

    override fun onStart() {
        super.onStart()
        // Bug 6: launch while this activity is user-visible. Android 12+ rejects most foreground-
        // service starts from the background, so engine startup must not launch this asynchronously.
        // onStop does not stop the service outright: it only lets an idle mesh (no peer, no transfer, no hub relay,
        // and no "Keep listening in the background" opt-in) do so after a grace period — ADR-232.
        FlashBackgroundService.start(this, fromVisibleActivity = true)
        // Bug 7: notifications must be suppressed only while we're genuinely on screen — not
        // merely while the process lives (the service keeps the process alive across onStop).
        FlashNotificationManager.appForeground = true
        FlashNotificationManager.clearPairingRequest(this)
        FlashNotificationManager.clearPttPing(this)
        DiscoveryEngineHolder.setUiStarted(true)
    }

    override fun onStop() {
        super.onStop()
        FlashNotificationManager.appForeground = false
        DiscoveryEngineHolder.setUiStarted(false)
        // OPT-O13-06: leaving the screen is not a change of mesh state, so the idle-stop timer is asked again here.
        // With nobody connected and nothing queued it lowers the service's foreground profile 30 s from now; a return
        // to the foreground (onStart restarts the service) or a peer arriving in that window cancels the stop.
        FlashBackgroundService.reevaluateIdleStop()
    }

    override fun onDestroy() {
        // ADR-102: the screen-capture host is this activity (a consent launcher and the projection service). Dropping it
        // keeps the process-wide seam from holding a destroyed activity; a recreated one installs its own in onCreate.
        // A share already open keeps the host it was opened with, through its handle.
        // A consent dialog still open now has nobody to deliver its answer to (a recreated activity owns a new
        // launcher), so the capturer is told "refused" at once instead of waiting out the 5-minute guard.
        screenCaptureConsentWaiter?.complete(null)
        screenCaptureConsentWaiter = null
        AndroidScreenCaptureSupport.uninstall()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_PENDING, pendingShare.value != null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (shouldSkipLaunchSplashForIntent(intent)) {
            FlashLaunchSplashProcess.gate.skip()
            FlashLaunchSplashProcess.gate.finish()
        }
        dispatchIncomingIntent(intent)
    }

    private fun shouldSkipLaunchSplashForIntent(intent: Intent?): Boolean =
        FlashLaunchSplashProcess.isTimeCriticalLaunch(intent) ||
            (intent?.action == Intent.ACTION_VIEW &&
                parseWebInvite(intent.data) != null) ||
            LaunchEntryPolicy.shouldSkipLaunchSplash(
                action = intent?.action,
                dataScheme = intent?.data?.scheme,
                hasAnswerCallExtra = intent?.getBooleanExtra(
                    com.transfer.flash.calling.FlashCallActionReceiver.EXTRA_ANSWER_CALL,
                    false,
                ) == true,
                hasPttPressExtra = intent?.getBooleanExtra(PttSessionEngine.EXTRA_PTT_PRESS, false) == true,
                hasConversationExtra = !intent?.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID).isNullOrBlank(),
                hasHubRouteExtra = !intent?.getStringExtra(EXTRA_HUB_ROUTE).isNullOrBlank(),
            )

    private fun dispatchIncomingIntent(intent: Intent?) {
        if (intent == null) return
        // Bug 7: notification tap on cold start or singleTop resume.
        // The conversation is identified by this extra alone, which is why a conversation launcher shortcut
        // (action com.transfer.flash.action.VIEW_CONVERSATION, same extra) needs no branch of its own in
        // handleIncomingIntent — it opens the thread by the identical route a notification tap takes.
        intent.getStringExtra(FlashNotificationManager.EXTRA_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
            ?.let { pendingNotificationConversation.value = it }
        intent.getStringExtra(EXTRA_HUB_ROUTE)
            ?.takeIf { it.isNotBlank() }
            ?.let { pendingHubRoute.value = it }
        if (intent.getBooleanExtra(com.transfer.flash.calling.FlashCallActionReceiver.EXTRA_ANSWER_CALL, false)) {
            pendingCallAnswer.value = true
        }
        if (intent.getBooleanExtra(PttSessionEngine.EXTRA_PTT_PRESS, false)) {
            pendingPttPress.value = true
        }
        handleIncomingIntent(intent)
    }

    private fun extractUrisFromIntent(intent: Intent): ShareUriPartition {
        val result = linkedSetOf<Uri>()
        // 1. ClipData (preferred in modern Android)
        intent.clipData?.let { clipData ->
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i).uri?.let { result.add(it) }
            }
        }
        // 2. EXTRA_STREAM (single item)
        if (intent.action == Intent.ACTION_SEND) {
            val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            streamUri?.let { result.add(it) }
        }
        // 3. EXTRA_STREAM (multiple items)
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val streamUris: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            streamUris?.let { result.addAll(it) }
        }
        // R-05: this activity is an exported share target, so every URI below was chosen by the calling app. Only plain
        // content: URIs of OTHER apps are opened; file: URIs and Flash's own providers would make Flash read its own
        // private storage on a stranger's behalf. `intent.data` is deliberately NOT folded in (it is not a share payload).
        val (accepted, rejected) = result.partition { ShareUriPolicy.accepts(it.scheme, it.authority, packageName) }
        return ShareUriPartition(accepted = accepted, rejected = rejected)
    }

    private fun resolvePendingShare(uris: List<Uri>, text: String?) {
        lifecycleScope.launch(Dispatchers.IO) {
            val items = uris.map { uri ->
                val (name, size) = resolveContentUriNameAndSize(applicationContext, uri)
                val mime = guessMimeType(name, uri.toString(), applicationContext)
                FlashShareItemUi(
                    uri = uri.toString(),
                    name = name,
                    sizeBytes = size,
                    mimeType = mime,
                )
            }
            pendingShare.value = FlashSharePayloadUi(
                items = items,
                text = text?.ifBlank { null },
            )
        }
    }

    private fun parseWebInvite(uri: Uri?): String? =
        parseWebInviteUri(uri?.toString(), BuildConfig.INVITE_LINK_HOST, BuildConfig.HUB_INVITE_LINK_HOST)

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data
                if (data != null) {
                    val invite = if (data.scheme == "flash") data else parseWebInvite(data)?.let(Uri::parse)
                    when (invite?.host) {
                        "g" -> pendingJoinLink.value = invite.toString()
                        "enroll" -> pendingEnrollLink.value = invite.toString()
                    }
                }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val partition = extractUrisFromIntent(intent)
                if (partition.rejected.isNotEmpty()) {
                    val hasFileUri = partition.rejected.any { it.scheme.equals("file", ignoreCase = true) }
                    val message = ShareUriFeedback.rejectedMessage(
                        hasFileUri = hasFileUri,
                        acceptedCount = partition.accepted.size,
                        hasTextFallback = !text.isNullOrBlank(),
                    )
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
                if (partition.accepted.isNotEmpty() || !text.isNullOrBlank()) {
                    resolvePendingShare(partition.accepted, text)
                }
            }
            "com.transfer.flash.action.SHORTCUT_SEND" -> {
                pendingWidgetSendPicker.value = true
            }
            "com.transfer.flash.action.SHORTCUT_NEARBY",
            "android.service.quicksettings.action.QS_TILE_PREFERENCES",
            FlashNotificationManager.ACTION_VIEW_NEARBY -> {
                pendingShortcutTab.value = FlashDestination.NearbyDevices
            }
            "com.transfer.flash.action.SHORTCUT_CHATS" -> {
                pendingShortcutTab.value = FlashDestination.ChatList
            }
            FlashNotificationManager.ACTION_VIEW_TRANSFERS -> {
                val transferId = intent.getStringExtra(FlashNotificationManager.EXTRA_TRANSFER_ID)
                if (transferId != null) {
                    FlashNotificationManager.clearTransfer(this, transferId)
                }
                pendingShortcutTab.value = FlashDestination.Transfers
            }
            FlashNotificationManager.ACTION_OPEN_FILE -> {
                val transferId = intent.getStringExtra(FlashNotificationManager.EXTRA_TRANSFER_ID)
                if (transferId != null) {
                    FlashNotificationManager.clearTransfer(this, transferId)
                }
                val path = intent.getStringExtra(FlashNotificationManager.EXTRA_FILE_PATH)
                // The activity is exported, so any app can send this action: only a real file of ours is opened (SEC-D11-01).
                val receivedRoots = listOf(com.transfer.flash.debug.DiscoveryEngineHolder.receivedFilesRoot(this))
                if (path != null && isOpenableReceivedPath(path, receivedRoots)) {
                    openAttachment(this, path, guessMimeType(path, path, this))
                }
                pendingShortcutTab.value = FlashDestination.Transfers
            }
        }
    }

    private fun refreshReceivedStorageUsage() {
        receivedStorageJob?.cancel()
        receivedStorageJob = lifecycleScope.launch {
            val cached = receivedStorageState.value.totalBytes
            receivedStorageState.value = FlashReceivedStorageState(
                totalBytes = cached,
                isLoading = true,
            )
            val result = withContext(Dispatchers.IO) {
                runCatching { scanReceivedFilesBytes() }
            }
            receivedStorageState.value = result.fold(
                onSuccess = { total -> FlashReceivedStorageState(totalBytes = total) },
                onFailure = { FlashReceivedStorageState(totalBytes = cached, hasError = true) },
            )
        }
    }

    /**
     * Relaunches the app so a setting the engine reads once at start (the swarm switch) takes effect. The launch intent is
     * handed to the system first and the process ends afterwards; the short delay lets the setting that was just changed
     * reach its store.
     */
    private fun restartApp() {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (launch == null) {
            Toast.makeText(this, "Close and reopen Flash to apply this", Toast.LENGTH_LONG).show()
            return
        }
        // A-05 (review 2026-12-17): on the main looper, not lifecycleScope, so destroying this activity during the wait (the
        // person backgrounds Flash, a configuration change) cannot cancel the restart halfway and leave the new setting
        // shown but the engine still running the old one. The application context outlives this activity.
        val app = applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            app.startActivity(launch)
            android.os.Process.killProcess(android.os.Process.myPid())
        }, RESTART_SETTLE_MS)
    }

    /** Shares Flash's own rotating log (all files, oldest first) as one text file with a short device header. */
    private fun exportLogs() {
        lifecycleScope.launch {
            val shareUri = withContext(Dispatchers.IO) {
                runCatching {
                    val sink = (application as com.transfer.flash.di.FlashApplication).fileLog
                    sink.flush()
                    val dir = java.io.File(cacheDir, "log-export").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val out = java.io.File(dir, "flash-log-" + System.currentTimeMillis() + ".txt")
                    // Session header + live snapshot (docs/testing/PROBES.md): build, device, clock offset, switches, and every
                    // connected peer / group member with its features and paired / vouched state, as they are right now.
                    val versionName = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
                    val header = com.transfer.flash.debug.FlashLogContext.exportLines(appEngine, versionName, System.currentTimeMillis())
                    out.bufferedWriter().use { w ->
                        w.write(
                            "Flash log export; Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + "); " +
                                Build.MANUFACTURER + " " + Build.MODEL + "\n",
                        )
                        header.forEach { w.write(it + "\n") }
                        sink.files().forEach { f -> f.bufferedReader().use { it.copyTo(w) } }
                    }
                    androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", out)
                }.getOrNull()
            }
            if (shareUri == null) {
                Toast.makeText(this@MainActivity, "Can't export the log", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { startActivity(Intent.createChooser(send, "Share Flash log")) }
                .onFailure { Toast.makeText(this@MainActivity, "No app to share with", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun clearReceivedFiles() {
        receivedStorageJob?.cancel()
        receivedStorageJob = lifecycleScope.launch {
            val cached = receivedStorageState.value.totalBytes
            receivedStorageState.value = FlashReceivedStorageState(
                totalBytes = cached,
                isClearing = true,
            )
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    deleteReceivedFilesInsideOwnedRoot()
                    scanReceivedFilesBytes()
                }
            }
            receivedStorageState.value = result.fold(
                onSuccess = { total -> FlashReceivedStorageState(totalBytes = total) },
                onFailure = {
                    val rescanned = withContext(Dispatchers.IO) {
                        runCatching { scanReceivedFilesBytes() }.getOrNull()
                    }
                    FlashReceivedStorageState(totalBytes = rescanned ?: cached, hasError = true)
                },
            )
        }
    }

    /** Scans only the exact root constructed and used by DiscoveryEngineHolder's receive pipeline. */
    private fun scanReceivedFilesBytes(): Long {
        val root = DiscoveryEngineHolder.receivedFilesRoot(this).canonicalFile
        if (!root.exists()) return 0L
        val rootPrefix = root.path + File.separator
        var total = 0L
        root.walkBottomUp().forEach { entry ->
            if (entry == root || !entry.isFile) return@forEach
            val canonical = entry.canonicalFile
            check(canonical.path.startsWith(rootPrefix)) { "Received file escaped the app-owned root" }
            val length = canonical.length().coerceAtLeast(0L)
            total = if (Long.MAX_VALUE - total < length) Long.MAX_VALUE else total + length
        }
        return total
    }

    /** Deletes children only; the app-owned root itself and every path outside it are preserved. */
    private fun deleteReceivedFilesInsideOwnedRoot() {
        val root = DiscoveryEngineHolder.receivedFilesRoot(this).canonicalFile
        if (!root.exists()) return
        val rootPrefix = root.path + File.separator
        root.walkBottomUp().forEach { entry ->
            if (entry == root) return@forEach
            val canonical = entry.canonicalFile
            check(canonical.path.startsWith(rootPrefix)) { "Refusing to delete outside the received-files root" }
            if (!entry.delete()) {
                throw IOException("Could not clear received files")
            }
        }
    }

    /**
     * Bug 6 (OEM kill layer): asks the system to exempt Flash from AOSP battery
     * optimization (Doze/App Standby). Triggered by the existing Settings "Background
     * transfers" toggle so the request is always user-initiated — the standard pattern
     * for messengers/transfer apps. Once the AOSP exemption is held, the same entry points open
     * the OEM power manager (Xiaomi autostart, Transsion Phone Master, …) via
     * [OemBatteryOptimizationHelper], when one resolves on this device. See
     * docs/android-platform-notes.md.
     */
    private fun requestIgnoreBatteryOptimizations() {
        // Transsion: one guide lists the system prompt and the Phone Master screens together.
        if (TranssionSetupGuide.appliesTo(OemBatteryOptimizationHelper.currentBrand)) {
            transsionGuideVisible.value = true
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val powerManager = getSystemService(PowerManager::class.java)
            if (powerManager != null && !powerManager.isIgnoringBatteryOptimizations(packageName)) {
                runCatching {
                    startActivity(
                        Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName"),
                        ),
                    )
                }
                return
            }
        }
        // AOSP exemption already held: the remaining kill layer is the OEM power manager.
        OemBatteryOptimizationHelper.resolveOemIntent(this)?.let { runCatching { startActivity(it) } }
    }

    /**
     * Publishes the current battery-optimisation exemption for the Settings row (ERROR-031 / D7).
     * Below API 23 there is no Doze to be exempt from, so report `true` rather than scaring the user
     * about a restriction that does not exist on their build.
     */
    private fun refreshBatteryOptimizationState() {
        ignoringBatteryOptimizations.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) ?: false
        } else {
            true
        }
    }

    private fun loadNotificationPermissionPrefs() {
        val prefs = getSharedPreferences(PERMISSION_PREFS_NAME, Context.MODE_PRIVATE)
        notificationPromptedBefore.value = prefs.getBoolean(KEY_NOTIFICATIONS_PROMPTED, false)
        notificationBannerDismissed.value = prefs.getBoolean(KEY_NOTIFICATIONS_BANNER_DISMISSED, false)
    }

    private fun refreshNotificationPermissionState() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            hasNotificationPermission.value = true
            shouldShowNotificationRationale.value = false
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        hasNotificationPermission.value = granted
        shouldShowNotificationRationale.value = !granted &&
            ActivityCompat.shouldShowRequestPermissionRationale(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            )
    }

    private fun requestNotificationPermissionFromBanner() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openAppNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        }
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        if (runCatching { startActivity(intent) }.isFailure) {
            runCatching { startActivity(fallback) }
        }
    }

    private fun dismissNotificationBanner() {
        notificationBannerDismissed.value = true
        getSharedPreferences(PERMISSION_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NOTIFICATIONS_BANNER_DISMISSED, true)
            .apply()
    }
}

/** A-04: the share sheet was still open when the instance state was saved. */
private const val STATE_SHARE_PENDING = "flash_share_pending"
/** A-05: lets the setting that asked for the restart reach its store before the process goes. */
private const val RESTART_SETTLE_MS: Long = 500L
private const val PERMISSION_PREFS_NAME = "flash_permission_prefs"
private const val KEY_NOTIFICATIONS_PROMPTED = "notifications_prompted"
private const val KEY_NOTIFICATIONS_BANNER_DISMISSED = "notifications_banner_dismissed"

/** UI-056: how long the system splash takes to fade into the Ink splash. */
/** Intent extra with a Hub route (`hub/announcement/<id>`, `hub/person/<deviceId>`); validated before use (UI-058 H9). */
internal const val EXTRA_HUB_ROUTE: String = FlashNotificationManager.EXTRA_HUB_ROUTE

private const val SYSTEM_SPLASH_FADE_MS: Long = 200L

/** UI-056: the longest the system splash waits for the "Launch animation" setting before skipping it. */
private const val LAUNCH_SETTING_READ_TIMEOUT_MS: Long = 1_000L

/** ADR-102: how long a screen-share start waits for the system consent dialog before it gives up. */
private const val SCREEN_CAPTURE_CONSENT_TIMEOUT_MS: Long = 5L * 60L * 1_000L

/**
 * TGFIX finding 4: the toast for a call the coordinator refused names its real cause
 * ([com.transfer.flash.core.calling.CallStartRefusal]) instead of the old fixed "must be paired"
 * sentences, which blamed pairing when the hub was simply down. Shared with Desktop.
 */
private fun callRefusalMessage(engine: AppEngine, video: Boolean, group: Boolean): String =
    FlashCallRefusalText.forRefusal(
        refusal = engine.calls?.lastStartRefusal,
        relayOnly = DiscoveryEngineHolder.relayOnlyCalls,
        relayAvailable = engine.enterpriseHub?.validCallIceConfig().hasTurnRelay(),
        video = video,
        group = group,
    )

/** #14: maps the UI theme enum to/from the persisted DataStore string keys (pure, JVM-testable). */
object SettingsKeys {
    fun themeModeFromKey(key: String): FlashThemeMode = when (key) {
        FlashSettingsDataStore.THEME_MODE_LIGHT -> FlashThemeMode.Light
        FlashSettingsDataStore.THEME_MODE_DARK -> FlashThemeMode.Dark
        else -> FlashThemeMode.System
    }

    fun themeModeToKey(mode: FlashThemeMode): String = when (mode) {
        FlashThemeMode.Light -> FlashSettingsDataStore.THEME_MODE_LIGHT
        FlashThemeMode.Dark -> FlashSettingsDataStore.THEME_MODE_DARK
        FlashThemeMode.System -> FlashSettingsDataStore.THEME_MODE_SYSTEM
    }
}

typealias PendingSharePayload = FlashSharePayloadUi

@Composable
fun FlashApp(
    engine: AppEngine,
    pendingNotificationConversation: MutableStateFlow<String?> = MutableStateFlow(null),
    /** Notification answer-button: true when the user tapped "Answer" on the incoming-call notification. */
    pendingCallAnswer: MutableStateFlow<Boolean> = MutableStateFlow(false),
    /** Deferred hardware PTT press (Phase 3): consumed by the session overlay once ready. */
    pendingPttPress: MutableStateFlow<Boolean> = MutableStateFlow(false),
    /** Pending shared files/text from Android ACTION_SEND / ACTION_SEND_MULTIPLE. */
    pendingShare: MutableStateFlow<PendingSharePayload?> = MutableStateFlow(null),
    pendingWidgetSendPicker: MutableStateFlow<Boolean> = MutableStateFlow(false),
    onLaunchWidgetSendPicker: () -> Unit = {},
    /** Pending static app shortcut navigation target. */
    pendingShortcutTab: MutableStateFlow<FlashDestination?> = MutableStateFlow(null),
    pendingJoinLink: MutableStateFlow<String?> = MutableStateFlow(null),
    pendingEnrollLink: MutableStateFlow<String?> = MutableStateFlow(null),
    pendingHubRoute: MutableStateFlow<String?> = MutableStateFlow(null),
    /** Bug 6: fired when the user turns ON the Settings "Keep listening in the background" toggle (host-owned). */
    onEnableBackgroundTransfers: () -> Unit = {},
    /** ERROR-031 / D7: activity-published battery-optimisation exemption, refreshed on resume. */
    ignoringBatteryOptimizations: MutableStateFlow<Boolean> = MutableStateFlow(false),
    /** HIB-03: Transsion setup guide visibility; rendered inside FlashTheme so it inherits palette/accent. */
    transsionGuideVisible: MutableStateFlow<Boolean> = MutableStateFlow(false),
    onOpenTranssionTarget: (TranssionSetupGuide.Target) -> Unit = {},
    receivedStorageState: MutableStateFlow<FlashReceivedStorageState>,
    onRefreshStorageUsage: () -> Unit = {},
    onClearReceivedFiles: () -> Unit = {},
    onRestartApp: (() -> Unit)? = null,
    onExportLogs: (() -> Unit)? = null,
    /** UI-056: the process-wide launch splash gate; MainActivity decides it before the first frame. */
    launchSplash: FlashLaunchSplashGate = FlashLaunchSplashProcess.gate,
    hasNotificationPermission: MutableStateFlow<Boolean> = MutableStateFlow(true),
    notificationPromptedBefore: MutableStateFlow<Boolean> = MutableStateFlow(false),
    notificationBannerDismissed: MutableStateFlow<Boolean> = MutableStateFlow(false),
    shouldShowNotificationRationale: MutableStateFlow<Boolean> = MutableStateFlow(false),
    onRequestNotificationPermission: () -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onDismissNotificationBanner: () -> Unit = {},
) {
    // #14 / UI-049 wiring: Appearance/Haptics are only real if the host applies them, so the settings
    // model lives above the theme. ONE theme scope owns the whole shell — a nested
    // FlashTheme { } with default arguments would reset darkTheme to the OS value and silently
    // undo the user's Light/Dark choice.
    //
    // Settings are now PERSISTED via the engine's Preferences DataStore (was in-memory `remember`,
    // audit #14). The model is DERIVED from the persisted flows plus live engine facts (real app
    // version, device id, trusted-peer count) — no more hardcoded identity/version/count. Writes go
    // straight back to the store; the flow re-emits and recomposes, so there is a single source of
    // truth and the choice survives process death.
    val store = engine.settingsStore
    val persistScope = rememberCoroutineScope()

    val themeModeKey by store.themeMode.collectAsStateWithLifecycle(initialValue = FlashSettingsDataStore.THEME_MODE_SYSTEM)
    val dynamicAccent by store.dynamicAccent.collectAsStateWithLifecycle(initialValue = false)
    val themePresetText by store.themePreset.collectAsStateWithLifecycle(initialValue = "")
    val hapticsEnabled by store.hapticsEnabled.collectAsStateWithLifecycle(initialValue = true)
    // ERROR-033: effectivePerformanceMode + motion override drive FlashTheme.motion.
    val effectivePerformanceMode by engine.performanceMode.collectAsStateWithLifecycle()
    val motionOverrideForcesReduce by store.reduceMotionOverrideForcesReduce.collectAsStateWithLifecycle(initialValue = null)
    // CHROME-BACKDROP-BLUR D9: the "Translucent chat bars" switch exists on Android too now.
    val chromeGlass by store.chromeGlass.collectAsStateWithLifecycle(initialValue = true)
    val ready by engine.ready.collectAsStateWithLifecycle()

    val radioHostContext = LocalContext.current
    // The controller is process-wide (RadioGatewayHolder): it must outlive this Activity and its composition.
    val radioGatewayController = remember(radioHostContext) {
        com.transfer.flash.radio.RadioGatewayHolder.get(radioHostContext)
    }
    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        radioGatewayController.onNearbyDevicesPermissionResult(results.values.all { it })
    }
    // This Activity owns the launcher, so it (re)installs the requester and removes it when it leaves.
    DisposableEffect(radioGatewayController, nearbyPermissionLauncher) {
        radioGatewayController.permissionRequester = {
            if (Build.VERSION.SDK_INT >= 31) {
                nearbyPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN,
                    )
                )
            }
        }
        onDispose { radioGatewayController.permissionRequester = null }
    }
    val radioMicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted -> radioGatewayController.onMicrophonePermissionResult(granted) }
    DisposableEffect(radioGatewayController, radioMicLauncher) {
        radioGatewayController.microphonePermissionRequester = { radioMicLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        onDispose { radioGatewayController.microphonePermissionRequester = null }
    }

    val settingsContext = LocalContext.current.applicationContext
    val launcherIconController = remember(settingsContext) { FlashLauncherIconController(settingsContext) }
    var activeAppIconId by remember(launcherIconController) { mutableStateOf(launcherIconController.currentIconId()) }
    val onSelectAppIcon: (String) -> Unit = { iconId ->
        persistScope.launch {
            val (changed, selectedId) = withContext(Dispatchers.IO) {
                val switched = FlashNotificationManager.changeLauncherIcon(settingsContext) {
                    launcherIconController.selectIcon(iconId)
                }
                switched to launcherIconController.currentIconId()
            }
            activeAppIconId = selectedId
            if (changed) {
                val label = launcherIconController.options.firstOrNull { it.id == selectedId }?.label
                if (label != null) {
                    Toast.makeText(settingsContext, "App icon set to $label", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val darkTheme = FlashSettingsMath.resolveDarkTheme(
        mode = SettingsKeys.themeModeFromKey(themeModeKey),
        systemDark = isSystemInDarkTheme(),
    )

    // Task 7a: a stored .flashtheme preset contributes its accent pair only; surfaces, bubbles and
    // text stay on the authored palette (ADR-005) and withAccent re-derives readable fill/link.
    val themePreset = remember(themePresetText) { FlashThemePresetCodec.decodeSelection(themePresetText) }
    val flashColors = remember(themePreset, darkTheme) {
        themePreset?.let { FlashThemePresetMath.apply(it, darkTheme) }
            ?: if (darkTheme) FlashColors.dark() else FlashColors.light()
    }

    // ERROR-033: ULTRA_LOW and LOW force reduce-motion; MEDIUM allows lightweight GPU-composited
    // slides/fades unless overridden by user/system preference while keeping minimalChrome = true.
    val effectsSetting by store.powerSaverEffects.collectAsStateWithLifecycle(initialValue = null)
    val powerEffects = rememberAndroidEffects(effectsSetting?.let { FlashPowerSaverEffects.stored(it) })
    val reduceMotionResolved = FlashMotionPolicy.resolveReduceMotion(
        mode = effectivePerformanceMode,
        overrideForcesReduce = motionOverrideForcesReduce,
        systemReduceMotion = rememberSystemReduceMotion(),
    )

    FlashMaterialTheme(darkTheme = darkTheme, dynamicColor = dynamicAccent && themePreset == null) {
        FlashTheme(
            darkTheme = darkTheme,
            // A preset IS the user's accent choice: letting the OS wallpaper accent win would make
            // the picker, the clamp notice and Export all claim a theme that is not on screen.
            dynamicAccent = dynamicAccent && themePreset == null,
            hapticsEnabled = hapticsEnabled,
            minimalChrome = effectivePerformanceMode.minimalChrome,
            ultraLowUi = effectivePerformanceMode.ultraLowUi,
            motion = rememberFlashMotion(reduceMotionResolved),
            colors = flashColors,
            chromeGlass = chromeGlass,
            blurCapability = FlashBlurCapability.forAndroid(Build.VERSION.SDK_INT),
            highTier = effectivePerformanceMode == FlashPerformanceMode.HIGH,
            powerEffects = powerEffects,
        ) {
            val splashSettled = launchSplash.phase == FlashLaunchSplashGate.Phase.Skipped ||
                launchSplash.phase == FlashLaunchSplashGate.Phase.Finished
            ReportDrawnWhen { ready && splashSettled }
            Box(modifier = Modifier.fillMaxSize()) {
                FlashShell(
                    engine = engine,
                    appIcons = launcherIconController.options,
                    selectedAppIconId = activeAppIconId,
                    onSelectAppIcon = onSelectAppIcon,
                    onSetChatWallpaper = { wallpaper -> persistScope.launch { store.setChatWallpaper(wallpaper) } },
                    onSetChatWallpaperCustom = { hex -> persistScope.launch { store.setChatWallpaperCustom(hex) } },
                    pendingNotificationConversation = pendingNotificationConversation,
                    pendingCallAnswer = pendingCallAnswer,
                    pendingShare = pendingShare,
                    pendingWidgetSendPicker = pendingWidgetSendPicker,
                    onLaunchWidgetSendPicker = onLaunchWidgetSendPicker,
                    pendingShortcutTab = pendingShortcutTab,
                    pendingJoinLink = pendingJoinLink,
                    pendingEnrollLink = pendingEnrollLink,
                    pendingHubRoute = pendingHubRoute,
                    onEnableBackgroundTransfers = onEnableBackgroundTransfers,
                    ignoringBatteryOptimizations = ignoringBatteryOptimizations,
                    receivedStorageState = receivedStorageState,
                    onRefreshStorageUsage = onRefreshStorageUsage,
                    onClearReceivedFiles = onClearReceivedFiles,
                    onRestartApp = onRestartApp,
                    onExportLogs = onExportLogs,
                    radioGatewayController = radioGatewayController,
                    splashSettled = splashSettled,
                    hasNotificationPermission = hasNotificationPermission,
                    notificationPromptedBefore = notificationPromptedBefore,
                    notificationBannerDismissed = notificationBannerDismissed,
                    shouldShowNotificationRationale = shouldShowNotificationRationale,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onDismissNotificationBanner = onDismissNotificationBanner,
                )
                PttOverlayHost(
                    pendingPttPress = pendingPttPress,
                    ready = ready,
                    animateLevels = effectivePerformanceMode != FlashPerformanceMode.LOW,
                )
                TranssionGuideHost(
                    transsionGuideVisible = transsionGuideVisible,
                    ignoringBatteryOptimizations = ignoringBatteryOptimizations,
                    onOpenTranssionTarget = onOpenTranssionTarget,
                )
                LaunchSplashOverlayHost(
                    launchSplash = launchSplash,
                    ready = ready,
                    startErrorFlow = engine.startError,
                )
            }
        }
    }
}

@Composable
private fun PttOverlayHost(
    pendingPttPress: MutableStateFlow<Boolean>,
    ready: Boolean,
    animateLevels: Boolean,
) {
    val pressPending by pendingPttPress.collectAsStateWithLifecycle()
    val pttEngine = remember(ready) { DiscoveryEngineHolder.currentPttSession() }
    val pttToastContext = LocalContext.current
    PttSessionOverlay(
        engine = pttEngine,
        pressPending = pressPending,
        ready = ready,
        animateLevels = animateLevels,
        onConsumePress = { pendingPttPress.value = false },
        showToast = { message ->
            Toast.makeText(pttToastContext, message, Toast.LENGTH_SHORT).show()
        },
    )
}

@Composable
private fun TranssionGuideHost(
    transsionGuideVisible: MutableStateFlow<Boolean>,
    ignoringBatteryOptimizations: MutableStateFlow<Boolean>,
    onOpenTranssionTarget: (TranssionSetupGuide.Target) -> Unit,
) {
    val guideVisible by transsionGuideVisible.collectAsStateWithLifecycle()
    if (guideVisible) {
        val batteryExempt by ignoringBatteryOptimizations.collectAsStateWithLifecycle()
        TranssionGuideDialog(
            ignoringBatteryOptimizations = batteryExempt,
            onOpen = onOpenTranssionTarget,
            onDismiss = { transsionGuideVisible.value = false },
        )
    }
}

@Composable
private fun LaunchSplashOverlayHost(
    launchSplash: FlashLaunchSplashGate,
    ready: Boolean,
    startErrorFlow: StateFlow<Throwable?>,
) {
    val startError by startErrorFlow.collectAsStateWithLifecycle()
    FlashLaunchSplashOverlay(
        gate = launchSplash,
        engineSettled = ready || startError != null,
        modifier = Modifier.testTag("flash_launch_overlay").semantics { testTagsAsResourceId = true },
    )
}

@Composable
private fun FlashShell(
    engine: AppEngine,
    appIcons: List<FlashLauncherIconOption> = emptyList(),
    selectedAppIconId: String = FlashLauncherIconPresets.DEFAULT_ID,
    onSelectAppIcon: ((String) -> Unit)? = null,
    onSetChatWallpaper: ((FlashChatWallpaper) -> Unit)? = null,
    onSetChatWallpaperCustom: ((String) -> Unit)? = null,
    pendingNotificationConversation: MutableStateFlow<String?>,
    pendingCallAnswer: MutableStateFlow<Boolean>,
    pendingShare: MutableStateFlow<PendingSharePayload?>,
    pendingWidgetSendPicker: MutableStateFlow<Boolean> = MutableStateFlow(false),
    onLaunchWidgetSendPicker: () -> Unit = {},
    pendingShortcutTab: MutableStateFlow<FlashDestination?>,
    pendingJoinLink: MutableStateFlow<String?>,
    pendingEnrollLink: MutableStateFlow<String?>,
    pendingHubRoute: MutableStateFlow<String?>,
    onEnableBackgroundTransfers: () -> Unit,
    ignoringBatteryOptimizations: MutableStateFlow<Boolean> = MutableStateFlow(false),
    receivedStorageState: MutableStateFlow<FlashReceivedStorageState> = MutableStateFlow(FlashReceivedStorageState()),
    onRefreshStorageUsage: () -> Unit,
    onClearReceivedFiles: () -> Unit,
    onRestartApp: (() -> Unit)?,
    onExportLogs: (() -> Unit)?,
    radioGatewayController: com.transfer.flash.ui.radio.RadioGatewayController? = null,
    splashSettled: Boolean = true,
    hasNotificationPermission: MutableStateFlow<Boolean> = MutableStateFlow(true),
    notificationPromptedBefore: MutableStateFlow<Boolean> = MutableStateFlow(false),
    notificationBannerDismissed: MutableStateFlow<Boolean> = MutableStateFlow(false),
    shouldShowNotificationRationale: MutableStateFlow<Boolean> = MutableStateFlow(false),
    onRequestNotificationPermission: () -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onDismissNotificationBanner: () -> Unit = {},
) {
    val nav = rememberFlashNavigationState()
    val store = engine.settingsStore
    val storedSendByEnter by store.sendByEnter.collectAsStateWithLifecycle(initialValue = "platform")
    val sendByEnter = remember(storedSendByEnter) { FlashEnterMode.fromToken(storedSendByEnter) }
    val storedChatDensity by store.chatListDensity.collectAsStateWithLifecycle(initialValue = "")
    val storedChatTextScale by store.chatTextScale.collectAsStateWithLifecycle(initialValue = "100")
    val chatTextScale = remember(storedChatTextScale) { FlashChatTextScale.fromToken(storedChatTextScale) }
    val doubleTapReact by store.doubleTapReact.collectAsStateWithLifecycle(initialValue = true)
    val storedQuickReactions by store.quickReactions.collectAsStateWithLifecycle(initialValue = "")
    val quickReactions = remember(storedQuickReactions) { FlashQuickReactionsCodec.decode(storedQuickReactions) }
    val persistScope = rememberCoroutineScope()
    val settingsContext = LocalContext.current.applicationContext
    // Phase 3.1: Chats bind to the real Room-backed repository once the engine has booted.
    val ready by engine.ready.collectAsStateWithLifecycle()
    val enterpriseCredsFallback = remember { MutableStateFlow<com.transfer.flash.core.security.enterprise.EnrollmentCredentials?>(null) }
    val enterpriseCreds by (engine.enterpriseTrustStore?.credentials ?: enterpriseCredsFallback).collectAsStateWithLifecycle()
    val isEnterpriseEnrolled = enterpriseCreds != null
    val enterpriseDepartment = enterpriseCreds?.department ?: ""
    // UI-058: the Hub tab replaces Transfers for an enrolled device.
    LaunchedEffect(ready, isEnterpriseEnrolled) {
        if (ready) nav.updateHubEnrolled(isEnterpriseEnrolled)
    }
    val chatStartError by engine.startError.collectAsStateWithLifecycle()
    val chatRepository: com.transfer.flash.core.messaging.FlashChatRepository =
        (if (ready) engine.chats else null) ?: EmptyFlashChatRepository

    var selectedChatConversationId by rememberSaveable { mutableStateOf<String?>(null) }

    // Bug 7: the shell mirrors the open conversation into the notification manager so it
    // can suppress notifications for the thread being read right now (and clear that
    // peer's notification). Derived from the live nav entry — the single source of truth —
    // so every path (tap, back, tab switch, process restore) stays in sync.
    val openConversationEntry = nav.current.destination.let { dest ->
        if (dest == FlashDestination.Conversation) nav.current.conversationId else null
    }
    // A-07 (review 2026-12-17): written when the composition is applied, never from one that is discarded.
    val currentDestinationForNotifications = nav.current.destination
    SideEffect {
        FlashNotificationManager.currentDestination = currentDestinationForNotifications
        FlashNotificationManager.openConversationId = openConversationEntry
    }
    val notifyContext = LocalContext.current
    LaunchedEffect(openConversationEntry) {
        openConversationEntry?.let { id ->
            withContext(Dispatchers.IO) { FlashNotificationManager.clearConversation(notifyContext, id) }
        }
    }

    // ERROR-087: any way off the Conversation destination - the system back gesture above all, which only pops the nav
    // stack - ends the chat's "open" state. Left open, the repository keeps marking later messages read and sends the
    // peer a Read receipt for a thread nobody is looking at. Only the transition from an open entry counts; a hop
    // straight from one conversation to another is handled by openConversation().
    var lastOpenConversationEntry by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(openConversationEntry) {
        if (openConversationEntry == null && lastOpenConversationEntry != null) {
            chatRepository.closeConversation()
        }
        lastOpenConversationEntry = openConversationEntry
    }

    // Isolated intent/deep-link effects so emissions do not recompose FlashShell.
    ShellBasicIntentEffectsHost(
        ready = ready,
        splashSettled = splashSettled,
        isEnterpriseEnrolled = isEnterpriseEnrolled,
        nav = nav,
        chatRepository = chatRepository,
        pendingNotificationConversation = pendingNotificationConversation,
        pendingShare = pendingShare,
        pendingWidgetSendPicker = pendingWidgetSendPicker,
        onLaunchWidgetSendPicker = onLaunchWidgetSendPicker,
        pendingShortcutTab = pendingShortcutTab,
        pendingHubRoute = pendingHubRoute,
        onSelectConversation = { id -> selectedChatConversationId = id },
    )

    val initialJoinLink by pendingJoinLink.collectAsStateWithLifecycle()
    var showJoinGroupDialog by remember { mutableStateOf(false) }
    var activeJoinLink by remember { mutableStateOf<String?>(null) }
    var pendingJoinGroupId by remember { mutableStateOf<String?>(null) }
    var pendingJoinStatusSentence by remember { mutableStateOf<String?>(null) }
    var isJoiningGroup by remember { mutableStateOf(false) }
    var joinGroupError by remember { mutableStateOf<String?>(null) }

    val toastContext = LocalContext.current
    val shellScope = rememberCoroutineScope()

    val openGroupJoinInvite: (String) -> Unit = { inviteUrl ->
        activeJoinLink = inviteUrl
        joinGroupError = null
        val decodedGroupId = com.transfer.flash.ui.chat.FlashGroupInviteJoinMath.parseInviteUrl(inviteUrl)?.groupId
        if (decodedGroupId == null) {
            pendingJoinGroupId = null
            pendingJoinStatusSentence = null
            showJoinGroupDialog = true
        } else {
            shellScope.launch {
                val existingStatus = chatRepository.inviteStatusSentence(decodedGroupId)
                if (existingStatus == "Joined") {
                    chatRepository.openConversation(decodedGroupId)
                    selectedChatConversationId = decodedGroupId
                    nav.navigate(FlashDestination.Conversation, conversationId = decodedGroupId)
                } else {
                    if (existingStatus != null && existingStatus != "Cancelled") {
                        pendingJoinGroupId = decodedGroupId
                        pendingJoinStatusSentence = existingStatus
                    } else {
                        pendingJoinGroupId = null
                        pendingJoinStatusSentence = null
                    }
                    showJoinGroupDialog = true
                }
            }
        }
    }

    LaunchedEffect(ready, initialJoinLink) {
        if (!ready) return@LaunchedEffect
        val link = initialJoinLink
        if (!link.isNullOrBlank()) {
            openGroupJoinInvite(link)
            pendingJoinLink.value = null
        }
    }
    LaunchedEffect(showJoinGroupDialog, pendingJoinGroupId) {
        val gid = pendingJoinGroupId ?: return@LaunchedEffect
        if (!showJoinGroupDialog) return@LaunchedEffect
        while (showJoinGroupDialog && pendingJoinGroupId == gid) {
            val sentence = chatRepository.inviteStatusSentence(gid)
            if (sentence == "Joined") {
                showJoinGroupDialog = false
                activeJoinLink = null
                pendingJoinGroupId = null
                pendingJoinStatusSentence = null
                joinGroupError = null
                chatRepository.openConversation(gid)
                selectedChatConversationId = gid
                nav.navigate(FlashDestination.Conversation, conversationId = gid)
                break
            } else if (sentence != null) {
                pendingJoinStatusSentence = sentence
            }
            kotlinx.coroutines.delay(1_000L)
        }
    }

    val initialEnrollLink by pendingEnrollLink.collectAsStateWithLifecycle()
    var showDeepLinkEnrollDialog by remember { mutableStateOf(false) }
    var activeEnrollLink by remember { mutableStateOf("") }
    var isEnrollingDevice by remember { mutableStateOf(false) }
    var enrollDeviceError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(ready, initialEnrollLink) {
        if (!ready) return@LaunchedEffect
        val link = initialEnrollLink
        if (!link.isNullOrBlank()) {
            activeEnrollLink = link
            enrollDeviceError = null
            showDeepLinkEnrollDialog = true
            pendingEnrollLink.value = null
        }
    }

    // UI-080 / MASTER-MULTITENANT-PLAN M7: find an organisation in the signed list and ask to join. Null in a build with no list.
    val orgOnboarding = remember(ready) { if (ready) engine.orgOnboarding else null }
    val orgController = remember(orgOnboarding) {
        orgOnboarding?.let { com.transfer.flash.ui.orgs.FlashOrgOnboardingController(it, shellScope) }
    }
    val orgChooserSeen by store.orgChooserSeen.collectAsStateWithLifecycle(initialValue = true)
    val orgSettings = com.transfer.flash.ui.orgs.rememberFlashOrgSettings(orgController, isEnterpriseEnrolled)
    val orgWaitingCard = orgSettings?.card?.takeIf { it.kind == com.transfer.flash.ui.orgs.FlashOrgCardUi.Kind.WAITING }
    val orgLifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val orgCardOnScreen = orgWaitingCard != null &&
        orgLifecycle.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
        (nav.current.destination == FlashDestination.ChatList || nav.current.destination == FlashDestination.Settings)
    LaunchedEffect(orgCardOnScreen) { DiscoveryEngineHolder.setOrgJoinScreenVisible(orgCardOnScreen) }
    // M7 decision 2: the organisation-list server override exists only in a debuggable build.
    val orgDebuggable = remember {
        (settingsContext.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }
    var masterOverride by remember { mutableStateOf(DiscoveryEngineHolder.masterOverride(settingsContext)) }
    var showMasterOverride by remember { mutableStateOf(false) }

    val enrollWithLink: (String) -> Unit = { link ->
        val invite = com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite.parseOrNull(link)
        val hub = engine.enterpriseHub
        if (invite == null) {
            enrollDeviceError = "That is not an organisation link. Ask your administrator for a new one."
        } else if (hub == null) {
            enrollDeviceError = "Flash is still starting. Try again in a moment."
        } else {
            isEnrollingDevice = true
            enrollDeviceError = null
            shellScope.launch {
                // One verified, atomic enrolment on the shared hub object (CLI-01): nothing is stored unless the hub proved it is the organisation's.
                val outcome = hub.enroll(invite)
                withContext(Dispatchers.Main) {
                    isEnrollingDevice = false
                    when (outcome) {
                        is com.transfer.flash.core.enterprise.EnrollmentOutcome.Enrolled -> {
                            enrollDeviceError = null
                            showDeepLinkEnrollDialog = false
                            Toast.makeText(
                                toastContext,
                                "You joined ${outcome.credentials.hubName.ifBlank { "your organisation" }}",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                        is com.transfer.flash.core.enterprise.EnrollmentOutcome.Failed -> {
                            enrollDeviceError = com.transfer.flash.ui.settings.FlashHubStatusMath.enrollFailureText(outcome.reason)
                        }
                    }
                }
            }
        }
    }
    // An invite link that arrives while a request waits asks first (`ojr_pending_vs_invite`, the onboarding layer).
    val onEnrollDeviceAction: (String) -> Unit = { link ->
        if (orgController?.admitInvite(link) != false) enrollWithLink(link)
    }

    if (showDeepLinkEnrollDialog) {
        com.transfer.flash.ui.settings.FlashEnrollDialog(
            initialLink = activeEnrollLink,
            onDismiss = {
                showDeepLinkEnrollDialog = false
                enrollDeviceError = null
            },
            onEnroll = onEnrollDeviceAction,
            isEnrolling = isEnrollingDevice,
            enrollError = enrollDeviceError,
        )
    }

    // #14: display-name edit sheet.
    var showRenameDialog by remember { mutableStateOf(false) }
    var showEncryptionSheet by remember { mutableStateOf(false) }

    // UI-024: chat-list global search state.
    var isSearching by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var messageBodyMatches by remember { mutableStateOf<Set<String>>(emptySet()) }
    var colleagueMatchIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searchResults by remember { mutableStateOf(FlashChatSearchResultsUi.Empty) }
    var searchScope by remember { mutableStateOf(FlashSearchScope.All) }
    LaunchedEffect(searchQuery, isSearching) {
        val q = searchQuery.trim()
        if (!isSearching || q.isEmpty()) {
            messageBodyMatches = emptySet()
            searchResults = FlashChatSearchResultsUi.Empty
            colleagueMatchIds = emptySet()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(200)
        val structured = chatRepository.searchChats(q)
        searchResults = structured
        messageBodyMatches = structured.conversationIds
        colleagueMatchIds = chatRepository.searchColleagues(q)
    }

    // UI-046 2.1: scroll position per tab lives HERE.
    val chatListScroll = rememberLazyListState()
    val transfersScroll = rememberLazyListState()
    val nearbyScroll = rememberLazyListState()
    val settingsScroll = rememberLazyListState()
    // The open Settings page, kept here so leaving the tab and coming back returns to it (ADR-409).
    val settingsNav = rememberFlashSettingsNavigation()

    val isAnyListScrolling by remember {
        derivedStateOf {
            chatListScroll.isScrollInProgress ||
                transfersScroll.isScrollInProgress ||
                nearbyScroll.isScrollInProgress ||
                settingsScroll.isScrollInProgress
        }
    }
    LaunchedEffect(isAnyListScrolling) {
        UiScrollGovernor.onScrollChanged(isAnyListScrolling)
    }

    val scope = rememberCoroutineScope()
    val reduceMotion = FlashTheme.motion.reduceMotion
    val callCtx = LocalContext.current
    var pendingCallAccept by remember { mutableStateOf(false) }
    var pendingCameraUpgrade by remember { mutableStateOf(false) }
    var pendingOutgoingCall by remember { mutableStateOf<PendingOutgoingCall?>(null) }
    var pendingNearbySendPeerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingNearbySendPeerName by rememberSaveable { mutableStateOf<String?>(null) }
    val audioRouter = remember(callCtx) { FlashCallAudioRouter(callCtx) }
    DisposableEffect(audioRouter) {
        onDispose { audioRouter.detach() }
    }
    val executePendingOutgoingCall: (PendingOutgoingCall) -> Unit = { call ->
        scope.launch(Dispatchers.IO) {
            when (call) {
                is PendingOutgoingCall.Direct -> {
                    val started = engine.calls?.startCall(call.peerId, call.peerName, video = call.video)
                    // A refusal is a real outcome (revoked pairing, or force-relay with no TURN).
                    // Dropping it made the Call tap look like nothing happened.
                    if (started == false) {
                        val message = callRefusalMessage(engine, video = call.video, group = false)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(callCtx, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                is PendingOutgoingCall.StartGroup -> {
                    val started = engine.calls?.startGroupCall(
                        groupId = call.groupId,
                        groupName = call.groupName,
                        memberIds = call.memberIds,
                        video = call.video,
                    )
                    if (started == false) {
                        val message = callRefusalMessage(engine, video = call.video, group = true)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(callCtx, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                is PendingOutgoingCall.JoinGroup -> {
                    val joined = engine.calls?.joinGroupCall(
                        groupId = call.groupId,
                        callId = call.callId,
                        memberIds = call.memberIds,
                        video = call.video,
                    )
                    if (joined == false) {
                        val message = callRefusalMessage(engine, video = call.video, group = true)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(callCtx, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (pendingCameraUpgrade) {
            pendingCameraUpgrade = false
            if (granted) {
                scope.launch { engine.calls?.upgradeToVideo() }
            } else {
                Toast.makeText(callCtx, "Camera permission is needed to turn on video", Toast.LENGTH_SHORT).show()
            }
            return@rememberLauncherForActivityResult
        }
        val queuedOutgoing = pendingOutgoingCall
        if (queuedOutgoing != null) {
            pendingOutgoingCall = null
            if (granted) {
                executePendingOutgoingCall(queuedOutgoing)
            } else if (queuedOutgoing is PendingOutgoingCall.JoinGroup) {
                Toast.makeText(callCtx, "Joining without camera", Toast.LENGTH_SHORT).show()
                executePendingOutgoingCall(queuedOutgoing.copy(video = false))
            } else {
                Toast.makeText(callCtx, "Camera permission is required for video calls", Toast.LENGTH_SHORT).show()
            }
            return@rememberLauncherForActivityResult
        }
        if (!granted && pendingCallAccept) {
            pendingCallAccept = false
            Toast.makeText(callCtx, "Joining without camera", Toast.LENGTH_SHORT).show()
            audioRouter.attach(engine.calls?.activeCall?.value?.speakerOn == true)
            scope.launch { engine.calls?.accept(audioOnly = true) }
        } else if (!granted) {
            Toast.makeText(callCtx, "Camera permission is required for video calls", Toast.LENGTH_SHORT).show()
        } else if (pendingCallAccept) {
            pendingCallAccept = false
            audioRouter.attach(engine.calls?.activeCall?.value?.speakerOn == true)
            scope.launch { engine.calls?.accept() }
        } else {
            Toast.makeText(callCtx, "Camera ready — start video call", Toast.LENGTH_SHORT).show()
        }
    }
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            pendingCallAccept = false
            pendingOutgoingCall = null
            Toast.makeText(callCtx, "Microphone permission is required for calls", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        if (pendingCallAccept) {
            val needsCamera = engine.calls?.activeCall?.value?.video == true &&
                ContextCompat.checkSelfPermission(callCtx, Manifest.permission.CAMERA) !=
                PackageManager.PERMISSION_GRANTED
            if (needsCamera) {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } else {
                pendingCallAccept = false
                audioRouter.attach(engine.calls?.activeCall?.value?.speakerOn == true)
                scope.launch { engine.calls?.accept() }
            }
            return@rememberLauncherForActivityResult
        }
        val queuedOutgoing = pendingOutgoingCall ?: return@rememberLauncherForActivityResult
        val needsCamera = queuedOutgoing.video &&
            ContextCompat.checkSelfPermission(callCtx, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        if (needsCamera) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        } else {
            pendingOutgoingCall = null
            executePendingOutgoingCall(queuedOutgoing)
        }
    }
    val launchOrQueueOutgoingCall: (PendingOutgoingCall) -> Unit = { call ->
        val hasAudio = ContextCompat.checkSelfPermission(
            callCtx,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val hasCamera = !call.video || ContextCompat.checkSelfPermission(
            callCtx,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        when (CallPermissionActionPlan.decide(hasAudio = hasAudio, hasCamera = hasCamera)) {
            CallPermissionAction.EXECUTE_NOW -> {
                pendingOutgoingCall = null
                executePendingOutgoingCall(call)
            }
            CallPermissionAction.REQUEST_AUDIO -> {
                pendingOutgoingCall = call
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
            CallPermissionAction.REQUEST_CAMERA -> {
                pendingOutgoingCall = call
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    // Isolated incoming-call notification answer handler.
    CallAnswerIntentHost(
        ready = ready,
        pendingCallAnswer = pendingCallAnswer,
        engine = engine,
        callCtx = callCtx,
        audioRouter = audioRouter,
        onNeedAudioPermission = {
            pendingCallAccept = true
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        },
        onNeedCameraPermission = {
            pendingCallAccept = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        },
    )

    val fallbackTransfers = remember { MutableStateFlow(emptyList<FlashTransfer>()) }
    val transfersSource = engine.transfers?.activeTransfers ?: fallbackTransfers
    val pacedTransfers = remember(transfersSource) {
        transfersSource.throttleLatest(FlashTransfersMath.PROGRESS_THROTTLE_MS)
    }
    val transfersReady = ready && engine.transfers != null

    var showCreateGroup by rememberSaveable { mutableStateOf(false) }
    var showBrowseOrgGroups by remember { mutableStateOf(false) }
    var lastPairingPeer by remember { mutableStateOf<Pair<String, String>?>(null) }
    var lastPairingFailureMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(engine.pairing) {
        android.util.Log.i(
            "FLASH_PAIRING",
            "shell.coordinator bound=${engine.pairing != null}",
        )
        engine.pairing?.messages?.collect { message ->
            if (message.startsWith("The other device is running") ||
                message.startsWith("Pairing stopped:") ||
                message.startsWith("Too many pairing attempts")
            ) {
                lastPairingFailureMessage = message
            }
            Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    var localLanAddresses by remember { mutableStateOf(emptyList<String>()) }
    val networkRefresh = remember { MutableStateFlow(0) }
    DisposableEffect(toastContext, networkRefresh) {
        val cm = toastContext.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { networkRefresh.update { it + 1 } }
            override fun onLost(network: Network) { networkRefresh.update { it + 1 } }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                networkRefresh.update { it + 1 }
            }
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                networkRefresh.update { it + 1 }
            }
        }
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        runCatching { cm?.registerNetworkCallback(req, callback) }
        val wifiReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                networkRefresh.update { it + 1 }
            }
        }
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            @Suppress("DEPRECATION")
            addAction(ConnectivityManager.CONNECTIVITY_ACTION)
            addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
        }
        runCatching {
            ContextCompat.registerReceiver(
                toastContext,
                wifiReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
        onDispose {
            runCatching { cm?.unregisterNetworkCallback(callback) }
            runCatching { toastContext.unregisterReceiver(wifiReceiver) }
        }
    }
    LaunchedEffect(toastContext, ready, networkRefresh) {
        networkRefresh.collectLatest {
            localLanAddresses = withContext(Dispatchers.IO) {
                runCatching {
                    com.transfer.flash.core.network.util.LocalNetworkAddresses(toastContext)
                        .ipv4Addresses()
                }.getOrDefault(emptyList())
            }
        }
    }

    var pendingShareRecipient by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isPairingForShare by remember { mutableStateOf(false) }

    val sendSharedPayloadToPeer: (targetDeviceId: String, targetDeviceName: String) -> Unit = { targetDeviceId, targetDeviceName ->
        val share = pendingShare.value
        val transfers = engine.transfers
        if (share != null && transfers != null) {
            val currentEndpoints = engine.discovery?.discoveredEndpoints?.value ?: emptyList()
            val currentTrusted = engine.pairing?.trustedPeers?.value ?: emptyList()
            val endpoint = currentEndpoints.firstOrNull { it.deviceId.value == targetDeviceId }
            val targetDevice = FlashDevice(
                id = FlashDeviceId(targetDeviceId),
                friendlyName = targetDeviceName,
                transportType = endpoint?.transportType ?: FlashTransportType.LAN,
            )
            val isTrusted = currentTrusted.any { it.id == targetDeviceId }
            if (isTrusted) {
                pendingShare.value = null
                chatRepository.openConversation(targetDeviceId)
                selectedChatConversationId = targetDeviceId
                nav.navigate(FlashDestination.Conversation, conversationId = targetDeviceId)

                if (share.items.isNotEmpty()) {
                    Toast.makeText(toastContext, "Preparing ${FlashShareTargetMath.formatItemSummary(share)} for $targetDeviceName…", Toast.LENGTH_SHORT).show()
                }
                scope.launch(Dispatchers.IO) {
                    var queuedCount = 0
                    var failedCount = 0
                    share.items.forEach { item ->
                        val transferResult = transfers.sendFile(
                            targetDevice = targetDevice,
                            fileUri = item.uri,
                            displayName = item.name,
                            fileSize = item.sizeBytes,
                        )
                        val transferId = transferResult.getOrNull()
                        val failedEarly = transferId == null || transfers.activeTransfers.value
                            .firstOrNull { it.id == transferId }
                            ?.state == com.transfer.flash.core.transfer.model.FlashTransferState.Failed
                        if (transferId != null) {
                            chatRepository.sendAttachment(
                                conversationId = targetDeviceId,
                                transferId = transferId.value,
                                fileName = item.name,
                                mimeType = item.mimeType,
                                sizeBytes = item.sizeBytes,
                                localPath = item.uri,
                            )
                        }
                        if (failedEarly) failedCount++ else queuedCount++
                    }
                    val text = share.text
                    val sentText = !text.isNullOrBlank()
                    if (sentText) {
                        // ERROR-1116: bind shared text to the chosen recipient, not whichever chat is open later.
                        chatRepository.sendTextTo(targetDeviceId, text!!)
                    }
                    val message = formatAndroidBatchSendToast(
                        prefix = "",
                        queuedCount = queuedCount,
                        failedCount = failedCount,
                        totalItems = share.items.size,
                        singleItemName = share.items.singleOrNull()?.name,
                        sentText = sentText,
                        recipientName = targetDeviceName,
                    )
                    withContext(Dispatchers.Main) {
                        Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                isPairingForShare = true
                pendingShareRecipient = Pair(targetDeviceId, targetDeviceName)
                scope.launch {
                    val net = engine.network
                    if (endpoint != null && net != null) {
                        net.connectManual(endpoint.hostAddress, endpoint.port)
                    }
                    lastPairingPeer = targetDeviceId to targetDeviceName
                    engine.pairing?.beginPair(targetDeviceId, targetDeviceName)
                }
                Toast.makeText(toastContext, "Initiating pairing with $targetDeviceName...", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val groupFileSender = remember(engine, chatRepository) {
        GroupFileSender(
            localDeviceId = { engine.localDeviceId },
            groupMembers = { groupId -> chatRepository.groupMembers(groupId) },
            deviceFor = { memberId, memberName ->
                val endpoint = engine.discovery?.discoveredEndpoints?.value
                    ?.firstOrNull { it.deviceId.value == memberId }
                FlashDevice(
                    id = FlashDeviceId(memberId),
                    friendlyName = memberName,
                    transportType = endpoint?.transportType ?: FlashTransportType.LAN,
                )
            },
            announce = { groupId, recipientDeviceId, messageId, transferId, wireFileId, fileName, mimeType, sizeBytes, root, pieceSize, swarm, rootSig ->
                chatRepository.beginGroupAttachment(
                    groupId = groupId,
                    recipientDeviceId = recipientDeviceId,
                    messageId = messageId,
                    transferId = transferId,
                    wireFileId = wireFileId,
                    fileName = fileName,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    root = root,
                    pieceSize = pieceSize,
                    swarm = swarm,
                    rootSig = rootSig,
                )
            },
            sendFile = { targetDevice, fileUri, fileName, sizeBytes, transferId, wireFileId ->
                engine.transfers?.sendFile(
                    targetDevice,
                    fileUri,
                    fileName,
                    sizeBytes,
                    transferId = transferId,
                    wireFileId = wireFileId,
                )
            },
            sendGroupAttachment = { groupId, messageId, transferId, fileName, mimeType, sizeBytes, localPath, dur, amps ->
                chatRepository.sendGroupAttachment(
                    conversationId = groupId,
                    messageId = messageId,
                    transferId = transferId,
                    fileName = fileName,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    localPath = localPath,
                    voiceDurationMs = dur,
                    voiceAmplitudes = amps,
                )
            },
            idFactory = { java.util.UUID.randomUUID().toString() },
            isV2Group = { groupId -> chatRepository.isV2Group(groupId) },
            peerFeatures = { peerId -> engine.peerFeatures(peerId) },
            ensureSession = { peerId -> engine.ensurePeerSession(peerId) },
            prepareSwarmOrigin = { groupId, messageId, fileName, mimeType, sizeBytes, uri ->
                engine.prepareSwarmOrigin(groupId, messageId, fileName, mimeType, sizeBytes, uri)
            },
            recordSwarmOffer = { messageId, root, pieceSize, rootSig ->
                chatRepository.recordSwarmOffer(messageId, root, pieceSize, rootSig)
            },
            hubGroupFile = { groupId, messageId, uri, fileName, _, sizeBytes, recipients ->
                engine.sendGroupFileThroughHub(groupId, messageId, uri, fileName, sizeBytes, recipients)
            },
        )
    }

    val deliverPayloadToChat: (recipient: FlashShareRecipientUi, payload: FlashSharePayloadUi) -> Unit = { recipient, payload ->
        val transfers = engine.transfers
        if (transfers != null) {
            val endpoint = engine.discovery?.discoveredEndpoints?.value
                ?.firstOrNull { it.deviceId.value == recipient.id }
            val targetDevice = FlashDevice(
                id = FlashDeviceId(recipient.id),
                friendlyName = recipient.name,
                transportType = endpoint?.transportType ?: FlashTransportType.LAN,
            )
            scope.launch(Dispatchers.IO) {
                payload.items.forEach { item ->
                    val mime = item.mimeType.takeIf { it.isNotBlank() && it != "*/*" }
                        ?: guessMimeType(item.name, item.uri, toastContext)
                    if (recipient.isGroup) {
                        groupFileSender.send(
                            groupId = recipient.id,
                            uri = item.uri,
                            displayName = item.name,
                            sizeBytes = item.sizeBytes,
                            mimeType = mime,
                        )
                    } else {
                        val transferId = transfers.sendFile(
                            targetDevice = targetDevice,
                            fileUri = item.uri,
                            displayName = item.name,
                            fileSize = item.sizeBytes,
                        ).getOrNull()
                        if (transferId != null) {
                            chatRepository.sendAttachment(
                                conversationId = recipient.id,
                                transferId = transferId.value,
                                fileName = item.name,
                                mimeType = mime,
                                sizeBytes = item.sizeBytes,
                                localPath = item.uri,
                            )
                        }
                    }
                }
                val text = payload.text
                if (!text.isNullOrBlank()) {
                    chatRepository.sendTextTo(recipient.id, text)
                }
            }
        }
    }

    val forwardPayloadToChats: (targets: List<FlashShareRecipientUi>, payload: FlashSharePayloadUi) -> Unit = { targets, payload ->
        val currentTrusted = engine.pairing?.trustedPeers?.value ?: emptyList()
        val distinct = targets.distinctBy { it.id }
        val (readyTargets, unpaired) = distinct.partition { target ->
            target.isGroup || currentTrusted.any { it.id == target.id }
        }
        if (readyTargets.isEmpty() && unpaired.size == 1) {
            val only = unpaired.first()
            pendingShare.value = payload
            sendSharedPayloadToPeer(only.id, only.name)
        } else {
            readyTargets.forEach { deliverPayloadToChat(it, payload) }
            if (readyTargets.isNotEmpty()) pendingShare.value = null
            if (readyTargets.size == 1 && unpaired.isEmpty()) {
                val only = readyTargets.first()
                chatRepository.openConversation(only.id)
                selectedChatConversationId = only.id
                nav.navigate(FlashDestination.Conversation, conversationId = only.id)
            }
            if (unpaired.isNotEmpty()) {
                Toast.makeText(
                    toastContext,
                    "Not sent to ${unpaired.joinToString { it.name }}: pair with them first",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    var showShareManualConnect by remember { mutableStateOf(false) }

    // UI-034 / AD-6: Adaptive layout for large displays.
    val windowWidthDp = rememberFlashAdaptiveWindowWidthDp()
    val sizeClass = FlashAdaptiveMath.windowSizeForWidth(windowWidthDp)
    val useNavRail = sizeClass != FlashWindowSizeClass.Compact
    val twoPane = FlashAdaptiveMath.isTwoPaneAllowed(sizeClass)

    var selectedTransferId by remember { mutableStateOf<String?>(null) }
    var selectedNearbyPeerId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(nav.current.destination) {
        if (nav.current.destination != FlashDestination.ChatList &&
            nav.current.destination != FlashDestination.Conversation
        ) {
            selectedChatConversationId = null
        }
        if (nav.current.destination != FlashDestination.Transfers) {
            selectedTransferId = null
        }
        if (nav.current.destination != FlashDestination.NearbyDevices) {
            selectedNearbyPeerId = null
        }
    }

    val closeActiveConversation: () -> Unit = {
        val backToHub = nav.conversationOpenedFromHub
        chatRepository.closeConversation()
        selectedChatConversationId = null
        if (twoPane) {
            if (backToHub) nav.selectTab(FlashDestination.Hub) else nav.selectTab(FlashDestination.ChatList)
        } else if (nav.current.destination == FlashDestination.Conversation) {
            nav.back()
        }
    }

    // Bounded LRU cache (8 recent conversations) preserving LazyListState scroll offsets via SaveableStateHolder
    // without modifying FlashConversationScreen's signature.
    val conversationStateHolder = rememberSaveableStateHolder()
    val recentConversationCache = remember { FlashRecentKeyCache() }

    // Predictive back gesture progress (0f = idle, 0f..1f = dragging back) for single-pane pushed routes.
    // Note: activity-compose:1.8.0 lacks PredictiveBackHandler (added in 1.9.0), so we wire
    // OnBackPressedCallback.handleOnBackProgressed/Cancelled/Pressed from activity:1.8.0 alongside
    // CompositingStrategy.ModulateAlpha in FlashAnimatedScreen without bumping dependencies.
    var predictiveBackProgress by remember { mutableFloatStateOf(0f) }
    var predictiveBackCancelJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(nav.current) {
        predictiveBackCancelJob?.cancel()
        predictiveBackCancelJob = null
        predictiveBackProgress = 0f
    }
    val canPredictiveBack = !reduceMotion &&
        !twoPane &&
        nav.stackSize > 1 &&
        !FlashNavigationMath.isTabRoot(nav.current.destination, nav.hubEnrolled)
    val fastMotionMillis = FlashTheme.motion.fastMillis
    FlashPredictiveBackEffect(
        enabled = nav.canGoBack,
        interactive = canPredictiveBack,
        onProgress = { progress ->
            predictiveBackCancelJob?.cancel()
            predictiveBackCancelJob = null
            predictiveBackProgress = progress
        },
        onCancel = {
            predictiveBackCancelJob?.cancel()
            predictiveBackCancelJob = null
            if (reduceMotion) {
                predictiveBackProgress = 0f
            } else {
                val start = predictiveBackProgress
                if (start > 0f) {
                    predictiveBackCancelJob = scope.launch {
                        val anim = Animatable(start)
                        anim.animateTo(0f, tween(fastMotionMillis)) {
                            predictiveBackProgress = value
                        }
                    }
                }
            }
        },
        onBack = {
            predictiveBackCancelJob?.cancel()
            predictiveBackCancelJob = null
            predictiveBackProgress = 0f
            nav.back()
        },
    )

    // In two-pane mode, back clears active detail selection on the visible tab without popping the app.
    // Registered BEFORE search and selection BackHandlers so inner overlays win when active.
    val hasTwoPaneDetail = twoPane && when (nav.current.destination) {
        FlashDestination.Transfers -> selectedTransferId != null
        FlashDestination.NearbyDevices -> selectedNearbyPeerId != null
        FlashDestination.Conversation -> true
        FlashDestination.ChatList -> selectedChatConversationId != null
        else -> false
    }
    BackHandler(enabled = hasTwoPaneDetail) {
        when (nav.current.destination) {
            FlashDestination.Transfers -> selectedTransferId = null
            FlashDestination.NearbyDevices -> selectedNearbyPeerId = null
            FlashDestination.Conversation, FlashDestination.ChatList -> closeActiveConversation()
            else -> Unit
        }
    }
    // UI-024: while chat-list search is open, Back closes search first (registered after
    // stack-pop and two-pane detail so it wins when search is active).
    BackHandler(enabled = isSearching) {
        isSearching = false
        searchQuery = ""
        searchScope = FlashSearchScope.All
    }
    // UI-013: while chat-list selection mode is active, Back exits selection first (registered
    // last so it wins over search-close, two-pane detail, and stack-pop handlers).
    ChatListSelectionBackHost(chatRepository = chatRepository)

    val nearbyFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val peerId = pendingNearbySendPeerId
        val peerName = pendingNearbySendPeerName
        pendingNearbySendPeerId = null
        pendingNearbySendPeerName = null
        if (uris.isEmpty() || peerId == null || peerName == null) return@rememberLauncherForActivityResult
        val transfers = engine.transfers ?: return@rememberLauncherForActivityResult
        val endpoint = engine.discovery?.discoveredEndpoints?.value
            ?.firstOrNull { it.deviceId.value == peerId }
        val targetDevice = FlashDevice(
            id = FlashDeviceId(peerId),
            friendlyName = peerName,
            transportType = endpoint?.transportType ?: FlashTransportType.LAN,
        )
        selectedChatConversationId = peerId
        chatRepository.openConversation(peerId)
        nav.navigate(FlashDestination.Conversation, conversationId = peerId)
        if (uris.size > 1) {
            Toast.makeText(toastContext, "Preparing ${uris.size} files for $peerName…", Toast.LENGTH_SHORT).show()
        }
        scope.launch(Dispatchers.IO) {
            var lastQueuedName: String? = null
            var queuedCount = 0
            var failedCount = 0
            uris.forEach { uri ->
                runCatching {
                    toastContext.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                val (name, size) = resolveContentUriNameAndSize(toastContext, uri)
                val mime = guessMimeType(name, uri.toString(), toastContext)
                val transferId = transfers.sendFile(targetDevice, uri.toString(), name, size).getOrNull()
                val failedEarly = transferId == null || transfers.activeTransfers.value
                    .firstOrNull { it.id == transferId }
                    ?.state == com.transfer.flash.core.transfer.model.FlashTransferState.Failed
                if (transferId != null) {
                    chatRepository.sendAttachment(
                        conversationId = peerId,
                        transferId = transferId.value,
                        fileName = name,
                        mimeType = mime,
                        sizeBytes = size,
                        localPath = uri.toString(),
                    )
                }
                if (failedEarly) {
                    failedCount++
                } else {
                    queuedCount++
                    lastQueuedName = name
                }
            }
            val message = formatAndroidBatchSendToast(
                prefix = "",
                queuedCount = queuedCount,
                failedCount = failedCount,
                totalItems = uris.size,
                singleItemName = lastQueuedName,
                sentText = false,
                recipientName = peerName,
            )
            withContext(Dispatchers.Main) {
                Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val openPeerChat: (NearbyPeerUi) -> Unit = { peer ->
        if (peer.isColleague && !peer.isTrusted) {
            scope.launch {
                val outcome = chatRepository.startColleagueConversation(peer.id)
                when (outcome) {
                    is com.transfer.flash.core.common.result.FlashResult.Success -> {
                        selectedChatConversationId = peer.id
                        chatRepository.openConversation(peer.id)
                        nav.navigate(FlashDestination.Conversation, conversationId = peer.id)
                    }
                    is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                        val msg = (outcome.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                            ?: com.transfer.flash.ui.chat.FlashOrgStrings.ORG_START_NOT_MEMBER
                        Toast.makeText(
                            toastContext,
                            msg,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        } else {
            selectedChatConversationId = peer.id
            chatRepository.openConversation(peer.id)
            nav.navigate(FlashDestination.Conversation, conversationId = peer.id)
        }
    }

    // UI-046 v2: the shell bar HANGS over the page instead of docking under it.
    val showBar = FlashNavigationMath.showsBottomBar(nav.current.destination, nav.hubEnrolled, useNavRail)
    val systemBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tabBottomInset = if (useNavRail) 0.dp else (FlashBottomNavDefaults.contentInset + systemBottomInset)

    val conversationScreenForEntry: @Composable (FlashBackStackState?) -> Unit = pane@{ explicitEntry ->
        val conversationId = explicitEntry?.conversationId
            ?: nav.current.conversationId
            ?: selectedChatConversationId
        val convKey = conversationId ?: "__empty_conv__"
        LaunchedEffect(convKey, conversationId) {
            if (conversationId != null) {
                val evicted = recentConversationCache.touch(convKey)
                if (evicted != null && evicted != convKey) {
                    conversationStateHolder.removeState(evicted)
                }
            }
        }
        val isActiveConversation = explicitEntry == null ||
            (nav.current.destination == FlashDestination.Conversation &&
                explicitEntry.conversationId == nav.current.conversationId)

        val rawConversationState by chatRepository.conversationState.collectAsStateWithLifecycle()
        val ongoingGroupCalls by (engine.calls?.ongoingGroupCalls
            ?: remember { MutableStateFlow(emptyMap<String, com.transfer.flash.core.calling.model.OngoingGroupCallUi>()) }
            ).collectAsStateWithLifecycle()
        val liveConversationState = remember(rawConversationState, ongoingGroupCalls, conversationId) {
            val convId = if (rawConversationState.header.isGroup) conversationId else null
            val ongoing = convId?.let { ongoingGroupCalls[it] }
            if (ongoing != null) {
                rawConversationState.copy(
                    ongoingCall = com.transfer.flash.core.messaging.model.FlashActiveGroupCallBarUi(
                        callId = ongoing.callId,
                        callerName = ongoing.initiatorId,
                        video = ongoing.video,
                        participantCount = ongoing.participantCount,
                    ),
                )
            } else {
                rawConversationState
            }
        }
        var frozenExitState by remember(convKey) {
            mutableStateOf<FlashConversationUiState?>(null)
        }
        SideEffect {
            if (isActiveConversation &&
                (liveConversationState.header.title.isNotBlank() || liveConversationState.messages.isNotEmpty()) &&
                frozenExitState !== liveConversationState
            ) {
                frozenExitState = liveConversationState
            }
        }
        val conversationState = if (isActiveConversation) {
            liveConversationState
        } else {
            frozenExitState ?: liveConversationState
        }

        // One coherent snapshot. Never open Undo on a transient empty map.
        val photoTier by engine.performanceMode.collectAsStateWithLifecycle()
        val lookInbox by store.lookInbox.collectAsStateWithLifecycle(initialValue = "")
        val appearance by store.wallpaperSettings.collectAsStateWithLifecycle(initialValue = null)
        val (chatWallpaper, chatWallpaperCustom, chatWallpapers) = appearance ?: return@pane
        // Task 7b: the stored per-conversation accents ("id=#RRGGBB;..."). Read here, in the
        // conversation scope, so the root shell keeps its narrow collector set.
        val chatAccents by store.chatAccents.collectAsStateWithLifecycle(initialValue = "")
        val trustedPeers by (engine.pairing?.trustedPeers
            ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
            ).collectAsStateWithLifecycle()
        val discoveredEndpoints by (engine.discovery?.discoveredEndpoints
            ?: remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
            ).collectAsStateWithLifecycle()
        val hubGroupPolicy by com.transfer.flash.debug.DiscoveryEngineHolder.hubGroupPolicy.collectAsStateWithLifecycle()
        val chatListState by chatRepository.chatListState.collectAsStateWithLifecycle()

        val pairedRecipients = remember(trustedPeers, discoveredEndpoints) {
            buildPairedRecipients(trustedPeers, discoveredEndpoints, emptySet())
        }
        val recentChatRecipients = remember(chatListState.items) {
            buildRecentChatRecipients(chatListState.items)
        }
        val trustedPeerRoster = remember(trustedPeers) {
            buildTrustedPeerRoster(trustedPeers)
        }

        // The chat this composition belongs to: the draft is saved under it when the screen leaves, after Back has already
        // closed the repository's active conversation (or, in two-pane, after the next chat was opened).
        val draftOwnerId = conversationId ?: selectedChatConversationId
        val loadMoreHistory = remember(chatRepository, conversationId) {
            conversationId?.let { cid ->
                { chatRepository.loadMoreHistory(cid) }
            }
        }
        // Task 4: a chunk-aware source for a video this device is still receiving, keyed by the
        // partial file's path. Consulted twice - once for the file card's tap decision and once by
        // the viewer for the page it opens - and the host caches one handle per transfer so the two
        // calls share it instead of opening (and leaking) two descriptors. The id-keyed form is
        // authoritative: a viewer restored after a rotation still holds the partial path, while the
        // row already points at the published final file. Both BLOCK on file I/O, so every caller
        // invokes them from Dispatchers.IO.
        val progressiveVideoFor: (String) -> FlashProgressiveMedia? = remember {
            { uri ->
                runCatching {
                    progressiveMediaFor(toastContext, DiscoveryEngineHolder.currentTransfers(), uri)
                }.getOrNull()
            }
        }
        val progressiveVideoForTransfer: (String) -> FlashProgressiveMedia? = remember {
            { transferId ->
                runCatching {
                    progressiveMediaFor(
                        context = toastContext,
                        repo = DiscoveryEngineHolder.currentTransfers(),
                        uri = "",
                        transferId = transferId,
                    )
                }.getOrNull()
            }
        }
        // Task 7b (F6): decode once per (document, chat) instead of on every recomposition, and
        // write through one DataStore edit so two chats cannot lose each other's accent.
        val conversationAccent = remember(chatAccents, conversationId) {
            conversationId?.let { FlashChatAccentCodec.get(chatAccents, it) }
        }
        val onConversationAccentChanged = remember(conversationId, store, persistScope) {
            conversationId?.let { cid ->
                { accent: androidx.compose.ui.graphics.Color? ->
                    persistScope.launch {
                        store.updateChatAccents { current ->
                            FlashChatAccentCodec.with(current, cid, accent)
                        }
                    }
                    Unit
                }
            }
        }
        conversationStateHolder.SaveableStateProvider(convKey) {
        FlashConversationScreen(
            state = conversationState,
            progressiveFor = progressiveVideoFor,
            progressiveForTransfer = progressiveVideoForTransfer,
            chatWallpaper = chatWallpaper,
            chatTextScale = chatTextScale,
            doubleTapReact = doubleTapReact,
            quickReactions = quickReactions,
            sendByEnter = sendByEnter,
            chatWallpaperCustom = chatWallpaperCustom,
            photoHost = com.transfer.flash.ui.chat.FlashPhotoHost(
                File(toastContext.filesDir, "wallpapers").path,
                photoTier == FlashPerformanceMode.LOW || photoTier == FlashPerformanceMode.ULTRA_LOW,
            ),
            lookControls = remember(conversationId, chatRepository, lookInbox, store) {
                conversationId?.let { peer ->
                    FlashLookControls(peer, chatRepository, lookInbox) { id, apply ->
                        persistScope.launch {
                            store.answerLook { raw, walls, accents ->
                                if (chatRepository.mayAcceptLook(peer)) {
                                    FlashLookInbox.answer(raw, walls, accents, peer, id, apply)
                                } else Triple(raw, walls, accents)
                            }
                        }
                    }
                }
            },
            localWallpaper = remember(chatWallpapers, conversationId) {
                conversationId?.let { FlashChatWallpaperCodec.decode(chatWallpapers)[it] }
            },
            onLocalWallpaper = conversationId?.let { id ->
                { choice ->
                    persistScope.launch {
                        store.updateChatWallpapers { FlashChatWallpaperCodec.with(it, id, choice) }
                    }
                    Unit
                }
            },
            onGlobalWallpaper = { choice ->
                persistScope.launch { store.setWallpaperChoice(choice.preset, choice.custom) }
            },
            onSetChatWallpaper = onSetChatWallpaper,
            onSetChatWallpaperCustom = onSetChatWallpaperCustom,
            conversationAccent = conversationAccent,
            onConversationAccentChanged = onConversationAccentChanged,
            onBack = closeActiveConversation,
            // UI-032: tapping the header avatar opens the in-screen peer-details sheet.
            // Feed it the peer's live trust status + a revoke action keyed by the
            // conversationId (== peer device id, the pairing/trust key).
            isPeerTrusted = conversationId?.let { pid ->
                trustedPeers.any { it.id == pid }
            } ?: false,
            onRevokePeerTrust = conversationId?.let { pid ->
                { engine.pairing?.revoke(pid); Unit }
            },
            onVerifySecurityCodes = conversationId?.let { pid ->
                { scope.launch { engine.pairing?.beginPair(pid, conversationState.header.title) }; Unit }
            },
            localFingerprint = engine.pairing?.localFingerprintHex,
            peerFingerprint = conversationId?.let { pid -> engine.pairing?.getFingerprint(pid) },
            onSendText = chatRepository::sendText,
            onSendReply = { text, replyToId, replyToPreview ->
                chatRepository.sendReply(text, replyToId, replyToPreview)
            },
            onPersistDraft = { text -> draftOwnerId?.let { chatRepository.saveDraft(it, text) } },
            onSetMessagePinned = chatRepository::setMessagePinned,
            onToggleReaction = { messageId, emoji ->
                chatRepository.toggleReaction(messageId, emoji)
            },
            onTypingChanged = chatRepository::setTyping,
            onSetRadioPolicy = { policy -> conversationId?.let { chatRepository.setRadioPolicy(it, policy) } },
            onAttachmentClick = chatRepository::openAttachmentPicker,
            onSendFile = { uri, displayName, size ->
                val peerId = conversationId
                val transfers = engine.transfers
                if (peerId != null && transfers != null) {
                    val mime = guessMimeType(displayName, uri, toastContext)
                    if (conversationState.header.isGroup) {
                        scope.launch(Dispatchers.IO) {
                            groupFileSender.send(
                                groupId = peerId,
                                uri = uri,
                                displayName = displayName,
                                sizeBytes = size,
                                mimeType = mime,
                            )
                        }
                    } else {
                        val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == peerId }
                        val targetDevice = FlashDevice(
                            id = FlashDeviceId(peerId),
                            friendlyName = conversationState.header.title,
                            transportType = endpoint?.transportType ?: FlashTransportType.LAN,
                        )
                        scope.launch(Dispatchers.IO) {
                            // Start the P2P transfer, then (B4) drop a local chat row keyed by
                            // the returned transferId so the attachment shows inline in the
                            // conversation — image thumbnail / video play button / file card —
                            // with progress joined from activeTransfers, alongside Transfers.
                            val transferId = transfers.sendFile(targetDevice, uri, displayName, size).getOrNull()
                            if (transferId != null) {
                                chatRepository.sendAttachment(
                                    conversationId = peerId,
                                    transferId = transferId.value,
                                    fileName = displayName,
                                    mimeType = mime,
                                    sizeBytes = size,
                                    localPath = uri,
                                )
                            }
                        }
                    }
                }
            },
            onDeleteMessage = { ids -> chatRepository.deleteMessages(ids) },
            onDeleteMessageForEveryone = chatRepository::deleteMessageForEveryone,
            onOpenAttachment = { path, mime, _ -> openAttachment(toastContext, path, mime) },
            // A-01: the copy runs off the main thread; a large video used to block it into an ANR.
            onSaveImage = { uri, mime -> scope.launch { saveMediaToGallery(toastContext, uri, mime) } },
            onSaveFile = { path, mime, name ->
                scope.launch { saveFileToDownloads(toastContext, path, mime, name) }
            },
            onShareImage = { uri, mime -> shareImageUri(toastContext, uri, mime) },
            onVoiceRecordingStarting = DiscoveryEngineHolder::beginVoiceNote,
            onVoiceRecordingStopped = DiscoveryEngineHolder::endVoiceNote,
            onSendVoiceMessage = { localPath, durationMs, amplitudes ->
                val peerId = conversationId
                val transfers = engine.transfers
                if (peerId != null && transfers != null) {
                    val fileName = "Voice message.m4a"
                    val isGroup = conversationState.header.isGroup
                    val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == peerId }
                    val target = FlashDevice(
                        id = FlashDeviceId(peerId),
                        friendlyName = conversationState.header.title,
                        transportType = endpoint?.transportType ?: FlashTransportType.LAN,
                    )
                    scope.launch(Dispatchers.IO) {
                        val file = runCatching {
                            val source = requireNotNull(android.net.Uri.parse(localPath).path)
                            val root = java.io.File(toastContext.filesDir, "sent")
                            java.io.File(com.transfer.flash.core.engine.ReceivedFilePlacement.publish(
                                source, root.path, fileName, "audio/mp4",
                            ))
                        }.getOrNull()
                        if (file == null) {
                            withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(toastContext,
                                    "Couldn’t save the voice message. Try recording again.", android.widget.Toast.LENGTH_SHORT).show()
                            }
                            return@launch
                        }
                        val uri = android.net.Uri.fromFile(file).toString()
                        val size = file.length()
                        if (isGroup) {
                            groupFileSender.send(
                                groupId = peerId, uri = uri, displayName = fileName, sizeBytes = size, mimeType = "audio/mp4",
                                voiceDurationMs = durationMs, voiceAmplitudes = amplitudes,
                            )
                        } else {
                            val transferId = transfers.sendFile(target, uri, fileName, size).getOrNull()
                            if (transferId != null) {
                                chatRepository.sendAttachment(
                                    conversationId = peerId, transferId = transferId.value, fileName = fileName,
                                    mimeType = "audio/mp4", sizeBytes = size, localPath = uri,
                                    voiceDurationMs = durationMs, voiceAmplitudes = amplitudes,
                                )
                            }
                        }
                    }
                }
            },
            // Bug 3: accept/decline a pending inbound video/file offer directly from the
            // chat bubble. file.id == the wire transferId (set in applyAttachment).
            onAcceptOffer = { transferId ->
                engine.transfers?.let { repo ->
                    scope.launch { repo.acceptIncoming(FlashTransferId(transferId)) }
                }
            },
            onDeclineOffer = { transferId ->
                engine.transfers?.let { repo ->
                    scope.launch { repo.declineIncoming(FlashTransferId(transferId)) }
                }
            },
            // Tapping a failed card retries it, matching its "Tap to retry" label and
            // Retry badge. Same entry point as the Transfers tab's Retry button.
            onRetryTransfer = { transferId ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        val recipientIds = chatRepository.getRecipientTransferIds(transferId)
                        if (recipientIds.isNotEmpty()) {
                            recipientIds.forEach { subId ->
                                repo.resumeTransfer(FlashTransferId(subId))
                            }
                        } else {
                            repo.resumeTransfer(FlashTransferId(transferId))
                        }
                    }
                }
            },
            onRetryMessage = { messageId ->
                chatRepository.retryMessage(messageId)
            },
            onStopRadioRetry = { messageId ->
                chatRepository.stopRadioRetry(messageId)
            },
            onPauseTransfer = { transferId ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        val recipientIds = chatRepository.getRecipientTransferIds(transferId)
                        if (recipientIds.isNotEmpty()) {
                            recipientIds.forEach { subId ->
                                repo.pauseTransfer(FlashTransferId(subId))
                            }
                        } else {
                            repo.pauseTransfer(FlashTransferId(transferId))
                        }
                    }
                }
            },
            onResumeTransfer = { transferId ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        val recipientIds = chatRepository.getRecipientTransferIds(transferId)
                        if (recipientIds.isNotEmpty()) {
                            recipientIds.forEach { subId ->
                                repo.resumeTransfer(FlashTransferId(subId))
                            }
                        } else {
                            repo.resumeTransfer(FlashTransferId(transferId))
                        }
                    }
                }
            },
            onCancelTransfer = { transferId ->
                engine.transfers?.let { repo ->
                    scope.launch {
                        val recipientIds = chatRepository.getRecipientTransferIds(transferId)
                        if (recipientIds.isNotEmpty()) {
                            recipientIds.forEach { subId ->
                                repo.cancelTransfer(FlashTransferId(subId))
                            }
                        } else {
                            repo.cancelTransfer(FlashTransferId(transferId))
                        }
                    }
                }
            },
            onStartCall = {
                val peerId = conversationId
                if (peerId != null) {
                    if (conversationState.header.isGroup) {
                        scope.launch {
                            val memberIds = if (conversationState.members.isNotEmpty()) {
                                conversationState.members.map { it.id }
                            } else {
                                withContext(Dispatchers.IO) { chatRepository.groupMembers(peerId).map { it.id } }
                            }
                            launchOrQueueOutgoingCall(
                                PendingOutgoingCall.StartGroup(
                                    groupId = peerId,
                                    groupName = conversationState.header.title,
                                    memberIds = memberIds,
                                    video = false,
                                ),
                            )
                        }
                    } else {
                        launchOrQueueOutgoingCall(
                            PendingOutgoingCall.Direct(
                                peerId = peerId,
                                peerName = conversationState.header.title,
                                video = false,
                            ),
                        )
                    }
                }
            },
            onStartVideoCall = {
                val peerId = conversationId
                if (peerId != null) {
                    if (conversationState.header.isGroup) {
                        scope.launch {
                            val memberIds = if (conversationState.members.isNotEmpty()) {
                                conversationState.members.map { it.id }
                            } else {
                                withContext(Dispatchers.IO) { chatRepository.groupMembers(peerId).map { it.id } }
                            }
                            launchOrQueueOutgoingCall(
                                PendingOutgoingCall.StartGroup(
                                    groupId = peerId,
                                    groupName = conversationState.header.title,
                                    memberIds = memberIds,
                                    video = true,
                                ),
                            )
                        }
                    } else {
                        launchOrQueueOutgoingCall(
                            PendingOutgoingCall.Direct(
                                peerId = peerId,
                                peerName = conversationState.header.title,
                                video = true,
                            ),
                        )
                    }
                }
            },
            // Connection-banner Retry: re-arm discovery browsing and force an immediate
            // auto-connect sweep. Returns false only before the engine has booted, which
            // is the one case where the banner should say "try again in a moment".
            onRetryConnection = { engine.reconnectNow() },
            onShareText = { text -> shareText(toastContext, text) },
            forwardRecipients = (recentChatRecipients + pairedRecipients).distinctBy { it.id },
            forwardRecentChats = recentChatRecipients,
            forwardPairedDevices = pairedRecipients,
            onForwardToRecipients = { targets, payload -> forwardPayloadToChats(targets, payload) },
            // Group Phase D: conversationId + menu actions.
            conversationId = conversationId,
            // UI-024 upgrade: open at the message a global search result pointed to.
            targetMessageId = explicitEntry?.targetMessageId ?: nav.current.targetMessageId,
            targetNonce = explicitEntry?.targetNonce ?: nav.current.targetNonce,
            addablePeers = trustedPeerRoster.filter { candidate ->
                conversationState.members.none { it.id == candidate.id }
            },
            onAddGroupMembers = { groupId, memberIds ->
                scope.launch {
                    // The result used to be dropped, so a refused add looked like success.
                    val note = when (val added = chatRepository.addGroupMembers(groupId, memberIds)) {
                        is com.transfer.flash.core.common.result.FlashResult.Success ->
                            chatRepository.addGroupMembersAdvice(groupId, memberIds)
                        is com.transfer.flash.core.common.result.FlashResult.Failure ->
                            (added.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                                ?: "Couldn't add members"
                    }
                    if (note != null) {
                        Toast.makeText(toastContext, note, Toast.LENGTH_LONG).show()
                    }
                }
            },
            onLeaveGroup = { groupId ->
                scope.launch {
                    val left = chatRepository.leaveGroup(groupId)
                    if (left is com.transfer.flash.core.common.result.FlashResult.Success) {
                        closeActiveConversation()
                    } else {
                        Toast.makeText(
                            toastContext,
                            "Couldn't leave the group — try again",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            onLeaveGroupWithSuccessor = { groupId, successorId ->
                scope.launch {
                    val left = chatRepository.leaveGroup(groupId, successorId)
                    if (left is com.transfer.flash.core.common.result.FlashResult.Success) {
                        closeActiveConversation()
                    } else {
                        Toast.makeText(
                            toastContext,
                            "Couldn't leave the group — try again",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            onContinueInNewGroup = { groupId ->
                scope.launch {
                    val result = chatRepository.continueInNewGroup(groupId)
                    when (result) {
                        is com.transfer.flash.core.common.result.FlashResult.Success -> {
                            chatRepository.openConversation(result.value)
                            nav.navigate(FlashDestination.Conversation, conversationId = result.value)
                        }
                        is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                            val errMessage = (result.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                                ?: "Couldn't continue in new group"
                            Toast.makeText(
                                toastContext,
                                errMessage,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            },
            // ADR-044 V2: a member the group owner introduced is verified by ordinary pairing, the same flow as
            // Nearby's "Verify" for a peer paired under the old code.
            onVerifyGroupMember = { memberId, memberName ->
                val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == memberId }
                scope.launch {
                    val net = engine.network
                    if (endpoint != null && net != null) net.connectManual(endpoint.hostAddress, endpoint.port)
                    engine.pairing?.beginPair(memberId, memberName)
                }
            },
            // ADR-044 V2 (E5): only offered to the owner of a v2 group (conversation state canRemoveMembers).
            onRemoveGroupMember = { groupId, memberId, memberName ->
                scope.launch {
                    val removed = chatRepository.removeGroupMember(groupId, memberId)
                    if (removed !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(
                            toastContext,
                            "Couldn't remove $memberName — try again",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            // ADR-063: Promote a member to admin in a v2 group (owner only).
            onPromoteGroupAdmin = { groupId, memberId ->
                scope.launch {
                    val res = chatRepository.promoteAdmin(groupId, memberId)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(
                            toastContext,
                            "Couldn't promote to admin — try again",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            // ADR-063: Demote an admin to regular member in a v2 group (owner only).
            onDemoteGroupAdmin = { groupId, memberId ->
                scope.launch {
                    val res = chatRepository.demoteAdmin(groupId, memberId)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(
                            toastContext,
                            "Couldn't demote admin — try again",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            // UI-051: Message Info for a group message this device sent (who read / got / has not yet got it).
            observeMessageInfo = chatRepository::observeMessageInfo,
            onClearConversation = { id ->
                chatRepository.deleteConversations(setOf(id))
                persistScope.launch {
                    store.updateChatWallpapers { raw ->
                        FlashChatWallpaperCodec.without(raw, setOf(id))
                    }
                }
                closeActiveConversation()
            },
            onMarkUnread = chatRepository::markConversationUnread,
            onJoinGroupCall = { callId, video ->
                val peerId = conversationId
                if (peerId != null) {
                    scope.launch {
                        val memberIds = if (conversationState.members.isNotEmpty()) {
                            conversationState.members.map { it.id }
                        } else {
                            withContext(Dispatchers.IO) { chatRepository.groupMembers(peerId).map { it.id } }
                        }
                        launchOrQueueOutgoingCall(
                            PendingOutgoingCall.JoinGroup(
                                groupId = peerId,
                                callId = callId,
                                memberIds = memberIds,
                                video = video,
                            ),
                        )
                    }
                }
            },
            onApproveJoinRequest = { gid, subjectId ->
                scope.launch {
                    val res = chatRepository.approveJoinRequest(gid, subjectId)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't approve join request", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onRefuseJoinRequest = { gid, subjectId ->
                scope.launch {
                    val res = chatRepository.refuseJoinRequest(gid, subjectId)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't refuse join request", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onUpdateGroupSettings = { gid, joinPolicy, inviteSharers, maxMembers, swarmServing, membersMayAdd ->
                scope.launch {
                    val res = chatRepository.updateGroupSettings(
                        groupId = gid,
                        joinPolicy = joinPolicy,
                        inviteSharers = inviteSharers,
                        maxMembers = maxMembers,
                        swarmServing = swarmServing,
                        membersMayAdd = membersMayAdd,
                    )
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't update settings", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onUpdateGroupPreferences = { gid, serveToGroup, serveWifiOnly, batteryThreshold, keepDays ->
                scope.launch {
                    val res = chatRepository.updateGroupLocalPreferences(
                        groupId = gid,
                        serveToGroup = serveToGroup,
                        serveWifiOnly = serveWifiOnly,
                        batteryThresholdPercent = batteryThreshold,
                        keepAvailableDays = keepDays,
                    )
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't update preferences", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onChangeGroupCode = { gid ->
                scope.launch {
                    val res = chatRepository.changeGroupCode(gid)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't change group code", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onChooseGroupHistory = { gid, windowMs, includeFiles ->
                scope.launch {
                    val res = chatRepository.chooseGroupHistory(gid, windowMs, includeFiles)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't load earlier history", Toast.LENGTH_SHORT).show()
                    } else if (windowMs > 0L) {
                        val hasNearbyMember = chatRepository.conversationState.value.members
                            .any { it.id != engine.localDeviceId && it.isOnline }
                        val notice = when {
                            hasNearbyMember -> "Requesting earlier messages from nearby members…"
                            chatRepository.isGroupLinkedToHub(gid) ->
                                "Waiting for a nearby member on Wi-Fi to load earlier messages (Hub only replays recent messages)"
                            else -> "Waiting for a group member to come online — earlier messages will load automatically"
                        }
                        Toast.makeText(toastContext, notice, Toast.LENGTH_LONG).show()
                    }
                }
            },
            onConfirmHubKeyChange = { peerId, fingerprint ->
                scope.launch { chatRepository.confirmHubKeyChange(peerId, fingerprint) }
            },
            onSkipGroupHistory = { gid ->
                scope.launch {
                    val res = chatRepository.skipGroupHistory(gid)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't save your choice", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onLoadOlderGroupHistory = { gid, windowMs ->
                scope.launch {
                    val res = chatRepository.loadOlderGroupHistory(gid, windowMs)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't load older messages", Toast.LENGTH_SHORT).show()
                    } else {
                        val hasNearbyMember = chatRepository.conversationState.value.members
                            .any { it.id != engine.localDeviceId && it.isOnline }
                        val notice = when {
                            hasNearbyMember -> "Requesting older messages from nearby members…"
                            chatRepository.isGroupLinkedToHub(gid) ->
                                "Waiting for a nearby member on Wi-Fi to load older messages (Hub only replays recent messages)"
                            else -> "Waiting for a group member to come online — older messages will load automatically"
                        }
                        Toast.makeText(toastContext, notice, Toast.LENGTH_LONG).show()
                    }
                }
            },
            onSetGroupHistoryCeiling = { gid, ceiling ->
                scope.launch {
                    val res = chatRepository.updateGroupSettings(groupId = gid, historyCeiling = ceiling)
                    if (res !is com.transfer.flash.core.common.result.FlashResult.Success) {
                        Toast.makeText(toastContext, "Couldn't update the history limit", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onRequestInviteLink = { gid ->
                (chatRepository.inviteFor(gid) as? com.transfer.flash.core.common.result.FlashResult.Success)?.value
                    ?.let { invite ->
                        val host = BuildConfig.INVITE_LINK_HOST
                        if (host == "invite.flash.invalid") invite else
                            com.transfer.flash.core.common.protocol.InviteAppLink.wrap(host, invite) ?: invite
                    }
            },
            onJoinInviteGroup = openGroupJoinInvite,
            isEnterpriseEnrolled = isEnterpriseEnrolled &&
                (hubGroupPolicy.allowPersonalHubLink || (conversationId != null && chatRepository.isHubGroup(conversationId))),
            isLinkedToHub = conversationId?.let { engine.enterpriseTrustStore?.isGroupLinkedToHub(it) } ?: false,
            onToggleLinkToHub = { link ->
                conversationId?.let { gid ->
                    scope.launch {
                        if (link) {
                            val res = chatRepository.linkGroupToHub(gid)
                            withContext(Dispatchers.Main) {
                                if (res is com.transfer.flash.core.common.result.FlashResult.Success) {
                                    Toast.makeText(toastContext, "Linked to corporate hub (Zero Cloud Dump: past messages remain local)", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(toastContext, "Failed to link group to hub", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            chatRepository.unlinkGroupFromHub(gid)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(toastContext, "Unlinked from corporate hub", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
            isPeerVerified = conversationId?.let { pid ->
                trustedPeers.firstOrNull { it.id == pid }?.verified
            } ?: false,
            onVerifyPeerTrust = conversationId?.let { pid ->
                { scope.launch { engine.pairing?.beginPair(pid, conversationState.header.title) }; Unit }
            },
            connectionTransport = conversationId?.let { pid ->
                discoveredEndpoints.firstOrNull { it.deviceId.value == pid }?.transportType?.toUiTransport()
            } ?: conversationState.header.transport,
            onFindDevicesClick = { nav.selectTab(FlashDestination.NearbyDevices) },
            localDeviceId = engine.localDeviceId.takeIf { it.isNotBlank() },
            onLoadMoreHistory = loadMoreHistory,
        )
        }
    }

    val conversationScreenContent: @Composable () -> Unit = {
        key(nav.current.conversationId ?: selectedChatConversationId) {
            conversationScreenForEntry(null)
        }
    }

    val transfersScreenContent: @Composable () -> Unit = {
        @SuppressLint("StateFlowValueCalledInComposition") // `.value` is only the initial seed for `pacedTransfers`.
        val domainTransfers by pacedTransfers.collectAsStateWithLifecycle(initialValue = transfersSource.value)
        val transfersUi by remember(pacedTransfers, transfersReady) {
            derivedStateOf {
                TransfersUiState.fromDomain(
                    transfers = domainTransfers,
                    isLoading = !transfersReady && chatStartError == null,
                    isError = chatStartError != null,
                )
            }
        }
        FlashTransfersScreen(
            state = transfersUi,
            onPauseResumeClick = { item ->
                engine.transfers?.let { repo ->
                    val id = FlashTransferId(item.id)
                    scope.launch {
                        if (item.state == FlashTransferState.Paused) repo.resumeTransfer(id)
                        else repo.pauseTransfer(id)
                    }
                }
            },
            onCancelClick = { item ->
                engine.transfers?.let { repo ->
                    scope.launch { repo.cancelTransfer(FlashTransferId(item.id)) }
                }
            },
            onRetryClick = { item ->
                // Retry == resume the failed transfer from its last checkpoint.
                engine.transfers?.let { repo ->
                    scope.launch { repo.resumeTransfer(FlashTransferId(item.id)) }
                }
            },
            onAcceptOffer = { item ->
                // #5: user accepted an inbound offer — host resolves the sink and
                // RESUMEs the parked sender (see DiscoveryEngineHolder.acceptOffer).
                engine.transfers?.let { repo ->
                    scope.launch { repo.acceptIncoming(FlashTransferId(item.id)) }
                }
            },
            onDeclineOffer = { item ->
                engine.transfers?.let { repo ->
                    scope.launch { repo.declineIncoming(FlashTransferId(item.id)) }
                }
            },
            onFindDevices = { nav.selectTab(FlashDestination.NearbyDevices) },
            onHistoryOpen = { item ->
                if (twoPane) {
                    selectedTransferId = item.id
                } else {
                    openAttachment(toastContext, item.localPath, guessMimeType(item.fileName))
                }
            },
            onHistoryShare = { item -> shareTransferredFile(toastContext, item) },
            // Plan 1.2: the screen only draws "Clear history" when a host passes this.
            onClearHistory = {
                selectedTransferId = null
                engine.transfers?.let { repository ->
                    repository.activeTransfers.value.filter {
                        it.state == com.transfer.flash.core.transfer.model.FlashTransferState.Completed
                    }.forEach {
                        FlashNotificationManager.clearTransfer(toastContext, it.id.value)
                    }
                    repository.clearFinishedHistory()
                }
            },
            // C-10: a Failed or Cancelled row can be dismissed one by one or all at once.
            onDismissItem = { item ->
                if (selectedTransferId == item.id) selectedTransferId = null
                engine.transfers?.dismissTransfer(FlashTransferId(item.id))
            },
            onClearFailed = {
                val failedIds = transfersUi.failed.filter { it.retryable }.map { it.id }
                if (selectedTransferId in failedIds) selectedTransferId = null
                engine.transfers?.let { repo ->
                    failedIds.forEach { id -> repo.dismissTransfer(FlashTransferId(id)) }
                }
            },
            onClearCancelled = {
                val cancelledIds = transfersUi.failed.filterNot { it.retryable }.map { it.id }
                if (selectedTransferId in cancelledIds) selectedTransferId = null
                engine.transfers?.let { repo ->
                    cancelledIds.forEach { id -> repo.dismissTransfer(FlashTransferId(id)) }
                }
            },
            onItemClick = { item -> selectedTransferId = item.id },
            onRetryLoad = { engine.start() },
            modifier = Modifier.fillMaxSize(),
            listState = transfersScroll,
            bottomInset = tabBottomInset,
        )
    }

    val nearbyScreenContent: @Composable () -> Unit = {
        val nearbyActive = nav.current.destination == FlashDestination.NearbyDevices
        // PC5: ECO dials unpaired peers only while Nearby is the active destination (retained slots stay alive off-screen).
        DisposableEffect(nearbyActive) {
            if (nearbyActive) {
                DiscoveryEngineHolder.setNearbyVisible(true)
            }
            onDispose {
                if (nearbyActive) {
                    DiscoveryEngineHolder.setNearbyVisible(false)
                }
            }
        }
        val discoveredEndpoints by (engine.discovery?.discoveredEndpoints
            ?: remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
            ).collectAsStateWithLifecycle()
        val discoveryState by (engine.discovery?.state
            ?: remember { MutableStateFlow(FlashDiscoveryState()) }
            ).collectAsStateWithLifecycle()
        val sweepState by DiscoveryEngineHolder.sweepState.collectAsStateWithLifecycle()
        val activeSessions by remember(engine.network) {
            engine.network?.activeSessions ?: MutableStateFlow<Map<FlashDeviceId, FlashSession>>(emptyMap())
        }.collectAsStateWithLifecycle()
        val trustedPeers by (engine.pairing?.trustedPeers
            ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
            ).collectAsStateWithLifecycle()
        val nearbyLiveFriendlyName by DiscoveryEngineHolder.localFriendlyName.collectAsStateWithLifecycle()

        // A hosted hotspot can gain or lose its LAN address without a ConnectivityManager Network.
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(nearbyActive, discoveryState.advertisedPort) {
            if (nearbyActive) networkRefresh.update { it + 1 }
        }
        LaunchedEffect(nearbyActive, networkRefresh, lifecycle) {
            if (!nearbyActive) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    networkRefresh.update { it + 1 }
                    delay(4_000L)
                }
            }
        }
        val nearby by remember(engine, engine.discovery, engine.pairing, engine.network) {
            derivedStateOf {
                val trustedIds = trustedPeers.mapTo(HashSet()) { it.id }
                val discoveredRows = discoveredEndpoints.map { ep ->
                    val peerId = ep.deviceId.value
                    val isColleague = engine.hasAuthenticatedOrgSession(peerId)
                    NearbyPeerUi(
                        id = peerId,
                        name = ep.friendlyName,
                        transport = ep.transportType.toUiTransport(),
                        isTrusted = false,
                        deviceKind = ep.deviceKind,
                        isColleague = isColleague,
                        orgName = if (isColleague) engine.enterpriseTrustStore?.getCredentials()?.hubName else null,
                    )
                }
                NearbyUiState(
                    identity = NearbyIdentityUi(
                        displayName = nearbyLiveFriendlyName ?: engine.localFriendlyName,
                        deviceIdShort = engine.localDeviceId.take(8).ifBlank { "00000000" },
                        port = discoveryState.advertisedPort,
                        localAddresses = localLanAddresses,
                    ),
                    isScanning = discoveryState.isDiscovering,
                    radiosAvailable = !ready || localLanAddresses.isNotEmpty() ||
                        discoveredEndpoints.isNotEmpty() || activeSessions.isNotEmpty(),
                    isLoading = !ready,
                    peers = discoveredRows.filter { it.id !in trustedIds },
                    trustedPeers = FlashNearbyMath.withDeviceKinds(
                        trusted = trustedPeers,
                        discovered = discoveredRows,
                        activeSessionPeerIds = activeSessions.keys.mapTo(HashSet()) { it.value },
                    ),
                    scan = sweepState.toNearbyScan(),
                    discoveryQuiet = FlashNearbyMath.discoveryQuiet(
                        pairedPeers = trustedPeers.size,
                        discoveredPeers = discoveredEndpoints.size,
                        liveSessions = activeSessions.size,
                        isDiscovering = discoveryState.isDiscovering,
                    ),
                )
            }
        }
        FlashNearbyScreen(
            state = nearby,
            onPairClick = { peer ->
                if (twoPane) selectedNearbyPeerId = peer.id
                if (pendingShare.value != null) {
                    sendSharedPayloadToPeer(peer.id, peer.name)
                } else {
                    // Ensure a session exists (dial is idempotent/coalesced), then start the
                    // handshake. onSessionUp exchanges fingerprints so beginPair can derive
                    // the shared 6-digit code; the responder sees the Accept/Decline dialog.
                    val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == peer.id }
                    lastPairingPeer = peer.id to peer.name
                    scope.launch {
                        val net = engine.network
                        if (endpoint != null && net != null) {
                            net.connectManual(endpoint.hostAddress, endpoint.port)
                        }
                        engine.pairing?.beginPair(peer.id, peer.name)
                    }
                }
            },
            onChatClick = { peer ->
                if (pendingShare.value != null) {
                    sendSharedPayloadToPeer(peer.id, peer.name)
                }
                openPeerChat(peer)
            },
            onRevokeClick = { trusted ->
                if (selectedNearbyPeerId == trusted.id && nearby.peers.none { it.id == trusted.id }) {
                    selectedNearbyPeerId = null
                }
                engine.pairing?.revoke(trusted.id)
            },
            // ADR-042: re-run pairing (v2) with a peer paired under the forceable v1 code.
            onVerifyTrustedClick = { trusted ->
                if (twoPane) selectedNearbyPeerId = trusted.id
                val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == trusted.id }
                lastPairingPeer = trusted.id to trusted.name
                scope.launch {
                    val net = engine.network
                    if (endpoint != null && net != null) net.connectManual(endpoint.hostAddress, endpoint.port)
                    engine.pairing?.beginPair(trusted.id, trusted.name)
                }
            },
            onChatTrustedClick = { trusted ->
                if (pendingShare.value != null) {
                    sendSharedPayloadToPeer(trusted.id, trusted.name)
                }
                selectedChatConversationId = trusted.id
                chatRepository.openConversation(trusted.id)
                nav.navigate(FlashDestination.Conversation, conversationId = trusted.id)
            },
            onManualConnectSuspend = { host, port ->
                val net = engine.network
                if (net == null) {
                    "Flash is still starting up. Try again in a moment."
                } else {
                    val result = net.connectManual(host, port)
                    if (result is com.transfer.flash.core.common.result.FlashResult.Success) {
                        val peerDevice = result.value.peer
                        lastPairingPeer = peerDevice.id.value to peerDevice.friendlyName
                        if (twoPane) selectedNearbyPeerId = peerDevice.id.value
                        engine.pairing?.beginPair(peerDevice.id.value, peerDevice.friendlyName)
                        null
                    } else {
                        "Couldn't connect to $host:$port. Check that Flash is open on the same network."
                    }
                }
            },
            onScanNetwork = { DiscoveryEngineHolder.scanNetwork() },
            onPeerClick = { peer -> selectedNearbyPeerId = peer.id },
            onTrustedPeerClick = { trusted -> selectedNearbyPeerId = trusted.id },
            onOpenWifiSettings = {
                runCatching {
                    toastContext.startActivity(
                        Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.recoverCatching {
                    toastContext.startActivity(
                        Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
            listState = nearbyScroll,
            bottomInset = tabBottomInset,
        )
    }

    val settingsScreenContent: @Composable () -> Unit = {
        val themeModeKey by store.themeMode.collectAsStateWithLifecycle(initialValue = FlashSettingsDataStore.THEME_MODE_SYSTEM)
        val dynamicAccent by store.dynamicAccent.collectAsStateWithLifecycle(initialValue = false)
        val themePresetText by store.themePreset.collectAsStateWithLifecycle(initialValue = "")
        val themePresetImportedText by store.themePresetImported.collectAsStateWithLifecycle(initialValue = "")
        val hapticsEnabled by store.hapticsEnabled.collectAsStateWithLifecycle(initialValue = true)
        val backgroundTransfers by store.backgroundTransfers.collectAsStateWithLifecycle(initialValue = false)
        val displayNamePref by store.displayName.collectAsStateWithLifecycle(initialValue = "")
        val autoDownloadVoice by store.autoDownloadVoice.collectAsStateWithLifecycle(initialValue = true)
        val autoDownloadImage by store.autoDownloadImage.collectAsStateWithLifecycle(initialValue = true)
        val autoDownloadVideo by store.autoDownloadVideo.collectAsStateWithLifecycle(initialValue = false)
        val autoDownloadFile by store.autoDownloadFile.collectAsStateWithLifecycle(initialValue = false)
        val prioritiseVoiceQuality by store.prioritiseVoiceQuality.collectAsStateWithLifecycle(initialValue = true)
        val smallerVideoForMany by store.smallerVideoForMany.collectAsStateWithLifecycle(initialValue = false)
        val callsRelayOnly by store.callsRelayOnly.collectAsStateWithLifecycle(initialValue = false)
        val pinnedPerformanceMode by store.performanceMode.collectAsStateWithLifecycle(initialValue = null)
        val batteryExempt by ignoringBatteryOptimizations.collectAsStateWithLifecycle()
        val notificationsAllowed by hasNotificationPermission.collectAsStateWithLifecycle()
        val notificationsOff by remember { FlashNotificationPrefs.off(settingsContext) }.collectAsStateWithLifecycle()
        val receivedStorage by receivedStorageState.collectAsStateWithLifecycle()
        val swarmHelpShare by store.swarmHelpShare.collectAsStateWithLifecycle(initialValue = true)
        val swarmKeepFinishedFiles by store.swarmKeepFinishedFiles.collectAsStateWithLifecycle(initialValue = true)
        val swarmEnabled by store.groupSwarmEnabled.collectAsStateWithLifecycle(initialValue = true)
        val effectsToken by store.powerSaverEffects.collectAsStateWithLifecycle(initialValue = "off")
        val launchAnimation by store.launchAnimation.collectAsStateWithLifecycle(initialValue = true)
        // C2 (CHAT-CUSTOMIZATION-PORT): the stored "Animations" token and what the OS asks for.
        val motionOverrideToken by store.reduceMotionOverride.collectAsStateWithLifecycle(
            initialValue = FlashSettingsDataStore.MOTION_OVERRIDE_SYSTEM,
        )
        val settingsSystemReduceMotion = rememberSystemReduceMotion()
        val settingsChromeGlass by store.chromeGlass.collectAsStateWithLifecycle(initialValue = true)
        val trustedPeers by (engine.pairing?.trustedPeers
            ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
            ).collectAsStateWithLifecycle()
        val currentDiscoveryMode by DiscoveryEngineHolder.discoveryMode.collectAsStateWithLifecycle()
        val lastVisibleMode by DiscoveryEngineHolder.lastVisibleMode.collectAsStateWithLifecycle()
        val hubObject = remember(ready) { engine.enterpriseHub }
        val deviceNameSyncFallback = remember { MutableStateFlow(DeviceNameSyncState.IDLE) }
        val deviceNameSyncState by (hubObject?.deviceNameSyncState ?: deviceNameSyncFallback)
            .collectAsStateWithLifecycle()
        val deviceNameSyncStatus = deviceNameSyncState.toFlashDeviceNameSyncStatus()
        val liveFriendlyName by DiscoveryEngineHolder.localFriendlyName.collectAsStateWithLifecycle()
        val hubStatus by remember(hubObject) {
            hubObject?.status ?: MutableStateFlow<com.transfer.flash.core.enterprise.HubStatus?>(null)
        }.collectAsStateWithLifecycle(initialValue = null)
        val hubContentViaHub by engine.hubContentViaHub.collectAsStateWithLifecycle()
        val announcementNotifications by engine.announcementNotifications.collectAsStateWithLifecycle()
        val hubSealingKeyFallback = remember { MutableStateFlow(com.transfer.flash.core.enterprise.HubSealingKeyState.IDLE) }
        val hubSealingKeyState by (hubObject?.sealingKeys?.state ?: hubSealingKeyFallback).collectAsStateWithLifecycle()
        val hubSecurityCode = hubObject?.sealingKeys?.publishedFingerprint?.collectAsStateWithLifecycle()?.value
        val hubDroppedFallback = remember { MutableStateFlow(com.transfer.flash.core.messaging.hub.HubDropCounts()) }
        val hubDropped by (remember(ready) { if (ready) engine.chats?.hubDropped else null } ?: hubDroppedFallback)
            .collectAsStateWithLifecycle()
        val hubPreviousLinksFallback = remember { MutableStateFlow<Map<String, String>?>(null) }
        val hubPreviousLinks by (hubObject?.trustStore?.previousHubLinks ?: hubPreviousLinksFallback)
            .collectAsStateWithLifecycle()
        val hubRelinkable = remember(hubObject, hubPreviousLinks, enterpriseCreds) {
            hubObject?.relinkableGroups()?.size ?: 0
        }
        val orgResolver = remember(ready) { DiscoveryEngineHolder.currentOrgPeerResolver() }
        val orgLease by remember(orgResolver) {
            orgResolver?.lease ?: MutableStateFlow(com.transfer.flash.core.enterprise.OrgLease.None)
        }.collectAsStateWithLifecycle()
        val orgIdentityMismatch by remember(orgResolver) {
            orgResolver?.identityMismatch ?: MutableStateFlow(false)
        }.collectAsStateWithLifecycle()
        val orgTrustState = remember(orgLease, enterpriseCreds, orgIdentityMismatch) {
            if (enterpriseCreds == null) null
            else {
                val clockOk = (orgLease as? com.transfer.flash.core.enterprise.OrgLease.Expired)?.reason !=
                    com.transfer.flash.core.enterprise.ExpiredReason.CLOCK
                com.transfer.flash.ui.settings.FlashHubStatusMath.orgTrustState(
                    lease = orgLease,
                    clockOk = clockOk,
                    hubSupports = true,
                    identityMismatch = orgIdentityMismatch,
                    nowMs = System.currentTimeMillis(),
                )
            }
        }
        val radioUiState by remember(radioGatewayController) {
            radioGatewayController?.state
                ?: MutableStateFlow(com.transfer.flash.ui.radio.RadioGatewayUiState())
        }.collectAsStateWithLifecycle()

        // "Calls only through a relay": whether the hub currently offers a TURN relay at all. Read from the
        // cached ICE config the hub keeps refreshed, synchronously — the suspending ensureFresh… belongs to
        // the call path, never to composition.
        val hubIceConfigFallback = remember {
            MutableStateFlow<com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?>(null)
        }
        val hubIceConfig by (hubObject?.callIceConfig ?: hubIceConfigFallback).collectAsStateWithLifecycle()
        val relayAvailable = hubIceConfig?.let { cfg ->
            cfg.offLanCallingSupported && cfg.iceServers.any { server ->
                server.urls.any { url ->
                    url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
                }
            }
        } == true

        // Task 7a: the selected preset is stored as its own `.flashtheme` document, so an imported
        // preset survives restart without any separate file. Both the chips and the contrast notice
        // are derived from that same document.
        val themePreset = remember(themePresetText) { FlashThemePresetCodec.decodeSelection(themePresetText) }
        // F6: the imported document is a separate slot, so selecting a built-in chip does not erase it.
        val importedThemes = remember(themePresetImportedText) { FlashThemeLibrary.decodeImported(themePresetImportedText) }
        val catalog = remember(importedThemes) { FlashThemeLibrary.catalog(importedThemes) }
        val presetDark = FlashSettingsMath.resolveDarkTheme(SettingsKeys.themeModeFromKey(themeModeKey), isSystemInDarkTheme())
        val themePresetNotice = remember(themePreset, presetDark) { FlashThemeLibrary.clampNotice(themePreset, presetDark) }

        val settings = FlashSettingsModel(
            powerSaverEffects = FlashPowerSaverEffects.stored(effectsToken),
            chatListDensity = FlashChatDensity.stored(storedChatDensity),
            defaultChatDensity = FlashChatDensity.resolve(null, false, windowWidthDp, FlashTheme.ultraLowUi),
            displayName = liveFriendlyName ?: displayNamePref.ifBlank { engine.localFriendlyName },
            deviceNameSyncStatus = deviceNameSyncStatus,
            themeMode = SettingsKeys.themeModeFromKey(themeModeKey),
            dynamicAccent = dynamicAccent,
            themePresets = catalog.map { it.name },
            themePresetCatalog = catalog,
            deletableThemePresets = importedThemes.mapTo(mutableSetOf()) { it.name },
            selectedThemePreset = themePreset?.name,
            hapticsEnabled = hapticsEnabled,
            backgroundTransfers = backgroundTransfers,
            discoveryMode = currentDiscoveryMode.name,
            lastVisibleMode = lastVisibleMode.name,
            autoDownloadVoice = autoDownloadVoice,
            autoDownloadImage = autoDownloadImage,
            autoDownloadVideo = autoDownloadVideo,
            autoDownloadFile = autoDownloadFile,
            ignoringBatteryOptimizations = batteryExempt,
            prioritiseVoiceQuality = prioritiseVoiceQuality,
            smallerVideoForMany = smallerVideoForMany,
            callsRelayOnly = callsRelayOnly,
            relayAvailable = relayAvailable,
            performanceMode = pinnedPerformanceMode,
            detectedPerformanceMode = engine.detectedPerformance.mode,
            trustedPeerCount = trustedPeers.size,
            saveLocationLabel = "App storage / FlashReceived",
            appVersion = engine.appVersionName,
            protocolVersion = "FLASH_XFER/${FlashProtocol.VERSION}",
            dynamicAccentBlockedBy = themePreset?.name,
            notifyMessages = FlashNotificationSetting.MESSAGES !in notificationsOff,
            notifyMessageText = FlashNotificationSetting.MESSAGE_TEXT !in notificationsOff,
            notifyCalls = FlashNotificationSetting.CALLS !in notificationsOff,
            notifyTransfers = FlashNotificationSetting.TRANSFERS !in notificationsOff,
            notifyPairing = FlashNotificationSetting.PAIRING !in notificationsOff,
            notificationsBlocked = !notificationsAllowed,
            deviceIdShort = engine.localDeviceId.take(8).ifBlank { "00000000" },
            receivedFilesBytes = receivedStorage.totalBytes,
            storageUsageLoading = receivedStorage.isLoading,
            storageUsageError = receivedStorage.hasError,
            clearingReceivedFiles = receivedStorage.isClearing,
            swarmHelpShare = swarmHelpShare,
            swarmKeepFinishedFiles = swarmKeepFinishedFiles,
            swarmEnabled = swarmEnabled,
            launchAnimation = launchAnimation,
            chromeGlass = settingsChromeGlass,
            motionPreference = FlashMotionPreference.fromToken(motionOverrideToken),
            chatTextScale = chatTextScale,
            doubleTapReact = doubleTapReact,
            quickReactions = quickReactions,
            sendByEnter = sendByEnter,
            systemReduceMotion = settingsSystemReduceMotion,
            isEnterpriseEnrolled = isEnterpriseEnrolled,
            enterpriseHubUrl = enterpriseCreds?.hubUrl,
            enterpriseDepartment = enterpriseDepartment,
            enterpriseRole = enterpriseCreds?.role,
            enterpriseRootFingerprint = enterpriseCreds?.rootFingerprint,
            hubStatus = hubStatus,
            hubContentViaHub = hubContentViaHub,
            announcementNotifications = announcementNotifications,
            hubSealing = if (hubObject?.sealingKeys == null) null else com.transfer.flash.ui.settings.FlashHubSealingUi(
                keyState = hubSealingKeyState,
                unverified = hubDropped.unverified,
                readableOff = hubDropped.readableOff,
                stale = hubDropped.stale,
                securityCode = hubSecurityCode,
            ),
            hubRelinkableGroups = hubRelinkable,
            orgTrustState = orgTrustState,
            radioGatewayEnabled = radioUiState.enabled,
        )
        val onSettingsChange: (FlashSettingsModel) -> Unit = { updated ->
            persistScope.launch {
                persistSettingsChange(
                    previous = settings,
                    updated = updated,
                    store = store,
                    settingsContext = settingsContext,
                )
            }
        }
        // F6: one import path for the paste dialog and the SAF picker.
        fun saveThemeDocument(text: String, create: Boolean) {
            persistScope.launch {
                var feedback: String? = null
                store.setThemePresetImported({ raw, selected ->
                    val current = FlashThemeLibrary.decodeImported(raw)
                    val result = if (create) FlashColourTheme.insert(text, current) else FlashThemeLibrary.import(text, current)
                    feedback = FlashThemeLibrary.importMessage(result)
                    when (result) {
                        is FlashThemeLibrary.ImportResult.Saved ->
                            FlashThemeLibrary.encodeImported(result.imported) to FlashThemePresetCodec.encode(result.preset)
                        is FlashThemeLibrary.ImportResult.SelectBuiltIn -> raw to FlashThemePresetCodec.encode(result.preset)
                        else -> raw to selected
                    }
                })
                feedback?.let { Toast.makeText(toastContext, it, Toast.LENGTH_SHORT).show() }
            }
        }
        val importThemePresetText: (String) -> Unit = { saveThemeDocument(it, false) }
        val themeFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                persistScope.launch {
                    val text = withContext(Dispatchers.IO) { readThemeDocument(toastContext, uri) }
                    if (text == null) {
                        Toast.makeText(
                            toastContext,
                            "That file is too large or unreadable",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        importThemePresetText(text)
                    }
                }
            }
        }
        FlashSettingsScreen(
            model = settings,
            onThemeModeSelected = { mode ->
                onSettingsChange(settings.copy(themeMode = mode))
            },
            onDynamicAccentChanged = {
                onSettingsChange(settings.copy(dynamicAccent = it))
            },
            onHapticsChanged = {
                onSettingsChange(settings.copy(hapticsEnabled = it))
            },
            onLaunchAnimationChanged = {
                onSettingsChange(settings.copy(launchAnimation = it))
            },
            onChromeGlassChanged = {
                onSettingsChange(settings.copy(chromeGlass = it))
            },
            onPowerEffectsChanged = { onSettingsChange(settings.copy(powerSaverEffects = it)) },
            onChatDensityChanged = { onSettingsChange(settings.copy(chatListDensity = it)) },
            onSendByEnterChanged = { onSettingsChange(settings.copy(sendByEnter = it)) },
            onQuickReactionsChanged = { onSettingsChange(settings.copy(quickReactions = it)) },
            onDoubleTapReactChanged = { onSettingsChange(settings.copy(doubleTapReact = it)) },
            onChatTextScaleChanged = { onSettingsChange(settings.copy(chatTextScale = it)) },
            onMotionPreferenceSelected = {
                onSettingsChange(settings.copy(motionPreference = it))
            },
            onBackgroundTransfersChanged = {
                // Bug 6: opting into background mesh = ask the system (AOSP Doze/
                // App Standby) to leave Flash alone. User-initiated by design.
                if (it) onEnableBackgroundTransfers()
                onSettingsChange(settings.copy(backgroundTransfers = it))
            },
            onAutoDownloadVoiceChanged = {
                onSettingsChange(settings.copy(autoDownloadVoice = it))
            },
            onAutoDownloadImageChanged = {
                onSettingsChange(settings.copy(autoDownloadImage = it))
            },
            onAutoDownloadVideoChanged = {
                onSettingsChange(settings.copy(autoDownloadVideo = it))
            },
            onAutoDownloadFileChanged = {
                onSettingsChange(settings.copy(autoDownloadFile = it))
            },
            onPrioritiseVoiceQualityChanged = {
                onSettingsChange(settings.copy(prioritiseVoiceQuality = it))
            },
            onSmallerVideoForManyChanged = {
                onSettingsChange(settings.copy(smallerVideoForMany = it))
            },
            onCallsRelayOnlyChanged = {
                // Applies to the NEXT call: a live connection latches its candidate pool (JSEP). Persisted
                // only while a relay exists, so a stored "on" can never outlive the relay it depended on.
                onSettingsChange(settings.copy(callsRelayOnly = it))
            },
            onSelectThemePreset = { name ->
                val selectedPreset = FlashThemeLibrary.resolve(name, importedThemes)
                persistScope.launch {
                    store.setThemePreset(FlashThemePresetCodec.encodeSelection(selectedPreset))
                }
            },
            onImportThemePreset = importThemePresetText,
            onCreateThemePreset = { saveThemeDocument(it, true) },
            onDeleteThemePreset = { name ->
                persistScope.launch {
                    store.setThemePresetImported { raw, selected ->
                        val remaining = FlashThemeLibrary.delete(name, FlashThemeLibrary.decodeImported(raw))
                        val active = FlashThemePresetCodec.decodeSelection(selected)?.name == name
                        FlashThemeLibrary.encodeImported(remaining) to if (active) "" else selected
                    }
                }
            },
            onPickThemeFile = {
                themeFilePicker.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            onExportThemePreset = {
                val presetToExport = themePreset
                if (presetToExport == null) {
                    Toast.makeText(toastContext, "Choose a preset to export first", Toast.LENGTH_SHORT).show()
                } else {
                    persistScope.launch {
                        val text = FlashThemePresetCodec.encode(presetToExport)
                        val shareUri = withContext(Dispatchers.IO) {
                            runCatching {
                                val dir = File(toastContext.cacheDir, "theme-export").apply { mkdirs() }
                                dir.listFiles()?.forEach { it.delete() }
                                val safeName = presetToExport.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                                val out = File(dir, "flash-theme-$safeName.flashtheme")
                                out.writeText(text)
                                androidx.core.content.FileProvider.getUriForFile(
                                    toastContext,
                                    "${toastContext.packageName}.fileprovider",
                                    out,
                                )
                            }.getOrNull()
                        }
                        if (shareUri == null) {
                            Toast.makeText(toastContext, "Can't export this theme", Toast.LENGTH_SHORT).show()
                        } else {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_STREAM, shareUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                toastContext.startActivity(
                                    Intent.createChooser(send, "Share Flash theme")
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.onFailure {
                                Toast.makeText(toastContext, "No app to share with", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
            themePresetNotice = themePresetNotice,
            onPerformanceModeSelected = {
                onSettingsChange(settings.copy(performanceMode = it))
            },
            onDiscoveryModeChanged = { mode ->
                onSettingsChange(settings.copy(discoveryMode = mode))
            },
            onEditDisplayName = { showRenameDialog = true },
            onOpenEncryption = { showEncryptionSheet = true },
            onOpenTrustedPeers = { nav.selectTab(FlashDestination.NearbyDevices) },
            // ADR-356: Android writes received files into the app-owned FlashReceived directory.
            onPickSaveLocation = null,
            // ERROR-031 / D7: same system prompt the Background-transfers toggle fires,
            // reachable on its own so a user who already flipped that toggle (or who
            // revoked the exemption later) can still get to it.
            onOpenBatterySettings = onEnableBackgroundTransfers,
            onRefreshStorageUsage = onRefreshStorageUsage,
            onClearReceivedFiles = onClearReceivedFiles,
            onRestartApp = onRestartApp,
            onExportLogs = onExportLogs,
            onSwarmHelpShareChanged = {
                onSettingsChange(settings.copy(swarmHelpShare = it))
            },
            onSwarmKeepFinishedFilesChanged = {
                onSettingsChange(settings.copy(swarmKeepFinishedFiles = it))
            },
            onSwarmEnabledChanged = {
                onSettingsChange(settings.copy(swarmEnabled = it))
            },
            onEnrollDevice = onEnrollDeviceAction,
            orgJoin = orgSettings,
            onOrgCardAction = orgController?.let { controller ->
                {
                    controller.cardAction { text -> Toast.makeText(toastContext, text, Toast.LENGTH_SHORT).show() }
                }
            },
            onFindOrganisation = orgController?.let { controller -> { controller.openList(fromChooser = false) } },
            orgLogoFiles = orgController?.logoFiles,
            masterOverride = if (orgDebuggable) masterOverride.first else null,
            onEditMasterOverride = if (orgDebuggable) ({ showMasterOverride = true }) else null,
            onDisconnectEnterprise = {
                scope.launch {
                    // CLI-09: tells the hub (or remembers to), clears everything in one atomic write, keeps the group links for a later re-enrolment.
                    val result = engine.enterpriseHub?.unenrol()
                    withContext(Dispatchers.Main) {
                        val text = if (result == null) {
                            "Flash is still starting. Try again in a moment."
                        } else {
                            com.transfer.flash.ui.settings.FlashHubStatusMath.unenrolText(result)
                        }
                        Toast.makeText(toastContext, text, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onLoadApprovals = {
                (engine.enterpriseHub?.pendingApprovals() as? com.transfer.flash.core.common.result.FlashResult.Success)?.value
            },
            onApprove = { approval ->
                engine.enterpriseHub?.approve(approval) is com.transfer.flash.core.common.result.FlashResult.Success
            },
            onRetryHub = { engine.enterpriseHub?.retryNow() },
            onDismissHubRevoked = { engine.enterpriseHub?.dismissRevokedNotice() },
            onSetHubContentViaHub = { engine.setHubContentViaHub(it) },
            onAnnouncementNotificationsChanged = { engine.setAnnouncementNotifications(it) },
            onRestoreHubGroups = {
                scope.launch {
                    val restored = engine.enterpriseHub?.relinkPreviousGroups() ?: 0
                    withContext(Dispatchers.Main) {
                        Toast.makeText(toastContext, if (restored == 1) "Restored 1 group" else "Restored $restored groups", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onForgetHubGroups = { scope.launch { engine.enterpriseHub?.forgetPreviousGroups() } },
            isEnrollingDevice = isEnrollingDevice,
            enrollDeviceError = enrollDeviceError,
            radioGatewayController = radioGatewayController,
            appIcons = appIcons,
            selectedAppIconId = selectedAppIconId,
            onSelectAppIcon = onSelectAppIcon,
            navigation = settingsNav,
            onNotificationSettingChanged = { setting, on -> FlashNotificationPrefs.set(settingsContext, setting, on) },
            onOpenNotificationSettings = onOpenNotificationSettings,
            // Android 12 brought the wallpaper palette; before that the switch would change nothing.
            showWallpaperColours = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            modifier = Modifier.fillMaxSize(),
            listState = settingsScroll,
            bottomInset = tabBottomInset,
        )
    }

    // UI-058: the Hub tab (H7/H8/H9). Everything it reads and writes goes through the repository.
    val hubHostContext = LocalContext.current
    val hubPrefs = remember { HubUiPrefs(hubHostContext) }
    // Unsent announcement drafts belong to the organisation: forget them once enrolment is known to have ended (never on the cold-start default).
    LaunchedEffect(ready, isEnterpriseEnrolled) {
        if (ready && !isEnterpriseEnrolled) hubPrefs.clearDrafts()
    }
    val hubCall: (String, String) -> Unit = { id, name ->
        launchOrQueueOutgoingCall(PendingOutgoingCall.Direct(peerId = id, peerName = name, video = false))
    }
    // Bumped when the Hub tab is tapped while it is already showing; the Hub scrolls to the top (or jumps to News).
    var hubReselectTick by remember { mutableStateOf(0) }
    val hubScreenContent: @Composable () -> Unit = {
        val hubStatus by remember(ready) {
            engine.enterpriseHub?.status ?: MutableStateFlow<com.transfer.flash.core.enterprise.HubStatus?>(null)
        }.collectAsStateWithLifecycle(initialValue = null)
        val hubRoute by pendingHubRoute.collectAsStateWithLifecycle()
        val hubHost = remember(chatRepository, hubStatus?.hubHost, hubRoute) {
            com.transfer.flash.ui.hub.FlashHubHost(
                onOpenConversation = { id ->
                    selectedChatConversationId = id
                    chatRepository.openConversation(id)
                    nav.navigate(FlashDestination.Conversation, conversationId = id)
                },
                onOpenGroup = { groupId ->
                    selectedChatConversationId = groupId
                    chatRepository.openConversation(groupId)
                    nav.navigate(FlashDestination.Conversation, conversationId = groupId)
                },
                onOpenLink = { url ->
                    runCatching {
                        hubHostContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                onSignOut = {
                    scope.launch {
                        val result = engine.enterpriseHub?.unenrol()
                        withContext(Dispatchers.Main) {
                            val text = if (result == null) "Flash is still starting. Try again in a moment."
                            else com.transfer.flash.ui.settings.FlashHubStatusMath.unenrolText(result)
                            Toast.makeText(toastContext, text, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onCall = hubCall.takeIf { engine.calls != null },
                onPairColleague = { id ->
                    scope.launch {
                        val result = chatRepository.pairColleagueFromDirectory(id)
                        withContext(Dispatchers.Main) {
                            val text = when (result) {
                                is com.transfer.flash.core.common.result.FlashResult.Success -> "Paired."
                                is com.transfer.flash.core.common.result.FlashResult.Failure ->
                                    (result.error as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message ?: "Pairing failed."
                            }
                            Toast.makeText(toastContext, text, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                orgHost = hubStatus?.hubHost?.takeIf { it.isNotBlank() },
                onManageGroupRequests = { showBrowseOrgGroups = true },
                pendingRoute = hubRoute,
                onRouteConsumed = { pendingHubRoute.value = null },
                prefs = hubPrefs,
                drafts = hubPrefs,
            )
        }
        com.transfer.flash.ui.hub.FlashHubRoute(
            repository = chatRepository,
            link = hubStatus?.state ?: com.transfer.flash.core.enterprise.HubLinkState.NOT_ENROLLED,
            host = hubHost,
            modifier = Modifier.fillMaxSize(),
            reselectSignal = hubReselectTick,
            bottomInset = tabBottomInset,
        )
    }
    // UI-024 upgrade: a structured hit opens the conversation AT that message. Search is closed
    // first so the back gesture from the chat returns to the chat list, not to a stale overlay.
    val openSearchHit: (String, String) -> Unit = { conversationId, messageId ->
        val q = searchQuery.trim()
        if (q.isNotEmpty()) scope.launch { chatRepository.recordRecentSearch(q) }
        selectedChatConversationId = conversationId
        chatRepository.openConversation(conversationId)
        chatRepository.clearListSelection()
        isSearching = false
        searchQuery = ""
        nav.navigate(
            FlashDestination.Conversation,
            conversationId = conversationId,
            targetMessageId = messageId,
        )
    }
    val chatListScreenContent: @Composable () -> Unit = {
        // Only reconcile after Room has delivered the full list, including the archive.
        LaunchedEffect(chatRepository, store) {
            val original = store.chatWallpapers.first()
            if (original.isNotEmpty()) {
                val loaded = chatRepository.chatListState.first { it.hasLoaded }
                val ids = (loaded.items + loaded.archivedItems).mapTo(hashSetOf()) { it.id }
                val kept = FlashChatWallpaperCodec.retainOnly(original, ids)
                if (kept != original) store.updateChatWallpapers { if (it == original) kept else it }
            }
        }
        val chatListState by chatRepository.chatListState.collectAsStateWithLifecycle()
        val recentSearches by remember(chatRepository) {
            chatRepository.observeRecentSearches(8)
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        val hubPendingJoins by chatRepository.pendingEnterpriseJoins.collectAsStateWithLifecycle()
        val domainTransfers by pacedTransfers.collectAsStateWithLifecycle(initialValue = emptyList())
        // Task 7c: the user's chat folders, decoded by the shared codec. Collected here in the chat-list
        // scope rather than the root shell, so the root keeps its narrow collector set.
        // TGFIX-CHAT (ERROR-1087): null until DataStore has emitted, so "not loaded" is never mistaken
        // for "no folders" — the screen used to clear (and wipe) the saved selection on that frame.
        val chatFoldersText by store.chatFolders.collectAsStateWithLifecycle(initialValue = null)
        val chatFolders = remember(chatFoldersText) { FlashChatFolderCodec.decode(chatFoldersText.orEmpty()) }
        // The screen owns the selection while it is composed; the host keeps the last one so a
        // recreated list reopens on the same tab instead of jumping back to All.
        var selectedChatFolderId by rememberSaveable { mutableStateOf<String?>(null) }
        // F7: folder edits are written one at a time, in the order the user made them.
        val folderWriteMutex = remember { kotlinx.coroutines.sync.Mutex() }
        FlashChatListScreen(
            state = chatListState,
            chatDensity = FlashChatDensity.resolve(storedChatDensity, false, windowWidthDp, FlashTheme.ultraLowUi),
            activeConversationId = if (twoPane) (nav.current.conversationId ?: selectedChatConversationId) else null,
            onConversationClick = { id ->
                selectedChatConversationId = id
                chatRepository.openConversation(id)
                chatRepository.clearListSelection()
                nav.navigate(FlashDestination.Conversation, conversationId = id)
            },
            onSearchClick = { isSearching = true },
            // #24: the first-run empty-state CTA and the top-bar LAN glyph both jump to the
            // Nearby tab (the P2P next action) instead of being inert.
            onFindDevicesClick = { nav.selectTab(FlashDestination.NearbyDevices) },
            onLanClick = { nav.selectTab(FlashDestination.NearbyDevices) },
            onNewChatClick = { nav.selectTab(FlashDestination.NearbyDevices) },
            isSearching = isSearching,
            searchQuery = searchQuery,
            onSearchQueryChanged = { searchQuery = it },
            onCloseSearch = {
                isSearching = false
                searchQuery = ""
                // A scope chosen for one search ("Files") must not hide the chat rows of the next one.
                searchScope = FlashSearchScope.All
            },
            messageBodyMatches = messageBodyMatches,
            colleagueMatchIds = colleagueMatchIds,
            searchResults = searchResults,
            searchScope = searchScope,
            onSearchScopeChanged = { searchScope = it },
            onSearchMessageClick = openSearchHit,
            onSearchFileClick = openSearchHit,
            onSearchSubmit = {
                val q = searchQuery.trim()
                if (q.isNotEmpty()) scope.launch { chatRepository.recordRecentSearch(q) }
            },
            recentSearches = recentSearches,
            onRecentSearchClick = { recent ->
                isSearching = true
                searchQuery = recent
                scope.launch { chatRepository.recordRecentSearch(recent) }
            },
            onClearRecentSearches = { scope.launch { chatRepository.clearRecentSearches() } },
            onConversationLongClick = chatRepository::enterListSelectionMode,
            onToggleSelection = chatRepository::toggleListSelection,
            onArchiveConversation = chatRepository::archiveConversation,
            onUnarchiveConversation = chatRepository::unarchiveConversation,
            onCloseSelection = chatRepository::clearListSelection,
            onPinSelected = {
                val selectedItems = (chatListState.items + chatListState.archivedItems)
                    .filter { it.id in chatListState.selectedIds }
                val nextPinned = selectedItems.isEmpty() || !selectedItems.all { it.isPinned }
                chatRepository.setConversationsPinned(chatListState.selectedIds, nextPinned)
            },
            onMuteSelected = {
                val selectedItems = (chatListState.items + chatListState.archivedItems)
                    .filter { it.id in chatListState.selectedIds }
                val nextMuted = selectedItems.isEmpty() || !selectedItems.all { it.isMuted }
                chatRepository.setConversationsMuted(chatListState.selectedIds, nextMuted)
            },
            onMarkSelectedRead = {
                chatRepository.markConversationsRead(chatListState.selectedIds)
            },
            onArchiveSelected = {
                chatRepository.archiveConversations(chatListState.selectedIds)
            },
            onUnarchiveSelected = {
                chatRepository.unarchiveConversations(chatListState.selectedIds)
            },
            onDeleteConversation = { id ->
                chatRepository.deleteConversations(setOf(id))
                persistScope.launch {
                    store.updateChatWallpapers { FlashChatWallpaperCodec.without(it, setOf(id)) }
                }
                if (id == nav.current.conversationId || id == selectedChatConversationId) closeActiveConversation()
            },
            onDeleteSelected = {
                val deletedIds = chatListState.selectedIds
                chatRepository.deleteConversations(deletedIds)
                persistScope.launch {
                    store.updateChatWallpapers { raw ->
                        FlashChatWallpaperCodec.without(raw, deletedIds)
                    }
                }
                if (nav.current.conversationId in deletedIds || selectedChatConversationId in deletedIds) {
                    closeActiveConversation()
                }
            },
            // ERROR-034: the tab's real boot state, replacing the fabricated-content
            // fallback. Skeleton while the transport stack comes up, error state (with a
            // working retry — AppEngine.start() is idempotent and re-armable after a
            // failure) if it never did. `isErrorEnvironmental` stays false: a boot
            // failure is ours, not the network's.
            //
            // Both terms are needed. `ready` covers the pre-boot window, in which the
            // repository is EmptyFlashChatRepository and has no rows to give. `hasLoaded`
            // covers the window *after* it: `ready` flips when the stack finishes
            // booting, which is earlier than the real repository's first Room emission,
            // so gating on `ready` alone showed the first-run "No conversations yet"
            // panel to a device that has conversations, then crossfaded to real rows.
            isLoading = (!ready || !chatListState.hasLoaded) && chatStartError == null,
            errorMessage = chatStartError?.let { error ->
                error.message?.takeIf { it.isNotBlank() }
                    ?: error::class.simpleName
                    ?: "Unknown startup failure"
            },
            onRetryLoad = { engine.start() },
            onNewGroupClick = { showCreateGroup = true },
            onJoinWithLinkClick = {
                activeJoinLink = null
                pendingJoinGroupId = null
                pendingJoinStatusSentence = null
                joinGroupError = null
                showJoinGroupDialog = true
            },
            // UI-058: enrolled devices browse department groups from the Hub tab and open Transfers
            // from this bar; unenrolled devices keep the bar they always had.
            onBrowseOrgGroupsClick = null,
            onTransfersClick = if (nav.hubEnrolled) { { nav.openTransfers() } } else null,
            transfersActiveCount = if (nav.hubEnrolled) {
                domainTransfers.count { com.transfer.flash.ui.chat.FlashChatListTopBarMath.countsAsActive(it.state) }
            } else 0,
            pendingApprovals = hubPendingJoins.entries.map { it.key to it.value },
            orgRequest = orgWaitingCard,
            onOpenOrgRequest = if (orgWaitingCard != null) ({
                settingsNav.open(FlashSettingsPage.HUB)
                nav.selectTab(FlashDestination.Settings)
            }) else null,
            // Task 7c: folders are stored through the shared codec; the screen applies a change
            // immediately and this write makes it survive a restart.
            folders = chatFolders,
            foldersLoaded = chatFoldersText != null,
            selectedFolderId = selectedChatFolderId,
            onSelectFolder = { folderId -> selectedChatFolderId = folderId },
            onFoldersChanged = { next ->
                // F7: one write at a time, in tap order. Each edit used to launch its own coroutine,
                // so completion order (not intent order) decided what was persisted.
                val encoded = FlashChatFolderCodec.encodeOrNull(next)
                if (encoded == null) {
                    Toast.makeText(
                        toastContext,
                        "Too many chats in folders to save",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    scope.launch {
                        folderWriteMutex.withLock { store.setChatFolders(encoded) }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            listState = chatListScroll,
            bottomInset = tabBottomInset,
        )
    }

    val callStateFlow = engine.calls?.activeCall ?: remember { MutableStateFlow(null) }
    val backPreviewEntry = if (canPredictiveBack) {
        nav.entries.getOrNull(nav.entries.lastIndex - 1)
    } else {
        null
    }

    val transferDetailPaneContent: @Composable (FlashTransferItemUi, Modifier) -> Unit = { item, paneModifier ->
        FlashTransferDetailPane(
            item = item,
            onClose = { selectedTransferId = null },
            modifier = paneModifier,
            onPauseResume = {
                engine.transfers?.let { repo ->
                    val id = FlashTransferId(item.id)
                    scope.launch {
                        if (item.state == FlashTransferState.Paused) repo.resumeTransfer(id)
                        else repo.pauseTransfer(id)
                    }
                }
            },
            onCancel = {
                engine.transfers?.let { repo ->
                    scope.launch { repo.cancelTransfer(FlashTransferId(item.id)) }
                }
            },
            onRetry = {
                engine.transfers?.let { repo ->
                    scope.launch { repo.resumeTransfer(FlashTransferId(item.id)) }
                }
            },
            onOpen = {
                if (!twoPane) selectedTransferId = null
                openAttachment(toastContext, item.localPath, guessMimeType(item.fileName))
            },
            onReveal = {
                if (!twoPane) selectedTransferId = null
                shareTransferredFile(toastContext, item)
            },
        )
    }

    val nearbyDetailPaneContent: @Composable (NearbyPeerUi, List<FlashDiscoveredEndpoint>, Modifier) -> Unit =
        { peer, currentEndpoints, paneModifier ->
            FlashNearbyDetailPane(
                peer = peer,
                onClose = { selectedNearbyPeerId = null },
                modifier = paneModifier,
                onPair = {
                    if (!twoPane) selectedNearbyPeerId = null
                    val endpoint = currentEndpoints.firstOrNull { it.deviceId.value == peer.id }
                    lastPairingPeer = peer.id to peer.name
                    scope.launch {
                        val net = engine.network
                        if (endpoint != null && net != null) {
                            net.connectManual(endpoint.hostAddress, endpoint.port)
                        }
                        engine.pairing?.beginPair(peer.id, peer.name)
                    }
                },
                onChat = {
                    if (!twoPane) selectedNearbyPeerId = null
                    openPeerChat(peer)
                },
                onVoiceCall = {
                    if (!twoPane) selectedNearbyPeerId = null
                    launchOrQueueOutgoingCall(
                        PendingOutgoingCall.Direct(peer.id, peer.name, video = false),
                    )
                },
                onVideoCall = {
                    if (!twoPane) selectedNearbyPeerId = null
                    launchOrQueueOutgoingCall(
                        PendingOutgoingCall.Direct(peer.id, peer.name, video = true),
                    )
                },
                onSendFile = {
                    if (!twoPane) selectedNearbyPeerId = null
                    pendingNearbySendPeerId = peer.id
                    pendingNearbySendPeerName = peer.name
                    nearbyFilePickerLauncher.launch(arrayOf("*/*"))
                },
            )
        }

    NotificationPermissionBannerHost(
        modifier = Modifier
            .fillMaxSize()
            .background(FlashTheme.colors.backgroundApp),
        splashSettled = splashSettled,
        destination = nav.current.destination,
        hasNotificationPermissionFlow = hasNotificationPermission,
        notificationPromptedBeforeFlow = notificationPromptedBefore,
        notificationBannerDismissedFlow = notificationBannerDismissed,
        shouldShowNotificationRationaleFlow = shouldShowNotificationRationale,
        pendingShareFlow = pendingShare,
        callStateFlow = callStateFlow,
        onRequestPermission = onRequestNotificationPermission,
        onOpenSettings = onOpenNotificationSettings,
        onDismiss = onDismissNotificationBanner,
    ) {
        if (useNavRail) {
            Row(Modifier.fillMaxSize()) {
                ShellNavigationRailHost(
                    engine = engine,
                    chatRepository = chatRepository,
                    pacedTransfers = pacedTransfers,
                    selectedTab = nav.shellTab,
                    onTabSelected = { destination ->
                        if (destination == FlashDestination.ChatList) {
                            if (twoPane && nav.conversationOpenedFromHub && selectedChatConversationId != null) {
                                chatRepository.openConversation(selectedChatConversationId!!)
                                // Replace the stack: a push from the Hub tab would keep the Hub as the list pane.
                                nav.selectChatsTab(selectedChatConversationId)
                            } else if (nav.current.destination == FlashDestination.Conversation) {
                                chatRepository.closeConversation()
                                selectedChatConversationId = null
                                nav.selectTab(FlashDestination.ChatList)
                            } else {
                                if (!twoPane) selectedChatConversationId = null
                                nav.selectTab(FlashDestination.ChatList)
                            }
                        } else {
                            selectedChatConversationId = null
                            nav.selectTab(destination)
                        }
                    },
                    onProfileClick = {
                        selectedChatConversationId = null
                        settingsNav.open(null)
                        nav.selectTab(FlashDestination.Settings)
                    },
                )
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (twoPane) {
                        val availableWidthDp = (windowWidthDp - 68f).coerceAtLeast(0f)
                        when (nav.current.destination) {
                            FlashDestination.ChatList, FlashDestination.Conversation -> {
                                FlashAdaptiveTwoPane(
                                    // H-16: a chat opened from the Hub keeps the Hub beside it instead of swapping in the chat list.
                                    listPane = if (nav.conversationOpenedFromHub) hubScreenContent else chatListScreenContent,
                                    detailPane = {
                                        val activeConvId = nav.current.conversationId ?: selectedChatConversationId
                                        if (activeConvId != null) {
                                            conversationScreenContent()
                                        } else {
                                            FlashPlaceholderDetailPane(
                                                onFindDevices = { nav.selectTab(FlashDestination.NearbyDevices) },
                                                destination = FlashDestination.ChatList,
                                            )
                                        }
                                    },
                                    windowWidthDp = availableWidthDp,
                                    allowTwoPane = twoPane,
                                )
                            }
                            FlashDestination.Transfers -> {
                                FlashAdaptiveTwoPane(
                                    listPane = transfersScreenContent,
                                    detailPane = {
                                        TransfersDetailPaneHost(
                                            selectedTransferId = selectedTransferId,
                                            pacedTransfers = pacedTransfers,
                                            transfersSource = transfersSource,
                                            transfersReady = transfersReady,
                                            chatStartErrorFlow = engine.startError,
                                            onFindDevices = { nav.selectTab(FlashDestination.NearbyDevices) },
                                            transferDetailPaneContent = transferDetailPaneContent,
                                        )
                                    },
                                    windowWidthDp = availableWidthDp,
                                    allowTwoPane = twoPane,
                                )
                            }
                            FlashDestination.NearbyDevices -> {
                                FlashAdaptiveTwoPane(
                                    listPane = nearbyScreenContent,
                                    detailPane = {
                                        NearbyDetailPaneHost(
                                            selectedNearbyPeerId = selectedNearbyPeerId,
                                            engine = engine,
                                            ready = ready,
                                            localLanAddresses = localLanAddresses,
                                            onFindDevices = { nav.selectTab(FlashDestination.NearbyDevices) },
                                            nearbyDetailPaneContent = nearbyDetailPaneContent,
                                        )
                                    },
                                    windowWidthDp = availableWidthDp,
                                    allowTwoPane = twoPane,
                                )
                            }
                            // Expanded Settings uses full width rather than squeezing beside "Select a chat".
                            FlashDestination.Settings -> settingsScreenContent()
                            // UI-058: shell-only Hub (H3) uses the full width; list + detail panes arrive with H7.
                            FlashDestination.Hub -> hubScreenContent()
                        }
                    } else {
                        // Medium (600..839dp) - rail on left, single pane in content area
                        Box(Modifier.fillMaxSize()) {
                            FlashAnimatedScreen(
                                targetState = nav.current,
                                hubEnrolled = nav.hubEnrolled,
                                backPreviewState = backPreviewEntry,
                                predictiveBackProgress = predictiveBackProgress,
                            ) { entry ->
                                when (entry.destination) {
                                    FlashDestination.Conversation -> conversationScreenForEntry(entry)
                                    FlashDestination.Transfers -> transfersScreenContent()
                                    FlashDestination.Hub -> hubScreenContent()
                                    FlashDestination.NearbyDevices -> nearbyScreenContent()
                                    FlashDestination.Settings -> settingsScreenContent()
                                    FlashDestination.ChatList -> chatListScreenContent()
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Compact (< 600dp) - standard phone single-pane layout
            Box(Modifier.fillMaxSize()) {
                FlashAnimatedScreen(
                    targetState = nav.current,
                    hubEnrolled = nav.hubEnrolled,
                    backPreviewState = backPreviewEntry,
                    predictiveBackProgress = predictiveBackProgress,
                ) { entry ->
                    when (entry.destination) {
                        FlashDestination.Conversation -> conversationScreenForEntry(entry)
                        FlashDestination.Transfers -> transfersScreenContent()
                        FlashDestination.Hub -> hubScreenContent()
                        FlashDestination.NearbyDevices -> nearbyScreenContent()
                        FlashDestination.Settings -> settingsScreenContent()
                        FlashDestination.ChatList -> chatListScreenContent()
                    }
                }
            }
        }

        if (!twoPane && nav.current.destination == FlashDestination.Transfers && selectedTransferId != null) {
            TransfersDetailSheetHost(
                selectedTransferId = selectedTransferId!!,
                pacedTransfers = pacedTransfers,
                transfersSource = transfersSource,
                transfersReady = transfersReady,
                chatStartErrorFlow = engine.startError,
                onDismiss = { selectedTransferId = null },
                transferDetailPaneContent = transferDetailPaneContent,
            )
        }

        if (!twoPane && nav.current.destination == FlashDestination.NearbyDevices && selectedNearbyPeerId != null) {
            NearbyDetailSheetHost(
                selectedNearbyPeerId = selectedNearbyPeerId!!,
                engine = engine,
                ready = ready,
                localLanAddresses = localLanAddresses,
                onDismiss = { selectedNearbyPeerId = null },
                nearbyDetailPaneContent = nearbyDetailPaneContent,
            )
        }

        // Group Phase 1A: trusted-only creation. On success the new group opens like any
        // other conversation; a failure is surfaced as a toast rather than silently dropped.
        if (showCreateGroup) {
            CreateGroupSheetHost(
                engine = engine,
                chatRepository = chatRepository,
                isEnterpriseEnrolled = isEnterpriseEnrolled,
                toastContext = toastContext,
                onDismiss = { showCreateGroup = false },
                onFindDevicesClick = {
                    showCreateGroup = false
                    nav.selectTab(FlashDestination.NearbyDevices)
                },
                onOpenConversation = { groupId ->
                    selectedChatConversationId = groupId
                    chatRepository.openConversation(groupId)
                    nav.navigate(FlashDestination.Conversation, conversationId = groupId)
                    showCreateGroup = false
                },
            )
        }

        if (showBrowseOrgGroups) {
            BrowseOrgGroupsSheetHost(
                chatRepository = chatRepository,
                enterpriseDepartment = enterpriseDepartment,
                onDismiss = { showBrowseOrgGroups = false },
                onJoinedGroup = { groupId ->
                    showBrowseOrgGroups = false
                    selectedChatConversationId = groupId
                    chatRepository.openConversation(groupId)
                    nav.navigate(FlashDestination.Conversation, conversationId = groupId)
                },
            )
        }

        if (showJoinGroupDialog) {
            com.transfer.flash.ui.chat.FlashJoinGroupDialog(
                initialInviteUrl = activeJoinLink,
                pendingStatusSentence = pendingJoinStatusSentence,
                isJoining = isJoiningGroup,
                joinError = joinGroupError,
                resolveInviterName = { invite -> chatRepository.inviterDisplayName(invite.inviterDeviceId) },
                onCancelPendingJoin = pendingJoinGroupId?.let { gid ->
                    {
                        scope.launch {
                            when (val cancelResult = chatRepository.cancelPendingInvite(gid)) {
                                is com.transfer.flash.core.common.result.FlashResult.Success -> {
                                    pendingJoinGroupId = null
                                    pendingJoinStatusSentence = null
                                    showJoinGroupDialog = false
                                    activeJoinLink = null
                                    joinGroupError = null
                                    Toast.makeText(toastContext, "Join request cancelled", Toast.LENGTH_SHORT).show()
                                }
                                is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                                    val err = com.transfer.flash.ui.chat.joinGroupErrorMessage(cancelResult.error)
                                    joinGroupError = err
                                    Toast.makeText(toastContext, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                },
                onUseAnotherLink = if (pendingJoinGroupId != null) {
                    {
                        pendingJoinGroupId = null
                        pendingJoinStatusSentence = null
                        activeJoinLink = null
                        joinGroupError = null
                    }
                } else {
                    null
                },
                onDismiss = {
                    val pendingMsg = pendingJoinStatusSentence
                    showJoinGroupDialog = false
                    isJoiningGroup = false
                    joinGroupError = null
                    if (pendingJoinGroupId == null) {
                        activeJoinLink = null
                    } else if (!pendingMsg.isNullOrBlank()) {
                        Toast.makeText(toastContext, pendingMsg, Toast.LENGTH_LONG).show()
                    }
                },
                onJoin = { inviteUrl ->
                    isJoiningGroup = true
                    joinGroupError = null
                    scope.launch {
                        val result = chatRepository.acceptInvite(inviteUrl)
                        isJoiningGroup = false
                        when (result) {
                            is com.transfer.flash.core.common.result.FlashResult.Success -> {
                                val groupId = result.value
                                val status = chatRepository.inviteStatusSentence(groupId)
                                if (status == "Joined") {
                                    showJoinGroupDialog = false
                                    activeJoinLink = null
                                    pendingJoinGroupId = null
                                    pendingJoinStatusSentence = null
                                    joinGroupError = null
                                    chatRepository.openConversation(groupId)
                                    selectedChatConversationId = groupId
                                    nav.navigate(FlashDestination.Conversation, conversationId = groupId)
                                } else {
                                    pendingJoinGroupId = groupId
                                    pendingJoinStatusSentence = status ?: "Join request sent"
                                }
                            }
                            is com.transfer.flash.core.common.result.FlashResult.Failure -> {
                                val err = com.transfer.flash.ui.chat.joinGroupErrorMessage(result.error)
                                joinGroupError = err
                                Toast.makeText(toastContext, err, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
            )
        }

        if (!twoPane) {
            Box(Modifier.align(Alignment.BottomCenter)) {
                ShellBottomNavHost(
                    engine = engine,
                    chatRepository = chatRepository,
                    pacedTransfers = pacedTransfers,
                    nav = nav,
                    showBar = showBar,
                    reduceMotion = reduceMotion,
                    chatListScroll = chatListScroll,
                    transfersScroll = transfersScroll,
                    nearbyScroll = nearbyScroll,
                    settingsScroll = settingsScroll,
                    settingsNav = settingsNav,
                    onClearSelectedConversation = { selectedChatConversationId = null },
                    onReselectHub = { hubReselectTick++ },
                )
            }
        }

        if (showRenameDialog) {
            RenameDisplayNameDialogHost(
                engine = engine,
                store = store,
                persistScope = persistScope,
                settingsContext = settingsContext,
                onDismiss = { showRenameDialog = false },
            )
        }

        if (showEncryptionSheet) {
            EncryptionSheetHost(
                engine = engine,
                onDismiss = { showEncryptionSheet = false },
                onVerifySecurityCodes = {
                    showEncryptionSheet = false
                    nav.selectTab(FlashDestination.NearbyDevices)
                },
            )
        }

        ShareTargetAndManualConnectHost(
            engine = engine,
            chatRepository = chatRepository,
            nav = nav,
            pendingShare = pendingShare,
            pendingShareRecipient = pendingShareRecipient,
            isPairingForShare = isPairingForShare,
            showShareManualConnect = showShareManualConnect,
            toastContext = toastContext,
            scope = scope,
            onSetPairingForShare = { pairing -> isPairingForShare = pairing },
            onSetPendingShareRecipient = { recipient -> pendingShareRecipient = recipient },
            onSetLastPairingPeer = { peer -> lastPairingPeer = peer },
            onSetSelectedConversation = { id -> selectedChatConversationId = id },
            onShowManualConnect = { show -> showShareManualConnect = show },
            sendSharedPayloadToPeer = sendSharedPayloadToPeer,
            forwardPayloadToChats = forwardPayloadToChats,
        )

        // ERROR-1010: one shell-level card serves every tab, including Nearby. It reads the live
        // coordinator directly so a tab transition cannot hide or duplicate an active request.
        PairingConsentHost(
            engine = engine,
            lastPairingPeer = lastPairingPeer,
            lastPairingFailureMessage = lastPairingFailureMessage,
            isPairingForShare = isPairingForShare,
            pendingShare = pendingShare,
            scope = scope,
            onClearSharePairing = {
                isPairingForShare = false
                pendingShareRecipient = null
                pendingShare.value = null
            },
            onResetFailureMessage = { lastPairingFailureMessage = null },
            onSetLastPairingPeer = { peer -> lastPairingPeer = peer },
        )

        // UI-080: the first-run organisation chooser, the list and the join sheet, over the shell (under a call).
        if (orgController != null) {
            com.transfer.flash.ui.orgs.FlashOrgOnboardingLayer(
                controller = orgController,
                showChooser = com.transfer.flash.ui.orgs.FlashOrgJoinMath.shouldShowChooser(
                    masterConfigured = true,
                    chooserSeen = orgChooserSeen,
                    enrolled = isEnterpriseEnrolled,
                    hasPendingRequest = orgController.onboarding.flow.pending.collectAsStateWithLifecycle().value != null,
                    splashSettled = splashSettled,
                ),
                onChooserAnswered = { persistScope.launch { store.setOrgChooserSeen() } },
                onInvite = {
                    activeEnrollLink = ""
                    enrollDeviceError = null
                    showDeepLinkEnrollDialog = true
                },
                deviceName = engine.localFriendlyName,
                currentOrg = enterpriseCreds?.let { it.hubName.ifBlank { it.hubUrl } },
                onLeave = {
                    settingsNav.open(FlashSettingsPage.HUB)
                    nav.selectTab(FlashDestination.Settings)
                },
                onUseInvite = enrollWithLink,
            )
        }
        if (showMasterOverride) {
            com.transfer.flash.ui.orgs.FlashMasterOverrideDialog(
                currentUrl = masterOverride.first,
                currentKey = masterOverride.second,
                onSave = { url, key ->
                    DiscoveryEngineHolder.setMasterOverride(settingsContext, url, key)
                    masterOverride = url to key
                    showMasterOverride = false
                },
                onReset = {
                    DiscoveryEngineHolder.setMasterOverride(settingsContext, "", "")
                    masterOverride = "" to ""
                    showMasterOverride = false
                },
                onDismiss = { showMasterOverride = false },
            )
        }

        // C7 (calling): full-screen call overlay. Topmost sibling so it renders above
        // everything (nav bar, console, rename dialog). Driven by the engine's FlashCalling.
        ActiveCallOverlayHost(
            engine = engine,
            callStateFlow = callStateFlow,
            callCtx = callCtx,
            audioRouter = audioRouter,
            scope = scope,
            onRequestAudioAccept = {
                pendingCallAccept = true
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onRequestCameraAccept = {
                pendingCallAccept = true
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            },
            onRequestCameraUpgrade = {
                pendingCameraUpgrade = true
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            },
        )
    }
}

@Composable
private fun ShellBasicIntentEffectsHost(
    ready: Boolean,
    splashSettled: Boolean,
    isEnterpriseEnrolled: Boolean,
    nav: FlashNavigationState,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    pendingNotificationConversation: MutableStateFlow<String?>,
    pendingShare: MutableStateFlow<PendingSharePayload?>,
    pendingWidgetSendPicker: MutableStateFlow<Boolean>,
    onLaunchWidgetSendPicker: () -> Unit,
    pendingShortcutTab: MutableStateFlow<FlashDestination?>,
    pendingHubRoute: MutableStateFlow<String?>,
    onSelectConversation: (String) -> Unit,
) {
    val pendingConversation by pendingNotificationConversation.collectAsStateWithLifecycle()
    LaunchedEffect(ready, pendingConversation) {
        if (!ready) return@LaunchedEffect
        val conversationId = pendingConversation ?: return@LaunchedEffect
        onSelectConversation(conversationId)
        chatRepository.openConversation(conversationId)
        nav.navigate(FlashDestination.Conversation, conversationId = conversationId)
        pendingNotificationConversation.value = null
    }

    val widgetSendRequested by pendingWidgetSendPicker.collectAsStateWithLifecycle()
    LaunchedEffect(widgetSendRequested, splashSettled) {
        if (widgetSendRequested && splashSettled) {
            pendingWidgetSendPicker.value = false
            onLaunchWidgetSendPicker()
        }
    }

    val shortcutTab by pendingShortcutTab.collectAsStateWithLifecycle()
    LaunchedEffect(shortcutTab) {
        val tab = shortcutTab ?: return@LaunchedEffect
        if (tab == FlashDestination.Transfers) nav.openTransfers() else nav.selectTab(tab)
        pendingShortcutTab.value = null
    }

    val activeShare by pendingShare.collectAsStateWithLifecycle()
    LaunchedEffect(activeShare) {
        if (activeShare != null &&
            (nav.current.destination == FlashDestination.Transfers ||
                nav.current.destination == FlashDestination.Hub ||
                nav.current.destination == FlashDestination.Settings)
        ) {
            nav.selectTab(FlashDestination.NearbyDevices)
        }
    }

    val hubRoute by pendingHubRoute.collectAsStateWithLifecycle()
    val hubRouteContext = LocalContext.current
    LaunchedEffect(hubRoute, ready, isEnterpriseEnrolled) {
        if (hubRoute == null) return@LaunchedEffect
        when (
            com.transfer.flash.ui.hub.FlashHubMath.routeDecision(
                hubRoute,
                enrolmentKnown = ready,
                enrolled = isEnterpriseEnrolled,
            )
        ) {
            com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.Wait -> Unit
            com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.Drop -> pendingHubRoute.value = null
            is com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.OpenHub -> {
                nav.updateHubEnrolled(true)
                nav.selectTab(FlashDestination.Hub)
            }
            com.transfer.flash.ui.hub.FlashHubMath.RouteDecision.NotEnrolled -> {
                nav.selectTab(FlashDestination.ChatList)
                Toast.makeText(
                    hubRouteContext,
                    com.transfer.flash.ui.hub.FlashHubCopy.ROUTE_NOT_ENROLLED,
                    Toast.LENGTH_SHORT,
                ).show()
                pendingHubRoute.value = null
            }
        }
    }
}

/** A-03: how long a cold-start Answer tap waits for the engine to have the ringing call. */
private const val COLD_START_ANSWER_WAIT_MS: Long = 10_000L

@Composable
private fun CallAnswerIntentHost(
    ready: Boolean,
    pendingCallAnswer: MutableStateFlow<Boolean>,
    engine: AppEngine,
    callCtx: Context,
    audioRouter: FlashCallAudioRouter,
    onNeedAudioPermission: () -> Unit,
    onNeedCameraPermission: () -> Unit,
) {
    val pendingAnswer by pendingCallAnswer.collectAsStateWithLifecycle()
    LaunchedEffect(pendingAnswer, ready) {
        if (!pendingAnswer || !ready) return@LaunchedEffect
        // A-03: on a cold start the Answer tap arrives before the engine has the call. Wait for it (bounded) instead of
        // consuming the tap against nothing and leaving the call ringing.
        val active = kotlinx.coroutines.withTimeoutOrNull(COLD_START_ANSWER_WAIT_MS) {
            var calls = engine.calls
            while (calls == null) {
                kotlinx.coroutines.delay(100)
                calls = engine.calls
            }
            calls.activeCall.first { it != null }
        }
        pendingCallAnswer.value = false
        val calls = engine.calls ?: return@LaunchedEffect
        if (active == null || active.state != FlashCallState.RINGING) return@LaunchedEffect
        val hasAudio = ContextCompat.checkSelfPermission(
            callCtx,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) {
            onNeedAudioPermission()
            return@LaunchedEffect
        }
        if (active.video) {
            val hasCamera = ContextCompat.checkSelfPermission(
                callCtx,
                Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasCamera) {
                onNeedCameraPermission()
                return@LaunchedEffect
            }
        }
        audioRouter.attach(active.speakerOn)
        calls.accept()
    }
}

@Composable
private fun FlashPredictiveBackEffect(
    enabled: Boolean,
    interactive: Boolean,
    onProgress: (Float) -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    val currentInteractive by rememberUpdatedState(interactive)
    val currentOnProgress by rememberUpdatedState(onProgress)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnBack by rememberUpdatedState(onBack)
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val lifecycleOwner = LocalLifecycleOwner.current

    val callback = remember {
        object : OnBackPressedCallback(enabled) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                if (currentInteractive) currentOnProgress(backEvent.progress.coerceIn(0f, 1f))
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                if (currentInteractive) currentOnProgress(backEvent.progress.coerceIn(0f, 1f))
            }

            override fun handleOnBackCancelled() {
                currentOnCancel()
            }

            override fun handleOnBackPressed() {
                currentOnBack()
            }
        }
    }
    SideEffect { callback.isEnabled = enabled }
    DisposableEffect(dispatcher, lifecycleOwner) {
        dispatcher?.addCallback(lifecycleOwner, callback)
        onDispose { callback.remove() }
    }
}

@Composable
private fun ChatListSelectionBackHost(
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
) {
    val chatListSelectionMode by remember(chatRepository) {
        chatRepository.chatListState
            .map { it.selectionMode }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    BackHandler(enabled = chatListSelectionMode) {
        chatRepository.clearListSelection()
    }
}

private suspend fun persistSettingsChange(
    previous: FlashSettingsModel,
    updated: FlashSettingsModel,
    store: FlashSettingsDataStore,
    settingsContext: Context,
) {
    if (updated.themeMode != previous.themeMode) {
        store.setThemeMode(SettingsKeys.themeModeToKey(updated.themeMode))
    }
    if (updated.dynamicAccent != previous.dynamicAccent) store.setDynamicAccent(updated.dynamicAccent)
    if (updated.hapticsEnabled != previous.hapticsEnabled) store.setHapticsEnabled(updated.hapticsEnabled)
    if (updated.backgroundTransfers != previous.backgroundTransfers) {
        store.setBackgroundTransfers(updated.backgroundTransfers)
    }
    if (updated.discoveryMode != previous.discoveryMode) {
        runCatching { FlashDiscoveryMode.valueOf(updated.discoveryMode) }.getOrNull()?.let { newMode ->
            DiscoveryEngineHolder.setDiscoveryMode(newMode, settingsContext)
        }
    }
    if (updated.autoDownloadVoice != previous.autoDownloadVoice) store.setAutoDownloadVoice(updated.autoDownloadVoice)
    if (updated.autoDownloadImage != previous.autoDownloadImage) store.setAutoDownloadImage(updated.autoDownloadImage)
    if (updated.autoDownloadVideo != previous.autoDownloadVideo) store.setAutoDownloadVideo(updated.autoDownloadVideo)
    if (updated.autoDownloadFile != previous.autoDownloadFile) store.setAutoDownloadFile(updated.autoDownloadFile)
    if (updated.prioritiseVoiceQuality != previous.prioritiseVoiceQuality) {
        store.setPrioritiseVoiceQuality(updated.prioritiseVoiceQuality)
    }
    if (updated.smallerVideoForMany != previous.smallerVideoForMany) {
        store.setSmallerVideoForMany(updated.smallerVideoForMany)
    }
    if (updated.callsRelayOnly != previous.callsRelayOnly) {
        // Turning the privacy switch OFF is always allowed; turning it ON is only written while the hub
        // offers a TURN relay. A stored "on" CAN still outlive the relay (the hub may later drop TURN or
        // the device may leave the hub); such a call is then refused, and the refusal names the cause
        // (FlashCallRefusalText.RELAY_ONLY_WITHOUT_RELAY), rather than going direct.
        if (!updated.callsRelayOnly || updated.relayAvailable) {
            store.setCallsRelayOnly(updated.callsRelayOnly)
        }
    }
    if (updated.performanceMode != previous.performanceMode) {
        store.setPerformanceMode(updated.performanceMode)
    }
    if (updated.displayName != previous.displayName &&
        previous.deviceNameSyncStatus != FlashDeviceNameSyncStatus.ADMIN_LOCKED
    ) {
        val cleaned = HubNames.clean(updated.displayName)
        if (cleaned != null) {
            store.setDisplayName(cleaned)
            com.transfer.flash.core.security.identity.AndroidPreferencesIdentityStore(
                settingsContext,
            ).updateFriendlyName(cleaned)
            DiscoveryEngineHolder.updateFriendlyName(cleaned)
        }
    }
    if (updated.swarmHelpShare != previous.swarmHelpShare) store.setSwarmHelpShare(updated.swarmHelpShare)
    if (updated.swarmKeepFinishedFiles != previous.swarmKeepFinishedFiles) {
        store.setSwarmKeepFinishedFiles(updated.swarmKeepFinishedFiles)
    }
    if (updated.swarmEnabled != previous.swarmEnabled) store.setGroupSwarmEnabled(updated.swarmEnabled)
    if (updated.launchAnimation != previous.launchAnimation) store.setLaunchAnimation(updated.launchAnimation)
    if (updated.chromeGlass != previous.chromeGlass) store.setChromeGlass(updated.chromeGlass)
    if (updated.powerSaverEffects != previous.powerSaverEffects) {
        store.setPowerSaverEffects(updated.powerSaverEffects.token)
    }
    if (updated.chatListDensity != previous.chatListDensity) {
        store.setChatListDensity(updated.chatListDensity?.token.orEmpty())
    }
    if (updated.sendByEnter != previous.sendByEnter) {
        store.setSendByEnter(updated.sendByEnter.token)
    }
    if (updated.quickReactions != previous.quickReactions) {
        store.setQuickReactions(FlashQuickReactionsCodec.encode(updated.quickReactions))
    }
    if (updated.doubleTapReact != previous.doubleTapReact) {
        store.setDoubleTapReact(updated.doubleTapReact)
    }
    if (updated.chatTextScale != previous.chatTextScale) {
        store.setChatTextScale(updated.chatTextScale.token)
    }
    // C2: the same token the desktop stores (FlashMotionPreference.token == MOTION_OVERRIDE_*).
    if (updated.motionPreference != previous.motionPreference) {
        store.setReduceMotionOverride(updated.motionPreference.token)
    }
}

private fun buildPairedRecipients(
    trustedPeers: List<NearbyTrustedPeerUi>,
    discoveredEndpoints: List<FlashDiscoveredEndpoint>,
    activeSessionPeerIds: Set<String>,
): List<FlashShareRecipientUi> {
    val discoveredMap = discoveredEndpoints.associateBy { it.deviceId.value }
    return trustedPeers.map { trusted ->
        val endpoint = discoveredMap[trusted.id]
        val isOnline = endpoint != null || activeSessionPeerIds.contains(trusted.id)
        FlashShareRecipientUi(
            id = trusted.id,
            name = trusted.name,
            initials = FlashShareTargetMath.initialsFor(trusted.name),
            isOnline = isOnline,
            isGroup = false,
            isPaired = true,
            transport = endpoint?.transportType?.toUiTransport() ?: FlashNetworkTransport.Lan,
            deviceKind = trusted.deviceKind,
            subtitle = if (isOnline) null else "Offline",
        )
    }
}

private fun buildNearbyRecipients(
    discoveredEndpoints: List<FlashDiscoveredEndpoint>,
    trustedPeers: List<NearbyTrustedPeerUi>,
): List<FlashShareRecipientUi> {
    val trustedIds = trustedPeers.mapTo(HashSet()) { it.id }
    return discoveredEndpoints
        .filterNot { ep -> trustedIds.contains(ep.deviceId.value) }
        .map { ep ->
            FlashShareRecipientUi(
                id = ep.deviceId.value,
                name = ep.friendlyName,
                initials = FlashShareTargetMath.initialsFor(ep.friendlyName),
                isOnline = true,
                isGroup = false,
                isPaired = false,
                transport = ep.transportType.toUiTransport(),
                deviceKind = ep.deviceKind,
                subtitle = "Available nearby",
            )
        }
        .distinctBy { it.id }
}

private fun buildRecentChatRecipients(items: List<FlashChatListItemUi>): List<FlashShareRecipientUi> =
    items.take(5).map { chat ->
        FlashShareRecipientUi(
            id = chat.id,
            name = chat.title,
            initials = chat.avatarInitials,
            isOnline = chat.presence == FlashPeerPresence.Online,
            isGroup = chat.isGroup,
            isPaired = true,
            transport = FlashNetworkTransport.Lan,
            deviceKind = com.transfer.flash.core.common.model.FlashDeviceKind.UNKNOWN,
            subtitle = if (chat.isGroup) "Group chat" else null,
        )
    }

private fun buildTrustedPeerRoster(
    trustedPeers: List<NearbyTrustedPeerUi>,
): List<com.transfer.flash.ui.chat.FlashCreateGroupPeerUi> =
    trustedPeers.map { trusted ->
        val initials = trusted.name.trim().split("\\s+".toRegex())
            .filter { it.isNotEmpty() }
            .take(2)
            .map { it.first().uppercaseChar().toString() }
            .joinToString("")
            .ifBlank { "?" }
        com.transfer.flash.ui.chat.FlashCreateGroupPeerUi(
            id = trusted.id,
            name = trusted.name,
            initials = initials,
        )
    }

@Composable
private fun ShellNavigationRailHost(
    engine: AppEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    @Suppress("UNUSED_PARAMETER") pacedTransfers: Flow<List<FlashTransfer>>,
    selectedTab: FlashDestination,
    onTabSelected: (FlashDestination) -> Unit,
    onProfileClick: () -> Unit,
) {
    val totalUnreadCount by remember(chatRepository) {
        chatRepository.chatListState
            .map { s -> s.items.sumOf { it.unreadCount } }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = 0)
    val hubUnread by chatRepository.hubUnreadAnnouncementCount.collectAsStateWithLifecycle(initialValue = 0)
    val displayNamePref by engine.settingsStore.displayName.collectAsStateWithLifecycle(initialValue = "")
    val liveFriendlyName by DiscoveryEngineHolder.localFriendlyName.collectAsStateWithLifecycle()
    val ready by engine.ready.collectAsStateWithLifecycle()
    val enterpriseCreds by (engine.enterpriseTrustStore?.credentials
        ?: remember { MutableStateFlow<com.transfer.flash.core.security.enterprise.EnrollmentCredentials?>(null) }
        ).collectAsStateWithLifecycle()
    val hubEnrolled = if (ready) enterpriseCreds != null else false
    val shellTabs = remember(totalUnreadCount, hubEnrolled, hubUnread) {
        FlashShellTabs.of(hubEnrolled, chatsUnread = totalUnreadCount, hubBadge = hubUnread)
    }
    val navigationRailTabs = remember(shellTabs) {
        shellTabs.map { FlashNavigationRailTab(it.destination, it.icon, it.label, it.badgeCount ?: 0) }
    }
    FlashNavigationRail(
        tabs = navigationRailTabs,
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        localDisplayName = liveFriendlyName ?: displayNamePref.ifBlank { engine.localFriendlyName },
        onProfileClick = onProfileClick,
    )
}

@Composable
private fun ShellBottomNavHost(
    @Suppress("UNUSED_PARAMETER") engine: AppEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    @Suppress("UNUSED_PARAMETER") pacedTransfers: Flow<List<FlashTransfer>>,
    nav: FlashNavigationState,
    showBar: Boolean,
    reduceMotion: Boolean,
    chatListScroll: androidx.compose.foundation.lazy.LazyListState,
    transfersScroll: androidx.compose.foundation.lazy.LazyListState,
    nearbyScroll: androidx.compose.foundation.lazy.LazyListState,
    settingsScroll: androidx.compose.foundation.lazy.LazyListState,
    settingsNav: com.transfer.flash.ui.settings.FlashSettingsNavigation,
    onClearSelectedConversation: () -> Unit,
    onReselectHub: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val totalUnreadCount by remember(chatRepository) {
        chatRepository.chatListState
            .map { s -> s.items.sumOf { it.unreadCount } }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = 0)
    val hubUnread by chatRepository.hubUnreadAnnouncementCount.collectAsStateWithLifecycle(initialValue = 0)
    val shellTabs = remember(totalUnreadCount, nav.hubEnrolled, hubUnread) {
        FlashShellTabs.of(nav.hubEnrolled, chatsUnread = totalUnreadCount, hubBadge = hubUnread)
    }
    val liveBottomNavTabs = remember(shellTabs) {
        shellTabs.map { FlashBottomNavItem(it.destination, it.icon, it.label, it.badgeCount) }
    }
    val activeListScroll = when (nav.current.destination) {
        FlashDestination.ChatList -> chatListScroll
        FlashDestination.Transfers -> transfersScroll
        FlashDestination.NearbyDevices -> nearbyScroll
        // An open page scrolls on its own. Following the list behind it would leave the bar hidden with no way to bring it back.
        FlashDestination.Settings -> settingsScroll.takeIf { settingsNav.page == null }
        else -> null
    }
    val autoNavVisible by rememberAutoNavVisible(activeListScroll)

    AnimatedVisibility(
        visible = showBar,
        enter = FlashTheme.motion.shellBarEnter(),
        exit = FlashTheme.motion.shellBarExit(),
    ) {
        FlashBottomNav(
            items = liveBottomNavTabs,
            selectedTab = nav.shellTab,
            onTabSelected = { destination ->
                onClearSelectedConversation()
                nav.selectTab(destination)
            },
            visible = autoNavVisible,
            onTabReselected = { destination ->
                if (!com.transfer.flash.ui.navigation.FlashNavigationMath.isTabRoot(nav.current.destination, nav.hubEnrolled)) {
                    onClearSelectedConversation()
                    nav.selectTab(destination)
                    return@FlashBottomNav
                }
                if (destination == FlashDestination.Hub) {
                    onReselectHub()
                    return@FlashBottomNav
                }
                if (destination == FlashDestination.Settings && settingsNav.page != null) {
                    settingsNav.open(null)
                    return@FlashBottomNav
                }
                val listState = when (destination) {
                    FlashDestination.ChatList -> chatListScroll
                    FlashDestination.Transfers -> transfersScroll
                    FlashDestination.NearbyDevices -> nearbyScroll
                    FlashDestination.Settings -> settingsScroll
                    else -> null
                }
                listState?.let { state ->
                    scope.launch {
                        if (reduceMotion) state.scrollToItem(0) else state.animateScrollToItem(0)
                    }
                }
            },
        )
    }
}

@Composable
private fun TransfersDetailPaneHost(
    selectedTransferId: String?,
    pacedTransfers: Flow<List<FlashTransfer>>,
    transfersSource: StateFlow<List<FlashTransfer>>,
    transfersReady: Boolean,
    chatStartErrorFlow: StateFlow<Throwable?>,
    onFindDevices: () -> Unit,
    transferDetailPaneContent: @Composable (FlashTransferItemUi, Modifier) -> Unit,
) {
    if (selectedTransferId == null) {
        FlashPlaceholderDetailPane(
            onFindDevices = onFindDevices,
            destination = FlashDestination.Transfers,
        )
        return
    }
    @SuppressLint("StateFlowValueCalledInComposition") // `.value` is only the initial seed for `pacedTransfers`.
    val domainTransfers by pacedTransfers.collectAsStateWithLifecycle(initialValue = transfersSource.value)
    val chatStartError by chatStartErrorFlow.collectAsStateWithLifecycle()
    val transfersUi = remember(domainTransfers, transfersReady, chatStartError) {
        TransfersUiState.fromDomain(
            transfers = domainTransfers,
            isLoading = !transfersReady && chatStartError == null,
            isError = chatStartError != null,
        )
    }
    val item = remember(selectedTransferId, transfersUi) {
        (transfersUi.active + transfersUi.failed + transfersUi.history).firstOrNull { it.id == selectedTransferId }
    }
    if (item != null) {
        transferDetailPaneContent(item, Modifier)
    } else {
        FlashPlaceholderDetailPane(
            onFindDevices = onFindDevices,
            destination = FlashDestination.Transfers,
        )
    }
}

@Composable
private fun TransfersDetailSheetHost(
    selectedTransferId: String,
    pacedTransfers: Flow<List<FlashTransfer>>,
    transfersSource: StateFlow<List<FlashTransfer>>,
    transfersReady: Boolean,
    chatStartErrorFlow: StateFlow<Throwable?>,
    onDismiss: () -> Unit,
    transferDetailPaneContent: @Composable (FlashTransferItemUi, Modifier) -> Unit,
) {
    @SuppressLint("StateFlowValueCalledInComposition") // `.value` is only the initial seed for `pacedTransfers`.
    val domainTransfers by pacedTransfers.collectAsStateWithLifecycle(initialValue = transfersSource.value)
    val chatStartError by chatStartErrorFlow.collectAsStateWithLifecycle()
    val transfersUi = remember(domainTransfers, transfersReady, chatStartError) {
        TransfersUiState.fromDomain(
            transfers = domainTransfers,
            isLoading = !transfersReady && chatStartError == null,
            isError = chatStartError != null,
        )
    }
    val item = remember(selectedTransferId, transfersUi) {
        (transfersUi.active + transfersUi.failed + transfersUi.history).firstOrNull { it.id == selectedTransferId }
    } ?: return
    FlashSheetHost(
        onDismiss = onDismiss,
        containerColor = FlashTheme.colors.backgroundApp,
    ) {
        transferDetailPaneContent(item, Modifier.fillMaxWidth().fillMaxHeight(0.85f))
    }
}

@Composable
private fun resolveNearbyPeer(
    selectedNearbyPeerId: String?,
    engine: AppEngine,
    ready: Boolean,
    localLanAddresses: List<String>,
): Pair<NearbyPeerUi?, List<FlashDiscoveredEndpoint>> {
    val discoveredEndpoints by (engine.discovery?.discoveredEndpoints
        ?: remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
        ).collectAsStateWithLifecycle()
    val discoveryState by (engine.discovery?.state
        ?: remember { MutableStateFlow(FlashDiscoveryState()) }
        ).collectAsStateWithLifecycle()
    val sweepState by DiscoveryEngineHolder.sweepState.collectAsStateWithLifecycle()
    val activeSessions by remember(engine.network) {
        engine.network?.activeSessions ?: MutableStateFlow<Map<FlashDeviceId, FlashSession>>(emptyMap())
    }.collectAsStateWithLifecycle()
    val trustedPeers by (engine.pairing?.trustedPeers
        ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
        ).collectAsStateWithLifecycle()
    val peer = remember(selectedNearbyPeerId, discoveredEndpoints, trustedPeers, activeSessions, discoveryState, sweepState, ready, localLanAddresses) {
        if (selectedNearbyPeerId == null) return@remember null
        val trustedIds = trustedPeers.mapTo(HashSet()) { it.id }
        val discoveredRows = discoveredEndpoints.map { ep ->
            val peerId = ep.deviceId.value
            val isColleague = engine.hasAuthenticatedOrgSession(peerId)
            NearbyPeerUi(
                id = peerId,
                name = ep.friendlyName,
                transport = ep.transportType.toUiTransport(),
                isTrusted = false,
                deviceKind = ep.deviceKind,
                isColleague = isColleague,
                orgName = if (isColleague) engine.enterpriseTrustStore?.getCredentials()?.hubName else null,
            )
        }
        val withKinds = FlashNearbyMath.withDeviceKinds(
            trusted = trustedPeers,
            discovered = discoveredRows,
            activeSessionPeerIds = activeSessions.keys.mapTo(HashSet()) { it.value },
        )
        val trustedMatch = withKinds.firstOrNull { it.id == selectedNearbyPeerId }?.let { t ->
            val discoveredMatch = discoveredRows.firstOrNull { it.id == t.id }
            val isColleague = discoveredMatch?.isColleague ?: engine.hasAuthenticatedOrgSession(t.id)
            val isAvailableNearby = t.isAvailableNearby
            val isOnline = t.isOnline
            NearbyPeerUi(
                id = t.id,
                name = t.name,
                transport = discoveredMatch?.transport ?: FlashNetworkTransport.Lan,
                isTrusted = true,
                deviceKind = t.deviceKind,
                isColleague = isColleague,
                orgName = discoveredMatch?.orgName
                    ?: if (isColleague) engine.enterpriseTrustStore?.getCredentials()?.hubName else null,
                isAvailableNearby = isAvailableNearby,
                isOnline = isOnline,
            )
        }
        trustedMatch ?: discoveredRows.firstOrNull { it.id == selectedNearbyPeerId && it.id !in trustedIds }
    }
    return peer to discoveredEndpoints
}

@Composable
private fun NearbyDetailPaneHost(
    selectedNearbyPeerId: String?,
    engine: AppEngine,
    ready: Boolean,
    localLanAddresses: List<String>,
    onFindDevices: () -> Unit,
    nearbyDetailPaneContent: @Composable (NearbyPeerUi, List<FlashDiscoveredEndpoint>, Modifier) -> Unit,
) {
    if (selectedNearbyPeerId == null) {
        FlashPlaceholderDetailPane(
            onFindDevices = onFindDevices,
            destination = FlashDestination.NearbyDevices,
        )
        return
    }
    val (peer, endpoints) = resolveNearbyPeer(selectedNearbyPeerId, engine, ready, localLanAddresses)
    if (peer != null) {
        nearbyDetailPaneContent(peer, endpoints, Modifier)
    } else {
        FlashPlaceholderDetailPane(
            onFindDevices = onFindDevices,
            destination = FlashDestination.NearbyDevices,
        )
    }
}

@Composable
private fun NearbyDetailSheetHost(
    selectedNearbyPeerId: String,
    engine: AppEngine,
    ready: Boolean,
    localLanAddresses: List<String>,
    onDismiss: () -> Unit,
    nearbyDetailPaneContent: @Composable (NearbyPeerUi, List<FlashDiscoveredEndpoint>, Modifier) -> Unit,
) {
    val (peer, endpoints) = resolveNearbyPeer(selectedNearbyPeerId, engine, ready, localLanAddresses)
    if (peer == null) return
    FlashSheetHost(
        onDismiss = onDismiss,
        containerColor = FlashTheme.colors.backgroundApp,
    ) {
        nearbyDetailPaneContent(peer, endpoints, Modifier.fillMaxWidth().fillMaxHeight(0.85f))
    }
}

@Composable
private fun CreateGroupSheetHost(
    engine: AppEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    isEnterpriseEnrolled: Boolean,
    toastContext: Context,
    onDismiss: () -> Unit,
    onFindDevicesClick: () -> Unit,
    onOpenConversation: (String) -> Unit,
) {
    val trustedPeers by (engine.pairing?.trustedPeers
        ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
        ).collectAsStateWithLifecycle()
    val hubGroupPolicy by com.transfer.flash.debug.DiscoveryEngineHolder.hubGroupPolicy.collectAsStateWithLifecycle()
    var canCreateHubGroup by remember { mutableStateOf(false) }
    LaunchedEffect(isEnterpriseEnrolled) {
        canCreateHubGroup = if (isEnterpriseEnrolled) chatRepository.canCreateHubGroup() else false
    }
    val trustedPeerRoster = remember(trustedPeers) { buildTrustedPeerRoster(trustedPeers) }
    com.transfer.flash.ui.chat.FlashCreateGroupSheet(
        peers = trustedPeerRoster,
        onDismiss = onDismiss,
        isEnterpriseEnrolled = isEnterpriseEnrolled,
        allowPersonalHubLink = hubGroupPolicy.allowPersonalHubLink,
        canCreateHubGroup = canCreateHubGroup,
        onCreateHubGroup = { title, memberIds, requestId ->
            val result = chatRepository.createHubGroupForRequest(title, memberIds, requestId)
            val groupId = result.getOrNull()
            if (groupId != null) {
                onOpenConversation(groupId)
            } else {
                val reason = ((result as? com.transfer.flash.core.common.result.FlashResult.Failure)?.error
                    as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                Toast.makeText(
                    toastContext,
                    reason ?: "Couldn't create the Hub group",
                    Toast.LENGTH_LONG,
                ).show()
            }
        },
        onFindDevicesClick = onFindDevicesClick,
        onCreatePersonalGroup = { title, memberIds, linkToHub ->
            val result = chatRepository.createGroup(title, memberIds)
            val groupId = result.getOrNull()
            if (groupId != null) {
                if (linkToHub) {
                    chatRepository.linkGroupToHub(groupId)
                }
                onOpenConversation(groupId)
            } else {
                val reason = ((result as? com.transfer.flash.core.common.result.FlashResult.Failure)?.error
                    as? com.transfer.flash.core.common.result.FlashError.Unknown)?.message
                Toast.makeText(
                    toastContext,
                    reason ?: "Couldn't create the group — check that every member is paired",
                    Toast.LENGTH_LONG,
                ).show()
            }
        },
    )
}

@Composable
private fun BrowseOrgGroupsSheetHost(
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    enterpriseDepartment: String,
    onDismiss: () -> Unit,
    onJoinedGroup: (String) -> Unit,
) {
    val pendingJoins by chatRepository.pendingEnterpriseJoins.collectAsStateWithLifecycle()
    val chatListState by chatRepository.chatListState.collectAsStateWithLifecycle()
    com.transfer.flash.ui.chat.FlashBrowseOrgGroupsSheet(
        departmentName = enterpriseDepartment,
        onDismiss = onDismiss,
        onLoadGroups = { chatRepository.fetchEnterpriseDirectoryGroups(enterpriseDepartment) },
        onJoinGroup = { group -> chatRepository.joinEnterpriseGroup(group.groupId, group.name) },
        onJoined = { group -> onJoinedGroup(group.groupId) },
        joinedGroupIds = chatListState.items.map { it.id }.toSet(),
        pendingGroupIds = pendingJoins.keys,
        onLoadJoinRequests = { groupId -> chatRepository.fetchEnterpriseJoinRequests(groupId) },
        onDecideJoinRequest = { request, approve -> chatRepository.decideEnterpriseJoinRequest(request.requestId, approve) },
    )
}

@Composable
private fun RenameDisplayNameDialogHost(
    engine: AppEngine,
    store: FlashSettingsDataStore,
    persistScope: CoroutineScope,
    settingsContext: Context,
    onDismiss: () -> Unit,
) {
    val displayNamePref by store.displayName.collectAsStateWithLifecycle(initialValue = "")
    val liveFriendlyName by DiscoveryEngineHolder.localFriendlyName.collectAsStateWithLifecycle()
    val ready by engine.ready.collectAsStateWithLifecycle()
    val hubObject = remember(ready) { engine.enterpriseHub }
    val deviceNameSyncFallback = remember { MutableStateFlow(DeviceNameSyncState.IDLE) }
    val deviceNameSyncState by (hubObject?.deviceNameSyncState ?: deviceNameSyncFallback)
        .collectAsStateWithLifecycle()
    val deviceNameSyncStatus = deviceNameSyncState.toFlashDeviceNameSyncStatus()
    FlashDisplayNameDialog(
        initial = liveFriendlyName ?: displayNamePref.ifBlank { engine.localFriendlyName },
        onDismiss = onDismiss,
        cleanName = HubNames::clean,
        isAdminLocked = deviceNameSyncStatus == FlashDeviceNameSyncStatus.ADMIN_LOCKED,
        onConfirm = { newName ->
            val cleaned = HubNames.clean(newName) ?: return@FlashDisplayNameDialog
            persistScope.launch {
                store.setDisplayName(cleaned)
                com.transfer.flash.core.security.identity.AndroidPreferencesIdentityStore(
                    settingsContext,
                ).updateFriendlyName(cleaned)
                DiscoveryEngineHolder.updateFriendlyName(cleaned)
            }
            onDismiss()
        },
    )
}

@Composable
private fun EncryptionSheetHost(
    engine: AppEngine,
    onDismiss: () -> Unit,
    onVerifySecurityCodes: () -> Unit,
) {
    val trustedPeers by (engine.pairing?.trustedPeers
        ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
        ).collectAsStateWithLifecycle()
    FlashEncryptionSheet(
        state = if (trustedPeers.any { it.verified }) {
            FlashEncryptionBadgeState.EncryptedTrusted
        } else {
            FlashEncryptionBadgeState.EncryptedUnverified
        },
        onDismiss = onDismiss,
        onVerifySecurityCodes = onVerifySecurityCodes,
    )
}

@Composable
private fun ShareTargetAndManualConnectHost(
    engine: AppEngine,
    chatRepository: com.transfer.flash.core.messaging.FlashChatRepository,
    nav: FlashNavigationState,
    pendingShare: MutableStateFlow<PendingSharePayload?>,
    pendingShareRecipient: Pair<String, String>?,
    isPairingForShare: Boolean,
    showShareManualConnect: Boolean,
    toastContext: Context,
    scope: CoroutineScope,
    onSetPairingForShare: (Boolean) -> Unit,
    onSetPendingShareRecipient: (Pair<String, String>?) -> Unit,
    onSetLastPairingPeer: (Pair<String, String>?) -> Unit,
    onSetSelectedConversation: (String?) -> Unit,
    onShowManualConnect: (Boolean) -> Unit,
    sendSharedPayloadToPeer: (String, String) -> Unit,
    forwardPayloadToChats: (List<FlashShareRecipientUi>, FlashSharePayloadUi) -> Unit,
) {
    val activeShare by pendingShare.collectAsStateWithLifecycle()
    val needShareDeps = activeShare != null || pendingShareRecipient != null || showShareManualConnect
    if (!needShareDeps) return

    val discoveredEndpoints by (engine.discovery?.discoveredEndpoints
        ?: remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
        ).collectAsStateWithLifecycle()
    val discoveryState by (engine.discovery?.state
        ?: remember { MutableStateFlow(FlashDiscoveryState()) }
        ).collectAsStateWithLifecycle()
    val activeSessions by remember(engine.network) {
        engine.network?.activeSessions ?: MutableStateFlow<Map<FlashDeviceId, FlashSession>>(emptyMap())
    }.collectAsStateWithLifecycle()
    val trustedPeers by (engine.pairing?.trustedPeers
        ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
        ).collectAsStateWithLifecycle()
    val pairingModel by (engine.pairing?.pairing
        ?: remember { MutableStateFlow<PairingUiModel?>(null) }
        ).collectAsStateWithLifecycle()
    val chatListState by chatRepository.chatListState.collectAsStateWithLifecycle()

    LaunchedEffect(pairingModel?.phase, trustedPeers, pendingShareRecipient) {
        val target = pendingShareRecipient ?: return@LaunchedEffect
        val (targetDeviceId, targetDeviceName) = target
        val isNowTrusted = trustedPeers.any { it.id == targetDeviceId }
        val isPairedPhase = pairingModel?.phase == FlashPairingPhase.Paired

        if (isNowTrusted || isPairedPhase) {
            onSetPendingShareRecipient(null)
            onSetPairingForShare(false)
            val share = pendingShare.value
            val transfers = engine.transfers
            if (share != null && transfers != null) {
                pendingShare.value = null
                val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == targetDeviceId }
                val targetDevice = FlashDevice(
                    id = FlashDeviceId(targetDeviceId),
                    friendlyName = targetDeviceName,
                    transportType = endpoint?.transportType ?: FlashTransportType.LAN,
                )
                chatRepository.openConversation(targetDeviceId)
                onSetSelectedConversation(targetDeviceId)
                nav.navigate(FlashDestination.Conversation, conversationId = targetDeviceId)

                if (share.items.isNotEmpty()) {
                    Toast.makeText(toastContext, "Paired! Preparing ${FlashShareTargetMath.formatItemSummary(share)} for $targetDeviceName…", Toast.LENGTH_SHORT).show()
                }
                scope.launch(Dispatchers.IO) {
                    var queuedCount = 0
                    var failedCount = 0
                    share.items.forEach { item ->
                        val transferResult = transfers.sendFile(
                            targetDevice = targetDevice,
                            fileUri = item.uri,
                            displayName = item.name,
                            fileSize = item.sizeBytes,
                        )
                        val transferId = transferResult.getOrNull()
                        val failedEarly = transferId == null || transfers.activeTransfers.value
                            .firstOrNull { it.id == transferId }
                            ?.state == com.transfer.flash.core.transfer.model.FlashTransferState.Failed
                        if (transferId != null) {
                            chatRepository.sendAttachment(
                                conversationId = targetDeviceId,
                                transferId = transferId.value,
                                fileName = item.name,
                                mimeType = item.mimeType,
                                sizeBytes = item.sizeBytes,
                                localPath = item.uri,
                            )
                        }
                        if (failedEarly) failedCount++ else queuedCount++
                    }
                    val text = share.text
                    val sentText = !text.isNullOrBlank()
                    if (sentText) {
                        // ERROR-1116: bind shared text to the chosen recipient, not whichever chat is open later.
                        chatRepository.sendTextTo(targetDeviceId, text!!)
                    }
                    val message = formatAndroidBatchSendToast(
                        prefix = "Paired! ",
                        queuedCount = queuedCount,
                        failedCount = failedCount,
                        totalItems = share.items.size,
                        singleItemName = share.items.singleOrNull()?.name,
                        sentText = sentText,
                        recipientName = targetDeviceName,
                    )
                    withContext(Dispatchers.Main) {
                        Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else if (
            pairingModel?.phase == FlashPairingPhase.Declined ||
            pairingModel?.phase == FlashPairingPhase.Expired ||
            pairingModel?.phase == FlashPairingPhase.Failed
        ) {
            Toast.makeText(
                toastContext,
                if (pairingModel?.phase == FlashPairingPhase.Failed) {
                    "Pairing failed. Files not sent."
                } else {
                    "Pairing was not accepted. Files not sent."
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    if (activeShare != null && !isPairingForShare) {
        val activeSessionPeerIds = remember(activeSessions) { activeSessions.keys.mapTo(HashSet()) { it.value } }
        val pairedRecipients = remember(trustedPeers, discoveredEndpoints, activeSessionPeerIds) {
            buildPairedRecipients(trustedPeers, discoveredEndpoints, activeSessionPeerIds)
        }
        val nearbyRecipients = remember(discoveredEndpoints, trustedPeers) {
            buildNearbyRecipients(discoveredEndpoints, trustedPeers)
        }
        val recentChatRecipients = remember(chatListState.items) {
            buildRecentChatRecipients(chatListState.items)
        }
        FlashShareTargetSheet(
            payload = activeShare!!,
            pairedDevices = pairedRecipients,
            nearbyDevices = nearbyRecipients,
            recentChats = recentChatRecipients,
            isScanning = discoveryState.isDiscovering,
            onSelectRecipient = { recipient ->
                if (recipient.isGroup) {
                    forwardPayloadToChats(listOf(recipient), activeShare!!)
                } else {
                    sendSharedPayloadToPeer(recipient.id, recipient.name)
                }
            },
            onDismiss = { pendingShare.value = null },
            onManualConnect = { onShowManualConnect(true) },
        )
    }

    var shareManualConnecting by remember { mutableStateOf(false) }
    var shareManualError by remember { mutableStateOf<String?>(null) }
    if (showShareManualConnect) {
        FlashManualConnectDialog(
            onDismiss = {
                if (!shareManualConnecting) {
                    shareManualError = null
                    onShowManualConnect(false)
                }
            },
            onConnect = { host, port ->
                shareManualConnecting = true
                shareManualError = null
                scope.launch {
                    val net = engine.network
                    if (net == null) {
                        shareManualConnecting = false
                        shareManualError = "Flash is still starting up. Try again in a moment."
                        return@launch
                    }
                    val result = net.connectManual(host, port)
                    shareManualConnecting = false
                    if (result is com.transfer.flash.core.common.result.FlashResult.Success) {
                        onShowManualConnect(false)
                        val peerDevice = result.value.peer
                        val peerId = peerDevice.id.value
                        val peerName = peerDevice.friendlyName
                        val isTrusted = trustedPeers.any { it.id == peerId }
                        if (isTrusted) {
                            sendSharedPayloadToPeer(peerId, peerName)
                        } else {
                            onSetPairingForShare(true)
                            onSetPendingShareRecipient(Pair(peerId, peerName))
                            onSetLastPairingPeer(peerId to peerName)
                            engine.pairing?.beginPair(peerId, peerName)
                            Toast.makeText(toastContext, "Connected to $host:$port. Initiating pairing with $peerName...", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        shareManualError = "Couldn't connect to $host:$port. Check that Flash is open on the same network."
                    }
                }
            },
            isConnecting = shareManualConnecting,
            errorMessage = shareManualError,
            onClearError = { shareManualError = null },
        )
    }
}

@Composable
private fun PairingConsentHost(
    engine: AppEngine,
    lastPairingPeer: Pair<String, String>?,
    lastPairingFailureMessage: String?,
    isPairingForShare: Boolean,
    @Suppress("UNUSED_PARAMETER") pendingShare: MutableStateFlow<PendingSharePayload?>,
    scope: CoroutineScope,
    onClearSharePairing: () -> Unit,
    onResetFailureMessage: () -> Unit,
    onSetLastPairingPeer: (Pair<String, String>?) -> Unit,
) {
    val fallbackPairing = remember { MutableStateFlow<PairingUiModel?>(null) }
    val pairingModel by (engine.pairing?.pairing ?: fallbackPairing).collectAsStateWithLifecycle()
    LaunchedEffect(pairingModel?.phase) {
        if (pairingModel?.phase != FlashPairingPhase.Failed) {
            onResetFailureMessage()
        }
        android.util.Log.i(
            "FLASH_PAIRING",
            "shell.model phase=${pairingModel?.phase?.name ?: "null"} " +
                "peer=${pairingModel?.request?.peerName ?: "-"}",
        )
    }
    val model = pairingModel ?: return
    val discoveredEndpoints by (engine.discovery?.discoveredEndpoints
        ?: remember { MutableStateFlow(emptyList<FlashDiscoveredEndpoint>()) }
        ).collectAsStateWithLifecycle()
    val trustedPeers by (engine.pairing?.trustedPeers
        ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
        ).collectAsStateWithLifecycle()
    val request = model.request
    val peerIdHint = model.peerDeviceId ?: request.peerDeviceId
    val resolvedTransport = (
        peerIdHint?.let { pid -> discoveredEndpoints.firstOrNull { it.deviceId.value == pid } }
            ?: discoveredEndpoints.firstOrNull { it.friendlyName == request.peerName }
        )?.transportType
        ?.toUiTransport()
        ?: FlashNetworkTransport.Unknown
    val retryTarget = peerIdHint?.let { pid ->
        val resolvedName = discoveredEndpoints.firstOrNull { it.deviceId.value == pid }?.friendlyName
            ?: trustedPeers.firstOrNull { it.id == pid }?.name
            ?: lastPairingPeer?.takeIf { it.first == pid }?.second
            ?: request.peerName
        pid to resolvedName
    }
        ?: lastPairingPeer?.takeIf { it.second == request.peerName }
        ?: discoveredEndpoints.firstOrNull { it.friendlyName == request.peerName }
            ?.let { it.deviceId.value to it.friendlyName }
        ?: trustedPeers.firstOrNull { it.name == request.peerName }
            ?.let { it.id to it.name }
    val dismissPairing: () -> Unit = {
        if (isPairingForShare) {
            onClearSharePairing()
        }
        engine.pairing?.declineLocal()
    }
    FlashPairingDialog(
        request = request.copy(
            transport = resolvedTransport,
            failureReason = lastPairingFailureMessage,
        ),
        phase = model.phase,
        secondsLeft = model.secondsLeft,
        onAccept = { engine.pairing?.acceptLocal() },
        onDecline = dismissPairing,
        onDismiss = dismissPairing,
        onRetry = retryTarget?.let { (peerId, peerName) ->
            {
                scope.launch {
                    engine.pairing?.declineLocal()
                    withTimeoutOrNull(500L) {
                        (engine.pairing?.pairing ?: fallbackPairing).firstOrNull { it == null }
                    }
                    val endpoint = discoveredEndpoints.firstOrNull { it.deviceId.value == peerId }
                    if (endpoint != null) {
                        engine.network?.connectManual(endpoint.hostAddress, endpoint.port)
                    }
                    onSetLastPairingPeer(peerId to peerName)
                    engine.pairing?.beginPair(peerId, peerName)
                }
            }
        },
    )
}

@Composable
private fun ActiveCallOverlayHost(
    engine: AppEngine,
    callStateFlow: StateFlow<FlashCallUiState?>,
    callCtx: Context,
    audioRouter: FlashCallAudioRouter,
    scope: CoroutineScope,
    onRequestAudioAccept: () -> Unit,
    onRequestCameraAccept: () -> Unit,
    onRequestCameraUpgrade: () -> Unit,
) {
    val callState by callStateFlow.collectAsStateWithLifecycle()
    val callMedia = engine.calls?.media
    val activeCall = callState
    var dismissedEndedCallId by remember { mutableStateOf<String?>(null) }
    var showEndCallConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(activeCall?.callId, activeCall?.state) {
        if (activeCall == null ||
            activeCall.callId != dismissedEndedCallId ||
            activeCall.state != FlashCallState.ENDED
        ) {
            dismissedEndedCallId = null
        }
        if (activeCall == null ||
            activeCall.state == FlashCallState.ENDED ||
            activeCall.state == FlashCallState.RINGING
        ) {
            showEndCallConfirm = false
        }
    }
    val visibleCall = activeCall?.takeUnless {
        it.state == FlashCallState.ENDED && it.callId == dismissedEndedCallId
    }
    val callContext = LocalContext.current
    val audioRoutes by audioRouter.routes.collectAsStateWithLifecycle()

    val callActivity = remember(callContext) { callContext.findActivity() }
    val pipSupported = remember(callContext) { FlashCallPictureInPicture.supported(callContext) }
    var inPictureInPicture by remember { mutableStateOf(false) }
    DisposableEffect(callActivity) {
        val componentActivity = callActivity as? ComponentActivity
        val listener = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> {
            inPictureInPicture = it.isInPictureInPictureMode
        }
        inPictureInPicture = callActivity?.isInPictureInPictureMode == true
        componentActivity?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { componentActivity?.removeOnPictureInPictureModeChangedListener(listener) }
    }
    val callLive = activeCall != null &&
        (activeCall.state == FlashCallState.CONNECTING || activeCall.state == FlashCallState.ACTIVE)
    val videoLive = callLive && activeCall?.video == true
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view, videoLive) {
        view.keepScreenOn = videoLive
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(callActivity, videoLive, activeCall?.isGroup) {
        val autoEnter = videoLive && activeCall?.isGroup == false
        callActivity?.let { FlashCallPictureInPicture.setAutoEnter(it, autoEnter) }
    }
    val proximity = remember(callContext) { FlashCallProximity(callContext) }
    val holdToEar = FlashCallAudioRouting.screenOffAgainstEar(
        video = activeCall?.video == true,
        live = callLive,
        active = audioRoutes.active,
        speakerOn = activeCall?.speakerOn == true,
    )
    LaunchedEffect(holdToEar) { proximity.hold(holdToEar) }
    DisposableEffect(proximity) { onDispose { proximity.hold(false) } }
    LaunchedEffect(activeCall) {
        when (val phase = activeCall?.state) {
            FlashCallState.DIALING, FlashCallState.RINGING -> {
                val callsOn = FlashNotificationPrefs.isOn(callContext, FlashNotificationSetting.CALLS)
                if (com.transfer.flash.debug.callMayAlert(phase, callsOn, FlashNotificationManager.appForeground)) {
                    FlashCallService.start(callContext)
                }
            }
            null -> FlashCallService.stop(callContext)
            else -> { /* keep FGS running */ }
        }
        val audioState = activeCall
        if (audioState == null ||
            audioState.state == FlashCallState.RINGING ||
            audioState.state == FlashCallState.ENDED
        ) {
            audioRouter.detach()
        } else {
            audioRouter.attach(audioState.speakerOn)
        }
    }
    val callingEngine = engine.calls
    val shareHost = remember(callingEngine) {
        callingEngine?.let { calling ->
            FlashCallShareHost(
                listSources = { calling.listShareSources() },
                usesSystemPicker = calling.shareUsesSystemPicker,
                onStart = { source, quality, takeOver ->
                    scope.launch { calling.startScreenShare(source, quality, takeOver) }
                },
                onStop = { scope.launch { calling.stopScreenShare() } },
                onSetQuality = { calling.setShareQuality(it) },
                onDismissNotice = { calling.dismissShareNotice() },
            )
        }
    }
    if (visibleCall != null) {
        val trustedPeers by (engine.pairing?.trustedPeers
            ?: remember { MutableStateFlow(emptyList<NearbyTrustedPeerUi>()) }
            ).collectAsStateWithLifecycle()
        FlashCallScreen(
            state = visibleCall,
            session = callMedia,
            onAccept = {
                val hasAudio = ContextCompat.checkSelfPermission(
                    callCtx, Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasAudio) {
                    onRequestAudioAccept()
                    return@FlashCallScreen
                }
                if (visibleCall.video) {
                    val hasCamera = ContextCompat.checkSelfPermission(
                        callCtx, Manifest.permission.CAMERA,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasCamera) {
                        onRequestCameraAccept()
                        return@FlashCallScreen
                    }
                }
                audioRouter.attach(visibleCall.speakerOn)
                scope.launch { engine.calls?.accept() }
            },
            onDecline = { scope.launch { engine.calls?.decline() } },
            onHangUp = { scope.launch { engine.calls?.hangUp() } },
            onToggleMute = { engine.calls?.toggleMute() },
            onToggleSpeaker = {
                val next = !visibleCall.speakerOn
                engine.calls?.setSpeaker(next)
                audioRouter.setSpeaker(next)
            },
            onToggleCamera = { engine.calls?.toggleCamera() },
            onSwitchCamera = { scope.launch { engine.calls?.switchCamera() } },
            onDismiss = {
                when {
                    visibleCall.state == FlashCallState.ENDED -> {
                        dismissedEndedCallId = visibleCall.callId
                    }
                    pipSupported && callLive && visibleCall.video && !visibleCall.isGroup && callActivity != null -> {
                        FlashCallPictureInPicture.enter(callActivity)
                    }
                    else -> {
                        showEndCallConfirm = true
                    }
                }
            },
            onVideoFocus = { peerId -> engine.calls?.setVideoFocus(peerId) },
            onShowFewerVideos = { on -> engine.calls?.setShowFewerVideos(on) },
            onSendSmallerVideo = { scope.launch { engine.settingsStore.setSmallerVideoForMany(true) } },
            audioRoutes = audioRoutes,
            onSelectRoute = { route ->
                audioRouter.setRoute(route)
                engine.calls?.setSpeaker(route == FlashCallAudioRoute.SPEAKER)
            },
            peerVerified = !visibleCall.isGroup && trustedPeers.any { it.id == visibleCall.peerId },
            inPictureInPicture = inPictureInPicture,
            onEnterPictureInPicture = if (pipSupported && callActivity != null) {
                { FlashCallPictureInPicture.enter(callActivity) }
            } else {
                null
            },
            onSetHandRaised = { raised -> engine.calls?.setHandRaised(raised) },
            onSendReaction = { kind -> engine.calls?.sendReaction(kind) ?: false },
            onSetDataSaver = { on -> engine.calls?.setDataSaver(on) },
            onUpgradeToVideo = {
                val hasCamera = ContextCompat.checkSelfPermission(
                    callCtx, Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                if (hasCamera) {
                    scope.launch { engine.calls?.upgradeToVideo() }
                } else {
                    onRequestCameraUpgrade()
                }
            },
            share = shareHost,
        )
    }
    if (showEndCallConfirm) {
        val colors = FlashTheme.colors
        FlashConfirmHost(
            onDismiss = { showEndCallConfirm = false },
            containerColor = colors.backgroundSurface,
            title = {
                FlashText(
                    text = "End call?",
                    style = FlashTheme.typography.headingMedium,
                    color = colors.textPrimary,
                )
            },
            text = {
                FlashText(
                    text = "You'll leave the current call.",
                    style = FlashTheme.typography.bodyDefault,
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                Box(
                    modifier = Modifier
                        .heightIn(min = FlashDimensions.minTouchTarget)
                        .clip(FlashShapes.bubbleGrouped)
                        .clickable {
                            showEndCallConfirm = false
                            scope.launch { engine.calls?.hangUp() }
                        }
                        .semantics { role = Role.Button }
                        .padding(horizontal = FlashSpacing.space12),
                    contentAlignment = Alignment.Center,
                ) {
                    FlashText(
                        text = "End call",
                        style = FlashTheme.typography.captionEmphasis,
                        color = colors.textError,
                    )
                }
            },
            dismissButton = {
                Box(
                    modifier = Modifier
                        .heightIn(min = FlashDimensions.minTouchTarget)
                        .clip(FlashShapes.bubbleGrouped)
                        .clickable { showEndCallConfirm = false }
                        .semantics { role = Role.Button }
                        .padding(horizontal = FlashSpacing.space12),
                    contentAlignment = Alignment.Center,
                ) {
                    FlashText(
                        text = "Stay",
                        style = FlashTheme.typography.captionEmphasis,
                        color = colors.textSecondary,
                    )
                }
            },
        )
    }
}

private fun FlashTransportType.toUiTransport(): FlashNetworkTransport = when (this) {
    FlashTransportType.WIFI_DIRECT -> FlashNetworkTransport.WifiDirect
    FlashTransportType.RELAY, FlashTransportType.MESH -> FlashNetworkTransport.Relay
    FlashTransportType.UNKNOWN, FlashTransportType.BLUETOOTH -> FlashNetworkTransport.Unknown
    // NSD-discovered peers report LAN; the WS mesh path maps to the same LAN-class UI badge.
    FlashTransportType.LAN, FlashTransportType.WEBSOCKET -> FlashNetworkTransport.Lan
}

/**
 * Shares a completed transfer's file via a system chooser. Received files live on internal/external
 * storage as absolute paths and must be exposed through our FileProvider (a raw file:// URI would
 * throw FileUriExposedException on modern Android); sent files came in as content:// SAF URIs and
 * can be re-shared directly. No path → nothing to share (transfer still in flight).
 */
private fun shareTransferredFile(
    context: android.content.Context,
    item: com.transfer.flash.ui.transfers.FlashTransferItemUi,
) {
    val path = item.localPath
    if (path.isNullOrBlank()) {
        Toast.makeText(context, "File not available yet", Toast.LENGTH_SHORT).show()
        return
    }
    val uri: android.net.Uri = try {
        if (path.startsWith("content://") || path.startsWith("file://")) {
            android.net.Uri.parse(path)
        } else {
            androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                java.io.File(path),
            )
        }
    } catch (e: Exception) {
        Toast.makeText(context, "Can't share this file", Toast.LENGTH_SHORT).show()
        return
    }

    val mime = guessMimeType(item.fileName)
    val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = mime
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(
            android.content.Intent.createChooser(share, "Share ${item.fileName}")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        Toast.makeText(context, "No app to share with", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Resolves a MIME type from a URI and filename, with explicit mappings for media formats
 * (MKV, MP4, WebM, MOV, AVI, TS, FLV, JPEG, PNG, etc.) that MimeTypeMap often misses or reports null for.
 */
private fun guessMimeType(
    fileName: String,
    uriString: String? = null,
    context: android.content.Context? = null,
): String {
    // 1. Try contentResolver.getType if a content URI is provided
    if (context != null && !uriString.isNullOrBlank() && uriString.startsWith("content://")) {
        val resolverType = runCatching {
            context.contentResolver.getType(android.net.Uri.parse(uriString))
        }.getOrNull()
        if (!resolverType.isNullOrBlank() && resolverType != "*/*" && resolverType != "application/octet-stream") {
            return resolverType
        }
    }

    // 2. Resolve by extension
    val ext = (fileName.substringAfterLast('.', "")
        .ifBlank { uriString?.substringAfterLast('.', "") ?: "" })
        .lowercase(java.util.Locale.ROOT)
    return when (ext) {
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "3gp", "3gpp" -> "video/3gpp"
        "ts" -> "video/mp2t"
        "flv" -> "video/x-flv"
        "wmv" -> "video/x-ms-wmv"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "svg" -> "image/svg+xml"
        "bmp" -> "image/bmp"
        "mp3" -> "audio/mpeg"
        "ogg", "opus" -> "audio/ogg"
        "m4a", "aac" -> "audio/mp4"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "pdf" -> "application/pdf"
        "apk" -> "application/vnd.android.package-archive"
        "zip" -> "application/zip"
        else -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }
}

/**
 * Resolve a chat-image reference (content:// / file:// URI, or an absolute received-file path) to a
 * URI that other apps can read. Absolute paths go through our FileProvider so a raw file:// URI never
 * escapes (FileUriExposedException). Returns null when there is nothing to open yet.
 */
private fun resolveShareableUri(
    context: android.content.Context,
    ref: String?,
): android.net.Uri? {
    if (ref.isNullOrBlank()) return null
    return try {
        if (ref.startsWith("content://") || ref.startsWith("file://")) {
            android.net.Uri.parse(ref)
        } else {
            androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                java.io.File(ref),
            )
        }
    } catch (e: Exception) {
        null
    }
}

/** UI-018: share a viewed image or video out via the system chooser (ACTION_SEND). */
private fun shareImageUri(
    context: android.content.Context,
    ref: String?,
    mimeType: String,
) {
    val isVideo = mimeType.startsWith("video/")
    val uri = resolveShareableUri(context, ref)
    if (uri == null) {
        Toast.makeText(context, if (isVideo) "Can't share this video" else "Can't share this image", Toast.LENGTH_SHORT).show()
        return
    }
    val defaultMime = if (isVideo) "video/*" else "image/*"
    val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = mimeType.ifBlank { defaultMime }
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(
            android.content.Intent.createChooser(share, if (isVideo) "Share video" else "Share image")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        Toast.makeText(context, "No app to share with", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Forwards message text out through the system chooser (ACTION_SEND, text/plain).
 *
 * Backs the chat's Forward actions, which used to only raise a "Forwarding message" toast and drop
 * the text on the floor. Flash has no in-app conversation picker, so the system chooser (which can
 * target Flash itself, plus any other messenger) is the honest destination.
 */
private fun shareText(
    context: android.content.Context,
    text: String,
) {
    if (text.isBlank()) {
        Toast.makeText(context, "Nothing to forward", Toast.LENGTH_SHORT).show()
        return
    }
    val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(android.content.Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(
            android.content.Intent.createChooser(share, "Forward message")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        Toast.makeText(context, "No app to forward with", Toast.LENGTH_SHORT).show()
    }
}

/**
 * UI-018: copy a viewed photo *or video* into the shared gallery via MediaStore. Reads the source
 * through the content resolver so both content:// URIs and FileProvider-backed paths work, and never
 * needs WRITE_EXTERNAL_STORAGE on API 29+ (scoped storage / RELATIVE_PATH).
 *
 * The collection follows the MIME type. Saving a clip used to insert it into `MediaStore.Images`
 * under Pictures/Flash — the scanner trusts the collection it was filed under rather than the bytes,
 * so the video showed up as a broken photo. Every ContentValues key here lives on the shared
 * [android.provider.MediaStore.MediaColumns], so only the target collection, the default directory
 * and the confirmation copy differ between the two cases.
 */
private suspend fun saveMediaToGallery(
    context: android.content.Context,
    ref: String?,
    mimeType: String,
) {
    val isVideo = mimeType.startsWith("video/")
    val source = resolveShareableUri(context, ref)
    if (source == null) {
        Toast.makeText(
            context,
            if (isVideo) "Video not available yet" else "Image not available yet",
            Toast.LENGTH_SHORT,
        ).show()
        return
    }
    val failureLabel = if (isVideo) "Couldn't save video" else "Couldn't save image"
    val resolver = context.contentResolver
    val mime = mimeType.ifBlank { if (isVideo) "video/mp4" else "image/jpeg" }
    val ext = when (mime) {
        "video/x-matroska" -> "mkv"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        "video/3gpp" -> "3gp"
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/heic" -> "heic"
        else -> android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?: if (isVideo) "mp4" else "jpg"
    }
    val name = "flash_${System.currentTimeMillis()}.$ext"
    val folder = if (isVideo) {
        android.os.Environment.DIRECTORY_MOVIES
    } else {
        android.os.Environment.DIRECTORY_PICTURES
    }
    val scoped = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
    val values = android.content.ContentValues().apply {
        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
        if (scoped) {
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Flash")
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
    val collection = if (isVideo) {
        android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    } else {
        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }
    // A-01: insert, copy and publish on IO, and finish them even if the screen goes away, so an IS_PENDING row is
    // always either published or deleted. The toast is shown on the caller's thread afterwards.
    val ok = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
        val target = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return@withContext false
        val copied = runCatching {
            resolver.openInputStream(source).use { input ->
                requireNotNull(input) { "no input stream" }
                resolver.openOutputStream(target).use { output ->
                    requireNotNull(output) { "no output stream" }
                    input.copyTo(output)
                }
            }
        }.isSuccess
        if (!copied) {
            runCatching { resolver.delete(target, null, null) }
            return@withContext false
        }
        if (scoped) {
            values.clear()
            values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
            runCatching { resolver.update(target, values, null, null) }
        }
        true
    }
    // Pre-Q has no RELATIVE_PATH, so the folder promise only holds on the scoped-storage path.
    val successLabel = if (scoped) "Saved to $folder/Flash" else "Saved to gallery"
    Toast.makeText(
        context,
        if (ok) successLabel else failureLabel,
        Toast.LENGTH_SHORT,
    ).show()
}

/**
 * Copies a received file of any type to the shared Downloads folder (`Download/Flash`), keeping its
 * own name. Received files live in Flash's app-specific folder, which the phone's file manager cannot
 * open on Android 11+, so before this a document or an APK could be opened only from the chat.
 *
 * API 29+ inserts into `MediaStore.Downloads`, which needs no storage permission. Older Android has
 * no Downloads collection and writing the public folder would need WRITE_EXTERNAL_STORAGE, which
 * Flash does not hold, so there the system share sheet is offered instead (any file manager can
 * take the file from it). The copy runs on [Dispatchers.IO]; the toast is shown on the caller's
 * thread.
 */
private suspend fun saveFileToDownloads(
    context: android.content.Context,
    path: String,
    mimeType: String,
    fileName: String,
) {
    val source = resolveShareableUri(context, path)
    if (source == null) {
        Toast.makeText(context, "File not available yet", Toast.LENGTH_SHORT).show()
        return
    }
    val mime = mimeType.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
        ?: guessMimeType(fileName, path, context).takeIf { it.isNotBlank() && it != "*/*" }
        ?: "application/octet-stream"
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
        shareImageUri(context, path, mime)
        return
    }
    val name = fileName.ifBlank { "flash_${System.currentTimeMillis()}" }
    val saved = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
            put(
                android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                "${android.os.Environment.DIRECTORY_DOWNLOADS}/Flash",
            )
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val target = runCatching {
            resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return@withContext null
        val copied = runCatching {
            resolver.openInputStream(source).use { input ->
                requireNotNull(input) { "no input stream" }
                resolver.openOutputStream(target).use { output ->
                    requireNotNull(output) { "no output stream" }
                    input.copyTo(output)
                }
            }
        }.isSuccess
        if (!copied) {
            runCatching { resolver.delete(target, null, null) }
            return@withContext null
        }
        values.clear()
        values.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
        runCatching { resolver.update(target, values, null, null) }
        // MediaStore renames on a clash ("app (1).apk"); report the name it actually kept.
        runCatching {
            resolver.query(
                target,
                arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull() ?: name
    }
    Toast.makeText(
        context,
        if (saved != null) "Saved to Download/Flash/$saved" else "Couldn't save file",
        Toast.LENGTH_LONG,
    ).show()
}

/**
 * Opens a chat attachment (video / generic file) in the system viewer via ACTION_VIEW (B4). Content
 * URIs open directly; absolute received-file paths are exposed through our FileProvider (a raw
 * file:// URI would throw FileUriExposedException). Images use the in-app viewer, so they never hit
 * this path. No path → nothing to open yet (transfer still in flight).
 */
private fun openAttachment(
    context: android.content.Context,
    path: String?,
    mimeType: String,
) {
    if (path.isNullOrBlank()) {
        Toast.makeText(context, "File not available yet", Toast.LENGTH_SHORT).show()
        return
    }
    val uri: android.net.Uri = try {
        if (path.startsWith("content://") || path.startsWith("file://")) {
            android.net.Uri.parse(path)
        } else {
            androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                java.io.File(path),
            )
        }
    } catch (e: Exception) {
        Toast.makeText(context, "Can't open this file", Toast.LENGTH_SHORT).show()
        return
    }
    val effectiveMime = if (mimeType.isNotBlank() && mimeType != "*/*" && mimeType != "application/octet-stream") {
        mimeType
    } else {
        guessMimeType(path, path, context)
    }
    val view = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        setDataAndType(uri, effectiveMime.ifBlank { "*/*" })
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(view) }
        .onFailure {
            val fallbackMime = when {
                effectiveMime.startsWith("video/") -> "video/*"
                effectiveMime.startsWith("image/") -> "image/*"
                effectiveMime.startsWith("audio/") -> "audio/*"
                else -> "*/*"
            }
            if (fallbackMime != effectiveMime) {
                val fallbackIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, fallbackMime)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(fallbackIntent) }
                    .onFailure {
                        Toast.makeText(context, "No app to open this file", Toast.LENGTH_SHORT).show()
                    }
            } else {
                Toast.makeText(context, "No app to open this file", Toast.LENGTH_SHORT).show()
            }
        }
}

/** Resolves the human-readable display name and size in bytes for a shared content URI. */
private fun resolveContentUriNameAndSize(context: Context, uri: Uri): Pair<String, Long> {
    var name = "shared_file"
    var size = 0L
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) {
                    val n = cursor.getString(nameIndex)
                    if (!n.isNullOrBlank()) name = n
                }
                val sizeIndex = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (sizeIndex >= 0) {
                    size = cursor.getLong(sizeIndex)
                }
            }
        }
    } catch (_: Throwable) {}
    if (size <= 0L) {
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                size = pfd.statSize
            }
        } catch (_: Throwable) {}
    }
    return Pair(name, size)
}

/**
 * The sweep's state as the Nearby page shows it (DR3). Twin of `SweepState.toNearbyScan` in the desktop shell,
 * kept identical on purpose: `ui:chat` cannot see `core:network`, and a display rule that differed per host
 * would be a bug. An automatic sweep is shown while it runs (the action must not start a second one) but
 * its outcome is not, because the user did not ask for it.
 */
private fun SweepState.toNearbyScan(): NearbyNetworkScan = when (this) {
    SweepState.Idle -> NearbyNetworkScan.Idle
    is SweepState.Scanning -> NearbyNetworkScan.Running(if (total == 0) 0 else scanned * 100 / total)
    is SweepState.Finished ->
        if (automatic) NearbyNetworkScan.Idle else NearbyNetworkScan.Done(answered, narrowed)
    is SweepState.Refused -> NearbyNetworkScan.Unavailable(
        when (refusal) {
            SweepRefusal.NO_LAN -> NearbyScanBlock.NO_NETWORK
            // TOO_LARGE is only ever an automatic refusal, which is never shown; a manual sweep narrows instead.
            SweepRefusal.NOT_PRIVATE, SweepRefusal.TOO_LARGE -> NearbyScanBlock.NOT_LOCAL
            SweepRefusal.TOO_SMALL -> NearbyScanBlock.TOO_SMALL
            SweepRefusal.RATE_LIMITED -> NearbyScanBlock.TOO_SOON
        },
    )
}

/**
 * Parses an incoming HTTPS web invite URI against the configured bare lowercase DNS invite hosts
 * (ports are rejected by `app/build.gradle.kts` host validation), delegating scheme/path/fragment/origin
 * checks to [InviteAppLink.unwrap].
 */
internal fun parseWebInviteUri(
    uriString: String?,
    groupHost: String,
    enrollHost: String,
): String? {
    val raw = uriString ?: return null
    val links = com.transfer.flash.core.common.protocol.InviteAppLink
    val expectedHost = when {
        raw.contains("${links.GROUP_PATH}#") -> groupHost
        raw.contains("${links.ENROLL_PATH}#") -> enrollHost
        else -> return null
    }
    return links.unwrap(raw, expectedHost)
}

internal object LaunchEntryPolicy {
    private val DIRECT_ENTRY_ACTIONS = setOf(
        Intent.ACTION_SEND,
        Intent.ACTION_SEND_MULTIPLE,
        "com.transfer.flash.action.SHORTCUT_SEND",
        "com.transfer.flash.action.SHORTCUT_NEARBY",
        "com.transfer.flash.action.SHORTCUT_CHATS",
        "android.service.quicksettings.action.QS_TILE_PREFERENCES",
        FlashNotificationManager.ACTION_VIEW_NEARBY,
        FlashNotificationManager.ACTION_VIEW_TRANSFERS,
        FlashNotificationManager.ACTION_OPEN_FILE,
    )

    fun shouldSkipLaunchSplash(
        action: String?,
        dataScheme: String?,
        hasAnswerCallExtra: Boolean,
        hasPttPressExtra: Boolean,
        hasConversationExtra: Boolean,
        hasHubRouteExtra: Boolean,
    ): Boolean {
        if (hasAnswerCallExtra || hasPttPressExtra) return true
        if (hasConversationExtra || hasHubRouteExtra) return true
        if (action in DIRECT_ENTRY_ACTIONS) return true
        if (action == Intent.ACTION_VIEW && dataScheme.equals("flash", ignoreCase = true)) return true
        return false
    }
}

internal data class ShareUriPartition(
    val accepted: List<Uri>,
    val rejected: List<Uri>,
)

internal object ShareUriFeedback {
    fun rejectedMessage(
        hasFileUri: Boolean,
        acceptedCount: Int,
        hasTextFallback: Boolean,
    ): String = when {
        acceptedCount > 0 ->
            "Some items couldn't be shared directly and were skipped."
        hasTextFallback && hasFileUri ->
            "Attached file links couldn't be read directly. Sharing text only."
        hasFileUri ->
            "This app shared a file link Flash can't read. Try sharing from Files or Gallery."
        else ->
            "Flash couldn't read the shared item. Try sharing it from Files or Gallery."
    }
}

internal object TranssionTargetFeedback {
    fun failureMessage(target: TranssionSetupGuide.Target): String = when (target) {
        TranssionSetupGuide.Target.WIDGET_PIN ->
            "Your home screen didn't add the widget automatically. Long-press your home screen to add Flash."
        else ->
            "Couldn't open that setting on this phone. Open Phone settings manually."
    }
}

internal enum class CallPermissionAction {
    EXECUTE_NOW,
    REQUEST_AUDIO,
    REQUEST_CAMERA,
}

internal object CallPermissionActionPlan {
    fun decide(hasAudio: Boolean, hasCamera: Boolean): CallPermissionAction = when {
        !hasAudio -> CallPermissionAction.REQUEST_AUDIO
        !hasCamera -> CallPermissionAction.REQUEST_CAMERA
        else -> CallPermissionAction.EXECUTE_NOW
    }
}

private sealed interface PendingOutgoingCall {
    val video: Boolean

    data class Direct(
        val peerId: String,
        val peerName: String,
        override val video: Boolean,
    ) : PendingOutgoingCall

    data class StartGroup(
        val groupId: String,
        val groupName: String,
        val memberIds: List<String>,
        override val video: Boolean,
    ) : PendingOutgoingCall

    data class JoinGroup(
        val groupId: String,
        val callId: String,
        val memberIds: List<String>,
        override val video: Boolean,
    ) : PendingOutgoingCall
}

internal enum class NotificationPermissionUiState {
    Hidden,
    Rationale,
    PermanentlyDenied,
}

internal object NotificationPermissionPolicy {
    fun resolveUiState(
        sdkInt: Int,
        hasPermission: Boolean,
        splashSettled: Boolean,
        dismissed: Boolean,
        hasPromptedBefore: Boolean,
        shouldShowRationale: Boolean,
        hasActiveCall: Boolean,
        hasActiveShare: Boolean,
        inConversation: Boolean,
    ): NotificationPermissionUiState {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU || hasPermission || !splashSettled || dismissed) {
            return NotificationPermissionUiState.Hidden
        }
        if (hasActiveCall || hasActiveShare || inConversation) {
            return NotificationPermissionUiState.Hidden
        }
        return if (hasPromptedBefore && !shouldShowRationale) {
            NotificationPermissionUiState.PermanentlyDenied
        } else {
            NotificationPermissionUiState.Rationale
        }
    }
}

@Composable
private fun NotificationPermissionBannerHost(
    modifier: Modifier,
    splashSettled: Boolean,
    destination: FlashDestination,
    hasNotificationPermissionFlow: MutableStateFlow<Boolean>,
    notificationPromptedBeforeFlow: MutableStateFlow<Boolean>,
    notificationBannerDismissedFlow: MutableStateFlow<Boolean>,
    shouldShowNotificationRationaleFlow: MutableStateFlow<Boolean>,
    pendingShareFlow: MutableStateFlow<PendingSharePayload?>,
    callStateFlow: kotlinx.coroutines.flow.StateFlow<FlashCallUiState?>,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val hasPermission by hasNotificationPermissionFlow.collectAsStateWithLifecycle()
    val promptedBefore by notificationPromptedBeforeFlow.collectAsStateWithLifecycle()
    val dismissed by notificationBannerDismissedFlow.collectAsStateWithLifecycle()
    val showRationale by shouldShowNotificationRationaleFlow.collectAsStateWithLifecycle()
    val activeShare by pendingShareFlow.collectAsStateWithLifecycle()
    val activeCall by callStateFlow.collectAsStateWithLifecycle()

    val uiState = NotificationPermissionPolicy.resolveUiState(
        sdkInt = Build.VERSION.SDK_INT,
        hasPermission = hasPermission,
        splashSettled = splashSettled,
        dismissed = dismissed,
        hasPromptedBefore = promptedBefore,
        shouldShowRationale = showRationale,
        hasActiveCall = activeCall != null,
        hasActiveShare = activeShare != null,
        inConversation = destination == FlashDestination.Conversation,
    )

    val showBanner = uiState != NotificationPermissionUiState.Hidden
    Column(modifier = modifier) {
        if (showBanner) {
            NotificationPermissionBanner(
                uiState = uiState,
                onPrimaryAction = {
                    if (uiState == NotificationPermissionUiState.PermanentlyDenied) {
                        onOpenSettings()
                    } else {
                        onRequestPermission()
                    }
                },
                onDismiss = onDismiss,
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (showBanner) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier),
            content = content,
        )
    }
}

@Composable
private fun NotificationPermissionBanner(
    uiState: NotificationPermissionUiState,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = FlashTheme.colors
    val typography = FlashTheme.typography
    val isSettingsFallback = uiState == NotificationPermissionUiState.PermanentlyDenied
    val title = if (isSettingsFallback) {
        "Notifications are turned off"
    } else {
        "Allow notifications"
    }
    val body = if (isSettingsFallback) {
        "Open system settings so Flash can alert you for incoming calls, messages, and transfers."
    } else {
        "Get alerts when someone messages, calls, or sends you a file."
    }
    val primaryLabel = if (isSettingsFallback) "Open Settings" else "Allow"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.backgroundSurfaceSubtle)
            .statusBarsPadding()
            .padding(horizontal = FlashSpacing.space16, vertical = FlashSpacing.space12)
            .clip(FlashShapes.attachment)
            .background(colors.backgroundSurface)
            .border(FlashDimensions.borderHairline, colors.borderSubtle, FlashShapes.attachment)
            .padding(FlashSpacing.space12),
        verticalArrangement = Arrangement.spacedBy(FlashSpacing.space8),
    ) {
        FlashText(
            text = title,
            style = typography.bodyEmphasis,
            color = colors.textPrimary,
        )
        FlashText(
            text = body,
            style = typography.captionDefault,
            color = colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .heightIn(min = FlashDimensions.minTouchTarget)
                    .clip(FlashShapes.button)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = FlashSpacing.space12)
                    .semantics { role = Role.Button },
                contentAlignment = Alignment.Center,
            ) {
                FlashText(
                    text = "Not now",
                    style = typography.captionEmphasis,
                    color = colors.textSecondary,
                )
            }
            Spacer(Modifier.width(FlashSpacing.space8))
            Box(
                modifier = Modifier
                    .heightIn(min = FlashDimensions.minTouchTarget)
                    .clip(FlashShapes.button)
                    .background(colors.accentFill)
                    .clickable(onClick = onPrimaryAction)
                    .padding(horizontal = FlashSpacing.space16)
                    .semantics { role = Role.Button },
                contentAlignment = Alignment.Center,
            ) {
                FlashText(
                    text = primaryLabel,
                    style = typography.captionEmphasis,
                    color = colors.onAccentFill,
                )
            }
        }
    }
}

/** Maps Hub [DeviceNameSyncState] onto the Settings UI [FlashDeviceNameSyncStatus]. */
internal fun DeviceNameSyncState?.toFlashDeviceNameSyncStatus(): FlashDeviceNameSyncStatus = when (this) {
    DeviceNameSyncState.QUEUED -> FlashDeviceNameSyncStatus.QUEUED
    DeviceNameSyncState.ADMIN_LOCKED -> FlashDeviceNameSyncStatus.ADMIN_LOCKED
    DeviceNameSyncState.IDLE, null -> FlashDeviceNameSyncStatus.IDLE
}

/** Whether the cached hub ICE configuration offers a TURN relay (`turn:`/`turns:`). */
private fun com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto?.hasTurnRelay(): Boolean =
    this?.iceServers.orEmpty().any { server ->
        server.urls.any { url ->
            url.startsWith("turn:", ignoreCase = true) || url.startsWith("turns:", ignoreCase = true)
        }
    }

/**
 * Reads at most [FlashThemePresetCodec.MAX_BYTES] of a picked `.flashtheme` file.
 *
 * Null means "too large or unreadable"; the codec still validates the text afterwards. Reading is
 * bounded so a multi-gigabyte pick cannot be loaded into memory just to be rejected.
 */
private fun readThemeDocument(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(FlashThemePresetCodec.MAX_BYTES + 1)
            var total = 0
            while (total < buffer.size) {
                val read = input.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
            if (total > FlashThemePresetCodec.MAX_BYTES) null else buffer.decodeToString(0, total)
        }
    }.getOrNull()

/**
 * Formats an honest post-resolution batch send toast (ERROR-1117), distinguishing queued items
 * from early failures (empty/unreadable files) and pointing to Transfers when any item failed.
 */
private fun formatAndroidBatchSendToast(
    prefix: String,
    queuedCount: Int,
    failedCount: Int,
    totalItems: Int,
    singleItemName: String?,
    sentText: Boolean,
    recipientName: String,
): String = when {
    totalItems == 0 && sentText -> "${prefix}Sent message to $recipientName"
    failedCount == 0 -> {
        val label = if (queuedCount == 1) singleItemName ?: "1 file" else "$queuedCount files"
        "${prefix}Sending $label to $recipientName"
    }
    queuedCount == 0 && sentText -> {
        val failedLabel = if (failedCount == 1) "1 file" else "$failedCount files"
        "${prefix}Sent message to $recipientName; couldn't send $failedLabel (see Transfers)"
    }
    queuedCount == 0 -> {
        val failedLabel = if (failedCount == 1) "file" else "$failedCount files"
        "${prefix}Couldn't send $failedLabel — check Transfers"
    }
    else -> {
        val failedLabel = if (failedCount == 1) "1 failed" else "$failedCount failed"
        "${prefix}Queued $queuedCount of $totalItems files for $recipientName ($failedLabel — see Transfers)"
    }
}
