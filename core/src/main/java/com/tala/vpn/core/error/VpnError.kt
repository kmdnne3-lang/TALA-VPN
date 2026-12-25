// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.error

/**
 * Complete error taxonomy of TALA VPN (development brief, section 13).
 * Every engine adapter must map its native failures into these codes;
 * the UI shows a human-readable, localized message — never a crash.
 */
enum class VpnErrorCode {
    ENGINE_INITIALIZATION_FAILED,
    NATIVE_LIBRARY_MISSING,
    VPN_PERMISSION_DENIED,
    INVALID_PROFILE,
    SUBSCRIPTION_UNAVAILABLE,
    CONNECTION_TIMEOUT,
    DNS_ERROR,
    NETWORK_UNAVAILABLE,
    ENGINE_CRASHED,
    INCOMPATIBLE_PROTOCOL,
    DEPENDENCY_MISSING,
    CHAIN_INCOMPATIBLE,
    KILL_SWITCH_BLOCKED,
    UNKNOWN,
}

data class VpnError(
    val code: VpnErrorCode,
    /** Technical message for diagnostics (secrets must be redacted upstream). */
    val message: String,
    /** Optional remediation hint key for the UI (e.g. "grant_vpn_permission"). */
    val hint: String? = null,
    val cause: Throwable? = null,
) {
    /** True when the user can retry the same action after fixing the cause. */
    val isRetryable: Boolean
        get() = code in setOf(
            VpnErrorCode.CONNECTION_TIMEOUT,
            VpnErrorCode.NETWORK_UNAVAILABLE,
            VpnErrorCode.ENGINE_CRASHED,
            VpnErrorCode.DNS_ERROR,
            VpnErrorCode.SUBSCRIPTION_UNAVAILABLE,
        )
}
