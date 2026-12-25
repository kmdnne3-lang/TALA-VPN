// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import com.tala.vpn.app.LocalAppGraph
import com.tala.vpn.app.R
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.app.util.Formatters
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineStatistics
import com.tala.vpn.diagnostics.SessionEvent
import com.tala.vpn.diagnostics.SessionEventType
import com.tala.vpn.engine.manager.EngineHistoryStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class StatisticsViewModel(private val graph: AppGraph) : ViewModel() {

    val stats: StateFlow<EngineStatistics?> = graph.tunnelStats

    val events: StateFlow<List<SessionEvent>> = graph.diagnosticsRepository.events

    val history: StateFlow<Map<EngineId, EngineHistoryStore.EngineRecord>> =
        graph.historyStore.observe()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Real session durations derived from the recorded timeline. */
    fun sessions(events: List<SessionEvent>): List<Pair<Long, Long>> {
        val sessions = mutableListOf<Pair<Long, Long>>()
        var start: Long? = null
        events.forEach { event ->
            when (event.type) {
                SessionEventType.CONNECTED -> start = event.ts
                SessionEventType.DISCONNECTED, SessionEventType.ERROR -> {
                    start?.let { s -> sessions += s to event.ts }
                    start = null
                }
                else -> Unit
            }
        }
        return sessions.reversed()
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { StatisticsViewModel(graph) }
        }
    }
}

@Composable
fun StatisticsScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: StatisticsViewModel = viewModel(factory = StatisticsViewModel.factory(graph))

    val stats by vm.stats.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val sessions = vm.sessions(events)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(text = stringResource(R.string.statistics_title), style = MaterialTheme.typography.titleLarge)
        }

        item {
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.session_stats),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    InfoLine(stringResource(R.string.total_down), Formatters.bytes(stats?.downloadBytes))
                    InfoLine(stringResource(R.string.total_up), Formatters.bytes(stats?.uploadBytes))
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.sessions_history),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (sessions.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.no_sessions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(sessions.size) { index ->
                val (start, end) = sessions[index]
                Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${Formatters.dateTime(start)}  ·  ${Formatters.duration(end - start)}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.per_engine_usage),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        val records = history.values.toList()
        if (records.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.no_sessions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(records.size, key = { records[it].engineId.name }) { index ->
                val record = records[index]
                Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = record.engineId.displayName,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        InfoLine(
                            stringResource(R.string.last_success),
                            if (record.lastSuccessAt != null) Formatters.relative(record.lastSuccessAt) else "-",
                        )
                        InfoLine(
                            stringResource(R.string.last_failure),
                            if (record.lastFailureAt != null) Formatters.relative(record.lastFailureAt) else "-",
                        )
                        InfoLine(
                            stringResource(R.string.failure_streak),
                            record.failureStreak.toString(),
                        )
                        InfoLine(
                            stringResource(R.string.avg_proven_ping),
                            record.avgProvenPingMs?.let { "$it ms" } ?: stringResource(R.string.none_measured),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}
