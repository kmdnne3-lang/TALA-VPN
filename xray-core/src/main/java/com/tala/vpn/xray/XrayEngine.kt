// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.xray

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
import com.tala.vpn.core.model.ParsedProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The Xray engine adapter (EngineId.XRAY): runs the bundled official
 * Xray core as a solo EXIT engine — device traffic reaches it through
 * the shared TUN's SOCKS routing and leaves through the profile's
 * outbound.
 *
 * The profile arrives in the EngineProfile options under
 * "parsed_profile" as JSON (kotlinx serialization of [ParsedProfile]);
 * a missing or unparsable profile is a hard INVALID_PROFILE error —
 * never a guessed default outbound.
 */
class XrayEngine(
    private val context: Context,
    /** Resolves the Android VPN permission; the app wires VpnService.prepare here. */
    private val prepareHook: suspend () -> Boolean,
) : VpnEngine {

    private val native = XrayNative(context)
    private val process = XrayProcess(context)

    private val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val fallbackStats = MutableStateFlow<EngineStatistics?>(null)

    @Volatile
    private var statsSource: com.tala.vpn.aether.AetherEngine.StatsSource? = null

    @Volatile
    private var lastError: VpnError? = null

    @Volatile
    private var permissionGranted: Boolean = false

    private var connectedSinceEpochMs: Long? = null
    private var servingPort: Int? = null

    override val id: EngineId = EngineId.XRAY

    val capabilities: EngineCapabilities = EngineCapabilities(
        ipv6 = true,
        customDns = true,
        customMtu = true,
        perAppRouting = true,
        killSwitch = true,
        udp = true, // depends on the protocol; the tunnel still hands UDP flows over
        chainCapable = true,
        chainRoles = setOf(ChainRole.EXIT),
        protocols = setOf(
            "VLESS",
            "VMESS",
            "TROJAN",
            "SHADOWSOCKS",
            "SOCKS",
            "WIREGUARD-outbound",
            "HTTP",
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
            abi = null, // the Xray binary comes from XTLS's own Android builds
            selectable = id.selectable,
        )
    }

    override suspend fun initialize() {
        withContext(Dispatchers.IO) {
            File(context.noBackupFilesDir, "xray").mkdirs()
        }
    }

    override suspend fun prepare(): Boolean {
        permissionGranted = withContext(Dispatchers.Main) { prepareHook() }
        return permissionGranted
    }

    override suspend fun connect(profile: EngineProfile?) {
        val status = native.detect()
        if (!status.found) {
            fail(
                VpnError(
                    VpnErrorCode.NATIVE_LIBRARY_MISSING,
                    "This APK does not contain the Xray core (libxray.so). " +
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

        val parsed = profile?.options?.get(OPT_PARSED_PROFILE)?.let { raw ->
            try {
                json.decodeFromString<ParsedProfile>(raw)
            } catch (e: Exception) {
                fail(
                    VpnError(
                        VpnErrorCode.INVALID_PROFILE,
                        "The profile JSON under \"$OPT_PARSED_PROFILE\" could not be " +
                            "parsed: ${e.message}",
                        hint = "reimport_profile",
                    ),
                )
                return
            }
        } ?: run {
            fail(
                VpnError(
                    VpnErrorCode.INVALID_PROFILE,
                    "Xray connect needs a parsed profile in the options key " +
                        "\"$OPT_PARSED_PROFILE\".",
                    hint = "select_profile",
                ),
            )
            return
        }

        process.setListener(object : XrayProcess.Listener {
            override fun onLog(line: String) {
                if (state.value is ConnectionState.Connecting ||
                    state.value is ConnectionState.Preparing
                ) {
                    state.value = ConnectionState.Connecting(line.take(LOG_DETAIL_MAX))
                }
            }

            override fun onUnexpectedDeath(exitCode: Int?) {
                if (state.value.isConnected) {
                    fail(
                        VpnError(
                            VpnErrorCode.ENGINE_CRASHED,
                            "Xray process exited unexpectedly (code $exitCode) " +
                                "after $restartsObserved automatic restart(s).",
                            hint = "retry_connection",
                        ),
                    )
                    // Consumed: the diagnostic reflects the crashes that happened.
                    restartsObserved = process.restartCount()
                }
            }
        })

        val port = withContext(Dispatchers.IO) {
            PortProbe.pickFreePort()
        }
        state.value = ConnectionState.Connecting("Starting Xray core")

        val config = try {
            XrayConfigBuilder.buildConfig(
                servingPort = port,
                profile = parsed,
                entrySocksPort = null,
            )
        } catch (e: IllegalArgumentException) {
            fail(
                VpnError(
                    VpnErrorCode.INVALID_PROFILE,
                    "Profile ${parsed.id} cannot be turned into an Xray config: ${e.message}",
                    hint = "check_profile",
                ),
            )
            return
        }

        try {
            withContext(Dispatchers.IO) { process.start(config.toString(), tag = parsed.id.take(24)) }
        } catch (e: IllegalStateException) {
            fail(
                VpnError(
                    VpnErrorCode.ENGINE_INITIALIZATION_FAILED,
                    e.message ?: "Xray process failed to start",
                    hint = "retry_connection",
                    cause = e,
                ),
            )
            return
        }

        // Readiness: the inbound answers a real SOCKS5 greeting.
        val deadline = System.currentTimeMillis() + READINESS_TIMEOUT_MS
        var ready = false
        while (System.currentTimeMillis() < deadline) {
            if (!withContext(Dispatchers.IO) { process.isAlive() }) break
            if (withContext(Dispatchers.IO) { process.answersSocks(port) }) {
                ready = true
                break
            }
            try {
                Thread.sleep(READINESS_POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        if (!ready) {
            withContext(Dispatchers.IO) { process.stop() }
            fail(
                VpnError(
                    VpnErrorCode.CONNECTION_TIMEOUT,
                    if (process.isAlive()) {
                        "Xray inbound did not answer its SOCKS greeting within " +
                            "${READINESS_TIMEOUT_MS / 1000}s on 127.0.0.1:$port"
                    } else {
                        "Xray process exited during startup " +
                            "(log: ${process.logSnapshot().lastOrNull() ?: "no output"})"
                    },
                    hint = "check_profile",
                ),
            )
            return
        }

        servingPort = port
        connectedSinceEpochMs = System.currentTimeMillis()
        state.value = ConnectionState.Connected(
            sinceEpochMs = connectedSinceEpochMs!!,
            socksAddress = "127.0.0.1:$port",
            detail = "Xray outbound proven: ${parsed.summaryForLog()}",
        )
    }

    private var restartsObserved: Int = 0

    override suspend fun disconnect() {
        state.value = ConnectionState.Disconnecting("Stopping Xray core")
        withContext(Dispatchers.IO) { process.stop() }
        servingPort = null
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
        val status = native.detect()
        val checks = buildList {
            add(
                ReadinessCheck(
                    name = "native binary",
                    status = if (status.found) CheckStatus.PASSED else CheckStatus.FAILED,
                    detail = status.path,
                ),
            )
            if (servingPort != null) {
                add(
                    ReadinessCheck(
                        name = "socks greeting",
                        status = if (state.value.isConnected) CheckStatus.PASSED else CheckStatus.FAILED,
                        detail = "serving on 127.0.0.1:$servingPort",
                    ),
                )
            }
        }
        return EngineDiagnostics(
            engineId = id,
            nativeLibraryFound = status.found,
            nativeLibraryPath = status.path,
            coreVersion = status.version,
            startedAtEpochMs = connectedSinceEpochMs,
            // The process-level stop time is owned by XrayProcess; the
            // engine reports its own session fields honestly (null when unknown).
            stoppedAtEpochMs = null,
            lastError = lastError,
            readinessChecks = checks,
            redactedLog = process.logSnapshot(),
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
        /** Options key carrying the JSON-serialized ParsedProfile. */
        const val OPT_PARSED_PROFILE = "parsed_profile"
        const val READINESS_TIMEOUT_MS = 15_000L
        const val READINESS_POLL_MS = 200L
        const val LOG_DETAIL_MAX = 200
        private val json = Json { ignoreUnknownKeys = true }
    }
}
