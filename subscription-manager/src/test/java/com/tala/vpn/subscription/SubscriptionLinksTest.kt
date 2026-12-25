// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.subscription

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionLinksTest {

    private fun b64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray())

    @Test
    fun `plain per-line body extracts only share links`() {
        val body = """
            # comment
            trojan://pw@example.com:443#one
            random text
            vless://uuid@example.com:443?security=tls#two
        """.trimIndent()
        val links = SubscriptionRepository.extractLinks(body)
        assertEquals(2, links.size)
        assertTrue(links[0].startsWith("trojan://"))
        assertTrue(links[1].startsWith("vless://"))
    }

    @Test
    fun `base64-encoded whole body is decoded and split`() {
        val inner = "ss://YWVzLTI1Ni1nY206cHc=@a.example.com:8388#s1\nvmess://${
            Base64.getEncoder().encodeToString("{\"add\":\"b.example.com\",\"port\":\"443\"}".toByteArray())
        }"
        val links = SubscriptionRepository.extractLinks(b64(inner))
        assertEquals(2, links.size)
        assertTrue(links[0].startsWith("ss://"))
        assertTrue(links[1].startsWith("vmess://"))
    }

    @Test
    fun `body with no usable links yields empty list`() {
        assertTrue(SubscriptionRepository.extractLinks("hello world").isEmpty())
        assertTrue(SubscriptionRepository.extractLinks("").isEmpty())
    }
}
