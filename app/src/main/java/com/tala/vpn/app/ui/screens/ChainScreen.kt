// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.tala.vpn.core.engine.ChainCompatibility
import com.tala.vpn.core.engine.ChainRole
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ChainViewModel(private val graph: AppGraph) : ViewModel() {

    /** Selected chain order (entry -> exit), restored from persisted settings. */
    val chain = MutableStateFlow<List<EngineId>>(emptyList())

    /** Real compatibility reason from ChainCompatibility.validate, null when valid. */
    val invalidReason = MutableStateFlow<String?>(null)

    val profiles: StateFlow<List<com.tala.vpn.profile.db.ProfileEntity>> =
        graph.profileRepository.observeProfiles()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Registry install status per hop (dependency check, real filesystem probes). */
    val installStatus = graph.registry.installStatusForAll()

    init {
        viewModelScope.launch {
            val persisted = graph.settingsRepository.current().chainAsIds()
            if (persisted.isNotEmpty()) chain.value = persisted
            validate()
        }
    }

    fun addHop(engineId: EngineId) {
        chain.value = chain.value + engineId
        validate()
    }

    fun removeLast() {
        chain.value = chain.value.dropLast(1)
        validate()
    }

    fun clear() {
        chain.value = emptyList()
        invalidReason.value = null
    }

    fun applyPreset(entry: EngineId, exit: EngineId) {
        chain.value = listOf(entry, exit)
        validate()
    }

    fun applySolo(engineId: EngineId) {
        chain.value = listOf(engineId)
        validate()
    }

    private fun validate() {
        invalidReason.value = if (chain.value.isEmpty()) null else ChainCompatibility.validate(chain.value)
    }

    fun persist() {
        viewModelScope.launch { graph.settingsRepository.setChain(chain.value) }
    }

    /** Connects the chain via the ConnectionManager with the default profile attached. */
    fun connectChain() {
        if (chain.value.isEmpty()) return
        viewModelScope.launch {
            val default = profiles.value.firstOrNull { it.isDefault }
            val parsed = default?.let { graph.profileRepository.asParsedProfile(it.id) }
            val options = parsed?.let {
                mapOf(com.tala.vpn.xray.XrayEngine.OPT_PARSED_PROFILE to Json.encodeToString(it))
            } ?: emptyMap()
            graph.connectionManager.connect(
                chain.value.first(),
                EngineProfile(
                    profileId = parsed?.id,
                    engineId = chain.value.first(),
                    chain = chain.value,
                    options = options,
                ),
            )
        }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { ChainViewModel(graph) }
        }
    }
}

@Composable
fun ChainScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: ChainViewModel = viewModel(factory = ChainViewModel.factory(graph))

    val chain by vm.chain.collectAsStateWithLifecycle()
    val invalid by vm.invalidReason.collectAsStateWithLifecycle()

    val selectableEngines = EngineId.entries.filter { it.selectable }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = stringResource(R.string.chain_title), style = MaterialTheme.typography.titleLarge)

        // Selected chain (entry -> exit), each hop a chip; only selectable engines listed.
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (chain.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chain_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    chain.forEachIndexed { index, engine ->
                        Text(
                            text = "${index + 1}. ${engine.displayName} (" +
                                when {
                                    index == 0 && chain.size > 1 -> stringResource(R.string.chain_entry)
                                    index == chain.size - 1 && chain.size > 1 -> stringResource(R.string.chain_exit)
                                    else -> ChainCompatibility.roleOf(engine).joinToString("/") { it.name }
                                } +
                                ")",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                val reason = invalid
                Text(
                    text = if (chain.isEmpty()) {
                        ""
                    } else if (reason == null) {
                        stringResource(R.string.chain_valid)
                    } else {
                        stringResource(R.string.chain_invalid, reason)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (reason == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = vm::removeLast, enabled = chain.isNotEmpty()) {
                        Text("-")
                    }
                    OutlinedButton(onClick = vm::clear, enabled = chain.isNotEmpty()) {
                        Text(stringResource(R.string.chain_clear))
                    }
                }
            }
        }

        // Selectable engines as add-hop chips.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            selectableEngines.take(5).forEach { engine ->
                AssistChip(onClick = { vm.addHop(engine) }, label = { Text(engine.displayName) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            selectableEngines.drop(5).forEach { engine ->
                AssistChip(onClick = { vm.addHop(engine) }, label = { Text(engine.displayName) })
            }
        }

        // Proven chains straight from the real compatibility matrix.
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.proven_chains),
                    style = MaterialTheme.typography.titleMedium,
                )
                ChainCompatibility.provenChains.forEach { (entry, exit) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(
                            onClick = { vm.applyPreset(entry, exit) },
                            label = { Text("${entry.displayName} -> ${exit.displayName}") },
                        )
                    }
                }
            }
        }

        // Real native-lib dependency check of every hop in the current chain.
        if (chain.isNotEmpty()) {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.dependency_check),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    chain.forEach { hop ->
                        val engine = graph.registry.find(hop)
                        val status = graph.registry.installStatus(hop)
                        val hasAdapter = engine != null
                        Text(
                            text = "${hop.displayName}: " +
                                if (!hasAdapter) {
                                    stringResource(R.string.not_integrated)
                                } else if (status.available) {
                                    stringResource(R.string.installed) +
                                        " (${status.foundLibraries.joinToString(", ") { "lib$it.so" }})"
                                } else {
                                    stringResource(R.string.not_installed)
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasAdapter && status.available) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    vm.persist()
                    vm.connectChain()
                },
                enabled = chain.isNotEmpty() && invalid == null,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.connect_chain))
            }
        }
    }
}
