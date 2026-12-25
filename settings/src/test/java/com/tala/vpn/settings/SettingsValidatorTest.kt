// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsValidatorTest {

    @Test
    fun `mtu clamps to the TUN-supported range`() {
        assertEquals(SettingsValidator.MIN_MTU, SettingsValidator.clampMtu(100))
        assertEquals(SettingsValidator.MAX_MTU, SettingsValidator.clampMtu(65000))
        assertEquals(1500, SettingsValidator.clampMtu(1500))
        assertEquals(SettingsValidator.DEFAULT_MTU, SettingsValidator.clampMtu(0))
    }

    @Test
    fun `connection timeout clamps into bounded range`() {
        assertEquals(5, SettingsValidator.clampConnectionTimeoutSec(0))
        assertEquals(600, SettingsValidator.clampConnectionTimeoutSec(100000))
        assertEquals(30, SettingsValidator.clampConnectionTimeoutSec(30))
    }

    @Test
    fun `reconnect attempts clamp`() {
        assertEquals(1, SettingsValidator.clampReconnectAttempts(0))
        assertEquals(10, SettingsValidator.clampReconnectAttempts(50))
        assertEquals(3, SettingsValidator.clampReconnectAttempts(3))
    }

    @Test
    fun `auto update hours clamp`() {
        assertEquals(1, SettingsValidator.clampAutoUpdateHours(0))
        assertEquals(168, SettingsValidator.clampAutoUpdateHours(1000))
        assertEquals(24, SettingsValidator.clampAutoUpdateHours(24))
    }

    @Test
    fun `dns servers keep valid entries, drop blanks and duplicates, cap at 4`() {
        val cleaned = SettingsValidator.sanitizeDnsServers(
            listOf("1.1.1.1", "", "  ", "1.1.1.1", "8.8.8.8", "9.9.9.9", "1.0.0.1", "2.2.2.2"),
        )
        assertEquals(listOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "1.0.0.1"), cleaned)
        assertFalse(cleaned.contains(""))
    }

    @Test
    fun `per-app package sanitizer drops malformed names`() {
        val cleaned = SettingsValidator.sanitizePerAppPackages(
            setOf("com.example.app", "not a package", "singleword", "a.b.c", "com.example.app"),
        )
        assertEquals(setOf("com.example.app", "a.b.c"), cleaned)
    }
}
