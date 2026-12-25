// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {

    @Test
    fun `uuids are replaced`() {
        val out = Redactor.redact("user 9a5f3f0e-1c2b-4d3e-8f9a-0b1c2d3e4f5a connected")
        assertFalse(out.contains("9a5f3f0e"))
        assertTrue(out.contains("<uuid>"))
    }

    @Test
    fun `keyed secrets are replaced`() {
        val out = Redactor.redact("password=Hunter2 and private_key: aabbcc and token -> xyz")
        assertFalse(out.contains("Hunter2"))
        assertTrue(out.contains("password=<redacted>"))
        assertTrue(out.contains("private_key=<redacted>"))
    }

    @Test
    fun `long opaque blobs are replaced`() {
        val blob = "a".repeat(80)
        val out = Redactor.redact("blob $blob end")
        assertFalse(out.contains(blob))
        assertTrue(out.contains("<opaque>"))
    }

    @Test
    fun `ipv4 addresses are partially masked`() {
        val out = Redactor.redact("connected from 203.0.113.77")
        assertTrue(out.contains("203.b.x.x"))
        assertFalse(out.contains("113.77"))
    }

    @Test
    fun `redactAll handles null lists`() {
        assertTrue(Redactor.redactAll(null).isEmpty())
        assertEquals(listOf("<uuid>"), Redactor.redactAll(listOf("550e8400-e29b-41d4-a716-446655440000")))
    }

    @Test
    fun `short numbers and normal text are untouched`() {
        assertEquals("engine started in 120ms", Redactor.redact("engine started in 120ms"))
    }
}
