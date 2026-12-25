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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.activity.compose.rememberLauncherForActivityResult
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
import com.tala.vpn.core.model.ParsedProfile
import com.tala.vpn.core.model.Protocol
import com.tala.vpn.core.model.Security
import com.tala.vpn.core.model.Transport
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class ProfileEditorViewModel(private val graph: AppGraph) : ViewModel() {

    val error = MutableStateFlow<String?>(null)
    val saved = MutableStateFlow(false)

    /** Real ProfileParser handling of vless/vmess/trojan/ss/socks(+wg) links. */
    fun addFromLink(link: String) {
        viewModelScope.launch {
            val parsed = runCatching {
                com.tala.vpn.profile.ProfileParser.parse(link.trim())
            }.getOrNull()
            if (parsed == null) {
                error.value = "invalid_link"
            } else {
                graph.profileRepository.addFromParsed(parsed)
                saved.value = true
            }
        }
    }

    /** Manual form save: builds a real ParsedProfile, stores it encrypted. */
    fun addFromForm(
        name: String,
        protocol: Protocol,
        address: String,
        portText: String,
        credential: String,
        method: String,
        transport: Transport,
        security: Security,
        sni: String,
    ) {
        viewModelScope.launch {
            val port = portText.trim().toIntOrNull()
            if (address.isBlank() || port == null || port !in 1..65535) {
                error.value = "fields"
                return@launch
            }
            val parsed = ParsedProfile(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifEmpty { "$address:$port" },
                protocol = protocol,
                address = address.trim(),
                port = port,
                credential = credential.trim().takeIf { it.isNotEmpty() },
                method = method.trim().takeIf { it.isNotEmpty() && protocol == Protocol.SHADOWSOCKS },
                transport = transport,
                security = security,
                sni = sni.trim().takeIf { it.isNotEmpty() && security != Security.NONE },
            )
            graph.profileRepository.addFromParsed(parsed)
            saved.value = true
        }
    }

    companion object {
        fun factory(graph: AppGraph) = viewModelFactory {
            initializer { ProfileEditorViewModel(graph) }
        }
    }
}

@Composable
fun ProfileEditorScreen(navController: NavController) {
    val graph = LocalAppGraph.current
    val vm: ProfileEditorViewModel = viewModel(factory = ProfileEditorViewModel.factory(graph))

    val error by vm.error.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()

    var mode by remember { mutableStateOf(0) } // 0 = paste link, 1 = manual form
    var link by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(Protocol.VLESS) }
    var address by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var credential by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf(Transport.TCP) }
    var security by remember { mutableStateOf(Security.NONE) }
    var sni by remember { mutableStateOf("") }

    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { decoded ->
            link = decoded
            mode = 0
            vm.addFromLink(decoded)
        }
    }
    val qrPrompt = stringResource(R.string.qr_prompt)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = stringResource(R.string.add_profile), style = MaterialTheme.typography.titleLarge)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { mode = 0 }) { Text(stringResource(R.string.paste_link)) }
            TextButton(onClick = { mode = 1 }) { Text(stringResource(R.string.manual_entry)) }
        }

        if (mode == 0) {
            OutlinedTextField(
                value = link,
                onValueChange = { link = it },
                label = { Text(stringResource(R.string.paste_link)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.addFromLink(link) },
                    enabled = link.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.save))
                }
                OutlinedButton(
                    onClick = {
                        qrLauncher.launch(
                            ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt(qrPrompt)
                                .setBeepEnabled(false),
                        )
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.scan_qr))
                }
            }
        } else {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.profile_name)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text(stringResource(R.string.address)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = port,
                onValueChange = { port = it },
                label = { Text(stringResource(R.string.port)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = credential,
                onValueChange = { credential = it },
                label = { Text(stringResource(R.string.credential)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
            OutlinedTextField(
                value = method,
                onValueChange = { method = it },
                label = { Text(stringResource(R.string.method_label)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = sni,
                onValueChange = { sni = it },
                label = { Text(stringResource(R.string.sni_label)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            DropdownRow(
                label = stringResource(R.string.protocol),
                options = listOf(
                    Protocol.VLESS, Protocol.VMESS, Protocol.TROJAN,
                    Protocol.SHADOWSOCKS, Protocol.SOCKS,
                ),
                selected = protocol,
                onSelect = { protocol = it },
            )
            DropdownRow(
                label = stringResource(R.string.transport_label),
                options = Transport.entries,
                selected = transport,
                onSelect = { transport = it },
            )
            DropdownRow(
                label = stringResource(R.string.security_label),
                options = Security.entries,
                selected = security,
                onSelect = { security = it },
            )
            Button(
                onClick = {
                    vm.addFromForm(name, protocol, address, port, credential, method, transport, security, sni)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.save))
            }
        }

        when (error) {
            "invalid_link" -> Text(
                text = stringResource(R.string.invalid_link),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            "fields" -> Text(
                text = stringResource(R.string.required_fields_missing),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        androidx.compose.runtime.LaunchedEffect(saved) {
            if (saved) {
                navController.popBackStack()
            }
        }
    }
}

/** Minimal exposed dropdown (no fake entries: options come from the real enums). */
@Composable
private fun <T> DropdownRow(
    label: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label: $selected")
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
            ) {
                options.forEach { option ->
                    TextButton(onClick = {
                        onSelect(option)
                        expanded = false
                    }) {
                        Text(option.toString())
                    }
                }
            }
        }
    }
}
