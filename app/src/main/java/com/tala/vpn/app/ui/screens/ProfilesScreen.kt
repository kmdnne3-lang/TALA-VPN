// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app.ui.screens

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
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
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
import com.tala.vpn.app.util.Formatters
import com.tala.vpn.core.model.Protocol
import com.tala.vpn.network.PingTester
import com.tala.vpn.profile.db.ProfileEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProfilesViewModel(private val graph: AppGraph) : ViewModel() {

    val profiles: StateFlow<List<ProfileEntity>> = graph.profileRepository.observeProfiles()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Profile id currently under a REAL latency test, or null. */
    val testingId = MutableStateFlow<String?>(null)

    /** Real TCP-connect latency test against the profile host; persists the outcome. */
    fun test(profile: ProfileEntity) {
        viewModelScope.launch {
            testingId.value = profile.id
            val latency = PingTester.tcpPing(profile.address, profile.port)
            graph.profileRepository.markTested(profile.id, latency, latency != null)
            testingId.value = null
        }
    }

    fun rename(id: String, name: String) {
        viewModelScope.launch {
            graph.profileRepository.rename(id, name.trim())
        }
    }

    fun categorize(id: String, category: String) {
        viewModelScope.launch {
            graph.profileRepository.categorize(id, category.trim().ifEmpty { "general" })
        }
    }

    fun setDefault(id: String) {
        viewModelScope.launch { graph.profileRepository.setDefault(id) }
    }

    fun setFavorite(id: String, favorite: Boolean) {
        viewModelScope.launch { graph.profileRepository.setFavorite(id, favorite) }
    }

    fun delete(id: String) {
        viewModelScope.launch { graph.profileRepository.delete(id) }
    }

    /** Parses a real share link and stores the profile (also used for QR results). */
    fun addFromLink(link: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = runCatching {
                val parsed = com.tala.vpn.profile.ProfileParser.parse(link.trim())
                graph.profileRepository.addFromParsed(parsed)
            }.isSuccess
            onDone(ok)
        }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { ProfilesViewModel(graph) }
        }
    }
}

@Composable
fun ProfilesScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: ProfilesViewModel = viewModel(factory = ProfilesViewModel.factory(graph))
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val testingId by vm.testingId.collectAsStateWithLifecycle()

    var renameTarget by remember { mutableStateOf<ProfileEntity?>(null) }
    var categoryTarget by remember { mutableStateOf<ProfileEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ProfileEntity?>(null) }

    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    text = stringResource(R.string.profiles_title),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (profiles.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.empty_profiles),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(profiles.size, key = { profiles[it].id }) { index ->
                val profile = profiles[index]
                ProfileCard(
                    profile = profile,
                    testing = testingId == profile.id,
                    onTest = { vm.test(profile) },
                    onRename = { renameTarget = profile },
                    onCategorize = { categoryTarget = profile },
                    onDelete = { deleteTarget = profile },
                    onSetDefault = { vm.setDefault(profile.id) },
                    onToggleFavorite = { vm.setFavorite(profile.id, !profile.isFavorite) },
                )
            }
        }

        FloatingActionButton(
            onClick = { navController.navigate(Routes.PROFILE_EDITOR) },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.add_profile))
        }
    }

    renameTarget?.let { target ->
        TextDialog(
            title = stringResource(R.string.rename),
            initial = target.name,
            onDismiss = { renameTarget = null },
        ) { value ->
            vm.rename(target.id, value)
            renameTarget = null
        }
    }
    categoryTarget?.let { target ->
        TextDialog(
            title = stringResource(R.string.categorize),
            initial = target.category,
            onDismiss = { categoryTarget = null },
        ) { value ->
            vm.categorize(target.id, value)
            categoryTarget = null
        }
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.confirm_delete)) },
            text = { Text("${target.name} (${target.protocol} ${target.address}:${target.port})") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(target.id)
                    deleteTarget = null
                }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun ProfileCard(
    profile: ProfileEntity,
    testing: Boolean,
    onTest: () -> Unit,
    onRename: () -> Unit,
    onCategorize: () -> Unit,
    onDelete: () -> Unit,
    onSetDefault: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (profile.isDefault) {
                    Text(
                        text = stringResource(R.string.is_default),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (profile.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(
                text = "${profile.protocol} · ${profile.address}:${profile.port} · ${profile.category}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            profile.lastTestedAt?.let { testedAt ->
                val outcome = when (profile.lastTestOk) {
                    true -> stringResource(R.string.test_ok)
                    false -> stringResource(R.string.test_failed)
                    null -> stringResource(R.string.unknown)
                }
                Text(
                    text = "${stringResource(R.string.last_test)}: " +
                        "${Formatters.relative(testedAt)} · $outcome" +
                        (profile.lastLatencyMs?.let { " · $it ms" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onTest, enabled = !testing) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.test))
                    }
                }
                TextButton(onClick = onSetDefault) { Text(stringResource(R.string.set_default)) }
                IconButton(onClick = onRename) {
                    Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.rename))
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/** Simple single-line input dialog used for rename / categorize. */
@Composable
fun TextDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true)
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
