// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Human-readable formatting of REAL measured values (bytes, rates, durations). */
object Formatters {

    fun bytes(value: Long?): String {
        if (value == null || value <= 0L) return "0 B"
        val kb = value / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.ROOT, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.ROOT, "%.2f MB", mb)
            kb >= 1.0 -> String.format(Locale.ROOT, "%.1f KB", kb)
            else -> "$value B"
        }
    }

    /** Bits per second to a human Mbps/Mbps-fraction string. */
    fun bps(bitsPerSecond: Long?): String {
        if (bitsPerSecond == null || bitsPerSecond <= 0L) return "0 Mbps"
        val mbps = bitsPerSecond / 1_000_000.0
        return String.format(Locale.ROOT, "%.2f Mbps", mbps)
    }

    /** Fractional bps overload (speed-test results carry Double bps). */
    fun bps(bitsPerSecond: Double?): String = bps(bitsPerSecond?.toLong())

    /** Milliseconds to h:mm:ss (hours omitted when zero). */
    fun duration(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0)
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", m, s)
        }
    }

    fun dateTime(epochMs: Long?): String {
        if (epochMs == null || epochMs <= 0L) return "-"
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT)
        return df.format(Date(epochMs))
    }

    /** Persian-friendly relative time (bilingual apps keep digits locale-neutral). */
    fun relative(thenMs: Long?, nowMs: Long = System.currentTimeMillis()): String {
        if (thenMs == null || thenMs <= 0L) return "-"
        val minutes = (nowMs - thenMs).coerceAtLeast(0) / 60_000
        return when {
            minutes < 1 -> "< 1 min"
            minutes < 60 -> "$minutes min"
            minutes < 24 * 60 -> "${minutes / 60} h"
            else -> "${minutes / (24 * 60)} d"
        }
    }
}
