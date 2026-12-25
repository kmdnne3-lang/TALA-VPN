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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import com.tala.vpn.app.LocalAppGraph
import com.tala.vpn.app.R
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.aimobix.CapabilityProbe
import com.tala.vpn.aimobix.IntegrationReport
import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.CheckStatus
import com.tala.vpn.core.engine.EngineCapabilities
import com.tala.vpn.core.engine.EngineDiagnostics
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineProfile
import com.tala.vpn.core.engine.VpnEngine
import com.tala.vpn.profile.db.ProfileEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class EngineDetailViewModel(
    private val graph: AppGraph,
    private val engineId: EngineId,
) : ViewModel() {

    val engine: VpnEngine? = graph.registry.find(engineId)
    val state: StateFlow<ConnectionState> =
        engine?.getState() ?: MutableStateFlow(ConnectionState.Disconnected)

    val profiles: StateFlow<List<ProfileEntity>> = graph.profileRepository.observeProfiles()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _diagnostics = MutableStateFlow<EngineDiagnostics?>(null)
    val diagnostics: StateFlow<EngineDiagnostics?> = _diagnostics

    private val _capabilities = MutableStateFlow<EngineCapabilities?>(
        engine?.let { graph.capabilitiesOf(it) },
    )
    val capabilities: StateFlow<EngineCapabilities?> = _capabilities

    private var diagJob: Job? = null

    /** Polls the REAL diagnostics snapshot while the page is visible. */
    fun startDiagnostics() {
        if (diagJob?.isActive == true) return
        diagJob = viewModelScope.launch {
            while (true) {
                _diagnostics.value = engine?.getDiagnostics()
                delay(2000)
            }
        }
    }

    fun stopDiagnostics() {
        diagJob?.cancel()
        diagJob = null
    }

    /** Connects THIS engine; a profile is attached when one exists (needed by Xray). */
    fun connect(profile: ProfileEntity?) {
        val engine = engine ?: return
        viewModelScope.launch {
            val parsed = profile?.let { graph.profileRepository.asParsedProfile(it.id) }
            val options = parsed?.let {
                mapOf(com.tala.vpn.xray.XrayEngine.OPT_PARSED_PROFILE to Json.encodeToString(it))
            } ?: emptyMap()
            graph.connectionManager.connect(
                engineId,
                EngineProfile(
                    profileId = parsed?.id,
                    engineId = engineId,
                    chain = listOf(engineId),
                    options = options,
                ),
            )
        }
    }

    fun disconnect() {
        viewModelScope.launch { graph.connectionManager.disconnect() }
    }

    companion object {
        fun factory(graph: AppGraph, engineId: EngineId): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { EngineDetailViewModel(graph, engineId) }
            }
    }
}

@Composable
fun EngineDetailScreen(navController: NavController, engineId: EngineId) {
    val graph = LocalAppGraph.current
    val vm: EngineDetailViewModel = viewModel(
        key = engineId.name,
        factory = EngineDetailViewModel.factory(graph, engineId),
    )

    DisposableEffect(engineId) {
        vm.startDiagnostics()
        onDispose { vm.stopDiagnostics() }
    }

    val state by vm.state.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val capabilities by vm.capabilities.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(text = engineId.displayName, style = MaterialTheme.typography.titleLarge)
        }

        // Honest page for engines without a real adapter in this build.
        if (vm.engine == null) {
            item { NotIntegratedCard(engineId) }
            return@LazyColumn
        }

        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val info = vm.engine!!.engineInfo()
                    InfoRow(stringResource(R.string.state_label), state.javaClass.simpleName)
                    InfoRow(
                        stringResource(R.string.version_label),
                        info.coreVersion ?: stringResource(R.string.none_measured),
                    )
                    InfoRow(
                        stringResource(R.string.native_lib),
                        info.nativeLibraryPath
                            ?: stringResource(R.string.not_installed),
                    )
                    info.abi?.let { InfoRow(stringResource(R.string.abi_label), it) }
                }
            }
        }

        capabilities?.let { caps ->
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.capabilities),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        CapabilityRow(stringResource(R.string.capability_ipv6), caps.ipv6)
                        CapabilityRow(stringResource(R.string.capability_custom_dns), caps.customDns)
                        CapabilityRow(stringResource(R.string.capability_custom_mtu), caps.customMtu)
                        CapabilityRow(stringResource(R.string.capability_per_app), caps.perAppRouting)
                        CapabilityRow(stringResource(R.string.capability_kill_switch), caps.killSwitch)
                        CapabilityRow(stringResource(R.string.capability_udp), caps.udp)
                        CapabilityRow(stringResource(R.string.capability_chain), caps.chainCapable)
                        Text(
                            text = caps.protocols.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        diagnostics?.let { diag ->
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.readiness_checks),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        diag.readinessChecks.forEach { check ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(text = check.name, style = MaterialTheme.typography.bodyMedium)
                                val statusText = when (check.status) {
                                    CheckStatus.PASSED -> stringResource(R.string.test_ok)
                                    CheckStatus.FAILED -> stringResource(R.string.test_failed)
                                    CheckStatus.SKIPPED -> stringResource(R.string.not_integrated)
                                    CheckStatus.RUNNING, CheckStatus.PENDING ->
                                        stringResource(R.string.loading)
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = when (check.status) {
                                        CheckStatus.PASSED -> MaterialTheme.colorScheme.primary
                                        CheckStatus.FAILED -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            check.detail?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        InfoRow(
                            stringResource(R.string.permission_title),
                            when (diag.permissionStatus) {
                                com.tala.vpn.core.engine.PermissionStatus.GRANTED ->
                                    stringResource(R.string.granted)
                                com.tala.vpn.core.engine.PermissionStatus.NOT_GRANTED ->
                                    stringResource(R.string.not_granted)
                                com.tala.vpn.core.engine.PermissionStatus.UNKNOWN ->
                                    stringResource(R.string.unknown)
                            },
                        )
                    }
                }
            }
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.redacted_log),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        diag.redactedLog.takeLast(30).forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Aimobix: the full honest integration report (no connect affordance).
        if (engineId == EngineId.AIMOBIX) {
            item { AimobixReportCard() }
        }

        if (engineId != EngineId.AIMOBIX) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            val default = profiles.firstOrNull { it.isDefault }
                            if (default == null && engineId == EngineId.XRAY) {
                                // Xray hard-requires a parsed profile.
                            } else {
                                vm.connect(default)
                            }
                        },
                        enabled = !state.isConnected && !state.isBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.connect))
                    }
                    OutlinedButton(
                        onClick = vm::disconnect,
                        enabled = state.isConnected || state.isBusy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.disconnect))
                    }
                }
            }
            item {
                Text(
                    text = profiles.firstOrNull { it.isDefault }?.name
                        ?: stringResource(R.string.no_profiles_for_engine),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun NotIntegratedCard(engineId: EngineId) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.not_integrated),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                text = when {
                    engineId == EngineId.LANTERN -> stringResource(R.string.note_lantern)
                    engineId == EngineId.TOR || engineId == EngineId.PSIPHON ->
                        stringResource(R.string.note_tor_psiphon)
                    engineId.parent != null ->
                        stringResource(R.string.carrier_note, engineId.parent!!.displayName)
                    else -> stringResource(R.string.not_selectable)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (engineId == EngineId.CUSTOM) {
                Text(
                    text = stringResource(R.string.profiles_title) + ": " +
                        stringResource(R.string.select_profile),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun AimobixReportCard() {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.aimobix_report),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.aimobix_blocker),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = CapabilityProbe.AIMOBIX_BLOCKER,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CapabilityProbe.probe().forEach { method ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${method.name}  (${method.status.name})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = "${stringResource(R.string.reason_label)}: ${method.reason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${stringResource(R.string.official_route)}: ${method.officialReference}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = IntegrationReport.SELECTABLE_NOTE_EN,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = IntegrationReport.SELECTABLE_NOTE_FA,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CapabilityRow(label: String, supported: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = stringResource(if (supported) R.string.supported else R.string.unsupported),
            style = MaterialTheme.typography.bodyMedium,
            color = if (supported) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}
