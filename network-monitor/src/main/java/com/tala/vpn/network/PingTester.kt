// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.network

import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * REAL TCP-connect latency measurement (SYN → connect() completion, not
 * ICMP). Numbers are only produced from actual sockets — failures yield
 * null, never a fabricated value.
 */
object PingTester {

    /**
     * Measures the wall-clock time to complete a TCP connection to
     * [host]:[port]. Returns null on timeout/refusal/DNS failure.
     */
    suspend fun tcpPing(host: String, port: Int, timeoutMs: Int = 5000): Int? =
        withContext(Dispatchers.IO) {
            val socket = Socket()
            try {
                val start = System.nanoTime()
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                ((System.nanoTime() - start) / 1_000_000L).toInt()
            } catch (e: Exception) {
                null
            } finally {
                runCatching { socket.close() }
            }
        }

    /**
     * Performs [count] consecutive probes separated by [intervalMs].
     * Null entries are real failures and are preserved in the series.
     */
    suspend fun pingSeries(
        host: String,
        port: Int,
        count: Int = 4,
        intervalMs: Long = 300,
        timeoutMs: Int = 5000,
    ): List<Int?> {
        val out = ArrayList<Int?>(count)
        repeat(count) { i ->
            out += tcpPing(host, port, timeoutMs)
            if (i < count - 1) delay(intervalMs)
        }
        return out
    }

    /** Median of the successful samples; null when every probe failed. */
    fun median(series: List<Int?>): Int? {
        val values = series.filterNotNull().sorted()
        if (values.isEmpty()) return null
        return if (values.size % 2 == 1) {
            values[values.size / 2]
        } else {
            val a = values[values.size / 2 - 1].toDouble()
            val b = values[values.size / 2].toDouble()
            Math.round((a + b) / 2.0).toInt()
        }
    }

    /** Mean absolute jitter between consecutive successful samples. */
    fun jitterMs(series: List<Int?>): Double? {
        val values = series.filterNotNull()
        if (values.size < 2) return null
        var sum = 0.0
        for (i in 1 until values.size) {
            sum += Math.abs(values[i] - values[i - 1]).toDouble()
        }
        return sum / (values.size - 1)
    }
}
