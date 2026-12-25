// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tala.vpn.core.engine.EngineId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "tala_settings",
)

/**
 * Persistent user settings backed by Jetpack DataStore Preferences.
 * Every setter validates/clamps through [SettingsValidator] before persist.
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val LANGUAGE = stringPreferencesKey("language")
        val DNS_MODE = stringPreferencesKey("dns_mode")
        val DNS_SERVERS = stringPreferencesKey("dns_servers")
        val MTU = intPreferencesKey("mtu")
        val IPV6_ENABLED = booleanPreferencesKey("ipv6_enabled")
        val CONNECTION_TIMEOUT_SEC = intPreferencesKey("connection_timeout_sec")
        val AUTO_RECONNECT_ENABLED = booleanPreferencesKey("auto_reconnect_enabled")
        val MAX_RECONNECT_ATTEMPTS = intPreferencesKey("max_reconnect_attempts")
        val PER_APP_MODE = stringPreferencesKey("per_app_mode")
        val PER_APP_PACKAGES = stringSetPreferencesKey("per_app_packages")
        val ALLOW_LAN = booleanPreferencesKey("allow_lan")
        val KILL_SWITCH_ENABLED = booleanPreferencesKey("kill_switch_enabled")
        val SMART_MODE_ENABLED = booleanPreferencesKey("smart_mode_enabled")
        val ACTIVE_ENGINE_ID = stringPreferencesKey("active_engine_id")
        val CHAIN = stringPreferencesKey("chain")
        val SUBSCRIPTION_AUTO_UPDATE_HOURS = intPreferencesKey("subscription_auto_update_hours")
    }

    val settings: Flow<Settings> = context.settingsStore.data.map { p -> map(p) }

    suspend fun current(): Settings = settings.first()

    private fun map(p: Preferences): Settings {
        val dnsMode = p[Keys.DNS_MODE]?.let { runCatching { DnsMode.valueOf(it) }.getOrNull() }
        val theme = p[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
        val language = p[Keys.LANGUAGE]?.let { runCatching { LanguageMode.valueOf(it) }.getOrNull() }
        val perAppMode = p[Keys.PER_APP_MODE]?.let { runCatching { PerAppMode.valueOf(it) }.getOrNull() }
        return Settings(
            theme = theme ?: ThemeMode.SYSTEM,
            language = language ?: LanguageMode.SYSTEM,
            dnsMode = dnsMode ?: DnsMode.SYSTEM,
            dnsServers = p[Keys.DNS_SERVERS]?.split(',')?.filter { it.isNotBlank() } ?: emptyList(),
            mtu = SettingsValidator.clampMtu(p[Keys.MTU] ?: SettingsValidator.DEFAULT_MTU),
            ipv6Enabled = p[Keys.IPV6_ENABLED] ?: false,
            connectionTimeoutSec = SettingsValidator.clampConnectionTimeoutSec(
                p[Keys.CONNECTION_TIMEOUT_SEC] ?: SettingsValidator.DEFAULT_TIMEOUT_SEC,
            ),
            autoReconnectEnabled = p[Keys.AUTO_RECONNECT_ENABLED] ?: true,
            maxReconnectAttempts = SettingsValidator.clampReconnectAttempts(
                p[Keys.MAX_RECONNECT_ATTEMPTS] ?: SettingsValidator.DEFAULT_RECONNECT_ATTEMPTS,
            ),
            perAppMode = perAppMode ?: PerAppMode.NONE,
            perAppPackages = p[Keys.PER_APP_PACKAGES] ?: emptySet(),
            allowLan = p[Keys.ALLOW_LAN] ?: false,
            killSwitchEnabled = p[Keys.KILL_SWITCH_ENABLED] ?: false,
            smartModeEnabled = p[Keys.SMART_MODE_ENABLED] ?: false,
            activeEngineId = p[Keys.ACTIVE_ENGINE_ID],
            chain = p[Keys.CHAIN] ?: "",
            subscriptionAutoUpdateHours = SettingsValidator.clampAutoUpdateHours(
                p[Keys.SUBSCRIPTION_AUTO_UPDATE_HOURS] ?: SettingsValidator.DEFAULT_AUTO_UPDATE_HOURS,
            ),
        )
    }

    suspend fun setTheme(value: ThemeMode) = edit { it[Keys.THEME] = value.name }

    suspend fun setLanguage(value: LanguageMode) = edit { it[Keys.LANGUAGE] = value.name }

    suspend fun setDnsMode(value: DnsMode) = edit { it[Keys.DNS_MODE] = value.name }

    suspend fun setDnsServers(value: List<String>) = edit {
        val clean = SettingsValidator.sanitizeDnsServers(value)
        it[Keys.DNS_SERVERS] = clean.joinToString(",")
    }

    suspend fun setMtu(value: Int) = edit {
        it[Keys.MTU] = SettingsValidator.clampMtu(value)
    }

    suspend fun setIpv6Enabled(value: Boolean) = edit { it[Keys.IPV6_ENABLED] = value }

    suspend fun setConnectionTimeoutSec(value: Int) = edit {
        it[Keys.CONNECTION_TIMEOUT_SEC] = SettingsValidator.clampConnectionTimeoutSec(value)
    }

    suspend fun setAutoReconnectEnabled(value: Boolean) =
        edit { it[Keys.AUTO_RECONNECT_ENABLED] = value }

    suspend fun setMaxReconnectAttempts(value: Int) = edit {
        it[Keys.MAX_RECONNECT_ATTEMPTS] = SettingsValidator.clampReconnectAttempts(value)
    }

    suspend fun setPerAppMode(value: PerAppMode) = edit { it[Keys.PER_APP_MODE] = value.name }

    suspend fun setPerAppPackages(value: Set<String>) = edit {
        it[Keys.PER_APP_PACKAGES] = SettingsValidator.sanitizePerAppPackages(value)
    }

    suspend fun setAllowLan(value: Boolean) = edit { it[Keys.ALLOW_LAN] = value }

    suspend fun setKillSwitchEnabled(value: Boolean) =
        edit { it[Keys.KILL_SWITCH_ENABLED] = value }

    suspend fun setSmartModeEnabled(value: Boolean) =
        edit { it[Keys.SMART_MODE_ENABLED] = value }

    suspend fun setActiveEngineId(value: EngineId?) = edit {
        if (value == null) it.remove(Keys.ACTIVE_ENGINE_ID) else it[Keys.ACTIVE_ENGINE_ID] = value.name
    }

    suspend fun setChain(value: List<EngineId>) = edit {
        it[Keys.CHAIN] = SettingsValidator.sanitizeChain(value).joinToString(",") { e -> e.name }
    }

    suspend fun setSubscriptionAutoUpdateHours(value: Int) = edit {
        it[Keys.SUBSCRIPTION_AUTO_UPDATE_HOURS] = SettingsValidator.clampAutoUpdateHours(value)
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsStore.edit { block(it) }
    }
}
