// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.bridge

import com.tala.vpn.core.engine.EngineStatistics
import com.tala.vpn.vpn.TunnelEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Maps the tunnel's raw byte counters (TunnelEvents.tunnelStats:
 * LongArray[2] = down/up, reported once per second by the native stack)
 * into the engine-agnostic [EngineStatistics].
 *
 * Every published value is computed from real counter deltas: the rates
 * are actual bytes-per-second between two consecutive native samples and
 * ping is always null (nothing here fabricates a latency number).
 */
class TunnelStatsMapper(scope: CoroutineScope) {

    private val _stats = MutableStateFlow<EngineStatistics?>(null)
    val stats: StateFlow<EngineStatistics?> = _stats

    private var lastDown: Long? = null
    private var lastUp: Long? = null
    private var lastTs: Long? = null

    init {
        scope.launch {
            TunnelEvents.tunnelStats.collect { raw ->
                if (raw == null || raw.size < 2) {
                    // Tunnel fully stopped: clear the derived stats.
                    lastDown = null
                    lastUp = null
                    lastTs = null
                    _stats.value = null
                    return@collect
                }
                val now = System.currentTimeMillis()
                val down = raw[0]
                val up = raw[1]
                val downBps = computeBps(lastDown, down, lastTs, now)
                val upBps = computeBps(lastUp, up, lastTs, now)
                lastDown = down
                lastUp = up
                lastTs = now
                _stats.value = EngineStatistics(
                    downloadBytes = down,
                    uploadBytes = up,
                    downloadBps = downBps,
                    uploadBps = upBps,
                    pingMs = null,
                    connectedMs = 0L,
                )
            }
        }
    }

    private fun computeBps(prev: Long?, current: Long, prevTs: Long?, now: Long): Long {
        if (prev == null || prevTs == null) return 0L
        val dtMs = (now - prevTs).coerceAtLeast(1)
        val dBytes = (current - prev).coerceAtLeast(0)
        return dBytes * 1000L / dtMs
    }
}
