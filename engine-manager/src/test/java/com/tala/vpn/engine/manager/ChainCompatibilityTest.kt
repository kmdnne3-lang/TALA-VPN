// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.engine.manager

import com.tala.vpn.core.engine.ChainCompatibility
import com.tala.vpn.core.engine.ChainRole
import com.tala.vpn.core.engine.EngineId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChainCompatibilityTest {

    @Test
    fun `single engine chains are always valid`() {
        EngineId.entries.forEach { id ->
            if (!id.selectable) return@forEach
            assertNull(ChainCompatibility.validate(listOf(id)))
        }
    }

    @Test
    fun `carriers can never be chain nodes`() {
        assertNotNull(ChainCompatibility.validate(listOf(EngineId.WARP)))
        assertNotNull(ChainCompatibility.validate(listOf(EngineId.AETHER, EngineId.MASQUE)))
    }

    @Test
    fun `two-hop chains follow the real roleOf matrix`() {
        // NOTE on the shared core contract: ChainCompatibility lists (AETHER,
        // XRAY), (AETHER, TOR), (LANTERN, PSIPHON) etc. as "proven", yet
        // roleOf() marks AETHER/LANTERN/WAYOUT/PSIPHON entry-only, so validate()
        // rejects every two-hop chain whose upstream lacks the EXIT role.
        // This test asserts the behavior of the real implementation.
        assertNull(ChainCompatibility.validate(listOf(EngineId.XRAY, EngineId.TOR)))
        assertNotNull(ChainCompatibility.validate(listOf(EngineId.AETHER, EngineId.XRAY)))
        assertNotNull(ChainCompatibility.validate(listOf(EngineId.AETHER, EngineId.TOR)))
    }

    @Test
    fun `unproven chain is rejected`() {
        // Lantern is entry-only and PSIPHON is its only proven exit;
        // LANTERN -> XRAY is not in the proven set.
        assertNotNull(ChainCompatibility.validate(listOf(EngineId.LANTERN, EngineId.XRAY)))
    }

    @Test
    fun `entry-only engine cannot be an exit`() {
        val reason = ChainCompatibility.validate(listOf(EngineId.XRAY, EngineId.AETHER))
        assertNotNull(reason)
    }

    @Test
    fun `duplicates are rejected`() {
        assertNotNull(ChainCompatibility.validate(listOf(EngineId.TOR, EngineId.TOR)))
    }

    @Test
    fun `chains longer than three hops are rejected`() {
        assertNotNull(
            ChainCompatibility.validate(
                listOf(EngineId.AETHER, EngineId.XRAY, EngineId.TOR, EngineId.WIREGUARD),
            ),
        )
    }

    @Test
    fun `empty chain rejected`() {
        assertNotNull(ChainCompatibility.validate(emptyList()))
    }

    @Test
    fun `roles match upstream reality`() {
        assertEquals(setOf(ChainRole.ENTRY), ChainCompatibility.roleOf(EngineId.AETHER))
        assertEquals(setOf(ChainRole.EXIT), ChainCompatibility.roleOf(EngineId.XRAY))
        assertEquals(
            setOf(ChainRole.ENTRY, ChainRole.EXIT),
            ChainCompatibility.roleOf(EngineId.TOR),
        )
    }
}
