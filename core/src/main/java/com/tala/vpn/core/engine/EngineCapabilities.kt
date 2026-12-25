// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.engine

import com.tala.vpn.core.error.VpnError

/** What a given engine actually supports at runtime (feature gating in UI). */
data class EngineCapabilities(
    val ipv6: Boolean,
    val customDns: Boolean,
    val customMtu: Boolean,
    val perAppRouting: Boolean,
    val killSwitch: Boolean,
    val udp: Boolean,
    val chainCapable: Boolean,
    /** Carriers this engine can act as in a chain (entry / exit / both). */
    val chainRoles: Set<ChainRole>,
    /** Protocol names this engine can serve, e.g. ["VLESS","VMess","Trojan"]. */
    val protocols: Set<String>,
)

enum class ChainRole { ENTRY, EXIT }

/** Live traffic statistics — every value measured, never fabricated. */
data class EngineStatistics(
    val downloadBytes: Long,
    val uploadBytes: Long,
    val downloadBps: Long,
    val uploadBps: Long,
    /** Round-trip latency in ms, measured through the active tunnel, or null. */
    val pingMs: Int?,
    val connectedMs: Long,
)

/**
 * Diagnostics snapshot. IMPORTANT: fields must never contain secrets —
 * adapters redact UUIDs/keys/tokens before populating [redactedLog].
 */
data class EngineDiagnostics(
    val engineId: EngineId,
    val nativeLibraryFound: Boolean,
    val nativeLibraryPath: String?,
    val coreVersion: String?,
    val startedAtEpochMs: Long?,
    val stoppedAtEpochMs: Long?,
    val lastError: VpnError?,
    val readinessChecks: List<ReadinessCheck>,
    /** Timestamped, redacted bootstrap/progress log lines. */
    val redactedLog: List<String>,
    val permissionStatus: PermissionStatus,
)

enum class PermissionStatus { GRANTED, NOT_GRANTED, UNKNOWN }

enum class CheckStatus { PENDING, RUNNING, PASSED, FAILED, SKIPPED }

data class ReadinessCheck(
    val name: String,
    val status: CheckStatus,
    val detail: String? = null,
    val durationMs: Long? = null,
)
