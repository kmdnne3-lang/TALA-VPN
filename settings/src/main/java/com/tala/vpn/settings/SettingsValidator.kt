// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.settings

import com.tala.vpn.core.engine.EngineId

/**
 * Pure validation/clamping helpers shared by [SettingsRepository] and unit
 * tests. No Android imports, so every rule is unit-testable on the JVM.
 */
object SettingsValidator {
    const val MIN_MTU = 1280
    const val MAX_MTU = 9000
    const val DEFAULT_MTU = 1280
    const val MIN_TIMEOUT_SEC = 5
    const val MAX_TIMEOUT_SEC = 600
    const val DEFAULT_TIMEOUT_SEC = 30
    const val MIN_RECONNECT_ATTEMPTS = 1
    const val MAX_RECONNECT_ATTEMPTS = 10
    const val DEFAULT_RECONNECT_ATTEMPTS = 3
    const val MIN_AUTO_UPDATE_HOURS = 1
    const val MAX_AUTO_UPDATE_HOURS = 168
    const val DEFAULT_AUTO_UPDATE_HOURS = 24
    const val MAX_DNS_SERVERS = 4
    const val MAX_PER_APP_PACKAGES = 500

    /** MTU must be in [MIN_MTU, MAX_MTU] (TUN requirement, 1280 keeps IPv6 working). */
    fun clampMtu(value: Int): Int = value.coerceIn(MIN_MTU, MAX_MTU)

    fun clampConnectionTimeoutSec(value: Int): Int =
        value.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC)

    fun clampReconnectAttempts(value: Int): Int =
        value.coerceIn(MIN_RECONNECT_ATTEMPTS, MAX_RECONNECT_ATTEMPTS)

    fun clampAutoUpdateHours(value: Int): Int =
        value.coerceIn(MIN_AUTO_UPDATE_HOURS, MAX_AUTO_UPDATE_HOURS)

    /**
     * Accepts IPv4/IPv6 addresses and resolvable-looking hostnames.
     * Invalid, blank or duplicated entries are dropped; result is capped
     * at [MAX_DNS_SERVERS].
     */
    fun sanitizeDnsServers(raw: List<String>): List<String> {
        val hostRegex = Regex(
            "^(\\d{1,3}(\\.\\d{1,3}){3})$|^(\\[?[0-9a-fA-F:]+\\]?)$|^[A-Za-z0-9]([A-Za-z0-9._-]*[A-Za-z0-9])?$",
        )
        return raw.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { hostRegex.matches(it) }
            .distinct()
            .take(MAX_DNS_SERVERS)
            .toList()
    }

    /** Package names must look like Java package names; everything else is dropped. */
    fun sanitizePerAppPackages(raw: Set<String>): Set<String> {
        val pkgRegex = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        return raw.asSequence()
            .map { it.trim() }
            .filter { pkgRegex.matches(it) }
            .distinct()
            .take(MAX_PER_APP_PACKAGES)
            .toSet()
    }

    fun sanitizeChain(raw: List<EngineId>): List<EngineId> = raw.distinct()
}
