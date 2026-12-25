// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    @Test
    fun `equal versions compare to zero`() {
        assertEquals(0, VersionComparator.compare("1.2.3", "1.2.3"))
        assertEquals(0, VersionComparator.compare("v1.2.3", "1.2.3"))
        assertEquals(0, VersionComparator.compare("1.2", "1.2.0"))
    }

    @Test
    fun `numeric segments compare numerically not lexically`() {
        assertTrue(VersionComparator.isNewer("1.10.0", "1.9.0"))
        assertFalse(VersionComparator.isNewer("1.9.0", "1.10.0"))
        assertTrue(VersionComparator.isNewer("2.0.0", "1.99.99"))
    }

    @Test
    fun `longer numeric version wins`() {
        assertTrue(VersionComparator.isNewer("1.2.4", "1.2.3"))
    }

    @Test
    fun `release outranks pre-release suffix`() {
        assertTrue(VersionComparator.isNewer("1.0.0", "1.0.0-rc1"))
        assertTrue(VersionComparator.isNewer("1.0.0-rc2", "1.0.0-rc1"))
        assertTrue(VersionComparator.isNewer("1.0.0-beta", "1.0.0-alpha"))
    }

    @Test
    fun `v prefix and case are ignored`() {
        assertEquals(0, VersionComparator.compare("V2.1", "v2.1"))
        assertTrue(VersionComparator.isNewer("V3.0", "2.9"))
    }

    @Test
    fun `non-numeric tails compare lexically`() {
        assertTrue(VersionComparator.isNewer("1.2.3b", "1.2.3a"))
        assertEquals(0, VersionComparator.compare("1.2.3a", "1.2.3a"))
    }
}
