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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import com.tala.vpn.core.engine.EngineId
import com.tala.vpn.settings.LanguageMode
import com.tala.vpn.settings.PerAppMode
import com.tala.vpn.settings.Settings
import com.tala.vpn.settings.ThemeMode
import kotlinx.coroutines.launch

class SettingsViewModel(private val graph: AppGraph) : ViewModel() {

    val settings = graph.settingsRepository.settings

    val engineNames: List<EngineId> =
        graph.registry.all().map { it.id }

    fun setTheme(mode: ThemeMode) = graph.appScope.launch { graph.settingsRepository.setTheme(mode) }
    fun setLanguage(mode: LanguageMode) = graph.appScope.launch { graph.settingsRepository.setLanguage(mode) }
    fun setActiveEngine(id: EngineId) = graph.appScope.launch { graph.settingsRepository.setActiveEngineId(id) }
    fun setSmartMode(enabled: Boolean) = graph.appScope.launch { graph.settingsRepository.setSmartModeEnabled(enabled) }
    fun setAutoUpdateHours(hours: Int) = graph.appScope.launch {
        graph.settingsRepository.setSubscriptionAutoUpdateHours(hours)
    }

    fun setPerAppMode(mode: PerAppMode) = graph.appScope.launch { graph.settingsRepository.setPerAppMode(mode) }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { SettingsViewModel(graph) }
        }
    }
}

@Composable
fun SettingsScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(graph))
    val settings by vm.settings.collectAsStateWithLifecycle(initialValue = Settings())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge)

        // Appearance.
        SectionCard(title = stringResource(R.string.appearance)) {
            Text(text = stringResource(R.string.theme), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ThemeMode.DARK to R.string.theme_dark,
                    ThemeMode.AMOLED to R.string.theme_amoled,
                    ThemeMode.LIGHT to R.string.theme_light,
                    ThemeMode.SYSTEM to R.string.theme_system,
                ).forEach { (mode, res) ->
                    SelectableChip(
                        label = stringResource(res),
                        selected = settings.theme == mode,
                        onClick = { vm.setTheme(mode) },
                    )
                }
            }
            Text(text = stringResource(R.string.language), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    LanguageMode.FA to R.string.language_fa,
                    LanguageMode.EN to R.string.language_en,
                    LanguageMode.SYSTEM to R.string.language_system,
                ).forEach { (mode, res) ->
                    SelectableChip(
                        label = stringResource(res),
                        selected = settings.language == mode,
                        onClick = { vm.setLanguage(mode) },
                    )
                }
            }
        }

        // Network link (the real controls live in the dedicated screen).
        SectionCard(
            title = stringResource(R.string.network_section),
            clickable = { navController.navigate(Routes.NETWORK_SETTINGS) },
        ) {
            Text(
                text = stringResource(R.string.network_settings_link),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // Engine.
        SectionCard(title = stringResource(R.string.engine_section)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.smart_mode), style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = settings.smartModeEnabled,
                    onCheckedChange = { vm.setSmartMode(it) },
                )
            }
            Text(
                text = stringResource(R.string.smart_mode_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.active_engine_setting),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.engineNames.forEach { engine ->
                    SelectableChip(
                        label = engine.displayName,
                        selected = settings.activeEngineId == engine.name,
                        onClick = { vm.setActiveEngine(engine) },
                    )
                }
            }
        }

        // Per-app routing summary row.
        SectionCard(
            title = stringResource(R.string.per_app_routing),
            clickable = { navController.navigate(Routes.PER_APP_PICKER) },
        ) {
            Text(
                text = when (settings.perAppMode) {
                    PerAppMode.NONE -> stringResource(R.string.per_app_mode_none)
                    PerAppMode.BYPASS -> stringResource(R.string.per_app_mode_bypass)
                    PerAppMode.ALLOW -> stringResource(R.string.per_app_mode_allow)
                } + " · ${stringResource(R.string.choose_apps)} (${settings.perAppPackages.size})",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // Subscription auto-update interval (real SettingsValidator clamp upstream).
        SectionCard(title = stringResource(R.string.subscription_section)) {
            Text(
                text = stringResource(R.string.auto_update_interval),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(6, 12, 24, 72).forEach { hours ->
                    SelectableChip(
                        label = "$hours h",
                        selected = settings.subscriptionAutoUpdateHours == hours,
                        onClick = { vm.setAutoUpdateHours(hours) },
                    )
                }
            }
        }

        // Updates.
        SectionCard(
            title = stringResource(R.string.updates_section),
            clickable = { navController.navigate(Routes.UPDATE) },
        ) {
            Text(
                text = stringResource(R.string.check_updates),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // About.
        SectionCard(
            title = stringResource(R.string.about_link),
            clickable = { navController.navigate(Routes.ABOUT) },
        ) {
            Text(
                text = stringResource(R.string.about_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    clickable: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (clickable != null) Modifier.clickable { clickable() } else Modifier),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SelectableChip(label: String, selected: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.AssistChip(
        onClick = onClick,
        label = {
            Text(
                text = label,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}
