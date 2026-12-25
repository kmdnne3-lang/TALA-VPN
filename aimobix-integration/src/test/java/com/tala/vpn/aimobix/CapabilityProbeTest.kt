// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.aimobix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityProbeTest {

    @Test
    fun `report covers exactly the three methods the Aimobix README names`() {
        val names = CapabilityProbe.probe().map { it.name }
        assertEquals(listOf("Lantern", "Proton VPN", "Mozilla VPN"), names)
    }

    @Test
    fun `every method is honestly NOT_AVAILABLE with reason and reference`() {
        CapabilityProbe.probe().forEach { method ->
            assertEquals(CapabilityProbe.Status.NOT_AVAILABLE, method.status)
            assertTrue(method.reason.isNotBlank())
            assertTrue(method.officialReference.isNotBlank())
        }
    }

    @Test
    fun `lantern reason names the GPL-3 core and the real build script`() {
        val lantern = CapabilityProbe.byName("Lantern")!!
        assertTrue(lantern.reason.contains("GPL-3"))
        assertTrue(lantern.reason.contains("scripts/build-lantern.sh"))
        assertTrue(lantern.officialReference.contains("getlantern.org"))
    }

    @Test
    fun `proton and mozilla reasons name the official apps`() {
        assertTrue(CapabilityProbe.byName("Proton VPN")!!.officialReference.contains("ProtonVPN"))
        assertTrue(CapabilityProbe.byName("Mozilla VPN")!!.officialReference.contains("mozilla.org"))
    }

    @Test
    fun `aimobix blocker states the repo contains no source`() {
        val blocker = CapabilityProbe.AIMOBIX_BLOCKER
        assertTrue(blocker.contains("README"))
        assertTrue(blocker.contains("no source"))
    }

    @Test
    fun `lookup is exact and safe`() {
        assertTrue(CapabilityProbe.knows("lantern"))
        assertFalse(CapabilityProbe.knows("Psiphon"))
        assertNull(CapabilityProbe.byName("Tor"))
    }
}
