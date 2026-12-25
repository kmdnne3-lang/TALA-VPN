// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.contract

/**
 * The single connection state machine of TALA VPN.
 *
 * Every engine adapter publishes exactly these states; the UI renders
 * real engine progress through the [detail] field (e.g. "Provisioning
 * WARP identity", "Xray outbound proven") — never fabricated steps.
 */
sealed interface ConnectionState {
    val detail: String?

    data object Disconnected : ConnectionState {
        override val detail: String? = null
    }

    data class Preparing(override val detail: String? = null) : ConnectionState

    data class Connecting(override val detail: String? = null) : ConnectionState

    data class Connected(
        val sinceEpochMs: Long,
        val socksAddress: String? = null,
        override val detail: String? = null,
    ) : ConnectionState

    data class Reconnecting(
        val attempt: Int,
        val maxAttempts: Int,
        override val detail: String? = null,
    ) : ConnectionState

    data class Disconnecting(override val detail: String? = null) : ConnectionState

    data class Error(override val detail: String?, val error: com.tala.vpn.core.error.VpnError) :
        ConnectionState

    val isBusy: Boolean
        get() = this is Preparing || this is Connecting || this is Reconnecting ||
            this is Disconnecting

    val isConnected: Boolean
        get() = this is Connected
}
