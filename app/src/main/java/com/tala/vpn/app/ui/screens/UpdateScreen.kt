// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.tala.vpn.app.BuildConfig
import com.tala.vpn.app.LocalAppGraph
import com.tala.vpn.app.R
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.app.util.Formatters
import com.tala.vpn.update.UpdateChecker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class UpdateViewModel(private val graph: AppGraph) : ViewModel() {

    val checking = MutableStateFlow(false)
    val result = MutableStateFlow<UpdateChecker.UpdateCheckResult?>(null)

    /** Real GitHub release check against the running version. */
    fun check() {
        viewModelScope.launch {
            checking.value = true
            result.value = graph.updateChecker.checkLatest(BuildConfig.VERSION_NAME)
            checking.value = false
        }
    }

    init {
        check()
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { UpdateViewModel(graph) }
        }
    }
}

@Composable
fun UpdateScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: UpdateViewModel = viewModel(factory = UpdateViewModel.factory(graph))

    val checking by vm.checking.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    var showChangelog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = stringResource(R.string.updates_section), style = MaterialTheme.typography.titleLarge)

        Card(shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${stringResource(R.string.app_version)}: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = vm::check, enabled = !checking) {
                    Text(stringResource(R.string.check_updates))
                }
                if (checking) {
                    CircularProgressIndicator()
                }
                result?.let { res ->
                    res.error?.let {
                        Text(
                            text = stringResource(R.string.update_check_failed, it),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (res.error == null) {
                        val release = res.release
                        if (res.updateAvailable && release != null) {
                            Text(
                                text = stringResource(R.string.update_available, res.latestTag ?: ""),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            TextButton(onClick = { showChangelog = true }) {
                                Text(stringResource(R.string.changelog))
                            }
                            Text(
                                text = stringResource(R.string.release_assets),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            release.assets.forEach { asset ->
                                Text(
                                    text = "${asset.name} · ${Formatters.bytes(asset.size)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Text(
                                text = stringResource(R.string.up_to_date),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.update_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showChangelog) {
        AlertDialog(
            onDismissRequest = { showChangelog = false },
            title = { Text(stringResource(R.string.changelog)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = result?.release?.changelog ?: "-",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showChangelog = false }) {
                    Text(stringResource(R.string.ok))
                }
            },
        )
    }
}
