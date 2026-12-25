// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import com.tala.vpn.app.LocalAppGraph
import com.tala.vpn.app.R
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.settings.PerAppMode
import kotlinx.coroutines.launch

class PerAppViewModel(private val graph: AppGraph) : ViewModel() {

    val settings = graph.settingsRepository.settings

    /** Real installed launchable apps (package name + label), no fabricated list. */
    fun installedApps(context: android.content.Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val appInfo: ApplicationInfo = ri.activityInfo.applicationInfo
                    ?: return@mapNotNull null
                val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrNull()
                if (appInfo.packageName == context.packageName) return@mapNotNull null
                appInfo.packageName to (label ?: appInfo.packageName)
            }
            .sortedBy { it.second }
    }

    fun select(packageName: String, selected: Boolean) {
        viewModelScope.launch {
            val current = graph.settingsRepository.current().perAppPackages
            val next = if (selected) current + packageName else current - packageName
            graph.settingsRepository.setPerAppPackages(next)
        }
    }

    fun setMode(mode: PerAppMode) {
        viewModelScope.launch { graph.settingsRepository.setPerAppMode(mode) }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { PerAppViewModel(graph) }
        }
    }
}

@Composable
fun PerAppPickerScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val vm: PerAppViewModel = viewModel(factory = PerAppViewModel.factory(graph))
    val settings by vm.settings.collectAsStateWithLifecycle(
        initialValue = com.tala.vpn.settings.Settings(),
    )

    val apps = remember { vm.installedApps(context) }
    var query by remember { mutableStateOf("") }
    val filtered = if (query.isBlank()) {
        apps
    } else {
        apps.filter { it.second.contains(query, ignoreCase = true) || it.first.contains(query, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.per_app_picker_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = stringResource(R.string.selected_count, settings.perAppPackages.size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                PerAppMode.NONE to R.string.per_app_mode_none,
                PerAppMode.BYPASS to R.string.per_app_mode_bypass,
                PerAppMode.ALLOW to R.string.per_app_mode_allow,
            ).forEach { (mode, res) ->
                androidx.compose.material3.AssistChip(
                    onClick = { vm.setMode(mode) },
                    label = {
                        Text(
                            stringResource(res),
                            color = if (settings.perAppMode == mode) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    },
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.search_hint)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) {
            LazyColumn(Modifier.padding(8.dp)) {
                items(filtered.size, key = { filtered[it].first }) { index ->
                    val (pkg, label) = filtered[index]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(text = label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = pkg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Checkbox(
                            checked = pkg in settings.perAppPackages,
                            onCheckedChange = { vm.select(pkg, it) },
                        )
                    }
                }
            }
        }

        TextButton(onClick = { navController.popBackStack() }) {
            Text(stringResource(R.string.ok))
        }
    }
}
