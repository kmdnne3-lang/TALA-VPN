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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import com.tala.vpn.app.util.Formatters
import com.tala.vpn.network.DnsCheckResult
import com.tala.vpn.network.IpInfo
import com.tala.vpn.network.PingTester
import com.tala.vpn.network.SpeedTester
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Results of a REAL tcpPing series: preserved nulls = real failures. */
data class PingSeriesResult(
    val host: String,
    val port: Int,
    val series: List<Int?>,
    val medianMs: Int?,
    val jitterMs: Double?,
)

class NetworkToolsViewModel(private val graph: AppGraph) : ViewModel() {

    val networkState = graph.networkMonitor.state
    val tunnelStats = graph.tunnelStats

    val pingRunning = MutableStateFlow(false)
    val pingResult = MutableStateFlow<PingSeriesResult?>(null)
    val pingError = MutableStateFlow<String?>(null)

    val speedRunning = MutableStateFlow(false)
    val speedResult = MutableStateFlow<SpeedTester.SpeedResult?>(null)
    val speedError = MutableStateFlow<String?>(null)

    val ipRunning = MutableStateFlow(false)
    val ipInfo = MutableStateFlow<IpInfo?>(null)
    val ipError = MutableStateFlow<String?>(null)

    val dnsRunning = MutableStateFlow(false)
    val dnsResult = MutableStateFlow<DnsCheckResult?>(null)
    val dnsError = MutableStateFlow<String?>(null)

    /** Real TCP ping series with min/median/jitter statistics. */
    fun runTcpPing(host: String, portText: String) {
        val port = portText.trim().toIntOrNull() ?: return
        if (host.isBlank()) return
        viewModelScope.launch {
            pingRunning.value = true
            pingError.value = null
            try {
                val series = PingTester.pingSeries(host.trim(), port, count = 4)
                pingResult.value = PingSeriesResult(
                    host = host.trim(),
                    port = port,
                    series = series,
                    medianMs = PingTester.median(series),
                    jitterMs = PingTester.jitterMs(series),
                )
            } catch (t: Throwable) {
                pingError.value = t.message ?: t.javaClass.simpleName
            }
            pingRunning.value = false
        }
    }

    /** Real download throughput test (Cloudflare speed endpoint; via tunnel when up). */
    fun runDownload(bytes: Long) {
        viewModelScope.launch {
            speedRunning.value = true
            speedError.value = null
            val result = graph.speedTester().download(bytes)
            result.fold(
                onSuccess = {
                    speedResult.value = SpeedTester.SpeedResult(
                        bytes = it.bytesDownloaded,
                        elapsedMs = it.elapsedMs,
                        bps = it.bps,
                    )
                },
                onFailure = { speedError.value = it.message ?: it.javaClass.simpleName },
            )
            speedRunning.value = false
        }
    }

    /** Real upload throughput test. */
    fun runUpload(bytes: Long) {
        viewModelScope.launch {
            speedRunning.value = true
            speedError.value = null
            val result = graph.speedTester().upload(bytes)
            result.fold(
                onSuccess = { speedResult.value = it },
                onFailure = { speedError.value = it.message ?: it.javaClass.simpleName },
            )
            speedRunning.value = false
        }
    }

    fun refreshIp() {
        viewModelScope.launch {
            ipRunning.value = true
            ipError.value = null
            val provider = graph.ipInfoProvider()
            ipInfo.value = provider.fetch()
            ipError.value = provider.lastError
            ipRunning.value = false
        }
    }

    fun runDnsCheck(hostname: String) {
        if (hostname.isBlank()) return
        viewModelScope.launch {
            dnsRunning.value = true
            dnsError.value = null
            try {
                dnsResult.value = graph.dnsChecker().check(hostname.trim())
            } catch (t: Throwable) {
                dnsError.value = t.message ?: t.javaClass.simpleName
            }
            dnsRunning.value = false
        }
    }

    init {
        refreshIp()
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { NetworkToolsViewModel(graph) }
        }
    }
}

@Composable
fun NetworkToolsScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: NetworkToolsViewModel = viewModel(factory = NetworkToolsViewModel.factory(graph))

    val net by vm.networkState.collectAsStateWithLifecycle()
    val stats by vm.tunnelStats.collectAsStateWithLifecycle()
    val pingRunning by vm.pingRunning.collectAsStateWithLifecycle()
    val pingResult by vm.pingResult.collectAsStateWithLifecycle()
    val pingError by vm.pingError.collectAsStateWithLifecycle()
    val speedRunning by vm.speedRunning.collectAsStateWithLifecycle()
    val speedResult by vm.speedResult.collectAsStateWithLifecycle()
    val speedError by vm.speedError.collectAsStateWithLifecycle()
    val ipRunning by vm.ipRunning.collectAsStateWithLifecycle()
    val ipInfo by vm.ipInfo.collectAsStateWithLifecycle()
    val ipError by vm.ipError.collectAsStateWithLifecycle()
    val dnsRunning by vm.dnsRunning.collectAsStateWithLifecycle()
    val dnsResult by vm.dnsResult.collectAsStateWithLifecycle()
    val dnsError by vm.dnsError.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = stringResource(R.string.tools_title), style = MaterialTheme.typography.titleLarge)

        // Network state (real ConnectivityManager facts).
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.network_state),
                    style = MaterialTheme.typography.titleMedium,
                )
                InfoLine(
                    stringResource(R.string.network_state),
                    if (net.online) stringResource(R.string.online) else stringResource(R.string.offline),
                )
                if (net.isMetered) {
                    Text(
                        text = stringResource(R.string.metered),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (net.validated) {
                    Text(
                        text = stringResource(R.string.validated_connection),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                InfoLine(
                    stringResource(R.string.ipv6_status),
                    if (net.ipv6Available) stringResource(R.string.available) else stringResource(R.string.unavailable),
                )
            }
        }

        // TCP ping.
        Card(shape = RoundedCornerShape(16.dp)) {
            var host by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("one.one.one.one") }
            var port by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("443") }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.tcp_ping),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text(stringResource(R.string.host)) },
                        modifier = Modifier.weight(2f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it },
                        label = { Text(stringResource(R.string.port)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                }
                Button(onClick = { vm.runTcpPing(host, port) }, enabled = !pingRunning) {
                    Text(stringResource(R.string.run_test))
                }
                if (pingRunning) {
                    CircularProgressIndicator()
                }
                pingError?.let {
                    Text(
                        text = stringResource(R.string.test_failed_message, it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                pingResult?.let { result ->
                    Text(
                        text = "${stringResource(R.string.median_label)}: " +
                            (result.medianMs?.let { "$it ms" } ?: stringResource(R.string.none_measured)) +
                            " | ${stringResource(R.string.jitter_label)}: " +
                            (result.jitterMs?.let { String.format("%.1f ms", it) } ?: stringResource(R.string.none_measured)),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${stringResource(R.string.series_label)}: " +
                            result.series.joinToString(", ") { it?.toString() ?: "-" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Throughput tests.
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.download_test) + " / " + stringResource(R.string.upload_test),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (graph.isTunnelUp()) {
                        stringResource(R.string.via_tunnel)
                    } else {
                        stringResource(R.string.direct)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { vm.runDownload(1_000_000L) },
                        enabled = !speedRunning,
                    ) { Text(stringResource(R.string.size_one_mb)) }
                    TextButton(
                        onClick = { vm.runDownload(SpeedTester.DEFAULT_BYTES) },
                        enabled = !speedRunning,
                    ) { Text(stringResource(R.string.size_ten_mb)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.runDownload(SpeedTester.DEFAULT_BYTES) }, enabled = !speedRunning) {
                        Text(stringResource(R.string.download_test))
                    }
                    Button(onClick = { vm.runUpload(SpeedTester.DEFAULT_BYTES) }, enabled = !speedRunning) {
                        Text(stringResource(R.string.upload_test))
                    }
                }
                if (speedRunning) {
                    CircularProgressIndicator()
                }
                speedError?.let {
                    Text(
                        text = stringResource(R.string.test_failed_message, it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                speedResult?.let { result ->
                    Text(
                        text = "${Formatters.bps(result.bps)} · ${Formatters.bytes(result.bytes)} · ${result.elapsedMs} ms",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Public IP + country with the real via-tunnel indicator.
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.ip_country),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    AssistChip(
                        onClick = { vm.refreshIp() },
                        label = {
                            Text(
                                if (graph.isTunnelUp()) {
                                    stringResource(R.string.via_tunnel)
                                } else {
                                    stringResource(R.string.direct)
                                },
                            )
                        },
                    )
                }
                if (ipRunning) {
                    CircularProgressIndicator(modifier = Modifier.padding(top = 8.dp))
                }
                Text(
                    text = "${stringResource(R.string.public_ip)}: " +
                        (ipInfo?.ip ?: stringResource(R.string.none_measured)),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                ipInfo?.country?.let {
                    Text(
                        text = "${stringResource(R.string.exit_country)}: $it",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                ipError?.let {
                    Text(
                        text = stringResource(R.string.ip_lookup_failed, it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        // DNS leak check (system vs DoH answer-set comparison).
        Card(shape = RoundedCornerShape(16.dp)) {
            var dnsHost by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("example.com") }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.dns_leak_check),
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedTextField(
                    value = dnsHost,
                    onValueChange = { dnsHost = it },
                    label = { Text(stringResource(R.string.host)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Button(onClick = { vm.runDnsCheck(dnsHost) }, enabled = !dnsRunning) {
                    Text(stringResource(R.string.run_test))
                }
                if (dnsRunning) {
                    CircularProgressIndicator()
                }
                dnsError?.let {
                    Text(
                        text = stringResource(R.string.test_failed_message, it),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                dnsResult?.let { result ->
                    InfoLine(
                        stringResource(R.string.system_resolver),
                        result.systemAnswers.joinToString(", ").ifEmpty { "-" },
                    )
                    InfoLine(
                        stringResource(R.string.doh_resolver),
                        result.dohAnswers.joinToString(", ").ifEmpty { "-" },
                    )
                    Text(
                        text = if (result.answersDiffer) {
                            stringResource(R.string.answers_differ)
                        } else {
                            stringResource(R.string.answers_match)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (result.answersDiffer) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // Real cumulative tunnel traffic.
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.traffic_usage),
                    style = MaterialTheme.typography.titleMedium,
                )
                InfoLine(stringResource(R.string.total_down), Formatters.bytes(stats?.downloadBytes))
                InfoLine(stringResource(R.string.total_up), Formatters.bytes(stats?.uploadBytes))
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
