// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.graph

import android.content.Context
import com.tala.vpn.aether.AetherEngine
import com.tala.vpn.aimobix.AimobixEngine
import com.tala.vpn.app.bridge.PermissionBridge
import com.tala.vpn.app.bridge.TunnelStatsMapper
import com.tala.vpn.app.prefs.AppPrefs
import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.EngineCapabilities
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineStatistics
import com.tala.vpn.core.engine.VpnEngine
import com.tala.vpn.diagnostics.DiagnosticsLogger
import com.tala.vpn.diagnostics.DiagnosticsRepository
import com.tala.vpn.diagnostics.SessionEventType
import com.tala.vpn.engine.manager.DefaultConnectionManager
import com.tala.vpn.engine.manager.EngineHistoryStore
import com.tala.vpn.engine.manager.EngineRegistry
import com.tala.vpn.engine.manager.SmartEngineSelector
import com.tala.vpn.network.DnsChecker
import com.tala.vpn.network.IpInfoProvider
import com.tala.vpn.network.NetworkMonitor
import com.tala.vpn.network.SpeedTester
import com.tala.vpn.profile.ProfileRepository
import com.tala.vpn.profile.db.ProfileDatabase
import com.tala.vpn.security.KeystoreVault
import com.tala.vpn.settings.SettingsRepository
import com.tala.vpn.subscription.SubscriptionRepository
import com.tala.vpn.update.UpdateChecker
import com.tala.vpn.wayout.WayOutEngine
import com.tala.vpn.xray.XrayChainLauncherImpl
import com.tala.vpn.xray.XrayEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Manual dependency graph of the :app module, built once in
 * [com.tala.vpn.app.TalaApplication] and shared with every ViewModel.
 *
 * Engines present in this build (real adapters that exist in the repo):
 *  - AetherEngine   (EngineId.AETHER)   — supervises libaether.so
 *  - WayOutEngine   (EngineId.WAYOUT)   — Aether supervision + Xray exit chain
 *  - XrayEngine     (EngineId.XRAY)     — solo exit engine (libxray.so)
 *  - AimobixEngine  (EngineId.AIMOBIX)  — honest NOT_AVAILABLE report
 *
 * EngineId entries WITHOUT an adapter in this repository (LANTERN,
 * PSIPHON, TOR, WIREGUARD, plus the WARP/MASQUE carriers and the CUSTOM
 * pseudo-engine) are NOT registered; the UI renders them as honest
 * "not integrated in this build" cards.
 */
class AppGraph(context: Context) {

    private val appContext: Context = context.applicationContext

    /** App-lifetime scope used for supervision, stats mapping and monitoring. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ---------- security / storage ----------
    val vault = KeystoreVault(appContext)
    val db = ProfileDatabase.get(appContext)
    val settingsRepository = SettingsRepository(appContext)
    val appPrefs = AppPrefs(appContext)

    // ---------- observation ----------
    val networkMonitor = NetworkMonitor(appContext)
    val diagnosticsLogger = DiagnosticsLogger(appContext, vault)

    // ---------- permission bridge ----------
    val permissionBridge = PermissionBridge()
    private val prepareHook: suspend () -> Boolean = {
        permissionBridge.ensureVpnPermission(appContext)
    }

    // ---------- engines ----------
    val aetherEngine = AetherEngine(appContext, prepareHook)
    val wayoutEngine = WayOutEngine(appContext, prepareHook, XrayChainLauncherImpl(appContext))
    val xrayEngine = XrayEngine(appContext, prepareHook)
    val aimobixEngine = AimobixEngine(appContext)

    // ---------- engine management ----------
    val registry = EngineRegistry(appContext)
    val historyStore = EngineHistoryStore(appContext)
    val connectionManager = DefaultConnectionManager(
        context = appContext,
        registry = registry,
        settingsRepository = settingsRepository,
        externalScope = appScope,
        historyStore = historyStore,
    )
    val smartSelector = SmartEngineSelector(historySnapshot = { historyStore.snapshot() })

    // ---------- profiles / subscriptions ----------
    val profileRepository = ProfileRepository(db, vault)
    val subscriptionRepository = SubscriptionRepository(
        db = db,
        profiles = profileRepository,
        proxyAddressProvider = { socksAddress() },
    )

    // ---------- network tools / updates ----------
    val diagnosticsRepository = DiagnosticsRepository(diagnosticsLogger) { engineSummaries() }
    val updateChecker = UpdateChecker()

    /** Tunnel-measured statistics mapped into the engine-agnostic shape. */
    val tunnelStats: StateFlow<EngineStatistics?> = TunnelStatsMapper(appScope).stats

    private var started = false

    init {
        registry.apply {
            register(aetherEngine)
            register(wayoutEngine)
            register(xrayEngine)
            register(aimobixEngine)
            // Real library base names shipped by the engine integrations.
            registerNativeLibraries(EngineId.AETHER, listOf("aether"))
            registerNativeLibraries(EngineId.WAYOUT, listOf("aether"))
            registerNativeLibraries(EngineId.XRAY, listOf("xray"))
        }
        // The single TUN's measurements feed every engine that renders stats.
        val statsSource = AetherEngine.StatsSource { tunnelStats }
        aetherEngine.attachStatsSource(statsSource)
        wayoutEngine.attachStatsSource(statsSource)
        xrayEngine.attachStatsSource(statsSource)
    }

    /** Starts monitoring; called once from Application.onCreate. */
    fun start() {
        if (started) return
        started = true
        networkMonitor.start()
        subscriptionRepository.startAutoUpdate(appScope)
        observeConnectionEvents()
    }

    /** The local SOCKS address while the tunnel is up, else null. */
    fun socksAddress(): String? =
        (connectionManager.state().value as? ConnectionState.Connected)?.socksAddress

    /** True when the tunnel is currently proven up. */
    fun isTunnelUp(): Boolean = connectionManager.state().value.isConnected

    /** New tool instances carry the current tunnel proxy (or run direct). */
    fun speedTester(): SpeedTester = SpeedTester(proxyAddress = socksAddress())
    fun ipInfoProvider(): IpInfoProvider = IpInfoProvider(proxyAddress = socksAddress())
    fun dnsChecker(): DnsChecker = DnsChecker(proxyAddress = socksAddress())

    /** Engine capability lookup: the adapters expose `capabilities`, the interface does not. */
    fun capabilitiesOf(engine: VpnEngine): EngineCapabilities? = when (engine) {
        is AetherEngine -> engine.capabilities
        is WayOutEngine -> engine.capabilities
        is XrayEngine -> engine.capabilities
        else -> null
    }

    /** One-line, redacted state summaries for the diagnostics report. */
    private fun engineSummaries(): List<String> = registry.all().map { engine ->
        val info = engine.engineInfo()
        buildString {
            append(engine.id.displayName)
            append(": state=")
            append(engine.getState().value.javaClass.simpleName)
            append(", core=")
            append(info.coreVersion ?: "unknown")
            append(", native=")
            append(if (info.nativeLibraryFound) "present" else "missing")
        }
    }

    /**
     * Observes the aggregate connection state and records the REAL timeline
     * into the diagnostics repository, plus persists the active engine.
     */
    private fun observeConnectionEvents() {
        var previous: ConnectionState = connectionManager.state().value
        appScope.launch {
            connectionManager.state().collect { state ->
                when {
                    previous is ConnectionState.Disconnected &&
                        (state is ConnectionState.Preparing || state is ConnectionState.Connecting) ->
                        diagnosticsRepository.recordEvent(
                            SessionEventType.CONNECT_STARTED,
                            engineId = connectionManager.activeEngine()?.name,
                            detail = state.detail,
                        )

                    state is ConnectionState.Connected && previous !is ConnectionState.Connected -> {
                        diagnosticsRepository.recordEvent(
                            SessionEventType.CONNECTED,
                            engineId = connectionManager.activeEngine()?.name,
                            detail = state.detail,
                        )
                        connectionManager.activeEngine()?.let {
                            settingsRepository.setActiveEngineId(it)
                        }
                    }

                    state is ConnectionState.Disconnected && previous.isConnected ->
                        diagnosticsRepository.recordEvent(
                            SessionEventType.DISCONNECTED,
                            engineId = connectionManager.activeEngine()?.name,
                        )

                    state is ConnectionState.Error && previous !is ConnectionState.Error ->
                        diagnosticsRepository.recordEvent(
                            SessionEventType.ERROR,
                            engineId = connectionManager.activeEngine()?.name,
                            detail = state.detail,
                        )
                }
                previous = state
            }
        }
    }

    companion object {
        @Volatile
        private var instance: AppGraph? = null

        fun get(context: Context): AppGraph =
            instance ?: synchronized(this) {
                instance ?: AppGraph(context).also { instance = it }
            }
    }
}
