// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.app

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tala.vpn.app.graph.AppGraph
import com.tala.vpn.app.ui.nav.TalaNavHost
import com.tala.vpn.app.ui.theme.TalaTheme
import com.tala.vpn.settings.LanguageMode
import com.tala.vpn.settings.Settings
import kotlinx.coroutines.launch

/**
 * The single activity of TALA VPN: hosts the Compose navigation, applies
 * theme + per-app locale from :settings, and bridges BOTH permission paths
 * to the system VPN consent dialog:
 *  1. DefaultConnectionManager.pendingPermission (set by connect());
 *  2. PermissionBridge.pending (set by the engine adapters' prepare hook).
 */
class MainActivity : AppCompatActivity() {

    private enum class PermissionOwner { MANAGER, BRIDGE }

    private val graph: AppGraph by lazy { (application as TalaApplication).graph }

    @Volatile
    private var permissionOwner: PermissionOwner? = null

    @Volatile
    private var permissionDialogInProgress: Boolean = false

    private val vpnPermissionLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            permissionDialogInProgress = false
            val granted = result.resultCode == RESULT_OK
            when (permissionOwner) {
                PermissionOwner.MANAGER -> graph.appScope.launch {
                    if (granted) {
                        graph.connectionManager.onPermissionGranted()
                    } else {
                        graph.connectionManager.onPermissionDenied()
                    }
                }

                PermissionOwner.BRIDGE -> graph.permissionBridge.onPermissionResult(granted)
                null -> Unit
            }
            permissionOwner = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    graph.connectionManager.pendingPermission().collect { pending ->
                        if (pending != null && !permissionDialogInProgress) {
                            val consent = runCatching { VpnService.prepare(this@MainActivity) }.getOrNull()
                            if (consent == null) {
                                // Permission already granted while pending; resume the connect.
                                graph.appScope.launch { graph.connectionManager.onPermissionGranted() }
                            } else {
                                permissionOwner = PermissionOwner.MANAGER
                                permissionDialogInProgress = true
                                vpnPermissionLauncher.launch(consent)
                            }
                        }
                    }
                }
                launch {
                    graph.permissionBridge.pending.collect { consent ->
                        if (consent != null && !permissionDialogInProgress) {
                            permissionOwner = PermissionOwner.BRIDGE
                            permissionDialogInProgress = true
                            vpnPermissionLauncher.launch(consent)
                        }
                    }
                }
            }
        }

        setContent {
            val settings: Settings by graph.settingsRepository.settings
                .collectAsStateWithLifecycle(initialValue = Settings())

            androidx.compose.runtime.LaunchedEffect(settings.language) {
                applyLocales(settings.language)
            }

            TalaTheme(mode = settings.theme) {
                TalaNavHost()
            }
        }
    }

    private fun applyLocales(mode: LanguageMode) {
        val locales = when (mode) {
            LanguageMode.FA -> LocaleListCompat.forLanguageTags("fa")
            LanguageMode.EN -> LocaleListCompat.forLanguageTags("en")
            LanguageMode.SYSTEM -> LocaleListCompat.getEmptyLocaleList()
        }
        if (AppCompatDelegate.getApplicationLocales() != locales) {
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }
}
