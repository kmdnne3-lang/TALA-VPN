// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tala.vpn.core.engine.EngineId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.engineHistoryStore: DataStore<Preferences> by preferencesDataStore(
    name = "tala_engine_history",
)

/**
 * Persists REAL engine outcomes only (success/failure of actual connect
 * attempts) for the smart selector. Nothing in here is ever seeded or
 * fabricated: a brand new install yields empty records everywhere.
 */
class EngineHistoryStore(private val context: Context) {

    data class EngineRecord(
        val engineId: EngineId,
        val lastSuccessAt: Long?,
        val lastFailureAt: Long?,
        val failureStreak: Int,
        /** Running average of measured (proven) connect latencies; null when never measured. */
        val avgProvenPingMs: Int?,
        val lastErrorCode: String?,
    ) {
        val isEmpty: Boolean
            get() = lastSuccessAt == null && lastFailureAt == null
    }

    private fun prefix(engineId: EngineId) = "eh_${engineId.name.lowercase()}"

    private object KeyKind {
        const val SUCCESS = "success_at"
        const val FAILURE = "failure_at"
        const val STREAK = "failure_streak"
        const val PING_AVG = "ping_avg"
        const val PING_N = "ping_n"
        const val ERROR = "last_error_code"
    }

    private fun key(engineId: EngineId, kind: String) =
        stringPreferencesKey("${prefix(engineId)}_$kind")

    private fun numKey(engineId: EngineId, kind: String) =
        longPreferencesKey("${prefix(engineId)}_$kind")

    /** Records a real successful connect; [provenPingMs] must be a measured value or null. */
    suspend fun recordSuccess(
        engineId: EngineId,
        provenPingMs: Int?,
        atEpochMs: Long = System.currentTimeMillis(),
    ) {
        context.engineHistoryStore.edit { p ->
            p[numKey(engineId, KeyKind.SUCCESS)] = atEpochMs
            p[numKey(engineId, KeyKind.STREAK)] = 0L
            if (provenPingMs != null) {
                val prevAvg = p[numKey(engineId, KeyKind.PING_AVG)]?.toInt()
                val n = p[numKey(engineId, KeyKind.PING_N)]?.toInt() ?: 0
                val newAvg = if (prevAvg == null || n == 0) {
                    provenPingMs
                } else {
                    ((prevAvg.toDouble() * n + provenPingMs) / (n + 1)).toInt()
                }
                p[numKey(engineId, KeyKind.PING_AVG)] = newAvg.toLong()
                p[numKey(engineId, KeyKind.PING_N)] = (n + 1).toLong()
            }
        }
    }

    /** Records a real failed connect attempt with its taxonomy error code. */
    suspend fun recordFailure(
        engineId: EngineId,
        errorCode: String,
        atEpochMs: Long = System.currentTimeMillis(),
    ) {
        context.engineHistoryStore.edit { p ->
            p[numKey(engineId, KeyKind.FAILURE)] = atEpochMs
            p[numKey(engineId, KeyKind.STREAK)] =
                (p[numKey(engineId, KeyKind.STREAK)] ?: 0L) + 1L
            p[key(engineId, KeyKind.ERROR)] = errorCode
        }
    }

    suspend fun get(engineId: EngineId): EngineRecord {
        val p = context.engineHistoryStore.data.first()
        return fromPrefs(engineId, p)
    }

    /** Snapshot of every engine that has at least one recorded outcome. */
    suspend fun snapshot(): Map<EngineId, EngineRecord> =
        context.engineHistoryStore.data.first().let { prefs ->
            EngineId.entries
                .map { fromPrefs(it, prefs) }
                .filterNot { it.isEmpty }
                .associateBy { it.engineId }
        }

    fun observe(): Flow<Map<EngineId, EngineRecord>> =
        context.engineHistoryStore.data.map { prefs ->
            EngineId.entries
                .map { fromPrefs(it, prefs) }
                .filterNot { it.isEmpty }
                .associateBy { it.engineId }
        }

    private fun fromPrefs(engineId: EngineId, p: Preferences): EngineRecord = EngineRecord(
        engineId = engineId,
        lastSuccessAt = p[numKey(engineId, KeyKind.SUCCESS)],
        lastFailureAt = p[numKey(engineId, KeyKind.FAILURE)],
        failureStreak = (p[numKey(engineId, KeyKind.STREAK)] ?: 0L).toInt(),
        avgProvenPingMs = p[numKey(engineId, KeyKind.PING_AVG)]?.toInt(),
        lastErrorCode = p[key(engineId, KeyKind.ERROR)],
    )
}
