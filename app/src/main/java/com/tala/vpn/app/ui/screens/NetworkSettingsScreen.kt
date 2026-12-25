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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import com.tala.vpn.app.LocalAppGraph
import com.tala.vpn.app.R
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.settings.DnsMode
import com.tala.vpn.settings.Settings
import com.tala.vpn.settings.SettingsValidator
import kotlinx.coroutines.launch

class NetworkSettingsViewModel(private val graph: AppGraph) : ViewModel() {

    val settings = graph.settingsRepository.settings

    fun setDnsMode(mode: DnsMode) = graph.appScope.launch { graph.settingsRepository.setDnsMode(mode) }

    fun setDnsServers(servers: List<String>) = graph.appScope.launch {
        graph.settingsRepository.setDnsServers(servers)
    }

    fun setIpv6(enabled: Boolean) = graph.appScope.launch { graph.settingsRepository.setIpv6Enabled(enabled) }

    fun setMtu(value: Int) = graph.appScope.launch { graph.settingsRepository.setMtu(value) }

    fun setConnectionTimeout(value: Int) = graph.appScope.launch {
        graph.settingsRepository.setConnectionTimeoutSec(value)
    }

    fun setAutoReconnect(enabled: Boolean) = graph.appScope.launch {
        graph.settingsRepository.setAutoReconnectEnabled(enabled)
    }

    fun setMaxReconnectAttempts(value: Int) = graph.appScope.launch {
        graph.settingsRepository.setMaxReconnectAttempts(value)
    }

    fun setKillSwitch(enabled: Boolean) = graph.appScope.launch {
        graph.settingsRepository.setKillSwitchEnabled(enabled)
    }

    fun setAllowLan(enabled: Boolean) = graph.appScope.launch { graph.settingsRepository.setAllowLan(enabled) }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { NetworkSettingsViewModel(graph) }
        }
    }
}

@Composable
fun NetworkSettingsScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: NetworkSettingsViewModel = viewModel(factory = NetworkSettingsViewModel.factory(graph))
    val settings by vm.settings.collectAsStateWithLifecycle(initialValue = Settings())

    var newServer by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.network_section),
            style = MaterialTheme.typography.titleLarge,
        )

        // DNS mode + real server list editor (sanitized by SettingsRepository).
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = stringResource(R.string.dns_mode), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        DnsMode.SYSTEM to R.string.dns_system,
                        DnsMode.CUSTOM to R.string.dns_custom,
                        DnsMode.DOH to R.string.dns_doh,
                    ).forEach { (mode, res) ->
                        AssistChip(
                            onClick = { vm.setDnsMode(mode) },
                            label = {
                                Text(
                                    stringResource(res),
                                    color = if (settings.dnsMode == mode) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.dns_servers_editor),
                    style = MaterialTheme.typography.labelLarge,
                )
                settings.dnsServers.forEach { server ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = server, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = {
                            vm.setDnsServers(settings.dnsServers - server)
                        }) {
                            Text(stringResource(R.string.remove_server))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newServer,
                        onValueChange = { newServer = it },
                        label = { Text(stringResource(R.string.add_server)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(
                        onClick = {
                            vm.setDnsServers(settings.dnsServers + newServer.trim())
                            newServer = ""
                        },
                        enabled = newServer.isNotBlank(),
                    ) {
                        Text(stringResource(R.string.add_server))
                    }
                }
            }
        }

        // Toggles.
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ToggleRow(stringResource(R.string.ipv6_toggle), settings.ipv6Enabled, vm::setIpv6)
                ToggleRow(stringResource(R.string.auto_reconnect), settings.autoReconnectEnabled, vm::setAutoReconnect)
                ToggleRow(stringResource(R.string.kill_switch), settings.killSwitchEnabled, vm::setKillSwitch)
                ToggleRow(stringResource(R.string.allow_lan), settings.allowLan, vm::setAllowLan)
            }
        }

        // MTU slider within the REAL validator bounds (1280..9000).
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${stringResource(R.string.mtu)}: ${settings.mtu}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = settings.mtu.toFloat(),
                    onValueChange = { vm.setMtu(it.toInt()) },
                    valueRange = SettingsValidator.MIN_MTU.toFloat()..SettingsValidator.MAX_MTU.toFloat(),
                )
            }
        }

        // Timeout + reconnect attempts (real clamps from SettingsValidator).
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${stringResource(R.string.connection_timeout)}: ${settings.connectionTimeoutSec}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = settings.connectionTimeoutSec.toFloat(),
                    onValueChange = { vm.setConnectionTimeout(it.toInt()) },
                    valueRange = SettingsValidator.MIN_TIMEOUT_SEC.toFloat()..SettingsValidator.MAX_TIMEOUT_SEC.toFloat(),
                )
                Text(
                    text = "${stringResource(R.string.max_attempts)}: ${settings.maxReconnectAttempts}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = settings.maxReconnectAttempts.toFloat(),
                    onValueChange = { vm.setMaxReconnectAttempts(it.toInt()) },
                    valueRange = SettingsValidator.MIN_RECONNECT_ATTEMPTS.toFloat()..SettingsValidator.MAX_RECONNECT_ATTEMPTS.toFloat(),
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
