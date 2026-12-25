// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.wayout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MasqueCarrierSelectorTest {

    private fun selector(): MasqueCarrierSelector =
        MasqueCarrierSelector(InMemoryCarrierStore())

    @Test
    fun `no evidence splits attempts evenly`() {
        val s = selector()
        assertEquals(MasqueCarrier.H2, s.select("n1").carrier)
        s.recordFailure("n1", MasqueCarrier.H2)
        assertEquals(MasqueCarrier.H3_STUN, s.select("n1").carrier)
        s.recordFailure("n1", MasqueCarrier.H3_STUN)
        assertEquals(MasqueCarrier.H2, s.select("n1").carrier)
    }

    @Test
    fun `last rx-proven carrier is preferred`() {
        val s = selector()
        s.recordRxProven("net", MasqueCarrier.H3_STUN)
        val d = s.select("net")
        assertEquals(MasqueCarrier.H3_STUN, d.carrier)
        assertEquals("last RX-proven on this network", d.reason)
        assertFalse(d.flipped)
    }

    @Test
    fun `greets then blackholes flips once and flip is single-use`() {
        val s = selector()
        // First attempt (even split): H2, then it blackholes.
        assertEquals(MasqueCarrier.H2, s.select("net").carrier)
        val flipped = s.recordGreetsThenBlackholes("net", MasqueCarrier.H2)
        assertTrue(flipped)
        val d = s.select("net")
        assertEquals(MasqueCarrier.H3_STUN, d.carrier)
        assertTrue(d.flipped)
        // The flip is one-shot: the next select falls back to the even split.
        val d2 = s.select("net")
        assertEquals(MasqueCarrier.H3_STUN, d2.carrier) // attemptCount odd → even-split picks h3
        assertFalse(d2.flipped)
    }

    @Test
    fun `flips are bounded at max rounds`() {
        val s = selector() // maxFlipRounds = 2
        assertTrue(s.recordGreetsThenBlackholes("net", MasqueCarrier.H2)) // flip 1
        assertTrue(s.recordGreetsThenBlackholes("net", MasqueCarrier.H3_STUN)) // flip 2
        assertFalse(s.recordGreetsThenBlackholes("net", MasqueCarrier.H2)) // bounded
        val d = s.select("net")
        assertFalse(d.flipped)
    }

    @Test
    fun `rx proven resets flip counters`() {
        val s = selector()
        s.recordGreetsThenBlackholes("net", MasqueCarrier.H2)
        s.recordRxProven("net", MasqueCarrier.H3_STUN)
        // A fresh blackhole can flip again after success.
        assertTrue(s.recordGreetsThenBlackholes("net", MasqueCarrier.H3_STUN))
        assertEquals(MasqueCarrier.H2, s.select("net").carrier)
    }

    @Test
    fun `networks are remembered independently`() {
        val s = selector()
        s.recordRxProven("wifi", MasqueCarrier.H2)
        assertEquals(MasqueCarrier.H2, s.select("wifi").carrier)
        assertEquals(MasqueCarrier.H2, s.select("lte").carrier) // fresh network: even split
    }

    @Test
    fun `carrier parsing is exact`() {
        assertEquals(MasqueCarrier.H2, MasqueCarrier.fromType("h2"))
        assertEquals(MasqueCarrier.H3_STUN, MasqueCarrier.fromType("stun"))
        assertNull(MasqueCarrier.fromType("quic"))
        assertNull(MasqueCarrier.fromType(null))
    }

    @Test
    fun `sni rotation list matches the proven table`() {
        assertEquals(8, SniRotation.SNIS.size)
        assertEquals("chatgpt.com", SniRotation.SNIS.first())
        assertEquals("chess.com", SniRotation.SNIS.last())
        assertTrue(SniRotation.isKnown("GROK.com"))
        assertFalse(SniRotation.isKnown("www.cloudflare.com"))
    }

    @Test
    fun `fingerprint flag mapping covers the five profiles`() {
        assertEquals(5, TlsFingerprint.ROTATION.size)
        val chrome = TlsFingerprint.fromString("chrome")!!
        assertTrue(chrome.arguments.contains("--tls-ciphers"))
        assertTrue(chrome.arguments.contains("--enable-ech-grease"))
        assertFalse(chrome.arguments.contains("--disable-grease"))
        val go = TlsFingerprint.fromString("go")!!
        assertTrue(go.arguments.contains("--disable-grease"))
        assertTrue(go.arguments.contains("--tls-sigalgs"))
        assertNull(TlsFingerprint.fromString("not-a-fingerprint"))
    }

    @Test
    fun `fingerprint rotation starts non-chrome`() {
        assertEquals("firefox", TlsFingerprint.ROTATION.first().type)
        assertEquals("chrome", TlsFingerprint.ROTATION.last().type)
    }
}
