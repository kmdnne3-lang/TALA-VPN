// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.aimobix

import android.content.Context
import com.tala.vpn.core.contract.ConnectionState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The Aimobix engine adapter is the ANTI-FAKE-ENGINE pattern: TALA
 * reports the integration as honestly not available instead of
 * pretending.
 *
 * Behavior contract:
 *  * engineInfo: coreVersion null (nothing measurable exists);
 *  * initialize(): a no-op (nothing to set up);
 *  * prepare(): false — there is nothing to prepare a tunnel for;
 *  * connect(): raises VpnError(DEPENDENCY_MISSING) with the real
 *    documented reason every time;
 *  * getStatistics(): always null values (never fabricated);
 *  * getDiagnostics(): the real CapabilityProbe report;
 *  * selectable = false: the UI must not offer this as a connection.
 *
 * Its [id] is EngineId.AIMOBIIX (a non-selectable, documented entry
 * in the core enum).
 */
class AimobixEngine(
    @Suppress("unused") private val context: Context,
) : VpnEngine {

    override val id: EngineId = EngineId.AIMOBIX

    override fun engineInfo(): EngineInfo = EngineInfo(
        engineId = id,
        displayName = "Aimobix (documented — not available)",
        coreVersion = null,
        nativeLibraryFound = false,
        nativeLibraryPath = null,
        abi = null,
        selectable = false,
    )

    override suspend fun initialize() {
        // Nothing to initialize: no SDK, no core, no resources exist.
    }

    override suspend fun prepare(): Boolean = false

    override suspend fun connect(profile: EngineProfile?) {
        state.value = ConnectionState.Error(
            DETAIL,
            VpnError(
                VpnErrorCode.DEPENDENCY_MISSING,
                DETAIL,
                hint = "see_capability_report",
            ),
        )
        throw IllegalStateException(DETAIL)
    }

    override suspend fun disconnect() {
        state.value = ConnectionState.Disconnected
    }

    override suspend fun restart(profile: EngineProfile?) {
        // There is nothing to restart: refuse through the same honest error.
        connect(profile)
    }

    override fun getState(): StateFlow<ConnectionState> = state.asStateFlow()

    override fun getStatistics(): StateFlow<EngineStatistics?> = emptyStats

    override fun getDiagnostics(): EngineDiagnostics = EngineDiagnostics(
        engineId = id,
        nativeLibraryFound = false,
        nativeLibraryPath = null,
        coreVersion = null,
        startedAtEpochMs = null,
        stoppedAtEpochMs = null,
        lastError = VpnError(VpnErrorCode.DEPENDENCY_MISSING, DETAIL),
        readinessChecks = CapabilityProbe.probe().map { method ->
            ReadinessCheck(
                name = method.name,
                status = CheckStatus.SKIPPED,
                detail = "${method.reason} Official route: ${method.officialReference}",
            )
        } + ReadinessCheck(
            name = "Aimobix repository",
            status = CheckStatus.FAILED,
            detail = CapabilityProbe.AIMOBIX_BLOCKER,
        ),
        redactedLog = listOf(CapabilityProbe.AIMOBIX_BLOCKER) +
            CapabilityProbe.probe().map { "${it.name}: ${it.reason}" },
        permissionStatus = PermissionStatus.UNKNOWN,
    )

    override suspend fun release() {
        state.value = ConnectionState.Disconnected
    }

    private val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val emptyStats = MutableStateFlow<EngineStatistics?>(null)

    companion object {
        const val DETAIL: String =
            "Aimobix provides no SDK or source to integrate; see the " +
                "CapabilityProbe report for the per-method facts."
    }
}
