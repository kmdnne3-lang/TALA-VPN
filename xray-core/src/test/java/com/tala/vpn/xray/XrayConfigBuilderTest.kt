// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
package com.tala.vpn.xray

import com.tala.vpn.core.model.ParsedProfile
import com.tala.vpn.core.model.Protocol
import com.tala.vpn.core.model.Security
import com.tala.vpn.core.model.Transport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayConfigBuilderTest {

    /** Sample profile: VLESS + REALITY + WebSocket, chained, with flow. */
    private val vlessRealityWs = ParsedProfile(
        id = "test-1",
        name = "sample vless",
        protocol = Protocol.VLESS,
        address = "cdn.example.net",
        port = 443,
        credential = "11111111-2222-3333-4444-555555555555",
        flow = "xtls-rprx-vision",
        transport = Transport.WEBSOCKET,
        security = Security.REALITY,
        sni = "www.example.com",
        fingerprint = "chrome",
        publicKey = "pbk-sample-value-not-a-real-key",
        shortId = "0123abcd",
        path = "/wspath",
        hostHeader = "front.example.com",
    )

    private fun obj(o: JsonObject, key: String): JsonObject = o[key]!!.jsonObject
    private fun arr(o: JsonObject, key: String): JsonArray = o[key]!!.jsonArray
    private fun str(o: JsonObject, key: String): String = o[key]!!.jsonPrimitive.content
    private fun int(o: JsonObject, key: String): Int = o[key]!!.jsonPrimitive.content.toInt()

    @Test
    fun `vless reality ws chained config structure`() {
        val json = Json.parseToJsonElement(
            XrayConfigBuilder.buildConfigJson(
                servingPort = 18830,
                profile = vlessRealityWs,
                entrySocksPort = 10819,
            ),
        ).jsonObject

        // log
        assertEquals("warning", str(obj(json, "log"), "loglevel"))
        assertEquals("none", str(obj(json, "log"), "access"))

        // inbound: loopback socks, udp on, sniffing off
        val inbound = arr(json, "inbounds").first().jsonObject
        assertEquals("socks-in", str(inbound, "tag"))
        assertEquals("127.0.0.1", str(inbound, "listen"))
        assertEquals(18830, int(inbound, "port"))
        assertEquals("socks", str(inbound, "protocol"))
        val inSettings = obj(inbound, "settings")
        assertEquals("noauth", str(inSettings, "auth"))
        assertTrue(str(inSettings, "udp").toBoolean())
        assertFalse(obj(inbound, "sniffing")["enabled"]!!.jsonPrimitive.content.toBoolean())

        // outbounds: proxy, chain-up, direct (no fragment for this profile)
        val outbounds = arr(json, "outbounds").map { it.jsonObject }
        assertEquals(listOf("proxy", "chain-up", "direct"), outbounds.map { str(it, "tag") })

        // proxy outbound: official vnext shape
        val proxy = outbounds[0]
        assertEquals("vless", str(proxy, "protocol"))
        val vnext = arr(obj(proxy, "settings"), "vnext").first().jsonObject
        assertEquals("cdn.example.net", str(vnext, "address"))
        assertEquals(443, int(vnext, "port"))
        val user = arr(vnext, "users").first().jsonObject
        assertEquals("11111111-2222-3333-4444-555555555555", str(user, "id"))
        assertEquals("none", str(user, "encryption"))
        assertEquals("xtls-rprx-vision", str(user, "flow"))

        // streamSettings: ws transport + REALITY + dialerProxy chain
        val stream = obj(proxy, "streamSettings")
        assertEquals("ws", str(stream, "network"))
        assertEquals("reality", str(stream, "security"))
        val ws = obj(stream, "wsSettings")
        assertEquals("/wspath", str(ws, "path"))
        assertEquals("front.example.com", str(obj(ws, "headers"), "Host"))
        val reality = obj(stream, "realitySettings")
        assertEquals("www.example.com", str(reality, "serverName"))
        assertEquals("chrome", str(reality, "fingerprint"))
        assertEquals("pbk-sample-value-not-a-real-key", str(reality, "publicKey"))
        assertEquals("0123abcd", str(reality, "shortId"))
        val sockopt = obj(stream, "sockopt")
        assertEquals(XrayConfigBuilder.CHAIN_TAG, str(sockopt, "dialerProxy"))

        // chain-up outbound points at the Aether entry SOCKS port
        val chainUp = outbounds[1]
        assertEquals("socks", str(chainUp, "protocol"))
        val server = arr(obj(chainUp, "settings"), "servers").first().jsonObject
        assertEquals("127.0.0.1", str(server, "address"))
        assertEquals(10819, int(server, "port"))

        // mux explicitly OFF on the proxy outbound
        val mux = obj(proxy, "mux")
        assertFalse(mux["enabled"]!!.jsonPrimitive.content.toBoolean())

        // policy budgets
        val level8 = obj(obj(obj(json, "policy"), "levels"), "8")
        assertEquals("30", level8["handshake"]!!.jsonPrimitive.content)
        assertEquals("1800", level8["connIdle"]!!.jsonPrimitive.content)

        // dns: tcp servers when chained
        val dnsServers = arr(obj(json, "dns"), "servers").map { it.jsonPrimitive.content }
        assertEquals(listOf("tcp://1.1.1.1:53", "tcp://8.8.8.8:53"), dnsServers)

        // routing: dns -> chain-up, inbound -> proxy
        val routingRules = arr(obj(json, "routing"), "rules").map { it.jsonObject }
        assertEquals(XrayConfigBuilder.CHAIN_TAG, str(routingRules[0], "outboundTag"))
        assertEquals(XrayConfigBuilder.PROXY_TAG, str(routingRules[1], "outboundTag"))
    }

    @Test
    fun `fragment adds the fragment outbound and reroutes the dialer`() {
        val withFragment = vlessRealityWs.copy(fragment = true)
        val json = XrayConfigBuilder.buildConfig(18831, withFragment, entrySocksPort = null)
        val outbounds = arr(json, "outbounds").map { it.jsonObject }
        assertEquals(
            listOf("proxy", XrayConfigBuilder.FRAGMENT_TAG, "direct"),
            outbounds.map { str(it, "tag") },
        )
        val fragment = outbounds[1]
        assertEquals("fragment", str(fragment, "protocol"))
        assertEquals(
            "tlshello",
            str(obj(obj(fragment, "settings"), "fragment"), "packets"),
        )
        val sockopt = obj(obj(outbounds[0], "streamSettings"), "sockopt")
        assertEquals(XrayConfigBuilder.FRAGMENT_TAG, str(sockopt, "dialerProxy"))
    }

    @Test
    fun `unchained dns uses plain servers and system resolver last`() {
        val json = XrayConfigBuilder.buildConfig(18832, vlessRealityWs, entrySocksPort = null)
        val dnsServers = arr(obj(json, "dns"), "servers").map { it.jsonPrimitive.content }
        assertEquals(listOf("1.1.1.1", "8.8.8.8", "localhost"), dnsServers)
    }

    @Test
    fun `vmess maps to official vnext with alterId`() {
        val vmess = vlessRealityWs.copy(
            id = "vm-1",
            protocol = Protocol.VMESS,
            credential = "11111111-2222-3333-4444-555555555555",
            secondaryCredential = "7",
            transport = Transport.TCP,
            security = Security.TLS,
            flow = null,
        )
        val out = XrayConfigBuilder.buildOutbound(vmess)
        assertEquals("vmess", str(out, "protocol"))
        val user = arr(arr(obj(out, "settings"), "vnext").first().jsonObject, "users")
            .first().jsonObject
        assertEquals("7", str(user, "alterId"))
        assertEquals("auto", str(user, "security"))
        assertEquals("tls", str(obj(out, "streamSettings"), "security"))
    }

    @Test
    fun `shadowsocks trojan socks http and wireguard mappings`() {
        val ss = XrayConfigBuilder.buildOutbound(
            vlessRealityWs.copy(
                id = "ss-1", protocol = Protocol.SHADOWSOCKS, method = "chacha20-poly1305",
                credential = "ss-pass", transport = Transport.TCP, security = Security.NONE,
                flow = null,
            ),
        )
        val ssServer = arr(obj(ss, "settings"), "servers").first().jsonObject
        assertEquals("shadowsocks", str(ss, "protocol"))
        assertEquals("chacha20-poly1305", str(ssServer, "method"))

        val trojan = XrayConfigBuilder.buildOutbound(
            vlessRealityWs.copy(
                id = "tj-1", protocol = Protocol.TROJAN, credential = "tj-pass",
                transport = Transport.TCP, security = Security.TLS, flow = null,
            ),
        )
        assertEquals("trojan", str(trojan, "protocol"))
        assertEquals("tj-pass", str(arr(obj(trojan, "settings"), "servers").first().jsonObject, "password"))

        val socks = XrayConfigBuilder.buildOutbound(
            vlessRealityWs.copy(
                id = "sk-1", protocol = Protocol.SOCKS, credential = "user",
                secondaryCredential = "pass", transport = Transport.TCP,
                security = Security.NONE, flow = null,
            ),
        )
        assertEquals("socks", str(socks, "protocol"))

        val http = XrayConfigBuilder.buildOutbound(
            vlessRealityWs.copy(
                id = "ht-1", protocol = Protocol.HTTP, credential = "user",
                secondaryCredential = "pass", transport = Transport.TCP,
                security = Security.NONE, flow = null,
            ),
        )
        assertEquals("http", str(http, "protocol"))

        val wg = XrayConfigBuilder.buildOutbound(
            vlessRealityWs.copy(
                id = "wg-1", protocol = Protocol.WIREGUARD,
                address = "engage.example.com", port = 2408,
                wireguard = ParsedProfile.WireGuardConfig(
                    privateKey = "wg-private-key",
                    peerPublicKey = "wg-peer-public-key",
                    endpoint = "engage.example.com:2408",
                    reserved = listOf(1, 2, 3),
                ),
                transport = Transport.TCP, security = Security.NONE, flow = null,
            ),
        )
        assertEquals("wireguard", str(wg, "protocol"))
        val wgSettings = obj(wg, "settings")
        assertEquals("wg-private-key", str(wgSettings, "secretKey"))
        val peer = arr(wgSettings, "peers").first().jsonObject
        assertEquals("engage.example.com:2408", str(peer, "endpoint"))
    }

    @Test
    fun `unknown protocol is rejected`() {
        val bad = vlessRealityWs.copy(protocol = Protocol.UNKNOWN)
        try {
            XrayConfigBuilder.buildOutbound(bad)
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("no known protocol"))
        }
    }

    @Test
    fun `port probe finds a bindable loopback port`() {
        val port = PortProbe.pickFreePort()
        assertTrue(port >= PortProbe.PREFERRED_PORT)
    }
}
