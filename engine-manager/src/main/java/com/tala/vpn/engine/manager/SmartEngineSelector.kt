// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager

import android.os.Build
import com.tala.vpn.core.engine.EngineId
import kotlin.math.exp
import kotlin.math.min

/** Input row describing one candidate engine (all values measured/declared). */
data class SmartCandidate(
    val engineId: EngineId,
    val displayName: String,
    /** Minimum Android API level the engine's native core supports. */
    val minAndroidApi: Int,
    /** Real result of the native-library presence probe. */
    val nativeLibraryPresent: Boolean,
)

/** Current network facts passed in by the caller (measured, not guessed). */
data class NetworkFacts(
    val online: Boolean,
    val metered: Boolean,
    val ipv6Available: Boolean,
)

data class SmartRecommendation(
    val engineId: EngineId,
    /**
     * Score in roughly [-1.0, 1.0]; Double.NEGATIVE_INFINITY for vetoed
     * engines. Null proven latency contributes exactly 0 — never a guess.
     */
    val score: Double,
    /** Human-readable, factual reasons (Persian). */
    val reasons: List<String>,
    val vetoed: Boolean,
)

/**
 * Honest, data-driven engine recommendation.
 *
 * Score = recency-weighted success/failure history
 *       + proven latency (0 contribution when never measured)
 *       - failure-streak penalty
 *       - hard vetoes (native library missing, Android version too old,
 *         network offline).
 */
class SmartEngineSelector(
    /** Snapshot of real per-engine outcome records (from [EngineHistoryStore]). */
    private val historySnapshot: suspend () -> Map<EngineId, EngineHistoryStore.EngineRecord>,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val currentApi: Int = Build.VERSION.SDK_INT,
) {

    suspend fun rank(
        candidates: List<SmartCandidate>,
        network: NetworkFacts,
    ): List<SmartRecommendation> {
        val now = nowMs()
        val history = historySnapshot()
        val scored = candidates.map { candidate ->
            score(candidate, history[candidate.engineId], network, now)
        }
        return scored.sortedByDescending { it.score }
    }

    private fun score(
        candidate: SmartCandidate,
        record: EngineHistoryStore.EngineRecord?,
        network: NetworkFacts,
        now: Long,
    ): SmartRecommendation {
        // ---- hard vetoes ----
        if (!network.online) {
            return SmartRecommendation(
                candidate.engineId,
                Double.NEGATIVE_INFINITY,
                listOf("حذف‌شده: شبکه در دسترس نیست"),
                vetoed = true,
            )
        }
        if (!candidate.nativeLibraryPresent) {
            return SmartRecommendation(
                candidate.engineId,
                Double.NEGATIVE_INFINITY,
                listOf("حذف‌شده: کتابخانه بومی این موتور در نصب فعلی موجود نیست"),
                vetoed = true,
            )
        }
        if (currentApi < candidate.minAndroidApi) {
            return SmartRecommendation(
                candidate.engineId,
                Double.NEGATIVE_INFINITY,
                listOf("حذف‌شده: ناسازگار با Android ${faDigits(currentApi)}؛ حداقل نسخه ${faDigits(candidate.minAndroidApi)} است"),
                vetoed = true,
            )
        }

        var score = 0.0
        val reasons = mutableListOf<String>()

        if (record == null) {
            reasons += "بدون سابقه ثبت‌شده"
        } else {
            val successNewer =
                record.lastSuccessAt != null &&
                    (record.lastFailureAt == null || record.lastSuccessAt >= record.lastFailureAt)
            record.lastSuccessAt?.let { successAt ->
                val recency = recencyWeight(successAt, now)
                if (successNewer) {
                    score += SUCCESS_RECENT_WEIGHT * recency
                    reasons += "آخرین اتصال موفق ${relativeTimeFa(successAt, now)}"
                } else {
                    // A real success exists, but a later real failure happened.
                    score += SUCCESS_OLD_WEIGHT * recency
                }
            }
            record.lastFailureAt?.let { failureAt ->
                if (!successNewer) {
                    val recency = recencyWeight(failureAt, now)
                    score -= FAILURE_RECENT_WEIGHT * recency
                    reasons += "آخرین تلاش ناموفق ${relativeTimeFa(failureAt, now)}"
                    record.lastErrorCode?.let { code ->
                        reasons += "آخرین خطا: $code"
                    }
                }
            }
            if (record.failureStreak > 0) {
                score -= STREAK_PENALTY * min(record.failureStreak, STREAK_CAP)
                if (record.failureStreak >= 2) {
                    reasons += "${faDigits(record.failureStreak)} بار متوالی ناموفق"
                }
            }
            // Proven latency: only real measured averages contribute.
            record.avgProvenPingMs?.let { ping ->
                val latencyScore = ((LATENCY_CEIL_MS.toDouble() - ping.coerceAtMost(LATENCY_CEIL_MS)) / LATENCY_CEIL_MS) * LATENCY_WEIGHT
                score += latencyScore
                reasons += "تأخیر اثبات‌شده: ${faDigits(ping)} میلی‌ثانیه"
            }
        }
        return SmartRecommendation(candidate.engineId, score, reasons, vetoed = false)
    }

    /** Exponential decay with a one-week half-life-ish scale (168h). */
    private fun recencyWeight(thenMs: Long, nowMs: Long): Double {
        val hours = ((nowMs - thenMs).coerceAtLeast(0)) / 3_600_000.0
        return exp(-hours / DECAY_HOURS)
    }

    companion object {
        private const val SUCCESS_RECENT_WEIGHT = 0.5
        private const val SUCCESS_OLD_WEIGHT = 0.2
        private const val FAILURE_RECENT_WEIGHT = 0.4
        private const val STREAK_PENALTY = 0.15
        private const val STREAK_CAP = 5
        private const val LATENCY_WEIGHT = 0.4
        private const val LATENCY_CEIL_MS = 500
        private const val DECAY_HOURS = 168.0

        fun faDigits(n: Int): String = n.toString().map { c ->
            if (c in '0'..'9') ('۰' + (c - '0')) else c
        }.joinToString("")

        fun relativeTimeFa(thenMs: Long, nowMs: Long): String {
            val minutes = (nowMs - thenMs).coerceAtLeast(0) / 60_000
            return when {
                minutes < 1 -> "همین حالا"
                minutes < 60 -> "${faDigits(minutes.toInt())} دقیقه پیش"
                minutes < 24 * 60 -> "${faDigits((minutes / 60).toInt())} ساعت پیش"
                else -> "${faDigits((minutes / (24 * 60)).toInt())} روز پیش"
            }
        }
    }
}
