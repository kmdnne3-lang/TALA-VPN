// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.tala.vpn.app.LocalAppGraph
import com.tala.vpn.app.R
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.app.util.Formatters
import com.tala.vpn.profile.db.SubEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SubscriptionsViewModel(private val graph: AppGraph) : ViewModel() {

    val subscriptions: StateFlow<List<SubEntity>> = graph.subscriptionRepository.observeSubscriptions()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val fetchingId = MutableStateFlow<String?>(null)
    val lastMessage = MutableStateFlow<String?>(null)

    fun add(name: String, url: String) {
        viewModelScope.launch {
            val ok = runCatching {
                graph.subscriptionRepository.addSubscription(name, url)
            }.isSuccess
            lastMessage.value = if (ok) "added" else "invalid_url"
        }
    }

    /** Real fetch through SubscriptionRepository (direct, or SOCKS while tunneled). */
    fun refreshNow(id: String) {
        viewModelScope.launch {
            fetchingId.value = id
            val result = graph.subscriptionRepository.fetchNow(id)
            fetchingId.value = null
            lastMessage.value = result.fold(
                onSuccess = { "imported:$it" },
                onFailure = { "error:${it.message ?: it.javaClass.simpleName}" },
            )
        }
    }

    fun delete(id: String) {
        viewModelScope.launch { graph.subscriptionRepository.removeSubscription(id) }
    }

    fun setAutoUpdate(id: String, hours: Int) {
        viewModelScope.launch { graph.subscriptionRepository.setAutoUpdateHours(id, hours) }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { SubscriptionsViewModel(graph) }
        }
    }
}

@Composable
fun SubscriptionsScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: SubscriptionsViewModel = viewModel(factory = SubscriptionsViewModel.factory(graph))
    val subscriptions by vm.subscriptions.collectAsStateWithLifecycle()
    val fetchingId by vm.fetchingId.collectAsStateWithLifecycle()
    val lastMessage by vm.lastMessage.collectAsStateWithLifecycle()

    var showAdd by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SubEntity?>(null) }

    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { decoded ->
            // A scanned link containing an http(s) URL becomes the subscription URL.
            val url = decoded.lines().firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            if (url != null) {
                showAdd = true
                vm.lastMessage.value = "qr:$url"
            }
        }
    }
    val qrPrompt = stringResource(R.string.qr_prompt)

    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    text = stringResource(R.string.subscriptions_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (subscriptions.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.empty_subscriptions),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(subscriptions.size, key = { subscriptions[it].id }) { index ->
                val sub = subscriptions[index]
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = sub.name,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (fetchingId == sub.id) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            IconButton(onClick = { deleteTarget = sub }) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = stringResource(R.string.delete),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        Text(
                            text = "${stringResource(R.string.profile_count, sub.profileCount)} · " +
                                "${stringResource(R.string.last_updated)}: " +
                                (if (sub.lastUpdated != null) Formatters.relative(sub.lastUpdated) else stringResource(R.string.never)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        sub.lastError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.refreshNow(sub.id) }, enabled = fetchingId == null) {
                                Text(stringResource(R.string.refresh_now))
                            }
                            TextButton(onClick = { vm.setAutoUpdate(sub.id, sub.autoUpdateHours) }) {
                                Text(stringResource(R.string.auto_update_interval) + ": ${sub.autoUpdateHours}")
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FloatingActionButton(
                onClick = {
                    qrLauncher.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt(qrPrompt)
                            .setBeepEnabled(false),
                    )
                },
            ) {
                Icon(Icons.Outlined.QrCode2, contentDescription = stringResource(R.string.import_from_qr))
            }
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.add_subscription))
            }
        }
    }

    if (showAdd) {
        AddSubscriptionDialog(
            initialUrl = (lastMessage ?: "").takeIf { it.startsWith("qr:") }?.removePrefix("qr:") ?: "",
            onDismiss = { showAdd = false },
            onConfirm = { name, url ->
                vm.add(name, url)
                showAdd = false
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.confirm_delete)) },
            text = { Text(target.name) },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(target.id)
                    deleteTarget = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    lastMessage?.let { msg ->
        val text = when {
            msg == "added" -> stringResource(R.string.sub_added)
            msg == "invalid_url" -> stringResource(R.string.sub_invalid_url)
            msg.startsWith("imported:") -> stringResource(R.string.profile_count, msg.removePrefix("imported:").toIntOrNull() ?: 0)
            msg.startsWith("error:") -> stringResource(
                R.string.test_failed_message,
                msg.removePrefix("error:"),
            )
            else -> null
        }
        text?.let {
            AlertDialog(
                onDismissRequest = { vm.lastMessage.value = null },
                title = { Text(stringResource(R.string.subscriptions_title)) },
                text = { Text(it) },
                confirmButton = {
                    TextButton(onClick = { vm.lastMessage.value = null }) {
                        Text(stringResource(R.string.ok))
                    }
                },
            )
        }
    }
}

@Composable
private fun AddSubscriptionDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, url: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(initialUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_subscription)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.sub_name)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.sub_url)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, url) },
                enabled = url.startsWith("http://") || url.startsWith("https://"),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
