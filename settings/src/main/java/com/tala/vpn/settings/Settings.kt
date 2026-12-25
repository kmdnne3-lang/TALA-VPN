// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.settings

import com.tala.vpn.core.engine.EngineId

enum class ThemeMode { DARK, AMOLED, LIGHT, SYSTEM }

enum class LanguageMode { FA, EN, SYSTEM }

enum class DnsMode { SYSTEM, CUSTOM, DOH }

enum class PerAppMode { NONE, BYPASS, ALLOW }

/**
 * Immutable aggregate of every persisted TALA VPN setting.
 * Defaults are real, safe defaults (no fabricated runtime data).
 */
data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val language: LanguageMode = LanguageMode.SYSTEM,
    val dnsMode: DnsMode = DnsMode.SYSTEM,
    val dnsServers: List<String> = emptyList(),
    val mtu: Int = SettingsValidator.DEFAULT_MTU,
    val ipv6Enabled: Boolean = false,
    val connectionTimeoutSec: Int = 30,
    val autoReconnectEnabled: Boolean = true,
    val maxReconnectAttempts: Int = 3,
    val perAppMode: PerAppMode = PerAppMode.NONE,
    val perAppPackages: Set<String> = emptySet(),
    val allowLan: Boolean = false,
    val killSwitchEnabled: Boolean = false,
    val smartModeEnabled: Boolean = false,
    /** EngineId.name of the engine used for the last connection, null when none. */
    val activeEngineId: String? = null,
    /** Serialized chain (comma-separated EngineId names, entry -> exit). */
    val chain: String = "",
    val subscriptionAutoUpdateHours: Int = 24,
) {
    /** Decoded chain order (entry -> exit); unparsable segments are dropped. */
    fun chainAsIds(): List<EngineId> =
        chain.split(',').mapNotNull { seg ->
            EngineId.entries.firstOrNull { it.name == seg.trim() }
        }
}
