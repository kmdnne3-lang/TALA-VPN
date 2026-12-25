// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.aether

import android.content.Context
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * The Aether engine adapter (EngineId.AETHER).
 *
 * Pipeline: initialize work dir → start [AetherSupervisor] (spawns the
 * bundled Rust core) → wait for the SOCKS5 greeting → publish Connected
 * with the core's loopback SOCKS address. The tunnel (single VpnService)
 * routes device traffic into that SOCKS listener; this engine never
 * creates its own VpnService.
 *
 * Statistics come exclusively from the tunnel's own measurements,
 * wired in by the app through [StatsSource]. When no source is
 * attached, [getStatistics] yields null values — never fabricated ones.
 */
class AetherEngine(
    private val context: Context,
    /** Resolves the Android VPN permission; the app wires VpnService.prepare here. */
    private val prepareHook: suspend () -> Boolean,
) : VpnEngine {

    /**
     * Bridge for tunnel-measured statistics. The app attaches the single
     * TUN's StateFlow once traffic routing is up; engines never invent stats.
     */
    fun interface StatsSource {
        fun current(): StateFlow<EngineStatistics?>
    }

    private val native = AetherNative(context)
    private val supervisor = AetherSupervisor(context, native)

    private val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val fallbackStats = MutableStateFlow<EngineStatistics?>(null)

    @Volatile
    private var statsSource: StatsSource? = null

    @Volatile
    private var lastError: VpnError? = null

    @Volatile
    private var permissionGranted: Boolean = false

    private var connectedSinceEpochMs: Long? = null

    override val id: EngineId = EngineId.AETHER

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
        // Idempotent: create the private work dir the core writes its
        // identity TOMLs into. No other one-time resources are needed.
        withContext(Dispatchers.IO) {
            supervisor.workDir().mkdirs()
        }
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
        val spawnOptions = AetherSupervisor.SpawnOptions.fromOptions(options)

        state.value = ConnectionState.Preparing("Initializing Aether work dir")
        initialize()

        supervisor.onNarration = { detail ->
            // Publish real bootstrap narration as the Connecting detail.
            if (state.value is ConnectionState.Connecting || state.value is ConnectionState.Preparing) {
                state.value = ConnectionState.Connecting(detail)
            }
        }
        supervisor.onDeath = { exitCode ->
            // Unexpected death of a live session (intentional stops never fire this).
            val wasConnected = state.value.isConnected
            if (wasConnected) {
                fail(
                    VpnError(
                        VpnErrorCode.ENGINE_CRASHED,
                        "Aether core exited unexpectedly (code $exitCode).",
                        hint = "retry_connection",
                    ),
                )
            }
        }

        state.value = ConnectionState.Connecting("Starting Aether core")
        val outcome = withContext(Dispatchers.IO) { supervisor.start(spawnOptions) }
        if (!outcome.ready) {
            fail(
                VpnError(
                    VpnErrorCode.CONNECTION_TIMEOUT,
                    outcome.lastError ?: "Aether core did not answer its SOCKS greeting " +
                        "within ${spawnOptions.connectTimeoutSec}s " +
                        "(${outcome.attempts} rotation attempt(s)).",
                    hint = "check_network",
                ),
            )
            return
        }

        connectedSinceEpochMs = System.currentTimeMillis()
        val detail = outcome.exitIp?.let { ip ->
            val region = outcome.exitRegion
            if (region != null) "Exit proven: $ip ($region)" else "Exit proven: $ip"
        }
        state.value = ConnectionState.Connected(
            sinceEpochMs = connectedSinceEpochMs!!,
            socksAddress = "127.0.0.1:${outcome.socksPort}",
            detail = detail,
        )
    }

    override suspend fun disconnect() {
        state.value = ConnectionState.Disconnecting("Stopping Aether core")
        withContext(Dispatchers.IO) { supervisor.stop() }
        connectedSinceEpochMs = null
        state.value = ConnectionState.Disconnected
    }

    override suspend fun restart(profile: EngineProfile?) {
        disconnect()
        connect(profile)
    }

    override fun getState(): StateFlow<ConnectionState> = state.asStateFlow()

    /** The app wires the tunnel's statistics flow in; until then null values. */
    fun attachStatsSource(source: StatsSource) {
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
            // Every ring-log line was already redacted by the supervisor
            // at ingestion; the snapshot is safe to display or export.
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

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = id.hashCode()

    val capabilities: EngineCapabilities = EngineCapabilities(
        ipv6 = true,
        customDns = true,
        customMtu = true,
        perAppRouting = true,   // handled by the shared tunnel
        killSwitch = true,      // handled by the shared tunnel
        udp = true,             // WARP carries UDP (WireGuard / MASQUE)
        chainCapable = true,
        chainRoles = setOf(ChainRole.ENTRY),
        protocols = setOf(
            "WARP-WireGuard",
            "WARP-MASQUE",
            "WARP-H2",
            "WARP-H3-STUN",
        ),
    )

    private fun fail(error: VpnError) {
        lastError = error
        state.value = ConnectionState.Error(error.message, error)
    }
}
