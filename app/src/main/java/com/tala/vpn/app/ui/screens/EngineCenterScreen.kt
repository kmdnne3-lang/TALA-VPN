// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import com.tala.vpn.app.ui.nav.Routes
import com.tala.vpn.app.ui.theme.connectionColor
import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineInfo
import com.tala.vpn.engine.manager.EngineHistoryStore
import com.tala.vpn.engine.manager.EngineRegistry
import com.tala.vpn.engine.manager.NetworkFacts
import com.tala.vpn.engine.manager.SmartCandidate
import com.tala.vpn.engine.manager.SmartRecommendation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Aggregated, honest view of every EngineId: real adapters from the
 * registry, install status from real filesystem probes, real per-engine
 * history records.
 */
data class EngineCardData(
    val id: EngineId,
    val displayName: String,
    val adapterPresent: Boolean,
    val info: EngineInfo?,
    val state: ConnectionState,
    val install: EngineRegistry.EngineInstallStatus?,
    val history: EngineHistoryStore.EngineRecord?,
)

class EngineCenterViewModel(private val graph: AppGraph) : ViewModel() {

    private val installStatuses = MutableStateFlow<Map<EngineId, EngineRegistry.EngineInstallStatus>>(emptyMap())

    private val engineStates: StateFlow<Map<EngineId, ConnectionState>> = run {
        val engines = graph.registry.all()
        combine(engines.map { it.getState() }) { states ->
            engines.map { it.id }.zip(states.toList()).toMap()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    }

    private val history: StateFlow<Map<EngineId, EngineHistoryStore.EngineRecord>> =
        graph.historyStore.observe()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val cards: StateFlow<List<EngineCardData>> = combine(
        engineStates,
        history,
        installStatuses,
    ) { states, records, installs ->
        EngineId.entries.map { id ->
            val engine = graph.registry.find(id)
            EngineCardData(
                id = id,
                displayName = id.displayName,
                adapterPresent = engine != null,
                info = engine?.engineInfo(),
                state = states[id] ?: ConnectionState.Disconnected,
                install = installs[id],
                history = records[id],
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val smartMode = graph.settingsRepository.settings

    val smartRecommendation = MutableStateFlow<SmartRecommendation?>(null)

    init {
        refreshInstallStatus()
    }

    fun refreshInstallStatus() {
        installStatuses.value = graph.registry.installStatusForAll()
    }

    /** Real recommendation from history + install probes + live network facts. */
    fun computeRecommendation() {
        viewModelScope.launch {
            val net = graph.networkMonitor.state.value
            val candidates = graph.registry.all().map { engine ->
                SmartCandidate(
                    engineId = engine.id,
                    displayName = engine.id.displayName,
                    minAndroidApi = 26,
                    nativeLibraryPresent = graph.registry.installStatus(engine.id).available,
                )
            }
            val ranked = graph.smartSelector.rank(
                candidates,
                NetworkFacts(
                    online = net.online,
                    metered = net.isMetered,
                    ipv6Available = net.ipv6Available,
                ),
            )
            smartRecommendation.value = ranked.firstOrNull { !it.vetoed }
        }
    }

    fun setSmartMode(enabled: Boolean) {
        viewModelScope.launch { graph.settingsRepository.setSmartModeEnabled(enabled) }
    }

    fun useRecommendedEngine(engineId: EngineId) {
        viewModelScope.launch { graph.settingsRepository.setActiveEngineId(engineId) }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { EngineCenterViewModel(graph) }
        }
    }
}

@Composable
fun EngineCenterScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: EngineCenterViewModel = viewModel(factory = EngineCenterViewModel.factory(graph))

    val cards by vm.cards.collectAsStateWithLifecycle()
    val settings by vm.smartMode.collectAsStateWithLifecycle(
        initialValue = com.tala.vpn.settings.Settings(),
    )
    val recommendation by vm.smartRecommendation.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.engine_center_title),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        item {
            // Smart mode: real data-driven recommendation.
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.smart_mode), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.smart_mode_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = settings.smartModeEnabled, onCheckedChange = vm::setSmartMode)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = vm::computeRecommendation) {
                            Text(stringResource(R.string.smart_pick))
                        }
                        recommendation?.let { rec ->
                            AssistChip(
                                onClick = { vm.useRecommendedEngine(rec.engineId) },
                                label = { Text(rec.engineId.displayName) },
                            )
                        }
                    }
                    recommendation?.let { rec ->
                        Text(
                            text = rec.reasons.joinToString(" | "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Top-level engines; WARP/MASQUE are rendered as nested carriers of AETHER.
        val topLevel = cards.filter { it.id.parent == null }
        items(topLevel.size, key = { topLevel[it].id.name }) { index ->
            val card = topLevel[index]
            EngineCard(card, navController)
        }
    }
}

@Composable
private fun EngineCard(card: EngineCardData, navController: NavController) {
    val selectable = card.id.selectable
    val stateColor = connectionColor(card.state)
    Card(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = true) { navController.navigate(Routes.engineDetail(card.id)) },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = card.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val supportText = when {
                        card.adapterPresent -> stringResource(R.string.integrated)
                        card.id == EngineId.LANTERN -> stringResource(R.string.note_lantern)
                        card.id == EngineId.TOR || card.id == EngineId.PSIPHON ->
                            stringResource(R.string.note_tor_psiphon)
                        else -> stringResource(R.string.not_integrated)
                    }
                    Text(
                        text = supportText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = if (card.state.isConnected || card.state.isBusy) {
                        stringResource(R.string.running)
                    } else {
                        stringResource(R.string.stopped)
                    },
                    color = stateColor,
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            if (card.adapterPresent) {
                val install = card.install
                Text(
                    text = buildString {
                        append(stringResource(R.string.native_lib))
                        append(": ")
                        append(
                            if (install?.available == true) {
                                stringResource(R.string.installed)
                            } else {
                                stringResource(R.string.not_installed)
                            },
                        )
                        card.info?.coreVersion?.let {
                            append(" | ")
                            append(stringResource(R.string.version_label))
                            append(": $it")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!card.id.selectable && card.id != EngineId.LANTERN) {
                Text(
                    text = if (card.id.parent != null) {
                        stringResource(R.string.carrier_note, card.id.parent!!.displayName)
                    } else {
                        stringResource(R.string.not_selectable)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            card.history?.lastErrorCode?.let { code ->
                Text(
                    text = "${stringResource(R.string.last_error)}: $code",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // WARP and MASQUE: real carriers of the Aether core (EngineId.parent),
            // never independent selectable engines.
            if (card.id == EngineId.AETHER) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(EngineId.WARP, EngineId.MASQUE).forEach { carrier ->
                        AssistChip(
                            onClick = { navController.navigate(Routes.engineDetail(carrier)) },
                            label = { Text(carrier.displayName) },
                        )
                    }
                }
            }
        }
    }
}
