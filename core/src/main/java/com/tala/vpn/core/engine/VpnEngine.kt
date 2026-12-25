// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.engine

import com.tala.vpn.core.contract.ConnectionState
import kotlinx.coroutines.flow.StateFlow

/**
 * The common contract every engine adapter must implement
 * (development brief, section 1).
 *
 * Rules enforced by [com.tala.vpn.core.engine.ConnectionManager]:
 *  - No engine is ever started before the previous one is fully stopped.
 *  - Only ONE VpnService instance exists in the whole app; engines are
 *    pipelines supervised by it, never standalone VPN services.
 *  - [prepare] must succeed (VpnService.prepare dialog accepted) before
 *    any [connect] call.
 */
interface VpnEngine {
    /** Stable identity of this engine. */
    val id: EngineId

    /**
     * Real engine metadata read from the running environment:
     * detected version of the underlying core, native library presence,
     * ABI of the shipped binary. Adapters MUST NOT hardcode fake versions.
     */
    fun engineInfo(): EngineInfo

    /** One-time, idempotent resource setup (dirs, ports, config files). */
    suspend fun initialize()

    /** Check/obtain the Android VPN permission. Returns true when prepared. */
    suspend fun prepare(): Boolean

    /** Bring the engine pipeline up. Suspends until the tunnel is proven. */
    suspend fun connect(profile: EngineProfile?)

    /** Tear the engine pipeline down. Idempotent. */
    suspend fun disconnect()

    /** Stop, then start again with the same profile. */
    suspend fun restart(profile: EngineProfile?)

    /** Live connection state (hot StateFlow). */
    fun getState(): StateFlow<ConnectionState>

    /** Live traffic statistics; null values when not measurable yet. */
    fun getStatistics(): StateFlow<EngineStatistics?>

    /**
     * Last diagnostics snapshot of this engine (bootstrap log, readiness
     * checks, native library status). Secret values are redacted upstream.
     */
    fun getDiagnostics(): EngineDiagnostics?

    /** Release all held resources (processes, ports, file handles). */
    suspend fun release()
}

/** Minimal, engine-agnostic selection for a connect call. */
data class EngineProfile(
    val profileId: String?,
    val engineId: EngineId,
    /** Chain order (entry → exit). Single-element list = solo engine. */
    val chain: List<EngineId> = listOf(engineId),
    val options: Map<String, String> = emptyMap(),
)
