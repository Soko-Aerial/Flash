@file:OptIn(FlashInternalApi::class)

package com.transfer.flash.core.enterprise

import com.transfer.flash.core.enterprise.files.HubFilesApi
import com.transfer.flash.core.enterprise.files.RealHubFilesApi
import com.transfer.flash.core.common.annotation.FlashInternalApi
import com.transfer.flash.core.common.logging.FlashProbe
import com.transfer.flash.core.common.result.FlashError
import com.transfer.flash.core.common.result.FlashResult
import com.transfer.flash.core.common.result.runSuspendCatching
import com.transfer.flash.core.common.time.SystemTimeSource
import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.core.hubprotocol.HubNames
import com.transfer.flash.core.hubprotocol.certs.EnrollmentInvite
import com.transfer.flash.core.hubprotocol.rest.HubIceConfigDto
import com.transfer.flash.core.hubprotocol.rest.MeDto
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveRequest
import com.transfer.flash.core.hubprotocol.rest.SfuLeaveResponse
import com.transfer.flash.core.hubprotocol.rest.SfuPublishRequest
import com.transfer.flash.core.hubprotocol.rest.SfuPublishResponse
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuRenegotiateResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSessionCreateResponse
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuSubscribeResponse
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeRequest
import com.transfer.flash.core.hubprotocol.rest.SfuUnsubscribeResponse
import com.transfer.flash.core.enterprise.announcements.HubAnnouncementsApi
import com.transfer.flash.core.enterprise.announcements.RealHubAnnouncementsApi
import com.transfer.flash.core.enterprise.relay.FlashRelayClient
import com.transfer.flash.core.enterprise.relay.RelayFailureKind
import com.transfer.flash.core.enterprise.relay.RelayIdentity
import com.transfer.flash.core.enterprise.relay.withRelayLock
import com.transfer.flash.core.security.crypto.FlashCrypto
import com.transfer.flash.core.security.enterprise.EnrollmentCredentials
import com.transfer.flash.core.security.enterprise.EnterpriseTrustStore
import com.transfer.flash.core.security.enterprise.HubClientAuth
import com.transfer.flash.core.security.enterprise.HubSealingKeyStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/** How an unenrol ended on this device. The device is always signed out locally unless it is [STORAGE_FAILED]. */
@FlashInternalApi
public enum class UnenrolResult {
    /** The hub removed the device and the local settings are cleared. */
    DONE,

    /** Cleared here; the hub could not be reached and will be told as soon as it can (see [HubStatus.pendingUnenrol]). */
    DONE_HUB_NOT_TOLD,

    /** Cleared here; the hub refused to confirm (the certificate was already invalid there). Nothing will be retried. */
    DONE_HUB_REFUSED,

    /** The local organisation settings could not be cleared, so the device is still enrolled. */
    STORAGE_FAILED,
}

/** Sync state of this device's display name with the enrolled Hub, for Settings UI. */
@FlashInternalApi
public enum class DeviceNameSyncState {
    /** Not enrolled, or the Hub holds the current local name. */
    IDLE,

    /** A local rename is queued and will be sent when the Hub is reachable. */
    QUEUED,

    /** An administrator locked this device's display name on the Hub. */
    ADMIN_LOCKED,
}

/**
 * The one object both hosts use for everything about the organisation hub (CLI-01, -07, -08, -09, -12, -13).
 *
 * It owns the pieces that used to be created ad hoc per tap and per host:
 * - one shared [HttpClient] (closed by [shutdown]),
 * - the authenticated [session] (bearer, renewal, unenrol, revocations),
 * - the REST [directory] client and the [peers] cache that decides whether a hub sender is a known colleague,
 * - the [relay] client, started and stopped from the stored credentials and re-pointed when the hub address changes,
 * - the live [status] the Settings screen shows.
 *
 * Revocation: a `FLASH_REVOKED` frame alone never wipes anything. The hub's signed list ([HubSession.fetchRevocations],
 * verified against the root key from enrolment) must list this certificate; then the credentials are cleared, the
 * linked groups are remembered for a later re-enrolment and [HubStatus.state] stays [HubLinkState.REVOKED] until the
 * user dismisses it ([dismissRevokedNotice]) or enrols again. An unconfirmed revoke keeps the credentials, stops the
 * retrying and waits for [retryNow].
 */
@FlashInternalApi
public class EnterpriseHub(
    public val deviceId: String,
    private val friendlyNameProvider: () -> String,
    private val crypto: FlashCrypto,
    public val trustStore: EnterpriseTrustStore,
    private val scope: CoroutineScope,
    private val httpClient: HttpClient = EnterpriseEnrollmentClient.createDefaultClient(),
    /** True when this object created [httpClient] (or was handed it to manage): [shutdown] closes it. */
    private val ownsHttpClient: Boolean = true,
    /** Debug-only: allow a cleartext hub on a trusted network. Release builds keep the default. */
    private val allowCleartext: () -> Boolean = { false },
    private val clock: () -> Long = { SystemTimeSource.nowMs() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * Where this device keeps its own end-to-end sealing key (ADR-126). Null (previews, old tests) means the device
     * neither makes nor publishes one, and sealing stays dormant exactly as before.
     */
    sealingKeyStore: HubSealingKeyStore? = null,
    /** Builds the relay client; tests pass one with a fake transport. */
    relayFactory: ((identityProvider: () -> RelayIdentity?) -> FlashRelayClient)? = null,
    /**
     * How often the hub is asked which colleagues are online (see [hubOnlineDeviceIds]). Presence is a poll because the
     * hub serves it over REST and has no presence push. `0` disables the poll (nothing subscribes anyway in a test).
     */
    private val hubPresencePollMs: Long = HubPresenceDefaults.POLL_MS,
    /** How often the status clock ticks and maintenance (renewal, pending unenrol) is considered. */
    private val tickMs: Long = 60_000L,
    /** Minimum time between two maintenance rounds. */
    private val maintenanceEveryMs: Long = 5L * 60L * 1000L,
    /** Jitter before the first re-authentication after a refused token ([HubSession]); tests pass `{ 0L }`. */
    reauthJitterMs: (() -> Long)? = null,
    /** Initial retry backoff when `/api/v1/calls/ice-config` fails transiently while the Hub session is ready. */
    private val callIceRetryInitialMs: Long = 2_000L,
    /** Maximum retry backoff when `/api/v1/calls/ice-config` stays unavailable or disabled. */
    private val callIceRetryMaxMs: Long = 60_000L,
    /** Consecutive unreadable Hub presence polls before clearing cached [hubOnlinePeerIds]. */
    private val maxConsecutivePresenceFailures: Int = DEFAULT_MAX_PRESENCE_FAILURES,
    /** Invoked when the Hub reports an admin-locked display name so the host can adopt it without re-sending. */
    private val onAdminLockedName: ((String) -> Unit)? = null,
) {
    /** Compatibility constructor taking a fixed [friendlyName] string. */
    public constructor(
        deviceId: String,
        friendlyName: String,
        crypto: FlashCrypto,
        trustStore: EnterpriseTrustStore,
        scope: CoroutineScope,
        httpClient: HttpClient = EnterpriseEnrollmentClient.createDefaultClient(),
        ownsHttpClient: Boolean = true,
        allowCleartext: () -> Boolean = { false },
        clock: () -> Long = { SystemTimeSource.nowMs() },
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        sealingKeyStore: HubSealingKeyStore? = null,
        relayFactory: ((identityProvider: () -> RelayIdentity?) -> FlashRelayClient)? = null,
        hubPresencePollMs: Long = HubPresenceDefaults.POLL_MS,
        tickMs: Long = 60_000L,
        maintenanceEveryMs: Long = 5L * 60L * 1000L,
        reauthJitterMs: (() -> Long)? = null,
        callIceRetryInitialMs: Long = 2_000L,
        callIceRetryMaxMs: Long = 60_000L,
        maxConsecutivePresenceFailures: Int = DEFAULT_MAX_PRESENCE_FAILURES,
        onAdminLockedName: ((String) -> Unit)? = null,
    ) : this(
        deviceId = deviceId,
        friendlyNameProvider = { friendlyName },
        crypto = crypto,
        trustStore = trustStore,
        scope = scope,
        httpClient = httpClient,
        ownsHttpClient = ownsHttpClient,
        allowCleartext = allowCleartext,
        clock = clock,
        ioDispatcher = ioDispatcher,
        sealingKeyStore = sealingKeyStore,
        relayFactory = relayFactory,
        hubPresencePollMs = hubPresencePollMs,
        tickMs = tickMs,
        maintenanceEveryMs = maintenanceEveryMs,
        reauthJitterMs = reauthJitterMs,
        callIceRetryInitialMs = callIceRetryInitialMs,
        callIceRetryMaxMs = callIceRetryMaxMs,
        maxConsecutivePresenceFailures = maxConsecutivePresenceFailures,
        onAdminLockedName = onAdminLockedName,
    )
    public val session: HubSession = if (reauthJitterMs == null) {
        HubSession(httpClient, { trustStore.credentials.value }, crypto, trustStore, ioDispatcher, clock, allowCleartext)
    } else {
        HubSession(httpClient, { trustStore.credentials.value }, crypto, trustStore, ioDispatcher, clock, allowCleartext, reauthJitterMs)
    }

    public val directory: EnterpriseDirectoryClient = EnterpriseDirectoryClient(
        httpClient = httpClient,
        ioDispatcher = ioDispatcher,
        bearerSource = session,
        pinnedHubUrl = { trustStore.credentials.value?.hubUrl },
        allowCleartext = allowCleartext,
        expectedServerId = { trustStore.credentials.value?.rootFingerprint },
    )

    public val announcements: HubAnnouncementsApi = RealHubAnnouncementsApi(
        httpClient = httpClient,
        ioDispatcher = ioDispatcher,
        bearerSource = session,
        pinnedHubUrl = { trustStore.credentials.value?.hubUrl },
        allowCleartext = allowCleartext,
    )

    /** The sealed-file routes (ADR-215); the engine `HubFileTransfers` runs on top of it. */
    public val files: HubFilesApi = RealHubFilesApi(
        httpClient = httpClient,
        ioDispatcher = ioDispatcher,
        bearerSource = session,
        pinnedHubUrl = { trustStore.credentials.value?.hubUrl },
        allowCleartext = allowCleartext,
    )

    public val peers: HubPeerDirectory = HubPeerDirectory(
        directory = directory,
        hubUrl = { trustStore.credentials.value?.hubUrl },
        clock = clock,
        departmentId = { trustStore.credentials.value?.department.orEmpty() },
    )

    /** The lifecycle of this device's sealing key: made on first enrol, published after enrol and renewal, wiped on leave. */
    public val sealingKeys: HubSealingKeyManager? = sealingKeyStore?.let { store ->
        HubSealingKeyManager(
            deviceId = deviceId,
            crypto = crypto,
            store = store,
            api = directory,
            hubUrl = { trustStore.credentials.value?.hubUrl?.takeIf { HubUrlPolicy.check(it, allowCleartext()) == HubUrlPolicy.Verdict.OK } },
            ioDispatcher = ioDispatcher,
        )
    }

    private val enrollment = EnterpriseEnrollmentClient(httpClient, trustStore, ioDispatcher, allowCleartext, clock)

    private val identityProvider: () -> RelayIdentity? = {
        trustStore.credentials.value
            ?.takeIf { HubUrlPolicy.check(it.hubUrl, allowCleartext()) == HubUrlPolicy.Verdict.OK }
            ?.let { RelayIdentity.from(it, friendlyNameProvider, crypto) }
    }

    public val relay: FlashRelayClient = relayFactory?.invoke(identityProvider) ?: FlashRelayClient(
        deviceId = deviceId,
        friendlyNameProvider = friendlyNameProvider,
        hubUrl = trustStore.credentials.value?.hubUrl.orEmpty(),
        identityProvider = identityProvider,
    )

    /**
     * Guards all pending-name state ([nameSeq], [namePutInFlight], [nameFailures], [nameUnsupportedUntilRestart],
     * [lastHubConfirmedName], and trust-store name/lock writes) so concurrent renames and in-flight PUT completions
     * stay strictly ordered (D7, §5.2).
     */
    private val nameStateLock = Any()
    private var nameSeq: Long = 0L
    private var namePutInFlight: Boolean = false
    private var nameFailures: Int = 0
    private var nameUnsupportedUntilRestart: Boolean = false
    private var lastHubConfirmedName: String? =
        if (trustStore.getPendingDeviceName() == null) HubNames.clean(friendlyNameProvider()) else null
    private val nameWake = Channel<Unit>(Channel.CONFLATED)

    private val _deviceNameSyncState = MutableStateFlow(deriveInitialNameSyncState())

    /** Live sync state for this device's display name on the Hub (Settings UI). */
    public val deviceNameSyncState: StateFlow<DeviceNameSyncState> = _deviceNameSyncState.asStateFlow()

    private fun deriveInitialNameSyncState(): DeviceNameSyncState {
        if (!trustStore.isEnrolled) return DeviceNameSyncState.IDLE
        if (trustStore.isDeviceNameLocked()) return DeviceNameSyncState.ADMIN_LOCKED
        if (trustStore.getPendingDeviceName() != null) return DeviceNameSyncState.QUEUED
        return DeviceNameSyncState.IDLE
    }

    private val revokedNotice = MutableStateFlow(false)
    private val addressRefused = MutableStateFlow(false)
    private val nowTick = MutableStateFlow(clock())
    private val maintenanceLock = Mutex()
    private var lastMaintenanceMs: Long = Long.MIN_VALUE
    private var jobs: List<Job> = emptyList()

    private val hubOnline = MutableStateFlow<Set<String>>(emptySet())
    private val _callIceConfig = MutableStateFlow<HubIceConfigDto?>(null)
    private val callIceRefreshLock = Mutex()
    @Volatile private var callIceFetchedAtMs: Long = 0L

    /** Bumped by every completed fetch attempt (success or failure), under [callIceRefreshLock]. */
    @Volatile private var callIceRefreshGeneration: Long = 0L

    /** HR9: Last Hub-provided STUN/TURN configuration fetched for off-LAN calling (null when unconfigured or offline). */
    public val callIceConfig: StateFlow<HubIceConfigDto?> = _callIceConfig.asStateFlow()

    /** Returns the cached ICE config only while within its TTL, or null if absent or expired. */
    public fun validCallIceConfig(nowMs: Long = clock()): HubIceConfigDto? {
        val cfg = _callIceConfig.value ?: return null
        val fetchedAt = callIceFetchedAtMs
        if (fetchedAt <= 0L) return null
        val ttlMs = cfg.ttlSeconds * 1000L
        if (ttlMs > 0L && (nowMs - fetchedAt) >= ttlMs) return null
        return cfg
    }

    /** Returns an unexpired ICE config, proactively refreshing when past 75% of TTL or when missing. */
    public suspend fun ensureFreshCallIceConfig(): HubIceConfigDto? {
        // Read before deciding: a refresh that completes while this caller waits for the lock answers it
        // too (ADR-381). A group call resolves its members concurrently, and with the hub unreachable each
        // member used to pay its own network timeout, one after another.
        val observedGeneration = callIceRefreshGeneration
        val now = clock()
        val current = _callIceConfig.value
        val fetchedAt = callIceFetchedAtMs
        val ttlMs = (current?.ttlSeconds ?: 0L) * 1000L
        val needsRefresh = current == null ||
            !current.offLanCallingSupported ||
            current.iceServers.isEmpty() ||
            fetchedAt <= 0L ||
            (ttlMs > 0L && (now - fetchedAt) >= (ttlMs * 3L) / 4L)
        if (!needsRefresh) return current
        callIceRefreshLock.withLock {
            if (callIceRefreshGeneration == observedGeneration) fetchCallIceConfigLocked()
        }
        return validCallIceConfig(clock())
    }

    /** HR9: Refreshes [callIceConfig] from `/api/v1/calls/ice-config`. */
    public suspend fun refreshCallIceConfig(): HubIceConfigDto? = callIceRefreshLock.withLock {
        fetchCallIceConfigLocked()
    }

    /** Stream C (C3, ADR-398): true when the enrolled hub's latest ICE config advertised `sfuSupported = true`. */
    public val sfuSupported: Boolean
        get() = validCallIceConfig(clock())?.sfuSupported == true

    /** Stream C (C3, ADR-398): `POST /api/v1/calls/{callId}/sfu/session`. */
    public suspend fun sfuCreateSession(
        callId: String,
        request: SfuSessionCreateRequest,
    ): HubSfuHttpResult<SfuSessionCreateResponse> = session.sfuCreateSession(callId, request)

    /** Stream C (C3, ADR-398): `POST /api/v1/calls/{callId}/sfu/publish`. */
    public suspend fun sfuPublish(
        callId: String,
        request: SfuPublishRequest,
    ): HubSfuHttpResult<SfuPublishResponse> = session.sfuPublish(callId, request)

    /** Stream C (C3, ADR-398): `POST /api/v1/calls/{callId}/sfu/subscribe`. */
    public suspend fun sfuSubscribe(
        callId: String,
        request: SfuSubscribeRequest,
    ): HubSfuHttpResult<SfuSubscribeResponse> = session.sfuSubscribe(callId, request)

    /** Stream C (C3, ADR-398): `PUT /api/v1/calls/{callId}/sfu/renegotiate`. */
    public suspend fun sfuRenegotiate(
        callId: String,
        request: SfuRenegotiateRequest,
    ): HubSfuHttpResult<SfuRenegotiateResponse> = session.sfuRenegotiate(callId, request)

    /** Stream C (C3, ADR-398): `POST /api/v1/calls/{callId}/sfu/unsubscribe`. */
    public suspend fun sfuUnsubscribe(
        callId: String,
        request: SfuUnsubscribeRequest,
    ): HubSfuHttpResult<SfuUnsubscribeResponse> = session.sfuUnsubscribe(callId, request)

    /** Stream C (C3, ADR-398): `POST /api/v1/calls/{callId}/sfu/leave`. */
    public suspend fun sfuLeave(
        callId: String,
        request: SfuLeaveRequest = SfuLeaveRequest(),
    ): HubSfuHttpResult<SfuLeaveResponse> = session.sfuLeave(callId, request)

    /** One fetch attempt; the caller holds [callIceRefreshLock]. */
    private suspend fun fetchCallIceConfigLocked(): HubIceConfigDto? {
        try {
            return fetchCallIceConfigAttempt()
        } finally {
            callIceRefreshGeneration++
        }
    }

    private suspend fun fetchCallIceConfigAttempt(): HubIceConfigDto? {
        val fetched = runSuspendCatching { session.fetchCallIceConfig() }.getOrNull()
        if (fetched != null) {
            callIceFetchedAtMs = clock()
            _callIceConfig.value = fetched
            return fetched
        }
        if (validCallIceConfig(clock()) == null) {
            callIceFetchedAtMs = 0L
            _callIceConfig.value = null
        }
        return null
    }

    /**
     * Device ids the hub reports as **online** for the listing this device may see — i.e. colleagues that currently hold
     * a live relay session on the organisation hub, so a chat with them works even when no LAN path exists. Empty while
     * unenrolled, while the hub cannot be read, or before the first poll. Refreshed every [hubPresencePollMs].
     *
     * A failed round keeps the previous answer (it means "we learned nothing", not "nobody is online").
     */
    public val hubOnlinePeerIds: StateFlow<Set<String>> = hubOnline.asStateFlow()

    private val _status = MutableStateFlow(computeStatus())

    /** Live link state for Settings, banners and the connection detail sheet. */
    public val status: StateFlow<HubStatus> = _status.asStateFlow()

    /** Starts watching the credentials, the relay and the clock. Safe to call twice. */
    public fun start() {
        if (jobs.any { it.isActive }) return
        val credentialJob = scope.launch {
            trustStore.credentials.collect { creds -> applyCredentials(creds) }
        }
        val statusJob = combine(
            listOf(
                trustStore.credentials, relay.state, relay.failure, session.authFailure, session.renewalFailure,
                relay.nextRetryAtMs, relay.lastConnectedAtMs, revokedNotice, trustStore.pendingUnenrol,
                trustStore.storageError, nowTick, addressRefused,
            ),
        ) { }.onEach { _status.value = computeStatus() }.launchIn(scope)
        val revokeJob = scope.launch {
            relay.failure.collect { failure ->
                if (failure?.kind == RelayFailureKind.REVOKED) confirmRevocation()
            }
        }
        val tickJob = scope.launch {
            while (isActive) {
                nowTick.value = clock()
                maintenanceOnce()
                delay(tickMs)
            }
        }
        val sealingJob = sealingKeys?.let { keys -> scope.launch { keepSealingKeyPublished(keys) } }
        val iceJob = scope.launch {
            combine(trustStore.credentials, relay.state.map { it.canSend }.distinctUntilChanged()) { creds, canSend ->
                creds != null && canSend
            }.distinctUntilChanged().collectLatest { ready ->
                if (!ready) {
                    callIceFetchedAtMs = 0L
                    _callIceConfig.value = null
                    return@collectLatest
                }
                var retryDelayMs = callIceRetryInitialMs.coerceAtLeast(10L)
                while (currentCoroutineContext().isActive) {
                    val cfg = refreshCallIceConfig()
                    val waitMs = when {
                        cfg == null -> {
                            val currentDelay = retryDelayMs
                            retryDelayMs = (retryDelayMs * 2L).coerceAtMost(callIceRetryMaxMs.coerceAtLeast(currentDelay))
                            currentDelay
                        }
                        !cfg.offLanCallingSupported || cfg.iceServers.isEmpty() -> {
                            retryDelayMs = callIceRetryInitialMs.coerceAtLeast(10L)
                            callIceRetryMaxMs.coerceAtLeast(100L)
                        }
                        else -> {
                            retryDelayMs = callIceRetryInitialMs.coerceAtLeast(10L)
                            val ttlMs = cfg.ttlSeconds * 1000L
                            if (ttlMs > 0L) (ttlMs / 2L).coerceAtLeast(50L) else callIceRetryMaxMs.coerceAtLeast(100L)
                        }
                    }
                    delay(waitMs)
                }
            }
        }
        val presenceJob = if (hubPresencePollMs > 0) scope.launch { pollHubPresence() } else null
        val nameSyncJob = scope.launch { runNameSyncLoop() }
        val nameConnectJob = scope.launch {
            relay.state.map { it.canSend }.distinctUntilChanged().collect { canSend ->
                if (canSend) {
                    withRelayLock(nameStateLock) {
                        nameFailures = 0
                        if (!nameUnsupportedUntilRestart && trustStore.getPendingDeviceName() != null) {
                            nameWake.trySend(Unit)
                        }
                    }
                    syncDeviceNameFromHub()
                }
            }
        }
        jobs = listOfNotNull(
            credentialJob, statusJob, revokeJob, tickJob, sealingJob, iceJob, presenceJob,
            nameSyncJob, nameConnectJob,
        )
    }

    /**
     * Keeps [hubOnlinePeerIds] fresh: ask the hub, tolerate brief transient failures without blinking
     * colleagues offline, and clear stale Hub presence after [maxConsecutivePresenceFailures]
     * consecutive failed rounds. Stops while unenrolled (and clears, so a signed-out device claims
     * nobody is online through an organisation it left).
     */
    private suspend fun pollHubPresence() {
        var consecutiveFailures = 0
        var lastReadOnlineIds: Set<String>? = null
        var lastEmittedResult: String? = null
        var lastEmittedCount = -1
        var lastEmittedAtMs = Long.MIN_VALUE
        val failureLimit = maxConsecutivePresenceFailures.coerceAtLeast(1)
        while (currentCoroutineContext().isActive) {
            val credentials = trustStore.credentials.value
            if (credentials == null) {
                consecutiveFailures = 0
                lastReadOnlineIds = null
                lastEmittedResult = null
                lastEmittedCount = -1
                lastEmittedAtMs = Long.MIN_VALUE
                if (hubOnline.value.isNotEmpty()) hubOnline.value = emptySet()
            } else {
                val ids = hubOnlineDeviceIds(directory, credentials.hubUrl)
                if (ids != null) {
                    consecutiveFailures = 0
                    val previousRead = lastReadOnlineIds
                    lastReadOnlineIds = ids
                    if (ids != hubOnline.value) hubOnline.value = ids
                    if (previousRead != null && ids != previousRead) {
                        val changedIds = (ids - previousRead) + (previousRead - ids)
                        // F-09 (review 2026-12-17): refresh in parallel, at most four at a time, so a whole organisation
                        // returning from a network blip does not hold the poll loop for one lookup per person.
                        val cached = changedIds.filter { peers.isCached(it) }
                        if (cached.isNotEmpty()) {
                            val gate = kotlinx.coroutines.sync.Semaphore(PRESENCE_REFRESH_PARALLELISM)
                            kotlinx.coroutines.coroutineScope {
                                cached.forEach { id -> launch { gate.withPermit { peers.refresh(id) } } }
                            }
                        }
                    }
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures >= failureLimit && hubOnline.value.isNotEmpty()) {
                        hubOnline.value = emptySet()
                    }
                }
                // ADR-229 / ERROR-1114: emit immediately on any state or count change, plus a
                // 5-minute heartbeat, so routine 15-second polls do not crowd out actionable logs.
                val result = if (ids == null) "unreadable" else "read"
                val count = ids?.size ?: hubOnline.value.size
                val nowMs = clock()
                val shouldEmit = result != lastEmittedResult ||
                    count != lastEmittedCount ||
                    lastEmittedAtMs == Long.MIN_VALUE ||
                    (nowMs - lastEmittedAtMs) >= PRESENCE_PROBE_HEARTBEAT_MS
                if (shouldEmit) {
                    lastEmittedResult = result
                    lastEmittedCount = count
                    lastEmittedAtMs = nowMs
                    FlashProbe.emit(
                        "hub.online",
                        "result" to result,
                        "count" to count,
                    )
                }
            }
            delay(hubPresencePollMs)
        }
    }

    /**
     * Publishes the sealing key whenever the device is enrolled and the hub does not hold it yet: after enrolment, after
     * a certificate renewal (new credentials), after a restart, and again when the relay comes online. A failed round
     * waits as long as [HubSealingPublishOutcome.retryAfterMs] says; any new trigger starts a round at once.
     */
    private suspend fun keepSealingKeyPublished(keys: HubSealingKeyManager) {
        var publishedFor: EnrollmentCredentials? = null
        combine(trustStore.credentials, relay.state.map { it.canSend }.distinctUntilChanged()) { creds, online -> creds to online }
            .collectLatest { (creds, _) ->
                if (creds == null) {
                    publishedFor = null
                    return@collectLatest
                }
                if (publishedFor == creds) return@collectLatest
                while (currentCoroutineContext().isActive) {
                    val outcome = runSuspendCatching { keys.ensurePublished() }.getOrNull()
                        ?: HubSealingPublishOutcome(done = false, retryAfterMs = HubSealingKeyManager.STORAGE_RETRY_MS)
                    if (outcome.done) {
                        publishedFor = creds
                        break
                    }
                    delay(outcome.retryAfterMs)
                }
            }
    }

    /** Stops the relay and the watchers and closes the shared HTTP client (when owned). */
    public fun shutdown() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        relay.stop()
        if (ownsHttpClient) runCatching { httpClient.close() }
    }

    private fun applyCredentials(creds: EnrollmentCredentials?) {
        if (creds == null) {
            addressRefused.value = false
            hubOnline.value = emptySet()
            callIceFetchedAtMs = 0L
            _callIceConfig.value = null
            withRelayLock(nameStateLock) {
                _deviceNameSyncState.value = DeviceNameSyncState.IDLE
            }
            relay.stop()
            return
        }
        if (HubUrlPolicy.check(creds.hubUrl, allowCleartext()) != HubUrlPolicy.Verdict.OK) {
            // A stored address that is not acceptable (an old plaintext enrolment): never dial it.
            addressRefused.value = true
            hubOnline.value = emptySet()
            relay.stop()
            return
        }
        addressRefused.value = false
        withRelayLock(nameStateLock) {
            _deviceNameSyncState.value = deriveInitialNameSyncState()
            if (!nameUnsupportedUntilRestart && trustStore.getPendingDeviceName() != null) {
                nameWake.trySend(Unit)
            }
        }
        relay.hubUrl = creds.hubUrl
        relay.start()
    }

    /**
     * Redeems an invite (the whole verified enrolment, one atomic save). On success the live session state is reset
     * and the relay connects straight away.
     */
    public suspend fun enroll(invite: EnrollmentInvite): EnrollmentOutcome {
        val before = trustStore.credentials.value
        val rawName = friendlyNameProvider()
        val enrollName = HubNames.clean(rawName) ?: rawName.take(HubContract.MAX_NAME_LENGTH)
        val outcome = enrollment.enroll(invite, deviceId, enrollName, crypto)
        if (outcome is EnrollmentOutcome.Enrolled) {
            val orgChanged = before != null &&
                !before.rootFingerprint.equals(outcome.credentials.rootFingerprint, ignoreCase = true)
            // A key published to one organisation is never carried over to another.
            if (orgChanged) {
                sealingKeys?.forget(tellHub = false)
            }
            withRelayLock(nameStateLock) {
                if (orgChanged) {
                    nameSeq++
                    trustStore.setPendingDeviceName(null)
                    trustStore.setDeviceNameLocked(false)
                    lastHubConfirmedName = HubNames.clean(enrollName)
                } else if (trustStore.getPendingDeviceName() == null) {
                    lastHubConfirmedName = HubNames.clean(enrollName)
                }
                nameUnsupportedUntilRestart = false
                nameFailures = 0
                _deviceNameSyncState.value = deriveInitialNameSyncState()
                if (trustStore.getPendingDeviceName() != null) {
                    nameWake.trySend(Unit)
                }
            }
            revokedNotice.value = false
            session.invalidate()
            peers.invalidate()
            applyCredentials(outcome.credentials)
            relay.retryNow()
            nowTick.value = clock()
        }
        return outcome
    }

    /**
     * Signs this device out of the organisation. The hub is told (best effort; offline keeps a pending notice that is
     * retried), then the credentials are cleared in one atomic write and the groups that were linked are remembered
     * ([EnterpriseTrustStore.previousHubLinks]) for a later re-enrolment with the same organisation.
     */
    public suspend fun unenrol(): UnenrolResult {
        val creds = trustStore.credentials.value ?: return UnenrolResult.DONE
        // Ask the hub to forget the sealing key while the sign-in still works (the hub also drops it when it removes the
        // device; this only keeps it from being served in between). Best effort and bounded.
        sealingKeys?.let { keys -> withTimeoutOrNull(WITHDRAW_TIMEOUT_MS) { keys.withdraw() } }
        val told = session.unenroll()
        val result = when (told) {
            UnenrollOutcome.CONFIRMED -> UnenrolResult.DONE
            UnenrollOutcome.UNREACHABLE -> UnenrolResult.DONE_HUB_NOT_TOLD
            UnenrollOutcome.REFUSED -> UnenrolResult.DONE_HUB_REFUSED
        }
        if (told == UnenrollOutcome.UNREACHABLE) {
            // Keep the notice BEFORE clearing, so a crash in between cannot lose the intention.
            runSuspendCatching { trustStore.savePendingUnenrol(creds) }
        }
        val cleared = runSuspendCatching { trustStore.clearCredentials() }
        if (cleared.isFailure) {
            if (told == UnenrollOutcome.UNREACHABLE) runSuspendCatching { trustStore.savePendingUnenrol(null) }
            return UnenrolResult.STORAGE_FAILED
        }
        withRelayLock(nameStateLock) {
            nameSeq++
            nameFailures = 0
            nameUnsupportedUntilRestart = false
            lastHubConfirmedName = null
            trustStore.setPendingDeviceName(null)
            trustStore.setDeviceNameLocked(false)
            _deviceNameSyncState.value = DeviceNameSyncState.IDLE
        }
        // A join request that was waiting for approval belongs to the organisation we just left.
        trustStore.pendingJoins.value.keys.forEach { id -> runSuspendCatching { trustStore.setPendingJoin(id, null) } }
        // The local key goes as soon as the device is signed out, whatever the hub answered.
        sealingKeys?.forget(tellHub = false)
        revokedNotice.value = false
        session.invalidate()
        peers.invalidate()
        relay.stop()
        return result
    }

    /** Connects now (after a failure, a revoke that was not confirmed, or a "Retry now" tap) and retries a pending unenrol. */
    public fun retryNow() {
        relay.retryNow()
        withRelayLock(nameStateLock) {
            nameFailures = 0
            if (!nameUnsupportedUntilRestart && trustStore.getPendingDeviceName() != null) {
                nameWake.trySend(Unit)
            }
        }
        scope.launch { maintenanceOnce(force = true) }
    }

    /** Forgets the "your organisation removed this device" notice. */
    public fun dismissRevokedNotice() {
        revokedNotice.value = false
    }

    /** The group ids that were linked to the previous enrolment with THIS organisation, or empty. */
    public fun relinkableGroups(): Set<String> {
        val previous = trustStore.previousHubLinks.value ?: return emptySet()
        val creds = trustStore.credentials.value ?: return emptySet()
        return if (previous.rootFingerprint.equals(creds.rootFingerprint, ignoreCase = true)) previous.groupIds else emptySet()
    }

    /** Links the remembered groups again (same organisation only) and forgets the memory. Returns how many were restored. */
    public suspend fun relinkPreviousGroups(): Int {
        val groups = relinkableGroups()
        groups.forEach { trustStore.linkGroupToHub(it) }
        trustStore.clearPreviousHubLinks()
        return groups.size
    }

    /** Throws the remembered groups away without linking them. */
    public suspend fun forgetPreviousGroups() {
        trustStore.clearPreviousHubLinks()
    }

    /**
     * Renews the certificate when it is inside its renewal window. Returns null when nothing was due, else the
     * outcome (also reflected in [HubStatus.renewalFailed]).
     */
    public suspend fun renewIfDue(): EnrollmentOutcome? {
        val creds = trustStore.credentials.value ?: return null
        if (!creds.needsRenewalAt(clock())) return null
        val localName = if (trustStore.isDeviceNameLocked()) null else HubNames.clean(friendlyNameProvider())
        val outcome = session.renew(friendlyName = localName)
        if (outcome is EnrollmentOutcome.Enrolled) {
            withRelayLock(nameStateLock) {
                nameFailures = 0
                if (localName != null && trustStore.getPendingDeviceName() == null && !namePutInFlight) {
                    lastHubConfirmedName = localName
                }
                if (!nameUnsupportedUntilRestart && trustStore.getPendingDeviceName() != null) {
                    nameWake.trySend(Unit)
                }
            }
        }
        return outcome
    }

    /** One maintenance round: pending unenrol retry and renewal. [force] ignores the minimum interval. */
    public suspend fun maintenanceOnce(force: Boolean = false) {
        maintenanceLock.withLock {
            val now = clock()
            if (!force && lastMaintenanceMs != Long.MIN_VALUE && now - lastMaintenanceMs < maintenanceEveryMs) return
            lastMaintenanceMs = now
            retryPendingUnenrol()
            val renewed = renewIfDue()
            if (renewed is EnrollmentOutcome.Enrolled) {
                // The relay session keeps the old certificate until it reconnects; make the next connect use the new one.
                relay.retryNow()
            }
        }
    }

    private suspend fun retryPendingUnenrol() {
        val pending = trustStore.pendingUnenrol.value ?: return
        if (trustStore.credentials.value != null && trustStore.credentials.value?.rootFingerprint == pending.rootFingerprint) {
            // Enrolled again with the same organisation: the old notice no longer applies.
            runSuspendCatching { trustStore.savePendingUnenrol(null) }
            return
        }
        when (session.unenroll(pending)) {
            UnenrollOutcome.UNREACHABLE -> Unit
            UnenrollOutcome.CONFIRMED, UnenrollOutcome.REFUSED -> runSuspendCatching { trustStore.savePendingUnenrol(null) }
        }
    }

    /**
     * Called when the relay reports REVOKED. Confirms against the hub's signed list before anything is erased
     * (a hub that merely says "revoked" must not be able to sign a device out).
     */
    public suspend fun confirmRevocation(): Boolean {
        val creds = trustStore.credentials.value ?: return false
        val list = session.fetchRevocations()
        if (list == null || !list.isRevoked(creds.deviceCert)) return false
        revokedNotice.value = true
        val cleared = runSuspendCatching { trustStore.clearCredentials() }
        if (cleared.isSuccess) {
            withRelayLock(nameStateLock) {
                nameSeq++
                nameFailures = 0
                nameUnsupportedUntilRestart = false
                lastHubConfirmedName = null
                trustStore.setPendingDeviceName(null)
                trustStore.setDeviceNameLocked(false)
                _deviceNameSyncState.value = DeviceNameSyncState.IDLE
            }
        }
        // A removed device keeps nothing it could be sealed to; the hub dropped the public half when it revoked the device.
        sealingKeys?.forget(tellHub = false)
        session.invalidate()
        peers.invalidate()
        return cleared.isSuccess
    }

    /**
     * Records a local device rename and schedules an upload to the Hub (D7).
     *
     * Cleaned via [HubNames.clean] (blank/control-only inputs are ignored). Ignored while not enrolled.
     * Under [nameStateLock], a monotonically increasing sequence number ensures an older in-flight
     * `PUT /api/v1/device/name` cannot clear or overwrite a newer rename. Never blocks the caller.
     */
    public fun onLocalNameChanged(newName: String) {
        val cleaned = HubNames.clean(newName) ?: return
        withRelayLock(nameStateLock) {
            if (trustStore.credentials.value == null) return@withRelayLock
            if (nameUnsupportedUntilRestart) return@withRelayLock
            val pending = trustStore.getPendingDeviceName()
            if (cleaned == lastHubConfirmedName && !namePutInFlight) {
                if (pending != null) {
                    nameSeq++
                    nameFailures = 0
                    trustStore.setPendingDeviceName(null)
                    _deviceNameSyncState.value = if (trustStore.isDeviceNameLocked()) {
                        DeviceNameSyncState.ADMIN_LOCKED
                    } else {
                        DeviceNameSyncState.IDLE
                    }
                }
                return@withRelayLock
            }
            nameSeq++
            nameFailures = 0
            trustStore.setPendingDeviceName(cleaned)
            _deviceNameSyncState.value = if (trustStore.isDeviceNameLocked()) {
                DeviceNameSyncState.ADMIN_LOCKED
            } else {
                DeviceNameSyncState.QUEUED
            }
            nameWake.trySend(Unit)
        }
    }

    /**
     * Fetches `/api/v1/directory/me` to reconcile admin-lock / admin-rename state with the Hub.
     * When the Hub reports `nameLocked == true`, clears any pending rename, persists the lock, and
     * invokes [onAdminLockedName] if the Hub's display name differs from the local name.
     *
     * E3: hosts also call it when the hub bumps the directory (DIR_SYNC), so a lock, unlock or admin rename made while
     * this device stays connected takes effect without a reconnect. Returns the record read, or null.
     */
    public suspend fun syncDeviceNameFromHub(): MeDto? {
        val creds = trustStore.credentials.value ?: return null
        if (HubUrlPolicy.check(creds.hubUrl, allowCleartext()) != HubUrlPolicy.Verdict.OK) return null
        val meResult = runSuspendCatching { directory.fetchMe(creds.hubUrl) }.getOrNull()
        val me = (meResult as? FlashResult.Success)?.value ?: return null
        val cleanedHubName = HubNames.clean(me.displayName)
        val localCleaned = HubNames.clean(friendlyNameProvider())
        var callbackNameToInvoke: String? = null
        withRelayLock(nameStateLock) {
            if (trustStore.credentials.value == null) return@withRelayLock
            if (cleanedHubName != null && (me.nameLocked || (trustStore.getPendingDeviceName() == null && !namePutInFlight))) {
                lastHubConfirmedName = cleanedHubName
            }
            if (me.nameLocked) {
                nameSeq++
                nameFailures = 0
                trustStore.setPendingDeviceName(null)
                trustStore.setDeviceNameLocked(true)
                _deviceNameSyncState.value = DeviceNameSyncState.ADMIN_LOCKED
                if (cleanedHubName != null && cleanedHubName != localCleaned) {
                    callbackNameToInvoke = cleanedHubName
                }
            } else if (trustStore.isDeviceNameLocked()) {
                trustStore.setDeviceNameLocked(false)
                _deviceNameSyncState.value = if (trustStore.getPendingDeviceName() != null) {
                    DeviceNameSyncState.QUEUED
                } else {
                    DeviceNameSyncState.IDLE
                }
            }
        }
        callbackNameToInvoke?.let { onAdminLockedName?.invoke(it) }
        return me
    }

    private sealed interface NameWorkItem {
        data object Wait : NameWorkItem
        data class Send(val seq: Long, val hubUrl: String, val name: String) : NameWorkItem
    }

    private suspend fun runNameSyncLoop() {
        while (currentCoroutineContext().isActive) {
            nameWake.tryReceive()
            val work = withRelayLock(nameStateLock) {
                val creds = trustStore.credentials.value
                val pending = trustStore.getPendingDeviceName()
                when {
                    creds == null || nameUnsupportedUntilRestart || pending == null -> NameWorkItem.Wait
                    HubUrlPolicy.check(creds.hubUrl, allowCleartext()) != HubUrlPolicy.Verdict.OK -> NameWorkItem.Wait
                    else -> {
                        namePutInFlight = true
                        NameWorkItem.Send(seq = nameSeq, hubUrl = creds.hubUrl, name = pending)
                    }
                }
            }

            when (work) {
                NameWorkItem.Wait -> nameWake.receive()
                is NameWorkItem.Send -> {
                    val putResult = try {
                        directory.putDeviceName(work.hubUrl, work.name)
                    } catch (ce: CancellationException) {
                        withRelayLock(nameStateLock) { namePutInFlight = false }
                        throw ce
                    } catch (t: Throwable) {
                        DeviceNamePutResult.RetryableFailure(t::class.simpleName ?: "error")
                    }

                    val fallbackHubName: String? = if (putResult is DeviceNamePutResult.Locked && putResult.hubName.isBlank()) {
                        val stillCurrentBeforeMe = withRelayLock(nameStateLock) { nameSeq == work.seq }
                        if (stillCurrentBeforeMe) {
                            (runSuspendCatching { directory.fetchMe(work.hubUrl) }.getOrNull() as? FlashResult.Success)
                                ?.value
                                ?.displayName
                        } else {
                            null
                        }
                    } else {
                        null
                    }

                    var callbackNameToInvoke: String? = null
                    var retryDelayMs: Long? = null

                    withRelayLock(nameStateLock) {
                        namePutInFlight = false
                        val stillCurrent = (nameSeq == work.seq)
                        when (putResult) {
                            is DeviceNamePutResult.Updated -> {
                                val confirmed = HubNames.clean(putResult.name) ?: work.name
                                lastHubConfirmedName = confirmed
                                if (stillCurrent) {
                                    trustStore.setPendingDeviceName(null)
                                    trustStore.setDeviceNameLocked(putResult.locked)
                                    nameFailures = 0
                                    _deviceNameSyncState.value = if (putResult.locked) {
                                        DeviceNameSyncState.ADMIN_LOCKED
                                    } else {
                                        DeviceNameSyncState.IDLE
                                    }
                                    if (putResult.locked && confirmed != work.name) {
                                        callbackNameToInvoke = confirmed
                                    }
                                }
                            }
                            is DeviceNamePutResult.Locked -> {
                                if (stillCurrent) {
                                    val resolved = HubNames.clean(putResult.hubName)
                                        ?: fallbackHubName?.let { HubNames.clean(it) }
                                    trustStore.setPendingDeviceName(null)
                                    trustStore.setDeviceNameLocked(true)
                                    nameFailures = 0
                                    _deviceNameSyncState.value = DeviceNameSyncState.ADMIN_LOCKED
                                    if (resolved != null) {
                                        lastHubConfirmedName = resolved
                                        callbackNameToInvoke = resolved
                                    }
                                }
                            }
                            is DeviceNamePutResult.NotEnrolled -> {
                                if (stillCurrent) {
                                    trustStore.setPendingDeviceName(null)
                                    nameFailures = 0
                                    _deviceNameSyncState.value = if (trustStore.isDeviceNameLocked()) {
                                        DeviceNameSyncState.ADMIN_LOCKED
                                    } else {
                                        DeviceNameSyncState.IDLE
                                    }
                                }
                            }
                            is DeviceNamePutResult.Unsupported -> {
                                nameUnsupportedUntilRestart = true
                                trustStore.setPendingDeviceName(null)
                                nameFailures = 0
                                _deviceNameSyncState.value = if (trustStore.isDeviceNameLocked()) {
                                    DeviceNameSyncState.ADMIN_LOCKED
                                } else {
                                    DeviceNameSyncState.IDLE
                                }
                            }
                            is DeviceNamePutResult.RateLimited -> {
                                if (stillCurrent) {
                                    retryDelayMs = putResult.retryAfterMs.coerceAtLeast(1L)
                                }
                            }
                            is DeviceNamePutResult.RetryableFailure -> {
                                if (stillCurrent) {
                                    val step = nameFailures.coerceAtMost(NAME_MAX_BACKOFF_STEPS)
                                    nameFailures++
                                    retryDelayMs = (NAME_FIRST_RETRY_MS shl step).coerceAtMost(NAME_MAX_BACKOFF_MS)
                                }
                            }
                        }
                    }

                    callbackNameToInvoke?.let { lockedName ->
                        onAdminLockedName?.invoke(lockedName)
                    }

                    val waitMs = retryDelayMs
                    if (waitMs != null) {
                        val hasNewer = withRelayLock(nameStateLock) { nameSeq != work.seq }
                        if (!hasNewer) {
                            withTimeoutOrNull(waitMs.coerceAtLeast(1L)) { nameWake.receive() }
                        }
                    }
                }
            }
        }
    }

    /**
     * D2(d): refreshes [peers] when an [OrgDirectorySync] batch reports a changed key fingerprint, department,
     * status, or statement serial for a colleague.
     */
    public suspend fun onDirectoryMemberChanged(change: DirectoryMemberChange) {
        if (change.shouldRefreshPeerCache) {
            peers.refresh(change.deviceId)
        }
    }

    /**
     * The dangerous console actions waiting for THIS device to approve (ADR-131, FO-14). Empty (success) for a device that is
     * nobody's approver phone; a failure sentence when not enrolled or the hub is unreachable or too old.
     */
    public suspend fun pendingApprovals(): FlashResult<List<EnterpriseApproval>> {
        val creds = trustStore.credentials.value
            ?: return FlashResult.Failure(FlashError.Unknown("This device is not enrolled in an organisation."))
        return directory.fetchApprovals(creds.hubUrl)
    }

    /**
     * Approves [approval] with this device's identity key. The signed bytes are rebuilt from the fields the hub listed, so
     * what the person saw on the screen is what was signed. The person has compared [EnterpriseApproval.code] with the console first.
     */
    public suspend fun approve(approval: EnterpriseApproval): FlashResult<Unit> {
        val creds = trustStore.credentials.value
            ?: return FlashResult.Failure(FlashError.Unknown("This device is not enrolled in an organisation."))
        val signature = HubClientAuth.signApproval(crypto, approval.challengeId, approval.action, approval.admin, approval.target, approval.nonce)
        return directory.submitApproval(creds.hubUrl, approval.challengeId, signature)
    }

    private fun computeStatus(): HubStatus {
        val authFailure = session.authFailure.value ?: if (addressRefused.value) HubAuthFailure.ADDRESS_REFUSED else null
        return HubStatusMath.derive(
            HubStatusInputs(
                credentials = trustStore.credentials.value,
                relayState = relay.state.value,
                relayFailure = relay.failure.value,
                authFailure = authFailure,
                renewalFailure = session.renewalFailure.value,
                nextRetryAtMs = relay.nextRetryAtMs.value,
                lastConnectedAtMs = relay.lastConnectedAtMs.value,
                revokedNotice = revokedNotice.value,
                pendingUnenrol = trustStore.pendingUnenrol.value != null,
                storageError = trustStore.storageError.value,
                nowMs = clock(),
            ),
        )
    }

    public companion object {
        /** Clears cached [hubOnlinePeerIds] after two consecutive unreadable Hub presence polls. */
        public const val DEFAULT_MAX_PRESENCE_FAILURES: Int = 2
    }
}

private const val WITHDRAW_TIMEOUT_MS: Long = 5_000L
private const val NAME_FIRST_RETRY_MS: Long = HubSealingKeyManager.FIRST_RETRY_MS
private const val NAME_MAX_BACKOFF_MS: Long = HubSealingKeyManager.MAX_BACKOFF_MS
private const val NAME_MAX_BACKOFF_STEPS: Int = 8
/** Minimum interval between unchanged `hub.online` presence heartbeat probes (ERROR-1114). */
private const val PRESENCE_PROBE_HEARTBEAT_MS: Long = 300_000L
/** F-09: directory lookups a presence change may run at once. */
private const val PRESENCE_REFRESH_PARALLELISM: Int = 4
