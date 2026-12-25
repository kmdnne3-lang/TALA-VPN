// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import com.tala.vpn.app.LocalAppGraph
import com.tala.vpn.app.R
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.app.util.Formatters
import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.diagnostics.DiagLine
import com.tala.vpn.diagnostics.ServiceStatusProbe
import com.tala.vpn.diagnostics.SessionEvent
import com.tala.vpn.diagnostics.SessionEventType
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class DiagnosticsViewModel(private val graph: AppGraph) : ViewModel() {

    val events: StateFlow<List<SessionEvent>> = graph.diagnosticsRepository.events

    /** Redacted live log refreshed periodically from the logger ring buffer. */
    val logLines = MutableStateFlow<List<DiagLine>>(emptyList())

    val probe = MutableStateFlow<ServiceStatusProbe.ProbeReport?>(null)

    val engineStates = MutableStateFlow<List<Triple<EngineId, ConnectionState, Boolean>>>(emptyList())

    private var pollJob: kotlinx.coroutines.Job? = null

    /** Polls the REAL probes and the redacted ring log while the page is visible. */
    fun startPolling(context: Context) {
        if (pollJob?.isActive == true) return
        val appContext = context.applicationContext
        pollJob = viewModelScope.launch {
            while (true) {
                logLines.value = graph.diagnosticsLogger.snapshot().takeLast(120).reversed()
                probe.value = runCatching { ServiceStatusProbe(appContext).probe() }.getOrNull()
                engineStates.value = graph.registry.all().map { engine ->
                    Triple(engine.id, engine.getState().value, graph.registry.installStatus(engine.id).available)
                }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    /** Builds the real report file and returns it for the share intent. */
    fun export(context: Context, onReady: (File) -> Unit) {
        viewModelScope.launch {
            val file = graph.diagnosticsRepository.exportReport(context)
            onReady(file)
        }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { DiagnosticsViewModel(graph) }
        }
    }
}

@Composable
fun DiagnosticsScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val context = LocalContext.current
    val vm: DiagnosticsViewModel = viewModel(factory = DiagnosticsViewModel.factory(graph))

    DisposableEffect(Unit) {
        vm.startPolling(context)
        onDispose { vm.stopPolling() }
    }

    val events by vm.events.collectAsStateWithLifecycle()
    val logLines by vm.logLines.collectAsStateWithLifecycle()
    val probe by vm.probe.collectAsStateWithLifecycle()
    val engineStates by vm.engineStates.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(text = stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.titleLarge)
        }

        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.vpn_permission),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(
                            if (probe?.vpnPermissionGranted == true) R.string.granted else R.string.not_granted,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (probe?.vpnPermissionGranted == true) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Text(
                        text = "${stringResource(R.string.native_libraries)}: " +
                            (probe?.nativeLibraries?.joinToString(", ")?.ifEmpty { "-" } ?: "-"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${stringResource(R.string.vpn_interfaces)}: " +
                            (probe?.activeVpnInterfaces?.joinToString(", ")?.ifEmpty { "-" } ?: "-"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.engine_states),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    engineStates.forEach { (id, state, available) ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                text = id.displayName +
                                    if (available) "" else " (${stringResource(R.string.not_installed)})",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = state.javaClass.simpleName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        vm.export(context) { file ->
                            val uri = FileProvider.getUriForFile(
                                context,
                                context.packageName + ".fileprovider",
                                file,
                            )
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(
                                Intent.createChooser(share, file.name),
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.export_report))
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.session_timeline),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        items(events.size, key = { events[it].ts.toString() + events[it].type.name + it }) { index ->
            val event = events[index]
            Text(
                text = "${Formatters.dateTime(event.ts)}  ${event.type.name}" +
                    (event.engineId?.let { " [$it]" } ?: "") +
                    (event.detail?.let { " ${it}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = when (event.type) {
                    SessionEventType.ERROR -> MaterialTheme.colorScheme.error
                    SessionEventType.CONNECTED -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        item {
            Text(
                text = stringResource(R.string.log_live),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        items(logLines.size, key = { "${it}_${logLines[it].ts}" }) { index ->
            val line = logLines[index]
            Text(
                text = "${Formatters.dateTime(line.ts)} [${line.level}] ${line.tag}: ${line.message}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
