// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.wayout

import android.content.Context
import com.tala.vpn.aether.AetherNative
import com.tala.vpn.aether.AetherSupervisor
import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.ChainRole
import com.tala.vpn.core.engine.EngineCapabilities
import com.tala.vpn.core.engine.EngineDiagnostics
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineInfo
import com.tala.vpn.core.engine.EngineProfile
import com.tala.vpn.core.engine.EngineStatistics
import com.tala.vpn.core.engine.PermissionStatus
import com.tala.vpn.core.engine.ReadinessCheck
import com.tala.vpn.core.engine.CheckStatus
import com.tala.vpn.core.engine.VpnEngine
import com.tala.vpn.core.error.VpnError
import com.tala.vpn.core.error.VpnErrorCode
import com.tala.vpn.core.model.ParsedProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Launches the Xray exit hop of a WayOut chain. Implemented in
 * :xray-core (constructor-injected into [WayOutEngine]); the exit
 * outbound carries `sockopt.dialerProxy` pointing at the local Aether
 * entry SOCKS outbound (the proven WayOut OutboundBuilder chain).
 *
 * [launchExit] starts Xray with the serving config and returns the
 * final exposed SOCKS port (Xray's inbound); [stopExit] tears it down.
 */
interface XrayChainLauncher {
    /** @return the final SOCKS port Xray serves after chaining the exit. */
    fun launchExit(profile: ParsedProfile, entrySocksPort: Int): Int

    /** Idempotent teardown of any exit launched by [launchExit]. */
    fun stopExit()
}

/**
 * Real data-plane proof seam: given the entry's SOCKS port, returns
 * true when bytes actually came back through the tunnel within the
 * budget. The default probe performs a real SOCKS5 CONNECT and reads a
 * real response; the app may inject a measurement over the TUN instead.
 */
fun interface RxProver {
    suspend fun proven(entrySocksPort: Int, budgetMs: Long): Boolean
}

/**
 * The WayOut engine adapter (EngineId.WAYOUT): supervises the Aether
 * Rust core with the WayOut flag conventions, learns the MASQUE
 * carrier per network ([MasqueCarrierSelector]), and optionally chains
 * an Xray exit hop through an injected [XrayChainLauncher].
 *
 * WayOut upstream (github.com/justVisiting992/WayOut) is AGPL-3.0-only.
 * This adapter RE-IMPLEMENTS its supervision patterns with attribution
 * (see NOTICE and THIRD_PARTY_NOTICES.md); no upstream source file is
 * copied wholesale. Architecture insight: WayOut = Kotlin supervision
 * of the Aether core + Xray exit chaining via sockopt.dialerProxy.
 *
 * Published narration uses only real parsed values:
 * "Provisioning WARP identity", "Registering with Cloudflare",
 * "Entry ready", "Exit proven: <ip or parsed region>".
 */
class WayOutEngine(
    private val context: Context,
    /** Resolves the Android VPN permission; the app wires VpnService.prepare here. */
    private val prepareHook: suspend () -> Boolean,
    /** Xray exit hop launcher, required only when the profile chains an exit. */
    private val xrayChainLauncher: XrayChainLauncher? = null,
    /** Data-plane RX proof; defaults to a real loopback SOCKS5 probe. */
    private val rxProver: RxProver = Socks5HttpRxProver(),
) : VpnEngine {

    private val native = AetherNative(context)
    private val supervisor = AetherSupervisor(context, native)
    private val carrierSelector =
        MasqueCarrierSelector(FileCarrierMemoryStore(context.filesDir))

    private val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val fallbackStats = MutableStateFlow<EngineStatistics?>(null)

    @Volatile
    private var statsSource: com.tala.vpn.aether.AetherEngine.StatsSource? = null

    @Volatile
    private var lastError: VpnError? = null

    @Volatile
    private var permissionGranted: Boolean = false

    private var connectedSinceEpochMs: Long? = null

    override val id: EngineId = EngineId.WAYOUT

    val capabilities: EngineCapabilities = EngineCapabilities(
        ipv6 = true,
        customDns = true,
        customMtu = true,
        perAppRouting = true,
        killSwitch = true,
        udp = true,
        chainCapable = true,
        chainRoles = setOf(ChainRole.ENTRY),
        protocols = setOf(
            "WARP-MASQUE",
            "WARP-H2",
            "WARP-H3-STUN",
            "Xray-Exit-Chain",
        ),
    )

    override fun engineInfo(): EngineInfo {
        val status = native.detect()
        return EngineInfo(
            engineId = id,
            displayName = id.displayName,
            coreVersion = status.version,
            nativeLibraryFound = status.found,
            nativeLibraryPath = status.path,
            abi = status.abi,
            selectable = id.selectable,
        )
    }

    override suspend fun initialize() {
        withContext(Dispatchers.IO) { supervisor.workDir().mkdirs() }
    }

    override suspend fun prepare(): Boolean {
        permissionGranted = withContext(Dispatchers.Main) { prepareHook() }
        return permissionGranted
    }

    override suspend fun connect(profile: EngineProfile?) {
        val info = native.detect()
        if (!info.found) {
            fail(
                VpnError(
                    VpnErrorCode.NATIVE_LIBRARY_MISSING,
                    "This APK does not contain the Aether core (libaether.so). " +
                        "Run scripts/fetch-cores.sh and rebuild.",
                    hint = "fetch_cores",
                ),
            )
            return
        }
        if (!permissionGranted && !withContext(Dispatchers.Main) { prepareHook() }) {
            fail(
                VpnError(
                    VpnErrorCode.VPN_PERMISSION_DENIED,
                    "Android VPN permission not granted; cannot open the tunnel.",
                    hint = "grant_vpn_permission",
                ),
            )
            return
        }
        permissionGranted = true

        val options = profile?.options ?: emptyMap()
        val chained = profile?.chain?.any { it == EngineId.XRAY || it == EngineId.CUSTOM } == true
        val exitProfile = if (chained) {
            val raw = options[OPT_PARSED_PROFILE]
            if (raw.isNullOrBlank()) {
                fail(
                    VpnError(
                        VpnErrorCode.INVALID_PROFILE,
                        "A chained WayOut connection needs the exit profile " +
                            "(options key \"$OPT_PARSED_PROFILE\").",
                        hint = "select_exit_profile",
                    ),
                )
                return
            }
            try {
                json.decodeFromString<ParsedProfile>(raw)
            } catch (e: Exception) {
                fail(
                    VpnError(
                        VpnErrorCode.INVALID_PROFILE,
                        "Exit profile could not be parsed: ${e.message}",
                        hint = "reimport_profile",
                    ),
                )
                return
            }
        } else {
            null
        }

        val networkKey = options[OPT_NETWORK_KEY]?.trim()?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_NETWORK_KEY
        val rxBudgetMs = options[OPT_RX_BUDGET_SEC]?.toIntOrNull()
            ?.coerceIn(1, 120)?.toLong()?.times(1000) ?: DEFAULT_RX_BUDGET_SEC * 1000L

        supervisor.onNarration = { detail ->
            if (state.value is ConnectionState.Connecting || state.value is ConnectionState.Preparing) {
                state.value = ConnectionState.Connecting(detail)
            }
        }
        supervisor.onDeath = { exitCode ->
            if (state.value.isConnected) {
                fail(
                    VpnError(
                        VpnErrorCode.ENGINE_CRASHED,
                        "Aether core exited unexpectedly (code $exitCode).",
                        hint = "retry_connection",
                    ),
                )
            }
        }

        initialize()

        state.value = ConnectionState.Preparing("Starting WayOut entry (Aether core)")

        // Carrier rounds: bounded blackhole flips (max 2) driven by real
        // RX proof from [rxProver]; an explicit "carrier" option pins it.
        val pinnedCarrier = options["carrier"]?.let { MasqueCarrier.fromType(it) }
        var rounds = 0
        var lastOutcome: AetherSupervisor.SpawnOutcome? = null
        var proven = false
        var usedCarrier: MasqueCarrier? = null

        while (rounds <= carrierSelector.maxFlipRounds) {
            val decision = if (pinnedCarrier != null && rounds == 0) {
                MasqueCarrierSelector.Decision(pinnedCarrier, "pinned by profile option", false)
            } else {
                carrierSelector.select(networkKey)
            }
            usedCarrier = decision.carrier
            state.value = ConnectionState.Connecting(
                "Entry attempt ${rounds + 1}: carrier ${decision.carrier.type} (${decision.reason})",
            )

            val spawnOptions = buildSpawnOptions(options, decision.carrier)
            val outcome = withContext(Dispatchers.IO) { supervisor.start(spawnOptions) }
            lastOutcome = outcome
            if (!outcome.ready) {
                withContext(Dispatchers.IO) {
                    carrierSelector.recordFailure(networkKey, decision.carrier)
                }
                break
            }

            // Entry ready: greeting answered. Now the data-plane question.
            state.value = ConnectionState.Connecting("Entry ready")
            proven = withContext(Dispatchers.IO) {
                rxProver.proven(outcome.socksPort, rxBudgetMs)
            }
            if (proven) {
                withContext(Dispatchers.IO) {
                    carrierSelector.recordRxProven(networkKey, decision.carrier)
                }
                break
            }
            val flipped = withContext(Dispatchers.IO) {
                carrierSelector.recordGreetsThenBlackholes(networkKey, decision.carrier)
            }
            rounds++
            if (!flipped) break // bounded: no more flip rounds for this network
            withContext(Dispatchers.IO) { supervisor.stop() }
        }

        if (lastOutcome?.ready != true) {
            fail(
                VpnError(
                    VpnErrorCode.CONNECTION_TIMEOUT,
                    lastOutcome?.lastError
                        ?: "WayOut entry never answered its SOCKS greeting within budget.",
                    hint = "check_network",
                ),
            )
            return
        }
        val entry = lastOutcome!!

        // Entry is up. Chain the exit when the profile asks for it.
        var socksAddress = "127.0.0.1:${entry.socksPort}"
        var detail: String? = null
        if (exitProfile != null) {
            val launcher = xrayChainLauncher
            if (launcher == null) {
                withContext(Dispatchers.IO) { supervisor.stop() }
                fail(
                    VpnError(
                        VpnErrorCode.DEPENDENCY_MISSING,
                        "The profile chains an Xray exit but no XrayChainLauncher " +
                            "is wired into WayOutEngine.",
                        hint = "wire_chain_launcher",
                    ),
                )
                return
            }
            state.value = ConnectionState.Connecting("Launching Xray exit hop")
            val exitPort = withContext(Dispatchers.IO) {
                launcher.launchExit(exitProfile, entry.socksPort)
            }
            socksAddress = "127.0.0.1:$exitPort"
        }

        connectedSinceEpochMs = System.currentTimeMillis()
        detail = buildString {
            if (proven) {
                append("Exit proven")
                entry.exitIp?.let { append(": $it") }
                entry.exitRegion?.let { append(" ($it)") }
            } else {
                append("Entry ready; data-plane RX unproven after $rounds flip round(s)")
            }
            usedCarrier?.let { append(" — carrier ${it.type}") }
        }
        state.value = ConnectionState.Connected(
            sinceEpochMs = connectedSinceEpochMs!!,
            socksAddress = socksAddress,
            detail = detail,
        )
    }

    private fun buildSpawnOptions(
        options: Map<String, String>,
        carrier: MasqueCarrier,
    ): AetherSupervisor.SpawnOptions {
        val base = AetherSupervisor.SpawnOptions.fromOptions(options)
        val explicitSni = options["sni"]?.trim()?.takeIf { it.isNotEmpty() && it != "rotate" }
            ?.takeIf { SniRotation.isKnown(it) }
        // Unknown fingerprint names are rejected, not defaulted silently:
        // fromString returns null and the supervisor keeps CHROME explicitly.
        val fingerprint = TlsFingerprint.fromString(options["fingerprint"])
        return base.copy(
            protocol = base.protocol,
            carrier = carrier.type,
            sni = explicitSni,
            fingerprint = fingerprint?.name ?: base.fingerprint,
        )
    }

    override suspend fun disconnect() {
        state.value = ConnectionState.Disconnecting("Stopping WayOut pipeline")
        withContext(Dispatchers.IO) {
            runCatching { xrayChainLauncher?.stopExit() }
            supervisor.stop()
        }
        connectedSinceEpochMs = null
        state.value = ConnectionState.Disconnected
    }

    override suspend fun restart(profile: EngineProfile?) {
        disconnect()
        connect(profile)
    }

    override fun getState(): StateFlow<ConnectionState> = state.asStateFlow()

    /** The app wires the tunnel's statistics flow in via [attachStatsSource]. */
    fun attachStatsSource(source: com.tala.vpn.aether.AetherEngine.StatsSource) {
        statsSource = source
    }

    override fun getStatistics(): StateFlow<EngineStatistics?> =
        statsSource?.current() ?: fallbackStats

    override fun getDiagnostics(): EngineDiagnostics {
        val info = native.detect()
        val readiness = supervisor.readinessSnapshot().map { record ->
            ReadinessCheck(
                name = record.name,
                status = if (record.passed) CheckStatus.PASSED else CheckStatus.FAILED,
                detail = record.detail,
                durationMs = record.durationMs,
            )
        }
        return EngineDiagnostics(
            engineId = id,
            nativeLibraryFound = info.found,
            nativeLibraryPath = info.path,
            coreVersion = info.version,
            startedAtEpochMs = supervisor.startedAt(),
            stoppedAtEpochMs = supervisor.stoppedAt(),
            lastError = lastError,
            readinessChecks = readiness,
            redactedLog = supervisor.logSnapshot(),
            permissionStatus = when {
                permissionGranted -> PermissionStatus.GRANTED
                state.value is ConnectionState.Error &&
                    lastError?.code == VpnErrorCode.VPN_PERMISSION_DENIED ->
                    PermissionStatus.NOT_GRANTED
                else -> PermissionStatus.UNKNOWN
            },
        )
    }

    override suspend fun release() {
        disconnect()
    }

    private fun fail(error: VpnError) {
        lastError = error
        state.value = ConnectionState.Error(error.message, error)
    }

    companion object {
        /** Options key carrying the JSON-serialized [ParsedProfile] of the exit hop. */
        const val OPT_PARSED_PROFILE = "parsed_profile"
        /** Options key carrying the NetworkMonitor's SSID-less network id. */
        const val OPT_NETWORK_KEY = "network_key"
        /** Options key: data-plane RX proof budget, seconds (default 20). */
        const val OPT_RX_BUDGET_SEC = "rx_budget_sec"
        const val DEFAULT_NETWORK_KEY = "default"
        const val DEFAULT_RX_BUDGET_SEC = 20

        private val json = Json { ignoreUnknownKeys = true }
    }
}
