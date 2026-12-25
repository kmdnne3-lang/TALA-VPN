// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager

import android.content.Context
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.tala.vpn.core.engine.ConnectionManager
import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.ChainCompatibility
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineProfile
import com.tala.vpn.core.engine.VpnEngine
import com.tala.vpn.core.error.VpnError
import com.tala.vpn.core.error.VpnErrorCode
import com.tala.vpn.core.security.Redactor
import com.tala.vpn.engine.manager.net.PortLease
import com.tala.vpn.settings.NetworkSettingsApplier
import com.tala.vpn.settings.Settings
import com.tala.vpn.settings.SettingsRepository
import com.tala.vpn.vpn.TalaVpnService
import com.tala.vpn.vpn.TunnelEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Central connection manager (core contract, section 1).
 *
 * Guarantees implemented here:
 *  - one engine pipeline at a time; a new engine starts only after the
 *    previous one stopped (bounded by [MAX_STOP_WAIT_SEC]);
 *  - VpnService.prepare() is resolved before any connect; when the consent
 *    dialog is required the state becomes Error(VPN_PERMISSION_DENIED) and
 *    the pending request is stored for the UI (then [onPermissionGranted]);
 *  - chain compatibility is validated BEFORE any engine is started;
 *  - engine supervision: failures during connect or while connected are
 *    retried with backoff up to maxReconnectAttempts, then reported as
 *    Error(ENGINE_CRASHED);
 *  - the TUN itself is raised by TalaVpnService (the only VpnService) once
 *    the engine pipeline reports readiness.
 */
class DefaultConnectionManager(
    private val context: Context,
    private val registry: EngineRegistry,
    private val settingsRepository: SettingsRepository,
    private val externalScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /** Real outcome store feeding SmartEngineSelector; optional for tests. */
    private val historyStore: EngineHistoryStore? = null,
) : ConnectionManager {

    /** Stored while the system VPN consent dialog is pending. */
    data class PendingVpnPermission(
        val engineId: EngineId,
        val profile: EngineProfile?,
    )

    private val mutex = Mutex()
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val _activeEngine = MutableStateFlow<EngineId?>(null)
    private val _pendingPermission = MutableStateFlow<PendingVpnPermission?>(null)
    private val _lastError = MutableStateFlow<VpnError?>(null)
    private var connectJob: Job? = null
    private var lastProfile: EngineProfile? = null

    override fun state(): StateFlow<ConnectionState> = _state

    override fun activeEngine(): EngineId? = _activeEngine.value

    fun pendingPermission(): StateFlow<PendingVpnPermission?> = _pendingPermission

    fun lastError(): StateFlow<VpnError?> = _lastError

    // ---------- connect ----------

    override suspend fun connect(engineId: EngineId, profile: EngineProfile?) {
        mutex.withLock {
            _lastError.value = null
            val engine = registry.find(engineId)
            if (engine == null) {
                fail(VpnError(VpnErrorCode.DEPENDENCY_MISSING, "engine ${engineId.name} is not registered"))
                return
            }

            // 1. Stop any other engine first; never run two pipelines.
            val current = _activeEngine.value
            if (current != null) {
                _state.value = ConnectionState.Disconnecting("stopping ${current.displayName}")
                stopActiveBounded()
            }

            // 2. VPN permission.
            _state.value = ConnectionState.Preparing("checking vpn permission")
            val consentIntent = try {
                VpnService.prepare(context)
            } catch (e: Exception) {
                fail(VpnError(VpnErrorCode.VPN_PERMISSION_DENIED, Redactor.redact(e.message ?: "prepare failed")))
                return
            }
            if (consentIntent != null) {
                _pendingPermission.value = PendingVpnPermission(engineId, profile)
                fail(
                    VpnError(
                        VpnErrorCode.VPN_PERMISSION_DENIED,
                        "the user must grant the Android VPN permission",
                        hint = "grant_vpn_permission",
                    ),
                )
                return
            }

            // 3. Chain validation — fail fast before spawning anything.
            val chain = profile?.chain ?: listOf(engineId)
            val chainProblem = ChainCompatibility.validate(chain)
            if (chainProblem != null) {
                fail(VpnError(VpnErrorCode.CHAIN_INCOMPATIBLE, chainProblem))
                return
            }

            // 4. Merge persisted settings into the engine options.
            val settings = settingsRepository.current()
            val socksPort = PortLease.findFreePort(DEFAULT_SOCKS_PORT)
            val options = NetworkSettingsApplier.apply(settings, engineId, null, socksPort)
            val finalProfile = (profile ?: EngineProfile(profileId = null, engineId = engineId, chain = chain))
                .copy(options = (profile?.options ?: emptyMap()) + options)
            lastProfile = finalProfile
            _pendingPermission.value = null

            // 5. Launch the supervised pipeline and await a terminal state.
            connectJob?.cancel()
            _activeEngine.value = engineId
            connectJob = externalScope.launch { supervise(engine, finalProfile, settings) }

            val waitSec = (settings.connectionTimeoutSec + MAX_STOP_WAIT_SEC)
                .coerceAtLeast(MIN_CONNECT_WAIT_SEC)
            val terminal = withTimeoutOrNull(waitSec * 1000L) {
                _state.first {
                    it is ConnectionState.Connected || it is ConnectionState.Error || it is ConnectionState.Disconnected
                }
            }
            if (terminal == null && _state.value.isBusy) {
                fail(VpnError(VpnErrorCode.CONNECTION_TIMEOUT, "connection did not complete within ${settings.connectionTimeoutSec}s"))
            }
        }
    }

    /** Called by the app layer after the user accepted the system dialog. */
    suspend fun onPermissionGranted() {
        val pending = _pendingPermission.value ?: return
        _pendingPermission.value = null
        connect(pending.engineId, pending.profile)
    }

    /** Called by the app layer when the dialog is dismissed/denied. */
    fun onPermissionDenied() {
        _pendingPermission.value = null
    }

    // ---------- supervised pipeline ----------

    private suspend fun supervise(engine: VpnEngine, profile: EngineProfile, settings: Settings) {
        var attempt = 0
        val maxAttempts = settings.maxReconnectAttempts

        while (kotlin.coroutines.coroutineContext.isActive) {
            _state.value = ConnectionState.Connecting("starting ${engine.id.displayName}")
            try {
                engine.connect(profile)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                attempt++
                if (attempt > maxAttempts || !settings.autoReconnectEnabled) {
                    fail(
                        VpnError(
                            VpnErrorCode.ENGINE_CRASHED,
                            Redactor.redact(t.message ?: t.javaClass.simpleName),
                            cause = t,
                        ),
                    )
                    return
                }
                _state.value = ConnectionState.Reconnecting(attempt, maxAttempts, "engine startup failed")
                recordOutcome(engine.id, success = false, failure = t)
                delay(reconnectBackoffMs(attempt))
                continue
            }

            // Engine pipeline is ready: raise the TUN via the single VpnService.
            val serviceIntent = TalaVpnService.newConnectIntent(context, descriptorFrom(profile))
            try {
                ContextCompat.startForegroundService(context, serviceIntent)
            } catch (t: Throwable) {
                fail(
                    VpnError(
                        VpnErrorCode.ENGINE_INITIALIZATION_FAILED,
                        "could not start TalaVpnService: ${Redactor.redact(t.message ?: "")}",
                        cause = t,
                    ),
                )
                return
            }

            val failure = awaitTunnelOutcome(TUNNEL_UP_WAIT_SEC * 1000L)
            if (failure != null || !TunnelEvents.tunnelUp.value) {
                runCatching {
                    context.startService(TalaVpnService.newDisconnectIntent(context))
                }
                recordOutcome(engine.id, success = false, failure = failure?.cause ?: IllegalStateException("tunnel did not come up"))
                attempt++
                if (attempt > maxAttempts || !settings.autoReconnectEnabled) {
                    fail(
                        failure ?: VpnError(VpnErrorCode.CONNECTION_TIMEOUT, "tunnel did not come up in time"),
                    )
                    return
                }
                _state.value = ConnectionState.Reconnecting(attempt, maxAttempts, "tunnel startup failed")
                runCatching { withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) { engine.disconnect() } }
                delay(reconnectBackoffMs(attempt))
                continue
            }
            break // connected
        }

        val since = System.currentTimeMillis()
        _state.value = ConnectionState.Connected(
            sinceEpochMs = since,
            socksAddress = "127.0.0.1:${profile.options["socks_port"]}",
            detail = "${engine.id.displayName} tunnel up",
        )
        recordOutcome(engine.id, success = true, failure = null)

        // Supervision loop while connected.
        var reconnectAttempt = 0
        while (kotlin.coroutines.coroutineContext.isActive) {
            delay(MONITOR_INTERVAL_MS)

            // External revoke (onRevoke / another VPN / kill switch).
            if (!TunnelEvents.tunnelUp.value) {
                runCatching { withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) { engine.disconnect() } }
                _activeEngine.value = null
                _state.value = ConnectionState.Disconnected
                return
            }

            val engineState = engine.getState().value
            when {
                engineState is ConnectionState.Error -> {
                    reconnectAttempt++
                    recordOutcome(engine.id, success = false, failure = engineState.error.cause)
                    if (reconnectAttempt > settings.maxReconnectAttempts || !settings.autoReconnectEnabled) {
                        fail(
                            VpnError(
                                VpnErrorCode.ENGINE_CRASHED,
                                engineState.error.message,
                                cause = engineState.error.cause,
                            ),
                        )
                        return
                    }
                    _state.value = ConnectionState.Reconnecting(
                        reconnectAttempt,
                        settings.maxReconnectAttempts,
                        "engine reported an error",
                    )
                    runCatching { withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) { engine.disconnect() } }
                    delay(reconnectBackoffMs(reconnectAttempt))
                    try {
                        engine.connect(profile)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        fail(
                            VpnError(
                                VpnErrorCode.ENGINE_CRASHED,
                                Redactor.redact(t.message ?: t.javaClass.simpleName),
                                cause = t,
                            ),
                        )
                        return
                    }
                    _state.value = ConnectionState.Connected(
                        System.currentTimeMillis(),
                        socksAddress = "127.0.0.1:${profile.options["socks_port"]}",
                        detail = "${engine.id.displayName} reconnected (attempt ${reconnectAttempt})",
                    )
                    recordOutcome(engine.id, success = true, failure = null)
                    reconnectAttempt = 0
                }
                engineState == ConnectionState.Disconnected -> {
                    // Engine stopped by itself: nothing keeps traffic alive.
                    runCatching { context.startService(TalaVpnService.newDisconnectIntent(context)) }
                    _activeEngine.value = null
                    _state.value = ConnectionState.Disconnected
                    return
                }
            }
        }
    }

    /** Waits up to [timeoutMs] for the tunnel to come up or fail; null on success. */
    private suspend fun awaitTunnelOutcome(timeoutMs: Long): VpnError? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            TunnelEvents.tunnelError.value?.let { return it }
            if (TunnelEvents.tunnelUp.value) return null
            delay(TUNNEL_POLL_INTERVAL_MS)
        }
        return null
    }

    /**
     * Persists a REAL engine outcome (never guessed) for the smart selector.
     * Latency is intentionally not recorded here: it must come from a proven
     * probe, which the engine adapters supply through their statistics flow.
     */
    private suspend fun recordOutcome(engineId: EngineId, success: Boolean, failure: Throwable?) {
        val store = historyStore ?: return
        if (success) {
            store.recordSuccess(engineId, provenPingMs = null)
        } else {
            store.recordFailure(engineId, errorCode = VpnErrorCode.ENGINE_CRASHED.name)
        }
    }

    // ---------- disconnect / restart ----------

    override suspend fun disconnect() {
        mutex.withLock {
            connectJob?.cancel()
            connectJob = null
            if (_state.value !is ConnectionState.Disconnected) {
                _state.value = ConnectionState.Disconnecting("stopping tunnel")
            }
            runCatching { context.startService(TalaVpnService.newDisconnectIntent(context)) }
            val engine = _activeEngine.value?.let { registry.find(it) }
            if (engine != null) {
                runCatching { withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) { engine.disconnect() } }
                runCatching {
                    withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) {
                        engine.getState().first { it == ConnectionState.Disconnected }
                    }
                }
            }
            _activeEngine.value = null
            withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) {
                TunnelEvents.tunnelUp.first { !it }
            }
            TunnelEvents.reset()
            _state.value = ConnectionState.Disconnected
        }
    }

    override suspend fun restart() {
        val engineId = _activeEngine.value ?: lastProfile?.engineId ?: return
        val profile = lastProfile
        disconnect()
        connect(engineId, profile)
    }

    override fun validateChain(chain: List<EngineId>): String? = ChainCompatibility.validate(chain)

    // ---------- helpers ----------

    private suspend fun stopActiveBounded() {
        connectJob?.cancel()
        connectJob = null
        val current = _activeEngine.value
        val engine = current?.let { registry.find(it) }
        runCatching { context.startService(TalaVpnService.newDisconnectIntent(context)) }
        if (engine != null) {
            runCatching { withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) { engine.disconnect() } }
            runCatching {
                withTimeoutOrNull(MAX_STOP_WAIT_SEC * 1000L) {
                    engine.getState().first { it == ConnectionState.Disconnected }
                }
            }
        }
        _activeEngine.value = null
        TunnelEvents.reset()
    }

    private fun fail(error: VpnError) {
        _lastError.value = error
        _state.value = ConnectionState.Error(Redactor.redact(error.message), error)
    }

    private fun descriptorFrom(profile: EngineProfile): TalaVpnService.Descriptor {
        val o = profile.options
        return TalaVpnService.Descriptor(
            socksPort = o["socks_port"]?.toIntOrNull() ?: DEFAULT_SOCKS_PORT,
            mtu = o["mtu"]?.toIntOrNull() ?: 1280,
            ipv6 = o["ipv6"] == "true",
            dnsServers = o["dns_servers"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            perAppMode = o["per_app_mode"] ?: TalaVpnService.PER_APP_MODE_NONE,
            perAppPackages = o["per_app_packages"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            killSwitch = o["kill_switch"] == "true",
            allowLan = o["allow_lan"] == "true",
        )
    }

    private fun reconnectBackoffMs(attempt: Int): Long =
        (BASE_BACKOFF_MS * attempt).coerceAtMost(MAX_BACKOFF_MS)

    companion object {
        private const val DEFAULT_SOCKS_PORT = 10808
        private const val MAX_STOP_WAIT_SEC = 8
        private const val TUNNEL_UP_WAIT_SEC = 15
        private const val MIN_CONNECT_WAIT_SEC = 10
        private const val MONITOR_INTERVAL_MS = 1000L
        private const val TUNNEL_POLL_INTERVAL_MS = 200L
        private const val BASE_BACKOFF_MS = 2000L
        private const val MAX_BACKOFF_MS = 15000L
    }
}
