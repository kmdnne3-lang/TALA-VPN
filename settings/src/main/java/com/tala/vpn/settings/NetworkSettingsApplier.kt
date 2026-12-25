// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.settings

import com.tala.vpn.core.engine.EngineCapabilities

/** Settings that can be unsupported by the active engine. */
enum class NetworkSettingKey { MTU, DNS, IPV6, KILL_SWITCH, PER_APP_ROUTING, ALLOW_LAN }

/**
 * Builds the engine-agnostic options map handed to a VpnEngine pipeline and
 * reports which configured settings the active engine cannot honor (the UI
 * disables those controls). Engines silently ignore keys they do not know.
 */
object NetworkSettingsApplier {

    /**
     * Merge persisted network settings into an [options] map for the given
     * engine. [caps] may be null when capabilities are not known yet; keys
     * are still emitted so engines stay in control of what they consume.
     */
    fun apply(
        settings: Settings,
        engineId: com.tala.vpn.core.engine.EngineId?,
        caps: EngineCapabilities?,
        socksPort: Int,
    ): Map<String, String> = buildMap {
        put("socks_port", socksPort.toString())
        put("mtu", settings.mtu.toString())
        put("mtu_min", SettingsValidator.MIN_MTU.toString())
        put("mtu_max", SettingsValidator.MAX_MTU.toString())
        put("dns_mode", settings.dnsMode.name)
        if (settings.dnsServers.isNotEmpty()) {
            put("dns_servers", settings.dnsServers.joinToString(","))
        }
        put("ipv6", settings.ipv6Enabled.toString())
        put("kill_switch", settings.killSwitchEnabled.toString())
        put("per_app_mode", settings.perAppMode.name)
        if (settings.perAppPackages.isNotEmpty()) {
            put("per_app_packages", settings.perAppPackages.joinToString(","))
        }
        put("allow_lan", settings.allowLan.toString())
        put("connection_timeout", settings.connectionTimeoutSec.toString())
        if (engineId != null) {
            put("engine", engineId.name)
        }
    }

    /**
     * Settings the user configured but the active engine does NOT support,
     * computed really from [EngineCapabilities]. Used by the UI to disable
     * the corresponding controls instead of pretending they work.
     */
    fun unsupported(settings: Settings, caps: EngineCapabilities?): List<NetworkSettingKey> {
        if (caps == null) return emptyList()
        val out = mutableListOf<NetworkSettingKey>()
        if (!caps.customMtu) out += NetworkSettingKey.MTU
        if (!caps.customDns && settings.dnsMode != DnsMode.SYSTEM) out += NetworkSettingKey.DNS
        if (!caps.ipv6 && settings.ipv6Enabled) out += NetworkSettingKey.IPV6
        if (!caps.killSwitch && settings.killSwitchEnabled) out += NetworkSettingKey.KILL_SWITCH
        if (!caps.perAppRouting && settings.perAppMode != PerAppMode.NONE) {
            out += NetworkSettingKey.PER_APP_ROUTING
        }
        if (!caps.udp && settings.allowLan) out += NetworkSettingKey.ALLOW_LAN
        return out
    }
}
