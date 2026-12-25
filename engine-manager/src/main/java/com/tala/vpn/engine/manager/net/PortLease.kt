// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager.net

import java.net.InetAddress
import java.net.ServerSocket

/**
 * Finds a genuinely free loopback TCP port by bind-probing with
 * [ServerSocket]. No port is ever assumed free without a real bind.
 */
object PortLease {

    fun isFree(port: Int): Boolean = try {
        ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { true }
    } catch (e: Exception) {
        false
    }

    /**
     * Probes [preferred], [preferred]+1, ... up to [maxAttempts] ports.
     * Falls back to an OS-assigned ephemeral port when none of the
     * preferred range is available.
     */
    fun findFreePort(preferred: Int = 10808, maxAttempts: Int = 64): Int {
        for (i in 0 until maxAttempts) {
            val candidate = preferred + i
            if (candidate !in 1024..65535) continue
            if (isFree(candidate)) return candidate
        }
        return ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    }
}
