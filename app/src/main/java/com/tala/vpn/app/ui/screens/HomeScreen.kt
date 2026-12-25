// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.tala.vpn.app.ui.theme.goldGradient
import com.tala.vpn.app.ui.theme.goldGradientColors
import com.tala.vpn.app.util.Formatters
import com.tala.vpn.core.contract.ConnectionState
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.core.engine.EngineProfile
import com.tala.vpn.core.engine.EngineStatistics
import com.tala.vpn.engine.manager.EngineHistoryStore
import com.tala.vpn.network.IpInfo
import com.tala.vpn.profile.db.ProfileEntity
import com.tala.vpn.settings.DnsMode
import com.tala.vpn.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class HomeViewModel(private val graph: AppGraph) : ViewModel() {

    val connectionState: StateFlow<ConnectionState> = graph.connectionManager.state()

    val settings: StateFlow<Settings> = graph.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    val stats: StateFlow<EngineStatistics?> = graph.tunnelStats

    val history: StateFlow<Map<EngineId, EngineHistoryStore.EngineRecord>> =
        graph.historyStore.observe()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val profiles: StateFlow<List<ProfileEntity>> = graph.profileRepository.observeProfiles()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _ipInfo = MutableStateFlow<IpInfo?>(null)
    val ipInfo: StateFlow<IpInfo?> = _ipInfo

    private val _ipLoading = MutableStateFlow(false)
    val ipLoading: StateFlow<Boolean> = _ipLoading

    private val _ipError = MutableStateFlow<String?>(null)
    val ipError: StateFlow<String?> = _ipError

    init {
        refreshIp()
    }

    /** Real public-IP lookup; runs through the tunnel SOCKS when connected. */
    fun refreshIp() {
        viewModelScope.launch {
            _ipLoading.value = true
            _ipError.value = null
            val provider = graph.ipInfoProvider()
            _ipInfo.value = provider.fetch()
            _ipError.value = provider.lastError
            _ipLoading.value = false
        }
    }

    /** Start/stop through the ConnectionManager; the manager owns permission + chain. */
    fun toggle() {
        viewModelScope.launch {
            val state = connectionState.value
            if (state.isConnected || state.isBusy) {
                graph.connectionManager.disconnect()
                return@launch
            }
            val current = settings.value.activeEngineId
                ?.let { name -> EngineId.entries.firstOrNull { it.name == name && it.selectable } }
                ?: EngineId.AETHER
            val defaultProfile = profiles.value.firstOrNull { it.isDefault }
            val profile = defaultProfile?.let { entity ->
                graph.profileRepository.asParsedProfile(entity.id)?.let { parsed ->
                    EngineProfile(
                        profileId = entity.id,
                        engineId = current,
                        chain = listOf(current),
                        options = mapOf(
                            com.tala.vpn.xray.XrayEngine.OPT_PARSED_PROFILE to
                                Json.encodeToString(parsed),
                        ),
                    )
                }
            }
            graph.connectionManager.connect(current, profile)
        }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { HomeViewModel(graph) }
        }
    }
}

@Composable
fun HomeScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: HomeViewModel = viewModel(factory = HomeViewModel.factory(graph))

    val state by vm.connectionState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val ipInfo by vm.ipInfo.collectAsStateWithLifecycle()
    val ipLoading by vm.ipLoading.collectAsStateWithLifecycle()
    val ipError by vm.ipError.collectAsStateWithLifecycle()

    val activeEngine = settings.activeEngineId
        ?.let { name -> EngineId.entries.firstOrNull { it.name == name } }
        ?: EngineId.AETHER
    val defaultProfile = profiles.firstOrNull { it.isDefault }

    // Live ping: measured tunnel ping, else proven history average, else last profile test.
    val pingDisplay: String = stats?.pingMs?.let { "$it ms" }
        ?: history[activeEngine]?.avgProvenPingMs?.let { "$it ms" }
        ?: defaultProfile?.lastLatencyMs?.let { "$it ms" }
        ?: stringResource(R.string.none_measured)

    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // TALA mark (gold gradient).
        Text(
            text = "TALA VPN",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleLarge.copy(
                brush = androidx.compose.ui.graphics.Brush.horizontalGradient(goldGradientColors),
            ),
        )

        StatusChip(state)

        ConnectButton(state, onClick = vm::toggle)

        state.detail?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
            )
        }

        ConnectionTimer(state)

        InfoCard(title = stringResource(R.string.active_engine), value = activeEngine.displayName) {
            TextButtonLink(stringResource(R.string.engine_center_title)) {
                navController.navigate(Routes.ENGINES)
            }
        }

        InfoCard(
            title = stringResource(R.string.public_ip),
            value = ipInfo?.ip ?: stringResource(R.string.none_measured),
            trailing = {
                if (ipLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = vm::refreshIp) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.refresh))
                    }
                }
            },
        ) {
            ipInfo?.country?.let { country ->
                Text(
                    text = "${stringResource(R.string.exit_country)}: $country",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ipError?.let { error ->
                Text(
                    text = stringResource(R.string.ip_lookup_failed, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatTile(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.download_speed),
                value = Formatters.bps(stats?.downloadBps),
                sub = Formatters.bytes(stats?.downloadBytes),
            )
            StatTile(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.upload_speed),
                value = Formatters.bps(stats?.uploadBps),
                sub = Formatters.bytes(stats?.uploadBytes),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatTile(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.ping),
                value = pingDisplay,
                sub = null,
            )
            StatTile(
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.dns_status),
                value = when (settings.dnsMode) {
                    DnsMode.SYSTEM -> stringResource(R.string.dns_system)
                    DnsMode.CUSTOM -> stringResource(R.string.dns_custom)
                    DnsMode.DOH -> stringResource(R.string.dns_doh)
                },
                sub = settings.dnsServers.firstOrNull(),
            )
        }

        TextButtonLink(stringResource(R.string.tools_title)) {
            navController.navigate(Routes.TOOLS)
        }
    }
}

@Composable
private fun StatusChip(state: ConnectionState) {
    val label = when (state) {
        is ConnectionState.Disconnected -> stringResource(R.string.status_disconnected)
        is ConnectionState.Preparing -> stringResource(R.string.status_preparing)
        is ConnectionState.Connecting -> stringResource(R.string.status_connecting)
        is ConnectionState.Connected -> stringResource(R.string.status_connected)
        is ConnectionState.Reconnecting -> stringResource(R.string.status_reconnecting, state.attempt, state.maxAttempts)
        is ConnectionState.Disconnecting -> stringResource(R.string.status_disconnecting)
        is ConnectionState.Error -> stringResource(R.string.status_error)
    }
    val color = connectionColor(state)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = color.copy(alpha = 0.15f),
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ConnectButton(state: ConnectionState, onClick: () -> Unit) {
    val busy = state is ConnectionState.Preparing ||
        state is ConnectionState.Connecting ||
        state is ConnectionState.Reconnecting
    val connected = state.isConnected
    val ringColor = connectionColor(state)
    val transition = rememberInfiniteTransition(label = "connectPulse")
    val pulse by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "connectPulseScale",
    )

    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
        // Pulsing ring only while connecting/reconnecting (real states).
        if (busy) {
            Canvas(modifier = Modifier.size(220.dp)) {
                drawCircle(
                    color = ringColor.copy(alpha = 0.45f),
                    radius = size.minDimension / 2f,
                    style = Stroke(width = 10f),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(180.dp)
                .graphicsLayer {
                    scaleX = if (busy) pulse else 1f
                    scaleY = if (busy) pulse else 1f
                    alpha = if (busy) 0.95f else 1f
                }
                .border(
                    width = 3.dp,
                    brush = goldGradient(),
                    shape = CircleShape,
                )
                .background(
                    color = if (connected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    shape = CircleShape,
                )
                .clickable(enabled = state !is ConnectionState.Disconnecting, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (connected) {
                    stringResource(R.string.disconnect)
                } else {
                    stringResource(R.string.connect)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ConnectionTimer(state: ConnectionState) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    if (state is ConnectionState.Connected) {
        val elapsed = (now - state.sinceEpochMs).coerceAtLeast(0)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.connection_time),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = Formatters.duration(elapsed),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun InfoCard(
    title: String,
    value: String,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(text = value, style = MaterialTheme.typography.titleMedium)
                }
                trailing?.invoke()
            }
            content?.invoke()
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, sub: String?, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            sub?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TextButtonLink(label: String, onClick: () -> Unit) {
    AssistChip(onClick = onClick, label = { Text(label) })
}
