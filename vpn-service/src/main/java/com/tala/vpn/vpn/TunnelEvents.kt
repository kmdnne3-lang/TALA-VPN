// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.vpn

import com.tala.vpn.core.error.VpnError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared, process-wide tunnel events. The single [TalaVpnService] publishes
 * here; engine adapters and the UI observe. No fabricated values ever flow
 * through [tunnelStats] — the array only contains what the native tun2socks
 * actually reports.
 */
object TunnelEvents {

    /**
     * Cumulative tunnel traffic as reported by the native stack:
     * index 0 = downloaded bytes, index 1 = uploaded bytes (LongArray[2]);
     * null when not running or not yet measurable.
     */
    val tunnelStats: StateFlow<LongArray?> get() = _tunnelStats

    /** True only while the TUN device is actually up and tun2socks is running. */
    val tunnelUp: StateFlow<Boolean> get() = _tunnelUp

    /** Last fatal tunnel failure, or null. */
    val tunnelError: StateFlow<VpnError?> get() = _tunnelError

    private val _tunnelStats = MutableStateFlow<LongArray?>(null)
    private val _tunnelUp = MutableStateFlow(false)
    private val _tunnelError = MutableStateFlow<VpnError?>(null)

    /** Reset after a fully-stopped tunnel (used by the connection manager). */
    fun reset() {
        _tunnelStats.value = null
        _tunnelUp.value = false
        _tunnelError.value = null
    }

    internal fun publishStats(stats: LongArray?) {
        _tunnelStats.value = stats
    }

    internal fun publishUp(up: Boolean) {
        _tunnelUp.value = up
    }

    internal fun publishError(error: VpnError?) {
        _tunnelError.value = error
    }
}
