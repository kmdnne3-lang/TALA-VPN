// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.update

/**
 * Pure, allocation-light semantic-ish version comparison.
 *
 * Rules:
 *  - an optional leading "v"/"V" is stripped ("v1.2.3" == "1.2.3");
 *  - dot-separated segments compare numerically first, then lexically for
 *    non-numeric tails (1.2.3 < 1.2.4, 1.2.3a < 1.2.3b);
 *  - a segment-less tail (release) outranks a suffixed one (1.0.0 > 1.0.0-rc);
 *  - missing trailing segments count as 0 (1.2 == 1.2.0).
 */
object VersionComparator {

    fun compare(a: String, b: String): Int {
        val ta = tokens(a)
        val tb = tokens(b)
        val n = maxOf(ta.size, tb.size)
        for (i in 0 until n) {
            val (na, sa) = ta.getOrElse(i) { 0L to "" }
            val (nb, sb) = tb.getOrElse(i) { 0L to "" }
            if (na != nb) return na.compareTo(nb)
            // Release tail (empty) outranks any pre-release tail.
            if (sa.isEmpty() && sb.isEmpty()) continue
            if (sa.isEmpty()) return 1
            if (sb.isEmpty()) return -1
            val c = sa.compareTo(sb)
            if (c != 0) return c
        }
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    private fun tokens(version: String): List<Pair<Long, String>> =
        version.trim().removePrefix("v").removePrefix("V")
            .split('.')
            .map { segment ->
                val digits = segment.takeWhile { it.isDigit() }
                val num = digits.toLongOrNull() ?: 0L
                num to segment.substring(digits.length).lowercase()
            }
}
