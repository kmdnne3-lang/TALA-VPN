// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.engine

import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.error.VpnError
import kotlinx.coroutines.flow.StateFlow

/**
 * Central Connection Manager (development brief, section 1).
 *
 * Guarantees:
 *  1. Exactly one engine pipeline runs at any time; the single
 *     [com.tala.vpn.vpn.TalaVpnService] hosts the TUN.
 *  2. A new engine is never started before the previous one reported
 *     Disconnected (or a bounded stop timeout elapsed).
 *  3. VpnService.prepare() is resolved before any connect attempt.
 *  4. Chain validation (compatibility matrix) happens BEFORE any process
 *     is spawned; incompatible chains fail fast with [VpnError.CHAIN_INCOMPATIBLE].
 */
interface ConnectionManager {
    /** Global connection state, aggregated from the active engine. */
    fun state(): StateFlow<ConnectionState>

    /** Currently active engine id, or null when disconnected. */
    fun activeEngine(): EngineId?

    /**
     * Connect using the given engine/profile. If another engine is running,
     * it is stopped first and only then the new one is launched.
     * VPN permission is checked; a missing permission yields
     * [VpnError.VPN_PERMISSION_DENIED] (the UI then triggers the system dialog).
     */
    suspend fun connect(engineId: EngineId, profile: EngineProfile?)

    suspend fun disconnect()

    suspend fun restart()

    /**
     * Validate a chain (entry → exit) against the compatibility matrix.
     * Returns null when compatible, otherwise the reason it is not.
     */
    fun validateChain(chain: List<EngineId>): String?
}

/**
 * Compatibility matrix for connection chains (development brief, section 7).
 *
 * Derived from real upstream behavior:
 *  - Aether (WARP-over-MASQUE/WireGuard) is an ENTRY; can also chain an Xray
 *    exit through `sockopt.dialerProxy` (proven in WayOut OutboundBuilder).
 *  - Xray is an EXIT (serves VLESS/VMess/Trojan/SS/SOCKS outbounds).
 *  - Tor is TCP-only: as ENTRY it forbids UDP-only carriers; as EXIT it
 *    forbids QUIC/UDP-dependent outbounds (Aether MASQUE over Tor requires
 *    the HTTP/2 carrier, per AetherMobile `--tor-reverse` behavior).
 *  - WARP and MASQUE are carriers of Aether, never standalone chain nodes.
 */
object ChainCompatibility {
    private val entryOnly = setOf(EngineId.AETHER, EngineId.WAYOUT, EngineId.LANTERN, EngineId.PSIPHON)
    private val exitOnly = setOf(EngineId.XRAY, EngineId.CUSTOM)
    private val both = setOf(EngineId.TOR, EngineId.WIREGUARD)

    fun roleOf(engine: EngineId): Set<ChainRole> = when (engine) {
        in entryOnly -> setOf(ChainRole.ENTRY)
        in exitOnly -> setOf(ChainRole.EXIT)
        in both -> setOf(ChainRole.ENTRY, ChainRole.EXIT)
        else -> emptySet()
    }

    /** Known-good two-node chains (entry, exit). */
    val provenChains: Set<Pair<EngineId, EngineId>> = setOf(
        EngineId.AETHER to EngineId.XRAY,
        EngineId.WAYOUT to EngineId.XRAY,
        EngineId.AETHER to EngineId.TOR,
        EngineId.XRAY to EngineId.TOR, // Xray outbound "freedom/vmess" behind Tor — TCP only
        EngineId.LANTERN to EngineId.PSIPHON,
    )

    /**
     * @return null if compatible, otherwise a human-readable reason.
     */
    fun validate(chain: List<EngineId>): String? {
        if (chain.isEmpty()) return "chain is empty"
        if (chain.any { !it.selectable }) {
            return "${chain.first { !it.selectable }.displayName} is a transport carrier " +
                "inside its parent engine and cannot be used as a standalone chain node"
        }
        if (chain.size == 1) return null
        if (chain.size > 3) return "chains longer than 3 hops are not supported"
        if (chain.toSet().size != chain.size) return "duplicate engine in chain"

        for (i in 0 until chain.size - 1) {
            val a = chain[i]
            val b = chain[i + 1]
            val rolesA = roleOf(a)
            val rolesB = roleOf(b)
            if (ChainRole.EXIT !in rolesA) {
                return "${a.displayName} cannot be the upstream of ${b.displayName} " +
                    "(it can only act as a chain entry)"
            }
            if (ChainRole.ENTRY !in rolesB) {
                return "${b.displayName} cannot be chained below ${a.displayName} " +
                    "(it can only act as a chain exit)"
            }
            val pair = a to b
            if (pair !in provenChains) {
                return "the chain ${a.displayName} → ${b.displayName} has not been " +
                    "proven in the upstream projects and is disabled for safety"
            }
        }
        // Tor is TCP-only: any Tor hop forbids UDP-dependent neighbors.
        if (EngineId.TOR in chain) {
            val idx = chain.indexOf(EngineId.TOR)
            val neighbors = buildList {
                if (idx > 0) add(chain[idx - 1])
                if (idx < chain.size - 1) add(chain[idx + 1])
            }
            if (EngineId.AETHER in neighbors) {
                return "Aether adjacent to Tor is only supported with the MASQUE-over-HTTP/2 " +
                    "carrier (UDP/QUIC carriers cannot pass through Tor)"
            }
        }
        return null
    }
}
